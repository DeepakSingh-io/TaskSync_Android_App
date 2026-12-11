#!/usr/bin/env node
/**
 * TaskSync Public User ID Migration Rollback Script
 *
 * Restores exact pre-migration identity documents (`users`, `publicUserIds`, `user_directory`,
 * `account_id_aliases`, `user_presence`, `friend_requests`, `friends`, `blocked_users`)
 * from a backup JSON snapshot created by `scripts/migrate_account_ids.js`.
 *
 * SAFETY DEFAULTS:
 * - Dry-run by default! Writes ZERO documents unless BOTH `--apply` AND `--confirm-rollback` are passed.
 * - Never deletes Firebase Auth accounts, chats, messages, calls, or statuses.
 *
 * Usage:
 *   # Dry-run rollback plan
 *   node scripts/rollback_public_ids.js --backup pre-migration-backup.json
 *
 *   # Execute rollback
 *   node scripts/rollback_public_ids.js --backup pre-migration-backup.json --apply --confirm-rollback
 */

const fs = require("node:fs");
const { deserializeValue, initAdmin, parseCliArgs } = require("./account_id_utils");

async function runRollback({
  db,
  backupSnapshot,
  apply = false,
  confirmRollback = false,
}) {
  if (!backupSnapshot || !backupSnapshot.collections) {
    throw new Error("Invalid backup snapshot: missing collections payload.");
  }
  if (apply && !confirmRollback) {
    throw new Error(
      "Refusing to execute rollback without explicit --confirm-rollback flag."
    );
  }

  const cols = backupSnapshot.collections;
  const plan = {
    mode: apply ? "APPLIED" : "DRY_RUN",
    backupCreatedAt: backupSnapshot.createdAt || null,
    restoreCounts: {
      users: Object.keys(cols.users || {}).length,
      publicUserIds: Object.keys(cols.publicUserIds || {}).length,
      user_directory: Object.keys(cols.user_directory || {}).length,
      account_id_aliases: Object.keys(cols.account_id_aliases || {}).length,
      user_presence: Object.keys(cols.user_presence || {}).length,
      friend_requests: Object.keys(cols.friend_requests || {}).length,
      friendsOwners: Object.keys(cols.friendsByOwner || {}).length,
      blockedOwners: Object.keys(cols.blockedByOwner || {}).length,
    },
    removedPostMigrationPublicUserIds: 0,
    removedPostMigrationUserProfiles: 0,
  };

  const [currentPublicIdsSnap, currentUsersSnap] = await Promise.all([
    db.collection("publicUserIds").get(),
    db.collection("users").get(),
  ]);

  const backupPublicIds = cols.publicUserIds || {};
  const backupUsers = cols.users || {};

  const publicIdsToRemove = currentPublicIdsSnap.docs.filter(
    (doc) => !Object.prototype.hasOwnProperty.call(backupPublicIds, doc.id)
  );
  const profilesToRemove = currentUsersSnap.docs.filter(
    (doc) => !Object.prototype.hasOwnProperty.call(backupUsers, doc.id)
  );

  plan.removedPostMigrationPublicUserIds = publicIdsToRemove.length;
  plan.removedPostMigrationUserProfiles = profilesToRemove.length;

  if (!apply) {
    return plan;
  }

  // 1. Delete newly allocated publicUserIds that did not exist in the pre-migration snapshot
  for (const doc of publicIdsToRemove) {
    await doc.ref.delete();
  }
  for (const doc of profilesToRemove) {
    await doc.ref.delete();
  }

  // 2. Restore exact top-level collections from snapshot
  const topLevel = [
    ["users", cols.users || {}],
    ["publicUserIds", cols.publicUserIds || {}],
    ["user_directory", cols.user_directory || {}],
    ["account_id_aliases", cols.account_id_aliases || {}],
    ["user_presence", cols.user_presence || {}],
    ["friend_requests", cols.friend_requests || {}],
  ];
  for (const [colName, docsMap] of topLevel) {
    for (const [docId, rawData] of Object.entries(docsMap)) {
      await db.collection(colName).doc(docId).set(deserializeValue(rawData));
    }
  }

  // 3. Restore cached friend/blocked handle metadata
  for (const [ownerUid, friendsMap] of Object.entries(cols.friendsByOwner || {})) {
    for (const [friendUid, rawData] of Object.entries(friendsMap)) {
      await db
        .collection("users")
        .doc(ownerUid)
        .collection("friends")
        .doc(friendUid)
        .set(deserializeValue(rawData));
    }
  }
  for (const [ownerUid, blockedMap] of Object.entries(cols.blockedByOwner || {})) {
    for (const [blockedUid, rawData] of Object.entries(blockedMap)) {
      await db
        .collection("users")
        .doc(ownerUid)
        .collection("blocked_users")
        .doc(blockedUid)
        .set(deserializeValue(rawData));
    }
  }

  return plan;
}

async function main() {
  const flags = parseCliArgs(process.argv.slice(2));
  if (!flags.backupIn) {
    console.error("Missing required --backup <backup-snapshot.json> argument.");
    process.exit(1);
  }
  const backupSnapshot = JSON.parse(fs.readFileSync(flags.backupIn, "utf8"));
  const { db } = initAdmin(flags.databaseId);
  const result = await runRollback({
    db,
    backupSnapshot,
    apply: flags.apply,
    confirmRollback: flags.confirmRollback,
  });
  console.log(JSON.stringify(result, null, 2));
}

if (require.main === module) {
  main().catch((err) => {
    console.error("Rollback failed:", err.message || err);
    process.exit(1);
  });
}

module.exports = { runRollback };
