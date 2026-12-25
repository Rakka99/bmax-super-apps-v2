import test from "node:test";
import assert from "node:assert/strict";
import {
  isTransientDeadError,
  providerHealthFromJobMetadata,
  TRANSIENT_DEAD_ERROR_TYPES,
} from "./dead-queue-sweep.ts";

const NOW = Date.parse("2026-11-30T10:00:00Z");
const recent = new Date(NOW - 60_000).toISOString();

test("hanya kegagalan transport yang dianggap transien", () => {
  for (const value of [
    "PROVIDER_HTTP_503",
    "PROVIDER_HTTP_500",
    "HTTP_5XX",
    "HTTP_520",
    "REQUEST_TIMEOUT",
    "HTTP_429",
    "DIGIPRO_NETWORK_ERROR",
    "DIGIPRO_RESPONSE_MALFORMED",
  ]) {
    assert.equal(isTransientDeadError(value), true, value);
  }
  for (const value of [
    "PROVIDER_CONSOLIDATED_PERIOD",
    "IRISAN_CARRY_IMMUTABLE_BY_WORKER",
    "PROVIDER_PERIOD_MISMATCH",
    "PROVIDER_HTTP_200",
    "PAID_NO_AMOUNT",
    "DIGIPRO_RC_02_FAILED",
    "DIGIPRO_RC_22_BILL_NOT_AVAILABLE",
    "DIGIPRO_PAYLOAD_INVALID",
    "DIGIPRO_RC_17_INSUFFICIENT_BALANCE",
    "",
    null,
  ]) {
    assert.equal(isTransientDeadError(value), false, String(value));
  }
  assert.ok(TRANSIENT_DEAD_ERROR_TYPES.includes("PROVIDER_HTTP_503"));
});

test("job bersih atau job lama tidak menahan requeue", () => {
  assert.deepEqual(
    providerHealthFromJobMetadata({ processed: 24, errors: 1, timeouts: 1 }, recent, NOW),
    { healthy: true, reason: "HEALTHY" },
  );
  assert.deepEqual(
    providerHealthFromJobMetadata(
      { processed: 24, errors: 24, timeouts: 5 },
      new Date(NOW - 31 * 60_000).toISOString(),
      NOW,
    ),
    { healthy: true, reason: "NO_RECENT_JOB" },
  );
});

test("429 terbaru langsung menahan requeue", () => {
  assert.deepEqual(
    providerHealthFromJobMetadata({ retry_429: 1, processed: 24, errors: 0 }, recent, NOW),
    { healthy: false, reason: "RECENT_429" },
  );
  assert.deepEqual(
    providerHealthFromJobMetadata(
      { processed: 24, errors: 0, provider_outcomes: { http429: 1, success: 23 } },
      recent,
      NOW,
    ),
    { healthy: false, reason: "RECENT_429" },
  );
});

test("tiga timeout atau tiga 5xx menahan requeue", () => {
  assert.equal(
    providerHealthFromJobMetadata({ timeouts: 3, processed: 24, errors: 3 }, recent, NOW).reason,
    "RECENT_TIMEOUTS",
  );
  assert.equal(
    providerHealthFromJobMetadata(
      { processed: 24, errors: 3, provider_outcomes: { http5xx: 3, success: 21 } },
      recent,
      NOW,
    ).reason,
    "RECENT_5XX",
  );
});

test("rasio error tinggi atau sukses rendah menahan requeue", () => {
  assert.equal(
    providerHealthFromJobMetadata({ processed: 10, errors: 4 }, recent, NOW).reason,
    "HIGH_ERROR_RATE",
  );
  assert.equal(
    providerHealthFromJobMetadata(
      { processed: 10, errors: 1, provider_outcomes: { success: 2, timeout: 2, http5xx: 1, otherError: 1 } },
      recent,
      NOW,
    ).reason,
    "LOW_SUCCESS_RATIO",
  );
});

test("metadata kosong tidak menghasilkan blokir palsu", () => {
  assert.deepEqual(providerHealthFromJobMetadata(null, recent, NOW), {
    healthy: true,
    reason: "NO_RECENT_JOB",
  });
  assert.deepEqual(providerHealthFromJobMetadata({}, new Date(NOW).toISOString(), NOW), {
    healthy: true,
    reason: "HEALTHY",
  });
});
