import { requireStaff } from "@/lib/auth";
import {
  formatCurrency,
  formatDate,
  formatPeriod,
} from "@/lib/format";
import {
  currentPeriodValue,
  parsePeriod,
  toMonthInput,
} from "@/lib/periods";
import { normalizeBillingCategory } from "@/lib/directory-pages";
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

const CRUD_TEST_PERIOD = "209912";

const TRANSACTION_COLUMNS =
  "id,period,status,category,amount,admin_bank,penalty,total_amount,biller_id,ulp_id,rbm_code,due_date,updated_at,customers!inner(id_pelanggan,nama)";

type RelatedCustomer = {
  id_pelanggan: string | null;
  nama: string | null;
};

type TransactionRow = {
  id: string;
  period: string | null;
  status: string | null;
  category: string | null;
  amount: number | null;
  admin_bank: number | null;
  penalty: number | null;
  total_amount: number | null;
  biller_id: string | null;
  ulp_id: string | null;
  rbm_code: string | null;
  due_date: string | null;
  updated_at: string | null;
  customers: RelatedCustomer | RelatedCustomer[] | null;
};

function relatedCustomer(row: TransactionRow): RelatedCustomer {
  const value = Array.isArray(row.customers)
    ? row.customers[0]
    : row.customers;

  return {
    id_pelanggan: value?.id_pelanggan ?? null,
    nama: value?.nama ?? null,
  };
}

function invoiceTotal(row: TransactionRow) {
  if (typeof row.total_amount === "number" && row.total_amount > 0) {
    return row.total_amount;
  }

  return (row.amount ?? 0) + (row.admin_bank ?? 0) + (row.penalty ?? 0);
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
    page?: QueryValue;
    period?: QueryValue;
    status?: QueryValue;
    category?: QueryValue;
    biller?: QueryValue;
  }>;
}

export default async function TransactionsPage({ searchParams }: PageProps) {
  const params = await searchParams;
  const q = cleanQuery(params.q);
  const billerId = cleanQuery(params.biller);
  const page = parsePage(params.page);
  const statusRaw = (firstValue(params.status) ?? "").toUpperCase();
  const status = statusRaw === "PAID" || statusRaw === "UNPAID" ? statusRaw : null;
  const category = normalizeBillingCategory(firstValue(params.category) ?? "");

  const { supabase, profile } = await requireStaff();
  const noScope = profile.role === "SUPERVISOR" && !profile.ulp_id;
  const requestedPeriod = safeRequestedPeriod(parsePeriod(params.period));

  let period = requestedPeriod;
  let rows: TransactionRow[] = [];
  let total = 0;
  let error: string | null = null;

  if (!noScope) {
    if (!period) {
      const { data: latest } = await supabase
        .from("billings")
        .select("period")
        .neq("period", CRUD_TEST_PERIOD)
        .lte("period", currentPeriodValue())
        .order("period", { ascending: false })
        .limit(1)
        .maybeSingle();

      period = parsePeriod(latest?.period);
    }

    const from = (page - 1) * PAGE_SIZE;
    let request = supabase
      .from("billings")
      .select(TRANSACTION_COLUMNS, { count: "exact" });

    if (period) {
      request = request.eq("period", period);
    }
    if (status) {
      request = request.eq("status", status);
    }
    if (category) {
      request = request.eq("category", category);
    }
    if (billerId) {
      request = request.eq("biller_id", billerId);
    }
    if (q) {
      const like = `%${q}%`;
      request = request.or(
        `id_pelanggan.ilike.${like},nama.ilike.${like}`,
        { foreignTable: "customers" },
      );
    }

    const { data, count, error: queryError } = await request
      .order("period", { ascending: false })
      .order("id", { ascending: false })
      .range(from, from + PAGE_SIZE - 1);

    if (queryError) {
      console.error("Gagal memuat transaksi:", queryError.message);
      error = "Data transaksi belum dapat dimuat.";
    } else {
      rows = (data ?? []) as unknown as TransactionRow[];
      total = count ?? 0;
    }
  }

  return (
    <main className="content">
      <PageHeader
        title="Transaksi"
        description="Transaksi tagihan mentah dari server: RPTAG, admin bank, total invoice, status, kategori, biller, ULP, dan RBM. Halaman ini hanya membaca data; gunakan menu Tagihan untuk perubahan."
        total={noScope ? 0 : total}
        unit="Transaksi"
      />

      <div className="page-actions">
        {billerId ? (
          <span className="badge badge-blue">Biller: {billerId}</span>
        ) : null}
        <span className="badge badge-blue">Read-only · scope ULP</span>
      </div>

      {noScope ? (
        <p className="empty-state" role="status">
          Akun supervisor ini belum memiliki ULP, sehingga tidak ada transaksi
          yang dapat ditampilkan.
        </p>
      ) : (
        <>
          <SmartFilter
            action="/dashboard/transactions"
            q={q}
            placeholder="IDPEL atau nama pelanggan…"
            resetHref="/dashboard/transactions"
            ariaLabel="Filter transaksi"
            hidden={
              billerId ? (
                <input type="hidden" name="biller" value={billerId} />
              ) : null
            }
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
                <label className="field select-field">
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
                  <select name="status" defaultValue={status ?? ""}>
                    <option value="">Semua status</option>
                    <option value="PAID">Lunas</option>
                    <option value="UNPAID">Belum bayar</option>
                  </select>
                </label>
              </>
            }
          />

          {error ? (
            <p className="error-banner" role="alert">
              {error} Coba muat ulang halaman.
            </p>
          ) : null}

          <section className="panel list-panel" aria-label="Daftar transaksi">
            <div className="table-scroll">
              <table className="data-table">
                <thead>
                  <tr>
                    <th scope="col">Periode</th>
                    <th scope="col">Pelanggan</th>
                    <th scope="col">Kategori</th>
                    <th scope="col">Status</th>
                    <th scope="col" className="num">
                      RPTAG
                    </th>
                    <th scope="col" className="num">
                      Admin bank
                    </th>
                    <th scope="col" className="num">
                      Total invoice
                    </th>
                    <th scope="col">Biller</th>
                    <th scope="col">ULP / RBM</th>
                    <th scope="col">Jatuh tempo</th>
                  </tr>
                </thead>
                <tbody>
                  {rows.length === 0 ? (
                    <EmptyRow colSpan={10}>
                      {billerId
                        ? `Tidak ada transaksi untuk biller “${billerId}” pada filter ini.`
                        : q
                          ? `Tidak ada transaksi yang cocok dengan “${q}”.`
                          : "Belum ada transaksi pada filter ini."}
                    </EmptyRow>
                  ) : (
                    rows.map((row) => {
                      const customer = relatedCustomer(row);

                      return (
                        <tr key={row.id}>
                          <td>{formatPeriod(row.period)}</td>
                          <td>
                            <span className="cell-strong mono">
                              {customer.id_pelanggan || "—"}
                            </span>
                            <span className="cell-sub">
                              {customer.nama || "Nama tidak tersedia"}
                            </span>
                          </td>
                          <td>{row.category || "—"}</td>
                          <td>
                            <StatusBadge status={row.status} />
                          </td>
                          <td className="num">{formatCurrency(row.amount ?? 0)}</td>
                          <td className="num">
                            {formatCurrency(row.admin_bank ?? 0)}
                          </td>
                          <td className="num">
                            {formatCurrency(invoiceTotal(row))}
                          </td>
                          <td>{row.biller_id || "—"}</td>
                          <td>
                            {row.ulp_id || "—"}
                            <span className="cell-sub">{row.rbm_code || "—"}</span>
                          </td>
                          <td>{formatDate(row.due_date)}</td>
                        </tr>
                      );
                    })
                  )}
                </tbody>
              </table>
            </div>

            <Pagination
              path="/dashboard/transactions"
              page={page}
              total={total}
              params={{
                q: firstValue(params.q) ?? "",
                period: period ?? "",
                status: status ?? "",
                category,
                biller: billerId,
              }}
            />
          </section>

          <p className="page-foot">
            Total invoice memakai kolom server bila tersedia; fallback hanya
            jumlah RPTAG + admin bank + denda. Sumber data tetap tunduk pada RLS
            scope profil.
          </p>
        </>
      )}
    </main>
  );
}

