const crypto = require("node:crypto");

const PUBLIC_ID_VERSION = 2;
const PUBLIC_ID_REGEX = /^[0-9]{8}$/;
const DEFAULT_MAX_RETRIES = 25;
const DEFAULT_LOOKUP_WINDOW_MS = 60_000;
const DEFAULT_LOOKUP_MAX_PER_WINDOW = 30;

function isValidPublicId(value) {
  return typeof value === "string" && PUBLIC_ID_REGEX.test(value);
}

function generateSecurePublicId(randomIntFn = crypto.randomInt) {
  const value = randomIntFn(0, 100_000_000);
  if (!Number.isInteger(value) || value < 0 || value >= 100_000_000) {
    throw new Error("Secure random generator returned an out-of-range value.");
  }
  return String(value).padStart(8, "0");
}

function sanitizeShortString(value, maxLength, fallback = "") {
  if (typeof value !== "string") return fallback;
  const cleaned = value.trim().replace(/\s+/g, " ");
  if (!cleaned) return fallback;
  return cleaned.slice(0, maxLength);
}

function sanitizePhotoUrl(value) {
  if (typeof value !== "string") return "";
  const trimmed = value.trim();
  if (!trimmed || trimmed.length > 2048) return "";
  if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
    return trimmed;
  }
  return "";
}

function deriveUsername(preferredUsername, displayName, email) {
  const candidates = [
    preferredUsername,
    typeof email === "string" && email.includes("@") ? email.split("@")[0] : "",
    displayName,
  ];
  for (const candidate of candidates) {
    if (typeof candidate !== "string") continue;
    const normalized = candidate
      .trim()
      .toLowerCase()
      .replace(/[^a-z0-9._-]+/g, "_")
      .replace(/^_+|_+$/g, "")
      .slice(0, 40);
    if (normalized.length >= 2) {
      return normalized;
    }
  }
  return "tasksync_user";
}

function isRetryableTransactionError(err) {
  if (!err) return false;
  const code = err.code;
  const msg = String(err.message || "").toLowerCase();
  return (
    code === 10 ||
    code === "aborted" ||
    code === "ABORTED" ||
    msg.includes("aborted") ||
    msg.includes("contention") ||
    msg.includes("too much contention")
  );
}

class SlidingWindowRateLimiter {
  constructor({
    windowMs = DEFAULT_LOOKUP_WINDOW_MS,
    maxRequests = DEFAULT_LOOKUP_MAX_PER_WINDOW,
    nowFn = () => Date.now(),
  } = {}) {
    this.windowMs = windowMs;
    this.maxRequests = maxRequests;
    this.nowFn = nowFn;
    this.buckets = new Map();
  }

  check(key) {
    const now = this.nowFn();
    const cutoff = now - this.windowMs;
    const timestamps = (this.buckets.get(key) || []).filter((ts) => ts > cutoff);
    if (timestamps.length >= this.maxRequests) {
      const oldest = timestamps[0];
      const retryAfterSec = Math.max(1, Math.ceil((oldest + this.windowMs - now) / 1000));
      this.buckets.set(key, timestamps);
      return { allowed: false, retryAfterSec };
    }
    timestamps.push(now);
    this.buckets.set(key, timestamps);
    if (this.buckets.size > 10_000) {
      for (const [bucketKey, list] of this.buckets.entries()) {
        if (list.length === 0 || list[list.length - 1] <= cutoff) {
          this.buckets.delete(bucketKey);
        }
      }
    }
    return { allowed: true, retryAfterSec: 0 };
  }
}

function serializeTimestampMillis(value) {
  if (!value) return null;
  if (typeof value.toMillis === "function") return value.toMillis();
  if (value instanceof Date) return value.getTime();
  if (typeof value === "number" && Number.isFinite(value)) return value;
  return null;
}

function toPublicProfileResponse(uid, data) {
  return {
    uid,
    publicId: data.publicId,
    username: data.username || "",
    displayName: data.displayName || "TaskSync User",
    photoUrl: data.photoUrl || "",
    chatPublicKey: data.chatPublicKey || "",
  };
}

function toOwnerProfileResponse(uid, data) {
  return {
    uid,
    publicId: data.publicId,
    username: data.username || "",
    displayName: data.displayName || "TaskSync User",
    email: data.email || "",
    photoUrl: data.photoUrl || "",
    publicIdVersion: data.publicIdVersion || PUBLIC_ID_VERSION,
    chatPublicKey: data.chatPublicKey || "",
    showOnlineStatus: typeof data.showOnlineStatus === "boolean" ? data.showOnlineStatus : true,
    deletionScheduledAtMillis:
      typeof data.deletionScheduledAtMillis === "number" ? data.deletionScheduledAtMillis : 0,
    createdAtMillis: serializeTimestampMillis(data.createdAt),
    updatedAtMillis: serializeTimestampMillis(data.updatedAt),
  };
}

/**
 * Atomically registers or ensures a trusted server-assigned 8-digit publicId for an authenticated
 * Firebase Auth user.
 *
 * Guarantees:
 * - Preserves existing Firebase Auth UID untouched.
 * - Idempotent for accounts already on publicIdVersion >= 2 with a valid 8-digit publicId.
 * - Automatically upgrades unmigrated legacy accounts (pre-v2) by assigning a brand-new unique
 *   8-digit publicId (strictly different from any previous handle) and retiring old directory entries.
 * - Uses atomic Firestore transactions on both `users/{uid}` and `publicUserIds/{publicId}` with
 *   collision and contention retries so simultaneous requests never allocate duplicates.
 */
async function registerOrEnsurePublicId({
  db,
  FieldValue,
  authUser,
  profileHints = {},
  maxRetries = DEFAULT_MAX_RETRIES,
  randomIntFn = crypto.randomInt,
}) {
  if (!authUser || typeof authUser.uid !== "string" || !authUser.uid.trim()) {
    const err = new Error("Authenticated Firebase UID is required.");
    err.statusCode = 401;
    err.code = "UNAUTHENTICATED";
    throw err;
  }

  const uid = authUser.uid.trim();
  const userRef = db.collection("users").doc(uid);
  const nowSentinel = () =>
    FieldValue && typeof FieldValue.serverTimestamp === "function"
      ? FieldValue.serverTimestamp()
      : new Date();

  let lastError = null;
  for (let attempt = 1; attempt <= maxRetries; attempt++) {
    try {
      const result = await db.runTransaction(async (tx) => {
        const userSnap = await tx.get(userRef);
        const existing = userSnap.exists ? userSnap.data() || {} : null;

        // 1. Idempotent fast-path: user already migrated / created on trusted v2 8-digit publicId
        if (
          existing &&
          Number(existing.publicIdVersion || 0) >= PUBLIC_ID_VERSION &&
          isValidPublicId(existing.publicId)
        ) {
          const publicIdRef = db.collection("publicUserIds").doc(existing.publicId);
          const publicIdSnap = await tx.get(publicIdRef);

          if (publicIdSnap.exists && publicIdSnap.data()?.uid === uid) {
            // Optional one-time backfill of missing chatPublicKey without modifying identity fields
            const hintChatKey = sanitizeShortString(profileHints.chatPublicKey, 512, "");
            if (hintChatKey && !existing.chatPublicKey) {
              const updatedAt = nowSentinel();
              tx.update(userRef, { chatPublicKey: hintChatKey, updatedAt });
              return {
                profile: toOwnerProfileResponse(uid, {
                  ...existing,
                  chatPublicKey: hintChatKey,
                }),
                assignedNow: false,
                migratedFromOldId: null,
              };
            }
            return {
              profile: toOwnerProfileResponse(uid, existing),
              assignedNow: false,
              migratedFromOldId: null,
            };
          }

          // Repair missing publicUserIds index entry for an already-v2 user without changing their publicId
          if (!publicIdSnap.exists) {
            tx.set(publicIdRef, {
              uid,
              createdAt: existing.createdAt || nowSentinel(),
            });
            return {
              profile: toOwnerProfileResponse(uid, existing),
              assignedNow: false,
              migratedFromOldId: null,
            };
          }
          // Extremely rare corruption: publicId index belongs to someone else -> fall through to allocate fresh unique ID
        }

        // 2. New user OR unmigrated legacy account -> allocate a brand-new unique 8-digit publicId
        const oldId =
          (existing && (existing.publicId || existing.handle)) || null;
        let candidate = generateSecurePublicId(randomIntFn);
        if (oldId && candidate === oldId) {
          candidate = generateSecurePublicId(randomIntFn);
          if (candidate === oldId) {
            return { retry: true };
          }
        }

        const publicIdRef = db.collection("publicUserIds").doc(candidate);
        const publicIdSnap = await tx.get(publicIdRef);
        if (publicIdSnap.exists) {
          return { retry: true };
        }

        // Clean up retired legacy user_directory doc if owned by this UID so old ID stops resolving
        let oldDirRefToDelete = null;
        if (oldId && typeof oldId === "string" && oldId.trim().length > 0) {
          const oldDirRef = db.collection("user_directory").doc(oldId.trim());
          const oldDirSnap = await tx.get(oldDirRef);
          if (oldDirSnap.exists && oldDirSnap.data()?.uid === uid) {
            oldDirRefToDelete = oldDirRef;
          }
        }

        const displayName = sanitizeShortString(
          (existing && existing.displayName) ||
            profileHints.displayName ||
            authUser.name ||
            (authUser.email ? authUser.email.split("@")[0] : ""),
          60,
          "TaskSync User"
        );
        const email =
          typeof authUser.email === "string" && authUser.email.trim()
            ? authUser.email.trim().slice(0, 320)
            : typeof existing?.email === "string"
            ? existing.email.trim().slice(0, 320)
            : "";
        const username = deriveUsername(
          (existing && existing.username) || profileHints.username,
          displayName,
          email
        );
        const photoUrl = sanitizePhotoUrl(
          (existing && existing.photoUrl) || profileHints.photoUrl || authUser.picture || ""
        );
        const chatPublicKey = sanitizeShortString(
          (existing && existing.chatPublicKey) || profileHints.chatPublicKey || "",
          512,
          ""
        );
        const showOnlineStatus =
          typeof existing?.showOnlineStatus === "boolean"
            ? existing.showOnlineStatus
            : typeof profileHints.showOnlineStatus === "boolean"
            ? profileHints.showOnlineStatus
            : true;
        const deletionScheduledAtMillis =
          typeof existing?.deletionScheduledAtMillis === "number" &&
          existing.deletionScheduledAtMillis >= 0
            ? existing.deletionScheduledAtMillis
            : 0;

        const ts = nowSentinel();
        const createdAt = existing?.createdAt || ts;

        const canonicalProfile = {
          uid,
          publicId: candidate,
          username,
          displayName,
          email,
          photoUrl,
          publicIdVersion: PUBLIC_ID_VERSION,
          chatPublicKey,
          showOnlineStatus,
          deletionScheduledAtMillis,
          createdAt,
          updatedAt: ts,
        };

        tx.set(publicIdRef, {
          uid,
          createdAt: ts,
        });
        tx.set(userRef, canonicalProfile);
        if (oldDirRefToDelete) {
          tx.delete(oldDirRefToDelete);
        }

        return {
          profile: toOwnerProfileResponse(uid, canonicalProfile),
          assignedNow: true,
          migratedFromOldId: oldId,
        };
      });

      if (result && result.retry) {
        continue;
      }
      return result;
    } catch (err) {
      lastError = err;
      if (isRetryableTransactionError(err) && attempt < maxRetries) {
        continue;
      }
      throw err;
    }
  }

  const err = new Error(
    `Failed to allocate a unique 8-digit TaskSync publicId after ${maxRetries} attempts.`
  );
  err.statusCode = 503;
  err.code = "PUBLIC_ID_ALLOCATION_EXHAUSTED";
  err.cause = lastError;
  throw err;
}

/**
 * Authenticated, rate-limited, privacy-enforcing lookup of a user by their exact 8-digit publicId.
 *
 * Security guarantees:
 * - Accepts ONLY exact 8-digit numeric strings (^[0-9]{8}$); old formats are rejected.
 * - Enforces per-caller rate limiting.
 * - Enforces mutual block checks and profile visibility settings (EVERYONE / MUTUAL_FRIENDS / SELECTED_FRIENDS).
 * - NEVER returns private fields such as email, credentials, or auth tokens.
 */
async function lookupUserByPublicId({
  db,
  callerUid,
  rawPublicId,
  rateLimiter,
}) {
  if (!callerUid || typeof callerUid !== "string") {
    const err = new Error("Authentication required.");
    err.statusCode = 401;
    err.code = "UNAUTHENTICATED";
    throw err;
  }

  if (rateLimiter) {
    const rate = rateLimiter.check(callerUid);
    if (!rate.allowed) {
      const err = new Error("Too many ID lookup requests. Please wait a moment and try again.");
      err.statusCode = 429;
      err.code = "RATE_LIMITED";
      err.retryAfterSec = rate.retryAfterSec;
      throw err;
    }
  }

  const normalized = typeof rawPublicId === "string" ? rawPublicId.trim() : "";
  if (!isValidPublicId(normalized)) {
    const err = new Error("TaskSync Public ID must be exactly 8 numeric digits.");
    err.statusCode = 400;
    err.code = "INVALID_PUBLIC_ID";
    throw err;
  }

  const publicIdSnap = await db.collection("publicUserIds").doc(normalized).get();
  if (!publicIdSnap.exists) {
    return { found: false, user: null };
  }

  const targetUid = publicIdSnap.data()?.uid;
  if (typeof targetUid !== "string" || !targetUid.trim()) {
    return { found: false, user: null };
  }

  const userSnap = await db.collection("users").doc(targetUid).get();
  if (!userSnap.exists) {
    return { found: false, user: null };
  }

  const userData = userSnap.data() || {};
  if (userData.publicId !== normalized) {
    return { found: false, user: null };
  }

  // Enforce mutual blocks and profile visibility when looking up another user
  if (targetUid !== callerUid) {
    const [callerBlockedTarget, targetBlockedCaller, prefsSnap] = await Promise.all([
      db.collection("users").doc(callerUid).collection("blocked_users").doc(targetUid).get(),
      db.collection("users").doc(targetUid).collection("blocked_users").doc(callerUid).get(),
      db.collection("users").doc(targetUid).collection("account_preferences").doc("primary").get(),
    ]);

    if (callerBlockedTarget.exists || targetBlockedCaller.exists) {
      return { found: false, user: null };
    }

    if (prefsSnap.exists) {
      const prefs = prefsSnap.data() || {};
      const visibility = prefs.profileVisibility || "EVERYONE";
      if (visibility === "MUTUAL_FRIENDS") {
        const [targetHasCaller, callerHasTarget] = await Promise.all([
          db.collection("users").doc(targetUid).collection("friends").doc(callerUid).get(),
          db.collection("users").doc(callerUid).collection("friends").doc(targetUid).get(),
        ]);
        if (!targetHasCaller.exists || !callerHasTarget.exists) {
          return { found: false, user: null };
        }
      } else if (visibility === "SELECTED_FRIENDS") {
        const allowed = Array.isArray(prefs.selectedProfileViewerUids)
          ? prefs.selectedProfileViewerUids
          : [];
        if (!allowed.includes(callerUid)) {
          return { found: false, user: null };
        }
      }
    }
  }

  return {
    found: true,
    user: toPublicProfileResponse(targetUid, userData),
  };
}

/**
 * Atomically deletes a user's `users/{uid}`, `publicUserIds/{publicId}`, and `user_presence/{uid}`
 * identity documents during confirmed permanent account deletion.
 */
async function deleteAccountIdentity({ db, callerUid }) {
  if (!callerUid || typeof callerUid !== "string") {
    const err = new Error("Authentication required.");
    err.statusCode = 401;
    err.code = "UNAUTHENTICATED";
    throw err;
  }

  const uid = callerUid.trim();
  const userRef = db.collection("users").doc(uid);
  const presenceRef = db.collection("user_presence").doc(uid);

  return db.runTransaction(async (tx) => {
    const userSnap = await tx.get(userRef);
    const existing = userSnap.exists ? userSnap.data() || {} : null;
    const publicId = existing && isValidPublicId(existing.publicId) ? existing.publicId : null;

    let publicIdRefToDelete = null;
    if (publicId) {
      const publicIdRef = db.collection("publicUserIds").doc(publicId);
      const publicIdSnap = await tx.get(publicIdRef);
      if (publicIdSnap.exists && publicIdSnap.data()?.uid === uid) {
        publicIdRefToDelete = publicIdRef;
      }
    }

    if (userSnap.exists) {
      tx.delete(userRef);
    }
    if (publicIdRefToDelete) {
      tx.delete(publicIdRefToDelete);
    }
    tx.delete(presenceRef);

    return {
      deletedUid: uid,
      releasedPublicId: publicIdRefToDelete ? publicId : null,
    };
  });
}

function setSecurityHeaders(res) {
  res.set("Cache-Control", "no-store");
  res.set("Pragma", "no-cache");
  res.set("X-Content-Type-Options", "nosniff");
}

async function authenticateBearerRequest(req, auth) {
  const authHeader =
    (req.headers && (req.headers.authorization || req.headers.Authorization)) || "";
  if (typeof authHeader !== "string" || !authHeader.startsWith("Bearer ")) {
    const err = new Error("Missing Bearer Firebase ID token.");
    err.statusCode = 401;
    err.code = "UNAUTHENTICATED";
    throw err;
  }
  const idToken = authHeader.slice("Bearer ".length).trim();
  if (!idToken) {
    const err = new Error("Empty Bearer Firebase ID token.");
    err.statusCode = 401;
    err.code = "UNAUTHENTICATED";
    throw err;
  }
  try {
    return await auth.verifyIdToken(idToken);
  } catch (_verifyErr) {
    const err = new Error("Invalid or expired Firebase ID token.");
    err.statusCode = 401;
    err.code = "INVALID_TOKEN";
    throw err;
  }
}

function handleErrorResponse(res, err) {
  const status = err && Number.isInteger(err.statusCode) ? err.statusCode : 500;
  if (err && err.retryAfterSec) {
    res.set("Retry-After", String(err.retryAfterSec));
  }
  res.status(status).json({
    error: {
      code: (err && err.code) || "INTERNAL_ERROR",
      message:
        status >= 500
          ? "Internal identity service error."
          : (err && err.message) || "Request failed.",
    },
  });
}

function createHttpHandlers({
  db,
  auth,
  FieldValue,
  rateLimiter = new SlidingWindowRateLimiter(),
  randomIntFn = crypto.randomInt,
}) {
  async function handleRegisterPublicIdHttp(req, res) {
    setSecurityHeaders(res);
    if (req.method !== "POST") {
      res.status(405).json({ error: { code: "METHOD_NOT_ALLOWED", message: "Use POST." } });
      return;
    }

    try {
      const decodedToken = await authenticateBearerRequest(req, auth);
      const body = req.body && typeof req.body === "object" ? req.body : {};

      // Strictly block any client attempt to choose or spoof publicId / handle / uid
      if (
        Object.prototype.hasOwnProperty.call(body, "publicId") ||
        Object.prototype.hasOwnProperty.call(body, "handle") ||
        (Object.prototype.hasOwnProperty.call(body, "uid") && body.uid !== decodedToken.uid)
      ) {
        res.status(400).json({
          error: {
            code: "CLIENT_PUBLIC_ID_FORBIDDEN",
            message: "Public IDs are assigned exclusively by the server.",
          },
        });
        return;
      }

      const result = await registerOrEnsurePublicId({
        db,
        FieldValue,
        authUser: decodedToken,
        profileHints: {
          displayName: body.displayName,
          username: body.username,
          photoUrl: body.photoUrl,
          chatPublicKey: body.chatPublicKey,
          showOnlineStatus: body.showOnlineStatus,
        },
        randomIntFn,
      });

      res.status(200).json({
        profile: result.profile,
        assignedNow: result.assignedNow,
      });
    } catch (err) {
      handleErrorResponse(res, err);
    }
  }

  async function handleLookupPublicIdHttp(req, res) {
    setSecurityHeaders(res);
    if (req.method !== "GET") {
      res.status(405).json({ error: { code: "METHOD_NOT_ALLOWED", message: "Use GET." } });
      return;
    }

    try {
      const decodedToken = await authenticateBearerRequest(req, auth);
      const rawPublicId =
        req.query && typeof req.query.publicId === "string" ? req.query.publicId : "";

      const result = await lookupUserByPublicId({
        db,
        callerUid: decodedToken.uid,
        rawPublicId,
        rateLimiter,
      });

      if (!result.found) {
        res.status(404).json({
          found: false,
          error: {
            code: "USER_NOT_FOUND",
            message: "No user found for that 8-digit TaskSync ID.",
          },
        });
        return;
      }

      res.status(200).json({
        found: true,
        user: result.user,
      });
    } catch (err) {
      handleErrorResponse(res, err);
    }
  }

  async function handleDeleteAccountIdentityHttp(req, res) {
    setSecurityHeaders(res);
    if (req.method !== "POST") {
      res.status(405).json({ error: { code: "METHOD_NOT_ALLOWED", message: "Use POST." } });
      return;
    }

    try {
      const decodedToken = await authenticateBearerRequest(req, auth);
      const result = await deleteAccountIdentity({
        db,
        callerUid: decodedToken.uid,
      });
      res.status(200).json(result);
    } catch (err) {
      handleErrorResponse(res, err);
    }
  }

  return {
    handleRegisterPublicIdHttp,
    handleLookupPublicIdHttp,
    handleDeleteAccountIdentityHttp,
  };
}

module.exports = {
  PUBLIC_ID_VERSION,
  PUBLIC_ID_REGEX,
  isValidPublicId,
  generateSecurePublicId,
  deriveUsername,
  SlidingWindowRateLimiter,
  registerOrEnsurePublicId,
  lookupUserByPublicId,
  deleteAccountIdentity,
  createHttpHandlers,
};
