import { describe, expect, it } from "vitest";
import {
  isExactRbmQuery,
  loadBillerIdsForRbm,
  loadRbmMap,
  type RbmSupabase,
} from "./rbm-report";
import type { BillerRegionReportRow } from "./regional-report";

type CustomerFixture = {
  biller_id: string;
  rbm_code: string;
  wilayah: string | null;
};

const WILAYAH = "Sekarwangi";
const REGION_CODE = "SASSW";
const BILLER_ID = "53511.regression";

/**
 * Kasus regresi: pelanggan cocok lewat kolom `wilayah` walaupun kode RBM-nya
 * TIDAK berprefix kode wilayah. Pemetaan RPC dan laporan harus tetap
 * memasukkannya, baik saat kode RBM ditampilkan maupun saat filter RBM dipakai.
 */
const CUSTOMERS: CustomerFixture[] = [
  {
    biller_id: BILLER_ID,
    rbm_code: "OTHER123",
    wilayah: WILAYAH,
  },
  {
    biller_id: BILLER_ID,
    rbm_code: "SASSWEA",
    wilayah: null,
  },
  {
    biller_id: "53511.outside",
    rbm_code: "ZULU999",
    wilayah: null,
  },
];

function billerRow(overrides: Partial<BillerRegionReportRow> = {}) {
  return {
    wilayah: WILAYAH,
    billerId: BILLER_ID,
    billerName: "Biller Regression",
    customerCount: 2,
    billingCount: 2,
    paidCount: 1,
    unpaidCount: 1,
    totalAmount: 100_000,
    unpaidAmount: 50_000,
    periodUsed: "202611",
    ...overrides,
  } satisfies BillerRegionReportRow;
}

function parseOrExpression(expression: string) {
  return expression.split(",").map((part) => part.trim());
}

function matchesExpression(row: CustomerFixture, expression: string) {
  return parseOrExpression(expression).some((part) => {
    const wilayah = part.match(/^wilayah\.eq\."(.*)"$/);
    if (wilayah) {
      return row.wilayah === wilayah[1];
    }

    const rbm = part.match(/^rbm_code\.ilike\.(.*)$/);
    if (rbm) {
      const prefix = rbm[1].replace(/%$/, "").toLowerCase();
      return row.rbm_code.toLowerCase().startsWith(prefix);
    }

    return false;
  });
}

/**
 * Supabase palsu yang meniru bentuk query yang dipakai laporan:
 *   - select("biller_id,rbm_code").or(scope).eq("biller_id", ...).range(...)
 *   - select("id,biller_id").eq/ilike("rbm_code", ...).or(scope).range(...)
 *
 * Ini bukan tiruan PostgREST lengkap; tujuannya memastikan query produksi
 * mengirim OR wilayah+prefix dan hasilnya tidak membuang pelanggan yang cocok
 * lewat kolom wilayah saja.
 */
function fakeSupabase(customers: CustomerFixture[]) {
  const expressions: string[] = [];
  const ranges: Array<{ from: number; to: number }> = [];
  const rbmFilters: Array<{ kind: "exact" | "partial"; value: string }> = [];

  class FakeQuery {
    private expression = "";
    private billerId = "";
    private rbmNeedle: string | null = null;
    private rbmEquals: string | null = null;

    select() {
      return this;
    }

    or(expression: string) {
      this.expression = expression;
      expressions.push(expression);
      return this;
    }

    eq(column: string, value: string) {
      if (column === "biller_id") {
        this.billerId = value;
      }
      if (column === "rbm_code") {
        this.rbmEquals = value;
        rbmFilters.push({ kind: "exact", value });
      }
      return this;
    }

    ilike(column: string, value: string) {
      if (column === "rbm_code") {
        this.rbmNeedle = value.replace(/%/g, "").toLowerCase();
        rbmFilters.push({ kind: "partial", value: this.rbmNeedle });
      }
      return this;
    }

    order() {
      return this;
    }

    range(from: number, to: number) {
      ranges.push({ from, to });
      return Promise.resolve({
        data: this.rows().slice(from, to + 1),
        error: null,
      });
    }

    limit(count: number) {
      return Promise.resolve({
        data: this.rows().slice(0, count),
        error: null,
      });
    }

    private rows() {
      return customers.filter((row) => {
        if (this.billerId && row.biller_id !== this.billerId) {
          return false;
        }
        if (this.rbmEquals !== null && row.rbm_code !== this.rbmEquals) {
          return false;
        }
        if (
          this.rbmNeedle !== null &&
          !row.rbm_code.toLowerCase().includes(this.rbmNeedle)
        ) {
          return false;
        }
        if (this.expression && !matchesExpression(row, this.expression)) {
          return false;
        }
        return true;
      });
    }
  }

  const client = {
    from: () => new FakeQuery(),
  };

  return {
    client: client as unknown as RbmSupabase,
    expressions,
    ranges,
    rbmFilters,
  };
}

describe("cakupan wilayah RBM: wilayah terisi dengan prefix berbeda", () => {
  it("menampilkan kode RBM pelanggan yang cocok lewat wilayah", async () => {
    const fake = fakeSupabase(CUSTOMERS);

    const result = await loadRbmMap(fake.client, WILAYAH, REGION_CODE, [
      billerRow(),
    ]);

    expect(result.failed).toBe(false);
    expect(result.truncated).toBe(false);
    expect([...(result.codes.get(BILLER_ID) ?? [])]).toEqual([
      "OTHER123",
      "SASSWEA",
    ]);
    expect(fake.expressions[0]).toContain(`wilayah.eq."${WILAYAH}"`);
    expect(fake.expressions[0]).toContain(
      `rbm_code.ilike.${REGION_CODE}%`,
    );
  });

  it("memasukkan biller tersebut saat filter RBM dicari", async () => {
    const fake = fakeSupabase(CUSTOMERS);

    const result = await loadBillerIdsForRbm(
      fake.client,
      "OTHER",
      WILAYAH,
      REGION_CODE,
    );

    expect(result.failed).toBe(false);
    expect(result.ids).toEqual(new Set([BILLER_ID.toLowerCase()]));
    expect(fake.expressions[0]).toContain(`wilayah.eq."${WILAYAH}"`);
    expect(fake.expressions[0]).toContain(
      `rbm_code.ilike.${REGION_CODE}%`,
    );
  });
});

describe("filter RBM: exact cepat dan partial lintas halaman", () => {
  it("memakai jalur exact satu halaman untuk kode RBM penuh", async () => {
    const fake = fakeSupabase(CUSTOMERS);

    expect(isExactRbmQuery("OTHER123")).toBe(true);
    expect(isExactRbmQuery("OTHER")).toBe(false);

    const result = await loadBillerIdsForRbm(
      fake.client,
      "OTHER123",
      "",
      "",
    );

    expect(result.failed).toBe(false);
    expect(result.ids).toEqual(new Set([BILLER_ID.toLowerCase()]));
    expect(fake.rbmFilters).toEqual([
      { kind: "exact", value: "OTHER123" },
    ]);
    expect(fake.ranges).toEqual([{ from: 0, to: 999 }]);
  });

  it("jatuh ke partial bila kode 7 karakter tidak punya hasil exact", async () => {
    const fake = fakeSupabase([
      {
        biller_id: "53511.partial",
        rbm_code: "EXACT99X",
        wilayah: null,
      },
    ]);

    const result = await loadBillerIdsForRbm(
      fake.client,
      "EXACT99",
      "",
      "",
    );

    expect(result.failed).toBe(false);
    expect(result.ids).toEqual(new Set(["53511.partial"]));
    expect(fake.rbmFilters.map((filter) => filter.kind)).toEqual([
      "exact",
      "partial",
    ]);
  });

  it("tetap menemukan biller setelah halaman pertama 1.000 baris", async () => {
    const early = Array.from({ length: 1_250 }, () => ({
      biller_id: "53511.early",
      rbm_code: "BULK001",
      wilayah: null,
    }));
    const late = Array.from({ length: 1_250 }, () => ({
      biller_id: "53511.late",
      rbm_code: "BULK001",
      wilayah: null,
    }));
    const fake = fakeSupabase([...early, ...late]);

    const result = await loadBillerIdsForRbm(fake.client, "BULK", "", "");

    expect(result.failed).toBe(false);
    expect(result.ids).toEqual(
      new Set(["53511.early", "53511.late"]),
    );
    expect(fake.ranges).toEqual([
      { from: 0, to: 999 },
      { from: 1_000, to: 1_999 },
      { from: 2_000, to: 2_999 },
    ]);
  });
});
