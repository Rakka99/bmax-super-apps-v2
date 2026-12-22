import type { SupabaseClient } from "@supabase/supabase-js";

export const MONITORING_CUSTOMER_COLUMNS =
  "id,id_pelanggan,nama,alamat,tarif,daya,no_meter,no_hp,status,biller_id,rbm_code,wilayah,billings!inner(period,status)";

export const MONITORING_CUSTOMER_PAGE_SIZE = 200;

/** Batas aman jumlah baris yang boleh diminta sekali jalan oleh endpoint. */
export const MONITORING_CUSTOMER_MAX_PAGE_SIZE = 300;

export type MonitoringCustomerRow = {
  id: string;
  id_pelanggan: string | null;
  nama: string | null;
  alamat: string | null;
  tarif: string | null;
  daya: number | null;
  no_meter: string | null;
  no_hp: string | null;
  status: string | null;
  biller_id: string | null;
  rbm_code: string | null;
  wilayah: string | null;
};

export type MonitoringCustomerFilters = {
  period: string;
  q: string;
  wilayah: string;
  biller: string;
  rbm: string;
};

export type MonitoringCustomerPage = {
  rows: MonitoringCustomerRow[];
  total: number | null;
  hasMore: boolean;
};

const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function isUuid(value: string) {
  return UUID_PATTERN.test(value);
}

export function sanitizeKeyword(value: string) {
  return value
    .replace(/[%(),*\\"]/g, " ")
    .replace(/\s+/g, " ")
    .trim();
}

export function sanitizeAreaName(value: string) {
  return value
    .replace(/[%(),*\\"]/g, " ")
    .replace(/\s+/g, " ")
    .trim()
    .slice(0, 80);
}

export function sanitizePeriod(value: string) {
  const digits = value.replace(/\D/g, "").slice(0, 6);
  return /^\d{6}$/.test(digits) ? digits : "";
}

export function hasMonitoringCustomerFilter(
  filters: MonitoringCustomerFilters,
) {
  // Periode wajib ada: daftar ini hanya memuat pelanggan yang masih punya
  // tagihan UNPAID pada periode tersebut. Filter lain bersifat opsional.
  return Boolean(sanitizePeriod(filters.period));
}

/**
 * ULP Sumedang Kota adalah ULP legacy: sebagian besar pelanggannya tidak
 * menyimpan ulp_id sehingga RLS memakai `ulp_legacy_id()`. Filter wilayah
 * harus meniru COALESCE yang sama agar pelanggan lama tidak hilang.
 */
const LEGACY_ULP_CODE = "SUMEDANG-KOTA";
let legacyUlpCache: { id: string | null; expiresAt: number } | null = null;
const regionCodeCache = new Map<
  string,
  { code: string | null; expiresAt: number }
>();

async function legacyUlpId(supabase: SupabaseClient) {
  if (legacyUlpCache && legacyUlpCache.expiresAt > Date.now()) {
    return legacyUlpCache.id;
  }

  const { data, error } = await supabase
    .from("ulps")
    .select("id,code")
    .eq("code", LEGACY_ULP_CODE)
    .maybeSingle();

  if (error) {
    console.error("Gagal menentukan ULP legacy:", error.message);
    return null;
  }

  const id = typeof data?.id === "string" ? data.id : null;
  legacyUlpCache = { id, expiresAt: Date.now() + 5 * 60 * 1000 };
  return id;
}

/**
 * Wilayah Sumedang Kota disimpan sebagai region dan dipetakan lewat prefix
 * RBM; wilayah Tanjung Sari disimpan langsung pada customers.wilayah.
 */
async function regionCodeFor(supabase: SupabaseClient, name: string) {
  const key = name.trim().toLowerCase();
  const cached = regionCodeCache.get(key);

  if (cached && cached.expiresAt > Date.now()) {
    return cached.code;
  }

  const { data, error } = await supabase
    .from("regions")
    .select("name,code")
    .eq("name", name)
    .maybeSingle();

  if (error) {
    console.error("Gagal memetakan wilayah ke kode RBM:", error.message);
    return null;
  }

  const code =
    typeof data?.code === "string" && data.code.trim()
      ? data.code.trim()
      : null;
  regionCodeCache.set(key, {
    code,
    expiresAt: Date.now() + 5 * 60 * 1000,
  });
  return code;
}

function keywordExpression(q: string) {
  const safe = sanitizeKeyword(q);

  if (!safe) {
    return "";
  }

  const like = `%${safe}%`;
  return ["id_pelanggan", "nama", "alamat", "no_meter", "no_hp", "biller_id", "rbm_code"]
    .map((column) => `${column}.ilike.${like}`)
    .join(",");
}

/**
 * Satu halaman daftar pelanggan monitoring. Pemanggil bertanggung jawab
 * memastikan minimal satu filter terisi; tanpa filter, query akan menyentuh
 * seluruh 200 ribu pelanggan.
 */
export async function loadMonitoringCustomerPage(
  supabase: SupabaseClient,
  filters: MonitoringCustomerFilters,
  offset: number,
  limit: number,
): Promise<{ page: MonitoringCustomerPage; error: string | null }> {
  const empty: MonitoringCustomerPage = {
    rows: [],
    total: 0,
    hasMore: false,
  };

  // Normalisasi di sini agar pemanggil baru tidak bisa mengirim filter
  // setengah valid yang berubah menjadi query tanpa filter sama sekali.
  const safeFilters: MonitoringCustomerFilters = {
    period: sanitizePeriod(filters.period),
    q: sanitizeKeyword(filters.q),
    wilayah: sanitizeAreaName(filters.wilayah),
    biller: filters.biller.trim(),
    rbm: filters.rbm.trim(),
  };

  if (!hasMonitoringCustomerFilter(safeFilters)) {
    return { page: empty, error: null };
  }

  const safeLimit = Math.min(
    MONITORING_CUSTOMER_MAX_PAGE_SIZE,
    Math.max(1, Math.trunc(limit)),
  );
  const safeOffset = Math.max(0, Math.trunc(offset));

  let request = supabase
    .from("customers")
    .select(
      MONITORING_CUSTOMER_COLUMNS,
      safeOffset === 0 ? { count: "exact" } : undefined,
    )
    .eq("billings.period", safeFilters.period)
    .eq("billings.status", "UNPAID");

  if (safeFilters.biller) {
    request = request.eq("biller_id", safeFilters.biller);
  }

  if (safeFilters.rbm) {
    request = request.ilike("rbm_code", `%${safeFilters.rbm}%`);
  }

  const scopedClauses: string[] = [];

  if (safeFilters.wilayah) {
    if (isUuid(safeFilters.wilayah)) {
      // Kompatibilitas tautan lama yang mengirim ID ULP.
      const legacy = await legacyUlpId(supabase);

      if (legacy && safeFilters.wilayah === legacy) {
        scopedClauses.push(
          `or(ulp_id.eq.${safeFilters.wilayah},ulp_id.is.null)`,
        );
      } else {
        scopedClauses.push(`ulp_id.eq.${safeFilters.wilayah}`);
      }
    } else {
      const regionCode = await regionCodeFor(supabase, safeFilters.wilayah);
      const safeCode = regionCode?.replace(/[^A-Za-z0-9_-]/g, "");

      if (safeCode) {
        scopedClauses.push(
          `or(wilayah.eq."${safeFilters.wilayah}",rbm_code.ilike.${safeCode}%)`,
        );
      } else {
        scopedClauses.push(`wilayah.eq."${safeFilters.wilayah}"`);
      }
    }
  }

  const keyword = safeFilters.q
    ? keywordExpression(safeFilters.q)
    : "";

  if (keyword) {
    scopedClauses.push(`or(${keyword})`);
  }

  if (scopedClauses.length > 0) {
    request = request.or(`and(${scopedClauses.join(",")})`);
  }

  const { data, count, error } = await request
    .order("nama", { ascending: true })
    .order("id", { ascending: true })
    .range(safeOffset, safeOffset + safeLimit - 1);

  if (error) {
    console.error("Gagal memuat pelanggan monitoring:", error.message);
    return { page: empty, error: "Data pelanggan belum dapat dimuat." };
  }

  const rows = (data ?? []) as MonitoringCustomerRow[];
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
