import test from "node:test";
import assert from "node:assert/strict";

import {
  DEFAULT_DIGIFLAZZ_API_URL,
  DEFAULT_DIGIFLAZZ_INQUIRY_CODE,
  DEFAULT_DIGIFLAZZ_PAYMENT_CODE,
  // DIGIFLAZZ_CLIENT_REASONS imported below
  DIGIFLAZZ_STATUS_REASONS,
  buildDigiflazzInquiryPayload,
  buildDigiflazzPayPayload,
  buildDigiflazzStatusPayload,
  callDigiflazzInquiry,
  callDigiflazzPay,
  callDigiflazzStatus,
  evaluateDigiflazzStatusAge,
  normalizeDigiflazzInquiryResponse,
  normalizeDigiflazzPaymentResponse,
} from "./digiflazz-pln-client.ts";
import { DIGIFLAZZ_CLIENT_REASONS } from "./digiflazz-rc.ts";

const IDPEL = "535110562204";
const REF = "BMAX-TEST-0001";
import { createHash } from "node:crypto";
const nodeMd5 = (value: string) => createHash("md5").update(value).digest("hex");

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

function normalizePayment(raw: unknown, opts: Record<string, unknown> = {}) {
  return normalizeDigiflazzPaymentResponse({
    commands: (opts.commands as "pay-pasca" | "status-pasca" | undefined) ?? "pay-pasca",
    raw,
    httpStatus: "httpStatus" in opts ? (opts.httpStatus as number | null) : 200,
    timeout: opts.timeout === true,
    networkError: (opts.networkError as string | null | undefined) ?? null,
    parseError: opts.parseError === true,
    skipped: opts.skipped === true,
    skipReason: (opts.skipReason as string | null | undefined) ?? null,
    preflightError: (opts.preflightError as string | null | undefined) ?? null,
    expectedIdpel: (opts.expectedIdpel as string | undefined) ?? IDPEL,
    refId: (opts.refId as string | undefined) ?? REF,
    expectedPeriods: (opts.expectedPeriods as string[] | undefined) ?? ["202612"],
    expectedAmount: (opts.expectedAmount as number | undefined) ?? 8500,
    expectedProviderPrice: opts.expectedProviderPrice === undefined ? 10000 : (opts.expectedProviderPrice as number | null),
  });
}

function assertNeverRefundable(result: ReturnType<typeof normalizePayment>, label = "") {
  assert.equal(result.refundable, false, label);
  assert.notEqual(result.outcome, "FAILED", label);
  assert.equal(result.settlement, null, label);
}

test("buildDigiflazz payloads: commands + buyer_sku_code + sign", () => {
  const inquiry = buildDigiflazzInquiryPayload({
    username: "bmax",
    apiKey: "secret-key",
    idpel: ` ${IDPEL} `,
    refId: REF,
  });
  assert.equal(inquiry.commands, "inq-pasca");
  assert.equal(inquiry.buyer_sku_code, "INQ");
  assert.equal(inquiry.customer_no, IDPEL);
  assert.equal(inquiry.ref_id, REF);
  assert.equal(inquiry.sign, nodeMd5(`bmaxsecret-key${REF}`));
  assert.equal(JSON.stringify(inquiry).includes("secret-key"), false);

  const pay = buildDigiflazzPayPayload({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId: REF,
  });
  assert.equal(pay.commands, "pay-pasca");
  assert.equal(pay.buyer_sku_code, "INQ");
  assert.equal(pay.ref_id, REF);

  const status = buildDigiflazzStatusPayload({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId: REF,
  });
  assert.equal(status.commands, "status-pasca");
  assert.equal(status.buyer_sku_code, "INQ");
  assert.equal(status.ref_id, REF);

  assert.throws(() => buildDigiflazzPayPayload({ username: "bmax", apiKey: "k", idpel: IDPEL, refId: "  " }), /DIGIFLAZZ_REF_REQUIRED/);
  assert.throws(() => buildDigiflazzStatusPayload({ username: "bmax", apiKey: "k", idpel: IDPEL, refId: "" }), /DIGIFLAZZ_REF_REQUIRED/);
  assert.equal(DEFAULT_DIGIFLAZZ_INQUIRY_CODE, "INQ");
  assert.equal(DEFAULT_DIGIFLAZZ_PAYMENT_CODE, "INQ");
  assert.equal(DEFAULT_DIGIFLAZZ_API_URL, "https://api.digiflazz.com/v1/transaction");
});

test("callDigiflazz transport mengirim POST dan memetakan timeout/network", async () => {
  let fetchCalls = 0;
  const fetchImpl = (async (_url: string | URL | Request, init?: RequestInit) => {
    fetchCalls += 1;
    const body = JSON.parse(String(init?.body));
    assert.equal(body.commands, "pay-pasca");
    return new Response(JSON.stringify(rawSuccess(["202612"], { inner: { sn: "SN-PAY" } })), {
      status: 200,
      headers: { "Content-Type": "application/json" },
    });
  }) as typeof fetch;
  const call = await callDigiflazzPay({
    url: "https://example.test/tx",
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId: REF,
    fetchImpl,
  });
  assert.equal(fetchCalls, 1);
  assert.equal(call.refId, REF);
  assert.equal(call.request.commands, "pay-pasca");
  const normalized = normalizePayment(call.raw, { httpStatus: call.httpStatus });
  assert.equal(normalized.outcome, "SUCCESS");
  assert.equal(normalized.sn, "SN-PAY");

  const timeoutFetch = (async () => {
    const err = new Error("operation aborted");
    err.name = "AbortError";
    throw err;
  }) as typeof fetch;
  const timeout = await callDigiflazzInquiry({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    fetchImpl: timeoutFetch,
  });
  assert.equal(timeout.timeout, true);
  assert.equal(timeout.httpStatus, 408);

  const networkFetch = (async () => {
    throw new Error("socket hang up");
  }) as typeof fetch;
  const network = await callDigiflazzInquiry({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    fetchImpl: networkFetch,
  });
  assert.equal(network.timeout, false);
  assert.equal(network.httpStatus, null);
  assert.match(String(network.networkError), /socket hang up/);

  const skippedCall = await callDigiflazzStatus({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId: REF,
    referenceCreatedAt: new Date(Date.now() - 91 * 86_400_000).toISOString(),
    fetchImpl: (async () => new Response("{}", { status: 200 })) as typeof fetch,
  });
  assert.equal(skippedCall.skipped, true);
  assert.equal(skippedCall.skipReason, DIGIFLAZZ_STATUS_REASONS.TOO_OLD);
});

test("evaluateDigiflazzStatusAge", () => {
  const nowMs = Date.parse("2026-12-25T12:00:00Z");
  assert.equal(evaluateDigiflazzStatusAge({ referenceCreatedAt: null, nowMs }).reason, DIGIFLAZZ_STATUS_REASONS.AGE_UNKNOWN);
  assert.equal(evaluateDigiflazzStatusAge({ referenceCreatedAt: new Date(nowMs - 91 * 86_400_000).toISOString(), nowMs }).reason, DIGIFLAZZ_STATUS_REASONS.TOO_OLD);
  assert.equal(evaluateDigiflazzStatusAge({ referenceCreatedAt: new Date(nowMs - 89 * 86_400_000).toISOString(), nowMs }).allowed, true);
});

test("normalizeDigiflazzInquiryResponse valid", () => {
  const normalized = normalizedInquiry(rawSuccess(["202612"]));
  assert.equal(normalized.reason, null);
  assert.equal(normalized.rc, "00");
  assert.equal(normalized.response.status, "SUCCESS");
  const data = normalized.response.data;
  assert.equal(data.nomor_id_pelanggan, IDPEL);
  assert.equal(data.jumlah_tagihan_excl_fee, 8500);
  assert.equal(data.digiflazz_nilai_tagihan, 8000);
  assert.equal(data.jumlah_admin, 2500);
  assert.equal(data.jumlah_denda, 500);
  assert.equal(data.price, 10000);
  assert.equal(data.stand_meter, "0001 - 0002");
  assert.equal(data.nama, "PELANGGAN A");
  assert.equal(data.ref_id, REF);
});

test("normalizeDigiflazzInquiryResponse rejects invalid", () => {
  const idpelBad = normalizedInquiry(rawSuccess(["202612"]), { requestedIdpel: "99999999999" });
  assert.notEqual(idpelBad.reason, null);

  const badMoney = normalizedInquiry(rawSuccess(["202612"], { amount: "abc" }));
  assert.notEqual(badMoney.reason, null);

  const noRef = normalizedInquiry(rawSuccess(["202612"]), { refId: "DIFFERENT" });
  assert.notEqual(noRef.reason, null);

  const rc02 = normalizedInquiry({ data: { ...rawSuccess(["202612"]).data, rc: "02", status: "Gagal" } });
  assert.notEqual(rc02.reason, null);
});

test("normalizeDigiflazzPaymentResponse pay success requires detail", () => {
  const ok = normalizePayment(rawSuccess(["202612"], { inner: { sn: "SN-123" } }));
  assert.equal(ok.outcome, "SUCCESS");
  assert.equal(ok.reason, null);
  assert.equal(ok.rc, "00");
  assert.equal(ok.detailValidated, true);
  assert.equal(ok.sn, "SN-123");
  assert.equal(ok.settlement?.amount, 8500);
  assert.equal(ok.settlement?.amountSum, 8000);
  assert.equal(ok.settlement?.adminAudit, 2500);
  assert.equal(ok.settlement?.penaltyAudit, 500);
  assert.equal(ok.settlement?.standMeter, "0001 - 0002");
  assert.equal(ok.refundable, false);

  const noDesc = rawSuccess(["202612"]);
  delete ((noDesc as Record<string, unknown>).data as Record<string, unknown>).desc;
  const noDescResult = normalizePayment(noDesc);
  assert.equal(noDescResult.outcome, "UNKNOWN");
  assert.equal(noDescResult.reason, DIGIFLAZZ_CLIENT_REASONS.PAYMENT_DETAIL_REQUIRED);
  assertNeverRefundable(noDescResult);

  const wrongAmount = normalizePayment(rawSuccess(["202612"], { amount: "8000" }), { expectedAmount: 8501 });
  assert.equal(wrongAmount.outcome, "UNKNOWN");
  assert.equal(wrongAmount.reason, DIGIFLAZZ_CLIENT_REASONS.PAYMENT_AMOUNT_MISMATCH);
  assertNeverRefundable(wrongAmount);

  const priceMismatch = normalizePayment(rawSuccess(["202612"], { price: "9999" }));
  assert.equal(priceMismatch.outcome, "UNKNOWN");
  assert.equal(priceMismatch.reason, DIGIFLAZZ_CLIENT_REASONS.PAYMENT_AMOUNT_MISMATCH);
  assertNeverRefundable(priceMismatch);
});

test("status-pasca RC 00 tanpa desc boleh sukses", () => {
  const minimal = {
    data: {
      ref_id: REF,
      customer_no: IDPEL,
      customer_name: "PELANGGAN A",
      status: "Sukses",
      rc: "00",
      message: "Transaksi Sukses",
    },
  };
  const ok = normalizePayment(minimal, { commands: "status-pasca" });
  assert.equal(ok.outcome, "SUCCESS");
  assert.equal(ok.reason, null);
  assert.equal(ok.detailValidated, false);
  assert.equal(ok.settlement, null);
  assert.equal(ok.refundable, false);

  const missingIdpel = normalizePayment({
    data: { ...minimal.data, customer_no: undefined },
  }, { commands: "status-pasca" });
  assert.equal(missingIdpel.outcome, "UNKNOWN");
  assert.equal(missingIdpel.reason, DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH);
  assertNeverRefundable(missingIdpel);

  const validWithDesc = normalizePayment(rawSuccess(["202612"]), { commands: "status-pasca" });
  assert.equal(validWithDesc.outcome, "SUCCESS");
  assert.equal(validWithDesc.detailValidated, true);
  assert.equal(validWithDesc.settlement?.amount, 8500);
});

test("Digiflazz payment failures and pending", () => {
  const failed = normalizePayment({
    data: { ref_id: REF, customer_no: IDPEL, rc: "02", status: "Gagal", message: "Gagal" },
  });
  assert.equal(failed.outcome, "FAILED");
  assert.equal(failed.refundable, true);
  assert.equal(failed.reason, "DIGIFLAZZ_RC_02");

  const nonRefundableFailed = normalizePayment({
    data: { ref_id: REF, customer_no: IDPEL, rc: "01", status: "Gagal", message: "Timeout" },
  });
  assert.equal(nonRefundableFailed.outcome, "FAILED");
  assert.equal(nonRefundableFailed.refundable, false);

  const pending = normalizePayment({
    data: { ref_id: REF, customer_no: IDPEL, rc: "03", status: "Pending", message: "Pending" },
  });
  assert.equal(pending.outcome, "PENDING");
  assert.equal(pending.refundable, false);

  const unknownRcSuccess = normalizePayment(rawSuccess(["202612"], { inner: { rc: "77", status: "Sukses" } }));
  assert.equal(unknownRcSuccess.outcome, "UNKNOWN");
  assert.equal(unknownRcSuccess.reason, DIGIFLAZZ_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION);
  assertNeverRefundable(unknownRcSuccess);
});

test("Digiflazz payment transport/HTTP/expected invalid", () => {
  const cases = [
    normalizePayment(null, { timeout: true, httpStatus: 408 }),
    normalizePayment(null, { networkError: "TypeError: fetch failed", httpStatus: null }),
    normalizePayment(rawSuccess(["202612"]), { httpStatus: 429 }),
    normalizePayment(rawSuccess(["202612"]), { httpStatus: 500 }),
    normalizePayment(rawSuccess(["202612"]), { httpStatus: 401 }),
    normalizePayment(null, { parseError: true }),
    normalizePayment("not-object"),
  ];
  for (const result of cases) {
    assert.equal(result.outcome, "UNKNOWN");
    assert.equal(result.refundable, false);
  }

  const incomplete = normalizePayment(rawSuccess(["202612"]), { expectedIdpel: "" });
  assert.equal(incomplete.outcome, "UNKNOWN");
  assert.equal(incomplete.reason, DIGIFLAZZ_CLIENT_REASONS.PAYMENT_EXPECTED_INVALID);
  assertNeverRefundable(incomplete);

  const missingPriceExpected = normalizePayment(rawSuccess(["202612"]), { expectedProviderPrice: 0 });
  assert.equal(missingPriceExpected.outcome, "UNKNOWN");
  assert.equal(missingPriceExpected.reason, DIGIFLAZZ_CLIENT_REASONS.PAYMENT_EXPECTED_INVALID);
});
