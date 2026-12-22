import Link from "next/link";
import { requireStaff } from "@/lib/auth";
import {
  billerFilterLabel,
  buildBillerDirectory,
  type BillerDirectory,
} from "@/lib/biller-directory";
import {
  PageHeader,
  SmartFilter,
  cleanQuery,
  firstValue,
  type QueryValue,
} from "../ui";
import { CustomerList } from "./customer-list";

const BILLER_PROFILE_COLUMNS = "biller_id,username,full_name,active";

interface PageProps {
  searchParams: Promise<{
    q?: QueryValue;
    status?: QueryValue;
    biller?: QueryValue;
    rbm?: QueryValue;
    ok?: QueryValue;
    error?: QueryValue;
  }>;
}

export default async function CustomersPage({ searchParams }: PageProps) {
  const params = await searchParams;
  const q = cleanQuery(params.q);
  const statusRaw = (firstValue(params.status) ?? "").toUpperCase();
  const status =
    statusRaw === "ACTIVE" || statusRaw === "INACTIVE" ? statusRaw : "";
  const billerId = cleanQuery(params.biller);
  const rbm = cleanQuery(params.rbm);

  const { supabase, profile } = await requireStaff();
  const noScope = profile.role === "SUPERVISOR" && !profile.ulp_id;

  let directory: BillerDirectory = buildBillerDirectory([]);
  let metaError: string | null = null;

  if (!noScope) {
    const { data: billerProfiles, error: billerError } = await supabase
      .from("profiles")
      .select(BILLER_PROFILE_COLUMNS)
      .eq("role", "BILLER")
      .order("full_name", { ascending: true })
      .limit(500);

    if (billerError) {
      console.error("Gagal memuat nama biller:", billerError.message);
      metaError = "Nama biller belum dapat dimuat.";
    } else {
      directory = buildBillerDirectory(billerProfiles);
    }
  }

  const billerNames: Record<string, string> = {};
  for (const entry of directory.entries) {
    billerNames[entry.id] = entry.name;
    billerNames[entry.username] = entry.name;
  }

  return (
    <main className="content directory-page">
      <PageHeader
        title="Pelanggan"
        description="Daftar pelanggan dalam cakupan akun, dikelompokkan per biller dan RBM. Pencarian dan filter diproses di server oleh RLS scope profil; daftar memuat otomatis saat scroll tanpa paginasi."
      />

      {typeof params.ok === "string" && params.ok ? (
        <p className="success-banner">{params.ok}</p>
      ) : null}
      {typeof params.error === "string" && params.error ? (
        <p className="error-banner" role="alert">
          {params.error}
        </p>
      ) : null}
      {metaError ? (
        <p className="error-banner" role="alert">
          {metaError}
        </p>
      ) : null}

      {!noScope ? (
        <div className="page-actions">
          <Link className="button button-primary" href="/dashboard/customers/new">
            Tambah pelanggan
          </Link>
        </div>
      ) : null}

      {noScope ? (
        <p className="empty-state" role="status">
          Akun supervisor ini belum memiliki ULP, sehingga tidak ada pelanggan
          yang dapat ditampilkan.
        </p>
      ) : (
        <>
          <SmartFilter
            action="/dashboard/customers"
            q={q}
            placeholder="IDPEL, nama, alamat, no meter…"
            resetHref="/dashboard/customers"
            ariaLabel="Filter pelanggan"
            activeCount={[billerId, rbm].filter(Boolean).length}
            primary={
              <label className="field select-field">
                <span>Status</span>
                <select name="status" defaultValue={status}>
                  <option value="">Semua status</option>
                  <option value="ACTIVE">Aktif</option>
                  <option value="INACTIVE">Nonaktif</option>
                </select>
              </label>
            }
            advanced={
              <>
                <label className="field select-field">
                  <span>Biller</span>
                  <select name="biller" defaultValue={billerId}>
                    <option value="">Semua biller</option>
                    {billerId &&
                    !directory.entries.some(
                      (entry) =>
                        entry.id.toLowerCase() === billerId.toLowerCase(),
                    ) ? (
                      <option value={billerId}>{billerId}</option>
                    ) : null}
                    {directory.entries.map((entry) => (
                      <option key={entry.id} value={entry.id}>
                        {billerFilterLabel(entry)}
                      </option>
                    ))}
                  </select>
                </label>
                <label className="field filter-field">
                  <span>Kode RBM</span>
                  <input
                    type="search"
                    name="rbm"
                    defaultValue={rbm}
                    placeholder="mis. 53511"
                    maxLength={20}
                  />
                </label>
              </>
            }
          />

          <section className="panel list-panel directory-panel" aria-label="Daftar pelanggan">
            <CustomerList
              filters={{ q, status, biller: billerId, rbm }}
              billerNames={billerNames}
            />
          </section>
        </>
      )}
    </main>
  );
}
