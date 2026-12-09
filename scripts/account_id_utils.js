const crypto = require("node:crypto");

const DATABASE_ID = "ai-studio-android-synctask-d72423cc-e20f-4536-89fb-af27524de81b";
const EIGHT_DIGIT_ID_REGEX = /^[0-9]{8}$/;
const LEGACY_HANDLE_REGEX = /^(ID-[0-9]{8}|ID-[A-Z0-9]{6})$/;
const MAX_COLLISION_RETRIES = 25;
const DEFAULT_ALIAS_TTL_MS = 90 * 24 * 60 * 60 * 1000;

function isValidEightDigitId(value) {
  return typeof value === "string" && EIGHT_DIGIT_ID_REGEX.test(value);
}

function isValidLegacyHandle(value) {
  return typeof value === "string" && LEGACY_HANDLE_REGEX.test(value);
}

function generateSecureEightDigitId(randomIntFn = crypto.randomInt) {
  const n = randomIntFn(0, 100_000_000);
  if (!Number.isInteger(n) || n < 0 || n >= 100_000_000) {
    throw new Error(`Invalid random account ID value: ${n}`);
  }
  return String(n).padStart(8, "0");
}

function isAliasActive(aliasData, nowMs = Date.now()) {
  if (!aliasData || typeof aliasData !== "object") return false;
  const expiresAtMillis = aliasData.expiresAtMillis;
  if (typeof expiresAtMillis !== "number" || expiresAtMillis <= 0) return true;
  return expiresAtMillis > nowMs;
}

function sanitizeDisplayName(value, fallback = "MediaChat User") {
  if (typeof value !== "string") return fallback;
  const trimmed = value.trim().slice(0, 60);
  return trimmed.length > 0 ? trimmed : fallback;
}

function sanitizeChatPublicKey(value) {
  if (typeof value !== "string") return null;
  const trimmed = value.trim().slice(0, 512);
  return trimmed.length > 0 ? trimmed : null;
}

async function allocateAccountIdForUid({
  db,
  FieldValue,
  uid,
  displayNameHint = null,
  chatPublicKey = null,
  maxRetries = MAX_COLLISION_RETRIES,
  randomIntFn = crypto.randomInt,
  nowMs = () => Date.now(),
  aliasTtlMs = DEFAULT_ALIAS_TTL_MS,
}) {
  if (typeof uid !== "string" || uid.trim().length === 0) {
    throw new Error("A valid Firebase Auth UID is required.");
  }
  const cleanUid = uid.trim();
  const userRef = db.collection("users").doc(cleanUid);

  for (let attempt = 1; attempt <= maxRetries; attempt++) {
    const candidateId = generateSecureEightDigitId(randomIntFn);
    const outcome = await db.runTransaction(async (tx) => {
      const userSnap = await tx.get(userRef);
      const nowTimestamp = FieldValue.serverTimestamp();

      if (userSnap.exists) {
        const userData = userSnap.data() || {};
        const currentHandle = typeof userData.handle === "string" ? userData.handle.trim() : "";
        const resolvedName = sanitizeDisplayName(userData.displayName || displayNameHint);
        const resolvedKey = sanitizeChatPublicKey(chatPublicKey) || sanitizeChatPublicKey(userData.chatPublicKey);

        if (isValidEightDigitId(currentHandle)) {
          const existingDirRef = db.collection("user_directory").doc(currentHandle);
          const existingDirSnap = await tx.get(existingDirRef);
          if (existingDirSnap.exists && existingDirSnap.data()?.uid === cleanUid) {
            return { status: "EXISTING", uid: cleanUid, handle: currentHandle, displayName: resolvedName };
          }
          if (!existingDirSnap.exists) {
            const dirPayload = {
              uid: cleanUid,
              handle: currentHandle,
              displayName: resolvedName,
              createdAt: userData.createdAt || nowTimestamp,
              updatedAt: nowTimestamp,
            };
            if (resolvedKey) dirPayload.chatPublicKey = resolvedKey;
            tx.set(existingDirRef, dirPayload);
            return { status: "REPAIRED", uid: cleanUid, handle: currentHandle, displayName: resolvedName };
          }
        }

        const candDirRef = db.collection("user_directory").doc(candidateId);
        const candAliasRef = db.collection("account_id_aliases").doc(candidateId);
        const [candDirSnap, candAliasSnap] = await Promise.all([tx.get(candDirRef), tx.get(candAliasRef)]);
        if (candDirSnap.exists || candAliasSnap.exists) {
          return { status: "COLLISION" };
        }

        if (currentHandle && currentHandle !== candidateId) {
          const oldDirRef = db.collection("user_directory").doc(currentHandle);
          const oldDirSnap = await tx.get(oldDirRef);
          if (oldDirSnap.exists && oldDirSnap.data()?.uid === cleanUid) {
            tx.delete(oldDirRef);
          }
          tx.set(db.collection("account_id_aliases").doc(currentHandle), {
            aliasId: currentHandle,
            uid: cleanUid,
            currentHandle: candidateId,
            expiresAtMillis: nowMs() + aliasTtlMs,
            createdAt: nowTimestamp,
          });
        }

        const dirPayload = {
          uid: cleanUid,
          handle: candidateId,
          displayName: resolvedName,
          createdAt: userData.createdAt || nowTimestamp,
          updatedAt: nowTimestamp,
        };
        if (resolvedKey) dirPayload.chatPublicKey = resolvedKey;
        tx.set(candDirRef, dirPayload);
        tx.update(userRef, {
          handle: candidateId,
          displayName: resolvedName,
          updatedAt: nowTimestamp,
          ...(resolvedKey ? { chatPublicKey: resolvedKey } : {}),
        });
        return { status: "MIGRATED", uid: cleanUid, handle: candidateId, migratedFromHandle: currentHandle };
      }

      const candDirRef = db.collection("user_directory").doc(candidateId);
      const candAliasRef = db.collection("account_id_aliases").doc(candidateId);
      const [candDirSnap, candAliasSnap] = await Promise.all([tx.get(candDirRef), tx.get(candAliasRef)]);
      if (candDirSnap.exists || candAliasSnap.exists) {
        return { status: "COLLISION" };
      }

      const resolvedName = sanitizeDisplayName(displayNameHint);
      const resolvedKey = sanitizeChatPublicKey(chatPublicKey);
      const userPayload = {
        userId: cleanUid,
        handle: candidateId,
        displayName: resolvedName,
        showOnlineStatus: true,
        createdAt: nowTimestamp,
        updatedAt: nowTimestamp,
      };
      const dirPayload = {
        uid: cleanUid,
        handle: candidateId,
        displayName: resolvedName,
        createdAt: nowTimestamp,
        updatedAt: nowTimestamp,
      };
      if (resolvedKey) {
        userPayload.chatPublicKey = resolvedKey;
        dirPayload.chatPublicKey = resolvedKey;
      }
      tx.set(candDirRef, dirPayload);
      tx.set(userRef, userPayload);
      return { status: "ALLOCATED", uid: cleanUid, handle: candidateId, displayName: resolvedName };
    });

    if (outcome.status !== "COLLISION") {
      return outcome;
    }
  }
  throw new Error(`Unable to allocate a unique 8-digit account ID after ${maxRetries} attempts.`);
}

async function migrateAccountToFreshId({
  db,
  FieldValue,
  uid,
  additionalLegacyAliases = [],
  maxRetries = MAX_COLLISION_RETRIES,
  randomIntFn = crypto.randomInt,
  nowMs = () => Date.now(),
  aliasTtlMs = DEFAULT_ALIAS_TTL_MS,
}) {
  const cleanUid = String(uid || "").trim();
  if (!cleanUid) throw new Error("A valid UID is required.");
  const userRef = db.collection("users").doc(cleanUid);

  for (let attempt = 1; attempt <= maxRetries; attempt++) {
    const candidateId = generateSecureEightDigitId(randomIntFn);
    const outcome = await db.runTransaction(async (tx) => {
      const userSnap = await tx.get(userRef);
      if (!userSnap.exists) throw new Error(`Account users/${cleanUid} not found.`);
      const userData = userSnap.data() || {};
      const oldHandle = typeof userData.handle === "string" ? userData.handle.trim() : "";
      if (candidateId === oldHandle) return { status: "COLLISION" };

      const candDirRef = db.collection("user_directory").doc(candidateId);
      const candAliasRef = db.collection("account_id_aliases").doc(candidateId);
      const [candDirSnap, candAliasSnap] = await Promise.all([tx.get(candDirRef), tx.get(candAliasRef)]);
      if (candDirSnap.exists || candAliasSnap.exists) return { status: "COLLISION" };

      const nowTimestamp = FieldValue.serverTimestamp();
      const aliasesToWrite = Array.from(
        new Set([oldHandle, ...additionalLegacyAliases.map((a) => String(a || "").trim().toUpperCase())])
      ).filter((a) => a && a !== candidateId);

      if (oldHandle) {
        const oldDirRef = db.collection("user_directory").doc(oldHandle);
        const oldDirSnap = await tx.get(oldDirRef);
        if (oldDirSnap.exists && oldDirSnap.data()?.uid === cleanUid) {
          tx.delete(oldDirRef);
        }
      }

      const resolvedName = sanitizeDisplayName(userData.displayName);
      const resolvedKey = sanitizeChatPublicKey(userData.chatPublicKey);
      const dirPayload = {
        uid: cleanUid,
        handle: candidateId,
        displayName: resolvedName,
        createdAt: userData.createdAt || nowTimestamp,
        updatedAt: nowTimestamp,
      };
      if (resolvedKey) dirPayload.chatPublicKey = resolvedKey;
      tx.set(candDirRef, dirPayload);
      tx.update(userRef, { handle: candidateId, updatedAt: nowTimestamp });

      for (const aliasId of aliasesToWrite) {
        tx.set(db.collection("account_id_aliases").doc(aliasId), {
          aliasId,
          uid: cleanUid,
          currentHandle: candidateId,
          expiresAtMillis: nowMs() + aliasTtlMs,
          createdAt: nowTimestamp,
        });
      }

      return { status: "MIGRATED", uid: cleanUid, previousHandle: oldHandle, newHandle: candidateId, aliasesCreated: aliasesToWrite };
    });

    if (outcome.status !== "COLLISION") return outcome;
  }
  throw new Error(`Unable to migrate account ${cleanUid} after ${maxRetries} attempts.`);
}

module.exports = {
  DATABASE_ID,
  DEFAULT_ALIAS_TTL_MS,
  isValidEightDigitId,
  isValidLegacyHandle,
  isAliasActive,
  generateSecureEightDigitId,
  allocateAccountIdForUid,
  migrateAccountToFreshId,
};
