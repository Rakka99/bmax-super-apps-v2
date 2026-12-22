import { describe, expect, it } from "vitest";
import {
  calculateSaldoTarget,
  calculateSaldoTargets,
  defaultSaldoMilestone,
  saldoMilestone,
  saldoTargetInputFromRanking,
  summarizeSaldoTargets,
  targetDateLabel,
  targetSaldoFor,
  type SaldoTargetInput,
} from "./target-saldo";

function makeInput(overrides: Partial<SaldoTargetInput> = {}): SaldoTargetInput {
  return {
    id: "biller-1",
    name: "Biller Satu",
    rank: 1,
    billingCount: 10,
    saldoAwal: 1_000_000,
    saldoBerjalan: 300_000,
    ...overrides,
  };
}

const rankingBase = {
  name: "Biller Satu",
  username: "biller.satu",
  rank: 1,
  billingCount: 10,
  totalAmount: 0,
  paidAmount: 0,
  unpaidAmount: 0,
  totalRptag: 0,
  unpaidRptag: 0,
};

function makeRanking(overrides: Partial<typeof rankingBase> = {}) {
  return { ...rankingBase, ...overrides };
}

describe("milestone target saldo", () => {
  it("memilih milestone pada batas tanggal 20, 25, dan akhir bulan", () => {
    expect(defaultSaldoMilestone(1)).toBe("tgl20");
    expect(defaultSaldoMilestone(20)).toBe("tgl20");
    expect(defaultSaldoMilestone(21)).toBe("tgl25");
    expect(defaultSaldoMilestone(25)).toBe("tgl25");
    expect(defaultSaldoMilestone(26)).toBe("akhir");
    expect(defaultSaldoMilestone(31)).toBe("akhir");
  });

  it("memakai residual rate Android dengan pembulatan per rupiah", () => {
    expect(targetSaldoFor(1_000_000, saldoMilestone("tgl20"))).toBe(197_420);
    expect(targetSaldoFor(1_000_000, saldoMilestone("tgl25"))).toBe(150_415);
    expect(targetSaldoFor(1_000_000, saldoMilestone("akhir"))).toBe(5_077);
  });

  it("mengembalikan target nol untuk saldo awal nol atau negatif", () => {
    expect(targetSaldoFor(0, saldoMilestone("tgl20"))).toBe(0);
    expect(targetSaldoFor(-10_000, saldoMilestone("akhir"))).toBe(0);
  });

  it("membuat label tanggal milestone, termasuk akhir bulan kabisat", () => {
    expect(targetDateLabel("tgl20", "202602")).toContain("20");
    expect(targetDateLabel("akhir", "202402")).toContain("29");
    expect(targetDateLabel("akhir", "202402")).toContain("2024");
    expect(targetDateLabel("tgl20", "2026-02")).toBe("—");
  });
});

describe("progres target saldo", () => {
  it("menghitung target, sisa, dan progres dari saldo berjalan", () => {
    const result = calculateSaldoTarget(makeInput(), saldoMilestone("tgl25"));

    expect(result.targetSaldo).toBe(150_415);
    expect(result.sisaKeTarget).toBe(149_585);
    expect(result.progressPct).toBeCloseTo(82.393, 3);
  });

  it("membiarkan progres di atas 100% saat saldo berjalan melewati target", () => {
    const result = calculateSaldoTarget(
      makeInput({ saldoBerjalan: 100_000 }),
      saldoMilestone("tgl25"),
    );

    expect(result.progressPct).toBeGreaterThan(100);
    expect(result.sisaKeTarget).toBeLessThan(0);
  });

  it("menghindari pembagian nol bila tidak ada pengurangan target", () => {
    const result = calculateSaldoTarget(
      makeInput({ saldoAwal: 0, saldoBerjalan: 0 }),
      saldoMilestone("tgl25"),
    );

    expect(result).toMatchObject({
      targetSaldo: 0,
      sisaKeTarget: 0,
      progressPct: 0,
    });
  });

  it("menjumlahkan target per baris agar pembulatan tetap konsisten", () => {
    const rows = calculateSaldoTargets(
      [makeInput(), makeInput({ id: "biller-2", rank: 2 })],
      saldoMilestone("tgl20"),
    );
    const summary = summarizeSaldoTargets(rows);

    expect(summary).not.toBeNull();
    expect(summary).toMatchObject({
      saldoAwal: 2_000_000,
      saldoBerjalan: 600_000,
      targetSaldo: 394_840,
      sisaKeTarget: 205_160,
    });
    expect(summary?.progressPct).toBeCloseTo(87.2187, 3);
  });

  it("mengembalikan null untuk ringkasan tanpa baris", () => {
    expect(summarizeSaldoTargets([])).toBeNull();
  });
});

describe("input target saldo dari ranking", () => {
  it("memprioritaskan RPTAG sebagai saldo awal dan RPTAG unpaid sebagai saldo berjalan", () => {
    const input = saldoTargetInputFromRanking(
      makeRanking({
        totalRptag: 1_000_000,
        unpaidRptag: 250_000,
        totalAmount: 900_000,
        unpaidAmount: 100_000,
      }),
    );

    expect(input).toMatchObject({
      id: "biller.satu",
      name: "Biller Satu",
      rank: 1,
      billingCount: 10,
      saldoAwal: 1_000_000,
      saldoBerjalan: 250_000,
    });
  });

  it("fallback ke total amount dan unpaid amount bila RPTAG kosong", () => {
    const input = saldoTargetInputFromRanking(
      makeRanking({
        totalRptag: 0,
        unpaidRptag: 999,
        totalAmount: 800_000,
        paidAmount: 300_000,
        unpaidAmount: 100_000,
      }),
    );

    expect(input).toMatchObject({
      saldoAwal: 800_000,
      saldoBerjalan: 100_000,
    });
  });

  it("fallback terakhir ke paid + unpaid dan menurunkan saldo berjalan dari pembayaran", () => {
    const paidAndUnpaid = saldoTargetInputFromRanking(
      makeRanking({ paidAmount: 300_000, unpaidAmount: 200_000 }),
    );
    const paidOnly = saldoTargetInputFromRanking(
      makeRanking({ paidAmount: 300_000 }),
    );

    expect(paidAndUnpaid).toMatchObject({
      saldoAwal: 500_000,
      saldoBerjalan: 200_000,
    });
    expect(paidOnly).toMatchObject({
      saldoAwal: 300_000,
      saldoBerjalan: 0,
    });
  });

  it("mengabaikan baris ranking tanpa nominal apa pun", () => {
    expect(saldoTargetInputFromRanking(makeRanking())).toBeNull();
  });
});
