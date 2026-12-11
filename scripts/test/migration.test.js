const { test } = require("node:test");
const assert = require("node:assert/strict");
const { isValidPublicId, PUBLIC_ID_VERSION } = require("../account_id_utils");
const { runAudit } = require("../audit_account_ids");
const { runMigration } = require("../migrate_account_ids");
const { runRollback } = require("../rollback_public_ids");
const { lookupUserByPublicId } = require("../../functions/public_id_service");

function createInMemoryFirestore() {
  const store = new Map();

  function clone(val) {
    if (val === null || val === undefined) return val;
    if (val instanceof Date) return new Date(val.getTime());
    if (Array.isArray(val)) return val.map(clone);
    if (typeof val === "object") {
      const out = {};
      for (const [k, v] of Object.entries(val)) out[k] = clone(v);
      return out;
    }
    return val;
  }

  function docRef(path) {
    return {
      path,
      id: path.split("/").pop(),
      collection(name) {
        return colRef(`${path}/${name}`);
      },
      async get() {
        const exists = store.has(path);
        const data = exists ? clone(store.get(path)) : undefined;
        return { id: path.split("/").pop(), ref: docRef(path), exists, data: () => data };
      },
      async set(data) {
        store.set(path, clone(data));
      },
      async delete() {
        store.delete(path);
      },
    };
  }

  function colRef(colPath) {
    return {
      path: colPath,
      doc(id) {
        return docRef(`${colPath}/${id}`);
      },
      async get() {
        const prefix = `${colPath}/`;
        const docs = [];
        for (const [p, v] of store.entries()) {
          if (p.startsWith(prefix) && !p.slice(prefix.length).includes("/")) {
            const id = p.slice(prefix.length);
            const data = clone(v);
            docs.push({ id, ref: docRef(p), exists: true, data: () => data });
          }
        }
        return { docs, empty: docs.length === 0, size: docs.length };
      },
    };
  }

  return {
    store,
    collection: colRef,
    async runTransaction(fn) {
      const writes = [];
      const tx = {
        get: (ref) => ref.get(),
        set: (ref, data) => writes.push({ op: "set", path: ref.path, data: clone(data) }),
        delete: (ref) => writes.push({ op: "delete", path: ref.path }),
      };
      const res = await fn(tx);
      for (const w of writes) {
        if (w.op === "set") store.set(w.path, w.data);
        else store.delete(w.path);
      }
      return res;
    },
  };
}

test("Audit, dry-run, full existing-user migration, old-ID invalidation, idempotency, relationship preservation, and rollback", async () => {
  const db = createInMemoryFirestore();
  const createdAt = new Date("2025-02-01T10:00:00Z");

  // Seed existing Firebase Auth users:
  // - uid_alice: old legacy ID-A1B2C3
  // - uid_bob: old client-generated 8-digit handle "11223344" (must STILL get a brand-new 8-digit publicId!)
  // - uid_charlie: Firebase Auth account without Firestore profile yet
  const authUsers = [
    { uid: "uid_alice", email: "alice@example.com", displayName: "Alice Auth", photoURL: "https://ex.com/a.jpg" },
    { uid: "uid_bob", email: "bob@example.com", displayName: "Bob Auth", photoURL: "" },
    { uid: "uid_charlie", email: "charlie@example.com", displayName: "Charlie Auth", photoURL: "" },
  ];

  await db.collection("users").doc("uid_alice").set({
    userId: "uid_alice",
    handle: "ID-A1B2C3",
    displayName: "Alice Custom",
    chatPublicKey: "ALICE_ECDH_KEY",
    showOnlineStatus: true,
    createdAt,
    updatedAt: createdAt,
  });
  await db.collection("user_directory").doc("ID-A1B2C3").set({
    uid: "uid_alice",
    handle: "ID-A1B2C3",
    displayName: "Alice Custom",
    createdAt,
    updatedAt: createdAt,
  });
  await db.collection("account_id_aliases").doc("ID-OLD999").set({
    aliasId: "ID-OLD999",
    uid: "uid_alice",
    currentHandle: "11223344",
    createdAt,
  });

  await db.collection("users").doc("uid_bob").set({
    userId: "uid_bob",
    handle: "11223344",
    displayName: "Bob Custom",
    chatPublicKey: "BOB_ECDH_KEY",
    showOnlineStatus: false,
    createdAt,
    updatedAt: createdAt,
  });
  await db.collection("user_directory").doc("11223344").set({
    uid: "uid_bob",
    handle: "11223344",
    displayName: "Bob Custom",
    createdAt,
    updatedAt: createdAt,
  });

  // Existing UID-based relationships & chats that MUST remain 100% intact
  await db.collection("users").doc("uid_alice").collection("friends").doc("uid_bob").set({
    friendUid: "uid_bob",
    friendHandle: "11223344",
    friendName: "Bob Custom",
    customNickname: "Bestie",
    createdAt,
  });
  await db.collection("friend_chats").doc("uid_alice_uid_bob").collection("messages").doc("msg_1").set({
    senderUid: "uid_alice",
    recipientUid: "uid_bob",
    ciphertext: "ENCRYPTED_HISTORY",
    createdAt,
  });
  await db.collection("user_presence").doc("uid_bob").set({
    uid: "uid_bob",
    handle: "11223344",
    online: true,
    viewerUids: ["uid_bob", "uid_alice"],
    updatedAt: createdAt,
  });

  // 1. Pre-migration audit flags all unmigrated users, Auth-without-profile, and legacy collections
  const preAudit = await runAudit({ db, authUsers });
  assert.equal(preAudit.healthy, false);
  assert.equal(preAudit.issues.authUsersWithoutProfile.length, 1);
  assert.equal(preAudit.issues.unmigratedPreV2Users.length, 2);
  assert.equal(preAudit.issues.retiredLegacyDirectoryDocs.length, 2);
  assert.equal(preAudit.issues.retiredLegacyAliasDocs.length, 1);

  // 2. Dry-run produces full mapping report and performs ZERO mutations
  const snapshotBeforeDryRun = db.store.size;
  const dryRun = await runMigration({
    db,
    authUsers,
    apply: false,
    randomIntFn: (() => {
      const seq = [123, 456, 789];
      let i = 0;
      return () => seq[i++];
    })(),
  });
  assert.equal(dryRun.report.mode, "DRY_RUN");
  assert.equal(dryRun.report.mappings.length, 3);
  assert.equal(db.store.size, snapshotBeforeDryRun);
  assert.equal((await db.collection("publicUserIds").get()).size, 0);

  // 3. Apply without --confirm-migration is blocked
  await assert.rejects(() =>
    runMigration({ db, authUsers, apply: true, confirmMigration: false })
  );

  // 4. Apply with --confirm-migration assigns brand-new leading-zero 8-digit IDs to ALL 3 users
  const seq = [11223344, 501, 502, 503]; // first draw collides with Bob's old ID and must be skipped
  let idx = 0;
  const applied = await runMigration({
    db,
    authUsers,
    apply: true,
    confirmMigration: true,
    randomIntFn: () => seq[idx++],
  });

  assert.equal(applied.report.mode, "APPLIED");
  assert.equal(applied.report.postMigrationAudit.healthy, true);
  assert.equal(applied.report.postMigrationAudit.totalCriticalIssues, 0);

  const alice = (await db.collection("users").doc("uid_alice").get()).data();
  const bob = (await db.collection("users").doc("uid_bob").get()).data();
  const charlie = (await db.collection("users").doc("uid_charlie").get()).data();

  assert.equal(alice.uid, "uid_alice");
  assert.equal(isValidPublicId(alice.publicId), true);
  assert.equal(alice.publicId, "00000501");
  assert.equal(alice.displayName, "Alice Custom");
  assert.equal(alice.chatPublicKey, "ALICE_ECDH_KEY");
  assert.equal(alice.publicIdVersion, PUBLIC_ID_VERSION);

  assert.equal(bob.uid, "uid_bob");
  assert.notEqual(bob.publicId, "11223344"); // Bob MUST receive a brand-new 8-digit ID
  assert.equal(bob.publicId, "00000502");
  assert.equal(bob.displayName, "Bob Custom");
  assert.equal(bob.showOnlineStatus, false);

  assert.equal(charlie.uid, "uid_charlie");
  assert.equal(charlie.publicId, "00000503");
  assert.equal(charlie.email, "charlie@example.com");

  // Retired legacy collections cleaned up so old IDs no longer resolve
  assert.equal((await db.collection("user_directory").get()).size, 0);
  assert.equal((await db.collection("account_id_aliases").get()).size, 0);

  // Lookup by Bob's OLD ID "11223344" fails; lookup by NEW ID "00000502" resolves to uid_bob without email
  const oldLookup = await lookupUserByPublicId({ db, callerUid: "uid_alice", rawPublicId: "11223344" });
  assert.equal(oldLookup.found, false);
  const newLookup = await lookupUserByPublicId({ db, callerUid: "uid_alice", rawPublicId: "00000502" });
  assert.equal(newLookup.found, true);
  assert.equal(newLookup.user.uid, "uid_bob");
  assert.equal(Object.prototype.hasOwnProperty.call(newLookup.user, "email"), false);

  // Existing UID-based friendships, chat messages, and refreshed presence handle are preserved
  const friendDoc = (await db.collection("users").doc("uid_alice").collection("friends").doc("uid_bob").get()).data();
  assert.equal(friendDoc.friendUid, "uid_bob");
  assert.equal(friendDoc.customNickname, "Bestie");
  assert.equal(friendDoc.friendHandle, "00000502");
  const msgDoc = (
    await db.collection("friend_chats").doc("uid_alice_uid_bob").collection("messages").doc("msg_1").get()
  ).data();
  assert.equal(msgDoc.ciphertext, "ENCRYPTED_HISTORY");

  // 5. Idempotent re-run skips all already-migrated v2 users without changing their publicIds
  const rerun = await runMigration({
    db,
    authUsers,
    apply: true,
    confirmMigration: true,
    randomIntFn: () => 99999999,
  });
  assert.equal(rerun.report.summary.accountsAlreadyMigratedSkipped, 3);
  assert.equal(rerun.report.summary.accountsToMigrateOrCreate, 0);
  assert.equal((await db.collection("users").doc("uid_alice").get()).data().publicId, "00000501");

  // 6. Rollback dry-run & controlled apply restore exact pre-migration state while keeping chat history intact
  const rbDry = await runRollback({
    db,
    backupSnapshot: applied.backupSnapshot,
    apply: false,
  });
  assert.equal(rbDry.mode, "DRY_RUN");
  assert.equal(rbDry.removedPostMigrationPublicUserIds, 3);

  const rbApplied = await runRollback({
    db,
    backupSnapshot: applied.backupSnapshot,
    apply: true,
    confirmRollback: true,
  });
  assert.equal(rbApplied.mode, "APPLIED");
  assert.equal((await db.collection("publicUserIds").get()).size, 0);
  assert.equal((await db.collection("users").doc("uid_alice").get()).data().handle, "ID-A1B2C3");
  assert.equal((await db.collection("users").doc("uid_bob").get()).data().handle, "11223344");
  assert.equal((await db.collection("users").doc("uid_charlie").get()).exists, false);
  assert.equal((await db.collection("user_directory").doc("11223344").get()).exists, true);
  assert.equal(
    (await db.collection("friend_chats").doc("uid_alice_uid_bob").collection("messages").doc("msg_1").get()).exists,
    true
  );
});
