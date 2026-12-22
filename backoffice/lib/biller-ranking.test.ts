import { describe, expect, it } from "vitest";
import { mapBillerRankings } from "./biller-ranking";

describe("mapBillerRankings", () => {
  it("memetakan number dan numeric string, lalu mengurutkan berdasarkan rank", () => {
    const rows = mapBillerRankings([
      {
        rank: "2",
        name: "  SIGIT JULIAN  ",
        username: " 53511.sigit ",
        ulp_name: " Sumedang Kota ",
        billing_count: "10",
        paid_count: "8",
        unpaid_count: "2",
        total_amount: "1000000",
        paid_amount: "800000",
        unpaid_amount: "200000",
        total_rptag: "1100000",
        paid_rptag: "880000",
        unpaid_rptag: "220000",
        period: "202611",
      },
      {
        rank: 1,
        name: "",
        username: "arga",
        billing_count: 20,
        paid_count: 19,
        unpaid_count: 1,
        payment_rate_pct: "95.5",
        total_amount: "2000000",
        paid_amount: "1900000",
        unpaid_amount: "100000",
        total_rptag: "2200000",
        paid_rptag: "2090000",
        unpaid_rptag: "110000",
        period: "202611",
      },
    ]);

    expect(rows).toHaveLength(2);
    expect(rows.map((row) => row.name)).toEqual(["arga", "SIGIT JULIAN"]);
    expect(rows[0]).toMatchObject({
      rank: 1,
      username: "arga",
      billingCount: 20,
      paidCount: 19,
      unpaidCount: 1,
      paymentRatePct: 95.5,
      totalRptag: 2_200_000,
      paidRptag: 2_090_000,
      unpaidRptag: 110_000,
    });
    expect(rows[1]).toMatchObject({
      rank: 2,
      name: "SIGIT JULIAN",
      username: "53511.sigit",
      ulpName: "Sumedang Kota",
      billingCount: 10,
      paidCount: 8,
      unpaidCount: 2,
      paymentRatePct: 80,
      totalAmount: 1_000_000,
      paidAmount: 800_000,
      unpaidAmount: 200_000,
      totalRptag: 1_100_000,
      paidRptag: 880_000,
      unpaidRptag: 220_000,
      period: "202611",
    });
  });

  it("fallback ke rank urutan, username, nama Biller, dan payment rate terhitung", () => {
    const [row] = mapBillerRankings([
      { billing_count: "2", paid_count: "1", total_amount: "100" },
    ]);

    expect(row).toMatchObject({
      rank: 1,
      name: "Biller",
      username: "",
      ulpName: "",
      billingCount: 2,
      paidCount: 1,
      paymentRatePct: 50,
    });
  });

  it("memakai 0 untuk nominal yang hilang atau tidak valid", () => {
    const [row] = mapBillerRankings([
      {
        rank: 1,
        billing_count: "1",
        total_amount: "bukan-angka",
        paid_amount: null,
        unpaid_amount: undefined,
        total_rptag: "",
        paid_rptag: "rusak",
        unpaid_rptag: null,
        period: null,
      },
    ]);

    expect(row).toMatchObject({
      billingCount: 1,
      totalAmount: 0,
      paidAmount: 0,
      unpaidAmount: 0,
      totalRptag: 0,
      paidRptag: 0,
      unpaidRptag: 0,
      period: "",
    });
  });

  it("mempertahankan baris yang hanya memiliki nominal RPTAG", () => {
    const rows = mapBillerRankings([
      { rank: 1, username: "rptag-saja", total_rptag: "500" },
    ]);

    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({
      name: "rptag-saja",
      billingCount: 0,
      totalRptag: 500,
    });
  });

  it("mengembalikan array kosong untuk respons yang bukan array atau tanpa baris valid", () => {
    expect(mapBillerRankings(null)).toEqual([]);
    expect(mapBillerRankings({ rank: 1 })).toEqual([]);
    expect(
      mapBillerRankings([
        null,
        "bukan baris",
        { billing_count: 0, total_amount: 0, total_rptag: 0 },
      ]),
    ).toEqual([]);
  });
});
