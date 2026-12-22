/**
 * Uji aturan validasi IDPEL + periode PituCode (§1–§26) — dijalankan dengan `node --test`.
 *
 * Setiap blok menyebut pasal/AC yang diuji supaya laporan bisa diaudit baris per baris.
 */
import test from "node:test";
import assert from "node:assert/strict";

import {
  buildAuditRow,
  decideBillingUpdate,
  isValidatedInquiry,
  isValidatedPaid,
  isUsableAsFallback,
  normalizeBillingPeriod,
  normalizeIdpel,
  parseProviderPeriod,
  periodsBetween,
  expectedMonthsFor,
  resolveAmount,
  resolveProfileFallback,
  resolveStandMeter,
  suggestedCategory,
  validatePituInquiry,
  PITU_VALIDATION_STATUS,
  type AuditRowForFallback,
  type PituProviderResponse,
  type PituValidationInput,
} from "./pitu-validation.ts";

// -------------------------------------------------------------------------------------
// Helper skenario
// -------------------------------------------------------------------------------------

const IDPEL = "535110562204";
const PERIOD = "202610";

function provider(overrides: {
  idpel?: string;
  period?: string;
  amount?: number | string | null;
  paid?: boolean | null;
  stand?: string | null;
  status?: string;
  rescode?: string;
  dropAmount?: boolean;
} = {}): PituProviderResponse {
  const data: Record<string, unknown> = {
    nomor_id_pelanggan: overrides.idpel ?? IDPEL,
    periode_tagihan: overrides.period ?? "OKT 2026 (1 Bulan)",
  };
  if (!overrides.dropAmount) data.jumlah_tagihan_excl_fee = overrides.amount ?? 17848;
  if (overrides.paid !== undefined) data.lunas = overrides.paid;
  if (overrides.stand !== undefined && overrides.stand !== null) data.stand_meter = overrides.stand;
  return { status: overrides.status ?? "SUCCESS", rescode: overrides.rescode ?? "00", data };
}

function inquiry(overrides: Partial<PituValidationInput> = {}): PituValidationInput {
  return {
    idpel: IDPEL,
    period: PERIOD,
    response: provider(),
    billing: { id: "b-1", customerId: "c-1", period: PERIOD, amount: 17848, standMeter: null },
    customer: { id: "c-1", idpel: IDPEL, nama: "PELANGGAN A", tarif: "R1", daya: 900 },
    ...overrides,
  };
}

// -------------------------------------------------------------------------------------
// §2–§5, AC-IDPEL-01/02 — normalisasi & exact match
// -------------------------------------------------------------------------------------

test("§2 normalisasi IDPEL hanya trim + buang whitespace; digit tidak diubah", () => {
  assert.equal(normalizeIdpel("  535110562204 "), "535110562204");
  assert.equal(normalizeIdpel("5351 1056 2204"), "535110562204");
  assert.equal(normalizeIdpel("5351105622 04\t"), "535110562204");
  assert.equal(normalizeIdpel(null), "");
  assert.equal(normalizeIdpel(535110562204), "535110562204");
  // Karakter non-digit TIDAK dibersihkan (fail-closed, bukan "diperbaiki" jadi IDPEL lain).
  assert.notEqual(normalizeIdpel("535110562204X"), "535110562204");
});

test("§3 IDPEL wajib exact: 535110562204 ≠ 53511056220 / ...41 / ...205", () => {
  assert.notEqual(normalizeIdpel("53511056220"), normalizeIdpel(IDPEL));
  assert.notEqual(normalizeIdpel("5351105622041"), normalizeIdpel(IDPEL));
  assert.notEqual(normalizeIdpel("535110562205"), normalizeIdpel(IDPEL));
});

test("AC-IDPEL-01/02: IDPEL berbeda -> INVALID_IDPEL walau nama/tarif/daya/nominal sama", () => {
  const result = validatePituInquiry(inquiry({ response: provider({ idpel: "535110562205" }) }));
  assert.equal(result.validationStatus, PITU_VALIDATION_STATUS.INVALID_IDPEL);
  assert.equal(result.usableAsFallback, false);
  assert.equal(result.allowFinancialUpdate, false);
  assert.equal(result.allowStandMeterUpdate, false);
  assert.deepEqual(decideBillingUpdate(result).update, {});
});

test("§22/§23 cross-period & cross-customer ditolak; status gabungan INVALID_IDPEL_PERIOD", () => {
  const other = validatePituInquiry(inquiry({
    response: provider({ idpel: "535110562299", period: "JUL 2026 - SEP 2026 (3 Bulan)" }),
  }));
  assert.equal(other.validationStatus, PITU_VALIDATION_STATUS.INVALID_IDPEL_PERIOD);
  assert.equal(other.idpelMatch, false);
  assert.equal(other.periodCoversTarget, false);
});

test("§4/§24: IDPEL tidak terdaftar di customers -> INVALID_IDPEL, audit saja", () => {
  const result = validatePituInquiry(inquiry({ customerFound: false, customer: null, billing: null }));
  assert.equal(result.validationStatus, PITU_VALIDATION_STATUS.INVALID_IDPEL);
  assert.equal(result.usableAsFallback, false);
  assert.deepEqual(decideBillingUpdate(result).update, {});

  // Tanpa penanda (belum diperiksa) tidak dianggap gagal — audit tetap bisa VALID.
  const unchecked = validatePituInquiry(inquiry({ customer: null, billing: null }));
  assert.equal(unchecked.validationStatus, PITU_VALIDATION_STATUS.VALID);
});

test("§6 mapping internal tidak konsisten -> INVALID_CUSTOMER_MAPPING", () => {
  const result = validatePituInquiry(inquiry({
    billing: { id: "b-1", customerId: "c-1", period: PERIOD, amount: 17848 },
    customer: { id: "c-9", idpel: IDPEL },
  }));
  assert.equal(result.validationStatus, PITU_VALIDATION_STATUS.INVALID_CUSTOMER_MAPPING);
  assert.deepEqual(decideBillingUpdate(result).update, {});
});

// -------------------------------------------------------------------------------------
// §7–§12, AC-PERIOD-01..05 — periode
// -------------------------------------------------------------------------------------

test("§8 normalisasi periode target YYYYMM (hanya bentuk sah)", () => {
  assert.equal(normalizeBillingPeriod("202610"), "202610");
  assert.equal(normalizeBillingPeriod(202610), "202610");
  assert.equal(normalizeBillingPeriod(" 202610 "), "202610");
  assert.equal(normalizeBillingPeriod("202613"), null);
  assert.equal(normalizeBillingPeriod("2026-10"), null);
  assert.equal(normalizeBillingPeriod(""), null);
});

test("§8/§12 parse periode provider: 1, 2, 3 bulan + hitung ulang rentang", () => {
  const one = parseProviderPeriod("OKT 2026 (1 Bulan)");
  assert.deepEqual(one.months, ["202610"]);
  assert.equal(one.declaredCount, 1);
  assert.equal(one.computedCount, 1);

  const two = parseProviderPeriod("SEP 2026 - OKT 2026 (2 Bulan)");
  assert.deepEqual(two.months, ["202609", "202610"]);
  assert.equal(two.declaredCount, 2);

  const three = parseProviderPeriod("AGU 2026 - OKT 2026 (3 Bulan)");
  assert.deepEqual(three.months, ["202608", "202609", "202610"]);
  assert.equal(three.computedCount, 3);

  assert.deepEqual(parseProviderPeriod("202610").months, ["202610"]);
  assert.deepEqual(parseProviderPeriod("DES 2026 - JAN 2027 (2 Bulan)").months, ["202612", "202701"]);
  assert.equal(parseProviderPeriod("OCT 2026").ok, false, "bulan di luar mapping §8 ditolak");
  assert.equal(parseProviderPeriod("").ok, false);
  assert.equal(parseProviderPeriod(null).ok, false);
});

test("§11 window wajib sesuai jumlah bulan (AC-PERIOD-02/03)", () => {
  assert.deepEqual(expectedMonthsFor(PERIOD, 1), ["202610"]);
  assert.deepEqual(expectedMonthsFor(PERIOD, 2), ["202609", "202610"]);
  assert.deepEqual(expectedMonthsFor(PERIOD, 3), ["202608", "202609", "202610"]);
  assert.deepEqual(periodsBetween("202608", "202610"), ["202608", "202609", "202610"]);
  assert.equal(periodsBetween("202610", "202609"), null);
});

test("AC-PERIOD-01/02/03: 1, 2, dan 3 bulan yang benar -> VALID", () => {
  const one = validatePituInquiry(inquiry());
  assert.equal(one.validationStatus, PITU_VALIDATION_STATUS.VALID);
  assert.equal(one.usableAsFallback, true);

  const two = validatePituInquiry(inquiry({
    response: provider({ period: "SEP 2026 - OKT 2026 (2 Bulan)" }),
  }));
  assert.equal(two.validationStatus, PITU_VALIDATION_STATUS.VALID);
  assert.deepEqual(two.providerMonths, ["202609", "202610"]);

  const three = validatePituInquiry(inquiry({
    response: provider({ period: "AGU 2026 - OKT 2026 (3 Bulan)" }),
  }));
  assert.equal(three.validationStatus, PITU_VALIDATION_STATUS.VALID);
  assert.deepEqual(three.providerMonths, ["202608", "202609", "202610"]);
});

test("AC-PERIOD-04: periode JUL–SEP 2026 untuk invoice 202610 -> INVALID_PERIOD (§10)", () => {
  const result = validatePituInquiry(inquiry({
    response: provider({ period: "JUL 2026 - SEP 2026 (3 Bulan)" }),
  }));
  assert.equal(result.validationStatus, PITU_VALIDATION_STATUS.INVALID_PERIOD);
  assert.equal(result.usableAsFallback, false);
  assert.deepEqual(decideBillingUpdate(result).update, {});
});

test("§11: 2 bulan yang menggeser window (OKT–NOV) tetap INVALID_PERIOD", () => {
  const result = validatePituInquiry(inquiry({
    response: provider({ period: "OKT 2026 - NOV 2026 (2 Bulan)" }),
  }));
  assert.equal(result.validationStatus, PITU_VALIDATION_STATUS.INVALID_PERIOD);
  assert.equal(result.periodCoversTarget, true);
  assert.match(result.reasons.join(" | "), /window wajib/);
});

test("AC-PERIOD-05: teks (3 Bulan) dengan rentang 2 bulan -> PERIOD_COUNT_MISMATCH (§12)", () => {
  const result = validatePituInquiry(inquiry({
    response: provider({ period: "SEP 2026 - OKT 2026 (3 Bulan)" }),
  }));
  assert.equal(result.validationStatus, PITU_VALIDATION_STATUS.PERIOD_COUNT_MISMATCH);
  assert.equal(result.allowFinancialUpdate, false);
});

test("§11: jumlah bulan 4 di luar kontrak ditolak secara default", () => {
  const result = validatePituInquiry(inquiry({
    response: provider({ period: "JUL 2026 - OKT 2026 (4 Bulan)" }),
  }));
  assert.equal(result.validationStatus, PITU_VALIDATION_STATUS.INVALID_PERIOD);

  const relaxed = validatePituInquiry(inquiry({
    response: provider({ period: "JUL 2026 - OKT 2026 (4 Bulan)" }),
    allowExtendedMonthWindow: true,
  }));
  assert.equal(relaxed.validationStatus, PITU_VALIDATION_STATUS.VALID);
});

// -------------------------------------------------------------------------------------
// §18–§20 — response gate
// -------------------------------------------------------------------------------------

test("§18 status/rescode wajib SUCCESS/00", () => {
  const failed = validatePituInquiry(inquiry({ response: provider({ status: "FAILED" }) }));
  assert.equal(failed.validationStatus, PITU_VALIDATION_STATUS.PROVIDER_ERROR);
  assert.equal(failed.providerStatus, "FAILED");

  const rescode = validatePituInquiry(inquiry({ response: provider({ rescode: "05" }) }));
  assert.equal(rescode.validationStatus, PITU_VALIDATION_STATUS.PROVIDER_ERROR);
  assert.equal(rescode.providerRescode, "05");
});

test("§1/§19 respons kosong & timeout tidak pernah menyentuh billing", () => {
  const empty = validatePituInquiry(inquiry({ response: null }));
  assert.equal(empty.validationStatus, PITU_VALIDATION_STATUS.EMPTY_RESPONSE);

  const noData = validatePituInquiry(inquiry({ response: { status: "SUCCESS", rescode: "00", data: {} } }));
  assert.equal(noData.validationStatus, PITU_VALIDATION_STATUS.EMPTY_RESPONSE);

  const timeout = validatePituInquiry(inquiry({
    response: null,
    transport: { error: "TIMEOUT", httpStatus: 408 },
  }));
  assert.equal(timeout.validationStatus, PITU_VALIDATION_STATUS.TIMEOUT);
  assert.deepEqual(decideBillingUpdate(timeout).update, {});

  const http = validatePituInquiry(inquiry({
    response: null,
    transport: { error: "PROVIDER_ERROR", httpStatus: 502 },
  }));
  assert.equal(http.validationStatus, PITU_VALIDATION_STATUS.PROVIDER_ERROR);
});

// -------------------------------------------------------------------------------------
// §16–§17, AC-AMOUNT-01 — nominal
// -------------------------------------------------------------------------------------

test("§16 amount sama -> AMOUNT_MATCH; §17 beda 1 rupiah pun -> AMOUNT_MISMATCH + reconciliation", () => {
  const match = validatePituInquiry(inquiry());
  assert.equal(match.amountMatch, "AMOUNT_MATCH");

  const mismatch = validatePituInquiry(inquiry({ response: provider({ amount: 17849 }) }));
  assert.equal(mismatch.validationStatus, PITU_VALIDATION_STATUS.AMOUNT_MISMATCH);
  assert.equal(mismatch.amountMatch, "AMOUNT_MISMATCH");
  assert.equal(mismatch.needsReconciliation, true);
  assert.equal(mismatch.allowFinancialUpdate, false, "nominal/status tidak boleh ditulis otomatis");
  const decision = decideBillingUpdate(mismatch);
  for (const field of ["amount", "admin_bank", "penalty", "total_amount"]) {
    assert.equal(field in decision.update, false, `${field} tidak boleh ditulis`);
  }
  assert.deepEqual(decision.update, {}, "AMOUNT_MISMATCH: stand meter pun ditahan (§14)");
});

test("§17 nominal provider sebagai string ribuan tetap presisi", () => {
  const result = validatePituInquiry(inquiry({ response: provider({ amount: "17.848" }) }));
  assert.equal(result.validationStatus, PITU_VALIDATION_STATUS.VALID);
  assert.equal(result.providerAmount, 17848);
  const rp = validatePituInquiry(inquiry({ response: provider({ amount: "Rp 17.848" }) }));
  assert.equal(rp.providerAmount, 17848);
});

test("§16 nominal provider tanpa billings.amount -> AMOUNT_UNKNOWN, bukan mismatch", () => {
  const result = validatePituInquiry(inquiry({
    billing: { id: "b-1", customerId: "c-1", period: PERIOD, amount: null },
  }));
  assert.equal(result.amountMatch, "AMOUNT_UNKNOWN");
  assert.equal(result.validationStatus, PITU_VALIDATION_STATUS.VALID);
});

test("§21 resolveAmount: invoice memakai billings.amount, provider hanya informasi", () => {
  const resolved = resolveAmount({ billingAmount: 17848, providerAmount: 17849 });
  assert.equal(resolved.value, 17848);
  assert.equal(resolved.source, "BILLING");
  assert.equal(resolved.needsReconciliation, true);

  const empty = resolveAmount({ billingAmount: null, providerAmount: 17848 });
  assert.equal(empty.value, null, "nominal Bmax tidak pernah diganti nilai provider");
  assert.equal(empty.source, "NONE");
});

// -------------------------------------------------------------------------------------
// Status pembayaran (§19 kontrak produksi PAID/PAID_NO_AMOUNT)
// -------------------------------------------------------------------------------------

test("status pembayaran: lunas + nominal -> PAID; lunas tanpa nominal -> PAID_NO_AMOUNT; belum -> VALID", () => {
  const paid = validatePituInquiry(inquiry({ response: provider({ paid: true }) }));
  assert.equal(paid.validationStatus, PITU_VALIDATION_STATUS.PAID);
  assert.equal(paid.usableAsFallback, true);
  assert.equal(decideBillingUpdate(paid).update.status, "PAID");

  const paidNoAmount = validatePituInquiry(inquiry({
    response: provider({ paid: true, dropAmount: true }),
  }));
  assert.equal(paidNoAmount.validationStatus, PITU_VALIDATION_STATUS.PAID_NO_AMOUNT);
  assert.equal(decideBillingUpdate(paidNoAmount).update.status, undefined, "PAID tanpa nominal tidak ditulis (§16)");

  const unpaid = validatePituInquiry(inquiry({ response: provider({ paid: false }) }));
  assert.equal(unpaid.validationStatus, PITU_VALIDATION_STATUS.VALID);
  assert.equal(decideBillingUpdate(unpaid).update.status, "UNPAID");
});

test("§26 pemetaan izin pakai: hanya status tervalidasi yang boleh jadi fallback", () => {
  for (const status of ["VALID", "PAID", "PAID_NO_AMOUNT"]) {
    assert.equal(isValidatedInquiry(status), true, status);
    assert.equal(isUsableAsFallback(status), true, status);
  }
  assert.equal(isValidatedPaid("PAID"), true);
  assert.equal(isValidatedPaid("PAID_NO_AMOUNT"), true);
  assert.equal(isValidatedPaid("VALID"), false);
  for (const status of [
    "INVALID_IDPEL",
    "INVALID_PERIOD",
    "INVALID_IDPEL_PERIOD",
    "PERIOD_COUNT_MISMATCH",
    "AMOUNT_MISMATCH",
    "PROVIDER_ERROR",
    "TIMEOUT",
    "EMPTY_RESPONSE",
    "INVALID_CUSTOMER_MAPPING",
    "",
    null,
    "REJECTED",
  ]) {
    assert.equal(isValidatedInquiry(status as string | null), false, String(status));
    assert.equal(isUsableAsFallback(status as string | null), false, String(status));
  }
});

// -------------------------------------------------------------------------------------
// §14–§15, §21–§23, AC-STAND-01/02, AC-FALLBACK-01
// -------------------------------------------------------------------------------------

const audit = (overrides: Partial<AuditRowForFallback> = {}): AuditRowForFallback => ({
  idpel: IDPEL,
  period: PERIOD,
  validation_status: "VALID",
  stand_meter: "00004055-00004097",
  last_queried_at: "2026-10-01T00:00:00.000Z",
  ...overrides,
});

test("§21 Stand Meter: billings.stand_meter menang atas audit", () => {
  const resolved = resolveStandMeter({
    idpel: IDPEL,
    period: PERIOD,
    billingStandMeter: "00001000-00001050",
    audits: [audit()],
  });
  assert.equal(resolved.value, "00001000-00001050");
  assert.equal(resolved.source, "BILLING");
});

test("AC-STAND-01: audit IDPEL + periode sama & VALID dipakai", () => {
  const resolved = resolveStandMeter({ idpel: IDPEL, period: PERIOD, audits: [audit()] });
  assert.equal(resolved.value, "00004055-00004097");
  assert.equal(resolved.source, "AUDIT");
  assert.equal(resolved.auditPeriod, PERIOD);
});

test("AC-STAND-02/§15: audit periode 202609 TIDAK BOLEH jadi fallback invoice 202610", () => {
  const resolved = resolveStandMeter({
    idpel: IDPEL,
    period: PERIOD,
    audits: [audit({ period: "202609", stand_meter: "00003000-00003999" })],
  });
  assert.equal(resolved.value, null, "harus 'Belum tersedia', bukan angka periode lain");
  assert.equal(resolved.source, "NONE");
});

test("§22/§23: audit IDPEL lain atau status INVALID tidak pernah dipakai", () => {
  const otherIdpel = resolveStandMeter({
    idpel: IDPEL,
    period: PERIOD,
    audits: [audit({ idpel: "535110562205" })],
  });
  assert.equal(otherIdpel.value, null);

  const invalid = resolveStandMeter({
    idpel: IDPEL,
    period: PERIOD,
    audits: [audit({ validation_status: "INVALID_PERIOD" })],
  });
  assert.equal(invalid.value, null);

  const emptyMeter = resolveStandMeter({
    idpel: IDPEL,
    period: PERIOD,
    audits: [audit({ stand_meter: null })],
  });
  assert.equal(emptyMeter.value, null);
});

test("§21 audit terbaru (last_queried_at) yang dipakai bila ada beberapa", () => {
  const resolved = resolveStandMeter({
    idpel: IDPEL,
    period: PERIOD,
    audits: [
      audit({ stand_meter: "00001000-00001999", last_queried_at: "2026-09-01T00:00:00.000Z" }),
      audit({ stand_meter: "00004055-00004097", last_queried_at: "2026-10-05T00:00:00.000Z" }),
    ],
  });
  assert.equal(resolved.value, "00004055-00004097");
});

test("§21 nama/tarif: customers dulu, lalu audit VALID periode & IDPEL sama", () => {
  const fromCustomer = resolveProfileFallback({
    customerValue: "PELANGGAN A",
    idpel: IDPEL,
    period: PERIOD,
    audits: [audit({ provider_amount: 17848 })],
    auditValueOf: (row) => String(row.provider_amount ?? ""),
  });
  assert.equal(fromCustomer.source, "BILLING");
  assert.equal(fromCustomer.value, "PELANGGAN A");

  const fromAudit = resolveProfileFallback({
    customerValue: null,
    idpel: IDPEL,
    period: PERIOD,
    audits: [audit({ provider_amount: 17848 })],
    auditValueOf: (row) => String(row.provider_amount ?? ""),
  });
  assert.equal(fromAudit.source, "AUDIT");
  assert.equal(fromAudit.value, "17848");

  const wrongPeriod = resolveProfileFallback({
    customerValue: null,
    idpel: IDPEL,
    period: PERIOD,
    audits: [audit({ period: "202609", provider_amount: 17848 })],
    auditValueOf: (row) => String(row.provider_amount ?? ""),
  });
  assert.equal(wrongPeriod.value, null);
  assert.equal(wrongPeriod.source, "NONE");
});

test("§13 kategori: 1 bulan dibaca dari billings.category, >1 bulan IRISAN", () => {
  assert.equal(suggestedCategory(1), null);
  assert.equal(suggestedCategory(2), "IRISAN");
  assert.equal(suggestedCategory(3), "IRISAN");
});

// -------------------------------------------------------------------------------------
// §19, §24 — baris audit & keputusan tulis
// -------------------------------------------------------------------------------------

test("§19 yang INVALID tetap diaudit dengan statusnya, tanpa penulisan billing", () => {
  const result = validatePituInquiry(inquiry({ response: provider({ idpel: "535110562205" }) }));
  const row = buildAuditRow(result, {
    response: provider({ idpel: "535110562205" }),
    queriedAt: "2026-10-08T01:00:00.000Z",
  });
  assert.equal(row.validation_status, "INVALID_IDPEL");
  assert.equal(row.period, PERIOD);
  assert.equal(row.last_queried_at, "2026-10-08T01:00:00.000Z");
  assert.equal(row.stand_meter, null);
  assert.deepEqual(decideBillingUpdate(result).update, {});
});

test("§24 langkah 11: VALID menulis stand meter + status, TANPA nominal", () => {
  const result = validatePituInquiry(inquiry({
    response: provider({ stand: "00004055-00004097", paid: false }),
  }));
  const decision = decideBillingUpdate(result, { syncedAt: "2026-10-08T01:00:00.000Z" });
  assert.equal(decision.update.stand_meter, "00004055-00004097");
  assert.equal(decision.update.status, "UNPAID");
  assert.equal(decision.update.source, "PITUCODE");
  assert.equal(decision.update.synced_at, "2026-10-08T01:00:00.000Z");
  assert.equal("amount" in decision.update, false);
  assert.deepEqual(decision.blockedFinancialFields.sort(), ["admin_bank", "amount", "penalty", "total_amount"]);
});

test("§15 audit row: stand meter hanya ditulis bila izinnya ada", () => {
  const noMeter = validatePituInquiry(inquiry({ response: provider({ paid: false }) }));
  const row = buildAuditRow(noMeter, { queriedAt: "2026-10-08T01:00:00.000Z" });
  assert.equal(row.stand_meter, null);
  assert.equal(row.provider_total, 17848, "total = amount + admin + denda (tanpa mengarang nilai)");
});

test("§8 periode audit memakai periode target saat provider multi-bulan", () => {
  const result = validatePituInquiry(inquiry({
    response: provider({ period: "AGU 2026 - OKT 2026 (3 Bulan)" }),
  }));
  const row = buildAuditRow(result, { queriedAt: "2026-10-08T01:00:00.000Z" });
  assert.equal(row.period, PERIOD);
  assert.equal(row.provider_period_text, "AGU 2026 - OKT 2026 (3 Bulan)");
  assert.deepEqual(row.provider_months, ["202608", "202609", "202610"]);
});

// -------------------------------------------------------------------------------------
// §3, AC-01 — parsing Stand Meter (alias + objek bersarang)
// -------------------------------------------------------------------------------------

function rawProvider(data: Record<string, unknown>): PituProviderResponse {
  return { status: "SUCCESS", rescode: "00", data };
}

function baseData(extra: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    nomor_id_pelanggan: IDPEL,
    periode_tagihan: "OKT 2026 (1 Bulan)",
    jumlah_tagihan_excl_fee: 17848,
    ...extra,
  };
}

test("AC-01: Stand Meter dibaca dari semua alias field provider", () => {
  const cases: Array<[string, Record<string, unknown>]> = [
    ["stand_meter", { stand_meter: "00004055-00004097" }],
    ["standmeter", { standmeter: "00004055-00004097" }],
    ["standMeter", { standMeter: "00004055-00004097" }],
    ["meter_stand", { meter_stand: "00004055-00004097" }],
    ["meter_awal_akhir", { meter_awal_akhir: "00004055-00004097" }],
  ];
  for (const [label, extra] of cases) {
    const result = validatePituInquiry(inquiry({ response: rawProvider(baseData(extra)) }));
    assert.equal(result.standMeter, "00004055-00004097", label);
    assert.equal(result.standMeterEligible, true, label);
    assert.equal(result.allowStandMeterUpdate, true, label);
  }
});

test("AC-01: Stand Meter pada objek bersarang `detail` ikut terbaca", () => {
  const result = validatePituInquiry(inquiry({
    response: rawProvider(baseData({ detail: { stand_meter: "00004055-00004097", tarif_daya: "R1/450 VA" } })),
  }));
  assert.equal(result.standMeter, "00004055-00004097");
  assert.equal(result.allowStandMeterUpdate, true);
  assert.equal(buildAuditRow(result).stand_meter, "00004055-00004097");
});

test("AC-13: tanpa Stand Meter -> null, tidak dikarang", () => {
  const result = validatePituInquiry(inquiry({ response: rawProvider(baseData()) }));
  assert.equal(result.standMeter, null);
  assert.equal(result.standMeterEligible, false);
  assert.equal(result.allowStandMeterUpdate, false);
  assert.equal(buildAuditRow(result).stand_meter, null);
  assert.equal(decideBillingUpdate(result).update.stand_meter, undefined);
});

test("§14/§22: Stand Meter periode lain tidak pernah dipakai untuk periode target", () => {
  // Provider menjawab periode 202609 (bukan target 202610) meski membawa stand meter.
  const result = validatePituInquiry(inquiry({
    response: rawProvider(baseData({ periode_tagihan: "SEP 2026 (1 Bulan)", stand_meter: "00003000-00003999" })),
  }));
  assert.equal(result.validationStatus, PITU_VALIDATION_STATUS.INVALID_PERIOD);
  assert.equal(result.allowStandMeterUpdate, false);
  assert.equal(buildAuditRow(result).stand_meter, null, "audit tidak menandai stand meter periode lain");
  assert.deepEqual(decideBillingUpdate(result).update, {});
});

test("§19 baris audit membawa bukti bayar sebagai provider_paid (dibaca RPC gerbang)", () => {
  const paid = validatePituInquiry(inquiry({ response: provider({ paid: true }) }));
  assert.equal(buildAuditRow(paid).provider_paid, true);

  const unpaid = validatePituInquiry(inquiry({ response: provider({ paid: false }) }));
  assert.equal(buildAuditRow(unpaid).provider_paid, false);

  const silent = validatePituInquiry(inquiry({ response: provider() }));
  assert.equal(buildAuditRow(silent).provider_paid, null, "provider diam = tidak ada klaim bayar");
});
