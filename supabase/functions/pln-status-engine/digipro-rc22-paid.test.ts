import test from "node:test";
import assert from "node:assert/strict";
import {
  buildDigiProRc22ExternalPaidAuditMetadata,
  buildDigiProRc22ExternalPaidPatch,
  DIGIPRO_RC22_EXTERNAL_PAID_REASON,
  isDigiProRc22ExternalPaidCandidate,
} from "./digipro-rc22-paid.ts";

const BASE = {
  provider: "DigiPro",
  reason: "DIGIPRO_RC_22_BILL_NOT_AVAILABLE",
  candidateType: "EXISTING_BILLING",
  status: "UNPAID",
  amount: 45131,
  period: "202612",
  targetPeriod: "202612",
} as const;

test("RC 22 DigiPro pada billing UNPAID valid menjadi kandidat PAID eksternal", () => {
  assert.equal(isDigiProRc22ExternalPaidCandidate(BASE), true);
  for (const candidateType of ["EXISTING_BILLING", "IMPORT_REVALIDATION", "HISTORICAL_UNPAID"]) {
    assert.equal(
      isDigiProRc22ExternalPaidCandidate({ ...BASE, candidateType }),
      true,
      candidateType,
    );
  }
});

test("RC 22 tidak menutup missing billing maupun audit-only September", () => {
  for (const candidateType of ["MISSING_BILLING", "SEPTEMBER_UNPAID_AUDIT", "", "UNKNOWN"]) {
    assert.equal(
      isDigiProRc22ExternalPaidCandidate({ ...BASE, candidateType }),
      false,
      candidateType,
    );
  }
});

test("RC 22 hanya berlaku untuk DigiPro + RC 22 + UNPAID + nominal lokal valid", () => {
  assert.equal(isDigiProRc22ExternalPaidCandidate({ ...BASE, provider: "PituCode" }), false);
  assert.equal(isDigiProRc22ExternalPaidCandidate({ ...BASE, provider: "" }), false);
  assert.equal(
    isDigiProRc22ExternalPaidCandidate({ ...BASE, reason: "DIGIPRO_RC_02_FAILED" }),
    false,
  );
  assert.equal(isDigiProRc22ExternalPaidCandidate({ ...BASE, status: "PAID" }), false);
  assert.equal(isDigiProRc22ExternalPaidCandidate({ ...BASE, status: "UNKNOWN" }), false);
  for (const amount of [0, -1, null, undefined, "", "abc", NaN]) {
    assert.equal(
      isDigiProRc22ExternalPaidCandidate({ ...BASE, amount }),
      false,
      String(amount),
    );
  }
  assert.equal(isDigiProRc22ExternalPaidCandidate({ ...BASE, amount: "45131" }), true);
});

test("RC 22 gagal-closed bila periode billing berbeda dari periode target", () => {
  assert.equal(isDigiProRc22ExternalPaidCandidate({ ...BASE, period: "202611" }), false);
  assert.equal(isDigiProRc22ExternalPaidCandidate({ ...BASE, period: "" }), false);
  assert.equal(isDigiProRc22ExternalPaidCandidate({ ...BASE, targetPeriod: "" }), false);
});

test("patch PAID eksternal tidak mengubah field finansial", () => {
  const now = "2026-12-25T10:00:00.000Z";
  const patch = buildDigiProRc22ExternalPaidPatch(now);
  assert.deepEqual(patch, {
    status: "PAID",
    synced_at: now,
    updated_at: now,
    nominal_checked_at: now,
  });
  for (const key of ["amount", "admin_bank", "penalty", "category", "irisan_kind"]) {
    assert.equal(Object.prototype.hasOwnProperty.call(patch, key), false, key);
  }
});

test("metadata audit menandai EXTERNAL_PAID / DIGIPRO_RC_22", () => {
  const meta = buildDigiProRc22ExternalPaidAuditMetadata({
    amount: 45131,
    period: "202612",
    idpel: "535110022266",
  });
  assert.equal(meta.external_paid, true);
  assert.equal(meta.external_paid_reason, "EXTERNAL_PAID");
  assert.equal(meta.external_paid_signal, "DIGIPRO_RC_22");
  assert.equal(meta.external_paid_source, "EXISTING_BILLING");
  assert.equal(meta.external_paid_local_amount, 45131);
  assert.equal(DIGIPRO_RC22_EXTERNAL_PAID_REASON, "DIGIPRO_RC_22_EXTERNAL_PAID");
});
