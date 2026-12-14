# ClickNoor Accounts API

This is the server-side foundation for ClickNoor registration, sign-in, wallet-payment requests, manual subscription approval, and owner settings.

## Resources to create

1. Create a Cloudflare D1 database named `clicknoor-accounts`.
2. A Workers KV namespace named `clicknoor-payment-proofs` has been created for payment proof images; its ID is configured in `wrangler.toml`.
3. Put the D1 database ID in `wrangler.toml`.
4. Install Wrangler and deploy from this directory:
   ```sh
   npm install --save-dev wrangler typescript
   npx wrangler d1 migrations apply clicknoor-accounts --remote
   npx wrangler secret put JWT_SECRET
   npx wrangler secret put ADMIN_BOOTSTRAP_TOKEN
   npx wrangler deploy
   ```
   Use long, random secrets. Never put either secret in the Android app or commit them to Git.
5. Set `APP_ORIGIN` to the intended API caller origin if you later restrict CORS.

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

This backend is a deployable foundation, not a live payment processor. Configure the D1/KV resources and secrets before connecting production Android clients. The Android app integration and end-to-end deployment still need to be completed and tested.
