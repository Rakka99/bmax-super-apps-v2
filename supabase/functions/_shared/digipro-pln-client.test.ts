import test from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";

import {
  DIGIPRO_STATUS_REASONS,
  buildDigiProInquiryPayload,
  buildDigiProInquirySign,
  buildDigiProPayPayload,
  buildDigiProStatusPayload,
  callDigiProInquiry,
  callDigiProPay,
  callDigiProProvider,
  callDigiProStatus,
  createDigiProRefId,
  evaluateDigiProStatusAge,
  normalizeDigiProInquiryResponse,
  normalizeDigiProPaymentResponse,
} from "./digipro-pln-client.ts";
import { DIGIPRO_CLIENT_REASONS, DIGIPRO_RC_REASONS } from "./digipro-rc.ts";
import { md5Hex } from "./md5.ts";
import {
  PITU_VALIDATION_STATUS,
  normalizeBillingPeriod,
  parseProviderPeriod,
  validatePituInquiry,
} from "./pitu-validation.ts";
import {
  evaluateProviderPeriod,
  parseProviderPeriodLabel,
} from "../pln-status-engine/period-guard.ts";

const IDPEL = "535110562204";
const REF = "BMAX-TEST-0001";

function nodeMd5(input: string): string {
  return createHash("md5").update(input, "utf8").digest("hex");
}

function rawSuccess(periods: string[], overrides: Record<string, unknown> = {}) {
  const amount = overrides.amount ?? "8000";
  const detail = periods.map((periode) => ({
    periode,
    nilai_tagihan: amount,
    admin: "2500",
    denda: "500",
  }));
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
      lembar_tagihan: detail.length,
      detail,
    },
    stand_meter: "00123-00456",
  };
  if (overrides.inner) Object.assign(data, overrides.inner as Record<string, unknown>);
  if (overrides.desc) Object.assign(data.desc as Record<string, unknown>, overrides.desc as Record<string, unknown>);
  if (overrides.detail) {
    (data.desc as Record<string, unknown>).detail = overrides.detail;
  }
  return overrides.wrap === false ? data : { data };
}

function normalize(raw: unknown, opts: Record<string, unknown> = {}) {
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

function assertFailClosed(result: ReturnType<typeof normalize>, reason: string) {
  assert.equal(result.reason, reason);
  assert.equal(result.response.status, "ERROR");
  assert.equal(result.response.provider_reason, reason);
  assert.equal(result.response.data.error, reason);
  assert.equal("jumlah_tagihan_excl_fee" in result.response.data, false);
  assert.equal("lunas" in result.response.data, false);
  assert.equal("is_paid" in result.response.data, false);
  assert.equal("status_bayar" in result.response.data, false);
}

test("MD5 helper dan sign DigiPro sesuai md5(username+apiKey+ref_id)", () => {
  assert.equal(md5Hex(""), "d41d8cd98f00b204e9800998ecf8427e");
  assert.equal(md5Hex("abc"), "900150983cd24fb0d6963f7d28e17f72");
  const input = { username: "bmax", apiKey: "secret-key", refId: "BMAX-REF-1" };
  const sign = buildDigiProInquirySign(input);
  assert.equal(sign, nodeMd5(`${input.username}${input.apiKey}${input.refId}`));
  assert.match(sign, /^[0-9a-f]{32}$/);
});

test("payload inq-pasca memakai ref_id unik, boolean testing, dan tanpa membocorkan apiKey", () => {
  const refId = createDigiProRefId();
  const other = createDigiProRefId();
  assert.match(refId, /^BMAX-/);
  assert.notEqual(refId, other);

  const payload = buildDigiProInquiryPayload({
    username: "bmax",
    apiKey: "secret-key",
    idpel: " 5351 1056 2204 ",
    refId,
  });
  assert.equal(payload.command, "inq-pasca");
  assert.equal(payload.username, "bmax");
  assert.equal(payload.code, "PLNP");
  assert.equal(payload.customer_no, "535110562204");
  assert.equal(payload.ref_id, refId);
  assert.equal(payload.testing, undefined);
  assert.equal("testing" in payload, false);
  assert.equal(payload.sign, nodeMd5(`bmaxsecret-key${refId}`));
  assert.equal(JSON.stringify(payload).includes("secret-key"), false);

  const custom = buildDigiProInquiryPayload({
    username: "bmax",
    apiKey: "secret-key",
    plnCode: " dspln ",
    idpel: IDPEL,
    refId,
    testing: true,
  });
  assert.equal(custom.code, "dspln");
  assert.equal(custom.testing, true);

  const notTesting = buildDigiProInquiryPayload({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId,
    testing: false,
  });
  assert.equal("testing" in notTesting, false);
});

test("callDigiProInquiry mengirim POST JSON ke endpoint dan memetakan respons", async () => {
  const calls: Array<{ url: string; init: RequestInit }> = [];
  const fetchImpl = (async (url: string | URL | Request, init?: RequestInit) => {
    calls.push({ url: String(url), init: init ?? {} });
    return new Response(JSON.stringify({ data: { rc: "00" } }), {
      status: 200,
      headers: { "Content-Type": "application/json" },
    });
  }) as typeof fetch;
  const result = await callDigiProInquiry({
    url: "https://example.test/tx",
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId: REF,
    testing: true,
    fetchImpl,
  });
  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, "https://example.test/tx");
  assert.equal(calls[0].init.method, "POST");
  const headers = calls[0].init.headers as Record<string, string>;
  assert.equal(headers["Content-Type"], "application/json");
  assert.equal(headers["Accept"], "application/json");
  const body = JSON.parse(String(calls[0].init.body));
  assert.equal(body.command, "inq-pasca");
  assert.equal(body.customer_no, IDPEL);
  assert.equal(body.testing, true);
  assert.equal(result.provider, "DIGIPRO");
  assert.equal(result.httpStatus, 200);
  assert.equal(result.parseError, false);
  assert.equal(result.timeout, false);
  assert.equal(result.networkError, null);
  assert.deepEqual(result.raw, { data: { rc: "00" } });
  assert.equal(result.request.ref_id, REF);
});

test("callDigiProInquiry memetakan timeout, network error, dan body bukan JSON", async () => {
  const timeoutFetch = (async () => {
    const err = new Error("operation aborted");
    err.name = "AbortError";
    throw err;
  }) as typeof fetch;
  const timeout = await callDigiProInquiry({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    fetchImpl: timeoutFetch,
  });
  assert.equal(timeout.timeout, true);
  assert.equal(timeout.httpStatus, 408);
  assert.equal(timeout.networkError, null);

  const networkFetch = (async () => {
    throw new Error("socket hang up");
  }) as typeof fetch;
  const network = await callDigiProInquiry({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    fetchImpl: networkFetch,
  });
  assert.equal(network.timeout, false);
  assert.equal(network.httpStatus, null);
  assert.match(String(network.networkError), /socket hang up/);

  const badJsonFetch = (async () => new Response("not-json", { status: 200 })) as typeof fetch;
  const badJson = await callDigiProInquiry({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    fetchImpl: badJsonFetch,
  });
  assert.equal(badJson.parseError, true);
  assert.equal(badJson.raw, null);
  assert.equal(badJson.httpStatus, 200);
});

test("respons rc 00 valid dinormalkan ke kontrak ganda dan nominal dari detail", () => {
  const normalized = normalize(rawSuccess(["202611"]));
  assert.equal(normalized.reason, null);
  assert.equal(normalized.rc, "00");
  assert.equal(normalized.disposition, "SUCCESS");
  assert.equal(normalized.response.status, "SUCCESS");
  assert.equal(normalized.response.rescode, "00");
  assert.equal(normalized.response.http_status, 200);
  const data = normalized.response.data;
  assert.equal(data.nomor_id_pelanggan, IDPEL);
  assert.equal(data.idpel, IDPEL);
  assert.equal(data.periode_tagihan, "NOV 2026 (1 Bulan)");
  // Harga jual/price TIDAK dipakai; pokok = nilai_tagihan + denda (kontrak PituCode).
  assert.equal(data.jumlah_tagihan_excl_fee, 8500);
  assert.equal(data.digipro_nilai_tagihan, 8000);
  assert.equal(data.jumlah_admin, 2500);
  assert.equal(data.jumlah_denda, 500);
  assert.equal(data.jumlah_tagihan_total, 11000);
  assert.equal(data.lunas, false);
  assert.equal(data.is_paid, false);
  assert.equal(data.sudah_bayar, false);
  assert.equal(data.status_bayar, undefined);
  assert.equal(data.stand_meter, "00123-00456");
  assert.equal(data.nama, "PELANGGAN A");
  assert.equal(data.reference, REF);
  assert.equal(data.ref_id, REF);
  assert.equal(data.digipro_rc, "00");
  assert.deepEqual(data.digipro_period_months, ["202611"]);
});

test("nominal multi-bulan = jumlah (nilai_tagihan + denda) detail; admin audit-only", () => {
  const normalized = normalize(rawSuccess(["202610", "202611"], { amount: "7000" }));
  assert.equal(normalized.reason, null);
  const data = normalized.response.data;
  assert.equal(data.periode_tagihan, "OKT 2026 - NOV 2026 (2 Bulan)");
  assert.equal(data.jumlah_tagihan_excl_fee, 15000);
  assert.equal(data.digipro_nilai_tagihan, 14000);
  assert.equal(data.jumlah_admin, 5000);
  assert.equal(data.jumlah_denda, 1000);
  assert.equal(data.jumlah_tagihan_total, 20000);
  assert.equal(data.digipro_lembar_tagihan, 2);
});

test("respons production PLNP (denda terpisah) paritas dengan jumlah_tagihan_excl_fee PituCode", () => {
  const productionRaw = {
    data: {
      ref_id: "canary-535110020573-prod",
      customer_no: "535110020573",
      name: "O*I*",
      code: "PLNP",
      admin: 3000,
      message: "Transaksi Sukses",
      status: "Sukses",
      rc: "00",
      balance: 100002,
      price: 41934,
      selling_price: 42934,
      desc: {
        tarif: "R1",
        daya: 450,
        lembar_tagihan: 1,
        detail: [{
          periode: "202612",
          nilai_tagihan: "36934",
          admin: "3000",
          denda: "3000",
          meter_awal: "00029349",
          meter_akhir: "00029438",
        }],
      },
    },
  };
  const normalized = normalizeDigiProInquiryResponse({
    raw: productionRaw,
    httpStatus: 200,
    timeout: false,
    networkError: null,
    parseError: false,
    requestedIdpel: "535110020573",
    refId: "canary-535110020573-prod",
    preflightError: null,
  });
  assert.equal(normalized.reason, null);
  const data = normalized.response.data;
  assert.equal(data.periode_tagihan, "DES 2026 (1 Bulan)");
  assert.equal(data.jumlah_tagihan_excl_fee, 39934); // 36934 + denda 3000
  assert.equal(data.digipro_nilai_tagihan, 36934);
  assert.equal(data.jumlah_admin, 3000);
  assert.equal(data.jumlah_denda, 3000);
  assert.equal(data.jumlah_tagihan_total, 42934);
  assert.equal(data.stand_meter, "00029349 - 00029438");
  const validation = validatePituInquiry({
    idpel: "535110020573",
    period: "202612",
    response: normalized.response,
    transport: { error: null, httpStatus: 200 },
    customerFound: true,
    customer: { id: "c-1", idpel: "535110020573", nama: "OMIH", tarif: "R1", daya: 450 },
    billing: { id: "b-1", customerId: "c-1", period: "202612", amount: 39934, standMeter: null },
  });
  assert.equal(validation.validationStatus, PITU_VALIDATION_STATUS.VALID);
  assert.equal(validation.amountMatch, "AMOUNT_MATCH");
});

test("respons production IRISAN 2/3 bulan: periode gabungan koma + padding {} tetap valid", () => {
  const makeRaw = (
    customerNo: string,
    refId: string,
    admin: number,
    price: number,
    sellingPrice: number,
    detail: Record<string, unknown>[],
    lembar: number,
  ) => ({
    data: {
      ref_id: refId,
      customer_no: customerNo,
      name: "PELANGGAN",
      code: "PLNP",
      admin,
      message: "Transaksi Sukses",
      status: "Sukses",
      rc: "00",
      balance: 100002,
      price,
      selling_price: sellingPrice,
      desc: { tarif: "R1", daya: 450, lembar_tagihan: lembar, detail },
    },
  });

  const raw2 = makeRaw(
    "535110183601",
    "canary-535110183601-prod",
    6000,
    70755,
    72755,
    [{
      periode: "202611,202612",
      nilai_tagihan: "57755",
      admin: "6000",
      denda: "9000",
      meter_awal: "00001540",
      meter_akhir: "00001687",
    }, {}],
    2,
  );
  const normalized2 = normalize(raw2, {
    requestedIdpel: "535110183601",
    refId: "canary-535110183601-prod",
  });
  assert.equal(normalized2.reason, null);
  const data2 = normalized2.response.data;
  assert.equal(data2.periode_tagihan, "NOV 2026 - DES 2026 (2 Bulan)");
  assert.equal(data2.jumlah_tagihan_excl_fee, 66755); // 57755 + denda 9000
  assert.equal(data2.digipro_nilai_tagihan, 57755);
  assert.equal(data2.jumlah_admin, 6000);
  assert.equal(data2.jumlah_denda, 9000);
  assert.equal(data2.jumlah_tagihan_total, 72755);
  assert.equal(data2.stand_meter, "00001540 - 00001687");
  assert.deepEqual(data2.digipro_period_months, ["202611", "202612"]);
  assert.equal(data2.digipro_lembar_tagihan, 2);
  const validation2 = validatePituInquiry({
    idpel: "535110183601",
    period: "202612",
    response: normalized2.response,
    transport: { error: null, httpStatus: 200 },
    customerFound: true,
    customer: { id: "c-1", idpel: "535110183601", nama: "EMA", tarif: "R1", daya: 450 },
    billing: { id: "b-1", customerId: "c-1", period: "202612", amount: 66755, standMeter: null },
  });
  assert.equal(validation2.validationStatus, PITU_VALIDATION_STATUS.VALID);
  assert.equal(validation2.amountMatch, "AMOUNT_MATCH");

  const raw3 = makeRaw(
    "535110119868",
    "canary-535110119868-prod",
    9000,
    178776,
    181776,
    [{
      periode: "202610,202611,202612",
      nilai_tagihan: "154776",
      admin: "9000",
      denda: "18000",
      meter_awal: "00029956",
      meter_akhir: "00029956",
    }, {}, {}],
    3,
  );
  const normalized3 = normalize(raw3, {
    requestedIdpel: "535110119868",
    refId: "canary-535110119868-prod",
  });
  assert.equal(normalized3.reason, null);
  const data3 = normalized3.response.data;
  assert.equal(data3.periode_tagihan, "OKT 2026 - DES 2026 (3 Bulan)");
  assert.equal(data3.jumlah_tagihan_excl_fee, 172776); // 154776 + denda 18000
  assert.equal(data3.digipro_nilai_tagihan, 154776);
  assert.equal(data3.jumlah_admin, 9000);
  assert.equal(data3.jumlah_denda, 18000);
  assert.equal(data3.jumlah_tagihan_total, 181776);
  assert.equal(data3.stand_meter, "00029956 - 00029956");
  assert.deepEqual(data3.digipro_period_months, ["202610", "202611", "202612"]);
  assert.equal(data3.digipro_lembar_tagihan, 3);
  const validation3 = validatePituInquiry({
    idpel: "535110119868",
    period: "202612",
    response: normalized3.response,
    transport: { error: null, httpStatus: 200 },
    customerFound: true,
    customer: { id: "c-2", idpel: "535110119868", nama: "AI SUMARJATI", tarif: "R1M", daya: 900 },
    billing: { id: "b-2", customerId: "c-2", period: "202612", amount: 172776, standMeter: null },
  });
  assert.equal(validation3.validationStatus, PITU_VALIDATION_STATUS.VALID);
  assert.equal(validation3.amountMatch, "AMOUNT_MATCH");
});

test("semua RC non-00 fail-closed, tanpa nominal, dan tidak pernah lunas", () => {
  const rcCases: Array<[string, string]> = [
    ["02", DIGIPRO_RC_REASONS["02"]],
    ["03", DIGIPRO_RC_REASONS["03"]],
    ["99", DIGIPRO_RC_REASONS["99"]],
    ["20", DIGIPRO_RC_REASONS["20"]],
    ["21", DIGIPRO_RC_REASONS["21"]],
    ["27", DIGIPRO_RC_REASONS["27"]],
    ["13", DIGIPRO_RC_REASONS["13"]],
    ["17", DIGIPRO_RC_REASONS["17"]],
    ["22", DIGIPRO_RC_REASONS["22"]],
  ];
  for (const [rc, reason] of rcCases) {
    const raw = rawSuccess(["202611"], {
      inner: { rc, status: rc === "20" || rc === "21" || rc === "27" ? "GAGAL" : "PENDING" },
    });
    const normalized = normalize(raw);
    assertFailClosed(normalized, reason);
    assert.equal(normalized.rc, rc, rc);
  }
  const unknown = normalize(rawSuccess(["202611"], { inner: { rc: "77", status: "PENDING" } }));
  assertFailClosed(unknown, DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING);
  assert.equal(unknown.disposition, "PENDING");
  assert.equal(unknown.rc, "77");

  // rc 02 dengan pesan "sudah dibayar" tetap tidak boleh diklaim PAID/lunas.
  const paidTrap = normalize(rawSuccess(["202611"], {
    inner: { rc: "02", status: "GAGAL", message: "Tagihan sudah dibayar" },
  }));
  assertFailClosed(paidTrap, DIGIPRO_RC_REASONS["02"]);
});

test("error transport/HTTP/preflight dipetakan ke alasan DIGIPRO_* yang eksplisit", () => {
  assertFailClosed(normalize(null, { timeout: true, httpStatus: 408 }), "REQUEST_TIMEOUT");
  assertFailClosed(normalize(rawSuccess(["202611"]), { httpStatus: 429 }), "PROVIDER_HTTP_429");
  assertFailClosed(normalize(rawSuccess(["202611"]), { httpStatus: 500 }), "PROVIDER_HTTP_500");
  assertFailClosed(normalize(rawSuccess(["202611"]), { httpStatus: 502 }), "PROVIDER_HTTP_502");
  assertFailClosed(normalize(rawSuccess(["202611"]), { httpStatus: 401 }), DIGIPRO_CLIENT_REASONS.AUTH_REJECTED);
  assertFailClosed(normalize(rawSuccess(["202611"]), { httpStatus: 403 }), DIGIPRO_CLIENT_REASONS.AUTH_REJECTED);
  assertFailClosed(normalize(rawSuccess(["202611"]), { httpStatus: 400 }), DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID);
  assertFailClosed(normalize(rawSuccess(["202611"]), { httpStatus: 404 }), "PROVIDER_HTTP_404");
  assertFailClosed(normalize(null, { networkError: "TypeError: fetch failed", httpStatus: null }), DIGIPRO_CLIENT_REASONS.NETWORK_ERROR);
  assertFailClosed(normalize(null, { parseError: true }), DIGIPRO_CLIENT_REASONS.RESPONSE_MALFORMED);
  assertFailClosed(normalize("not-object"), DIGIPRO_CLIENT_REASONS.RESPONSE_MALFORMED);
  assertFailClosed(normalize({ data: "not-object" }), DIGIPRO_CLIENT_REASONS.RESPONSE_MALFORMED);
  const preflight = normalize(null, {
    httpStatus: 0,
    preflightError: DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED,
  });
  assertFailClosed(preflight, DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED);
  assert.equal(preflight.disposition, "ACCOUNT_CONFIG");
  // 5xx menang atas body non-JSON agar retry/dead-queue konsisten.
  assert.equal(normalize(null, { parseError: true, httpStatus: 503 }).reason, "PROVIDER_HTTP_503");
});

test("payload rc 00 yang hilang/bertentangan ditolak fail-closed", () => {
  const cases: Array<[ReturnType<typeof normalize>, string, string]> = [
    [normalize(rawSuccess(["202611"], { inner: { status: "GAGAL" } })), DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { inner: { customer_no: "535110562205" } })), DIGIPRO_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { inner: { ref_id: "OTHER-REF" } })), DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { desc: { detail: [] }, detail: [] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { desc: { lembar_tagihan: 2 } })), DIGIPRO_CLIENT_REASONS.PAYLOAD_COUNT_MISMATCH, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { desc: { lembar_tagihan: "x" } })), DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { detail: [{ periode: "2026-13", nilai_tagihan: "8000" }] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202610", "202611"], { detail: [
      { periode: "202611", nilai_tagihan: "8000" },
      { periode: "202611", nilai_tagihan: "8000" },
    ] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202609", "202611"], { detail: [
      { periode: "202609", nilai_tagihan: "8000" },
      { periode: "202611", nilai_tagihan: "8000" },
    ] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { detail: [{ periode: "202611", nilai_tagihan: "abc" }] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { detail: [{ periode: "202611", nilai_tagihan: "0" }] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { detail: [{ periode: "202611", nilai_tagihan: "8000", denda: "abc" }] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { detail: [{ periode: "202611", nilai_tagihan: "8000", admin: "abc" }] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID, "PAYLOAD_BUG"],
    // Bentuk consolidated production: padding {}, periode koma, dan konsistensi jumlah.
    [normalize(rawSuccess(["202611"], { desc: { lembar_tagihan: 2 }, detail: [{ periode: "202610,202612", nilai_tagihan: "8000" }, {}] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { desc: { lembar_tagihan: 2 }, detail: [{ periode: "202611,202611", nilai_tagihan: "8000" }, {}] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { desc: { lembar_tagihan: 1 }, detail: [{ periode: "202611,", nilai_tagihan: "8000" }] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { desc: { lembar_tagihan: 2 }, detail: [{ periode: "202611,202612", nilai_tagihan: "16000" }] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_COUNT_MISMATCH, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { desc: { lembar_tagihan: 2 }, detail: [{ periode: "202611", nilai_tagihan: "8000" }, {}] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_COUNT_MISMATCH, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { desc: { lembar_tagihan: 2 }, detail: [{ periode: "202611,202612", nilai_tagihan: "16000" }, { periode: "202613" }] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID, "PAYLOAD_BUG"],
    [normalize(rawSuccess(["202611"], { detail: [{}] })), DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID, "PAYLOAD_BUG"],
    [normalize({ data: { ...(rawSuccess(["202611"]).data as Record<string, unknown>), desc: null } }), DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID, "PAYLOAD_BUG"],
  ];
  for (const [result, reason, disposition] of cases) {
    assertFailClosed(result, reason);
    assert.equal(result.disposition, disposition, reason);
  }
});

test("detail periode > 36 bulan ditolak", () => {
  const periods: string[] = [];
  let year = 2020;
  let month = 1;
  for (let i = 0; i < 37; i += 1) {
    periods.push(`${year}${String(month).padStart(2, "0")}`);
    month += 1;
    if (month > 12) { month = 1; year += 1; }
  }
  const normalized = normalize(rawSuccess(periods));
  assertFailClosed(normalized, DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID);
  assert.equal(normalized.disposition, "PAYLOAD_BUG");
});

test("label periode DigiPro kompatibel dengan parseProviderPeriod dan period-guard", () => {
  const scenarios = [
    { periods: ["202611"], target: "202611", label: "NOV 2026 (1 Bulan)" },
    { periods: ["202610", "202611"], target: "202611", label: "OKT 2026 - NOV 2026 (2 Bulan)" },
    { periods: ["202609", "202610", "202611"], target: "202611", label: "SEP 2026 - NOV 2026 (3 Bulan)" },
    { periods: ["202608", "202609", "202610"], target: "202610", label: "AGU 2026 - OKT 2026 (3 Bulan)" },
  ];
  for (const scenario of scenarios) {
    const normalized = normalize(rawSuccess(scenario.periods, { amount: "10000" }));
    assert.equal(normalized.reason, null, scenario.label);
    const label = String(normalized.response.data.periode_tagihan);
    assert.equal(label, scenario.label);

    const parsed = parseProviderPeriod(label);
    assert.equal(parsed.ok, true, label);
    assert.deepEqual(parsed.months, scenario.periods, label);
    assert.equal(parsed.declaredCount, scenario.periods.length, label);
    assert.equal(parsed.computedCount, scenario.periods.length, label);

    const guardLabel = parseProviderPeriodLabel(label);
    assert.ok(guardLabel, label);
    // period-guard hanya mengekstrak ujung rentang dari label range (bukan
    // ekspansi bulanan); jumlah bulan diambil dari penanda "(N Bulan)".
    if (scenario.periods.length === 1) {
      assert.deepEqual(guardLabel.periods, scenario.periods, label);
    } else {
      assert.deepEqual(
        guardLabel.periods,
        [scenario.periods[0], scenario.periods[scenario.periods.length - 1]],
        label,
      );
    }
    assert.equal(guardLabel.months, scenario.periods.length, label);
    assert.equal(guardLabel.period, scenario.target, label);
    assert.equal(guardLabel.isConsolidated, scenario.periods.length > 1, label);
    const gate = evaluateProviderPeriod(label, scenario.target);
    assert.equal(gate.reason, null, label);
    assert.equal(gate.period, scenario.target, label);
    assert.equal(gate.months, scenario.periods.length, label);

    const validation = validatePituInquiry({
      idpel: IDPEL,
      period: scenario.target,
      response: normalized.response,
      transport: { error: null, httpStatus: 200 },
      customerFound: true,
      customer: { id: "c-1", idpel: IDPEL, nama: "PELANGGAN A", tarif: "R1", daya: 900 },
      billing: {
        id: "b-1",
        customerId: "c-1",
        period: scenario.target,
        amount: 10500 * scenario.periods.length,
        standMeter: null,
      },
    });
    assert.equal(validation.validationStatus, PITU_VALIDATION_STATUS.VALID, label);
    assert.equal(validation.idpelMatch, true, label);
    assert.equal(validation.periodCoversTarget, true, label);
    assert.deepEqual(validation.providerMonths, scenario.periods, label);
    assert.equal(validation.declaredMonthCount, scenario.periods.length, label);
    assert.equal(validation.computedMonthCount, scenario.periods.length, label);
    assert.equal(validation.providerPeriodLabel, label);
    assert.equal(validation.amountMatch, "AMOUNT_MATCH", label);
  }
});

test("label 4 bulan dan label berakhir di periode lama tetap ditolak gate engine", () => {
  const four = normalize(rawSuccess(["202608", "202609", "202610", "202611"]));
  assert.equal(four.reason, null);
  const label = String(four.response.data.periode_tagihan);
  assert.equal(label, "AGU 2026 - NOV 2026 (4 Bulan)");
  assert.equal(evaluateProviderPeriod(label, "202611").reason, "PROVIDER_CONSOLIDATED_PERIOD");

  const oldTwo = normalize(rawSuccess(["202509", "202510"]));
  const oldLabel = String(oldTwo.response.data.periode_tagihan);
  assert.equal(oldLabel, "SEP 2025 - OKT 2025 (2 Bulan)");
  assert.equal(evaluateProviderPeriod(oldLabel, "202611").reason, "PROVIDER_CONSOLIDATED_PERIOD");
  assert.equal(normalizeBillingPeriod("202611"), "202611");
});

function normalizePayment(raw: unknown, opts: Record<string, unknown> = {}) {
  return normalizeDigiProPaymentResponse({
    command: (opts.command as "pay-pasca" | "status-pasca" | undefined) ?? "pay-pasca",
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
    expectedPeriods: (opts.expectedPeriods as string[] | undefined) ?? ["202611"],
    expectedAmount: (opts.expectedAmount as number | undefined) ?? 8500,
  });
}

function assertNeverRefundable(result: ReturnType<typeof normalizePayment>, label = "") {
  assert.equal(result.refundable, false, label);
  assert.notEqual(result.outcome, "FAILED", label);
  assert.equal(result.settlement, null, label);
}

test("buildDigiProPayPayload/StatusPayload memakai ref_id yang sama dan menolak ref kosong", () => {
  const pay = buildDigiProPayPayload({
    username: "bmax",
    apiKey: "secret-key",
    idpel: ` ${IDPEL} `,
    refId: REF,
  });
  assert.equal(pay.command, "pay-pasca");
  assert.equal(pay.code, "PLNP");
  assert.equal(pay.customer_no, IDPEL);
  assert.equal(pay.ref_id, REF);
  assert.equal(pay.sign, nodeMd5(`bmaxsecret-key${REF}`));
  assert.equal(JSON.stringify(pay).includes("secret-key"), false);

  const status = buildDigiProStatusPayload({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId: REF,
  });
  assert.equal(status.command, "status-pasca");
  assert.equal(status.ref_id, REF);
  assert.equal(status.sign, nodeMd5(`bmaxsecret-key${REF}`));

  assert.throws(
    () => buildDigiProPayPayload({ username: "bmax", apiKey: "k", idpel: IDPEL, refId: "  " }),
    /DIGIPRO_REF_REQUIRED/,
  );
  assert.throws(
    () => buildDigiProStatusPayload({ username: "bmax", apiKey: "k", idpel: IDPEL, refId: "" }),
    /DIGIPRO_REF_REQUIRED/,
  );
});

test("callDigiProPay mengirim pay-pasca dengan ref_id dan sign yang sama", async () => {
  const calls: Array<{ url: string; init: RequestInit }> = [];
  const fetchImpl = (async (url: string | URL | Request, init?: RequestInit) => {
    calls.push({ url: String(url), init: init ?? {} });
    return new Response(JSON.stringify(rawSuccess(["202611"], { inner: { sn: "SN-PAY" } })), {
      status: 200,
      headers: { "Content-Type": "application/json" },
    });
  }) as typeof fetch;
  const call = await callDigiProPay({
    url: "https://example.test/tx",
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId: REF,
    fetchImpl,
  });
  assert.equal(calls.length, 1);
  const body = JSON.parse(String(calls[0].init.body));
  assert.equal(body.command, "pay-pasca");
  assert.equal(body.ref_id, REF);
  assert.equal(body.sign, nodeMd5(`bmaxsecret-key${REF}`));
  assert.equal(call.refId, REF);
  assert.equal(call.request.command, "pay-pasca");
  const normalized = normalizePayment(call.raw, { httpStatus: call.httpStatus });
  assert.equal(normalized.outcome, "SUCCESS");
  assert.equal(normalized.sn, "SN-PAY");
});

test("callDigiProStatus menghormati guard 90 hari dan mengirim ref_id yang sama bila aman", async () => {
  const nowMs = Date.parse("2026-12-25T12:00:00Z");
  assert.equal(
    evaluateDigiProStatusAge({ referenceCreatedAt: null, nowMs }).reason,
    DIGIPRO_STATUS_REASONS.AGE_UNKNOWN,
  );
  assert.equal(
    evaluateDigiProStatusAge({
      referenceCreatedAt: new Date(nowMs - 91 * 86_400_000).toISOString(),
      nowMs,
    }).reason,
    DIGIPRO_STATUS_REASONS.TOO_OLD,
  );
  assert.equal(
    evaluateDigiProStatusAge({
      referenceCreatedAt: new Date(nowMs - 89 * 86_400_000).toISOString(),
      nowMs,
    }).allowed,
    true,
  );

  let fetchCalls = 0;
  const countingFetch = (async () => {
    fetchCalls += 1;
    return new Response("{}", { status: 200 });
  }) as typeof fetch;
  const skipped = await callDigiProStatus({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId: REF,
    referenceCreatedAt: new Date(nowMs - 91 * 86_400_000).toISOString(),
    nowMs,
    fetchImpl: countingFetch,
  });
  assert.equal(skipped.skipped, true);
  assert.equal(skipped.skipReason, DIGIPRO_STATUS_REASONS.TOO_OLD);
  assert.equal(fetchCalls, 0);
  const skippedNormalized = normalizePayment(skipped.raw, {
    command: "status-pasca",
    httpStatus: skipped.httpStatus,
    skipped: skipped.skipped,
    skipReason: skipped.skipReason,
  });
  assert.equal(skippedNormalized.outcome, "UNKNOWN");
  assert.equal(skippedNormalized.reason, DIGIPRO_STATUS_REASONS.TOO_OLD);
  assertNeverRefundable(skippedNormalized);

  const bodies: Array<Record<string, unknown>> = [];
  const fetchImpl = (async (_url: string | URL | Request, init?: RequestInit) => {
    bodies.push(JSON.parse(String(init?.body)));
    return new Response(JSON.stringify({
      data: { ref_id: REF, customer_no: IDPEL, rc: "00", status: "Sukses", message: "Transaksi Sukses" },
    }), { status: 200, headers: { "Content-Type": "application/json" } });
  }) as typeof fetch;
  const call = await callDigiProStatus({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId: REF,
    referenceCreatedAt: new Date(nowMs - 86_400_000).toISOString(),
    nowMs,
    fetchImpl,
  });
  assert.equal(call.skipped, false);
  assert.equal(bodies.length, 1);
  assert.equal(bodies[0].command, "status-pasca");
  assert.equal(bodies[0].ref_id, REF);
  assert.equal(bodies[0].sign, nodeMd5(`bmaxsecret-key${REF}`));
  const statusNormalized = normalizePayment(call.raw, {
    command: "status-pasca",
    httpStatus: call.httpStatus,
  });
  assert.equal(statusNormalized.outcome, "SUCCESS");
  assert.equal(statusNormalized.detailValidated, false);
  assert.equal(statusNormalized.settlement, null);
  assertNeverRefundable(statusNormalized);
});

test("pay-pasca sukses memerlukan detail tervalidasi + periode & nominal cocok", () => {
  const ok = normalizePayment(rawSuccess(["202611"], { inner: { sn: "SN-123" } }));
  assert.equal(ok.outcome, "SUCCESS");
  assert.equal(ok.reason, null);
  assert.equal(ok.rc, "00");
  assert.equal(ok.disposition, "SUCCESS");
  assert.equal(ok.rawStatus, "SUKSES");
  assert.equal(ok.refundable, false);
  assert.equal(ok.detailValidated, true);
  assert.equal(ok.sn, "SN-123");
  assert.equal(ok.providerCustomerNo, IDPEL);
  assert.equal(ok.settlement?.amount, 8500);
  assert.equal(ok.settlement?.amountSum, 8000);
  assert.equal(ok.settlement?.adminAudit, 2500);
  assert.equal(ok.settlement?.penaltyAudit, 500);
  assert.equal(ok.settlement?.totalAudit, 11000);
  assert.deepEqual(ok.settlement?.periods, ["202611"]);
  assert.equal(ok.settlement?.periodLabel, "NOV 2026 (1 Bulan)");
  assert.equal(ok.settlement?.standMeter, "00123-00456");
  assert.equal(ok.settlement?.tariff, "R1");
  assert.equal(ok.settlement?.power, "900");

  const twoMonths = normalizePayment(rawSuccess(["202611", "202612"], { inner: { sn: "SN-2" } }), {
    expectedPeriods: ["202611", "202612"],
    expectedAmount: 17000,
  });
  assert.equal(twoMonths.outcome, "SUCCESS");
  assert.equal(twoMonths.settlement?.amount, 17000);
  assert.deepEqual(twoMonths.settlement?.periods, ["202611", "202612"]);
  assert.equal(twoMonths.settlement?.periodLabel, "NOV 2026 - DES 2026 (2 Bulan)");
});

test("pay-pasca production consolidated 2 bulan valid terhadap ekspektasi inquiry", () => {
  const raw = {
    data: {
      ref_id: "canary-535110183601-prod",
      customer_no: "535110183601",
      name: "PELANGGAN",
      code: "PLNP",
      admin: 6000,
      message: "Transaksi Sukses",
      status: "Sukses",
      sn: "SN-IRISAN-2",
      rc: "00",
      balance: 100002,
      price: 70755,
      selling_price: 72755,
      desc: {
        tarif: "R1",
        daya: 450,
        lembar_tagihan: 2,
        detail: [{
          periode: "202611,202612",
          nilai_tagihan: "57755",
          admin: "6000",
          denda: "9000",
          meter_awal: "00001540",
          meter_akhir: "00001687",
        }, {}],
      },
    },
  };
  const normalized = normalizePayment(raw, {
    expectedIdpel: "535110183601",
    refId: "canary-535110183601-prod",
    expectedPeriods: ["202612", "202611"],
    expectedAmount: 66755,
  });
  assert.equal(normalized.outcome, "SUCCESS");
  assert.equal(normalized.settlement?.amount, 66755);
  assert.deepEqual(normalized.settlement?.periods, ["202611", "202612"]);
  assert.equal(normalized.settlement?.adminAudit, 6000);
  assert.equal(normalized.settlement?.penaltyAudit, 9000);
  assert.equal(normalized.settlement?.standMeter, "00001540 - 00001687");
  assert.equal(normalized.sn, "SN-IRISAN-2");
});

test("pay-pasca RC 00 tanpa detail valid atau mismatch TIDAK sukses dan TIDAK refundable", () => {
  const noDesc = rawSuccess(["202611"]);
  delete ((noDesc as Record<string, unknown>).data as Record<string, unknown>).desc;
  const noDescResult = normalizePayment(noDesc);
  assert.equal(noDescResult.outcome, "UNKNOWN");
  assert.equal(noDescResult.reason, DIGIPRO_CLIENT_REASONS.PAYMENT_DETAIL_REQUIRED);
  assertNeverRefundable(noDescResult);

  const nullDesc = rawSuccess(["202611"], { inner: { desc: null } });
  const nullDescResult = normalizePayment(nullDesc);
  assert.equal(nullDescResult.outcome, "UNKNOWN");
  assert.equal(nullDescResult.reason, DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID);
  assertNeverRefundable(nullDescResult);

  const badDetail = normalizePayment(rawSuccess(["202611"], {
    detail: [{ periode: "202611", nilai_tagihan: "abc" }],
  }));
  assert.equal(badDetail.outcome, "UNKNOWN");
  assert.equal(badDetail.reason, DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID);
  assertNeverRefundable(badDetail);

  const wrongAmount = normalizePayment(rawSuccess(["202611"], { amount: "8000" }), {
    expectedAmount: 8501,
  });
  assert.equal(wrongAmount.outcome, "UNKNOWN");
  assert.equal(wrongAmount.reason, DIGIPRO_CLIENT_REASONS.PAYMENT_AMOUNT_MISMATCH);
  assertNeverRefundable(wrongAmount);

  const wrongPeriod = normalizePayment(rawSuccess(["202611"]), {
    expectedPeriods: ["202612"],
  });
  assert.equal(wrongPeriod.outcome, "UNKNOWN");
  assert.equal(wrongPeriod.reason, DIGIPRO_CLIENT_REASONS.PAYMENT_PERIOD_MISMATCH);
  assertNeverRefundable(wrongPeriod);

  const morePeriods = normalizePayment(rawSuccess(["202611", "202612"]), {
    expectedPeriods: ["202611"],
    expectedAmount: 8500,
  });
  assert.equal(morePeriods.outcome, "UNKNOWN");
  assert.equal(morePeriods.reason, DIGIPRO_CLIENT_REASONS.PAYMENT_PERIOD_MISMATCH);
  assertNeverRefundable(morePeriods);
});

test("pay-pasca idpel/ref echoed mismatch adalah kontradiksi UNKNOWN tanpa refund", () => {
  const idpelMissing = rawSuccess(["202611"], { inner: { customer_no: null } });
  const r1 = normalizePayment(idpelMissing);
  assert.equal(r1.outcome, "UNKNOWN");
  assert.equal(r1.reason, DIGIPRO_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH);
  assertNeverRefundable(r1);

  const idpelWrong = normalizePayment(rawSuccess(["202611"], { inner: { customer_no: "535110562205" } }));
  assert.equal(idpelWrong.outcome, "UNKNOWN");
  assert.equal(idpelWrong.reason, DIGIPRO_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH);
  assertNeverRefundable(idpelWrong);

  const refWrong = normalizePayment(rawSuccess(["202611"], { inner: { ref_id: "OTHER-REF" } }));
  assert.equal(refWrong.outcome, "UNKNOWN");
  assert.equal(refWrong.reason, DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID);
  assertNeverRefundable(refWrong);

  // ref_id kosong / tidak diecho tetap boleh selama aturan lain terpenuhi.
  const refAbsent = normalizePayment(rawSuccess(["202611"], { inner: { ref_id: "" } }));
  assert.equal(refAbsent.outcome, "SUCCESS");
  const refMissing = normalizePayment(rawSuccess(["202611"], { inner: { ref_id: null } }));
  assert.equal(refMissing.outcome, "SUCCESS");
});

test("status-pasca: RC 00+Sukses tanpa desc boleh sukses; desc bila ada wajib valid & cocok", () => {
  const minimal = {
    data: {
      ref_id: REF,
      customer_no: IDPEL,
      name: "PELANGGAN A",
      status: "Sukses",
      rc: "00",
      message: "Transaksi Sukses",
    },
  };
  const ok = normalizePayment(minimal, { command: "status-pasca" });
  assert.equal(ok.outcome, "SUCCESS");
  assert.equal(ok.reason, null);
  assert.equal(ok.detailValidated, false);
  assert.equal(ok.settlement, null);
  assert.equal(ok.refundable, false);
  assert.equal(ok.providerCustomerNo, IDPEL);
  assert.equal(ok.refundable, false);

  // idpel wajib tetap cocok meski tanpa desc.
  const wrongIdpel = normalizePayment({
    data: { ...minimal.data, customer_no: "535110562205" },
  }, { command: "status-pasca" });
  assert.equal(wrongIdpel.outcome, "UNKNOWN");
  assert.equal(wrongIdpel.reason, DIGIPRO_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH);
  assertNeverRefundable(wrongIdpel);
  const missingIdpel = normalizePayment({
    data: { ...minimal.data, customer_no: undefined },
  }, { command: "status-pasca" });
  assert.equal(missingIdpel.outcome, "UNKNOWN");
  assert.equal(missingIdpel.reason, DIGIPRO_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH);
  assertNeverRefundable(missingIdpel);

  const validWithDesc = normalizePayment(rawSuccess(["202611"]), { command: "status-pasca" });
  assert.equal(validWithDesc.outcome, "SUCCESS");
  assert.equal(validWithDesc.detailValidated, true);
  assert.equal(validWithDesc.settlement?.amount, 8500);

  const descNull = normalizePayment({
    data: { ...minimal.data, desc: null },
  }, { command: "status-pasca" });
  assert.equal(descNull.outcome, "UNKNOWN");
  assert.equal(descNull.reason, DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID);
  assertNeverRefundable(descNull);

  const descMismatch = normalizePayment(rawSuccess(["202611"]), {
    command: "status-pasca",
    expectedAmount: 8501,
  });
  assert.equal(descMismatch.outcome, "UNKNOWN");
  assert.equal(descMismatch.reason, DIGIPRO_CLIENT_REASONS.PAYMENT_AMOUNT_MISMATCH);
  assertNeverRefundable(descMismatch);
});

test("semua RC Gagal terdokumentasi -> FAILED refundable, tanpa settlement", () => {
  const failureRcs = [
    "02", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19",
    "20", "21", "22", "23", "24", "25", "26", "27", "28", "29",
    "30", "31", "32", "310", "311", "312",
  ];
  for (const rc of failureRcs) {
    const raw = {
      data: {
        ref_id: REF,
        customer_no: IDPEL,
        rc,
        status: "Gagal",
        message: `Gagal ${rc}`,
      },
    };
    const result = normalizePayment(raw);
    assert.equal(result.outcome, "FAILED", rc);
    assert.equal(result.refundable, true, rc);
    assert.equal(result.detailValidated, false, rc);
    assert.equal(result.settlement, null, rc);
    assert.equal(result.rc, rc, rc);
    assert.match(String(result.reason), /^DIGIPRO_RC_/, rc);
  }
  // RC Gagal dengan status kosong tetap FAILED (RC sendiri penentu transaksi).
  const noStatus = normalizePayment({
    data: { ref_id: REF, customer_no: IDPEL, rc: "22", message: "Tagihan belum tersedia" },
  });
  assert.equal(noStatus.outcome, "FAILED");
  assert.equal(noStatus.refundable, true);
  assert.equal(noStatus.reason, DIGIPRO_RC_REASONS["22"]);

  // RC 22 tanpa customer_no/ref tetap gagal pasti; mismatch bila diecho = UNKNOWN.
  const bare = normalizePayment({ data: { rc: "22", status: "Gagal" } });
  assert.equal(bare.outcome, "FAILED");
  assert.equal(bare.refundable, true);
  const wrongIdpel = normalizePayment({
    data: { ref_id: REF, customer_no: "535110562205", rc: "22", status: "Gagal" },
  });
  assert.equal(wrongIdpel.outcome, "UNKNOWN");
  assert.equal(wrongIdpel.reason, DIGIPRO_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH);
  assertNeverRefundable(wrongIdpel);
  const wrongRef = normalizePayment({
    data: { ref_id: "OTHER", customer_no: IDPEL, rc: "22", status: "Gagal" },
  });
  assert.equal(wrongRef.outcome, "UNKNOWN");
  assert.equal(wrongRef.reason, DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID);
  assertNeverRefundable(wrongRef);
});

test("RC Gagal dengan status bertentangan atau tak dikenal -> UNKNOWN tanpa refund", () => {
  for (const status of ["Sukses", "Pending"]) {
    const result = normalizePayment({
      data: { ref_id: REF, customer_no: IDPEL, rc: "02", status, message: "x" },
    });
    assert.equal(result.outcome, "UNKNOWN", status);
    assert.equal(result.reason, DIGIPRO_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION, status);
    assertNeverRefundable(result, status);
  }
  const invalid = normalizePayment({
    data: { ref_id: REF, customer_no: IDPEL, rc: "02", status: "Entah", message: "x" },
  });
  assert.equal(invalid.outcome, "UNKNOWN");
  assert.equal(invalid.reason, DIGIPRO_CLIENT_REASONS.PAYMENT_STATUS_INVALID);
  assertNeverRefundable(invalid);
});

test("RC 00 dengan status bukan Sukses/kosong -> UNKNOWN tanpa refund", () => {
  for (const [status, expectedReason] of [
    ["Gagal", DIGIPRO_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION],
    ["Pending", DIGIPRO_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION],
    [null, DIGIPRO_CLIENT_REASONS.PAYMENT_STATUS_INVALID],
    ["", DIGIPRO_CLIENT_REASONS.PAYMENT_STATUS_INVALID],
    ["Aneh", DIGIPRO_CLIENT_REASONS.PAYMENT_STATUS_INVALID],
  ] as Array<[string | null, string]>) {
    const raw = rawSuccess(["202611"], { inner: { status } });
    const result = normalizePayment(raw);
    assert.equal(result.outcome, "UNKNOWN", String(status));
    assert.equal(result.reason, expectedReason, String(status));
    assertNeverRefundable(result, String(status));
  }
});

test("RC pending (03/99) dan RC tak dikenal -> PENDING tanpa refund", () => {
  for (const rc of ["03", "99"]) {
    const result = normalizePayment({
      data: { ref_id: REF, customer_no: IDPEL, rc, status: "Pending", message: "Pending" },
    });
    assert.equal(result.outcome, "PENDING", rc);
    assert.equal(result.reason, DIGIPRO_RC_REASONS[rc], rc);
    assertNeverRefundable(result, rc);
  }
  const pendingNoStatus = normalizePayment({
    data: { ref_id: REF, customer_no: IDPEL, rc: "03" },
  });
  assert.equal(pendingNoStatus.outcome, "PENDING");

  // RC tak dikenal: dokumentasi meminta diperlakukan pending (bukan refund).
  for (const status of ["Pending", "Gagal", null]) {
    const raw = rawSuccess(["202611"], { inner: { rc: "77", status } });
    const result = normalizePayment(raw);
    assert.equal(result.outcome, "PENDING", String(status));
    assert.equal(result.reason, DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING, String(status));
    assertNeverRefundable(result, String(status));
  }
  const unknownSuccessStatus = normalizePayment(rawSuccess(["202611"], {
    inner: { rc: "77", status: "Sukses" },
  }));
  assert.equal(unknownSuccessStatus.outcome, "UNKNOWN");
  assert.equal(unknownSuccessStatus.reason, DIGIPRO_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION);
  assertNeverRefundable(unknownSuccessStatus);

  // RC 03/99 dengan status Gagal = kontradiksi -> UNKNOWN non-refund.
  const contradiction = normalizePayment(rawSuccess(["202611"], {
    inner: { rc: "03", status: "Gagal" },
  }));
  assert.equal(contradiction.outcome, "UNKNOWN");
  assert.equal(contradiction.reason, DIGIPRO_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION);
  assertNeverRefundable(contradiction);

  // RC hilang: ikuti aturan RC tak dikenal -> pending, kecuali sukses/kontradiksi.
  const missingRcPending = normalizePayment({
    data: { ref_id: REF, customer_no: IDPEL, status: "Pending", message: "Pending" },
  });
  assert.equal(missingRcPending.outcome, "PENDING");
  assert.equal(missingRcPending.reason, DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING);
  assertNeverRefundable(missingRcPending);
  const missingRcFailed = normalizePayment({
    data: { ref_id: REF, customer_no: IDPEL, status: "Gagal", message: "Gagal" },
  });
  assert.equal(missingRcFailed.outcome, "PENDING");
  assertNeverRefundable(missingRcFailed);
  const missingRcSuccess = normalizePayment({
    data: { ref_id: REF, customer_no: IDPEL, status: "Sukses", message: "Sukses" },
  });
  assert.equal(missingRcSuccess.outcome, "UNKNOWN");
  assert.equal(missingRcSuccess.reason, DIGIPRO_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION);
  assertNeverRefundable(missingRcSuccess);
  const missingBoth = normalizePayment({
    data: { ref_id: REF, customer_no: IDPEL, message: "x" },
  });
  assert.equal(missingBoth.outcome, "UNKNOWN");
  assert.equal(missingBoth.reason, DIGIPRO_CLIENT_REASONS.RESPONSE_MALFORMED);
  assertNeverRefundable(missingBoth);
});

test("timeout/network/HTTP error/body rusak/skip 90 hari -> UNKNOWN tanpa refund", () => {
  const cases: Array<[ReturnType<typeof normalizePayment>, string]> = [
    [normalizePayment(null, { timeout: true, httpStatus: 408 }), "REQUEST_TIMEOUT"],
    [normalizePayment(null, { networkError: "TypeError: fetch failed", httpStatus: null }), DIGIPRO_CLIENT_REASONS.NETWORK_ERROR],
    [normalizePayment(rawSuccess(["202611"]), { httpStatus: 429 }), "PROVIDER_HTTP_429"],
    [normalizePayment(rawSuccess(["202611"]), { httpStatus: 500 }), "PROVIDER_HTTP_500"],
    [normalizePayment(rawSuccess(["202611"]), { httpStatus: 502 }), "PROVIDER_HTTP_502"],
    [normalizePayment(rawSuccess(["202611"]), { httpStatus: 401 }), DIGIPRO_CLIENT_REASONS.AUTH_REJECTED],
    [normalizePayment(rawSuccess(["202611"]), { httpStatus: 403 }), DIGIPRO_CLIENT_REASONS.AUTH_REJECTED],
    [normalizePayment(rawSuccess(["202611"]), { httpStatus: 400 }), DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID],
    [normalizePayment(rawSuccess(["202611"]), { httpStatus: 404 }), "PROVIDER_HTTP_404"],
    [normalizePayment(null, { parseError: true }), DIGIPRO_CLIENT_REASONS.RESPONSE_MALFORMED],
    [normalizePayment("not-object"), DIGIPRO_CLIENT_REASONS.RESPONSE_MALFORMED],
    [normalizePayment({ data: "not-object" }), DIGIPRO_CLIENT_REASONS.RESPONSE_MALFORMED],
    [normalizePayment(null, {
      skipped: true,
      skipReason: DIGIPRO_STATUS_REASONS.TOO_OLD,
      httpStatus: null,
    }), DIGIPRO_STATUS_REASONS.TOO_OLD],
    [normalizePayment(null, {
      preflightError: DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED,
      httpStatus: 0,
    }), DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED],
  ];
  for (const [result, reason] of cases) {
    assert.equal(result.outcome, "UNKNOWN", reason);
    assert.equal(result.reason, reason, reason);
    assertNeverRefundable(result, reason);
  }
});

test("ekspektasi pembayaran tidak lengkap -> UNKNOWN fail-closed tanpa refund", () => {
  const raw = rawSuccess(["202611"]);
  const cases = [
    { expectedIdpel: "" },
    { expectedPeriods: [] },
    { expectedPeriods: ["2026-13"] },
    { expectedAmount: 0 },
    { expectedAmount: Number.NaN },
    { refId: "  " },
  ];
  for (const override of cases) {
    const result = normalizePayment(raw, override);
    assert.equal(result.outcome, "UNKNOWN", JSON.stringify(override));
    assert.equal(result.reason, DIGIPRO_CLIENT_REASONS.PAYMENT_EXPECTED_INVALID);
    assertNeverRefundable(result);
  }
});

test("callDigiProProvider menyatukan client+normalizer untuk worker manual", async () => {
  const fetchImpl = (async () => new Response(JSON.stringify(rawSuccess(["202611"])), {
    status: 200,
    headers: { "Content-Type": "application/json" },
  })) as typeof fetch;
  const ok = await callDigiProProvider({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId: REF,
    fetchImpl,
  });
  assert.equal(ok.provider, "DIGIPRO");
  assert.equal(ok.transport.error, null);
  assert.equal(ok.transport.httpStatus, 200);
  assert.equal(ok.reason, null);
  assert.equal(ok.rc, "00");
  assert.equal(ok.response.status, "SUCCESS");
  assert.equal(ok.refId, REF);

  const failFetch = (async () => new Response(JSON.stringify(rawSuccess(["202611"], { inner: { rc: "22", status: "PENDING" } })), {
    status: 200,
    headers: { "Content-Type": "application/json" },
  })) as typeof fetch;
  const businessFail = await callDigiProProvider({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId: REF,
    fetchImpl: failFetch,
  });
  assert.equal(businessFail.transport.error, null);
  assert.equal(businessFail.reason, DIGIPRO_RC_REASONS["22"]);
  assert.equal(businessFail.response.status, "ERROR");

  const httpFailFetch = (async () => new Response("gateway error", { status: 502 })) as typeof fetch;
  const httpFail = await callDigiProProvider({
    username: "bmax",
    apiKey: "secret-key",
    idpel: IDPEL,
    refId: REF,
    fetchImpl: httpFailFetch,
  });
  assert.equal(httpFail.transport.error, "PROVIDER_ERROR");
  assert.equal(httpFail.transport.httpStatus, 502);
  assert.equal(httpFail.reason, "PROVIDER_HTTP_502");
});
