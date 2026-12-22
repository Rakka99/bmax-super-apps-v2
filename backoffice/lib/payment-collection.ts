export type PaymentCollectionRow = {
  biller_id?: string | null;
  total_amount?: number | string | null;
  amount?: number | string | null;
  paid_at?: string | null;
  status?: string | null;
};

export function jakartaTodayRange(now = new Date()) {
  const date = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Jakarta",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(now);
  const start = new Date(`${date}T00:00:00+07:00`);
  const end = new Date(start.getTime() + 24 * 60 * 60 * 1000);

  return { start: start.toISOString(), end: end.toISOString() };
}

export function sumTodayPaymentsByBiller(
  rows: PaymentCollectionRow[] | null | undefined,
) {
  const totals: Record<string, number> = {};

  for (const row of rows ?? []) {
    const biller = String(row.biller_id ?? "").trim();
    if (!biller) continue;

    const amount = Number(row.total_amount ?? row.amount ?? 0);
    if (!Number.isFinite(amount) || amount <= 0) continue;

    totals[biller] = (totals[biller] ?? 0) + amount;
  }

  return totals;
}

export function countTodayPaymentsByBiller(
  rows: PaymentCollectionRow[] | null | undefined,
) {
  const counts: Record<string, number> = {};

  for (const row of rows ?? []) {
    const biller = String(row.biller_id ?? "").trim();
    if (!biller) continue;

    counts[biller] = (counts[biller] ?? 0) + 1;
  }

  return counts;
}
