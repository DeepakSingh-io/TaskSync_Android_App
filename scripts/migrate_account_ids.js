#!/usr/bin/env node
/**
 * TaskSync Safe 8-Digit Public User ID Migration Tool
 *
 * SAFETY DEFAULTS:
 * - Dry-run by default! Writes ZERO documents unless BOTH `--apply` AND `--confirm-migration` are provided.
 * - Never deletes Firebase Authentication accounts.
 * - Never wipes Firestore or deletes chats, messages, friendships, calls, statuses, or profiles.
 * - Generates a complete dry-run report mapping (oldId, proposedNewPublicId, firebaseUid).
 * - Creates a full pre-migration JSON backup snapshot before modifying any Firestore document.
 * - Idempotent on re-run: accounts already migrated to publicIdVersion >= 2 with a valid 1-to-1
 *   `publicUserIds/{publicId}` mapping are preserved unless `--force-rotate` is explicitly passed.
 * - Runs a post-migration verification audit automatically after applying changes.
 *
 * Usage:
 *   # Step 1: Dry-run (safe, read-only, prints/saves proposed mapping report)
 *   node scripts/migrate_account_ids.js --report-out migration-dry-run.json
 *
 *   # Step 2: Controlled live execution (writes pre-migration backup FIRST, then migrates)
 *   node scripts/migrate_account_ids.js \
 *     --apply --confirm-migration \
 *     --backup-out pre-migration-backup.json \
 *     --report-out migration-applied-report.json
 */

const fs = require("node:fs");
const crypto = require("node:crypto");
const {
  PUBLIC_ID_VERSION,
  isValidPublicId,
  generateSecurePublicId,
  sanitizeDisplayName,
  deriveUsername,
  serializeValue,
  initAdmin,
  listAllAuthUsers,
  parseCliArgs,
} = require("./account_id_utils");
const { runAudit } = require("./audit_account_ids");

async function captureBackupSnapshot({ db, authUsers }) {
  const [usersSnap, publicIdsSnap, legacyDirSnap, legacyAliasSnap, presenceSnap, requestsSnap] =
    await Promise.all([
      db.collection("users").get(),
      db.collection("publicUserIds").get(),
      db.collection("user_directory").get(),
      db.collection("account_id_aliases").get(),
      db.collection("user_presence").get(),
      db.collection("friend_requests").get(),
    ]);

  const users = {};
  const friendsByOwner = {};
  const blockedByOwner = {};

  for (const doc of usersSnap.docs) {
    users[doc.id] = serializeValue(doc.data());
    const [fSnap, bSnap] = await Promise.all([
      db.collection("users").doc(doc.id).collection("friends").get(),
      db.collection("users").doc(doc.id).collection("blocked_users").get(),
    ]);
    if (!fSnap.empty) {
      friendsByOwner[doc.id] = {};
      for (const fDoc of fSnap.docs) {
        friendsByOwner[doc.id][fDoc.id] = serializeValue(fDoc.data());
      }
    }
    if (!bSnap.empty) {
      blockedByOwner[doc.id] = {};
      for (const bDoc of bSnap.docs) {
        blockedByOwner[doc.id][bDoc.id] = serializeValue(bDoc.data());
      }
    }
  }

  const publicUserIds = {};
  for (const doc of publicIdsSnap.docs) publicUserIds[doc.id] = serializeValue(doc.data());

  const userDirectory = {};
  for (const doc of legacyDirSnap.docs) userDirectory[doc.id] = serializeValue(doc.data());

  const accountIdAliases = {};
  for (const doc of legacyAliasSnap.docs) accountIdAliases[doc.id] = serializeValue(doc.data());

  const userPresence = {};
  for (const doc of presenceSnap.docs) userPresence[doc.id] = serializeValue(doc.data());

  const friendRequests = {};
  for (const doc of requestsSnap.docs) friendRequests[doc.id] = serializeValue(doc.data());

  return {
    backupVersion: 1,
    createdAt: new Date().toISOString(),
    authUserCount: authUsers.length,
    collections: {
      users,
      publicUserIds,
      user_directory: userDirectory,
      account_id_aliases: accountIdAliases,
      user_presence: userPresence,
      friend_requests: friendRequests,
      friendsByOwner,
      blockedByOwner,
    },
  };
}

function allocateFreshPublicId(reservedIds, forbiddenOldId, randomIntFn = crypto.randomInt) {
  for (let i = 0; i < 1000; i++) {
    const candidate = generateSecurePublicId(randomIntFn);
    if (candidate === forbiddenOldId) continue;
    if (reservedIds.has(candidate)) continue;
    reservedIds.add(candidate);
    return candidate;
  }
  throw new Error("Unable to allocate a unique 8-digit publicId after 1000 attempts.");
}

async function runMigration({
  db,
  authUsers = [],
  apply = false,
  confirmMigration = false,
  forceRotate = false,
  backupOut = "",
  randomIntFn = crypto.randomInt,
}) {
  if (apply && !confirmMigration) {
    throw new Error(
      "Refusing to mutate Firestore without explicit --confirm-migration flag. Re-run without --apply for a dry-run, or pass both --apply and --confirm-migration."
    );
  }

  const preAudit = await runAudit({ db, authUsers });
  const backupSnapshot = await captureBackupSnapshot({ db, authUsers });

  const usersSnap = await db.collection("users").get();
  const publicIdsSnap = await db.collection("publicUserIds").get();
  const legacyDirSnap = await db.collection("user_directory").get();
  const legacyAliasSnap = await db.collection("account_id_aliases").get();

  const authByUid = new Map(authUsers.map((u) => [u.uid, u]));
  const existingUsersByUid = new Map(usersSnap.docs.map((d) => [d.id, d.data() || {}]));
  const existingPublicIds = new Map(publicIdsSnap.docs.map((d) => [d.id, d.data() || {}]));

  // Union of all Firebase Auth accounts and Firestore user profiles (never drops any account)
  const allUids = Array.from(
    new Set([...authByUid.keys(), ...existingUsersByUid.keys()])
  ).sort();

  // Track all reserved IDs: every kept v2 ID + every newly allocated ID + every old ID (so no user receives someone else's old ID during the same migration)
  const reservedIds = new Set();
  for (const data of existingUsersByUid.values()) {
    if (typeof data.publicId === "string" && data.publicId) reservedIds.add(data.publicId);
    if (typeof data.handle === "string" && data.handle) reservedIds.add(data.handle);
  }
  for (const id of existingPublicIds.keys()) {
    reservedIds.add(id);
  }

  const planEntries = [];
  const finalPublicIdByUid = new Map();
  const keptPublicIds = new Set();

  for (const uid of allUids) {
    const authUser = authByUid.get(uid) || null;
    const existing = existingUsersByUid.get(uid) || null;
    const oldId = (existing && (existing.publicId || existing.handle)) || null;
    const isAlreadyV2 =
      Boolean(existing) &&
      Number(existing.publicIdVersion || 0) >= PUBLIC_ID_VERSION &&
      isValidPublicId(existing.publicId) &&
      existingPublicIds.get(existing.publicId)?.uid === uid;

    if (isAlreadyV2 && !forceRotate && !keptPublicIds.has(existing.publicId)) {
      keptPublicIds.add(existing.publicId);
      finalPublicIdByUid.set(uid, existing.publicId);
      planEntries.push({
        firebaseUid: uid,
        oldPublicId: existing.publicId,
        proposedNewPublicId: existing.publicId,
        action: "SKIP_ALREADY_MIGRATED_V2",
        preservedProfileFields: {
          displayName: existing.displayName || "",
          username: existing.username || "",
          hasChatPublicKey: Boolean(existing.chatPublicKey),
        },
      });
      continue;
    }

    const newPublicId = allocateFreshPublicId(reservedIds, oldId, randomIntFn);
    finalPublicIdByUid.set(uid, newPublicId);

    const displayName = sanitizeDisplayName(
      (existing && existing.displayName) ||
        (authUser && authUser.displayName) ||
        (authUser && authUser.email ? authUser.email.split("@")[0] : ""),
      "TaskSync User"
    );
    const email =
      (authUser && authUser.email) || (existing && typeof existing.email === "string" ? existing.email : "") || "";
    const username = deriveUsername(existing && existing.username, displayName, email);
    const photoUrl =
      (existing && typeof existing.photoUrl === "string" && existing.photoUrl) ||
      (authUser && authUser.photoURL) ||
      "";

    planEntries.push({
      firebaseUid: uid,
      oldPublicId: oldId,
      proposedNewPublicId: newPublicId,
      action: existing ? "MIGRATE_TO_NEW_PUBLIC_ID" : "CREATE_PROFILE_FOR_AUTH_USER",
      preservedProfileFields: {
        displayName,
        username,
        hasEmail: Boolean(email),
        hasPhotoUrl: Boolean(photoUrl),
        hasChatPublicKey: Boolean(existing && existing.chatPublicKey),
      },
      _canonicalPayload: {
        uid,
        publicId: newPublicId,
        username,
        displayName,
        email,
        photoUrl,
        publicIdVersion: PUBLIC_ID_VERSION,
        chatPublicKey: (existing && typeof existing.chatPublicKey === "string" && existing.chatPublicKey) || "",
        showOnlineStatus: typeof existing?.showOnlineStatus === "boolean" ? existing.showOnlineStatus : true,
        deletionScheduledAtMillis:
          typeof existing?.deletionScheduledAtMillis === "number" && existing.deletionScheduledAtMillis >= 0
            ? existing.deletionScheduledAtMillis
            : 0,
        createdAt: (existing && existing.createdAt) || new Date(),
        updatedAt: new Date(),
      },
    });
  }

  const dryRunReport = {
    mode: apply ? "APPLIED" : "DRY_RUN",
    generatedAt: new Date().toISOString(),
    summary: {
      totalAccountsEvaluated: planEntries.length,
      accountsToMigrateOrCreate: planEntries.filter((e) => e.action !== "SKIP_ALREADY_MIGRATED_V2").length,
      accountsAlreadyMigratedSkipped: planEntries.filter((e) => e.action === "SKIP_ALREADY_MIGRATED_V2").length,
      retiredLegacyDirectoryDocsToRemove: legacyDirSnap.size,
      retiredLegacyAliasDocsToRemove: legacyAliasSnap.size,
    },
    preMigrationAudit: preAudit,
    mappings: planEntries.map(({ _canonicalPayload, ...publicEntry }) => publicEntry),
    backupPath: backupOut || null,
    postMigrationAudit: null,
  };

  if (!apply) {
    return { report: dryRunReport, backupSnapshot };
  }

  // Write pre-migration backup snapshot BEFORE mutating a single Firestore document
  if (backupOut) {
    fs.writeFileSync(backupOut, JSON.stringify(backupSnapshot, null, 2), "utf8");
  }

  // 1. Atomically reserve new publicUserIds and update users/{uid} per user
  const activePublicIdSet = new Set(finalPublicIdByUid.values());
  for (const entry of planEntries) {
    if (entry.action === "SKIP_ALREADY_MIGRATED_V2") continue;
    const uid = entry.firebaseUid;
    const newPublicId = entry.proposedNewPublicId;
    const userRef = db.collection("users").doc(uid);
    const newPublicIdRef = db.collection("publicUserIds").doc(newPublicId);

    await db.runTransaction(async (tx) => {
      const idxSnap = await tx.get(newPublicIdRef);
      if (idxSnap.exists && idxSnap.data()?.uid !== uid) {
        throw new Error(`Collision detected during apply for publicId ${newPublicId}`);
      }
      tx.set(newPublicIdRef, {
        uid,
        createdAt: entry._canonicalPayload.updatedAt,
      });
      tx.set(userRef, entry._canonicalPayload);
    });
  }

  // 2. Remove stale/orphaned publicUserIds entries that no longer correspond to any user's canonical publicId
  for (const doc of publicIdsSnap.docs) {
    const mappedUid = doc.data()?.uid;
    const expectedId = mappedUid ? finalPublicIdByUid.get(mappedUid) : null;
    if (!activePublicIdSet.has(doc.id) || expectedId !== doc.id) {
      await doc.ref.delete();
    }
  }

  // 3. Remove retired legacy user_directory and account_id_aliases entries so old IDs never resolve
  for (const doc of legacyDirSnap.docs) {
    await doc.ref.delete();
  }
  for (const doc of legacyAliasSnap.docs) {
    await doc.ref.delete();
  }

  // 4. Refresh cached display handles in presence, friends, blocked_users, and friend_requests (preserving all Firebase UIDs!)
  const presenceSnap = await db.collection("user_presence").get();
  for (const doc of presenceSnap.docs) {
    const newId = finalPublicIdByUid.get(doc.id);
    if (newId && doc.data()?.handle !== newId) {
      await doc.ref.set({ ...doc.data(), handle: newId, updatedAt: new Date() });
    }
  }

  const requestsSnap = await db.collection("friend_requests").get();
  for (const doc of requestsSnap.docs) {
    const data = doc.data() || {};
    const newFrom = finalPublicIdByUid.get(data.fromUid);
    const newTo = finalPublicIdByUid.get(data.toUid);
    if ((newFrom && data.fromHandle !== newFrom) || (newTo && data.toHandle !== newTo)) {
      await doc.ref.set({
        ...data,
        fromHandle: newFrom || data.fromHandle,
        toHandle: newTo || data.toHandle,
        updatedAt: new Date(),
      });
    }
  }

  for (const ownerUid of allUids) {
    const [friendsSnap, blockedSnap] = await Promise.all([
      db.collection("users").doc(ownerUid).collection("friends").get(),
      db.collection("users").doc(ownerUid).collection("blocked_users").get(),
    ]);
    for (const fDoc of friendsSnap.docs) {
      const peerNewId = finalPublicIdByUid.get(fDoc.id);
      if (peerNewId && fDoc.data()?.friendHandle !== peerNewId) {
        await fDoc.ref.set({ ...fDoc.data(), friendHandle: peerNewId, updatedAt: new Date() });
      }
    }
    for (const bDoc of blockedSnap.docs) {
      const peerNewId = finalPublicIdByUid.get(bDoc.id);
      if (peerNewId && bDoc.data()?.blockedHandle !== peerNewId) {
        await bDoc.ref.set({ ...bDoc.data(), blockedHandle: peerNewId });
      }
    }
  }

  // 5. Run automatic post-migration verification audit
  dryRunReport.postMigrationAudit = await runAudit({ db, authUsers });
  return { report: dryRunReport, backupSnapshot };
}

async function main() {
  const flags = parseCliArgs(process.argv.slice(2));
  const { auth, db } = initAdmin(flags.databaseId);
  const authUsers = flags.skipAuth ? [] : await listAllAuthUsers(auth);

  const backupOut =
    flags.backupOut ||
    (flags.apply ? `pre-migration-backup-${Date.now()}.json` : "");

  const { report } = await runMigration({
    db,
    authUsers,
    apply: flags.apply,
    confirmMigration: flags.confirmMigration,
    forceRotate: flags.forceRotate,
    backupOut,
  });

  const json = JSON.stringify(report, null, 2);
  if (flags.reportOut) {
    fs.writeFileSync(flags.reportOut, json, "utf8");
    console.log(`Migration report (${report.mode}) written to ${flags.reportOut}`);
  } else {
    console.log(json);
  }

  if (flags.apply && report.postMigrationAudit && !report.postMigrationAudit.healthy) {
    console.error("Post-migration verification detected issues. Review report before proceeding.");
    process.exitCode = 1;
  }
}

if (require.main === module) {
  main().catch((err) => {
    console.error("Migration failed:", err.message || err);
    process.exit(1);
  });
}

module.exports = { captureBackupSnapshot, runMigration };
