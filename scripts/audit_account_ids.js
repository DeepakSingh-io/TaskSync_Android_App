#!/usr/bin/env node
/**
 * MediaChat Read-Only Account Identity Audit Script
 *
 * Strictly READ-ONLY: performs zero writes/deletes against Firestore.
 * Inspects users, user_directory, account_id_aliases, user_presence,
 * friend_requests, users/{uid}/friends, and users/{uid}/blocked_users
 * in the named MediaChat Firestore database.
 *
 * Usage:
 *   GOOGLE_APPLICATION_CREDENTIALS=/path/to/service-account.json \
 *     node scripts/audit_account_ids.js [--json]
 */

const {
  DATABASE_ID,
  isValidEightDigitId,
  isValidLegacyHandle,
  isAliasActive,
} = require("../functions/accountIdService");

async function runReadOnlyAudit(db, nowMs = Date.now()) {
  const [usersSnap, dirSnap, aliasSnap, presenceSnap, requestsSnap] = await Promise.all([
    db.collection("users").get(),
    db.collection("user_directory").get(),
    db.collection("account_id_aliases").get(),
    db.collection("user_presence").get(),
    db.collection("friend_requests").get(),
  ]);

  const usersByUid = new Map();
  const handleToUids = new Map();
  const numericAccounts = [];
  const leadingZeroAccounts = [];
  const legacyAccounts = [];
  const invalidAccounts = [];
  const zeroZeroAccounts = [];

  for (const doc of usersSnap.docs) {
    const uid = doc.id;
    const data = doc.data() || {};
    const handle = typeof data.handle === "string" ? data.handle.trim().toUpperCase() : "";
    const entry = {
      uid,
      handle,
      displayName: data.displayName || "",
      userIdFieldMatchesDocId: data.userId === uid,
    };
    usersByUid.set(uid, entry);

    if (handle) {
      if (!handleToUids.has(handle)) handleToUids.set(handle, []);
      handleToUids.get(handle).push(uid);
    }

    if (isValidEightDigitId(handle)) {
      numericAccounts.push(entry);
      if (handle.startsWith("0")) leadingZeroAccounts.push(entry);
      if (handle === "00000000") zeroZeroAccounts.push(entry);
    } else if (isValidLegacyHandle(handle)) {
      legacyAccounts.push(entry);
    } else {
      invalidAccounts.push(entry);
    }
  }

  const duplicateAccountIds = [];
  for (const [handle, uids] of handleToUids.entries()) {
    if (uids.length > 1) {
      duplicateAccountIds.push({ handle, uids });
    }
  }

  const dirByHandle = new Map();
  const dirHandlesByUid = new Map();
  const orphanedDirectoryRecords = [];
  const brokenAccountReferences = [];

  for (const doc of dirSnap.docs) {
    const docHandle = doc.id;
    const data = doc.data() || {};
    const uid = typeof data.uid === "string" ? data.uid : "";
    const fieldHandle = typeof data.handle === "string" ? data.handle : "";
    dirByHandle.set(docHandle, { docHandle, uid, fieldHandle, displayName: data.displayName || "" });

    if (uid) {
      if (!dirHandlesByUid.has(uid)) dirHandlesByUid.set(uid, []);
      dirHandlesByUid.get(uid).push(docHandle);
    }

    if (fieldHandle !== docHandle) {
      brokenAccountReferences.push({
        type: "DIRECTORY_HANDLE_FIELD_MISMATCH",
        path: `user_directory/${docHandle}`,
        docHandle,
        fieldHandle,
        uid,
      });
    }

    const user = usersByUid.get(uid);
    if (!user) {
      orphanedDirectoryRecords.push({
        reason: "USER_DOC_MISSING",
        dirHandle: docHandle,
        uid,
      });
    } else if (user.handle !== docHandle) {
      orphanedDirectoryRecords.push({
        reason: "HANDLE_MISMATCH_WITH_USER_PROFILE",
        dirHandle: docHandle,
        uid,
        userCurrentHandle: user.handle,
      });
    }
  }

  const multipleDirectoryRecordsPerUid = [];
  for (const [uid, handles] of dirHandlesByUid.entries()) {
    if (handles.length > 1) {
      multipleDirectoryRecordsPerUid.push({
        uid,
        directoryHandles: handles,
        userCurrentHandle: usersByUid.get(uid)?.handle || null,
      });
    }
  }

  const missingDirectoryRecords = [];
  for (const [uid, user] of usersByUid.entries()) {
    if (!user.userIdFieldMatchesDocId) {
      brokenAccountReferences.push({
        type: "USER_ID_FIELD_MISMATCH",
        path: `users/${uid}`,
        uid,
      });
    }
    if (!user.handle) {
      missingDirectoryRecords.push({ uid, handle: "", reason: "BLANK_HANDLE" });
      continue;
    }
    const dir = dirByHandle.get(user.handle);
    if (!dir) {
      missingDirectoryRecords.push({ uid, handle: user.handle, reason: "DIRECTORY_DOC_NOT_FOUND" });
    } else if (dir.uid !== uid) {
      brokenAccountReferences.push({
        type: "DIRECTORY_OWNERSHIP_CONFLICT",
        path: `users/${uid}`,
        uid,
        handle: user.handle,
        directoryOwnerUid: dir.uid,
      });
    }
  }

  const activeAliases = [];
  const expiredAliases = [];
  for (const doc of aliasSnap.docs) {
    const data = doc.data() || {};
    const targetUser = usersByUid.get(data.uid);
    const targetDir = dirByHandle.get(data.currentHandle);
    const aliasInfo = {
      aliasId: doc.id,
      uid: data.uid || "",
      currentHandle: data.currentHandle || "",
      expiresAtMillis: data.expiresAtMillis || 0,
    };
    if (isAliasActive(data, nowMs)) {
      activeAliases.push(aliasInfo);
    } else {
      expiredAliases.push(aliasInfo);
    }
    if (!targetUser || !targetDir || targetDir.uid !== data.uid) {
      brokenAccountReferences.push({
        type: "BROKEN_ALIAS_TARGET",
        path: `account_id_aliases/${doc.id}`,
        ...aliasInfo,
      });
    }
  }

  const stalePresenceRecords = [];
  for (const doc of presenceSnap.docs) {
    const uid = doc.id;
    const data = doc.data() || {};
    const user = usersByUid.get(uid);
    const presenceHandle = typeof data.handle === "string" ? data.handle.trim().toUpperCase() : "";
    if (user && presenceHandle && presenceHandle !== user.handle) {
      stalePresenceRecords.push({
        uid,
        presenceHandle,
        currentHandle: user.handle,
      });
    }
  }

  const staleFriendRequests = [];
  for (const doc of requestsSnap.docs) {
    const data = doc.data() || {};
    const fromUser = usersByUid.get(data.fromUid);
    const toUser = usersByUid.get(data.toUid);
    const fromStale = Boolean(fromUser && data.fromHandle && data.fromHandle !== fromUser.handle);
    const toStale = Boolean(toUser && data.toHandle && data.toHandle !== toUser.handle);
    if (fromStale || toStale) {
      staleFriendRequests.push({
        requestId: doc.id,
        status: data.status || "",
        fromUid: data.fromUid || "",
        fromHandle: data.fromHandle || "",
        fromCurrentHandle: fromUser?.handle || null,
        toUid: data.toUid || "",
        toHandle: data.toHandle || "",
        toCurrentHandle: toUser?.handle || null,
      });
    }
  }

  const staleFriendContacts = [];
  const staleBlockedUsers = [];

  for (const uid of usersByUid.keys()) {
    const [friendsSnap, blockedSnap] = await Promise.all([
      db.collection("users").doc(uid).collection("friends").get(),
      db.collection("users").doc(uid).collection("blocked_users").get(),
    ]);

    for (const fDoc of friendsSnap.docs) {
      const fData = fDoc.data() || {};
      const peerUid = fData.friendUid || fDoc.id;
      const peerUser = usersByUid.get(peerUid);
      if (peerUser && fData.friendHandle && fData.friendHandle !== peerUser.handle) {
        staleFriendContacts.push({
          ownerUid: uid,
          friendUid: peerUid,
          storedHandle: fData.friendHandle,
          currentHandle: peerUser.handle,
        });
      }
    }

    for (const bDoc of blockedSnap.docs) {
      const bData = bDoc.data() || {};
      const blockedUid = bData.blockedUid || bDoc.id;
      const blockedUser = usersByUid.get(blockedUid);
      if (blockedUser && bData.blockedHandle && bData.blockedHandle !== blockedUser.handle) {
        staleBlockedUsers.push({
          ownerUid: uid,
          blockedUid,
          storedHandle: bData.blockedHandle,
          currentHandle: blockedUser.handle,
        });
      }
    }
  }

  return {
    databaseId: DATABASE_ID,
    auditedAt: new Date(nowMs).toISOString(),
    summary: {
      totalAccounts: usersByUid.size,
      numericAccountIds: numericAccounts.length,
      leadingZeroAccountIds: leadingZeroAccounts.length,
      legacyAlphabeticAccountIds: legacyAccounts.length,
      invalidAccountIds: invalidAccounts.length,
      accountsUsing00000000: zeroZeroAccounts.length,
      duplicateAccountIds: duplicateAccountIds.length,
      multipleDirectoryRecordsPerUid: multipleDirectoryRecordsPerUid.length,
      orphanedDirectoryRecords: orphanedDirectoryRecords.length,
      missingDirectoryRecords: missingDirectoryRecords.length,
      brokenAccountReferences: brokenAccountReferences.length,
      activeAliases: activeAliases.length,
      expiredAliases: expiredAliases.length,
      stalePresenceRecords: stalePresenceRecords.length,
      staleFriendRequests: staleFriendRequests.length,
      staleFriendContacts: staleFriendContacts.length,
      staleBlockedUsers: staleBlockedUsers.length,
    },
    details: {
      legacyAccounts,
      invalidAccounts,
      zeroZeroAccounts,
      duplicateAccountIds,
      multipleDirectoryRecordsPerUid,
      orphanedDirectoryRecords,
      missingDirectoryRecords,
      brokenAccountReferences,
      activeAliases,
      expiredAliases,
      stalePresenceRecords,
      staleFriendRequests,
      staleFriendContacts,
      staleBlockedUsers,
    },
  };
}

async function main() {
  const { initializeApp, applicationDefault } = require("firebase-admin/app");
  const { getFirestore } = require("firebase-admin/firestore");
  const jsonOutput = process.argv.includes("--json");
  initializeApp({ credential: applicationDefault() });
  const db = getFirestore(DATABASE_ID);
  const report = await runReadOnlyAudit(db);

  if (jsonOutput) {
    console.log(JSON.stringify(report, null, 2));
    return;
  }

  console.log("=== MediaChat Read-Only Account Identity Audit ===");
  console.log(`Database: ${report.databaseId}`);
  console.log(`Audited At: ${report.auditedAt}`);
  console.log("\n--- Summary ---");
  console.table(report.summary);
  console.log("\n--- Detailed Findings (JSON) ---");
  console.log(JSON.stringify(report.details, null, 2));
}

if (require.main === module) {
  main().catch((err) => {
    console.error("Audit failed:", err);
    process.exit(1);
  });
}

module.exports = { runReadOnlyAudit };
