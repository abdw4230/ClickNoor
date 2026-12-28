# Backend smoke tests

Run the Cloudflare account Worker HTTP smoke tests from this directory:

```sh
npm test
```

The tests use Node.js 22.6+ built-in TypeScript stripping and Node's built-in test runner. They do not require Cloudflare credentials or modify D1/KV data. They cover the health endpoint, CORS preflight, authentication guard, and unknown-route behavior.

The deployment workflow runs these tests before applying migrations or deploying. These are smoke tests, not a substitute for a production-like D1/KV integration test or Android end-to-end testing.
