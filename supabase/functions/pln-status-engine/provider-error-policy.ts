/**
 * Kebijakan error respons provider inquiry untuk `pln-status-engine`.
 *
 * Modul ini murni (tanpa Deno/Supabase) supaya keputusan retry/terminal bisa
 * diuji deterministik. Sumber kode: dokumentasi resmi IAK Postpaid Response Code
 * dan DigiPro SB Response Code (RC).
 *
 * Prinsip IAK:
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
 *
 * Prinsip DigiPro (reason berprefix `DIGIPRO_`):
 *   * RC `02` adalah kegagalan generik, bukan bukti lunas.
 *   * RC `03`/`99` dan RC tak dikenal = pending (retry tanpa tulis billing).
 *   * RC `22`/`25`/`26`/`30` dan gangguan sistem = transien dengan backoff.
 *   * RC `20`/`21`/`27` = penolakan pelanggan deterministik (terminal).
 *   * RC akun/konfigurasi (`10`/`11`/`14`/`16`/`17`/`18`/`28`/`29`) dan bug
 *     payload sistemik TIDAK pernah terminal per baris: engine mem-pause
 *     provider + alert, sementara baris tetap retry agar pulih setelah operator
 *     memperbaiki akun/konfigurasi.
 */

import { DIGIPRO_CLIENT_REASONS, DIGIPRO_RC_REASONS } from "../_shared/digipro-rc.ts";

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

const digiproPolicy = (
  reason: string,
  input: Omit<ProviderErrorPolicy, "reason">,
): ProviderErrorPolicy => ({ reason, ...input });

const DIGIPRO_PENDING_POLICY = {
  retryable: true,
  terminal: false,
  baseDelaySeconds: 2 * MINUTE,
  maxDelaySeconds: 30 * MINUTE,
  maxAttempts: 12,
} as const;

const DIGIPRO_PAUSE_RETRY_POLICY = {
  retryable: true,
  terminal: false,
  baseDelaySeconds: 30 * MINUTE,
  maxDelaySeconds: 2 * HOUR,
  maxAttempts: Number.MAX_SAFE_INTEGER,
} as const;

const DIGIPRO_TRANSIENT_POLICY = {
  retryable: true,
  terminal: false,
  baseDelaySeconds: 10 * MINUTE,
  maxDelaySeconds: 60 * MINUTE,
  maxAttempts: 12,
} as const;

const DIGIPRO_CUSTOMER_TERMINAL_POLICY = {
  retryable: false,
  terminal: true,
  baseDelaySeconds: 0,
  maxDelaySeconds: 0,
  maxAttempts: 1,
} as const;

/**
 * Kebijakan per reason DigiPro (sudah dinormalisasi oleh `digipro-rc.ts` /
 * `digipro-pln-client.ts`). Semua reason berprefix `DIGIPRO_` sehingga tidak
 * bertabrakan dengan reason IAK/PituCode.
 */
export const DIGIPRO_ERROR_POLICIES: Readonly<Record<string, ProviderErrorPolicy>> = {
  [DIGIPRO_RC_REASONS["02"]]: digiproPolicy(DIGIPRO_RC_REASONS["02"], {
    retryable: true,
    terminal: false,
    baseDelaySeconds: 10 * MINUTE,
    maxDelaySeconds: 60 * MINUTE,
    maxAttempts: 12,
  }),
  [DIGIPRO_RC_REASONS["03"]]: digiproPolicy(DIGIPRO_RC_REASONS["03"], DIGIPRO_PENDING_POLICY),
  [DIGIPRO_RC_REASONS["99"]]: digiproPolicy(DIGIPRO_RC_REASONS["99"], {
    retryable: true,
    terminal: false,
    baseDelaySeconds: 5 * MINUTE,
    maxDelaySeconds: 30 * MINUTE,
    maxAttempts: 12,
  }),
  [DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING]: digiproPolicy(
    DIGIPRO_CLIENT_REASONS.UNKNOWN_RC_PENDING,
    {
      retryable: true,
      terminal: false,
      baseDelaySeconds: 5 * MINUTE,
      maxDelaySeconds: 30 * MINUTE,
      maxAttempts: 12,
    },
  ),
  // Transien: ulangi dengan jeda terukur, tidak pernah menulis billing.
  [DIGIPRO_RC_REASONS["12"]]: digiproPolicy(DIGIPRO_RC_REASONS["12"], DIGIPRO_TRANSIENT_POLICY),
  [DIGIPRO_RC_REASONS["15"]]: digiproPolicy(DIGIPRO_RC_REASONS["15"], DIGIPRO_TRANSIENT_POLICY),
  [DIGIPRO_RC_REASONS["24"]]: digiproPolicy(DIGIPRO_RC_REASONS["24"], DIGIPRO_TRANSIENT_POLICY),
  [DIGIPRO_RC_REASONS["32"]]: digiproPolicy(DIGIPRO_RC_REASONS["32"], DIGIPRO_TRANSIENT_POLICY),
  [DIGIPRO_RC_REASONS["22"]]: digiproPolicy(DIGIPRO_RC_REASONS["22"], {
    retryable: true,
    terminal: false,
    baseDelaySeconds: 6 * HOUR,
    maxDelaySeconds: 6 * HOUR,
    maxAttempts: Number.MAX_SAFE_INTEGER,
  }),
  [DIGIPRO_RC_REASONS["25"]]: digiproPolicy(DIGIPRO_RC_REASONS["25"], {
    retryable: true,
    terminal: false,
    baseDelaySeconds: 2 * HOUR,
    maxDelaySeconds: 2 * HOUR,
    maxAttempts: 12,
  }),
  [DIGIPRO_RC_REASONS["26"]]: digiproPolicy(DIGIPRO_RC_REASONS["26"], {
    retryable: true,
    terminal: false,
    baseDelaySeconds: HOUR,
    maxDelaySeconds: 6 * HOUR,
    maxAttempts: 12,
  }),
  [DIGIPRO_RC_REASONS["30"]]: digiproPolicy(DIGIPRO_RC_REASONS["30"], {
    retryable: true,
    terminal: false,
    baseDelaySeconds: 2 * MINUTE,
    maxDelaySeconds: 30 * MINUTE,
    maxAttempts: 12,
  }),
  // Ref ID tidak unik: request berikutnya selalu memakai ref_id baru.
  [DIGIPRO_RC_REASONS["19"]]: digiproPolicy(DIGIPRO_RC_REASONS["19"], {
    retryable: true,
    terminal: false,
    baseDelaySeconds: MINUTE,
    maxDelaySeconds: 10 * MINUTE,
    maxAttempts: 12,
  }),
  // Penolakan pelanggan deterministik.
  [DIGIPRO_RC_REASONS["20"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["20"],
    DIGIPRO_CUSTOMER_TERMINAL_POLICY,
  ),
  [DIGIPRO_RC_REASONS["21"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["21"],
    DIGIPRO_CUSTOMER_TERMINAL_POLICY,
  ),
  [DIGIPRO_RC_REASONS["27"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["27"],
    DIGIPRO_CUSTOMER_TERMINAL_POLICY,
  ),
  // Akun/konfigurasi: engine pause + alert; baris tidak dibunuh.
  [DIGIPRO_RC_REASONS["10"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["10"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_RC_REASONS["11"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["11"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_RC_REASONS["14"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["14"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_RC_REASONS["16"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["16"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_RC_REASONS["17"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["17"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_RC_REASONS["18"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["18"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_RC_REASONS["28"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["28"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_RC_REASONS["29"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["29"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED]: digiproPolicy(
    DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED,
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_CLIENT_REASONS.AUTH_REJECTED]: digiproPolicy(
    DIGIPRO_CLIENT_REASONS.AUTH_REJECTED,
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  // Bug payload sistemik (fail-closed, pause + alert, baris tetap hidup).
  [DIGIPRO_RC_REASONS["13"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["13"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_RC_REASONS["23"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["23"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_RC_REASONS["31"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["31"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_RC_REASONS["310"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["310"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_RC_REASONS["311"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["311"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_RC_REASONS["312"]]: digiproPolicy(
    DIGIPRO_RC_REASONS["312"],
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  [DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID]: digiproPolicy(
    DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID,
    DIGIPRO_PAUSE_RETRY_POLICY,
  ),
  // Payload respons yang salah untuk satu baris: deterministik fail-closed.
  [DIGIPRO_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH]: digiproPolicy(
    DIGIPRO_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH,
    DIGIPRO_CUSTOMER_TERMINAL_POLICY,
  ),
  [DIGIPRO_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID]: digiproPolicy(
    DIGIPRO_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID,
    DIGIPRO_CUSTOMER_TERMINAL_POLICY,
  ),
  [DIGIPRO_CLIENT_REASONS.PAYLOAD_COUNT_MISMATCH]: digiproPolicy(
    DIGIPRO_CLIENT_REASONS.PAYLOAD_COUNT_MISMATCH,
    DIGIPRO_CUSTOMER_TERMINAL_POLICY,
  ),
  [DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID]: digiproPolicy(
    DIGIPRO_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID,
    DIGIPRO_CUSTOMER_TERMINAL_POLICY,
  ),
  // Transport-level yang bisa pulih.
  [DIGIPRO_CLIENT_REASONS.NETWORK_ERROR]: digiproPolicy(
    DIGIPRO_CLIENT_REASONS.NETWORK_ERROR,
    {
      retryable: true,
      terminal: false,
      baseDelaySeconds: 5 * MINUTE,
      maxDelaySeconds: 30 * MINUTE,
      maxAttempts: 12,
    },
  ),
  [DIGIPRO_CLIENT_REASONS.RESPONSE_MALFORMED]: digiproPolicy(
    DIGIPRO_CLIENT_REASONS.RESPONSE_MALFORMED,
    {
      retryable: true,
      terminal: false,
      baseDelaySeconds: 5 * MINUTE,
      maxDelaySeconds: 30 * MINUTE,
      maxAttempts: 12,
    },
  ),
};

/** Kebijakan untuk satu kode IAK; `null` bila kode tidak dikenal. */
export function iakErrorPolicy(code: unknown): ProviderErrorPolicy | null {
  const key = String(code ?? "").trim();
  return key ? IAK_ERROR_POLICIES[key] ?? null : null;
}

/** Kebijakan berdasarkan reason DigiPro yang sudah dinormalisasi. */
export function digiproErrorPolicy(reason: unknown): ProviderErrorPolicy | null {
  const key = String(reason ?? "").trim();
  return key ? DIGIPRO_ERROR_POLICIES[key] ?? null : null;
}

/** Kebijakan berdasarkan alasan yang sudah dinormalisasi. */
export function providerErrorPolicy(reason: unknown): ProviderErrorPolicy | null {
  const key = String(reason ?? "").trim();
  if (!key) return null;
  for (const policy of Object.values(IAK_ERROR_POLICIES)) {
    if (policy.reason === key) return policy;
  }
  return DIGIPRO_ERROR_POLICIES[key] ?? null;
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
