export type BillerRanking = {
  rank: number;
  name: string;
  username: string;
  ulpName: string;
  billingCount: number;
  paidCount: number;
  unpaidCount: number;
  paymentRatePct: number;
  totalAmount: number;
  paidAmount: number;
  unpaidAmount: number;
  totalRptag: number;
  paidRptag: number;
  unpaidRptag: number;
  period: string;
};

function asNumber(value: unknown) {
  const number = typeof value === "number" ? value : Number(value);
  return Number.isFinite(number) ? number : 0;
}

function asText(value: unknown) {
  return typeof value === "string" ? value.trim() : "";
}

/**
 * RPC mengembalikan bigint/numeric sebagai number atau string. Mapping dibuat
 * toleran agar ranking tetap tampil pada respons PostgREST yang berbeda tipe.
 */
export function mapBillerRankings(raw: unknown): BillerRanking[] {
  if (!Array.isArray(raw)) {
    return [];
  }

  return raw
    .map((value, index) => {
      const row =
        value && typeof value === "object"
          ? (value as Record<string, unknown>)
          : {};
      const billingCount = asNumber(row.billing_count);
      const paidCount = asNumber(row.paid_count);
      const unpaidCount = asNumber(row.unpaid_count);
      const paymentRatePct =
        row.payment_rate_pct === undefined
          ? billingCount > 0
            ? (paidCount / billingCount) * 100
            : 0
          : asNumber(row.payment_rate_pct);

      return {
        rank: asNumber(row.rank) || index + 1,
        name: asText(row.name) || asText(row.username) || "Biller",
        username: asText(row.username),
        ulpName: asText(row.ulp_name),
        billingCount,
        paidCount,
        unpaidCount,
        paymentRatePct,
        totalAmount: asNumber(row.total_amount),
        paidAmount: asNumber(row.paid_amount),
        unpaidAmount: asNumber(row.unpaid_amount),
        totalRptag: asNumber(row.total_rptag),
        paidRptag: asNumber(row.paid_rptag),
        unpaidRptag: asNumber(row.unpaid_rptag),
        period: asText(row.period),
      };
    })
    .filter((row) => row.billingCount > 0 || row.totalAmount > 0 || row.totalRptag > 0)
    .sort((left, right) => left.rank - right.rank);
}
