const { test } = require("node:test");
const assert = require("node:assert/strict");
const {
  PUBLIC_ID_VERSION,
  isValidPublicId,
  generateSecurePublicId,
  SlidingWindowRateLimiter,
  registerOrEnsurePublicId,
  lookupUserByPublicId,
  deleteAccountIdentity,
  createHttpHandlers,
} = require("../public_id_service");

/**
 * In-memory Firestore mock with strict optimistic-concurrency transaction semantics
 * so simultaneous registrations and collision retries are exercised deterministically.
 */
function createMockFirestore() {
  const store = new Map();
  let txLock = Promise.resolve();

  function clone(val) {
    if (val === null || val === undefined) return val;
    if (val instanceof Date) return new Date(val.getTime());
    if (Array.isArray(val)) return val.map(clone);
    if (typeof val === "object") {
      const out = {};
      for (const [k, v] of Object.entries(val)) {
        out[k] = clone(v);
      }
      return out;
    }
    return val;
  }

  function makeDocRef(path) {
    return {
      path,
      id: path.split("/").pop(),
      collection(subName) {
        return makeCollectionRef(`${path}/${subName}`);
      },
      async get() {
        const exists = store.has(path);
        const data = exists ? clone(store.get(path)) : undefined;
        return {
          id: path.split("/").pop(),
          ref: makeDocRef(path),
          exists,
          data: () => data,
        };
      },
      async set(data) {
        store.set(path, clone(data));
      },
      async delete() {
        store.delete(path);
      },
    };
  }

  function makeCollectionRef(colPath) {
    return {
      path: colPath,
      doc(docId) {
        return makeDocRef(`${colPath}/${docId}`);
      },
      async get() {
        const prefix = `${colPath}/`;
        const docs = [];
        for (const [p, v] of store.entries()) {
          if (p.startsWith(prefix) && !p.slice(prefix.length).includes("/")) {
            const id = p.slice(prefix.length);
            const data = clone(v);
            docs.push({
              id,
              ref: makeDocRef(p),
              exists: true,
              data: () => data,
            });
          }
        }
        return { docs, empty: docs.length === 0, size: docs.length };
      },
    };
  }

  return {
    store,
    collection(colName) {
      return makeCollectionRef(colName);
    },
    async runTransaction(updateFn) {
      // Serialize commits to model Firestore serializable transaction isolation
      let release;
      const prev = txLock;
      txLock = new Promise((r) => {
        release = r;
      });
      await prev;
      try {
        const stagedWrites = [];
        const tx = {
          async get(docRef) {
            return docRef.get();
          },
          set(docRef, data) {
            stagedWrites.push({ type: "set", path: docRef.path, data: clone(data) });
          },
          update(docRef, partial) {
            stagedWrites.push({ type: "update", path: docRef.path, data: clone(partial) });
          },
          delete(docRef) {
            stagedWrites.push({ type: "delete", path: docRef.path });
          },
        };
        const result = await updateFn(tx);
        for (const w of stagedWrites) {
          if (w.type === "set") {
            store.set(w.path, w.data);
          } else if (w.type === "update") {
            const cur = store.get(w.path) || {};
            store.set(w.path, { ...cur, ...w.data });
          } else if (w.type === "delete") {
            store.delete(w.path);
          }
        }
        return result;
      } finally {
        release();
      }
    },
  };
}

function createMockResponse() {
  return {
    statusCode: 200,
    headers: {},
    body: null,
    set(key, value) {
      this.headers[key.toLowerCase()] = value;
    },
    status(code) {
      this.statusCode = code;
      return this;
    },
    json(payload) {
      this.body = payload;
      return this;
    },
  };
}

test("isValidPublicId and generateSecurePublicId preserve leading zeros and reject legacy formats", () => {
  assert.equal(isValidPublicId("00000000"), true);
  assert.equal(isValidPublicId("00123456"), true);
  assert.equal(isValidPublicId("99999999"), true);
  assert.equal(isValidPublicId("ID-A1B2C3"), false);
  assert.equal(isValidPublicId("ID-12345678"), false);
  assert.equal(isValidPublicId("1234567"), false);
  assert.equal(isValidPublicId("123456789"), false);
  assert.equal(isValidPublicId("1234abcd"), false);

  assert.equal(generateSecurePublicId(() => 0), "00000000");
  assert.equal(generateSecurePublicId(() => 42), "00000042");
  assert.equal(generateSecurePublicId(() => 99999999), "99999999");
});

test("registerOrEnsurePublicId allocates leading-zero 8-digit ID, retries collisions, and is idempotent", async () => {
  const db = createMockFirestore();
  // Seed pre-existing collision on "00000001"
  await db.collection("publicUserIds").doc("00000001").set({
    uid: "other_uid",
    createdAt: new Date(),
  });

  const sequence = [1, 1, 7]; // collides twice on "00000001", succeeds on "00000007"
  let idx = 0;
  const randomIntFn = () => sequence[Math.min(idx++, sequence.length - 1)];

  const first = await registerOrEnsurePublicId({
    db,
    authUser: { uid: "uid_alice", email: "alice@example.com", name: "Alice" },
    profileHints: { chatPublicKey: "PUBKEY_A" },
    randomIntFn,
  });

  assert.equal(first.assignedNow, true);
  assert.equal(first.profile.uid, "uid_alice");
  assert.equal(first.profile.publicId, "00000007");
  assert.equal(first.profile.email, "alice@example.com");
  assert.equal(first.profile.publicIdVersion, PUBLIC_ID_VERSION);

  const indexDoc = await db.collection("publicUserIds").doc("00000007").get();
  assert.equal(indexDoc.exists, true);
  assert.equal(indexDoc.data().uid, "uid_alice");

  // Repeated call is idempotent and preserves "00000007"
  const second = await registerOrEnsurePublicId({
    db,
    authUser: { uid: "uid_alice", email: "alice@example.com", name: "Alice" },
    randomIntFn: () => 99999999,
  });
  assert.equal(second.assignedNow, false);
  assert.equal(second.profile.publicId, "00000007");
});

test("registerOrEnsurePublicId upgrades legacy pre-v2 user to brand-new 8-digit publicId and retires old user_directory doc", async () => {
  const db = createMockFirestore();
  const createdAt = new Date("2025-01-01T00:00:00Z");
  await db.collection("users").doc("uid_legacy").set({
    userId: "uid_legacy",
    handle: "12345678",
    displayName: "Legacy User",
    chatPublicKey: "LEGACY_KEY",
    showOnlineStatus: false,
    createdAt,
    updatedAt: createdAt,
  });
  await db.collection("user_directory").doc("12345678").set({
    uid: "uid_legacy",
    handle: "12345678",
    displayName: "Legacy User",
    createdAt,
    updatedAt: createdAt,
  });

  // First random draws old ID 12345678 -> must skip and draw 00555666 instead
  const draws = [12345678, 555666];
  let idx = 0;
  const res = await registerOrEnsurePublicId({
    db,
    authUser: { uid: "uid_legacy", email: "legacy@example.com", name: "Ignored Name" },
    randomIntFn: () => draws[Math.min(idx++, draws.length - 1)],
  });

  assert.equal(res.assignedNow, true);
  assert.equal(res.migratedFromOldId, "12345678");
  assert.equal(res.profile.uid, "uid_legacy");
  assert.equal(res.profile.publicId, "00555666");
  assert.equal(res.profile.displayName, "Legacy User");
  assert.equal(res.profile.chatPublicKey, "LEGACY_KEY");
  assert.equal(res.profile.showOnlineStatus, false);

  // Old user_directory entry deleted and new publicUserIds mapping created
  assert.equal((await db.collection("user_directory").doc("12345678").get()).exists, false);
  assert.equal((await db.collection("publicUserIds").doc("00555666").get()).data().uid, "uid_legacy");
});

test("Simultaneous concurrent registrations allocate distinct 8-digit publicIds with zero duplicates", async () => {
  const db = createMockFirestore();
  // All 10 users initially draw colliding IDs, then diverge
  let counter = 0;
  const sharedPool = [100, 100, 100, 101, 101, 102, 103, 104, 105, 106, 107, 108, 109, 110, 111];
  const randomIntFn = () => sharedPool[counter++ % sharedPool.length];

  const uids = Array.from({ length: 10 }, (_, i) => `uid_concurrent_${i}`);
  const results = await Promise.all(
    uids.map((uid) =>
      registerOrEnsurePublicId({
        db,
        authUser: { uid, email: `${uid}@example.com`, name: `User ${uid}` },
        randomIntFn,
      })
    )
  );

  const publicIds = results.map((r) => r.profile.publicId);
  assert.equal(new Set(publicIds).size, 10);
  for (const r of results) {
    assert.equal(isValidPublicId(r.profile.publicId), true);
    const idxDoc = await db.collection("publicUserIds").doc(r.profile.publicId).get();
    assert.equal(idxDoc.data().uid, r.profile.uid);
  }
});

test("lookupUserByPublicId returns only non-PII fields, enforces blocks/visibility/rate-limit, and rejects old formats", async () => {
  const db = createMockFirestore();
  await registerOrEnsurePublicId({
    db,
    authUser: { uid: "uid_alice", email: "secret-alice@example.com", name: "Alice" },
    profileHints: { chatPublicKey: "ALICE_KEY" },
    randomIntFn: () => 420012,
  });

  // Invalid / legacy format rejected with 400
  await assert.rejects(
    () => lookupUserByPublicId({ db, callerUid: "uid_bob", rawPublicId: "ID-A1B2C3" }),
    (err) => err.statusCode === 400 && err.code === "INVALID_PUBLIC_ID"
  );

  // Valid lookup succeeds and omits private email
  const found = await lookupUserByPublicId({
    db,
    callerUid: "uid_bob",
    rawPublicId: "00420012",
  });
  assert.equal(found.found, true);
  assert.equal(found.user.uid, "uid_alice");
  assert.equal(found.user.publicId, "00420012");
  assert.equal(found.user.displayName, "Alice");
  assert.equal(found.user.chatPublicKey, "ALICE_KEY");
  assert.equal(Object.prototype.hasOwnProperty.call(found.user, "email"), false);

  // Profile visibility MUTUAL_FRIENDS blocks non-friends
  await db
    .collection("users")
    .doc("uid_alice")
    .collection("account_preferences")
    .doc("primary")
    .set({ profileVisibility: "MUTUAL_FRIENDS" });
  const hiddenByPrivacy = await lookupUserByPublicId({
    db,
    callerUid: "uid_bob",
    rawPublicId: "00420012",
  });
  assert.equal(hiddenByPrivacy.found, false);

  // Adding mutual friendship restores visibility
  await db.collection("users").doc("uid_alice").collection("friends").doc("uid_bob").set({ friendUid: "uid_bob" });
  await db.collection("users").doc("uid_bob").collection("friends").doc("uid_alice").set({ friendUid: "uid_alice" });
  const visibleToMutual = await lookupUserByPublicId({
    db,
    callerUid: "uid_bob",
    rawPublicId: "00420012",
  });
  assert.equal(visibleToMutual.found, true);

  // Blocking hides profile
  await db.collection("users").doc("uid_alice").collection("blocked_users").doc("uid_bob").set({ blockedUid: "uid_bob" });
  const hiddenByBlock = await lookupUserByPublicId({
    db,
    callerUid: "uid_bob",
    rawPublicId: "00420012",
  });
  assert.equal(hiddenByBlock.found, false);

  // Rate limiting triggers 429 after maxRequests
  const limiter = new SlidingWindowRateLimiter({ windowMs: 60_000, maxRequests: 2 });
  await lookupUserByPublicId({ db, callerUid: "uid_rate", rawPublicId: "00420012", rateLimiter: limiter });
  await lookupUserByPublicId({ db, callerUid: "uid_rate", rawPublicId: "00420012", rateLimiter: limiter });
  await assert.rejects(
    () => lookupUserByPublicId({ db, callerUid: "uid_rate", rawPublicId: "00420012", rateLimiter: limiter }),
    (err) => err.statusCode === 429 && err.code === "RATE_LIMITED"
  );
});

test("HTTP handlers verify Firebase ID tokens, reject client-supplied publicId, and support atomic account deletion", async () => {
  const db = createMockFirestore();
  const auth = {
    async verifyIdToken(token) {
      if (token === "valid_alice_token") {
        return { uid: "uid_alice", email: "alice@example.com", name: "Alice" };
      }
      throw new Error("Invalid token");
    },
  };
  const handlers = createHttpHandlers({
    db,
    auth,
    randomIntFn: () => 880011,
  });

  // 1. Unauthenticated request returns 401
  const resUnauth = createMockResponse();
  await handlers.handleRegisterPublicIdHttp({ method: "POST", headers: {}, body: {} }, resUnauth);
  assert.equal(resUnauth.statusCode, 401);
  assert.equal(resUnauth.headers["cache-control"], "no-store");

  // 2. Client attempting to specify custom publicId returns 400
  const resTamper = createMockResponse();
  await handlers.handleRegisterPublicIdHttp(
    {
      method: "POST",
      headers: { authorization: "Bearer valid_alice_token" },
      body: { publicId: "99999999" },
    },
    resTamper
  );
  assert.equal(resTamper.statusCode, 400);
  assert.equal(resTamper.body.error.code, "CLIENT_PUBLIC_ID_FORBIDDEN");

  // 3. Legitimate registration succeeds and assigns server-generated 8-digit ID
  const resReg = createMockResponse();
  await handlers.handleRegisterPublicIdHttp(
    {
      method: "POST",
      headers: { authorization: "Bearer valid_alice_token" },
      body: { displayName: "Alice" },
    },
    resReg
  );
  assert.equal(resReg.statusCode, 200);
  assert.equal(resReg.body.profile.publicId, "00880011");

  // 4. Lookup over HTTP returns public user without email
  const resLookup = createMockResponse();
  await handlers.handleLookupPublicIdHttp(
    {
      method: "GET",
      headers: { authorization: "Bearer valid_alice_token" },
      query: { publicId: "00880011" },
    },
    resLookup
  );
  assert.equal(resLookup.statusCode, 200);
  assert.equal(resLookup.body.found, true);
  assert.equal(resLookup.body.user.publicId, "00880011");
  assert.equal(Object.prototype.hasOwnProperty.call(resLookup.body.user, "email"), false);

  // 5. Account identity deletion removes users/{uid} and publicUserIds/{publicId}
  const resDel = createMockResponse();
  await handlers.handleDeleteAccountIdentityHttp(
    {
      method: "POST",
      headers: { authorization: "Bearer valid_alice_token" },
      body: {},
    },
    resDel
  );
  assert.equal(resDel.statusCode, 200);
  assert.equal(resDel.body.releasedPublicId, "00880011");
  assert.equal((await db.collection("users").doc("uid_alice").get()).exists, false);
  assert.equal((await db.collection("publicUserIds").doc("00880011").get()).exists, false);

  // Helper direct invocation also works cleanly on already-deleted account
  const resDel2 = await deleteAccountIdentity({ db, callerUid: "uid_alice" });
  assert.equal(resDel2.releasedPublicId, null);
});
