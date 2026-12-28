/**
 * =====================================================================================
 * DIGIFLAZZ PPOB — HELPER MURNI UNTUK EDGE PPOB (INQUIRY / PAY / STATUS)
 * -------------------------------------------------------------------------------------
 * Modul ini tidak mengakses Deno/DB/jaringan. Semua aturan uang PPOB yang bisa
 * diuji deterministik dikumpulkan di sini:
 *
 *   * pembacaan konfigurasi Digiflazz dari env;
 *   * ekstraksi hasil inquiry yang sudah dinormalkan (`digiflazz-pln-client.ts`)
 *     menjadi field PPOB: bill_amount = Σ nilai_tagihan, penalty = Σ denda,
 *     provider_admin = Σ admin (audit-only), provider_cost = price Digiflazz
 *     (nominal yang dipotong dari deposit Bmax);
 *   * ekspektasi settlement untuk pay-pasca/status-pasca dari baris transaksi;
 *   * keputusan status akhir transaksi PPOB + izin refund:
 *       - hanya outcome FAILED yang refundable yang boleh menjadi FAILED + refund;
 *       - SUCCESS wajib lolos bukti settlement dari normalizer klien;
 *       - PENDING/UNKNOWN tidak pernah merefund dan tidak pernah SUCCESS.
 * =====================================================================================
 */

import {
  DEFAULT_DIGIFLAZZ_API_URL,
  DEFAULT_DIGIFLAZZ_INQUIRY_CODE,
  DEFAULT_DIGIFLAZZ_PAYMENT_CODE,
  DIGIFLAZZ_CLIENT_REASONS,
  isDigiflazzDocumentedFailureRc,
  isDigiflazzRefundableFailureRc,
} from "./digiflazz-rc.ts";
import type {
  DigiflazzNormalizedInquiry,
  DigiflazzNormalizedPayment,
  DigiflazzPaymentOutcome,
} from "./digiflazz-pln-client.ts";
import { normalizeIdpel } from "./pitu-validation.ts";

export const DEFAULT_DIGIFLAZZ_PPOB_TIMEOUT_MS = 15_000;

export type DigiflazzPpobConfig = {
  url: string;
  username: string;
  apiKey: string;
  inquiryCode: string;
  paymentCode: string;
  /** null = pakai default/clamp dari client (`15s`, max `30s`). */
  timeoutMs: number | null;
};

export function readDigiflazzPpobConfig(
  getEnv: (key: string) => string | undefined,
): { config: DigiflazzPpobConfig | null; missing: string[] } {
  const username = String(getEnv("DIGIFLAZZ_USERNAME") ?? "").trim();
  const apiKey = String(getEnv("DIGIFLAZZ_API_KEY") ?? "").trim();
  const missing: string[] = [];
  if (!username) missing.push("DIGIFLAZZ_USERNAME");
  if (!apiKey) missing.push("DIGIFLAZZ_API_KEY");
  if (missing.length > 0) return { config: null, missing };

  const url = String(getEnv("DIGIFLAZZ_API_URL") ?? "").trim() || DEFAULT_DIGIFLAZZ_API_URL;
  const inquiryCode = String(getEnv("DIGIFLAZZ_PLN_INQUIRY_CODE") ?? "").trim() || DEFAULT_DIGIFLAZZ_INQUIRY_CODE;
  const paymentCode = String(getEnv("DIGIFLAZZ_PLN_PAYMENT_CODE") ?? "").trim() || DEFAULT_DIGIFLAZZ_PAYMENT_CODE;
  const timeoutRaw = Number(getEnv("DIGIFLAZZ_TIMEOUT_MS") ?? "");
  const timeoutMs = Number.isFinite(timeoutRaw) && timeoutRaw > 0 ? Math.floor(timeoutRaw) : null;
  return {
    config: { url, username, apiKey, inquiryCode, paymentCode, timeoutMs },
    missing: [],
  };
}

export type PpobDigiflazzInquiry = {
  idpel: string;
  customerName: string | null;
  periods: string[];
  periodLabel: string;
  /** Σ nilai_tagihan (pokok tagihan dari provider, tanpa denda/admin). */
  billAmount: number;
  /** Σ denda. */
  penalty: number;
  /** Σ admin provider (audit-only; tidak masuk provider_cost). */
  providerAdmin: number;
  /** price Digiflazz yang dipotong dari deposit Bmax (bukan billAmount + penalty). */
  providerCost: number;
  tariff: string | null;
  power: string | null;
  standMeter: string | null;
  providerRefId: string;
  code: string;
  message: string | null;
  periodCodes: string[];
};

export type PpobInquiryExtractResult =
  | { ok: true; inquiry: PpobDigiflazzInquiry }
  | { ok: false; reason: string };

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

function nullableText(value: unknown): string | null {
  if (value === null || value === undefined) return null;
  const text = String(value).trim();
  return text ? text : null;
}

function nonNegativeInt(value: unknown, fallback: number | null): number | null {
  if (value === null || value === undefined || value === "") return fallback;
  const n = Number(value);
  if (!Number.isFinite(n) || n < 0 || !Number.isInteger(n)) return null;
  return n;
}

function positiveInt(value: unknown): number | null {
  const n = Number(value);
  if (!Number.isFinite(n) || n <= 0 || !Number.isInteger(n)) return null;
  return n;
}

export function parseStoredPpobPeriodCodes(
  inquiry: Record<string, unknown> | null | undefined,
): string[] | null {
  if (!isRecord(inquiry)) return null;
  const raw = inquiry.period_codes ?? inquiry.digiflazz_period_months;
  if (!Array.isArray(raw) || raw.length === 0 || raw.length > 36) return null;
  const periods: string[] = [];
  for (const item of raw) {
    const period = String(item ?? "").replace(/\D/g, "");
    if (!/^\d{6}$/.test(period)) return null;
    if (periods.includes(period)) return null;
    periods.push(period);
  }
  periods.sort();
  return periods.length > 0 ? periods : null;
}

/**
 * Ambil field PPOB dari hasil `normalizeDigiflazzInquiryResponse`. Validasi ulang
 * semua angka/periode/identitas agar edge tidak pernah memakai data setengah valid.
 */
export function extractPpobInquiryFromDigiflazz(
  normalized: DigiflazzNormalizedInquiry,
  expectedIdpel: string,
): PpobInquiryExtractResult {
  if (normalized.reason !== null || normalized.response.status !== "SUCCESS" || normalized.rc !== "00") {
    return { ok: false, reason: normalized.reason ?? DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_INVALID };
  }
  const data = isRecord(normalized.response.data) ? normalized.response.data : null;
  if (!data) return { ok: false, reason: DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_INVALID };

  const expected = normalizeIdpel(expectedIdpel);
  if (!/^\d{11,12}$/.test(expected)) {
    return { ok: false, reason: DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH };
  }
  const dataIdpel = normalizeIdpel(
    String(data.nomor_id_pelanggan ?? data.idpel ?? data.nomor_pelanggan ?? ""),
  );
  if (dataIdpel !== expected) {
    return { ok: false, reason: DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH };
  }

  const periods = parseStoredPpobPeriodCodes(data);
  if (!periods) return { ok: false, reason: DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID };

  const billAmount = positiveInt(data.digiflazz_nilai_tagihan);
  if (billAmount === null) {
    return { ok: false, reason: DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID };
  }
  const penalty = nonNegativeInt(data.jumlah_denda, 0);
  const providerAdmin = nonNegativeInt(data.jumlah_admin, 0);
  if (penalty === null || providerAdmin === null) {
    return { ok: false, reason: DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID };
  }
  // Digiflazz: `price` adalah jumlah yang dipotong dari deposit Bmax.
  // Jangan pernah memakai `selling_price`. Jangan paksakan bill+penalty = price
  // karena contoh dokumentasi tidak selalu konsisten.
  const providerCost = positiveInt(data.price ?? data.digiflazz_price);
  if (providerCost === null) {
    return { ok: false, reason: DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID };
  }

  const providerRefId = String(normalized.refId ?? "").trim();
  if (!providerRefId) {
    return { ok: false, reason: DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_INVALID };
  }

  const message = nullableText(normalized.response.message)
    ?? nullableText(normalized.rawMessage);
  return {
    ok: true,
    inquiry: {
      idpel: expected,
      customerName: nullableText(data.nama),
      periods,
      periodLabel: nullableText(data.periode_tagihan) ?? nullableText(data.periode) ?? periods.join(", "),
      billAmount,
      penalty,
      providerAdmin,
      providerCost,
      tariff: nullableText(data.digiflazz_tarif),
      power: nullableText(data.digiflazz_daya),
      standMeter: nullableText(data.stand_meter),
      providerRefId,
      code: "00",
      message,
      periodCodes: periods,
    },
  };
}

export type PpobPaymentExpectationTx = {
  idpel?: unknown;
  provider?: unknown;
  bill_amount?: unknown;
  penalty?: unknown;
  provider_cost?: unknown;
  provider_ref_id?: unknown;
  inquiry_ref?: unknown;
  inquiry?: unknown;
};

export type PpobPaymentExpectation = {
  providerRefId: string;
  idpel: string;
  periods: string[];
  /** Σ nilai_tagihan + Σ denda; dibandingkan dengan `desc.detail` pada respons bayar. */
  amount: number;
  /** `price` Digiflazz yang dipotong dari deposit; dibandingkan bila respons memuat `price`. */
  providerPrice: number;
};

export type PpobPaymentExpectationResult =
  | { ok: true; expectation: PpobPaymentExpectation }
  | { ok: false; reason: string };

/**
 * Ekspektasi settlement lokal untuk pay-pasca/status-pasca. Nilai diambil dari
 * baris transaksi yang sudah ditahan (bukan dari request klien):
 *   * periode dari `inquiry.period_codes`;
 *   * nominal tagihan = `bill_amount` + `penalty` (Σ nilai_tagihan + Σ denda),
 *     dicocokkan dengan rincian `desc.detail` pada respons provider;
 *   * `providerPrice` = `provider_cost` (price Digiflazz yang dipotong dari
 *     deposit) untuk mencocokkan field `price` respons bila disertakan;
 *   * ref_id provider = `provider_ref_id` (fallback `inquiry_ref`).
 */
export function buildDigiflazzPpobPaymentExpectation(
  tx: PpobPaymentExpectationTx,
): PpobPaymentExpectationResult {
  const invalid = { ok: false as const, reason: DIGIFLAZZ_CLIENT_REASONS.PAYMENT_EXPECTED_INVALID };
  if (!isRecord(tx)) return invalid;
  const idpel = normalizeIdpel(String(tx.idpel ?? ""));
  if (!/^\d{11,12}$/.test(idpel)) return invalid;
  const billAmount = positiveInt(tx.bill_amount);
  const penalty = nonNegativeInt(tx.penalty, 0);
  if (billAmount === null || penalty === null) return invalid;
  const providerPrice = positiveInt(tx.provider_cost);
  if (providerPrice === null) return invalid;
  const inquiry = isRecord(tx.inquiry) ? tx.inquiry : null;
  const periods = parseStoredPpobPeriodCodes(inquiry);
  if (!periods) return invalid;
  const providerRefId = nullableText(tx.provider_ref_id)
    ?? nullableText(inquiry?.provider_ref_id)
    ?? nullableText(tx.inquiry_ref);
  if (!providerRefId) return invalid;
  return {
    ok: true,
    expectation: { providerRefId, idpel, periods, amount: billAmount + penalty, providerPrice },
  };
}

export type PpobPaymentFinishStatus = "SUCCESS" | "FAILED" | "UNKNOWN";

export type PpobPaymentDecision = {
  outcome: DigiflazzPaymentOutcome;
  finishStatus: PpobPaymentFinishStatus;
  /** true HANYA saat outcome FAILED yang refundable. */
  refundable: boolean;
  code: string | null;
  message: string;
  serial: string | null;
  providerRefId: string;
  /** true hanya saat SUCCESS (panggil sinkronisasi monitoring/carry). */
  settled: boolean;
};

/**
 * Terjemahkan hasil normalizer pembayaran Digiflazz menjadi keputusan baris
 * transaksi PPOB. Tidak pernah mengubah UNKNOWN/PENDING menjadi gagal (refund)
 * atau sukses.
 */
export function decideDigiflazzPpobPayment(
  normalized: DigiflazzNormalizedPayment,
): PpobPaymentDecision {
  const providerRefId = String(normalized.refId ?? "").trim();
  if (normalized.outcome === "SUCCESS") {
    return {
      outcome: "SUCCESS",
      finishStatus: "SUCCESS",
      refundable: false,
      code: null,
      message: normalized.rawMessage || "Pembayaran berhasil.",
      serial: normalized.sn,
      providerRefId,
      settled: true,
    };
  }
  if (
    normalized.outcome === "FAILED"
    && normalized.refundable === true
    && isDigiflazzRefundableFailureRc(normalized.rc)
  ) {
    return {
      outcome: "FAILED",
      finishStatus: "FAILED",
      refundable: true,
      code: normalized.reason ?? normalized.rc ?? "DIGIFLAZZ_FAILED",
      message: normalized.rawMessage || "Pembayaran ditolak provider. Saldo dikembalikan.",
      serial: normalized.sn,
      providerRefId,
      settled: false,
    };
  }
  if (normalized.outcome === "FAILED") {
    // FAILED tanpa izin refund = kontradiksi; fail-closed ke UNKNOWN (tanpa refund).
    return {
      outcome: "UNKNOWN",
      finishStatus: "UNKNOWN",
      refundable: false,
      code: DIGIFLAZZ_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION,
      message: "Status pembayaran belum pasti. Jangan ulangi pembayaran; cek status terlebih dahulu.",
      serial: normalized.sn,
      providerRefId,
      settled: false,
    };
  }
  const pending = normalized.outcome === "PENDING";
  return {
    outcome: normalized.outcome,
    finishStatus: "UNKNOWN",
    refundable: false,
    code: normalized.reason ?? normalized.rc ?? (pending ? DIGIFLAZZ_CLIENT_REASONS.PAYMENT_PENDING : "DIGIFLAZZ_UNKNOWN"),
    message: normalized.rawMessage
      || (pending
        ? "Pembayaran masih diproses provider. Jangan ulangi; cek status terlebih dahulu."
        : "Status pembayaran belum pasti. Jangan ulangi pembayaran; cek status terlebih dahulu."),
    serial: normalized.sn,
    providerRefId,
    settled: false,
  };
}

export type PpobFailureDescriptorInput = {
  reason?: string | null;
  rc?: string | null;
  disposition?: string | null;
  rawMessage?: string | null;
  timeout?: boolean;
  networkError?: string | null;
  parseError?: boolean;
  httpStatus?: number | null;
  preflightError?: string | null;
};

export type PpobFailureDescriptor = {
  code: string;
  message: string;
  httpStatus: number;
};

/**
 * Pesan + HTTP status terstruktur untuk respons gagal edge PPOB Digiflazz.
 * Pesan provider dipakai bila ada; fallback dilokalkan per kategori.
 */
export function describeDigiflazzPpobFailure(input: PpobFailureDescriptorInput): PpobFailureDescriptor {
  const reason = String(input.reason ?? "").trim()
    || (nullableText(input.rc) ? `DIGIFLAZZ_RC_${String(input.rc).trim()}_FAILED` : "DIGIFLAZZ_REJECTED");
  const rawMessage = String(input.rawMessage ?? "").trim();
  const disposition = String(input.disposition ?? "").trim().toUpperCase();
  const rc = nullableText(input.rc);

  if (input.timeout === true || reason === "REQUEST_TIMEOUT") {
    return {
      code: "DIGIFLAZZ_TIMEOUT",
      message: "Provider Digiflazz tidak merespons. Coba lagi beberapa saat.",
      httpStatus: 502,
    };
  }
  if (input.networkError || reason === DIGIFLAZZ_CLIENT_REASONS.NETWORK_ERROR) {
    return {
      code: DIGIFLAZZ_CLIENT_REASONS.NETWORK_ERROR,
      message: "Provider Digiflazz tidak dapat dihubungi. Coba lagi beberapa saat.",
      httpStatus: 502,
    };
  }
  if (reason === DIGIFLAZZ_CLIENT_REASONS.NOT_CONFIGURED || input.preflightError) {
    return {
      code: DIGIFLAZZ_CLIENT_REASONS.NOT_CONFIGURED,
      message: "Konfigurasi provider Digiflazz belum lengkap.",
      httpStatus: 500,
    };
  }
  if (disposition === "ACCOUNT_CONFIG" || reason === DIGIFLAZZ_CLIENT_REASONS.AUTH_REJECTED) {
    return {
      code: reason,
      message: rawMessage || "Layanan PLN pascabayar sedang bermasalah di provider. Hubungi admin.",
      httpStatus: 502,
    };
  }
  if (
    input.parseError === true
    || reason === DIGIFLAZZ_CLIENT_REASONS.RESPONSE_MALFORMED
    || disposition === "PAYLOAD_BUG"
    || reason.startsWith("DIGIFLAZZ_PAYLOAD_")
    || reason.startsWith("DIGIFLAZZ_PAYMENT_")
  ) {
    return {
      code: reason,
      message: disposition === "PAYLOAD_BUG"
        ? "Respons provider tidak valid. Tagihan tidak diproses."
        : "Provider Digiflazz mengembalikan respons yang tidak dapat dibaca.",
      httpStatus: 502,
    };
  }
  if (input.httpStatus !== null && input.httpStatus !== undefined && input.httpStatus >= 500) {
    return {
      code: `PROVIDER_HTTP_${input.httpStatus}`,
      message: "Provider Digiflazz sedang mengalami gangguan. Coba lagi beberapa saat.",
      httpStatus: 502,
    };
  }
  if (input.httpStatus === 429) {
    return {
      code: "PROVIDER_HTTP_429",
      message: "Provider Digiflazz sedang sibuk. Coba lagi beberapa saat.",
      httpStatus: 502,
    };
  }
  if (rc === "22" || reason === "DIGIFLAZZ_RC_22_BILL_NOT_AVAILABLE") {
    return {
      code: reason,
      message: rawMessage || "Tagihan belum tersedia atau sudah dibayar.",
      httpStatus: 422,
    };
  }
  if (disposition === "PENDING" || reason.includes("_PENDING") || reason === DIGIFLAZZ_CLIENT_REASONS.UNKNOWN_RC_PENDING) {
    return {
      code: reason,
      message: rawMessage || "Tagihan masih diproses provider. Coba lagi beberapa saat.",
      httpStatus: 422,
    };
  }
  if (
    disposition === "GENERIC_FAILURE"
    || disposition === "CUSTOMER_TERMINAL"
    || isDigiflazzDocumentedFailureRc(rc)
  ) {
    return {
      code: reason,
      message: rawMessage || "Tagihan tidak dapat diproses provider.",
      httpStatus: 422,
    };
  }
  return {
    code: reason,
    message: rawMessage || "Permintaan tidak dapat diproses provider.",
    httpStatus: 422,
  };
}
