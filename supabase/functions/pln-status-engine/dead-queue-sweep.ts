/**
 * Aturan bantu untuk sapuan `pitu_sync_retry_queue` berstatus DEAD.
 *
 * Modul ini murni (tanpa Deno/Supabase) supaya keputusan health gate bisa
 * diuji tanpa database. Penulisan queue tetap dilakukan oleh RPC
 * `sweep_dead_retry_queue` agar kedua aksi berjalan atomik.
 */

/**
 * Hanya kegagalan transport/upstream yang boleh dipulihkan otomatis.
 * Penolakan deterministik (consolidated, irisan, HTTP 200 rescode 42, mismatch)
 * sengaja tidak masuk daftar: mengulanginya hanya menghasilkan jawaban yang sama.
 */
export const TRANSIENT_DEAD_ERROR_TYPES = [
  "PROVIDER_HTTP_429",
  "HTTP_429",
  "PROVIDER_HTTP_500",
  "PROVIDER_HTTP_502",
  "PROVIDER_HTTP_503",
  "PROVIDER_HTTP_504",
  "PROVIDER_HTTP_520",
  "HTTP_5XX",
  "HTTP_520",
  "REQUEST_TIMEOUT",
  "PROVIDER_TIMEOUT",
  "DIGIPRO_NETWORK_ERROR",
  "DIGIPRO_RESPONSE_MALFORMED",
] as const;

export function isTransientDeadError(value: unknown): boolean {
  if (typeof value !== "string") return false;
  return (TRANSIENT_DEAD_ERROR_TYPES as readonly string[]).includes(value.trim());
}

export type ProviderHealth = {
  healthy: boolean;
  reason:
    | "HEALTHY"
    | "NO_RECENT_JOB"
    | "RECENT_429"
    | "RECENT_TIMEOUTS"
    | "RECENT_5XX"
    | "HIGH_ERROR_RATE"
    | "LOW_SUCCESS_RATIO";
};

const HEALTH_LOOKBACK_MS = 30 * 60_000;

function count(value: unknown): number {
  const n = Number(value);
  return Number.isFinite(n) && n > 0 ? n : 0;
}

/**
 * Menilai kesehatan provider dari job terakhir yang sudah selesai.
 * Job lama (>30 menit) dianggap tidak relevan supaya cooldown lama tidak
 * memblokir pemulihan setelah provider kembali normal.
 */
export function providerHealthFromJobMetadata(
  metadata: unknown,
  completedAt: unknown,
  nowMs: number,
  lookbackMs = HEALTH_LOOKBACK_MS,
): ProviderHealth {
  const completedMs = Date.parse(String(completedAt ?? ""));
  if (!Number.isFinite(completedMs) || nowMs - completedMs > lookbackMs) {
    return { healthy: true, reason: "NO_RECENT_JOB" };
  }
  if (!metadata || typeof metadata !== "object") {
    return { healthy: true, reason: "NO_RECENT_JOB" };
  }

  const meta = metadata as Record<string, unknown>;
  const outcomes = (meta.provider_outcomes && typeof meta.provider_outcomes === "object")
    ? meta.provider_outcomes as Record<string, unknown>
    : {};
  const retry429 = count(meta.retry_429);
  const timeouts = count(meta.timeouts);
  const http429 = count(outcomes.http429);
  const http5xx = count(outcomes.http5xx);
  const timeoutOutcomes = count(outcomes.timeout);
  const success = count(outcomes.success);
  const otherError = count(outcomes.otherError);
  const processed = count(meta.processed);
  const errors = count(meta.errors);
  const completed = success + timeoutOutcomes + http429 + http5xx + otherError;

  if (retry429 > 0 || http429 > 0) {
    return { healthy: false, reason: "RECENT_429" };
  }
  // Satu timeout di batch kecil bukan degradasi; tiga kegagalan baru dianggap
  // cukup untuk menahan requeue satu putaran.
  if (timeouts >= 3 || timeoutOutcomes >= 3) {
    return { healthy: false, reason: "RECENT_TIMEOUTS" };
  }
  if (http5xx >= 3) {
    return { healthy: false, reason: "RECENT_5XX" };
  }
  if (processed >= 5 && errors / processed >= 0.35) {
    return { healthy: false, reason: "HIGH_ERROR_RATE" };
  }
  if (completed >= 5 && success / completed < 0.5) {
    return { healthy: false, reason: "LOW_SUCCESS_RATIO" };
  }
  return { healthy: true, reason: "HEALTHY" };
}
