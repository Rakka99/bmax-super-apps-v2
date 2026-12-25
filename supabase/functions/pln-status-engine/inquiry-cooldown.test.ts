import test from "node:test";
import assert from "node:assert/strict";
import {
  cooldownStateFromAudits,
  DEFAULT_REJECTION_COOLDOWN_MS,
  isDeterministicRejection,
  rejectionCooldownMs,
} from "./inquiry-cooldown.ts";

const NOW = Date.parse("2026-11-29T10:00:00Z");

test("hanya alasan penolakan validasi deterministik yang di-cooldown", () => {
  assert.equal(isDeterministicRejection("PROVIDER_CONSOLIDATED_PERIOD"), true);
  assert.equal(isDeterministicRejection(" PROVIDER_PERIOD_MISMATCH "), true);
  assert.equal(isDeterministicRejection("PROVIDER_AMOUNT_UNAVAILABLE"), true);
  assert.equal(isDeterministicRejection("PROVIDER_HTTP_200"), true);
  for (const reason of [
    "PROVIDER_PERIOD_UNPARSED",
    "SUCCESS_WITH_BILL",
    "PAID_STICKY_PROVIDER_UNPAID",
    "REQUEST_TIMEOUT",
    "PROVIDER_HTTP_500",
    "",
    null,
    undefined,
  ]) {
    if (reason === "PROVIDER_PERIOD_UNPARSED") continue;
    assert.equal(isDeterministicRejection(reason), false, String(reason));
  }
  assert.equal(isDeterministicRejection("PROVIDER_PERIOD_UNPARSED"), true);
});

test("durasi default per alasan dan override env", () => {
  assert.equal(
    rejectionCooldownMs("PROVIDER_CONSOLIDATED_PERIOD"),
    DEFAULT_REJECTION_COOLDOWN_MS.PROVIDER_CONSOLIDATED_PERIOD,
  );
  assert.equal(rejectionCooldownMs("PROVIDER_CONSOLIDATED_PERIOD", 120_000), 120_000);
  assert.equal(
    rejectionCooldownMs("PROVIDER_CONSOLIDATED_PERIOD", 0),
    DEFAULT_REJECTION_COOLDOWN_MS.PROVIDER_CONSOLIDATED_PERIOD,
  );
  assert.equal(rejectionCooldownMs("REQUEST_TIMEOUT", 120_000), 0);
});

test("IAK 10 dan 08 memakai cooldown yang berbeda", () => {
  assert.equal(isDeterministicRejection("PROVIDER_BILL_NOT_AVAILABLE"), true);
  assert.equal(isDeterministicRejection("PROVIDER_BILLING_ID_BLOCKED"), true);
  const state = cooldownStateFromAudits([
    {
      idpel: "535170400010",
      provider_reason: "PROVIDER_BILL_NOT_AVAILABLE",
      last_queried_at: new Date(NOW - 60_000).toISOString(),
    },
    {
      idpel: "535170400011",
      provider_reason: "PROVIDER_BILLING_ID_BLOCKED",
      last_queried_at: new Date(NOW - 60_000).toISOString(),
    },
  ], NOW);
  assert.equal(
    state.get("535170400010")?.until,
    NOW - 60_000 + DEFAULT_REJECTION_COOLDOWN_MS.PROVIDER_BILL_NOT_AVAILABLE,
  );
  assert.equal(
    state.get("535170400011")?.until,
    NOW - 60_000 + DEFAULT_REJECTION_COOLDOWN_MS.PROVIDER_BILLING_ID_BLOCKED,
  );
});

test("HTTP 200 tanpa tagihan di-cooldown dan tidak menimpa cooldown lebih panjang", () => {
  const state = cooldownStateFromAudits([
    {
      idpel: "535170400010",
      provider_reason: "PROVIDER_HTTP_200",
      last_queried_at: new Date(NOW - 60_000).toISOString(),
    },
  ], NOW);
  assert.equal(state.get("535170400010")?.reason, "PROVIDER_HTTP_200");
  assert.equal(
    state.get("535170400010")?.until,
    NOW - 60_000 + DEFAULT_REJECTION_COOLDOWN_MS.PROVIDER_HTTP_200,
  );
});

test("audit penolakan yang masih segar masuk cooldown", () => {
  const state = cooldownStateFromAudits([
    {
      idpel: "535170400001",
      provider_reason: "PROVIDER_CONSOLIDATED_PERIOD",
      last_queried_at: new Date(NOW - 90_000).toISOString(),
    },
    {
      idpel: "535170400002",
      provider_reason: "PROVIDER_CONSOLIDATED_PERIOD",
      last_queried_at: new Date(NOW - 7 * 60 * 60_000).toISOString(),
    },
    {
      idpel: "535170400003",
      provider_reason: "SUCCESS_WITH_BILL",
      last_queried_at: new Date(NOW - 1_000).toISOString(),
    },
  ], NOW);

  assert.deepEqual(
    [...state.keys()],
    ["535170400001"],
  );
  assert.equal(
    state.get("535170400001")?.until,
    NOW - 90_000 + DEFAULT_REJECTION_COOLDOWN_MS.PROVIDER_CONSOLIDATED_PERIOD,
  );
});

test("override memperpanjang cooldown tanpa mengubah alasan", () => {
  const state = cooldownStateFromAudits([
    {
      idpel: "535170400009",
      provider_reason: "PROVIDER_PERIOD_MISMATCH",
      last_queried_at: new Date(NOW - 1_000).toISOString(),
    },
  ], NOW, 3_600_000);

  assert.equal(state.get("535170400009")?.reason, "PROVIDER_PERIOD_MISMATCH");
  assert.equal(state.get("535170400009")?.until, NOW - 1_000 + 3_600_000);
});

test("audit tanpa idpel atau waktu valid diabaikan dan hasil kosong aman", () => {
  const state = cooldownStateFromAudits([
    { idpel: "", provider_reason: "PROVIDER_CONSOLIDATED_PERIOD", last_queried_at: new Date(NOW).toISOString() },
    { idpel: "535170400005", provider_reason: "PROVIDER_CONSOLIDATED_PERIOD", last_queried_at: "not-a-date" },
    { idpel: "535170400006", provider_reason: "PROVIDER_CONSOLIDATED_PERIOD" },
  ] as any, NOW);

  assert.equal(state.size, 0);
  assert.equal(cooldownStateFromAudits([], NOW).size, 0);
});

test("cooldown DigiPro per baris mengikuti durasi RC dan mengabaikan alasan sistemik", () => {
  assert.equal(isDeterministicRejection("DIGIPRO_RC_02_FAILED"), true);
  assert.equal(isDeterministicRejection("DIGIPRO_RC_22_BILL_NOT_AVAILABLE"), true);
  assert.equal(isDeterministicRejection("DIGIPRO_RC_20_NUMBER_BLOCKED"), true);
  for (const reason of [
    "DIGIPRO_RC_17_INSUFFICIENT_BALANCE",
    "DIGIPRO_RC_13_INVALID_PAYLOAD",
    "DIGIPRO_RC_23_MULTI_NOT_SUPPORTED",
    "DIGIPRO_RC_310_MIN_NOMINAL",
    "DIGIPRO_NOT_CONFIGURED",
    "DIGIPRO_AUTH_REJECTED",
  ]) {
    assert.equal(isDeterministicRejection(reason), false, reason);
  }
  const state = cooldownStateFromAudits([
    {
      idpel: "535170400010",
      provider_reason: "DIGIPRO_RC_02_FAILED",
      last_queried_at: new Date(NOW - 60_000).toISOString(),
    },
    {
      idpel: "535170400011",
      provider_reason: "DIGIPRO_RC_20_NUMBER_BLOCKED",
      last_queried_at: new Date(NOW - 60_000).toISOString(),
    },
    {
      idpel: "535170400012",
      provider_reason: "DIGIPRO_RC_17_INSUFFICIENT_BALANCE",
      last_queried_at: new Date(NOW - 60_000).toISOString(),
    },
  ], NOW);
  assert.equal(state.get("535170400010")?.reason, "DIGIPRO_RC_02_FAILED");
  assert.equal(state.get("535170400010")?.until, NOW - 60_000 + 10 * 60_000);
  assert.equal(state.get("535170400011")?.reason, "DIGIPRO_RC_20_NUMBER_BLOCKED");
  assert.equal(state.get("535170400011")?.until, NOW - 60_000 + 24 * 60 * 60_000);
  assert.equal(state.has("535170400012"), false);
});

test("audit PAID eksternal RC 22 tidak memicu cooldown, audit ERROR tetap cooldown", () => {
  const queried = new Date(NOW - 60_000).toISOString();
  const state = cooldownStateFromAudits([
    {
      idpel: "535170400030",
      provider_reason: "DIGIPRO_RC_22_BILL_NOT_AVAILABLE",
      validation_status: "PAID",
      last_queried_at: queried,
    },
    {
      idpel: "535170400031",
      provider_reason: "DIGIPRO_RC_22_BILL_NOT_AVAILABLE",
      validation_status: "ERROR",
      last_queried_at: queried,
    },
    {
      idpel: "535170400032",
      provider_reason: "DIGIPRO_RC_22_BILL_NOT_AVAILABLE",
      validation_status: "VALID",
      last_queried_at: queried,
    },
  ], NOW);
  assert.equal(state.has("535170400030"), false);
  assert.equal(state.has("535170400032"), false);
  assert.equal(state.get("535170400031")?.reason, "DIGIPRO_RC_22_BILL_NOT_AVAILABLE");
  assert.equal(
    state.get("535170400031")?.until,
    NOW - 60_000 + DEFAULT_REJECTION_COOLDOWN_MS.DIGIPRO_RC_22_BILL_NOT_AVAILABLE,
  );
});

test("DIGIPRO_PAYLOAD_INVALID HTTP 400 sistemik tidak menambah cooldown per IDPEL", () => {
  const queried = new Date(NOW - 60_000).toISOString();
  const systemic = cooldownStateFromAudits([
    {
      idpel: "535170400020",
      provider_reason: "DIGIPRO_PAYLOAD_INVALID",
      provider_http_status: 400,
      last_queried_at: queried,
    },
  ], NOW);
  assert.equal(systemic.size, 0);

  const perRow = cooldownStateFromAudits([
    {
      idpel: "535170400021",
      provider_reason: "DIGIPRO_PAYLOAD_INVALID",
      provider_http_status: 200,
      last_queried_at: queried,
    },
    {
      idpel: "535170400022",
      provider_reason: "DIGIPRO_PAYLOAD_INVALID",
      last_queried_at: queried,
    },
  ], NOW);
  assert.equal(perRow.get("535170400021")?.until, NOW - 60_000 + 10 * 60_000);
  assert.equal(perRow.get("535170400022")?.until, NOW - 60_000 + 10 * 60_000);
});
