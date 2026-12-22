/**
 * Guard periode PituCode untuk lane edge `pln-status-engine`.
 *
 * Modul ini sengaja murni (tanpa Deno/Supabase) dan memakai aturan yang sama
 * dengan worker BullMQ:
 *   - label ringkas `NOV26`, `NOV 26`, `NOV-26`;
 *   - label panjang `NOVEMBER 2026`, `202611`, `2026-11`, `11/2026`;
 *   - daftar/rentang seperti `OKT26,NOV26` atau `JUL 2026 - SEP 2026`;
 *   - daftar/rentang >1 bulan adalah consolidated dan TIDAK boleh menulis
 *     billing bulanan;
 *   - periode yang tidak dikenali atau tidak sama dengan periode target ditolak.
 */

export type ProviderPeriodInfo = {
  period: string;
  months: number;
  isConsolidated: boolean;
  periods: string[];
};

export type EdgePeriodGateReason =
  | "PROVIDER_PERIOD_UNPARSED"
  | "PROVIDER_CONSOLIDATED_PERIOD"
  | "PROVIDER_PERIOD_MISMATCH";

export type EdgePeriodGate = {
  period: string | null;
  months: number | null;
  reason: EdgePeriodGateReason | null;
};

const MONTH_NAME_LOOKUP: Readonly<Record<string, string>> = {
  JANUARI: "01",
  JAN: "01",
  FEBRUARI: "02",
  FEB: "02",
  MARET: "03",
  MAR: "03",
  APRIL: "04",
  APR: "04",
  MEI: "05",
  MAY: "05",
  JUNI: "06",
  JUN: "06",
  JULI: "07",
  JUL: "07",
  AGUSTUS: "08",
  AGU: "08",
  SEPTEMBER: "09",
  SEPT: "09",
  SEP: "09",
  OKTOBER: "10",
  OKT: "10",
  OCT: "10",
  NOVEMBER: "11",
  NOV: "11",
  DESEMBER: "12",
  DES: "12",
  DECEMBER: "12",
  DEC: "12",
};

const MONTH_TOKEN_PATTERN =
  "JANUARI|FEBRUARI|SEPTEMBER|NOVEMBER|DESEMBER|OKTOBER|AGUSTUS|JANUARY|FEBRUARY|OCTOBER|DECEMBER|MARCH|APRIL|JUNE|JULY|AUGUST|MARET|SEPT|OKT|NOV|DES|AGU|JAN|FEB|MAR|APR|MEI|MAY|JUN|JUL|AUG|SEP|OCT|DEC";

function periodFromParts(yearRaw: string, monthRaw: string): string | null {
  const year = yearRaw.length === 2 ? `20${yearRaw}` : yearRaw;
  const month = monthRaw.padStart(2, "0");
  const monthNumber = Number(month);
  if (!/^\d{4}$/.test(year) || monthNumber < 1 || monthNumber > 12) return null;
  return `${year}${month}`;
}

function periodsInLabelSegment(segment: string): string[] {
  const value = segment.trim();
  if (!value) return [];
  const periods: string[] = [];

  const sixDigit = value.match(/^(\d{4})(\d{2})$/);
  if (sixDigit) {
    const period = periodFromParts(sixDigit[1], sixDigit[2]);
    return period ? [period] : [];
  }

  const yearFirst = value.match(/^(\d{4})[\/.\-](\d{1,2})(?:[\/.\-]\d{1,2})?$/);
  if (yearFirst) {
    const period = periodFromParts(yearFirst[1], yearFirst[2]);
    return period ? [period] : [];
  }

  const monthFirst = value.match(/^(\d{1,2})[\/.\-](\d{4})$/);
  if (monthFirst) {
    const period = periodFromParts(monthFirst[2], monthFirst[1]);
    return period ? [period] : [];
  }

  const named = new RegExp(
    `\\b(${MONTH_TOKEN_PATTERN})(?![A-Z])[\\s\/.\\-]*(\\d{2}|\\d{4})\\b`,
    "g",
  );
  for (const match of value.matchAll(named)) {
    const month = MONTH_NAME_LOOKUP[match[1]];
    const period = month ? periodFromParts(match[2], month) : null;
    if (period) periods.push(period);
  }
  return periods;
}

function rangeSpanMonths(value: string): number | null {
  const range = value.match(
    new RegExp(
      `\\b(${MONTH_TOKEN_PATTERN})(?![A-Z])[\\s\/.\\-]*(\\d{2}|\\d{4})\\b\\s*(?:-|–|—|SAMPAI|SD)\\s*\\b(${MONTH_TOKEN_PATTERN})(?![A-Z])[\\s\/.\\-]*(\\d{2}|\\d{4})\\b`,
    ),
  );
  if (!range) return null;
  const firstMonth = MONTH_NAME_LOOKUP[range[1]];
  const lastMonth = MONTH_NAME_LOOKUP[range[3]];
  const first = firstMonth ? periodFromParts(range[2], firstMonth) : null;
  const last = lastMonth ? periodFromParts(range[4], lastMonth) : null;
  if (!first || !last) return null;
  const firstIndex = Number(first.slice(0, 4)) * 12 + Number(first.slice(4)) - 1;
  const lastIndex = Number(last.slice(0, 4)) * 12 + Number(last.slice(4)) - 1;
  const span = lastIndex - firstIndex + 1;
  return span > 0 && span <= 36 ? span : null;
}

export function parseProviderPeriodLabel(value: unknown): ProviderPeriodInfo | null {
  if (value === undefined || value === null || (typeof value === "string" && !value.trim())) {
    return null;
  }
  const raw = String(value).trim().toUpperCase();
  if (!raw) return null;

  const explicitMonths = raw.match(/\(\s*(\d+)\s*BULAN\s*\)/i);
  const withoutCount = raw.replace(/\(\s*\d+\s*BULAN\s*\)/gi, " ").trim();
  const segments = withoutCount
    .split(/[,;]+|\s+(?:DAN|&)\s+/)
    .map((segment) => segment.trim())
    .filter(Boolean);
  const periods = [...new Set(segments.flatMap(periodsInLabelSegment))].sort();
  if (periods.length === 0) return null;

  let months = explicitMonths ? Number(explicitMonths[1]) : 0;
  if (!Number.isInteger(months) || months < 1) {
    months = rangeSpanMonths(withoutCount) ?? periods.length;
  }
  months = Math.max(1, months);

  return {
    period: periods[periods.length - 1],
    months,
    isConsolidated: months > 1,
    periods,
  };
}

/**
 * Gate yang harus dipakai sebelum edge boleh menulis billing dari respons
 * provider. `reason` null berarti periode tunggal yang cocok, ATAU consolidated
 * 2/3 bulan yang bulan terakhirnya adalah periode target (diklasifikasikan
 * IRISAN_MURNI oleh `irisan-classification.ts`). Consolidated 4+ bulan atau
 * yang berakhir di periode lama tetap ditolak.
 */
export function evaluateProviderPeriod(
  periodRaw: unknown,
  targetPeriod: string,
): EdgePeriodGate {
  const info = parseProviderPeriodLabel(periodRaw);
  if (!info) {
    return { period: null, months: null, reason: "PROVIDER_PERIOD_UNPARSED" };
  }
  if (info.months > 1) {
    const allowedConsolidated =
      (info.months === 2 || info.months === 3) && info.period === targetPeriod;
    if (!allowedConsolidated) {
      return {
        period: info.period,
        months: info.months,
        reason: "PROVIDER_CONSOLIDATED_PERIOD",
      };
    }
  }
  if (info.period !== targetPeriod) {
    return {
      period: info.period,
      months: info.months,
      reason: "PROVIDER_PERIOD_MISMATCH",
    };
  }
  return { period: info.period, months: info.months, reason: null };
}

function jakartaPeriod(date = new Date()): string {
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone: "Asia/Jakarta",
    year: "numeric",
    month: "2-digit",
  }).formatToParts(date);
  const year = parts.find((part) => part.type === "year")?.value ?? "";
  const month = parts.find((part) => part.type === "month")?.value ?? "";
  return `${year}${month}`;
}

/**
 * Periode yang boleh diproses oleh lane retry queue edge: bulan berjalan
 * Asia/Jakarta. Dibuat DINAMIS supaya pergantian bulan tidak mematikan lane
 * retry (kasus 202611 -> 202612) dan PENDING periode lama tidak ditarik kembali.
 */
export const RETRY_QUEUE_PERIOD = jakartaPeriod();

export function isRetryQueuePeriod(value: unknown): boolean {
  return typeof value === "string" && value.trim() === RETRY_QUEUE_PERIOD;
}

/**
 * Defense-in-depth: buang baris yang periodenya tidak persis sama dengan
 * RETRY_QUEUE_PERIOD, termasuk bila query database mengembalikan baris lama.
 */
export function filterRetryQueueRowsByPeriod<T extends { period?: unknown }>(
  rows: readonly T[],
): T[] {
  return rows.filter((row) => isRetryQueuePeriod(row?.period));
}
