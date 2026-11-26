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
const ALICE_HANDLE = "ID-A1B2C3";
const BOB_HANDLE = "ID-X9Y8Z7";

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

test("Tasks & Projects CRUD, isolation, and schema bounds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const tasksRef = aliceDb.collection(`users/${ALICE_UID}/tasks`);

  await assertSucceeds(tasksRef.get());
  await assertSucceeds(tasksRef.doc("task_1").set(validTaskPayload()));
  await assertSucceeds(
    tasksRef.doc("task_1").update({
      completed: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(tasksRef.doc("task_ghost").set(validTaskPayload({ isAdmin: true })));
  await assertFails(bobDb.collection(`users/${ALICE_UID}/tasks`).doc("task_1").get());
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/projects`).doc("proj_1").set(validProjectPayload()));
});

test("User Directory & Profile creation: exact-ID get allowed, list/scraping denied, cross-user profile denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Atomic batch creating user_directory + users profile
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

  // Bob can exact-lookup Alice by ID, but CANNOT list user_directory or read Alice's private user doc
  await assertSucceeds(bobDb.collection("user_directory").doc(ALICE_HANDLE).get());
  await assertFails(bobDb.collection("user_directory").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
});

test("Friend Requests, Atomic Mutual Acceptance, Terminal State Lock, and Mutual-Friend Shared Items", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 3000);

  // Seed Alice & Bob directory profiles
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

  // Sharing BEFORE friendship is accepted must FAIL
  await assertFails(
    aliceDb.collection("shared_items").doc("share_early").set({
      senderUid: ALICE_UID,
      senderName: "Alice",
      senderHandle: ALICE_HANDLE,
      recipientUid: BOB_UID,
      title: "Premature share",
      notes: "Should be denied",
      priority: "MEDIUM",
      createdAt: new Date(Date.now() - 1000),
    })
  );

  // Bob queries incoming requests and accepts atomically with mutual friend documents
  await assertSucceeds(bobDb.collection("friend_requests").where("toUid", "==", BOB_UID).get());
  const acceptTime = new Date(Date.now() - 1000);
  const acceptBatch = bobDb.batch();
  acceptBatch.update(bobDb.collection("friend_requests").doc(reqId), {
    status: "ACCEPTED",
    updatedAt: acceptTime,
  });
  acceptBatch.set(bobDb.collection(`users/${BOB_UID}/friends`).doc(ALICE_UID), {
    friendUid: ALICE_UID,
    friendHandle: ALICE_HANDLE,
    friendName: "Alice",
    createdAt: acceptTime,
  });
  acceptBatch.set(bobDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID), {
    friendUid: BOB_UID,
    friendHandle: BOB_HANDLE,
    friendName: "Bob",
    createdAt: acceptTime,
  });
  await assertSucceeds(acceptBatch.commit());

  // Terminal state lock: Bob cannot mutate ACCEPTED request back to REJECTED
  await assertFails(
    bobDb.collection("friend_requests").doc(reqId).update({
      status: "REJECTED",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // While still friends, Alice cannot reset ACCEPTED request back to PENDING
  await assertFails(
    aliceDb.collection("friend_requests").doc(reqId).set({
      fromUid: ALICE_UID,
      fromHandle: ALICE_HANDLE,
      fromName: "Alice",
      toUid: BOB_UID,
      toHandle: BOB_HANDLE,
      toName: "Bob",
      status: "PENDING",
      createdAt: new Date(Date.now() - 400),
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Now Alice CAN share a task directly with accepted friend Bob
  await assertSucceeds(
    aliceDb.collection("shared_items").doc("share_1").set({
      senderUid: ALICE_UID,
      senderName: "Alice",
      senderHandle: ALICE_HANDLE,
      recipientUid: BOB_UID,
      title: "Review Q4 launch deck",
      notes: "Shared directly with accepted friend",
      priority: "HIGH",
      createdAt: new Date(Date.now() - 500),
    })
  );

  // Bob can query incoming shared items; Charlie cannot read or list
  await assertSucceeds(bobDb.collection("shared_items").where("recipientUid", "==", BOB_UID).get());
  await assertFails(charlieDb.collection("shared_items").doc("share_1").get());
  await assertFails(charlieDb.collection("shared_items").get());

  // After unfriending, Alice CAN re-send a friend request to Bob without PERMISSION_DENIED
  const unfriendBatch = aliceDb.batch();
  unfriendBatch.delete(aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID));
  unfriendBatch.delete(aliceDb.collection(`users/${BOB_UID}/friends`).doc(ALICE_UID));
  await assertSucceeds(unfriendBatch.commit());

  await assertSucceeds(
    aliceDb.collection("friend_requests").doc(reqId).set({
      fromUid: ALICE_UID,
      fromHandle: ALICE_HANDLE,
      fromName: "Alice",
      toUid: BOB_UID,
      toHandle: BOB_HANDLE,
      toName: "Bob",
      status: "PENDING",
      createdAt: new Date(Date.now() - 200),
      updatedAt: new Date(Date.now() - 200),
    })
  );
});

test("Encrypted Friend Chat: mutual-friend gating, ciphertext validation, participant isolation, and immutability", async () => {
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

  // Sending BEFORE mutual friendship must fail
  await assertFails(
    aliceDb.collection(`friend_chats/${chatId}/messages`).doc("msg_early").set(msgPayload)
  );

  // Seed mutual friendship
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).set({
      friendUid: BOB_UID,
      friendHandle: BOB_HANDLE,
      friendName: "Bob",
      createdAt: now,
    });
    await db.collection(`users/${BOB_UID}/friends`).doc(ALICE_UID).set({
      friendUid: ALICE_UID,
      friendHandle: ALICE_HANDLE,
      friendName: "Alice",
      createdAt: now,
    });
  });

  // Mutual friend Alice can send encrypted message; Bob can query it with participants filter
  await assertSucceeds(
    aliceDb.collection(`friend_chats/${chatId}/messages`).doc("msg_1").set(msgPayload)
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
  await assertFails(
    charlieDb.collection(`friend_chats/${chatId}/messages`).doc("msg_1").get()
  );
  await assertFails(
    charlieDb.collection(`friend_chats/${chatId}/messages`).get()
  );
  await assertFails(
    bobDb.collection(`friend_chats/${chatId}/messages`).doc("msg_1").delete()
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

test("Friend Audio/Video Calls & WebRTC Signals: mutual-friend gating, transitions, and participant isolation", async () => {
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

  await assertFails(aliceDb.collection("friend_calls").doc("call_early").set(callPayload));

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).set({
      friendUid: BOB_UID,
      friendHandle: BOB_HANDLE,
      friendName: "Bob",
      createdAt: now,
    });
    await db.collection(`users/${BOB_UID}/friends`).doc(ALICE_UID).set({
      friendUid: ALICE_UID,
      friendHandle: ALICE_HANDLE,
      friendName: "Alice",
      createdAt: now,
    });
  });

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

test("User Presence, Vault Cloud Config, Chat Summaries, Chat Reads, and Profile Settings", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 2000);
  const chatId = `${ALICE_UID}_${BOB_UID}`;

  // Seed mutual friendship
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).set({
      friendUid: BOB_UID,
      friendHandle: BOB_HANDLE,
      friendName: "Bob",
      createdAt: now,
    });
    await db.collection(`users/${BOB_UID}/friends`).doc(ALICE_UID).set({
      friendUid: ALICE_UID,
      friendHandle: ALICE_HANDLE,
      friendName: "Alice",
      createdAt: now,
    });
  });

  // Presence: Alice publishes (including live displayName); Bob (viewer) reads; Charlie denied
  await assertSucceeds(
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

  // Chat Thread Summary + Chat Read Marker
  await assertSucceeds(
    aliceDb.collection("friend_chats").doc(chatId).set({
      chatId,
      participants: [ALICE_UID, BOB_UID],
      lastMessageSenderUid: ALICE_UID,
      lastMessageSenderName: "Alice",
      lastMessageAtMillis: Date.now() - 500,
      lastMessageType: "DOCUMENT",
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

  // Owner can set/clear customNickname without altering immutable fields; peer cannot rename
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).update({
      customNickname: "Bobby Work",
    })
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).update({
      customNickname: "",
    })
  );
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).update({
      friendHandle: "ID-HACKED",
    })
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).update({
      customNickname: "Hijacked",
    })
  );
});

test("Assigned Normal & Alarm Tasks: create, incoming/outgoing queries, delete-for-me, delete-for-everyone, and isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 3000);

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection(`users/${ALICE_UID}/friends`).doc(BOB_UID).set({
      friendUid: BOB_UID,
      friendHandle: BOB_HANDLE,
      friendName: "Bob",
      createdAt: now,
    });
    await db.collection(`users/${BOB_UID}/friends`).doc(ALICE_UID).set({
      friendUid: ALICE_UID,
      friendHandle: ALICE_HANDLE,
      friendName: "Alice",
      createdAt: now,
    });
  });

  // Alice assigns a NORMAL task to Bob
  await assertSucceeds(
    aliceDb.collection("shared_items").doc("assign_normal_1").set({
      senderUid: ALICE_UID,
      senderName: "Alice",
      senderHandle: ALICE_HANDLE,
      recipientUid: BOB_UID,
      recipientName: "Bob",
      recipientHandle: BOB_HANDLE,
      title: "Prepare sprint notes",
      notes: "Add blockers before standup",
      priority: "MEDIUM",
      taskKind: "NORMAL",
      deletedForEveryone: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Alice assigns an ALARM task to Bob
  const futureAlarmMs = Date.now() + 3600_000;
  await assertSucceeds(
    aliceDb.collection("shared_items").doc("assign_alarm_1").set({
      senderUid: ALICE_UID,
      senderName: "Alice",
      senderHandle: ALICE_HANDLE,
      recipientUid: BOB_UID,
      recipientName: "Bob",
      recipientHandle: BOB_HANDLE,
      title: "Join release call",
      notes: "Exact alarm reminder",
      priority: "URGENT",
      taskKind: "ALARM",
      alarmTimeMillis: futureAlarmMs,
      deletedForEveryone: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Both sender (outgoing) and recipient (incoming) can query their assigned items; Charlie denied
  await assertSucceeds(aliceDb.collection("shared_items").where("senderUid", "==", ALICE_UID).get());
  await assertSucceeds(bobDb.collection("shared_items").where("recipientUid", "==", BOB_UID).get());
  await assertFails(charlieDb.collection("shared_items").doc("assign_alarm_1").get());

  // Arbitrary title tampering without delete-for-everyone is denied
  await assertFails(
    aliceDb.collection("shared_items").doc("assign_normal_1").update({
      title: "Tampered title",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Bob can delete-for-me on assign_normal_1
  await assertSucceeds(
    bobDb.collection("shared_items").doc("assign_normal_1").update({
      deletedForUids: [BOB_UID],
      updatedAt: new Date(Date.now() - 900),
    })
  );

  // Alice (sender) can delete-for-everyone on assign_alarm_1
  await assertSucceeds(
    aliceDb.collection("shared_items").doc("assign_alarm_1").update({
      title: "Deleted task",
      notes: "",
      alarmTimeMillis: 0,
      deletedForEveryone: true,
      deletedByUid: ALICE_UID,
      deletedByName: "Alice",
      updatedAt: new Date(Date.now() - 800),
    })
  );

  // Bob (recipient) can also delete-for-everyone on assign_normal_1
  await assertSucceeds(
    bobDb.collection("shared_items").doc("assign_normal_1").update({
      title: "Deleted task",
      notes: "",
      alarmTimeMillis: 0,
      deletedForEveryone: true,
      deletedByUid: BOB_UID,
      deletedByName: "Bob",
      updatedAt: new Date(Date.now() - 700),
    })
  );

  // Charlie cannot update or delete either item
  await assertFails(
    charlieDb.collection("shared_items").doc("assign_alarm_1").update({
      deletedForUids: [CHARLIE_UID],
      updatedAt: new Date(Date.now() - 600),
    })
  );
  await assertFails(
    charlieDb.collection("shared_items").doc("assign_alarm_1").delete()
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








