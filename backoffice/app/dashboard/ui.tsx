import Link from "next/link";
import type { ReactNode } from "react";
import { formatNumber } from "@/lib/format";
import { ScrollHeading } from "./scroll-heading";

export const PAGE_SIZE = 25;

export type QueryValue = string | string[] | undefined;

export function firstValue(value: QueryValue) {
  return Array.isArray(value) ? value[0] : value;
}

export function parsePage(value: QueryValue) {
  const raw = Number(firstValue(value));
  return Number.isInteger(raw) && raw > 0 ? raw : 1;
}

/**
 * Membersihkan kata kunci agar aman dipakai pada filter PostgREST `or`.
 * Koma, tanda kurung, dan wildcard milik kita sendiri bisa memecah ekspresi.
 */
export function cleanQuery(value: QueryValue) {
  const raw = firstValue(value) ?? "";
  return raw
    .replace(/[%(),*\\]/g, " ")
    .replace(/\s+/g, " ")
    .trim()
    .slice(0, 60);
}

export function comparePeriod(value: QueryValue) {
  const raw = (firstValue(value) ?? "").replace("-", "");
  if (!/^\d{6}$/.test(raw)) {
    return null;
  }

  const month = Number(raw.slice(4, 6));
  return month >= 1 && month <= 12 ? raw : null;
}

export function buildHref(
  path: string,
  params: Record<string, string | number | null | undefined>,
) {
  const search = new URLSearchParams();

  for (const [key, value] of Object.entries(params)) {
    if (value !== null && value !== undefined && String(value) !== "") {
      search.set(key, String(value));
    }
  }

  const query = search.toString();
  return query ? `${path}?${query}` : path;
}

export function PageHeader({
  title,
  total,
  unit,
  extras,
}: {
  title: string;
  description?: string;
  total?: number;
  unit?: string;
  extras?: Array<{ label: string; value: string | number }>;
}) {
  return (
    <section className="list-head">
      <div>
        <p className="eyebrow">BMAX SuperApps · Backoffice</p>
        <ScrollHeading as="h1" text={title} />
      </div>
      {typeof total === "number" || extras?.length ? (
        <div className="list-meta">
          {typeof total === "number" ? (
            <div className="list-count">
              <span>{unit ?? "Total"}</span>
              <strong>{formatNumber(total)}</strong>
            </div>
          ) : null}
          {extras?.map((extra) => (
            <div className="list-count" key={extra.label}>
              <span>{extra.label}</span>
              <strong>
                {typeof extra.value === "number"
                  ? formatNumber(extra.value)
                  : extra.value}
              </strong>
            </div>
          ))}
        </div>
      ) : null}
    </section>
  );
}

export function SearchForm({
  action,
  q,
  placeholder,
  children,
}: {
  action: string;
  q: string;
  placeholder: string;
  children?: ReactNode;
}) {
  return (
    <form className="list-toolbar" method="get" action={action}>
      <label className="field search-field">
        <span>Cari</span>
        <input
          type="search"
          name="q"
          defaultValue={q}
          placeholder={placeholder}
          maxLength={60}
        />
      </label>
      {children}
      <button className="button button-primary" type="submit">
        Cari
      </button>
      <Link className="button button-ghost" href={action}>
        Reset
      </Link>
    </form>
  );
}

/**
 * Compact Smart Filter: pencarian dan filter utama tetap terlihat; filter
 * tambahan dibuka lewat tombol Filter agar toolbar tetap satu baris.
 */
export function SmartFilter({
  action,
  q = "",
  placeholder = "Cari…",
  search = true,
  primary,
  advanced,
  hidden,
  activeCount = 0,
  submitLabel = "Terapkan",
  resetHref,
  resetLabel = "Reset",
  actions,
  ariaLabel,
}: {
  action: string;
  q?: string;
  placeholder?: string;
  search?: boolean;
  primary?: ReactNode;
  advanced?: ReactNode;
  hidden?: ReactNode;
  activeCount?: number;
  submitLabel?: string;
  resetHref: string;
  resetLabel?: string;
  actions?: ReactNode;
  ariaLabel?: string;
}) {
  return (
    <form
      className="smart-filter"
      method="get"
      action={action}
      aria-label={ariaLabel}
    >
      {hidden}
      <div className="smart-filter-row">
        {search ? (
          <label className="field smart-filter-search">
            <span>Cari</span>
            <input
              type="search"
              name="q"
              defaultValue={q}
              placeholder={placeholder}
              maxLength={60}
              aria-label="Cari"
            />
          </label>
        ) : null}

        {primary}

        {advanced ? (
          <details className="smart-filter-more">
            <summary className="smart-filter-toggle">
              <svg
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.8"
                strokeLinecap="round"
                aria-hidden="true"
              >
                <path d="M4 6h16M7 12h10M10 18h4" />
              </svg>
              Filter
              {activeCount > 0 ? (
                <span className="smart-filter-count">{activeCount}</span>
              ) : null}
            </summary>
            <div className="smart-filter-panel">
              <p className="smart-filter-panel-label">Filter tambahan</p>
              {advanced}
            </div>
          </details>
        ) : null}

        <div className="smart-filter-buttons">
          <button className="button button-primary smart-filter-submit" type="submit">
            {submitLabel}
          </button>
          <Link className="button button-ghost smart-filter-reset" href={resetHref}>
            {resetLabel}
          </Link>
        </div>
        {actions ? <div className="smart-filter-actions">{actions}</div> : null}
      </div>
    </form>
  );
}

export function Badge({
  children,
  tone = "muted",
}: {
  children: ReactNode;
  tone?: "green" | "amber" | "red" | "muted" | "blue";
}) {
  return <span className={`badge badge-${tone}`}>{children}</span>;
}

export function StatusBadge({ status }: { status: string | null | undefined }) {
  const value = (status ?? "").toUpperCase();

  if (value === "PAID" || value === "LUNAS" || value === "ACTIVE") {
    return (
      <Badge tone="green">
        {value === "ACTIVE" ? "Aktif" : "Lunas"}
      </Badge>
    );
  }

  if (
    value === "UNPAID" ||
    value === "BELUM DIBAYAR" ||
    value === "PENDING"
  ) {
    return <Badge tone="amber">Belum bayar</Badge>;
  }

  if (value === "INACTIVE" || value === "NONAKTIF") {
    return <Badge tone="muted">Nonaktif</Badge>;
  }

  return <Badge>{value || "—"}</Badge>;
}

export function Pagination({
  path,
  page,
  total,
  params,
}: {
  path: string;
  page: number;
  total: number;
  params: Record<string, string | number | null | undefined>;
}) {
  const pages = Math.max(1, Math.ceil(total / PAGE_SIZE));
  const start = total === 0 ? 0 : (page - 1) * PAGE_SIZE + 1;
  const end = Math.min(page * PAGE_SIZE, total);
  const previousHref = buildHref(path, { ...params, page: Math.max(1, page - 1) });
  const nextHref = buildHref(path, { ...params, page: Math.min(pages, page + 1) });

  return (
    <div className="pagination">
      <span className="pagination-info">
        {total === 0
          ? "Tidak ada baris"
          : `Menampilkan ${formatNumber(start)}–${formatNumber(end)} dari ${formatNumber(total)}`}
      </span>

      <div className="pagination-actions">
        <span className="pagination-page">
          Halaman {page} / {pages}
        </span>
        {page > 1 ? (
          <Link className="page-link" href={previousHref}>
            ← Sebelumnya
          </Link>
        ) : (
          <span className="page-link is-disabled" aria-disabled="true">
            ← Sebelumnya
          </span>
        )}
        {page < pages ? (
          <Link className="page-link" href={nextHref}>
            Berikutnya →
          </Link>
        ) : (
          <span className="page-link is-disabled" aria-disabled="true">
            Berikutnya →
          </span>
        )}
      </div>
    </div>
  );
}

export function EmptyRow({
  colSpan,
  children,
}: {
  colSpan: number;
  children?: ReactNode;
}) {
  return (
    <tr>
      <td className="empty-row" colSpan={colSpan}>
        {children ?? "Tidak ada data pada filter ini."}
      </td>
    </tr>
  );
}
