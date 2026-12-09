import test from "node:test";
import assert from "node:assert/strict";
import { webcrypto } from "node:crypto";
import { handleRequest, resetCachesForTesting } from "../src/index.js";

const PROJECT_ID = "gen-lang-client-0798846542";
const TEST_KID = "test-firebase-rsa-key-1";
const TEST_SECRET_TOKEN = "tnx_live_super_secret_never_leak_12345";

function toBase64Url(input) {
  const bytes =
    typeof input === "string"
      ? new TextEncoder().encode(input)
      : new Uint8Array(input);
  return Buffer.from(bytes)
    .toString("base64")
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/g, "");
}

async function generateRsaTestKeyPair() {
  const keyPair = await webcrypto.subtle.generateKey(
    {
      name: "RSASSA-PKCS1-v1_5",
      modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: "SHA-256",
    },
    true,
    ["sign", "verify"]
  );
  const publicJwk = await webcrypto.subtle.exportKey("jwk", keyPair.publicKey);
  return {
    privateKey: keyPair.privateKey,
    jwks: {
      keys: [
        {
          ...publicJwk,
          kid: TEST_KID,
          alg: "RS256",
          use: "sig",
        },
      ],
    },
  };
}

async function signJwt(privateKey, payloadOverrides = {}, headerOverrides = {}) {
  const nowSec = Math.floor(Date.now() / 1000);
  const header = {
    alg: "RS256",
    typ: "JWT",
    kid: TEST_KID,
    ...headerOverrides,
  };
  const payload = {
    iss: `https://securetoken.google.com/${PROJECT_ID}`,
    aud: PROJECT_ID,
    sub: "firebase_uid_alice_001",
    iat: nowSec - 10,
    auth_time: nowSec - 30,
    exp: nowSec + 3600,
    ...payloadOverrides,
  };

  const encodedHeader = toBase64Url(JSON.stringify(header));
  const encodedPayload = toBase64Url(JSON.stringify(payload));
  const signingInput = new TextEncoder().encode(`${encodedHeader}.${encodedPayload}`);
  const signature = await webcrypto.subtle.sign(
    { name: "RSASSA-PKCS1-v1_5" },
    privateKey,
    signingInput
  );
  return `${encodedHeader}.${encodedPayload}.${toBase64Url(signature)}`;
}

function makeEnv(overrides = {}) {
  return {
    FIREBASE_PROJECT_ID: PROJECT_ID,
    TURNIX_API_TOKEN: TEST_SECRET_TOKEN,
    TURNIX_API_URL: "https://turnix.io/api/v1/credentials/ice",
    TURN_CREDENTIAL_TTL_SECONDS: "3600",
    MAX_REQUESTS_PER_UID_PER_MINUTE: "10",
    ...overrides,
  };
}

test("GET /health reports service status without leaking secrets", async () => {
  resetCachesForTesting();
  const res = await handleRequest(
    new Request("https://mediachat-turn-broker.example.workers.dev/health", {
      method: "GET",
    }),
    makeEnv(),
    { crypto: webcrypto }
  );
  assert.equal(res.status, 200);
  const bodyText = await res.text();
  assert.ok(!bodyText.includes(TEST_SECRET_TOKEN));
  assert.equal(res.headers.get("access-control-allow-origin"), null);
  const parsed = JSON.parse(bodyText);
  assert.equal(parsed.ok, true);
  assert.equal(parsed.configured, true);
});

test("rejects missing Authorization header with 401", async () => {
  resetCachesForTesting();
  const res = await handleRequest(
    new Request("https://mediachat-turn-broker.example.workers.dev/v1/ice-credentials", {
      method: "POST",
    }),
    makeEnv(),
    { crypto: webcrypto }
  );
  assert.equal(res.status, 401);
  assert.equal(res.headers.get("access-control-allow-origin"), null);
});

test("rejects expired, wrong-audience, and tampered Firebase ID tokens", async () => {
  resetCachesForTesting();
  const { privateKey, jwks } = await generateRsaTestKeyPair();
  const mockFetch = async (url) => {
    if (String(url).includes("securetoken@system.gserviceaccount.com")) {
      return new Response(JSON.stringify(jwks), {
        status: 200,
        headers: { "Content-Type": "application/json", "Cache-Control": "max-age=3600" },
      });
    }
    throw new Error("Turnix must not be called for invalid tokens");
  };

  const nowSec = Math.floor(Date.now() / 1000);
  const expiredToken = await signJwt(privateKey, { exp: nowSec - 600 });
  const wrongAudToken = await signJwt(privateKey, { aud: "wrong-project-id" });
  const validToken = await signJwt(privateKey);
  const tamperedToken = `${validToken.slice(0, -4)}AAAA`;

  for (const token of [expiredToken, wrongAudToken, tamperedToken]) {
    const res = await handleRequest(
      new Request("https://mediachat-turn-broker.example.workers.dev/v1/ice-credentials", {
        method: "POST",
        headers: { Authorization: `Bearer ${token}` },
      }),
      makeEnv(),
      { crypto: webcrypto, fetch: mockFetch }
    );
    assert.equal(res.status, 401);
  }
});

test("verifies valid RS256 Firebase token and returns normalized Turnix UDP/TCP/TLS credentials", async () => {
  resetCachesForTesting();
  const { privateKey, jwks } = await generateRsaTestKeyPair();
  const token = await signJwt(privateKey);

  let capturedTurnixRequest = null;
  const mockFetch = async (url, init) => {
    if (String(url).includes("securetoken@system.gserviceaccount.com")) {
      return new Response(JSON.stringify(jwks), {
        status: 200,
        headers: { "Content-Type": "application/json", "Cache-Control": "max-age=3600" },
      });
    }
    capturedTurnixRequest = { url: String(url), init };
    return new Response(
      JSON.stringify({
        iceServers: [
          { urls: ["stun:stun.turnix.io:3478"] },
          {
            username: "1770000000:temp_user",
            credential: "temp_hmac_password",
            urls: [
              "turn:eu.turnix.io:3478?transport=udp",
              "turn:eu.turnix.io:3478?transport=tcp",
              "turns:eu.turnix.io:443?transport=udp",
              "turns:eu.turnix.io:443?transport=tcp",
              "javascript:alert(1)",
            ],
          },
        ],
        expiresAt: "2030-01-01T00:00:00Z",
      }),
      { status: 200, headers: { "Content-Type": "application/json" } }
    );
  };

  const res = await handleRequest(
    new Request("https://mediachat-turn-broker.example.workers.dev/v1/ice-credentials", {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "CF-Connecting-IP": "203.0.113.42",
      },
    }),
    makeEnv(),
    { crypto: webcrypto, fetch: mockFetch }
  );

  assert.equal(res.status, 200);
  assert.equal(res.headers.get("cache-control"), "no-store, no-cache, must-revalidate");
  assert.equal(res.headers.get("access-control-allow-origin"), null);

  assert.equal(capturedTurnixRequest.url, "https://turnix.io/api/v1/credentials/ice");
  assert.equal(
    capturedTurnixRequest.init.headers.Authorization,
    `Bearer ${TEST_SECRET_TOKEN}`
  );
  assert.equal(capturedTurnixRequest.init.headers["X-TURN-CLIENT-IP"], "203.0.113.42");
  assert.deepEqual(JSON.parse(capturedTurnixRequest.init.body), { ttl: 3600 });

  const bodyText = await res.text();
  assert.ok(!bodyText.includes(TEST_SECRET_TOKEN), "API token must never appear in response");

  const data = JSON.parse(bodyText);
  assert.equal(data.quotaExhausted, false);
  assert.equal(data.expiresAt, "2030-01-01T00:00:00Z");
  assert.equal(data.iceServers.length, 2);
  assert.deepEqual(data.iceServers[0], { urls: ["stun:stun.turnix.io:3478"] });
  assert.deepEqual(data.iceServers[1], {
    username: "1770000000:temp_user",
    credential: "temp_hmac_password",
    urls: [
      "turn:eu.turnix.io:3478?transport=udp",
      "turn:eu.turnix.io:3478?transport=tcp",
      "turns:eu.turnix.io:443?transport=udp",
      "turns:eu.turnix.io:443?transport=tcp",
    ],
  });
});

test("maps Turnix 429 and 402 monthly quota exhaustion cleanly without paid fallback", async () => {
  resetCachesForTesting();
  const { privateKey, jwks } = await generateRsaTestKeyPair();
  const token = await signJwt(privateKey);

  for (const upstreamStatus of [429, 402]) {
    const mockFetch = async (url) => {
      if (String(url).includes("securetoken@system.gserviceaccount.com")) {
        return new Response(JSON.stringify(jwks), { status: 200 });
      }
      return new Response(
        JSON.stringify({
          error: "Monthly data usage limit reached",
          limit: "10GB",
          used: "10GB",
        }),
        { status: upstreamStatus, headers: { "Content-Type": "application/json" } }
      );
    };

    const res = await handleRequest(
      new Request("https://mediachat-turn-broker.example.workers.dev/v1/ice-credentials", {
        method: "POST",
        headers: { Authorization: `Bearer ${token}` },
      }),
      makeEnv(),
      { crypto: webcrypto, fetch: mockFetch }
    );
    assert.equal(res.status, 429);
    const body = await res.json();
    assert.equal(body.error, "QUOTA_EXHAUSTED");
    assert.equal(body.quotaExhausted, true);
    assert.ok(body.message.includes("10 GB"));
  }
});

test("enforces per-UID rate limiting to protect free Turnix quota", async () => {
  resetCachesForTesting();
  const { privateKey, jwks } = await generateRsaTestKeyPair();
  const token = await signJwt(privateKey, { sub: "uid_rate_limit_test" });

  const mockFetch = async (url) => {
    if (String(url).includes("securetoken@system.gserviceaccount.com")) {
      return new Response(JSON.stringify(jwks), { status: 200 });
    }
    return new Response(
      JSON.stringify({
        iceServers: [{ urls: ["stun:stun.turnix.io:3478"] }],
      }),
      { status: 200 }
    );
  };

  const env = makeEnv({ MAX_REQUESTS_PER_UID_PER_MINUTE: "2" });
  const r1 = await handleRequest(
    new Request("https://mediachat-turn-broker.example.workers.dev/v1/ice-credentials", {
      method: "POST",
      headers: { Authorization: `Bearer ${token}` },
    }),
    env,
    { crypto: webcrypto, fetch: mockFetch }
  );
  const r2 = await handleRequest(
    new Request("https://mediachat-turn-broker.example.workers.dev/v1/ice-credentials", {
      method: "POST",
      headers: { Authorization: `Bearer ${token}` },
    }),
    env,
    { crypto: webcrypto, fetch: mockFetch }
  );
  const r3 = await handleRequest(
    new Request("https://mediachat-turn-broker.example.workers.dev/v1/ice-credentials", {
      method: "POST",
      headers: { Authorization: `Bearer ${token}` },
    }),
    env,
    { crypto: webcrypto, fetch: mockFetch }
  );

  assert.equal(r1.status, 200);
  assert.equal(r2.status, 200);
  assert.equal(r3.status, 429);
  const body = await r3.json();
  assert.equal(body.error, "RATE_LIMITED");
  assert.equal(body.quotaExhausted, false);
});

test("returns 503 when TURNIX_API_TOKEN secret is not configured", async () => {
  resetCachesForTesting();
  const res = await handleRequest(
    new Request("https://mediachat-turn-broker.example.workers.dev/v1/ice-credentials", {
      method: "POST",
      headers: { Authorization: "Bearer anything" },
    }),
    makeEnv({ TURNIX_API_TOKEN: "" }),
    { crypto: webcrypto }
  );
  assert.equal(res.status, 503);
  const body = await res.json();
  assert.equal(body.error, "TURN_NOT_CONFIGURED");
});
