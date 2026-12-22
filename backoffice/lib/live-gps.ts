export type LiveBillerLocation = {
  profile_id: string;
  biller_id: string | null;
  username: string | null;
  full_name: string | null;
  role: string | null;
  region_name: string | null;
  ulp_name: string | null;
  latitude: number | null;
  longitude: number | null;
  accuracy_m: number | null;
  recorded_at: string | null;
  age_seconds: number | null;
  provider: string | null;
  is_mocked: boolean | null;
  battery_pct: number | null;
  is_charging: boolean | null;
  speed_mps: number | null;
  heading_deg: number | null;
  app_version: string | null;
  background_granted: boolean | null;
};

/** Satu titik jejak posisi (RPC admin_biller_location_history, retensi 30 hari). */
export type GpsTrailPoint = {
  latitude: number | null;
  longitude: number | null;
  accuracy_m: number | null;
  provider: string | null;
  is_mocked: boolean | null;
  battery_pct: number | null;
  is_charging: boolean | null;
  speed_mps: number | null;
  heading_deg: number | null;
  background_granted: boolean | null;
  recorded_at: string | null;
};

export type GpsTrailResponse = {
  points: GpsTrailPoint[];
  hours: number;
  limit: number;
  truncated: boolean;
  fetchedAt: string;
};

export type GpsStatus = {
  label: "LIVE" | "RECENT" | "STALE" | "OFFLINE" | "NO LOCATION";
  tone: "green" | "amber" | "red" | "muted";
};

export const GPS_REFRESH_MS = 15_000;
/** Batas baris RPC admin_biller_location_history (server juga membatasi 2.000). */
export const GPS_TRAIL_POINT_LIMIT = 2_000;

export function gpsStatusFor(ageSeconds: number | null): GpsStatus {
  if (ageSeconds === null || !Number.isFinite(ageSeconds)) {
    return { label: "NO LOCATION", tone: "muted" };
  }
  if (ageSeconds <= 2 * 60) {
    return { label: "LIVE", tone: "green" };
  }
  if (ageSeconds <= 15 * 60) {
    return { label: "RECENT", tone: "green" };
  }
  if (ageSeconds <= 60 * 60) {
    return { label: "STALE", tone: "amber" };
  }
  return { label: "OFFLINE", tone: "red" };
}

export function gpsAgeLabel(ageSeconds: number | null) {
  if (ageSeconds === null || !Number.isFinite(ageSeconds)) {
    return "—";
  }

  if (ageSeconds < 60) {
    return `${Math.max(0, Math.round(ageSeconds))} dtk`;
  }
  if (ageSeconds < 3600) {
    return `${Math.round(ageSeconds / 60)} mnt`;
  }
  return `${(ageSeconds / 3600).toFixed(1)} jam`;
}

export function gpsCoordinate(value: number | null) {
  return value === null || !Number.isFinite(value) ? "—" : value.toFixed(5);
}

export function gpsDisplayName(row: LiveBillerLocation) {
  return row.full_name?.trim() || row.username?.trim() || row.biller_id?.trim() || "Biller";
}

export function gpsRegionLabel(row: LiveBillerLocation) {
  return [row.region_name, row.ulp_name].filter(Boolean).join(" · ") || "—";
}

export function isGpsLocationValid(row: LiveBillerLocation) {
  const lat = row.latitude;
  const lon = row.longitude;

  return (
    typeof lat === "number" &&
    Number.isFinite(lat) &&
    lat >= -90 &&
    lat <= 90 &&
    typeof lon === "number" &&
    Number.isFinite(lon) &&
    lon >= -180 &&
    lon <= 180 &&
    !(lat === 0 && lon === 0)
  );
}

export function gpsMarkerColor(row: LiveBillerLocation) {
  const status = gpsStatusFor(row.age_seconds);

  switch (status.label) {
    case "LIVE":
      return "#d9f99d";
    case "RECENT":
      return "#34d399";
    case "STALE":
      return "#fbbf24";
    case "OFFLINE":
      return "#fb7185";
    default:
      return "#94a3b8";
  }
}

export function gpsProviderLabel(provider: string | null | undefined) {
  switch ((provider ?? "").toLowerCase()) {
    case "gps":
      return "GPS";
    case "fused":
      return "Fused (GPS + jaringan)";
    case "network":
      return "Jaringan seluler/Wi-Fi";
    case "passive":
      return "Pasif";
    default:
      return provider?.trim() || "—";
  }
}

export function gpsBackgroundLabel(value: boolean | null | undefined) {
  if (value === null || value === undefined) {
    return "Belum dilaporkan";
  }

  return value ? "Allow all the time" : "Tidak aktif";
}

export function gpsBatteryLabel(
  batteryPct: number | null | undefined,
  isCharging: boolean | null | undefined,
) {
  if (typeof batteryPct !== "number" || !Number.isFinite(batteryPct)) {
    return "—";
  }

  return `${Math.round(batteryPct)}%${isCharging ? " · mengisi daya" : ""}`;
}

export function gpsSpeedLabel(speedMps: number | null | undefined) {
  if (typeof speedMps !== "number" || !Number.isFinite(speedMps) || speedMps < 0) {
    return "—";
  }

  return `${(speedMps * 3.6).toFixed(1)} km/jam`;
}

/**
 * Peringatan perangkat untuk supervisor. Bukan bukti pelanggaran; hanya sinyal
 * yang perlu ditinjau bersama data lain.
 */
export function gpsDeviceWarnings(row: {
  is_mocked: boolean | null;
  background_granted: boolean | null;
}) {
  const warnings: string[] = [];

  if (row.is_mocked === true) {
    warnings.push("Lokasi mock terdeteksi");
  }
  if (row.background_granted === false) {
    warnings.push("Izin lokasi latar belakang tidak aktif");
  }

  return warnings;
}

