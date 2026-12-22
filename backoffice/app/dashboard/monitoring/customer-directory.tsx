"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { formatNumber } from "@/lib/format";
import type {
  MonitoringCustomerFilters,
  MonitoringCustomerRow,
} from "@/lib/monitoring-customers";

const PAGE_SIZE = 200;

type ApiPayload = {
  rows?: MonitoringCustomerRow[];
  total?: number | null;
  hasMore?: boolean;
  error?: string;
};

function tarifDaya(row: MonitoringCustomerRow) {
  const tarif = row.tarif?.trim() || "";
  const daya = row.daya ? `${formatNumber(row.daya)} VA` : "";
  return [tarif, daya].filter(Boolean).join(" / ") || "—";
}

export function MonitoringCustomerDirectory({
  filters,
  billerNames,
  endpoint = "/api/monitoring/customers",
}: {
  filters: MonitoringCustomerFilters;
  billerNames: Record<string, string>;
  endpoint?: string;
}) {
  const active = Boolean(filters.period);

  const [rows, setRows] = useState<MonitoringCustomerRow[]>([]);
  const [total, setTotal] = useState<number | null>(null);
  const [hasMore, setHasMore] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const runRef = useRef(0);
  const inFlightRef = useRef(false);
  const nextOffsetRef = useRef(0);
  const scrollRef = useRef<HTMLDivElement | null>(null);
  const sentinelRef = useRef<HTMLDivElement | null>(null);

  const loadPage = useCallback(
    async (offset: number, replace: boolean) => {
      const run = runRef.current + 1;
      runRef.current = run;
      inFlightRef.current = true;
      setLoading(true);
      setError(null);

      try {
        const params = new URLSearchParams();
        params.set("period", filters.period);
        if (filters.q) params.set("q", filters.q);
        if (filters.wilayah) params.set("wilayah", filters.wilayah);
        if (filters.biller) params.set("biller", filters.biller);
        if (filters.rbm) params.set("rbm", filters.rbm);
        params.set("offset", String(offset));
        params.set("limit", String(PAGE_SIZE));

        const response = await fetch(`${endpoint}?${params.toString()}`, {
          cache: "no-store",
        });

        if (!response.ok) {
          const body = (await response.json().catch(() => null)) as
            | ApiPayload
            | null;
          throw new Error(body?.error || `HTTP ${response.status}`);
        }

        const payload = (await response.json()) as ApiPayload;

        if (run !== runRef.current) {
          return;
        }

        const nextRows = Array.isArray(payload.rows) ? payload.rows : [];

        setRows((previous) => (replace ? nextRows : [...previous, ...nextRows]));
        if (typeof payload.total === "number") {
          setTotal(payload.total);
        }
        setHasMore(Boolean(payload.hasMore));
        nextOffsetRef.current = offset + nextRows.length;
      } catch (caught) {
        if (run !== runRef.current) {
          return;
        }
        setError(
          caught instanceof Error
            ? caught.message
            : "Data pelanggan belum dapat dimuat.",
        );
        setHasMore(false);
      } finally {
        if (run === runRef.current) {
          inFlightRef.current = false;
          setLoading(false);
        }
      }
    },
    [
      endpoint,
      filters.period,
      filters.q,
      filters.wilayah,
      filters.biller,
      filters.rbm,
    ],
  );

  useEffect(() => {
    runRef.current += 1;
    inFlightRef.current = false;
    nextOffsetRef.current = 0;
    setRows([]);
    setTotal(null);
    setHasMore(false);
    setError(null);

    if (!active) {
      setLoading(false);
      return;
    }

    void loadPage(0, true);

    return () => {
      runRef.current += 1;
      inFlightRef.current = false;
    };
  }, [active, loadPage]);

  const loadMore = useCallback(() => {
    if (!active || loading || !hasMore || inFlightRef.current) {
      return;
    }
    void loadPage(nextOffsetRef.current, false);
  }, [active, hasMore, loadPage, loading]);

  useEffect(() => {
    if (!active || !hasMore || loading) {
      return;
    }

    const root = scrollRef.current;
    const target = sentinelRef.current;

    if (!root || !target) {
      return;
    }

    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          loadMore();
        }
      },
      { root, rootMargin: "240px 0px" },
    );

    observer.observe(target);
    return () => observer.disconnect();
  }, [active, hasMore, loading, loadMore]);

  if (!active) {
    return (
      <div className="monitor-customer-empty">
        <strong>Periode monitoring belum dipilih.</strong>
        <p>
          Pilih periode pada filter di atas untuk menampilkan pelanggan yang
          masih memiliki tagihan belum lunas.
        </p>
      </div>
    );
  }

  return (
    <div className="monitor-customer-directory">
      <div className="monitor-customer-summary" aria-live="polite">
        <span>
          {total !== null
            ? `${formatNumber(total)} pelanggan belum lunas`
            : loading
              ? "Menghitung pelanggan belum lunas…"
              : `${formatNumber(rows.length)} pelanggan belum lunas dimuat`}
        </span>
        <span className="monitor-customer-summary-note">
          {loading
            ? `Memuat ${formatNumber(PAGE_SIZE)} baris…`
            : "Hanya tagihan UNPAID · muat otomatis saat scroll"}
        </span>
      </div>

      {error ? (
        <p className="error-banner monitor-customer-error" role="alert">
          {error}{" "}
          <button
            className="button button-ghost"
            type="button"
            onClick={() => void loadPage(0, true)}
          >
            Coba lagi
          </button>
        </p>
      ) : null}

      <div className="monitor-customer-scroll" ref={scrollRef}>
        {rows.length === 0 && loading ? (
          <div className="monitor-customer-loading" role="status">
            <span className="monitor-spinner" aria-hidden="true" />
            Memuat pelanggan belum lunas…
          </div>
        ) : rows.length === 0 && !error ? (
          <div className="monitor-customer-empty is-inside">
            <strong>Tidak ada pelanggan belum lunas pada filter ini.</strong>
            <p>
              Semua pelanggan pada periode dan wilayah ini sudah lunas, atau
              filter pencarian terlalu sempit.
            </p>
          </div>
        ) : (
          <table className="monitor-customer-table">
            <thead>
              <tr>
                <th scope="col" className="num">
                  No
                </th>
                <th scope="col">IDPEL</th>
                <th scope="col">Nama pelanggan</th>
                <th scope="col">Alamat</th>
                <th scope="col">Tarif / Daya</th>
                <th scope="col">No meter</th>
                <th scope="col">No HP</th>
                <th scope="col">RBM</th>
                <th scope="col">Biller</th>
                <th scope="col">Wilayah</th>
                <th scope="col">Tagihan</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((row, index) => {
                const billerLabel =
                  billerNames[(row.biller_id ?? "").trim()] ||
                  row.biller_id ||
                  "—";

                return (
                  <tr key={row.id}>
                    <td className="num">{formatNumber(index + 1)}</td>
                    <td className="mono">{row.id_pelanggan || "—"}</td>
                    <td className="monitor-customer-name">
                      {row.nama || "—"}
                    </td>
                    <td className="monitor-customer-address" title={row.alamat ?? ""}>
                      {row.alamat || "—"}
                    </td>
                    <td>{tarifDaya(row)}</td>
                    <td className="mono">{row.no_meter || "—"}</td>
                    <td className="mono">{row.no_hp || "—"}</td>
                    <td className="mono">{row.rbm_code || "—"}</td>
                    <td title={billerLabel}>{billerLabel}</td>
                    <td>{row.wilayah || "—"}</td>
                    <td>
                      <span className="monitor-status is-unpaid">
                        Belum bayar
                      </span>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}

        {rows.length > 0 ? (
          <div className="monitor-customer-sentinel" ref={sentinelRef}>
            {loading ? (
              <>
                <span className="monitor-spinner" aria-hidden="true" />
                Memuat baris berikutnya…
              </>
            ) : error ? (
              "Gagal memuat baris berikutnya."
            ) : hasMore ? (
              "Scroll ke bawah untuk memuat otomatis…"
            ) : (
              `Selesai — semua ${formatNumber(rows.length)} pelanggan belum lunas sudah dimuat.`
            )}
          </div>
        ) : null}
      </div>
    </div>
  );
}
