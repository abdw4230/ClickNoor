# ClickNoor free Cloudflare relay

This is the no-paid-plan alternative for ClickNoor's WebSocket signaling relay.

## Deploy on Cloudflare Workers Free
1. Create a free Cloudflare account (do not select Workers Paid).
2. Open Workers & Pages -> Create application -> Workers -> start with Hello World.
3. Create the Worker named `clicknoor-remote-relay`.
4. In the Worker editor, replace the starter code with the contents of `src/index.js`, then deploy.
5. In Settings -> Bindings, add a Durable Object binding: variable `RELAY`, class `ClickNoorRelay`. Apply the SQLite migration from `wrangler.toml` (or use the Git-connected deployment flow that applies this migration).
6. The Worker URL will look like `https://clicknoor-remote-relay.<your-subdomain>.workers.dev`. Enter that URL in ClickNoor's remote-control server field; the app converts HTTPS to WSS.

Recommended: connect this repository in Workers Builds and set the root directory to `cloudflare-relay`. Ensure the SQLite Durable Object migration in wrangler.toml is applied before using the service.

## Free-tier limits and limitations
Cloudflare's Free Workers plan currently includes 100,000 Worker requests/day. SQLite Durable Objects are available on Free, with daily request/compute and storage quotas; operations may fail after quotas are exceeded rather than silently becoming a paid service. Keep the account on Free and do not add a payment method or upgrade. Check current official limits before production use.

This service handles signaling, device registration, pairing, approval messages, and WebRTC offer/answer/ICE forwarding. It does not relay video itself. STUN is configured by default; some mobile carrier NATs require TURN, which is a separate service and is not included here. Push notifications after Android kills/force-stops the app still require FCM setup. Two-device end-to-end testing remains required.

Health check: `https://<worker>.workers.dev/health`.
