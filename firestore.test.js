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
const ALICE_HANDLE = "12345678";
const BOB_HANDLE = "87654321";
const ALICE_LEGACY_HANDLE = "ID-A1B2C3";
const BOB_LEGACY_HANDLE = "ID-87654321";
const RESERVED_LEGACY_HANDLE = "ID-E6DP7X";
const RESERVED_NEW_HANDLE = "00000000";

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

  // Owner CAN create contact on server
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).set({
      friendUid: BOB_UID,
      friendHandle: BOB_LEGACY_HANDLE,
      friendName: "Bob",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Owner CAN list, read, update nickname & upgraded 8-digit handle (preserving createdAt)
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/friends`).get());
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).get());
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).update({
      friendHandle: BOB_HANDLE,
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

test("User Directory & Profile: 8-digit ID enforcement, avatarBase64/themeAccent denied, legacy field cleanup allowed, exact-ID lookup only", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Creating directory with legacy ID-XXXXXX format MUST FAIL (new accounts require 8-digit numeric ID)
  await assertFails(
    aliceDb.collection("user_directory").doc(ALICE_LEGACY_HANDLE).set({
      uid: ALICE_UID,
      handle: ALICE_LEGACY_HANDLE,
      displayName: "Alice",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Creating directory or profile with avatarBase64 MUST FAIL
  await assertFails(
    aliceDb.collection("user_directory").doc(ALICE_HANDLE).set({
      uid: ALICE_UID,
      handle: ALICE_HANDLE,
      displayName: "Alice",
      avatarBase64: "AQIDBA==",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Atomic batch creating clean 8-digit user_directory + users profile succeeds
  const aliceBatch = aliceDb.batch();
  aliceBatch.set(aliceDb.collection("user_directory").doc(ALICE_HANDLE), {
    uid: ALICE_UID,
    handle: ALICE_HANDLE,
    displayName: "Alice",
    createdAt: now,
    updatedAt: now,
  });
  aliceBatch.set(aliceDb.collection("users").doc(ALICE_UID), {
    userId: ALICE_UID,
    handle: ALICE_HANDLE,
    displayName: "Alice",
    createdAt: now,
    updatedAt: now,
  });
  await assertSucceeds(aliceBatch.commit());

  // Bob CANNOT hijack Alice's handle when creating his own profile (getAfter uid ownership check)
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).set({
      userId: BOB_UID,
      handle: ALICE_HANDLE,
      displayName: "Bob",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Updating profile or directory to add avatarBase64 / themeAccent MUST FAIL
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      avatarBase64: "AQIDBA==",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      themeAccent: "CORAL",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("user_directory").doc(ALICE_HANDLE).update({
      avatarBase64: "AQIDBA==",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Seed legacy avatarBase64 & themeAccent fields on server docs, then verify owner can strip them
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(ALICE_UID).update({
      avatarBase64: "AQIDBA==",
      themeAccent: "TEAL",
    });
    await db.collection("user_directory").doc(ALICE_HANDLE).update({
      avatarBase64: "AQIDBA==",
    });
    await db.collection("user_presence").doc(ALICE_UID).set({
      uid: ALICE_UID,
      online: true,
      showOnlineStatus: true,
      lastSeenMillis: Date.now() - 1000,
      avatarBase64: "AQIDBA==",
      viewerUids: [ALICE_UID],
      updatedAt: now,
    });
    await db.collection(`users/${ALICE_UID}/blocked_users`).doc(BOB_UID).set({
      blockedUid: BOB_UID,
      blockedHandle: BOB_HANDLE,
      blockedName: "Bob",
      avatarBase64: "AQIDBA==",
      blockedAtMillis: Date.now() - 1000,
      createdAt: now,
    });
  });

  const cleanTime = new Date(Date.now() - 500);
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      handle: ALICE_HANDLE,
      displayName: "Alice",
      createdAt: now,
      updatedAt: cleanTime,
    })
  );
  await assertSucceeds(
    aliceDb.collection("user_directory").doc(ALICE_HANDLE).set({
      uid: ALICE_UID,
      handle: ALICE_HANDLE,
      displayName: "Alice",
      createdAt: now,
      updatedAt: cleanTime,
    })
  );
  await assertSucceeds(
    aliceDb.collection("user_presence").doc(ALICE_UID).set({
      uid: ALICE_UID,
      online: true,
      showOnlineStatus: true,
      lastSeenMillis: Date.now() - 500,
      handle: ALICE_HANDLE,
      viewerUids: [ALICE_UID],
      updatedAt: cleanTime,
    })
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/blocked_users`).doc(BOB_UID).set({
      blockedUid: BOB_UID,
      blockedHandle: BOB_HANDLE,
      blockedName: "Bob",
      blockedAtMillis: Date.now() - 1000,
      createdAt: now,
    })
  );

  // Bob can exact-lookup Alice by ID, but CANNOT list user_directory or read Alice's private user doc
  await assertSucceeds(bobDb.collection("user_directory").doc(ALICE_HANDLE).get());
  await assertFails(bobDb.collection("user_directory").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
});

test("ID Upgradation, Reserved 00000000 Guard, Legacy Field Cleanup During Upgrade, and Conflict Recovery", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 3000);
  const upgradeTime = new Date(Date.now() - 1000);

  // 1. Random user (Bob) CANNOT claim reserved handle 00000000
  await assertFails(
    bobDb.collection("user_directory").doc(RESERVED_NEW_HANDLE).set({
      uid: BOB_UID,
      handle: RESERVED_NEW_HANDLE,
      displayName: "Bob",
      createdAt: now,
      updatedAt: now,
    })
  );

  // 2. Legacy account with reserved ID-E6DP7X + legacy avatarBase64/themeAccent CAN atomically upgrade to 00000000
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      handle: RESERVED_LEGACY_HANDLE,
      displayName: "Alice Reserved",
      avatarBase64: "AQIDBA==",
      themeAccent: "TEAL",
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("user_directory").doc(RESERVED_LEGACY_HANDLE).set({
      uid: ALICE_UID,
      handle: RESERVED_LEGACY_HANDLE,
      displayName: "Alice Reserved",
      avatarBase64: "AQIDBA==",
      createdAt: now,
      updatedAt: now,
    });
  });

  const reservedUpgradeBatch = aliceDb.batch();
  reservedUpgradeBatch.set(aliceDb.collection("user_directory").doc(RESERVED_NEW_HANDLE), {
    uid: ALICE_UID,
    handle: RESERVED_NEW_HANDLE,
    displayName: "Alice Reserved",
    createdAt: upgradeTime,
    updatedAt: upgradeTime,
  });
  reservedUpgradeBatch.set(aliceDb.collection("users").doc(ALICE_UID), {
    userId: ALICE_UID,
    handle: RESERVED_NEW_HANDLE,
    displayName: "Alice Reserved",
    createdAt: now,
    updatedAt: upgradeTime,
  });
  reservedUpgradeBatch.delete(aliceDb.collection("user_directory").doc(RESERVED_LEGACY_HANDLE));
  await assertSucceeds(reservedUpgradeBatch.commit());

  // 3. Unconflicted 8-digit account CANNOT arbitrarily rotate to a different handle
  const illegalRotateBatch = aliceDb.batch();
  illegalRotateBatch.set(aliceDb.collection("user_directory").doc("99887766"), {
    uid: ALICE_UID,
    handle: "99887766",
    displayName: "Alice Reserved",
    createdAt: upgradeTime,
    updatedAt: upgradeTime,
  });
  illegalRotateBatch.update(aliceDb.collection("users").doc(ALICE_UID), {
    handle: "99887766",
    updatedAt: new Date(Date.now() - 500),
  });
  await assertFails(illegalRotateBatch.commit());

  // 4. Legacy ID-87654321 account upgrades to 87654321; cannot point users/{uid} to Alice's 00000000
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(BOB_UID).set({
      userId: BOB_UID,
      handle: BOB_LEGACY_HANDLE,
      displayName: "Bob",
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("user_directory").doc(BOB_LEGACY_HANDLE).set({
      uid: BOB_UID,
      handle: BOB_LEGACY_HANDLE,
      displayName: "Bob",
      createdAt: now,
      updatedAt: now,
    });
  });

  // Hijack attempt: Bob tries to upgrade his handle to Alice's 00000000 -> MUST FAIL
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).update({
      handle: RESERVED_NEW_HANDLE,
      updatedAt: upgradeTime,
    })
  );

  // Legitimate upgrade for Bob: ID-87654321 -> 87654321 succeeds
  const bobUpgradeBatch = bobDb.batch();
  bobUpgradeBatch.set(bobDb.collection("user_directory").doc(BOB_HANDLE), {
    uid: BOB_UID,
    handle: BOB_HANDLE,
    displayName: "Bob",
    createdAt: upgradeTime,
    updatedAt: upgradeTime,
  });
  bobUpgradeBatch.update(bobDb.collection("users").doc(BOB_UID), {
    handle: BOB_HANDLE,
    updatedAt: upgradeTime,
  });
  bobUpgradeBatch.delete(bobDb.collection("user_directory").doc(BOB_LEGACY_HANDLE));
  await assertSucceeds(bobUpgradeBatch.commit());

  // 5. Self-healing ID conflict recovery: Charlie's profile points to BOB_HANDLE (owned by Bob in user_directory)
  // Charlie MUST be allowed to atomically recover by allocating a new owned 8-digit handle (without deleting Bob's entry)
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(CHARLIE_UID).set({
      userId: CHARLIE_UID,
      handle: BOB_HANDLE,
      displayName: "Charlie",
      createdAt: now,
      updatedAt: now,
    });
  });

  const charlieRecoveryHandle = "55443322";
  const recoveryBatch = charlieDb.batch();
  recoveryBatch.set(charlieDb.collection("user_directory").doc(charlieRecoveryHandle), {
    uid: CHARLIE_UID,
    handle: charlieRecoveryHandle,
    displayName: "Charlie",
    createdAt: upgradeTime,
    updatedAt: upgradeTime,
  });
  recoveryBatch.update(charlieDb.collection("users").doc(CHARLIE_UID), {
    handle: charlieRecoveryHandle,
    updatedAt: upgradeTime,
  });
  await assertSucceeds(recoveryBatch.commit());
});

test("Friend Requests: creation, acceptance, terminal state lock, and resend after ID upgradation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 3000);

  // Seed Alice & Bob directory profiles (with new 8-digit handles)
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("user_directory").doc(ALICE_HANDLE).set({
      uid: ALICE_UID,
      handle: ALICE_HANDLE,
      displayName: "Alice",
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("user_directory").doc(BOB_HANDLE).set({
      uid: BOB_UID,
      handle: BOB_HANDLE,
      displayName: "Bob",
      createdAt: now,
      updatedAt: now,
    });
  });

  const reqId = `${ALICE_UID}_${BOB_UID}`;

  // Participant can check non-existent request doc before creating; outsider denied
  await assertSucceeds(aliceDb.collection("friend_requests").doc(reqId).get());
  await assertFails(charlieDb.collection("friend_requests").doc(reqId).get());

  // Alice sends friend request to Bob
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

  // Resend after ID upgradation: seed a previously REJECTED legacy-handle request and resend with upgraded 8-digit handles
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("friend_requests").doc(reqId).set({
      fromUid: ALICE_UID,
      fromHandle: ALICE_LEGACY_HANDLE,
      fromName: "Alice Old",
      toUid: BOB_UID,
      toHandle: BOB_LEGACY_HANDLE,
      toName: "Bob Old",
      status: "REJECTED",
      createdAt: now,
      updatedAt: now,
    });
  });

  // Forged toHandle (not owned by Bob) MUST FAIL on resend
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

  // Valid resend with upgraded 8-digit handles (preserving createdAt) succeeds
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
    await db.collection("user_directory").doc(ALICE_HANDLE).set({
      uid: ALICE_UID,
      handle: ALICE_HANDLE,
      displayName: "Alice",
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("user_directory").doc(BOB_HANDLE).set({
      uid: BOB_UID,
      handle: BOB_HANDLE,
      displayName: "Bob",
      createdAt: now,
      updatedAt: now,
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

test("Account Deletion (7-day grace period): schedule, cancel on re-login, and owner-only permanent delete", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  const batch = aliceDb.batch();
  batch.set(aliceDb.collection("user_directory").doc(ALICE_HANDLE), {
    uid: ALICE_UID,
    handle: ALICE_HANDLE,
    displayName: "Alice",
    createdAt: now,
    updatedAt: now,
  });
  batch.set(aliceDb.collection("users").doc(ALICE_UID), {
    userId: ALICE_UID,
    handle: ALICE_HANDLE,
    displayName: "Alice",
    createdAt: now,
    updatedAt: now,
  });
  await assertSucceeds(batch.commit());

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

  // Bob cannot schedule deletion or delete Alice's profile/directory entry
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      deletionScheduledAtMillis: sevenDaysMs,
      updatedAt: new Date(Date.now() - 400),
    })
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).delete());
  await assertFails(bobDb.collection("user_directory").doc(ALICE_HANDLE).delete());

  // Owner can permanently delete their profile and directory entry
  await assertSucceeds(aliceDb.collection("user_directory").doc(ALICE_HANDLE).delete());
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



