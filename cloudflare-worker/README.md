# MediaChat Turnix TURN Credential Broker (Cloudflare Worker)

Secure serverless proxy for the **Turnix Free plan (10 GB/month, no overage)** running on **Cloudflare Workers Free (100,000 requests/day)** so Firebase stays on the **Spark (free)** plan.

## Security Model
- Verifies every caller's **Firebase Auth ID token** (`RS256`) against Google's public JWKS (`securetoken@system.gserviceaccount.com`) for Firebase project `gen-lang-client-0798846542`.
- Stores `TURNIX_API_TOKEN` exclusively as an encrypted **Cloudflare Worker Secret** — never in the Android APK, `wrangler.toml`, `.env`, or GitHub.
- Requests short-lived ICE credentials (`POST https://turnix.io/api/v1/credentials/ice`) returning STUN + TURN over **UDP, TCP, and TLS**.
- Maps Turnix monthly free-tier exhaustion (`429` / `402`) to `{ "error": "QUOTA_EXHAUSTED", "quotaExhausted": true }` without any paid fallback.

## Local Testing
```bash
cd cloudflare-worker
npm test
```

## Deployment Steps (Run Only After Approval)
1. Authenticate Wrangler with your Cloudflare account:
   ```bash
   npx wrangler login
   ```
2. Store your Turnix API token as a Cloudflare Worker secret (enter interactively when prompted — never commit it):
   ```bash
   cd cloudflare-worker
   npx wrangler secret put TURNIX_API_TOKEN
   ```
3. Deploy the Worker on the Cloudflare Workers Free plan:
   ```bash
   npx wrangler deploy
   ```
4. Copy the deployed endpoint URL (`https://mediachat-turn-broker.<your-subdomain>.workers.dev/v1/ice-credentials`) and set `TURN_CREDENTIAL_ENDPOINT` in your build environment / AI Studio Secrets panel (this URL is non-secret; it only accepts valid Firebase Auth ID tokens).
