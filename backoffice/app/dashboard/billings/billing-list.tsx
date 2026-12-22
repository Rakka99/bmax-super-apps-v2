"use client";

import type { ReactNode } from "react";
import { formatCurrency, formatNumber, formatPeriod } from "@/lib/format";
import {
  billingInvoiceTotal,
  type BillingDirectoryRow,
} from "@/lib/directory-pages";
import { useDirectoryScroll } from "../use-directory-scroll";

type Filters = {
  q: string;
  period: string;
  status: string;
  category: string;
  biller: string;
  rbm: string;
};

function statusBadge(status: string | null) {
  const value = (status ?? "").toUpperCase();

  if (value === "PAID") {
    return <span className="badge badge-green">Lunas</span>;
  }
  if (value === "UNPAID") {
    return <span className="badge badge-amber">Belum bayar</span>;
  }

  return <span className="badge">{value || "—"}</span>;
}

export function BillingList({
  filters,
  billerNames,
}: {
  filters: Filters;
  billerNames: Record<string, string>;
}) {
  const query = new URLSearchParams({
    q: filters.q,
    period: filters.period,
    status: filters.status,
    category: filters.category,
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
  } = useDirectoryScroll<BillingDirectoryRow>("/api/billings", query);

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
          <td colSpan={10}>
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
          <td colSpan={10}>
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
        <td>{formatPeriod(row.period)}</td>
        <td>
          <span className="cell-strong mono">
            {row.customer_idpel || "—"}
          </span>
          <span className="cell-sub">
            {row.customer_nama || "Nama tidak tersedia"}
          </span>
        </td>
        <td>{row.category || "—"}</td>
        <td>{statusBadge(row.status)}</td>
        <td className="num">{formatCurrency(row.amount ?? 0)}</td>
        <td className="num">
          {formatCurrency(billingInvoiceTotal(row))}
        </td>
        <td className="mono">{row.gardu || "—"}</td>
        <td className="mono">{row.tiang || "—"}</td>
        <td className="mono">{row.rbm_code || "—"}</td>
      </tr>,
    );
  }

  return (
    <div className="directory-block">
      <div className="directory-summary" aria-live="polite">
        <span>
          {total !== null
            ? `${formatNumber(total)} tagihan`
            : loading
              ? "Menghitung tagihan…"
              : `${formatNumber(rows.length)} tagihan dimuat`}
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
            Memuat data tagihan…
          </div>
        ) : rows.length === 0 && !error ? (
          <div className="directory-empty">
            <strong>Tidak ada tagihan pada filter ini.</strong>
            <p>Ubah kata kunci, periode, kategori, status, biller, atau RBM.</p>
          </div>
        ) : (
          <table className="data-table directory-table">
            <thead>
              <tr>
                <th scope="col" className="num">
                  No
                </th>
                <th scope="col">Periode</th>
                <th scope="col">Pelanggan</th>
                <th scope="col">Kategori</th>
                <th scope="col">Status</th>
                <th scope="col" className="num">
                  RPTAG
                </th>
                <th scope="col" className="num">
                  Total invoice
                </th>
                <th scope="col">Gardu</th>
                <th scope="col">Tiang</th>
                <th scope="col">RBM</th>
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
              `Selesai — semua ${formatNumber(rows.length)} tagihan sudah dimuat.`
            )}
          </div>
        ) : null}
      </div>
    </div>
  );
}
