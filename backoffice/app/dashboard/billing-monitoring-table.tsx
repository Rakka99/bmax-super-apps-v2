import { Fragment, type ReactNode } from "react";
import type { BillerRanking } from "@/lib/biller-ranking";
import { formatCurrency, formatNumber, formatPercent } from "@/lib/format";
import { saldoMilestone, targetSaldoFor } from "@/lib/target-saldo";

type MetricsInput = {
  billingCount: number;
  paidCount: number;
  unpaidCount: number;
  totalAmount: number;
  paidAmount: number;
  unpaidAmount: number;
  totalRptag: number;
  paidRptag: number;
  unpaidRptag: number;
  today: number;
  todayPaidCount: number;
};

type Metrics = MetricsInput & {
  saldoAwal: number;
  saldoBerjalan: number;
  targetAkhir: number;
  sisaTarget: number;
  targetHarian: number;
  pctRealisasi: number;
  saldoLunas: number;
  pctTarget: number;
  rpptlPagi: number;
  morningUnpaidCount: number;
};

function daysInMonth(period: string) {
  if (!/^\d{6}$/.test(period)) return 31;
  const year = Number(period.slice(0, 4));
  const month = Number(period.slice(4, 6));
  return new Date(Date.UTC(year, month, 0)).getUTCDate();
}

function remainingDays(period: string) {
  const now = new Date();
  const jakarta = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Jakarta",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(now);
  const currentPeriod = jakarta.slice(0, 7).replace("-", "");
  const total = daysInMonth(period);

  if (period !== currentPeriod) return total;

  const day = Number(jakarta.slice(8, 10));
  return Math.max(1, total - day + 1);
}

function buildMetrics(input: MetricsInput, period: string): Metrics {
  const saldoAwal =
    input.totalRptag > 0
      ? input.totalRptag
      : input.totalAmount > 0
        ? input.totalAmount
        : input.paidAmount + input.unpaidAmount;
  const saldoBerjalan =
    input.totalRptag > 0
      ? input.unpaidRptag
      : input.unpaidAmount > 0
        ? input.unpaidAmount
        : Math.max(0, saldoAwal - input.paidAmount);
  const targetAkhir = targetSaldoFor(saldoAwal, saldoMilestone("akhir"));
  const sisaTarget = saldoBerjalan - targetAkhir;
  const targetHarian =
    sisaTarget > 0 ? sisaTarget / remainingDays(period) : 0;
  const reductionTarget = Math.max(0, saldoAwal - targetAkhir);
  const achieved = Math.max(0, saldoAwal - saldoBerjalan);
  const saldoLunas =
    input.paidRptag > 0
      ? input.paidRptag
      : input.paidAmount > 0
        ? input.paidAmount
        : Math.max(0, saldoAwal - saldoBerjalan);

  return {
    ...input,
    saldoAwal,
    saldoBerjalan,
    targetAkhir,
    sisaTarget,
    targetHarian,
    pctRealisasi: targetHarian > 0 ? (input.today / targetHarian) * 100 : 0,
    saldoLunas,
    pctTarget:
      reductionTarget > 0 ? (achieved / reductionTarget) * 100 : 0,
    rpptlPagi: saldoBerjalan + input.today,
    morningUnpaidCount: input.unpaidCount + input.todayPaidCount,
  };
}

function rowInput(
  row: BillerRanking,
  today: number,
  todayPaidCount: number,
): MetricsInput {
  return {
    billingCount: row.billingCount,
    paidCount: row.paidCount,
    unpaidCount: row.unpaidCount,
    totalAmount: row.totalAmount,
    paidAmount: row.paidAmount,
    unpaidAmount: row.unpaidAmount,
    totalRptag: row.totalRptag,
    paidRptag: row.paidRptag,
    unpaidRptag: row.unpaidRptag,
    today,
    todayPaidCount,
  };
}

function sumInputs(
  rows: BillerRanking[],
  todayPayments: Record<string, number>,
  todayPaidCounts: Record<string, number>,
) {
  return rows.reduce<MetricsInput>(
    (sum, row) => {
      const today = todayPayments[row.username] ?? 0;
      const todayPaidCount = todayPaidCounts[row.username] ?? 0;
      return {
        billingCount: sum.billingCount + row.billingCount,
        paidCount: sum.paidCount + row.paidCount,
        unpaidCount: sum.unpaidCount + row.unpaidCount,
        totalAmount: sum.totalAmount + row.totalAmount,
        paidAmount: sum.paidAmount + row.paidAmount,
        unpaidAmount: sum.unpaidAmount + row.unpaidAmount,
        totalRptag: sum.totalRptag + row.totalRptag,
        paidRptag: sum.paidRptag + row.paidRptag,
        unpaidRptag: sum.unpaidRptag + row.unpaidRptag,
        today: sum.today + today,
        todayPaidCount: sum.todayPaidCount + todayPaidCount,
      };
    },
    {
      billingCount: 0,
      paidCount: 0,
      unpaidCount: 0,
      totalAmount: 0,
      paidAmount: 0,
      unpaidAmount: 0,
      totalRptag: 0,
      paidRptag: 0,
      unpaidRptag: 0,
      today: 0,
      todayPaidCount: 0,
    },
  );
}

function money(value: number) {
  return formatCurrency(Math.round(value));
}

function percent(value: number) {
  return formatPercent(value);
}

const RANK_TIER_COUNT = 5;

function rankTier(index: number, total: number) {
  if (total <= 1) {
    return 0;
  }

  return Math.min(
    RANK_TIER_COUNT - 1,
    Math.round((index / (total - 1)) * (RANK_TIER_COUNT - 1)),
  );
}

function CountNumber({
  value,
  format = "number",
  animated,
  children,
}: {
  value: number;
  format?: "number" | "currency" | "percent";
  animated?: boolean;
  children: ReactNode;
}) {
  if (!animated) return <>{children}</>;
  return (
    <span data-countup={value} data-countup-format={format}>
      {children}
    </span>
  );
}

function AmountCell({
  value,
  className = "",
  animated = false,
}: {
  value: number;
  className?: string;
  animated?: boolean;
}) {
  return (
    <td className={`num ${className}`.trim()}>
      <CountNumber value={value} format="currency" animated={animated}>
        {money(value)}
      </CountNumber>
    </td>
  );
}

function MetricsCells({
  metrics,
  animated = false,
}: {
  metrics: Metrics;
  animated?: boolean;
}) {
  return (
    <>
      <td className="num">
        <CountNumber value={metrics.billingCount} animated={animated}>
          {formatNumber(metrics.billingCount)}
        </CountNumber>
      </td>
      <AmountCell value={metrics.saldoAwal} animated={animated} />
      <td className="num">
        <CountNumber value={metrics.morningUnpaidCount} animated={animated}>
          {formatNumber(metrics.morningUnpaidCount)}
        </CountNumber>
      </td>
      <AmountCell value={metrics.rpptlPagi} animated={animated} />
      <td className="num">
        <CountNumber value={metrics.unpaidCount} animated={animated}>
          {formatNumber(metrics.unpaidCount)}
        </CountNumber>
      </td>
      <AmountCell value={metrics.saldoBerjalan} animated={animated} />
      <AmountCell value={metrics.targetAkhir} animated={animated} />
      <AmountCell
        value={metrics.sisaTarget}
        className={metrics.sisaTarget < 0 ? "is-negative" : ""}
        animated={animated}
      />
      <AmountCell value={metrics.targetHarian} animated={animated} />
      <td className="num">
        <CountNumber value={metrics.todayPaidCount} animated={animated}>
          {formatNumber(metrics.todayPaidCount)}
        </CountNumber>
      </td>
      <AmountCell value={metrics.today} animated={animated} />
      <td className={`num ${metrics.pctRealisasi >= 100 ? "is-good" : ""}`.trim()}>
        <CountNumber
          value={metrics.pctRealisasi}
          format="percent"
          animated={animated}
        >
          {percent(metrics.pctRealisasi)}
        </CountNumber>
      </td>
      <td className="num">
        <CountNumber value={metrics.paidCount} animated={animated}>
          {formatNumber(metrics.paidCount)}
        </CountNumber>
      </td>
      <AmountCell value={metrics.saldoLunas} animated={animated} />
      <td className={`num ${metrics.pctTarget >= 100 ? "is-good" : ""}`.trim()}>
        <CountNumber
          value={metrics.pctTarget}
          format="percent"
          animated={animated}
        >
          {percent(metrics.pctTarget)}
        </CountNumber>
      </td>
    </>
  );
}

export function BillingMonitoringTable({
  rows,
  todayPayments,
  period,
  areaByBiller,
  summaryOnly = false,
  todayPaidCounts = {},
}: {
  rows: BillerRanking[];
  todayPayments: Record<string, number>;
  period: string;
  areaByBiller?: Record<string, string>;
  summaryOnly?: boolean;
  todayPaidCounts?: Record<string, number>;
}) {
  if (!rows.length) {
    return (
      <p className="billing-monitor-empty">
        Belum ada data billing pada periode ini.
      </p>
    );
  }

  const usesAreas = Boolean(areaByBiller && Object.keys(areaByBiller).length);
  const groups = new Map<string, Map<string, BillerRanking[]>>();

  for (const row of rows) {
    const ulpName = row.ulpName?.trim() || "Tanpa ULP";
    const areaName = usesAreas
      ? areaByBiller?.[row.username.trim().toLowerCase()] || "Tanpa wilayah"
      : "";
    const areaGroups = groups.get(ulpName) ?? new Map<string, BillerRanking[]>();
    const list = areaGroups.get(areaName) ?? [];

    list.push(row);
    areaGroups.set(areaName, list);
    groups.set(ulpName, areaGroups);
  }

  const orderedGroups = [...groups.entries()].sort(([left], [right]) =>
    left.localeCompare(right, "id-ID"),
  );
  const grandTotal = buildMetrics(
    sumInputs(rows, todayPayments, todayPaidCounts),
    period,
  );

  return (
    <div className="billing-monitor-scroll">
      <table className="billing-monitor">
        <colgroup>
          <col className="billing-col-no" />
          <col className="billing-col-name" />
          <col className="billing-col-count" />
          <col className="billing-col-money" />
          <col className="billing-col-count" />
          <col className="billing-col-money-wide" />
          <col className="billing-col-count-wide" />
          <col className="billing-col-money-wide" />
          <col className="billing-col-target" />
          <col className="billing-col-target" />
          <col className="billing-col-target" />
          <col className="billing-col-count-wide" />
          <col className="billing-col-money" />
          <col className="billing-col-percent" />
          <col className="billing-col-count-wide" />
          <col className="billing-col-money" />
          <col className="billing-col-percent-wide" />
        </colgroup>
        <thead>
          <tr>
            {summaryOnly && usesAreas ? (
              <th scope="col" colSpan={2} className="billing-region-head">
                Wilayah
              </th>
            ) : (
              <>
                <th scope="col">No</th>
                <th scope="col">Nama</th>
              </>
            )}
            <th scope="col" title="Jumlah pelanggan/tagihan periode">Saldo Awal (Pelanggan)</th>
            <th scope="col" title="Total RPTAG periode">Saldo Awal (Rp)</th>
            <th scope="col" title="Jumlah tagihan belum bayar pagi">Saldo Pagi (Pelanggan)</th>
            <th scope="col" title="Nilai tagihan belum bayar pagi (RPPTL)">Saldo Pagi RPPTL (Rp)</th>
            <th scope="col" title="Jumlah tagihan belum bayar saat ini">Saldo Saat Ini (Pelanggan)</th>
            <th scope="col" title="Nilai tagihan belum bayar saat ini (RPPTL)">Saldo Saat Ini RPPTL (Rp)</th>
            <th scope="col">Target Akhir Bulan</th>
            <th scope="col">Sisa ke Target</th>
            <th scope="col">Target Pelunasan Harian</th>
            <th scope="col" title="Jumlah tagihan lunas hari ini">Realisasi Hari Ini (Pelanggan)</th>
            <th scope="col">Realisasi Hari Ini (Rp)</th>
            <th scope="col">% (Rp)</th>
            <th scope="col" title="Jumlah tagihan lunas">Saldo Lunas (Pelanggan)</th>
            <th scope="col">Saldo Lunas (Rp)</th>
            <th scope="col">% Target Tgl Akhir</th>
          </tr>
        </thead>
        {orderedGroups.map(([groupName, areaGroups]) => {
          const groupRows = [...areaGroups.values()].flat();
          const orderedAreas = [...areaGroups.entries()].sort(([left], [right]) =>
            left.localeCompare(right, "id-ID"),
          );
          const renderBillerRow = (
            row: BillerRanking,
            index: number,
            prefix: string,
            tier?: number,
          ) => {
            const metrics = buildMetrics(
              rowInput(
                row,
                todayPayments[row.username] ?? 0,
                todayPaidCounts[row.username] ?? 0,
              ),
              period,
            );

            return (
              <tr key={`${prefix}-${row.username || row.name}`}>
                <td className="num">{index + 1}</td>
                <td className="billing-monitor-name">
                  <strong
                    className={
                      tier === undefined ? undefined : `billing-rank-${tier}`
                    }
                  >
                    {row.name}
                  </strong>
                  {row.username ? <span>{row.username}</span> : null}
                </td>
                <MetricsCells metrics={metrics} />
              </tr>
            );
          };

          return (
            <tbody key={groupName}>
              <tr className="billing-monitor-group">
                <td colSpan={17}>
                  <span>{groupName}</span>
                  <small>
                    {groupRows.length} biller
                    {usesAreas ? ` · ${areaGroups.size} wilayah` : ""}
                  </small>
                </td>
              </tr>

              {usesAreas ? (
                summaryOnly ? (
                  orderedAreas.map(([areaName, areaRows], areaIndex) => {
                    const areaMetrics = buildMetrics(
                      sumInputs(areaRows, todayPayments, todayPaidCounts),
                      period,
                    );
                    const areaTier = rankTier(
                      areaIndex,
                      orderedAreas.length,
                    );

                    return (
                      <tr
                        className="billing-monitor-area-subtotal"
                        key={`${groupName}-${areaName}-summary`}
                      >
                        <td colSpan={2}>
                          <span className={`billing-rank-${areaTier}`}>
                            {areaName}
                          </span>
                          <small className="billing-area-count">
                            {areaRows.length} biller
                          </small>
                        </td>
                        <MetricsCells metrics={areaMetrics} />
                      </tr>
                    );
                  })
                ) : (
                  orderedAreas.map(([areaName, areaRows], areaIndex) => {
                    const areaTier = rankTier(areaIndex, orderedAreas.length);

                    return (
                      <Fragment key={`${groupName}-${areaName}`}>
                        <tr className="billing-monitor-area">
                          <td colSpan={17}>
                            <span className={`billing-rank-${areaTier}`}>
                              {areaName}
                            </span>
                            <small>{areaRows.length} biller</small>
                          </td>
                        </tr>
                        {areaRows.map((row, index) =>
                          renderBillerRow(
                            row,
                            index,
                            `${groupName}-${areaName}`,
                            rankTier(index, areaRows.length),
                          ),
                        )}
                      </Fragment>
                    );
                  })
                )
              ) : (
                groupRows.map((row, index) =>
                  renderBillerRow(row, index, groupName),
                )
              )}

            </tbody>
          );
        })}
        <tfoot>
          <tr>
            <td colSpan={2}>Total semua biller</td>
            <MetricsCells metrics={grandTotal} animated />
          </tr>
        </tfoot>
      </table>
    </div>
  );
}
