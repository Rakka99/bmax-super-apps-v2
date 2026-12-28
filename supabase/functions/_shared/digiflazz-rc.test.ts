import test from "node:test";
import assert from "node:assert/strict";

import {
  DEFAULT_DIGIFLAZZ_API_URL,
  DEFAULT_DIGIFLAZZ_INQUIRY_CODE,
  DEFAULT_DIGIFLAZZ_PAYMENT_CODE,
  DIGIFLAZZ_CLIENT_REASONS,
  classifyDigiflazzRc,
  inquiryProviderLabel,
  isDigiflazzDocumentedFailureRc,
  isDigiflazzRefundableFailureRc,
  normalizeDigiflazzRc,
  resolveInquiryProvider,
} from "./digiflazz-rc.ts";

test("provider default PituCode; hanya DIGIFLAZZ eksplisit yang mengaktifkan Digiflazz", () => {
  for (const value of [undefined, null, "", "   ", "PITUCODE", "pitu", "digi pro", "IAK", "unknown"]) {
    assert.equal(resolveInquiryProvider(value), "PITUCODE", String(value));
  }
  for (const value of ["DIGIFLAZZ", "digiflazz", " Digiflazz ", "DIGIFLAZZ\n"]) {
    assert.equal(resolveInquiryProvider(value), "DIGIFLAZZ", JSON.stringify(value));
  }
  assert.equal(inquiryProviderLabel("PITUCODE"), "PituCode");
  assert.equal(inquiryProviderLabel("DIGIFLAZZ"), "Digiflazz");
  assert.equal(DEFAULT_DIGIFLAZZ_INQUIRY_CODE, "INQ");
  assert.equal(DEFAULT_DIGIFLAZZ_PAYMENT_CODE, "INQ");
  assert.equal(DEFAULT_DIGIFLAZZ_API_URL, "https://api.digiflazz.com/v1/transaction");
});

test("normalizeDigiflazzRc menormalkan angka/string dan mempertahankan nilai kosong", () => {
  assert.equal(normalizeDigiflazzRc("00"), "00");
  assert.equal(normalizeDigiflazzRc("0"), "00");
  assert.equal(normalizeDigiflazzRc(0), "00");
  assert.equal(normalizeDigiflazzRc(2), "02");
  assert.equal(normalizeDigiflazzRc("2"), "02");
  assert.equal(normalizeDigiflazzRc(" 13 "), "13");
  assert.equal(normalizeDigiflazzRc("310"), "310");
  assert.equal(normalizeDigiflazzRc(310), "310");
  assert.equal(normalizeDigiflazzRc(100), "100");
  assert.equal(normalizeDigiflazzRc(null), null);
  assert.equal(normalizeDigiflazzRc(undefined), null);
  assert.equal(normalizeDigiflazzRc(""), null);
  assert.equal(normalizeDigiflazzRc("   "), null);
});

test("hanya RC 00 yang SUCCESS; RC tak dikenal pending fail-closed", () => {
  assert.deepEqual(classifyDigiflazzRc("00"), { rc: "00", disposition: "SUCCESS", reason: null });
  assert.deepEqual(classifyDigiflazzRc(0), { rc: "00", disposition: "SUCCESS", reason: null });
  const unknown = classifyDigiflazzRc("77");
  assert.equal(unknown.rc, "77");
  assert.equal(unknown.disposition, "PENDING");
  assert.equal(unknown.reason, DIGIFLAZZ_CLIENT_REASONS.UNKNOWN_RC_PENDING);
  assert.deepEqual(classifyDigiflazzRc(null), {
    rc: null,
    disposition: "PENDING",
    reason: DIGIFLAZZ_CLIENT_REASONS.UNKNOWN_RC_PENDING,
  });
});

test("pemetaan RC Digiflazz sesuai disposisi", () => {
  const expected: Record<string, string> = {
    "03": "PENDING",
    "99": "PENDING",
    "01": "TRANSIENT",
    "70": "TRANSIENT",
    "40": "PAYLOAD_BUG",
    "86": "PAYLOAD_BUG",
    "41": "ACCOUNT_CONFIG",
    "44": "ACCOUNT_CONFIG",
    "51": "CUSTOMER_TERMINAL",
    "02": "GENERIC_FAILURE",
  };
  for (const [rc, disposition] of Object.entries(expected)) {
    const info = classifyDigiflazzRc(rc);
    assert.equal(info.rc, rc, rc);
    assert.equal(info.disposition, disposition, rc);
    assert.equal(info.reason, `DIGIFLAZZ_RC_${rc}`, rc);
  }
});

test("refundable allowlist mengecualikan timeout/not-found/ambiguous", () => {
  assert.equal(isDigiflazzRefundableFailureRc("02"), true);
  assert.equal(isDigiflazzRefundableFailureRc("40"), true);
  assert.equal(isDigiflazzRefundableFailureRc("51"), true);
  assert.equal(isDigiflazzRefundableFailureRc("84"), true);
  for (const rc of ["00", "01", "03", "50", "70", "99", "77", null]) {
    assert.equal(isDigiflazzRefundableFailureRc(rc), false, String(rc));
  }
  assert.equal(isDigiflazzDocumentedFailureRc("01"), true);
  assert.equal(isDigiflazzDocumentedFailureRc("50"), true);
  assert.equal(isDigiflazzDocumentedFailureRc("70"), true);
  assert.equal(isDigiflazzDocumentedFailureRc("77"), false);
});
