const { test } = require("node:test");
const assert = require("node:assert/strict");
const {
  generateSecureAccountId,
  isValidEightDigitId,
  allocateAccountIdForUid,
  migrateAccountToFreshId,
  syncUserProfileToDirectory,
} = require("../accountIdService");
const { runReadOnlyAudit } = require("../../scripts/audit_account_ids");
const { runMigration } = require("../../scripts/migrate_account_ids");

const SERVER_TS_SENTINEL = { __type: "serverTimestamp" };
const DELETE_SENTINEL = { __type: "deleteField" };
const FakeFieldValue = {
  serverTimestamp: () => SERVER_TS_SENTINEL,
  delete: () => DELETE_SENTINEL,
};

/**
 * Serialized in-memory Firestore double implementing true atomic transaction isolation,
 * collection/subcollection reads, where("field", "==", val), and WriteBatch commits.
 */
class InMemoryFirestore {
  constructor() {
    this.store = new Map(); // path -> cloned plain object
    this._txQueue = Promise.resolve();
  }

  _clone(obj) {
    if (obj === null || obj === undefined) return obj;
    if (obj instanceof Date) return new Date(obj.getTime());
    if (Array.isArray(obj)) return obj.map((v) => this._clone(v));
    if (typeof obj === "object") {
      const out = {};
      for (const [k, v] of Object.entries(obj)) {
        out[k] = this._clone(v);
      }
      return out;
    }
    return obj;
  }

  _materialize(data) {
    const out = {};
    for (const [k, v] of Object.entries(data)) {
      if (v === DELETE_SENTINEL) continue;
      out[k] = v === SERVER_TS_SENTINEL ? new Date() : this._clone(v);
    }
    return out;
  }

  _applyUpdate(existing, patch) {
    const next = this._clone(existing);
    for (const [k, v] of Object.entries(patch)) {
      if (v === DELETE_SENTINEL) {
        delete next[k];
      } else if (v === SERVER_TS_SENTINEL) {
        next[k] = new Date();
      } else {
        next[k] = this._clone(v);
      }
    }
    return next;
  }

  _docSnapshot(path) {
    const exists = this.store.has(path);
    const id = path.split("/").pop();
    const raw = exists ? this._clone(this.store.get(path)) : undefined;
    return {
      id,
      exists,
      ref: this._docRef(path),
      data: () => (exists ? this._clone(raw) : undefined),
      get: (field) => (exists ? raw[field] : undefined),
    };
  }

  _docRef(path) {
    const db = this;
    return {
      path,
      id: path.split("/").pop(),
      collection(subName) {
        return db._colRef(`${path}/${subName}`);
      },
      async get() {
        return db._docSnapshot(path);
      },
      async set(data) {
        db.store.set(path, db._materialize(data));
      },
      async update(patch) {
        if (!db.store.has(path)) throw new Error(`Document not found: ${path}`);
        db.store.set(path, db._applyUpdate(db.store.get(path), patch));
      },
      async delete() {
        db.store.delete(path);
      },
    };
  }

  _colRef(colPath, filters = [], limitCount = null) {
    const db = this;
    return {
      path: colPath,
      doc(id) {
        return db._docRef(`${colPath}/${id}`);
      },
      where(field, op, value) {
        return db._colRef(colPath, [...filters, { field, op, value }], limitCount);
      },
      limit(n) {
        return db._colRef(colPath, filters, n);
      },
      async get() {
        const prefix = `${colPath}/`;
        const docs = [];
        for (const key of db.store.keys()) {
          if (!key.startsWith(prefix)) continue;
          const rest = key.slice(prefix.length);
          if (rest.includes("/")) continue; // direct children only
          const snap = db._docSnapshot(key);
          const data = snap.data();
          const matches = filters.every((f) => f.op === "==" && data[f.field] === f.value);
          if (matches) docs.push(snap);
        }
        const limited = limitCount !== null ? docs.slice(0, limitCount) : docs;
        return {
          docs: limited,
          size: limited.length,
          empty: limited.length === 0,
          forEach: (fn) => limited.forEach(fn),
        };
      },
    };
  }

  collection(name) {
    return this._colRef(name);
  }

  batch() {
    const ops = [];
    const db = this;
    return {
      set(ref, data) {
        ops.push({ type: "set", ref, data });
      },
      update(ref, patch) {
        ops.push({ type: "update", ref, patch });
      },
      delete(ref) {
        ops.push({ type: "delete", ref });
      },
      async commit() {
        for (const op of ops) {
          if (op.type === "set") db.store.set(op.ref.path, db._materialize(op.data));
          else if (op.type === "update") {
            if (!db.store.has(op.ref.path)) throw new Error(`Missing doc ${op.ref.path}`);
            db.store.set(op.ref.path, db._applyUpdate(db.store.get(op.ref.path), op.patch));
          } else if (op.type === "delete") {
            db.store.delete(op.ref.path);
          }
        }
      },
    };
  }

  runTransaction(fn) {
    // Serialize transactions just like Firestore's optimistic concurrency control
    const run = async () => {
      const staged = [];
      let wrote = false;
      const tx = {
        get: async (ref) => {
          if (wrote) {
            throw new Error("Firestore transactions require all reads to be executed before all writes.");
          }
          return this._docSnapshot(ref.path);
        },
        set: (ref, data) => {
          wrote = true;
          staged.push({ type: "set", ref, data });
        },
        update: (ref, patch) => {
          wrote = true;
          staged.push({ type: "update", ref, patch });
        },
        delete: (ref) => {
          wrote = true;
          staged.push({ type: "delete", ref });
        },
      };

      const result = await fn(tx);
      for (const op of staged) {
        if (op.type === "set") this.store.set(op.ref.path, this._materialize(op.data));
        else if (op.type === "update") {
          if (!this.store.has(op.ref.path)) throw new Error(`Missing doc ${op.ref.path}`);
          this.store.set(op.ref.path, this._applyUpdate(this.store.get(op.ref.path), op.patch));
        } else if (op.type === "delete") {
          this.store.delete(op.ref.path);
        }
      }
      return result;
    };

    const next = this._txQueue.then(run, run);
    this._txQueue = next.then(() => {}, () => {});
    return next;
  }
}

test("1. New account registration allocates unique 8-digit string ID and writes users + user_directory atomically", async () => {
  const db = new InMemoryFirestore();
  const res = await allocateAccountIdForUid({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_alice",
    displayNameHint: "Alice",
    chatPublicKey: "PUBKEY_ALICE",
    generateId: () => "48291034",
  });

  assert.equal(res.uid, "uid_alice");
  assert.equal(res.handle, "48291034");
  assert.equal(res.newlyAllocated, true);
  assert.equal(isValidEightDigitId(res.handle), true);

  const userDoc = (await db.collection("users").doc("uid_alice").get()).data();
  const dirDoc = (await db.collection("user_directory").doc("48291034").get()).data();
  assert.equal(userDoc.userId, "uid_alice");
  assert.equal(userDoc.handle, "48291034");
  assert.equal(dirDoc.uid, "uid_alice");
  assert.equal(dirDoc.handle, "48291034");
  assert.equal(dirDoc.chatPublicKey, "PUBKEY_ALICE");
});

test("2. Multiple simultaneous registrations: same UID gets one ID; distinct UIDs never collide", async () => {
  const db = new InMemoryFirestore();
  const pool = ["00112233", "00112233", "44556677", "88990011"];
  let idx = 0;
  const gen = () => pool[idx++ % pool.length];

  const [same1, same2, other1, other2] = await Promise.all([
    allocateAccountIdForUid({ db, FieldValue: FakeFieldValue, uid: "uid_same", generateId: gen }),
    allocateAccountIdForUid({ db, FieldValue: FakeFieldValue, uid: "uid_same", generateId: gen }),
    allocateAccountIdForUid({ db, FieldValue: FakeFieldValue, uid: "uid_other_1", generateId: gen }),
    allocateAccountIdForUid({ db, FieldValue: FakeFieldValue, uid: "uid_other_2", generateId: gen }),
  ]);

  assert.equal(same1.handle, same2.handle);
  assert.equal(same1.newlyAllocated, true);
  assert.equal(same2.newlyAllocated, false);

  const distinctHandles = new Set([same1.handle, other1.handle, other2.handle]);
  assert.equal(distinctHandles.size, 3);

  const allDirs = await db.collection("user_directory").get();
  assert.equal(allDirs.size, 3);
});

test("3. Duplicate ID collision retries safely and exhausts cleanly when retries run out", async () => {
  const db = new InMemoryFirestore();
  await allocateAccountIdForUid({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_existing",
    generateId: () => "12345678",
  });

  const seq = ["12345678", "12345678", "00998877"];
  let i = 0;
  const bob = await allocateAccountIdForUid({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_bob",
    generateId: () => seq[i++],
  });
  assert.equal(bob.handle, "00998877");

  await assert.rejects(
    () =>
      allocateAccountIdForUid({
        db,
        FieldValue: FakeFieldValue,
        uid: "uid_charlie",
        generateId: () => "12345678",
        maxAttempts: 5,
      }),
    (err) => err.code === "resource-exhausted"
  );
});

test("4. Leading-zero IDs (including 00000000 and 00042198) are generated and preserved as strings", async () => {
  assert.equal(generateSecureAccountId(() => 0), "00000000");
  assert.equal(generateSecureAccountId(() => 42198), "00042198");
  assert.equal(generateSecureAccountId(() => 99_999_999), "99999999");

  const db = new InMemoryFirestore();
  const res = await allocateAccountIdForUid({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_zero_prefix",
    generateId: () => "00042198",
  });
  assert.equal(typeof res.handle, "string");
  assert.equal(res.handle, "00042198");
  assert.equal(res.handle.length, 8);
});

test("5 & 6. Normal login and repeated allocation requests preserve existing valid numeric ID without regenerating", async () => {
  const db = new InMemoryFirestore();
  const first = await allocateAccountIdForUid({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_alice",
    displayNameHint: "Alice",
    generateId: () => "05120984",
  });

  let generatorCalled = false;
  const second = await allocateAccountIdForUid({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_alice",
    displayNameHint: "Alice",
    generateId: () => {
      generatorCalled = true;
      return "99999999";
    },
  });

  assert.equal(second.handle, first.handle);
  assert.equal(second.newlyAllocated, false);
  assert.equal(generatorCalled, false);
  assert.equal((await db.collection("user_directory").get()).size, 1);
});

test("7. Missing user_directory record for existing valid numeric ID is repaired in place without rotating ID", async () => {
  const db = new InMemoryFirestore();
  await db.collection("users").doc("uid_orphan").set({
    userId: "uid_orphan",
    handle: "00771234",
    displayName: "Orphaned User",
    createdAt: new Date(),
    updatedAt: new Date(),
  });

  const repaired = await allocateAccountIdForUid({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_orphan",
    generateId: () => "88888888",
  });

  assert.equal(repaired.handle, "00771234");
  assert.equal(repaired.newlyAllocated, false);
  assert.equal(repaired.repairedDirectory, true);
  assert.equal((await db.collection("user_directory").doc("00771234").get()).data().uid, "uid_orphan");
});

test("8. Unmigrated legacy account (ID-A1B2C3) migrates cleanly with generic temporary alias and preserved UID/data", async () => {
  const db = new InMemoryFirestore();
  await db.collection("users").doc("uid_legacy").set({
    userId: "uid_legacy",
    handle: "ID-A1B2C3",
    displayName: "Legacy User",
    chatPublicKey: "LEGACY_PUBKEY",
    showOnlineStatus: false,
    avatarBase64: "OLD_B64",
    createdAt: new Date(1700000000000),
    updatedAt: new Date(1700000000000),
  });
  await db.collection("user_directory").doc("ID-A1B2C3").set({
    uid: "uid_legacy",
    handle: "ID-A1B2C3",
    displayName: "Legacy User",
    createdAt: new Date(1700000000000),
    updatedAt: new Date(1700000000000),
  });
  await db.collection("users").doc("uid_legacy").collection("friends").doc("uid_friend").set({
    friendUid: "uid_friend",
    friendHandle: "11223344",
    friendName: "Friend",
  });

  const nowMs = 1_800_000_000_000;
  const migrated = await allocateAccountIdForUid({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_legacy",
    nowMs,
    generateId: () => "04918273",
  });

  assert.equal(migrated.uid, "uid_legacy");
  assert.equal(migrated.handle, "04918273");
  assert.equal(migrated.migratedFromHandle, "ID-A1B2C3");
  assert.equal(migrated.showOnlineStatus, false);

  // Old directory deleted, new directory created, generic compatibility alias created
  assert.equal((await db.collection("user_directory").doc("ID-A1B2C3").get()).exists, false);
  assert.equal((await db.collection("user_directory").doc("04918273").get()).data().uid, "uid_legacy");
  const alias = (await db.collection("account_id_aliases").doc("ID-A1B2C3").get()).data();
  assert.equal(alias.uid, "uid_legacy");
  assert.equal(alias.currentHandle, "04918273");
  assert.ok(alias.expiresAtMillis > nowMs);

  // Legacy avatar stripped; UID-keyed subcollections completely preserved
  const updatedUser = (await db.collection("users").doc("uid_legacy").get()).data();
  assert.equal("avatarBase64" in updatedUser, false);
  assert.equal(
    (await db.collection("users").doc("uid_legacy").collection("friends").doc("uid_friend").get()).exists,
    true
  );
});

test("9. Controlled one-time migration of 00000000 account assigns normal random 8-digit ID, preserves UID & all data, and creates generic temporary aliases", async () => {
  const db = new InMemoryFirestore();
  const personalUid = "uid_personal_permanent";
  await db.collection("users").doc(personalUid).set({
    userId: personalUid,
    handle: "00000000",
    displayName: "Deepak",
    chatPublicKey: "PERSONAL_PUBKEY",
    showOnlineStatus: true,
    createdAt: new Date(1700000000000),
    updatedAt: new Date(1700000000000),
  });
  await db.collection("user_directory").doc("00000000").set({
    uid: personalUid,
    handle: "00000000",
    displayName: "Deepak",
    chatPublicKey: "PERSONAL_PUBKEY",
    createdAt: new Date(1700000000000),
    updatedAt: new Date(1700000000000),
  });
  await db.collection("user_presence").doc(personalUid).set({
    uid: personalUid,
    handle: "00000000",
    online: true,
    showOnlineStatus: true,
    lastSeenMillis: 1700000000000,
    viewerUids: [personalUid, "uid_friend"],
  });
  await db.collection("users").doc(personalUid).collection("vault_config").doc("primary").set({
    wrappedMaster: "VAULT_BLOB",
  });
  await db.collection("users").doc(personalUid).collection("friends").doc("uid_friend").set({
    friendUid: "uid_friend",
    friendHandle: "22334455",
    friendName: "Friend",
  });

  // Read-only audit detects the 00000000 account before migration
  const auditBefore = await runReadOnlyAudit(db);
  assert.equal(auditBefore.summary.accountsUsing00000000, 1);

  // Dry-run makes zero modifications
  const dryRun = await runMigration(db, {
    apply: false,
    handle: "00000000",
    alsoAliases: ["ID-E6DP7X"],
    aliasTtlDays: 90,
  });
  assert.equal(dryRun.dryRun, true);
  assert.equal((await db.collection("users").doc(personalUid).get()).data().handle, "00000000");

  // Controlled one-time migration assigns normal random 8-digit ID (rejecting 00000000 self-reuse)
  const seq = ["00000000", "07391824"];
  let i = 0;
  const migrated = await migrateAccountToFreshId({
    db,
    FieldValue: FakeFieldValue,
    uid: personalUid,
    additionalLegacyAliases: ["ID-E6DP7X"],
    nowMs: 1_800_000_000_000,
    generateId: () => seq[i++],
  });

  assert.equal(migrated.uid, personalUid);
  assert.equal(migrated.previousHandle, "00000000");
  assert.equal(migrated.newHandle, "07391824");
  assert.deepEqual(migrated.createdAliases.sort(), ["00000000", "ID-E6DP7X"]);

  // Verify permanent UID, profile, vault_config, friends, and live presence are preserved
  assert.equal((await db.collection("users").doc(personalUid).get()).data().handle, "07391824");
  assert.equal((await db.collection("user_directory").doc("00000000").get()).exists, false);
  assert.equal((await db.collection("user_directory").doc("07391824").get()).data().uid, personalUid);
  assert.equal((await db.collection("user_presence").doc(personalUid).get()).data().handle, "07391824");
  assert.equal(
    (await db.collection("users").doc(personalUid).collection("vault_config").doc("primary").get()).data()
      .wrappedMaster,
    "VAULT_BLOB"
  );
  assert.equal(
    (await db.collection("users").doc(personalUid).collection("friends").doc("uid_friend").get()).exists,
    true
  );

  // Verify active temporary alias blocks new users from receiving 00000000 while alias is active
  const newUserSeq = ["00000000", "65432109"];
  let j = 0;
  const newUser = await allocateAccountIdForUid({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_newcomer",
    nowMs: 1_800_000_000_100,
    generateId: () => newUserSeq[j++],
  });
  assert.equal(newUser.handle, "65432109");

  // Once the temporary alias expires, 00000000 becomes a normal allocatable 8-digit ID with no special reservation
  const futureMs = migrated.expiresAtMillis + 1000;
  const laterUser = await allocateAccountIdForUid({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_later",
    nowMs: futureMs,
    generateId: () => "00000000",
  });
  assert.equal(laterUser.handle, "00000000");
  assert.equal((await db.collection("account_id_aliases").doc("00000000").get()).exists, false);
});

test("10. Unauthenticated UID rejection & profile-to-directory sync + deletion cleanup", async () => {
  const db = new InMemoryFirestore();
  await assert.rejects(
    () => allocateAccountIdForUid({ db, FieldValue: FakeFieldValue, uid: "" }),
    (err) => err.code === "unauthenticated"
  );

  await allocateAccountIdForUid({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_sync",
    displayNameHint: "Initial",
    generateId: () => "01928374",
  });
  await db.collection("account_id_aliases").doc("ID-OLD999").set({
    aliasId: "ID-OLD999",
    uid: "uid_sync",
    currentHandle: "01928374",
    expiresAtMillis: 0,
  });

  // Update displayName/chatPublicKey -> mirrored to user_directory
  await syncUserProfileToDirectory({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_sync",
    beforeData: { handle: "01928374", displayName: "Initial" },
    afterData: { handle: "01928374", displayName: "Renamed", chatPublicKey: "NEW_KEY" },
  });
  const dirAfterUpdate = (await db.collection("user_directory").doc("01928374").get()).data();
  assert.equal(dirAfterUpdate.displayName, "Renamed");
  assert.equal(dirAfterUpdate.chatPublicKey, "NEW_KEY");

  // Delete users/{uid} -> cleans up user_directory + aliases owned by uid
  await syncUserProfileToDirectory({
    db,
    FieldValue: FakeFieldValue,
    uid: "uid_sync",
    beforeData: { handle: "01928374", displayName: "Renamed" },
    afterData: null,
  });
  assert.equal((await db.collection("user_directory").doc("01928374").get()).exists, false);
  assert.equal((await db.collection("account_id_aliases").doc("ID-OLD999").get()).exists, false);
});

test("11. Read-only audit detects duplicates, multiple directory entries, orphans, missing dirs, and stale contacts/requests", async () => {
  const db = new InMemoryFirestore();
  await db.collection("users").doc("u1").set({ userId: "u1", handle: "11111111", displayName: "U1" });
  await db.collection("users").doc("u2").set({ userId: "u2", handle: "11111111", displayName: "U2" }); // duplicate
  await db.collection("users").doc("u3").set({ userId: "u3", handle: "ID-LEGACY", displayName: "U3" });
  await db.collection("users").doc("u4").set({ userId: "u4", handle: "00445566", displayName: "U4" }); // missing dir

  await db.collection("user_directory").doc("11111111").set({ uid: "u1", handle: "11111111", displayName: "U1" });
  await db.collection("user_directory").doc("22222222").set({ uid: "u1", handle: "22222222", displayName: "U1 stale" }); // 2nd dir for u1
  await db.collection("user_directory").doc("99999999").set({ uid: "u_deleted", handle: "99999999", displayName: "Ghost" }); // orphan

  await db.collection("users").doc("u1").collection("friends").doc("u4").set({
    friendUid: "u4",
    friendHandle: "ID-OLD444",
    friendName: "U4",
  });
  await db.collection("users").doc("u1").collection("blocked_users").doc("u4").set({
    blockedUid: "u4",
    blockedHandle: "ID-OLD444",
    blockedName: "U4",
  });
  await db.collection("friend_requests").doc("u1_u4").set({
    fromUid: "u1",
    fromHandle: "11111111",
    toUid: "u4",
    toHandle: "ID-OLD444",
    status: "PENDING",
  });

  const report = await runReadOnlyAudit(db);
  assert.equal(report.summary.totalAccounts, 4);
  assert.equal(report.summary.numericAccountIds, 3);
  assert.equal(report.summary.leadingZeroAccountIds, 1);
  assert.equal(report.summary.legacyAlphabeticAccountIds, 1);
  assert.equal(report.summary.duplicateAccountIds, 1);
  assert.equal(report.summary.multipleDirectoryRecordsPerUid, 1);
  assert.equal(report.summary.orphanedDirectoryRecords, 2);
  assert.equal(report.summary.missingDirectoryRecords, 2);
  assert.equal(report.summary.staleFriendContacts, 1);
  assert.equal(report.summary.staleBlockedUsers, 1);
  assert.equal(report.summary.staleFriendRequests, 1);
});
