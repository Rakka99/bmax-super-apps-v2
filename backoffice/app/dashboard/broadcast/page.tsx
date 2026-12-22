import Link from "next/link";
import { getUlpById, requireStaff } from "@/lib/auth";
import { formatNumber } from "@/lib/format";
import { formatDateTime } from "@/lib/format-datetime";
import {
  broadcastReadPercent,
  broadcastScopeLabel,
  mapBroadcastAudience,
  mapBroadcastRows,
  type BroadcastAudience,
} from "@/lib/broadcast";
import {
  Badge,
  PAGE_SIZE,
  PageHeader,
  Pagination,
  firstValue,
  parsePage,
  type QueryValue,
} from "../ui";
import { sendBroadcastAction } from "./actions";
import { BroadcastSubmitButton } from "./broadcast-submit";

const ERROR_MESSAGES: Record<string, string> = {
  forbidden: "Akun ini tidak memiliki akses broadcast.",
  forbidden_global: "Operasi ini hanya untuk Admin global.",
  forbidden_all:
    "Broadcast semua ULP hanya dapat dikirim oleh Admin global (tanpa ULP).",
  no_ulp_scope: "Akun ini belum memiliki ULP, jadi broadcast ULP tidak tersedia.",
  no_priority_recipients:
    "Tidak ada username prioritas terdaftar untuk ULP ini. Hubungi admin pusat.",
  rate_limited: "Terlalu cepat. Tunggu 30 detik sebelum mengirim lagi.",
  invalid_title: "Judul wajib diisi, maksimal 120 karakter.",
  invalid_message: "Pesan wajib diisi, maksimal 1000 karakter.",
  invalid_scope: "Target broadcast tidak valid.",
  auth_required: "Sesi login tidak valid. Silakan masuk ulang.",
  send_failed: "Broadcast belum dapat dikirim. Coba lagi.",
};

interface PageProps {
  searchParams: Promise<{
    page?: QueryValue;
    ok?: QueryValue;
    error?: QueryValue;
    count?: QueryValue;
  }>;
}

export default async function BroadcastPage({ searchParams }: PageProps) {
  const params = await searchParams;
  const page = parsePage(params.page);
  const { supabase, profile } = await requireStaff();

  const ulp = profile.ulp_id ? await getUlpById(profile.ulp_id) : null;
  const hasUlp = Boolean(profile.ulp_id);
  const isGlobalAdmin = profile.role === "ADMIN" && !hasUlp;
  const canSend = hasUlp || isGlobalAdmin;

  let audience: BroadcastAudience | null = null;
  let allAudience: BroadcastAudience | null = null;
  let audienceError: string | null = null;

  if (hasUlp) {
    const { data, error } = await supabase.rpc(
      "backoffice_broadcast_audience",
      { p_scope: "ULP_BILLERS" },
    );

    if (error) {
      console.error("Gagal menghitung audiens broadcast ULP:", error.message);
      audienceError = "Jumlah penerima ULP belum dapat dihitung.";
    } else {
      audience = mapBroadcastAudience(data);
    }

    if (audience?.canSendAll) {
      const allResult = await supabase.rpc("backoffice_broadcast_audience", {
        p_scope: "ALL_BILLERS",
      });

      if (allResult.error) {
        console.error(
          "Gagal menghitung audiens broadcast semua ULP:",
          allResult.error.message,
        );
      } else {
        allAudience = mapBroadcastAudience(allResult.data);
      }
    }
  } else if (isGlobalAdmin) {
    const allResult = await supabase.rpc("backoffice_broadcast_audience", {
      p_scope: "ALL_BILLERS",
    });

    if (allResult.error) {
      console.error(
        "Gagal menghitung audiens broadcast semua ULP:",
        allResult.error.message,
      );
      audienceError = "Jumlah penerima semua ULP belum dapat dihitung.";
    } else {
      allAudience = mapBroadcastAudience(allResult.data);
    }
  }

  const historyResult = await supabase.rpc("backoffice_list_broadcasts", {
    p_limit: PAGE_SIZE,
    p_offset: (page - 1) * PAGE_SIZE,
  });

  const historyRows = historyResult.error
    ? []
    : mapBroadcastRows(historyResult.data);
  const total = historyRows[0]?.totalCount ?? 0;
  const historyError = historyResult.error
    ? "Riwayat broadcast belum dapat dimuat."
    : null;

  const successCount = Number(firstValue(params.count) ?? 0);
  const errorCode = String(firstValue(params.error) ?? "");
  const errorMessage = ERROR_MESSAGES[errorCode];
  const ulpName = audience?.ulpName || ulp?.name || "ULP";

  return (
    <main className="content broadcast-page">
      <PageHeader
        title="Broadcast"
        total={total}
        unit="Riwayat"
        extras={[
          {
            label: "ULP",
            value: isGlobalAdmin ? "Global" : hasUlp ? ulpName : "Tanpa ULP",
          },
        ]}
      />

      {params.ok === "sent" ? (
        <p className="success-banner" role="status">
          Broadcast terkirim ke {formatNumber(successCount)} penerima.
        </p>
      ) : null}
      {errorMessage ? (
        <p className="error-banner" role="alert">
          {errorMessage}
        </p>
      ) : null}
      {audienceError ? (
        <p className="error-banner" role="alert">
          {audienceError}
        </p>
      ) : null}

      <div className="broadcast-layout">
        <section className="panel broadcast-compose" aria-label="Kirim broadcast">
          <header className="panel-head">
            <div>
              <h2>Pesan baru</h2>
              <p className="panel-subtitle">
                Pesan resmi ke biller prioritas. Pilih target sesuai cakupan akun.
              </p>
            </div>
          </header>

          {!canSend ? (
            <div className="broadcast-unavailable">
              <strong>Broadcast memerlukan scope ULP.</strong>
              <p>
                Akun Supervisor tanpa ULP tidak dapat mengirim broadcast.
                Gunakan akun Admin ULP atau Admin global.
              </p>
            </div>
          ) : (
            <form action={sendBroadcastAction} className="broadcast-form">
              <label className="field">
                <span>Judul</span>
                <input
                  name="title"
                  type="text"
                  required
                  maxLength={120}
                  placeholder="Contoh: Informasi pemeliharaan jaringan"
                />
              </label>

              <label className="field">
                <span>Pesan</span>
                <textarea
                  name="message"
                  required
                  maxLength={1000}
                  rows={5}
                  placeholder="Tulis pesan yang akan tampil di aplikasi Biller…"
                />
              </label>

              <fieldset className="broadcast-targets">
                <legend>Target penerima</legend>
                {hasUlp ? (
                  <label className="broadcast-target">
                    <input
                      type="radio"
                      name="scope"
                      value="ULP_BILLERS"
                      defaultChecked={!isGlobalAdmin}
                    />
                    <span>
                      <strong>Biller prioritas ULP {ulpName}</strong>
                      <small>
                        {formatNumber(audience?.recipientCount ?? 0)} biller
                        prioritas
                      </small>
                    </span>
                  </label>
                ) : null}

                {isGlobalAdmin || allAudience?.canSendAll ? (
                  <label
                    className={`broadcast-target${hasUlp ? " is-wide" : ""}`}
                  >
                    <input
                      type="radio"
                      name="scope"
                      value="ALL_BILLERS"
                      defaultChecked={isGlobalAdmin}
                    />
                    <span>
                      <strong>Semua biller prioritas</strong>
                      <small>
                        {formatNumber(allAudience?.recipientCount ?? 0)} biller
                        prioritas · seluruh ULP
                      </small>
                    </span>
                  </label>
                ) : null}
              </fieldset>

              <div className="broadcast-form-actions">
                <BroadcastSubmitButton />
                <Link className="button button-ghost" href="/dashboard/broadcast">
                  Reset
                </Link>
              </div>
              <p className="broadcast-hint">
                Pesan tampil sebagai notifikasi mengambang + notifikasi Android.
                Penerima hanya dapat membaca pesan miliknya.
              </p>
            </form>
          )}
        </section>

        <section className="panel broadcast-history" aria-label="Riwayat broadcast">
          <header className="panel-head">
            <div>
              <h2>Riwayat broadcast</h2>
              <p className="panel-subtitle">
                {isGlobalAdmin
                  ? "Seluruh broadcast dari semua ULP."
                  : "ULP sendiri dan broadcast semua ULP yang diterima biller ULP."}
              </p>
            </div>
            <Badge tone="blue">Read-only</Badge>
          </header>

          {historyError ? (
            <p className="error-banner" role="alert">
              {historyError}
            </p>
          ) : historyRows.length === 0 ? (
            <div className="broadcast-empty">
              Belum ada broadcast pada cakupan ini.
            </div>
          ) : (
            <div className="table-scroll">
              <table className="data-table broadcast-table">
                <thead>
                  <tr>
                    <th scope="col">Waktu</th>
                    <th scope="col">Pesan</th>
                    <th scope="col">Cakupan</th>
                    <th scope="col">Pengirim</th>
                    <th scope="col" className="num">Penerima</th>
                    <th scope="col" className="num">Dibaca</th>
                  </tr>
                </thead>
                <tbody>
                  {historyRows.map((row) => {
                    const readPercent = broadcastReadPercent(row);

                    return (
                      <tr key={row.id}>
                        <td className="mono">
                          {formatDateTime(row.createdAt)}
                        </td>
                        <td className="broadcast-message-cell">
                          <strong>{row.title}</strong>
                          <span>{row.message}</span>
                        </td>
                        <td>
                          <Badge
                            tone={
                              row.scope === "ALL_BILLERS" ? "amber" : "blue"
                            }
                          >
                            {broadcastScopeLabel(row)}
                          </Badge>
                        </td>
                        <td>
                          {row.senderName}
                          <span className="cell-sub">{row.senderRole}</span>
                        </td>
                        <td className="num">
                          {formatNumber(row.recipientCount)}
                        </td>
                        <td className="num">
                          {formatNumber(row.readCount)}
                          <span className="cell-sub">{readPercent}%</span>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}

          {historyRows.length > 0 ? (
            <Pagination
              path="/dashboard/broadcast"
              page={page}
              total={total}
              params={{}}
            />
          ) : null}
        </section>
      </div>
    </main>
  );
}

