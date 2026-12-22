import { describe, expect, it } from "vitest";
import {
  hasMonitoringCustomerFilter,
  isUuid,
  loadMonitoringCustomerPage,
  MONITORING_CUSTOMER_MAX_PAGE_SIZE,
  sanitizeAreaName,
  type MonitoringCustomerFilters,
} from "./monitoring-customers";

const LEGACY_ULP = "c7c2bd75-43e7-418b-b999-2ef873883def";
const OTHER_ULP = "13db0839-386a-4b4c-9429-f442bbc26208";

type CustomerCall = {
  table: string;
  selectOptions: unknown;
  filters: Array<[string, string, unknown]>;
  ors: string[];
  orders: Array<[string, unknown]>;
  range: [number, number] | null;
};

function emptyFilters(): MonitoringCustomerFilters {
  return { period: "", q: "", wilayah: "", biller: "", rbm: "" };
}

function fakeClient(options?: {
  rows?: Array<Record<string, unknown>>;
  count?: number;
  error?: { message: string } | null;
  legacyId?: string | null;
  regionCode?: string | null;
}) {
  const calls: CustomerCall[] = [];
  const rows = options?.rows ?? [{ id: "customer-1" }];
  const count = options?.count ?? rows.length;
  const error = options?.error ?? null;
  const legacyId =
    options?.legacyId === undefined ? LEGACY_ULP : options.legacyId;

  const from = (table: string) => {
    const call: CustomerCall = {
      table,
      selectOptions: null,
      filters: [],
      ors: [],
      orders: [],
      range: null,
    };

    const builder = {
      select(_columns: string, selectOptions: unknown) {
        call.selectOptions = selectOptions;
        return builder;
      },
      eq(column: string, value: unknown) {
        call.filters.push(["eq", column, value]);
        return builder;
      },
      ilike(column: string, value: unknown) {
        call.filters.push(["ilike", column, value]);
        return builder;
      },
      or(expression: string) {
        call.ors.push(expression);
        return builder;
      },
      order(column: string, orderOptions: unknown) {
        call.orders.push([column, orderOptions]);
        return builder;
      },
      range(start: number, end: number) {
        call.range = [start, end];
        return builder;
      },
      maybeSingle() {
        if (table === "regions") {
          return Promise.resolve({
            data: options?.regionCode
              ? { code: options.regionCode, name: "Region" }
              : null,
            error: null,
          });
        }

        return Promise.resolve({
          data: table === "ulps" && legacyId ? { id: legacyId } : null,
          error: null,
        });
      },
      then(resolve: (value: unknown) => unknown) {
        calls.push(call);
        return Promise.resolve({
          data: table === "customers" ? rows : [],
          count:
            table === "customers" && call.selectOptions ? count : null,
          error,
        }).then(resolve);
      },
    };

    return builder;
  };

  return {
    client: { from } as never,
    calls,
  };
}

describe("filter pelanggan monitoring", () => {
  it("mendeteksi filter kosong dan kata kunci", () => {
    expect(hasMonitoringCustomerFilter(emptyFilters())).toBe(false);
    expect(
      hasMonitoringCustomerFilter({ ...emptyFilters(), period: "202612", q: "dede" }),
    ).toBe(true);
    expect(
      hasMonitoringCustomerFilter({ ...emptyFilters(), period: "202612", rbm: "SAKOTAG" }),
    ).toBe(true);
    expect(
      hasMonitoringCustomerFilter({ ...emptyFilters(), period: "202612", q: "%()*" }),
    ).toBe(true);
  });

  it("mewajibkan periode dan menganggap periode saja sebagai filter valid", () => {
    expect(
      hasMonitoringCustomerFilter({ ...emptyFilters(), period: "202612" }),
    ).toBe(true);
    expect(
      hasMonitoringCustomerFilter({ ...emptyFilters(), period: "2026-12" }),
    ).toBe(true);
    expect(
      hasMonitoringCustomerFilter({ ...emptyFilters(), period: "12" }),
    ).toBe(false);
    expect(
      hasMonitoringCustomerFilter({ ...emptyFilters(), q: "dede" }),
    ).toBe(false);
  });

  it("memuat pelanggan dengan tagihan UNPAID pada periode terpilih", async () => {
    const fake = fakeClient({ count: 69146 });
    const result = await loadMonitoringCustomerPage(
      fake.client,
      { ...emptyFilters(), period: "202612" },
      0,
      200,
    );

    expect(result.error).toBeNull();
    expect(result.page.total).toBe(69146);
    const call = fake.calls[0];
    expect(call.filters).toContainEqual(["eq", "billings.period", "202612"]);
    expect(call.filters).toContainEqual(["eq", "billings.status", "UNPAID"]);
    expect(call.selectOptions).toEqual({ count: "exact" });
    expect(call.range).toEqual([0, 199]);
  });

  it("memvalidasi UUID wilayah", () => {
    expect(isUuid(LEGACY_ULP)).toBe(true);
    expect(isUuid("semua")).toBe(false);
    expect(isUuid("")).toBe(false);
  });

  it("tidak menyentuh database bila semua filter kosong", async () => {
    const fake = fakeClient();
    const result = await loadMonitoringCustomerPage(
      fake.client,
      emptyFilters(),
      0,
      200,
    );

    expect(result.error).toBeNull();
    expect(result.page.rows).toHaveLength(0);
    expect(fake.calls).toHaveLength(0);
  });

  it("membersihkan nama wilayah operasional", () => {
    expect(sanitizeAreaName("  TANJUNGSARI - SUKASARI  ")).toBe(
      "TANJUNGSARI - SUKASARI",
    );
    expect(sanitizeAreaName('CITALI - PASIRBIRU"')).toBe(
      "CITALI - PASIRBIRU",
    );
  });

  it("memakai kolom wilayah langsung untuk area Tanjung Sari", async () => {
    const fake = fakeClient({ regionCode: null });
    const result = await loadMonitoringCustomerPage(
      fake.client,
      { ...emptyFilters(), period: "202612", wilayah: "CIKERUH" },
      0,
      200,
    );

    expect(result.error).toBeNull();
    const customerCall = fake.calls.find((call) => call.table === "customers");
    expect(customerCall?.ors[0]).toContain('wilayah.eq."CIKERUH"');
    expect(customerCall?.ors[0]).not.toContain("rbm_code.ilike");
  });

  it("memakai prefix RBM untuk area Sumedang Kota", async () => {
    const fake = fakeClient({ regionCode: "SADDR" });
    const result = await loadMonitoringCustomerPage(
      fake.client,
      { ...emptyFilters(), period: "202612", wilayah: "Jati Gede" },
      0,
      200,
    );

    expect(result.error).toBeNull();
    const customerCall = fake.calls.find((call) => call.table === "customers");
    expect(customerCall?.ors[0]).toContain(
      'or(wilayah.eq."Jati Gede",rbm_code.ilike.SADDR%)',
    );
  });

  it("menggabungkan biller, RBM, dan kata kunci dalam satu query", async () => {
    const fake = fakeClient({ count: 5 });
    const result = await loadMonitoringCustomerPage(
      fake.client,
      {
        period: "202612",
        q: "dede",
        wilayah: "",
        biller: "53511.wildan",
        rbm: "SAKOTAG",
      },
      0,
      200,
    );

    expect(result.error).toBeNull();
    expect(result.page.rows).toHaveLength(1);
    expect(result.page.total).toBe(5);
    expect(result.page.hasMore).toBe(true);

    const call = fake.calls[0];
    expect(call.filters).toContainEqual(["eq", "biller_id", "53511.wildan"]);
    expect(call.filters).toContainEqual([
      "ilike",
      "rbm_code",
      "%SAKOTAG%",
    ]);
    expect(call.ors).toHaveLength(1);
    expect(call.ors[0]).toContain("nama.ilike.%dede%");
    expect(call.ors[0]).toContain("rbm_code.ilike.%dede%");
    expect(call.range).toEqual([0, 199]);
    expect(call.selectOptions).toEqual({ count: "exact" });
  });

  it("memakai COALESCE ULP legacy agar pelanggan lama tetap tampil", async () => {
    const fake = fakeClient();
    const result = await loadMonitoringCustomerPage(
      fake.client,
      { ...emptyFilters(), period: "202612", wilayah: LEGACY_ULP },
      0,
      200,
    );

    expect(result.error).toBeNull();
    const customerCall = fake.calls.find((call) => call.table === "customers");
    expect(customerCall?.ors[0]).toContain(
      `or(ulp_id.eq.${LEGACY_ULP},ulp_id.is.null)`,
    );
  });

  it("memakai eq ULP untuk wilayah non-legacy", async () => {
    const fake = fakeClient();
    await loadMonitoringCustomerPage(
      fake.client,
      { ...emptyFilters(), period: "202612", wilayah: OTHER_ULP },
      0,
      200,
    );

    const customerCall = fake.calls.find((call) => call.table === "customers");
    expect(customerCall?.ors[0]).toContain(`ulp_id.eq.${OTHER_ULP}`);
    expect(customerCall?.ors[0]).not.toContain("ulp_id.is.null");
  });

  it("tidak meminta count pada halaman berikutnya dan menjaga batas limit", async () => {
    const fake = fakeClient({ count: 500 });
    const result = await loadMonitoringCustomerPage(
      fake.client,
      { ...emptyFilters(), period: "202612", biller: "53511.wildan" },
      200,
      MONITORING_CUSTOMER_MAX_PAGE_SIZE + 500,
    );

    expect(result.page.total).toBeNull();

    const customerCall = fake.calls.find((call) => call.table === "customers");
    expect(customerCall?.selectOptions).toBeUndefined();
    expect(customerCall?.range).toEqual([
      200,
      200 + MONITORING_CUSTOMER_MAX_PAGE_SIZE - 1,
    ]);
  });

  it("mengembalikan error yang bisa ditampilkan halaman", async () => {
    const fake = fakeClient({ error: { message: "boom" } });
    const result = await loadMonitoringCustomerPage(
      fake.client,
      { ...emptyFilters(), period: "202612", biller: "53511.wildan" },
      0,
      200,
    );

    expect(result.page.rows).toHaveLength(0);
    expect(result.error).toBe("Data pelanggan belum dapat dimuat.");
  });
});


