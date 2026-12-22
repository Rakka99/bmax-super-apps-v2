import Link from "next/link";
import type { CSSProperties, ReactNode } from "react";
import { formatCurrency, formatNumber, formatPercent, formatPeriod } from "@/lib/format";
import {
  formatDateTime,
  JAKARTA_TIME_ZONE,
} from "@/lib/format-datetime";
import type { BillerRanking } from "@/lib/biller-ranking";
import {
  saldoMilestone,
  targetDateLabel,
  type SaldoMilestoneId,
  type SaldoTargetSummary,
} from "@/lib/target-saldo";
import { ScrollHeading } from "./scroll-heading";

export type HeroPoint = {
  label: string;
  rate: number;
};

export type LiveInquiryItem = {
  id: string;
  idpel: string;
  period: string;
  validationStatus: string;
  providerStatus: string;
  amount: number;
  queriedAt: string | null;
  paymentStatus: "PAID" | "UNPAID" | "UNKNOWN";
  billingMatches: boolean;
};

export type LiveAuditItem = {
  id: string;
  action: string;
  module: string;
  actorName: string;
  result: string;
  createdAt: string | null;
};

type HeroTotals = {
  billings: number;
  paid: number;
  unpaid: number;
  rptag: number;
  invoice: number;
  invoicePaid: number;
  rateCount: number;
};

function signedPoints(value: number | null) {
  if (value === null || Math.abs(value) < 0.05) {
    return "0,0 pp";
  }

  return `${value > 0 ? "+" : "−"}${formatPercent(Math.abs(value))} pp`;
}

function remainingTarget(value: number | null) {
  if (value === null) {
    return "Menunggu data";
  }

  return value < 0
    ? `Lebih ${formatCurrency(Math.abs(value))}`
    : formatCurrency(value);
}

function PanelShell({
  eyebrow,
  title,
  subtitle,
  aside,
  children,
  className = "",
}: {
  eyebrow?: string;
  title: string;
  subtitle: string;
  aside?: ReactNode;
  children: ReactNode;
  className?: string;
}) {
  return (
    <section className={`panel ${className}`.trim()}>
      <header className="panel-head">
        <div>
          {eyebrow ? <p className="panel-eyebrow">{eyebrow}</p> : null}
          <ScrollHeading as="h3" text={title} />
          <p className="panel-subtitle">{subtitle}</p>
        </div>
        {aside ? <div className="panel-aside">{aside}</div> : null}
      </header>
      {children}
    </section>
  );
}

export function PerformanceHero({
  totals,
  comparisonRate,
  targetSummary,
  targetMilestone,
  selectedPeriod,
  scopeName,
  selectedLabel,
  points,
}: {
  totals: HeroTotals | null;
  comparisonRate: number | null;
  targetSummary: SaldoTargetSummary | null;
  targetMilestone: SaldoMilestoneId;
  selectedPeriod: string;
  scopeName: string;
  selectedLabel: string;
  points: HeroPoint[];
}) {
  const rate = Math.max(0, Math.min(100, totals?.rateCount ?? 0));
  const milestone = saldoMilestone(targetMilestone);
  const targetProgress = targetSummary
    ? Math.max(0, Math.min(100, targetSummary.progressPct))
    : 0;
  const hasTarget = Boolean(targetSummary);

  return (
    <article className="performance-hero">
      <div className="performance-main">
        <div className="performance-kicker">
          <span>
            <i aria-hidden="true" />
            Performa tagihan
          </span>
          <span>{scopeName}</span>
        </div>

        <div className="performance-heading">
          <div>
            <p className="performance-label">Kolektibilitas jumlah</p>
            <p className="performance-rate">
              {totals ? formatPercent(rate) : "—"}
              <span>dari tagihan</span>
            </p>
            <p className="performance-note">
              {selectedLabel} · {formatNumber(totals?.paid ?? 0)} lunas dari{" "}
              {formatNumber(totals?.billings ?? 0)} tagihan
            </p>
            {comparisonRate !== null ? (
              <span
                className={`performance-delta ${
                  comparisonRate >= 0 ? "is-positive" : "is-negative"
                }`}
              >
                {comparisonRate >= 0 ? "▲" : "▼"} {signedPoints(comparisonRate)}{" "}
                dibanding bulan sebelumnya
              </span>
            ) : null}
          </div>

          <div
            className="performance-ring"
            style={{ "--rate": `${rate}%` } as CSSProperties}
            aria-label={`Kolektibilitas ${formatPercent(rate)}`}
          >
            <div>
              <strong>{totals ? formatPercent(rate) : "—"}</strong>
              <span>collection</span>
            </div>
          </div>
        </div>

        <div className="performance-spark" aria-label="Tren kolektibilitas 6 periode">
          {points.map((point) => (
            <span key={point.label} title={`${point.label}: ${formatPercent(point.rate)}`}>
              <i style={{ height: `${Math.max(8, Math.min(100, point.rate))}%` }} />
            </span>
          ))}
        </div>
        <div className="performance-spark-labels">
          {points.map((point) => (
            <span key={point.label}>{point.label}</span>
          ))}
        </div>

        <div className="performance-metrics">
          <div>
            <span>Total tagihan</span>
            <strong>{totals ? formatNumber(totals.billings) : "—"}</strong>
          </div>
          <div>
            <span>Belum bayar</span>
            <strong className="is-warning">
              {totals ? formatNumber(totals.unpaid) : "—"}
            </strong>
          </div>
          <div>
            <span>RPTAG periode</span>
            <strong>{totals ? formatCurrency(totals.rptag) : "—"}</strong>
          </div>
          <div>
            <span>Nilai invoice</span>
            <strong>{totals ? formatCurrency(totals.invoice) : "—"}</strong>
          </div>
        </div>
      </div>

      <aside className="performance-target">
        <div className="performance-target-kicker">
          <span>Target saldo</span>
          <span className="performance-target-date">
            {milestone.shortLabel} · {targetDateLabel(targetMilestone, selectedPeriod)}
          </span>
        </div>

        <strong className="performance-target-value">
          {targetSummary ? formatCurrency(targetSummary.targetSaldo) : "Belum tersedia"}
        </strong>
        <p>
          {targetSummary
            ? `Sisa ke target ${remainingTarget(targetSummary.sisaKeTarget)}`
            : "Target dihitung dari saldo RPTAG per petugas."}
        </p>

        <div className="performance-target-track" aria-hidden="true">
          <span
            className={targetProgress >= 75 ? "is-success" : "is-warning"}
            style={{ transform: `scaleX(${targetProgress / 100})` }}
          />
        </div>
        <div className="performance-target-stats">
          <span>
            Progres{" "}
            <b>
              {targetSummary
                ? formatPercent(targetSummary.progressPct)
                : "—"}
            </b>
          </span>
          <span>
            Saldo berjalan{" "}
            <b>
              {targetSummary
                ? formatCurrency(targetSummary.saldoBerjalan)
                : "—"}
            </b>
          </span>
        </div>

        <Link className="performance-target-link" href="#target-saldo">
          Lihat rincian target <span aria-hidden="true">→</span>
        </Link>
      </aside>
    </article>
  );
}

export function RankingPanel({
  rows,
  error,
  periodLabel,
}: {
  rows: BillerRanking[];
  error: string | null;
  periodLabel: string;
}) {
  const medalCount = Math.min(10, rows.length);

  return (
    <PanelShell
      eyebrow="Leaderboard"
      title="Ranking biller"
      subtitle={`Peringkat lengkap ${periodLabel} • payment rate tagihan`}
      aside={
        <span className="badge badge-blue">
          {error ? "Terbatas" : `${rows.length} biller`}
        </span>
      }
      className="ranking-panel dash-card"
    >
      {error ? (
        <p className="feed-empty">{error}</p>
      ) : rows.length === 0 ? (
        <p className="feed-empty">
          Ranking belum tersedia untuk cakupan dan periode ini.
        </p>
      ) : (
        <>
          <div className="ranking-summary">
            <span>
              <b>{medalCount}</b> badge medali
            </span>
            <span>
              <b>{formatNumber(rows.length)}</b> biller terscope
            </span>
            <span>
              <b>{formatPercent(rows[0]?.paymentRatePct ?? 0)}</b> tertinggi
            </span>
          </div>
          <ol className="ranking-list ranking-list-full">
            {rows.map((row) => (
              <li
                key={`${row.rank}-${row.username || row.name}`}
                className={row.rank <= 10 ? "has-medal" : ""}
              >
                <span
                  className={`rank-medal rank-medal-${row.rank <= 10 ? row.rank : "plain"}`}
                  aria-label={`Peringkat ${row.rank}`}
                >
                  {row.rank}
                </span>
                <div className="ranking-person">
                  <strong>{row.name}</strong>
                  <span>
                    {row.username ? `@${row.username}` : "Biller"}
                    {row.ulpName ? ` · ${row.ulpName}` : ""}
                  </span>
                  <small>
                    {formatNumber(row.billingCount)} tagihan ·{" "}
                    {formatNumber(row.unpaidCount)} belum ·{" "}
                    {formatCurrency(row.totalRptag || row.totalAmount)}
                  </small>
                </div>
                <div className="ranking-score">
                  <strong>{formatPercent(row.paymentRatePct)}</strong>
                  <span>payment rate</span>
                  <small>{formatNumber(row.paidCount)} lunas</small>
                </div>
              </li>
            ))}
          </ol>
        </>
      )}
      <p className="panel-foot">
        Peringkat 1–10 memakai badge medali; gulir daftar untuk melihat seluruh{" "}
        {formatNumber(rows.length)} biller. Sumber RPC ranking terscope; nominal
        memakai RPTAG.
      </p>
    </PanelShell>
  );
}

function inquiryClock(value: string | null) {
  if (!value) {
    return "-";
  }

  const parsed = new Date(value);

  if (Number.isNaN(parsed.getTime())) {
    return "-";
  }

  return new Intl.DateTimeFormat("id-ID", {
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hour12: false,
    timeZone: JAKARTA_TIME_ZONE,
  }).format(parsed);
}

export function LiveInquiryPanel({
  items,
  error,
  periodLabel,
}: {
  items: LiveInquiryItem[];
  error: string | null;
  periodLabel: string;
}) {
  const paidCount = items.filter(
    (item) => item.paymentStatus === "PAID",
  ).length;
  const unpaidCount = items.length - paidCount;

  return (
    <PanelShell
      eyebrow="Feed realtime"
      title="Live inquiry"
      subtitle={`${periodLabel} • waktu Jakarta • audit + billing live`}
      aside={
        <span className="live-panel-badge">
          <i aria-hidden="true" />
          Live
        </span>
      }
      className="live-panel dash-card"
    >
      {error ? (
        <p className="feed-empty">{error}</p>
      ) : items.length === 0 ? (
        <p className="feed-empty">
          Belum ada hasil inquiry pada cakupan ini.
        </p>
      ) : (
        <ul className="feed-list live-feed">
          {items.map((item) => {
            const paid = item.paymentStatus === "PAID";

            return (
              <li key={item.id}>
                <span className="feed-time">
                  <strong>{inquiryClock(item.queriedAt)}</strong>
                  <small>WIB</small>
                </span>
                <div className="feed-copy">
                  <strong>{item.idpel || "IDPEL —"}</strong>
                  <span>
                    <b>{formatPeriod(item.period)}</b>
                    <em aria-hidden="true">•</em>
                    {item.amount > 0
                      ? formatCurrency(item.amount)
                      : "Nominal belum tersedia"}
                  </span>
                </div>
                <span
                  className={`feed-status ${paid ? "is-paid" : "is-unpaid"}`}
                  title={
                    item.billingMatches
                      ? "Status mengikuti billing terkini"
                      : "Billing belum terbaca; memakai status audit"
                  }
                >
                  {paid ? "LUNAS" : "BELUM"}
                </span>
              </li>
            );
          })}
        </ul>
      )}
      <div className="live-feed-summary" aria-label="Ringkasan status inquiry">
        <span className="is-paid">{paidCount} lunas</span>
        <span className="is-unpaid">{unpaidCount} belum</span>
        <span>{items.length} inquiry terbaru</span>
      </div>
      <p className="panel-foot">
        Status pembayaran mengikuti billing terkini; feed diperbarui otomatis
        tiap 30 detik dan bersifat read-only.
      </p>
    </PanelShell>
  );
}

function auditTone(result: string) {
  switch (result.trim().toUpperCase()) {
    case "OK":
    case "SUCCESS":
      return "is-success";
    case "WARN":
    case "WARNING":
    case "REQUESTED":
    case "PENDING":
      return "is-warning";
    default:
      return "is-danger";
  }
}

export function LiveLogPanel({
  items,
  error,
}: {
  items: LiveAuditItem[];
  error: string | null;
}) {
  return (
    <PanelShell
      eyebrow="Jejak aktivitas"
      title="Log live"
      subtitle="Aksi terbaru yang tercatat di audit server"
      aside={<span className="badge">Terbaru</span>}
      className="live-panel"
    >
      {error ? (
        <p className="feed-empty">{error}</p>
      ) : items.length === 0 ? (
        <p className="feed-empty">Belum ada aktivitas pada cakupan ini.</p>
      ) : (
        <ul className="feed-list feed-list-audit">
          {items.map((item, index) => (
            <li key={`${item.id || item.createdAt || "audit"}-${index}`}>
              <span className="feed-time">{formatDateTime(item.createdAt)}</span>
              <div className="feed-copy">
                <strong>{item.action || "AKTIVITAS"}</strong>
                <span>
                  {item.actorName || "Sistem"}
                  {item.module ? ` · ${item.module}` : ""}
                </span>
              </div>
              <span className={`feed-status ${auditTone(item.result)}`}>
                {item.result || "OK"}
              </span>
            </li>
          ))}
        </ul>
      )}
      <p className="panel-foot">Log tidak menampilkan detail sensitif.</p>
    </PanelShell>
  );
}
