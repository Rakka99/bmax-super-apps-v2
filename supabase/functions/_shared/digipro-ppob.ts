/**
 * =====================================================================================
 * DIGIPRO PPOB — HELPER MURNI UNTUK EDGE PPOB (INQUIRY / PAY / STATUS)
 * -------------------------------------------------------------------------------------
 * Modul ini tidak mengakses Deno/DB/jaringan. Semua aturan uang PPOB yang bisa
 * diuji deterministik dikumpulkan di sini:
 *
 *   * pembacaan konfigurasi DigiPro dari env;
 *   * ekstraksi hasil inquiry yang sudah dinormalkan (`digipro-pln-client.ts`)
 *     menjadi field PPOB: bill_amount = Σ nilai_tagihan, penalty = Σ denda,
 *     provider_admin = Σ admin (audit-only), provider_cost = bill_amount + penalty;
 *   * ekspektasi settlement untuk pay-pasca/status-pasca dari baris transaksi;
 *   * keputusan status akhir transaksi PPOB + izin refund:
 *       - hanya outcome FAILED yang refundable yang boleh menjadi FAILED + refund;
 *       - SUCCESS wajib lolos bukti settlement dari normalizer klien;
 *       - PENDING/UNKNOWN tidak pernah merefund dan tidak pernah SUCCESS.
 * =====================================================================================
 */

import {
  DEFAULT_DIGIPRO_API_URL,
  DEFAULT_DIGIPRO_PLN_CODE,
  DIGIPRO_CLIENT_REASONS,
  isDigiProDocumentedFailureRc,
} from "./digipro-rc.ts";
import type {
  DigiProNormalizedInquiry,
  DigiProNormalizedPayment,
  DigiProPaymentOutcome,
} from "./digipro-pln-client.ts";
import { normalizeIdpel } from "./pitu-validation.ts";

export const DEFAULT_DIGIPRO_PPOB_TIMEOUT_MS = 15_000;

export type DigiProPpobConfig = {
  url: string;
  username: string;
  apiKey: string;
  plnCode: string;
  /** null = pakai default/clamp dari client (`15s`, max `30s`). */
  timeoutMs: number | null;
};

export function readDigiProPpobConfig(
  getEnv: (key: string) => string | undefined,
): { config: DigiProPpobConfig | null; missing: string[] } {
  const username = String(getEnv("DIGIPRO_USERNAME") ?? "").trim();
  const apiKey = String(getEnv("DIGIPRO_API_KEY") ?? "").trim();
  const missing: string[] = [];
  if (!username) missing.push("DIGIPRO_USERNAME");
  if (!apiKey) missing.push("DIGIPRO_API_KEY");
  if (missing.length > 0) return { config: null, missing };

  const url = String(getEnv("DIGIPRO_API_URL") ?? "").trim() || DEFAULT_DIGIPRO_API_URL;
  const plnCode = String(getEnv("DIGIPRO_PLN_CODE") ?? "").trim() || DEFAULT_DIGIPRO_PLN_CODE;
  const timeoutRaw = Number(getEnv("DIGIPRO_TIMEOUT_MS") ?? "");
  const timeoutMs = Number.isFinite(timeoutRaw) && timeoutRaw > 0 ? Math.floor(timeoutRaw) : null;
  return {
    config: { url, username, apiKey, plnCode, timeoutMs },
    missing: [],
  };
}

export type PpobDigiProInquiry = {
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
  /** jumlah_tagihan_excl_fee = billAmount + penalty. */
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
  | { ok: true; inquiry: PpobDigiProInquiry }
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
  const raw = inquiry.period_codes ?? inquiry.digipro_period_months;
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
 * Ambil field PPOB dari hasil `normalizeDigiProInquiryResponse`. Validasi ulang
 * semua angka/periode/identitas agar edge tidak pernah memakai data setengah valid.
 */
export function extractPpobInquiryFromDigiPro(
  normalized: DigiProNormalizedInquiry,
  expectedIdpel: string,
): PpobInquiryExtractResult {
  if (normalized.reason !== null || normalized.response.status !== "SUCCESS" || normalized.rc !== "00") {
    return { ok: false, reason: normalized.reason ?? DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID };
  }
  const data = isRecord(normalized.response.data) ? normalized.response.data : null;
  if (!data) return { ok: false, reason: DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID };

  const expected = normalizeIdpel(expectedIdpel);
  if (!/^\d{11,12}$/.test(expected)) {
    return { ok: false, reason: DIGIPRO_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH };
  }
  const dataIdpel = normalizeIdpel(
    String(data.nomor_id_pelanggan ?? data.idpel ?? data.nomor_pelanggan ?? ""),
  );
  if (dataIdpel !== expected) {
    return { ok: false, reason: DIGIPRO_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH };
  }

  const periods = parseStoredPpobPeriodCodes(data);
  if (!periods) return { ok: false, reason: DIGIPRO_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID };

  const billAmount = positiveInt(data.digipro_nilai_tagihan);
  if (billAmount === null) {
    return { ok: false, reason: DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID };
  }
  const penalty = nonNegativeInt(data.jumlah_denda, 0);
  const providerAdmin = nonNegativeInt(data.jumlah_admin, 0);
  if (penalty === null || providerAdmin === null) {
    return { ok: false, reason: DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID };
  }
  const providerCost = positiveInt(data.jumlah_tagihan_excl_fee);
  if (providerCost === null || providerCost !== billAmount + penalty) {
    return { ok: false, reason: DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID };
  }

  const providerRefId = String(normalized.refId ?? "").trim();
  if (!providerRefId) {
    return { ok: false, reason: DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID };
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
      tariff: nullableText(data.digipro_tarif),
      power: nullableText(data.digipro_daya),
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
  provider_cost?: unknown;
  provider_ref_id?: unknown;
  inquiry_ref?: unknown;
  inquiry?: unknown;
};

export type PpobPaymentExpectation = {
  providerRefId: string;
  idpel: string;
  periods: string[];
  amount: number;
};

export type PpobPaymentExpectationResult =
  | { ok: true; expectation: PpobPaymentExpectation }
  | { ok: false; reason: string };

/**
 * Ekspektasi settlement lokal untuk pay-pasca/status-pasca. Nilai diambil dari
 * baris transaksi yang sudah ditahan (bukan dari request klien):
 *   * periode dari `inquiry.period_codes`;
 *   * nominal = `provider_cost` (Σ nilai_tagihan + Σ denda);
 *   * ref_id provider = `provider_ref_id` (fallback `inquiry_ref`).
 */
export function buildDigiProPpobPaymentExpectation(
  tx: PpobPaymentExpectationTx,
): PpobPaymentExpectationResult {
  const invalid = { ok: false as const, reason: DIGIPRO_CLIENT_REASONS.PAYMENT_EXPECTED_INVALID };
  if (!isRecord(tx)) return invalid;
  const idpel = normalizeIdpel(String(tx.idpel ?? ""));
  if (!/^\d{11,12}$/.test(idpel)) return invalid;
  const amount = positiveInt(tx.provider_cost);
  if (amount === null) return invalid;
  const inquiry = isRecord(tx.inquiry) ? tx.inquiry : null;
  const periods = parseStoredPpobPeriodCodes(inquiry);
  if (!periods) return invalid;
  const providerRefId = nullableText(tx.provider_ref_id)
    ?? nullableText(inquiry?.provider_ref_id)
    ?? nullableText(tx.inquiry_ref);
  if (!providerRefId) return invalid;
  return {
    ok: true,
    expectation: { providerRefId, idpel, periods, amount },
  };
}

export type PpobPaymentFinishStatus = "SUCCESS" | "FAILED" | "UNKNOWN";

export type PpobPaymentDecision = {
  outcome: DigiProPaymentOutcome;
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
 * Terjemahkan hasil normalizer pembayaran DigiPro menjadi keputusan baris
 * transaksi PPOB. Tidak pernah mengubah UNKNOWN/PENDING menjadi gagal (refund)
 * atau sukses.
 */
export function decideDigiProPpobPayment(
  normalized: DigiProNormalizedPayment,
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
  if (normalized.outcome === "FAILED" && normalized.refundable === true) {
    return {
      outcome: "FAILED",
      finishStatus: "FAILED",
      refundable: true,
      code: normalized.reason ?? normalized.rc ?? "DIGIPRO_FAILED",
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
      code: DIGIPRO_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION,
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
    code: normalized.reason ?? normalized.rc ?? (pending ? DIGIPRO_CLIENT_REASONS.PAYMENT_PENDING : "DIGIPRO_UNKNOWN"),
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
 * Pesan + HTTP status terstruktur untuk respons gagal edge PPOB DigiPro.
 * Pesan provider dipakai bila ada; fallback dilokalkan per kategori.
 */
export function describeDigiProPpobFailure(input: PpobFailureDescriptorInput): PpobFailureDescriptor {
  const reason = String(input.reason ?? "").trim()
    || (nullableText(input.rc) ? `DIGIPRO_RC_${String(input.rc).trim()}_FAILED` : "DIGIPRO_REJECTED");
  const rawMessage = String(input.rawMessage ?? "").trim();
  const disposition = String(input.disposition ?? "").trim().toUpperCase();
  const rc = nullableText(input.rc);

  if (input.timeout === true || reason === "REQUEST_TIMEOUT") {
    return {
      code: "DIGIPRO_TIMEOUT",
      message: "Provider DigiPro tidak merespons. Coba lagi beberapa saat.",
      httpStatus: 502,
    };
  }
  if (input.networkError || reason === DIGIPRO_CLIENT_REASONS.NETWORK_ERROR) {
    return {
      code: DIGIPRO_CLIENT_REASONS.NETWORK_ERROR,
      message: "Provider DigiPro tidak dapat dihubungi. Coba lagi beberapa saat.",
      httpStatus: 502,
    };
  }
  if (reason === DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED || input.preflightError) {
    return {
      code: DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED,
      message: "Konfigurasi provider DigiPro belum lengkap.",
      httpStatus: 500,
    };
  }
  if (disposition === "ACCOUNT_CONFIG" || reason === DIGIPRO_CLIENT_REASONS.AUTH_REJECTED) {
    return {
      code: reason,
      message: rawMessage || "Layanan PLN pascabayar sedang bermasalah di provider. Hubungi admin.",
      httpStatus: 502,
    };
  }
  if (
    input.parseError === true
    || reason === DIGIPRO_CLIENT_REASONS.RESPONSE_MALFORMED
    || disposition === "PAYLOAD_BUG"
    || reason.startsWith("DIGIPRO_PAYLOAD_")
    || reason.startsWith("DIGIPRO_PAYMENT_")
  ) {
    return {
      code: reason,
      message: disposition === "PAYLOAD_BUG"
        ? "Respons provider tidak valid. Tagihan tidak diproses."
        : "Provider DigiPro mengembalikan respons yang tidak dapat dibaca.",
      httpStatus: 502,
    };
  }
  if (input.httpStatus !== null && input.httpStatus !== undefined && input.httpStatus >= 500) {
    return {
      code: `PROVIDER_HTTP_${input.httpStatus}`,
      message: "Provider DigiPro sedang mengalami gangguan. Coba lagi beberapa saat.",
      httpStatus: 502,
    };
  }
  if (input.httpStatus === 429) {
    return {
      code: "PROVIDER_HTTP_429",
      message: "Provider DigiPro sedang sibuk. Coba lagi beberapa saat.",
      httpStatus: 502,
    };
  }
  if (rc === "22" || reason === "DIGIPRO_RC_22_BILL_NOT_AVAILABLE") {
    return {
      code: reason,
      message: rawMessage || "Tagihan belum tersedia atau sudah dibayar.",
      httpStatus: 422,
    };
  }
  if (disposition === "PENDING" || reason.includes("_PENDING") || reason === DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING) {
    return {
      code: reason,
      message: rawMessage || "Tagihan masih diproses provider. Coba lagi beberapa saat.",
      httpStatus: 422,
    };
  }
  if (
    disposition === "GENERIC_FAILURE"
    || disposition === "CUSTOMER_TERMINAL"
    || isDigiProDocumentedFailureRc(rc)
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
