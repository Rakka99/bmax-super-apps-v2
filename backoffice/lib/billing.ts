import { parsePeriod } from "./periods";

export type BillingTotals = {
  period: string | null;
  billings: number;
  paid: number;
  unpaid: number;
  rptag: number;
  invoice: number;
  invoicePaid: number;
  invoiceUnpaid: number;
  rateCount: number;
  rateAmount: number;
};

function asNumber(value: unknown) {
  const number = typeof value === "number" ? value : Number(value);
  return Number.isFinite(number) ? number : 0;
}

/**
 * Hasil RPC `backoffice_billing_totals` adalah objek JSON. Nilai yang tidak tersedia
 * tidak boleh menjadi 0 yang menyesatkan; objek yang tidak cocok dikembalikan null.
 */
export function mapBillingTotals(
  raw: Record<string, unknown> | null | undefined,
): BillingTotals | null {
  if (!raw) {
    return null;
  }

  if (
    raw.rptag_period === undefined ||
    raw.invoice_period === undefined ||
    raw.collection_rate_count === undefined
  ) {
    return null;
  }

  return {
    period: parsePeriod(raw.period),
    billings: asNumber(raw.billings_period),
    paid: asNumber(raw.paid_period),
    unpaid: asNumber(raw.unpaid_period),
    rptag: asNumber(raw.rptag_period),
    invoice: asNumber(raw.invoice_period),
    invoicePaid: asNumber(raw.invoice_paid),
    invoiceUnpaid: asNumber(raw.invoice_unpaid),
    rateCount: asNumber(raw.collection_rate_count),
    rateAmount: asNumber(raw.collection_rate_amount),
  };
}
