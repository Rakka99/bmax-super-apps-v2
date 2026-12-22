"use client";

import Link from "next/link";
import type { ReactNode } from "react";
import { formatNumber } from "@/lib/format";
import type { CustomerDirectoryRow } from "@/lib/directory-pages";
import { useDirectoryScroll } from "../use-directory-scroll";

type Filters = {
  q: string;
  status: string;
  biller: string;
  rbm: string;
};

function statusBadge(status: string | null) {
  const value = (status ?? "").toUpperCase();

  if (value === "ACTIVE") {
    return <span className="badge badge-green">Aktif</span>;
  }
  if (value === "INACTIVE") {
    return <span className="badge badge-muted">Nonaktif</span>;
  }

  return <span className="badge">{value || "—"}</span>;
}

export function CustomerList({
  filters,
  billerNames,
}: {
  filters: Filters;
  billerNames: Record<string, string>;
}) {
  const query = new URLSearchParams({
    q: filters.q,
    status: filters.status,
    biller: filters.biller,
    rbm: filters.rbm,
  }).toString();

  const {
    rows,
    total,
    hasMore,
    loading,
    error,
    reload,
    scrollRef,
    sentinelRef,
  } = useDirectoryScroll<CustomerDirectoryRow>("/api/customers", query);

  const body: ReactNode[] = [];
  let lastBiller: string | undefined;
  let lastRbm: string | undefined;
  let rowNumber = 0;

  for (const row of rows) {
    const billerKey = row.biller_id ?? "";
    const rbmKey = row.rbm_code ?? "";
    const billerLabel =
      billerNames[billerKey] || billerKey || "Tanpa biller";

    if (billerKey !== lastBiller) {
      body.push(
        <tr className="directory-group" key={`biller-${billerKey || "none"}`}>
          <td colSpan={11}>
            <span>{billerLabel}</span>
            <small>Biller</small>
          </td>
        </tr>,
      );
      lastBiller = billerKey;
      lastRbm = undefined;
    }

    if (rbmKey !== lastRbm) {
      body.push(
        <tr
          className="directory-subgroup"
          key={`rbm-${billerKey || "none"}-${rbmKey || "none"}`}
        >
          <td colSpan={11}>
            <span>RBM {rbmKey || "—"}</span>
          </td>
        </tr>,
      );
      lastRbm = rbmKey;
    }

    rowNumber += 1;

    body.push(
      <tr key={row.id}>
        <td className="num">{formatNumber(rowNumber)}</td>
        <td className="mono">{row.id_pelanggan || "—"}</td>
        <td className="cell-strong">{row.nama || "—"}</td>
        <td className="cell-clamp" title={row.alamat ?? ""}>
          {row.alamat || "—"}
        </td>
        <td>
          {row.tarif || "—"}
          {row.daya ? (
            <span className="cell-sub">{formatNumber(row.daya)} VA</span>
          ) : null}
        </td>
        <td className="mono">{row.gardu || "—"}</td>
        <td className="mono">{row.tiang || "—"}</td>
        <td className="mono">{row.no_meter || "—"}</td>
        <td className="mono">{row.rbm_code || "—"}</td>
        <td>{statusBadge(row.status)}</td>
        <td className="cell-actions">
          <Link
            className="button button-ghost button-small"
            href={`/dashboard/customers/${row.id}/edit`}
          >
            Ubah
          </Link>
        </td>
      </tr>,
    );
  }

  return (
    <div className="directory-block">
      <div className="directory-summary" aria-live="polite">
        <span>
          {total !== null
            ? `${formatNumber(total)} pelanggan`
            : loading
              ? "Menghitung pelanggan…"
              : `${formatNumber(rows.length)} pelanggan dimuat`}
        </span>
        <span className="directory-summary-note">
          {loading
            ? "Memuat 200 baris…"
            : "Auto-load saat scroll · tanpa paginasi"}
        </span>
      </div>

      {error ? (
        <p className="error-banner directory-error" role="alert">
          {error}{" "}
          <button className="button button-ghost" type="button" onClick={reload}>
            Coba lagi
          </button>
        </p>
      ) : null}

      <div className="directory-scroll" ref={scrollRef}>
        {rows.length === 0 && loading ? (
          <div className="directory-loading" role="status">
            <span className="monitor-spinner" aria-hidden="true" />
            Memuat data pelanggan…
          </div>
        ) : rows.length === 0 && !error ? (
          <div className="directory-empty">
            <strong>Tidak ada pelanggan pada filter ini.</strong>
            <p>Ubah kata kunci, status, biller, atau RBM.</p>
          </div>
        ) : (
          <table className="data-table directory-table">
            <thead>
              <tr>
                <th scope="col" className="num">
                  No
                </th>
                <th scope="col">IDPEL</th>
                <th scope="col">Nama</th>
                <th scope="col">Alamat</th>
                <th scope="col">Tarif / Daya</th>
                <th scope="col">Gardu</th>
                <th scope="col">Tiang</th>
                <th scope="col">No meter</th>
                <th scope="col">RBM</th>
                <th scope="col">Status</th>
                <th scope="col">Aksi</th>
              </tr>
            </thead>
            <tbody>{body}</tbody>
          </table>
        )}

        {rows.length > 0 ? (
          <div className="directory-sentinel" ref={sentinelRef}>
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
              `Selesai — semua ${formatNumber(rows.length)} pelanggan sudah dimuat.`
            )}
          </div>
        ) : null}
      </div>
    </div>
  );
}
