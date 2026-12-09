const GOOGLE_JWKS_URL =
  "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";
const DEFAULT_TURNIX_API_URL = "https://turnix.io/api/v1/credentials/ice";
const DEFAULT_TTL_SECONDS = 3600;
const MIN_TTL_SECONDS = 300;
const MAX_TTL_SECONDS = 86400;
const DEFAULT_RATE_LIMIT_PER_MIN = 10;
const CLOCK_SKEW_SECONDS = 60;
const DEFAULT_JWKS_CACHE_MS = 60 * 60 * 1000;
const UPSTREAM_TIMEOUT_MS = 8000;

const jwksCache = {
  keysByKid: new Map(),
  expiresAtMs: 0,
};

const uidRateLimitWindows = new Map();

function securityHeaders(extra = {}) {
  return {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store, no-cache, must-revalidate",
    "Pragma": "no-cache",
    "X-Content-Type-Options": "nosniff",
    "Referrer-Policy": "no-referrer",
    ...extra,
  };
}

function jsonResponse(status, body, extraHeaders = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: securityHeaders(extraHeaders),
  });
}

function base64UrlToUint8Array(base64Url) {
  if (typeof base64Url !== "string" || base64Url.length === 0) {
    throw new Error("Invalid base64url segment");
  }
  const normalized = base64Url.replace(/-/g, "+").replace(/_/g, "/");
  const padding = (4 - (normalized.length % 4)) % 4;
  const padded = normalized + "=".repeat(padding);
  const binary = atob(padded);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

function decodeJwtJsonPart(segment) {
  const bytes = base64UrlToUint8Array(segment);
  const text = new TextDecoder().decode(bytes);
  return JSON.parse(text);
}

function parseCacheControlMaxAgeMs(cacheControlHeader) {
  if (!cacheControlHeader || typeof cacheControlHeader !== "string") {
    return DEFAULT_JWKS_CACHE_MS;
  }
  const match = cacheControlHeader.match(/max-age=(\d+)/i);
  if (!match) return DEFAULT_JWKS_CACHE_MS;
  const seconds = Number.parseInt(match[1], 10);
  if (!Number.isFinite(seconds) || seconds <= 0) return DEFAULT_JWKS_CACHE_MS;
  return Math.min(seconds * 1000, 6 * 60 * 60 * 1000);
}

async function importRsaPublicKeyFromJwk(jwk, cryptoApi) {
  return cryptoApi.subtle.importKey(
    "jwk",
    {
      kty: jwk.kty,
      n: jwk.n,
      e: jwk.e,
      alg: "RS256",
      ext: true,
    },
    {
      name: "RSASSA-PKCS1-v1_5",
      hash: "SHA-256",
    },
    false,
    ["verify"]
  );
}

async function getGooglePublicKey(kid, deps, forceRefresh = false) {
  const nowMs = deps.nowMs();
  if (
    !forceRefresh &&
    jwksCache.expiresAtMs > nowMs &&
    jwksCache.keysByKid.has(kid)
  ) {
    return jwksCache.keysByKid.get(kid);
  }

  const response = await deps.fetch(deps.jwksUrl || GOOGLE_JWKS_URL, {
    method: "GET",
    headers: { Accept: "application/json" },
  });
  if (!response.ok) {
    throw new Error(`Unable to fetch Firebase JWKS (${response.status})`);
  }

  const payload = await response.json();
  const keys = Array.isArray(payload?.keys) ? payload.keys : [];
  const nextMap = new Map();
  for (const jwk of keys) {
    if (jwk && typeof jwk.kid === "string" && jwk.kty === "RSA" && jwk.n && jwk.e) {
      const imported = await importRsaPublicKeyFromJwk(jwk, deps.crypto);
      nextMap.set(jwk.kid, imported);
    }
  }

  jwksCache.keysByKid = nextMap;
  jwksCache.expiresAtMs =
    nowMs + parseCacheControlMaxAgeMs(response.headers?.get("cache-control"));

  return jwksCache.keysByKid.get(kid) || null;
}

export function resetCachesForTesting() {
  jwksCache.keysByKid.clear();
  jwksCache.expiresAtMs = 0;
  uidRateLimitWindows.clear();
}

export async function verifyFirebaseIdToken(idToken, projectId, deps) {
  if (!idToken || typeof idToken !== "string") {
    throw new Error("Missing Firebase ID token");
  }
  if (!projectId || typeof projectId !== "string") {
    throw new Error("Missing FIREBASE_PROJECT_ID configuration");
  }

  const parts = idToken.split(".");
  if (parts.length !== 3) {
    throw new Error("Malformed JWT");
  }

  const [encodedHeader, encodedPayload, encodedSignature] = parts;
  let header;
  let payload;
  try {
    header = decodeJwtJsonPart(encodedHeader);
    payload = decodeJwtJsonPart(encodedPayload);
  } catch {
    throw new Error("Invalid JWT encoding");
  }

  if (header?.alg !== "RS256" || typeof header?.kid !== "string" || !header.kid) {
    throw new Error("Unsupported JWT header");
  }

  const nowSeconds = Math.floor(deps.nowMs() / 1000);
  const expectedIssuer = `https://securetoken.google.com/${projectId}`;

  if (payload?.aud !== projectId) {
    throw new Error("Invalid token audience");
  }
  if (payload?.iss !== expectedIssuer) {
    throw new Error("Invalid token issuer");
  }
  if (typeof payload?.sub !== "string" || payload.sub.trim().length === 0 || payload.sub.length > 128) {
    throw new Error("Invalid token subject");
  }
  if (typeof payload?.exp !== "number" || payload.exp <= nowSeconds - CLOCK_SKEW_SECONDS) {
    throw new Error("Token expired");
  }
  if (typeof payload?.iat !== "number" || payload.iat > nowSeconds + CLOCK_SKEW_SECONDS) {
    throw new Error("Invalid token issued-at time");
  }
  if (typeof payload?.auth_time !== "number" || payload.auth_time > nowSeconds + CLOCK_SKEW_SECONDS) {
    throw new Error("Invalid token auth_time");
  }

  let publicKey = await getGooglePublicKey(header.kid, deps, false);
  if (!publicKey) {
    publicKey = await getGooglePublicKey(header.kid, deps, true);
  }
  if (!publicKey) {
    throw new Error("Unknown signing key");
  }

  const signingInput = new TextEncoder().encode(`${encodedHeader}.${encodedPayload}`);
  const signatureBytes = base64UrlToUint8Array(encodedSignature);

  const valid = await deps.crypto.subtle.verify(
    { name: "RSASSA-PKCS1-v1_5" },
    publicKey,
    signatureBytes,
    signingInput
  );
  if (!valid) {
    throw new Error("Invalid token signature");
  }

  return {
    uid: payload.sub,
    exp: payload.exp,
  };
}

function checkRateLimit(uid, maxPerMinute, nowMs) {
  const windowMs = 60_000;
  const existing = uidRateLimitWindows.get(uid);
  if (!existing || nowMs - existing.windowStartMs >= windowMs) {
    uidRateLimitWindows.set(uid, { windowStartMs: nowMs, count: 1 });
    return { allowed: true, retryAfterSeconds: 0 };
  }
  if (existing.count >= maxPerMinute) {
    const remainingMs = Math.max(1000, windowMs - (nowMs - existing.windowStartMs));
    return { allowed: false, retryAfterSeconds: Math.ceil(remainingMs / 1000) };
  }
  existing.count += 1;
  return { allowed: true, retryAfterSeconds: 0 };
}

function sanitizeClientIp(rawIp) {
  if (!rawIp || typeof rawIp !== "string") return null;
  const trimmed = rawIp.trim();
  // Allow valid IPv4 or IPv6 strings only; strip anything unexpected
  if (/^[0-9a-fA-F:.]{3,45}$/.test(trimmed)) {
    return trimmed;
  }
  return null;
}

function parseTtlSeconds(rawTtl) {
  const parsed = Number.parseInt(String(rawTtl ?? DEFAULT_TTL_SECONDS), 10);
  if (!Number.isFinite(parsed)) return DEFAULT_TTL_SECONDS;
  return Math.max(MIN_TTL_SECONDS, Math.min(MAX_TTL_SECONDS, parsed));
}

function isAllowedIceUrl(url) {
  if (typeof url !== "string") return false;
  const trimmed = url.trim();
  return /^(stun|stuns|turn|turns):[a-zA-Z0-9._:\-[\]]+(\?transport=(udp|tcp))?$/i.test(
    trimmed
  );
}

export function normalizeIceServers(rawIceServers) {
  if (!Array.isArray(rawIceServers)) return [];

  const normalized = [];
  for (const entry of rawIceServers) {
    if (!entry || typeof entry !== "object") continue;

    const rawUrls = Array.isArray(entry.urls)
      ? entry.urls
      : typeof entry.urls === "string"
        ? [entry.urls]
        : typeof entry.url === "string"
          ? [entry.url]
          : [];

    const validUrls = rawUrls
      .map((u) => (typeof u === "string" ? u.trim() : ""))
      .filter((u) => isAllowedIceUrl(u));

    if (validUrls.length === 0) continue;

    const server = { urls: validUrls };
    if (typeof entry.username === "string" && entry.username.length > 0) {
      server.username = entry.username;
    }
    if (typeof entry.credential === "string" && entry.credential.length > 0) {
      server.credential = entry.credential;
    }
    normalized.push(server);
  }
  return normalized;
}

function detectQuotaExhausted(status, rawBodyText) {
  if (status === 429 || status === 402) return true;
  if (!rawBodyText) return false;
  const lowered = rawBodyText.toLowerCase();
  return (
    lowered.includes("quota") ||
    lowered.includes("monthly limit") ||
    lowered.includes("usage limit") ||
    lowered.includes("bandwidth limit") ||
    lowered.includes("data limit")
  );
}

function parseTurnixUrlOrDefault(rawUrl) {
  const candidate = (rawUrl || DEFAULT_TURNIX_API_URL).trim();
  try {
    const parsed = new URL(candidate);
    if (parsed.protocol !== "https:") {
      throw new Error("TURNIX_API_URL must use HTTPS");
    }
    return parsed.toString();
  } catch {
    return DEFAULT_TURNIX_API_URL;
  }
}

export async function handleRequest(request, env, overrides = {}) {
  const deps = {
    fetch: overrides.fetch || globalThis.fetch.bind(globalThis),
    crypto: overrides.crypto || globalThis.crypto,
    nowMs: overrides.nowMs || (() => Date.now()),
    jwksUrl: overrides.jwksUrl || GOOGLE_JWKS_URL,
  };

  const url = new URL(request.url);

  if (request.method === "GET" && url.pathname === "/health") {
    return jsonResponse(200, {
      ok: true,
      service: "mediachat-turn-broker",
      configured: Boolean(env?.TURNIX_API_TOKEN && env?.FIREBASE_PROJECT_ID),
    });
  }

  if (url.pathname !== "/v1/ice-credentials") {
    return jsonResponse(404, {
      error: "NOT_FOUND",
      message: "Endpoint not found.",
    });
  }

  if (request.method !== "POST") {
    return jsonResponse(
      405,
      {
        error: "METHOD_NOT_ALLOWED",
        message: "Use POST /v1/ice-credentials.",
      },
      { Allow: "POST" }
    );
  }

  const projectId = (env?.FIREBASE_PROJECT_ID || "").trim();
  const turnixApiToken = (env?.TURNIX_API_TOKEN || "").trim();
  if (!projectId || !turnixApiToken) {
    return jsonResponse(503, {
      error: "TURN_NOT_CONFIGURED",
      quotaExhausted: false,
      message: "Relay credentials service is not configured on the server.",
    });
  }

  const authHeader = request.headers.get("Authorization") || "";
  if (!authHeader.startsWith("Bearer ")) {
    return jsonResponse(401, {
      error: "UNAUTHORIZED",
      message: "Missing Firebase Bearer token.",
    });
  }

  const idToken = authHeader.slice("Bearer ".length).trim();
  let verifiedUser;
  try {
    verifiedUser = await verifyFirebaseIdToken(idToken, projectId, deps);
  } catch {
    return jsonResponse(401, {
      error: "INVALID_TOKEN",
      message: "Firebase authentication token is invalid or expired.",
    });
  }

  const maxPerMin = Math.max(
    1,
    Number.parseInt(
      String(env?.MAX_REQUESTS_PER_UID_PER_MINUTE ?? DEFAULT_RATE_LIMIT_PER_MIN),
      10
    ) || DEFAULT_RATE_LIMIT_PER_MIN
  );
  const rateLimit = checkRateLimit(verifiedUser.uid, maxPerMin, deps.nowMs());
  if (!rateLimit.allowed) {
    return jsonResponse(
      429,
      {
        error: "RATE_LIMITED",
        quotaExhausted: false,
        message: "Too many relay credential requests. Please wait a moment and retry.",
      },
      { "Retry-After": String(rateLimit.retryAfterSeconds) }
    );
  }

  const ttlSeconds = parseTtlSeconds(env?.TURN_CREDENTIAL_TTL_SECONDS);
  const turnixUrl = parseTurnixUrlOrDefault(env?.TURNIX_API_URL);
  const clientIp = sanitizeClientIp(request.headers.get("CF-Connecting-IP"));

  const upstreamHeaders = {
    Authorization: `Bearer ${turnixApiToken}`,
    "Content-Type": "application/json",
    Accept: "application/json",
  };
  if (clientIp) {
    upstreamHeaders["X-TURN-CLIENT-IP"] = clientIp;
  }

  const abortController = new AbortController();
  const timeoutId = setTimeout(() => abortController.abort(), UPSTREAM_TIMEOUT_MS);

  let upstreamResponse;
  let upstreamText = "";
  try {
    upstreamResponse = await deps.fetch(turnixUrl, {
      method: "POST",
      headers: upstreamHeaders,
      body: JSON.stringify({ ttl: ttlSeconds }),
      signal: abortController.signal,
    });
    upstreamText = await upstreamResponse.text();
  } catch {
    return jsonResponse(502, {
      error: "TURN_PROVIDER_UNAVAILABLE",
      quotaExhausted: false,
      message: "Relay server could not be reached. Direct peer-to-peer calling will still be attempted.",
    });
  } finally {
    clearTimeout(timeoutId);
  }

  if (detectQuotaExhausted(upstreamResponse.status, upstreamText)) {
    return jsonResponse(429, {
      error: "QUOTA_EXHAUSTED",
      quotaExhausted: true,
      message:
        "Monthly free TURN relay limit (10 GB) has been reached. Direct Wi-Fi calls still work, while restricted cellular or strict-NAT networks may not connect until the monthly quota resets.",
    });
  }

  if (!upstreamResponse.ok) {
    return jsonResponse(502, {
      error: "TURN_PROVIDER_ERROR",
      quotaExhausted: false,
      message: "Temporary relay credentials could not be issued right now.",
    });
  }

  let parsedPayload;
  try {
    parsedPayload = JSON.parse(upstreamText);
  } catch {
    return jsonResponse(502, {
      error: "INVALID_UPSTREAM_RESPONSE",
      quotaExhausted: false,
      message: "Relay provider returned an invalid response.",
    });
  }

  const iceServers = normalizeIceServers(parsedPayload?.iceServers);
  if (iceServers.length === 0) {
    return jsonResponse(502, {
      error: "NO_ICE_SERVERS",
      quotaExhausted: false,
      message: "Relay provider did not return any usable ICE servers.",
    });
  }

  const fallbackExpiresAt = new Date(deps.nowMs() + ttlSeconds * 1000).toISOString();
  const expiresAt =
    typeof parsedPayload?.expiresAt === "string" && parsedPayload.expiresAt.length > 0
      ? parsedPayload.expiresAt
      : fallbackExpiresAt;

  return jsonResponse(200, {
    iceServers,
    expiresAt,
    ttlSeconds,
    provider: "turnix-free",
    quotaExhausted: false,
  });
}

export default {
  async fetch(request, env) {
    return handleRequest(request, env);
  },
};
