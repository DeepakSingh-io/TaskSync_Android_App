#!/usr/bin/env node
/**
 * MediaChat Controlled Account ID Migration Tool (Dry-Run by Default)
 *
 * SAFETY GUARANTEES:
 * - Dry-run by default: makes ZERO writes unless --apply is explicitly passed.
 * - Never blindly regenerates valid existing 8-digit numeric IDs.
 * - Preserves permanent Firebase Authentication UIDs and all user data/relationships.
 * - Creates generic temporary compatibility aliases under account_id_aliases/{oldHandle}.
 * - Contains ZERO hardcoded personal account IDs.
 *
 * Examples:
 *   # 1. Preview migrating a specific UID or handle:
 *   node scripts/migrate_account_ids.js --handle <current-handle> --also-alias <legacy-alias>
 *
 *   # 2. Apply migrating that specific account:
 *   node scripts/migrate_account_ids.js --handle <current-handle> --also-alias <legacy-alias> --apply
 *
 *   # 3. Preview migrating ONLY unmigrated legacy accounts (ID-XXXXXX / ID-XXXXXXXX):
 *   node scripts/migrate_account_ids.js --migrate-legacy
 *
 *   # 4. Preview repairing confirmed anomalies (missing/orphaned directory docs, duplicate collisions):
 *   node scripts/migrate_account_ids.js --repair-anomalies
 *
 *   # 5. Refresh stale friend/blocked/request handle metadata after migration:
 *   node scripts/migrate_account_ids.js --refresh-metadata [--apply]
 */

const {
  DATABASE_ID,
  DEFAULT_ALIAS_TTL_MS,
  isValidEightDigitId,
  allocateAccountIdForUid,
  migrateAccountToFreshId,
} = require("../functions/accountIdService");
const { runReadOnlyAudit } = require("./audit_account_ids");

function parseArgs(argv) {
  const args = {
    apply: false,
    uid: null,
    handle: null,
    alsoAliases: [],
    migrateLegacy: false,
    repairAnomalies: false,
    refreshMetadata: false,
    aliasTtlDays: 90,
  };

  for (let i = 0; i < argv.length; i++) {
    const token = argv[i];
    if (token === "--apply") args.apply = true;
    else if (token === "--uid" && argv[i + 1]) args.uid = argv[++i].trim();
    else if (token === "--handle" && argv[i + 1]) args.handle = argv[++i].trim().toUpperCase();
    else if (token === "--also-alias" && argv[i + 1]) args.alsoAliases.push(argv[++i].trim().toUpperCase());
    else if (token === "--migrate-legacy") args.migrateLegacy = true;
    else if (token === "--repair-anomalies") args.repairAnomalies = true;
    else if (token === "--refresh-metadata") args.refreshMetadata = true;
    else if (token === "--alias-ttl-days" && argv[i + 1]) {
      const days = Number(argv[++i]);
      if (Number.isFinite(days) && days >= 0) args.aliasTtlDays = days;
    }
  }
  return args;
}

async function runMigration(db, args, fieldValue = null) {
  const FieldValue = fieldValue || { serverTimestamp: () => new Date() };
  const aliasTtlMs =
    args.aliasTtlDays > 0 ? args.aliasTtlDays * 24 * 60 * 60 * 1000 : DEFAULT_ALIAS_TTL_MS;
  const audit = await runReadOnlyAudit(db);
  const actions = [];

  // 1. Targeted single-account migration by --uid or --handle
  if (args.uid || args.handle) {
    let targetUid = args.uid;
    if (!targetUid && args.handle) {
      const dirSnap = await db.collection("user_directory").doc(args.handle).get();
      if (dirSnap.exists && dirSnap.data()?.uid) {
        targetUid = dirSnap.data().uid;
      } else {
        const usersSnap = await db
          .collection("users")
          .where("handle", "==", args.handle)
          .limit(2)
          .get();
        if (usersSnap.size === 1) {
          targetUid = usersSnap.docs[0].id;
        } else if (usersSnap.size > 1) {
          throw new Error(
            `Multiple users share handle ${args.handle}. Specify --uid explicitly.`
          );
        }
      }
    }

    if (!targetUid) {
      throw new Error(`No account found matching uid=${args.uid} handle=${args.handle}.`);
    }

    if (!args.apply) {
      actions.push({
        mode: "DRY_RUN",
        action: "MIGRATE_ACCOUNT_TO_FRESH_8_DIGIT_ID",
        uid: targetUid,
        fromHandle: args.handle || "(from users doc)",
        additionalLegacyAliases: args.alsoAliases,
        aliasTtlDays: args.aliasTtlDays,
      });
    } else {
      const result = await migrateAccountToFreshId({
        db,
        FieldValue,
        uid: targetUid,
        additionalLegacyAliases: args.alsoAliases,
        aliasTtlMs,
      });
      actions.push({
        mode: "APPLIED",
        action: "MIGRATE_ACCOUNT_TO_FRESH_8_DIGIT_ID",
        ...result,
      });
    }
  }

  // 2. Migrate ONLY unmigrated legacy accounts (ID-XXXXXX / ID-XXXXXXXX / invalid)
  if (args.migrateLegacy) {
    const targets = [...audit.details.legacyAccounts, ...audit.details.invalidAccounts];
    for (const target of targets) {
      if (!args.apply) {
        actions.push({
          mode: "DRY_RUN",
          action: "MIGRATE_LEGACY_ACCOUNT",
          uid: target.uid,
          previousHandle: target.handle,
        });
      } else {
        const result = await allocateAccountIdForUid({
          db,
          FieldValue,
          uid: target.uid,
          aliasTtlMs,
        });
        actions.push({
          mode: "APPLIED",
          action: "MIGRATE_LEGACY_ACCOUNT",
          uid: target.uid,
          previousHandle: target.handle,
          newHandle: result.handle,
        });
      }
    }
  }

  // 3. Repair confirmed anomalies ONLY (never touches healthy numeric accounts)
  if (args.repairAnomalies) {
    // 3a. Missing directory entries for valid numeric accounts (preserves existing ID)
    for (const missing of audit.details.missingDirectoryRecords) {
      if (!isValidEightDigitId(missing.handle)) continue;
      if (!args.apply) {
        actions.push({
          mode: "DRY_RUN",
          action: "REPAIR_MISSING_DIRECTORY_ENTRY",
          uid: missing.uid,
          preservedHandle: missing.handle,
        });
      } else {
        const result = await allocateAccountIdForUid({
          db,
          FieldValue,
          uid: missing.uid,
          aliasTtlMs,
        });
        actions.push({
          mode: "APPLIED",
          action: "REPAIR_MISSING_DIRECTORY_ENTRY",
          uid: missing.uid,
          preservedHandle: result.handle,
        });
      }
    }

    // 3b. Directory ownership conflicts (reassigns ONLY the non-owning conflicted UID)
    for (const broken of audit.details.brokenAccountReferences) {
      if (broken.type !== "DIRECTORY_OWNERSHIP_CONFLICT") continue;
      if (!args.apply) {
        actions.push({
          mode: "DRY_RUN",
          action: "RESOLVE_DIRECTORY_OWNERSHIP_CONFLICT",
          conflictedUid: broken.uid,
          conflictedHandle: broken.handle,
          preservedOwnerUid: broken.directoryOwnerUid,
        });
      } else {
        const result = await allocateAccountIdForUid({
          db,
          FieldValue,
          uid: broken.uid,
          aliasTtlMs,
        });
        actions.push({
          mode: "APPLIED",
          action: "RESOLVE_DIRECTORY_OWNERSHIP_CONFLICT",
          conflictedUid: broken.uid,
          newHandle: result.handle,
          preservedOwnerUid: broken.directoryOwnerUid,
        });
      }
    }

    // 3c. Orphaned directory docs (mismatch or missing user profile)
    for (const orphan of audit.details.orphanedDirectoryRecords) {
      if (!args.apply) {
        actions.push({
          mode: "DRY_RUN",
          action: "DELETE_ORPHANED_DIRECTORY_DOC",
          ...orphan,
        });
      } else {
        await db.collection("user_directory").doc(orphan.dirHandle).delete();
        actions.push({
          mode: "APPLIED",
          action: "DELETE_ORPHANED_DIRECTORY_DOC",
          ...orphan,
        });
      }
    }
  }

  // 4. Refresh stale metadata in user_presence, friends, blocked_users, and friend_requests
  if (args.refreshMetadata) {
    for (const stale of audit.details.stalePresenceRecords) {
      if (!args.apply) {
        actions.push({ mode: "DRY_RUN", action: "REFRESH_PRESENCE_HANDLE", ...stale });
      } else {
        await db.collection("user_presence").doc(stale.uid).update({
          handle: stale.currentHandle,
          updatedAt: FieldValue.serverTimestamp(),
        });
        actions.push({ mode: "APPLIED", action: "REFRESH_PRESENCE_HANDLE", ...stale });
      }
    }

    for (const stale of audit.details.staleFriendContacts) {
      if (!args.apply) {
        actions.push({ mode: "DRY_RUN", action: "REFRESH_FRIEND_HANDLE", ...stale });
      } else {
        await db
          .collection("users")
          .doc(stale.ownerUid)
          .collection("friends")
          .doc(stale.friendUid)
          .update({
            friendHandle: stale.currentHandle,
            updatedAt: FieldValue.serverTimestamp(),
          });
        actions.push({ mode: "APPLIED", action: "REFRESH_FRIEND_HANDLE", ...stale });
      }
    }

    for (const stale of audit.details.staleBlockedUsers) {
      if (!args.apply) {
        actions.push({ mode: "DRY_RUN", action: "REFRESH_BLOCKED_HANDLE", ...stale });
      } else {
        await db
          .collection("users")
          .doc(stale.ownerUid)
          .collection("blocked_users")
          .doc(stale.blockedUid)
          .update({
            blockedHandle: stale.currentHandle,
          });
        actions.push({ mode: "APPLIED", action: "REFRESH_BLOCKED_HANDLE", ...stale });
      }
    }

    for (const stale of audit.details.staleFriendRequests) {
      const patch = {};
      if (stale.fromCurrentHandle && stale.fromHandle !== stale.fromCurrentHandle) {
        patch.fromHandle = stale.fromCurrentHandle;
      }
      if (stale.toCurrentHandle && stale.toHandle !== stale.toCurrentHandle) {
        patch.toHandle = stale.toCurrentHandle;
      }
      if (Object.keys(patch).length === 0) continue;

      if (!args.apply) {
        actions.push({ mode: "DRY_RUN", action: "REFRESH_FRIEND_REQUEST_HANDLE", requestId: stale.requestId, patch });
      } else {
        patch.updatedAt = FieldValue.serverTimestamp();
        await db.collection("friend_requests").doc(stale.requestId).update(patch);
        actions.push({ mode: "APPLIED", action: "REFRESH_FRIEND_REQUEST_HANDLE", requestId: stale.requestId, patch });
      }
    }
  }

  return {
    dryRun: !args.apply,
    databaseId: DATABASE_ID,
    auditSummaryBefore: audit.summary,
    actions,
  };
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  if (!args.uid && !args.handle && !args.migrateLegacy && !args.repairAnomalies && !args.refreshMetadata) {
    console.log(
      "Usage: node scripts/migrate_account_ids.js [--uid <uid> | --handle <handle>] [--also-alias <alias>] [--migrate-legacy] [--repair-anomalies] [--refresh-metadata] [--alias-ttl-days 90] [--apply]"
    );
    process.exit(1);
  }

  const { initializeApp, applicationDefault } = require("firebase-admin/app");
  const { getFirestore, FieldValue } = require("firebase-admin/firestore");
  initializeApp({ credential: applicationDefault() });
  const db = getFirestore(DATABASE_ID);
  const result = await runMigration(db, args, FieldValue);
  console.log(JSON.stringify(result, null, 2));
}

if (require.main === module) {
  main().catch((err) => {
    console.error("Migration script failed:", err);
    process.exit(1);
  });
}

module.exports = { runMigration, parseArgs };
