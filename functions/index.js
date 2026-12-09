const {
  onDocumentCreated,
  onDocumentUpdated,
  onDocumentWritten,
} = require("firebase-functions/v2/firestore");
const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { initializeApp } = require("firebase-admin/app");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");
const { getMessaging } = require("firebase-admin/messaging");
const {
  DATABASE_ID,
  allocateAccountIdForUid,
  syncUserProfileToDirectory,
} = require("./accountIdService");

initializeApp();

const db = getFirestore(DATABASE_ID);

const INVALID_TOKEN_CODES = new Set([
  "messaging/invalid-registration-token",
  "messaging/registration-token-not-registered",
  "messaging/mismatch-sender-id",
]);

/**
 * Authenticated callable function for server-side account ID allocation.
 *
 * - Strictly derives UID from request.auth.uid (ignores any client-supplied UID).
 * - Uses Firestore transactions against the named MediaChat database to atomically
 *   reserve a cryptographically random 8-digit numeric ID ("00000000"-"99999999").
 * - Idempotent: returns existing valid 8-digit ID unchanged without regenerating.
 */
exports.allocateAccountId = onCall(
  {
    maxInstances: 40,
  },
  async (request) => {
    const uid = request.auth?.uid;
    if (!uid) {
      throw new HttpsError(
        "unauthenticated",
        "Sign in with Google before requesting an account ID."
      );
    }

    const payload = request.data && typeof request.data === "object" ? request.data : {};
    const displayNameHint =
      typeof payload.displayNameHint === "string"
        ? payload.displayNameHint
        : typeof request.auth.token?.name === "string"
          ? request.auth.token.name
          : null;
    const chatPublicKey =
      typeof payload.chatPublicKey === "string" ? payload.chatPublicKey : null;

    try {
      return await allocateAccountIdForUid({
        db,
        FieldValue,
        uid,
        displayNameHint,
        chatPublicKey,
      });
    } catch (error) {
      if (error instanceof HttpsError) throw error;
      const code =
        error && typeof error.code === "string" ? error.code : "internal";
      const mappedCode = [
        "unauthenticated",
        "invalid-argument",
        "not-found",
        "already-exists",
        "permission-denied",
        "resource-exhausted",
        "failed-precondition",
        "aborted",
        "unavailable",
      ].includes(code)
        ? code
        : "internal";
      throw new HttpsError(
        mappedCode,
        error?.message || "Failed to allocate account ID."
      );
    }
  }
);

/**
 * Keeps user_directory/{handle} synchronized when a user updates their displayName
 * or chatPublicKey in users/{uid}, and cleans up user_directory + account_id_aliases
 * when a user permanently deletes their account.
 */
exports.onUserProfileWritten = onDocumentWritten(
  {
    document: "users/{uid}",
    database: DATABASE_ID,
  },
  async (event) => {
    const uid = event.params.uid;
    const beforeData = event.data?.before?.exists ? event.data.before.data() : null;
    const afterData = event.data?.after?.exists ? event.data.after.data() : null;
    await syncUserProfileToDirectory({
      db,
      FieldValue,
      uid,
      beforeData,
      afterData,
    });
  }
);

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
