import test from "node:test";
import assert from "node:assert/strict";

import {
  DIGIPRO_ERROR_POLICIES,
  IAK_ERROR_POLICIES,
  digiproErrorPolicy,
  iakErrorPolicy,
  isRetryableProviderReason,
  isTerminalProviderReason,
  providerErrorPolicy,
  providerRetryDelaySeconds,
} from "./provider-error-policy.ts";
import { DIGIPRO_CLIENT_REASONS, DIGIPRO_RC_REASONS } from "../_shared/digipro-rc.ts";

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
  const digiproReasons = Object.values(DIGIPRO_ERROR_POLICIES).map((policy) => policy.reason);
  assert.equal(new Set(digiproReasons).size, digiproReasons.length);
  assert.equal(new Set([...reasons, ...digiproReasons]).size, reasons.length + digiproReasons.length);
});

test("DigiPro RC 02 retryable, bukan terminal, dan bukan bukti lunas", () => {
  const policy = digiproErrorPolicy(DIGIPRO_RC_REASONS["02"]);
  assert.ok(policy);
  assert.equal(policy.reason, DIGIPRO_RC_REASONS["02"]);
  assert.equal(policy.retryable, true);
  assert.equal(policy.terminal, false);
  assert.equal(policy.maxAttempts, 12);
  assert.equal(providerRetryDelaySeconds(policy, 1), 10 * 60);
  assert.equal(providerRetryDelaySeconds(policy, 2), 20 * 60);
  assert.equal(providerRetryDelaySeconds(policy, 3), 40 * 60);
  assert.equal(providerRetryDelaySeconds(policy, 10), 60 * 60);
  assert.equal(isTerminalProviderReason(DIGIPRO_RC_REASONS["02"]), false);
  assert.equal(isRetryableProviderReason(DIGIPRO_RC_REASONS["02"]), true);
  assert.equal(digiproErrorPolicy("00"), null);
});

test("DigiPro pending dan transien retryable tanpa terminal", () => {
  for (const rc of ["03", "99", "12", "15", "19", "22", "24", "25", "26", "30", "32"]) {
    const policy = digiproErrorPolicy(DIGIPRO_RC_REASONS[rc]);
    assert.ok(policy, rc);
    assert.equal(policy.retryable, true, rc);
    assert.equal(policy.terminal, false, rc);
  }
  const unknown = digiproErrorPolicy(DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING);
  assert.ok(unknown);
  assert.equal(unknown.retryable, true);
  assert.equal(unknown.terminal, false);

  const billNotAvailable = digiproErrorPolicy(DIGIPRO_RC_REASONS["22"]);
  assert.ok(billNotAvailable);
  assert.equal(billNotAvailable.maxAttempts, Number.MAX_SAFE_INTEGER);
  assert.equal(providerRetryDelaySeconds(billNotAvailable, 1), 6 * 60 * 60);
  assert.equal(providerRetryDelaySeconds(billNotAvailable, 99), 6 * 60 * 60);
});

test("DigiPro penolakan pelanggan dan payload per baris bersifat terminal", () => {
  const terminalReasons = [
    DIGIPRO_RC_REASONS["20"],
    DIGIPRO_RC_REASONS["21"],
    DIGIPRO_RC_REASONS["27"],
    DIGIPRO_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH,
    DIGIPRO_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID,
    DIGIPRO_CLIENT_REASONS.PAYLOAD_COUNT_MISMATCH,
    DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID,
  ];
  for (const reason of terminalReasons) {
    const policy = providerErrorPolicy(reason);
    assert.ok(policy, reason);
    assert.equal(policy.retryable, false, reason);
    assert.equal(policy.terminal, true, reason);
    assert.equal(policy.maxAttempts, 1, reason);
    assert.equal(providerRetryDelaySeconds(policy, 1), 0, reason);
    assert.equal(isTerminalProviderReason(reason), true, reason);
  }
});

test("DigiPro akun/konfigurasi dan payload sistemik pause-retry, bukan terminal", () => {
  const pauseReasons = [
    DIGIPRO_RC_REASONS["10"],
    DIGIPRO_RC_REASONS["11"],
    DIGIPRO_RC_REASONS["14"],
    DIGIPRO_RC_REASONS["16"],
    DIGIPRO_RC_REASONS["17"],
    DIGIPRO_RC_REASONS["18"],
    DIGIPRO_RC_REASONS["28"],
    DIGIPRO_RC_REASONS["29"],
    DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED,
    DIGIPRO_CLIENT_REASONS.AUTH_REJECTED,
    DIGIPRO_RC_REASONS["13"],
    DIGIPRO_RC_REASONS["23"],
    DIGIPRO_RC_REASONS["31"],
    DIGIPRO_RC_REASONS["310"],
    DIGIPRO_RC_REASONS["311"],
    DIGIPRO_RC_REASONS["312"],
    DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID,
  ];
  for (const reason of pauseReasons) {
    const policy = digiproErrorPolicy(reason);
    assert.ok(policy, reason);
    assert.equal(policy.retryable, true, reason);
    assert.equal(policy.terminal, false, reason);
    assert.equal(policy.maxAttempts, Number.MAX_SAFE_INTEGER, reason);
  }
  const insufficientBalance = digiproErrorPolicy(DIGIPRO_RC_REASONS["17"]);
  assert.ok(insufficientBalance);
  assert.equal(providerRetryDelaySeconds(insufficientBalance, 1), 30 * 60);
  assert.equal(providerRetryDelaySeconds(insufficientBalance, 2), 60 * 60);
  assert.equal(providerRetryDelaySeconds(insufficientBalance, 3), 120 * 60);
  assert.equal(providerRetryDelaySeconds(insufficientBalance, 20), 120 * 60);
  const duplicateRef = digiproErrorPolicy(DIGIPRO_RC_REASONS["19"]);
  assert.ok(duplicateRef);
  assert.equal(providerRetryDelaySeconds(duplicateRef, 1), 60);
  assert.equal(providerRetryDelaySeconds(duplicateRef, 2), 120);
  assert.equal(providerRetryDelaySeconds(duplicateRef, 20), 10 * 60);
});

test("DigiPro transport error retryable dan semua reason resmi punya kebijakan", () => {
  for (const reason of [
    DIGIPRO_CLIENT_REASONS.NETWORK_ERROR,
    DIGIPRO_CLIENT_REASONS.RESPONSE_MALFORMED,
  ]) {
    const policy = digiproErrorPolicy(reason);
    assert.ok(policy, reason);
    assert.equal(policy.retryable, true, reason);
    assert.equal(policy.terminal, false, reason);
  }
  const officialRcReasons = Object.values(DIGIPRO_RC_REASONS).filter(
    (reason) => reason !== DIGIPRO_RC_REASONS["00"],
  );
  for (const reason of officialRcReasons) {
    assert.ok(digiproErrorPolicy(reason), reason);
  }
  for (const reason of [
    DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED,
    DIGIPRO_CLIENT_REASONS.NETWORK_ERROR,
    DIGIPRO_CLIENT_REASONS.RESPONSE_MALFORMED,
    DIGIPRO_CLIENT_REASONS.AUTH_REJECTED,
    DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING,
    DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID,
    DIGIPRO_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH,
    DIGIPRO_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID,
    DIGIPRO_CLIENT_REASONS.PAYLOAD_COUNT_MISMATCH,
    DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID,
  ]) {
    assert.ok(digiproErrorPolicy(reason), reason);
  }
});
