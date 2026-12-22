"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { formatDateTime, formatJakartaTime } from "@/lib/format-datetime";
import {
  GPS_REFRESH_MS,
  GPS_TRAIL_POINT_LIMIT,
  gpsAgeLabel,
  gpsBackgroundLabel,
  gpsBatteryLabel,
  gpsCoordinate,
  gpsDeviceWarnings,
  gpsDisplayName,
  gpsProviderLabel,
  gpsRegionLabel,
  gpsSpeedLabel,
  gpsStatusFor,
  isGpsLocationValid,
  type GpsTrailPoint,
  type GpsTrailResponse,
  type LiveBillerLocation,
} from "@/lib/live-gps";
import { Badge } from "../ui";
import { GpsMap } from "./gps-map";

type AddressState = {
  loading: boolean;
  value: string | null;
  source: string | null;
};

export function GpsLive({
  initialRows,
  initialError,
  initialUpdatedAt,
  initialSelectedId = null,
}: {
  initialRows: LiveBillerLocation[];
  initialError: string | null;
  initialUpdatedAt: string;
  initialSelectedId?: string | null;
}) {
  const [rows, setRows] = useState(initialRows);
  const [error, setError] = useState(initialError);
  const [lastUpdated, setLastUpdated] = useState(initialUpdatedAt);
  const [selectedId, setSelectedId] = useState<string | null>(() => {
    if (
      initialSelectedId &&
      initialRows.some((row) => row.profile_id === initialSelectedId)
    ) {
      return initialSelectedId;
    }
    return initialRows[0]?.profile_id ?? null;
  });
  const [address, setAddress] = useState<AddressState>({
    loading: false,
    value: null,
    source: null,
  });
  const [trailHours, setTrailHours] = useState(6);
  const [trailRefreshToken, setTrailRefreshToken] = useState(0);
  const [trail, setTrail] = useState<GpsTrailPoint[]>([]);
  const [trailLoading, setTrailLoading] = useState(false);
  const [trailTruncated, setTrailTruncated] = useState(false);
  const [trailError, setTrailError] = useState<string | null>(null);
  const inFlightRef = useRef<AbortController | null>(null);

  const refresh = useCallback(async () => {
    if (document.visibilityState !== "visible") {
      return;
    }

    inFlightRef.current?.abort();
    const controller = new AbortController();
    inFlightRef.current = controller;

    try {
      const response = await fetch("/api/gps/live", {
        cache: "no-store",
        signal: controller.signal,
      });

      if (!response.ok) {
        throw new Error("GPS request failed");
      }

      const payload = (await response.json()) as {
        rows?: LiveBillerLocation[];
        fetchedAt?: string;
      };

      if (Array.isArray(payload.rows)) {
        setRows(payload.rows);
      }
      setLastUpdated(payload.fetchedAt ?? new Date().toISOString());
      setError(null);
    } catch (requestError) {
      if (
        requestError instanceof DOMException &&
        requestError.name === "AbortError"
      ) {
        return;
      }
      setError(
        "Koneksi live terputus. Menampilkan posisi terakhir yang berhasil dibaca.",
      );
    } finally {
      if (inFlightRef.current === controller) {
        inFlightRef.current = null;
      }
    }
  }, []);

  useEffect(() => {
    const interval = window.setInterval(() => {
      void refresh();
    }, GPS_REFRESH_MS);

    return () => {
      window.clearInterval(interval);
      inFlightRef.current?.abort();
    };
  }, [refresh]);

  useEffect(() => {
    setSelectedId((current) => {
      if (current && rows.some((row) => row.profile_id === current)) {
        return current;
      }
      return rows[0]?.profile_id ?? null;
    });
  }, [rows]);

  const selected = useMemo(
    () => rows.find((row) => row.profile_id === selectedId) ?? null,
    [rows, selectedId],
  );

  const selectedLatitude = selected?.latitude ?? null;
  const selectedLongitude = selected?.longitude ?? null;

  useEffect(() => {
    if (selectedLatitude === null || selectedLongitude === null) {
      setAddress({ loading: false, value: null, source: null });
      return;
    }

    const controller = new AbortController();
    setAddress({ loading: true, value: null, source: "OpenStreetMap" });

    const query = new URLSearchParams({
      lat: String(selectedLatitude),
      lon: String(selectedLongitude),
    });

    fetch(`/api/gps/address?${query.toString()}`, {
      signal: controller.signal,
      cache: "force-cache",
    })
      .then(async (response) => {
        if (!response.ok) {
          return { address: null, source: "OpenStreetMap" };
        }
        return (await response.json()) as {
          address?: string | null;
          source?: string | null;
        };
      })
      .then((payload) => {
        setAddress({
          loading: false,
          value:
            typeof payload.address === "string" ? payload.address : null,
          source: payload.source ?? "OpenStreetMap",
        });
      })
      .catch((requestError) => {
        if (
          requestError instanceof DOMException &&
          requestError.name === "AbortError"
        ) {
          return;
        }
        setAddress({ loading: false, value: null, source: "OpenStreetMap" });
      });

    return () => controller.abort();
  }, [selectedLatitude, selectedLongitude]);

  useEffect(() => {
    if (!selectedId) {
      setTrail([]);
      setTrailLoading(false);
      setTrailTruncated(false);
      setTrailError(null);
      return;
    }

    const controller = new AbortController();
    setTrail([]);
    setTrailLoading(true);
    setTrailTruncated(false);
    setTrailError(null);

    const query = new URLSearchParams({
      profile_id: selectedId,
      hours: String(trailHours),
    });

    fetch(`/api/gps/trail?${query.toString()}`, {
      cache: "no-store",
      signal: controller.signal,
    })
      .then(async (response) => {
        if (!response.ok) {
          throw new Error("TRAIL_UNAVAILABLE");
        }
        return (await response.json()) as GpsTrailResponse;
      })
      .then((payload) => {
        setTrail(Array.isArray(payload.points) ? payload.points : []);
        setTrailTruncated(payload.truncated === true);
      })
      .catch((requestError) => {
        if (
          requestError instanceof DOMException &&
          requestError.name === "AbortError"
        ) {
          return;
        }
        setTrailError(
          "Riwayat posisi tidak dapat dimuat. Data live tetap tersedia.",
        );
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setTrailLoading(false);
        }
      });

    return () => controller.abort();
  }, [selectedId, trailHours, trailRefreshToken]);

  const validRows = rows.filter(isGpsLocationValid);
  const liveCount = rows.filter(
    (row) => gpsStatusFor(row.age_seconds).label === "LIVE",
  ).length;
  const staleCount = rows.filter((row) => {
    const status = gpsStatusFor(row.age_seconds).label;
    return status === "STALE" || status === "OFFLINE";
  }).length;
  const status = selected ? gpsStatusFor(selected.age_seconds) : null;
  const selectedWarnings = selected ? gpsDeviceWarnings(selected) : [];
  const hasSelectedCoordinate =
    selectedLatitude !== null && selectedLongitude !== null;
  const trailRangeLabel =
    trailHours >= 24
      ? `${Math.round(trailHours / 24)} hari`
      : `${trailHours} jam`;
  const firstTrailPoint = trail[0] ?? null;
  const lastTrailPoint = trail[trail.length - 1] ?? null;

  return (
    <>
      <div className="page-actions gps-page-actions">
        <span className="badge badge-blue">Read-only · sinkron aplikasi Biller</span>
        <span className="gps-refresh-label">
          <span className="live-dot" aria-hidden="true" />
          Auto-refresh {GPS_REFRESH_MS / 1000} detik
        </span>
        <button
          className="button button-ghost button-small"
          type="button"
          onClick={() => void refresh()}
        >
          Segarkan
        </button>
      </div>

      {error ? (
        <p className="error-banner" role="alert">
          {error}
        </p>
      ) : null}

      <section className="kpi-grid" aria-label="Ringkasan GPS">
        <article className="kpi-card">
          <p className="kpi-label">Biller terpantau</p>
          <p className="kpi-value">{rows.length}</p>
          <p className="kpi-note">heartbeat dalam cakupan</p>
        </article>
        <article className="kpi-card">
          <p className="kpi-label">LIVE ≤ 2 menit</p>
          <p className="kpi-value">{liveCount}</p>
          <p className="kpi-note">posisi paling segar</p>
        </article>
        <article className="kpi-card">
          <p className="kpi-label">Stale / offline</p>
          <p className="kpi-value">{staleCount}</p>
          <p className="kpi-note">perlu ditinjau supervisor</p>
        </article>
        <article className="kpi-card">
          <p className="kpi-label">Punya koordinat</p>
          <p className="kpi-value">{validRows.length}</p>
          <p className="kpi-note">titik valid di peta</p>
        </article>
      </section>

      <section className="gps-layout" aria-label="Peta dan detail lokasi">
        <article className="panel gps-map-panel">
          <header className="panel-head">
            <div>
              <h3>Peta lokasi terakhir</h3>
              <p className="panel-subtitle">
                Posisi terakhir tiap biller · diperbarui{" "}
                {formatJakartaTime(lastUpdated, { seconds: true })}
              </p>
            </div>
            <span className="badge badge-green">Live map</span>
          </header>

          {validRows.length === 0 ? (
            <p className="feed-empty">
              Belum ada koordinat biller yang valid. Posisi akan muncul setelah
              aplikasi Biller mengirim heartbeat lokasi.
            </p>
          ) : (
            <GpsMap
              rows={validRows}
              trail={trail}
              selectedId={selectedId}
              onSelect={setSelectedId}
            />
          )}
        </article>

        <aside className="panel gps-detail-panel" aria-label="Detail biller terpilih">
          <header className="panel-head">
            <div>
              <h3>Detail biller</h3>
              <p className="panel-subtitle">
                Identitas, perangkat, dan jejak posisi terakhir
              </p>
            </div>
            {status ? <Badge tone={status.tone}>{status.label}</Badge> : null}
          </header>

          {!selected ? (
            <p className="feed-empty">
              Pilih salah satu biller dari peta atau tabel untuk melihat detail.
            </p>
          ) : (
            <div className="gps-detail">
              <div className="gps-person">
                <span className="gps-avatar" aria-hidden="true">
                  {gpsDisplayName(selected).slice(0, 1).toUpperCase()}
                </span>
                <div>
                  <strong>{gpsDisplayName(selected)}</strong>
                  <span>
                    {selected.username || selected.biller_id || "Biller"}
                  </span>
                </div>
              </div>

              {selectedWarnings.length > 0 ? (
                <ul className="gps-alert-list" aria-label="Peringatan perangkat">
                  {selectedWarnings.map((warning) => (
                    <li key={warning}>{warning}</li>
                  ))}
                </ul>
              ) : null}

              <dl className="gps-detail-list">
                <div>
                  <dt>Alamat</dt>
                  <dd>
                    {address.loading
                      ? "Mencari alamat posisi terakhir…"
                      : address.value ??
                        "Alamat tidak tersedia dari layanan peta. Koordinat tetap dapat digunakan."}
                    {address.value ? (
                      <span className="cell-sub">
                        Sumber: {address.source ?? "OpenStreetMap"}
                      </span>
                    ) : null}
                  </dd>
                </div>
                <div>
                  <dt>Wilayah / ULP</dt>
                  <dd>{gpsRegionLabel(selected)}</dd>
                </div>
                <div>
                  <dt>Koordinat terakhir</dt>
                  <dd className="mono">
                    {gpsCoordinate(selected.latitude)},{" "}
                    {gpsCoordinate(selected.longitude)}
                    {hasSelectedCoordinate ? (
                      <a
                        className="gps-map-link"
                        href={`https://www.openstreetmap.org/?mlat=${selectedLatitude}&mlon=${selectedLongitude}#map=17/${selectedLatitude}/${selectedLongitude}`}
                        target="_blank"
                        rel="noreferrer"
                      >
                        Buka peta
                      </a>
                    ) : null}
                  </dd>
                </div>
                <div>
                  <dt>Akurasi</dt>
                  <dd>
                    {selected.accuracy_m === null
                      ? "—"
                      : `${Math.round(selected.accuracy_m)} m`}
                  </dd>
                </div>
                <div>
                  <dt>Waktu posisi</dt>
                  <dd>
                    {formatDateTime(selected.recorded_at)}
                    <span className="cell-sub">
                      Umur {gpsAgeLabel(selected.age_seconds)}
                    </span>
                  </dd>
                </div>
                <div>
                  <dt>Provider</dt>
                  <dd>{gpsProviderLabel(selected.provider)}</dd>
                </div>
                <div>
                  <dt>Baterai</dt>
                  <dd>
                    {gpsBatteryLabel(
                      selected.battery_pct,
                      selected.is_charging,
                    )}
                  </dd>
                </div>
                <div>
                  <dt>Kecepatan</dt>
                  <dd>{gpsSpeedLabel(selected.speed_mps)}</dd>
                </div>
                <div>
                  <dt>Izin latar belakang</dt>
                  <dd>
                    {gpsBackgroundLabel(selected.background_granted)}
                  </dd>
                </div>
                <div>
                  <dt>Versi aplikasi</dt>
                  <dd>{selected.app_version || "—"}</dd>
                </div>
              </dl>

              <div className="gps-trail">
                <div className="gps-trail-head">
                  <div>
                    <strong>Jejak posisi</strong>
                    <span>
                      {trailLoading
                        ? `Memuat ${trailRangeLabel}…`
                        : `${trail.length} titik · ${trailRangeLabel}`}
                    </span>
                  </div>
                  <div className="gps-trail-controls">
                    <label className="gps-trail-range">
                      <span>Rentang</span>
                      <select
                        value={trailHours}
                        onChange={(event) =>
                          setTrailHours(Number(event.target.value))
                        }
                      >
                        <option value={1}>1 jam</option>
                        <option value={6}>6 jam</option>
                        <option value={24}>24 jam</option>
                        <option value={168}>7 hari</option>
                        <option value={720}>30 hari</option>
                      </select>
                    </label>
                    <button
                      className="gps-trail-refresh"
                      type="button"
                      onClick={() => setTrailRefreshToken((value) => value + 1)}
                      disabled={trailLoading}
                    >
                      Muat ulang
                    </button>
                  </div>
                </div>

                {trailError ? (
                  <p className="gps-trail-error" role="alert">
                    {trailError}
                  </p>
                ) : null}

                {!trailLoading && !trailError && trail.length === 0 ? (
                  <p className="gps-trail-empty">
                    Belum ada titik riwayat pada rentang ini.
                  </p>
                ) : null}

                {firstTrailPoint && lastTrailPoint ? (
                  <p className="gps-trail-meta">
                    {formatDateTime(firstTrailPoint.recorded_at)} →{" "}
                    {formatDateTime(lastTrailPoint.recorded_at)}
                  </p>
                ) : null}

                {trailTruncated ? (
                  <p className="gps-trail-note">
                    Menampilkan {GPS_TRAIL_POINT_LIMIT.toLocaleString("id-ID")}{" "}
                    titik terbaru. Titik yang lebih lama tetap tersimpan sesuai
                    retensi 30 hari.
                  </p>
                ) : null}
              </div>

              <p className="gps-sync-note">
                Heartbeat dikirim service lokasi Biller selama izin lokasi dan
                GPS aktif, termasuk saat aplikasi di latar belakang. Peta ini
                membaca posisi terakhir dan jejak 30 hari tanpa mengubah lokasi
                biller.
              </p>
            </div>
          )}
        </aside>
      </section>

      <section className="panel list-panel" aria-label="Daftar posisi biller">
        <header className="panel-head panel-head-padded">
          <div>
            <h3>Biller terpantau</h3>
            <p className="panel-subtitle">
              {rows.length} posisi · klik baris untuk memilih di peta
            </p>
          </div>
          <span className="badge">Terbaru</span>
        </header>

        <div className="table-scroll">
          <table className="data-table gps-table">
            <thead>
              <tr>
                <th scope="col">Biller</th>
                <th scope="col">Wilayah / ULP</th>
                <th scope="col">Status</th>
                <th scope="col">Umur</th>
                <th scope="col">Koordinat</th>
                <th scope="col">Akurasi</th>
                <th scope="col">Direkam</th>
              </tr>
            </thead>
            <tbody>
              {rows.length === 0 ? (
                <tr>
                  <td className="empty-row" colSpan={7}>
                    Belum ada posisi biller yang diterima pada cakupan ini.
                  </td>
                </tr>
              ) : (
                rows.map((row) => {
                  const rowStatus = gpsStatusFor(row.age_seconds);
                  const isSelected = row.profile_id === selectedId;

                  return (
                    <tr
                      key={row.profile_id}
                      className={isSelected ? "is-selected" : undefined}
                      onClick={() => setSelectedId(row.profile_id)}
                    >
                      <td>
                        <button
                          className="gps-row-select"
                          type="button"
                          onClick={() => setSelectedId(row.profile_id)}
                          aria-pressed={isSelected}
                        >
                          <span className="cell-strong">{gpsDisplayName(row)}</span>
                          <span className="cell-sub">
                            {row.username || row.biller_id || row.role || "—"}
                          </span>
                        </button>
                      </td>
                      <td>
                        {row.region_name || "—"}
                        <span className="cell-sub">{row.ulp_name || "—"}</span>
                      </td>
                      <td>
                        <Badge tone={rowStatus.tone}>{rowStatus.label}</Badge>
                      </td>
                      <td>{gpsAgeLabel(row.age_seconds)}</td>
                      <td className="mono">
                        {gpsCoordinate(row.latitude)}, {gpsCoordinate(row.longitude)}
                      </td>
                      <td>
                        {row.accuracy_m === null
                          ? "—"
                          : `${Math.round(row.accuracy_m)} m`}
                      </td>
                      <td>{formatDateTime(row.recorded_at)}</td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      </section>

      <p className="page-foot">
        Posisi berasal dari RPC admin_live_biller_locations yang terscope ULP;
        jejak memakai RPC admin_biller_location_history dengan retensi 30 hari.
        Alamat diambil dari reverse geocoding OpenStreetMap untuk koordinat
        terakhir; bila layanan alamat tidak menjawab, hanya koordinat yang
        ditampilkan.
      </p>
    </>
  );
}
