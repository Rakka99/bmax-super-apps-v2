import test from "node:test";
import assert from "node:assert/strict";

import {
  DIGIPRO_ACCOUNT_CONFIG_REASONS,
  DIGIPRO_CLIENT_REASONS,
  DIGIPRO_RC_REASONS,
  DIGIPRO_SYSTEMIC_PAYLOAD_REASONS,
  classifyDigiProRc,
  inquiryProviderLabel,
  isDigiProAccountConfigReason,
  isDigiProSystemicPayloadReason,
  normalizeDigiProRc,
  resolveInquiryProvider,
} from "./digipro-rc.ts";

test("provider default PituCode; hanya DIGIPRO eksplisit yang mengaktifkan DigiPro", () => {
  for (const value of [undefined, null, "", "   ", "PITUCODE", "pitu", "digi pro", "IAK", "unknown"]) {
    assert.equal(resolveInquiryProvider(value), "PITUCODE", String(value));
  }
  for (const value of ["DIGIPRO", "digipro", " DigiPro ", "DIGIPRO\n"]) {
    assert.equal(resolveInquiryProvider(value), "DIGIPRO", JSON.stringify(value));
  }
  assert.equal(inquiryProviderLabel("PITUCODE"), "PituCode");
  assert.equal(inquiryProviderLabel("DIGIPRO"), "DigiPro");
});

test("normalizeDigiProRc menormalkan angka/string dan mempertahankan nilai kosong", () => {
  assert.equal(normalizeDigiProRc("00"), "00");
  assert.equal(normalizeDigiProRc("0"), "00");
  assert.equal(normalizeDigiProRc(0), "00");
  assert.equal(normalizeDigiProRc(2), "02");
  assert.equal(normalizeDigiProRc("2"), "02");
  assert.equal(normalizeDigiProRc(" 13 "), "13");
  assert.equal(normalizeDigiProRc("310"), "310");
  assert.equal(normalizeDigiProRc(310), "310");
  assert.equal(normalizeDigiProRc(100), "100");
  assert.equal(normalizeDigiProRc(null), null);
  assert.equal(normalizeDigiProRc(undefined), null);
  assert.equal(normalizeDigiProRc(""), null);
  assert.equal(normalizeDigiProRc("   "), null);
});

test("hanya RC 00 yang SUCCESS; RC 02 generik, bukan bukti lunas", () => {
  assert.deepEqual(classifyDigiProRc("00"), { rc: "00", disposition: "SUCCESS", reason: null });
  assert.deepEqual(classifyDigiProRc(0), { rc: "00", disposition: "SUCCESS", reason: null });
  assert.deepEqual(classifyDigiProRc("02"), {
    rc: "02",
    disposition: "GENERIC_FAILURE",
    reason: DIGIPRO_RC_REASONS["02"],
  });
});

test("pemetaan seluruh RC resmi DigiPro sesuai disposisi", () => {
  const expected: Record<string, { disposition: string; reason: string }> = {
    "03": { disposition: "PENDING", reason: DIGIPRO_RC_REASONS["03"] },
    "99": { disposition: "PENDING", reason: DIGIPRO_RC_REASONS["99"] },
    "12": { disposition: "TRANSIENT", reason: DIGIPRO_RC_REASONS["12"] },
    "15": { disposition: "TRANSIENT", reason: DIGIPRO_RC_REASONS["15"] },
    "22": { disposition: "TRANSIENT", reason: DIGIPRO_RC_REASONS["22"] },
    "24": { disposition: "TRANSIENT", reason: DIGIPRO_RC_REASONS["24"] },
    "25": { disposition: "TRANSIENT", reason: DIGIPRO_RC_REASONS["25"] },
    "26": { disposition: "TRANSIENT", reason: DIGIPRO_RC_REASONS["26"] },
    "30": { disposition: "TRANSIENT", reason: DIGIPRO_RC_REASONS["30"] },
    "32": { disposition: "TRANSIENT", reason: DIGIPRO_RC_REASONS["32"] },
    "20": { disposition: "CUSTOMER_TERMINAL", reason: DIGIPRO_RC_REASONS["20"] },
    "21": { disposition: "CUSTOMER_TERMINAL", reason: DIGIPRO_RC_REASONS["21"] },
    "27": { disposition: "CUSTOMER_TERMINAL", reason: DIGIPRO_RC_REASONS["27"] },
    "10": { disposition: "ACCOUNT_CONFIG", reason: DIGIPRO_RC_REASONS["10"] },
    "11": { disposition: "ACCOUNT_CONFIG", reason: DIGIPRO_RC_REASONS["11"] },
    "14": { disposition: "ACCOUNT_CONFIG", reason: DIGIPRO_RC_REASONS["14"] },
    "16": { disposition: "ACCOUNT_CONFIG", reason: DIGIPRO_RC_REASONS["16"] },
    "17": { disposition: "ACCOUNT_CONFIG", reason: DIGIPRO_RC_REASONS["17"] },
    "18": { disposition: "ACCOUNT_CONFIG", reason: DIGIPRO_RC_REASONS["18"] },
    "28": { disposition: "ACCOUNT_CONFIG", reason: DIGIPRO_RC_REASONS["28"] },
    "29": { disposition: "ACCOUNT_CONFIG", reason: DIGIPRO_RC_REASONS["29"] },
    "13": { disposition: "PAYLOAD_BUG", reason: DIGIPRO_RC_REASONS["13"] },
    "19": { disposition: "PAYLOAD_BUG", reason: DIGIPRO_RC_REASONS["19"] },
    "23": { disposition: "PAYLOAD_BUG", reason: DIGIPRO_RC_REASONS["23"] },
    "31": { disposition: "PAYLOAD_BUG", reason: DIGIPRO_RC_REASONS["31"] },
    "310": { disposition: "PAYLOAD_BUG", reason: DIGIPRO_RC_REASONS["310"] },
    "311": { disposition: "PAYLOAD_BUG", reason: DIGIPRO_RC_REASONS["311"] },
    "312": { disposition: "PAYLOAD_BUG", reason: DIGIPRO_RC_REASONS["312"] },
  };
  for (const [rc, want] of Object.entries(expected)) {
    const info = classifyDigiProRc(rc);
    assert.equal(info.rc, rc, rc);
    assert.equal(info.disposition, want.disposition, rc);
    assert.equal(info.reason, want.reason, rc);
  }
});

test("RC kosong/tak dikenal diperlakukan pending tanpa menulis billing", () => {
  assert.deepEqual(classifyDigiProRc(null), {
    rc: null,
    disposition: "PENDING",
    reason: DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING,
  });
  assert.deepEqual(classifyDigiProRc(""), {
    rc: null,
    disposition: "PENDING",
    reason: DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING,
  });
  const unknown = classifyDigiProRc("77");
  assert.equal(unknown.rc, "77");
  assert.equal(unknown.disposition, "PENDING");
  assert.equal(unknown.reason, DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING);
});

test("daftar alasan akun/konfigurasi dan payload sistemik tidak tumpang tindih", () => {
  assert.equal(DIGIPRO_ACCOUNT_CONFIG_REASONS.length, 10);
  assert.equal(DIGIPRO_SYSTEMIC_PAYLOAD_REASONS.length, 6);
  for (const reason of DIGIPRO_ACCOUNT_CONFIG_REASONS) {
    assert.equal(isDigiProAccountConfigReason(reason), true, reason);
    assert.equal(isDigiProSystemicPayloadReason(reason), false, reason);
  }
  for (const reason of DIGIPRO_SYSTEMIC_PAYLOAD_REASONS) {
    assert.equal(isDigiProSystemicPayloadReason(reason), true, reason);
    assert.equal(isDigiProAccountConfigReason(reason), false, reason);
  }
  assert.equal(isDigiProAccountConfigReason(DIGIPRO_CLIENT_REASONS.AUTH_REJECTED), true);
  assert.equal(isDigiProAccountConfigReason(DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED), true);
  // PAYLOAD_INVALID dipakai juga untuk payload rc 00 per baris, jadi tidak
  // dimasukkan ke daftar sistemik; pause HTTP 400 ditangani pemanggil.
  assert.equal(isDigiProSystemicPayloadReason(DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID), false);
  assert.equal(isDigiProSystemicPayloadReason("DIGIPRO_RC_20_NUMBER_BLOCKED"), false);
  assert.equal(isDigiProAccountConfigReason(undefined), false);
  assert.equal(isDigiProAccountConfigReason(""), false);
});
