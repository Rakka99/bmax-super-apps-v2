import { describe, expect, it } from "vitest";
import {
  groupRbmByBiller,
  hasMatchingRbm,
  mapBillerRegionReports,
  mapRegionReports,
  rbmCodesForBiller,
  sumBillerRegionReports,
  sumRegionReports,
} from "./regional-report";

describe("laporan wilayah dan biller", () => {
  it("memetakan numeric string dari RPC dan menjumlahkan total", () => {
    const rows = mapRegionReports([
      {
        wilayah: "Sumedang",
        region_code: "53511",
        customer_count: "12",
        billing_count: "10",
        paid_count: "7",
        unpaid_count: "3",
        total_amount: "1000000",
        paid_amount: "700000",
        unpaid_amount: "300000",
        biller_count: "2",
        period_used: "202611",
      },
      { wilayah: "", customer_count: 4 },
    ]);

    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({
      wilayah: "Sumedang",
      billingCount: 10,
      unpaidCount: 3,
      totalAmount: 1_000_000,
    });
    expect(sumRegionReports(rows)).toMatchObject({
      customers: 12,
      billings: 10,
      paid: 7,
      unpaid: 3,
      amount: 1_000_000,
      unpaidAmount: 300_000,
    });
  });

  it("memakai biller_id sebagai fallback nama biller", () => {
    const rows = mapBillerRegionReports([
      {
        wilayah: "Sumedang",
        biller_id: "53511.arga",
        biller_name: "",
        billing_count: "5",
        paid_count: "2",
        unpaid_count: "3",
        unpaid_amount: "50000",
      },
    ]);

    expect(rows[0]).toMatchObject({
      billerId: "53511.arga",
      billerName: "53511.arga",
      billingCount: 5,
    });
    expect(sumBillerRegionReports(rows)).toMatchObject({
      billings: 5,
      paid: 2,
      unpaid: 3,
      unpaidAmount: 50_000,
    });
  });

  it("mengelompokkan kode RBM per biller secara unik dan case-insensitive", () => {
    const grouped = groupRbmByBiller([
      { biller_id: "Biller.A", rbm_code: "5351101" },
      { biller_id: "biller.a", rbm_code: "5351101" },
      { biller_id: "BILLER.A", rbm_code: "5351102" },
      { biller_id: "", rbm_code: "5351103" },
    ]);

    expect(rbmCodesForBiller(grouped, "biller.a")).toEqual([
      "5351101",
      "5351102",
    ]);
    expect(hasMatchingRbm(["5351101", "5351102"], "1102")).toBe(true);
    expect(hasMatchingRbm(["5351101"], "999")).toBe(false);
    expect(hasMatchingRbm([], "")).toBe(true);
  });
});
