import Link from "next/link";
import { requireStaff } from "@/lib/auth";
import { mapBillerRankings, type BillerRanking } from "@/lib/biller-ranking";
import {
  currentPeriodValue,
  parsePeriod,
  periodLabel,
  toMonthInput,
} from "@/lib/periods";
import {
  countTodayPaymentsByBiller,
  jakartaTodayRange,
  sumTodayPaymentsByBiller,
  type PaymentCollectionRow,
} from "@/lib/payment-collection";
import { formatCurrency, formatNumber, formatPercent } from "@/lib/format";
import { isUuid } from "@/lib/monitoring-customers";
import { BillingMonitoringTable } from "../billing-monitoring-table";
import { ScrollHeading } from "../scroll-heading";
import {
  PageHeader,
  buildHref,
  cleanQuery,
  type QueryValue,
} from "../ui";
import {
  MonitoringCustomerFilters,
  type MonitoringArea,
} from "./customer-filters";
import { MonitoringCustomerDirectory } from "./customer-directory";

const CRUD_TEST_PERIOD = "209912";

function safeRequestedPeriod(value: unknown) {
  const period = parsePeriod(value);
  if (!period || period === CRUD_TEST_PERIOD || period > currentPeriodValue()) {
    return null;
  }
  return period;
}

function normalized(value: string | null | undefined) {
  return (value ?? "").trim().toLowerCase();
}

function Metric({
  label,
  value,
  note,
  money = false,
  countValue,
  countFormat = "number",
}: {
  label: string;
  value: string;
  note: string;
  money?: boolean;
  countValue?: number;
  countFormat?: "number" | "currency" | "percent";
}) {
  return (
    <article className="kpi-card">
      <p className="kpi-label">{label}</p>
      <p
        className={`kpi-value${money ? " kpi-value-money" : ""}`}
        data-countup={countValue}
        data-countup-format={countValue === undefined ? undefined : countFormat}
      >
        {value}
      </p>
      <p className="kpi-note">{note}</p>
    </article>
  );
}

type FilteredTotals = {
  billings: number;
  paid: number;
  unpaid: number;
  rptag: number;
  invoice: number;
  invoicePaid: number;
  invoiceUnpaid: number;
  rateCount: number;
};

function sumRankingRows(rows: BillerRanking[]): FilteredTotals {
  const totals = rows.reduce(
    (sum, row) => ({
      billings: sum.billings + row.billingCount,
      paid: sum.paid + row.paidCount,
      unpaid: sum.unpaid + row.unpaidCount,
      rptag: sum.rptag + row.totalRptag,
      invoice: sum.invoice + row.totalAmount,
      invoicePaid: sum.invoicePaid + row.paidAmount,
      invoiceUnpaid: sum.invoiceUnpaid + row.unpaidAmount,
    }),
    {
      billings: 0,
      paid: 0,
      unpaid: 0,
      rptag: 0,
      invoice: 0,
      invoicePaid: 0,
      invoiceUnpaid: 0,
    },
  );

  return {
    ...totals,
    rateCount: totals.billings > 0 ? (totals.paid / totals.billings) * 100 : 0,
  };
}

interface PageProps {
  searchParams: Promise<{
    period?: QueryValue;
    q?: QueryValue;
    wilayah?: QueryValue;
  }>;
}

export default async function MonitoringPage({ searchParams }: PageProps) {
  const params = await searchParams;
  const requestedPeriod = safeRequestedPeriod(params.period);
  const q = cleanQuery(params.q);
  const rawWilayah = cleanQuery(params.wilayah);
  const wilayah = isUuid(rawWilayah) ? "" : rawWilayah;

  const { supabase, profile } = await requireStaff();
  const noScope = profile.role === "SUPERVISOR" && !profile.ulp_id;

  let period: string | null = requestedPeriod;
  let rankingRows: BillerRanking[] = [];
  let filteredRows: BillerRanking[] = [];
  let todayPayments: Record<string, number> = {};
  let todayPaidCounts: Record<string, number> = {};
  let error: string | null = null;

  let areas: MonitoringArea[] = [];
  const billerNames: Record<string, string> = {};
  const areaByBiller = new Map<string, string>();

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

    const effectivePeriod = period ?? currentPeriodValue();
    const todayRange = jakartaTodayRange();

    const [rankingResult, paymentsResult, billerResult, areaResult] =
      await Promise.all([
      supabase.rpc("app_get_biller_ranking", {
        p_period: effectivePeriod,
      }),
      supabase
        .from("billings")
        .select("biller_id,total_amount,amount,updated_at,status")
        .eq("period", effectivePeriod)
        .eq("status", "PAID")
        .gte("updated_at", todayRange.start)
        .lt("updated_at", todayRange.end)
        .limit(10000),
      supabase
        .from("profiles")
        .select("biller_id,username,full_name,active")
        .eq("role", "BILLER")
        .order("full_name", { ascending: true })
        .limit(500),
      supabase.rpc("monitoring_biller_areas"),
    ]);

    if (rankingResult.error) {
      console.error("Gagal memuat ranking biller:", rankingResult.error.message);
      error = "Rincian biller belum dapat dimuat.";
    } else {
      rankingRows = mapBillerRankings(rankingResult.data);
    }

    if (paymentsResult.error) {
      console.error(
        "Gagal memuat realisasi pembayaran hari ini:",
        paymentsResult.error.message,
      );
    } else {
      todayPayments = sumTodayPaymentsByBiller(
        (paymentsResult.data ?? []) as PaymentCollectionRow[],
      );
      todayPaidCounts = countTodayPaymentsByBiller(
        (paymentsResult.data ?? []) as PaymentCollectionRow[],
      );
    }

    if (areaResult.error) {
      console.error(
        "Gagal memuat peta wilayah biller:",
        areaResult.error.message,
      );
      error = error
        ? `${error} Filter wilayah juga belum dapat dimuat.`
        : "Filter wilayah belum dapat dimuat.";
    } else {
      for (const row of areaResult.data ?? []) {
        const billerId = normalized(
          (row as Record<string, unknown>).biller_id as string,
        );
        const areaName = String(
          (row as Record<string, unknown>).area_name ?? "",
        ).trim();

        if (billerId && areaName) {
          areaByBiller.set(billerId, areaName);
        }
      }
    }

    if (billerResult.error) {
      console.error("Gagal memuat nama biller:", billerResult.error.message);
      error = error
        ? `${error} Nama biller juga belum dapat dimuat.`
        : "Nama biller belum dapat dimuat.";
    } else {
      const seen = new Set<string>();

      for (const row of billerResult.data ?? []) {
        const id = String(row.biller_id ?? row.username ?? "").trim();
        if (!id || seen.has(id.toLowerCase())) {
          continue;
        }

        seen.add(id.toLowerCase());
        const name = String(row.full_name ?? "").trim() || id;
        const username = String(row.username ?? "").trim() || id;

        billerNames[id] = name;
        billerNames[username] = name;
      }
    }

    const areaOptions = new Map<string, MonitoringArea>();

    for (const areaName of areaByBiller.values()) {
      if (!areaOptions.has(areaName)) {
        areaOptions.set(areaName, {
          value: areaName,
          label: areaName,
        });
      }
    }

    areas = [...areaOptions.values()].sort((left, right) =>
      left.label.localeCompare(right.label, "id-ID"),
    );

    filteredRows = rankingRows.filter(
      (row) =>
        !wilayah ||
        normalized(areaByBiller.get(normalized(row.username))) ===
          normalized(wilayah),
    );
  }

  const areaByBillerRecord: Record<string, string> = {};
  for (const [billerId, areaName] of areaByBiller) {
    areaByBillerRecord[billerId] = areaName;
  }

  const effectivePeriod = period ?? currentPeriodValue();
  const totals = sumRankingRows(filteredRows);
  const selectedLabel = periodLabel(
    period ?? rankingRows[0]?.period ?? effectivePeriod,
  );
  const hasSummaryFilter = Boolean(wilayah);
  const filterSummary = wilayah || "";
  const visibleAreaCount = new Set(
    filteredRows.map(
      (row) =>
        areaByBiller.get(normalized(row.username)) || "Tanpa wilayah",
    ),
  ).size;

  const customerHref = buildHref("/dashboard/monitoring", {
    period: effectivePeriod,
    wilayah,
    q,
  });
  const resetCustomerHref = buildHref("/dashboard/monitoring", {
    period: effectivePeriod,
    wilayah,
  });

  return (
    <main className="content monitoring-page">
      <PageHeader
        title="Monitoring Pelunasan Tagihan"
        description={`Monitoring pelunasan ${selectedLabel} per wilayah dan biller. Filter wilayah operasional diterapkan ke KPI, tabel pelunasan, dan daftar pelanggan yang masih belum lunas di bawah.`}
        total={filteredRows.length}
        unit="Biller"
        extras={[{ label: "wilayah", value: visibleAreaCount }]}
      />

      {error ? (
        <p className="error-banner" role="alert">
          {error}
        </p>
      ) : null}

      {noScope ? (
        <p className="empty-state" role="status">
          Akun supervisor ini belum memiliki ULP. Monitoring tidak menampilkan
          data sampai admin menetapkan cakupan ULP pada profil.
        </p>
      ) : (
        <>
          <MonitoringCustomerFilters
            areas={areas}
            initial={{
              period: toMonthInput(period ?? currentPeriodValue()),
              wilayah,
            }}
          />

          <p className="filter-active-summary">
            Filter aktif:{" "}
            <strong>
              {selectedLabel}
              {filterSummary ? ` · ${filterSummary}` : " · semua wilayah"}
            </strong>
            {hasSummaryFilter
              ? ` · ${formatNumber(filteredRows.length)} biller`
              : ""}
          </p>

          <section className="kpi-grid" aria-label="KPI monitoring">
            <Metric
              label="Tagihan periode"
              value={formatNumber(totals.billings)}
              note={selectedLabel}
              countValue={totals.billings}
            />
            <Metric
              label="Lunas"
              value={formatNumber(totals.paid)}
              note={formatCurrency(totals.invoicePaid)}
              countValue={totals.paid}
            />
            <Metric
              label="Belum bayar"
              value={formatNumber(totals.unpaid)}
              note={formatCurrency(totals.invoiceUnpaid)}
              countValue={totals.unpaid}
            />
            <Metric
              label="Kolektibilitas"
              value={formatPercent(totals.rateCount)}
              note="tagihan lunas ÷ total tagihan"
              countValue={totals.rateCount}
              countFormat="percent"
            />
            <Metric
              label="RPTAG periode"
              value={formatCurrency(totals.rptag)}
              note="nilai pokok tagihan"
              money
              countValue={totals.rptag}
              countFormat="currency"
            />
            <Metric
              label="Total invoice"
              value={formatCurrency(totals.invoice)}
              note="nilai total tagihan pada periode"
              money
              countValue={totals.invoice}
              countFormat="currency"
            />
          </section>

          <section
            className="panel list-panel billing-monitor-panel"
            aria-label="Monitoring pelunasan per wilayah dan biller"
          >
            <header className="panel-head panel-head-padded">
              <div>
                <ScrollHeading
                  as="h3"
                  text="Rincian pelunasan per wilayah & biller"
                />
                <p className="panel-subtitle">
                  {selectedLabel} · {filteredRows.length} biller ·{" "}
                  {visibleAreaCount} wilayah
                  {hasSummaryFilter ? " · terfilter" : ""} · warna nama:
                  peringkat atas → bawah
                </p>
              </div>
              <span className="badge badge-blue">Realtime</span>
            </header>

            <BillingMonitoringTable
              rows={filteredRows}
              todayPayments={todayPayments}
              todayPaidCounts={todayPaidCounts}
              period={period ?? ""}
              areaByBiller={areaByBillerRecord}
              summaryOnly={!wilayah}
            />
          </section>

          <section
            className="panel list-panel monitor-customer-panel"
            aria-label="Daftar pelanggan monitoring"
          >
            <header className="panel-head panel-head-padded">
              <div>
                <ScrollHeading as="h3" text="Daftar pelanggan belum lunas" />
                <p className="panel-subtitle">
                  {selectedLabel} · hanya tagihan UNPAID · auto-load
                </p>
              </div>
              <span className="badge badge-blue">Auto-load</span>
            </header>

            <form
              className="monitor-customer-search"
              method="get"
              action="/dashboard/monitoring"
              aria-label="Cari pelanggan"
            >
              <input type="hidden" name="period" value={effectivePeriod} />
              <input type="hidden" name="wilayah" value={wilayah} />
              <label className="field filter-field report-search-field">
                <span>Cari pelanggan</span>
                <input
                  type="search"
                  name="q"
                  defaultValue={q}
                  placeholder="IDPEL, nama, alamat, no meter, no HP…"
                  maxLength={60}
                />
              </label>
              <button className="button button-primary" type="submit">
                Cari
              </button>
              {q ? (
                <Link className="button button-ghost" href={resetCustomerHref}>
                  Reset pencarian
                </Link>
              ) : null}
            </form>

            <MonitoringCustomerDirectory
              filters={{
                period: effectivePeriod,
                q,
                wilayah,
                biller: "",
                rbm: "",
              }}
              billerNames={billerNames}
            />
          </section>

          <p className="page-foot">
            Saldo awal memakai RPTAG periode; saldo saat ini memakai RPTAG yang
            masih UNPAID. Target akhir bulan mengikuti kebijakan residual target
            backoffice. Realisasi hari ini dihitung dari billing PAID yang
            diperbarui pada tanggal berjalan (Asia/Jakarta).
          </p>
          <p className="page-foot">
            Wilayah Tanjung Sari memakai kolom wilayah pelanggan; Sumedang Kota
            memakai region/RBM. Daftar pelanggan hanya memuat pelanggan dengan
            tagihan berstatus UNPAID pada periode dan wilayah terpilih, dibaca
            langsung dengan RLS scope profil. Baris berikutnya dimuat otomatis
            saat daftar di-scroll; tidak ada tombol paginasi.{" "}
            <Link href={customerHref}>Tautan filter ini</Link>
          </p>
        </>
      )}
    </main>
  );
}
