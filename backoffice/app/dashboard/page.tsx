import Link from "next/link";
import type { ReactNode } from "react";
import { getUlpById, requireStaff } from "@/lib/auth";
import {
  defaultSaldoMilestone,
  calculateSaldoTargets,
  saldoMilestone,
  saldoTargetInputFromRanking,
  summarizeSaldoTargets,
  type SaldoTargetInput,
} from "@/lib/target-saldo";
import {
  mapBillerRankings,
  type BillerRanking,
} from "@/lib/biller-ranking";
import {
  countTodayPaymentsByBiller,
  jakartaTodayRange,
  sumTodayPaymentsByBiller,
  type PaymentCollectionRow,
} from "@/lib/payment-collection";
import { BillingMonitoringTable } from "./billing-monitoring-table";
import { MotionCard, MotionPanel } from "./motion-reveal";
import { ScrollHeading } from "./scroll-heading";
import { LiveRefresh } from "./live-refresh";
import { type TrendPoint } from "./trend-chart";
import { DonutChart, formatCompact } from "./charts";
import {
  LiveInquiryPanel,
  RankingPanel,
  type LiveInquiryItem,
} from "./dashboard-sections";
import { LiveSpeedometer } from "./live-speedometer";
import {
  normalizeIdpel,
  pickInquiryBilling,
  resolveInquiryAmount,
  resolveInquiryPaymentStatus,
  type InquiryBillingCandidate,
} from "@/lib/live-inquiry";

type Totals = {
  period: string | null;
  billings: number;
  paid: number;
  unpaid: number;
  rptag: number;
  invoice: number;
  invoicePaid: number;
  invoiceUnpaid: number;
  rateCount: number;
  rateAmount: number;
};

const MONTH_SHORT = [
  "Jan",
  "Feb",
  "Mar",
  "Apr",
  "Mei",
  "Jun",
  "Jul",
  "Agu",
  "Sep",
  "Okt",
  "Nov",
  "Des",
];

const MONTH_LONG = [
  "Januari",
  "Februari",
  "Maret",
  "April",
  "Mei",
  "Juni",
  "Juli",
  "Agustus",
  "September",
  "Oktober",
  "November",
  "Desember",
];

const numberFormatter = new Intl.NumberFormat("id-ID");
const currencyFormatter = new Intl.NumberFormat("id-ID", {
  style: "currency",
  currency: "IDR",
  maximumFractionDigits: 0,
});
const percentFormatter = new Intl.NumberFormat("id-ID", {
  maximumFractionDigits: 1,
});

// Jendela dashboard: 6 periode agar biaya round-trip tetap terkendali.
const WINDOW_PERIODS = 6;
const CACHE_TTL_MS = 30_000;
// Penanda data uji CRUD; periode ini tidak boleh menjadi anchor dashboard.
const CRUD_TEST_PERIOD = "209912";

const billingCache = new Map<
  string,
  { at: number; totals: Totals | null }
>();

function asNumber(value: unknown) {
  const number = typeof value === "number" ? value : Number(value);
  return Number.isFinite(number) ? number : 0;
}

function formatNumber(value: number) {
  return numberFormatter.format(value);
}

function formatCurrency(value: number) {
  return currencyFormatter.format(value);
}

function formatPercent(value: number) {
  return `${percentFormatter.format(value)}%`;
}

function parsePeriod(value: unknown) {
  if (typeof value !== "string" || !/^\d{6}$/.test(value)) {
    return null;
  }

  const month = Number(value.slice(4, 6));
  return month >= 1 && month <= 12 ? value : null;
}

function shiftPeriod(period: string, months: number) {
  let year = Number(period.slice(0, 4));
  let month = Number(period.slice(4, 6)) + months;

  while (month < 1) {
    month += 12;
    year -= 1;
  }

  while (month > 12) {
    month -= 12;
    year += 1;
  }

  return `${String(year).padStart(4, "0")}${String(month).padStart(2, "0")}`;
}

function lastPeriods(endPeriod: string, count: number) {
  return Array.from({ length: count }, (_, index) =>
    shiftPeriod(endPeriod, index - (count - 1)),
  );
}

function periodLabel(period: string | null, short = false) {
  if (!period || !/^\d{6}$/.test(period)) {
    return "—";
  }

  const month = Number(period.slice(4, 6));
  const name = short ? MONTH_SHORT[month - 1] : MONTH_LONG[month - 1];

  return `${name} ${period.slice(0, 4)}`;
}

function currentPeriodValue() {
  const now = new Date();
  return `${now.getFullYear()}${String(now.getMonth() + 1).padStart(2, "0")}`;
}

/** Jangan pernah memakai periode uji atau periode masa depan sebagai anchor. */
function safeDashboardPeriod(period: string | null) {
  const current = currentPeriodValue();
  if (!period || period === CRUD_TEST_PERIOD || period > current) {
    return current;
  }
  return period;
}

function toMonthInput(period: string | null) {
  if (!period) {
    return "";
  }

  return `${period.slice(0, 4)}-${period.slice(4, 6)}`;
}

function mapTotals(raw: Record<string, unknown> | null | undefined): Totals | null {
  if (!raw) {
    return null;
  }

  if (
    raw.rptag_period === undefined ||
    raw.invoice_period === undefined ||
    raw.collection_rate_count === undefined
  ) {
    return null;
  }

  return {
    period: parsePeriod(raw.period),
    billings: asNumber(raw.billings_period),
    paid: asNumber(raw.paid_period),
    unpaid: asNumber(raw.unpaid_period),
    rptag: asNumber(raw.rptag_period),
    invoice: asNumber(raw.invoice_period),
    invoicePaid: asNumber(raw.invoice_paid),
    invoiceUnpaid: asNumber(raw.invoice_unpaid),
    rateCount: asNumber(raw.collection_rate_count),
    rateAmount: asNumber(raw.collection_rate_amount),
  };
}

function signedNumber(value: number) {
  if (Math.abs(value) < 0.5) {
    return "0";
  }

  return `${value > 0 ? "+" : "−"}${formatNumber(Math.abs(value))}`;
}

function signedPoints(value: number) {
  if (Math.abs(value) < 0.05) {
    return "0,0 pp";
  }

  return `${value > 0 ? "+" : "−"}${percentFormatter.format(Math.abs(value))} pp`;
}

function trendTone(
  value: number,
  higherIsBetter: boolean | null,
): "positive" | "negative" | "neutral" {
  if (value === 0 || higherIsBetter === null) {
    return "neutral";
  }

  return (value > 0) === higherIsBetter ? "positive" : "negative";
}

function TrendBadge({
  value,
  text,
  higherIsBetter,
  title,
}: {
  value: number;
  text: string;
  higherIsBetter: boolean | null;
  title: string;
}) {
  const tone = trendTone(value, higherIsBetter);
  const arrow = value > 0 ? "▲" : value < 0 ? "▼" : "■";

  return (
    <span className={`kpi-delta kpi-delta-${tone}`} title={title}>
      <span aria-hidden="true">{arrow}</span>
      {text}
    </span>
  );
}

function Sparkline({
  values,
  tone,
}: {
  values: number[];
  tone: "blue" | "green" | "amber" | "violet";
}) {
  const points = values.length > 1 ? values : [0, values[0] ?? 0];
  const min = Math.min(...points);
  const max = Math.max(...points);
  const range = Math.max(max - min, 1);
  const width = 94;
  const height = 42;
  const step = width / (points.length - 1);
  const coords = points.map((value, index) => {
    const x = Math.round(index * step * 10) / 10;
    const y =
      Math.round((height - 6 - ((value - min) / range) * (height - 12)) * 10) /
      10;
    return `${x},${y}`;
  });
  const line = `M${coords.join(" L")}`;
  const area = `${line} L${width},${height} L0,${height} Z`;
  const id = `spark-${tone}`;

  return (
    <svg
      className={`dash-spark dash-spark-${tone}`}
      viewBox={`0 0 ${width} ${height}`}
      aria-hidden="true"
    >
      <defs>
        <linearGradient id={id} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor="currentColor" stopOpacity="0.28" />
          <stop offset="100%" stopColor="currentColor" stopOpacity="0" />
        </linearGradient>
      </defs>
      <path d={area} fill={`url(#${id})`} />
      <path
        d={line}
        fill="none"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

function KpiCard({
  label,
  value,
  note,
  delta,
  spark,
  tone = "blue",
  delay = 0,
  countValue,
  countFormat = "number",
}: {
  label: string;
  value: string;
  note: string;
  delta?: ReactNode;
  spark: number[];
  tone?: "green" | "amber" | "blue" | "violet";
  delay?: number;
  countValue?: number;
  countFormat?: "number" | "compact-currency" | "percent";
}) {
  return (
    <MotionCard className={`dash-kpi dash-kpi-${tone}`} delay={delay}>
      <div className="dash-kpi-top">
        <p className="dash-kpi-label">{label}</p>
        <span className="dash-card-dots" aria-hidden="true">
          ⋮
        </span>
      </div>
      <div className="dash-kpi-body">
        <div>
          <p
            className="dash-kpi-value"
            data-countup={countValue}
            data-countup-format={countValue === undefined ? undefined : countFormat}
          >
            {value}
          </p>
          <div className="dash-kpi-foot">
            {delta}
            <span className="dash-kpi-note">{note}</span>
          </div>
        </div>
        <Sparkline values={spark} tone={tone} />
      </div>
    </MotionCard>
  );
}

function PeriodComparisonChart({ points }: { points: TrendPoint[] }) {
  const max = Math.max(
    ...points.flatMap((point) => [point.billed, point.paid]),
    1,
  );
  const ticks = [1, 0.75, 0.5, 0.25, 0].map((part) =>
    formatCompact(Math.round(max * part)),
  );
  const latestIndex = Math.max(0, points.length - 1);
  const latest = points[latestIndex];

  return (
    <div className="dash-week-chart">
      <div className="dash-week-y" aria-hidden="true">
        {ticks.map((tick, index) => (
          <span key={`${tick}-${index}`}>{tick}</span>
        ))}
      </div>
      <div className="dash-week-plot">
        {points.map((point, index) => {
          const billedPct = Math.max(6, Math.round((point.billed / max) * 100));
          const paidPct = Math.max(4, Math.round((point.paid / max) * 100));
          const active = index === latestIndex;

          return (
            <div
              key={point.label}
              className={`dash-week-group${active ? " is-active" : ""}`}
            >
              {active && latest ? (
                <div className="dash-week-tooltip">
                  <strong>{latest.label}</strong>
                  <span>Lunas {formatCompact(latest.paid)}</span>
                </div>
              ) : null}
              <div className="dash-week-bars">
                <span
                  className="dash-bar dash-bar-billed"
                  style={{ height: `${billedPct}%` }}
                  title={`Tagihan ${point.label}: ${formatCurrency(point.billed)}`}
                />
                <span
                  className="dash-bar dash-bar-paid"
                  style={{ height: `${paidPct}%` }}
                  title={`Lunas ${point.label}: ${formatCurrency(point.paid)}`}
                />
              </div>
              <span className="dash-week-label">{point.label}</span>
            </div>
          );
        })}
      </div>
    </div>
  );
}

function Panel({
  title,
  subtitle,
  aside,
  children,
  className = "",
}: {
  title: string;
  subtitle?: string;
  aside?: ReactNode;
  children: ReactNode;
  className?: string;
}) {
  return (
    <MotionPanel className={`panel dash-card ${className}`.trim()}>
      <header className="panel-head dash-card-head">
        <div>
          <ScrollHeading as="h3" text={title} />
          {subtitle ? <p className="panel-subtitle">{subtitle}</p> : null}
        </div>
        {aside ? <div className="panel-aside">{aside}</div> : null}
      </header>
      {children}
    </MotionPanel>
  );
}

interface DashboardPageProps {
  searchParams: Promise<{ period?: string | string[] }>;
}

export default async function DashboardPage({
  searchParams,
}: DashboardPageProps) {
  const params = await searchParams;
  const requestedRaw = Array.isArray(params.period)
    ? params.period[0]
    : params.period;
  const requestedPeriod = parsePeriod(
    typeof requestedRaw === "string"
      ? requestedRaw.replace("-", "")
      : requestedRaw,
  );

  const { supabase, profile } = await requireStaff();

  const isSupervisorWithoutScope =
    profile.role === "SUPERVISOR" && !profile.ulp_id;
  const isGlobalAdmin = profile.role === "ADMIN" && !profile.ulp_id;

  const ulp = profile.ulp_id ? await getUlpById(profile.ulp_id) : null;
  const ulpName = ulp?.name ?? null;

  const scopeName = isGlobalAdmin
    ? "Semua ULP"
    : ulpName ?? (profile.ulp_id ? "ULP terbatas" : "ULP belum ditetapkan");

  let customersActive = 0;
  let billersActive = 0;
  let countsError: string | null = null;

  let series: Array<{ period: string; totals: Totals | null }> = [];
  let seriesError: string | null = null;
  let latestPeriod: string | null = null;

  if (!isSupervisorWithoutScope) {
    const latestResult = await supabase
      .from("billings")
      .select("period")
      .neq("period", CRUD_TEST_PERIOD)
      .lte("period", currentPeriodValue())
      .order("period", { ascending: false })
      .limit(1)
      .maybeSingle();

    latestPeriod = parsePeriod(latestResult.data?.period);

    const endPeriod = safeDashboardPeriod(
      requestedPeriod ?? latestPeriod ?? currentPeriodValue(),
    );

    const periods = lastPeriods(endPeriod, WINDOW_PERIODS);

    const scopeKey = `${profile.role}:${profile.ulp_id ?? "global"}`;
    const loadTotals = async (period: string) => {
      const key = `${scopeKey}:${period}`;
      const hit = billingCache.get(key);

      if (hit && Date.now() - hit.at < CACHE_TTL_MS) {
        return { totals: hit.totals, error: null as string | null };
      }

      const { data, error } = await supabase.rpc("backoffice_billing_totals", {
        p_period: period,
      });

      if (error) {
        return { totals: null, error: error.message };
      }

      const totals = mapTotals(data as Record<string, unknown> | null);

      if (billingCache.size > 400) {
        billingCache.clear();
      }

      billingCache.set(key, { at: Date.now(), totals });

      return { totals, error: null as null };
    };

    const [customersActiveResult, billersActiveResult, ...billingResults] =
      await Promise.all([
        supabase
          .from("customers")
          .select("id", { count: "exact", head: true })
          .eq("status", "ACTIVE"),
        supabase
          .from("profiles")
          .select("id", { count: "exact", head: true })
          .eq("role", "BILLER")
          .eq("active", true),
        ...periods.map((period) => loadTotals(period)),
      ]);

    const baseError =
      customersActiveResult.error ?? billersActiveResult.error;

    if (baseError) {
      countsError = "Angka pelanggan dan biller belum dapat dimuat.";
    } else {
      customersActive = customersActiveResult.count ?? 0;
      billersActive = billersActiveResult.count ?? 0;
    }

    const firstError = billingResults.find((result) => result.error)?.error;

    if (firstError) {
      seriesError =
        "Sebagian data bulanan tidak dapat dimuat. Angka yang tampil hanya bulan yang berhasil dibaca.";
    }

    series = periods.map((period, index) => ({
      period,
      totals: billingResults[index]?.totals ?? null,
    }));
  }

  const selected = series[series.length - 1]?.totals ?? null;
  const previous = series[series.length - 2]?.totals ?? null;
  const selectedPeriod =
    selected?.period ??
    safeDashboardPeriod(requestedPeriod ?? latestPeriod) ??
    null;

  let rankingRows: BillerRanking[] = [];
  let rankingError: string | null = null;
  let todayPayments: Record<string, number> = {};
  let todayPaidCounts: Record<string, number> = {};
  const areaByBiller: Record<string, string> = {};
  let liveInquiryItems: LiveInquiryItem[] = [];
  let liveInquiryError: string | null = null;
  let liveEventHour = 0;
  let liveEventQuarterHour = 0;
  let liveEventError = false;
  const todayRange = jakartaTodayRange();
  const liveHourStart = new Date(Date.now() - 60 * 60_000).toISOString();
  const liveQuarterStart = new Date(Date.now() - 15 * 60_000).toISOString();

  if (!isSupervisorWithoutScope && selectedPeriod) {
    const [
      rankingResult,
      paymentsResult,
      areaResult,
      inquiryResult,
      eventHourResult,
      eventQuarterResult,
    ] = await Promise.all([
      supabase.rpc("app_get_biller_ranking", { p_period: selectedPeriod }),
      supabase
        .from("billings")
        .select("biller_id,total_amount,amount,updated_at,status")
        .eq("period", selectedPeriod)
        .eq("status", "PAID")
        .gte("updated_at", todayRange.start)
        .lt("updated_at", todayRange.end)
        .limit(10000),
      supabase.rpc("monitoring_biller_areas"),
      supabase.rpc("app_get_live_inquiry_feed", { p_limit: 8 }),
      supabase
        .from("pitu_inquiry_audit")
        .select("id", { count: "exact", head: true })
        .gte("last_queried_at", liveHourStart),
      supabase
        .from("pitu_inquiry_audit")
        .select("id", { count: "exact", head: true })
        .gte("last_queried_at", liveQuarterStart),
    ]);

    if (rankingResult.error) {
      console.error(
        "Gagal memuat ranking biller:",
        rankingResult.error.message,
      );
      rankingError = "Ranking biller belum dapat dimuat untuk periode ini.";
    } else {
      rankingRows = mapBillerRankings(rankingResult.data);
    }

    if (!paymentsResult.error) {
      todayPayments = sumTodayPaymentsByBiller(
        (paymentsResult.data ?? []) as PaymentCollectionRow[],
      );
      todayPaidCounts = countTodayPaymentsByBiller(
        (paymentsResult.data ?? []) as PaymentCollectionRow[],
      );
    }

    if (!areaResult.error) {
      for (const row of areaResult.data ?? []) {
        const billerId = String(
          (row as Record<string, unknown>).biller_id ?? "",
        )
          .trim()
          .toLowerCase();
        const areaName = String(
          (row as Record<string, unknown>).area_name ?? "",
        ).trim();

        if (billerId && areaName) {
          areaByBiller[billerId] = areaName;
        }
      }
    }

    if (eventHourResult.error || eventQuarterResult.error) {
      liveEventError = true;
      console.error(
        "Gagal memuat laju event inquiry:",
        eventHourResult.error?.message ?? eventQuarterResult.error?.message,
      );
    } else {
      liveEventHour = eventHourResult.count ?? 0;
      liveEventQuarterHour = eventQuarterResult.count ?? 0;
    }

    if (inquiryResult.error) {
      console.error(
        "Gagal memuat feed inquiry:",
        inquiryResult.error.message,
      );
      liveInquiryError = "Feed inquiry belum dapat dimuat.";
    } else {
      const rows = (inquiryResult.data ?? []) as Array<Record<string, unknown>>;
      const baseItems: LiveInquiryItem[] = rows.map((row, index) => ({
        id: String(
          row.id ?? `${row.idpel ?? "inquiry"}-${row.last_queried_at ?? index}`,
        ),
        idpel: String(row.idpel ?? ""),
        period: String(row.period ?? ""),
        validationStatus: String(row.validation_status ?? ""),
        providerStatus: String(row.provider_status ?? ""),
        amount: asNumber(row.provider_amount),
        queriedAt:
          typeof row.last_queried_at === "string" ? row.last_queried_at : null,
        paymentStatus: "UNKNOWN",
        billingMatches: false,
      }));

      const idpels = Array.from(
        new Set(
          baseItems
            .map((item) => normalizeIdpel(item.idpel))
            .filter((idpel) => idpel.length > 0),
        ),
      );
      const customerIdByIdpel = new Map<string, string>();
      const billingsByCustomer = new Map<string, InquiryBillingCandidate[]>();

      if (idpels.length) {
        const customersResult = await supabase
          .from("customers")
          .select("id,id_pelanggan")
          .in("id_pelanggan", idpels);

        if (customersResult.error) {
          console.error(
            "Gagal memetakan pelanggan feed inquiry:",
            customersResult.error.message,
          );
        } else {
          for (const customer of customersResult.data ?? []) {
            const idpel = normalizeIdpel(customer.id_pelanggan);
            if (idpel && !customerIdByIdpel.has(idpel)) {
              customerIdByIdpel.set(idpel, customer.id);
            }
          }

          const customerIds = Array.from(
            new Set(customerIdByIdpel.values()),
          );

          if (customerIds.length) {
            const billingResult = await supabase
              .from("billings")
              .select("customer_id,period,status,total_amount,updated_at")
              .in("customer_id", customerIds)
              .neq("period", CRUD_TEST_PERIOD)
              .lte("period", currentPeriodValue())
              .order("period", { ascending: false })
              .limit(200);

            if (billingResult.error) {
              console.error(
                "Gagal memuat status billing feed inquiry:",
                billingResult.error.message,
              );
            } else {
              for (const billing of billingResult.data ?? []) {
                const list =
                  billingsByCustomer.get(billing.customer_id) ?? [];
                list.push({
                  customerId: billing.customer_id,
                  period: String(billing.period ?? ""),
                  status: String(billing.status ?? ""),
                  totalAmount: asNumber(billing.total_amount),
                  updatedAt:
                    typeof billing.updated_at === "string"
                      ? billing.updated_at
                      : null,
                });
                billingsByCustomer.set(billing.customer_id, list);
              }
            }
          }
        }
      }

      liveInquiryItems = baseItems.map((item) => {
        const customerId = customerIdByIdpel.get(normalizeIdpel(item.idpel));
        const billing = customerId
          ? pickInquiryBilling(
              billingsByCustomer.get(customerId) ?? [],
              item.period,
            )
          : null;

        return {
          ...item,
          period: billing?.period || item.period,
          amount: resolveInquiryAmount(item.amount, billing?.totalAmount ?? 0),
          paymentStatus: resolveInquiryPaymentStatus(
            billing?.status,
            item.validationStatus,
          ),
          billingMatches: Boolean(billing),
        };
      });
    }
  }

  const comparison =
    selected && previous && selected.billings > 0 && previous.billings > 0
      ? {
          billings: selected.billings - previous.billings,
          paid: selected.paid - previous.paid,
          unpaid: selected.unpaid - previous.unpaid,
          invoicePaid: selected.invoicePaid - previous.invoicePaid,
          rateCount: selected.rateCount - previous.rateCount,
        }
      : null;

  const previousLabel = previous?.period
    ? periodLabel(previous.period)
    : "periode lalu";

  const trendPoints: TrendPoint[] = series.map((entry) => ({
    label: periodLabel(entry.period, true),
    billed: entry.totals?.invoice ?? 0,
    paid: entry.totals?.invoicePaid ?? 0,
  }));

  const targetMilestone = defaultSaldoMilestone(new Date().getDate());
  const targetInputs: SaldoTargetInput[] = rankingRows
    .map(saldoTargetInputFromRanking)
    .filter((input): input is SaldoTargetInput => input !== null);
  const targetSummary = summarizeSaldoTargets(
    calculateSaldoTargets(targetInputs, saldoMilestone(targetMilestone)),
  );

  const selectedLabel = periodLabel(selectedPeriod);
  const billingsSeries = series.map((entry) => entry.totals?.billings ?? 0);
  const paidAmountSeries = series.map((entry) => entry.totals?.invoicePaid ?? 0);
  const unpaidSeries = series.map((entry) => entry.totals?.unpaid ?? 0);
  const rateSeries = series.map((entry) => entry.totals?.rateCount ?? 0);
  return (
    <main className="content dashboard-tuester">
      <section className="dash-toolbar" aria-label="Filter periode">
        <div className="dash-toolbar-meta">
          <span className="dash-scope-pill">{scopeName}</span>
          <span>
            {selectedLabel} · {formatNumber(customersActive)} pelanggan ·{" "}
            {formatNumber(billersActive)} biller aktif
          </span>
        </div>

        <form className="dash-period-form" method="get">
          <input
            type="month"
            name="period"
            aria-label="Periode"
            defaultValue={toMonthInput(selectedPeriod ?? currentPeriodValue())}
          />
          <button className="button button-primary button-small" type="submit">
            Terapkan
          </button>
          <Link className="button button-ghost button-small" href="/dashboard">
            Terbaru
          </Link>
          <LiveRefresh />
        </form>
      </section>

      {countsError ? (
        <p className="error-banner" role="alert">
          {countsError} Coba muat ulang halaman.
        </p>
      ) : null}

      {seriesError ? (
        <p className="error-banner" role="alert">
          {seriesError}
        </p>
      ) : null}

      {isSupervisorWithoutScope ? (
        <p className="empty-state" role="status">
          Akun supervisor ini belum memiliki ULP. Tidak ada data operasional yang
          ditampilkan sampai admin menetapkan cakupan ULP pada profil.
        </p>
      ) : (
        <>
          <section className="dash-kpi-grid" aria-label="Indikator utama">
            <KpiCard
              label="Tagihan Periode"
              value={selected ? formatNumber(selected.billings) : "—"}
              note={
                selected
                  ? `${formatNumber(selected.paid)} lunas`
                  : "tidak tersedia"
              }
              tone="blue"
              spark={billingsSeries}
              delay={0}
              countValue={selected?.billings}
              countFormat="number"
              delta={
                comparison ? (
                  <TrendBadge
                    value={comparison.billings}
                    text={signedNumber(comparison.billings)}
                    higherIsBetter={null}
                    title={`Dibanding ${previousLabel}`}
                  />
                ) : null
              }
            />
            <KpiCard
              label="Realisasi Lunas"
              value={selected ? formatCompact(selected.invoicePaid) : "—"}
              note={previous ? `vs ${previousLabel}` : "belum ada pembanding"}
              tone="amber"
              spark={paidAmountSeries}
              delay={0.05}
              countValue={selected?.invoicePaid}
              countFormat="compact-currency"
              delta={
                comparison ? (
                  <TrendBadge
                    value={comparison.invoicePaid}
                    text={
                      comparison.invoicePaid >= 0
                        ? `+${formatCompact(comparison.invoicePaid)}`
                        : `−${formatCompact(Math.abs(comparison.invoicePaid))}`
                    }
                    higherIsBetter={true}
                    title={`Dibanding ${previousLabel}`}
                  />
                ) : null
              }
            />
            <KpiCard
              label="Tagihan Belum Bayar"
              value={selected ? formatNumber(selected.unpaid) : "—"}
              note={
                selected
                  ? formatCompact(selected.invoiceUnpaid)
                  : "tidak tersedia"
              }
              tone="green"
              spark={unpaidSeries}
              delay={0.1}
              countValue={selected?.unpaid}
              countFormat="number"
              delta={
                comparison ? (
                  <TrendBadge
                    value={comparison.unpaid}
                    text={signedNumber(comparison.unpaid)}
                    higherIsBetter={false}
                    title={`Dibanding ${previousLabel}`}
                  />
                ) : null
              }
            />
            <KpiCard
              label="Kolektibilitas"
              value={selected ? formatPercent(selected.rateCount) : "—"}
              note={
                targetSummary
                  ? `progres target ${formatPercent(targetSummary.progressPct)}`
                  : "rasio lunas"
              }
              tone="violet"
              spark={rateSeries}
              delay={0.15}
              countValue={selected?.rateCount}
              countFormat="percent"
              delta={
                comparison ? (
                  <TrendBadge
                    value={comparison.rateCount}
                    text={signedPoints(comparison.rateCount)}
                    higherIsBetter={true}
                    title={`Dibanding ${previousLabel}`}
                  />
                ) : null
              }
            />
          </section>

          <section className="dash-mid-grid" aria-label="Analisis periode">
            <Panel
              title="Perbandingan Periode"
              subtitle={`${WINDOW_PERIODS} periode terakhir · Tagihan vs Lunas`}
              aside={
                <Link className="dash-card-action" href="/dashboard/reports">
                  Lihat laporan ›
                </Link>
              }
            >
              <PeriodComparisonChart points={trendPoints} />
            </Panel>

            <Panel
              title="Total Bulanan"
              subtitle={selectedLabel}
              aside={
                <span className="dash-card-dots" aria-hidden="true">
                  ⋮
                </span>
              }
            >
              <DonutChart
                paid={selected?.paid ?? 0}
                unpaid={selected?.unpaid ?? 0}
                totalLabel={formatNumber(selected?.billings ?? 0)}
              />
            </Panel>
          </section>

          <section
            className="dash-bottom-grid dash-live-grid"
            aria-label="Live inquiry, ranking biller, dan speedometer event"
          >
            <LiveInquiryPanel
              items={liveInquiryItems}
              error={liveInquiryError}
              periodLabel={selectedLabel}
            />

            <RankingPanel
              rows={rankingRows}
              error={rankingError}
              periodLabel={selectedLabel}
            />

            <LiveSpeedometer
              ratePct={selected?.rateCount ?? null}
              periodLabel={selectedLabel}
              paid={selected?.paid ?? 0}
              unpaid={selected?.unpaid ?? 0}
              eventHour={liveEventHour}
              eventQuarterHour={liveEventQuarterHour}
              eventError={liveEventError}
            />
          </section>

          <section
            className="monthly-detail-section"
            aria-label="Rincian pelunasan per wilayah dan biller"
          >
            <Panel
              title="Rincian pelunasan per wilayah & biller"
              subtitle={`Monitoring pelunasan ${selectedLabel}`}
              className="table-panel monthly-detail-panel"
              aside={<span className="badge badge-blue">Realtime</span>}
            >
              <BillingMonitoringTable
                rows={rankingRows}
                todayPayments={todayPayments}
                todayPaidCounts={todayPaidCounts}
                period={selectedPeriod ?? ""}
                areaByBiller={areaByBiller}
              />
            </Panel>
          </section>

          <p className="page-foot">
            Angka mengikuti matriks izin dan RLS backoffice. Halaman ini tidak
            menulis data dan tidak mengekspos aksi perubahan. Hasil agregat per
            periode di-cache hingga 30 detik per cakupan.
          </p>
        </>
      )}
    </main>
  );
}
