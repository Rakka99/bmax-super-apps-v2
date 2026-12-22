import { parseProviderPeriodLabel } from "./period-guard.ts";

/**
 * Klasifikasi billing dari respons PituCode.
 *
 * Kontrak:
 *   IRISAN_MURNI  : provider mengembalikan 2 atau 3 bulan (consolidated)
 *                   dan periode terakhirnya adalah periode target.
 *   IRISAN_CARRY  : provider hanya mengembalikan periode target (1 bulan),
 *                   periode sebelumnya masih UNPAID, dan baris berstatus UNPAID.
 *   NORMAL        : selain itu, termasuk satu/dua/tiga bulan yang lebih lama
 *                   dari target dan semua baris PAID.
 *
 * Modul ini murni: tidak membaca database, jam sistem, atau jaringan. `targetCategory`
 * dihitung pemanggil dari aturan periode berjalan agar hasilnya dapat diuji deterministik.
 */
export type IrisanKind = "NORMAL" | "IRISAN_MURNI" | "IRISAN_CARRY";

export type BillingCategory = "PREVENTIF" | "KOREKTIF" | "IRISAN";

export type NormalBillingCategory = "PREVENTIF" | "KOREKTIF";

export type ProviderBillingClassification = {
  kind: IrisanKind;
  category: BillingCategory;
  months: number | null;
  providerPeriod: string | null;
};

export type ClassifyProviderBillingOptions = {
  /** Status periode tepat sebelumnya; true hanya jika UNPAID. */
  priorUnpaid?: boolean;
  /** Status respons provider untuk periode target. */
  status?: unknown;
  /** Kategori normal periode target: PREVENTIF atau KOREKTIF. */
  targetCategory?: NormalBillingCategory;
};

/**
 * Satu-satunya penentu kategori IRISAN dari respons provider.
 * Kategori tersimpan tidak pernah dipakai sebagai input (tidak ada sticky IRISAN).
 */
export function classifyProviderBilling(
  periodRaw: unknown,
  targetPeriod: string,
  opts: ClassifyProviderBillingOptions = {},
): ProviderBillingClassification {
  const periodInfo = parseProviderPeriodLabel(periodRaw);
  const months = periodInfo?.months ?? null;
  const providerPeriod = periodInfo?.period ?? null;
  const status = String(opts.status ?? "").trim().toUpperCase();
  const targetCategory: NormalBillingCategory = opts.targetCategory === "KOREKTIF"
    ? "KOREKTIF"
    : "PREVENTIF";

  // Provider consolidated adalah satu-satunya sumber IRISAN murni, tetapi
  // konsolidasi lama (periode terakhir bukan target) tidak boleh menandai
  // periode berjalan sebagai IRISAN.
  if ((months === 2 || months === 3) && providerPeriod === targetPeriod) {
    return {
      kind: "IRISAN_MURNI",
      category: "IRISAN",
      months,
      providerPeriod,
    };
  }

  const isOneMonthTarget = months === 1
    && providerPeriod === targetPeriod
    && status === "UNPAID";
  if (isOneMonthTarget && opts.priorUnpaid === true) {
    return {
      kind: "IRISAN_CARRY",
      category: targetCategory,
      months,
      providerPeriod,
    };
  }

  // Satu bulan yang menunjuk periode lebih lama adalah KOREKTIF, bukan IRISAN.
  if (months === 1 && providerPeriod && providerPeriod < targetPeriod) {
    return {
      kind: "NORMAL",
      category: "KOREKTIF",
      months,
      providerPeriod,
    };
  }

  return {
    kind: "NORMAL",
    category: targetCategory,
    months,
    providerPeriod,
  };
}
