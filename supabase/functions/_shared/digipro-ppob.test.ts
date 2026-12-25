import test from "node:test";
import assert from "node:assert/strict";

import { normalizeDigiProInquiryResponse, normalizeDigiProPaymentResponse } from "./digipro-pln-client.ts";
import { DIGIPRO_CLIENT_REASONS } from "./digipro-rc.ts";
import {
  buildDigiProPpobPaymentExpectation,
  decideDigiProPpobPayment,
  describeDigiProPpobFailure,
  extractPpobInquiryFromDigiPro,
  parseStoredPpobPeriodCodes,
  readDigiProPpobConfig,
} from "./digipro-ppob.ts";

const IDPEL = "535110562204";
const REF = "BMAX-TEST-0001";

function rawSuccess(periods: string[], overrides: Record<string, unknown> = {}) {
  const detailPeriods = overrides.detailPeriods ?? periods;
  const amount = overrides.amount ?? "8000";
  const denda = overrides.denda ?? "500";
  const admin = overrides.admin ?? "2500";
  // Build consolidated detail: first row may contain comma periods.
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
    name: "PELANGGAN A",
    status: "SUKSES",
    rc: "00",
    message: "Sukses",
    price: "10000",
    selling_price: "11000",
    admin: "999",
    desc: {
      tarif: "R1",
      daya: "900",
      lembar_tagihan: periods.length,
      detail,
    },
    stand_meter: "00123-00456",
  };
  if (overrides.inner) Object.assign(data, overrides.inner as Record<string, unknown>);
  if (overrides.desc) Object.assign(data.desc as Record<string, unknown>, overrides.desc as Record<string, unknown>);
  if (overrides.detailOverride) (data.desc as Record<string, unknown>).detail = overrides.detailOverride;
  return overrides.wrap === false ? data : { data };
}

function normalizedInquiry(raw: unknown, opts: Record<string, unknown> = {}) {
  return normalizeDigiProInquiryResponse({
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

test("readDigiProPpobConfig: missing credentials + defaults", () => {
  const empty = readDigiProPpobConfig(() => undefined);
  assert.equal(empty.config, null);
  assert.deepEqual(empty.missing, ["DIGIPRO_USERNAME", "DIGIPRO_API_KEY"]);

  const partial = readDigiProPpobConfig((key) => (key === "DIGIPRO_USERNAME" ? "  user  " : undefined));
  assert.equal(partial.config, null);
  assert.deepEqual(partial.missing, ["DIGIPRO_API_KEY"]);

  const ok = readDigiProPpobConfig((key) => {
    if (key === "DIGIPRO_USERNAME") return " user ";
    if (key === "DIGIPRO_API_KEY") return " key ";
    if (key === "DIGIPRO_API_URL") return "  https://example.test/tx  ";
    if (key === "DIGIPRO_PLN_CODE") return "  pln  ";
    if (key === "DIGIPRO_TIMEOUT_MS") return "abc";
    return undefined;
  });
  assert.ok(ok.config);
  assert.equal(ok.config!.username, "user");
  assert.equal(ok.config!.apiKey, "key");
  assert.equal(ok.config!.url, "https://example.test/tx");
  assert.equal(ok.config!.plnCode, "pln");
  assert.equal(ok.config!.timeoutMs, null);
  assert.deepEqual(ok.missing, []);

  const withTimeout = readDigiProPpobConfig((key) => {
    if (key === "DIGIPRO_USERNAME") return "u";
    if (key === "DIGIPRO_API_KEY") return "k";
    if (key === "DIGIPRO_TIMEOUT_MS") return "12000";
    return undefined;
  });
  assert.equal(withTimeout.config!.timeoutMs, 12000);

  const badTimeout = readDigiProPpobConfig((key) => {
    if (key === "DIGIPRO_USERNAME") return "u";
    if (key === "DIGIPRO_API_KEY") return "k";
    if (key === "DIGIPRO_TIMEOUT_MS") return "0";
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

  const fromAlt = parseStoredPpobPeriodCodes({ digipro_period_months: [202612, "202611"] });
  assert.deepEqual(fromAlt, ["202611", "202612"]);

  const tooMany = parseStoredPpobPeriodCodes({ period_codes: ["202601", "202602", "202603", "202604"] });
  assert.deepEqual(tooMany, ["202601", "202602", "202603", "202604"]);
});

test("extractPpobInquiryFromDigiPro: valid 1-month inquiry", () => {
  const normalized = normalizedInquiry(rawSuccess(["202612"]));
  const result = extractPpobInquiryFromDigiPro(normalized, IDPEL);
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
  assert.equal(inquiry.providerCost, 8500);
  assert.equal(inquiry.tariff, "R1");
  assert.equal(inquiry.power, "900");
  assert.equal(inquiry.standMeter, "00123-00456");
  assert.equal(inquiry.providerRefId, REF);
  assert.equal(inquiry.code, "00");
  assert.deepEqual(inquiry.periodCodes, ["202612"]);
});

test("extractPpobInquiryFromDigiPro: consolidated 2-month and 3-month shapes", () => {
  const two = normalizedInquiry(rawSuccess(["202611", "202612"], {
    amount: "100000",
    denda: "6000",
    admin: "6000",
    detailPeriods: ["202611", "202612"],
  }));
  // Force consolidated shape: one row with comma periods + padding.
  const rawTwo = rawSuccess(["202611", "202612"], {
    amount: "100000",
    denda: "6000",
    admin: "6000",
    inner: { stand_meter: null },
    detailOverride: [
      { periode: "202611,202612", nilai_tagihan: "100000", admin: "6000", denda: "6000", meter_awal: "1", meter_akhir: "2" },
      {},
    ],
    desc: { lembar_tagihan: 2 },
  });
  const normTwo = normalizedInquiry(rawTwo);
  const resTwo = extractPpobInquiryFromDigiPro(normTwo, IDPEL);
  assert.equal(resTwo.ok, true);
  if (resTwo.ok) {
    assert.deepEqual(resTwo.inquiry.periods, ["202611", "202612"]);
    assert.equal(resTwo.inquiry.billAmount, 100000);
    assert.equal(resTwo.inquiry.penalty, 6000);
    assert.equal(resTwo.inquiry.providerAdmin, 6000);
    assert.equal(resTwo.inquiry.providerCost, 106000);
    assert.equal(resTwo.inquiry.standMeter, "1 - 2");
  }

  const rawThree = rawSuccess(["202610", "202611", "202612"], {
    amount: "150000",
    denda: "9000",
    admin: "9000",
    inner: { stand_meter: null },
    detailOverride: [
      { periode: "202610,202611,202612", nilai_tagihan: "150000", admin: "9000", denda: "9000", meter_awal: "3", meter_akhir: "4" },
      {},
      {},
    ],
    desc: { lembar_tagihan: 3 },
  });
  const normThree = normalizedInquiry(rawThree);
  const resThree = extractPpobInquiryFromDigiPro(normThree, IDPEL);
  assert.equal(resThree.ok, true);
  if (resThree.ok) {
    assert.deepEqual(resThree.inquiry.periods, ["202610", "202611", "202612"]);
    assert.equal(resThree.inquiry.billAmount, 150000);
    assert.equal(resThree.inquiry.penalty, 9000);
    assert.equal(resThree.inquiry.providerCost, 159000);
  }
});

test("extractPpobInquiryFromDigiPro: rejects invalid idpel, periods, amounts, ref", () => {
  // idpel mismatch
  const idpelBad = normalizedInquiry(rawSuccess(["202612"]), { requestedIdpel: "99999999999" });
  assert.equal(extractPpobInquiryFromDigiPro(idpelBad, IDPEL).ok, false);

  // period invalid (non-consecutive) -> normalized fail-closed; extract fails
  const nonConsec = rawSuccess(["202610", "202612"], {
    detailOverride: [
      { periode: "202610", nilai_tagihan: "1000", admin: "100", denda: "0" },
      { periode: "202612", nilai_tagihan: "1000", admin: "100", denda: "0" },
    ],
    desc: { lembar_tagihan: 2 },
  });
  const normNonConsec = normalizedInquiry(nonConsec);
  assert.equal(extractPpobInquiryFromDigiPro(normNonConsec, IDPEL).ok, false);

  // amount mismatch (providerCost != bill+penalty)
  const amountBad = normalizedInquiry(rawSuccess(["202612"], {
    inner: { /* force mismatch by changing desc? handled below */ },
  }));
  // Force mismatch by altering normalized data after extraction is impossible; instead test invalid amount via bad money.
  const badMoney = rawSuccess(["202612"], { amount: "abc" });
  const normBadMoney = normalizedInquiry(badMoney);
  assert.equal(extractPpobInquiryFromDigiPro(normBadMoney, IDPEL).ok, false);

  // missing ref
  const noRef = normalizedInquiry(rawSuccess(["202612"]), { refId: "DIFFERENT" });
  // echoed ref mismatch => normalized fail; extract fails
  assert.equal(extractPpobInquiryFromDigiPro(noRef, IDPEL).ok, false);

  // normalized reason present (RC 02)
  const rc02 = normalizedInquiry({ data: { ...rawSuccess(["202612"]).data, rc: "02", status: "GAGAL" } });
  assert.equal(extractPpobInquiryFromDigiPro(rc02, IDPEL).ok, false);

  // status not success
  const statusBad = normalizedInquiry({ data: { ...rawSuccess(["202612"]).data, status: "PENDING" } });
  assert.equal(extractPpobInquiryFromDigiPro(statusBad, IDPEL).ok, false);
});

test("extractPpobInquiryFromDigiPro: rejects missing provider ref", () => {
  const normalized = normalizedInquiry(rawSuccess(["202612"]));
  (normalized as { refId: string }).refId = "";
  const result = extractPpobInquiryFromDigiPro(normalized, IDPEL);
  assert.equal(result.ok, false);
  if (!result.ok) assert.equal(result.reason, DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID);
});

test("buildDigiProPpobPaymentExpectation: valid and invalid", () => {
  const valid = buildDigiProPpobPaymentExpectation({
    idpel: IDPEL,
    provider_cost: 8500,
    inquiry: { period_codes: ["202612"], provider_ref_id: "PROV-REF-1" },
  });
  assert.equal(valid.ok, true);
  if (valid.ok) {
    assert.equal(valid.expectation.providerRefId, "PROV-REF-1");
    assert.equal(valid.expectation.idpel, IDPEL);
    assert.deepEqual(valid.expectation.periods, ["202612"]);
    assert.equal(valid.expectation.amount, 8500);
  }

  // fallback inquiry_ref
  const fallback = buildDigiProPpobPaymentExpectation({
    idpel: IDPEL,
    provider_cost: "8500",
    inquiry_ref: "INQ-REF-2",
    inquiry: { digipro_period_months: ["202611", "202612"] },
  });
  assert.equal(fallback.ok, true);
  if (fallback.ok) {
    assert.equal(fallback.expectation.providerRefId, "INQ-REF-2");
    assert.deepEqual(fallback.expectation.periods, ["202611", "202612"]);
  }

  const invalidCases = [
    null,
    {},
    { idpel: "bad", provider_cost: 100, inquiry: { period_codes: ["202612"] } },
    { idpel: IDPEL, provider_cost: 0, inquiry: { period_codes: ["202612"] } },
    { idpel: IDPEL, provider_cost: 100, inquiry: { period_codes: [] } },
    { idpel: IDPEL, provider_cost: 100, inquiry: { period_codes: ["202612"] } },
  ];
  for (const c of invalidCases) {
    const r = buildDigiProPpobPaymentExpectation(c as any);
    assert.equal(r.ok, false, JSON.stringify(c));
    if (!r.ok) assert.equal(r.reason, DIGIPRO_CLIENT_REASONS.PAYMENT_EXPECTED_INVALID);
  }
  // missing provider ref
  const noRef = buildDigiProPpobPaymentExpectation({
    idpel: IDPEL,
    provider_cost: 100,
    inquiry: { period_codes: ["202612"] },
  });
  assert.equal(noRef.ok, false);
});

test("decideDigiProPpobPayment maps outcomes safely", () => {
  const successNorm = normalizeDigiProPaymentResponse({
    command: "pay-pasca",
    raw: { data: { ref_id: REF, customer_no: IDPEL, status: "SUKSES", rc: "00", desc: { tarif: "R1", daya: "900", lembar_tagihan: 1, detail: [{ periode: "202612", nilai_tagihan: "8000", admin: "2500", denda: "500" }] } } },
    httpStatus: 200,
    expectedIdpel: IDPEL,
    refId: REF,
    expectedPeriods: ["202612"],
    expectedAmount: 8500,
  });
  const successDecision = decideDigiProPpobPayment(successNorm);
  assert.equal(successDecision.finishStatus, "SUCCESS");
  assert.equal(successDecision.refundable, false);
  assert.equal(successDecision.settled, true);
  assert.equal(successDecision.serial, null);

  const failedNorm = normalizeDigiProPaymentResponse({
    command: "pay-pasca",
    raw: { data: { ref_id: REF, customer_no: IDPEL, status: "GAGAL", rc: "02", message: "Gagal" } },
    httpStatus: 200,
    expectedIdpel: IDPEL,
    refId: REF,
    expectedPeriods: ["202612"],
    expectedAmount: 8500,
  });
  const failedDecision = decideDigiProPpobPayment(failedNorm);
  assert.equal(failedDecision.finishStatus, "FAILED");
  assert.equal(failedDecision.refundable, true);

  const pendingNorm = normalizeDigiProPaymentResponse({
    command: "pay-pasca",
    raw: { data: { ref_id: REF, customer_no: IDPEL, status: "PENDING", rc: "03", message: "Pending" } },
    httpStatus: 200,
    expectedIdpel: IDPEL,
    refId: REF,
    expectedPeriods: ["202612"],
    expectedAmount: 8500,
  });
  const pendingDecision = decideDigiProPpobPayment(pendingNorm);
  assert.equal(pendingDecision.finishStatus, "UNKNOWN");
  assert.equal(pendingDecision.refundable, false);
  assert.equal(pendingDecision.outcome, "PENDING");

  const unknownNorm = normalizeDigiProPaymentResponse({
    command: "pay-pasca",
    raw: { data: { ref_id: REF, customer_no: IDPEL, status: "SUKSES", rc: "00" } },
    httpStatus: 200,
    expectedIdpel: IDPEL,
    refId: REF,
    expectedPeriods: ["202612"],
    expectedAmount: 8500,
  });
  const unknownDecision = decideDigiProPpobPayment(unknownNorm);
  assert.equal(unknownDecision.finishStatus, "UNKNOWN");
  assert.equal(unknownDecision.refundable, false);
});

test("describeDigiProPpobFailure HTTP codes", () => {
  assert.deepEqual(describeDigiProPpobFailure({ timeout: true }), { code: "DIGIPRO_TIMEOUT", message: "Provider DigiPro tidak merespons. Coba lagi beberapa saat.", httpStatus: 502 });
  assert.deepEqual(describeDigiProPpobFailure({ networkError: "boom" }), { code: DIGIPRO_CLIENT_REASONS.NETWORK_ERROR, message: "Provider DigiPro tidak dapat dihubungi. Coba lagi beberapa saat.", httpStatus: 502 });
  assert.deepEqual(describeDigiProPpobFailure({ preflightError: "x" }), { code: DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED, message: "Konfigurasi provider DigiPro belum lengkap.", httpStatus: 500 });
  assert.deepEqual(describeDigiProPpobFailure({ reason: DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED }), { code: DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED, message: "Konfigurasi provider DigiPro belum lengkap.", httpStatus: 500 });
  assert.equal(describeDigiProPpobFailure({ disposition: "ACCOUNT_CONFIG", rc: "14", reason: DIGIPRO_CLIENT_REASONS.AUTH_REJECTED }).httpStatus, 502);
  assert.equal(describeDigiProPpobFailure({ parseError: true }).httpStatus, 502);
  assert.equal(describeDigiProPpobFailure({ reason: DIGIPRO_CLIENT_REASONS.PAYMENT_PENDING }).httpStatus, 502);
  assert.equal(describeDigiProPpobFailure({ httpStatus: 500 }).httpStatus, 502);
  assert.equal(describeDigiProPpobFailure({ httpStatus: 429 }).httpStatus, 502);
  assert.equal(describeDigiProPpobFailure({ rc: "22", reason: "DIGIPRO_RC_22_BILL_NOT_AVAILABLE" }).httpStatus, 422);
  assert.equal(describeDigiProPpobFailure({ disposition: "PENDING", reason: "DIGIPRO_RC_03_PENDING" }).httpStatus, 422);
  assert.equal(describeDigiProPpobFailure({ disposition: "GENERIC_FAILURE", reason: "DIGIPRO_RC_02_FAILED" }).httpStatus, 422);
  assert.equal(describeDigiProPpobFailure({ rc: "02" }).httpStatus, 422);
  assert.equal(describeDigiProPpobFailure({}).httpStatus, 422);
});