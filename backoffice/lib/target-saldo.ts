/**
 * Formula target saldo yang sama dengan dashboard Android.
 *
 * Saldo awal = total RPTAG periode; saldo berjalan = RPTAG yang masih UNPAID.
 * Rasio residual adalah kebijakan target, bukan pembagian tanggal biasa.
 */

import type { BillerRanking } from "./biller-ranking";

export const SALDO_MILESTONES = [
  {
    id: "tgl20",
    shortLabel: "Tgl 20",
    title: "Pencapaian tanggal 20",
    dayOfMonth: 20,
    residualRate: 0.197419713,
  },
  {
    id: "tgl25",
    shortLabel: "Tgl 25",
    title: "Pencapaian tanggal 25",
    dayOfMonth: 25,
    residualRate: 0.15041502,
  },
  {
    id: "akhir",
    shortLabel: "Akhir bln",
    title: "Pencapaian akhir bulan",
    dayOfMonth: null,
    residualRate: 0.005076507,
  },
] as const;

export type SaldoMilestoneId = (typeof SALDO_MILESTONES)[number]["id"];
export type SaldoMilestone = (typeof SALDO_MILESTONES)[number];

export type SaldoTargetInput = {
  id: string;
  name: string;
  rank: number;
  billingCount: number;
  /** Total RPTAG periode = saldo awal. */
  saldoAwal: number;
  /** RPTAG yang masih belum dibayar = saldo berjalan. */
  saldoBerjalan: number;
};

export type SaldoTargetResult = {
  input: SaldoTargetInput;
  targetSaldo: number;
  sisaKeTarget: number;
  progressPct: number;
};

export type SaldoTargetSummary = {
  saldoAwal: number;
  saldoBerjalan: number;
  targetSaldo: number;
  sisaKeTarget: number;
  progressPct: number;
};

export function saldoMilestone(id: SaldoMilestoneId) {
  return SALDO_MILESTONES.find((milestone) => milestone.id === id) ?? SALDO_MILESTONES[0];
}

/** Milestone paling relevan hari ini; tanggal 20/25 tetap menjadi batas. */
export function defaultSaldoMilestone(dayOfMonth: number): SaldoMilestoneId {
  if (dayOfMonth <= 20) {
    return "tgl20";
  }

  if (dayOfMonth <= 25) {
    return "tgl25";
  }

  return "akhir";
}

export function targetSaldoFor(saldoAwal: number, milestone: SaldoMilestone) {
  if (saldoAwal <= 0) {
    return 0;
  }

  return Math.min(
    saldoAwal,
    Math.max(0, Math.round(saldoAwal * milestone.residualRate)),
  );
}

export function calculateSaldoTarget(
  input: SaldoTargetInput,
  milestone: SaldoMilestone,
): SaldoTargetResult {
  const targetSaldo = targetSaldoFor(input.saldoAwal, milestone);
  const reductionTarget = Math.max(0, input.saldoAwal - targetSaldo);
  const achieved = Math.max(0, input.saldoAwal - input.saldoBerjalan);
  const progressPct =
    reductionTarget > 0 ? (achieved / reductionTarget) * 100 : 0;

  return {
    input,
    targetSaldo,
    sisaKeTarget: input.saldoBerjalan - targetSaldo,
    progressPct,
  };
}

export function calculateSaldoTargets(
  inputs: SaldoTargetInput[],
  milestone: SaldoMilestone,
) {
  return inputs.map((input) => calculateSaldoTarget(input, milestone));
}

export type RankingSaldoSource = Pick<
  BillerRanking,
  | "name"
  | "username"
  | "rank"
  | "billingCount"
  | "totalAmount"
  | "paidAmount"
  | "unpaidAmount"
  | "totalRptag"
  | "unpaidRptag"
>;

/**
 * Sumber utama adalah RPTAG; bila kosong, pakai nominal invoice, lalu
 * paid + unpaid. Baris tanpa nominal tidak masuk ke perhitungan target.
 */
export function saldoTargetInputFromRanking(
  row: RankingSaldoSource,
): SaldoTargetInput | null {
  const saldoAwal =
    row.totalRptag > 0
      ? row.totalRptag
      : row.totalAmount > 0
        ? row.totalAmount
        : row.paidAmount + row.unpaidAmount;

  if (saldoAwal <= 0) {
    return null;
  }

  const saldoBerjalan =
    row.totalRptag > 0
      ? row.unpaidRptag
      : row.unpaidAmount > 0
        ? row.unpaidAmount
        : Math.max(0, saldoAwal - row.paidAmount);

  return {
    id: row.username || row.name,
    name: row.name,
    rank: row.rank,
    billingCount: row.billingCount,
    saldoAwal,
    saldoBerjalan: Math.max(0, saldoBerjalan),
  };
}

/**
 * Total dihitung dari jumlah baris agar pembulatan target per petugas tetap
 * konsisten dengan laporan Android.
 */
export function summarizeSaldoTargets(
  rows: SaldoTargetResult[],
): SaldoTargetSummary | null {
  if (rows.length === 0) {
    return null;
  }

  const saldoAwal = rows.reduce((total, row) => total + row.input.saldoAwal, 0);
  const saldoBerjalan = rows.reduce(
    (total, row) => total + row.input.saldoBerjalan,
    0,
  );
  const targetSaldo = rows.reduce((total, row) => total + row.targetSaldo, 0);
  const reductionTarget = Math.max(0, saldoAwal - targetSaldo);
  const achieved = Math.max(0, saldoAwal - saldoBerjalan);
  const progressPct =
    reductionTarget > 0 ? (achieved / reductionTarget) * 100 : 0;

  return {
    saldoAwal,
    saldoBerjalan,
    targetSaldo,
    sisaKeTarget: saldoBerjalan - targetSaldo,
    progressPct,
  };
}

export function targetDateLabel(id: SaldoMilestoneId, period: string) {
  if (!/^\d{6}$/.test(period)) {
    return "—";
  }

  const milestone = saldoMilestone(id);
  const year = Number(period.slice(0, 4));
  const month = Number(period.slice(4, 6));
  const lastDay = new Date(Date.UTC(year, month, 0)).getUTCDate();
  const day = milestone.dayOfMonth ?? lastDay;

  return new Intl.DateTimeFormat("id-ID", {
    day: "numeric",
    month: "short",
    year: "numeric",
    timeZone: "UTC",
  }).format(new Date(Date.UTC(year, month - 1, day)));
}
