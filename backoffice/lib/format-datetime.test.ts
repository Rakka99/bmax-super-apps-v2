import { describe, expect, it } from "vitest";
import {
  formatDateTime,
  formatJakartaDate,
  formatJakartaTime,
} from "./format-datetime";

describe("format waktu Jakarta", () => {
  it("mengubah UTC menjadi WIB dan menandai zona", () => {
    const value = "2026-11-24T04:49:19.000Z";

    expect(formatDateTime(value)).toMatch(/24 Nov 2026/);
    expect(formatDateTime(value)).toMatch(/11[.:]49/);
    expect(formatDateTime(value)).toContain("WIB");
    expect(formatJakartaTime(value, { seconds: true })).toMatch(
      /24 Nov,? 11[.:]49[.:]19 WIB/,
    );
  });

  it("menggeser tanggal saat UTC masih hari sebelumnya", () => {
    expect(formatDateTime("2026-11-24T17:30:00.000Z")).toMatch(/25 Nov 2026/);
    expect(formatJakartaDate("2026-11-24T17:30:00.000Z")).toMatch(/Rabu, 25 November 2026/);
  });

  it("mengembalikan tanda hubung untuk nilai kosong atau rusak", () => {
    expect(formatDateTime(null)).toBe("—");
    expect(formatJakartaTime("bukan-tanggal")).toBe("—");
    expect(formatJakartaDate(undefined)).toBe("—");
  });
});
