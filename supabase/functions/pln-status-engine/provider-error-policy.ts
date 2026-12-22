/**
 * Kebijakan error respons IAK untuk `pln-status-engine`.
 *
 * Modul ini murni (tanpa Deno/Supabase) supaya keputusan retry/terminal bisa
 * diuji deterministik. Sumber kode: dokumentasi resmi IAK Postpaid Response Code.
 *
 * Prinsip:
 *   * `10 BILL IS NOT AVAILABLE` bukan error permanen. Tagihan Desember bisa
 *     terbit beberapa hari setelah awal bulan, jadi baris harus dicoba lagi
 *     dengan jeda panjang dan TIDAK boleh menjadi terminal.
 *   * `08 BILLING ID BLOCKED`, `13 CUSTOMER NUMBER BLOCKED`, dan
 *     `14 INCORRECT DESTINATION NUMBER` adalah penolakan deterministik.
 *     Mengulanginya hanya membakar kuota provider.
 *   * Kode transien (timeout, biller error, cut-off, maintenance) tetap
 *     retryable dengan jeda masing-masing.
 *   * Kode yang tidak dikenal diperlakukan terminal (fail-closed): engine tidak
 *     menulis billing dan tidak menembak provider berulang tanpa dasar.
 */

export type ProviderErrorPolicy = {
  /** Alasan yang disimpan di audit/retry queue. */
  reason: string;
  /** Boleh dicoba ulang? */
  retryable: boolean;
  /** Langsung DEAD/terminal tanpa menunggu attempt berikutnya? */
  terminal: boolean;
  /** Jeda awal sebelum retry (detik). */
  baseDelaySeconds: number;
  /** Batas atas jeda retry (detik). */
  maxDelaySeconds: number;
  /** Batas attempt; `Number.MAX_SAFE_INTEGER` berarti tidak pernah terminal. */
  maxAttempts: number;
};

const MINUTE = 60;
const HOUR = 60 * MINUTE;

/** Kebijakan per `response_code` IAK (string, tanpa padding). */
export const IAK_ERROR_POLICIES: Readonly<Record<string, ProviderErrorPolicy>> = {
  // Deterministik: IDPEL tidak valid untuk produk PLNPOSTPAID / diblokir.
  "08": {
    reason: "PROVIDER_BILLING_ID_BLOCKED",
    retryable: false,
    terminal: true,
    baseDelaySeconds: 0,
    maxDelaySeconds: 0,
    maxAttempts: 1,
  },
  // Tagihan belum terbit. Ini keadaan normal di awal bulan; jangan terminal.
  "10": {
    reason: "PROVIDER_BILL_NOT_AVAILABLE",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 6 * HOUR,
    maxDelaySeconds: 6 * HOUR,
    maxAttempts: Number.MAX_SAFE_INTEGER,
  },
  "13": {
    reason: "PROVIDER_CUSTOMER_BLOCKED",
    retryable: false,
    terminal: true,
    baseDelaySeconds: 0,
    maxDelaySeconds: 0,
    maxAttempts: 1,
  },
  "14": {
    reason: "PROVIDER_INVALID_IDPEL",
    retryable: false,
    terminal: true,
    baseDelaySeconds: 0,
    maxDelaySeconds: 0,
    maxAttempts: 1,
  },
  // Transien: ulangi dengan jeda terukur.
  "9": {
    reason: "PROVIDER_INQUIRY_FAILED",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 5 * MINUTE,
    maxDelaySeconds: 30 * MINUTE,
    maxAttempts: 12,
  },
  "33": {
    reason: "PROVIDER_TRY_AGAIN",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 10 * MINUTE,
    maxDelaySeconds: 60 * MINUTE,
    maxAttempts: 12,
  },
  "39": {
    reason: "PROVIDER_PENDING",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 2 * MINUTE,
    maxDelaySeconds: 30 * MINUTE,
    maxAttempts: 12,
  },
  "44": {
    reason: "PROVIDER_DAILY_LIMIT",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 6 * HOUR,
    maxDelaySeconds: 6 * HOUR,
    maxAttempts: 12,
  },
  "45": {
    reason: "PROVIDER_RATE_LIMIT",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 30 * MINUTE,
    maxDelaySeconds: 2 * HOUR,
    maxAttempts: 12,
  },
  "91": {
    reason: "PROVIDER_DB_CONNECTION",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 5 * MINUTE,
    maxDelaySeconds: 30 * MINUTE,
    maxAttempts: 12,
  },
  "92": {
    reason: "PROVIDER_GENERAL_ERROR",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 10 * MINUTE,
    maxDelaySeconds: 60 * MINUTE,
    maxAttempts: 12,
  },
  "103": {
    reason: "PROVIDER_TIMEOUT",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 5 * MINUTE,
    maxDelaySeconds: 30 * MINUTE,
    maxAttempts: 12,
  },
  "105": {
    reason: "PROVIDER_BILLER_ERROR",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 10 * MINUTE,
    maxDelaySeconds: 60 * MINUTE,
    maxAttempts: 12,
  },
  "106": {
    reason: "PROVIDER_PRODUCT_OUT_OF_SERVICE",
    retryable: true,
    terminal: false,
    baseDelaySeconds: HOUR,
    maxDelaySeconds: 6 * HOUR,
    maxAttempts: 12,
  },
  "109": {
    reason: "PROVIDER_CUT_OFF",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 2 * HOUR,
    maxDelaySeconds: 2 * HOUR,
    maxAttempts: 12,
  },
  "110": {
    reason: "PROVIDER_MAINTENANCE",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 30 * MINUTE,
    maxDelaySeconds: 6 * HOUR,
    maxAttempts: 12,
  },
  "201": {
    reason: "PROVIDER_UNDEFINED_RESPONSE",
    retryable: true,
    terminal: false,
    baseDelaySeconds: 10 * MINUTE,
    maxDelaySeconds: 60 * MINUTE,
    maxAttempts: 12,
  },
};

/** Kebijakan untuk satu kode IAK; `null` bila kode tidak dikenal. */
export function iakErrorPolicy(code: unknown): ProviderErrorPolicy | null {
  const key = String(code ?? "").trim();
  return key ? IAK_ERROR_POLICIES[key] ?? null : null;
}

/** Kebijakan berdasarkan alasan yang sudah dinormalisasi. */
export function providerErrorPolicy(reason: unknown): ProviderErrorPolicy | null {
  const key = String(reason ?? "").trim();
  if (!key) return null;
  for (const policy of Object.values(IAK_ERROR_POLICIES)) {
    if (policy.reason === key) return policy;
  }
  return null;
}

export function isTerminalProviderReason(reason: unknown): boolean {
  return providerErrorPolicy(reason)?.terminal === true;
}

export function isRetryableProviderReason(reason: unknown): boolean {
  return providerErrorPolicy(reason)?.retryable === true;
}

/**
 * Jeda retry eksponensial dengan batas atas kebijakan.
 * `attempt` dimulai dari 1.
 */
export function providerRetryDelaySeconds(
  policy: ProviderErrorPolicy | null,
  attempt: number,
): number {
  if (!policy || !policy.retryable) return 0;
  const safeAttempt = Number.isFinite(attempt) && attempt > 0 ? Math.floor(attempt) : 1;
  const exponential = policy.baseDelaySeconds * Math.pow(2, Math.max(0, safeAttempt - 1));
  return Math.min(policy.maxDelaySeconds, Math.max(policy.baseDelaySeconds, exponential));
}
