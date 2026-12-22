import { describe, expect, it } from "vitest";
import {
  buildBillerDirectory,
  displayBillerName,
} from "./biller-directory";

describe("buildBillerDirectory", () => {
  it("memakai nama lengkap dan lookup berdasarkan biller_id maupun username", () => {
    const directory = buildBillerDirectory([
      {
        biller_id: "53511.arga",
        username: "53511.arga",
        full_name: "  ARGA SAPUTRA ",
        active: true,
      },
      {
        biller_id: "53511.sigit",
        username: "sigit",
        full_name: "",
        active: false,
      },
    ]);

    expect(directory.entries.map((entry) => entry.name)).toEqual([
      "ARGA SAPUTRA",
      "sigit",
    ]);
    expect(displayBillerName(directory, "53511.ARGA")).toBe("ARGA SAPUTRA");
    expect(displayBillerName(directory, "53511.sigit")).toBe("sigit");
    expect(displayBillerName(directory, "tidak-dikenal")).toBe("tidak-dikenal");
    expect(displayBillerName(directory, null)).toBe("—");
  });

  it("mengabaikan baris duplikat dan respons yang tidak valid", () => {
    const directory = buildBillerDirectory([
      { biller_id: "b-1", full_name: "Biller Satu" },
      { biller_id: "B-1", full_name: "Duplikat" },
      { full_name: "Tanpa ID" },
      null,
    ]);

    expect(directory.entries).toHaveLength(1);
    expect(directory.entries[0]).toMatchObject({
      id: "b-1",
      name: "Biller Satu",
      username: "b-1",
      active: false,
    });
    expect(buildBillerDirectory({}).entries).toEqual([]);
  });
});
