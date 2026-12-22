import test from "node:test";
import assert from "node:assert/strict";

import {
  IAK_ERROR_POLICIES,
  iakErrorPolicy,
  isRetryableProviderReason,
  isTerminalProviderReason,
  providerErrorPolicy,
  providerRetryDelaySeconds,
} from "./provider-error-policy.ts";

test("10 BILL IS NOT AVAILABLE retryable dan tidak pernah terminal", () => {
  const policy = iakErrorPolicy("10");
  assert.ok(policy);
  assert.equal(policy.reason, "PROVIDER_BILL_NOT_AVAILABLE");
  assert.equal(policy.retryable, true);
  assert.equal(policy.terminal, false);
  assert.equal(policy.maxAttempts, Number.MAX_SAFE_INTEGER);
  assert.equal(providerRetryDelaySeconds(policy, 1), 6 * 60 * 60);
  assert.equal(providerRetryDelaySeconds(policy, 99), 6 * 60 * 60);
});

test("08/13/14 adalah penolakan deterministik terminal", () => {
  for (const code of ["08", "13", "14"]) {
    const policy = iakErrorPolicy(code);
    assert.ok(policy, code);
    assert.equal(policy.retryable, false, code);
    assert.equal(policy.terminal, true, code);
    assert.equal(providerRetryDelaySeconds(policy, 1), 0, code);
  }
  assert.equal(isTerminalProviderReason("PROVIDER_BILLING_ID_BLOCKED"), true);
  assert.equal(isTerminalProviderReason("PROVIDER_INVALID_IDPEL"), true);
  assert.equal(isRetryableProviderReason("PROVIDER_BILL_NOT_AVAILABLE"), true);
});

test("kode transien tetap retryable dengan jeda terukur", () => {
  for (const code of ["9", "33", "39", "44", "45", "91", "92", "103", "105", "106", "109", "110", "201"]) {
    const policy = iakErrorPolicy(code);
    assert.ok(policy, code);
    assert.equal(policy.retryable, true, code);
    assert.equal(policy.terminal, false, code);
  }
  const billerError = iakErrorPolicy("105");
  assert.ok(billerError);
  assert.equal(providerRetryDelaySeconds(billerError, 1), 10 * 60);
  assert.equal(providerRetryDelaySeconds(billerError, 2), 20 * 60);
  assert.equal(providerRetryDelaySeconds(billerError, 3), 40 * 60);
  assert.equal(providerRetryDelaySeconds(billerError, 10), 60 * 60);
});

test("kode tidak dikenal tidak punya kebijakan (fail-closed oleh pemanggil)", () => {
  assert.equal(iakErrorPolicy("999"), null);
  assert.equal(iakErrorPolicy(""), null);
  assert.equal(iakErrorPolicy(null), null);
  assert.equal(providerErrorPolicy("PROVIDER_HTTP_200"), null);
  assert.equal(providerErrorPolicy("PROVIDER_BILL_NOT_AVAILABLE")?.reason, "PROVIDER_BILL_NOT_AVAILABLE");
});

test("semua reason unik agar audit tidak ambigu", () => {
  const reasons = Object.values(IAK_ERROR_POLICIES).map((policy) => policy.reason);
  assert.equal(new Set(reasons).size, reasons.length);
});
