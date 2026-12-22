import { requireStaff } from "@/lib/auth";
import { formatCurrency, formatPeriod } from "@/lib/format";
import { formatDateTime } from "@/lib/format-datetime";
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

type PrintLogRow = {
  id: string;
  biller_id: string | null;
  username: string | null;
  full_name: string | null;
  ulp_name: string | null;
  transaction_id: string | null;
  customer_id: string | null;
  customer_name: string | null;
  period: string | null;
  category: string | null;
  amount: number | null;
  admin_bank: number | null;
  penalty: number | null;
  total_amount: number | null;
  payment_method: string | null;
  payment_status: string | null;
  stand_meter: string | null;
  tarif_daya: string | null;
  meter_no: string | null;
  printed_at: string | null;
  recorded_at: string | null;
  app_version: string | null;
  paper_width: number | null;
  total_count: number | string | null;
};

const JAKARTA_OFFSET = "+07:00";
const UNPAID_STATUSES = new Set(["UNPAID", "BELUM DIBAYAR", "PENDING"]);

function jakartaDate(daysAgo: number) {
  const date = new Date(Date.now() - daysAgo * 24 * 60 * 60 * 1000);
  return new Intl.DateTimeFormat("en-CA", {
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    timeZone: "Asia/Jakarta",
  }).format(date);
}

function cleanDate(value: QueryValue) {
  const raw = cleanQuery(value);
  return /^\d{4}-\d{2}-\d{2}$/.test(raw) ? raw : "";
}

function jakartaBoundary(date: string, endOfDay: boolean) {
  return `${date}T${endOfDay ? "23:59:59.999" : "00:00:00"}${JAKARTA_OFFSET}`;
}

function periodLabel(period: string | null) {
  const values = (period ?? "")
    .split(",")
    .map((value) => value.trim())
    .filter(Boolean);

  return values.length > 0 ? values.map(formatPeriod).join(" / ") : "—";
}

function isUnpaid(status: string | null | undefined) {
  return UNPAID_STATUSES.has((status ?? "").trim().toUpperCase());
}

function invoiceTotal(row: PrintLogRow) {
  if (typeof row.total_amount === "number" && row.total_amount > 0) {
    return row.total_amount;
  }

  return (row.amount ?? 0) + (row.admin_bank ?? 0) + (row.penalty ?? 0);
}

interface PageProps {
  searchParams: Promise<{
    q?: QueryValue;
    page?: QueryValue;
    from?: QueryValue;
    to?: QueryValue;
    biller?: QueryValue;
  }>;
}

export default async function PrintHistoryPage({ searchParams }: PageProps) {
  const params = await searchParams;
  const q = cleanQuery(params.q);
  const billerFilter = cleanQuery(params.biller);
  const page = parsePage(params.page);

  const defaultFrom = jakartaDate(7);
  const defaultTo = jakartaDate(0);
  const requestedFrom = cleanDate(params.from) || defaultFrom;
  const requestedTo = cleanDate(params.to) || defaultTo;
  const [fromDate, toDate] =
    requestedFrom > requestedTo
      ? [requestedTo, requestedFrom]
      : [requestedFrom, requestedTo];

  const { supabase, profile } = await requireStaff();
  const noScope = profile.role === "SUPERVISOR" && !profile.ulp_id;

  let rows: PrintLogRow[] = [];
  let total = 0;
  let error: string | null = null;

  if (!noScope) {
    const result = await supabase.rpc("admin_invoice_print_logs", {
      p_from: jakartaBoundary(fromDate, false),
      p_to: jakartaBoundary(toDate, true),
      p_biller: billerFilter || null,
      p_search: q || null,
      p_limit: PAGE_SIZE,
      p_offset: (page - 1) * PAGE_SIZE,
    });

    if (result.error) {
      console.error(
        "Gagal memuat riwayat cetak invoice:",
        result.error.message,
      );
      error =
        "Riwayat cetak belum dapat dimuat dari server. Coba lagi setelah pembaruan database diterapkan.";
    } else {
      rows = (result.data ?? []) as PrintLogRow[];
      const firstTotal = Number(rows[0]?.total_count ?? 0);
      total = Number.isFinite(firstTotal) ? firstTotal : 0;
    }
  }

  const unpaidOnPage = rows.filter((row) =>
    isUnpaid(row.payment_status),
  ).length;
  const billersOnPage = new Set(
    rows.map((row) => row.biller_id || row.username || row.full_name || "—"),
  ).size;

  return (
    <main className="content">
      <PageHeader
        title="Riwayat Cetak"
        description="Log invoice yang berhasil dicetak biller. Status pembayaran mengikuti data billing terkini, bukan snapshot saat cetak; halaman ini hanya membaca dan mengikuti scope ULP."
        total={noScope ? 0 : total}
        unit="Cetakan"
      />

      <div className="page-actions">
        <span className="badge badge-blue">Read-only · scope ULP</span>
        <span className="badge badge-green">Status billing terkini</span>
      </div>

      {noScope ? (
        <p className="empty-state" role="status">
          Akun supervisor ini belum memiliki ULP, sehingga tidak ada riwayat
          cetak yang dapat ditampilkan.
        </p>
      ) : (
        <>
          <SmartFilter
            action="/dashboard/print-history"
            q={q}
            placeholder="Nama, ID pelanggan, atau ID transaksi…"
            resetHref="/dashboard/print-history"
            ariaLabel="Filter riwayat cetak"
            activeCount={billerFilter ? 1 : 0}
            primary={
              <>
                <label className="field filter-field">
                  <span>Dari tanggal</span>
                  <input type="date" name="from" defaultValue={fromDate} />
                </label>
                <label className="field filter-field">
                  <span>Sampai tanggal</span>
                  <input
                    type="date"
                    name="to"
                    defaultValue={toDate}
                    max={defaultTo}
                  />
                </label>
              </>
            }
            advanced={
              <label className="field filter-field">
                <span>Biller</span>
                <input
                  type="search"
                  name="biller"
                  defaultValue={billerFilter}
                  placeholder="username / ID"
                  maxLength={60}
                />
              </label>
            }
          />

          {error ? (
            <p className="error-banner" role="alert">
              {error}
            </p>
          ) : null}

          <section className="kpi-grid" aria-label="Ringkasan riwayat cetak">
            <article className="kpi-card">
              <p className="kpi-label">Total cetakan</p>
              <p className="kpi-value">{total.toLocaleString("id-ID")}</p>
              <p className="kpi-note">sesuai filter waktu dan biller</p>
            </article>
            <article className="kpi-card">
              <p className="kpi-label">Belum dibayar</p>
              <p className="kpi-value">{unpaidOnPage}</p>
              <p className="kpi-note">status billing terkini di halaman ini</p>
            </article>
            <article className="kpi-card">
              <p className="kpi-label">Biller tercatat</p>
              <p className="kpi-value">{billersOnPage}</p>
              <p className="kpi-note">di halaman ini</p>
            </article>
            <article className="kpi-card">
              <p className="kpi-label">Rentang</p>
              <p className="kpi-value kpi-value-small">
                {fromDate} — {toDate}
              </p>
              <p className="kpi-note">zona waktu Asia/Jakarta</p>
            </article>
          </section>

          <section className="panel list-panel" aria-label="Log cetak invoice">
            <div className="table-scroll">
              <table className="data-table print-history-table">
                <thead>
                  <tr>
                    <th scope="col">Waktu cetak</th>
                    <th scope="col">Biller</th>
                    <th scope="col">Pelanggan</th>
                    <th scope="col">ID pelanggan / transaksi</th>
                    <th scope="col">Periode</th>
                    <th scope="col">Status</th>
                    <th scope="col" className="num">
                      RPTAG
                    </th>
                    <th scope="col" className="num">
                      Admin bank
                    </th>
                    <th scope="col" className="num">
                      Denda
                    </th>
                    <th scope="col" className="num">
                      Total invoice
                    </th>
                    <th scope="col">Metode / aplikasi</th>
                  </tr>
                </thead>
                <tbody>
                  {rows.length === 0 ? (
                    <EmptyRow colSpan={11}>
                      {error
                        ? "Riwayat cetak tidak tersedia pada filter ini."
                        : "Belum ada invoice yang berhasil dicetak pada filter ini."}
                    </EmptyRow>
                  ) : (
                    rows.map((row) => (
                      <tr key={row.id}>
                        <td>
                          {formatDateTime(row.printed_at)}
                          <span className="cell-sub">
                            diterima {formatDateTime(row.recorded_at)}
                          </span>
                        </td>
                        <td>
                          <span className="cell-strong">
                            {row.full_name || row.username || "—"}
                          </span>
                          <span className="cell-sub">
                            {[row.username, row.biller_id, row.ulp_name]
                              .filter(Boolean)
                              .join(" · ") || "—"}
                          </span>
                        </td>
                        <td>
                          <span className="cell-strong">
                            {row.customer_name || "—"}
                          </span>
                          <span className="cell-sub">{row.category || "—"}</span>
                        </td>
                        <td className="mono">
                          {row.customer_id || "—"}
                          <span className="cell-sub">
                            {row.transaction_id || "—"}
                          </span>
                        </td>
                        <td>{periodLabel(row.period)}</td>
                        <td>
                          <StatusBadge status={row.payment_status} />
                        </td>
                        <td className="num">{formatCurrency(row.amount ?? 0)}</td>
                        <td className="num">
                          {formatCurrency(row.admin_bank ?? 0)}
                        </td>
                        <td className="num">
                          {formatCurrency(row.penalty ?? 0)}
                        </td>
                        <td className="num">
                          <strong>
                            {formatCurrency(invoiceTotal(row))}
                          </strong>
                        </td>
                        <td>
                          {row.payment_method || "—"}
                          <span className="cell-sub">
                            {[
                              row.app_version ? `app ${row.app_version}` : null,
                              row.paper_width ? `${row.paper_width} mm` : null,
                            ]
                              .filter(Boolean)
                              .join(" · ") || "—"}
                          </span>
                        </td>
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>

            <Pagination
              path="/dashboard/print-history"
              page={page}
              total={total}
              params={{
                q,
                from: fromDate,
                to: toDate,
                biller: billerFilter,
              }}
            />
          </section>

          <p className="page-foot">
            Hanya cetakan yang berhasil yang dicatat. Status pembayaran dihitung
            ulang dari billing terkini, sehingga invoice yang sudah lunas tidak
            lagi tampil sebagai belum dibayar. Log disimpan hingga 1 tahun.
          </p>
        </>
      )}
    </main>
  );
}
