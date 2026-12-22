import { requireAdmin } from "@/lib/auth";
import { mapBillingTotals } from "@/lib/billing";
import { formatNumber, formatPercent } from "@/lib/format";
import { formatDateTime } from "@/lib/format-datetime";
import { currentPeriodValue, parsePeriod } from "@/lib/periods";
import { formatCompact } from "../charts";
import { ScrollHeading } from "../scroll-heading";
import { Badge, EmptyRow } from "../ui";

type ContainerMetric = {
  name?: string;
  state?: string;
  health?: string | null;
  critical?: boolean;
  optional?: boolean;
  unhealthy?: boolean;
  restarts?: number;
  mem_mb?: number | null;
  cpu_pct?: number | null;
};

type HealthSnapshot = {
  captured_at?: string | null;
  collector_version?: string | null;
  host?: {
    cpu_count?: number | null;
    cpu_pct?: number | null;
    load1?: number | null;
    load5?: number | null;
    load15?: number | null;
    mem_total_mb?: number | null;
    mem_available_mb?: number | null;
    mem_used_mb?: number | null;
    disk_total_gb?: number | null;
    disk_used_gb?: number | null;
    disk_avail_gb?: number | null;
    uptime_seconds?: number | null;
  } | null;
  docker?: {
    total?: number | null;
    running?: number | null;
    unhealthy?: number | null;
    containers?: ContainerMetric[] | null;
  } | null;
  postgres?: {
    version?: string | null;
    connections?: number | null;
    max_connections?: number | null;
    db_size_mb?: number | null;
    active?: number | null;
    idle?: number | null;
    slow_queries?: number | null;
    deadlocks?: number | null;
    cache_hit_pct?: number | null;
    long_tx?: number | null;
    locks_waiting?: number | null;
  } | null;
  worker?: {
    container_state?: string | null;
    sync_running?: number | null;
    sync_failed_24h?: number | null;
    sync_stuck?: number | null;
    retry_pending?: number | null;
    retry_dead?: number | null;
    oldest_retry_age_min?: number | null;
    last_sync_at?: string | null;
    last_inquiry_at?: string | null;
    scheduler_jobs?: number | null;
  } | null;
  redis?: {
    state?: string | null;
    used_memory_mb?: number | null;
    peak_memory_mb?: number | null;
    connected_clients?: number | null;
    evicted_keys?: number | null;
    keys?: number | null;
  } | null;
  supabase?: {
    checked_at?: string | null;
    services?: Array<{
      name?: string;
      status?: string;
      latency_ms?: number | null;
      http_status?: number | null;
      critical?: boolean;
      detail?: string | null;
    }> | null;
  } | null;
  alerts?: Array<{
    code?: string;
    level?: string;
    message?: string;
  }> | null;
};

type HealthResponse = {
  latest?: HealthSnapshot | null;
  history?: HealthSnapshot[] | null;
  generated_at?: string | null;
};

function numeric(value: number | null | undefined) {
  return typeof value === "number" && Number.isFinite(value) ? value : null;
}

function text(value: string | null | undefined) {
  return value?.trim() || "—";
}

function number(value: number | null | undefined) {
  const n = numeric(value);
  return n === null ? "—" : formatNumber(n);
}

function decimal(value: number | null | undefined, digits = 1) {
  const n = numeric(value);
  return n === null ? "—" : n.toFixed(digits);
}

function pct(value: number | null | undefined) {
  const n = numeric(value);
  return n === null ? "—" : formatPercent(n);
}

function mb(value: number | null | undefined) {
  const n = numeric(value);
  return n === null ? "—" : `${formatNumber(Math.round(n))} MB`;
}

function gb(value: number | null | undefined) {
  const n = numeric(value);
  return n === null ? "—" : `${n.toFixed(1)} GB`;
}

function duration(seconds: number | null | undefined) {
  const n = numeric(seconds);
  if (n === null) {
    return "—";
  }
  const days = Math.floor(n / 86_400);
  const hours = Math.floor((n % 86_400) / 3_600);
  const minutes = Math.floor((n % 3_600) / 60);
  return `${days}h ${hours}j ${minutes}m`;
}

function Metric({
  label,
  value,
  note,
}: {
  label: string;
  value: string;
  note?: string;
}) {
  return (
    <article className="kpi-card">
      <p className="kpi-label">{label}</p>
      <p className="kpi-value">{value}</p>
      {note ? <p className="kpi-note">{note}</p> : null}
    </article>
  );
}

export default async function OperationsPage() {
  const { supabase } = await requireAdmin();

  // Jangan panggil admin_get_operational_counts: RPC itu terlalu berat dan
  // terbukti kena statement timeout pada halaman ini. Gunakan agregat ringan
  // yang sudah dipakai dashboard + head count yang terindeks.
  const { data: latestPeriodRow } = await supabase
    .from("billings")
    .select("period")
    .neq("period", "209912")
    .lte("period", currentPeriodValue())
    .order("period", { ascending: false })
    .limit(1)
    .maybeSingle();

  const period = parsePeriod(latestPeriodRow?.period) ?? currentPeriodValue();

  const [
    healthResult,
    totalsResult,
    customersTotalResult,
    customersActiveResult,
    billersActiveResult,
  ] = await Promise.all([
    supabase.rpc("admin_get_system_health", { p_limit: 1 }),
    supabase.rpc("backoffice_billing_totals", { p_period: period }),
    supabase.from("customers").select("id", { count: "exact", head: true }),
    supabase
      .from("customers")
      .select("id", { count: "exact", head: true })
      .eq("status", "ACTIVE"),
    supabase
      .from("profiles")
      .select("id", { count: "exact", head: true })
      .eq("role", "BILLER")
      .eq("active", true),
  ]);

  const health = (healthResult.data ?? null) as HealthResponse | null;
  const latest = health?.latest ?? null;
  const totals = totalsResult.error
    ? null
    : mapBillingTotals(totalsResult.data as Record<string, unknown> | null);
  const errors: string[] = [];

  if (healthResult.error) {
    console.error("Gagal memuat health:", healthResult.error.message);
    errors.push("Snapshot kesehatan belum dapat dimuat.");
  }
  if (totalsResult.error) {
    console.error("Gagal memuat total periode:", totalsResult.error.message);
    errors.push("Ringkasan tagihan periode belum dapat dimuat.");
  }
  if (
    customersTotalResult.error ||
    customersActiveResult.error ||
    billersActiveResult.error
  ) {
    console.error(
      "Gagal memuat hitungan pelanggan/biller:",
      customersTotalResult.error?.message ??
        customersActiveResult.error?.message ??
        billersActiveResult.error?.message,
    );
    errors.push("Hitungan pelanggan/biller belum dapat dimuat.");
  }

  const countsLoaded = !(
    customersTotalResult.error ||
    customersActiveResult.error ||
    billersActiveResult.error
  );
  const customersTotal = countsLoaded
    ? (customersTotalResult.count ?? 0)
    : null;
  const customersActive = countsLoaded
    ? (customersActiveResult.count ?? 0)
    : null;
  const billersActive = countsLoaded ? (billersActiveResult.count ?? 0) : null;

  const containers = latest?.docker?.containers ?? [];
  const unhealthyContainers = containers.filter(
    (container) =>
      container.unhealthy === true ||
      container.health?.toLowerCase() === "unhealthy",
  ).length;
  const services = latest?.supabase?.services ?? [];
  const alerts = latest?.alerts ?? [];

  return (
    <main className="content">
      <section className="page-hero">
        <div className="hero-copy">
          <p className="eyebrow">BMAX SuperApps · Pusat Operasional</p>
          <ScrollHeading text="Infrastruktur dalam satu snapshot." />
          <p>
            Halaman ADMIN-only untuk membaca snapshot collector: host, Docker,
            PostgreSQL, worker/Redis, Supabase, alert, dan hitungan operasional
            ringan.
            Backoffice tidak mengirim perintah shell atau runbook.
          </p>
        </div>
        <div className="hero-side">
          <span className="live-pill">
            <span className="live-dot" aria-hidden="true" />
            Read-only
          </span>
          <p className="hero-date">
            Snapshot: {formatDateTime(latest?.captured_at)}
          </p>
          <p className="hero-source">
            Collector: {text(latest?.collector_version)}
          </p>
        </div>
      </section>

      {errors.length > 0 ? (
        <p className="error-banner" role="alert">
          {errors.join(" ")}
        </p>
      ) : null}

      <section className="kpi-grid" aria-label="Hitungan operasional">
        <Metric
          label="Pelanggan aktif"
          value={number(customersActive)}
          note={`dari ${number(customersTotal)} pelanggan`}
        />
        <Metric
          label="Biller aktif"
          value={number(billersActive)}
          note="akun biller dengan status aktif"
        />
        <Metric
          label="Tagihan periode"
          value={number(totals?.billings)}
          note={`${number(totals?.paid)} lunas · ${number(totals?.unpaid)} belum`}
        />
        <Metric
          label="RPTAG periode"
          value={totals ? formatCompact(totals.rptag) : "—"}
          note={totals?.period ?? "periode terbaru"}
        />
        <Metric
          label="Retry pending"
          value={number(latest?.worker?.retry_pending)}
          note={`${number(latest?.worker?.retry_dead)} retry DEAD`}
        />
        <Metric
          label="Sync gagal 24 jam"
          value={number(latest?.worker?.sync_failed_24h)}
          note={`${number(latest?.worker?.sync_running)} job berjalan`}
        />
      </section>

      <section className="panel list-panel" id="alerts" aria-label="Alert operasional">
        <header className="panel-head panel-head-padded">
          <div>
            <ScrollHeading as="h3" text="Alert collector" />
            <p className="panel-subtitle">
              {alerts.length > 0
                ? `${alerts.length} alert pada snapshot terakhir`
                : "Tidak ada alert pada snapshot terakhir"}
            </p>
          </div>
          <Badge tone={alerts.length > 0 ? "amber" : "green"}>
            {alerts.length > 0 ? "Perlu perhatian" : "Bersih"}
          </Badge>
        </header>
        {alerts.length === 0 ? (
          <p className="empty-state panel-empty">
            {latest
              ? "Collector tidak mengirim alert pada snapshot ini."
              : "Belum ada snapshot collector. Jalankan collector VPS untuk mengisi data."}
          </p>
        ) : (
          <ul className="alert-list">
            {alerts.map((alert, index) => (
              <li key={`${alert.code ?? "alert"}-${index}`}>
                <Badge
                  tone={
                    alert.level?.toUpperCase() === "CRITICAL" ? "red" : "amber"
                  }
                >
                  {alert.level || "WARN"}
                </Badge>
                <span>
                  <strong>{alert.code || "ALERT"}</strong>{" "}
                  {alert.message || "Tanpa pesan."}
                </span>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="ops-grid" aria-label="Metrik infrastruktur">
        <section className="panel" id="vps">
          <header className="panel-head">
            <div>
              <ScrollHeading as="h3" text="Host / VPS" />
              <p className="panel-subtitle">CPU, load, RAM, disk, uptime</p>
            </div>
          </header>
          <dl className="metric-list">
            <div>
              <dt>CPU</dt>
              <dd>
                {pct(latest?.host?.cpu_pct)} · {number(latest?.host?.cpu_count)} core
              </dd>
            </div>
            <div>
              <dt>Load 1 / 5 / 15</dt>
              <dd>
                {decimal(latest?.host?.load1)} / {decimal(latest?.host?.load5)} /{" "}
                {decimal(latest?.host?.load15)}
              </dd>
            </div>
            <div>
              <dt>RAM</dt>
              <dd>
                {mb(latest?.host?.mem_used_mb)} / {mb(latest?.host?.mem_total_mb)}
              </dd>
            </div>
            <div>
              <dt>Disk</dt>
              <dd>
                {gb(latest?.host?.disk_used_gb)} / {gb(latest?.host?.disk_total_gb)}
              </dd>
            </div>
            <div>
              <dt>Uptime</dt>
              <dd>{duration(latest?.host?.uptime_seconds)}</dd>
            </div>
          </dl>
        </section>

        <section className="panel" id="docker">
          <header className="panel-head">
            <div>
              <ScrollHeading as="h3" text="Docker & Service" />
              <p className="panel-subtitle">
                {number(latest?.docker?.running)} / {number(latest?.docker?.total)}{" "}
                container berjalan
              </p>
            </div>
            <Badge tone={unhealthyContainers > 0 ? "red" : "green"}>
              {number(unhealthyContainers)} unhealthy
            </Badge>
          </header>
          <div className="table-scroll">
            <table className="data-table">
              <thead>
                <tr>
                  <th scope="col">Container</th>
                  <th scope="col">State</th>
                  <th scope="col">Health</th>
                  <th scope="col" className="num">
                    Restart
                  </th>
                  <th scope="col" className="num">
                    Mem
                  </th>
                </tr>
              </thead>
              <tbody>
                {containers.length === 0 ? (
                  <EmptyRow colSpan={5}>Belum ada metrik container.</EmptyRow>
                ) : (
                  containers.map((container) => (
                    <tr key={container.name}>
                      <td className="cell-strong">{text(container.name)}</td>
                      <td>{text(container.state)}</td>
                      <td>{text(container.health)}</td>
                      <td className="num">{number(container.restarts)}</td>
                      <td className="num">
                        {container.mem_mb === null ||
                        container.mem_mb === undefined
                          ? "—"
                          : mb(container.mem_mb)}
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </section>

        <section className="panel" id="postgresql">
          <header className="panel-head">
            <div>
              <ScrollHeading as="h3" text="PostgreSQL" />
              <p className="panel-subtitle">
                {text(latest?.postgres?.version)}
              </p>
            </div>
          </header>
          <dl className="metric-list">
            <div>
              <dt>Koneksi</dt>
              <dd>
                {number(latest?.postgres?.connections)} /{" "}
                {number(latest?.postgres?.max_connections)}
              </dd>
            </div>
            <div>
              <dt>Ukuran database</dt>
              <dd>{mb(latest?.postgres?.db_size_mb)}</dd>
            </div>
            <div>
              <dt>Cache hit</dt>
              <dd>{pct(latest?.postgres?.cache_hit_pct)}</dd>
            </div>
            <div>
              <dt>Slow query / deadlock</dt>
              <dd>
                {number(latest?.postgres?.slow_queries)} /{" "}
                {number(latest?.postgres?.deadlocks)}
              </dd>
            </div>
            <div>
              <dt>Lock menunggu</dt>
              <dd>{number(latest?.postgres?.locks_waiting)}</dd>
            </div>
          </dl>
        </section>

        <section className="panel" id="worker">
          <header className="panel-head">
            <div>
              <ScrollHeading as="h3" text="Worker & Redis" />
              <p className="panel-subtitle">
                Worker: {text(latest?.worker?.container_state)} · Redis:{" "}
                {text(latest?.redis?.state)}
              </p>
            </div>
          </header>
          <dl className="metric-list">
            <div>
              <dt>Sync berjalan / gagal 24 jam</dt>
              <dd>
                {number(latest?.worker?.sync_running)} /{" "}
                {number(latest?.worker?.sync_failed_24h)}
              </dd>
            </div>
            <div>
              <dt>Retry pending / DEAD</dt>
              <dd>
                {number(latest?.worker?.retry_pending)} /{" "}
                {number(latest?.worker?.retry_dead)}
              </dd>
            </div>
            <div>
              <dt>Sync macet</dt>
              <dd>{number(latest?.worker?.sync_stuck)}</dd>
            </div>
            <div>
              <dt>Scheduler job</dt>
              <dd>{number(latest?.worker?.scheduler_jobs)}</dd>
            </div>
            <div>
              <dt>Redis memory / client</dt>
              <dd>
                {mb(latest?.redis?.used_memory_mb)} /{" "}
                {number(latest?.redis?.connected_clients)}
              </dd>
            </div>
            <div>
              <dt>Sync terakhir</dt>
              <dd>{formatDateTime(latest?.worker?.last_sync_at)}</dd>
            </div>
          </dl>
        </section>

        <section className="panel" id="supabase">
          <header className="panel-head">
            <div>
              <ScrollHeading as="h3" text="Supabase Local" />
              <p className="panel-subtitle">
                Pemeriksaan: {formatDateTime(latest?.supabase?.checked_at)}
              </p>
            </div>
          </header>
          <div className="table-scroll">
            <table className="data-table">
              <thead>
                <tr>
                  <th scope="col">Service</th>
                  <th scope="col">Status</th>
                  <th scope="col" className="num">
                    Latensi
                  </th>
                  <th scope="col" className="num">
                    HTTP
                  </th>
                </tr>
              </thead>
              <tbody>
                {services.length === 0 ? (
                  <EmptyRow colSpan={4}>Belum ada pemeriksaan service.</EmptyRow>
                ) : (
                  services.map((service) => (
                    <tr key={service.name}>
                      <td className="cell-strong">{text(service.name)}</td>
                      <td>{text(service.status)}</td>
                      <td className="num">
                        {service.latency_ms === null ||
                        service.latency_ms === undefined
                          ? "—"
                          : `${service.latency_ms} ms`}
                      </td>
                      <td className="num">{number(service.http_status)}</td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </section>
      </section>

      <p className="page-foot">
        Snapshot berasal dari collector VPS dan RPC baca ringan; hitungan
        pelanggan/biller memakai head count dengan RLS. Backoffice tidak memiliki
        aksi restart, runbook, atau perubahan konfigurasi. Data yang tidak tersedia
        ditampilkan “—”, bukan nol.
      </p>
    </main>
  );
}
