const {
  onDocumentCreated,
  onDocumentUpdated,
} = require("firebase-functions/v2/firestore");
const { onRequest } = require("firebase-functions/v2/https");
const { initializeApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");
const { getMessaging } = require("firebase-admin/messaging");
const { createHttpHandlers } = require("./public_id_service");

const DATABASE_ID = "ai-studio-android-synctask-d72423cc-e20f-4536-89fb-af27524de81b";

initializeApp();

const db = getFirestore(DATABASE_ID);
const auth = getAuth();
const publicIdHandlers = createHttpHandlers({ db, auth, FieldValue });

/**
 * Trusted server-side 8-digit TaskSync Public ID registration / ensure endpoint.
 * Authenticates the caller with Firebase Auth ID token and atomically assigns a unique 8-digit publicId.
 */
exports.registerPublicId = onRequest(
  { region: "us-central1", cors: false },
  publicIdHandlers.handleRegisterPublicIdHttp
);

/**
 * Authenticated, rate-limited exact 8-digit publicId lookup endpoint for friend search.
 * Enforces mutual block checks and profile visibility; never exposes email or private fields.
 */
exports.lookupUserByPublicId = onRequest(
  { region: "us-central1", cors: false },
  publicIdHandlers.handleLookupPublicIdHttp
);

/**
 * Authenticated permanent account identity cleanup endpoint (atomically deletes users/{uid},
 * publicUserIds/{publicId}, and user_presence/{uid}).
 */
exports.deleteAccountIdentity = onRequest(
  { region: "us-central1", cors: false },
  publicIdHandlers.handleDeleteAccountIdentityHttp
);

const INVALID_TOKEN_CODES = new Set([
  "messaging/invalid-registration-token",
  "messaging/registration-token-not-registered",
  "messaging/mismatch-sender-id",
]);

/**
 * Fetches all registered Android FCM tokens for a user under `/users/{uid}/fcm_tokens/*`,
 * sends a high-priority data-only FCM message, and removes stale/unregistered tokens.
 */
async function sendDataPushToUser(targetUid, dataPayload, ttlSeconds = 3600) {
  if (!targetUid) return;

  const tokensSnap = await db
    .collection("users")
    .doc(targetUid)
    .collection("fcm_tokens")
    .get();

  if (tokensSnap.empty) return;

  const tokenEntries = [];
  tokensSnap.forEach((doc) => {
    const token = doc.get("token");
    if (typeof token === "string" && token.trim().length > 0) {
      tokenEntries.push({ ref: doc.ref, token: token.trim() });
    }
  });
  if (tokenEntries.length === 0) return;

  // Ensure all FCM data values are strings
  const stringData = {};
  for (const [k, v] of Object.entries(dataPayload)) {
    if (v !== undefined && v !== null) {
      stringData[k] = String(v);
    }
  }

  const response = await getMessaging().sendEachForMulticast({
    tokens: tokenEntries.map((e) => e.token),
    data: stringData,
    android: {
      priority: "high",
      ttl: ttlSeconds * 1000,
    },
  });

  // Clean up dead/unregistered device tokens automatically
  const deletions = [];
  response.responses.forEach((res, idx) => {
    if (!res.success && res.error && INVALID_TOKEN_CODES.has(res.error.code)) {
      deletions.push(tokenEntries[idx].ref.delete().catch(() => {}));
    }
  });
  if (deletions.length > 0) {
    await Promise.all(deletions);
  }
}

/**
 * Instant closed-app push for encrypted chat messages.
 * Triggered whenever a message document is created in `friend_chats/{chatId}/messages/{messageId}`.
 */
exports.onChatMessageCreated = onDocumentCreated(
  {
    document: "friend_chats/{chatId}/messages/{messageId}",
    database: DATABASE_ID,
  },
  async (event) => {
    const data = event.data?.data();
    if (!data) return;

    const chatId = event.params.chatId;
    const messageId = event.params.messageId;
    const senderUid = data.senderUid || "";
    const senderName = data.senderName || "MediaChat";
    const messageType = data.messageType || "TEXT";

    let recipientUid = data.recipientUid || "";
    if (!recipientUid && Array.isArray(data.participants)) {
      recipientUid = data.participants.find((uid) => uid && uid !== senderUid) || "";
    }
    if (!recipientUid || recipientUid === senderUid) return;

    const timestampMillis =
      data.createdAt && typeof data.createdAt.toMillis === "function"
        ? data.createdAt.toMillis()
        : Date.now();

    await sendDataPushToUser(
      recipientUid,
      {
        type: "CHAT_MESSAGE",
        recipientUid,
        chatId,
        messageId,
        senderUid,
        senderName,
        messageType,
        timestampMillis,
      },
      24 * 60 * 60 // 24h TTL for chat messages
    );
  }
);

/**
 * Instant closed-app push for incoming audio/video call invitations.
 * Triggered when a new `friend_calls/{callId}` document is created in RINGING status.
 */
exports.onIncomingCallCreated = onDocumentCreated(
  {
    document: "friend_calls/{callId}",
    database: DATABASE_ID,
  },
  async (event) => {
    const data = event.data?.data();
    if (!data) return;
    if ((data.status || "").toUpperCase() !== "RINGING") return;

    const callId = event.params.callId;
    const callerUid = data.callerUid || "";
    const callerName = data.callerName || "MediaChat Caller";
    const calleeUid = data.calleeUid || "";
    const callType = (data.callType || "AUDIO").toUpperCase();

    if (!calleeUid || calleeUid === callerUid) return;

    const timestampMillis =
      data.createdAt && typeof data.createdAt.toMillis === "function"
        ? data.createdAt.toMillis()
        : Date.now();

    await sendDataPushToUser(
      calleeUid,
      {
        type: "INCOMING_CALL",
        calleeUid,
        callId,
        callerUid,
        callerName,
        callType,
        createdAtMillis: timestampMillis,
      },
      45 // 45s TTL matches incoming call ring timeout
    );
  }
);

/**
 * Instant closed-app push when a ringing call is cancelled, declined, accepted, or ended,
 * so the callee's closed device immediately stops ringing and logs a Missed Call if unanswered.
 */
exports.onCallStatusUpdated = onDocumentUpdated(
  {
    document: "friend_calls/{callId}",
    database: DATABASE_ID,
  },
  async (event) => {
    const before = event.data?.before?.data();
    const after = event.data?.after?.data();
    if (!before || !after) return;

    const prevStatus = (before.status || "").toUpperCase();
    const nextStatus = (after.status || "").toUpperCase();
    if (prevStatus === nextStatus) return;
    if (prevStatus !== "RINGING") return;

    const callId = event.params.callId;
    const callerUid = after.callerUid || "";
    const callerName = after.callerName || "MediaChat Caller";
    const calleeUid = after.calleeUid || "";
    const callType = (after.callType || "AUDIO").toUpperCase();
    const wasAnswered = after.answered === true || nextStatus === "ACTIVE";

    let pushType = "CALL_ENDED";
    if (nextStatus === "DECLINED") pushType = "CALL_DECLINED";
    else if (nextStatus === "ENDED" && !wasAnswered) pushType = "CALL_CANCELLED";

    if (calleeUid) {
      await sendDataPushToUser(
        calleeUid,
        {
          type: pushType,
          calleeUid,
          callId,
          callerUid,
          callerName,
          callType,
          wasAnswered: String(wasAnswered),
        },
        120
      );
    }
  }
);
