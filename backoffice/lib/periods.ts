export const MONTH_LONG = [
  "Januari",
  "Februari",
  "Maret",
  "April",
  "Mei",
  "Juni",
  "Juli",
  "Agustus",
  "September",
  "Oktober",
  "November",
  "Desember",
];

export function currentPeriodValue() {
  const parts = new Intl.DateTimeFormat("en-CA", {
    year: "numeric",
    month: "2-digit",
    timeZone: "Asia/Jakarta",
  }).formatToParts(new Date());
  const year = parts.find((part) => part.type === "year")?.value ?? "";
  const month = parts.find((part) => part.type === "month")?.value ?? "";
  return `${year}${month}`;
}

export function parsePeriod(value: unknown) {
  if (typeof value !== "string" || !/^\d{6}$/.test(value)) {
    return null;
  }

  const month = Number(value.slice(4, 6));
  return month >= 1 && month <= 12 ? value : null;
}

export function shiftPeriod(period: string, months: number) {
  let year = Number(period.slice(0, 4));
  let month = Number(period.slice(4, 6)) + months;

  while (month < 1) {
    month += 12;
    year -= 1;
  }

  while (month > 12) {
    month -= 12;
    year += 1;
  }

  return `${String(year).padStart(4, "0")}${String(month).padStart(2, "0")}`;
}

export function lastPeriods(endPeriod: string, count: number) {
  return Array.from({ length: count }, (_, index) =>
    shiftPeriod(endPeriod, index - (count - 1)),
  );
}

export function periodLabel(period: string | null | undefined) {
  if (!period || !parsePeriod(period)) {
    return "—";
  }

  const month = Number(period.slice(4, 6));
  return `${MONTH_LONG[month - 1]} ${period.slice(0, 4)}`;
}

export function toMonthInput(period: string | null | undefined) {
  if (!period) {
    return "";
  }

  return `${period.slice(0, 4)}-${period.slice(4, 6)}`;
}
