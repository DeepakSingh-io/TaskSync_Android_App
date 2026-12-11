const crypto = require("node:crypto");

const DEFAULT_DATABASE_ID =
  process.env.FIRESTORE_DATABASE_ID ||
  "ai-studio-android-synctask-d72423cc-e20f-4536-89fb-af27524de81b";

const PUBLIC_ID_VERSION = 2;
const PUBLIC_ID_REGEX = /^[0-9]{8}$/;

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

function sanitizeDisplayName(value, fallback = "TaskSync User") {
  if (typeof value !== "string") return fallback;
  const cleaned = value.trim().replace(/\s+/g, " ");
  return cleaned ? cleaned.slice(0, 60) : fallback;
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

function serializeValue(val) {
  if (val === null || val === undefined) return val;
  if (typeof val.toDate === "function") {
    return { __type: "Timestamp", iso: val.toDate().toISOString() };
  }
  if (val instanceof Date) {
    return { __type: "Date", iso: val.toISOString() };
  }
  if (Array.isArray(val)) {
    return val.map(serializeValue);
  }
  if (typeof val === "object") {
    const out = {};
    for (const [k, v] of Object.entries(val)) {
      out[k] = serializeValue(v);
    }
    return out;
  }
  return val;
}

function deserializeValue(val) {
  if (val === null || val === undefined) return val;
  if (Array.isArray(val)) {
    return val.map(deserializeValue);
  }
  if (typeof val === "object") {
    if ((val.__type === "Timestamp" || val.__type === "Date") && typeof val.iso === "string") {
      return new Date(val.iso);
    }
    const out = {};
    for (const [k, v] of Object.entries(val)) {
      out[k] = deserializeValue(v);
    }
    return out;
  }
  return val;
}

function initAdmin(databaseId = DEFAULT_DATABASE_ID) {
  const admin = require("firebase-admin");
  const { getFirestore } = require("firebase-admin/firestore");
  if (!admin.apps.length) {
    admin.initializeApp({
      credential: admin.credential.applicationDefault(),
      projectId: process.env.GCLOUD_PROJECT || process.env.FIREBASE_PROJECT_ID || undefined,
    });
  }
  return {
    admin,
    auth: admin.auth(),
    db: getFirestore(admin.app(), databaseId),
    FieldValue: admin.firestore.FieldValue,
  };
}

async function listAllAuthUsers(auth) {
  if (!auth || typeof auth.listUsers !== "function") {
    return [];
  }
  const users = [];
  let nextPageToken = undefined;
  do {
    const page = await auth.listUsers(1000, nextPageToken);
    for (const u of page.users || []) {
      users.push({
        uid: u.uid,
        email: u.email || "",
        displayName: u.displayName || "",
        photoURL: u.photoURL || "",
        disabled: Boolean(u.disabled),
        creationTime: u.metadata?.creationTime || null,
      });
    }
    nextPageToken = page.pageToken;
  } while (nextPageToken);
  return users;
}

function parseCliArgs(argv) {
  const flags = {
    apply: false,
    confirmMigration: false,
    confirmRollback: false,
    forceRotate: false,
    skipAuth: false,
    databaseId: DEFAULT_DATABASE_ID,
    backupOut: "",
    reportOut: "",
    backupIn: "",
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--apply") flags.apply = true;
    else if (arg === "--confirm-migration") flags.confirmMigration = true;
    else if (arg === "--confirm-rollback") flags.confirmRollback = true;
    else if (arg === "--force-rotate") flags.forceRotate = true;
    else if (arg === "--skip-auth") flags.skipAuth = true;
    else if (arg === "--database" && argv[i + 1]) flags.databaseId = argv[++i];
    else if (arg === "--backup-out" && argv[i + 1]) flags.backupOut = argv[++i];
    else if (arg === "--report-out" && argv[i + 1]) flags.reportOut = argv[++i];
    else if (arg === "--backup" && argv[i + 1]) flags.backupIn = argv[++i];
  }
  return flags;
}

module.exports = {
  DEFAULT_DATABASE_ID,
  PUBLIC_ID_VERSION,
  PUBLIC_ID_REGEX,
  isValidPublicId,
  generateSecurePublicId,
  sanitizeDisplayName,
  deriveUsername,
  serializeValue,
  deserializeValue,
  initAdmin,
  listAllAuthUsers,
  parseCliArgs,
};
