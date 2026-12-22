export type InquiryPaymentStatus = "PAID" | "UNPAID" | "UNKNOWN";

export type InquiryBillingCandidate = {
  customerId: string;
  period: string;
  status: string;
  totalAmount: number;
  updatedAt: string | null;
};

export type InquiryCustomerRow = {
  id: string;
  idPelanggan: string;
};

export function normalizeIdpel(value: string | null | undefined) {
  return String(value ?? "").replace(/\s+/g, "").trim();
}

/**
 * Pilih billing yang paling relevan untuk satu baris audit inquiry.
 * Periode audit diutamakan; bila audit tidak membawa periode (mis. PAID_NO_AMOUNT),
 * dipakai billing terbaru milik pelanggan yang sama.
 */
export function pickInquiryBilling(
  rows: InquiryBillingCandidate[],
  period: string | null | undefined,
) {
  if (!rows.length) {
    return null;
  }

  const wanted = normalizeIdpel(period);
  const exact = wanted
    ? rows.filter((row) => normalizeIdpel(row.period) === wanted)
    : [];
  const pool = exact.length ? exact : rows;

  return [...pool].sort((left, right) => {
    const periodOrder = right.period.localeCompare(left.period);
    if (periodOrder !== 0) {
      return periodOrder;
    }

    return String(right.updatedAt ?? "").localeCompare(
      String(left.updatedAt ?? ""),
    );
  })[0] ?? null;
}

/**
 * Status pembayaran mengikuti billing terkini. Status audit hanya dipakai sebagai
 * fallback ketika billing belum/tidak terbaca (mis. baris audit lama tanpa billing).
 */
export function resolveInquiryPaymentStatus(
  billingStatus: string | null | undefined,
  auditStatus: string | null | undefined,
): InquiryPaymentStatus {
  const billing = String(billingStatus ?? "").trim().toUpperCase();

  if (billing === "PAID") {
    return "PAID";
  }

  if (billing) {
    return "UNPAID";
  }

  const audit = String(auditStatus ?? "").trim().toUpperCase();

  if (audit === "PAID" || audit === "PAID_NO_AMOUNT") {
    return "PAID";
  }

  return "UNKNOWN";
}

export function resolveInquiryAmount(
  providerAmount: number,
  billingAmount: number,
) {
  if (Number.isFinite(providerAmount) && providerAmount > 0) {
    return providerAmount;
  }

  if (Number.isFinite(billingAmount) && billingAmount > 0) {
    return billingAmount;
  }

  return 0;
}
