import Link from "next/link";
import { requireAdmin } from "@/lib/auth";
import {
  EmptyRow,
  PAGE_SIZE,
  PageHeader,
  Pagination,
  SmartFilter,
  StatusBadge,
  cleanQuery,
  firstValue,
  parsePage,
  type QueryValue,
} from "../ui";

const COLUMNS = "id,username,full_name,kode_petugas,customer_count,active";

type Row = {
  id: string;
  username: string | null;
  full_name: string;
  kode_petugas: string;
  customer_count: number;
  active: boolean;
};

export default async function BillerMasterPage({
  searchParams,
}: {
  searchParams: Promise<{
    q?: QueryValue;
    page?: QueryValue;
    ok?: QueryValue;
    error?: QueryValue;
  }>;
}) {
  const params = await searchParams;
  const q = cleanQuery(params.q);
  const page = parsePage(params.page);
  const { supabase } = await requireAdmin();

  const from = (page - 1) * PAGE_SIZE;
  let request = supabase
    .from("biller_master")
    .select(COLUMNS, { count: "exact" });

  if (q) {
    const like = `%${q}%`;
    request = request.or(
      ["full_name", "username", "kode_petugas"]
        .map((column) => `${column}.ilike.${like}`)
        .join(","),
    );
  }

  const { data, count, error } = await request
    .order("full_name", { ascending: true })
    .order("id", { ascending: true })
    .range(from, from + PAGE_SIZE - 1);

  const rows = (data ?? []) as Row[];
  const total = count ?? 0;

  return (
    <main className="content">
      <PageHeader
        title="Biller Master"
        description="Data induk petugas biller: nama, username, kode petugas, dan status aktif."
        total={total}
        unit="Biller master"
      />

      {typeof params.ok === "string" && params.ok ? (
        <p className="success-banner">{params.ok}</p>
      ) : null}
      {typeof params.error === "string" && params.error ? (
        <p className="error-banner" role="alert">
          {params.error}
        </p>
      ) : null}
      {error ? (
        <p className="error-banner" role="alert">
          Data biller master belum dapat dimuat.
        </p>
      ) : null}

      <div className="page-actions">
        <Link className="button button-primary" href="/dashboard/biller-master/new">
          Tambah biller master
        </Link>
      </div>

      <SmartFilter
        action="/dashboard/biller-master"
        q={q}
        placeholder="Nama, username, atau kode petugas…"
        resetHref="/dashboard/biller-master"
        ariaLabel="Cari biller master"
      />

      <section className="panel list-panel" aria-label="Daftar biller master">
        <div className="table-scroll">
          <table className="data-table">
            <thead>
              <tr>
                <th scope="col">Nama</th>
                <th scope="col">Username</th>
                <th scope="col">Kode petugas</th>
                <th scope="col" className="num">
                  Pelanggan
                </th>
                <th scope="col">Status</th>
                <th scope="col">Aksi</th>
              </tr>
            </thead>
            <tbody>
              {rows.length === 0 ? (
                <EmptyRow colSpan={6}>
                  {q ? `Tidak ada biller master yang cocok dengan “${q}”.` : "Belum ada data."}
                </EmptyRow>
              ) : (
                rows.map((row) => (
                  <tr key={row.id}>
                    <td className="cell-strong">{row.full_name}</td>
                    <td className="mono">{row.username || "—"}</td>
                    <td className="mono">{row.kode_petugas}</td>
                    <td className="num">{row.customer_count}</td>
                    <td>
                      <StatusBadge status={row.active ? "ACTIVE" : "INACTIVE"} />
                    </td>
                    <td className="cell-actions">
                      <Link
                        className="button button-ghost button-small"
                        href={`/dashboard/biller-master/${row.id}/edit`}
                      >
                        Ubah
                      </Link>
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>

        <Pagination
          path="/dashboard/biller-master"
          page={page}
          total={total}
          params={{ q: firstValue(params.q) ?? "" }}
        />
      </section>
    </main>
  );
}
