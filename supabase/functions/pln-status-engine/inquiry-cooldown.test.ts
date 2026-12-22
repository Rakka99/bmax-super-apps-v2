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
