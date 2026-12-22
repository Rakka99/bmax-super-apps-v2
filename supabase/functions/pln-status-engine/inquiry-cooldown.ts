/**
 * Cooldown untuk baris dengan jawaban provider yang punya waktu tunggu eksplisit.
 *
 * Baris dengan alasan tetap seperti `PROVIDER_CONSOLIDATED_PERIOD` tidak berubah
 * jawabannya dalam hitungan menit, tetapi tetap terpilih ulang tiap batch (±90 dtk)
 * karena `synced_at` tidak bergerak ketika tidak ada tulisan billing. Modul ini
 * menghitung jendela cooldown dari audit terakhir sehingga baris tersebut dilewati
 * sampai cooldown habis — tanpa mengubah klasifikasi, gate periode, atau jalur tulis.
 *
 * Alasan transien (timeout, biller error, cut-off, `10 BILL IS NOT AVAILABLE`)
 * juga di-cooldown agar retry mengikuti jeda kebijakan provider, bukan setiap batch.
 */

export const DETERMINISTIC_REJECTION_REASONS = [
  "PROVIDER_CONSOLIDATED_PERIOD",
  "PROVIDER_PERIOD_UNPARSED",
  "PROVIDER_PERIOD_MISMATCH",
  "PROVIDER_AMOUNT_UNAVAILABLE",
  "PROVIDER_HTTP_200",
  // IAK response codes with explicit operational meaning. `10` is a normal
  // early-month state, not a terminal failure; it gets a long cooldown so the
  // same row is not queried every batch while waiting for the bill.
  "PROVIDER_BILL_NOT_AVAILABLE",
  "PROVIDER_BILLING_ID_BLOCKED",
  "PROVIDER_CUSTOMER_BLOCKED",
  "PROVIDER_INVALID_IDPEL",
  "PROVIDER_INQUIRY_FAILED",
  "PROVIDER_TRY_AGAIN",
  "PROVIDER_PENDING",
  "PROVIDER_DAILY_LIMIT",
  "PROVIDER_RATE_LIMIT",
  "PROVIDER_DB_CONNECTION",
  "PROVIDER_GENERAL_ERROR",
  "PROVIDER_TIMEOUT",
  "PROVIDER_BILLER_ERROR",
  "PROVIDER_PRODUCT_OUT_OF_SERVICE",
  "PROVIDER_CUT_OFF",
  "PROVIDER_MAINTENANCE",
  "PROVIDER_UNDEFINED_RESPONSE",
] as const;

export type DeterministicRejectionReason = (typeof DETERMINISTIC_REJECTION_REASONS)[number];

export const DEFAULT_REJECTION_COOLDOWN_MS: Readonly<
  Record<DeterministicRejectionReason, number>
> = {
  // Consolidated multi-month bill: jawaban provider stabil dan labelnya hanya berubah
  // saat provider menerbitkan tagihan baru; 30 menit masih menghasilkan ~146 inquiry/jam.
  PROVIDER_CONSOLIDATED_PERIOD: 6 * 60 * 60_000,
  // Label periode tidak dikenali: beri jeda lebih panjang, bukan tiap batch.
  PROVIDER_PERIOD_UNPARSED: 2 * 60 * 60_000,
  // Periode berbeda dari target: hanya berubah ketika provider berganti bulan.
  PROVIDER_PERIOD_MISMATCH: 6 * 60 * 60_000,
  // Nominal belum tersedia: bisa transient, cooldown pendek.
  PROVIDER_AMOUNT_UNAVAILABLE: 10 * 60_000,
  // HTTP 200 tanpa tagihan (umumnya rescode 42 "REQUEST PEMBAYARAN BELUM DITERIMA"):
  // status pelanggan hanya berubah setelah pembayaran, bukan dalam hitungan detik.
  PROVIDER_HTTP_200: 15 * 60_000,
  // IAK `10 BILL IS NOT AVAILABLE`: tagihan biasanya terbit beberapa hari setelah
  // awal bulan. Enam jam cukup responsif tanpa membakar kuota.
  PROVIDER_BILL_NOT_AVAILABLE: 6 * 60 * 60_000,
  // Penolakan deterministik IAK; beri jeda panjang, bukan retry tiap batch.
  PROVIDER_BILLING_ID_BLOCKED: 24 * 60 * 60_000,
  PROVIDER_CUSTOMER_BLOCKED: 24 * 60 * 60_000,
  PROVIDER_INVALID_IDPEL: 24 * 60 * 60_000,
  // Kode transien IAK: cooldown pendek agar pulih cepat setelah provider normal.
  PROVIDER_INQUIRY_FAILED: 5 * 60_000,
  PROVIDER_TRY_AGAIN: 10 * 60_000,
  PROVIDER_PENDING: 2 * 60_000,
  PROVIDER_DAILY_LIMIT: 6 * 60 * 60_000,
  PROVIDER_RATE_LIMIT: 30 * 60_000,
  PROVIDER_DB_CONNECTION: 5 * 60_000,
  PROVIDER_GENERAL_ERROR: 10 * 60_000,
  PROVIDER_TIMEOUT: 5 * 60_000,
  PROVIDER_BILLER_ERROR: 10 * 60_000,
  PROVIDER_PRODUCT_OUT_OF_SERVICE: 60 * 60_000,
  PROVIDER_CUT_OFF: 2 * 60 * 60_000,
  PROVIDER_MAINTENANCE: 30 * 60_000,
  PROVIDER_UNDEFINED_RESPONSE: 10 * 60_000,
};

export type InquiryCooldownAuditRow = {
  idpel?: unknown;
  provider_reason?: unknown;
  last_queried_at?: unknown;
};

export type InquiryCooldown = {
  until: number;
  reason: DeterministicRejectionReason;
};

export function isDeterministicRejection(
  reason: unknown,
): reason is DeterministicRejectionReason {
  return typeof reason === "string" &&
    (DETERMINISTIC_REJECTION_REASONS as readonly string[]).includes(reason.trim());
}

/** Durasi cooldown untuk satu alasan; `overrideMs` > 0 menimpa seluruh default. */
export function rejectionCooldownMs(reason: unknown, overrideMs: number | null = null): number {
  if (!isDeterministicRejection(reason)) return 0;
  if (overrideMs !== null && Number.isFinite(overrideMs) && overrideMs > 0) {
    return Math.floor(overrideMs);
  }
  return DEFAULT_REJECTION_COOLDOWN_MS[reason];
}

/**
 * Peta idpel -> cooldown aktif dari baris audit terakhir. Hanya alasan penolakan
 * deterministik yang dihitung; audit sukses atau penolakan lain tidak menghasilkan
 * cooldown sehingga klasifikasi tetap satu-satunya penentu keputusan.
 */
export function cooldownStateFromAudits(
  audits: readonly InquiryCooldownAuditRow[],
  nowMs: number,
  overrideMs: number | null = null,
): Map<string, InquiryCooldown> {
  const state = new Map<string, InquiryCooldown>();
  for (const audit of audits || []) {
    const idpel = String(audit?.idpel ?? "").trim();
    const reason = audit?.provider_reason;
    if (!idpel || !isDeterministicRejection(reason)) continue;
    const queriedAt = Date.parse(String(audit?.last_queried_at ?? ""));
    if (!Number.isFinite(queriedAt)) continue;
    const until = queriedAt + rejectionCooldownMs(reason, overrideMs);
    if (until <= nowMs) continue;
    const existing = state.get(idpel);
    if (!existing || until > existing.until) state.set(idpel, { until, reason });
  }
  return state;
}
