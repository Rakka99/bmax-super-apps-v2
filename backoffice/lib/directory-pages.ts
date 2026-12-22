import type { SupabaseClient } from "@supabase/supabase-js";

export const DIRECTORY_PAGE_SIZE = 200;
export const DIRECTORY_MAX_PAGE_SIZE = 300;

export type CustomerDirectoryRow = {
  id: string;
  id_pelanggan: string | null;
  nama: string | null;
  alamat: string | null;
  tarif: string | null;
  daya: number | null;
  gardu: string | null;
  tiang: string | null;
  no_meter: string | null;
  status: string | null;
  biller_id: string | null;
  rbm_code: string | null;
};

export type BillingDirectoryRow = {
  id: string;
  period: string | null;
  status: string | null;
  category: string | null;
  amount: number | null;
  admin_bank: number | null;
  penalty: number | null;
  total_amount: number | null;
  biller_id: string | null;
  rbm_code: string | null;
  customer_idpel: string | null;
  customer_nama: string | null;
  gardu: string | null;
  tiang: string | null;
};

export type CustomerDirectoryFilters = {
  q: string;
  status: string;
  biller: string;
  rbm: string;
};

export const BILLING_CATEGORIES = ["PREVENTIF", "KOREKTIF", "IRISAN"] as const;

export type BillingCategory = (typeof BILLING_CATEGORIES)[number];

export function normalizeBillingCategory(value: string) {
  const normalized = value.trim().toUpperCase();
  return BILLING_CATEGORIES.includes(normalized as BillingCategory)
    ? (normalized as BillingCategory)
    : "";
}

export type BillingDirectoryFilters = {
  q: string;
  period: string;
  status: string;
  category: string;
  biller: string;
  rbm: string;
};

export type DirectoryPage<T> = {
  rows: T[];
  total: number | null;
  hasMore: boolean;
};

const CUSTOMER_COLUMNS =
  "id,id_pelanggan,nama,alamat,tarif,daya,gardu,tiang,no_meter,status,biller_id,rbm_code";

const BILLING_COLUMNS =
  "id,period,status,category,amount,admin_bank,penalty,total_amount,biller_id,rbm_code,customers!inner(id_pelanggan,nama,gardu,tiang)";

export function cleanDirectoryText(value: string, maxLength = 60) {
  return value
    .replace(/[%(),*\\"]/g, " ")
    .replace(/\s+/g, " ")
    .trim()
    .slice(0, maxLength);
}

function customerKeywordExpression(q: string) {
  if (!q) {
    return "";
  }

  const like = `%${q}%`;
  return [
    "id_pelanggan",
    "nama",
    "alamat",
    "no_meter",
    "biller_id",
    "rbm_code",
    "gardu",
    "tiang",
  ]
    .map((column) => `${column}.ilike.${like}`)
    .join(",");
}

export async function loadCustomerDirectoryPage(
  supabase: SupabaseClient,
  filters: CustomerDirectoryFilters,
  offset: number,
  limit: number,
): Promise<{ page: DirectoryPage<CustomerDirectoryRow>; error: string | null }> {
  const empty = { rows: [], total: 0, hasMore: false };
  const safeLimit = Math.min(
    DIRECTORY_MAX_PAGE_SIZE,
    Math.max(1, Math.trunc(limit)),
  );
  const safeOffset = Math.max(0, Math.trunc(offset));

  let request = supabase
    .from("customers")
    .select(
      CUSTOMER_COLUMNS,
      safeOffset === 0 ? { count: "exact" } : undefined,
    );

  if (filters.status === "ACTIVE" || filters.status === "INACTIVE") {
    request = request.eq("status", filters.status);
  }
  if (filters.biller) {
    request = request.eq("biller_id", filters.biller);
  }
  if (filters.rbm) {
    request = request.ilike("rbm_code", `%${filters.rbm}%`);
  }

  const keyword = customerKeywordExpression(filters.q);

  if (keyword) {
    request = request.or(keyword);
  }

  const { data, count, error } = await request
    .order("biller_id", { ascending: true })
    .order("rbm_code", { ascending: true })
    .order("nama", { ascending: true })
    .order("id", { ascending: true })
    .range(safeOffset, safeOffset + safeLimit - 1);

  if (error) {
    console.error("Gagal memuat pelanggan:", error.message);
    return { page: empty, error: "Data pelanggan belum dapat dimuat." };
  }

  const rows = (data ?? []) as CustomerDirectoryRow[];
  const total = typeof count === "number" ? count : null;

  return {
    page: {
      rows,
      total,
      hasMore:
        total !== null
          ? safeOffset + rows.length < total
          : rows.length === safeLimit,
    },
    error: null,
  };
}

function relatedCustomer(value: unknown) {
  const row =
    value && typeof value === "object"
      ? (value as Record<string, unknown>)
      : null;
  const customer = Array.isArray(row)
    ? (row[0] as Record<string, unknown> | undefined)
    : row;

  return {
    id_pelanggan:
      typeof customer?.id_pelanggan === "string"
        ? customer.id_pelanggan
        : null,
    nama: typeof customer?.nama === "string" ? customer.nama : null,
    gardu: typeof customer?.gardu === "string" ? customer.gardu : null,
    tiang: typeof customer?.tiang === "string" ? customer.tiang : null,
  };
}

export async function loadBillingDirectoryPage(
  supabase: SupabaseClient,
  filters: BillingDirectoryFilters,
  offset: number,
  limit: number,
): Promise<{ page: DirectoryPage<BillingDirectoryRow>; error: string | null }> {
  const empty = { rows: [], total: 0, hasMore: false };
  const safeLimit = Math.min(
    DIRECTORY_MAX_PAGE_SIZE,
    Math.max(1, Math.trunc(limit)),
  );
  const safeOffset = Math.max(0, Math.trunc(offset));

  let request = supabase
    .from("billings")
    .select(
      BILLING_COLUMNS,
      safeOffset === 0 ? { count: "exact" } : undefined,
    );

  if (filters.period) {
    request = request.eq("period", filters.period);
  }
  if (filters.status === "PAID" || filters.status === "UNPAID") {
    request = request.eq("status", filters.status);
  }
  if (normalizeBillingCategory(filters.category)) {
    request = request.eq("category", normalizeBillingCategory(filters.category));
  }
  if (filters.biller) {
    request = request.eq("biller_id", filters.biller);
  }
  if (filters.rbm) {
    request = request.ilike("rbm_code", `%${filters.rbm}%`);
  }

  if (filters.q) {
    const like = `%${filters.q}%`;
    request = request.or(
      `id_pelanggan.ilike.${like},nama.ilike.${like}`,
      { foreignTable: "customers" },
    );
  }

  const { data, count, error } = await request
    .order("biller_id", { ascending: true })
    .order("rbm_code", { ascending: true })
    .order("period", { ascending: false })
    .order("id", { ascending: true })
    .range(safeOffset, safeOffset + safeLimit - 1);

  if (error) {
    console.error("Gagal memuat tagihan:", error.message);
    return { page: empty, error: "Data tagihan belum dapat dimuat." };
  }

  const rows = ((data ?? []) as Array<Record<string, unknown>>).map((row) => {
    const customer = relatedCustomer(row.customers);

    return {
      id: String(row.id ?? ""),
      period: typeof row.period === "string" ? row.period : null,
      status: typeof row.status === "string" ? row.status : null,
      category: typeof row.category === "string" ? row.category : null,
      amount: typeof row.amount === "number" ? row.amount : Number(row.amount) || 0,
      admin_bank:
        typeof row.admin_bank === "number"
          ? row.admin_bank
          : Number(row.admin_bank) || 0,
      penalty:
        typeof row.penalty === "number" ? row.penalty : Number(row.penalty) || 0,
      total_amount:
        typeof row.total_amount === "number"
          ? row.total_amount
          : Number(row.total_amount) || 0,
      biller_id: typeof row.biller_id === "string" ? row.biller_id : null,
      rbm_code: typeof row.rbm_code === "string" ? row.rbm_code : null,
      customer_idpel: customer.id_pelanggan,
      customer_nama: customer.nama,
      gardu: customer.gardu,
      tiang: customer.tiang,
    } satisfies BillingDirectoryRow;
  });

  const total = typeof count === "number" ? count : null;

  return {
    page: {
      rows,
      total,
      hasMore:
        total !== null
          ? safeOffset + rows.length < total
          : rows.length === safeLimit,
    },
    error: null,
  };
}

export function billingInvoiceTotal(row: BillingDirectoryRow) {
  if (typeof row.total_amount === "number" && row.total_amount > 0) {
    return row.total_amount;
  }

  return (row.amount ?? 0) + (row.admin_bank ?? 0) + (row.penalty ?? 0);
}
