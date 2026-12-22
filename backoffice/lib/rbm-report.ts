import type { SupabaseClient } from "@supabase/supabase-js";
import {
  groupRbmByBiller,
  type BillerRegionReportRow,
} from "./regional-report";

export const RBM_FETCH_PAGE_SIZE = 1000;
export const RBM_FETCH_MAX = 25_000;
// Kode RBM penuh pada data operasional saat ini adalah 7 karakter. Nilai
// minimal ini hanya dipakai untuk mencoba jalur exact lebih dulu; bila tidak
// ada yang exact, pencarian tetap jatuh ke partial seperti biasa.
export const RBM_EXACT_CODE_LENGTH = 7;
// Naikkan versi ini saat semantik pemetaan RBM berubah agar cache lama tidak
// menampilkan kode yang tidak lengkap.
export const RBM_CACHE_VERSION = "wilayah-or-prefix-v1";
const RBM_CACHE_TTL_MS = 10 * 60 * 1000;

export type RbmSupabase = SupabaseClient;
export type RbmMapResult = {
  codes: Map<string, string[]>;
  truncated: boolean;
  failed: boolean;
};

type CacheEntry = {
  expiresAt: number;
  result?: RbmMapResult;
  promise?: Promise<RbmMapResult>;
};

const rbmCache = new Map<string, CacheEntry>();

function cacheResult(key: string, result: RbmMapResult) {
  rbmCache.set(key, {
    expiresAt: Date.now() + RBM_CACHE_TTL_MS,
    result,
  });
}

/** Hasil cache yang masih segar, tanpa memulai query baru. */
export function peekRbmCache(key: string): RbmMapResult | null {
  const entry = rbmCache.get(key);
  if (!entry || entry.expiresAt <= Date.now()) {
    if (entry) {
      rbmCache.delete(key);
    }
    return null;
  }
  return entry.result ?? null;
}

/**
 * Satu builder RBM per kombinasi pengguna + wilayah. Request bersamaan
 * menunggu promise yang sama sehingga 10 tab laporan tidak memicu 10 set
 * query; hasil sukses disimpan 10 menit.
 */
export async function getRbmMapCached(
  key: string,
  loader: () => Promise<RbmMapResult>,
): Promise<RbmMapResult> {
  const now = Date.now();
  const existing = rbmCache.get(key);

  if (existing && existing.expiresAt > now) {
    if (existing.result) {
      return existing.result;
    }
    if (existing.promise) {
      return existing.promise;
    }
  }

  const promise = loader()
    .then((result) => {
      if (result.failed) {
        rbmCache.delete(key);
      } else {
        cacheResult(key, result);
      }
      return result;
    })
    .catch((error) => {
      rbmCache.delete(key);
      throw error;
    });

  rbmCache.set(key, {
    expiresAt: now + RBM_CACHE_TTL_MS,
    promise,
  });

  return promise;
}

export function rbmMapToRecord(codes: Map<string, string[]>) {
  return Object.fromEntries(
    [...codes.entries()].map(([billerId, values]) => [billerId, [...values]]),
  );
}

/**
 * Memuat seluruh kode RBM per biller. Satu request PostgREST dibatasi 1.000
 * baris, jadi halaman diambil per biller secara paralel. Cakupan wilayah
 * mengikuti RPC: kolom wilayah ATAU prefix kode RBM.
 */
export async function loadRbmMap(
  supabase: RbmSupabase,
  wilayah: string,
  regionCode: string,
  billerRows: BillerRegionReportRow[],
): Promise<RbmMapResult> {
  const safeWilayah = wilayah.replace(/["\\]/g, "");
  const expression = wilayah
    ? regionCode
      ? `wilayah.eq."${safeWilayah}",rbm_code.ilike.${regionCode}%`
      : `wilayah.eq."${safeWilayah}"`
    : regionCode
      ? `rbm_code.ilike.${regionCode}%`
      : "";

  if (!expression) {
    return { codes: new Map<string, string[]>(), truncated: false, failed: false };
  }

  const jobs: Array<{ billerId: string; from: number }> = [];
  let totalCustomers = 0;

  for (const row of billerRows) {
    const count = Math.max(0, row.customerCount);
    totalCustomers += count;
    if (!row.billerId || count === 0) {
      continue;
    }

    const pageCount = Math.ceil(count / RBM_FETCH_PAGE_SIZE);
    for (let index = 0; index < pageCount; index += 1) {
      jobs.push({
        billerId: row.billerId,
        from: index * RBM_FETCH_PAGE_SIZE,
      });
    }
  }

  if (jobs.length === 0) {
    return { codes: new Map<string, string[]>(), truncated: false, failed: false };
  }

  const pages = await Promise.all(
    jobs.map(async ({ billerId, from }) => {
      const { data, error } = await supabase
        .from("customers")
        .select("biller_id,rbm_code")
        .or(expression)
        .eq("biller_id", billerId)
        .order("id", { ascending: true })
        .range(from, from + RBM_FETCH_PAGE_SIZE - 1);

      if (error) {
        console.error("Gagal memuat kode RBM laporan:", error.message);
        return null;
      }

      return (data ?? []) as Array<Record<string, unknown>>;
    }),
  );

  const records = pages.flatMap((page) => page ?? []);

  return {
    codes: groupRbmByBiller(records),
    truncated: totalCustomers > RBM_FETCH_MAX,
    failed: pages.some((page) => page === null),
  };
}

export function isExactRbmQuery(rbm: string) {
  return rbm.trim().length >= RBM_EXACT_CODE_LENGTH;
}

/**
 * Filter RBM tidak perlu memuat seluruh peta. Kode penuh dicoba dengan
 * `.eq` lebih dulu agar tetap cepat; bila tidak ada hasil exact, pencarian
 * jatuh ke partial. Jalur partial membaca halaman 1.000 baris sampai habis,
 * sehingga biller yang muncul setelah baris ke-1.000 tidak hilang.
 *
 * Cakupan wilayah tetap sama seperti pemetaan RPC: kolom wilayah ATAU prefix
 * kode RBM.
 */
export async function loadBillerIdsForRbm(
  supabase: RbmSupabase,
  rbm: string,
  wilayah: string,
  regionCode: string,
) {
  const needle = rbm.trim();
  const safeWilayah = wilayah.replace(/["\\]/g, "");
  const regionExpression = wilayah
    ? regionCode
      ? `wilayah.eq."${safeWilayah}",rbm_code.ilike.${regionCode}%`
      : `wilayah.eq."${safeWilayah}"`
    : "";

  const collect = async (exact: boolean) => {
    const ids = new Set<string>();

    // Jangan memakai satu query dengan limit 1.000: PostgREST memotong hasil
    // dan biller pada halaman berikutnya tidak pernah ikut terfilter. Halaman
    // diurutkan stabil berdasarkan id agar pagination tidak melompat/duplikat.
    for (let from = 0; ; from += RBM_FETCH_PAGE_SIZE) {
      // Bangun query baru untuk setiap halaman karena builder Supabase tidak
      // boleh dipakai ulang setelah di-await.
      let request = supabase.from("customers").select("id,biller_id");
      request = exact
        ? request.eq("rbm_code", needle)
        : request.ilike("rbm_code", `%${needle}%`);

      if (regionExpression) {
        request = request.or(regionExpression);
      }

      const { data, error } = await request
        .order("id", { ascending: true })
        .range(from, from + RBM_FETCH_PAGE_SIZE - 1);

      if (error) {
        console.error("Gagal memuat biller untuk RBM:", error.message);
        return { ids: null, failed: true as const };
      }

      const rows = (data ?? []) as Array<Record<string, unknown>>;
      for (const row of rows) {
        const billerId = String(row.biller_id ?? "").trim();
        if (billerId) {
          ids.add(billerId.toLowerCase());
        }
      }

      if (rows.length < RBM_FETCH_PAGE_SIZE) {
        return { ids, failed: false as const };
      }
    }
  };

  if (isExactRbmQuery(needle)) {
    const exact = await collect(true);
    if (exact.failed) {
      return exact;
    }
    // Exact yang menghasilkan biller dipakai apa adanya. Exact kosong berarti
    // input 7+ karakter mungkin hanya potongan kode; lanjutkan ke partial.
    if (exact.ids.size > 0) {
      return exact;
    }
  }

  return collect(false);
}
