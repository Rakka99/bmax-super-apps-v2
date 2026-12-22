import Link from "next/link";
import { requireStaff } from "@/lib/auth";
import { formatDateTime } from "@/lib/format-datetime";
import {
  Badge,
  EmptyRow,
  PAGE_SIZE,
  PageHeader,
  SmartFilter,
  buildHref,
  cleanQuery,
  firstValue,
  parsePage,
  type QueryValue,
} from "../ui";

type AuditRow = {
  id: string;
  action: string | null;
  module: string | null;
  actor_id: string | null;
  actor_name: string | null;
  actor_role: string | null;
  entity: string | null;
  entity_id: string | null;
  details: string | null;
  result: string | null;
  created_at: string | null;
};

function ResultBadge({ value }: { value: string | null }) {
  const result = (value ?? "OK").toUpperCase();

  if (result === "OK" || result === "SUCCESS") {
    return <Badge tone="green">{result}</Badge>;
  }
  if (result === "WARN" || result === "WARNING") {
    return <Badge tone="amber">{result}</Badge>;
  }
  return <Badge tone="red">{result || "—"}</Badge>;
}

interface PageProps {
  searchParams: Promise<{ q?: QueryValue; page?: QueryValue }>;
}

export default async function AuditPage({ searchParams }: PageProps) {
  const params = await searchParams;
  const q = cleanQuery(params.q);
  const page = parsePage(params.page);
  const offset = (page - 1) * PAGE_SIZE;

  const { supabase } = await requireStaff();
  let rows: AuditRow[] = [];
  let error: string | null = null;

  const result = await supabase.rpc("admin_list_audit_logs", {
    p_search: q,
    p_limit: PAGE_SIZE + 1,
    p_offset: offset,
  });

  if (result.error) {
    console.error("Gagal memuat audit:", result.error.message);
    error = "Riwayat audit belum dapat dimuat.";
  } else {
    rows = (result.data ?? []) as AuditRow[];
  }

  const hasNext = rows.length > PAGE_SIZE;
  const visible = rows.slice(0, PAGE_SIZE);
  const previousHref = buildHref("/dashboard/audit", {
    q,
    page: Math.max(1, page - 1),
  });
  const nextHref = buildHref("/dashboard/audit", { q, page: page + 1 });

  return (
    <main className="content">
      <PageHeader
        title="Audit Aktivitas"
        description="Riwayat aksi kritikal dari tabel audit server. RPC memeriksa role ADMIN/SUPERVISOR dan cakupan akses; halaman ini tidak menulis atau mengubah log."
        total={visible.length}
        unit="Baris ini"
      />

      <div className="page-actions">
        <span className="badge badge-blue">Read-only · server audit</span>
      </div>

      <SmartFilter
        action="/dashboard/audit"
        q={q}
        placeholder="Aksi, aktor, entitas, atau detail…"
        resetHref="/dashboard/audit"
        ariaLabel="Cari audit aktivitas"
      />

      {error ? (
        <p className="error-banner" role="alert">
          {error} Coba muat ulang halaman.
        </p>
      ) : null}

      <section className="panel list-panel" aria-label="Riwayat audit">
        <div className="table-scroll">
          <table className="data-table">
            <thead>
              <tr>
                <th scope="col">Waktu</th>
                <th scope="col">Aktor</th>
                <th scope="col">Aksi / modul</th>
                <th scope="col">Entitas</th>
                <th scope="col">Detail</th>
                <th scope="col">Hasil</th>
              </tr>
            </thead>
            <tbody>
              {visible.length === 0 ? (
                <EmptyRow colSpan={6}>
                  {q
                    ? `Tidak ada audit yang cocok dengan “${q}”.`
                    : "Belum ada audit pada halaman ini."}
                </EmptyRow>
              ) : (
                visible.map((row) => (
                  <tr key={row.id}>
                    <td>{formatDateTime(row.created_at)}</td>
                    <td>
                      <span className="cell-strong">
                        {row.actor_name || "—"}
                      </span>
                      <span className="cell-sub">{row.actor_role || "—"}</span>
                    </td>
                    <td>
                      <span className="cell-strong">{row.action || "—"}</span>
                      <span className="cell-sub">{row.module || "—"}</span>
                    </td>
                    <td>
                      {row.entity || "—"}
                      {row.entity_id ? (
                        <span className="cell-sub mono">{row.entity_id}</span>
                      ) : null}
                    </td>
                    <td className="cell-wrap" title={row.details ?? ""}>
                      {row.details || "—"}
                    </td>
                    <td>
                      <ResultBadge value={row.result} />
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>

        <div className="pagination">
          <span className="pagination-info">
            {visible.length === 0
              ? "Tidak ada baris"
              : `Menampilkan ${offset + 1}–${offset + visible.length}`}
          </span>
          <div className="pagination-actions">
            <span className="pagination-page">Halaman {page}</span>
            {page > 1 ? (
              <Link className="page-link" href={previousHref}>
                ← Sebelumnya
              </Link>
            ) : (
              <span className="page-link is-disabled" aria-disabled="true">
                ← Sebelumnya
              </span>
            )}
            {hasNext ? (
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
      </section>

      <p className="page-foot">
        Batas baca RPC 200 baris per permintaan; halaman ini memuat 25 baris.
        Detail sensitif tidak ditebak dari kolom lain.
      </p>
    </main>
  );
}
