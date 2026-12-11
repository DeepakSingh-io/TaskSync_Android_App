#!/usr/bin/env node
/**
 * TaskSync Public User ID Audit Script (STRICTLY READ-ONLY)
 *
 * Inspects Firebase Authentication accounts and Firestore collections:
 *   - users/{uid}
 *   - publicUserIds/{publicId}
 *   - user_directory/{handle} (retired legacy collection)
 *   - account_id_aliases/{aliasId} (retired legacy collection)
 *   - user_presence/{uid}
 *   - friend_requests/{requestId}
 *   - users/{uid}/friends/{friendUid}
 *   - users/{uid}/blocked_users/{blockedUid}
 *
 * Usage:
 *   node scripts/audit_account_ids.js [--database <db-id>] [--skip-auth] [--report-out <path>]
 */

const fs = require("node:fs");
const {
  PUBLIC_ID_VERSION,
  isValidPublicId,
  initAdmin,
  listAllAuthUsers,
  parseCliArgs,
} = require("./account_id_utils");

async function runAudit({ db, authUsers = [] }) {
  const [usersSnap, publicIdsSnap, legacyDirSnap, legacyAliasSnap, presenceSnap, requestsSnap] =
    await Promise.all([
      db.collection("users").get(),
      db.collection("publicUserIds").get(),
      db.collection("user_directory").get(),
      db.collection("account_id_aliases").get(),
      db.collection("user_presence").get(),
      db.collection("friend_requests").get(),
    ]);

  const authByUid = new Map(authUsers.map((u) => [u.uid, u]));
  const usersByUid = new Map();
  const publicIdToUidsOnUsers = new Map();
  const publicIndexById = new Map();
  const publicIndexIdsByUid = new Map();

  for (const doc of publicIdsSnap.docs) {
    const data = doc.data() || {};
    publicIndexById.set(doc.id, data);
    if (typeof data.uid === "string" && data.uid) {
      if (!publicIndexIdsByUid.has(data.uid)) publicIndexIdsByUid.set(data.uid, []);
      publicIndexIdsByUid.get(data.uid).push(doc.id);
    }
  }

  for (const doc of usersSnap.docs) {
    const data = doc.data() || {};
    usersByUid.set(doc.id, data);
    const currentId = data.publicId || data.handle || "";
    if (currentId) {
      if (!publicIdToUidsOnUsers.has(currentId)) publicIdToUidsOnUsers.set(currentId, []);
      publicIdToUidsOnUsers.get(currentId).push(doc.id);
    }
  }

  const issues = {
    authUsersWithoutProfile: [],
    profilesWithoutAuthUser: [],
    unmigratedPreV2Users: [],
    missingOrInvalidPublicIds: [],
    duplicatePublicIdsAcrossUsers: [],
    usersWithMultiplePublicIndexEntries: [],
    missingPublicUserIdIndex: [],
    orphanedPublicUserIdEntries: [],
    retiredLegacyDirectoryDocs: [],
    retiredLegacyAliasDocs: [],
    stalePresenceHandles: [],
    staleFriendHandles: [],
    staleBlockedHandles: [],
    staleFriendRequestHandles: [],
  };

  for (const authUser of authUsers) {
    if (!usersByUid.has(authUser.uid)) {
      issues.authUsersWithoutProfile.push({
        uid: authUser.uid,
        displayName: authUser.displayName || "",
      });
    }
  }

  for (const [uid, data] of usersByUid.entries()) {
    if (authUsers.length > 0 && !authByUid.has(uid)) {
      issues.profilesWithoutAuthUser.push({
        uid,
        currentId: data.publicId || data.handle || null,
      });
    }

    const version = Number(data.publicIdVersion || 0);
    const currentPublicId = data.publicId || "";
    const legacyHandle = data.handle || "";

    if (version < PUBLIC_ID_VERSION) {
      issues.unmigratedPreV2Users.push({
        uid,
        oldId: currentPublicId || legacyHandle || null,
        publicIdVersion: version,
      });
    }

    if (!isValidPublicId(currentPublicId)) {
      issues.missingOrInvalidPublicIds.push({
        uid,
        publicId: currentPublicId || null,
        legacyHandle: legacyHandle || null,
      });
    } else {
      const idx = publicIndexById.get(currentPublicId);
      if (!idx || idx.uid !== uid) {
        issues.missingPublicUserIdIndex.push({
          uid,
          publicId: currentPublicId,
          indexUid: idx ? idx.uid : null,
        });
      }
    }
  }

  for (const [id, uids] of publicIdToUidsOnUsers.entries()) {
    if (uids.length > 1) {
      issues.duplicatePublicIdsAcrossUsers.push({ publicId: id, uids });
    }
  }

  for (const [uid, ids] of publicIndexIdsByUid.entries()) {
    if (ids.length > 1) {
      issues.usersWithMultiplePublicIndexEntries.push({ uid, publicIds: ids });
    }
  }

  for (const [publicId, data] of publicIndexById.entries()) {
    const owner = data.uid ? usersByUid.get(data.uid) : null;
    if (!isValidPublicId(publicId) || !owner || owner.publicId !== publicId) {
      issues.orphanedPublicUserIdEntries.push({
        publicId,
        mappedUid: data.uid || null,
        ownerPublicId: owner ? owner.publicId || owner.handle || null : null,
      });
    }
  }

  for (const doc of legacyDirSnap.docs) {
    issues.retiredLegacyDirectoryDocs.push({
      handle: doc.id,
      uid: doc.data()?.uid || null,
    });
  }

  for (const doc of legacyAliasSnap.docs) {
    issues.retiredLegacyAliasDocs.push({
      aliasId: doc.id,
      uid: doc.data()?.uid || null,
    });
  }

  for (const doc of presenceSnap.docs) {
    const data = doc.data() || {};
    const owner = usersByUid.get(doc.id);
    if (owner && isValidPublicId(owner.publicId) && data.handle && data.handle !== owner.publicId) {
      issues.stalePresenceHandles.push({
        uid: doc.id,
        presenceHandle: data.handle,
        expectedPublicId: owner.publicId,
      });
    }
  }

  for (const doc of requestsSnap.docs) {
    const data = doc.data() || {};
    const fromOwner = usersByUid.get(data.fromUid);
    const toOwner = usersByUid.get(data.toUid);
    const staleFrom =
      fromOwner && isValidPublicId(fromOwner.publicId) && data.fromHandle !== fromOwner.publicId;
    const staleTo =
      toOwner && isValidPublicId(toOwner.publicId) && data.toHandle !== toOwner.publicId;
    if (staleFrom || staleTo) {
      issues.staleFriendRequestHandles.push({
        requestId: doc.id,
        fromUid: data.fromUid,
        fromHandle: data.fromHandle || null,
        expectedFromPublicId: fromOwner?.publicId || null,
        toUid: data.toUid,
        toHandle: data.toHandle || null,
        expectedToPublicId: toOwner?.publicId || null,
      });
    }
  }

  for (const uid of usersByUid.keys()) {
    const [friendsSnap, blockedSnap] = await Promise.all([
      db.collection("users").doc(uid).collection("friends").get(),
      db.collection("users").doc(uid).collection("blocked_users").get(),
    ]);
    for (const fDoc of friendsSnap.docs) {
      const fData = fDoc.data() || {};
      const peer = usersByUid.get(fDoc.id);
      if (peer && isValidPublicId(peer.publicId) && fData.friendHandle !== peer.publicId) {
        issues.staleFriendHandles.push({
          ownerUid: uid,
          friendUid: fDoc.id,
          currentHandle: fData.friendHandle || null,
          expectedPublicId: peer.publicId,
        });
      }
    }
    for (const bDoc of blockedSnap.docs) {
      const bData = bDoc.data() || {};
      const peer = usersByUid.get(bDoc.id);
      if (peer && isValidPublicId(peer.publicId) && bData.blockedHandle !== peer.publicId) {
        issues.staleBlockedHandles.push({
          ownerUid: uid,
          blockedUid: bDoc.id,
          currentHandle: bData.blockedHandle || null,
          expectedPublicId: peer.publicId,
        });
      }
    }
  }

  const totalCriticalIssues =
    issues.authUsersWithoutProfile.length +
    issues.unmigratedPreV2Users.length +
    issues.missingOrInvalidPublicIds.length +
    issues.duplicatePublicIdsAcrossUsers.length +
    issues.usersWithMultiplePublicIndexEntries.length +
    issues.missingPublicUserIdIndex.length +
    issues.orphanedPublicUserIdEntries.length +
    issues.retiredLegacyDirectoryDocs.length +
    issues.retiredLegacyAliasDocs.length;

  return {
    auditedAt: new Date().toISOString(),
    counts: {
      firebaseAuthUsers: authUsers.length,
      firestoreUserProfiles: usersSnap.size,
      publicUserIdMappings: publicIdsSnap.size,
      retiredLegacyDirectoryDocs: legacyDirSnap.size,
      retiredLegacyAliasDocs: legacyAliasSnap.size,
      presenceDocs: presenceSnap.size,
      friendRequestDocs: requestsSnap.size,
    },
    healthy: totalCriticalIssues === 0,
    totalCriticalIssues,
    issues,
  };
}

async function main() {
  const flags = parseCliArgs(process.argv.slice(2));
  const { auth, db } = initAdmin(flags.databaseId);
  const authUsers = flags.skipAuth ? [] : await listAllAuthUsers(auth);
  const report = await runAudit({ db, authUsers });

  const json = JSON.stringify(report, null, 2);
  if (flags.reportOut) {
    fs.writeFileSync(flags.reportOut, json, "utf8");
    console.log(`Audit report written to ${flags.reportOut}`);
  } else {
    console.log(json);
  }
  process.exitCode = report.healthy ? 0 : 1;
}

if (require.main === module) {
  main().catch((err) => {
    console.error("Audit failed:", err.message || err);
    process.exit(1);
  });
}

module.exports = { runAudit };
