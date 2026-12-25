/**
 * =====================================================================================
 * DIGIPRO SB — PEMETAAN RESPONSE CODE (RC) & KONFIGURASI PROVIDER INQUIRY
 * -------------------------------------------------------------------------------------
 * Modul murni (tanpa Deno/Supabase/jaringan) yang dipakai bersama oleh:
 *   * adapter respons DigiPro (`digipro-pln-client.ts`)
 *   * kebijakan retry/terminal engine (`pln-status-engine/provider-error-policy.ts`)
 *   * engine & worker manual untuk memilih provider aktif (`PLN_INQUIRY_PROVIDER`)
 *
 * Aturan utama:
 *   * HANYA rc "00" + payload tervalidasi yang boleh menjadi kandidat sukses.
 *   * rc "02" (Gagal) TIDAK PERNAH otomatis dianggap PAID dan tidak menulis billing.
 *   * rc "03"/"99" dan rc tak dikenal diperlakukan pending (retry) tanpa menulis billing
 *     — sesuai dokumentasi resmi DigiPro.
 *   * Semua reason memiliki prefix `DIGIPRO_` supaya tidak ambigu dengan reason IAK/Pitu.
 * =====================================================================================
 */

export type InquiryProvider = "PITUCODE" | "DIGIPRO";

export const DEFAULT_DIGIPRO_API_URL = "https://digiprosb.api.digiswitch.id/v1/user/api/transaction";
// SKU aktif akun H2H production DigiPro SB (dari price-list pasca): PLNP.
// Kode `pln` hanya ada di test-case development; di production `pln` -> RC 16.
export const DEFAULT_DIGIPRO_PLN_CODE = "PLNP";

/**
 * Provider inquiry aktif dibaca dari env `PLN_INQUIRY_PROVIDER`.
 * Default PITUCODE; nilai selain DIGIPRO (termasuk kosong/typo) jatuh ke PITUCODE
 * agar tidak ada perubahan perilaku tanpa konfigurasi eksplisit.
 */
export function resolveInquiryProvider(value: unknown): InquiryProvider {
  return String(value ?? "").trim().toUpperCase() === "DIGIPRO" ? "DIGIPRO" : "PITUCODE";
}

export function inquiryProviderLabel(provider: InquiryProvider): "PituCode" | "DigiPro" {
  return provider === "DIGIPRO" ? "DigiPro" : "PituCode";
}

export type DigiProRcDisposition =
  | "SUCCESS"
  | "GENERIC_FAILURE"
  | "PENDING"
  | "TRANSIENT"
  | "CUSTOMER_TERMINAL"
  | "ACCOUNT_CONFIG"
  | "PAYLOAD_BUG";

export type DigiProRcInfo = {
  /** RC setelah normalisasi (string; null bila tidak ada). */
  rc: string | null;
  disposition: DigiProRcDisposition;
  /** null hanya untuk RC "00" (masih harus lolos validasi payload). */
  reason: string | null;
};

/** Alasan payload/transport yang bukan berasal langsung dari tabel RC. */
export const DIGIPRO_CLIENT_REASONS = {
  NOT_CONFIGURED: "DIGIPRO_NOT_CONFIGURED",
  NETWORK_ERROR: "DIGIPRO_NETWORK_ERROR",
  RESPONSE_MALFORMED: "DIGIPRO_RESPONSE_MALFORMED",
  AUTH_REJECTED: "DIGIPRO_AUTH_REJECTED",
  UNKNOWN_RC_PENDING: "DIGIPRO_UNKNOWN_RC_PENDING",
  PAYLOAD_INVALID: "DIGIPRO_PAYLOAD_INVALID",
  PAYLOAD_IDPEL_MISMATCH: "DIGIPRO_PAYLOAD_IDPEL_MISMATCH",
  PAYLOAD_PERIOD_INVALID: "DIGIPRO_PAYLOAD_PERIOD_INVALID",
  PAYLOAD_COUNT_MISMATCH: "DIGIPRO_PAYLOAD_COUNT_MISMATCH",
  PAYLOAD_AMOUNT_INVALID: "DIGIPRO_PAYLOAD_AMOUNT_INVALID",
  PAYMENT_EXPECTED_INVALID: "DIGIPRO_PAYMENT_EXPECTED_INVALID",
  PAYMENT_DETAIL_REQUIRED: "DIGIPRO_PAYMENT_DETAIL_REQUIRED",
  PAYMENT_PERIOD_MISMATCH: "DIGIPRO_PAYMENT_PERIOD_MISMATCH",
  PAYMENT_AMOUNT_MISMATCH: "DIGIPRO_PAYMENT_AMOUNT_MISMATCH",
  PAYMENT_STATUS_INVALID: "DIGIPRO_PAYMENT_STATUS_INVALID",
  PAYMENT_STATUS_CONTRADICTION: "DIGIPRO_PAYMENT_STATUS_CONTRADICTION",
  PAYMENT_PENDING: "DIGIPRO_PAYMENT_PENDING",
} as const;

export function normalizeDigiProRc(value: unknown): string | null {
  if (value === null || value === undefined) return null;
  if (typeof value === "number" && Number.isFinite(value) && Number.isInteger(value)) {
    // API mengirim string dua digit ("00", "02", ...), tetapi angka 0/2 dari JSON
    // tetap dinormalkan ke bentuk tabel RC.
    return value < 100 ? String(value).padStart(2, "0") : String(value);
  }
  const text = String(value).trim();
  if (!text) return null;
  if (/^\d$/.test(text)) return text.padStart(2, "0");
  return text;
}

export const DIGIPRO_RC_REASONS: Readonly<Record<string, string>> = {
  "02": "DIGIPRO_RC_02_FAILED",
  "03": "DIGIPRO_RC_03_PENDING",
  "10": "DIGIPRO_RC_10_PRODUCT_OUT_OF_SERVICE",
  "11": "DIGIPRO_RC_11_INVALID_PRICE",
  "12": "DIGIPRO_RC_12_SYSTEM_ERROR",
  "13": "DIGIPRO_RC_13_INVALID_PAYLOAD",
  "14": "DIGIPRO_RC_14_INVALID_SIGNATURE",
  "15": "DIGIPRO_RC_15_API_FAILED",
  "16": "DIGIPRO_RC_16_SKU_UNAVAILABLE",
  "17": "DIGIPRO_RC_17_INSUFFICIENT_BALANCE",
  "18": "DIGIPRO_RC_18_IP_NOT_RECOGNIZED",
  "19": "DIGIPRO_RC_19_DUPLICATE_REF_ID",
  "20": "DIGIPRO_RC_20_NUMBER_BLOCKED",
  "21": "DIGIPRO_RC_21_INVALID_NUMBER",
  "22": "DIGIPRO_RC_22_BILL_NOT_AVAILABLE",
  "23": "DIGIPRO_RC_23_MULTI_NOT_SUPPORTED",
  "24": "DIGIPRO_RC_24_TICKET_FAILED",
  "25": "DIGIPRO_RC_25_CUTOFF",
  "26": "DIGIPRO_RC_26_STOCK_EMPTY",
  "27": "DIGIPRO_RC_27_METER_LIMIT",
  "28": "DIGIPRO_RC_28_ACCOUNT_BLOCKED",
  "29": "DIGIPRO_RC_29_ACCOUNT_PRODUCT_BLOCKED",
  "30": "DIGIPRO_RC_30_DUPLICATE_TRANSACTION",
  "31": "DIGIPRO_RC_31_INVALID_NOMINAL",
  "32": "DIGIPRO_RC_32_CANCELLED",
  "99": "DIGIPRO_RC_99_PENDING",
  "310": "DIGIPRO_RC_310_MIN_NOMINAL",
  "311": "DIGIPRO_RC_311_MAX_NOMINAL",
  "312": "DIGIPRO_RC_312_MULTIPLE_NOMINAL",
};

const CUSTOMER_TERMINAL_RCS = new Set(["20", "21", "27"]);
const ACCOUNT_CONFIG_RCS = new Set(["10", "11", "14", "16", "17", "18", "28", "29"]);
const PAYLOAD_BUG_RCS = new Set(["13", "23", "31", "310", "311", "312"]);
const PENDING_RCS = new Set(["03", "99"]);
const TRANSIENT_RCS = new Set(["12", "15", "22", "24", "25", "26", "30", "32"]);

/** Klasifikasi satu RC DigiPro. RC tak dikenal = pending (sesuai dokumentasi). */
export function classifyDigiProRc(rcRaw: unknown): DigiProRcInfo {
  const rc = normalizeDigiProRc(rcRaw);
  if (rc === "00") return { rc, disposition: "SUCCESS", reason: null };
  if (!rc) {
    return { rc: null, disposition: "PENDING", reason: DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING };
  }
  const reason = DIGIPRO_RC_REASONS[rc] ?? DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING;
  if (CUSTOMER_TERMINAL_RCS.has(rc)) return { rc, disposition: "CUSTOMER_TERMINAL", reason };
  if (ACCOUNT_CONFIG_RCS.has(rc)) return { rc, disposition: "ACCOUNT_CONFIG", reason };
  if (PAYLOAD_BUG_RCS.has(rc)) return { rc, disposition: "PAYLOAD_BUG", reason };
  if (rc === "19") return { rc, disposition: "PAYLOAD_BUG", reason };
  if (PENDING_RCS.has(rc)) return { rc, disposition: "PENDING", reason };
  if (TRANSIENT_RCS.has(rc)) return { rc, disposition: "TRANSIENT", reason };
  if (rc === "02") return { rc, disposition: "GENERIC_FAILURE", reason };
  return { rc, disposition: "PENDING", reason: DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING };
}

/**
 * Alasan akun/konfigurasi: bukan kesalahan pelanggan. Engine mem-pause provider
 * dan mencatat alert agar tidak membakar kuota untuk semua baris.
 */
export const DIGIPRO_ACCOUNT_CONFIG_REASONS: readonly string[] = [
  DIGIPRO_RC_REASONS["10"],
  DIGIPRO_RC_REASONS["11"],
  DIGIPRO_RC_REASONS["14"],
  DIGIPRO_RC_REASONS["16"],
  DIGIPRO_RC_REASONS["17"],
  DIGIPRO_RC_REASONS["18"],
  DIGIPRO_RC_REASONS["28"],
  DIGIPRO_RC_REASONS["29"],
  DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED,
  DIGIPRO_CLIENT_REASONS.AUTH_REJECTED,
];

/**
 * Bug payload sistemik (RC dari request yang dibentuk engine sendiri). Fail-closed:
 * tidak pernah menulis billing; engine memberi alert/pause singkat agar operator
 * sempat rollback/verifikasi sebelum semua baris menjadi DEAD.
 */
export const DIGIPRO_SYSTEMIC_PAYLOAD_REASONS: readonly string[] = [
  DIGIPRO_RC_REASONS["13"],
  DIGIPRO_RC_REASONS["23"],
  DIGIPRO_RC_REASONS["31"],
  DIGIPRO_RC_REASONS["310"],
  DIGIPRO_RC_REASONS["311"],
  DIGIPRO_RC_REASONS["312"],
];

/**
 * RC yang menurut tabel resmi DigiPro berarti transaksi GAGAL (bukan pending):
 * 02 serta seluruh 10–32 dan 310–312. Dipakai untuk keputusan refund pembayaran
 * PPOB: hanya RC di set ini (dengan status tidak bertentangan) yang boleh
 * dianggap gagal pasti. `03`/`99` dan RC tak dikenal tetap pending.
 */
const DIGIPRO_DOCUMENTED_FAILURE_RCS = new Set<string>([
  "02",
  "10", "11", "12", "13", "14", "15", "16", "17", "18", "19",
  "20", "21", "22", "23", "24", "25", "26", "27", "28", "29",
  "30", "31", "32",
  "310", "311", "312",
]);

export function isDigiProDocumentedFailureRc(value: unknown): boolean {
  const rc = normalizeDigiProRc(value);
  return rc !== null && DIGIPRO_DOCUMENTED_FAILURE_RCS.has(rc);
}

export function isDigiProAccountConfigReason(reason: unknown): boolean {
  return typeof reason === "string" && DIGIPRO_ACCOUNT_CONFIG_REASONS.includes(reason.trim());
}

export function isDigiProSystemicPayloadReason(reason: unknown): boolean {
  return typeof reason === "string" && DIGIPRO_SYSTEMIC_PAYLOAD_REASONS.includes(reason.trim());
}
