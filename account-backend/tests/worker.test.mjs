import test from "node:test";
import assert from "node:assert/strict";
import worker from "../src/index.ts";

const env = {
  JWT_SECRET: "test-only-secret",
  ADMIN_BOOTSTRAP_TOKEN: "test-only-bootstrap",
  APP_ORIGIN: "https://example.test",
};

async function call(path, init = {}) {
  return worker.fetch(new Request(`https://worker.test${path}`, init), env);
}

test("health endpoint reports the account service as healthy", async () => {
  const response = await call("/health");
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { ok: true, service: "clicknoor-accounts" });
  assert.equal(response.headers.get("access-control-allow-origin"), "https://example.test");
});

test("OPTIONS preflight advertises the supported API headers and methods", async () => {
  const response = await call("/v1/login", { method: "OPTIONS" });
  assert.equal(response.status, 200);
  assert.match(response.headers.get("access-control-allow-methods") ?? "", /POST/);
  assert.match(response.headers.get("access-control-allow-headers") ?? "", /authorization/i);
});

test("authenticated account routes reject requests without a bearer token", async () => {
  const response = await call("/v1/me");
  assert.equal(response.status, 401);
  assert.deepEqual(await response.json(), { error: "يلزم تسجيل الدخول" });
});

test("unknown unauthenticated routes are rejected by the auth guard", async () => {
  const response = await call("/not-a-real-route");
  assert.equal(response.status, 401);
  assert.deepEqual(await response.json(), { error: "يلزم تسجيل الدخول" });
});

test("CI build registration is checked before user login and rejects an invalid registration token", async () => {
  const response = await call("/v1/builds/register-ci", {
    method: "POST",
    headers: {
      "content-type": "application/json",
      "X-Build-Registration-Token": "wrong-token",
    },
    body: JSON.stringify({ buildId: "1515", versionCode: 1, versionName: "test" }),
  });
  assert.equal(response.status, 401);
  assert.deepEqual(await response.json(), { error: "غير مصرح بتسجيل البناء" });
});


test("speed test endpoints require an authenticated account token", async () => {
  const down = await call("/v1/speedtest/down?bytes=65536");
  assert.equal(down.status, 401);
  assert.deepEqual(await down.json(), { error: "غير مصرح" });

  const up = await call("/v1/speedtest/up", {
    method: "POST",
    headers: { "content-type": "application/octet-stream" },
    body: new Uint8Array(65536),
  });
  assert.equal(up.status, 401);
  assert.deepEqual(await up.json(), { error: "غير مصرح" });
});
