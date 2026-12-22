export type RegionReportRow = {
  wilayah: string;
  regionCode: string;
  customerCount: number;
  billingCount: number;
  paidCount: number;
  unpaidCount: number;
  totalAmount: number;
  paidAmount: number;
  unpaidAmount: number;
  billerCount: number;
  periodUsed: string;
};

export type BillerRegionReportRow = {
  wilayah: string;
  billerId: string;
  billerName: string;
  customerCount: number;
  billingCount: number;
  paidCount: number;
  unpaidCount: number;
  totalAmount: number;
  unpaidAmount: number;
  periodUsed: string;
};

export type RbmCustomerRow = {
  billerId: string;
  rbmCode: string;
};

function asNumber(value: unknown) {
  const number = typeof value === "number" ? value : Number(value);
  return Number.isFinite(number) ? number : 0;
}

function asText(value: unknown) {
  return typeof value === "string" ? value.trim() : "";
}

export function mapRegionReports(raw: unknown): RegionReportRow[] {
  if (!Array.isArray(raw)) {
    return [];
  }

  return raw
    .map((value) => {
      const row =
        value && typeof value === "object"
          ? (value as Record<string, unknown>)
          : {};

      return {
        wilayah: asText(row.wilayah),
        regionCode: asText(row.region_code),
        customerCount: asNumber(row.customer_count),
        billingCount: asNumber(row.billing_count),
        paidCount: asNumber(row.paid_count),
        unpaidCount: asNumber(row.unpaid_count),
        totalAmount: asNumber(row.total_amount),
        paidAmount: asNumber(row.paid_amount),
        unpaidAmount: asNumber(row.unpaid_amount),
        billerCount: asNumber(row.biller_count),
        periodUsed: asText(row.period_used),
      };
    })
    .filter((row) => row.wilayah !== "");
}

export function mapBillerRegionReports(raw: unknown): BillerRegionReportRow[] {
  if (!Array.isArray(raw)) {
    return [];
  }

  return raw
    .map((value) => {
      const row =
        value && typeof value === "object"
          ? (value as Record<string, unknown>)
          : {};
      const billerId = asText(row.biller_id);

      return {
        wilayah: asText(row.wilayah),
        billerId,
        billerName: asText(row.biller_name) || billerId || "Biller",
        customerCount: asNumber(row.customer_count),
        billingCount: asNumber(row.billing_count),
        paidCount: asNumber(row.paid_count),
        unpaidCount: asNumber(row.unpaid_count),
        totalAmount: asNumber(row.total_amount),
        unpaidAmount: asNumber(row.unpaid_amount),
        periodUsed: asText(row.period_used),
      };
    })
    .filter((row) => row.wilayah !== "" || row.billerId !== "");
}

export function sumRegionReports(rows: RegionReportRow[]) {
  return rows.reduce(
    (total, row) => ({
      customers: total.customers + row.customerCount,
      billings: total.billings + row.billingCount,
      paid: total.paid + row.paidCount,
      unpaid: total.unpaid + row.unpaidCount,
      amount: total.amount + row.totalAmount,
      unpaidAmount: total.unpaidAmount + row.unpaidAmount,
    }),
    {
      customers: 0,
      billings: 0,
      paid: 0,
      unpaid: 0,
      amount: 0,
      unpaidAmount: 0,
    },
  );
}

export function sumBillerRegionReports(rows: BillerRegionReportRow[]) {
  return rows.reduce(
    (total, row) => ({
      customers: total.customers + row.customerCount,
      billings: total.billings + row.billingCount,
      paid: total.paid + row.paidCount,
      unpaid: total.unpaid + row.unpaidCount,
      amount: total.amount + row.totalAmount,
      unpaidAmount: total.unpaidAmount + row.unpaidAmount,
    }),
    {
      customers: 0,
      billings: 0,
      paid: 0,
      unpaid: 0,
      amount: 0,
      unpaidAmount: 0,
    },
  );
}

/**
 * Mengelompokkan kode RBM per biller dari baris pelanggan yang sudah terscope.
 * Dipakai untuk kolom RBM dan filter biller; tidak mengubah agregat tagihan.
 */
export function groupRbmByBiller(raw: unknown) {
  const grouped = new Map<string, string[]>();

  if (!Array.isArray(raw)) {
    return grouped;
  }

  for (const value of raw) {
    if (!value || typeof value !== "object") {
      continue;
    }

    const row = value as Record<string, unknown>;
    const billerId = asText(row.biller_id);
    const rbmCode = asText(row.rbm_code);

    if (!billerId || !rbmCode) {
      continue;
    }

    const key = billerId.toLowerCase();
    const codes = grouped.get(key) ?? [];
    if (!codes.some((code) => code.toLowerCase() === rbmCode.toLowerCase())) {
      codes.push(rbmCode);
    }
    grouped.set(key, codes);
  }

  for (const codes of grouped.values()) {
    codes.sort((left, right) => left.localeCompare(right, "id-ID"));
  }

  return grouped;
}

export function rbmCodesForBiller(
  grouped: Map<string, string[]>,
  billerId: string,
) {
  return grouped.get(billerId.trim().toLowerCase()) ?? [];
}

export function hasMatchingRbm(codes: string[], filter: string) {
  const needle = filter.trim().toLowerCase();
  if (!needle) {
    return true;
  }

  return codes.some((code) => code.toLowerCase().includes(needle));
}
