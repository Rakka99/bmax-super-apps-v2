import test from "node:test";
import assert from "node:assert/strict";

import {
  DEFAULT_DIGIPRO_BALANCE_URL,
  DIGIPRO_BALANCE_CODES,
  buildDigiProBalancePayload,
  buildDigiProBalanceSign,
  callDigiProBalance,
  parseDigiProDeposit,
} from "./digipro-balance.ts";

function jsonResponse(payload: unknown, status = 200): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

test("buildDigiProBalanceSign: md5(username + apiKey + 'depo')", () => {
  assert.equal(
    buildDigiProBalanceSign({ username: "demo-user", apiKey: "demo-key" }),
    "1859004dbcfb48244f2f59c76e39655f",
  );
});

test("buildDigiProBalancePayload: hanya username dan sign, tanpa apiKey", () => {
  const payload = buildDigiProBalancePayload({ username: "  user-123  ", apiKey: "secret-abc" });
  assert.deepEqual(payload, {
    username: "user-123",
    sign: "67af43f34cb95aa0439086c3c939281e",
  });
  assert.equal(JSON.stringify(payload).includes("secret-abc"), false);
  assert.deepEqual(Object.keys(payload).sort(), ["sign", "username"]);
});

test("parseDigiProDeposit: angka dan string digit valid", () => {
  assert.equal(parseDigiProDeposit({ data: { deposit: 0 } }), 0);
  assert.equal(parseDigiProDeposit({ data: { deposit: 1234567 } }), 1234567);
  assert.equal(parseDigiProDeposit({ data: { deposit: " 987654 " } }), 987654);
});

test("parseDigiProDeposit: bentuk tidak valid ditolak fail-closed", () => {
  assert.equal(parseDigiProDeposit(null), null);
  assert.equal(parseDigiProDeposit({}), null);
  assert.equal(parseDigiProDeposit({ data: null }), null);
  assert.equal(parseDigiProDeposit({ data: { deposit: -1 } }), null);
  assert.equal(parseDigiProDeposit({ data: { deposit: 12.5 } }), null);
  assert.equal(parseDigiProDeposit({ data: { deposit: "12.5" } }), null);
  assert.equal(parseDigiProDeposit({ data: { deposit: "1e6" } }), null);
  assert.equal(parseDigiProDeposit({ data: { deposit: "" } }), null);
  assert.equal(parseDigiProDeposit({ data: { deposit: null } }), null);
  assert.equal(parseDigiProDeposit({ data: { deposit: Number.MAX_SAFE_INTEGER + 1 } }), null);
});

test("callDigiProBalance: POST resmi cek-saldo dan baca data.deposit", async () => {
  let seenUrl = "";
  let seenInit: RequestInit | null = null;
  const result = await callDigiProBalance({
    username: "user-123",
    apiKey: "secret-abc",
    fetchImpl: (async (url: string | URL | Request, init?: RequestInit) => {
      seenUrl = String(url);
      seenInit = init ?? null;
      return jsonResponse({ data: { deposit: 250000 } });
    }) as typeof fetch,
  });

  assert.equal(seenUrl, DEFAULT_DIGIPRO_BALANCE_URL);
  assert.equal(seenInit?.method, "POST");
  assert.deepEqual(JSON.parse(String(seenInit?.body)), {
    username: "user-123",
    sign: "67af43f34cb95aa0439086c3c939281e",
  });
  assert.equal(String(seenInit?.body).includes("secret-abc"), false);
  assert.equal(result.ok, true);
  assert.equal(result.balance, 250000);
  assert.equal(result.code, null);
  assert.equal(JSON.stringify(result).includes("secret-abc"), false);
});

test("callDigiProBalance: HTTP gagal, JSON rusak, dan payload invalid dikodekan tanpa bocor rahasia", async () => {
  const httpFail = await callDigiProBalance({
    username: "user-123",
    apiKey: "secret-abc",
    fetchImpl: (async () => jsonResponse({ error: "boom" }, 500)) as typeof fetch,
  });
  assert.equal(httpFail.ok, false);
  assert.equal(httpFail.code, DIGIPRO_BALANCE_CODES.HTTP_ERROR);
  assert.equal(httpFail.httpStatus, 500);
  assert.equal(JSON.stringify(httpFail).includes("secret-abc"), false);

  const badJson = await callDigiProBalance({
    username: "user-123",
    apiKey: "secret-abc",
    fetchImpl: (async () => new Response("<html>oops</html>", { status: 200 })) as typeof fetch,
  });
  assert.equal(badJson.ok, false);
  assert.equal(badJson.code, DIGIPRO_BALANCE_CODES.INVALID);
  assert.equal(badJson.parseError, true);

  const badPayload = await callDigiProBalance({
    username: "user-123",
    apiKey: "secret-abc",
    fetchImpl: (async () => jsonResponse({ data: { deposit: "abc" } })) as typeof fetch,
  });
  assert.equal(badPayload.ok, false);
  assert.equal(badPayload.code, DIGIPRO_BALANCE_CODES.INVALID);
  assert.equal(badPayload.balance, null);
});

test("callDigiProBalance: timeout dan network error tidak membocorkan kredensial", async () => {
  const timeout = await callDigiProBalance({
    username: "user-123",
    apiKey: "secret-abc",
    fetchImpl: (async () => {
      const err = new Error("aborted");
      err.name = "AbortError";
      throw err;
    }) as typeof fetch,
  });
  assert.equal(timeout.ok, false);
  assert.equal(timeout.code, DIGIPRO_BALANCE_CODES.TIMEOUT);
  assert.equal(timeout.timeout, true);

  const network = await callDigiProBalance({
    username: "user-123",
    apiKey: "secret-abc",
    fetchImpl: (async () => {
      throw new Error("connection refused secret-abc");
    }) as typeof fetch,
  });
  assert.equal(network.ok, false);
  assert.equal(network.code, DIGIPRO_BALANCE_CODES.NETWORK_ERROR);
  assert.equal(JSON.stringify(network).includes("secret-abc"), false);
});

test("callDigiProBalance: kredensial kosong ditolak sebelum fetch", async () => {
  let called = false;
  const result = await callDigiProBalance({
    username: "user-123",
    apiKey: "",
    fetchImpl: (async () => {
      called = true;
      return jsonResponse({ data: { deposit: 1 } });
    }) as typeof fetch,
  });
  assert.equal(result.ok, false);
  assert.equal(result.code, DIGIPRO_BALANCE_CODES.NOT_CONFIGURED);
  assert.equal(called, false);
});
