import Link from "next/link";
import { requireAdmin } from "@/lib/auth";
import { formatNumber } from "@/lib/format";
import { formatDateTime } from "@/lib/format-datetime";
import { Badge, EmptyRow, PageHeader } from "../ui";

type IntegrityFinding = {
  code?: string | null;
  label?: string | null;
  severity?: string | null;
  count?: number | string | null;
  detail?: string | null;
  sample?: unknown;
};

type IntegrityResult = {
  checked_at?: string | null;
  findings?: IntegrityFinding[] | null;
  total_issues?: number | string | null;
};

function findingCount(finding: IntegrityFinding) {
  const value = Number(finding.count);
  return Number.isFinite(value) ? Math.max(0, value) : 0;
}

function severityTone(severity: string | null | undefined) {
  switch ((severity ?? "").toUpperCase()) {
    case "HIGH":
      return "red" as const;
    case "MEDIUM":
      return "amber" as const;
    case "LOW":
      return "muted" as const;
    default:
      return "muted" as const;
  }
}

function sampleItems(sample: unknown) {
  if (Array.isArray(sample)) {
    return sample.map((item) => String(item));
  }
  if (sample === null || sample === undefined || sample === "") {
    return [];
  }
  return [String(sample)];
}

export default async function IntegrityPage() {
  const { supabase, profile } = await requireAdmin();
  const isGlobalAdmin = !profile.ulp_id;
  let data: IntegrityResult | null = null;
  let error: string | null = null;

  if (isGlobalAdmin) {
    const response = await supabase.rpc("admin_run_integrity_audit");

    if (response.error) {
      console.error("Gagal menjalankan audit integritas:", response.error.message);
      error = "Audit integritas belum dapat dijalankan.";
    } else {
      data = (response.data ?? null) as IntegrityResult | null;
    }
  }

  const findings = data?.findings ?? [];
  const issues = findings.filter((finding) => findingCount(finding) > 0);
  const highIssues = issues.filter(
    (finding) => (finding.severity ?? "").toUpperCase() === "HIGH",
  );
  const totalIssues = Number(data?.total_issues ?? issues.length);
  const checkedAt = data?.checked_at ?? null;

  return (
    <main className="content">
      <PageHeader
        title="Audit Data"
        description="Pemeriksaan integritas read-only untuk billing, pelanggan, retry, dan staging. Audit tidak memperbaiki data secara otomatis; temuan dan sampel ditampilkan untuk ditinjau ADMIN."
        total={isGlobalAdmin ? totalIssues : 0}
        unit="Kategori bermasalah"
      />

      <div className="page-actions">
        <Link
          className="button button-ghost button-small"
          href="/dashboard/integrity"
        >
          Jalankan ulang
        </Link>
        <span className="badge badge-blue">Read-only · ADMIN global</span>
      </div>

      {!isGlobalAdmin ? (
        <p className="empty-state" role="status">
          Audit Data hanya dapat dijalankan oleh ADMIN global. Akun ADMIN ULP
          tidak memiliki cakupan diagnostik lintas ULP, jadi RPC server menolak
          eksekusinya.
        </p>
      ) : error ? (
        <p className="error-banner" role="alert">
          {error} Coba muat ulang halaman.
        </p>
      ) : (
        <>
          <section className="kpi-grid" aria-label="Ringkasan audit integritas">
            <article className="kpi-card">
              <p className="kpi-label">Kategori bermasalah</p>
              <p className="kpi-value">{formatNumber(totalIssues)}</p>
              <p className="kpi-note">dari {formatNumber(findings.length)} pemeriksaan</p>
            </article>
            <article className="kpi-card">
              <p className="kpi-label">Temuan HIGH</p>
              <p className="kpi-value">{formatNumber(highIssues.length)}</p>
              <p className="kpi-note">kategori yang perlu diprioritaskan</p>
            </article>
            <article className="kpi-card">
              <p className="kpi-label">Kategori bersih</p>
              <p className="kpi-value">
                {formatNumber(findings.length - issues.length)}
              </p>
              <p className="kpi-note">tidak ada baris bermasalah</p>
            </article>
            <article className="kpi-card">
              <p className="kpi-label">Waktu audit</p>
              <p className="kpi-value kpi-value-small">
                {formatDateTime(checkedAt)}
              </p>
              <p className="kpi-note">dihitung oleh server</p>
            </article>
          </section>

          <section className="panel list-panel" aria-label="Temuan audit data">
            <header className="panel-head panel-head-padded">
              <div>
                <h3>Hasil pemeriksaan</h3>
                <p className="panel-subtitle">
                  Sampel dibatasi server maksimal lima identitas per kategori.
                </p>
              </div>
              <Badge tone={issues.length > 0 ? "amber" : "green"}>
                {issues.length > 0 ? "Perlu ditinjau" : "Bersih"}
              </Badge>
            </header>

            <div className="table-scroll">
              <table className="data-table">
                <thead>
                  <tr>
                    <th scope="col">Severity</th>
                    <th scope="col">Pemeriksaan</th>
                    <th scope="col" className="num">
                      Temuan
                    </th>
                    <th scope="col">Sampel</th>
                    <th scope="col">Status</th>
                  </tr>
                </thead>
                <tbody>
                  {findings.length === 0 ? (
                    <EmptyRow colSpan={5}>
                      RPC tidak mengembalikan kategori pemeriksaan.
                    </EmptyRow>
                  ) : (
                    findings.map((finding) => {
                      const count = findingCount(finding);
                      const samples = sampleItems(finding.sample).slice(0, 5);

                      return (
                        <tr key={finding.code ?? finding.label ?? "finding"}>
                          <td>
                            <Badge tone={severityTone(finding.severity)}>
                              {finding.severity || "—"}
                            </Badge>
                          </td>
                          <td className="cell-wrap">
                            <span className="cell-strong">
                              {finding.label || "—"}
                            </span>
                            <span className="cell-sub mono">
                              {finding.code || "—"}
                            </span>
                            <span className="cell-sub">{finding.detail || "—"}</span>
                          </td>
                          <td className="num">{formatNumber(count)}</td>
                          <td className="cell-wrap">
                            {samples.length === 0 ? (
                              "—"
                            ) : (
                              <span className="sample-list">
                                {samples.map((sample, index) => (
                                  <span
                                    className="badge badge-muted mono"
                                    key={`${sample}-${index}`}
                                  >
                                    {sample}
                                  </span>
                                ))}
                              </span>
                            )}
                          </td>
                          <td>
                            <Badge tone={count === 0 ? "green" : "amber"}>
                              {count === 0 ? "Bersih" : "Perlu ditinjau"}
                            </Badge>
                          </td>
                        </tr>
                      );
                    })
                  )}
                </tbody>
              </table>
            </div>
          </section>

          <p className="page-foot">
            RPC ini mencatat satu entri audit <span className="mono">ADMIN_INTEGRITY_AUDIT</span>{" "}
            setiap halaman dijalankan. Tidak ada perbaikan otomatis, perubahan
            tagihan, atau aksi runbook dari halaman ini.
          </p>
        </>
      )}
    </main>
  );
}
