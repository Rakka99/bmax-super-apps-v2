import test from "node:test";
import assert from "node:assert/strict";

import { normalizeDigiflazzInquiryResponse, normalizeDigiflazzPaymentResponse } from "./digiflazz-pln-client.ts";
import { DIGIFLAZZ_CLIENT_REASONS } from "./digiflazz-rc.ts";
import {
  buildDigiflazzPpobPaymentExpectation,
  decideDigiflazzPpobPayment,
  describeDigiflazzPpobFailure,
  extractPpobInquiryFromDigiflazz,
  parseStoredPpobPeriodCodes,
  readDigiflazzPpobConfig,
} from "./digiflazz-ppob.ts";

const IDPEL = "535110562204";
const REF = "BMAX-TEST-0001";

function rawSuccess(periods: string[], overrides: Record<string, unknown> = {}) {
  const detailPeriods = overrides.detailPeriods ?? periods;
  const amount = overrides.amount ?? "8000";
  const denda = overrides.denda ?? "500";
  const admin = overrides.admin ?? "2500";
  const detail = Array.isArray(overrides.detail)
    ? overrides.detail
    : [
        {
          periode: Array.isArray(detailPeriods) ? detailPeriods.join(",") : detailPeriods,
          nilai_tagihan: amount,
          admin,
          denda,
          meter_awal: "0001",
          meter_akhir: "0002",
        },
        ...Array.from({ length: Math.max(0, periods.length - (Array.isArray(detailPeriods) ? detailPeriods.length : 1)) }, () => ({})),
      ];
  const data: Record<string, unknown> = {
    ref_id: REF,
    customer_no: IDPEL,
    customer_name: "PELANGGAN A",
    buyer_sku_code: "INQ",
    admin: 2500,
    message: "Transaksi Sukses",
    status: "Sukses",
    rc: "00",
    buyer_last_saldo: 100000,
    price: overrides.price ?? "10000",
    selling_price: overrides.sellingPrice ?? "11000",
    desc: {
      tarif: "R1",
      daya: 900,
      lembar_tagihan: periods.length,
      detail,
    },
  };
  if (overrides.inner) Object.assign(data, overrides.inner as Record<string, unknown>);
  if (overrides.desc) Object.assign(data.desc as Record<string, unknown>, overrides.desc as Record<string, unknown>);
  if (overrides.detailOverride) (data.desc as Record<string, unknown>).detail = overrides.detailOverride;
  return overrides.wrap === false ? data : { data };
}

function normalizedInquiry(raw: unknown, opts: Record<string, unknown> = {}) {
  return normalizeDigiflazzInquiryResponse({
    raw,
    httpStatus: "httpStatus" in opts ? (opts.httpStatus as number | null) : 200,
    timeout: opts.timeout === true,
    networkError: (opts.networkError as string | null | undefined) ?? null,
    parseError: opts.parseError === true,
    requestedIdpel: (opts.requestedIdpel as string | undefined) ?? IDPEL,
    refId: (opts.refId as string | undefined) ?? REF,
    preflightError: (opts.preflightError as string | null | undefined) ?? null,
  });
}

test("readDigiflazzPpobConfig: missing credentials + defaults", () => {
  const empty = readDigiflazzPpobConfig(() => undefined);
  assert.equal(empty.config, null);
  assert.deepEqual(empty.missing, ["DIGIFLAZZ_USERNAME", "DIGIFLAZZ_API_KEY"]);

  const partial = readDigiflazzPpobConfig((key) => (key === "DIGIFLAZZ_USERNAME" ? "  user  " : undefined));
  assert.equal(partial.config, null);
  assert.deepEqual(partial.missing, ["DIGIFLAZZ_API_KEY"]);

  const ok = readDigiflazzPpobConfig((key) => {
    if (key === "DIGIFLAZZ_USERNAME") return " user ";
    if (key === "DIGIFLAZZ_API_KEY") return " key ";
    if (key === "DIGIFLAZZ_API_URL") return "  https://example.test/tx  ";
    if (key === "DIGIFLAZZ_PLN_INQUIRY_CODE") return "  inq  ";
    if (key === "DIGIFLAZZ_PLN_PAYMENT_CODE") return "  pay  ";
    if (key === "DIGIFLAZZ_TIMEOUT_MS") return "abc";
    return undefined;
  });
  assert.ok(ok.config);
  assert.equal(ok.config!.username, "user");
  assert.equal(ok.config!.apiKey, "key");
  assert.equal(ok.config!.url, "https://example.test/tx");
  assert.equal(ok.config!.inquiryCode, "inq");
  assert.equal(ok.config!.paymentCode, "pay");
  assert.equal(ok.config!.timeoutMs, null);
  assert.deepEqual(ok.missing, []);

  const withTimeout = readDigiflazzPpobConfig((key) => {
    if (key === "DIGIFLAZZ_USERNAME") return "u";
    if (key === "DIGIFLAZZ_API_KEY") return "k";
    if (key === "DIGIFLAZZ_TIMEOUT_MS") return "12000";
    return undefined;
  });
  assert.equal(withTimeout.config!.timeoutMs, 12000);
  assert.equal(withTimeout.config!.inquiryCode, "INQ");
  assert.equal(withTimeout.config!.paymentCode, "INQ");

  const badTimeout = readDigiflazzPpobConfig((key) => {
    if (key === "DIGIFLAZZ_USERNAME") return "u";
    if (key === "DIGIFLAZZ_API_KEY") return "k";
    if (key === "DIGIFLAZZ_TIMEOUT_MS") return "0";
    return undefined;
  });
  assert.equal(badTimeout.config!.timeoutMs, null);
});

test("parseStoredPpobPeriodCodes validates periods", () => {
  assert.equal(parseStoredPpobPeriodCodes(null), null);
  assert.equal(parseStoredPpobPeriodCodes({}), null);
  assert.equal(parseStoredPpobPeriodCodes({ period_codes: [] }), null);
  assert.equal(parseStoredPpobPeriodCodes({ period_codes: ["202612", "202612"] }), null);
  assert.equal(parseStoredPpobPeriodCodes({ period_codes: ["bad"] }), null);
  assert.equal(parseStoredPpobPeriodCodes({ period_codes: Array.from({ length: 37 }, (_, i) => `2026${String(i + 1).padStart(2, "0")}`) }), null);

  const sorted = parseStoredPpobPeriodCodes({ period_codes: ["202612", "202610", "202611"] });
  assert.deepEqual(sorted, ["202610", "202611", "202612"]);

  const fromAlt = parseStoredPpobPeriodCodes({ digiflazz_period_months: [202612, "202611"] });
  assert.deepEqual(fromAlt, ["202611", "202612"]);
});

test("extractPpobInquiryFromDigiflazz valid", () => {
  const normalized = normalizedInquiry(rawSuccess(["202612"]));
  const result = extractPpobInquiryFromDigiflazz(normalized, IDPEL);
  assert.equal(result.ok, true);
  if (!result.ok) return;
  const inquiry = result.inquiry;
  assert.equal(inquiry.idpel, IDPEL);
  assert.equal(inquiry.customerName, "PELANGGAN A");
  assert.deepEqual(inquiry.periods, ["202612"]);
  assert.equal(inquiry.periodLabel, "DES 2026 (1 Bulan)");
  assert.equal(inquiry.billAmount, 8000);
  assert.equal(inquiry.penalty, 500);
  assert.equal(inquiry.providerAdmin, 2500);
  assert.equal(inquiry.providerCost, 10000);
  assert.equal(inquiry.tariff, "R1");
  assert.equal(inquiry.power, "900");
  assert.equal(inquiry.standMeter, "0001 - 0002");
  assert.equal(inquiry.providerRefId, REF);
  assert.equal(inquiry.code, "00");
  assert.deepEqual(inquiry.periodCodes, ["202612"]);
});

test("extractPpobInquiryFromDigiflazz rejects invalid", () => {
  const idpelBad = normalizedInquiry(rawSuccess(["202612"]), { requestedIdpel: "99999999999" });
  assert.equal(extractPpobInquiryFromDigiflazz(idpelBad, IDPEL).ok, false);

  const badMoney = normalizedInquiry(rawSuccess(["202612"], { amount: "abc" }));
  assert.equal(extractPpobInquiryFromDigiflazz(badMoney, IDPEL).ok, false);

  const noRef = normalizedInquiry(rawSuccess(["202612"]), { refId: "DIFFERENT" });
  assert.equal(extractPpobInquiryFromDigiflazz(noRef, IDPEL).ok, false);

  const rc02 = normalizedInquiry({ data: { ...rawSuccess(["202612"]).data, rc: "02", status: "Gagal" } });
  assert.equal(extractPpobInquiryFromDigiflazz(rc02, IDPEL).ok, false);
});

test("buildDigiflazzPpobPaymentExpectation valid and invalid", () => {
  const valid = buildDigiflazzPpobPaymentExpectation({
    idpel: IDPEL,
    bill_amount: 8000,
    penalty: 500,
    provider_cost: 10000,
    inquiry: { period_codes: ["202612"], provider_ref_id: "PROV-REF-1" },
  });
  assert.equal(valid.ok, true);
  if (valid.ok) {
    assert.equal(valid.expectation.providerRefId, "PROV-REF-1");
    assert.equal(valid.expectation.idpel, IDPEL);
    assert.deepEqual(valid.expectation.periods, ["202612"]);
    assert.equal(valid.expectation.amount, 8500);
    assert.equal(valid.expectation.providerPrice, 10000);
  }

  const fallback = buildDigiflazzPpobPaymentExpectation({
    idpel: IDPEL,
    bill_amount: 8000,
    penalty: 0,
    provider_cost: "10000",
    inquiry_ref: "INQ-REF-2",
    inquiry: { digiflazz_period_months: ["202611", "202612"] },
  });
  assert.equal(fallback.ok, true);
  if (fallback.ok) {
    assert.equal(fallback.expectation.providerRefId, "INQ-REF-2");
    assert.deepEqual(fallback.expectation.periods, ["202611", "202612"]);
    assert.equal(fallback.expectation.amount, 8000);
  }

  const invalidCases = [null, {}, { idpel: "bad", bill_amount: 100, penalty: 0, provider_cost: 100, inquiry: { period_codes: ["202612"] } }];
  for (const c of invalidCases) {
    const r = buildDigiflazzPpobPaymentExpectation(c as any);
    assert.equal(r.ok, false, JSON.stringify(c));
    if (!r.ok) assert.equal(r.reason, DIGIFLAZZ_CLIENT_REASONS.PAYMENT_EXPECTED_INVALID);
  }

  const noRef = buildDigiflazzPpobPaymentExpectation({
    idpel: IDPEL,
    bill_amount: 100,
    penalty: 0,
    provider_cost: 100,
    inquiry: { period_codes: ["202612"] },
  });
  assert.equal(noRef.ok, false);
});

test("decideDigiflazzPpobPayment maps outcomes safely", () => {
  const successNorm = normalizeDigiflazzPaymentResponse({
    commands: "pay-pasca",
    raw: rawSuccess(["202612"], { inner: { sn: "SN-123" } }),
    httpStatus: 200,
    expectedIdpel: IDPEL,
    refId: REF,
    expectedPeriods: ["202612"],
    expectedAmount: 8500,
    expectedProviderPrice: 10000,
  });
  const successDecision = decideDigiflazzPpobPayment(successNorm);
  assert.equal(successDecision.finishStatus, "SUCCESS");
  assert.equal(successDecision.refundable, false);
  assert.equal(successDecision.settled, true);
  assert.equal(successDecision.serial, "SN-123");

  const failedNorm = normalizeDigiflazzPaymentResponse({
    commands: "pay-pasca",
    raw: { data: { ref_id: REF, customer_no: IDPEL, status: "Gagal", rc: "02", message: "Gagal" } },
    httpStatus: 200,
    expectedIdpel: IDPEL,
    refId: REF,
    expectedPeriods: ["202612"],
    expectedAmount: 8500,
    expectedProviderPrice: 10000,
  });
  const failedDecision = decideDigiflazzPpobPayment(failedNorm);
  assert.equal(failedDecision.finishStatus, "FAILED");
  assert.equal(failedDecision.refundable, true);

  const pendingNorm = normalizeDigiflazzPaymentResponse({
    commands: "pay-pasca",
    raw: { data: { ref_id: REF, customer_no: IDPEL, status: "Pending", rc: "03", message: "Pending" } },
    httpStatus: 200,
    expectedIdpel: IDPEL,
    refId: REF,
    expectedPeriods: ["202612"],
    expectedAmount: 8500,
    expectedProviderPrice: 10000,
  });
  const pendingDecision = decideDigiflazzPpobPayment(pendingNorm);
  assert.equal(pendingDecision.finishStatus, "UNKNOWN");
  assert.equal(pendingDecision.refundable, false);
  assert.equal(pendingDecision.outcome, "PENDING");

  const unknownNorm = normalizeDigiflazzPaymentResponse({
    commands: "pay-pasca",
    raw: rawSuccess(["202612"], { inner: { rc: "77", status: "Sukses" } }),
    httpStatus: 200,
    expectedIdpel: IDPEL,
    refId: REF,
    expectedPeriods: ["202612"],
    expectedAmount: 8500,
    expectedProviderPrice: 10000,
  });
  const unknownDecision = decideDigiflazzPpobPayment(unknownNorm);
  assert.equal(unknownDecision.finishStatus, "UNKNOWN");
  assert.equal(unknownDecision.refundable, false);
});

test("describeDigiflazzPpobFailure HTTP codes", () => {
  assert.deepEqual(describeDigiflazzPpobFailure({ timeout: true }), { code: "DIGIFLAZZ_TIMEOUT", message: "Provider Digiflazz tidak merespons. Coba lagi beberapa saat.", httpStatus: 502 });
  assert.deepEqual(describeDigiflazzPpobFailure({ networkError: "boom" }), { code: DIGIFLAZZ_CLIENT_REASONS.NETWORK_ERROR, message: "Provider Digiflazz tidak dapat dihubungi. Coba lagi beberapa saat.", httpStatus: 502 });
  assert.deepEqual(describeDigiflazzPpobFailure({ preflightError: "x" }), { code: DIGIFLAZZ_CLIENT_REASONS.NOT_CONFIGURED, message: "Konfigurasi provider Digiflazz belum lengkap.", httpStatus: 500 });
  assert.deepEqual(describeDigiflazzPpobFailure({ reason: DIGIFLAZZ_CLIENT_REASONS.NOT_CONFIGURED }), { code: DIGIFLAZZ_CLIENT_REASONS.NOT_CONFIGURED, message: "Konfigurasi provider Digiflazz belum lengkap.", httpStatus: 500 });
  assert.equal(describeDigiflazzPpobFailure({ disposition: "ACCOUNT_CONFIG", rc: "44", reason: DIGIFLAZZ_CLIENT_REASONS.AUTH_REJECTED }).httpStatus, 502);
  assert.equal(describeDigiflazzPpobFailure({ parseError: true }).httpStatus, 502);
  assert.equal(describeDigiflazzPpobFailure({ reason: DIGIFLAZZ_CLIENT_REASONS.PAYMENT_PENDING }).httpStatus, 502);
  assert.equal(describeDigiflazzPpobFailure({ httpStatus: 500 }).httpStatus, 502);
  assert.equal(describeDigiflazzPpobFailure({ httpStatus: 429 }).httpStatus, 502);
  assert.equal(describeDigiflazzPpobFailure({ rc: "60", reason: "DIGIFLAZZ_RC_60" }).httpStatus, 422);
  assert.equal(describeDigiflazzPpobFailure({ disposition: "PENDING", reason: "DIGIFLAZZ_RC_03" }).httpStatus, 422);
  assert.equal(describeDigiflazzPpobFailure({ disposition: "GENERIC_FAILURE", reason: "DIGIFLAZZ_RC_02" }).httpStatus, 422);
  assert.equal(describeDigiflazzPpobFailure({}).httpStatus, 422);
});
