import { requireStaff } from "@/lib/auth";
import {
  billerFilterLabel,
  buildBillerDirectory,
  type BillerDirectory,
} from "@/lib/biller-directory";
import { normalizeBillingCategory } from "@/lib/directory-pages";
import {
  PageHeader,
  SmartFilter,
  cleanQuery,
  comparePeriod,
  firstValue,
  type QueryValue,
} from "../ui";
import { BillingList } from "./billing-list";

const BILLER_PROFILE_COLUMNS = "biller_id,username,full_name,active";
const CRUD_TEST_PERIOD = "209912";

function toMonthInput(period: string | null) {
  return period ? `${period.slice(0, 4)}-${period.slice(4, 6)}` : "";
}

function currentPeriodValue() {
  const now = new Date();
  return `${now.getFullYear()}${String(now.getMonth() + 1).padStart(2, "0")}`;
}

function safeRequestedPeriod(period: string | null) {
  if (!period || period === CRUD_TEST_PERIOD || period > currentPeriodValue()) {
    return null;
  }
  return period;
}

interface PageProps {
  searchParams: Promise<{
    q?: QueryValue;
    period?: QueryValue;
    status?: QueryValue;
    category?: QueryValue;
    biller?: QueryValue;
    rbm?: QueryValue;
    ok?: QueryValue;
    error?: QueryValue;
  }>;
}

export default async function BillingsPage({ searchParams }: PageProps) {
  const params = await searchParams;
  const q = cleanQuery(params.q);
  const requestedPeriod = safeRequestedPeriod(comparePeriod(params.period));
  const statusRaw = (firstValue(params.status) ?? "").toUpperCase();
  const status =
    statusRaw === "PAID" || statusRaw === "UNPAID" ? statusRaw : "";
  const category = normalizeBillingCategory(firstValue(params.category) ?? "");
  const billerId = cleanQuery(params.biller);
  const rbm = cleanQuery(params.rbm);

  const { supabase, profile } = await requireStaff();
  const noScope = profile.role === "SUPERVISOR" && !profile.ulp_id;

  let period = requestedPeriod;
  let directory: BillerDirectory = buildBillerDirectory([]);
  let metaError: string | null = null;

  if (!noScope) {
    const [billerResult, latestResult] = await Promise.all([
      supabase
        .from("profiles")
        .select(BILLER_PROFILE_COLUMNS)
        .eq("role", "BILLER")
        .order("full_name", { ascending: true })
        .limit(500),
      requestedPeriod
        ? Promise.resolve({ data: null, error: null })
        : supabase
            .from("billings")
            .select("period")
            .neq("period", CRUD_TEST_PERIOD)
            .lte("period", currentPeriodValue())
            .order("period", { ascending: false })
            .limit(1)
            .maybeSingle(),
    ]);

    if (billerResult.error) {
      console.error("Gagal memuat nama biller:", billerResult.error.message);
      metaError = "Nama biller belum dapat dimuat.";
    } else {
      directory = buildBillerDirectory(billerResult.data);
    }

    if (!period) {
      period = comparePeriod(latestResult?.data?.period ?? "");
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
        title="Tagihan"
        description="Tagihan per periode dengan scope ULP dari profil, dikelompokkan per biller dan RBM. Gunakan pencarian serta filter status, biller, dan RBM; daftar memuat otomatis saat scroll tanpa paginasi."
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

      {noScope ? (
        <p className="empty-state" role="status">
          Akun supervisor ini belum memiliki ULP, sehingga tidak ada tagihan
          yang dapat ditampilkan.
        </p>
      ) : (
        <>
          <SmartFilter
            action="/dashboard/billings"
            q={q}
            placeholder="IDPEL atau nama pelanggan…"
            resetHref="/dashboard/billings"
            ariaLabel="Filter tagihan"
            activeCount={[billerId, rbm].filter(Boolean).length}
            primary={
              <>
                <label className="field filter-field">
                  <span>Periode</span>
                  <input
                    type="month"
                    name="period"
                    defaultValue={toMonthInput(period)}
                  />
                </label>
                <label className="field select-field smart-filter-category">
                  <span>Kategori</span>
                  <select name="category" defaultValue={category}>
                    <option value="">Semua kategori</option>
                    <option value="PREVENTIF">Preventif</option>
                    <option value="KOREKTIF">Korektif</option>
                    <option value="IRISAN">Irisan</option>
                  </select>
                </label>
                <label className="field select-field">
                  <span>Status</span>
                  <select name="status" defaultValue={status}>
                    <option value="">Semua status</option>
                    <option value="PAID">Lunas</option>
                    <option value="UNPAID">Belum bayar</option>
                  </select>
                </label>
              </>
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

          <section className="panel list-panel directory-panel" aria-label="Daftar tagihan">
            <BillingList
              filters={{
                q,
                period: period ?? "",
                status,
                category,
                biller: billerId,
                rbm,
              }}
              billerNames={billerNames}
            />
          </section>
        </>
      )}
    </main>
  );
}

