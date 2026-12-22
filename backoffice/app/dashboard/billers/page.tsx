import Link from "next/link";
import { requireStaff } from "@/lib/auth";
import {
  gpsAgeLabel,
  gpsStatusFor,
  isGpsLocationValid,
  type LiveBillerLocation,
} from "@/lib/live-gps";
import {
  Badge,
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

const BILLER_COLUMNS =
  "id,email,full_name,role,active,ulp_id,biller_id,username";

type BillerRow = {
  id: string;
  email: string | null;
  full_name: string | null;
  role: string;
  active: boolean | null;
  ulp_id: string | null;
  biller_id: string | null;
  username: string | null;
};

interface PageProps {
  searchParams: Promise<{
    q?: QueryValue;
    page?: QueryValue;
    status?: QueryValue;
    ok?: QueryValue;
    error?: QueryValue;
  }>;
}

export default async function BillersPage({ searchParams }: PageProps) {
  const params = await searchParams;
  const q = cleanQuery(params.q);
  const page = parsePage(params.page);
  const statusRaw = firstValue(params.status) ?? "";
  const status = statusRaw === "aktif" || statusRaw === "nonaktif" ? statusRaw : null;

  const { supabase, profile } = await requireStaff();
  const noScope = profile.role === "SUPERVISOR" && !profile.ulp_id;

  let rows: BillerRow[] = [];
  let total = 0;
  let error: string | null = null;
  const ulpNames = new Map<string, string>();
  const liveLocations = new Map<string, LiveBillerLocation>();

  if (!noScope) {
    const { data: ulpRows } = await supabase.from("ulps").select("id,name");

    for (const ulp of ulpRows ?? []) {
      ulpNames.set(ulp.id, ulp.name);
    }

    // Kolom posisi terakhir memakai RPC live GPS yang sudah terscope ULP.
    // Kegagalan RPC tidak boleh menggagalkan daftar biller.
    const liveResult = await supabase.rpc("admin_live_biller_locations");

    if (liveResult.error) {
      console.error(
        "Gagal memuat posisi terakhir biller:",
        liveResult.error.message,
      );
    } else {
      for (const location of (liveResult.data ?? []) as LiveBillerLocation[]) {
        liveLocations.set(location.profile_id, location);
      }
    }

    const from = (page - 1) * PAGE_SIZE;

    let request = supabase
      .from("profiles")
      .select(BILLER_COLUMNS, { count: "exact" })
      .eq("role", "BILLER");

    if (status === "aktif") {
      request = request.eq("active", true);
    } else if (status === "nonaktif") {
      request = request.eq("active", false);
    }

    if (q) {
      const like = `%${q}%`;
      request = request.or(
        ["full_name", "username", "email"]
          .map((column) => `${column}.ilike.${like}`)
          .join(","),
      );
    }

    const { data, count, error: queryError } = await request
      .order("full_name", { ascending: true })
      .order("id", { ascending: true })
      .range(from, from + PAGE_SIZE - 1);

    if (queryError) {
      console.error("Gagal memuat biller:", queryError.message);
      error = "Data biller belum dapat dimuat.";
    } else {
      rows = (data ?? []) as BillerRow[];
      total = count ?? 0;
    }
  }

  return (
    <main className="content">
      <PageHeader
        title="Biller"
        description="Akun biller dalam cakupan ULP. Hanya profil aktif maupun nonaktif yang tercakup RLS yang ditampilkan."
        total={noScope ? 0 : total}
        unit="Biller"
      />

      {typeof params.ok === "string" && params.ok ? (
        <p className="success-banner">{params.ok}</p>
      ) : null}
      {typeof params.error === "string" && params.error ? (
        <p className="error-banner" role="alert">
          {params.error}
        </p>
      ) : null}

      {noScope ? (
        <p className="empty-state" role="status">
          Akun supervisor ini belum memiliki ULP, sehingga tidak ada biller yang
          dapat ditampilkan.
        </p>
      ) : (
        <>
          <SmartFilter
            action="/dashboard/billers"
            q={q}
            placeholder="Nama, username, atau email…"
            resetHref="/dashboard/billers"
            ariaLabel="Filter biller"
            primary={
              <label className="field select-field">
                <span>Status</span>
                <select name="status" defaultValue={status ?? ""}>
                  <option value="">Semua status</option>
                  <option value="aktif">Aktif</option>
                  <option value="nonaktif">Nonaktif</option>
                </select>
              </label>
            }
          />

          {error ? (
            <p className="error-banner" role="alert">
              {error} Coba muat ulang halaman.
            </p>
          ) : null}

          <section className="panel list-panel" aria-label="Daftar biller">
            <div className="table-scroll">
              <table className="data-table">
                <thead>
                  <tr>
                    <th scope="col">Nama</th>
                    <th scope="col">Username</th>
                    <th scope="col">Email</th>
                    <th scope="col">ULP</th>
                    <th scope="col">Kode biller</th>
                    <th scope="col">Status</th>
                    <th scope="col">Posisi terakhir</th>
                    <th scope="col">Aktivitas</th>
                    {profile.role === "ADMIN" ? <th scope="col">Aksi</th> : null}
                  </tr>
                </thead>
                <tbody>
                  {rows.length === 0 ? (
                    <EmptyRow colSpan={profile.role === "ADMIN" ? 9 : 8}>
                      {q
                        ? `Tidak ada biller yang cocok dengan “${q}”.`
                        : "Belum ada biller pada filter ini."}
                    </EmptyRow>
                  ) : (
                    rows.map((row) => {
                      const live = liveLocations.get(row.id) ?? null;
                      const liveStatus = live
                        ? gpsStatusFor(live.age_seconds)
                        : null;
                      const liveValid = live
                        ? isGpsLocationValid(live)
                        : false;

                      return (
                      <tr key={row.id}>
                        <td className="cell-strong">
                          {row.full_name || "—"}
                          {row.role !== "BILLER" ? (
                            <span className="cell-sub">{row.role}</span>
                          ) : null}
                        </td>
                        <td className="mono">{row.username || "—"}</td>
                        <td>{row.email || "—"}</td>
                        <td>
                          {row.ulp_id
                            ? ulpNames.get(row.ulp_id) ?? "ULP tidak dikenal"
                            : "—"}
                        </td>
                        <td className="mono">{row.biller_id || "—"}</td>
                        <td>
                          <StatusBadge status={row.active ? "ACTIVE" : "INACTIVE"} />
                        </td>
                        <td>
                          {live && liveValid && liveStatus ? (
                            <>
                              <Badge tone={liveStatus.tone}>
                                {liveStatus.label}
                              </Badge>
                              <span className="cell-sub">
                                {gpsAgeLabel(live.age_seconds)} lalu
                              </span>
                              <Link
                                className="cell-link"
                                href={`/dashboard/gps?profile=${encodeURIComponent(
                                  row.id,
                                )}`}
                              >
                                Lihat peta
                              </Link>
                            </>
                          ) : (
                            <span className="cell-sub">
                              Belum ada heartbeat
                            </span>
                          )}
                        </td>
                        <td className="cell-actions">
                          {row.biller_id || row.username ? (
                            <Link
                              className="button button-ghost button-small"
                              href={`/dashboard/transactions?biller=${encodeURIComponent(
                                row.biller_id || row.username || "",
                              )}`}
                            >
                              Aktivitas
                            </Link>
                          ) : (
                            "—"
                          )}
                        </td>
                        {profile.role === "ADMIN" ? (
                          <td className="cell-actions">
                            <Link
                              className="button button-ghost button-small"
                              href={`/dashboard/billers/${row.id}/edit`}
                            >
                              Ubah
                            </Link>
                          </td>
                        ) : null}
                      </tr>
                      );
                    })
                  )}
                </tbody>
              </table>
            </div>

            <Pagination
              path="/dashboard/billers"
              page={page}
              total={total}
              params={{
                q: firstValue(params.q) ?? "",
                status: status ?? "",
              }}
            />
          </section>
        </>
      )}
    </main>
  );
}
