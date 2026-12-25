/**
 * Aturan PAID eksternal dari DigiPro RC 22 ("Tagihan belum tersedia").
 *
 * Pembayaran yang dilakukan DI LUAR DigiPro (mis. PLN Mobile / loket) tidak
 * dapat dicek status pembayarannya oleh API DigiPro; inquiry hanya menjawab
 * RC 22 untuk tagihan yang sudah dibayar maupun yang belum terbit. Sesuai
 * keputusan operator:
 *
 *   1x RC 22 pada billing UNPAID yang SUDAH ADA dan punya nominal lokal valid
 *   = PAID (pembayaran eksternal).
 *
 * Batas fail-closed:
 *   * hanya provider DigiPro, hanya reason RC 22;
 *   * hanya kandidat billing yang sudah ada (bukan MISSING_BILLING, bukan
 *     SEPTEMBER_UNPAID_AUDIT yang audit-only);
 *   * hanya status UNPAID dengan periode yang sama dengan target;
 *   * hanya bila nominal lokal (billings.amount) valid > 0;
 *   * TIDAK mengubah field finansial apa pun (amount/admin_bank/penalty/
 *     category/irisan_kind) dan tidak membuat baris `payments` palsu.
 *
 * Modul ini murni (tanpa Deno/DB) agar dapat diuji deterministik.
 */

import { DIGIPRO_RC_REASONS } from "../_shared/digipro-rc.ts";

export const DIGIPRO_RC22_EXTERNAL_PAID_REASON = "DIGIPRO_RC_22_EXTERNAL_PAID";

/** Hanya tipe kandidat billing yang sudah tersimpan yang boleh ditutup. */
export const RC22_EXTERNAL_PAID_CANDIDATE_TYPES = [
  "EXISTING_BILLING",
  "IMPORT_REVALIDATION",
  "HISTORICAL_UNPAID",
] as const;

export type DigiProRc22ExternalPaidInput = {
  provider?: unknown;
  reason?: unknown;
  candidateType?: unknown;
  status?: unknown;
  amount?: unknown;
  period?: unknown;
  targetPeriod?: unknown;
};

export function isDigiProRc22ExternalPaidCandidate(
  input: DigiProRc22ExternalPaidInput,
): boolean {
  const provider = String(input.provider ?? "").trim().toUpperCase();
  if (provider !== "DIGIPRO") return false;
  const reason = String(input.reason ?? "").trim();
  if (reason !== DIGIPRO_RC_REASONS["22"]) return false;
  const candidateType = String(input.candidateType ?? "").trim().toUpperCase();
  if (!(RC22_EXTERNAL_PAID_CANDIDATE_TYPES as readonly string[]).includes(candidateType)) {
    return false;
  }
  const status = String(input.status ?? "").trim().toUpperCase();
  if (status !== "UNPAID") return false;
  const period = String(input.period ?? "").trim();
  const targetPeriod = String(input.targetPeriod ?? "").trim();
  if (!period || !targetPeriod || period !== targetPeriod) return false;
  const amount = Number(input.amount);
  if (!Number.isFinite(amount) || amount <= 0) return false;
  return true;
}

/**
 * Patch minimal penutupan PAID eksternal. Sengaja hanya menyentuh status dan
 * timestamp; seluruh field finansial dipertahankan dari billing lokal.
 */
export function buildDigiProRc22ExternalPaidPatch(now: string): Record<string, unknown> {
  return {
    status: "PAID",
    synced_at: now,
    updated_at: now,
    nominal_checked_at: now,
  };
}

export function buildDigiProRc22ExternalPaidAuditMetadata(input: {
  amount?: unknown;
  period?: unknown;
  idpel?: unknown;
}): Record<string, unknown> {
  return {
    external_paid: true,
    external_paid_reason: "EXTERNAL_PAID",
    external_paid_signal: "DIGIPRO_RC_22",
    external_paid_source: "EXISTING_BILLING",
    external_paid_local_amount: Number(input.amount) || 0,
    external_paid_period: String(input.period ?? ""),
    external_paid_idpel: String(input.idpel ?? ""),
  };
}
