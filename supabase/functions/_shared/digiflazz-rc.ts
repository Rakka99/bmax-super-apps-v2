/**
 * =====================================================================================
 * DIGIFLAZZ — PEMETAAN RESPONSE CODE (RC)
 * -------------------------------------------------------------------------------------
 * Modul murni (tanpa Deno/Supabase/jaringan). Aturan utama:
 *   * HANYA rc "00" + payload tervalidasi yang boleh menjadi kandidat sukses.
 *   * rc "03" (Pending) dan "99" (DF Router Issue) diperlakukan pending.
 *   * rc "01" (Timeout) diperlakukan transient (retry), tidak pernah auto-refund.
 *   * rc tak dikenal diperlakukan pending (fail-closed).
 *   * Semua reason memiliki prefix `DIGIFLAZZ_`.
 * =====================================================================================
 */

export type InquiryProvider = "PITUCODE" | "DIGIFLAZZ";

export const DEFAULT_DIGIFLAZZ_API_URL = "https://api.digiflazz.com/v1/transaction";
export const DEFAULT_DIGIFLAZZ_INQUIRY_CODE = "INQ";
export const DEFAULT_DIGIFLAZZ_PAYMENT_CODE = "INQ";

export function resolveInquiryProvider(value: unknown): InquiryProvider {
  return String(value ?? "").trim().toUpperCase() === "DIGIFLAZZ" ? "DIGIFLAZZ" : "PITUCODE";
}

export function inquiryProviderLabel(provider: InquiryProvider): "PituCode" | "Digiflazz" {
  return provider === "DIGIFLAZZ" ? "Digiflazz" : "PituCode";
}

export type DigiflazzRcDisposition =
  | "SUCCESS"
  | "GENERIC_FAILURE"
  | "PENDING"
  | "TRANSIENT"
  | "CUSTOMER_TERMINAL"
  | "ACCOUNT_CONFIG"
  | "PAYLOAD_BUG";

export type DigiflazzRcInfo = {
  rc: string | null;
  disposition: DigiflazzRcDisposition;
  reason: string | null;
};

export const DIGIFLAZZ_CLIENT_REASONS = {
  NOT_CONFIGURED: "DIGIFLAZZ_NOT_CONFIGURED",
  NETWORK_ERROR: "DIGIFLAZZ_NETWORK_ERROR",
  RESPONSE_MALFORMED: "DIGIFLAZZ_RESPONSE_MALFORMED",
  AUTH_REJECTED: "DIGIFLAZZ_AUTH_REJECTED",
  UNKNOWN_RC_PENDING: "DIGIFLAZZ_UNKNOWN_RC_PENDING",
  PAYLOAD_INVALID: "DIGIFLAZZ_PAYLOAD_INVALID",
  PAYLOAD_IDPEL_MISMATCH: "DIGIFLAZZ_PAYLOAD_IDPEL_MISMATCH",
  PAYLOAD_PERIOD_INVALID: "DIGIFLAZZ_PAYLOAD_PERIOD_INVALID",
  PAYLOAD_COUNT_MISMATCH: "DIGIFLAZZ_PAYLOAD_COUNT_MISMATCH",
  PAYLOAD_AMOUNT_INVALID: "DIGIFLAZZ_PAYLOAD_AMOUNT_INVALID",
  PAYMENT_EXPECTED_INVALID: "DIGIFLAZZ_PAYMENT_EXPECTED_INVALID",
  PAYMENT_DETAIL_REQUIRED: "DIGIFLAZZ_PAYMENT_DETAIL_REQUIRED",
  PAYMENT_PERIOD_MISMATCH: "DIGIFLAZZ_PAYMENT_PERIOD_MISMATCH",
  PAYMENT_AMOUNT_MISMATCH: "DIGIFLAZZ_PAYMENT_AMOUNT_MISMATCH",
  PAYMENT_STATUS_INVALID: "DIGIFLAZZ_PAYMENT_STATUS_INVALID",
  PAYMENT_STATUS_CONTRADICTION: "DIGIFLAZZ_PAYMENT_STATUS_CONTRADICTION",
  PAYMENT_PENDING: "DIGIFLAZZ_PAYMENT_PENDING",
} as const;

export function normalizeDigiflazzRc(value: unknown): string | null {
  if (value === null || value === undefined) return null;
  if (typeof value === "number" && Number.isFinite(value) && Number.isInteger(value)) {
    return value < 100 ? String(value).padStart(2, "0") : String(value);
  }
  const text = String(value).trim();
  if (!text) return null;
  if (/^\d$/.test(text)) return text.padStart(2, "0");
  return text;
}

/** Alasan generik untuk RC terdokumentasi. RC "00" tidak memakai reason. */
export function digiflazzRcReason(rc: string | null): string {
  if (!rc) return DIGIFLAZZ_CLIENT_REASONS.UNKNOWN_RC_PENDING;
  return `DIGIFLAZZ_RC_${rc}`;
}

const PENDING_RCS = new Set(["03", "99"]);
const TRANSIENT_RCS = new Set(["01", "70"]);
const CUSTOMER_TERMINAL_RCS = new Set(["51", "52", "54", "57", "59", "72", "73", "84"]);
const PAYLOAD_BUG_RCS = new Set(["40", "86"]);
const ACCOUNT_CONFIG_RCS = new Set(["41", "42", "43", "44", "45", "47", "49", "56", "61", "62", "63", "64", "65", "66", "67", "68", "69", "80", "81", "82", "83", "87", "88"]);

export function classifyDigiflazzRc(rcRaw: unknown): DigiflazzRcInfo {
  const rc = normalizeDigiflazzRc(rcRaw);
  if (rc === "00") return { rc, disposition: "SUCCESS", reason: null };
  if (!rc) {
    return { rc: null, disposition: "PENDING", reason: DIGIFLAZZ_CLIENT_REASONS.UNKNOWN_RC_PENDING };
  }
  if (PENDING_RCS.has(rc)) return { rc, disposition: "PENDING", reason: digiflazzRcReason(rc) };
  if (TRANSIENT_RCS.has(rc)) return { rc, disposition: "TRANSIENT", reason: digiflazzRcReason(rc) };
  if (CUSTOMER_TERMINAL_RCS.has(rc)) return { rc, disposition: "CUSTOMER_TERMINAL", reason: digiflazzRcReason(rc) };
  if (PAYLOAD_BUG_RCS.has(rc)) return { rc, disposition: "PAYLOAD_BUG", reason: digiflazzRcReason(rc) };
  if (ACCOUNT_CONFIG_RCS.has(rc)) return { rc, disposition: "ACCOUNT_CONFIG", reason: digiflazzRcReason(rc) };
  if (isDigiflazzDocumentedFailureRc(rc)) {
    return { rc, disposition: "GENERIC_FAILURE", reason: digiflazzRcReason(rc) };
  }
  // RC tak dikenal diperlakukan pending (fail-closed).
  return { rc, disposition: "PENDING", reason: DIGIFLAZZ_CLIENT_REASONS.UNKNOWN_RC_PENDING };
}

/** RC yang terdokumentasi sebagai Gagal (bukan pending). */
const DOCUMENTED_FAILURE_RCS = new Set<string>([
  "01", "02",
  "40", "41", "42", "43", "44", "45", "47", "49",
  "50", "51", "52", "53", "54", "55", "56", "57", "58", "59",
  "60", "61", "62", "63", "64", "65", "66", "67", "68", "69",
  "70", "71", "72", "73", "74",
  "80", "81", "82", "83", "84", "85", "86", "87", "88",
]);

export function isDigiflazzDocumentedFailureRc(value: unknown): boolean {
  const rc = normalizeDigiflazzRc(value);
  return rc !== null && DOCUMENTED_FAILURE_RCS.has(rc);
}

/** RC yang aman untuk auto-refund (conclusive failure, bukan timeout/pending/ambiguous). */
const REFUNDABLE_FAILURE_RCS = new Set<string>([
  "02",
  "40", "41", "42", "43", "44", "45",
  "51", "52", "53", "54", "55", "56", "57", "58", "59",
  "60", "61", "62", "63", "64", "65", "66", "67", "68", "69",
  "71", "72", "73", "74",
  "80", "81", "82", "83", "84", "85", "86", "87", "88",
]);

export function isDigiflazzRefundableFailureRc(value: unknown): boolean {
  const rc = normalizeDigiflazzRc(value);
  return rc !== null && REFUNDABLE_FAILURE_RCS.has(rc);
}
