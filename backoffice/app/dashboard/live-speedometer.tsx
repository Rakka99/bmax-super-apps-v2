import type { CSSProperties } from "react";
import { formatNumber, formatPercent } from "@/lib/format";
import { MotionPanel } from "./motion-reveal";
import { ScrollHeading } from "./scroll-heading";

type LiveSpeedometerProps = {
  ratePct: number | null;
  periodLabel: string;
  paid: number;
  unpaid: number;
  eventHour: number;
  eventQuarterHour: number;
  eventError: boolean;
};

const GAUGE_CENTER = { x: 120, y: 105 };
const GAUGE_RADIUS = 78;
const ARC_START = -135;
const ARC_SWEEP = 270;

function polar(radius: number, angleDeg: number) {
  const rad = ((angleDeg - 90) * Math.PI) / 180;
  return {
    x: GAUGE_CENTER.x + radius * Math.cos(rad),
    y: GAUGE_CENTER.y + radius * Math.sin(rad),
  };
}

function arcPath(startDeg: number, endDeg: number, radius = GAUGE_RADIUS) {
  const start = polar(radius, startDeg);
  const end = polar(radius, endDeg);
  const largeArc = endDeg - startDeg > 180 ? 1 : 0;

  return `M ${start.x.toFixed(2)} ${start.y.toFixed(2)} A ${radius} ${radius} 0 ${largeArc} 1 ${end.x.toFixed(2)} ${end.y.toFixed(2)}`;
}

function clampRate(value: number | null) {
  if (value === null || !Number.isFinite(value)) {
    return null;
  }

  return Math.min(100, Math.max(0, value));
}

function rateTone(rate: number | null) {
  if (rate === null) {
    return { color: "#4b6680", label: "Menunggu data" };
  }

  if (rate < 60) {
    return { color: "#c53030", label: "Perlu percepatan" };
  }

  if (rate < 80) {
    return { color: "#b77900", label: "Mendekati target" };
  }

  return { color: "#087556", label: "Target tercapai" };
}

export function LiveSpeedometer({
  ratePct,
  periodLabel,
  paid,
  unpaid,
  eventHour,
  eventQuarterHour,
  eventError,
}: LiveSpeedometerProps) {
  const rate = clampRate(ratePct);
  const tone = rateTone(rate);
  const angle = ARC_START + (ARC_SWEEP * (rate ?? 0)) / 100;
  const quarterPace = eventQuarterHour / 15;
  const hourPace = eventHour / 60;

  return (
    <MotionPanel
      className="panel dash-card speedometer-panel"
      delay={0.1}
    >
      <header className="panel-head dash-card-head">
        <div>
          <p className="panel-eyebrow">Event live inquiry</p>
          <ScrollHeading as="h3" text="Speedometer Event Live inquiry" />
          <p className="panel-subtitle">
            Kolektibilitas {periodLabel} • laju event 15 menit terakhir
          </p>
        </div>
        <span className="speedometer-live" title="Diperbarui otomatis tiap 30 detik">
          <i aria-hidden="true" />
          Live
        </span>
      </header>

      <div className="speedometer-body">
        <div
          className="speedometer-gauge"
          style={{ "--speed-accent": tone.color } as CSSProperties}
        >
          <svg
            viewBox="0 0 240 184"
            role="img"
            aria-label={
              rate === null
                ? "Kolektibilitas inquiry belum tersedia"
                : `Kolektibilitas inquiry ${formatPercent(rate)}`
            }
          >
            <defs>
              <linearGradient id="speed-track" x1="0" y1="0" x2="1" y2="1">
                <stop offset="0%" stopColor="#12335a" />
                <stop offset="100%" stopColor="#1a3e63" />
              </linearGradient>
              <filter id="needle-glow" x="-40%" y="-40%" width="180%" height="180%">
                <feGaussianBlur stdDeviation="2.2" result="blur" />
                <feMerge>
                  <feMergeNode in="blur" />
                  <feMergeNode in="SourceGraphic" />
                </feMerge>
              </filter>
            </defs>

            <path
              d={arcPath(ARC_START, ARC_START + ARC_SWEEP)}
              fill="none"
              stroke="url(#speed-track)"
              strokeWidth="13"
              strokeLinecap="round"
            />
            <path
              d={arcPath(ARC_START + 2, ARC_START + 162 - 2)}
              fill="none"
              stroke="#e46a6a"
              strokeWidth="8"
              strokeLinecap="round"
              opacity="0.88"
            />
            <path
              d={arcPath(ARC_START + 162 + 2, ARC_START + 216 - 2)}
              fill="none"
              stroke="#e8a400"
              strokeWidth="8"
              strokeLinecap="round"
              opacity="0.9"
            />
            <path
              d={arcPath(ARC_START + 216 + 2, ARC_START + 270 - 2)}
              fill="none"
              stroke="#1a9c74"
              strokeWidth="8"
              strokeLinecap="round"
              opacity="0.9"
            />

            {[0, 25, 50, 75, 100].map((tick) => {
              const tickAngle = ARC_START + (ARC_SWEEP * tick) / 100;
              const inner = polar(GAUGE_RADIUS - 13, tickAngle);
              const outer = polar(GAUGE_RADIUS - 4, tickAngle);

              return (
                <line
                  key={tick}
                  x1={inner.x}
                  y1={inner.y}
                  x2={outer.x}
                  y2={outer.y}
                  stroke="#7fa8c9"
                  strokeWidth="1.4"
                  strokeLinecap="round"
                />
              );
            })}

            {[0, 50, 100].map((tick) => {
              const label = polar(GAUGE_RADIUS + 17, ARC_START + (ARC_SWEEP * tick) / 100);

              return (
                <text
                  key={tick}
                  x={label.x}
                  y={label.y + 2.5}
                  fill="#9cc2dd"
                  fontFamily="'JetBrains Mono', Consolas, monospace"
                  fontSize="7.4"
                  fontWeight="700"
                  textAnchor="middle"
                >
                  {tick}
                </text>
              );
            })}

            <g transform={`rotate(${angle} ${GAUGE_CENTER.x} ${GAUGE_CENTER.y})`}>
              <line
                x1={GAUGE_CENTER.x}
                y1={GAUGE_CENTER.y + 12}
                x2={GAUGE_CENTER.x}
                y2={GAUGE_CENTER.y - GAUGE_RADIUS + 17}
                stroke={tone.color}
                strokeWidth="2.8"
                strokeLinecap="round"
                opacity="0.28"
                filter="url(#needle-glow)"
              />
              <line
                x1={GAUGE_CENTER.x}
                y1={GAUGE_CENTER.y + 9}
                x2={GAUGE_CENTER.x}
                y2={GAUGE_CENTER.y - GAUGE_RADIUS + 19}
                stroke="#eaf7ff"
                strokeWidth="2.1"
                strokeLinecap="round"
              />
            </g>

            <circle cx={GAUGE_CENTER.x} cy={GAUGE_CENTER.y} r="9" fill={tone.color} opacity="0.16" />
            <circle cx={GAUGE_CENTER.x} cy={GAUGE_CENTER.y} r="5.4" fill={tone.color} />
            <circle cx={GAUGE_CENTER.x} cy={GAUGE_CENTER.y} r="2.1" fill="#f8fcff" />
          </svg>

          <div className="speedometer-value" aria-hidden="true">
            <strong>{rate === null ? "—" : formatPercent(rate)}</strong>
            <span>Kolektibilitas</span>
          </div>
        </div>

        <div className="speedometer-status-grid">
          <div className="speedometer-stat is-paid">
            <span>Lunas</span>
            <strong>{formatNumber(paid)}</strong>
            <small>tagihan periode</small>
          </div>
          <div className="speedometer-stat is-unpaid">
            <span>Belum bayar</span>
            <strong>{formatNumber(unpaid)}</strong>
            <small>tagihan periode</small>
          </div>
        </div>

        <div className="speedometer-event-strip">
          <span className="speedometer-event-label">
            <i aria-hidden="true" />
            Event live
          </span>
          {eventError ? (
            <strong>Data event belum terbaca</strong>
          ) : (
            <>
              <strong>{formatNumber(eventHour)} / 60 mnt</strong>
              <em>
                {formatNumber(Math.round(quarterPace * 10) / 10)}/mnt
                <small> (15 mnt)</small>
              </em>
            </>
          )}
        </div>

        <p className="speedometer-zone-note">
          <span style={{ background: "#c53030" }} aria-hidden="true" />
          &lt;60
          <span style={{ background: "#b77900" }} aria-hidden="true" />
          60–79
          <span style={{ background: "#087556" }} aria-hidden="true" />
          ≥80
          <b>{tone.label}</b>
          <small>
            rata-rata {formatNumber(Math.round(hourPace * 10) / 10)}/mnt / jam
          </small>
        </p>
      </div>

      <p className="panel-foot">
        Gauge memakai kolektibilitas tagihan periode aktif. Laju event dihitung
        dari audit inquiry yang sudah terscope dan menyegarkan sendiri tiap 30
        detik.
      </p>
    </MotionPanel>
  );
}
