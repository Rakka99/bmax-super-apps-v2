"use client";

import { useEffect, useMemo, useState } from "react";
import { formatCurrency, formatNumber, formatPercent } from "@/lib/format";
import {
  SALDO_MILESTONES,
  calculateSaldoTargets,
  saldoMilestone,
  summarizeSaldoTargets,
  targetDateLabel,
  type SaldoMilestoneId,
  type SaldoTargetInput,
} from "@/lib/target-saldo";

function sisaLabel(value: number) {
  return value < 0
    ? `Lebih ${formatCurrency(Math.abs(value))}`
    : formatCurrency(value);
}

function progressTone(value: number) {
  if (value >= 100) {
    return "is-success";
  }

  if (value >= 75) {
    return "is-secondary";
  }

  return "is-warning";
}

export function TargetSaldoCard({
  inputs,
  period,
  initialMilestone,
}: {
  inputs: SaldoTargetInput[];
  period: string;
  initialMilestone: SaldoMilestoneId;
}) {
  const [milestoneId, setMilestoneId] =
    useState<SaldoMilestoneId>(initialMilestone);
  const [mounted, setMounted] = useState(false);

  useEffect(() => {
    const frame = window.requestAnimationFrame(() => setMounted(true));
    return () => window.cancelAnimationFrame(frame);
  }, []);

  const milestone = saldoMilestone(milestoneId);
  const rows = useMemo(
    () => calculateSaldoTargets(inputs, milestone),
    [inputs, milestone],
  );
  const summary = useMemo(() => summarizeSaldoTargets(rows), [rows]);
  const sortedRows = useMemo(
    () => [...rows].sort((left, right) => right.progressPct - left.progressPct),
    [rows],
  );
  const progressPct = summary?.progressPct ?? 0;
  const ringProgress = Math.max(0, Math.min(100, progressPct));
  const radius = 45;
  const circumference = 2 * Math.PI * radius;
  const offset = mounted
    ? circumference * (1 - ringProgress / 100)
    : circumference;
  const tone = progressTone(progressPct);

  return (
    <section
      id="target-saldo"
      className="panel target-panel"
      aria-label="Target saldo"
    >
      <header className="panel-head">
        <div>
          <p className="target-eyebrow">Target saldo</p>
          <h3>Pencapaian per petugas</h3>
          <p className="panel-subtitle">
            {milestone.title} · {targetDateLabel(milestoneId, period)}
          </p>
        </div>
        <span className="badge badge-green">RPTAG</span>
      </header>

      <div className="target-tabs" role="group" aria-label="Milestone target saldo">
        {SALDO_MILESTONES.map((item) => (
          <button
            key={item.id}
            type="button"
            className={`target-tab${item.id === milestoneId ? " is-active" : ""}`}
            aria-pressed={item.id === milestoneId}
            onClick={() => setMilestoneId(item.id)}
          >
            {item.shortLabel}
          </button>
        ))}
      </div>

      {summary ? (
        <>
          <div className="target-overview">
            <div className={`target-ring ${tone}`}>
              <svg viewBox="0 0 120 120" aria-hidden="true">
                <circle className="target-ring-track" cx="60" cy="60" r={radius} />
                <circle
                  className="target-ring-value"
                  cx="60"
                  cy="60"
                  r={radius}
                  strokeDasharray={circumference}
                  strokeDashoffset={offset}
                />
              </svg>
              <div className="target-ring-label">
                <strong>{formatPercent(progressPct)}</strong>
                <span>progres</span>
              </div>
            </div>

            <div className="target-copy">
              <span className="target-caption">Target saldo</span>
              <strong>{formatCurrency(summary.targetSaldo)}</strong>
              <p className={`target-sisa ${tone}`}>
                Sisa ke target · {sisaLabel(summary.sisaKeTarget)}
              </p>
              <p>
                Saldo berjalan <b>{formatCurrency(summary.saldoBerjalan)}</b>
              </p>
              <p>
                Saldo awal <b>{formatCurrency(summary.saldoAwal)}</b>
              </p>
            </div>
          </div>

          <div className="target-progress" aria-hidden="true">
            <span
              className={tone}
              style={{ width: `${mounted ? ringProgress : 0}%` }}
            />
          </div>

          <div className="target-list-head">
            <span>Pencapaian petugas</span>
            <em>{formatNumber(rows.length)} petugas</em>
          </div>

          <ol className="target-list">
            {sortedRows.slice(0, 4).map((row, index) => (
              <li key={`${row.input.id}-${row.input.name}`}>
                <span className={`target-place${index < 3 ? ` is-top-${index + 1}` : ""}`}>
                  {index + 1}
                </span>
                <div className="target-person">
                  <span>{row.input.name}</span>
                  <small>
                    {formatNumber(row.input.billingCount)} tagihan · sisa{" "}
                    {sisaLabel(row.sisaKeTarget)}
                  </small>
                  <div className="target-mini-track" aria-hidden="true">
                    <span
                      className={progressTone(row.progressPct)}
                      style={{
                        width: `${mounted ? Math.max(0, Math.min(100, row.progressPct)) : 0}%`,
                      }}
                    />
                  </div>
                </div>
                <strong className={progressTone(row.progressPct)}>
                  {formatPercent(row.progressPct)}
                </strong>
              </li>
            ))}
          </ol>

          <p className="target-foot">
            Target = saldo awal × rasio sisa target. Progres = (saldo awal −
            saldo berjalan) ÷ (saldo awal − target).
          </p>
        </>
      ) : (
        <div className="target-empty">
          <p>Data ranking biller belum tersedia untuk periode ini.</p>
          <span>Target saldo muncul setelah ranking RPTAG berhasil dimuat.</span>
        </div>
      )}
    </section>
  );
}
