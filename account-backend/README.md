# ClickNoor Accounts API

This is the server-side foundation for ClickNoor registration, sign-in, wallet-payment requests, manual subscription approval, and owner settings.

## Cloudflare resources already provisioned

- D1 database: `clicknoor-accounts` (ID is already in `wrangler.toml`).
- Workers KV namespace: `clicknoor-payment-proofs` (ID is already in `wrangler.toml`).

## Deploy from GitHub Actions

The repository includes `.github/workflows/deploy-clicknoor-backend.yml`. Add these repository Actions secrets before running that workflow:

- `CLOUDFLARE_API_TOKEN`: a Cloudflare API token with Workers Scripts Write, D1 Write, and Workers KV Storage Write permissions for this account.
- `CLICKNOOR_JWT_SECRET`: a long random secret (at least 32 random bytes).
- `CLICKNOOR_ADMIN_BOOTSTRAP_TOKEN`: a separate long random one-time owner-setup token.

Generate the two application secrets locally with a cryptographically secure password generator. Never commit them or put them in the Android app. Then run the **Deploy ClickNoor account backend** workflow from GitHub Actions. It applies the D1 migration, configures Worker secrets, and deploys the Worker.

For a local deploy instead, install Wrangler and run `wrangler d1 migrations apply clicknoor-accounts --remote`, `wrangler secret put JWT_SECRET`, `wrangler secret put ADMIN_BOOTSTRAP_TOKEN`, and `wrangler deploy` from this directory.

## First owner

Call `POST /v1/bootstrap-owner` once with `bootstrapToken`, `email`, `name`, and a password of at least 12 characters. The bootstrap token must match the Worker secret. This endpoint refuses to create another owner after the first one exists.

## API outline

- `POST /v1/register`, `POST /v1/login`, `GET /v1/me`
- `GET /v1/config`
- `POST /v1/payment-proof` (authenticated image upload, max 5 MiB)
- `POST /v1/subscription-requests` (plan, sender name, sender wallet number, proof key)
- Owner: `PUT /v1/admin/settings`, `GET /v1/admin/requests`
- Owner: `POST /v1/admin/requests/:id/approve` with `months`, or `POST /v1/admin/requests/:id/reject`

A pending request has no automatic timeout. Approval records the number of months supplied by the owner; 12 means one year. A renewed term starts after an existing active term, if any.

## Security notes

Passwords are stored as salted PBKDF2-HMAC-SHA256 hashes, not plaintext. The six-digit user ID is generated against the unique database key. Owner privileges are assigned only by the one-time secret-protected bootstrap endpoint. Payment approval is manual; uploading a receipt never grants access by itself.

This is a manual wallet-transfer workflow, not an automated payment processor. The Android account, payment, request-tracking, and owner screens are present; the Worker must be deployed before end-to-end use. The app is preconfigured for `https://clicknoor-accounts.bdw423058.workers.dev` and still allows changing the API URL.
