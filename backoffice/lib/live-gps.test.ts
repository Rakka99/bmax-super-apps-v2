import { describe, expect, it } from "vitest";
import {
  gpsAgeLabel,
  gpsCoordinate,
  gpsStatusFor,
  isGpsLocationValid,
  type LiveBillerLocation,
} from "./live-gps";

function location(overrides: Partial<LiveBillerLocation> = {}): LiveBillerLocation {
  return {
    profile_id: "profile-1",
    biller_id: "53511.arga",
    username: "arga",
    full_name: "Arga",
    role: "BILLER",
    region_name: "Sumedang",
    ulp_name: "Sumedang Kota",
    latitude: -6.85,
    longitude: 107.92,
    accuracy_m: 10,
    recorded_at: "2026-11-24T04:49:19.000Z",
    age_seconds: 30,
    provider: "gps",
    is_mocked: false,
    battery_pct: 80,
    is_charging: false,
    speed_mps: 1.5,
    heading_deg: 90,
    app_version: "2.4.2",
    background_granted: true,
    ...overrides,
  };
}

describe("status dan validasi GPS", () => {
  it("membagi status berdasarkan umur posisi", () => {
    expect(gpsStatusFor(30)).toMatchObject({ label: "LIVE", tone: "green" });
    expect(gpsStatusFor(300)).toMatchObject({ label: "RECENT", tone: "green" });
    expect(gpsStatusFor(1800)).toMatchObject({ label: "STALE", tone: "amber" });
    expect(gpsStatusFor(7200)).toMatchObject({ label: "OFFLINE", tone: "red" });
    expect(gpsStatusFor(null)).toMatchObject({ label: "NO LOCATION" });
  });

  it("memformat umur dan koordinat", () => {
    expect(gpsAgeLabel(45)).toBe("45 dtk");
    expect(gpsAgeLabel(180)).toBe("3 mnt");
    expect(gpsAgeLabel(5400)).toBe("1.5 jam");
    expect(gpsCoordinate(-6.851234)).toBe("-6.85123");
    expect(gpsCoordinate(null)).toBe("—");
  });

  it("menolak koordinat kosong, di luar rentang, dan 0,0", () => {
    expect(isGpsLocationValid(location())).toBe(true);
    expect(isGpsLocationValid(location({ latitude: 0, longitude: 0 }))).toBe(false);
    expect(isGpsLocationValid(location({ latitude: 91 }))).toBe(false);
    expect(isGpsLocationValid(location({ longitude: null }))).toBe(false);
  });
});
