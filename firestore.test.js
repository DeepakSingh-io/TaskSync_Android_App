const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";
const CHARLIE_UID = "charlie_789";
const ALICE_HANDLE = "00123456";
const BOB_HANDLE = "87654321";
const LEADING_ZERO_HANDLE = "00000000";
const ALICE_LEGACY_HANDLE = "ID-A1B2C3";
const BOB_LEGACY_HANDLE = "ID-87654321";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validTaskPayload(overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    title: "Draft quarterly sync roadmap",
    description: "Ensure offline caching works cleanly across devices.",
    completed: false,
    priority: "HIGH",
    projectId: "",
    tags: ["planning", "sync"],
    checklist: ["0|Review offline queue", "1|Verify conflict behavior"],
    sortOrder: 1,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validProjectPayload(overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    name: "Product Launch",
    colorKey: "TEAL",
    iconKey: "WORK",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated user: denied all reads and writes across all collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  await assertFails(unauthDb.collection(`users/${ALICE_UID}/tasks`).get());
  await assertFails(unauthDb.collection("user_directory").doc(ALICE_HANDLE).get());
  await assertFails(unauthDb.collection("friend_requests").where("toUid", "==", ALICE_UID).get());
  await assertFails(unauthDb.collection("shared_items").where("recipientUid", "==", ALICE_UID).get());
});

test("Drive-backed collections (tasks, projects): server create/update denied, owner legacy read/delete allowed, cross-user denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Server writes to tasks and projects MUST FAIL even for owner
  await assertFails(aliceDb.collection(`users/${ALICE_UID}/tasks`).doc("task_1").set(validTaskPayload()));
  await assertFails(aliceDb.collection(`users/${ALICE_UID}/projects`).doc("proj_1").set(validProjectPayload()));

  // Seed legacy server documents to verify one-time owner migration & purge works
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection(`users/${ALICE_UID}/tasks`).doc("legacy_task_1").set(validTaskPayload());
    await db.collection(`users/${ALICE_UID}/projects`).doc("legacy_proj_1").set(validProjectPayload());
  });

  // Owner cannot update legacy docs, only read/list/delete for purge
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/tasks`).doc("legacy_task_1").update({ completed: true })
  );
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/projects`).doc("legacy_proj_1").update({ name: "Renamed" })
  );

  // Cross-user read & delete MUST FAIL
  await assertFails(bobDb.collection(`users/${ALICE_UID}/tasks`).doc("legacy_task_1").get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/projects`).doc("legacy_proj_1").get());

  // Owner CAN list, read, and delete legacy docs to purge them from server
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/tasks`).get());
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/tasks`).doc("legacy_task_1").delete());
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/projects`).get());
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/projects`).doc("legacy_proj_1").delete());
});

test("Server-Persisted User Contacts (users/{uid}/friends): owner CRUD allowed, self-add & avatarBase64 denied, cross-user denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Self-add MUST FAIL
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/friends`).doc(ALICE_UID).set({
      friendUid: ALICE_UID,
      friendHandle: ALICE_HANDLE,
      friendName: "Alice",
      createdAt: now,
    })
  );

  // Storing avatarBase64 on contact MUST FAIL
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).set({
      friendUid: BOB_UID,
      friendHandle: BOB_HANDLE,
      friendName: "Bob",
      avatarBase64: "AQIDBA==",
      createdAt: now,
    })
  );

  // Owner CAN create contact on server with valid 8-digit publicId (or empty handle)
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).set({
      friendUid: BOB_UID,
      friendHandle: BOB_HANDLE,
      friendName: "Bob",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Legacy handle format (ID-87654321) MUST FAIL on new friend record
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/friends`).doc(CHARLIE_UID).set({
      friendUid: CHARLIE_UID,
      friendHandle: BOB_LEGACY_HANDLE,
      friendName: "Charlie",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Owner CAN list, read, update nickname & 8-digit handle (preserving createdAt)
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/friends`).get());
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).get());
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).update({
      friendHandle: LEADING_ZERO_HANDLE,
      customNickname: "Bobby",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Mutating immutable createdAt MUST FAIL
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Cross-user read, write, update, delete MUST FAIL
  await assertFails(bobDb.collection(`users/${ALICE_UID}/friends`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).get());
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/friends`).doc(CHARLIE_UID).set({
      friendUid: CHARLIE_UID,
      friendHandle: "55443322",
      friendName: "Charlie",
      createdAt: now,
    })
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).update({
      customNickname: "Hacked",
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(bobDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).delete());

  // Owner CAN delete contact from server
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).delete());
});

test("Atomic 8-Digit Public ID Architecture: paired creation, one-time legacy migration, immutability lock, leading zeros preserved, retired legacy collections locked, PII isolated", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 2000);

  // 1. Orphan writes (creating publicUserIds without users/{uid}, or users/{uid} without publicUserIds) MUST FAIL
  await assertFails(
    aliceDb.collection("publicUserIds").doc(ALICE_HANDLE).set({
      uid: ALICE_UID,
      publicId: ALICE_HANDLE,
      username: "alice",
      displayName: "Alice",
      photoUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      publicId: ALICE_HANDLE,
      username: "alice",
      displayName: "Alice",
      email: "alice@example.com",
      photoUrl: "",
      publicIdVersion: 2,
      showOnlineStatus: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // 2. Atomic paired transaction creating users/{uid} + publicUserIds/{8-digit} SUCCEEDS (including leading zeros)
  await assertSucceeds(
    aliceDb.runTransaction(async (tx) => {
      tx.set(aliceDb.collection("publicUserIds").doc(ALICE_HANDLE), {
        uid: ALICE_UID,
        publicId: ALICE_HANDLE,
        username: "alice",
        displayName: "Alice",
        photoUrl: "https://example.com/alice.png",
        createdAt: now,
        updatedAt: now,
      });
      tx.set(aliceDb.collection("users").doc(ALICE_UID), {
        uid: ALICE_UID,
        publicId: ALICE_HANDLE,
        username: "alice",
        displayName: "Alice",
        email: "alice@example.com",
        photoUrl: "https://example.com/alice.png",
        publicIdVersion: 2,
        showOnlineStatus: true,
        createdAt: now,
        updatedAt: now,
      });
    })
  );
  await assertSucceeds(
    bobDb.runTransaction(async (tx) => {
      tx.set(bobDb.collection("publicUserIds").doc(LEADING_ZERO_HANDLE), {
        uid: BOB_UID,
        publicId: LEADING_ZERO_HANDLE,
        username: "bob",
        displayName: "Bob",
        photoUrl: "",
        createdAt: now,
        updatedAt: now,
      });
      tx.set(bobDb.collection("users").doc(BOB_UID), {
        uid: BOB_UID,
        publicId: LEADING_ZERO_HANDLE,
        username: "bob",
        displayName: "Bob",
        email: "bob@example.com",
        photoUrl: "",
        publicIdVersion: 2,
        showOnlineStatus: true,
        createdAt: now,
        updatedAt: now,
      });
    })
  );

  // 3. Duplicate / hijacking an already-claimed publicId or hoarding a second publicId MUST FAIL
  await assertFails(
    charlieDb.runTransaction(async (tx) => {
      tx.set(charlieDb.collection("publicUserIds").doc(ALICE_HANDLE), {
        uid: CHARLIE_UID,
        publicId: ALICE_HANDLE,
        username: "charlie",
        displayName: "Charlie",
        photoUrl: "",
        createdAt: now,
        updatedAt: now,
      });
      tx.set(charlieDb.collection("users").doc(CHARLIE_UID), {
        uid: CHARLIE_UID,
        publicId: ALICE_HANDLE,
        username: "charlie",
        displayName: "Charlie",
        email: "charlie@example.com",
        photoUrl: "",
        publicIdVersion: 2,
        showOnlineStatus: true,
        createdAt: now,
        updatedAt: now,
      });
    })
  );
  await assertFails(
    aliceDb.collection("publicUserIds").doc("99887766").set({
      uid: ALICE_UID,
      publicId: "99887766",
      username: "alice",
      displayName: "Alice",
      photoUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // 4. Legacy user (Charlie with old handle format) can migrate ONCE atomically to an 8-digit v2 ID, then is permanently locked
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(CHARLIE_UID).set({
      uid: CHARLIE_UID,
      handle: "ID-LEGACY",
      displayName: "Charlie Legacy",
      email: "charlie@example.com",
      createdAt: now,
      updatedAt: now,
    });
  });
  await assertSucceeds(
    charlieDb.runTransaction(async (tx) => {
      tx.set(charlieDb.collection("publicUserIds").doc("00445566"), {
        uid: CHARLIE_UID,
        publicId: "00445566",
        username: "charlie",
        displayName: "Charlie Legacy",
        photoUrl: "",
        createdAt: now,
        updatedAt: now,
      });
      tx.set(charlieDb.collection("users").doc(CHARLIE_UID), {
        uid: CHARLIE_UID,
        publicId: "00445566",
        username: "charlie",
        displayName: "Charlie Legacy",
        email: "charlie@example.com",
        photoUrl: "",
        publicIdVersion: 2,
        showOnlineStatus: true,
        createdAt: now,
        updatedAt: now,
      });
    })
  );
  // Once migrated to v2, Charlie CANNOT change publicId again
  await assertFails(
    charlieDb.runTransaction(async (tx) => {
      tx.set(charlieDb.collection("publicUserIds").doc("00778899"), {
        uid: CHARLIE_UID,
        publicId: "00778899",
        username: "charlie",
        displayName: "Charlie Legacy",
        photoUrl: "",
        createdAt: now,
        updatedAt: now,
      });
      tx.update(charlieDb.collection("users").doc(CHARLIE_UID), {
        publicId: "00778899",
        updatedAt: new Date(Date.now() - 400),
      });
    })
  );

  // 5. Retired collections user_directory and account_id_aliases are completely locked for all reads and writes
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("user_directory").doc(ALICE_HANDLE).set({
      uid: ALICE_UID,
      handle: ALICE_HANDLE,
      displayName: "Alice Old",
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("account_id_aliases").doc(ALICE_LEGACY_HANDLE).set({
      aliasId: ALICE_LEGACY_HANDLE,
      uid: ALICE_UID,
      currentHandle: ALICE_HANDLE,
      expiresAtMillis: Date.now() + 86400000,
      createdAt: now,
    });
  });
  await assertFails(aliceDb.collection("user_directory").doc(ALICE_HANDLE).get());
  await assertFails(bobDb.collection("user_directory").doc(ALICE_HANDLE).get());
  await assertFails(aliceDb.collection("user_directory").doc(ALICE_HANDLE).delete());
  await assertFails(bobDb.collection("account_id_aliases").doc(ALICE_LEGACY_HANDLE).get());
  await assertFails(aliceDb.collection("account_id_aliases").doc(ALICE_LEGACY_HANDLE).delete());

  // 6. Owner CAN read own users/{uid} and update mutable profile fields (displayName, username, photoUrl, chatPublicKey, showOnlineStatus)
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice Updated",
      username: "alice_updated",
      chatPublicKey: "PUBKEY_ALICE_1",
      showOnlineStatus: false,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  // Owner CAN also sync mutable displayName/chatPublicKey to own publicUserIds/{publicId}
  await assertSucceeds(
    aliceDb.collection("publicUserIds").doc(ALICE_HANDLE).update({
      displayName: "Alice Updated",
      chatPublicKey: "PUBKEY_ALICE_1",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // 7. Clients CANNOT mutate publicId, uid, email, publicIdVersion, or createdAt
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      publicId: "99887766",
      updatedAt: new Date(Date.now() - 400),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      email: "spoofed@example.com",
      updatedAt: new Date(Date.now() - 400),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      uid: BOB_UID,
      updatedAt: new Date(Date.now() - 400),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      publicIdVersion: 1,
      updatedAt: new Date(Date.now() - 400),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      avatarBase64: "AQIDBA==",
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // 8. Cross-user reads & list of users/{uid} (contains private email PII) are strictly DENIED
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());

  // 9. publicUserIds allows authenticated exact get for 8-digit IDs only; list, invalid format, unauth, and cross-user writes DENIED
  await assertSucceeds(bobDb.collection("publicUserIds").doc(ALICE_HANDLE).get());
  await assertSucceeds(aliceDb.collection("publicUserIds").doc(LEADING_ZERO_HANDLE).get());
  await assertFails(bobDb.collection("publicUserIds").doc(ALICE_LEGACY_HANDLE).get());
  await assertFails(bobDb.collection("publicUserIds").get());
  await assertFails(unauthDb.collection("publicUserIds").doc(ALICE_HANDLE).get());
  await assertFails(
    aliceDb.collection("publicUserIds").doc(ALICE_HANDLE).update({ uid: BOB_UID })
  );
  await assertFails(bobDb.collection("publicUserIds").doc(ALICE_HANDLE).delete());
});

test("Friend Requests: creation against publicUserIds, acceptance, terminal state lock, and resend with 8-digit publicIds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 3000);

  // Seed Alice & Bob server-managed publicUserIds mappings
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("publicUserIds").doc(ALICE_HANDLE).set({
      uid: ALICE_UID,
      createdAt: now,
    });
    await db.collection("publicUserIds").doc(BOB_HANDLE).set({
      uid: BOB_UID,
      createdAt: now,
    });
  });

  const reqId = `${ALICE_UID}_${BOB_UID}`;

  // Participant can check non-existent request doc before creating; outsider denied
  await assertSucceeds(aliceDb.collection("friend_requests").doc(reqId).get());
  await assertFails(charlieDb.collection("friend_requests").doc(reqId).get());

  // Legacy handle format MUST FAIL on friend request creation
  await assertFails(
    aliceDb.collection("friend_requests").doc(reqId).set({
      fromUid: ALICE_UID,
      fromHandle: ALICE_LEGACY_HANDLE,
      fromName: "Alice",
      toUid: BOB_UID,
      toHandle: BOB_LEGACY_HANDLE,
      toName: "Bob",
      status: "PENDING",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Alice sends friend request to Bob using verified 8-digit publicIds
  await assertSucceeds(
    aliceDb.collection("friend_requests").doc(reqId).set({
      fromUid: ALICE_UID,
      fromHandle: ALICE_HANDLE,
      fromName: "Alice",
      toUid: BOB_UID,
      toHandle: BOB_HANDLE,
      toName: "Bob",
      status: "PENDING",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Charlie cannot read Alice->Bob request; Alice cannot self-accept
  await assertFails(charlieDb.collection("friend_requests").doc(reqId).get());
  await assertFails(
    aliceDb.collection("friend_requests").doc(reqId).update({
      status: "ACCEPTED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Bob queries incoming requests and accepts
  await assertSucceeds(bobDb.collection("friend_requests").where("toUid", "==", BOB_UID).get());
  const acceptTime = new Date(Date.now() - 1000);
  await assertSucceeds(
    bobDb.collection("friend_requests").doc(reqId).update({
      status: "ACCEPTED",
      updatedAt: acceptTime,
    })
  );

  // Terminal state lock: Bob cannot mutate ACCEPTED request back to REJECTED
  await assertFails(
    bobDb.collection("friend_requests").doc(reqId).update({
      status: "REJECTED",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Alice observes accepted outgoing request and deletes it after saving locally
  await assertSucceeds(
    aliceDb.collection("friend_requests").where("fromUid", "==", ALICE_UID).get()
  );
  await assertSucceeds(aliceDb.collection("friend_requests").doc(reqId).delete());

  // Pre-migration in-flight PENDING request with legacy handles can still be accepted by recipient
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("friend_requests").doc(reqId).set({
      fromUid: ALICE_UID,
      fromHandle: ALICE_LEGACY_HANDLE,
      fromName: "Alice Old",
      toUid: BOB_UID,
      toHandle: BOB_LEGACY_HANDLE,
      toName: "Bob Old",
      status: "PENDING",
      createdAt: now,
      updatedAt: now,
    });
  });
  await assertSucceeds(
    bobDb.collection("friend_requests").doc(reqId).update({
      status: "REJECTED",
      updatedAt: new Date(Date.now() - 450),
    })
  );

  // Forged toHandle (not owned by Bob in publicUserIds) MUST FAIL on resend
  await assertFails(
    aliceDb.collection("friend_requests").doc(reqId).update({
      fromHandle: ALICE_HANDLE,
      fromName: "Alice",
      toHandle: ALICE_HANDLE,
      toName: "Bob",
      status: "PENDING",
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Valid resend with new 8-digit publicIds (preserving createdAt) succeeds
  await assertSucceeds(
    aliceDb.collection("friend_requests").doc(reqId).update({
      fromHandle: ALICE_HANDLE,
      fromName: "Alice",
      toHandle: BOB_HANDLE,
      toName: "Bob",
      status: "PENDING",
      updatedAt: new Date(Date.now() - 300),
    })
  );
});

test("Legacy shared_items: create/update permanently denied; participant legacy read/delete allowed; outsider denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 3000);

  // Creating new shared_items MUST FAIL for everyone
  await assertFails(
    aliceDb.collection("shared_items").doc("share_new").set({
      senderUid: ALICE_UID,
      senderName: "Alice",
      senderHandle: ALICE_HANDLE,
      recipientUid: BOB_UID,
      title: "Deprecated shared task",
      notes: "Should be denied",
      priority: "HIGH",
      createdAt: now,
    })
  );

  // Seed legacy shared_items doc
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("shared_items").doc("legacy_share_1").set({
      senderUid: ALICE_UID,
      senderName: "Alice",
      senderHandle: ALICE_LEGACY_HANDLE,
      recipientUid: BOB_UID,
      title: "Legacy task",
      notes: "Cleanup test",
      priority: "MEDIUM",
      createdAt: now,
    });
  });

  // Updating legacy shared_items MUST FAIL even for participants
  await assertFails(
    aliceDb.collection("shared_items").doc("legacy_share_1").update({
      title: "Edited",
    })
  );

  // Outsider Charlie cannot read, list, or delete
  await assertFails(charlieDb.collection("shared_items").doc("legacy_share_1").get());
  await assertFails(charlieDb.collection("shared_items").get());
  await assertFails(charlieDb.collection("shared_items").doc("legacy_share_1").delete());

  // Sender & recipient can query/read and delete legacy docs
  await assertSucceeds(aliceDb.collection("shared_items").where("senderUid", "==", ALICE_UID).get());
  await assertSucceeds(bobDb.collection("shared_items").where("recipientUid", "==", BOB_UID).get());
  await assertSucceeds(bobDb.collection("shared_items").doc("legacy_share_1").delete());
});

test("Encrypted Friend Chat: blocked-user gating, ciphertext validation, participant isolation, and relay cleanup", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 2000);
  const chatId = `${ALICE_UID}_${BOB_UID}`;

  const msgPayload = {
    chatId,
    senderUid: ALICE_UID,
    senderName: "Alice",
    recipientUid: BOB_UID,
    participants: [ALICE_UID, BOB_UID],
    ciphertext: "V1Rlc3RFbmNyeXB0ZWRQYXlsb2FkQmFzZTY0QWVzMjU2R2Nt",
    encryptionMode: "ECDH_AES256_GCM",
    createdAt: now,
  };

  // Sending while blocked must fail
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection(`users/${BOB_UID}/blocked_users`).doc(ALICE_UID).set({
      blockedUid: ALICE_UID,
      blockedHandle: ALICE_HANDLE,
      blockedName: "Alice",
      blockedAtMillis: Date.now() - 1500,
      createdAt: now,
    });
  });
  await assertFails(
    aliceDb.collection(`friend_chats/${chatId}/messages`).doc("msg_blocked").set(msgPayload)
  );

  // Unblock Alice
  await assertSucceeds(bobDb.collection(`users/${BOB_UID}/blocked_users`).doc(ALICE_UID).delete());

  // Unblocked Alice can send encrypted message; Bob can query it with participants filter
  await assertSucceeds(
    aliceDb.collection(`friend_chats/${chatId}/messages`).doc("msg_1").set(msgPayload)
  );
  await assertSucceeds(
    aliceDb.collection(`friend_chats/${chatId}/messages`).doc("msg_2").set(msgPayload)
  );
  await assertSucceeds(
    bobDb.collection(`friend_chats/${chatId}/messages`)
      .where("participants", "array-contains", BOB_UID)
      .get()
  );

  // Arbitrary ciphertext tampering is denied, while Delete-for-Me and Delete-for-Everyone succeed
  await assertFails(
    aliceDb.collection(`friend_chats/${chatId}/messages`).doc("msg_1").update({
      ciphertext: "VGFtcGVyZWRDaXBoZXJ0ZXh0MTIzNDU2Nzg=",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  // Bob can delete-for-me (only adds his own UID to deletedForUids)
  await assertSucceeds(
    bobDb.collection(`friend_chats/${chatId}/messages`).doc("msg_1").update({
      deletedForUids: [BOB_UID],
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  // Bob cannot delete-for-everyone on Alice's message
  await assertFails(
    bobDb.collection(`friend_chats/${chatId}/messages`).doc("msg_1").update({
      deletedForEveryone: true,
      deletedByUid: BOB_UID,
      deletedByName: "Bob",
      ciphertext: "DELETED_FOR_EVERYONE",
      updatedAt: new Date(Date.now() - 900),
    })
  );
  // Alice (sender) CAN delete-for-everyone
  await assertSucceeds(
    aliceDb.collection(`friend_chats/${chatId}/messages`).doc("msg_1").update({
      deletedForEveryone: true,
      deletedByUid: ALICE_UID,
      deletedByName: "Alice",
      ciphertext: "DELETED_FOR_EVERYONE",
      inlineMediaCiphertext: "",
      attachmentChunkCount: 0,
      updatedAt: new Date(Date.now() - 800),
    })
  );
  // Outsider Charlie cannot read, list, or delete messages
  await assertFails(
    charlieDb.collection(`friend_chats/${chatId}/messages`).doc("msg_1").get()
  );
  await assertFails(
    charlieDb.collection(`friend_chats/${chatId}/messages`).get()
  );
  await assertFails(
    charlieDb.collection(`friend_chats/${chatId}/messages`).doc("msg_1").delete()
  );
  // Both participants (recipient Bob & sender Alice) can delete delivered relay messages
  await assertSucceeds(
    bobDb.collection(`friend_chats/${chatId}/messages`).doc("msg_2").delete()
  );
  await assertSucceeds(
    aliceDb.collection(`friend_chats/${chatId}/messages`).doc("msg_1").delete()
  );
});

test("Friend Statuses: text and media (photo/video/audio) + chunks, viewerUids isolation, author-only deletion", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  const statusPayload = {
    authorUid: ALICE_UID,
    authorName: "Alice",
    authorHandle: ALICE_HANDLE,
    viewerUids: [ALICE_UID, BOB_UID],
    text: "Working on the new release!",
    bgColorKey: "TEAL",
    moodEmoji: "🚀",
    expiresAtMillis: Date.now() + 86400000,
    createdAt: now,
  };

  await assertSucceeds(aliceDb.collection("friend_statuses").doc("st_1").set(statusPayload));

  // Media status (photo/audio/video) with empty caption allowed
  await assertSucceeds(
    aliceDb.collection("friend_statuses").doc("st_media").set({
      ...statusPayload,
      text: "",
      mediaType: "IMAGE",
      mediaMimeType: "image/jpeg",
      mediaBase64: "AQIDBA==",
      mediaSizeBytes: 1024,
      mediaChunkCount: 0,
    })
  );

  // Status media chunk
  await assertSucceeds(
    aliceDb.collection("friend_statuses/st_media/chunks").doc("0").set({
      chunkIndex: 0,
      authorUid: ALICE_UID,
      viewerUids: [ALICE_UID, BOB_UID],
      dataBase64: "AQIDBA==",
      createdAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("friend_statuses/st_media/chunks")
      .where("viewerUids", "array-contains", BOB_UID)
      .get()
  );
  await assertFails(charlieDb.collection("friend_statuses/st_media/chunks").doc("0").get());

  await assertSucceeds(
    bobDb.collection("friend_statuses").where("viewerUids", "array-contains", BOB_UID).get()
  );
  await assertFails(charlieDb.collection("friend_statuses").doc("st_1").get());
  await assertFails(charlieDb.collection("friend_statuses").get());
  await assertFails(aliceDb.collection("friend_statuses").doc("st_1").update({ text: "Edited" }));
  await assertFails(bobDb.collection("friend_statuses").doc("st_1").delete());
  await assertSucceeds(aliceDb.collection("friend_statuses").doc("st_1").delete());
});

test("Friend Audio/Video Calls & WebRTC Signals: blocked-user gating, blank calleeHandle allowed, transitions, and participant isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  const callPayload = {
    callerUid: ALICE_UID,
    callerName: "Alice",
    callerHandle: ALICE_HANDLE,
    calleeUid: BOB_UID,
    calleeName: "Bob",
    calleeHandle: BOB_HANDLE,
    participants: [ALICE_UID, BOB_UID],
    callType: "VIDEO",
    status: "RINGING",
    createdAt: now,
    updatedAt: now,
  };

  // Calling while blocked MUST FAIL
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection(`users/${BOB_UID}/blocked_users`).doc(ALICE_UID).set({
      blockedUid: ALICE_UID,
      blockedHandle: ALICE_HANDLE,
      blockedName: "Alice",
      blockedAtMillis: Date.now() - 1500,
      createdAt: now,
    });
  });
  await assertFails(aliceDb.collection("friend_calls").doc("call_blocked").set(callPayload));
  await assertSucceeds(bobDb.collection(`users/${BOB_UID}/blocked_users`).doc(ALICE_UID).delete());

  // Blank calleeHandle allowed, malformed non-empty calleeHandle rejected
  await assertSucceeds(
    aliceDb.collection("friend_calls").doc("call_blank_handle").set({
      ...callPayload,
      calleeHandle: "",
    })
  );
  await assertFails(
    aliceDb.collection("friend_calls").doc("call_bad_handle").set({
      ...callPayload,
      calleeHandle: "not-a-valid-handle",
    })
  );

  await assertSucceeds(aliceDb.collection("friend_calls").doc("call_1").set(callPayload));

  // WebRTC OFFER, ANSWER & ICE signaling between participants; Charlie denied
  await assertSucceeds(
    aliceDb.collection("friend_calls/call_1/signals").doc("sig_offer").set({
      callId: "call_1",
      senderUid: ALICE_UID,
      recipientUid: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      signalType: "OFFER",
      sdp: "v=0\r\no=- 123 2 IN IP4 127.0.0.1\r\n",
      createdAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("friend_calls/call_1/signals")
      .where("participants", "array-contains", BOB_UID)
      .get()
  );
  await assertFails(
    charlieDb.collection("friend_calls/call_1/signals").doc("sig_offer").get()
  );

  await assertSucceeds(
    bobDb.collection("friend_calls").where("participants", "array-contains", BOB_UID).get()
  );
  await assertFails(charlieDb.collection("friend_calls").doc("call_1").get());
  await assertFails(charlieDb.collection("friend_calls").get());

  await assertFails(
    aliceDb.collection("friend_calls").doc("call_1").update({
      status: "ACTIVE",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  const answeredAt = Date.now() - 1000;
  await assertSucceeds(
    bobDb.collection("friend_calls").doc("call_1").update({
      status: "ACTIVE",
      answered: true,
      answeredAtMillis: answeredAt,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  // Negative talkDurationSec must be denied
  await assertFails(
    aliceDb.collection("friend_calls").doc("call_1").update({
      status: "ENDED",
      endedAtMillis: Date.now() - 500,
      talkDurationSec: -5,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(
    aliceDb.collection("friend_calls").doc("call_1").update({
      status: "ENDED",
      endedAtMillis: Date.now() - 500,
      talkDurationSec: 42,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    bobDb.collection("friend_calls").doc("call_1").update({
      status: "RINGING",
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Declining an incoming call cannot forge answered=true
  await assertSucceeds(aliceDb.collection("friend_calls").doc("call_2").set(callPayload));
  await assertFails(
    bobDb.collection("friend_calls").doc("call_2").update({
      status: "DECLINED",
      answered: true,
      endedAtMillis: Date.now() - 200,
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertSucceeds(
    bobDb.collection("friend_calls").doc("call_2").update({
      status: "DECLINED",
      endedAtMillis: Date.now() - 200,
      updatedAt: new Date(Date.now() - 200),
    })
  );
});

test("User Presence (with handle & chatPublicKey, no avatarBase64), Vault Cloud Config, Chat Summaries, Chat Reads, and Chat Keys", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 2000);
  const chatId = `${ALICE_UID}_${BOB_UID}`;

  // Presence with avatarBase64 MUST FAIL
  await assertFails(
    aliceDb.collection("user_presence").doc(ALICE_UID).set({
      uid: ALICE_UID,
      online: true,
      showOnlineStatus: true,
      lastSeenMillis: Date.now() - 1000,
      avatarBase64: "AQIDBA==",
      displayName: "Alice Renamed",
      viewerUids: [ALICE_UID, BOB_UID],
      updatedAt: now,
    })
  );

  // Presence with upgraded 8-digit handle + chatPublicKey succeeds; Bob (viewer) reads; Charlie denied
  await assertSucceeds(
    aliceDb.collection("user_presence").doc(ALICE_UID).set({
      uid: ALICE_UID,
      online: true,
      showOnlineStatus: true,
      lastSeenMillis: Date.now() - 1000,
      displayName: "Alice Renamed",
      handle: ALICE_HANDLE,
      chatPublicKey: "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE1234567890",
      viewerUids: [ALICE_UID, BOB_UID],
      updatedAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("user_presence").where("viewerUids", "array-contains", BOB_UID).get()
  );
  await assertFails(charlieDb.collection("user_presence").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("user_presence").doc(ALICE_UID).set({
      uid: ALICE_UID,
      online: false,
      showOnlineStatus: false,
      lastSeenMillis: Date.now(),
      viewerUids: [ALICE_UID],
      updatedAt: now,
    })
  );

  // Vault Cloud Config: owner-only
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/vault_config`).doc("primary").set({
      pbkdf2Salt: "c2FsdDE=",
      wrappedMaster: "d3JhcHBlZA==",
      recoverySalt: "cnNhbHQ=",
      recoveryWrappedMaster: "cndyYXBwZWQ=",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/vault_config`).doc("primary").get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/vault_config`).doc("primary").get());

  // Chat Thread Summary (with delivery/read receipt watermarks) + Chat Read Marker
  await assertSucceeds(
    aliceDb.collection("friend_chats").doc(chatId).set({
      chatId,
      participants: [ALICE_UID, BOB_UID],
      lastMessageSenderUid: ALICE_UID,
      lastMessageSenderName: "Alice",
      lastMessageAtMillis: Date.now() - 500,
      lastMessageType: "DOCUMENT",
      uid0DeliveredAtMillis: Date.now() - 400,
      uid1DeliveredAtMillis: Date.now() - 350,
      uid0ReadAtMillis: Date.now() - 300,
      uid1ReadAtMillis: Date.now() - 250,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("friend_chats").where("participants", "array-contains", BOB_UID).get()
  );
  await assertFails(charlieDb.collection("friend_chats").doc(chatId).get());

  await assertSucceeds(
    bobDb.collection(`users/${BOB_UID}/chat_reads`).doc(chatId).set({
      chatId,
      lastReadAtMillis: Date.now(),
      updatedAt: now,
    })
  );
  await assertFails(
    aliceDb.collection(`users/${BOB_UID}/chat_reads`).doc(chatId).get()
  );

  // Persistent Chat Key Backup: owner-only create/read/update, cross-user denied
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/chat_keys`).doc("primary").set({
      publicKeyB64: "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE1234567890",
      encryptedPrivateKeyB64: "ZW5jcnlwdGVkUHJpdmF0ZUtleUJ5dGVzMTIzNDU2",
      saltB64: "c2FsdDEyMzQ1Njc4OTA=",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/chat_keys`).doc("primary").get()
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/chat_keys`).doc("primary").get()
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/chat_keys`).doc("primary").set({
      publicKeyB64: "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE9999999999",
      encryptedPrivateKeyB64: "ZW5jcnlwdGVkUHJpdmF0ZUtleUJ5dGVzOTk5OTk5",
      saltB64: "c2FsdDk5OTk5OTk5OTk=",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Cloud Video Call Frame Relay: participant read, owner-only write, resolution enum & isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("friend_calls").doc("video_call_1").set({
      callerUid: ALICE_UID,
      callerName: "Alice",
      callerHandle: ALICE_HANDLE,
      calleeUid: BOB_UID,
      calleeName: "Bob",
      calleeHandle: BOB_HANDLE,
      participants: [ALICE_UID, BOB_UID],
      callType: "VIDEO",
      status: "ACTIVE",
      createdAt: now,
      updatedAt: now,
    });
  });

  // Alice writes her own LOW-res video frame; Bob can observe it; Charlie is denied
  await assertSucceeds(
    aliceDb.collection("friend_calls/video_call_1/video_frames").doc(ALICE_UID).set({
      callId: "video_call_1",
      senderUid: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      frameBase64: "/9j/4AAQSkZJRgABAQAAAQABAAD/",
      resolution: "LOW",
      cameraEnabled: true,
      seq: 1,
      updatedAt: now,
    })
  );

  // Alice updates in-place to MEDIUM resolution
  await assertSucceeds(
    aliceDb.collection("friend_calls/video_call_1/video_frames").doc(ALICE_UID).set({
      callId: "video_call_1",
      senderUid: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      frameBase64: "/9j/4AAQSkZJRgABAQAAAQABAAD/",
      resolution: "MEDIUM",
      cameraEnabled: true,
      seq: 2,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Invalid resolution rejected
  await assertFails(
    aliceDb.collection("friend_calls/video_call_1/video_frames").doc(ALICE_UID).set({
      callId: "video_call_1",
      senderUid: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      frameBase64: "/9j/4AAQ",
      resolution: "ULTRA_8K",
      cameraEnabled: true,
      seq: 3,
      updatedAt: now,
    })
  );

  // Bob cannot overwrite Alice's frame doc
  await assertFails(
    bobDb.collection("friend_calls/video_call_1/video_frames").doc(ALICE_UID).set({
      callId: "video_call_1",
      senderUid: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      frameBase64: "/9j/4AAQ",
      resolution: "LOW",
      cameraEnabled: true,
      seq: 1,
      updatedAt: now,
    })
  );

  // Bob can query & read video frames for the call; Charlie denied read & write
  await assertSucceeds(
    bobDb.collection("friend_calls/video_call_1/video_frames")
      .where("participants", "array-contains", BOB_UID)
      .get()
  );
  await assertFails(
    charlieDb.collection("friend_calls/video_call_1/video_frames").doc(ALICE_UID).get()
  );
  await assertFails(
    charlieDb.collection("friend_calls/video_call_1/video_frames").doc(CHARLIE_UID).set({
      callId: "video_call_1",
      senderUid: CHARLIE_UID,
      participants: [CHARLIE_UID, ALICE_UID],
      frameBase64: "/9j/4AAQ",
      resolution: "LOW",
      cameraEnabled: true,
      seq: 1,
      updatedAt: now,
    })
  );

  // Alice can delete her own frame doc on call end
  await assertSucceeds(
    aliceDb.collection("friend_calls/video_call_1/video_frames").doc(ALICE_UID).delete()
  );
});

test("Status Views & Likes (interactions): viewer can record view/like, author sees viewers list, outsider denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Alice posts a status visible to Alice and Bob (not Charlie)
  await assertSucceeds(
    aliceDb.collection("friend_statuses").doc("st_views_1").set({
      authorUid: ALICE_UID,
      authorName: "Alice",
      authorHandle: ALICE_HANDLE,
      viewerUids: [ALICE_UID, BOB_UID],
      text: "Check out this update!",
      bgColorKey: "TEAL",
      moodEmoji: "✨",
      expiresAtMillis: Date.now() + 86400000,
      createdAt: now,
    })
  );

  // Bob can check his own non-existent interaction doc before recording a view
  await assertSucceeds(
    bobDb.collection("friend_statuses/st_views_1/interactions").doc(BOB_UID).get()
  );

  // Bob records a view
  await assertSucceeds(
    bobDb.collection("friend_statuses/st_views_1/interactions").doc(BOB_UID).set({
      statusId: "st_views_1",
      authorUid: ALICE_UID,
      viewerUid: BOB_UID,
      viewerName: "Bob",
      viewerHandle: BOB_HANDLE,
      liked: false,
      viewedAtMillis: Date.now() - 1000,
      likedAtMillis: 0,
      updatedAt: now,
    })
  );

  // Bob likes the status (updates his own interaction doc)
  await assertSucceeds(
    bobDb.collection("friend_statuses/st_views_1/interactions").doc(BOB_UID).set({
      statusId: "st_views_1",
      authorUid: ALICE_UID,
      viewerUid: BOB_UID,
      viewerName: "Bob",
      viewerHandle: BOB_HANDLE,
      liked: true,
      viewedAtMillis: Date.now() - 1000,
      likedAtMillis: Date.now() - 500,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Alice (author) can list all viewers & likes on her status
  await assertSucceeds(
    aliceDb.collection("friend_statuses/st_views_1/interactions")
      .where("authorUid", "==", ALICE_UID)
      .get()
  );

  // Author cannot self-view/self-like
  await assertFails(
    aliceDb.collection("friend_statuses/st_views_1/interactions").doc(ALICE_UID).set({
      statusId: "st_views_1",
      authorUid: ALICE_UID,
      viewerUid: ALICE_UID,
      viewerName: "Alice",
      viewerHandle: ALICE_HANDLE,
      liked: true,
      viewedAtMillis: Date.now() - 500,
      likedAtMillis: Date.now() - 500,
      updatedAt: now,
    })
  );

  // Outsider Charlie (not in viewerUids) cannot record view/like or read Bob's interaction
  await assertFails(
    charlieDb.collection("friend_statuses/st_views_1/interactions").doc(CHARLIE_UID).set({
      statusId: "st_views_1",
      authorUid: ALICE_UID,
      viewerUid: CHARLIE_UID,
      viewerName: "Charlie",
      viewerHandle: "",
      liked: true,
      viewedAtMillis: Date.now() - 500,
      likedAtMillis: Date.now() - 500,
      updatedAt: now,
    })
  );
  await assertFails(
    charlieDb.collection("friend_statuses/st_views_1/interactions").doc(BOB_UID).get()
  );
  await assertFails(
    charlieDb.collection("friend_statuses/st_views_1/interactions").get()
  );
});

test("Blocked Users: owner-only CRUD, blocks friend requests until unblocked, and cross-user isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("publicUserIds").doc(ALICE_HANDLE).set({
      uid: ALICE_UID,
      createdAt: now,
    });
    await db.collection("publicUserIds").doc(BOB_HANDLE).set({
      uid: BOB_UID,
      createdAt: now,
    });
  });

  // Alice blocks Bob
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/blocked_users`).doc(BOB_UID).set({
      blockedUid: BOB_UID,
      blockedHandle: BOB_HANDLE,
      blockedName: "Bob",
      blockedAtMillis: Date.now() - 1000,
      createdAt: now,
    })
  );

  // Alice can list her blocked users; Bob cannot read or delete Alice's block list
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/blocked_users`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/blocked_users`).doc(BOB_UID).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/blocked_users`).doc(BOB_UID).delete());

  // Cannot self-block
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/blocked_users`).doc(ALICE_UID).set({
      blockedUid: ALICE_UID,
      blockedHandle: ALICE_HANDLE,
      blockedName: "Alice",
      blockedAtMillis: Date.now() - 1000,
      createdAt: now,
    })
  );

  // While blocked, Bob cannot send a chat request to Alice
  await assertFails(
    bobDb.collection("friend_requests").doc(`${BOB_UID}_${ALICE_UID}`).set({
      fromUid: BOB_UID,
      fromHandle: BOB_HANDLE,
      fromName: "Bob",
      toUid: ALICE_UID,
      toHandle: ALICE_HANDLE,
      toName: "Alice",
      status: "PENDING",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Alice unblocks Bob
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/blocked_users`).doc(BOB_UID).delete()
  );

  // After unblocking, Bob can send a chat request to Alice again
  await assertSucceeds(
    bobDb.collection("friend_requests").doc(`${BOB_UID}_${ALICE_UID}`).set({
      fromUid: BOB_UID,
      fromHandle: BOB_HANDLE,
      fromName: "Bob",
      toUid: ALICE_UID,
      toHandle: ALICE_HANDLE,
      toName: "Alice",
      status: "PENDING",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Account Deletion (7-day grace period): schedule, cancel on re-login, and server-only permanent identity delete", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Seed server-allocated user profile & publicUserIds record
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("publicUserIds").doc(ALICE_HANDLE).set({
      uid: ALICE_UID,
      createdAt: now,
    });
    await db.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      publicId: ALICE_HANDLE,
      username: "alice",
      displayName: "Alice",
      email: "alice@example.com",
      photoUrl: "",
      publicIdVersion: 2,
      createdAt: now,
      updatedAt: now,
    });
  });

  // Alice schedules deletion 7 days from now
  const sevenDaysMs = Date.now() + 7 * 24 * 60 * 60 * 1000;
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      deletionScheduledAtMillis: sevenDaysMs,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Alice signs back in within 7 days -> cancels scheduled deletion by resetting to 0
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      deletionScheduledAtMillis: 0,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bob cannot schedule deletion or delete Alice's profile/publicUserIds entry
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      deletionScheduledAtMillis: sevenDaysMs,
      updatedAt: new Date(Date.now() - 400),
    })
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).delete());
  await assertFails(bobDb.collection("publicUserIds").doc(ALICE_HANDLE).delete());

  // Alice CAN self-delete own publicUserIds and users/{uid} when permanently deleting her own account
  await assertSucceeds(aliceDb.collection("publicUserIds").doc(ALICE_HANDLE).delete());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).delete());
});

test("Cloud Sharing Limits: 50 MB media cap (up to 120 chunks), long text/emoji messages allowed, unlimited call duration allowed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);
  const chatId = `${ALICE_UID}_${BOB_UID}`;

  // Long text/emoji ciphertext (> 4000 chars) succeeds
  const longCiphertext = "A".repeat(12000);
  await assertSucceeds(
    aliceDb.collection(`friend_chats/${chatId}/messages`).doc("msg_long_text").set({
      chatId,
      senderUid: ALICE_UID,
      senderName: "Alice",
      recipientUid: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      ciphertext: longCiphertext,
      encryptionMode: "ECDH_AES256_GCM",
      messageType: "TEXT",
      createdAt: now,
    })
  );

  // 50 MB (52,428,800 bytes) chunked media attachment succeeds (chunkIndex 104, chunkCount 105)
  await assertSucceeds(
    aliceDb.collection(`friend_chats/${chatId}/messages/msg_50mb/chunks`).doc("chunk_104").set({
      chunkIndex: 104,
      senderUid: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      ciphertext: "V1Rlc3RFbmNyeXB0ZWRDaHVua1BheWxvYWQ=",
      createdAt: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection(`friend_chats/${chatId}/messages`).doc("msg_50mb").set({
      chatId,
      senderUid: ALICE_UID,
      senderName: "Alice",
      recipientUid: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      ciphertext: "V1Rlc3RFbmNyeXB0ZWRQYXlsb2FkQmFzZTY0QWVzMjU2R2Nt",
      encryptionMode: "ECDH_AES256_GCM",
      messageType: "VIDEO",
      attachmentName: "clip.mp4",
      attachmentMimeType: "video/mp4",
      attachmentSizeBytes: 52428800,
      attachmentDurationSec: 5400,
      attachmentChunkCount: 105,
      createdAt: now,
    })
  );

  // Over 50 MB (52,428,801 bytes) or chunkIndex >= 120 fails
  await assertFails(
    aliceDb.collection(`friend_chats/${chatId}/messages`).doc("msg_over_50mb").set({
      chatId,
      senderUid: ALICE_UID,
      senderName: "Alice",
      recipientUid: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      ciphertext: "V1Rlc3RFbmNyeXB0ZWRQYXlsb2FkQmFzZTY0QWVzMjU2R2Nt",
      encryptionMode: "ECDH_AES256_GCM",
      messageType: "VIDEO",
      attachmentSizeBytes: 52428801,
      attachmentChunkCount: 106,
      createdAt: now,
    })
  );
  await assertFails(
    aliceDb.collection(`friend_chats/${chatId}/messages/msg_50mb/chunks`).doc("chunk_120").set({
      chunkIndex: 120,
      senderUid: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      ciphertext: "V1Rlc3RFbmNyeXB0ZWRDaHVua1BheWxvYWQ=",
      createdAt: now,
    })
  );

  // Unlimited call duration (> 86,400 sec) succeeds
  await assertSucceeds(
    aliceDb.collection("friend_calls").doc("call_long").set({
      callerUid: ALICE_UID,
      callerName: "Alice",
      callerHandle: ALICE_HANDLE,
      calleeUid: BOB_UID,
      calleeName: "Bob",
      calleeHandle: BOB_HANDLE,
      participants: [ALICE_UID, BOB_UID],
      callType: "AUDIO",
      status: "RINGING",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("friend_calls").doc("call_long").update({
      status: "ACTIVE",
      answered: true,
      answeredAtMillis: Date.now() - 1000,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertSucceeds(
    aliceDb.collection("friend_calls").doc("call_long").update({
      status: "ENDED",
      endedAtMillis: Date.now() - 500,
      talkDurationSec: 200000,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Server-synced Call & Media Settings (/users/{userId}/call_media_settings/primary)", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const anonDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 2000);

  const validPayload = {
    videoResolution: "AUTO",
    noiseCancellationDefault: true,
    startAudioOnSpeaker: false,
    allowIncomingCalls: true,
    vibrateOnIncomingCall: true,
    silenceUnknownCallers: false,
    mediaShareQuality: "STANDARD",
    autoCompressVideos: true,
    preserveOriginalFilenames: true,
    callLowDataMode: false,
    autoDownloadWifi: "ALL",
    autoDownloadMobile: "PHOTOS_ONLY",
    updatedAt: now,
  };

  // Unauthenticated denied
  await assertFails(
    anonDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").set(validPayload)
  );
  await assertFails(
    anonDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").get()
  );

  // Cross-user write denied
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").set(validPayload)
  );

  // Non-'primary' configId denied
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("secondary").set(validPayload)
  );

  // Owner create succeeds
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").set(validPayload)
  );

  // Owner get & list succeed; cross-user get & list denied
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").get()
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/call_media_settings`).get()
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").get()
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/call_media_settings`).get()
  );

  // Owner valid update succeeds
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").set({
      ...validPayload,
      videoResolution: "HIGH",
      mediaShareQuality: "HIGH",
      callLowDataMode: true,
      autoDownloadWifi: "PHOTOS_ONLY",
      autoDownloadMobile: "NEVER",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Invalid enum values denied
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").set({
      ...validPayload,
      videoResolution: "ULTRA_8K",
    })
  );
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").set({
      ...validPayload,
      mediaShareQuality: "RAW",
    })
  );
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").set({
      ...validPayload,
      autoDownloadWifi: "EVERYTHING",
    })
  );

  // Extra key denied
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").set({
      ...validPayload,
      unexpectedField: true,
    })
  );

  // Missing required key denied
  const { callLowDataMode: _omitted, ...missingFieldPayload } = validPayload;
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").set(missingFieldPayload)
  );

  // Future updatedAt timestamp denied
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").set({
      ...validPayload,
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Cross-user delete denied; owner delete succeeds
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").delete()
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/call_media_settings`).doc("primary").delete()
  );
});

test("Server-synced Account Privacy & Security Preferences (/users/{userId}/account_preferences/primary)", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const anonDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 2000);

  const validPayload = {
    profileVisibility: "MUTUAL_FRIENDS",
    readReceiptsEnabled: true,
    vaultAutoLockTimeout: "ONE_MIN",
    updatedAt: now,
  };

  // Unauthenticated & cross-user denied
  await assertFails(
    anonDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").set(validPayload)
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").set(validPayload)
  );
  // Non-'primary' configId denied
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/account_preferences`).doc("other").set(validPayload)
  );

  // Owner create, get, list, update succeed
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").set(validPayload)
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").get()
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/account_preferences`).get()
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").get()
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").set({
      profileVisibility: "SELECTED_FRIENDS",
      readReceiptsEnabled: false,
      vaultAutoLockTimeout: "THIRTY_SEC",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Invalid enum, extra key, missing key, future timestamp denied
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").set({
      ...validPayload,
      profileVisibility: "PUBLIC_ALL",
    })
  );
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").set({
      ...validPayload,
      vaultAutoLockTimeout: "NEVER",
    })
  );
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").set({
      ...validPayload,
      extraKey: "nope",
    })
  );
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").set({
      profileVisibility: "EVERYONE",
      readReceiptsEnabled: true,
      updatedAt: now,
    })
  );
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").set({
      ...validPayload,
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Cross-user delete denied; owner delete succeeds
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").delete()
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/account_preferences`).doc("primary").delete()
  );
});

test("Owner-only FCM Device Tokens (/users/{userId}/fcm_tokens/{tokenId})", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const anonDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 2000);

  const validToken = {
    token: "fcm_token_sample_abcdef1234567890",
    platform: "ANDROID",
    appVersionCode: 2,
    updatedAt: now,
  };

  // Unauthenticated & cross-user writes denied
  await assertFails(
    anonDb.collection(`users/${ALICE_UID}/fcm_tokens`).doc("dev_1").set(validToken)
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/fcm_tokens`).doc("dev_1").set(validToken)
  );

  // Owner create, get, list, update succeed
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/fcm_tokens`).doc("dev_1").set(validToken)
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/fcm_tokens`).doc("dev_1").get()
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/fcm_tokens`).get()
  );

  // Cross-user read & list denied
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/fcm_tokens`).doc("dev_1").get()
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/fcm_tokens`).get()
  );

  // Validation failures: empty token, wrong platform, invalid versionCode, extra key
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/fcm_tokens`).doc("dev_1").set({
      ...validToken,
      token: "",
    })
  );
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/fcm_tokens`).doc("dev_1").set({
      ...validToken,
      platform: "IOS",
    })
  );
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/fcm_tokens`).doc("dev_1").set({
      ...validToken,
      appVersionCode: 0,
    })
  );
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/fcm_tokens`).doc("dev_1").set({
      ...validToken,
      extra: "forbidden",
    })
  );

  // Cross-user delete denied; owner delete succeeds
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/fcm_tokens`).doc("dev_1").delete()
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/fcm_tokens`).doc("dev_1").delete()
  );
});

test("Group Chats (/friend_groups): creation, add people, messaging, media chunks, leave, admin-only removal & outsider denial", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  const groupPayload = {
    name: "Weekend Trip",
    description: "Planning snacks and flights",
    createdByUid: ALICE_UID,
    adminUids: [ALICE_UID],
    memberUids: [ALICE_UID, BOB_UID],
    memberNames: { [ALICE_UID]: "Alice", [BOB_UID]: "Bob" },
    avatarColorIndex: 2,
    lastMessagePreview: "Alice created group \"Weekend Trip\"",
    lastMessageSenderUid: ALICE_UID,
    lastMessageSenderName: "Alice",
    lastMessageAtMillis: Date.now() - 1500,
    lastMessageType: "TEXT",
    createdAt: now,
    updatedAt: now,
  };

  // Alice creates a group with Bob; Bob can read/list, Charlie (outsider) denied
  await assertSucceeds(aliceDb.collection("friend_groups").doc("grp_1").set(groupPayload));
  await assertSucceeds(bobDb.collection("friend_groups").where("memberUids", "array-contains", BOB_UID).get());
  await assertFails(charlieDb.collection("friend_groups").doc("grp_1").get());
  await assertFails(charlieDb.collection("friend_groups").get());

  // Bob sends a group text message and a chunked media message; Charlie denied
  await assertSucceeds(
    bobDb.collection("friend_groups/grp_1/messages").doc("gmsg_1").set({
      groupId: "grp_1",
      senderUid: BOB_UID,
      senderName: "Bob",
      text: "Hey everyone!",
      messageType: "TEXT",
      attachmentSizeBytes: 0,
      attachmentDurationSec: 0,
      attachmentChunkCount: 0,
      deletedForEveryone: false,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("friend_groups/grp_1/messages/gmsg_1/chunks").doc("chunk_0").set({
      chunkIndex: 0,
      senderUid: BOB_UID,
      dataBase64: "AQIDBA==",
      createdAt: now,
    })
  );
  await assertSucceeds(aliceDb.collection("friend_groups/grp_1/messages").get());
  await assertFails(charlieDb.collection("friend_groups/grp_1/messages").get());
  await assertFails(
    charlieDb.collection("friend_groups/grp_1/messages").doc("gmsg_bad").set({
      groupId: "grp_1",
      senderUid: CHARLIE_UID,
      senderName: "Charlie",
      text: "Intruder",
      messageType: "TEXT",
      deletedForEveryone: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Member Bob can add Charlie to the group (WhatsApp-style Add People)
  await assertSucceeds(
    bobDb.collection("friend_groups").doc("grp_1").update({
      memberUids: [ALICE_UID, BOB_UID, CHARLIE_UID],
      memberNames: { [ALICE_UID]: "Alice", [BOB_UID]: "Bob", [CHARLIE_UID]: "Charlie" },
      lastMessagePreview: "Bob added Charlie",
      lastMessageSenderUid: BOB_UID,
      lastMessageSenderName: "Bob",
      lastMessageAtMillis: Date.now() - 1000,
      lastMessageType: "TEXT",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Now Charlie is a member and can read messages and post!
  await assertSucceeds(charlieDb.collection("friend_groups/grp_1/messages").get());
  await assertSucceeds(
    charlieDb.collection("friend_groups/grp_1/messages").doc("gmsg_2").set({
      groupId: "grp_1",
      senderUid: CHARLIE_UID,
      senderName: "Charlie",
      text: "Thanks for adding me!",
      messageType: "TEXT",
      deletedForEveryone: false,
      createdAt: new Date(Date.now() - 800),
      updatedAt: new Date(Date.now() - 800),
    })
  );

  // Non-admin Bob cannot remove Charlie, nor delete the group
  await assertFails(
    bobDb.collection("friend_groups").doc("grp_1").update({
      memberUids: [ALICE_UID, BOB_UID],
      memberNames: { [ALICE_UID]: "Alice", [BOB_UID]: "Bob" },
      updatedAt: new Date(Date.now() - 600),
    })
  );
  await assertFails(bobDb.collection("friend_groups").doc("grp_1").delete());

  // Non-admin Charlie CAN leave the group by removing only himself
  await assertSucceeds(
    charlieDb.collection("friend_groups").doc("grp_1").update({
      memberUids: [ALICE_UID, BOB_UID],
      memberNames: { [ALICE_UID]: "Alice", [BOB_UID]: "Bob" },
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Admin Alice can rename and remove Bob, and delete group
  await assertSucceeds(
    aliceDb.collection("friend_groups").doc("grp_1").update({
      name: "Mountain Trip",
      memberUids: [ALICE_UID],
      memberNames: { [ALICE_UID]: "Alice" },
      updatedAt: new Date(Date.now() - 400),
    })
  );
  await assertSucceeds(aliceDb.collection("friend_groups").doc("grp_1").delete());
});



