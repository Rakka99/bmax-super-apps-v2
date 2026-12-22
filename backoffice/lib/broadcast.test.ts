import { describe, expect, it } from "vitest";
import {
  broadcastReadPercent,
  broadcastScopeLabel,
  mapBroadcastAudience,
  mapBroadcastRows,
  type BroadcastRow,
} from "./broadcast";

const row: BroadcastRow = {
  id: "b-1",
  title: "Judul",
  message: "Pesan",
  scope: "ULP_BILLERS",
  targetUlpName: "Sumedang Kota",
  senderName: "Admin",
  senderRole: "ADMIN",
  recipientCount: 8,
  readCount: 2,
  createdAt: "2026-12-09T07:00:00+00:00",
  totalCount: 1,
};

describe("broadcast audience", () => {
  it("maps snake_case RPC payload and keeps the all-ULP right", () => {
    expect(
      mapBroadcastAudience({
        scope: "ALL_BILLERS",
        recipient_count: 108,
        can_send_all: true,
        ulp_name: "Sumedang Kota",
        sender_role: "admin",
      }),
    ).toEqual({
      scope: "ALL_BILLERS",
      recipientCount: 108,
      canSendAll: true,
      ulpName: "Sumedang Kota",
      senderRole: "ADMIN",
    });
  });

  it("treats unknown/missing values as zero recipients and no all-ULP right", () => {
    expect(mapBroadcastAudience({})).toEqual({
      scope: "ULP_BILLERS",
      recipientCount: 0,
      canSendAll: false,
      ulpName: "",
      senderRole: "",
    });
    expect(mapBroadcastAudience(null)).toBeNull();
  });
});

describe("broadcast history", () => {
  it("maps rows and clamps read percentage", () => {
    expect(broadcastScopeLabel(row)).toBe("Sumedang Kota");
    expect(broadcastReadPercent(row)).toBe(25);
    expect(
      broadcastReadPercent({ ...row, readCount: 99 }),
    ).toBe(100);
    expect(
      broadcastReadPercent({ ...row, recipientCount: 0, readCount: 2 }),
    ).toBe(0);
  });

  it("maps all-ULP scope label regardless of target name", () => {
    expect(
      broadcastScopeLabel({ ...row, scope: "ALL_BILLERS", targetUlpName: "" }),
    ).toBe("Semua ULP");
  });

  it("returns an empty list for malformed payloads", () => {
    expect(mapBroadcastRows(null)).toEqual([]);
    expect(mapBroadcastRows("nope")).toEqual([]);
  });
});
