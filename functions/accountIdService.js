const crypto = require("node:crypto");

const DATABASE_ID = "ai-studio-android-synctask-d72423cc-e20f-4536-89fb-af27524de81b";
const EIGHT_DIGIT_ID_REGEX = /^[0-9]{8}$/;
const LEGACY_HANDLE_REGEX = /^(ID-[0-9]{8}|ID-[A-Z0-9]{6})$/;
const ANY_HANDLE_REGEX = /^([0-9]{8}|ID-[0-9]{8}|ID-[A-Z0-9]{6})$/;
const MAX_DISPLAY_NAME_LENGTH = 60;
const MAX_CHAT_PUBLIC_KEY_LENGTH = 512;
const DEFAULT_MAX_ALLOCATION_ATTEMPTS = 25;
const DEFAULT_ALIAS_TTL_MS = 90 * 24 * 60 * 60 * 1000; // 90 days temporary compatibility window

function isValidEightDigitId(value) {
  return typeof value === "string" && EIGHT_DIGIT_ID_REGEX.test(value);
}

function isValidLegacyHandle(value) {
  return typeof value === "string" && LEGACY_HANDLE_REGEX.test(value);
}

function isValidAnyHandle(value) {
  return typeof value === "string" && ANY_HANDLE_REGEX.test(value);
}

function sanitizeDisplayName(raw, fallback = "MediaChat User") {
  if (typeof raw !== "string") return fallback;
  const trimmed = raw.trim().slice(0, MAX_DISPLAY_NAME_LENGTH);
  return trimmed.length > 0 ? trimmed : fallback;
}

function sanitizeChatPublicKey(raw) {
  if (typeof raw !== "string") return null;
  const trimmed = raw.trim();
  if (trimmed.length === 0 || trimmed.length > MAX_CHAT_PUBLIC_KEY_LENGTH) return null;
  return trimmed;
}

/**
 * Generates a cryptographically secure random 8-digit numeric account ID string
 * spanning the complete range "00000000"-"99999999" with leading zeros preserved.
 * Every account uses this exact same generator with zero special-case exceptions.
 */
function generateSecureAccountId(randomIntFn = crypto.randomInt) {
  const value = randomIntFn(0, 100_000_000);
  if (!Number.isInteger(value) || value < 0 || value > 99_999_999) {
    throw new Error(`Invalid random account ID integer: ${value}`);
  }
  return String(value).padStart(8, "0");
}

function isAliasActive(aliasData, nowMs) {
  if (!aliasData) return false;
  const expiresAt = aliasData.expiresAtMillis;
  if (typeof expiresAt !== "number" || !Number.isFinite(expiresAt) || expiresAt <= 0) {
    return true;
  }
  return expiresAt > nowMs;
}

function createServiceError(code, message) {
  const err = new Error(message);
  err.code = code;
  return err;
}

/**
 * Server-side atomic account ID allocation and registration.
 *
 * Guarantees:
 * - UID is always derived from authenticated Firebase Auth context (never arbitrary client UID).
 * - Existing valid 8-digit numeric IDs are preserved untouched on normal login / repeat calls.
 * - Missing user_directory record for an existing valid numeric ID is repaired in place without rotating ID.
 * - New accounts, unmigrated legacy accounts, or confirmed ownership-conflict anomalies receive a
 *   cryptographically random 8-digit numeric ID ("00000000"-"99999999") reserved atomically inside
 *   a Firestore transaction checking both user_directory/{id} and active account_id_aliases/{id}.
 * - Legacy migrations atomically delete the old user_directory/{oldHandle} and write a generic
 *   temporary compatibility alias under account_id_aliases/{oldHandle}.
 */
async function allocateAccountIdForUid({
  db,
  FieldValue,
  uid,
  displayNameHint = null,
  chatPublicKey = null,
  nowMs = Date.now(),
  generateId = generateSecureAccountId,
  maxAttempts = DEFAULT_MAX_ALLOCATION_ATTEMPTS,
  aliasTtlMs = DEFAULT_ALIAS_TTL_MS,
}) {
  if (typeof uid !== "string" || uid.trim().length === 0) {
    throw createServiceError("unauthenticated", "Authentication required to allocate an account ID.");
  }
  const cleanUid = uid.trim();
  const cleanDisplayNameHint = sanitizeDisplayName(displayNameHint, "MediaChat User");
  const cleanKeyHint = sanitizeChatPublicKey(chatPublicKey);

  const userRef = db.collection("users").doc(cleanUid);
  const directoryCol = db.collection("user_directory");
  const aliasCol = db.collection("account_id_aliases");

  return db.runTransaction(async (tx) => {
    const userSnap = await tx.get(userRef);
    const existing = userSnap.exists ? userSnap.data() || {} : null;

    const rawExistingHandle =
      existing && typeof existing.handle === "string"
        ? existing.handle.trim().toUpperCase()
        : "";
    const resolvedName = existing
      ? sanitizeDisplayName(existing.displayName, cleanDisplayNameHint)
      : cleanDisplayNameHint;
    const existingKey = existing ? sanitizeChatPublicKey(existing.chatPublicKey) : null;
    const resolvedKey = cleanKeyHint || existingKey;
    const showOnlineStatus =
      existing && typeof existing.showOnlineStatus === "boolean"
        ? existing.showOnlineStatus
        : true;
    const deletionScheduledAtMillis =
      existing && typeof existing.deletionScheduledAtMillis === "number"
        ? existing.deletionScheduledAtMillis
        : 0;
    const hasLegacyAvatar = Boolean(existing && Object.prototype.hasOwnProperty.call(existing, "avatarBase64"));
    const hasLegacyTheme = Boolean(existing && Object.prototype.hasOwnProperty.call(existing, "themeAccent"));

    // Case 1: Existing account already holds a valid 8-digit numeric handle.
    if (existing && isValidEightDigitId(rawExistingHandle)) {
      const existingDirRef = directoryCol.doc(rawExistingHandle);
      const existingDirSnap = await tx.get(existingDirRef);
      const existingDirData = existingDirSnap.exists ? existingDirSnap.data() || {} : null;

      if (!existingDirSnap.exists) {
        // Missing directory entry for a valid existing numeric ID -> repair atomically WITHOUT rotating ID.
        const dirPayload = {
          uid: cleanUid,
          handle: rawExistingHandle,
          displayName: resolvedName,
          createdAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        };
        if (resolvedKey) dirPayload.chatPublicKey = resolvedKey;
        tx.set(existingDirRef, dirPayload);

        const userPatch = {};
        if (existing.displayName !== resolvedName) userPatch.displayName = resolvedName;
        if (resolvedKey && existing.chatPublicKey !== resolvedKey) userPatch.chatPublicKey = resolvedKey;
        if (hasLegacyAvatar) userPatch.avatarBase64 = FieldValue.delete();
        if (hasLegacyTheme) userPatch.themeAccent = FieldValue.delete();
        if (Object.keys(userPatch).length > 0) {
          userPatch.updatedAt = FieldValue.serverTimestamp();
          tx.update(userRef, userPatch);
        }

        return {
          uid: cleanUid,
          handle: rawExistingHandle,
          displayName: resolvedName,
          chatPublicKey: resolvedKey,
          showOnlineStatus,
          deletionScheduledAtMillis,
          newlyAllocated: false,
          repairedDirectory: true,
          migratedFromHandle: null,
        };
      }

      if (existingDirData && existingDirData.uid === cleanUid) {
        // Healthy existing account -> return existing ID unchanged (idempotent).
        const userPatch = {};
        if (existing.displayName !== resolvedName) userPatch.displayName = resolvedName;
        if (resolvedKey && existing.chatPublicKey !== resolvedKey) userPatch.chatPublicKey = resolvedKey;
        if (hasLegacyAvatar) userPatch.avatarBase64 = FieldValue.delete();
        if (hasLegacyTheme) userPatch.themeAccent = FieldValue.delete();
        if (Object.keys(userPatch).length > 0) {
          userPatch.updatedAt = FieldValue.serverTimestamp();
          tx.update(userRef, userPatch);
        }

        const dirPatch = {};
        if (existingDirData.displayName !== resolvedName) dirPatch.displayName = resolvedName;
        if (resolvedKey && existingDirData.chatPublicKey !== resolvedKey) {
          dirPatch.chatPublicKey = resolvedKey;
        }
        if (Object.prototype.hasOwnProperty.call(existingDirData, "avatarBase64")) {
          dirPatch.avatarBase64 = FieldValue.delete();
        }
        if (Object.keys(dirPatch).length > 0) {
          dirPatch.updatedAt = FieldValue.serverTimestamp();
          tx.update(existingDirRef, dirPatch);
        }

        return {
          uid: cleanUid,
          handle: rawExistingHandle,
          displayName: resolvedName,
          chatPublicKey: resolvedKey,
          showOnlineStatus,
          deletionScheduledAtMillis,
          newlyAllocated: false,
          repairedDirectory: false,
          migratedFromHandle: null,
        };
      }
      // Else: confirmed ownership collision anomaly (existingDirData.uid !== cleanUid) ->
      // fall through to allocate a fresh unique 8-digit ID without touching the other owner's directory doc.
    }

    // Read old directory doc before writes if upgrading an unmigrated legacy handle.
    const oldDirRef =
      existing && isValidAnyHandle(rawExistingHandle)
        ? directoryCol.doc(rawExistingHandle)
        : null;
    const oldDirSnap = oldDirRef ? await tx.get(oldDirRef) : null;
    const ownsOldDir = Boolean(
      oldDirSnap && oldDirSnap.exists && oldDirSnap.data()?.uid === cleanUid
    );

    // Case 2: Allocate a fresh random 8-digit numeric ID with bounded collision retries.
    let allocatedHandle = null;
    let reclaimableAliasRef = null;
    const seenCandidates = new Set();

    for (let attempt = 0; attempt < maxAttempts; attempt++) {
      const candidate = generateId();
      if (!isValidEightDigitId(candidate)) {
        throw createServiceError("internal", `Generator produced invalid account ID: ${candidate}`);
      }
      if (candidate === rawExistingHandle || seenCandidates.has(candidate)) {
        continue;
      }
      seenCandidates.add(candidate);

      const candidateDirRef = directoryCol.doc(candidate);
      const candidateAliasRef = aliasCol.doc(candidate);
      const [candidateDirSnap, candidateAliasSnap] = await Promise.all([
        tx.get(candidateDirRef),
        tx.get(candidateAliasRef),
      ]);

      if (candidateDirSnap.exists) {
        continue;
      }
      if (candidateAliasSnap.exists) {
        const aliasData = candidateAliasSnap.data() || {};
        if (aliasData.uid !== cleanUid && isAliasActive(aliasData, nowMs)) {
          continue;
        }
        reclaimableAliasRef = candidateAliasRef;
      } else {
        reclaimableAliasRef = null;
      }

      allocatedHandle = candidate;
      break;
    }

    if (!allocatedHandle) {
      throw createServiceError(
        "resource-exhausted",
        "Unable to reserve a unique 8-digit account ID after bounded retries. Please retry."
      );
    }

    const newDirRef = directoryCol.doc(allocatedHandle);
    const dirPayload = {
      uid: cleanUid,
      handle: allocatedHandle,
      displayName: resolvedName,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    };
    if (resolvedKey) dirPayload.chatPublicKey = resolvedKey;
    tx.set(newDirRef, dirPayload);

    if (reclaimableAliasRef) {
      tx.delete(reclaimableAliasRef);
    }

    if (!existing) {
      const userPayload = {
        userId: cleanUid,
        handle: allocatedHandle,
        displayName: resolvedName,
        showOnlineStatus: true,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };
      if (resolvedKey) userPayload.chatPublicKey = resolvedKey;
      tx.set(userRef, userPayload);
    } else {
      const userUpdate = {
        handle: allocatedHandle,
        displayName: resolvedName,
        updatedAt: FieldValue.serverTimestamp(),
      };
      if (resolvedKey) userUpdate.chatPublicKey = resolvedKey;
      if (hasLegacyAvatar) userUpdate.avatarBase64 = FieldValue.delete();
      if (hasLegacyTheme) userUpdate.themeAccent = FieldValue.delete();
      tx.update(userRef, userUpdate);
    }

    let migratedFromHandle = null;
    if (existing && ownsOldDir && oldDirRef && rawExistingHandle !== allocatedHandle) {
      migratedFromHandle = rawExistingHandle;
      tx.delete(oldDirRef);
      tx.set(aliasCol.doc(rawExistingHandle), {
        aliasId: rawExistingHandle,
        uid: cleanUid,
        currentHandle: allocatedHandle,
        expiresAtMillis: aliasTtlMs > 0 ? nowMs + aliasTtlMs : 0,
        createdAt: FieldValue.serverTimestamp(),
      });
    }

    return {
      uid: cleanUid,
      handle: allocatedHandle,
      displayName: resolvedName,
      chatPublicKey: resolvedKey,
      showOnlineStatus,
      deletionScheduledAtMillis,
      newlyAllocated: true,
      repairedDirectory: false,
      migratedFromHandle,
    };
  });
}

/**
 * Generic controlled one-time migration helper for server-side admin tooling.
 *
 * Reassigns a specific UID to a fresh random 8-digit numeric ID inside a Firestore transaction,
 * preserving the permanent Firebase UID and all profile/relationship data, removing the old
 * user_directory/{oldHandle} doc, creating generic temporary compatibility alias(es) under
 * account_id_aliases/{oldHandle}, and updating user_presence/{uid}.handle when present.
 *
 * Never called during normal login and contains zero hardcoded personal IDs.
 */
async function migrateAccountToFreshId({
  db,
  FieldValue,
  uid,
  additionalLegacyAliases = [],
  nowMs = Date.now(),
  generateId = generateSecureAccountId,
  maxAttempts = DEFAULT_MAX_ALLOCATION_ATTEMPTS,
  aliasTtlMs = DEFAULT_ALIAS_TTL_MS,
}) {
  if (typeof uid !== "string" || uid.trim().length === 0) {
    throw createServiceError("invalid-argument", "A valid Firebase Auth UID is required.");
  }
  const cleanUid = uid.trim();
  const userRef = db.collection("users").doc(cleanUid);
  const presenceRef = db.collection("user_presence").doc(cleanUid);
  const directoryCol = db.collection("user_directory");
  const aliasCol = db.collection("account_id_aliases");

  const normalizedExtraAliases = [
    ...new Set(
      (additionalLegacyAliases || [])
        .map((a) => (typeof a === "string" ? a.trim().toUpperCase() : ""))
        .filter((a) => isValidAnyHandle(a))
    ),
  ];

  return db.runTransaction(async (tx) => {
    const userSnap = await tx.get(userRef);
    if (!userSnap.exists) {
      throw createServiceError("not-found", `User profile users/${cleanUid} does not exist.`);
    }
    const existing = userSnap.data() || {};
    const oldHandle =
      typeof existing.handle === "string" ? existing.handle.trim().toUpperCase() : "";
    const resolvedName = sanitizeDisplayName(existing.displayName, "MediaChat User");
    const resolvedKey = sanitizeChatPublicKey(existing.chatPublicKey);

    const oldDirRef = isValidAnyHandle(oldHandle) ? directoryCol.doc(oldHandle) : null;
    const [oldDirSnap, presenceSnap] = await Promise.all([
      oldDirRef ? tx.get(oldDirRef) : Promise.resolve(null),
      tx.get(presenceRef),
    ]);

    // Check extra legacy aliases don't collide with another user's directory or alias entry
    const safeExtraAliases = [];
    for (const extra of normalizedExtraAliases) {
      if (extra === oldHandle) continue;
      const [extraDirSnap, extraAliasSnap] = await Promise.all([
        tx.get(directoryCol.doc(extra)),
        tx.get(aliasCol.doc(extra)),
      ]);
      const ownedOrFreeDir = !extraDirSnap.exists || extraDirSnap.data()?.uid === cleanUid;
      const ownedOrFreeAlias = !extraAliasSnap.exists || extraAliasSnap.data()?.uid === cleanUid;
      if (ownedOrFreeDir && ownedOrFreeAlias) {
        safeExtraAliases.push({
          aliasId: extra,
          deleteOldDir: extraDirSnap.exists && extraDirSnap.data()?.uid === cleanUid,
        });
      }
    }

    let allocatedHandle = null;
    let reclaimableAliasRef = null;
    const seenCandidates = new Set();

    for (let attempt = 0; attempt < maxAttempts; attempt++) {
      const candidate = generateId();
      if (!isValidEightDigitId(candidate)) {
        throw createServiceError("internal", `Generator produced invalid account ID: ${candidate}`);
      }
      if (
        candidate === oldHandle ||
        normalizedExtraAliases.includes(candidate) ||
        seenCandidates.has(candidate)
      ) {
        continue;
      }
      seenCandidates.add(candidate);

      const candidateDirRef = directoryCol.doc(candidate);
      const candidateAliasRef = aliasCol.doc(candidate);
      const [candidateDirSnap, candidateAliasSnap] = await Promise.all([
        tx.get(candidateDirRef),
        tx.get(candidateAliasRef),
      ]);

      if (candidateDirSnap.exists) continue;
      if (candidateAliasSnap.exists) {
        const aliasData = candidateAliasSnap.data() || {};
        if (aliasData.uid !== cleanUid && isAliasActive(aliasData, nowMs)) {
          continue;
        }
        reclaimableAliasRef = candidateAliasRef;
      } else {
        reclaimableAliasRef = null;
      }

      allocatedHandle = candidate;
      break;
    }

    if (!allocatedHandle) {
      throw createServiceError(
        "resource-exhausted",
        "Unable to allocate a fresh 8-digit account ID after bounded retries."
      );
    }

    const dirPayload = {
      uid: cleanUid,
      handle: allocatedHandle,
      displayName: resolvedName,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    };
    if (resolvedKey) dirPayload.chatPublicKey = resolvedKey;
    tx.set(directoryCol.doc(allocatedHandle), dirPayload);

    if (reclaimableAliasRef) {
      tx.delete(reclaimableAliasRef);
    }

    const userUpdate = {
      handle: allocatedHandle,
      updatedAt: FieldValue.serverTimestamp(),
    };
    if (Object.prototype.hasOwnProperty.call(existing, "avatarBase64")) {
      userUpdate.avatarBase64 = FieldValue.delete();
    }
    if (Object.prototype.hasOwnProperty.call(existing, "themeAccent")) {
      userUpdate.themeAccent = FieldValue.delete();
    }
    tx.update(userRef, userUpdate);

    const createdAliases = [];
    const expiresAtMillis = aliasTtlMs > 0 ? nowMs + aliasTtlMs : 0;

    if (oldDirRef && oldDirSnap && oldDirSnap.exists && oldDirSnap.data()?.uid === cleanUid) {
      tx.delete(oldDirRef);
    }
    if (isValidAnyHandle(oldHandle) && oldHandle !== allocatedHandle) {
      tx.set(aliasCol.doc(oldHandle), {
        aliasId: oldHandle,
        uid: cleanUid,
        currentHandle: allocatedHandle,
        expiresAtMillis,
        createdAt: FieldValue.serverTimestamp(),
      });
      createdAliases.push(oldHandle);
    }

    for (const extra of safeExtraAliases) {
      if (extra.deleteOldDir) {
        tx.delete(directoryCol.doc(extra.aliasId));
      }
      tx.set(aliasCol.doc(extra.aliasId), {
        aliasId: extra.aliasId,
        uid: cleanUid,
        currentHandle: allocatedHandle,
        expiresAtMillis,
        createdAt: FieldValue.serverTimestamp(),
      });
      createdAliases.push(extra.aliasId);
    }

    if (presenceSnap.exists && presenceSnap.data()?.uid === cleanUid) {
      tx.update(presenceRef, {
        handle: allocatedHandle,
        updatedAt: FieldValue.serverTimestamp(),
      });
    }

    return {
      uid: cleanUid,
      previousHandle: oldHandle || null,
      newHandle: allocatedHandle,
      createdAliases,
      expiresAtMillis,
    };
  });
}

/**
 * Mirrors mutable public profile metadata (displayName, chatPublicKey) from users/{uid}
 * to user_directory/{handle}, and cleans up user_directory + account_id_aliases on deletion.
 */
async function syncUserProfileToDirectory({ db, FieldValue, uid, beforeData, afterData }) {
  if (typeof uid !== "string" || uid.trim().length === 0) return;
  const cleanUid = uid.trim();
  const directoryCol = db.collection("user_directory");
  const aliasCol = db.collection("account_id_aliases");

  // Account permanently deleted -> remove owned user_directory & account_id_aliases records
  if (!afterData) {
    const oldHandle =
      beforeData && typeof beforeData.handle === "string"
        ? beforeData.handle.trim().toUpperCase()
        : "";
    if (isValidAnyHandle(oldHandle)) {
      const dirRef = directoryCol.doc(oldHandle);
      const dirSnap = await dirRef.get();
      if (dirSnap.exists && dirSnap.data()?.uid === cleanUid) {
        await dirRef.delete();
      }
    }
    const aliasesSnap = await aliasCol.where("uid", "==", cleanUid).get();
    if (!aliasesSnap.empty) {
      const batch = db.batch();
      aliasesSnap.forEach((doc) => batch.delete(doc.ref));
      await batch.commit();
    }
    return;
  }

  const handle =
    typeof afterData.handle === "string" ? afterData.handle.trim().toUpperCase() : "";
  if (!isValidAnyHandle(handle)) return;

  const dirRef = directoryCol.doc(handle);
  const dirSnap = await dirRef.get();
  if (!dirSnap.exists || dirSnap.data()?.uid !== cleanUid) return;

  const dirData = dirSnap.data() || {};
  const nextName = sanitizeDisplayName(afterData.displayName, dirData.displayName || "MediaChat User");
  const nextKey = sanitizeChatPublicKey(afterData.chatPublicKey);

  const patch = {};
  if (dirData.displayName !== nextName) patch.displayName = nextName;
  if (nextKey && dirData.chatPublicKey !== nextKey) patch.chatPublicKey = nextKey;
  if (Object.prototype.hasOwnProperty.call(dirData, "avatarBase64")) {
    patch.avatarBase64 = FieldValue.delete();
  }

  if (Object.keys(patch).length > 0) {
    patch.updatedAt = FieldValue.serverTimestamp();
    await dirRef.update(patch);
  }
}

module.exports = {
  DATABASE_ID,
  EIGHT_DIGIT_ID_REGEX,
  LEGACY_HANDLE_REGEX,
  ANY_HANDLE_REGEX,
  DEFAULT_MAX_ALLOCATION_ATTEMPTS,
  DEFAULT_ALIAS_TTL_MS,
  isValidEightDigitId,
  isValidLegacyHandle,
  isValidAnyHandle,
  sanitizeDisplayName,
  sanitizeChatPublicKey,
  generateSecureAccountId,
  isAliasActive,
  allocateAccountIdForUid,
  migrateAccountToFreshId,
  syncUserProfileToDirectory,
};
