import test from "node:test";
import assert from "node:assert/strict";

import {
  DEFAULT_DIGIFLAZZ_BALANCE_URL,
  DIGIFLAZZ_BALANCE_CODES,
  buildDigiflazzBalancePayload,
  buildDigiflazzBalanceSign,
  callDigiflazzBalance,
  parseDigiflazzDeposit,
} from "./digiflazz-balance.ts";

function jsonResponse(payload: unknown, status = 200): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

test("buildDigiflazzBalanceSign: md5(username + apiKey + 'depo')", () => {
  assert.equal(
    buildDigiflazzBalanceSign({ username: "demo-user", apiKey: "demo-key" }),
    "1859004dbcfb48244f2f59c76e39655f",
  );
});

test("buildDigiflazzBalancePayload: cmd deposit, username/sign only, no apiKey", () => {
  const payload = buildDigiflazzBalancePayload({ username: "  user-123  ", apiKey: "secret-abc" });
  assert.deepEqual(payload, {
    cmd: "deposit",
    username: "user-123",
    sign: "67af43f34cb95aa0439086c3c939281e",
  });
  assert.equal(JSON.stringify(payload).includes("secret-abc"), false);
  assert.deepEqual(Object.keys(payload).sort(), ["cmd", "sign", "username"]);
});

test("parseDigiflazzDeposit: angka dan string digit valid", () => {
  assert.equal(parseDigiflazzDeposit({ data: { deposit: 0 } }), 0);
  assert.equal(parseDigiflazzDeposit({ data: { deposit: 1234567 } }), 1234567);
  assert.equal(parseDigiflazzDeposit({ data: { deposit: " 987654 " } }), 987654);
});

test("parseDigiflazzDeposit: bentuk tidak valid ditolak fail-closed", () => {
  assert.equal(parseDigiflazzDeposit(null), null);
  assert.equal(parseDigiflazzDeposit({}), null);
  assert.equal(parseDigiflazzDeposit({ data: null }), null);
  assert.equal(parseDigiflazzDeposit({ data: { deposit: -1 } }), null);
  assert.equal(parseDigiflazzDeposit({ data: { deposit: 12.5 } }), null);
  assert.equal(parseDigiflazzDeposit({ data: { deposit: "12.5" } }), null);
  assert.equal(parseDigiflazzDeposit({ data: { deposit: "1e6" } }), null);
  assert.equal(parseDigiflazzDeposit({ data: { deposit: "" } }), null);
  assert.equal(parseDigiflazzDeposit({ data: { deposit: null } }), null);
  assert.equal(parseDigiflazzDeposit({ data: { deposit: Number.MAX_SAFE_INTEGER + 1 } }), null);
});

test("callDigiflazzBalance: POST resmi cek-saldo dan baca data.deposit", async () => {
  let seenUrl = "";
  let seenInit: RequestInit | null = null;
  const result = await callDigiflazzBalance({
    username: "user-123",
    apiKey: "secret-abc",
    fetchImpl: (async (url: string | URL | Request, init?: RequestInit) => {
      seenUrl = String(url);
      seenInit = init ?? null;
      return jsonResponse({ data: { deposit: 250000 } });
    }) as typeof fetch,
  });

  assert.equal(seenUrl, DEFAULT_DIGIFLAZZ_BALANCE_URL);
  assert.equal(seenInit?.method, "POST");
  assert.deepEqual(JSON.parse(String(seenInit?.body)), {
    cmd: "deposit",
    username: "user-123",
    sign: "67af43f34cb95aa0439086c3c939281e",
  });
  assert.equal(String(seenInit?.body).includes("secret-abc"), false);
  assert.equal(result.ok, true);
  assert.equal(result.balance, 250000);
  assert.equal(result.code, null);
  assert.equal(JSON.stringify(result).includes("secret-abc"), false);
});

test("callDigiflazzBalance: HTTP gagal, JSON rusak, dan payload invalid dikodekan tanpa bocor rahasia", async () => {
  const httpFail = await callDigiflazzBalance({
    username: "user-123",
    apiKey: "secret-abc",
    fetchImpl: (async () => jsonResponse({ error: "boom" }, 500)) as typeof fetch,
  });
  assert.equal(httpFail.ok, false);
  assert.equal(httpFail.code, DIGIFLAZZ_BALANCE_CODES.HTTP_ERROR);
  assert.equal(httpFail.httpStatus, 500);
  assert.equal(JSON.stringify(httpFail).includes("secret-abc"), false);

  const badJson = await callDigiflazzBalance({
    username: "user-123",
    apiKey: "secret-abc",
    fetchImpl: (async () => new Response("<html>oops</html>", { status: 200 })) as typeof fetch,
  });
  assert.equal(badJson.ok, false);
  assert.equal(badJson.code, DIGIFLAZZ_BALANCE_CODES.INVALID);
  assert.equal(badJson.parseError, true);

  const badPayload = await callDigiflazzBalance({
    username: "user-123",
    apiKey: "secret-abc",
    fetchImpl: (async () => jsonResponse({ data: { deposit: "abc" } })) as typeof fetch,
  });
  assert.equal(badPayload.ok, false);
  assert.equal(badPayload.code, DIGIFLAZZ_BALANCE_CODES.INVALID);
  assert.equal(badPayload.balance, null);
});

test("callDigiflazzBalance: timeout dan network error tidak membocorkan kredensial", async () => {
  const timeout = await callDigiflazzBalance({
    username: "user-123",
    apiKey: "secret-abc",
    fetchImpl: (async () => {
      const err = new Error("aborted");
      err.name = "AbortError";
      throw err;
    }) as typeof fetch,
  });
  assert.equal(timeout.ok, false);
  assert.equal(timeout.code, DIGIFLAZZ_BALANCE_CODES.TIMEOUT);
  assert.equal(timeout.timeout, true);

  const network = await callDigiflazzBalance({
    username: "user-123",
    apiKey: "secret-abc",
    fetchImpl: (async () => {
      throw new Error("connection refused secret-abc");
    }) as typeof fetch,
  });
  assert.equal(network.ok, false);
  assert.equal(network.code, DIGIFLAZZ_BALANCE_CODES.NETWORK_ERROR);
  assert.equal(JSON.stringify(network).includes("secret-abc"), false);
});

test("callDigiflazzBalance: kredensial kosong ditolak sebelum fetch", async () => {
  let called = false;
  const result = await callDigiflazzBalance({
    username: "user-123",
    apiKey: "",
    fetchImpl: (async () => {
      called = true;
      return jsonResponse({ data: { deposit: 1 } });
    }) as typeof fetch,
  });
  assert.equal(result.ok, false);
  assert.equal(result.code, DIGIFLAZZ_BALANCE_CODES.NOT_CONFIGURED);
  assert.equal(called, false);
});
