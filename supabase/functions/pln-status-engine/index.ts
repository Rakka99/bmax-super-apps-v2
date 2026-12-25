import { createClient } from "npm:@supabase/supabase-js@2";
import {
  evaluateProviderPeriod,
  filterRetryQueueRowsByPeriod,
  isRetryQueuePeriod,
  parseProviderPeriodLabel,
  RETRY_QUEUE_PERIOD,
} from "./period-guard.ts";
import { classifyProviderBilling } from "./irisan-classification.ts";
import { cooldownStateFromAudits } from "./inquiry-cooldown.ts";
import {
  providerHealthFromJobMetadata,
  TRANSIENT_DEAD_ERROR_TYPES,
} from "./dead-queue-sweep.ts";
import {
  providerErrorPolicy,
  providerRetryDelaySeconds,
} from "./provider-error-policy.ts";
import {
  buildDigiProRc22ExternalPaidAuditMetadata,
  buildDigiProRc22ExternalPaidPatch,
  DIGIPRO_RC22_EXTERNAL_PAID_REASON,
  isDigiProRc22ExternalPaidCandidate,
} from "./digipro-rc22-paid.ts";
import {
  DIGIPRO_CLIENT_REASONS,
  DIGIPRO_RC_REASONS,
  inquiryProviderLabel,
  isDigiProAccountConfigReason,
  isDigiProSystemicPayloadReason,
  resolveInquiryProvider,
  type InquiryProvider,
} from "../_shared/digipro-rc.ts";
import {
  callDigiProInquiry,
  createDigiProRefId,
  normalizeDigiProInquiryResponse,
} from "../_shared/digipro-pln-client.ts";

const PITU_URL = "https://api.pitucode.com/cek-tagihan-pln";
// Tuning throughput lewat env. Tanpa env apa pun nilainya PERSIS seperti sebelumnya
// (batch 4, concurrency 1, gap 3-4 dtk, budget kerja 5 dtk) sehingga perilaku lama utuh.
// Dipakai untuk menaikkan throughput saat provider cepat.
function envInt(name: string, fallback: number, min: number, max: number): number {
  const raw = Number(Deno.env.get(name) ?? NaN);
  return Number.isFinite(raw) && raw >= min && raw <= max ? Math.floor(raw) : fallback;
}
function envFlag(name: string, fallback: boolean): boolean {
  const raw = Deno.env.get(name);
  if (raw === undefined || raw === null || raw.trim() === "") return fallback;
  return ["1", "true", "yes", "on"].includes(raw.trim().toLowerCase());
}
// RBM DAYA BESAR (SAKOTA, SAKOTAG, SAKOTAB) = scope Supervisor-only, bukan biller.
function isSharedSupervisorRbm(rbm: string): boolean {
  return String(rbm || "").trim().toUpperCase().startsWith("SAKOTA");
}
const DEFAULT_LIMIT = envInt("PLN_BATCH_LIMIT", 4, 1, 100);
// === Bmax worker tuning 2026-10-22 (user spec + provider feedback) ===
// Spesifikasi: concurrency global 4, inquiry maksimal 2, batch pelanggan 100,
// batch billing 50, pool 8. Provider PITU memberi HTTP 400 pada batch 100/4
// → dimulai CONSERVATIVE: inquiry 2 / batch 40; naik bertahap setelah 24 jam
// tanpa PROVIDER_HTTP_400. Pool PostgREST: PGRST_DB_POOL=8 (docker env).
const MAX_CONCURRENCY = envInt("PLN_MAX_CONCURRENCY", 1, 1, 16);
// Worker pemroses baris. Dulu hard-coded 2, sehingga hanya 2 inquiry yang
// benar-benar berjalan bersamaan walau slot provider mengizinkan 4; waktu batch
// jadi ~1,7 dtk/baris. Default tetap 2 (perilaku lama) dan dapat dinaikkan env.
const ROW_PROCESSING_CONCURRENCY = envInt("PLN_ROW_PROCESSING_CONCURRENCY", 2, 1, 12);
const BILLING_WRITE_BATCH = 50;
const INITIAL_CONCURRENCY = Math.min(MAX_CONCURRENCY, envInt("PLN_INITIAL_CONCURRENCY", 1, 1, 16));
const MIN_CONCURRENCY = 1;
const MAX_REQUEST_GAP_MS = envInt("PLN_MAX_REQUEST_GAP_MS", 8000, 100, 60000);
const INITIAL_REQUEST_GAP_MS = Math.min(MAX_REQUEST_GAP_MS, envInt("PLN_INITIAL_REQUEST_GAP_MS", 4000, 100, 60000));
const MIN_REQUEST_GAP_MS = Math.min(MAX_REQUEST_GAP_MS, envInt("PLN_MIN_REQUEST_GAP_MS", 3000, 100, 60000));
const CIRCUIT_FAILURE_THRESHOLD = 3;
// Provider outages last minutes, while this scheduler runs every 25s. A 60s
// cooldown prevents every invocation from probing a degraded upstream twice.
const CIRCUIT_COOLDOWN_MS = 60000;
// PituCode single-key quota is 5 requests / 10 s. After a 429, defer the
// cross-lane DB pacer for 11 s and end this invocation promptly instead of
// sleeping until the job deadline (which held the isolate and cascaded into
// CIRCUIT_OPEN empty jobs on the other lane).
const PROVIDER_429_COOLDOWN_MS = 11_000;
// Cooldown persisted only for real transport degradation (5xx/timeout), not 429.
const PERSISTED_DEGRADATION_COOLDOWN_MS = 45_000;
const PITU_ADAPTIVE_STATE_KEY = "pitu_provider_adaptive_state";
const DIGIPRO_ADAPTIVE_STATE_KEY = "digipro_provider_adaptive_state";
const DIGIPRO_ACCOUNT_CONFIG_PAUSE_MS = 15 * 60_000;
const DIGIPRO_SYSTEMIC_PAYLOAD_PAUSE_MS = 5 * 60_000;
const DEFAULT_DIGIPRO_TIMEOUT_MS = 15_000;
const MAX_RETRIES_429 = 0;
const MAX_RETRIES_5XX = 0;
const REQUEST_TIMEOUT_MS = 12000;
function selectedInquiryProvider(): InquiryProvider {
  return resolveInquiryProvider(Deno.env.get("PLN_INQUIRY_PROVIDER"));
}
function providerAdaptiveStateKey(provider: InquiryProvider = selectedInquiryProvider()): string {
  return provider === "DIGIPRO" ? DIGIPRO_ADAPTIVE_STATE_KEY : PITU_ADAPTIVE_STATE_KEY;
}
function providerRequestTimeoutMs(provider: InquiryProvider = selectedInquiryProvider()): number {
  return provider === "DIGIPRO"
    ? envInt("DIGIPRO_TIMEOUT_MS", DEFAULT_DIGIPRO_TIMEOUT_MS, 1_000, 30_000)
    : REQUEST_TIMEOUT_MS;
}
const STALE_JOB_MINUTES = 3;
// Edge-runtime self-hosted membatasi wall clock 60s per isolate (warn 30s, kill 60s);
// isolate dapat dipakai ulang sehingga sisa waktunya lebih pendek dari 60s. Budget
// 28s dengan reserve 23s (deadline efektif 5s) dan timeout provider 12s membuat
// giliran terburuk berakhir ~27s, jauh sebelum supervisor mematikan isolate.
const MAX_JOB_RUNTIME_MS = envInt("PLN_MAX_JOB_RUNTIME_MS", 28_000, 5_000, 55_000);
const JOB_DEADLINE_RESERVE_MS = Math.min(MAX_JOB_RUNTIME_MS - 1_000, envInt("PLN_JOB_DEADLINE_RESERVE_MS", 23_000, 0, 55_000));
const HEARTBEAT_MS = 15_000;
const MAX_RETRIES_TIMEOUT = 0;
const DB_REQUEST_TIMEOUT_MS = 8000;
const IMPORT_REVALIDATION_SHARE = 6;
const MISSING_BILLING_SHARE = 60;
const MISSING_SCAN_WINDOW = 100;
const MISSING_PROVIDER_400_COOLDOWN_MINUTES = 30;
const RECOVERY_400_COOLDOWN_MINUTES = 5;
const RECOVERY_IDPELS = [
  "535110962144","535113689189","535113263099",
  "535110993479","535110993574","535111423423","535110681896"
];
const KNOWN_MISSING_IDPELS = [
  "535110962144","535110982062","535110982963","535113689189",
  "535111027924","535111194737","535112228337","535110800059",
  "535112168072","535113263099","535111286598","535112378243",
  "535110081442","535110404394","535110993479","535110993574","535111781077",
  "535110021406","535111423423","535111423888","535110681896","535112317176","535112358748",
  "535112240909","535112434602"
];
// 2026-12-14: 53511.sigit dan 53511.dedendian dikeluarkan dari lane prioritas
// Sumedang Kota atas permintaan operasional. Lane 53511 sekarang 24 username.
const PRIORITY_53511_BASE = ["53511.tonipsh", "53511.dadanwijaya", "53511.restumuhamad", "53511.gigin", "53511.sholahudin", "53511.yadiskw", "53511.jujunsw", "53511.wildan", "53511.danikuswandi", "53511.risnapebrian", "53511.sandi", "53511.master", "53511.rubihidayat", "53511.syarifhidayat", "53511.elirohyana", "53511.ceppytaufik", "53511.nanoromansyah", "53511.bangbang.w", "53511.irpan.s", "53511.kegi", "53511.adipsh", "53511.adesudtm", "53511.aap", "53511.haryadi"];
// === Lane Tanjung Sari (53517): 43 biller aktif, alfabetis (keputusan user 2026-11-16).
const PRIORITY_53517_LIST = ["53517.ahmad", "53517.ahid", "53517.adang", "53517.amud", "53517.apik", "53517.ajay", "53517.cicim", "53517.denny", "53517.depa", "53517.deri", "53517.deyan", "53517.didin", "53517.diky", "53517.egi", "53517.engkos", "53517.fajar", "53517.febri", "53517.firmansyah", "53517.geri", "53517.hilman", "53517.junaedi", "53517.majid", "53517.mamat", "53517.muharam", "53517.nana", "53517.ogi", "53517.ramdan", "53517.rizcki", "53517.rudi", "53517.ryan", "53517.sopian", "53517.suhendar", "53517.sumarna", "53517.suryana", "53517.tatangrsh", "53517.tedi", "53517.tediagustiana", "53517.tomi", "53517.wawa", "53517.yadi", "53517.yana", "53517.yuyu", "53517.zulhakim"];
const priorityUsernames = PRIORITY_53511_BASE; // fallback referensi lama (tidak dipakai di dalam handler)
const PRIORITY_ONLY = true;
// 2026-12-14: exclusion lama dihapus setelah audit provider.
// 5 IDPEL mengembalikan rescode 13 (pelanggan diblokir) dan 1 IDPEL
// (535111130185 / TAHRUP) justru punya tagihan 202612 yang valid.
// Semua pelanggan aktif kini boleh masuk audit; validasi provider tetap
// fail-closed sehingga tidak ada billing yang ditulis dari respons blocked.
const EXCLUDED_SYNC_IDPELS = new Set<string>([]);
const PRIORITY_MAX_PER_BATCH = DEFAULT_LIMIT;
const FAIR_MAX_PER_USER_PER_BATCH = 4
// Kandidat per-biller dulu diambil berurutan (25 round-trip PostgREST per batch).
// Batas paralel kecil ini memangkas fase seleksi tanpa menambah beban provider;
// query hanya membaca billings dan tetap tunduk pada deadline job.
const CANDIDATE_QUERY_CONCURRENCY = envInt("PLN_CANDIDATE_QUERY_CONCURRENCY", 4, 1, 16);
// Overscan per biller dibatasi (dulu `+ retryBlockedIds.size` bisa 50 baris/user).
const CANDIDATE_FETCH_OVERSCAN = envInt("PLN_CANDIDATE_FETCH_OVERSCAN", 12, 2, 30);
const RETRY_RESERVE_PER_BATCH = 4;
const SAFE_BATCH_MIN = 5;
const SAFE_BATCH_MAX = 100;
const RETRY_BACKPRESSURE_THRESHOLD = 20;
const DISABLE_PAID_NO_AMOUNT_RETRY = false;
const PAID_NO_AMOUNT_MAX_RECOVERY_ATTEMPTS = 2;
// Provider outage can last hours. Keep rows alive across the outage instead of
// burning them to DEAD after ~30 minutes of retries.
const RETRY_MAX_ATTEMPTS = 12;
// Sapuan DEAD berjalan di lane default (tanpa ulp) saja agar dua lane tidak
// melakukan pekerjaan yang sama. Default aktif; set env ke 0 untuk perilaku lama.
const DEAD_PAID_SWEEP_ENABLED = envFlag("PLN_DEAD_PAID_SWEEP_ENABLED", true);
const DEAD_TRANSIENT_REQUEUE_ENABLED = envFlag("PLN_DEAD_TRANSIENT_REQUEUE_ENABLED", true);
const DEAD_PAID_SWEEP_LIMIT = envInt("PLN_DEAD_PAID_SWEEP_LIMIT", 100, 1, 500);
const DEAD_TRANSIENT_REQUEUE_LIMIT = envInt("PLN_DEAD_TRANSIENT_REQUEUE_LIMIT", 6, 1, 50);
const DEAD_TRANSIENT_REQUEUE_MAX = envInt("PLN_DEAD_TRANSIENT_REQUEUE_MAX", 2, 1, 10);
const DEAD_TRANSIENT_REQUEUE_MIN_AGE_MINUTES = envInt("PLN_DEAD_TRANSIENT_REQUEUE_MIN_AGE_MINUTES", 30, 1, 1440);
const DEAD_TRANSIENT_REQUEUE_SPREAD_SECONDS = envInt("PLN_DEAD_TRANSIENT_REQUEUE_SPREAD_SECONDS", 60, 5, 3600);
const MISSING_BILLING_MAX_ATTEMPTS = RETRY_MAX_ATTEMPTS;
const RETRY_STALE_MINUTES = 3;
// Isolated September provider-400 cases: keep them retryable up to the normal
// queue ceiling while never allowing an unvalidated response to change billing.
const ISOLATED_PROVIDER_400_IDPELS = ["535112247142", "535111760218"];
const HISTORICAL_UNPAID_SOURCES = ["API","IMPORT"];
function isPituMaintenanceWindowJakarta() {
  const now = new Date();
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone: "Asia/Jakarta", hour: "2-digit", minute: "2-digit", hour12: false
  }).formatToParts(now);
  const hour = Number(parts.find((p:any) => p.type === "hour")?.value ?? 0);
  const minute = Number(parts.find((p:any) => p.type === "minute")?.value ?? 0);
  const total = hour * 60 + minute;
  return total >= (23 * 60 + 45) || total < 30;
}
function providerMonthCount(cls: any) {
  return parseProviderPeriodLabel(cls?.period_raw)?.months ?? null;
}
function isConsolidated3Month(cls: any) { return providerMonthCount(cls) === 3; }

function categoryForPeriod(period: string): "PREVENTIF" | "KOREKTIF" {
  if (!/^\d{6}$/.test(period)) return "KOREKTIF";
  const cutoffText = period.slice(0,4) + "-" + period.slice(4,6) + "-20T23:59:59+07:00";
  const cutoffMs = Date.parse(cutoffText);
  return Number.isFinite(cutoffMs) && Date.now() > cutoffMs ? "KOREKTIF" : "PREVENTIF";
}

function providerPeriodFromRaw(value: any) {
  return parseProviderPeriodLabel(value)?.period ?? null;
}

const json = (x: unknown, status = 200) => new Response(JSON.stringify(x), { status, headers: { "Content-Type": "application/json" } });
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

function providerField(obj: any, keys: string[]) {
  if (!obj || typeof obj !== "object") return null;
  for (const key of keys) {
    const value = obj?.[key];
    if (value !== undefined && value !== null && String(value).trim() !== "") return value;
  }
  return null;
}

function providerFieldWithPath(obj: any, prefix: string, keys: string[]) {
  if (!obj || typeof obj !== "object") return null;
  for (const key of keys) {
    const value = obj?.[key];
    if (value !== undefined && value !== null && String(value).trim() !== "") {
      return { value, path: `${prefix}.${key}` };
    }
  }
  return null;
}

/**
 * Pemetaan denda provider (audit-only): rekam semua field respons yang menyerupai denda
 * beserta path/raw value-nya, sehingga audit berikutnya bisa membandingkan denda langsung
 * tanpa menaksir nama field. TIDAK PERNAH mengubah nominal billing.
 */
const PENALTY_KEYS = ["jumlah_denda", "denda", "penalty", "tagihan_denda", "penalty_amount", "late_fee", "total_denda", "denda_terlambat", "biaya_denda"];

function collectPenaltyCandidates(obj: any, out: string[] = [], depth = 0): string[] {
  if (!obj || typeof obj !== "object" || out.length >= 12 || depth > 3) return out;
  for (const [key, value] of Object.entries(obj as Record<string, unknown>)) {
    if (!/denda|penalt|late/i.test(key)) {
      if (value && typeof value === "object") collectPenaltyCandidates(value, out, depth + 1);
      continue;
    }
    if (value !== undefined && value !== null && String(value).trim() !== "") {
      out.push(`${key}=${String(value).slice(0, 64)}`);
      if (out.length >= 12) return out;
    }
    if (value && typeof value === "object") collectPenaltyCandidates(value, out, depth + 1);
  }
  return out;
}

function providerNumber(value: any) {
  if (value === undefined || value === null || String(value).trim() === "") return null;
  const n = Number(value);
  return Number.isFinite(n) && n >= 0 ? n : null;
}

function normalizeProviderPeriod(value: any) {
  return parseProviderPeriodLabel(value)?.period ?? null;
}

function dueDateForPeriod(period: string) {
  if (!/^\d{6}$/.test(period)) return null;
  return period.slice(0,4) + "-" + period.slice(4,6) + "-20";
}

function toPreviousPeriod(period: string) {
  if (!/^\d{6}$/.test(period)) return null;
  const y = Number(period.slice(0,4));
  const m = Number(period.slice(4,6));
  const dt = new Date(Date.UTC(y,m-2,1));
  return dt.getUTCFullYear().toString().padStart(4,"0") + String(dt.getUTCMonth()+1).padStart(2,"0");
}

function monthlyPenaltyForDaya(daya: number, amount: number) {
  if (daya === 450 || daya === 900) return 3000;
  if (daya === 1300) return 5000;
  if (daya === 2200) return 10000;
  if (daya >= 3500 && daya <= 5500) return 50000;
  if (daya >= 6600 && daya <= 14000) return Math.max(Math.round((Number(amount) || 0) * 0.03), 75000);
  if (daya > 14000) return Math.max(Math.round((Number(amount) || 0) * 0.03), 100000);
  return 0;
}

/**
 * Denda resmi PLN Mobile untuk tagihan IRISAN (banyak periode digabung): satuan denda
 * per periode tunggakan = bulan berjalan − bulan jatuh tempo itu + 1 (blok 20-*),
 * dijumlahkan atas seluruh periode yang tertunggak dg jatuh tempo yang SUDAH lewat,
 * dibatasi maksimum 3× denda per bulan (aturan tunggakan s.d. 2.200 VA).
 * Bukti lapangan 2026-10-30: EMAN SULAEMAN 900 VA SEP26+OKT26 di PLN Mobile =
 * 6.000 (SEP ×2) + 3.000 (OKT ×1) = 9.000, sedangkan agregat provider berhenti di 6.000.
 * Daya ≥ 3.500 tetap memakai aturan lain (tidak diubah di sini).
 */
function officialIrisanPenalty(period: string, providerMonths: number | null, daya: number, amount: number): number | null {
  if (providerMonths !== 2 && providerMonths !== 3) return null;
  if (!(daya === 450 || daya === 900 || daya === 1300 || daya === 2200)) return null;
  const today = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Jakarta" }).format(new Date());
  const curIdx = Number(today.slice(0, 4)) * 12 + Number(today.slice(5, 7)) - 1;
  const pY = Math.floor(Number(period) / 100);
  const pM = Number(period) % 100;
  const oldestIdx = pY * 12 + (pM - 1) - (providerMonths - 1);
  let units = 0;
  for (let k = 0; k < providerMonths; k++) {
    const pIdx = oldestIdx + k;
    const pY2 = Math.floor(pIdx / 12);
    const pM2 = (pIdx % 12) + 1;
    // Satuan denda hanya berjalan SETELAH jatuh tempo periode tsb (tanggal 20 bulan tagihan).
    // Saat ganti bulan (mis. NOV26 belum lewat 20-11) bulan berjalan belum memicu satuan apa pun.
    const dueDate = `${String(pY2).padStart(4, "0")}-${String(pM2).padStart(2, "0")}-20`;
    // Strict: denda baru mulai hari SETELAH tanggal jatuh tempo (20-*). Hari-H sendiri belum pokok.
    if (dueDate >= today) continue;
    units += Math.max(0, curIdx - pIdx + 1);
  }
  const cappedUnits = Math.min(units, 3);
  return cappedUnits * monthlyPenaltyForDaya(daya, amount);
}

async function getPriorVerifiedUnpaidPeriods(db: any, customerId: string, period: string) {
  const q = await db.from("billings")
    .select("period,status,source")
    .eq("customer_id", customerId)
    .lt("period", period)
    .eq("status", "UNPAID")
    .in("source", ["API", "IMPORT"])
    .order("period", { ascending: true });
  if (q.error) throw new Error("prior_unpaid_periods_lookup_failed:" + q.error.message);
  const byPeriod = new Set((q.data || []).map((x: any) => String(x.period)));
  const contiguous: string[] = [];
  let cursor = toPreviousPeriod(period);
  while (cursor && byPeriod.has(cursor)) {
    contiguous.push(cursor);
    cursor = toPreviousPeriod(cursor);
  }
  return contiguous.reverse();
}

/** Customer IDs kandidat yang periode tepat sebelumnya masih UNPAID. */
async function getPriorUnpaidCustomerIds(
  db: any,
  period: string,
  customerIds: string[],
): Promise<Set<string>> {
  const previousPeriod = toPreviousPeriod(period);
  const ids = [...new Set(customerIds.map((id) => String(id || "").trim()).filter(Boolean))];
  if (!previousPeriod || ids.length === 0) return new Set();

  const unpaid = new Set<string>();
  // Jangan bergantung pada batas default PostgREST (biasanya 1000 baris).
  for (let i = 0; i < ids.length; i += 100) {
    const chunk = ids.slice(i, i + 100);
    const q = await db.from("billings")
      .select("customer_id")
      .eq("period", previousPeriod)
      .eq("status", "UNPAID")
      .in("customer_id", chunk)
      .limit(1000);
    if (q.error) throw new Error("prior_unpaid_lookup_failed:" + q.error.message);
    for (const row of (q.data || [])) {
      unpaid.add(String(row.customer_id));
    }
  }
  return unpaid;
}


function classifyStrict(resp: any, period: string) {
  const base = classify(resp);
  const d = resp?.data ?? {};
  const topStatus = String(d?.status ?? "").trim().toUpperCase();
  const detail = d?.detail && typeof d.detail === "object" ? d.detail : {};
  const payload = d?.data && typeof d.data === "object"
    ? d.data
    : (detail?.data && typeof detail.data === "object" ? detail.data : d);
  const amount = base?.amount ?? providerNumber(providerField(payload, ["jumlah_tagihan_excl_fee","bill_amount","amount","rptag","rptag_pln"]))
    ?? providerNumber(providerField(detail, ["jumlah_tagihan_excl_fee","bill_amount","amount","rptag","rptag_pln"]));
  const admin = providerNumber(providerField(payload, ["admin","admin_bank","admin_fee","admin_pln","biaya_admin","fee_admin"]))
    ?? providerNumber(providerField(detail, ["admin","admin_bank","admin_fee","admin_pln","biaya_admin","fee_admin"]));
  const providerTotal = providerNumber(providerField(payload, ["total","total_amount","total_tagihan","grand_total","grand_total_amount"]))
    ?? providerNumber(providerField(detail, ["total","total_amount","total_tagihan","grand_total","grand_total_amount"]));
  const providerReference = providerField(payload, ["reference","ref","refnum","inquiry_id","inquiry_token","transaction_ref"])
    ?? providerField(detail, ["reference","ref","refnum","inquiry_id","inquiry_token","transaction_ref"]);
  const providerCustomerName = providerField(payload, ["nama","customer_name","name","nama_pelanggan"])
    ?? providerField(detail, ["nama","customer_name","name","nama_pelanggan"]);
  const periodRaw = base?.period_raw ?? providerField(payload, ["periode_tagihan","period","periode","bulan_tagihan","bill_period","bl_th"])
    ?? providerField(detail, ["periode_tagihan","period","periode","bulan_tagihan","bill_period","bl_th"]);
  const standMeterKeys = ["stand_meter","standmeter","standMeter","meter_stand"];
  const payloadPath = payload === d?.data ? "data" : (payload === detail?.data ? "detail.data" : "root");
  const standMeterMatch = providerFieldWithPath(payload, payloadPath, standMeterKeys)
    ?? providerFieldWithPath(detail, "detail", standMeterKeys)
    ?? (payload === d ? null : providerFieldWithPath(d, "root", standMeterKeys));
  const standMeter = standMeterMatch?.value ?? null;
  const standMeterSourcePath = standMeterMatch?.path ?? null;
  const standMeterCandidateKeys = [...new Set([
    ...Object.keys(d || {}),
    ...Object.keys(d?.data && typeof d.data === "object" ? d.data : {}),
    ...Object.keys(detail || {}),
    ...Object.keys(detail?.data && typeof detail.data === "object" ? detail.data : {})
  ].filter((key) => /stand|meter/i.test(key)))];
  // Denda provider (audit-only): cari field denda + rekam path & kandidat raw-nya.
  const penaltyMatch = providerFieldWithPath(payload, payloadPath, PENALTY_KEYS)
    ?? providerFieldWithPath(detail, "detail", PENALTY_KEYS)
    ?? (payload === d ? null : providerFieldWithPath(d, "root", PENALTY_KEYS));
  const penalty = base?.penalty ?? providerNumber(penaltyMatch?.value) ?? 0;
  const penaltySourcePath = penaltyMatch?.path ?? null;
  const penaltyCandidates = collectPenaltyCandidates(d);
  const periodGate = evaluateProviderPeriod(periodRaw, period);
  const normalizedPeriod = periodGate.period;
  const detailCode = String(detail?.code ?? detail?.rescode ?? d?.code ?? "").trim().toUpperCase();
  const responseMessage = String(d?.message ?? detail?.message ?? detail?.detail ?? "").toLowerCase();
  let effectiveStatus = base?.status ?? null;
  if (!effectiveStatus && topStatus === "SUCCESS" && detailCode === "50") effectiveStatus = "PAID";
  if (!effectiveStatus && topStatus === "SUCCESS" && amount !== null) effectiveStatus = "UNPAID";
  if (effectiveStatus === "UNPAID") {
    if (amount === null) return { ...base, status:null, reason:"PROVIDER_AMOUNT_UNAVAILABLE", audit_status:"REJECTED", amount, admin, provider_total:providerTotal, provider_reference:providerReference, provider_customer_name:providerCustomerName, period_raw:periodRaw, stand_meter:standMeter, normalized_period:normalizedPeriod };
    // 2/3 bulan yang berakhir di periode target diloloskan dan diklasifikasikan
    // IRISAN_MURNI. Consolidated 4+ bulan, periode lama, unparsed, atau mismatched
    // tetap ditolak sebelum ada penulisan billing.
    if (periodGate.reason) return { ...base, status:null, reason:periodGate.reason, audit_status:"REJECTED", amount, admin, provider_total:providerTotal, provider_reference:providerReference, provider_customer_name:providerCustomerName, period_raw:periodRaw, stand_meter:standMeter, stand_meter_source_path:standMeterSourcePath, stand_meter_candidate_keys:standMeterCandidateKeys, penalty, penalty_source_path:penaltySourcePath, penalty_candidates:penaltyCandidates, normalized_period:normalizedPeriod, provider_months:periodGate.months };
  }
  if (effectiveStatus === "PAID" && responseMessage.includes("sudah dibayar") && amount === null) {
    // Keep PAID even when the provider omits financial fields; caller will not fabricate a row.
  }
  const auditStatus = effectiveStatus === "UNPAID" ? "VALID" : effectiveStatus === "PAID" ? (amount !== null ? "PAID" : "PAID_NO_AMOUNT") : "ERROR";
  return { ...base, status: effectiveStatus, amount, admin, provider_total:providerTotal, penalty, penalty_source_path:penaltySourcePath, penalty_candidates:penaltyCandidates, provider_reference:providerReference, provider_customer_name:providerCustomerName, period_raw:periodRaw, stand_meter:standMeter, stand_meter_source_path:standMeterSourcePath, stand_meter_candidate_keys:standMeterCandidateKeys, normalized_period:normalizedPeriod, audit_status:auditStatus };
}


function authorized(req: Request, pituKey: string) {
  const key = req.headers.get("apikey") || req.headers.get("x-engine-key") || "";
  return Boolean(key && pituKey && key === pituKey);
}

let adaptiveConcurrency = INITIAL_CONCURRENCY;
let adaptiveRequestGapMs = INITIAL_REQUEST_GAP_MS;
let nextProviderRequestAt = 0;
let providerInFlight = 0;
let providerMaxInFlight = 0;
let consecutiveProviderFailures = 0;
let successesSinceIncrease = 0;
let providerCircuitOpenUntil = 0;
let currentJobDeadlineAt = 0;
let providerThrottleEvents = 0;
let pacerDb: any = null;
let lastPacerErrorLogAt = 0;
let globalPacerFallbacks = 0;
type ProviderPauseEvent = {
  kind: "ACCOUNT_CONFIG" | "SYSTEMIC_PAYLOAD";
  provider: string;
  reason: string;
  rc: string | null;
  http_status: number | null;
  ref_id: string | null;
  pause_until: string;
};
let providerPauseEvent: ProviderPauseEvent | null = null;
const providerOutcomeCounts = { success: 0, timeout: 0, http429: 0, http5xx: 0, otherError: 0 };

function recordProviderOutcome(resp: any) {
  // Baris yang sengaja di-skip (deadline/circuit/budget) bukan kegagalan provider.
  // Jangan biarkan skip menambah 5xx dan memperpanjang cooldown tanpa akhir.
  if (resp?.skipped === true) return;

  const http = Number(resp?.http_status ?? resp?.data?.http_status ?? 0);
  const payloadHttp = Number(resp?.data?.http_status ?? 0);
  const timedOut = Boolean(resp?.timeout) || http === 408;
  const is429 = http === 429 || payloadHttp === 429;
  const is5xx = [500,502,503,504].includes(http) || [500,502,503,504].includes(payloadHttp);

  if (timedOut) {
    // Satu timeout tidak langsung mengunci gap ke maksimum. Penyesuaian
    // throughput dilakukan sekali di akhir batch berdasarkan rasio sukses.
    providerOutcomeCounts.timeout++;
    consecutiveProviderFailures++;
    providerThrottleEvents++;
  } else if (is429) {
    // Provider explicitly returns "Spam Detected; wait 10 seconds".
    // Open a local cooldown for this invocation and raise adaptive pace.
    providerOutcomeCounts.http429++;
    consecutiveProviderFailures = 0;
    successesSinceIncrease = 0;
    adaptiveConcurrency = MIN_CONCURRENCY;
    adaptiveRequestGapMs = Math.min(MAX_REQUEST_GAP_MS, Math.max(adaptiveRequestGapMs + 500, 3000));
    providerCircuitOpenUntil = Math.max(providerCircuitOpenUntil, Date.now() + PROVIDER_429_COOLDOWN_MS);
    providerThrottleEvents++;
  } else if (is5xx) {
    // 5xx/timeout adalah gangguan upstream yang sering bersifat sementara.
    // Cukup catat; jangan turunkan throughput untuk satu kegagalan.
    providerOutcomeCounts.http5xx++;
    consecutiveProviderFailures++;
    providerThrottleEvents++;
  } else if (resp?.ok && http >= 200 && http < 300) {
    providerOutcomeCounts.success++;
    consecutiveProviderFailures = 0;
    successesSinceIncrease++;
  } else if (!resp?.ok) {
    // Respons bisnis provider (HTTP 2xx dengan status ERROR/rescode, mis.
    // BILL_NOT_AVAILABLE atau BILLING_ID_BLOCKED) BUKAN gangguan transport.
    // Jangan membuka circuit breaker karena deretan error bisnis seperti ini;
    // jika dibuka, acquireRequestSlot menunggu cooldown dan job bisa stale.
    const businessError = http >= 200 && http < 300;
    if (businessError) {
      consecutiveProviderFailures = 0;
    } else {
      providerOutcomeCounts.otherError++;
      consecutiveProviderFailures++;
    }
  } else {
    consecutiveProviderFailures = 0;
  }

  if (consecutiveProviderFailures >= CIRCUIT_FAILURE_THRESHOLD) {
    providerCircuitOpenUntil = Math.max(providerCircuitOpenUntil, Date.now() + CIRCUIT_COOLDOWN_MS);
    providerThrottleEvents++;
    consecutiveProviderFailures = 0;
  }
}

async function claimGlobalPacerSlot(
  gapMs: number,
  provider: InquiryProvider = selectedInquiryProvider(),
): Promise<number> {
  if (!pacerDb) return -1;
  try {
    const rpcName = provider === "DIGIPRO" ? "claim_digipro_provider_slot" : "claim_pitu_provider_slot";
    const { data, error } = await pacerDb.rpc(rpcName, { p_gap_ms: gapMs });
    if (error) throw new Error(error.message || String(error));
    const raw = Array.isArray(data) ? data[0] : data;
    const scalar = raw && typeof raw === "object" ? Object.values(raw)[0] : raw;
    const delay = Number(scalar);
    if (!Number.isFinite(delay)) throw new Error("invalid_pacer_response:" + JSON.stringify(data));
    return Math.max(0, Math.min(120_000, Math.ceil(delay)));
  } catch (error) {
    globalPacerFallbacks++;
    const now = Date.now();
    if (now >= lastPacerErrorLogAt) {
      lastPacerErrorLogAt = now + 60_000;
      if (provider === "DIGIPRO") {
        console.error("digipro_global_pacer_failed", JSON.stringify({ error: String(error), fallback_gap_ms: gapMs }));
      } else {
        console.error("pitu_global_pacer_failed", JSON.stringify({ error: String(error), fallback_gap_ms: gapMs }));
      }
    }
    return -1;
  }
}

async function deferGlobalPacer(
  delayMs: number,
  provider: InquiryProvider = selectedInquiryProvider(),
) {
  if (!pacerDb || !(delayMs > 0)) return;
  try {
    const rpcName = provider === "DIGIPRO" ? "defer_digipro_provider_slot" : "defer_pitu_provider_slot";
    const { error } = await pacerDb.rpc(rpcName, { p_delay_ms: Math.floor(delayMs) });
    if (error) throw new Error(error.message || String(error));
  } catch (error) {
    if (provider === "DIGIPRO") {
      console.error("digipro_global_pacer_defer_failed", JSON.stringify({ error: String(error), delay_ms: delayMs }));
    } else {
      console.error("pitu_global_pacer_defer_failed", JSON.stringify({ error: String(error), delay_ms: delayMs }));
    }
  }
}

async function acquireRequestSlot(provider: InquiryProvider = selectedInquiryProvider()) {
  while (true) {
    // Job tidak boleh menunggu slot/circuit melewati deadline-nya sendiri.
    // Tanpa guard ini, cooldown circuit atau slot yang tertahan dapat membuat
    // invocation menggantung sampai scheduler menandainya stale (75 detik).
    if (currentJobDeadlineAt > 0 && Date.now() >= currentJobDeadlineAt) {
      throw new Error("JOB_DEADLINE_EXCEEDED");
    }
    if (providerCircuitOpenUntil > Date.now()) {
      throw new Error("PROVIDER_CIRCUIT_OPEN");
    }
    if (providerInFlight >= adaptiveConcurrency) {
      await sleep(20);
      continue;
    }
    // Pacing global lintas lane/job lewat baris DB milik provider aktif
    // (`pitu_provider_pacer` / `digipro_provider_pacer`). Bila RPC gagal, fallback ke gap lokal.
    const rpcDelayMs = await claimGlobalPacerSlot(adaptiveRequestGapMs, provider);
    if (rpcDelayMs < 0) {
      const paceWait = Math.max(0, nextProviderRequestAt - Date.now());
      if (paceWait > 0) {
        const remaining = currentJobDeadlineAt > 0 ? currentJobDeadlineAt - Date.now() : paceWait;
        if (remaining <= 0) throw new Error("JOB_DEADLINE_EXCEEDED");
        await sleep(Math.min(paceWait, remaining));
        continue;
      }
    } else if (rpcDelayMs > 0) {
      const remaining = currentJobDeadlineAt > 0 ? currentJobDeadlineAt - Date.now() : rpcDelayMs;
      if (remaining <= 0) throw new Error("JOB_DEADLINE_EXCEEDED");
      await sleep(Math.min(rpcDelayMs, remaining));
    }
    // Re-validasi setelah await RPC pacer dan/atau tidur pacing.
    if (currentJobDeadlineAt > 0 && Date.now() >= currentJobDeadlineAt) {
      throw new Error("JOB_DEADLINE_EXCEEDED");
    }
    if (providerCircuitOpenUntil > Date.now()) {
      throw new Error("PROVIDER_CIRCUIT_OPEN");
    }
    while (providerInFlight >= adaptiveConcurrency) {
      if (currentJobDeadlineAt > 0 && Date.now() >= currentJobDeadlineAt) {
        throw new Error("JOB_DEADLINE_EXCEEDED");
      }
      if (providerCircuitOpenUntil > Date.now()) {
        throw new Error("PROVIDER_CIRCUIT_OPEN");
      }
      await sleep(20);
    }
    const startedAt = Date.now();
    nextProviderRequestAt = startedAt + adaptiveRequestGapMs;
    providerInFlight++;
    providerMaxInFlight = Math.max(providerMaxInFlight, providerInFlight);
    return;
  }
}

function releaseRequestSlot() {
  providerInFlight = Math.max(0, providerInFlight - 1);
}

// === Provider inquiry: PituCode (default/rollback/stand meter) atau DigiPro SB ==========
const envReader = (key: string) => Deno.env.get(key);

// === Label provider efektif (metadata/respons saja; klasifikasi & jalur tulis tidak berubah) ===
// Dihitung per invocation dan hanya untuk panggilan yang benar-benar dilakukan ke
// provider; hasil `skipped` (circuit/budget) tidak dihitung karena tidak menyentuh provider.
const providerUsage: Record<string, number> = {};
function resetProviderUsage() {
  for (const key of Object.keys(providerUsage)) delete providerUsage[key];
}
function providerModeLabel() {
  return selectedInquiryProvider() === "DIGIPRO" ? "digipro_only" : "pitu_only";
}
function normalizeProviderLabel(value: unknown): string | null {
  const raw = String(value ?? "").trim().toUpperCase();
  if (raw === "DIGIPRO" || raw === "DIGI PRO") return "DigiPro";
  if (raw === "PITUCODE" || raw === "PITU") return "PituCode";
  return null;
}
function tagProvider(resp: any) {
  if (resp && typeof resp === "object") {
    const label = normalizeProviderLabel((resp as any).provider) ?? configuredProviderLabel();
    (resp as any).provider = label;
    if (!(resp as any).skipped) providerUsage[label] = (providerUsage[label] ?? 0) + 1;
  }
  return resp;
}
/** Provider yang dikonfigurasi untuk inquiry otomatis/manual (default PituCode). */
function configuredProviderLabel() { return inquiryProviderLabel(selectedInquiryProvider()); }
/** Provider yang benar-benar melayani inquiry pada invocation ini. */
function effectiveProviderLabel() {
  const used = Object.keys(providerUsage).filter((key) => (providerUsage[key] ?? 0) > 0);
  if (used.length === 1) return used[0];
  if (used.length > 1) return used.join("+");
  return configuredProviderLabel();
}
function providerBreakdown() {
  const configured = configuredProviderLabel();
  const result: Record<string, number> = { [configured]: providerUsage[configured] ?? 0 };
  for (const [key, value] of Object.entries(providerUsage)) {
    if (value > 0 && !(key in result)) result[key] = value;
  }
  return result;
}

async function inquiry(idpel: string, key: string, period = "") {
  const provider = selectedInquiryProvider();
  const resp = provider === "DIGIPRO"
    ? await inquiryViaDigiPro(idpel, period)
    : await inquiryViaPituCode(idpel, key, period);
  return tagProvider(resp);
}

async function processStandMeterQueue(db: any, pituKey: string, limit: number) {
  const result = { processed: 0, done: 0, pending: 0, dead: 0, errors: 0 };
  if (!pituKey) { result.errors++; return result; }
  const nowIso = new Date().toISOString();
  const currentPeriod = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Jakarta",
    year: "numeric",
    month: "2-digit",
  }).format(new Date()).replace("-", "");
  const staleCutoff = new Date(Date.now() - 15 * 60_000).toISOString();
  await db.from("pitu_stand_meter_queue")
    .update({ status: "PENDING", locked_at: null, updated_at: nowIso })
    .eq("status", "PROCESSING")
    .lt("locked_at", staleCutoff);

  const due = await db.from("pitu_stand_meter_queue")
    .select("id,idpel,period,customer_id,attempt_count")
    .eq("status", "PENDING")
    .gte("period", currentPeriod)
    .lte("next_retry_at", nowIso)
    .order("next_retry_at", { ascending: true })
    .limit(Math.min(Math.max(limit, 1), 20));
  if (due.error) { result.errors++; return result; }

  const gapMs = Math.max(500, Math.min(10_000, Number(envReader("PLN_STANDMETER_GAP_MS") ?? 2500)));
  for (const item of due.data || []) {
    const claim = await db.from("pitu_stand_meter_queue")
      .update({
        status: "PROCESSING",
        attempt_count: Number(item.attempt_count || 0) + 1,
        last_attempt_at: nowIso,
        locked_at: nowIso,
        updated_at: nowIso,
      })
      .eq("id", item.id).eq("status", "PENDING").select("id").maybeSingle();
    if (claim.error || !claim.data) continue;
    result.processed++;
    if (gapMs > 0) await new Promise((resolve) => setTimeout(resolve, gapMs));

    try {
      const resp = await inquiry(String(item.idpel), pituKey, String(item.period));
      const cls = classifyStrict(resp, String(item.period));
      const meter = cls?.stand_meter !== null && cls?.stand_meter !== undefined && String(cls.stand_meter).trim() !== ""
        ? String(cls.stand_meter).trim()
        : null;
      const periodOk = !cls?.normalized_period || String(cls.normalized_period) === String(item.period);
      if (meter && periodOk) {
        const upd = await db.from("billings")
          .update({ stand_meter: meter, updated_at: new Date().toISOString() })
          .eq("customer_id", item.customer_id)
          .eq("period", item.period)
          .or("stand_meter.is.null,stand_meter.eq.");
        if (upd.error) throw new Error(upd.error.message);
        await db.from("pitu_stand_meter_queue")
          .update({ status: "DONE", last_error: null, locked_at: null, updated_at: new Date().toISOString() })
          .eq("id", item.id);
        result.done++;
      } else {
        const attempts = Number(item.attempt_count || 0) + 1;
        const at = new Date().toISOString();
        if (attempts >= 5) {
          await db.from("pitu_stand_meter_queue")
            .update({ status: "DEAD", last_error: "STAND_METER_UNAVAILABLE", locked_at: null, updated_at: at })
            .eq("id", item.id);
          result.dead++;
        } else {
          await db.from("pitu_stand_meter_queue")
            .update({
              status: "PENDING",
              next_retry_at: new Date(Date.now() + 6 * 60 * 60_000).toISOString(),
              last_error: "STAND_METER_UNAVAILABLE",
              locked_at: null,
              updated_at: at,
            })
            .eq("id", item.id);
          result.pending++;
        }
      }
    } catch (error) {
      const attempts = Number(item.attempt_count || 0) + 1;
      const at = new Date().toISOString();
      if (attempts >= 5) {
        await db.from("pitu_stand_meter_queue")
          .update({ status: "DEAD", last_error: String(error).slice(0, 200), locked_at: null, updated_at: at })
          .eq("id", item.id);
        result.dead++;
      } else {
        await db.from("pitu_stand_meter_queue")
          .update({
            status: "PENDING",
            next_retry_at: new Date(Date.now() + 30 * 60_000).toISOString(),
            last_error: String(error).slice(0, 200),
            locked_at: null,
            updated_at: at,
          })
          .eq("id", item.id);
        result.errors++;
      }
    }
  }
  return result;
}


async function inquiryViaPituCode(idpel: string, key: string, period = "") {
  let last: any = null;

  async function getRequest(noCache = false) {
    if (Date.now() >= currentJobDeadlineAt) {
      return {
        http_status: 503,
        ok: false,
        skipped: true,
        skip_reason: "JOB_BUDGET_EXHAUSTED",
        data: { status: "ERROR", message: "job budget exhausted (http_503)" },
        elapsed_ms: 0,
        attempts: (last?.attempts ?? 0) + 1,
        timeout: false
      };
    }
    if (Date.now() < providerCircuitOpenUntil) {
      return {
        http_status: 503,
        ok: false,
        skipped: true,
        skip_reason: "PROVIDER_CIRCUIT_OPEN",
        data: { status: "ERROR", message: "PituCode circuit open (http_503)" },
        elapsed_ms: 0,
        attempts: (last?.attempts ?? 0) + 1,
        timeout: false
      };
    }
    try {
      await acquireRequestSlot("PITUCODE");
    } catch (error) {
      const msg = String(error ?? "");
      if (!msg.includes("JOB_DEADLINE_EXCEEDED") && !msg.includes("PROVIDER_CIRCUIT_OPEN")) throw error;
      // Deadline habis atau circuit terbuka saat menunggu slot/pacing: perlakukan
      // sebagai skipped, bukan error yang menggagalkan seluruh job di catch utama.
      const circuitOpen = msg.includes("PROVIDER_CIRCUIT_OPEN");
      return {
        http_status: 0,
        ok: false,
        skipped: true,
        skip_reason: circuitOpen ? "PROVIDER_CIRCUIT_OPEN" : "JOB_DEADLINE_EXCEEDED",
        data: { status: "ERROR", message: circuitOpen ? "PROVIDER_CIRCUIT_OPEN" : "JOB_DEADLINE_EXCEEDED", http_status: 0 },
        elapsed_ms: 0,
        attempts: (last?.attempts ?? 0) + 1,
        timeout: false
      };
    }
    const u = new URL(PITU_URL);
    u.searchParams.set("customer_number", idpel);

    const headers: Record<string,string> = {
      "x-api-key": key,
      "Accept": "application/json"
    };
    if (noCache) {
      headers["Cache-Control"] = "no-cache";
      headers["Pragma"] = "no-cache";
      // Cache-buster: PituCode can serve a stale PAID/detail-50 response.
      u.searchParams.set("t", String(Date.now()));
    }

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort("request_timeout"), REQUEST_TIMEOUT_MS);
    const started = Date.now();

    try {
      const r = await fetch(u, {
        method: "GET",
        headers,
        signal: controller.signal
      });
      const raw = await r.text();
      let data: any = {};
      try { data = JSON.parse(raw); } catch { data = { _raw: raw }; }

      const bodyStatus = String(data?.status ?? "").trim().toUpperCase();
      const bodyHttpStatus = Number(data?.http_status ?? 0) || 0;
      const bodyMessage = String(data?.message ?? "");
      const bodyTimeout = bodyStatus === "ERROR" && /timeout|kesalahan jaringan/i.test(bodyMessage);
      const body5xx = bodyStatus === "ERROR" && (bodyHttpStatus >= 500 || bodyTimeout);
      const body429 = bodyStatus === "ERROR" && bodyHttpStatus === 429;
      const effectiveHttpStatus = body5xx
        ? (bodyHttpStatus >= 500 ? bodyHttpStatus : 500)
        : (body429 ? 429 : r.status);
      const result = {
        http_status: effectiveHttpStatus,
        ok: body5xx ? false : r.ok,
        data,
        elapsed_ms: Date.now() - started,
        attempts: (last?.attempts ?? 0) + 1,
        timeout: bodyTimeout,
        provider_body_http_status: bodyHttpStatus || null,
        provider_body_status: bodyStatus || null
      };
      last = result;
      recordProviderOutcome(result);
      // 429 = kuota kunci tunggal habis. Tunda pacer global agar lane lain
      // (dan invocation berikutnya) tidak ikut menabrak kuota yang sama.
      if (result.http_status === 429) await deferGlobalPacer(PROVIDER_429_COOLDOWN_MS, "PITUCODE");
      return result;
    } catch (err) {
      const errorText = String(err ?? "").toLowerCase();
      const isAbortError = (err instanceof DOMException && err.name === "AbortError");
      const isTimeout = isAbortError || errorText.includes("abort") || errorText.includes("timeout") ||
        errorText.includes("signal aborted") || errorText.includes("request_timeout");
      const result = {
        http_status: isTimeout ? 408 : 0,
        ok: false,
        data: {
          status: "ERROR",
          message: isTimeout ? "Inquiry request timeout" : String(err).slice(0, 1000)
        },
        elapsed_ms: Date.now() - started,
        attempts: (last?.attempts ?? 0) + 1,
        timeout: isTimeout
      };
      last = result;
      recordProviderOutcome(result);
      return result;
    } finally {
      clearTimeout(timer);
      releaseRequestSlot();
    }
  }

  let resp = await getRequest(false);
  if (resp.timeout) {
    for (let retry = 1; retry <= MAX_RETRIES_TIMEOUT; retry++) {
      await sleep(350 * retry);
      const retryResp = await getRequest(true);
      resp = retryResp;
      if (!retryResp.timeout) break;
    }
  }

  const providerTopStatus = String(resp?.data?.status ?? "").trim().toUpperCase();
  const providerHttpStatus = Number(providerTopStatus === "ERROR" ? (resp?.data?.http_status ?? resp?.http_status ?? 0) : (resp?.http_status ?? resp?.data?.http_status ?? 0));
  const topStatus = String(resp?.data?.status ?? "").trim().toUpperCase();
  const isProvider400 = topStatus === "ERROR" && providerHttpStatus === 400;

  // Seven known candidates get safe GET-only recovery retries. No alternate
  // HTTP method is used because POST is not part of the verified PituCode contract.
  if (isProvider400 && RECOVERY_IDPELS.includes(idpel)) {
    for (let retry = 1; retry <= 2; retry++) {
      await sleep(1200 * retry);
      const retryResp = await getRequest(true);
      resp = retryResp;
      const retryStatus = Number(retryResp?.data?.http_status ?? 0);
      const retryTopStatus = String(retryResp?.data?.status ?? "").trim().toUpperCase();
      if (retryResp.ok && retryTopStatus === "SUCCESS") return retryResp;
      if (retryStatus !== 400) break;
    }
  }

  const providerStatus = Number(resp?.data?.http_status ?? 0);
  const is429 = resp.http_status === 429;
  const is5xx = [500, 502, 503, 504].includes(resp.http_status) ||
    [500, 502, 503, 504].includes(providerStatus);

  if (is429 || is5xx) {
    const retryLimit = is429 ? MAX_RETRIES_429 : MAX_RETRIES_5XX;
    for (let retry = 1; retry <= retryLimit; retry++) {
      if (is429) {
        await sleep(Math.min(30000, 10000 * retry));
      } else {
        await sleep(600 * Math.pow(2, retry - 1) + Math.floor(Math.random() * 300));
      }
      const again = await getRequest(false);
      resp = again;
      const pStatus = Number(again?.data?.http_status ?? 0);
      if (
        again.http_status !== 429 &&
        ![500,502,503,504].includes(again.http_status) &&
        ![500,502,503,504].includes(pStatus)
      ) break;
    }
  }  // A cached PAID/detail-50 response may be stale (provider can still have an
  // unpaid bill). Before accepting PAID without a nominal, confirm once with
  // cache bypass; if the fresh answer has a bill, use that answer instead.
  const initialCls = classifyStrict(resp, period);
  if (initialCls.status === "PAID" && !(Number(initialCls.amount) > 0)) {
    const confirm = await getRequest(true);
    const confirmCls = classifyStrict(confirm, period);
    if (confirmCls.status === "UNPAID" || (confirmCls.status === "PAID" && Number(confirmCls.amount) > 0)) {
      resp = confirm;
    }
  }

  return resp;

}

function pauseDigiProProviderIfNeeded(reason: string | null, resp: any) {
  if (!reason) return;
  const accountConfig = isDigiProAccountConfigReason(reason);
  const pauseHttpStatus = Number(resp?.provider_http_status ?? resp?.http_status ?? 0);
  // HTTP 400 dari DigiPro berarti request yang dibentuk engine ditolak (payload/
  // sign/code salah) -> sistemik, sama seperti RC 13/23/31/310-312. Bedakan dari
  // `DIGIPRO_PAYLOAD_INVALID` karena respons rc 00 yang bentuknya aneh per baris.
  const systemicPayload = isDigiProSystemicPayloadReason(reason)
    || (reason === DIGIPRO_CLIENT_REASONS.PAYLOAD_INVALID && pauseHttpStatus === 400);
  if (!accountConfig && !systemicPayload) return;
  if (providerPauseEvent?.reason === reason && Date.now() < providerCircuitOpenUntil) return;
  const pauseMs = accountConfig ? DIGIPRO_ACCOUNT_CONFIG_PAUSE_MS : DIGIPRO_SYSTEMIC_PAYLOAD_PAUSE_MS;
  const pauseUntilMs = Math.max(providerCircuitOpenUntil, Date.now() + pauseMs);
  providerCircuitOpenUntil = pauseUntilMs;
  const kind = accountConfig ? "ACCOUNT_CONFIG" : "SYSTEMIC_PAYLOAD";
  providerPauseEvent = {
    kind,
    provider: "DigiPro",
    reason,
    rc: resp?.rc ?? null,
    http_status: Number.isFinite(pauseHttpStatus) && pauseHttpStatus > 0 ? pauseHttpStatus : null,
    ref_id: resp?.ref_id ?? null,
    pause_until: new Date(pauseUntilMs).toISOString(),
  };
  console.error("digipro_provider_pause_alert", JSON.stringify({
    event: kind === "ACCOUNT_CONFIG" ? "DIGIPRO_ACCOUNT_CONFIG_PAUSE" : "DIGIPRO_SYSTEMIC_PAYLOAD_PAUSE",
    ...providerPauseEvent,
  }));
}

async function inquiryViaDigiPro(idpel: string, _period = "") {
  const refId = createDigiProRefId();
  const timeoutMs = providerRequestTimeoutMs("DIGIPRO");
  const skipResult = (httpStatus: number, skipReason: string, message: string) => ({
    http_status: httpStatus,
    ok: false,
    skipped: true,
    skip_reason: skipReason,
    data: { status: "ERROR", message, http_status: httpStatus },
    elapsed_ms: 0,
    attempts: 1,
    timeout: false,
    provider: "DigiPro",
    ref_id: refId,
  });

  if (Date.now() >= currentJobDeadlineAt) {
    return skipResult(503, "JOB_BUDGET_EXHAUSTED", "job budget exhausted (http_503)");
  }
  if (Date.now() < providerCircuitOpenUntil) {
    return skipResult(503, "PROVIDER_CIRCUIT_OPEN", "DigiPro circuit open (http_503)");
  }

  const username = String(envReader("DIGIPRO_USERNAME") ?? "").trim();
  const apiKey = String(envReader("DIGIPRO_API_KEY") ?? "").trim();
  const url = String(envReader("DIGIPRO_API_URL") ?? "").trim() || undefined;
  const plnCode = String(envReader("DIGIPRO_PLN_CODE") ?? "").trim() || undefined;
  const preflightError = (!username || !apiKey) ? DIGIPRO_CLIENT_REASONS.NOT_CONFIGURED : null;

  let call: any = null;
  let unexpectedError: string | null = null;
  let acquired = false;
  const startedAt = Date.now();
  try {
    if (!preflightError) {
      try {
        await acquireRequestSlot("DIGIPRO");
        acquired = true;
      } catch (error) {
        const msg = String(error ?? "");
        if (!msg.includes("JOB_DEADLINE_EXCEEDED") && !msg.includes("PROVIDER_CIRCUIT_OPEN")) throw error;
        const circuitOpen = msg.includes("PROVIDER_CIRCUIT_OPEN");
        return skipResult(
          0,
          circuitOpen ? "PROVIDER_CIRCUIT_OPEN" : "JOB_DEADLINE_EXCEEDED",
          circuitOpen ? "PROVIDER_CIRCUIT_OPEN" : "JOB_DEADLINE_EXCEEDED",
        );
      }
      call = await callDigiProInquiry({
        url,
        username,
        apiKey,
        plnCode,
        idpel,
        timeoutMs,
        refId,
      });
    }
  } catch (error) {
    unexpectedError = String(error ?? "network_error").slice(0, 300);
  } finally {
    if (acquired) releaseRequestSlot();
  }

  const normalized = normalizeDigiProInquiryResponse({
    raw: call?.raw ?? null,
    httpStatus: call?.httpStatus ?? (preflightError || unexpectedError ? 0 : null),
    timeout: call?.timeout === true,
    networkError: call?.networkError ?? unexpectedError,
    parseError: call?.parseError === true,
    requestedIdpel: idpel,
    refId: call?.refId ?? refId,
    preflightError,
  });
  const httpStatus = normalized.httpStatus ?? 0;
  const success = normalized.reason === null &&
    normalized.response.status === "SUCCESS" &&
    normalized.httpStatus !== null &&
    normalized.httpStatus >= 200 && normalized.httpStatus < 300 &&
    !normalized.timeout && !normalized.networkError;
  const result = {
    http_status: httpStatus,
    ok: success,
    data: normalized.response,
    elapsed_ms: Number(call?.latencyMs ?? Math.max(0, Date.now() - startedAt)),
    attempts: 1,
    timeout: normalized.timeout,
    provider: "DigiPro",
    provider_reason: normalized.reason,
    rc: normalized.rc,
    ref_id: normalized.refId,
    provider_http_status: httpStatus || null,
    provider_disposition: normalized.disposition,
    provider_raw_status: normalized.rawStatus,
    provider_raw_message: normalized.rawMessage,
  };
  recordProviderOutcome(result);
  if (httpStatus === 429) await deferGlobalPacer(PROVIDER_429_COOLDOWN_MS, "DIGIPRO");
  pauseDigiProProviderIfNeeded(normalized.reason, result);
  return result;
}

function classify(resp: any) {
  const d = resp?.data ?? {};
  const topStatus = String(d?.status ?? "").trim().toUpperCase();
  const rescode = String(d?.rescode ?? "").trim().toUpperCase();
  const providerHttpStatus = Number(topStatus === "ERROR" ? (d?.http_status ?? resp?.http_status ?? 0) : (resp?.http_status ?? d?.http_status ?? 0));
  const detailCode = String(d?.detail?.code ?? d?.detail?.rescode ?? d?.code ?? "").trim().toUpperCase();
  const msg = String(d?.message ?? d?.detail?.detail ?? d?.detail?.message ?? "").trim().toLowerCase();
  const payload = d?.data;
  const hasDataObject = payload && typeof payload === "object";
  const billRaw = hasDataObject ? payload?.jumlah_tagihan_excl_fee : undefined;
  const hasBill = billRaw !== undefined && billRaw !== null && String(billRaw).trim() !== "";
  if (resp?.ok && topStatus === "SUCCESS" && detailCode === "50") return { status: "PAID" as const, reason: "DETAIL_CODE_50" };
  if (resp?.ok && topStatus === "SUCCESS" && (rescode === "00" || rescode === "0" || rescode === "SUCCESS") && hasBill) return { status: "UNPAID" as const, reason: "SUCCESS_WITH_BILL", amount: Number(billRaw) || 0, penalty: Number(payload?.denda ?? payload?.penalty ?? 0) || 0, period_raw: payload?.periode_tagihan ?? null };
  if (resp?.ok && topStatus === "SUCCESS" && hasBill) return { status: "UNPAID" as const, reason: "SUCCESS_WITH_BILL_NO_RESCODE", amount: Number(billRaw) || 0, penalty: Number(payload?.denda ?? payload?.penalty ?? 0) || 0, period_raw: payload?.periode_tagihan ?? null };
  if (resp?.ok && topStatus === "SUCCESS" && (detailCode === "50" || msg.includes("sudah dibayar") || msg.includes("already paid"))) return { status: "PAID" as const, reason: "PAID_MESSAGE" };
  if (resp?.timeout || resp?.http_status === 408 || providerHttpStatus === 408) return { status: null, reason: "REQUEST_TIMEOUT" };
  if (topStatus === "ERROR") {
    // Pertahankan alasan ternormalisasi DigiPro (mis. DIGIPRO_RC_22_...); tanpa ini
    // semua error HTTP 200 akan runtuh menjadi PROVIDER_HTTP_200.
    const explicitReason = [resp?.provider_reason, d?.provider_reason, d?.data?.provider_reason, d?.data?.error]
      .find((value) => typeof value === "string" && value.trim().startsWith("DIGIPRO_"));
    if (typeof explicitReason === "string") return { status: null, reason: explicitReason.trim() };
    const providerHttp = String(d?.http_status ?? resp?.http_status ?? "").trim();
    const reason = providerHttp ? `PROVIDER_HTTP_${providerHttp}` : `PROVIDER_ERROR${msg ? `:${msg.slice(0,80)}` : ""}`;
    return { status: null, reason };
  }
  return { status: null, reason: resp?.ok ? "UNRECOGNIZED_SUCCESS" : `HTTP_${resp?.http_status ?? 0}` };
}

async function upsertPituInquiryAudit(db: any, row: any, period: string, resp: any, cls: any, validationOverride?: string, reasonOverride?: string, metadataOverride?: Record<string, unknown>) {
  const customerData = Array.isArray(row?.customers) ? row.customers[0] : row?.customers;
  const idpel = String(customerData?.id_pelanggan ?? row?.idpel ?? "").trim();
  if (!idpel) return;
  const amount = cls?.amount ?? null;
  const admin = cls?.admin ?? null; // Provider admin retained for audit only.
  const localAdminRaw = row?.admin_bank;
  const localAdmin = localAdminRaw !== undefined && localAdminRaw !== null && Number.isFinite(Number(localAdminRaw))
    ? Math.max(Number(localAdminRaw), 0) : null;
  const calculatedTotal = amount !== null && localAdmin !== null ? Number(amount)+localAdmin : null;
  const metadata = {provider:resp?.provider ?? configuredProviderLabel(),provider_reason:resp?.provider_reason ?? null,provider_ref_id:resp?.ref_id ?? null,provider_rc:resp?.rc ?? null,provider_disposition:resp?.provider_disposition ?? null,attempts:resp?.attempts ?? null,elapsed_ms:resp?.elapsed_ms ?? null,candidate_type:row?._candidate_type ?? null,normalized_provider_period:cls?.normalized_period ?? normalizeProviderPeriod(cls?.period_raw),stand_meter:cls?.stand_meter ?? null,stand_meter_source_path:cls?.stand_meter_source_path ?? null,stand_meter_candidate_keys:cls?.stand_meter_candidate_keys ?? [],stand_meter_detected:cls?.stand_meter !== undefined && cls?.stand_meter !== null && String(cls?.stand_meter).trim() !== "",penalty_source_path:cls?.penalty_source_path ?? null,penalty_candidates:cls?.penalty_candidates ?? [],...((metadataOverride && typeof metadataOverride === "object") ? metadataOverride : {})};
  try {
    await db.from("pitu_inquiry_audit").upsert({
      period,idpel,customer_id:row?.customer_id ?? null,biller_id:row?.biller_id ?? customerData?.biller_id ?? null,
      provider_status:String(resp?.data?.status ?? "").trim().toUpperCase() || null,
      provider_http_status:Number(resp?.data?.http_status ?? resp?.data?.detail?.status ?? resp?.http_status ?? 0) || null,
      provider_rescode:String(resp?.data?.rescode ?? resp?.data?.detail?.rescode ?? "").trim() || null,
      provider_reason:reasonOverride || cls?.reason || null,
      provider_reference:cls?.provider_reference ?? null,provider_customer_name:cls?.provider_customer_name ?? null,
      provider_period_raw:cls?.period_raw ?? null,stand_meter:cls?.stand_meter ?? null,provider_amount:amount,provider_admin:admin,provider_penalty:cls?.penalty ?? 0,
      provider_total:cls?.provider_total ?? null,calculated_total:calculatedTotal,
      validation_status:validationOverride || cls?.audit_status || "ERROR",last_queried_at:new Date().toISOString(),
      metadata
    },{onConflict:"period,idpel"});
  } catch (_) {}
}
async function resolveLocalAdmin(db: any, row: any, period: string, idpel: string) {
  // Preserve a positive admin already stored in local billing. Never read provider_admin here.
  const existing = row?.admin_bank;
  if (existing !== null && existing !== undefined && Number.isFinite(Number(existing)) && Number(existing) > 0) {
    return Number(existing);
  }

  const master = await db.from("billing_master_staging")
    .select("admin_bank")
    .eq("idpel", idpel)
    .eq("period", period)
    .order("imported_at", { ascending: false })
    .limit(1);
  if (master.error) throw new Error("local_admin_master_lookup_failed:" + master.error.message);
  const masterRow = master.data?.[0];
  if (masterRow && masterRow.admin_bank !== null && masterRow.admin_bank !== undefined &&
      Number.isFinite(Number(masterRow.admin_bank)) && Number(masterRow.admin_bank) >= 0) {
    return Number(masterRow.admin_bank);
  }

  const batches = await db.from("billing_import_batches")
    .select("id")
    .eq("period", period)
    .in("status", ["COMPLETED", "COMPLETED_WITH_ERRORS"])
    .order("created_at", { ascending: false })
    .limit(20);
  if (batches.error) throw new Error("local_admin_import_batch_lookup_failed:" + batches.error.message);
  const batchIds = (batches.data || []).map((x: any) => x.id).filter(Boolean);
  if (batchIds.length) {
    const imported = await db.from("billing_import_rows")
      .select("admin_bank")
      .eq("idpel", idpel)
      .in("batch_id", batchIds)
      .in("validation_status", ["VALID", "IMPORTED"])
      .order("imported_at", { ascending: false })
      .limit(1);
    if (imported.error) throw new Error("local_admin_import_lookup_failed:" + imported.error.message);
    const importedRow = imported.data?.[0];
    if (importedRow && importedRow.admin_bank !== null && importedRow.admin_bank !== undefined &&
        Number.isFinite(Number(importedRow.admin_bank)) && Number(importedRow.admin_bank) >= 0) {
      return Number(importedRow.admin_bank);
    }
  }

  if (existing !== null && existing !== undefined && Number.isFinite(Number(existing)) && Number(existing) >= 0) {
    return Number(existing);
  }
  return 0;
}

async function recoverPaidFinancials(db: any, row: any, period: string, idpel: string) {
  let amount = Math.max(Number(row?.amount) || 0, 0);
  let admin = Math.max(Number(row?.admin_bank) || 0, 0);
  let recoverySource = amount > 0 ? "EXISTING_BILLING" : null;

  if (amount <= 0) {
    const master = await db.from("billing_master_staging")
      .select("amount,admin_bank")
      .eq("idpel", idpel)
      .eq("period", period)
      .order("imported_at", { ascending: false })
      .limit(1)
      .maybeSingle();
    if (master.error) throw new Error("paid_nominal_master_lookup_failed:" + master.error.message);
    const m = master.data;
    if (m && Number(m.amount) > 0) {
      amount = Number(m.amount);
      admin = Math.max(Number(m.admin_bank) || 0, 0);
      recoverySource = "BILLING_MASTER_STAGING";
    }
  }

  if (amount <= 0) {
    const imp = await db.from("billing_import_rows")
      .select("amount,admin_bank")
      .eq("billing_id", row?.id)
      .order("imported_at", { ascending: false })
      .limit(1)
      .maybeSingle();
    if (imp.error) throw new Error("paid_nominal_import_lookup_failed:" + imp.error.message);
    const x = imp.data;
    if (x && Number(x.amount) > 0) {
      amount = Number(x.amount);
      admin = Math.max(Number(x.admin_bank) || 0, 0);
      recoverySource = "BILLING_IMPORT_ROWS";
    }
  }

  // Provider inquiry data is not a source for local admin or paid financial recovery.
  admin = await resolveLocalAdmin(db, row, period, idpel);
  return { amount, admin, recovery_source: recoverySource };
}


async function enqueuePaidNominalRecovery(db: any, entry: any) {
  const period=String(entry?.period||""), idpel=String(entry?.idpel||"").trim();
  const customerId=String(entry?.customer_id||"");
  if(!/^\d{6}$/.test(period)||!idpel||!customerId) throw new Error("paid_nominal_recovery_missing_identity");
  if (EXCLUDED_SYNC_IDPELS.has(idpel)) return;
  const now=new Date().toISOString();
  const existing=await db.from("pitu_paid_nominal_recovery_queue").select("id,status").eq("period",period).eq("idpel",idpel).maybeSingle();
  if(existing.error) throw new Error("paid_nominal_recovery_lookup_failed:"+existing.error.message);
  const due=new Date(Date.now()+Math.max(1,Number(entry?.delay_minutes)||30)*60000).toISOString();
  if(existing.data){
    const patch:any={billing_id:entry.billing_id||null,biller_id:entry.biller_id||null,updated_at:now};
    if(["RESOLVED","DEAD"].includes(String(existing.data.status||""))){Object.assign(patch,{status:"PENDING",next_retry_at:due,last_error:String(entry?.last_error||"PAID_NO_AMOUNT"),resolved_at:null,resolution_source:null});}
    const u=await db.from("pitu_paid_nominal_recovery_queue").update(patch).eq("id",existing.data.id);
    if(u.error) throw new Error("paid_nominal_recovery_update_failed:"+u.error.message);
    return;
  }
  const ins=await db.from("pitu_paid_nominal_recovery_queue").insert({
    period,idpel,customer_id:customerId,biller_id:entry.biller_id||null,billing_id:entry.billing_id||null,
    status:"PENDING",attempt_count:0,next_retry_at:due,last_error:String(entry?.last_error||"PAID_NO_AMOUNT"),created_at:now,updated_at:now
  });
  if(ins.error && String((ins.error as any).code||"")!=="23505") throw new Error("paid_nominal_recovery_insert_failed:"+ins.error.message);
}

type BillingWriteRpcResult = {
  ok: boolean;
  code: string;
  version?: number;
  current_version?: number;
  billing?: any;
  message?: string;
};

async function applyBillingWriteRpc(
  db: any,
  args: {
    billingId: string;
    expectedVersion: unknown;
    patch: Record<string, unknown>;
    writer?: string;
    jobId?: string | null;
    reason?: string | null;
    allowPaidOverride?: boolean;
  },
): Promise<BillingWriteRpcResult> {
  const expectedVersion = Number(args.expectedVersion);
  if (!args.billingId || !Number.isInteger(expectedVersion) || expectedVersion < 1) {
    throw new Error("billing_write_rpc_invalid_version");
  }
  const { data, error } = await db.rpc("apply_billing_write", {
    p_billing_id: args.billingId,
    p_expected_version: expectedVersion,
    p_patch: args.patch ?? {},
    p_writer: args.writer ?? "EDGE",
    p_job_id: args.jobId ?? null,
    p_reason: args.reason ?? null,
    p_allow_paid_override: args.allowPaidOverride === true,
  });
  if (error) throw new Error("billing_write_rpc_failed:" + error.message);
  const result = typeof data === "string" ? JSON.parse(data) : data;
  if (!result || typeof result !== "object" || Array.isArray(result)) {
    throw new Error("billing_write_rpc_invalid_response");
  }
  return result as BillingWriteRpcResult;
}

async function insertBillingIfAbsentRpc(
  db: any,
  payload: Record<string, unknown>,
  writer = "EDGE",
  jobId: string | null = null,
  reason: string | null = null,
): Promise<BillingWriteRpcResult> {
  const { data, error } = await db.rpc("insert_billing_if_absent", {
    p_payload: payload ?? {},
    p_writer: writer,
    p_job_id: jobId,
    p_reason: reason,
  });
  if (error) throw new Error("billing_insert_rpc_failed:" + error.message);
  const result = typeof data === "string" ? JSON.parse(data) : data;
  if (!result || typeof result !== "object" || Array.isArray(result)) {
    throw new Error("billing_insert_rpc_invalid_response");
  }
  return result as BillingWriteRpcResult;
}

async function processOnePaidNominalRecoveryQueue(db:any,period:string,pituKey:string,jobStartedAt:number,allowedBillers:string[]=[]){
  // Lane isolation: recovery inquiries may only touch billers of the active lane's
  // priority list, so a 53511 lane job can never query a non-priority username.
  const laneFilter=(q:any)=>allowedBillers.length?q.in("biller_id",allowedBillers):q;
  const result={processed:0,resolved:0,deferred:0,errors:0,dead:0};
  if(Date.now()-jobStartedAt>=MAX_JOB_RUNTIME_MS-JOB_DEADLINE_RESERVE_MS) return result;
  const nowIso=new Date().toISOString(), staleCutoff=new Date(Date.now()-15*60000).toISOString();
  await db.from("pitu_paid_nominal_recovery_queue").update({status:"PENDING",updated_at:nowIso})
    .eq("period",period).eq("status","PROCESSING").lt("last_attempt_at",staleCutoff);
  const terminalFailures=await db.from("pitu_paid_nominal_recovery_queue")
    .update({status:"PENDING",next_retry_at:nowIso,last_error:"PAID_NO_AMOUNT",updated_at:nowIso})
    .eq("period",period).eq("status","PENDING")
    .ilike("last_error","Error: paid_nominal_terminal_update_failed%");
  if(terminalFailures.error) throw new Error("paid_nominal_terminal_requeue_failed:"+terminalFailures.error.message);
  const due=await laneFilter(db.from("pitu_paid_nominal_recovery_queue").select("id,idpel,customer_id,biller_id,attempt_count")
    .eq("period",period).eq("status","PENDING").lte("next_retry_at",nowIso))
    .order("next_retry_at",{ascending:true}).order("created_at",{ascending:true}).limit(1);
  if(due.error){result.errors++;return result;}
  const item=due.data?.[0]; if(!item)return result;
  if(EXCLUDED_SYNC_IDPELS.has(String(item.idpel||"").trim())){
    const at=new Date().toISOString();
    const u=await db.from("pitu_paid_nominal_recovery_queue")
      .update({status:"DEAD",next_retry_at:new Date(Date.now()+365*24*60*60*1000).toISOString(),last_error:"EXCLUDED_PREPAID_TOKEN",updated_at:at})
      .eq("id",item.id).eq("status","PENDING");
    if(u.error){result.errors++;return result;}
    result.dead++;
    return result;
  }
  const claim=await db.from("pitu_paid_nominal_recovery_queue")
    .update({status:"PROCESSING",attempt_count:Number(item.attempt_count||0)+1,last_attempt_at:nowIso,updated_at:nowIso})
    .eq("id",item.id).eq("status","PENDING").select("id").maybeSingle();
  if(claim.error||!claim.data)return result; result.processed++;
  const reschedule=async(reason:string,minutes:number)=>{
    const at=new Date().toISOString();
    await db.from("pitu_paid_nominal_recovery_queue").update({status:"PENDING",next_retry_at:new Date(Date.now()+minutes*60000).toISOString(),last_error:String(reason||"RECOVERY_RETRY").slice(0,1000),updated_at:at}).eq("id",item.id);
    result.deferred++;
  };
  const resolved=async(source:string)=>{
    const at=new Date().toISOString();
    await db.from("pitu_paid_nominal_recovery_queue").update({status:"RESOLVED",resolution_source:source,resolved_at:at,last_error:null,updated_at:at}).eq("id",item.id);
    result.resolved++;
  };
  const terminal=async(reason:string)=>{
    const at=new Date().toISOString();
    const u=await db.from("pitu_paid_nominal_recovery_queue")
      .update({status:"DEAD",next_retry_at:new Date(Date.now()+365*24*60*60*1000).toISOString(),last_error:String(reason).slice(0,1000),updated_at:at})
      .eq("id",item.id).eq("status","PROCESSING");
    if(u.error) throw new Error("paid_nominal_terminal_update_failed:"+u.error.message);
    result.dead++;
  };
  try{
    const bq=await db.from("billings").select("id,customer_id,period,status,amount,admin_bank,source,biller_id,ulp_id,rbm_code,category,penalty,external_reference,due_date,stand_meter,version,customers!inner(id_pelanggan,status,biller_id,daya,rbm_code)")
      .eq("customer_id",item.customer_id).eq("period",period).limit(1).maybeSingle();
    if(bq.error)throw new Error("paid_nominal_billing_lookup_failed:"+bq.error.message);
    const bill=bq.data;
    if(!bill||String(bill.status||"").toUpperCase()!=="PAID"){await reschedule("CONFIRMED_PAID_BILLING_ROW_NOT_FOUND",360);return result;}
    const customer=Array.isArray(bill.customers)?bill.customers[0]:bill.customers;
    const idpel=String(customer?.id_pelanggan||item.idpel||"").trim();
    if(!idpel){await reschedule("CUSTOMER_IDPEL_UNAVAILABLE",360);return result;}
    const local=await recoverPaidFinancials(db,bill,period,idpel);
    if(Number(local.amount)>0){
      const at=new Date().toISOString();
      const writeResult=await applyBillingWriteRpc(db,{billingId:String(bill.id),expectedVersion:bill.version,patch:{amount:Number(local.amount),admin_bank:Number(local.admin)||0,nominal_status:"AVAILABLE",nominal_source:String(local.recovery_source||"TRUSTED_SOURCE"),nominal_checked_at:at,updated_at:at,synced_at:at},jobId:String(item.id||""),reason:"PAID_NOMINAL_LOCAL_RECOVERY"});
      if(!writeResult.ok){if(writeResult.code==="VERSION_CONFLICT"){await reschedule("BILLING_VERSION_CONFLICT",60);return result;}throw new Error("paid_nominal_local_update_failed:"+(writeResult.message||writeResult.code));}
      await resolved(String(local.recovery_source||"TRUSTED_SOURCE"));return result;
    }
    if(Date.now()-jobStartedAt>=MAX_JOB_RUNTIME_MS-JOB_DEADLINE_RESERVE_MS){await reschedule("DEFERRED_TO_PRESERVE_PRIMARY_SYNC_BUDGET",5);return result;}
    const resp=await inquiry(idpel,pituKey,period);
    if((resp as any).skipped){await reschedule("PROVIDER_CIRCUIT_OPEN",5);return result;}
    const cls=classifyStrict(resp,period), auditRow={...bill,idpel,customers:customer};
    const months=providerMonthCount(cls), periodOK=!cls.normalized_period||String(cls.normalized_period)===period;
    if(cls.status==="PAID"&&Number(cls.amount)>0&&periodOK&&months!==2&&months!==3){
      await upsertPituInquiryAudit(db,auditRow,period,resp,cls,"PAID","PAID_NOMINAL_RECOVERED_FROM_PITU");
      const adm=await resolveLocalAdmin(db,bill,period,idpel), at=new Date().toISOString();
      const writeResult=await applyBillingWriteRpc(db,{billingId:String(bill.id),expectedVersion:bill.version,patch:{status:"PAID",amount:Number(cls.amount),admin_bank:Number(adm)||0,nominal_status:"AVAILABLE",nominal_source:"PITU_PROVIDER",nominal_checked_at:at,
        ...(cls.stand_meter!==null&&String(cls.stand_meter??"").trim()!==""?{stand_meter:String(cls.stand_meter).trim()}:{}),updated_at:at,synced_at:at},jobId:String(item.id||""),reason:"PAID_NOMINAL_PROVIDER_RECOVERY"});
      if(!writeResult.ok){if(writeResult.code==="VERSION_CONFLICT"){await reschedule("BILLING_VERSION_CONFLICT",60);return result;}throw new Error("paid_nominal_provider_update_failed:"+(writeResult.message||writeResult.code));}
      await resolved("PITU_PROVIDER");return result;
    }
    let reason=String(cls.reason||"PAID_NOMINAL_RECOVERY_UNRESOLVED");
    if(cls.status==="UNPAID"){
      const unverifiedPaid=String(bill.status||"").toUpperCase()==="PAID"&&(bill.amount===null||String(bill.nominal_status||"").toUpperCase()==="UNAVAILABLE");
      if(unverifiedPaid&&Number(cls.amount)>0){
        const adm=await resolveLocalAdmin(db,bill,period,idpel), at=new Date().toISOString();
        const writeResult=await applyBillingWriteRpc(db,{billingId:String(bill.id),expectedVersion:bill.version,patch:{status:"UNPAID",amount:Number(cls.amount),admin_bank:Number(adm)||0,nominal_status:"AVAILABLE",nominal_source:"PITU_PROVIDER",nominal_checked_at:at,updated_at:at,synced_at:at},jobId:String(item.id||""),reason:"PROVIDER_UNPAID_REVERTED",allowPaidOverride:true});
        if(!writeResult.ok){if(writeResult.code==="VERSION_CONFLICT"){await reschedule("BILLING_VERSION_CONFLICT",60);return result;}throw new Error("paid_unverified_demote_failed:"+(writeResult.message||writeResult.code));}
        await upsertPituInquiryAudit(db,auditRow,period,resp,cls,"VALID","PROVIDER_UNPAID_REVERTED");await resolved("PROVIDER_UNPAID_REVERTED");return result;
      }
      reason="PAID_STICKY_PROVIDER_UNPAID";await upsertPituInquiryAudit(db,auditRow,period,resp,cls,"REJECTED",reason);
    }
    else if(cls.status==="PAID"){
      reason=Number(cls.amount)>0?"PAID_NOMINAL_NOT_VALID_FOR_TARGET_PERIOD":"PAID_NO_AMOUNT";
      await upsertPituInquiryAudit(db,auditRow,period,resp,cls,Number(cls.amount)>0?"REJECTED":"PAID_NO_AMOUNT",reason);
      if(reason==="PAID_NO_AMOUNT" && Number(item.attempt_count||0)+1 >= PAID_NO_AMOUNT_MAX_RECOVERY_ATTEMPTS){
        await terminal("PAID_NO_AMOUNT_AFTER_2_ATTEMPTS_NO_LOCAL_SOURCE");
        return result;
      }
    }
    else await upsertPituInquiryAudit(db,auditRow,period,resp,cls);
    const attempts=Number(item.attempt_count||0)+1;
    const wait=reason==="PAID_STICKY_PROVIDER_UNPAID"?360:reason.includes("429")?10:reason.includes("TIMEOUT")?15:Math.min(1440,30*Math.pow(2,Math.min(attempts,5)));
    await reschedule(reason,wait);
  }catch(e){
    result.errors++;
    const attempts=Number(item.attempt_count||0)+1;
    await reschedule(String(e),Math.min(1440,15*Math.pow(2,Math.min(attempts,5))));
  }
  return result;
}



async function processPaidNominalRecoveryQueue(db:any,period:string,pituKey:string,jobStartedAt:number,allowedBillers:string[]=[]){
  const total={processed:0,resolved:0,deferred:0,errors:0,dead:0};
  const maxItems=2;
  for(let i=0;i<maxItems;i++){
    if(Date.now()-jobStartedAt>=MAX_JOB_RUNTIME_MS-JOB_DEADLINE_RESERVE_MS) break;
    const one=await processOnePaidNominalRecoveryQueue(db,period,pituKey,jobStartedAt,allowedBillers);
    total.processed+=one.processed||0;
    total.resolved+=one.resolved||0;
    total.deferred+=one.deferred||0;
    total.errors+=one.errors||0;
    total.dead+=one.dead||0;
    if(!one.processed) break;
  }
  return total;
}

async function recoverPaidNoAmountFromLocalSources(db: any, period: string) {
  if (!/^\d{6}$/.test(period)) return 0;

  const masterMarker = await db.from("billing_master_staging")
    .select("id").eq("period", period).gt("amount", 0).limit(1).maybeSingle();
  if (masterMarker.error) throw new Error("paid_no_amount_master_marker_failed:" + masterMarker.error.message);

  const batchesQ = await db.from("billing_import_batches")
    .select("id,status").eq("period", period).limit(1000);
  if (batchesQ.error) throw new Error("paid_no_amount_import_batch_lookup_failed:" + batchesQ.error.message);
  const rejectedBatchStates = new Set(["FAILED", "CANCELLED", "CANCELED", "REJECTED", "PENDING", "PROCESSING", "UPLOADING", "VALIDATING"]);
  const acceptedBatchIds = (batchesQ.data || [])
    .filter((x: any) => !rejectedBatchStates.has(String(x.status || "").trim().toUpperCase()))
    .map((x: any) => String(x.id)).filter(Boolean);

  if (!masterMarker.data && acceptedBatchIds.length === 0) return 0;

  // Round-robin through the entire PAID/UNAVAILABLE population. A fixed first-page
  // scan can starve later billing IDs if a trusted local nominal source arrives later.
  const localCursorKey = `pitu_paid_nominal_local_cursor_${period}`;
  const localCursorState = await db.from("system_configuration")
    .select("config_value").eq("config_key", localCursorKey).maybeSingle();
  if (localCursorState.error) throw new Error("paid_no_amount_local_cursor_lookup_failed:" + localCursorState.error.message);
  let localCursor = String(localCursorState.data?.config_value?.last_billing_id || "").trim() || null;
  const readLocalCandidates = async (afterId: string | null) => {
    let q = db.from("billings")
      .select("id,customer_id,amount,admin_bank,version,customers!inner(id_pelanggan)")
      .eq("period", period).eq("status", "PAID")
      .or("amount.eq.0,amount.is.null")
      .in("source", ["API", "IMPORT"])
      .order("id", { ascending: true }).limit(5000);
    if (afterId) q = q.gt("id", afterId);
    return await q;
  };
  let candidatesQ = await readLocalCandidates(localCursor);
  if (candidatesQ.error) throw new Error("paid_no_amount_candidate_lookup_failed:" + candidatesQ.error.message);
  if ((!candidatesQ.data || candidatesQ.data.length === 0) && localCursor) {
    localCursor = null;
    candidatesQ = await readLocalCandidates(null);
    if (candidatesQ.error) throw new Error("paid_no_amount_candidate_lookup_failed:" + candidatesQ.error.message);
  }
  const candidates = (candidatesQ.data || []).map((row: any) => {
    const customer = Array.isArray(row.customers) ? row.customers[0] : row.customers;
    return { ...row, idpel: String(customer?.id_pelanggan || "").trim() };
  }).filter((row: any) => Boolean(row.id && row.idpel));
  if (!candidates.length) return 0;
  const lastCandidateBillingId = String(candidates[candidates.length - 1].id || "");

  const masterByIdpel = new Map<string, any>();
  const idpels = [...new Set(candidates.map((row: any) => row.idpel))] as string[];
  for (let i = 0; i < idpels.length; i += 150) {
    const chunk = idpels.slice(i, i + 150);
    const q = await db.from("billing_master_staging")
      .select("idpel,amount,admin_bank,imported_at")
      .eq("period", period).in("idpel", chunk).gt("amount", 0)
      .order("imported_at", { ascending: false }).limit(1000);
    if (q.error) throw new Error("paid_no_amount_master_rows_lookup_failed:" + q.error.message);
    for (const row of (q.data || [])) {
      const idpel = String(row.idpel || "").trim();
      if (idpel && !masterByIdpel.has(idpel) && Number(row.amount) > 0) masterByIdpel.set(idpel, row);
    }
  }

  const importByBillingId = new Map<string, any>();
  if (acceptedBatchIds.length) {
    const goodImportStates = new Set(["VALID", "IMPORTED", "ACCEPTED", "SUCCESS", "OK"]);
    const billingIds = candidates.map((row: any) => String(row.id));
    for (let i = 0; i < billingIds.length; i += 150) {
      const billingChunk = billingIds.slice(i, i + 150);
      for (let j = 0; j < acceptedBatchIds.length; j += 100) {
        const batchChunk = acceptedBatchIds.slice(j, j + 100);
        const q = await db.from("billing_import_rows")
          .select("billing_id,amount,admin_bank,validation_status,imported_at")
          .in("billing_id", billingChunk).in("batch_id", batchChunk).gt("amount", 0)
          .order("imported_at", { ascending: false }).limit(1000);
        if (q.error) throw new Error("paid_no_amount_import_rows_lookup_failed:" + q.error.message);
        for (const row of (q.data || [])) {
          const billingId = String(row.billing_id || "");
          const validation = String(row.validation_status || "").trim().toUpperCase();
          if (billingId && !importByBillingId.has(billingId) && goodImportStates.has(validation) && Number(row.amount) > 0) {
            importByBillingId.set(billingId, row);
          }
        }
      }
    }
  }

  const updates = candidates.map((row: any) => {
    const master = masterByIdpel.get(row.idpel);
    const imported = importByBillingId.get(String(row.id));
    const local = master || imported;
    return local && Number(local.amount) > 0
      ? { id: String(row.id), idpel: String(row.idpel), version: Number(row.version), amount: Number(local.amount), admin_bank: Math.max(Number(local.admin_bank) || 0, 0), nominal_source: master ? "BILLING_MASTER_STAGING" : "BILLING_IMPORT_ROWS" }
      : null;
  }).filter(Boolean) as Array<{id:string; idpel:string; version:number; amount:number; admin_bank:number; nominal_source:string}>;

  let recovered = 0;
  for (let i = 0; i < updates.length; i += BILLING_WRITE_BATCH) {
    const chunk = updates.slice(i, i + BILLING_WRITE_BATCH);
    const results = await Promise.all(chunk.map(async (row) => {
      const checkedAt = new Date().toISOString();
      const writeResult = await applyBillingWriteRpc(db, {
        billingId: row.id,
        expectedVersion: row.version,
        patch: { amount: row.amount, admin_bank: row.admin_bank, nominal_status: "AVAILABLE", nominal_source: row.nominal_source, nominal_checked_at: checkedAt, updated_at: checkedAt },
        reason: "PAID_NO_AMOUNT_LOCAL_SOURCE_BACKFILL",
      });
      const changed = writeResult.ok;
      if (!writeResult.ok && writeResult.code !== "VERSION_CONFLICT") {
        throw new Error("paid_no_amount_backfill_update_failed:" + (writeResult.message || writeResult.code));
      }
      if (changed) await db.from("pitu_paid_nominal_recovery_queue").update({status:"RESOLVED",resolution_source:row.nominal_source,resolved_at:checkedAt,last_error:null,updated_at:checkedAt}).eq("period",period).eq("idpel",row.idpel).in("status",["PENDING","PROCESSING","DEAD"]);
      return changed;
    }));
    recovered += results.filter(Boolean).length;
  }
  if (lastCandidateBillingId) {
    const cursorUpdatedAt = new Date().toISOString();
    const cursorWrite = await db.from("system_configuration").upsert({
      config_key: localCursorKey,
      config_value: { last_billing_id: lastCandidateBillingId, updated_at: cursorUpdatedAt },
      description: "Round-robin cursor for complete PAID_NO_AMOUNT local-source recovery coverage.",
      is_active: true,
      updated_at: cursorUpdatedAt
    }, { onConflict: "config_key" });
    if (cursorWrite.error) throw new Error("paid_no_amount_local_cursor_save_failed:" + cursorWrite.error.message);
  }
  return recovered;
}


async function revalidateLegacyUnpaidZeroAmounts(db: any, currentPeriod: string, pituKey: string) {
  if (!/^\d{6}$/.test(currentPeriod)) return 0;
  try {
    const candidatesQ = await db.from("billings")
      .select("id,customer_id,period,status,amount,admin_bank,synced_at,source,biller_id,ulp_id,rbm_code,category,penalty,external_reference,due_date,version,customers!inner(id_pelanggan,status,biller_id,daya,rbm_code)")
      .lt("period", currentPeriod)
      .eq("status", "UNPAID")
      .eq("amount", 0)
      .in("source", ["API", "IMPORT"])
      .order("period", { ascending: false })
      .order("updated_at", { ascending: true })
      .limit(100);
    if (candidatesQ.error) throw new Error("legacy_unpaid_zero_candidates_lookup_failed:" + candidatesQ.error.message);

    const cutoff = new Date(Date.now() - 30 * 60_000).toISOString();
    for (const row of (candidatesQ.data || [])) {
      const customer = Array.isArray(row.customers) ? row.customers[0] : row.customers;
      const idpel = String(customer?.id_pelanggan || "").trim();
      const rbm = String(customer?.rbm_code ?? row.rbm_code ?? "").trim().toUpperCase();
      if (!row.id || !idpel || String(customer?.status || "") !== "ACTIVE" || isSharedSupervisorRbm(rbm)) continue;

      const recentQ = await db.from("pitu_inquiry_audit")
        .select("id")
        .eq("period", String(row.period))
        .eq("idpel", idpel)
        .gte("last_queried_at", cutoff)
        .limit(1)
        .maybeSingle();
      if (recentQ.error) throw new Error("legacy_unpaid_zero_recent_audit_lookup_failed:" + recentQ.error.message);
      if (recentQ.data) continue;

      // One extra legacy re-inquiry maximum per invocation. The normal provider
      // slot gate/circuit-breaker still governs the request.
      const response = await inquiry(idpel, pituKey, String(row.period));
      // Circuit/budget bukan kegagalan provider: jangan audit sebagai error.
      if ((response as any).skipped) return 0;
      const cls = classifyStrict(response, String(row.period));
      await upsertPituInquiryAudit(
        db,
        { ...row, customers: customer, idpel },
        String(row.period),
        response,
        cls,
        undefined,
        cls?.reason || "UNPAID_ZERO_AMOUNT_REVALIDATION"
      );

      const months = providerMonthCount(cls);
      const periodMatches = !cls?.normalized_period || String(cls.normalized_period) === String(row.period);
      const hasValidMonthlyAmount = (cls?.status === "UNPAID" || cls?.status === "PAID")
        && Number(cls?.amount) > 0
        && Number.isFinite(Number(cls?.amount))
        && months !== 2 && months !== 3
        && periodMatches;

      if (!hasValidMonthlyAmount) return 0;

      const update: any = {
        amount: Number(cls.amount),
        updated_at: new Date().toISOString(),
        synced_at: new Date().toISOString()
      };
      // Only propagate PAID when the same-period provider response supplies a
      // positive monthly nominal. Never change admin or a historical penalty
      // from a provider inquiry.
      if (cls.status === "PAID") {
        update.status = "PAID";
        update.penalty = 0;
      }

      const writeResult = await applyBillingWriteRpc(db, {
        billingId: String(row.id),
        expectedVersion: row.version,
        patch: update,
        reason: "LEGACY_UNPAID_ZERO_AMOUNT_REVALIDATION",
      });
      if (!writeResult.ok) {
        if (writeResult.code === "VERSION_CONFLICT") return 0;
        throw new Error("legacy_unpaid_zero_nominal_update_failed:" + (writeResult.message || writeResult.code));
      }
      return 1;
    }
  } catch (error) {
    console.error("legacy_unpaid_zero_amount_revalidation_failed", String(error));
  }
  return 0;
}

async function safeErrorLog(db: any, jobId: string, rowId: string, errorType: string, errorMessage: string) {
  try { await db.from("sync_error_logs").insert({ job_id: jobId, record_identifier: rowId, error_type: errorType, error_message: errorMessage.slice(0, 2000) }); } catch (_) {}
}

// === Cooldown baris yang sudah pasti ditolak validasi =====================
// Menghindari inquiry sia-sia: baris consolidated/unparsed/mismatch/amount-unavailable
// tidak ditanya ulang sebelum jendela cooldown (dari audit terakhir) berakhir.
// Hanya seleksi yang berubah; klasifikasi dan jalur tulis tetap sama.
function rowInquiryIdpel(row: any): string {
  const customer = Array.isArray(row?.customers) ? row.customers[0] : row?.customers;
  return String(customer?.id_pelanggan ?? row?.id_pelanggan ?? row?.idpel ?? "").trim();
}

function rejectCooldownOverrideMs(): number | null {
  const raw = Number(Deno.env.get("PLN_REJECT_COOLDOWN_MS") ?? NaN);
  return Number.isFinite(raw) && raw > 0 ? Math.floor(raw) : null;
}

async function filterInquiryCooldown<T extends Record<string, any>>(
  db: any,
  period: string,
  rows: T[],
  options: { rescheduleRetry?: boolean } = {},
): Promise<{ rows: T[]; skipped: number; rescheduled: number }> {
  if (!rows.length) return { rows, skipped: 0, rescheduled: 0 };
  const idpels = [...new Set(rows.map(rowInquiryIdpel).filter(Boolean))];
  if (!idpels.length) return { rows, skipped: 0, rescheduled: 0 };

  // Chunk the IDPEL list: PostgREST rejects long `in.(...)` URLs with HTTP 400.
  const cooldowns = new Map<string, { until: number; reason: string }>();
  const nowMs = Date.now();
  const overrideMs = rejectCooldownOverrideMs();
  const AUDIT_LOOKUP_CHUNK = 100;
  for (let offset = 0; offset < idpels.length; offset += AUDIT_LOOKUP_CHUNK) {
    const slice = idpels.slice(offset, offset + AUDIT_LOOKUP_CHUNK);
    const auditQ = await db.from("pitu_inquiry_audit")
      .select("idpel,validation_status,provider_reason,last_queried_at,provider_http_status")
      .eq("period", period)
      .in("idpel", slice);
    if (auditQ.error) throw new Error("inquiry_cooldown_lookup_failed:" + auditQ.error.message);
    for (const [idpel, state] of cooldownStateFromAudits(auditQ.data || [], nowMs, overrideMs)) {
      cooldowns.set(idpel, state);
    }
  }
  if (!cooldowns.size) return { rows, skipped: 0, rescheduled: 0 };

  const kept: T[] = [];
  const retryUpdates: Array<{ id: string; until: string; reason: string }> = [];
  for (const row of rows) {
    const state = cooldowns.get(rowInquiryIdpel(row));
    if (!state) { kept.push(row); continue; }
    if (options.rescheduleRetry && row?._retry_id) {
      retryUpdates.push({
        id: String(row._retry_id),
        until: new Date(state.until).toISOString(),
        reason: state.reason,
      });
    }
  }

  let rescheduled = 0;
  for (const update of retryUpdates) {
    const upd = await db.from("pitu_sync_retry_queue")
      .update({
        next_retry_at: update.until,
        last_error_type: update.reason,
        updated_at: new Date().toISOString(),
      })
      .eq("id", update.id);
    if (!upd.error) rescheduled++;
  }

  const skipped = rows.length - kept.length;
  if (skipped > 0) {
    console.log("inquiry_cooldown_skipped", JSON.stringify({
      period,
      skipped,
      rescheduled,
      reasons: [...cooldowns.values()].map((x) => x.reason).slice(0, 10),
    }));
  }
  return { rows: kept, skipped, rescheduled };
}

async function enqueueBillingRetry(db: any, row: any, period: string, jobId: string, idpel: string, errorType: string, errorMessage: string) {
  if (!row?.id) return;
  // Do not create retry state outside the pinned period. This prevents old
  // 202610 (or legacy) processing from rebuilding the obsolete queue.
  if (!isRetryQueuePeriod(period)) return;
  const retryId = row?._retry_id || null;
  let existing: any = null;
  if (retryId) {
    existing = { data: { id: retryId, attempt_count: Number(row?._retry_attempt_count || 0), status: "PROCESSING" } };
  } else {
    const q = await db.from("pitu_sync_retry_queue")
      .select("id,attempt_count,status")
      .eq("period", period)
      .eq("billing_id", row.id)
      .maybeSingle();
    if (!q.error) existing = q;
  }
  const prevAttempt = existing?.data?.status === "DONE" ? 0 : Number(existing?.data?.attempt_count || 0);
  const nextAttempt = prevAttempt + 1;
  const policy = providerErrorPolicy(errorType);
  const isProvider400 = errorType.includes("PROVIDER_HTTP_400");
  const isolated400 = period === "202609" && ISOLATED_PROVIDER_400_IDPELS.includes(String(idpel));
  const maxAttempts = policy?.maxAttempts ?? RETRY_MAX_ATTEMPTS;
  const dead = policy?.terminal === true
    ? true
    : (isolated400 ? nextAttempt >= RETRY_MAX_ATTEMPTS : (isProvider400 ? nextAttempt >= 3 : nextAttempt >= maxAttempts));
  const delaySeconds = policy
    ? providerRetryDelaySeconds(policy, nextAttempt)
    : isProvider400
      ? 1800
      : Math.min(1800, Math.max(60, 60 * Math.pow(2, nextAttempt - 1)));
  const queued = await db.from("pitu_sync_retry_queue").upsert({
    billing_id: row.id,
    customer_id: row.customer_id,
    idpel,
    biller_id: row.biller_id,
    period,
    status: dead ? "DEAD" : "PENDING",
    attempt_count: nextAttempt,
    next_retry_at: new Date(Date.now() + delaySeconds * 1000).toISOString(),
    last_attempt_at: new Date().toISOString(),
    locked_at: null,
    last_error_type: errorType,
    last_error_message: errorMessage.slice(0, 2000),
    source_job_id: jobId,
    updated_at: new Date().toISOString()
  }, { onConflict: "period,billing_id" });
  if (queued.error) throw new Error("pitu_retry_queue_upsert_failed:" + queued.error.message);
}



// Serializes updates to a single per-biller JSON retry document so simultaneous
// row workers cannot overwrite one another's failed_idpels entries.
let missingRetryStateMutationTail: Promise<void> = Promise.resolve();
async function withMissingRetryStateMutation<T>(work: () => Promise<T>): Promise<T> {
  let release!: () => void;
  const previous = missingRetryStateMutationTail;
  missingRetryStateMutationTail = new Promise<void>((resolve) => { release = resolve; });
  await previous;
  try { return await work(); }
  finally { release(); }
}

async function upsertMissingRetryState(
  db: any, period: string, billerId: string, idpel: string, errorType: string,
  retryable: boolean, baseDelaySeconds = 120,
  options: { maxAttempts?: number; maxDelaySeconds?: number } = {}
) {
  return await withMissingRetryStateMutation(async () => {
    const key = "pitu_missing_retry_" + String(billerId || "").replace(/[^A-Za-z0-9_]/g, "_");
    const q = await db.from("system_configuration").select("config_value").eq("config_key", key).maybeSingle();
    if (q.error) throw new Error("missing_retry_state_lookup_failed:" + q.error.message);
    const state = (q.data?.config_value?.failed_idpels && typeof q.data.config_value.failed_idpels === "object")
      ? { ...q.data.config_value.failed_idpels } : {};
    const prior = state[String(idpel)] || {};
    const samePeriodAttempt = String(prior.period || "") === period ? Number(prior.attempt_count || 0) : 0;
    const attempt = samePeriodAttempt + 1;
    const maxAttempts = options.maxAttempts ?? MISSING_BILLING_MAX_ATTEMPTS;
    const maxDelaySeconds = options.maxDelaySeconds ?? 1800;
    const terminal = !retryable || attempt >= maxAttempts;
    const now = new Date().toISOString();
    const delaySeconds = retryable
      ? Math.min(maxDelaySeconds, Math.max(baseDelaySeconds, baseDelaySeconds * Math.pow(2, attempt - 1)))
      : 0;
    state[String(idpel)] = {
      period,
      attempt_count: attempt,
      next_retry_at: terminal ? null : new Date(Date.now() + delaySeconds * 1000).toISOString(),
      last_error: errorType,
      terminal,
      terminal_at: terminal ? now : null,
      updated_at: now
    };
    const write = await db.from("system_configuration").upsert({
      config_key: key,
      config_value: { failed_idpels: state, updated_at: now },
      description: "Retry and terminal outcome state for priority missing-billing inquiries.",
      is_active: true,
      updated_at: now
    }, { onConflict: "config_key" });
    if (write.error) throw new Error("missing_retry_state_write_failed:" + write.error.message);
    return { attempt, terminal, next_retry_at: state[String(idpel)].next_retry_at };
  });
}

async function clearMissingRetryState(db: any, billerId: string, idpel: string) {
  return await withMissingRetryStateMutation(async () => {
    const key = "pitu_missing_retry_" + String(billerId || "").replace(/[^A-Za-z0-9_]/g, "_");
    const q = await db.from("system_configuration").select("config_value").eq("config_key", key).maybeSingle();
    if (q.error) throw new Error("missing_retry_state_clear_lookup_failed:" + q.error.message);
    if (!q.data?.config_value?.failed_idpels || typeof q.data.config_value.failed_idpels !== "object") return;
    const state = { ...q.data.config_value.failed_idpels };
    delete state[String(idpel)];
    const now = new Date().toISOString();
    const write = await db.from("system_configuration").upsert({
      config_key: key,
      config_value: { failed_idpels: state, updated_at: now },
      description: "Retry and terminal outcome state for priority missing-billing inquiries.",
      is_active: true,
      updated_at: now
    }, { onConflict: "config_key" });
    if (write.error) throw new Error("missing_retry_state_clear_write_failed:" + write.error.message);
  });
}

type DeadQueueSweepResult = {
  paid_closed: number;
  requeued: number;
};

async function deadRequeueProviderHealth(db: any): Promise<{ healthy: boolean; reason: string }> {
  if (providerCircuitOpenUntil > Date.now()) {
    return { healthy: false, reason: "CIRCUIT_OPEN" };
  }
  if (consecutiveProviderFailures >= CIRCUIT_FAILURE_THRESHOLD) {
    return { healthy: false, reason: "CONSECUTIVE_FAILURES" };
  }
  const lastJob = await db.from("sync_jobs")
    .select("metadata,completed_at")
    .eq("job_type", "PITU_PLN_STATUS")
    .in("status", ["COMPLETED", "COMPLETED_WITH_ERRORS"])
    .order("completed_at", { ascending: false })
    .limit(1)
    .maybeSingle();
  if (lastJob.error) {
    console.error("dead_requeue_health_lookup_failed", JSON.stringify({ error: lastJob.error.message }));
    return { healthy: false, reason: "HEALTH_LOOKUP_FAILED" };
  }
  return providerHealthFromJobMetadata(lastJob.data?.metadata, lastJob.data?.completed_at, Date.now());
}

async function sweepDeadRetryQueue(db: any, opts: {
  period: string;
  requeueEnabled: boolean;
}): Promise<DeadQueueSweepResult> {
  const { data, error } = await db.rpc("sweep_dead_retry_queue", {
    p_period: opts.period,
    p_paid_limit: DEAD_PAID_SWEEP_LIMIT,
    p_requeue_limit: DEAD_TRANSIENT_REQUEUE_LIMIT,
    p_max_auto_requeue: DEAD_TRANSIENT_REQUEUE_MAX,
    p_min_age_minutes: DEAD_TRANSIENT_REQUEUE_MIN_AGE_MINUTES,
    p_spread_seconds: DEAD_TRANSIENT_REQUEUE_SPREAD_SECONDS,
    p_requeue_enabled: opts.requeueEnabled,
    p_error_types: [...TRANSIENT_DEAD_ERROR_TYPES],
  });
  if (error) throw new Error("dead_retry_sweep_rpc_failed:" + error.message);
  const payload = Array.isArray(data) ? data[0] : data;
  return {
    paid_closed: Number(payload?.paid_closed ?? 0),
    requeued: Number(payload?.requeued ?? 0),
  };
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  // === Lane per-ULP (2026-11-16): body diparse di awal agar kunci PITU dapat dipilih per-lane.
  // Lane dikirim via body.ulp ("53517"); tanpa ulp = lane default Sumedang Kota (53511), perilaku lama.
  let body: any = {};
  try { body = await req.json(); } catch {}
  const laneUlp = /^\d{5}$/.test(String(body.ulp ?? "").trim()) ? String(body.ulp).trim() : null;
  const pituKey = laneUlp
    ? (Deno.env.get("PITU_API_KEY_" + laneUlp) || Deno.env.get("PITU_API_KEY") || "")
    : (Deno.env.get("PITU_API_KEY") || "");
  if (!pituKey) return json({ error: "PITU_API_KEY_NOT_CONFIGURED" }, 503);
  if (!authorized(req, pituKey)) return json({ error: "unauthorized" }, 401);
  if (selectedInquiryProvider() === "PITUCODE" && isPituMaintenanceWindowJakarta()) {
    return json({ success: true, maintenance: true, reason: "PituCode daily maintenance window", window: "23:45-00:30 Asia/Jakarta" }, 200);
  }
  // Temporary non-destructive recovery pause to let the Free/Nano instance shed I/O pressure.
  const RECOVERY_PAUSE_UNTIL = Date.parse("2026-09-19T06:08:00Z");
  if (Date.now() < RECOVERY_PAUSE_UNTIL) {
    return json({ success: true, maintenance: true, reason: "db_performance_recovery", resume_at: new Date(RECOVERY_PAUSE_UNTIL).toISOString() });
  }
  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const serviceRole = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!supabaseUrl || !serviceRole) return json({ error: "SUPABASE_ENV_NOT_CONFIGURED" }, 503);
  const dbFetch = async (input: RequestInfo | URL, init: RequestInit = {}) => {
    const method = String(init.method || (input instanceof Request ? input.method : "GET")).toUpperCase();
    const retryReadOnly = method === "GET" || method === "HEAD";
    let path = "unknown";
    try {
      const rawUrl = input instanceof Request ? input.url : String(input);
      path = new URL(rawUrl).pathname;
    } catch (_) {}
    const maxAttempts = retryReadOnly ? 2 : 1;
    for (let attempt = 1; attempt <= maxAttempts; attempt++) {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort("db_request_timeout"), DB_REQUEST_TIMEOUT_MS);
      try {
        return await fetch(input, { ...init, signal: controller.signal });
      } catch (error) {
        const detail = error instanceof Error ? error.name + ":" + error.message : String(error);
        console.error("db_fetch_failed", JSON.stringify({
          method, path, attempt, max_attempts: maxAttempts,
          timeout_ms: DB_REQUEST_TIMEOUT_MS,
          timed_out: controller.signal.aborted,
          error: detail
        }));
        if (attempt >= maxAttempts) {
          throw new Error("DB_FETCH_FAILED method=" + method + " path=" + path +
            " timed_out=" + String(controller.signal.aborted) + " cause=" + detail);
        }
        await sleep(300);
      } finally {
        clearTimeout(timer);
      }
    }
    throw new Error("DB_FETCH_FAILED method=" + method + " path=" + path);
  };
  const db = createClient(supabaseUrl, serviceRole, {
    auth: { autoRefreshToken: false, persistSession: false },
    global: { fetch: dbFetch }
  });
  pacerDb = db;
  // body sudah diparse di awal handler (untuk seleksi kunci per-lane).
  currentJobDeadlineAt = Date.now() + MAX_JOB_RUNTIME_MS - JOB_DEADLINE_RESERVE_MS;
  if (body.debug_customer_number) {
    const idpel = String(body.debug_customer_number).trim();
    const resp = await inquiry(idpel, pituKey, String(body.period || ""));
    const cls = classify(resp);
    return json({ provider: resp.provider ?? configuredProviderLabel(), customer_number: idpel, http_status: resp.http_status, classification: cls, response: resp.data, timeout: Boolean(resp.timeout), attempts: resp.attempts ?? 1 });
  }
  // Reset request metrics for every sync invocation. These objects are module-scoped
  // in Deno, so without this reset one old 429/timeout contaminates every later batch,
  // permanently shrinking adaptive batch sizes even after clean successes.
  providerOutcomeCounts.success = 0;
  providerOutcomeCounts.timeout = 0;
  providerOutcomeCounts.http429 = 0;
  providerOutcomeCounts.http5xx = 0;
  providerOutcomeCounts.otherError = 0;
  providerMaxInFlight = 0;
  consecutiveProviderFailures = 0;
  successesSinceIncrease = 0;
  providerThrottleEvents = 0;
  providerCircuitOpenUntil = 0;
  nextProviderRequestAt = 0;
  globalPacerFallbacks = 0;
  providerPauseEvent = null;
  // Provider-dependent pause events are recorded below per request; resetting here
  // ensures a previous invocation cannot leak its DigiPro alert into this job.
  const period = /^\d{6}$/.test(body.period || "") ? body.period : new Date().toISOString().slice(0, 7).replace("-", "");
  let limit = Math.min(Math.max(Number(body.max_records) || DEFAULT_LIMIT, 1), DEFAULT_LIMIT);

  if (body.standmeter_only === true) {
    const sm = await processStandMeterQueue(db, pituKey, Math.min(limit, 20));
    return json({ success: true, mode: "STANDMETER_ONLY", ...sm });
  }
  let requestedBiller = body.biller_username ? String(body.biller_username).trim() : null;
  const retryOnly = body.retry_only === true;
  const historicalUnpaidOnly = body.historical_unpaid_only === true;
  const missingOnly = body.missing_only === true;
  // === Seleksi lane: daftar prioritas & kursor round-robin per-ULP (53517 punya list sendiri).
  const priorityUsernames = laneUlp === "53517" ? PRIORITY_53517_LIST : PRIORITY_53511_BASE;
  const rrStateKey = laneUlp === "53517" ? "pitu_round_robin_state_53517" : "pitu_round_robin_state";
  let backpressureActive = false;
  let pendingDueCount = 0;
  let deadSweepResult = {
    paid_closed: 0,
    requeued: 0,
    requeue_enabled: false,
    requeue_health: "DISABLED",
    error: null as string | null,
  };

  // Retry lane is intentionally pinned to the active consolidated-safe period.
  // Older PENDING rows (notably 202610) must never be pulled back into service.
  if (retryOnly && !isRetryQueuePeriod(period)) {
    return json({ error: "retry_period_not_allowed", allowed_period: RETRY_QUEUE_PERIOD }, 400);
  }

  try {
    const stateQ = await db.from("system_configuration")
      .select("config_value")
      .eq("config_key", providerAdaptiveStateKey())
      .maybeSingle();
    const state = stateQ.data?.config_value && typeof stateQ.data.config_value === "object" ? stateQ.data.config_value : {};
    const persisted = Number(state?.concurrency_ceiling);
    if (Number.isFinite(persisted)) adaptiveConcurrency = Math.max(MIN_CONCURRENCY, Math.min(MAX_CONCURRENCY, Math.floor(persisted)));
    const persistedBatch = Number(state?.batch_limit);
    if (!requestedBiller && !retryOnly && Number.isFinite(persistedBatch)) {
      limit = Math.min(limit, Math.max(SAFE_BATCH_MIN, Math.min(DEFAULT_LIMIT, Math.floor(persistedBatch))));
    }
    const persistedGap = Number(state?.request_gap_ms);
    if (Number.isFinite(persistedGap)) adaptiveRequestGapMs = Math.max(MIN_REQUEST_GAP_MS, Math.min(MAX_REQUEST_GAP_MS, Math.floor(persistedGap)));
    const cooldownUntil = Date.parse(String(state?.cooldown_until ?? ""));
    if (Number.isFinite(cooldownUntil) && cooldownUntil > Date.now()) providerCircuitOpenUntil = cooldownUntil;
    const persistedPause = state?.provider_pause;
    if (selectedInquiryProvider() === "DIGIPRO" && persistedPause && typeof persistedPause === "object") {
      const pauseUntil = Date.parse(String((persistedPause as any).pause_until ?? ""));
      if (Number.isFinite(pauseUntil) && pauseUntil > Date.now()) {
        providerPauseEvent = persistedPause as ProviderPauseEvent;
        providerCircuitOpenUntil = Math.max(providerCircuitOpenUntil, pauseUntil);
      }
    }
    const pendingQ = isRetryQueuePeriod(period)
      ? await db.from("pitu_sync_retry_queue").select("id", { count: "exact", head: true }).eq("period", RETRY_QUEUE_PERIOD).eq("status", "PENDING").lte("next_retry_at", new Date().toISOString())
      : null;
    pendingDueCount = Number(pendingQ?.count || 0);
    // Retry queue depth alone must not throttle primary priority inquiries.
    // Provider-side protection remains enabled via adaptive outcome handling and circuit breaker.
    backpressureActive = false;
    limit = Math.min(limit, SAFE_BATCH_MAX);
  } catch (_) {}
  // Cooldown persisten (hanya dari degradasi transport nyata) dihormati tanpa
  // membuat sync_jobs kosong berstatus error; invocation dilewati dengan rapi.
  if (providerCircuitOpenUntil > Date.now() + 200) {
    return json({
      success: true,
      skipped: true,
      reason: "provider_cooldown",
      provider: configuredProviderLabel(),
      provider_mode: providerModeLabel(),
      provider_pause: providerPauseEvent,
      cooldown_until: new Date(providerCircuitOpenUntil).toISOString(),
      ulp: laneUlp
    });
  }
  // Sapuan DEAD hanya di lane 53511 (termasuk saat cron mengirim ulp=53511);
  // lane 53517 tidak menduplikasi. RPC menutup billing PAID lebih dulu,
  // lalu requeue transien hanya bila sehat.
  if ((!laneUlp || laneUlp === "53511") && isRetryQueuePeriod(period) &&
      (DEAD_PAID_SWEEP_ENABLED || DEAD_TRANSIENT_REQUEUE_ENABLED)) {
    try {
      const health = DEAD_TRANSIENT_REQUEUE_ENABLED
        ? await deadRequeueProviderHealth(db)
        : { healthy: false, reason: "DISABLED" };
      const requeueEnabled = DEAD_TRANSIENT_REQUEUE_ENABLED && health.healthy;
      const swept = await sweepDeadRetryQueue(db, { period, requeueEnabled });
      deadSweepResult = {
        ...swept,
        requeue_enabled: requeueEnabled,
        requeue_health: health.reason,
        error: null,
      };
      if (swept.paid_closed > 0 || swept.requeued > 0) {
        console.log("dead_retry_sweep", JSON.stringify({
          period,
          paid_closed: swept.paid_closed,
          requeued: swept.requeued,
          requeue_health: health.reason,
        }));
      }
    } catch (error) {
      deadSweepResult.error = error instanceof Error ? error.message : String(error);
      console.error("dead_retry_sweep_failed", JSON.stringify({
        period,
        error: deadSweepResult.error,
      }));
    }
  }
  if (requestedBiller && PRIORITY_ONLY && !priorityUsernames.includes(requestedBiller)) return json({ error: "biller_not_in_priority_mode", priority_usernames: priorityUsernames }, 403);

  // September catch-up routing: the external cron currently supplies a biller
  // selected by backlog size, which can starve other usernames. Re-route inside
  // the engine so unresolved ERROR retries get first priority and then due
  // retries are served fairly from the persistent cursor.
  // Legacy September routing only runs if September is the pinned retry period.
  // With RETRY_QUEUE_PERIOD=202611 this block is intentionally inactive.
  if (period === "202609" && requestedBiller && !retryOnly && isRetryQueuePeriod(period)) {
    const staleRetryCutoff = new Date(Date.now() - RETRY_STALE_MINUTES * 60_000).toISOString();
    await db.from("pitu_sync_retry_queue")
      .update({ status: "PENDING", locked_at: null, updated_at: new Date().toISOString() })
      .eq("period", "202609")
      .eq("status", "PROCESSING")
      .lt("locked_at", staleRetryCutoff);

    const nowIso = new Date().toISOString();
    const dueRetry = await db.from("pitu_sync_retry_queue")
      .select("biller_id,idpel,next_retry_at,attempt_count")
      .eq("period", "202609")
      .eq("status", "PENDING")
      .lte("next_retry_at", nowIso)
      .order("next_retry_at", { ascending: true })
      .limit(5000);
    if (dueRetry.error) return json({ error: "september_global_retry_lookup_failed", detail: dueRetry.error.message }, 500);

    const retryCounts: Record<string, number> = {};
    for (const r of (dueRetry.data || [])) {
      const u = String(r?.biller_id ?? "").trim();
      if (u) retryCounts[u] = (retryCounts[u] || 0) + 1;
    }

    // Determine the latest audit state for each IDPEL and prioritize billers
    // that currently contain genuine ERROR results.
    const auditQ = await db.from("pitu_inquiry_audit")
      .select("idpel,biller_id,validation_status,last_queried_at")
      .eq("period", "202609")
      .order("last_queried_at", { ascending: false })
      .limit(5000);
    if (auditQ.error) return json({ error: "september_error_audit_lookup_failed", detail: auditQ.error.message }, 500);

    const latestAudit = new Map<string, any>();
    for (const a of (auditQ.data || [])) {
      const idpel = String(a?.idpel ?? "").trim();
      if (idpel && !latestAudit.has(idpel)) latestAudit.set(idpel, a);
    }

    const errorCounts: Record<string, number> = {};
    for (const r of (dueRetry.data || [])) {
      const a = latestAudit.get(String(r?.idpel ?? ""));
      if (a?.validation_status === "ERROR") {
        const u = String(r?.biller_id ?? "").trim();
        if (u) errorCounts[u] = (errorCounts[u] || 0) + 1;
      }
    }

    let targetUser: string | null = null;

    const errorUsers = Object.keys(errorCounts).filter(u => priorityUsernames.includes(u));
    if (errorUsers.length) {
      errorUsers.sort((a,b) => (errorCounts[b] - errorCounts[a]) || a.localeCompare(b));
      targetUser = errorUsers[0];
    }

    if (!targetUser) {
      const stateRow = await db.from("system_configuration")
        .select("config_value")
        .eq("config_key", rrStateKey)
        .maybeSingle();
      const rawState = stateRow.data?.config_value && typeof stateRow.data.config_value === "object"
        ? stateRow.data.config_value : {};
      let startIndex = Number(rawState.next_index);
      if (!Number.isInteger(startIndex) || startIndex < 0 || startIndex >= priorityUsernames.length) startIndex = 0;

      for (let offset = 0; offset < priorityUsernames.length; offset++) {
        const idx = (startIndex + offset) % priorityUsernames.length;
        const candidate = priorityUsernames[idx];
        if ((retryCounts[candidate] || 0) > 0) {
          targetUser = candidate;
          const nextIndex = (idx + 1) % priorityUsernames.length;
          await db.from("system_configuration")
            .upsert({
              config_key: rrStateKey,
              config_value: {
                next_index: nextIndex,
                last_username: candidate,
                slots_advanced: Number(rawState.slots_advanced || 0) + 1,
                active_period: "202609",
                routing_reason: "SEPTEMBER_DUE_RETRY_FAIRNESS",
                updated_at: new Date().toISOString()
              },
              description: `Persistent fair cursor for ${configuredProviderLabel()} Round Robin across priority usernames.`,
              is_active: true,
              updated_at: new Date().toISOString()
            }, { onConflict: "config_key" });
          break;
        }
      }
    }

    if (targetUser && targetUser !== requestedBiller) {
      requestedBiller = targetUser;
    }
  }

  const staleCutoffMs = Date.now() - STALE_JOB_MINUTES * 60_000;
  const runningCandidates = await db.from("sync_jobs")
    .select("id,started_at,metadata")
    .eq("job_type", "PITU_PLN_STATUS")
    .eq("status", "RUNNING")
    .limit(50);
  if (runningCandidates.error) return json({ error: "stale_cleanup_check_failed", detail: runningCandidates.error.message }, 500);
  // === Lane: kumpulkan id job yang direset stale agar tidak dihitung sebagai RUNNING aktif.
  const resetLaneJobIds = new Set<string>();
  for (const candidate of (runningCandidates.data || [])) {
    const meta = (candidate.metadata && typeof candidate.metadata === "object") ? candidate.metadata : {};
    const heartbeatRaw = String(meta?.last_heartbeat_at ?? "").trim();
    const referenceMs = heartbeatRaw ? Date.parse(heartbeatRaw) : Date.parse(String(candidate.started_at ?? ""));
    if (!Number.isFinite(referenceMs) || referenceMs >= staleCutoffMs) continue;
    const resetAt = new Date().toISOString();
    await db.from("sync_jobs")
      .update({
        status: "FAILED",
        completed_at: resetAt,
        error_count: 1,
        metadata: {
          ...meta,
          provider: (meta as any)?.provider ?? configuredProviderLabel(),
          mode: "DIRECT_BILLING_STATUS",
          stale_run_cleanup: "preflight_auto_reset",
          reset_at: resetAt,
          stale_reference: heartbeatRaw ? "last_heartbeat_at" : "started_at",
          concurrency: MAX_CONCURRENCY,
          request_timeout_ms: providerRequestTimeoutMs(),
          max_job_runtime_ms: MAX_JOB_RUNTIME_MS
        }
      })
      .eq("id", candidate.id)
      .eq("status", "RUNNING");
    resetLaneJobIds.add(String(candidate.id));
  }

  // === Gate RUNNING per-lane (metadata.ulp; kosong/null = 53511) —
  // sinkron dengan COALESCE(metadata->>'ulp','53511') di cron scheduler.
  const activeLane = laneUlp ?? "53511";
  const laneOfRunning = (meta: any): string => {
    const v = (meta && typeof meta === "object") ? String((meta as any).ulp ?? "").trim() : "";
    return /^\d{5}$/.test(v) ? v : "53511";
  };
  const runningSameLane = (runningCandidates.data || [])
    .filter((c: any) => !resetLaneJobIds.has(String(c.id)))
    .some((c: any) => laneOfRunning(c.metadata) === activeLane);
  if (runningSameLane) return json({ success: true, skipped: true, reason: "already_running", lane: activeLane });

  const created = await db.from("sync_jobs").insert({ job_type: "PITU_PLN_STATUS", source: configuredProviderLabel(), status: "RUNNING", started_at: new Date().toISOString(), period, scope: requestedBiller ? `BILLER:${requestedBiller}` : (laneUlp ? `ULP:${laneUlp}` : "SYSTEM_PRIORITY_ONLY"), metadata: { provider: configuredProviderLabel(), provider_mode: providerModeLabel(), mode: "DIRECT_BILLING_STATUS", admin_policy: "PRESERVE_BILLER_DATABASE", concurrency: MAX_CONCURRENCY, limit, request_timeout_ms: providerRequestTimeoutMs(), adaptive_rate_control: "CIRCUIT_BREAKER_BACKPRESSURE", biller_username: requestedBiller, priority_only: PRIORITY_ONLY, priority_usernames: priorityUsernames, priority_status_filter: "UNPAID", priority_max_per_batch: PRIORITY_MAX_PER_BATCH, retry_only: retryOnly, ulp: laneUlp } }).select("id").single();
  if (created.error) return json({ error: "job_create_failed", detail: created.error.message }, 500);
  const jobId = created.data.id;
  const jobStartedAt = Date.now();
  currentJobDeadlineAt = jobStartedAt + MAX_JOB_RUNTIME_MS - JOB_DEADLINE_RESERVE_MS;
  resetProviderUsage();
  let processed = 0, updated = 0, paid = 0, unpaid = 0, errors = 0, noBill = 0, retry429 = 0, timeouts = 0;
  let cooldownSkipped = 0;
  // Fase job untuk audit performa: seleksi kandidat, waktu tunggu provider, finalize.
  let selectionMs = 0, providerElapsedMs = 0, finalizeMs = 0;
  let nonPrioritySkipped = 0;
  let versionConflicts = 0;
  let carryCloseDeferredCount = 0;
  let revalidatedImports = 0, createdMissingBillings = 0, paidNominalRecoveryCandidates = 0;
  let budgetExceeded = false;
  const heartbeatMetadata = {
    provider: configuredProviderLabel(),
    provider_mode: providerModeLabel(),
    mode: "DIRECT_BILLING_STATUS",
    admin_policy: "PRESERVE_BILLER_DATABASE",
    concurrency: MAX_CONCURRENCY,
    limit,
    request_timeout_ms: providerRequestTimeoutMs(),
    adaptive_rate_control: "CIRCUIT_BREAKER_BACKPRESSURE",
    biller_username: requestedBiller,
    priority_only: PRIORITY_ONLY,
    priority_usernames: priorityUsernames,
    priority_status_filter: "UNPAID",
    priority_max_per_batch: PRIORITY_MAX_PER_BATCH,
    retry_only: retryOnly,
    ulp: laneUlp,
    max_job_runtime_ms: MAX_JOB_RUNTIME_MS,
    max_concurrency: MAX_CONCURRENCY,
    initial_concurrency: INITIAL_CONCURRENCY,
    adaptive_concurrency: adaptiveConcurrency
  };
  let heartbeatTimer: ReturnType<typeof setInterval> | undefined;
  let roundRobinNextUsername: string | null = requestedBiller;
  let roundRobinCycleStartedAt: string | null = null;
  let roundRobinStartIndex = 0; // actual index into the full username list
  let roundRobinUsernameCycleStartedAt: string | null = null;
  let roundRobinScheduleIndex = 0; // retained for state compatibility; rotation is strictly one username at a time
  let roundRobinRestCursor = 8; // rotates through the remaining 13 users
  let weightedPriorityActive = false;
  let roundRobinDistribution: Record<string, number> = {};
  const heartbeat = async () => {
    try {
      const hb = await db.from("sync_jobs")
        .update({ metadata: { ...heartbeatMetadata, provider: effectiveProviderLabel(), provider_mode: providerModeLabel(), provider_breakdown: providerBreakdown(), provider_pause: providerPauseEvent, last_heartbeat_at: new Date().toISOString() } })
        .eq("id", jobId)
        .eq("status", "RUNNING");
      if (hb.error) {
        console.error("sync_job_heartbeat_failed", JSON.stringify({
          job_id: jobId, error: hb.error.message || String(hb.error)
        }));
      }
    } catch (error) {
      console.error("sync_job_heartbeat_exception", JSON.stringify({
        job_id: jobId,
        error: error instanceof Error ? error.name + ":" + error.message : String(error)
      }));
    }
  };
  await heartbeat();
  heartbeatTimer = setInterval(() => { void heartbeat(); }, HEARTBEAT_MS);
  try {
    let rows: any[] = [];
    let candidateCount = 0;
    let importRevalidationCandidates = 0;
    let missingBillingCandidates = 0;
    let paidNominalBackfilled = 0;
    paidNominalBackfilled = await recoverPaidNoAmountFromLocalSources(db, period);
    // Keep non-critical historical zero-nominal revalidation off the hot cursor path.
    // It can be invoked explicitly with revalidate_legacy_unpaid_zero=true after DB health is stable.
    const legacyUnpaidNominalBackfilled = body.revalidate_legacy_unpaid_zero === true
      ? await revalidateLegacyUnpaidZeroAmounts(db, period, pituKey)
      : 0;
    const selectionPhaseStartedAt = Date.now();

    if (!requestedBiller && PRIORITY_ONLY) {
      const stateRow = await db.from("system_configuration")
        .select("config_value")
        .eq("config_key", rrStateKey)
        .maybeSingle();
      if (stateRow.error) throw new Error("round_robin_state_lookup_failed:" + stateRow.error.message);

      const rawState = stateRow.data?.config_value && typeof stateRow.data.config_value === "object"
        ? stateRow.data.config_value : {};
      const cursorPeriodMatches = String(rawState.active_period ?? "") === period;
      const storedIndex = Number(rawState.next_index);
      const storedRestIndex = Number(rawState.remainder_next_index);
      // Strict sequential mode: never rotate to another username merely because a batch ended.
      weightedPriorityActive = false;
      roundRobinRestCursor = cursorPeriodMatches
        && Number.isInteger(storedRestIndex)
        && storedRestIndex >= 8
        && storedRestIndex < priorityUsernames.length
        ? storedRestIndex : 8;
      if (weightedPriorityActive) {
        roundRobinScheduleIndex = cursorPeriodMatches
          && Number.isInteger(storedIndex)
          && storedIndex >= 0
          && storedIndex <= 8
          ? storedIndex : 0;
        roundRobinStartIndex = roundRobinScheduleIndex < 8
          ? roundRobinScheduleIndex
          : roundRobinRestCursor;
      } else {
        roundRobinStartIndex = cursorPeriodMatches
          && Number.isInteger(storedIndex)
          && storedIndex >= 0
          && storedIndex < priorityUsernames.length
          ? storedIndex : 0;
        roundRobinScheduleIndex = roundRobinStartIndex;
      }
      roundRobinCycleStartedAt = new Date().toISOString();
      const storedUsernameCycleAt = String(rawState.username_cycle_started_at ?? "");
      const storedUsernameCycleMs = Date.parse(storedUsernameCycleAt);
      const selectedUsername = priorityUsernames[roundRobinStartIndex];
      roundRobinUsernameCycleStartedAt =
        cursorPeriodMatches &&
        String(rawState.active_username ?? "") === selectedUsername &&
        Number.isFinite(storedUsernameCycleMs)
          ? storedUsernameCycleAt
          : new Date().toISOString();

      // Retry lane is pinned to RETRY_QUEUE_PERIOD. Do not recover PROCESSING
      // rows or pull PENDING rows from historical periods.
      let retryQueueRows: any[] = [];
      if (isRetryQueuePeriod(period)) {
        const staleRetryCutoff = new Date(Date.now() - RETRY_STALE_MINUTES * 60_000).toISOString();
        await db.from("pitu_sync_retry_queue")
          .update({ status: "PENDING", locked_at: null, updated_at: new Date().toISOString() })
          .eq("period", RETRY_QUEUE_PERIOD)
          .eq("status", "PROCESSING")
          .lt("locked_at", staleRetryCutoff);

        const retryQ = await db.from("pitu_sync_retry_queue")
          .select("id,billing_id,customer_id,idpel,biller_id,attempt_count,next_retry_at,status,period")
          .eq("period", RETRY_QUEUE_PERIOD)
          .eq("status", "PENDING")
          .lte("next_retry_at", new Date().toISOString())
          .order("next_retry_at", { ascending: true })
          .order("created_at", { ascending: true })
          .limit(Math.max(RETRY_RESERVE_PER_BATCH * priorityUsernames.length, DEFAULT_LIMIT * 2));
        if (retryQ.error) throw new Error("retry_queue_lookup_failed:" + retryQ.error.message);
        retryQueueRows = filterRetryQueueRowsByPeriod(retryQ.data || []);
      }
      const retryBillingIds = retryQueueRows.map((x:any)=>x.billing_id).filter(Boolean);
      const retryBillingMap = new Map<string, any>();
      if (retryBillingIds.length) {
        const rb = await db.from("billings")
          .select("id,customer_id,period,status,amount,admin_bank,synced_at,source,biller_id,ulp_id,rbm_code,external_reference,due_date,category,penalty,irisan_kind,version,customers!inner(id_pelanggan,status,biller_id,daya)")
          .in("id", retryBillingIds);
        if (rb.error) throw new Error("retry_billing_lookup_failed:" + rb.error.message);
        for (const r of (rb.data || [])) retryBillingMap.set(String(r.id), r);
      }

      const retryByUser: Record<string, any[]> = {};
      for (const q of retryQueueRows) {
        const billing = retryBillingMap.get(String(q.billing_id));
        if (!billing) continue;
        const customerData = Array.isArray(billing.customers) ? billing.customers[0] : billing.customers;
        if (String(customerData?.status ?? "") !== "ACTIVE") continue;
        retryByUser[q.biller_id] ||= [];
        retryByUser[q.biller_id].push({
          ...billing,
          customers: customerData,
          _candidate_type: billing.source === "IMPORT" ? "IMPORT_REVALIDATION" : "EXISTING_BILLING",
          _retry_id: q.id,
          _retry_attempt_count: Number(q.attempt_count || 0)
        });
      }

      // Cooldown sebelum retry queue: baris yang sudah pasti ditolak validasi
      // tidak menempati slot inquiry ulang; jadwal retry-nya didorong ke akhir cooldown.
      const retryPoolRows = Object.values(retryByUser).flat();
      if (retryPoolRows.length) {
        const retryCooldown = await filterInquiryCooldown(db, period, retryPoolRows, { rescheduleRetry: true });
        cooldownSkipped += retryCooldown.skipped;
        if (retryCooldown.skipped > 0) {
          const keep = new Set<any>(retryCooldown.rows);
          for (const key of Object.keys(retryByUser)) {
            const kept = retryByUser[key].filter((r: any) => keep.has(r));
            if (kept.length) retryByUser[key] = kept; else delete retryByUser[key];
          }
        }
      }

      // Block every billing that already has retry state from normal candidate
      // selection. This prevents DEAD/PROCESSING items from being hammered every
      // batch; PENDING items are handled only by the retry queue.
      // PostgREST memotong satu respons ke PGRST_DB_MAX_ROWS (1000), jadi `.limit(5000)`
      // diam-diam hanya mengembalikan 1.000 baris. 974 baris DEAD lolos ke pool normal
      // dan ditanya ulang tiap menit (attempt_count sampai >1.300). Ambil semua halaman
      // dengan urutan stabil sampai halaman terakhir pendek.
      const RETRY_BLOCKLIST_PAGE_SIZE = 1000;
      const retryBlockedIds = new Set<string>();
      const retryBlockedByBiller = new Map<string, number>();
      for (let from = 0; from <= 200_000; from += RETRY_BLOCKLIST_PAGE_SIZE) {
        const retryBlockedQ = await db.from("pitu_sync_retry_queue")
          .select("billing_id,status,biller_id")
          .eq("period", period)
          .in("status", ["PENDING", "PROCESSING", "DEAD"])
          .order("id", { ascending: true })
          .range(from, from + RETRY_BLOCKLIST_PAGE_SIZE - 1);
        if (retryBlockedQ.error) throw new Error("retry_blocklist_lookup_failed:" + retryBlockedQ.error.message);
        const page = retryBlockedQ.data || [];
        for (const row of page) {
          const billingId = String(row?.billing_id ?? "").trim();
          if (billingId) retryBlockedIds.add(billingId);
          const biller = String(row?.biller_id ?? "").trim();
          if (biller) retryBlockedByBiller.set(biller, (retryBlockedByBiller.get(biller) ?? 0) + 1);
        }
        if (page.length < RETRY_BLOCKLIST_PAGE_SIZE) break;
      }

      // FAIR INTERLEAVE MODE (per permintaan 2026-10-23):
      // SEMUA username prioritas mendapat antrean DI SETIAP BATCH. Bukan satu username
      // sampai habis: tiap batch mengambil kandidat UNPAID dari 21 username bergiliran
      // (round-robin berbasis kursor) dengan batas per user FAIR_MAX_PER_USER_PER_BATCH,
      // lalu kandidat diinterleave per user. Kursor tetap maju tiap batch sehingga urutan
      // awal bergeser antar batch (tidak ada username yang selalu dilayani pertama).
      const activeUsername = priorityUsernames[roundRobinStartIndex];

      const retryForActiveUser = retryByUser[activeUsername] || [];
      let retryPicked:any[] = [];
      if (backpressureActive || retryOnly) {
        // Drain lintas user (semua retry usaha sampai batas batch) — tetap fair, mulai dari kursor.
        const drain:any[] = [];
        for (let offset = 0; offset < priorityUsernames.length && drain.length < limit; offset++) {
          const username = priorityUsernames[(roundRobinStartIndex + offset) % priorityUsernames.length];
          for (const candidate of (retryByUser[username] || [])) {
            drain.push(candidate);
            if (drain.length >= limit) break;
          }
          if (drain.length >= limit) break;
        }
        retryPicked = drain;
      } else {
        // Batch normal: ikut ambil share retry SEADILah (interleave lintas user, satu-satu
        // per user per putaran) sampai RETRY_RESERVE_PER_BATCH terisi.
        const share = Math.min(RETRY_RESERVE_PER_BATCH, limit);
        for (let offset = 0; offset < priorityUsernames.length && retryPicked.length < share; offset++) {
          const username = priorityUsernames[(roundRobinStartIndex + offset) % priorityUsernames.length];
          for (const candidate of (retryByUser[username] || [])) {
            retryPicked.push(candidate);
            break; // SATU per user per putaran; putaran offset berikutnya jatah user lain dulu
          }
        }
      }

      // FAIR: satu query kecil PER USERNAME (baris UNPAID tertua, dijaga checkpoint
      // min-bit recheck) lalu INTERLEAVE satu baris per user per putaran sampai limit
      // batch — setiap username prioritas selalu dapat slot di setiap batch.
      candidateCount = 0;
      let normalRows: any[] = [];
      // Recheck window: baris yang baru saja diperiksa (synced_at baru) menunggu
      // window ini berlalu sebelum diperiksa ulang — proteksi ulang-uliak tanpa
      // menghilangkan ke segaran tiap batch.
      const FAIR_RECHECK_WINDOW_MS = 90_000;
      const recheckGuardIso = new Date(Date.now() - FAIR_RECHECK_WINDOW_MS).toISOString();
      if (!retryOnly && !backpressureActive) {
        const perUserLimit = Math.max(1, Math.min(FAIR_MAX_PER_USER_PER_BATCH, limit));
        // Retry-blocked rows are removed AFTER the query. Fetch only a bounded
        // overscan per biller (old code could pull 50 rows per user = ~1.2k rows
        // per job for 25 billers just to fill 32 slots).
        const perUser = new Map<string, any[]>();
        const usernamesInOrder = Array.from(
          { length: priorityUsernames.length },
          (_, i) => priorityUsernames[(roundRobinStartIndex + i) % priorityUsernames.length],
        );
        const candidateSlots: Array<{ username: string; mapped: any[]; count: number } | null> =
          new Array(usernamesInOrder.length).fill(null);
        let queryCursor = 0;
        const candidateRunner = async () => {
          while (true) {
            const slot = queryCursor++;
            if (slot >= usernamesInOrder.length) return;
            if (Date.now() >= currentJobDeadlineAt) { budgetExceeded = true; return; }
            const username = usernamesInOrder[slot];
            const blockedForUser = retryBlockedByBiller.get(username) ?? 0;
            const perUserFetchLimit = Math.min(
              50,
              perUserLimit + Math.min(blockedForUser + 2, CANDIDATE_FETCH_OVERSCAN),
            );
            let userQuery = db.from("billings")
              .select("id,customer_id,period,status,amount,admin_bank,synced_at,source,biller_id,ulp_id,rbm_code,external_reference,due_date,category,penalty,irisan_kind,version,customers!inner(id_pelanggan,status,biller_id,daya)", { count: "exact" })
              .eq("period", period)
              .eq("status", "UNPAID")
              .eq("biller_id", username)
              .eq("customers.status", "ACTIVE")
              .eq("customers.biller_id", username)
              .order("synced_at", { ascending: true, nullsFirst: true })
              .order("id", { ascending: true })
              .limit(perUserFetchLimit);
            userQuery = userQuery.or(`synced_at.is.null,synced_at.lt.${recheckGuardIso}`);
            const candidate = await userQuery;
            if (candidate.error) throw new Error("fair_candidate_lookup_failed:" + username + ":" + candidate.error.message);
            const mapped = (candidate.data || [])
              .filter((r:any)=>!retryBlockedIds.has(String(r.id)))
              .map((r:any)=>{
                const customerData = Array.isArray(r.customers) ? r.customers[0] : r.customers;
                return {
                  ...r,
                  customers: customerData,
                  _candidate_type: r.source === "IMPORT" ? "IMPORT_REVALIDATION" : "EXISTING_BILLING"
                };
              });
            candidateSlots[slot] = { username, mapped, count: Number(candidate.count || 0) };
          }
        };
        await Promise.all(
          Array.from({ length: Math.max(1, Math.min(CANDIDATE_QUERY_CONCURRENCY, usernamesInOrder.length)) }, () => candidateRunner()),
        );
        for (const slot of candidateSlots) {
          if (!slot) continue;
          if (slot.mapped.length) perUser.set(slot.username, slot.mapped);
          candidateCount += slot.count;
        }

        // Cooldown: buang kandidat yang masih dalam jendela penolakan validasi agar
        // slot batch dipakai baris yang benar-benar perlu ditanya ulang.
        const normalPoolRows = Array.from(perUser.values()).flat();
        if (normalPoolRows.length) {
          const normalCooldown = await filterInquiryCooldown(db, period, normalPoolRows);
          cooldownSkipped += normalCooldown.skipped;
          if (normalCooldown.skipped > 0) {
            const keep = new Set<any>(normalCooldown.rows);
            for (const [username, list] of perUser) {
              const kept = list.filter((r: any) => keep.has(r));
              if (kept.length) perUser.set(username, kept); else perUser.delete(username);
            }
          }
        }

        // INTERLEAVE: seluruh username mendapat antrean di setiap batch (satu baris per
        // user per putaran), batas per user FAIR_MAX_PER_USER_PER_BATCH tetap berlaku.
        const perUserTaken = new Map<string, number>();
        const userOrder = Array.from({ length: priorityUsernames.length }, (_, i) =>
          priorityUsernames[(roundRobinStartIndex + i) % priorityUsernames.length]);
        const interleaved: any[] = [];
        while (interleaved.length < limit) {
          let progressed = false;
          for (const username of userOrder) {
            if (interleaved.length >= limit) break;
            const list = perUser.get(username);
            if (!list || list.length === 0) continue;
            const taken = perUserTaken.get(username) || 0;
            if (taken >= FAIR_MAX_PER_USER_PER_BATCH) continue;
            const row = list.shift();
            if (!row) continue;
            interleaved.push(row);
            perUserTaken.set(username, taken + 1);
            progressed = true;
          }
          if (!progressed) break;
        }
        normalRows = interleaved;
        roundRobinDistribution = {};
        for (const row of normalRows) {
          const k = String(row.biller_id || "?");
          roundRobinDistribution[k] = (roundRobinDistribution[k] || 0) + 1;
        }

        rows.push(...retryPicked);
        // Reserve a small share for verified missing-billing inquiries on the current period.
        // Existing UNPAID billing checks still run first; billing rows are created only after
        // a successful, validated provider response. This prevents existing rows from consuming
        // every slot and starving new priority customers without changing existing billing data.
        // MISSING_BILLING_SHARE is a percentage, not a count of rows.
        // Keep the existing-billing lane available even when batch size is below 28.
        const reservedMissingSlots = period >= "202610"
          ? Math.min(Math.ceil(Math.max(0, limit - rows.length) * MISSING_BILLING_SHARE / 100), Math.max(0, limit - rows.length))
          : 0;
        const normalSlotCount = Math.max(0, limit - rows.length - reservedMissingSlots);
        const selectedNormalRows = normalRows.slice(0, normalSlotCount);
        rows.push(...selectedNormalRows);

        // Current-period priority users may not have billing rows yet.
        // Select missing candidates from ACTIVE customers in bounded pages;
        // the normal worker validates every provider response before inserting billing.
        let missingPickedCount = 0;
        if (period >= "202610" && rows.length < limit) {
          const missingRetryKey = "pitu_missing_retry_" + activeUsername.replace(/[^A-Za-z0-9_]/g, "_");
          const missingRetryRow = await db.from("system_configuration")
            .select("config_value").eq("config_key", missingRetryKey).maybeSingle();
          if (missingRetryRow.error) throw new Error("priority_missing_retry_state_lookup_failed:" + missingRetryRow.error.message);
          const missingRetryState = (missingRetryRow.data?.config_value?.failed_idpels && typeof missingRetryRow.data.config_value.failed_idpels === "object")
            ? missingRetryRow.data.config_value.failed_idpels : {};

          const cursorKey = "pitu_missing_cursor_" + activeUsername.replace(/[^A-Za-z0-9_]/g, "_");
          const cursorRow = await db.from("system_configuration").select("config_value")
            .eq("config_key", cursorKey).maybeSingle();
          if (cursorRow.error) throw new Error("priority_missing_cursor_lookup_failed:" + cursorRow.error.message);
          let cursor = cursorRow.data?.config_value?.last_idpel ? String(cursorRow.data.config_value.last_idpel) : null;

          const baseScan = () => {
            let q = db.from("customers")
              .select("id,id_pelanggan,status,biller_id,ulp_id,rbm_code,daya")
              .eq("status", "ACTIVE").eq("biller_id", activeUsername)
              .not("id_pelanggan", "is", null)
              .order("id_pelanggan", { ascending: true }).limit(MISSING_SCAN_WINDOW);
            if (cursor) q = q.gt("id_pelanggan", cursor);
            return q;
          };
          let scan = await baseScan();
          if (scan.error) throw new Error("priority_missing_customer_scan_failed:" + scan.error.message);
          if ((!scan.data || scan.data.length === 0) && cursor) {
            cursor = null;
            scan = await db.from("customers")
              .select("id,id_pelanggan,status,biller_id,ulp_id,rbm_code,daya")
              .eq("status", "ACTIVE").eq("biller_id", activeUsername)
              .not("id_pelanggan", "is", null)
              .order("id_pelanggan", { ascending: true }).limit(MISSING_SCAN_WINDOW);
            if (scan.error) throw new Error("priority_missing_customer_wrap_scan_failed:" + scan.error.message);
          }

          const scanned = scan.data || [];
          const customerIds = scanned.map((x:any) => String(x.id)).filter(Boolean);
          const existingQ = customerIds.length
            ? await db.from("billings").select("customer_id").eq("period", period).in("customer_id", customerIds)
            : { data: [], error: null as any };
          if (existingQ.error) throw new Error("priority_missing_existing_billing_lookup_failed:" + existingQ.error.message);
          const existingIds = new Set((existingQ.data || []).map((x:any) => String(x.customer_id)));
          const nowMs = Date.now();
          const missingCapacity = Math.max(0, limit - rows.length);
          const picked = scanned.filter((cust:any) => {
            const rbm = String(cust.rbm_code || "").trim().toUpperCase();
            const retryState = missingRetryState[String(cust.id_pelanggan)];
            const samePeriodState = !retryState?.period || String(retryState.period) === period;
            const retryBlocked = samePeriodState && retryState?.next_retry_at && Date.parse(String(retryState.next_retry_at)) > nowMs;
            return Boolean(cust.id && cust.id_pelanggan)
              && !isSharedSupervisorRbm(rbm)
              && !existingIds.has(String(cust.id))
              && !(samePeriodState && retryState?.terminal)
              && !retryBlocked;
          }).slice(0, missingCapacity);

          rows.push(...picked.map((cust:any) => ({
            id: null, customer_id: cust.id, period, status: "UNPAID",
            amount: null, admin_bank: null, penalty: null,
            due_date: dueDateForPeriod(period), category: categoryForPeriod(period),
            biller_id: cust.biller_id, ulp_id: cust.ulp_id, rbm_code: cust.rbm_code,
            source: "PENDING_INQUIRY",
            customers: {
              id_pelanggan: cust.id_pelanggan, status: cust.status,
              biller_id: cust.biller_id, ulp_id: cust.ulp_id,
              rbm_code: cust.rbm_code, daya: cust.daya
            },
            _candidate_type: "MISSING_BILLING"
          })));
          missingPickedCount = picked.length;
          missingBillingCandidates += picked.length;

          // Reuse missing-billing reserve that was not needed for missing customers
          // to keep existing UNPAID billing throughput at the full batch limit.
          if (rows.length < limit && missingPickedCount < reservedMissingSlots) {
            const selectedIds = new Set(rows.map((r:any) => String(r.id)));
            const remainingNormalCapacity = Math.min(reservedMissingSlots - missingPickedCount, limit - rows.length);
            const fillNormalRows = normalRows.filter((r:any) => !selectedIds.has(String(r.id)))
              .slice(0, Math.max(0, remainingNormalCapacity));
            rows.push(...fillNormalRows);
          }

          // If the page contains more missing rows than the batch can process,
          // stop at the last selected IDPEL so eligible rows later in this page are
          // not skipped until a full cursor wrap. Otherwise advance over the full page.
          const nextCursor = picked.length > 0 && missingCapacity > 0 && picked.length >= missingCapacity
            ? String(picked[picked.length - 1].id_pelanggan || "")
            : (scanned.length ? String(scanned[scanned.length - 1].id_pelanggan || "") : "");
          await db.from("system_configuration").upsert({
            config_key: cursorKey,
            config_value: { last_idpel: nextCursor || null, updated_at: new Date().toISOString() },
            description: "Cursor for bounded current-period missing-billing inquiry scans by priority biller.",
            is_active: true, updated_at: new Date().toISOString()
          }, { onConflict: "config_key" });
        }

        const normalSelected = Math.max(0, rows.length - retryPicked.length - missingPickedCount);
        const blockedForActive = retryBlockedByBiller.get(activeUsername) ?? 0;
        // FAIR sweep: remaining menjumlah seluruh pool lintas user (blokir retry dicurangi);
        // kursor maju TIAP BATCH — tidak menunggu satu username kehabisan pekerjaan.
        const totalRetryPool = Object.values(retryByUser as Record<string, any[]>).reduce((acc:number, list:any) => acc + (Array.isArray(list) ? list.length : 0), 0);
        const effectiveNormalRemaining = Math.max(0, candidateCount - blockedForActive - normalSelected);
        const retryRemaining = Math.max(0, totalRetryPool - retryPicked.length);

        roundRobinNextUsername = priorityUsernames[(roundRobinStartIndex + 1) % priorityUsernames.length];

        await db.from("system_configuration")
          .upsert({
            config_key: rrStateKey,
            config_value: {
              next_index: (roundRobinStartIndex + 1) % priorityUsernames.length,
            remainder_next_index: roundRobinRestCursor,
            priority8_weighted_mode: weightedPriorityActive,
            schedule_index: (roundRobinStartIndex + 1) % priorityUsernames.length,
            active_index: roundRobinStartIndex,
              active_username: roundRobinNextUsername,
              username_cycle_started_at: roundRobinUsernameCycleStartedAt,
              last_username: activeUsername,
              username_exhausted: false,
              slots_advanced: 1,
              active_period: period,
              routing_mode: "FAIR_INTERLEAVE_ALL_USERS",
              distribution: roundRobinDistribution,
              updated_at: new Date().toISOString()
            },
            description: "Pendingin kombinatorik fair-interleave: setiap batch melingkar seluruh username prioritas (kursor maju per batch).",
            is_active: true,
            updated_at: new Date().toISOString()
          }, { onConflict: "config_key" });
      } else {
        rows.push(...retryPicked);

        roundRobinNextUsername = priorityUsernames[(roundRobinStartIndex + 1) % priorityUsernames.length];

        if (!retryOnly)
          await db.from("system_configuration")
          .upsert({
            config_key: rrStateKey,
            config_value: {
              next_index: (roundRobinStartIndex + 1) % priorityUsernames.length,
            remainder_next_index: roundRobinRestCursor,
            priority8_weighted_mode: weightedPriorityActive,
            schedule_index: (roundRobinStartIndex + 1) % priorityUsernames.length,
            active_index: roundRobinStartIndex,
              active_username: roundRobinNextUsername,
              username_cycle_started_at: roundRobinUsernameCycleStartedAt,
              last_username: activeUsername,
              username_exhausted: false,
              slots_advanced: 1,
              active_period: period,
              routing_mode: "FAIR_INTERLEAVE_ALL_USERS",
              retry_only: true,
              updated_at: new Date().toISOString()
            },
            description: "Pendingin kombinatorik fair-interleave: setiap batch melingkar seluruh username prioritas (kursor maju per batch).",
            is_active: true,
            updated_at: new Date().toISOString()
          }, { onConflict: "config_key" });
      }

      for (const row of rows) {
        if (row._retry_id) {
          await db.from("pitu_sync_retry_queue")
            .update({ status: "PROCESSING", locked_at: new Date().toISOString(), updated_at: new Date().toISOString(), source_job_id: jobId })
            .eq("id", row._retry_id)
            .eq("status", "PENDING");
        }
      }
    }

  if (requestedBiller) {
      if (period === "202609" && !historicalUnpaidOnly) {
        // September catch-up mode: prioritize retry queue, then only UNPAID
        // billings that have never received a September inquiry audit.
        const nowIso = new Date().toISOString();

        const retryQ = isRetryQueuePeriod(period)
          ? await db.from("pitu_sync_retry_queue")
              .select("id,billing_id,customer_id,idpel,biller_id,attempt_count,next_retry_at,status,last_error_type")
              .eq("period",RETRY_QUEUE_PERIOD).eq("biller_id",requestedBiller).eq("status","PENDING")
              .lte("next_retry_at",nowIso)
              .order("next_retry_at",{ascending:true}).order("created_at",{ascending:true})
              .limit(Math.min(500, Math.max(RETRY_RESERVE_PER_BATCH * priorityUsernames.length, DEFAULT_LIMIT * 5)))
          : { data: [], error: null as any };
        if (retryQ.error) throw new Error("september_retry_lookup_failed:"+retryQ.error.message);

        // Pull enough due retry rows to ensure ERROR cases are not hidden
        // behind older ordinary re-inquiry items in the same biller.
        const retryRowsRaw = retryQ.data || [];
        const retryIdpels = retryRowsRaw.map((x:any)=>String(x.idpel)).filter(Boolean);
        const retryAuditQ = retryIdpels.length
          ? await db.from("pitu_inquiry_audit")
              .select("idpel,validation_status,last_queried_at")
              .eq("period",period)
              .in("idpel",retryIdpels)
              .order("last_queried_at",{ascending:false})
              .limit(Math.min(1000,retryIdpels.length * 3))
          : { data: [], error: null as any };
        if (retryAuditQ.error) throw new Error("september_retry_audit_lookup_failed:"+retryAuditQ.error.message);
        const retryLatestAudit=new Map<string,any>();
        for(const a of (retryAuditQ.data||[])){
          const key=String(a.idpel);
          if(!retryLatestAudit.has(key)) retryLatestAudit.set(key,a);
        }
        const retryRowsOrdered=[...retryRowsRaw].sort((a:any,b:any)=>{
          const ar=String(retryLatestAudit.get(String(a.idpel))?.validation_status||"");
          const br=String(retryLatestAudit.get(String(b.idpel))?.validation_status||"");
          const rank=(s:string)=>s==="ERROR"?0:(s==="REJECTED"?1:2);
          return (rank(ar)-rank(br))
            || (new Date(a.next_retry_at).getTime()-new Date(b.next_retry_at).getTime())
            || String(a.idpel).localeCompare(String(b.idpel));
        });

        const retryIds=(retryRowsOrdered||[]).map((x:any)=>String(x.billing_id)).filter(Boolean);
        if(retryIds.length){
          const rb=await db.from("billings")
            .select("id,customer_id,period,status,amount,admin_bank,synced_at,source,biller_id,ulp_id,rbm_code,external_reference,due_date,category,penalty,irisan_kind,version,customers!inner(id_pelanggan,status,biller_id,daya,rbm_code)")
            .in("id",retryIds).eq("period",period).eq("status","UNPAID").eq("biller_id",requestedBiller);
          if(rb.error) throw new Error("september_retry_billing_lookup_failed:"+rb.error.message);
          const retryMap=new Map<string,any>((rb.data||[]).map((x:any)=>[String(x.id),x]));
          for(const q of (retryRowsOrdered||[])){
            const billing=retryMap.get(String(q.billing_id));
            if(!billing) continue;
            const customerData=Array.isArray(billing.customers)?billing.customers[0]:billing.customers;
            const rbm=String(customerData?.rbm_code ?? billing.rbm_code ?? "").trim().toUpperCase();
            if(String(customerData?.status??"")!=="ACTIVE" || isSharedSupervisorRbm(rbm)) continue;
            rows.push({...billing,customers:customerData,_candidate_type:"EXISTING_BILLING",_retry_id:q.id,_retry_attempt_count:Number(q.attempt_count||0)});
          }
        }

        if(rows.length<limit){
        const scanLimit=Math.min(MISSING_SCAN_WINDOW,Math.max(limit*20,limit));
        const maxScanPasses=8;
        const cursorKey="pitu_september_inquiry_cursor_"+requestedBiller.replace(/[^A-Za-z0-9_]/g,"_");
        const cursorRow=await db.from("system_configuration").select("config_value")
          .eq("config_key",cursorKey).maybeSingle();
        if(cursorRow.error) throw new Error("september_cursor_lookup_failed:"+cursorRow.error.message);
        let cursor=cursorRow.data?.config_value?.last_idpel ? String(cursorRow.data.config_value.last_idpel):null;
        const seen=new Set(rows.map((r:any)=>String(r.id)));

        for(let pass=0; pass<maxScanPasses && rows.length<limit; pass++){
          let q=db.from("billings")
            .select("id,customer_id,period,status,amount,admin_bank,synced_at,source,biller_id,ulp_id,rbm_code,external_reference,due_date,category,penalty,irisan_kind,version,customers!inner(id_pelanggan,status,biller_id,daya,rbm_code)")
            .eq("period",period).eq("status","UNPAID").eq("biller_id",requestedBiller)
            .eq("customers.status","ACTIVE")
            .order("id_pelanggan",{ascending:true,referencedTable:"customers"})
            .limit(scanLimit);
          if(cursor) q=q.gt("customers.id_pelanggan",cursor);
          let scan=await q;
          if(scan.error) throw new Error("september_unpaid_scan_failed:"+scan.error.message);

          if((!scan.data||scan.data.length===0) && cursor){
            cursor=null;
            continue;
          }

          const scanned=scan.data||[];
          if(!scanned.length) break;

          const idpels=scanned.map((x:any)=>String((Array.isArray(x.customers)?x.customers[0]:x.customers)?.id_pelanggan||"")).filter(Boolean);
          const auditQ=idpels.length
            ? await db.from("pitu_inquiry_audit").select("idpel,customer_id").eq("period",period).in("idpel",idpels)
            : {data:[],error:null};
          if((auditQ as any).error) throw new Error("september_audit_lookup_failed:"+(auditQ as any).error.message);
          const auditedIdpels=new Set((auditQ as any).data?.map((x:any)=>String(x.idpel)).filter(Boolean)||[]);
          const auditedCustomers=new Set((auditQ as any).data?.map((x:any)=>String(x.customer_id)).filter(Boolean)||[]);

          for(const billing of scanned){
            if(rows.length>=limit) break;
            const customerData=Array.isArray(billing.customers)?billing.customers[0]:billing.customers;
            const idpel=String(customerData?.id_pelanggan||"");
            const rbm=String(customerData?.rbm_code ?? billing.rbm_code ?? "").trim().toUpperCase();
            if(!billing.id || !billing.customer_id || !idpel || isSharedSupervisorRbm(rbm)) continue;
            if(auditedIdpels.has(idpel) || auditedCustomers.has(String(billing.customer_id))) continue;
            if(seen.has(String(billing.id))) continue;
            seen.add(String(billing.id));
            rows.push({...billing,customers:customerData,_candidate_type:"SEPTEMBER_UNPAID_AUDIT"});
          }

          const scannedLastRow:any=scanned[scanned.length-1];
          const scannedLastCustomer:any=Array.isArray(scannedLastRow?.customers)?scannedLastRow.customers[0]:scannedLastRow?.customers;
          const scannedLast=String(scannedLastCustomer?.id_pelanggan||"");
          if(scannedLast){
            cursor=scannedLast;
            await db.from("system_configuration").upsert({
              config_key:cursorKey,
              config_value:{last_idpel:scannedLast,updated_at:nowIso},
              description:"September unpaid inquiry catch-up cursor for priority biller.",
              is_active:true,updated_at:nowIso
            },{onConflict:"config_key"});
          }

          // If this page reached the end of the sorted result set but the
          // batch is not full, wrap once within the same invocation.
          if(scanned.length<scanLimit && rows.length<limit) cursor=null;
        }
      }
      } else if (historicalUnpaidOnly && (period === "202608" || period === "202609")) {
        // Historical catch-up mode: only current UNPAID billings are re-inquired.
        // This deliberately bypasses the September audit-only backfill so that
        // already-audited UNPAID rows can also be refreshed, while PAID rows are
        // never re-inquired by this mode.
        const nowIso = new Date().toISOString();

        const retryQ = isRetryQueuePeriod(period)
          ? await db.from("pitu_sync_retry_queue")
              .select("id,billing_id,customer_id,idpel,biller_id,attempt_count,next_retry_at,status")
              .eq("period",RETRY_QUEUE_PERIOD).eq("biller_id",requestedBiller).eq("status","PENDING")
              .lte("next_retry_at",nowIso)
              .order("next_retry_at",{ascending:true}).order("created_at",{ascending:true})
              .limit(Math.min(RETRY_RESERVE_PER_BATCH, limit))
          : { data: [], error: null as any };
        if (retryQ.error) throw new Error("historical_retry_lookup_failed:"+retryQ.error.message);

        const retryIds=(retryQ.data||[]).map((x:any)=>String(x.billing_id)).filter(Boolean);
        if(retryIds.length){
          const rb=await db.from("billings")
            .select("id,customer_id,period,status,amount,admin_bank,synced_at,source,biller_id,ulp_id,rbm_code,external_reference,due_date,category,penalty,irisan_kind,version,customers!inner(id_pelanggan,status,biller_id,daya,rbm_code)")
            .in("id",retryIds).eq("period",period).eq("status","UNPAID").eq("biller_id",requestedBiller);
          if(rb.error) throw new Error("historical_retry_billing_lookup_failed:"+rb.error.message);
          const retryMap=new Map<string,any>((rb.data||[]).map((x:any)=>[String(x.id),x]));
          for(const q of (retryQ.data||[])){
            const billing=retryMap.get(String(q.billing_id));
            if(!billing) continue;
            const customerData=Array.isArray(billing.customers)?billing.customers[0]:billing.customers;
            const rbm=String(customerData?.rbm_code ?? billing.rbm_code ?? "").trim().toUpperCase();
            if(String(customerData?.status??"")!=="ACTIVE" || isSharedSupervisorRbm(rbm)) continue;
            rows.push({...billing,customers:customerData,_candidate_type:"EXISTING_BILLING",_retry_id:q.id,_retry_attempt_count:Number(q.attempt_count||0)});
            if(rows.length>=limit) break;
          }
        }

        if(rows.length<limit){
          const seen=new Set(rows.map((r:any)=>String(r.id)));
          const regular=await db.from("billings")
            .select("id,customer_id,period,status,amount,admin_bank,synced_at,source,biller_id,ulp_id,rbm_code,external_reference,due_date,category,penalty,irisan_kind,version,customers!inner(id_pelanggan,status,biller_id,daya,rbm_code)")
            .eq("period",period).eq("status","UNPAID").eq("biller_id",requestedBiller)
            .eq("customers.status","ACTIVE").eq("customers.biller_id",requestedBiller)
            .order("synced_at",{ascending:true,nullsFirst:true}).order("id",{ascending:true})
            .limit(Math.max((limit-rows.length)*3, 20));
          if(regular.error) throw new Error("historical_unpaid_candidate_lookup_failed:"+regular.error.message);
          for(const billing of (regular.data||[])){
            if(rows.length>=limit) break;
            if(seen.has(String(billing.id))) continue;
            const customerData=Array.isArray(billing.customers)?billing.customers[0]:billing.customers;
            const rbm=String(customerData?.rbm_code ?? billing.rbm_code ?? "").trim().toUpperCase();
            if(isSharedSupervisorRbm(rbm)) continue;
            seen.add(String(billing.id));
            rows.push({...billing,customers:customerData,_candidate_type:"HISTORICAL_UNPAID"});
          }
        }
      } else if (period >= "202610") {
        const nowIso = new Date().toISOString();
        const missingRetryKey = "pitu_missing_retry_" + requestedBiller.replace(/[^A-Za-z0-9_]/g,"_");
        const missingRetryRow = await db.from("system_configuration").select("config_value")
          .eq("config_key",missingRetryKey).maybeSingle();
        if (missingRetryRow.error) throw new Error("missing_retry_state_lookup_failed:"+missingRetryRow.error.message);
        const missingRetryState = (missingRetryRow.data?.config_value?.failed_idpels && typeof missingRetryRow.data.config_value.failed_idpels==="object")
          ? missingRetryRow.data.config_value.failed_idpels : {};

        const retryQ = isRetryQueuePeriod(period)
          ? await db.from("pitu_sync_retry_queue")
              .select("id,billing_id,customer_id,idpel,biller_id,attempt_count,next_retry_at,status")
              .eq("period",RETRY_QUEUE_PERIOD).eq("biller_id",requestedBiller).eq("status","PENDING")
              .lte("next_retry_at",nowIso)
              .order("next_retry_at",{ascending:true}).order("created_at",{ascending:true})
              .limit(Math.min(Math.max(RETRY_RESERVE_PER_BATCH * 5, RETRY_RESERVE_PER_BATCH), Math.max(limit * 2, RETRY_RESERVE_PER_BATCH)))
          : { data: [], error: null as any };
        if (retryQ.error) throw new Error("requested_retry_lookup_failed:"+retryQ.error.message);

        const retryIds=(retryQ.data||[]).map((x:any)=>String(x.billing_id)).filter(Boolean);
        if(retryIds.length){
          const rb=await db.from("billings")
            .select("id,customer_id,period,status,amount,admin_bank,synced_at,source,biller_id,ulp_id,rbm_code,external_reference,due_date,category,penalty,irisan_kind,version,customers!inner(id_pelanggan,status,biller_id,daya)")
            .in("id",retryIds).eq("biller_id",requestedBiller);
          if(rb.error) throw new Error("requested_retry_billing_lookup_failed:"+rb.error.message);
          const retryMap=new Map<string,any>((rb.data||[]).map((x:any)=>[String(x.id),x]));
          const retryPriority = (t:any) => {
            const e = String(t?.last_error_type || "").toUpperCase();
            if (e.includes("HTTP_429")) return 1;
            if (e.includes("REQUEST_TIMEOUT") || e.includes("HTTP_5")) return 2;
            if (e.includes("PROVIDER_HTTP_400")) return 3;
            if (e.includes("PAID_NO_AMOUNT")) return 4;
            return 5;
          };
          const selectedRetryRows = [...(retryQ.data||[])].sort((a:any,b:any) => {
            const p = retryPriority(a) - retryPriority(b);
            if (p !== 0) return p;
            return String(a.next_retry_at || "").localeCompare(String(b.next_retry_at || ""));
          }).slice(0, Math.min(RETRY_RESERVE_PER_BATCH, limit));

          for(const q of selectedRetryRows){
            const billing=retryMap.get(String(q.billing_id));
            if(!billing) continue;
            const customerData=Array.isArray(billing.customers)?billing.customers[0]:billing.customers;
            if(String(customerData?.status??"")!=="ACTIVE") continue;
            rows.push({...billing,customers:customerData,_candidate_type:"EXISTING_BILLING",_retry_id:q.id,_retry_attempt_count:Number(q.attempt_count||0)});
          }
        }

        // Existing October UNPAID billings are the primary workload. Fill the
        // remaining batch from actual billing rows before considering missing
        // customer/billing candidates. This keeps the October sync focused on
        // the billing population requested by the operator.
        if(!missingOnly && rows.length<limit){
          const seen=new Set(rows.map((r:any)=>String(r.id)));
          const regular=await db.from("billings")
            .select("id,customer_id,period,status,amount,admin_bank,synced_at,source,biller_id,ulp_id,rbm_code,external_reference,due_date,category,penalty,irisan_kind,version,customers!inner(id_pelanggan,status,biller_id,daya,rbm_code)")
            .eq("period",period).eq("status","UNPAID").eq("biller_id",requestedBiller)
            .eq("customers.status","ACTIVE").eq("customers.biller_id",requestedBiller)
            .order("synced_at",{ascending:true,nullsFirst:true}).order("id",{ascending:true})
            .limit(Math.max((limit-rows.length)*3, limit-rows.length));
          if(regular.error) throw new Error("october_unpaid_candidate_lookup_failed:"+regular.error.message);
          for(const billing of (regular.data||[])){
            if(rows.length>=limit) break;
            if(seen.has(String(billing.id))) continue;
            const customerData=Array.isArray(billing.customers)?billing.customers[0]:billing.customers;
            const rbm=String(customerData?.rbm_code ?? billing.rbm_code ?? "").trim().toUpperCase();
            if(isSharedSupervisorRbm(rbm)) continue;
            seen.add(String(billing.id));
            rows.push({...billing,customers:customerData,_candidate_type:"EXISTING_BILLING"});
          }
        }

        // PAID_NO_AMOUNT recovery is intentionally disabled.
        // Paid rows are not re-inquired and therefore cannot consume normal sync slots.
                if(rows.length<limit){
          const remaining=limit-rows.length;
          const retryIdpels=Object.entries(missingRetryState)
            .filter(([_,v]:any)=> {
              // Baris terminal lama yang tersimpan sebagai PROVIDER_HTTP_200
              // berasal dari klasifikasi generik sebelum kode provider dipetakan.
              // Buka kembali supaya tagihan yang belum terbit bisa dicoba.
              const legacyMisclassified = String(v?.last_error || "") === "PROVIDER_HTTP_200";
              if (v?.terminal && !legacyMisclassified) return false;
              if (v?.period && String(v.period) !== period) return false;
              return !v?.next_retry_at || Date.parse(String(v.next_retry_at))<=Date.now();
            })
            .map(([idpel])=>String(idpel)).filter(Boolean)
            .slice(0,remaining);

          if(retryIdpels.length){
            const rq=await db.from("customers")
              .select("id,id_pelanggan,status,biller_id,ulp_id,rbm_code,daya")
              .eq("status","ACTIVE").eq("biller_id",requestedBiller).in("id_pelanggan",retryIdpels);
            if(rq.error) throw new Error("missing_retry_customer_lookup_failed:"+rq.error.message);
            const retryCustomerIds=(rq.data||[]).map((x:any)=>String(x.id)).filter(Boolean);
            const existingRetryQ=retryCustomerIds.length
              ? await db.from("billings").select("customer_id").eq("period",period).in("customer_id",retryCustomerIds)
              : {data:[],error:null};
            if((existingRetryQ as any).error) throw new Error("missing_retry_existing_lookup_failed:"+(existingRetryQ as any).error.message);
            const existingRetryIds=new Set((existingRetryQ as any).data?.map((x:any)=>String(x.customer_id))||[]);
            for(const cust of (rq.data||[])){
              if(existingRetryIds.has(String(cust.id))) continue;
              const rbm=String(cust.rbm_code||"").trim().toUpperCase();
              if(isSharedSupervisorRbm(rbm)) continue;
              rows.push({
                id:null,customer_id:cust.id,period,status:"UNPAID",amount:null,admin_bank:null,penalty:null,
                due_date:dueDateForPeriod(period),
                category:categoryForPeriod(period),
                biller_id:cust.biller_id,ulp_id:cust.ulp_id,rbm_code:cust.rbm_code,
                source:"PENDING_INQUIRY",
                customers:{id_pelanggan:cust.id_pelanggan,status:cust.status,biller_id:cust.biller_id,ulp_id:cust.ulp_id,rbm_code:cust.rbm_code,daya:cust.daya},
                _candidate_type:"MISSING_BILLING"
              });
            }
          }

          if(rows.length<limit){
            const fill=limit-rows.length;
            const cursorKey="pitu_missing_cursor_"+requestedBiller.replace(/[^A-Za-z0-9_]/g,"_");
            const cursorRow=await db.from("system_configuration").select("config_value")
              .eq("config_key",cursorKey).maybeSingle();
            if(cursorRow.error) throw new Error("missing_cursor_lookup_failed:"+cursorRow.error.message);
            let cursor=cursorRow.data?.config_value?.last_idpel ? String(cursorRow.data.config_value.last_idpel):null;

            let q=db.from("customers").select("id,id_pelanggan,status,biller_id,ulp_id,rbm_code,daya")
              .eq("status","ACTIVE").eq("biller_id",requestedBiller)
              .order("id_pelanggan",{ascending:true}).limit(MISSING_SCAN_WINDOW);
            if(cursor) q=q.gt("id_pelanggan",cursor);
            let scan=await q;
            if(scan.error) throw new Error("missing_customer_scan_failed:"+scan.error.message);
            if((!scan.data||scan.data.length===0)&&cursor){
              q=db.from("customers").select("id,id_pelanggan,status,biller_id,ulp_id,rbm_code,daya")
                .eq("status","ACTIVE").eq("biller_id",requestedBiller)
                .order("id_pelanggan",{ascending:true}).limit(MISSING_SCAN_WINDOW);
              scan=await q; cursor=null;
            }

            const scanned=scan.data||[];
            const ids=scanned.map((x:any)=>String(x.id)).filter(Boolean);
            const idpels=scanned.map((x:any)=>String(x.id_pelanggan)).filter(Boolean);
            const existingQ=ids.length
              ? await db.from("billings").select("customer_id").eq("period",period).in("customer_id",ids)
              : {data:[],error:null};
            if((existingQ as any).error) throw new Error("missing_existing_billing_lookup_failed:"+(existingQ as any).error.message);
            const existingIds=new Set((existingQ as any).data?.map((x:any)=>String(x.customer_id))||[]);

            const picked=scanned.filter((cust:any)=>{
              const rbm=String(cust.rbm_code||"").trim().toUpperCase();
              const retryState=missingRetryState[String(cust.id_pelanggan)];
              const samePeriodState=!retryState?.period || String(retryState.period)===period;
              const legacyMisclassified=String(retryState?.last_error||"")==="PROVIDER_HTTP_200";
              const retryBlocked=samePeriodState && retryState?.next_retry_at && Date.parse(String(retryState.next_retry_at))>Date.now();
              return Boolean(cust.id&&cust.id_pelanggan)
                && !isSharedSupervisorRbm(rbm)
                && !existingIds.has(String(cust.id))
                && !(samePeriodState && retryState?.terminal && !legacyMisclassified)
                && !retryBlocked;
            }).slice(0,fill);

            rows.push(...picked.map((cust:any)=>({
              id:null,customer_id:cust.id,period,status:"UNPAID",amount:null,admin_bank:null,penalty:null,
              due_date:dueDateForPeriod(period),
              category:categoryForPeriod(period),
              biller_id:cust.biller_id,ulp_id:cust.ulp_id,rbm_code:cust.rbm_code,source:"PENDING_INQUIRY",
              customers:{id_pelanggan:cust.id_pelanggan,status:cust.status,biller_id:cust.biller_id,ulp_id:cust.ulp_id,rbm_code:cust.rbm_code,daya:cust.daya},
              _candidate_type:"MISSING_BILLING"
            })));

            const nextCursor=picked.length
              ? String(picked[picked.length-1].id_pelanggan)
              : (scanned.length?String(scanned[scanned.length-1].id_pelanggan):cursor);
            if(nextCursor){
              await db.from("system_configuration").upsert({
                config_key:cursorKey,
                config_value:{last_idpel:nextCursor,updated_at:nowIso},
                description:`${configuredProviderLabel()} missing-billing scan cursor for requested priority biller.`,
                is_active:true,updated_at:nowIso
              },{onConflict:"config_key"});
            }
          }
        }
      } else {
        const imported=await db.from("billings")
          .select("id,customer_id,period,status,amount,admin_bank,synced_at,source,biller_id,ulp_id,rbm_code,external_reference,due_date,category,penalty,irisan_kind,version,customers!inner(id_pelanggan,status,biller_id,daya)")
          .eq("period",period).eq("source","IMPORT").eq("biller_id",requestedBiller).eq("customers.status","ACTIVE")
          .eq("customers.biller_id",requestedBiller)
          .order("synced_at",{ascending:true,nullsFirst:true}).order("id",{ascending:true}).limit(limit);
        if(imported.error) throw new Error("import_candidate_lookup_failed:"+imported.error.message);
        rows.push(...(imported.data||[]).map((r:any)=>({...r,_candidate_type:"IMPORT_REVALIDATION"})));

        if(rows.length<limit){
          const regular=await db.from("billings")
            .select("id,customer_id,period,status,amount,admin_bank,synced_at,source,biller_id,ulp_id,rbm_code,external_reference,due_date,category,penalty,irisan_kind,version,customers!inner(id_pelanggan,status,biller_id,daya)")
            .eq("period",period).eq("status","UNPAID").eq("biller_id",requestedBiller).eq("customers.status","ACTIVE")
            .eq("customers.biller_id",requestedBiller)
            .order("synced_at",{ascending:true,nullsFirst:true}).order("id",{ascending:true}).limit(limit-rows.length);
          if(regular.error) throw new Error("candidate_lookup_failed:"+regular.error.message);
          const seen=new Set(rows.map((r:any)=>String(r.id)));
          rows.push(...(regular.data||[]).filter((r:any)=>!seen.has(String(r.id))).map((r:any)=>({...r,_candidate_type:"EXISTING_BILLING"})));
        }
      }
    }
// Final safety gate: excluded IDPEL never reaches provider inquiry processing.
    rows = rows.filter((row:any) => !EXCLUDED_SYNC_IDPELS.has(String(row?.customers?.id_pelanggan ?? row?.id_pelanggan ?? row?.idpel ?? "").trim()));
    // Cooldown gate for every lane (priority, retry, requested biller) so a row that
    // is certainly rejected by validation never occupies an inquiry slot again early.
    {
      const gated = await filterInquiryCooldown(db, period, rows, { rescheduleRetry: true });
      cooldownSkipped += gated.skipped;
      rows = gated.rows;
    }
    let priorUnpaidCustomerIds = new Set<string>();
    try {
      priorUnpaidCustomerIds = await getPriorUnpaidCustomerIds(
        db,
        period,
        (rows as any[]).map((row: any) => String(row?.customer_id ?? "")),
      );
    } catch (e) {
      await safeErrorLog(db, jobId, "PRIOR_UNPAID_LOOKUP", "PRIOR_UNPAID_LOOKUP_FAILED", String(e));
    }
    selectionMs = Date.now() - selectionPhaseStartedAt;
let nextIndex = 0;
    async function worker() {
      while (true) {
        const idx = nextIndex++; if (idx >= rows.length) return;
        if (Date.now() - jobStartedAt >= MAX_JOB_RUNTIME_MS - JOB_DEADLINE_RESERVE_MS) { budgetExceeded = true; return; }
        const row = rows[idx];
        const idpel = String(row?.customers?.id_pelanggan ?? row?.id_pelanggan ?? row?.idpel ?? "").trim();
        if (!idpel) { processed++; errors++; await safeErrorLog(db, jobId, String(row.id), "MISSING_CUSTOMER_NUMBER", "customers.id_pelanggan is empty"); continue; }
        // Hard lane gate: no inquiry for a biller outside this lane's priority list.
        // Kept as a final guard so any future candidate path cannot leak non-priority users.
        const rowBiller = String(row?.biller_id ?? row?.customers?.biller_id ?? "").trim();
        if (PRIORITY_ONLY && !priorityUsernames.includes(rowBiller)) { nonPrioritySkipped++; continue; }
        const r = await inquiry(idpel, pituKey, period);
        providerElapsedMs += Number((r as any)?.elapsed_ms ?? 0);
        // Circuit-open / budget habis bukan kegagalan baris. Hentikan batch dan
        // biarkan baris tetap UNPAID untuk giliran berikutnya.
        if ((r as any).skipped) { budgetExceeded = true; return; }
        processed++;
        if (r.http_status === 429) retry429++;
        const cls = classifyStrict(r, period);
        if (cls.reason === "REQUEST_TIMEOUT") timeouts++;
        const priorUnpaid = priorUnpaidCustomerIds.has(String(row.customer_id));
        const providerClassification = classifyProviderBilling(cls.period_raw, period, {
          priorUnpaid,
          status: cls.status,
          targetCategory: categoryForPeriod(period),
        });
        const providerCategory = providerClassification.category;
        const irisanKind = providerClassification.kind;
        const providerMonths = providerClassification.months ?? providerMonthCount(cls);
        // Pembayaran di luar DigiPro terdeteksi sebagai RC 22. Untuk billing
        // UNPAID yang sudah ada dengan nominal lokal valid, 1x RC 22 = PAID
        // eksternal (fail-closed untuk missing billing / nominal tidak valid).
        const rc22ExternalPaid = isDigiProRc22ExternalPaidCandidate({
          provider: (r as any).provider,
          reason: cls.reason,
          candidateType: row._candidate_type,
          status: row.status,
          amount: row.amount,
          period: row.period ?? period,
          targetPeriod: period,
        });
        if (rc22ExternalPaid) {
          await upsertPituInquiryAudit(
            db, row, period, r, cls,
            "PAID",
            DIGIPRO_RC22_EXTERNAL_PAID_REASON,
            buildDigiProRc22ExternalPaidAuditMetadata({ amount: row.amount, period, idpel }),
          );
        } else {
          await upsertPituInquiryAudit(db,row,period,r,cls);
        }
        if (!cls.status && !rc22ExternalPaid) {
          const errorType = cls.reason;
          // Alasan akun/konfigurasi & bug payload sistemik DigiPro mem-pause
          // provider + alert (idempotent; adapter biasanya sudah memanggil ini).
          if (typeof errorType === "string" && errorType.startsWith("DIGIPRO_")) {
            pauseDigiProProviderIfNeeded(errorType, r);
          }
          // `10 BILL IS NOT AVAILABLE` (PituCode/IAK) dan RC 22 DigiPro
          // `BILL_NOT_AVAILABLE` adalah keadaan normal di awal periode, bukan
          // kegagalan operasional. Tetap dicatat di audit, tetapi tidak dihitung
          // sebagai error atau ditulis ke sync_error_logs.
          const benignNoBill = errorType === "PROVIDER_BILL_NOT_AVAILABLE"
            || errorType === DIGIPRO_RC_REASONS["22"];
          if (benignNoBill) noBill++; else errors++;
          const errorMessage = JSON.stringify({http_status:r.http_status,ok:r.ok,timeout:Boolean(r.timeout),attempts:r.attempts??null,elapsed_ms:r.elapsed_ms??null,classification:cls,top_status:r.data?.status??null,provider_http_status:r.data?.http_status??null,rescode:r.data?.rescode??null,detail_code:r.data?.detail?.code??null,message:r.data?.message??null,candidate_type:row._candidate_type??null});
          if (!benignNoBill) {
            await safeErrorLog(db, jobId, String(row.id ?? ("MISSING:" + idpel)), errorType, errorMessage);
          }
          const nonRetryable = new Set([
            "PROVIDER_PERIOD_MISMATCH",
            "PROVIDER_AMOUNT_UNAVAILABLE",
            "UNRECOGNIZED_SUCCESS",
            "PROVIDER_BILLING_ID_BLOCKED",
            "PROVIDER_CUSTOMER_BLOCKED",
            "PROVIDER_INVALID_IDPEL",
          ]);
          if (row._candidate_type === "SEPTEMBER_UNPAID_AUDIT") {
          // September backfill only verifies current provider status; it does not
          // alter the historical billing formula unless provider status changes.
        } else if (row._candidate_type === "MISSING_BILLING") {
            const policy = providerErrorPolicy(errorType);
            const retryable = policy ? policy.retryable : /REQUEST_TIMEOUT|HTTP_429|HTTP_5\d{2}|PROVIDER_HTTP_400/.test(errorType);
            const baseDelaySeconds = policy?.baseDelaySeconds ?? 120;
            const maxDelaySeconds = policy?.maxDelaySeconds ?? 1800;
            await upsertMissingRetryState(db, period, String(row.biller_id || ""), idpel, errorType, retryable, baseDelaySeconds, {
              maxAttempts: policy?.maxAttempts,
              maxDelaySeconds,
            });
            continue;
          }
          if (nonRetryable.has(errorType)) continue;
          await enqueueBillingRetry(db,row,period,jobId,idpel,errorType,errorMessage);
          continue;
        }

        const now = new Date().toISOString();
        if (row._candidate_type === "MISSING_BILLING") {
          const missingRetryKey = "pitu_missing_retry_" + String(row.biller_id||"").replace(/[^A-Za-z0-9_]/g,"_");
          if (cls.status === "PAID" && (cls.amount === null || Number(cls.amount) <= 0)) {
            await upsertPituInquiryAudit(db,row,period,r,cls,"PAID_NO_AMOUNT","PAID_NO_AMOUNT");
            let recoveredAmount = Math.max(Number(row.amount) || 0, 0);
            let recoveredAdmin = Math.max(Number(row.admin_bank) || 0, 0);
            let recoveredSource: string | null = Number(cls.amount) > 0 ? "PITU_PROVIDER" : null;
            if (recoveredAmount <= 0) {
              const master = await db.from("billing_master_staging")
                .select("amount,admin_bank")
                .eq("idpel", idpel)
                .eq("period", period)
                .order("imported_at", { ascending: false })
                .limit(1);
              const mr = master.data?.[0];
              if (mr && Number(mr.amount) > 0) {
                recoveredAmount = Number(mr.amount);
                recoveredAdmin = Math.max(Number(mr.admin_bank) || 0, 0);
                recoveredSource = "BILLING_MASTER_STAGING";
              }
            }
            if (recoveredAmount <= 0) {
              const batchesQ = await db.from("billing_import_batches")
                .select("id,status").eq("period", period).limit(1000);
              if (batchesQ.error) throw new Error("paid_nominal_import_batches_lookup_failed:" + batchesQ.error.message);
              const rejectedStates = new Set(["FAILED", "CANCELLED", "CANCELED", "REJECTED", "PENDING", "PROCESSING", "UPLOADING", "VALIDATING"]);
              const batchIds = (batchesQ.data || [])
                .filter((x: any) => !rejectedStates.has(String(x.status || "").trim().toUpperCase()))
                .map((x: any) => String(x.id)).filter(Boolean);
              if (batchIds.length) {
                const imp = await db.from("billing_import_rows")
                  .select("amount,admin_bank,validation_status")
                  .eq("idpel", idpel).in("batch_id", batchIds).gt("amount", 0)
                  .order("imported_at", { ascending: false }).limit(10);
                if (imp.error) throw new Error("paid_nominal_import_rows_lookup_failed:" + imp.error.message);
                const goodStates = new Set(["VALID", "IMPORTED", "ACCEPTED", "SUCCESS", "OK"]);
                const ir = (imp.data || []).find((x: any) => goodStates.has(String(x.validation_status || "").trim().toUpperCase()) && Number(x.amount) > 0);
                if (ir) {
                  recoveredAmount = Number(ir.amount);
                  recoveredAdmin = Math.max(Number(ir.admin_bank) || 0, 0);
                  recoveredSource = "BILLING_IMPORT_ROWS";
                }
              }
            }
            // Provider PAID is authoritative even when it omits the nominal.
            // Keep the billing row so the app shows the correct status; mark the
            // nominal UNAVAILABLE instead of inventing a value.
            recoveredAdmin = await resolveLocalAdmin(db, row, period, idpel);
            const paidPayload: any = {
              customer_id: row.customer_id,
              period,
              amount: recoveredAmount > 0 ? recoveredAmount : null,
              admin_bank: recoveredAdmin,
              status: "PAID",
              nominal_status: recoveredAmount > 0 ? "AVAILABLE" : "UNAVAILABLE",
              nominal_source: recoveredAmount > 0 ? (recoveredSource || "TRUSTED_SOURCE") : null,
              nominal_checked_at: now,
              stand_meter: cls.stand_meter !== null && String(cls.stand_meter ?? "").trim() !== "" ? String(cls.stand_meter).trim() : null,
              // Kategori dan kind mengikuti klasifikasi murni/carry, bukan kategori lama.
              category: providerCategory,
              irisan_kind: irisanKind,
              due_date: dueDateForPeriod(period),
              biller_id: row.biller_id,
              ulp_id: row.ulp_id ?? null,
              created_at: now,
              updated_at: now,
              source: "API",
              external_reference: "PITU-" + period + "-" + idpel,
              synced_at: now,
              penalty: 0,
              rbm_code: row.rbm_code ?? null
            };
            const paidInsert = await insertBillingIfAbsentRpc(db, paidPayload, "EDGE", jobId, "MISSING_PAID_BILLING");
            if (!paidInsert.ok) {
              if (paidInsert.code !== "ALREADY_EXISTS") {
                errors++;
                await safeErrorLog(db, jobId, "MISSING:" + idpel, "DB_INSERT", (paidInsert.message || paidInsert.code));
                await upsertMissingRetryState(db, period, String(row.biller_id || ""), idpel, "DB_INSERT", true, 120);
              }
            } else {
              updated++;
              createdMissingBillings++;
              paid++;
              await clearMissingRetryState(db, String(row.biller_id || ""), idpel);
            }
            continue;
          }
          const amount = Number(cls.amount) || 0;
          if (amount <= 0) {
            const retryState = await upsertMissingRetryState(db, period, String(row.biller_id || ""), idpel, "PROVIDER_AMOUNT_UNAVAILABLE", true, 300);
            await upsertPituInquiryAudit(db, row, period, r, cls, "ERROR", "PROVIDER_AMOUNT_UNAVAILABLE");
            await safeErrorLog(db, jobId, "MISSING:" + idpel, "PROVIDER_AMOUNT_UNAVAILABLE",
              `${configuredProviderLabel()} returned an unpaid status without a positive nominal. No billing row was created. ` +
              JSON.stringify(retryState));
            continue;
          }
          const priorVerifiedPeriods = await getPriorVerifiedUnpaidPeriods(db, row.customer_id, period);
          const unpaidMonthCount = cls.status === "UNPAID" ? priorVerifiedPeriods.length + 1 : 0;
          const customerData = Array.isArray(row.customers) ? row.customers[0] : row.customers;
          const daya = Number(customerData?.daya ?? row.daya) || 0;
          const monthlyPenalty = monthlyPenaltyForDaya(daya, amount);
          const existingPenalty = Math.max(Number(row.penalty) || 0, 0);
          const providerPenalty = Math.max(Number(cls.penalty) || 0, 0);
          // Provider `jumlah_tagihan_excl_fee` is the official consolidated total for
          // IRISAN_MURNI. The old day-based heuristic added a second 6.000/10.000/20.000
          // penalty on top of that amount, so the app was over the PLN Mobile total.
          // Keep the legacy 202609 master-derived penalty only; 202610+ must be zero.
          const todayJakarta = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Jakarta" }).format(new Date());
          const periodDueDate = dueDateForPeriod(period);
          const aggregatedPenalty = irisanKind === "IRISAN_MURNI"
            ? (period >= "202610"
              ? 0
              : (officialIrisanPenalty(period, providerMonths, daya, amount)
                ?? (providerPenalty > 0 ? providerPenalty : (monthlyPenalty > 0 ? monthlyPenalty * (providerMonths ?? 0) : existingPenalty))))
            : irisanKind === "IRISAN_CARRY" && cls.status === "UNPAID"
              ? 0
              : (cls.status === "UNPAID" && providerCategory === "KOREKTIF"
                ? (periodDueDate !== null && periodDueDate < todayJakarta ? monthlyPenalty : 0)
                : 0);
          const localAdmin = await resolveLocalAdmin(db, row, period, idpel);
          const payload: any = {
            customer_id: row.customer_id,
            period,
            // Provider amount already contains the official penalty. Store the
            // base RPTAG in `amount` and the daya penalty separately so the app
            // never adds the same penalty twice (PLN Mobile total parity).
            amount: Math.max(amount - aggregatedPenalty, 0),
            admin_bank: localAdmin,
            status: cls.status,
            category: providerCategory,
            irisan_kind: irisanKind,
            due_date: irisanKind === "NORMAL" ? dueDateForPeriod(period) : null,
            biller_id: row.biller_id,
            ulp_id: row.ulp_id ?? null,
            created_at: now,
            updated_at: now,
            source: "API",
            external_reference: "PITU-" + period + "-" + idpel,
            synced_at: now,
            penalty: aggregatedPenalty,
            rbm_code: row.rbm_code ?? null,
            stand_meter: cls.stand_meter !== null && String(cls.stand_meter ?? "").trim() !== "" ? String(cls.stand_meter).trim() : null
          };
          const ins = await insertBillingIfAbsentRpc(db, payload, "EDGE", jobId, "MISSING_UNPAID_BILLING");
          if (!ins.ok) {
            if (ins.code !== "ALREADY_EXISTS") {
              errors++;
              await safeErrorLog(db, jobId, "MISSING:" + idpel, "DB_INSERT", (ins.message || ins.code));
              await upsertMissingRetryState(db, period, String(row.biller_id || ""), idpel, "DB_INSERT", true, 120);
            }
          } else {
            updated++;
            createdMissingBillings++;
            if (cls.status === "PAID") paid++; else unpaid++;
            await clearMissingRetryState(db, String(row.biller_id || ""), idpel);
          }
        } else if (rc22ExternalPaid) {
          // PAID eksternal: field finansial (amount/admin_bank/penalty/category/
          // irisan_kind) dipertahankan apa adanya dari billing lokal. IRISAN_CARRY
          // tetap ditutup oleh job 30 berdasarkan audit PAID di atas.
          const existingCarry = String(row.irisan_kind ?? "").trim().toUpperCase() === "IRISAN_CARRY";
          if (existingCarry) {
            carryCloseDeferredCount++;
          } else {
            const writeResult = await applyBillingWriteRpc(db, {
              billingId: String(row.id),
              expectedVersion: row.version,
              patch: buildDigiProRc22ExternalPaidPatch(now),
              jobId,
              reason: "DIGIPRO_RC22_EXTERNAL_PAID",
              allowPaidOverride: false,
            });
            if (!writeResult.ok) {
              if (writeResult.code === "VERSION_CONFLICT") {
                versionConflicts++;
                continue;
              }
              errors++;
              const dbErrorMessage = String(writeResult.message || writeResult.code || "database update rejected");
              await safeErrorLog(db, jobId, String(row.id), "DB_UPDATE", dbErrorMessage);
              continue;
            }
            updated++;
            paid++;
            if (row._candidate_type === "IMPORT_REVALIDATION") revalidatedImports++;
          }
        } else {
          const existingPaid = String(row.status ?? "").toUpperCase() === "PAID";
          // PAID without any nominal is an unverified provider claim (often a
          // stale cache). If a fresh inquiry returns a real bill, demote it.
          // PAID rows with a trusted nominal stay sticky to protect payments.
          const unverifiedPaid = existingPaid && (row.amount === null || Number(row.amount) <= 0);
          const demoteUnverifiedPaid = unverifiedPaid && cls.status === "UNPAID" && Number(cls.amount) > 0;
          if (existingPaid && cls.status === "UNPAID" && !demoteUnverifiedPaid) {
            errors++;
            await upsertPituInquiryAudit(db,row,period,r,cls,"REJECTED","PAID_STICKY_PROVIDER_UNPAID");
            await safeErrorLog(db,jobId,String(row.id),"PAID_STICKY_CONFLICT",`Existing billing is PAID but ${configuredProviderLabel()} returned UNPAID; financial values were preserved.`);
            continue;
          }
          const baseAmount = Math.max(Number(cls.amount) || Number(row.amount) || 0, 0);
          let queuePaidNominalRecovery = false;
          const update: any = {
            status: cls.status,
            category: providerCategory,
            irisan_kind: irisanKind,
            source: "API",
            ...(cls.stand_meter !== null && String(cls.stand_meter ?? "").trim() !== "" ? { stand_meter: String(cls.stand_meter).trim() } : {}),
            synced_at: now,
            updated_at: now,
            admin_bank: 0,
            ...(demoteUnverifiedPaid ? { nominal_status: "AVAILABLE", nominal_source: "PITU_PROVIDER", nominal_checked_at: now } : {})
          };
          if (cls.status === "UNPAID") {
            update.amount = baseAmount;
            update.admin_bank = Number(row.admin_bank) || 0;
            const customerData = Array.isArray(row.customers) ? row.customers[0] : row.customers;
            const daya = Number(customerData?.daya ?? row.daya) || 0;
            const jakartaDate = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Jakarta" }).format(new Date());
            const overdue = Boolean(row.due_date) && String(row.due_date) < jakartaDate;
            const isCorrective = providerCategory === "KOREKTIF";
            if (period >= "202610") {
              if (!row.due_date) update.due_date = dueDateForPeriod(period);
              const priorVerifiedPeriods = await getPriorVerifiedUnpaidPeriods(db, row.customer_id, period);
              const unpaidMonthCount = cls.status === "UNPAID" ? priorVerifiedPeriods.length + 1 : 0;
              const customerData = Array.isArray(row.customers) ? row.customers[0] : row.customers;
              const daya = Number(customerData?.daya ?? row.daya) || 0;
              const monthlyPenalty = monthlyPenaltyForDaya(daya, baseAmount);
              const today = new Intl.DateTimeFormat("en-CA",{timeZone:"Asia/Jakarta"}).format(new Date());
              const due = String(update.due_date ?? row.due_date ?? "");
              const overdue = due !== "" && due < today;

              if (irisanKind === "IRISAN_MURNI") {
                // `baseAmount` (provider amount) is already the official consolidated
                // total. Adding a day-based penalty duplicates the same charge by exactly
                // 6.000 for the common 900 VA / two-month case (audit 202611: 206 rows).
                update.penalty = 0;
              } else if (cls.status === "UNPAID") {
                // Carry-over tidak memindahkan denda periode sebelumnya ke periode
                // berjalan. Baris sebelumnya tetap menyimpan dendanya sendiri.
                if (irisanKind === "IRISAN_CARRY") {
                  update.penalty = 0;
                } else {
                  // Denda KOREKTIF 1 bulan hanya berlaku SETELAH jatuh tempo (blok 20-*).
                  // Saat ganti bulan (due date bulan berjalan belum lewat) denda wajib Rp0
                  // agar tidak over-charge seperti resmi PLN Mobile.
                  update.penalty = isCorrective && overdue ? monthlyPenalty : 0;
                }
              } else {
                update.penalty = 0;
              }
            } else if (period === "202609") {
              // 202609 penalty is sourced from the validated billing master so
              // the Edge worker cannot overwrite PLN Mobile-aligned values
              // with a generic daya-based estimate.
              update.penalty = Number(row.penalty || 0);
            } else if (isCorrective) {
              if (daya === 450 || daya === 900) update.penalty = 3000;
              else if (daya === 1300) update.penalty = 5000;
              else if (daya === 2200) update.penalty = 10000;
              else if (daya >= 3500 && daya <= 5500) update.penalty = 50000;
              else if (daya >= 6600 && daya <= 14000) update.penalty = Math.max(Math.round(Number(cls.amount || 0) * 0.03), 75000);
              else if (daya > 14000) update.penalty = Math.max(Math.round(Number(cls.amount || 0) * 0.03), 100000);
              else update.penalty = Number(row.penalty || 0);
            } else {
              update.penalty = cls.penalty;
            }
            // Provider amount already contains the official penalty. Keep the
            // base RPTAG in `amount` and the daya penalty in `penalty`; otherwise
            // the invoice total adds the same penalty twice (PLN Mobile parity).
            if (Number(cls.amount) > 0 && Number(update.penalty) > 0) {
              update.amount = Math.max(Number(update.amount || 0) - Number(update.penalty), 0);
            }
          }
          if (cls.status === "PAID") {
            // Provider PAID is authoritative for payment status. When the provider
            // omits financial fields (PAID_NO_AMOUNT), recover the same-period
            // nominal/admin from trusted local sources before falling back to the
            // existing billing values. Never fabricate a nominal.
            const recovered = await recoverPaidFinancials(db, row, period, idpel);
            const providerAmount = Number(cls.amount) > 0 ? Number(cls.amount) : 0;
            const validAmount = providerAmount > 0 ? providerAmount : Number(recovered.amount) || 0;
            if (validAmount > 0) {
              update.amount = validAmount; update.nominal_status = "AVAILABLE";
              update.nominal_source = providerAmount > 0 ? "PITU_PROVIDER" : String(recovered.recovery_source || "TRUSTED_SOURCE");
            } else {
              update.amount = null; update.nominal_status = "UNAVAILABLE"; update.nominal_source = null; queuePaidNominalRecovery = true;
            }
            update.nominal_checked_at = now;
            // Provider admin is audit-only. Billing/admin values remain sourced
            // from the trusted local recovery source and never from the provider.
            update.admin_bank = recovered.admin;
            update.penalty = 0;
          }

          // Kontrak carry-over: denda periode sebelumnya tidak pernah disalin ke
          // periode berjalan, termasuk pada jalur periode lama/fallback.
          if (cls.status === "UNPAID" && irisanKind === "IRISAN_CARRY") {
            update.penalty = 0;
          }

          // Data invariant: a current-period PREVENTIF billing cannot carry a late penalty.
          // Enforce at write time so stale penalty values do not reappear on the app.
          if (period >= "202610" && cls.status !== "PAID" && providerCategory === "PREVENTIF") {
            update.penalty = 0;
          }

          // Existing IRISAN_CARRY rows are guarded receivables: a normal refresh
          // may only keep them UNPAID with unchanged amount/penalty (penalty is
          // always 0). Provider-paid closure and provider-amount alignment are
          // owned by the dedicated superuser cron jobs (every minute) using the
          // audit already written above; calling apply_billing_write for those
          // transitions is rejected by the DB guard and must not count as a job
          // error. Other fields (category, syc, due_date) still refresh safely.
          const existingCarry = String(row.irisan_kind ?? "").trim().toUpperCase() === "IRISAN_CARRY";
          let deferCarryClose = false;
          if (existingCarry) {
            if (cls.status === "PAID") {
              deferCarryClose = true;
            } else if (cls.status === "UNPAID") {
              update.status = "UNPAID";
              update.irisan_kind = "IRISAN_CARRY";
              update.amount = Number(row.amount);
              update.penalty = Number(row.penalty || 0);
              if (String(update.category ?? "").toUpperCase() === "IRISAN") {
                update.category = String(row.category || "KOREKTIF");
              }
            }
          }

          if (deferCarryClose) {
            carryCloseDeferredCount++;
          } else {
          const writeResult = await applyBillingWriteRpc(db, {
            billingId: String(row.id),
            expectedVersion: row.version,
            patch: update,
            jobId,
            reason: demoteUnverifiedPaid ? "PROVIDER_UNPAID_REVERTED" : "EDGE_BILLING_REFRESH",
            allowPaidOverride: demoteUnverifiedPaid === true,
          });
          if (!writeResult.ok) {
            if (writeResult.code === "VERSION_CONFLICT") {
              versionConflicts++;
              continue;
            }
            errors++;
            const dbErrorMessage = String(writeResult.message || writeResult.code || "database update rejected");
            await safeErrorLog(db, jobId, String(row.id), "DB_UPDATE", dbErrorMessage);
            continue;
          }
          updated++;
          if (row._candidate_type === "IMPORT_REVALIDATION") revalidatedImports++;
          if (cls.status === "PAID") paid++; else unpaid++;
          if (queuePaidNominalRecovery) {
            try { await enqueuePaidNominalRecovery(db, {period,idpel,customer_id:row.customer_id,biller_id:row.biller_id,billing_id:row.id,last_error:"PAID_NO_AMOUNT",delay_minutes:30}); }
            catch(queueError) { errors++; await safeErrorLog(db,jobId,String(row.id),"PAID_NOMINAL_QUEUE_INSERT",String(queueError)); }
          }
          }
        }
        if (row._retry_id) {
          await db.from("pitu_sync_retry_queue")
            .update({ status: "DONE", locked_at: null, last_attempt_at: new Date().toISOString(), updated_at: new Date().toISOString() })
            .eq("id", row._retry_id);
        }
      }
    }
    // PAID_NO_AMOUNT is recovered through a separate queue. Run it before the
    // main batch: the batch regularly consumes the whole runtime budget, which
    // previously starved this verification queue (0 processed per invocation).
    const paidNominalRecovery = await processPaidNominalRecoveryQueue(db, period, pituKey, jobStartedAt, priorityUsernames);
    // Pipeline database lookups/writes independently from provider concurrency.
    // inquiry() still enforces adaptiveConcurrency and global request pacing.
    const workerCount = Math.min(ROW_PROCESSING_CONCURRENCY, Math.max(rows.length, 1));
    await Promise.all(Array.from({ length: workerCount }, () => worker()));
    // Baris retry yang belum sempat diproses (budget/circuit) harus dilepas
    // kembali ke PENDING agar tidak menunggu stale recovery 15 menit.
    await db.from("pitu_sync_retry_queue")
      .update({
        status: "PENDING",
        locked_at: null,
        next_retry_at: new Date(Date.now() + 60_000).toISOString(),
        updated_at: new Date().toISOString()
      })
      .eq("source_job_id", jobId)
      .eq("status", "PROCESSING");
    const finalizePhaseStartedAt = Date.now();
    // Finalize the sequential cursor after this batch finishes.
    // Keep the same username until all cycle-eligible UNPAID rows, due retries,
    // and missing billing records have been resolved (or retries are terminal DEAD).
    if (!requestedBiller && PRIORITY_ONLY) {
      const activeUsername = priorityUsernames[roundRobinStartIndex];
      const cycleStartedAt = roundRobinUsernameCycleStartedAt || new Date().toISOString();

      const remainingRetryQ = await db.from("pitu_sync_retry_queue")
        .select("id", { count: "exact", head: true })
        .eq("period", period)
        .eq("biller_id", activeUsername)
        .in("status", ["PENDING", "PROCESSING"]);
      if (remainingRetryQ.error) throw new Error("round_robin_remaining_retry_lookup_failed:" + remainingRetryQ.error.message);
      const retryRemaining = Number(remainingRetryQ.count || 0);

      // Retry rows in PENDING/PROCESSING/DEAD are not normal candidates.
      // DEAD is terminal for this cycle; it must not block the whole username forever.
      // Metrik sisa kandidat diturunkan dari hasil seleksi batch ini. Versi lama
      // mengambil sampai 10.000 baris billings + seluruh blocklist retry tiap job
      // hanya untuk angka ini; query count ber-embed join itu juga yang membuat
      // job menembus deadline dan gagal. Rotasi kursor sendiri sudah per batch.
      const normalRemaining = Math.max(0, candidateCount - processed);

      // Missing billings must also be cleared before changing username. Count only
      // eligible ACTIVE customers and exclude the Supervisor-only SAKOTA prefix scope.
      const activeCustomersQ = await db.from("customers")
        .select("id", { count: "exact", head: true })
        .eq("status", "ACTIVE").eq("biller_id", activeUsername)
        .not("id_pelanggan", "is", null);
      if (activeCustomersQ.error) throw new Error("round_robin_active_customer_count_failed:" + activeCustomersQ.error.message);
      const excludedCustomersQ = await db.from("customers")
        .select("id", { count: "exact", head: true })
        .eq("status", "ACTIVE").eq("biller_id", activeUsername)
        .ilike("rbm_code", "SAKOTA%");
      if (excludedCustomersQ.error) throw new Error("round_robin_excluded_customer_count_failed:" + excludedCustomersQ.error.message);
      const excludedTokenCustomersQ = await db.from("customers")
        .select("id", { count: "exact", head: true })
        .eq("status", "ACTIVE").eq("biller_id", activeUsername)
        .not("rbm_code", "ilike", "SAKOTA%")
        .in("id_pelanggan", Array.from(EXCLUDED_SYNC_IDPELS));
      if (excludedTokenCustomersQ.error) throw new Error("round_robin_excluded_token_customer_count_failed:" + excludedTokenCustomersQ.error.message);
      const periodBillingsQ = await db.from("billings")
        .select("id", { count: "exact", head: true })
        .eq("period", period).eq("biller_id", activeUsername);
      if (periodBillingsQ.error) throw new Error("round_robin_period_billing_count_failed:" + periodBillingsQ.error.message);
      const excludedBillingsQ = await db.from("billings")
        .select("id", { count: "exact", head: true })
        .eq("period", period).eq("biller_id", activeUsername)
        .ilike("rbm_code", "SAKOTA%");
      if (excludedBillingsQ.error) throw new Error("round_robin_excluded_billing_count_failed:" + excludedBillingsQ.error.message);
      const excludedTokenBillingsQ = await db.from("billings")
        .select("id,customers!inner(id_pelanggan)", { count: "exact", head: true })
        .eq("period", period).eq("biller_id", activeUsername)
        .not("rbm_code", "ilike", "SAKOTA%")
        .in("customers.id_pelanggan", Array.from(EXCLUDED_SYNC_IDPELS));
      if (excludedTokenBillingsQ.error) throw new Error("round_robin_excluded_token_billing_count_failed:" + excludedTokenBillingsQ.error.message);
      const eligibleCustomers = Math.max(0,
        Number(activeCustomersQ.count || 0) -
        Number(excludedCustomersQ.count || 0) -
        Number(excludedTokenCustomersQ.count || 0));
      const eligibleBillings = Math.max(0,
        Number(periodBillingsQ.count || 0) -
        Number(excludedBillingsQ.count || 0) -
        Number(excludedTokenBillingsQ.count || 0));
      const rawMissingRemaining = Math.max(0, eligibleCustomers - eligibleBillings);
      // Missing records that received a genuine provider 400 are deferred during
      // exponential cooldown, so one invalid/temporarily rejected IDPEL cannot pin
      // all 21 priority users. They remain missing and are retried when due.
      const finalizeMissingRetryKey = "pitu_missing_retry_" + activeUsername.replace(/[^A-Za-z0-9_]/g, "_");
      const finalizeMissingRetryQ = await db.from("system_configuration").select("config_value")
        .eq("config_key", finalizeMissingRetryKey).maybeSingle();
      if (finalizeMissingRetryQ.error) throw new Error("round_robin_missing_retry_lookup_failed:" + finalizeMissingRetryQ.error.message);
      const finalizeMissingRetryState = (finalizeMissingRetryQ.data?.config_value?.failed_idpels && typeof finalizeMissingRetryQ.data.config_value.failed_idpels === "object")
        ? finalizeMissingRetryQ.data.config_value.failed_idpels : {};
      const finalizeNowMs = Date.now();
      const coolingIdpels = Object.entries(finalizeMissingRetryState)
        .filter(([_, state]: any) => String(state?.period || period) === period && !state?.terminal && state?.next_retry_at && Date.parse(String(state.next_retry_at)) > finalizeNowMs)
        .map(([idpel]) => String(idpel)).filter(Boolean).slice(0, 250);
      let deferredMissingInCooldown = 0;
      if (coolingIdpels.length) {
        const coolingCustomersQ = await db.from("customers")
          .select("id,id_pelanggan,rbm_code")
          .eq("status", "ACTIVE").eq("biller_id", activeUsername)
          .in("id_pelanggan", coolingIdpels);
        if (coolingCustomersQ.error) throw new Error("round_robin_cooling_customer_lookup_failed:" + coolingCustomersQ.error.message);
        const coolingCustomers = (coolingCustomersQ.data || []).filter((c: any) => {
          const rbm = String(c.rbm_code || "").trim().toUpperCase();
          return !isSharedSupervisorRbm(rbm);
        });
        const coolingCustomerIds = coolingCustomers.map((c: any) => String(c.id)).filter(Boolean);
        if (coolingCustomerIds.length) {
          const coolingBillingsQ = await db.from("billings").select("customer_id")
            .eq("period", period).eq("biller_id", activeUsername)
            .in("customer_id", coolingCustomerIds);
          if (coolingBillingsQ.error) throw new Error("round_robin_cooling_billing_lookup_failed:" + coolingBillingsQ.error.message);
          const coolingBilledIds = new Set((coolingBillingsQ.data || []).map((b: any) => String(b.customer_id)));
          deferredMissingInCooldown = coolingCustomers.filter((c: any) => !coolingBilledIds.has(String(c.id))).length;
        }
      }

      // Cooling candidates remain unresolved and keep the cursor on this username.
      // Only a logged terminal provider outcome can be excluded from missingRemaining.
      const terminalIdpels = Object.entries(finalizeMissingRetryState)
        .filter(([_, state]: any) => String(state?.period || "") === period && state?.terminal === true)
        .map(([idpel]) => String(idpel)).filter(Boolean).slice(0, 5000);
      let terminalMissingCount = 0;
      if (terminalIdpels.length) {
        const terminalCustomersQ = await db.from("customers")
          .select("id,id_pelanggan,rbm_code")
          .eq("status", "ACTIVE").eq("biller_id", activeUsername)
          .in("id_pelanggan", terminalIdpels);
        if (terminalCustomersQ.error) throw new Error("round_robin_terminal_customer_lookup_failed:" + terminalCustomersQ.error.message);
        const terminalCustomers = (terminalCustomersQ.data || []).filter((c: any) => {
          const rbm = String(c.rbm_code || "").trim().toUpperCase();
          return !isSharedSupervisorRbm(rbm);
        });
        const terminalCustomerIds = terminalCustomers.map((c: any) => String(c.id)).filter(Boolean);
        if (terminalCustomerIds.length) {
          const terminalBillingsQ = await db.from("billings").select("customer_id")
            .eq("period", period).eq("biller_id", activeUsername)
            .in("customer_id", terminalCustomerIds);
          if (terminalBillingsQ.error) throw new Error("round_robin_terminal_billing_lookup_failed:" + terminalBillingsQ.error.message);
          const terminalBilledIds = new Set((terminalBillingsQ.data || []).map((b: any) => String(b.customer_id)));
          terminalMissingCount = terminalCustomers.filter((c: any) => !terminalBilledIds.has(String(c.id))).length;
        }
      }
      const missingRemaining = Math.max(0, rawMissingRemaining - terminalMissingCount);

      const exhausted = normalRemaining === 0 && retryRemaining === 0 && missingRemaining === 0;
      const nextIndex = (roundRobinStartIndex + 1) % priorityUsernames.length;
      let nextRemainderIndex = roundRobinRestCursor;
      // FAIR sweep: kursor maju TIAP BATCH (tidak menunggu satu username habis) —
      // `exhausted` tetap dihitung sebagai metrik kehabisan pekerjaan user kursor.
      roundRobinNextUsername = priorityUsernames[nextIndex];
      roundRobinUsernameCycleStartedAt = cycleStartedAt;

      if (!retryOnly)
      await db.from("system_configuration")
        .upsert({
          config_key: rrStateKey,
          config_value: {
            next_index: nextIndex,
            remainder_next_index: nextRemainderIndex,
            priority8_weighted_mode: false,
            schedule_index: nextIndex,
            active_index: roundRobinStartIndex,
            active_username: roundRobinNextUsername,
            last_username: activeUsername,
            username_exhausted: exhausted,
            rotation_reason: "FAIR_ROTATE_EACH_BATCH",
            normal_remaining: normalRemaining,
            retry_remaining: retryRemaining,
            missing_remaining: missingRemaining,
            missing_deferred_cooldown: deferredMissingInCooldown,
            terminal_missing_remaining: terminalMissingCount,
            raw_missing_remaining: rawMissingRemaining,
            slots_advanced: 1,
            active_period: period,
            routing_mode: "FAIR_INTERLEAVE_ALL_USERS",
            username_cycle_started_at: roundRobinUsernameCycleStartedAt,
            updated_at: new Date().toISOString()
          },
          description: "Pendingin fair-interleave: kursor melingkar seluruh username prioritas dan maju satu slot tiap batch.",
          is_active: true,
          updated_at: new Date().toISOString()
        }, { onConflict: "config_key" });
    }
    finalizeMs = Date.now() - finalizePhaseStartedAt;
    if (heartbeatTimer !== undefined) clearInterval(heartbeatTimer);
    const finalStatus = errors || budgetExceeded ? "COMPLETED_WITH_ERRORS" : "COMPLETED";
    const finalErrorCount = errors + (budgetExceeded ? 1 : 0);

    const providerThrottleCount = providerOutcomeCounts.timeout + providerOutcomeCounts.http429 + providerOutcomeCounts.http5xx;
    // Penilaian dilakukan per batch. Batch kecil tidak boleh dianggap degradasi
    // hanya karena satu timeout; rasio sukses transport yang menentukan.
    const completedCount = providerOutcomeCounts.success + providerOutcomeCounts.timeout +
      providerOutcomeCounts.http429 + providerOutcomeCounts.http5xx + providerOutcomeCounts.otherError;
    const had429 = providerOutcomeCounts.http429 > 0;
    // 429 adalah batas kuota kunci tunggal, bukan outage provider. Ia ditangani
    // oleh pacer global + pendinginan singkat; jangan ikut menciutkan batch atau
    // memberi cooldown 60 detik yang membuat job berikutnya kosong/error.
    const transportFailureCount = providerOutcomeCounts.timeout + providerOutcomeCounts.http5xx;
    const transportFailures = transportFailureCount + providerOutcomeCounts.otherError;
    const transportCompleted = providerOutcomeCounts.success + transportFailures;
    const transportSuccessRatio = transportCompleted > 0
      ? providerOutcomeCounts.success / transportCompleted
      : 1;
    const recoveredMinorDegradation =
      transportCompleted >= 3 &&
      !had429 &&
      providerOutcomeCounts.success >= 3 &&
      transportSuccessRatio >= 0.7;
    const repeatedProviderDegradation =
      (transportCompleted >= 3 && transportSuccessRatio < 0.5) ||
      transportFailureCount >= 3 ||
      // Batch kecil (2 baris) tidak boleh langsung dihukum karena satu timeout
      // yang diselingi sukses. Cooldown hanya untuk batch tanpa sukses atau
      // mayoritas gagal.
      (transportFailureCount >= 1 && providerOutcomeCounts.success === 0 && transportCompleted >= 2);
    const runtimeMs = Date.now() - jobStartedAt;
    // Budget habis (deadline/circuit) BUKAN degradasi provider. Mencampurnya
    // dengan penalti provider membuat umpan-balik: gap naik, batch menyusut,
    // job makin sering menyentuh deadline. Hanya degradasi provider nyata yang
    // mengubah gap/ceiling; budget sehat mempertahankan kecepatan dan batch
    // pulih pada siklus bersih berikutnya.
    const nextAdaptiveCeiling = repeatedProviderDegradation
      ? Math.max(MIN_CONCURRENCY, Math.min(adaptiveConcurrency, MAX_CONCURRENCY - 1))
      : Math.min(MAX_CONCURRENCY, Math.max(adaptiveConcurrency, INITIAL_CONCURRENCY));
    const nextRequestGapMs = repeatedProviderDegradation
      ? Math.min(MAX_REQUEST_GAP_MS, Math.max(adaptiveRequestGapMs + 1000, 3000))
      : (had429
          ? Math.min(MAX_REQUEST_GAP_MS, Math.max(adaptiveRequestGapMs + 500, 3000))
          : ((recoveredMinorDegradation && !budgetExceeded)
              ? Math.max(MIN_REQUEST_GAP_MS, adaptiveRequestGapMs - 750)
              : Math.max(MIN_REQUEST_GAP_MS, adaptiveRequestGapMs - 500)));
    // Batch hanya dipotong saat degradasi transport nyata, dan tidak langsung separuh.
    // Budget sehat tanpa percobaan (semua baris di-skip circuit/deadline)
    // mempertahankan limit; budget sehat dengan sebagian baris diproses hanya
    // memangkas ringan dengan lantai SAFE_BATCH_MIN agar tidak pernah terjebak batch kecil.
    const nextBatchLimit = (!requestedBiller && !retryOnly)
      ? (repeatedProviderDegradation
          ? Math.max(SAFE_BATCH_MIN, Math.floor(limit * 0.75))
          : (budgetExceeded
            ? (completedCount > 0
                ? Math.min(limit, DEFAULT_LIMIT, Math.max(SAFE_BATCH_MIN, Math.floor(processed * 1.4) + 2))
                : Math.min(SAFE_BATCH_MAX, limit))
            : Math.min(SAFE_BATCH_MAX, DEFAULT_LIMIT)))
      : Math.min(SAFE_BATCH_MAX, DEFAULT_LIMIT);
    // Jangan hapus cooldown yang masih aktif hanya karena batch ini seluruhnya
    // di-skip oleh circuit. Cooldown panjang hanya untuk degradasi transport;
    // 429 cukup memakai sisa pendinginan singkat circuit lokal.
    const adaptiveCooldownUntil = repeatedProviderDegradation
      ? new Date(Date.now() + PERSISTED_DEGRADATION_COOLDOWN_MS).toISOString()
      : (providerCircuitOpenUntil > Date.now()
          ? new Date(providerCircuitOpenUntil).toISOString()
          : null);
    const adaptiveUpsert = await db.from("system_configuration").upsert({
      config_key: providerAdaptiveStateKey(),
      config_value: {
        provider: configuredProviderLabel(),
        concurrency_ceiling: nextAdaptiveCeiling,
        request_gap_ms: nextRequestGapMs,
        batch_limit: nextBatchLimit,
        cooldown_until: adaptiveCooldownUntil,
        provider_pause: providerPauseEvent,
        last_provider_throttle_count: providerThrottleCount,
        last_outcomes: providerOutcomeCounts,
        updated_at: new Date().toISOString()
      },
      description: `Persistent adaptive ${configuredProviderLabel()} throughput state with circuit breaker/backpressure.`,
      is_active: true,
      updated_at: new Date().toISOString()
    }, { onConflict: "config_key" });
    if (adaptiveUpsert?.error) {
      console.error("ADAPTIVE_STATE_UPSERT_FAILED", JSON.stringify(adaptiveUpsert.error));
      await safeErrorLog(db, jobId, "ADAPTIVE_STATE", "ADAPTIVE_STATE_UPSERT_FAILED", JSON.stringify(adaptiveUpsert.error));
    }
    const roundRobinScope = (!requestedBiller && PRIORITY_ONLY && roundRobinNextUsername)
      ? `SYSTEM_PRIORITY_ROUND_ROBIN:${roundRobinNextUsername}`
      : (requestedBiller ? `BILLER:${requestedBiller}` : "SYSTEM_PRIORITY_ONLY");
    await db.from("sync_jobs").update({
      status: finalStatus,
      completed_at: new Date().toISOString(),
      total_records: processed,
      updated_records: updated,
      failed_records: errors,
      error_count: finalErrorCount,
      scope: roundRobinScope,
      metadata: {
        provider: effectiveProviderLabel(),
        provider_mode: providerModeLabel(),
        provider_breakdown: providerBreakdown(),
        provider_pause: providerPauseEvent,
        mode: "DIRECT_BILLING_STATUS",
        category_policy: "PROVIDER_PERIOD_RAW_PRIORITY",
        admin_policy: "PRESERVE_BILLER_DATABASE",
        provider_admin_policy: "AUDIT_ONLY_NOT_BILLING",
        ulp: laneUlp,
        processed,
        updated,
        paid,
        unpaid,
        errors,
        no_bill: noBill,
        selection_ms: selectionMs,
        provider_ms: providerElapsedMs,
        finalize_ms: finalizeMs,
        dbfetch_timeout_ms: DB_REQUEST_TIMEOUT_MS,
        candidate_query_concurrency: CANDIDATE_QUERY_CONCURRENCY,
        candidate_fetch_overscan: CANDIDATE_FETCH_OVERSCAN,
        row_processing_concurrency: ROW_PROCESSING_CONCURRENCY,
        provider_max_in_flight: providerMaxInFlight,
        adaptive_concurrency_final: adaptiveConcurrency,
        adaptive_request_gap_ms: adaptiveRequestGapMs,
        adaptive_next_ceiling: nextAdaptiveCeiling,
        adaptive_next_request_gap_ms: nextRequestGapMs,
        adaptive_next_batch_limit: nextBatchLimit,
        provider_outcomes: providerOutcomeCounts,
        provider_throttle_events: providerThrottleEvents,
        pacer_fallbacks: globalPacerFallbacks,
        runtime_ms: Date.now() - jobStartedAt,
        cooldown_skipped: cooldownSkipped,
        non_priority_skipped: nonPrioritySkipped,
        version_conflicts: versionConflicts,
        carry_close_deferred: carryCloseDeferredCount,
        paid_nominal_recovery_processed: paidNominalRecovery.processed,
        paid_nominal_recovery_resolved: paidNominalRecovery.resolved,
        paid_nominal_recovery_deferred: paidNominalRecovery.deferred,
        paid_nominal_recovery_errors: paidNominalRecovery.errors,
        paid_nominal_recovery_dead: paidNominalRecovery.dead,
        concurrency: MAX_CONCURRENCY,
        limit,
        retry_429: retry429,
        timeouts,
        revalidated_imports: revalidatedImports,
        created_missing_billings: createdMissingBillings,
        paid_nominal_backfilled_from_local_sources: paidNominalBackfilled,
        legacy_unpaid_zero_amounts_backfilled_from_provider: legacyUnpaidNominalBackfilled,
        paid_nominal_recovery_candidates: paidNominalBackfilled + paidNominalRecovery.processed,
        paid_no_amount_retry_disabled: DISABLE_PAID_NO_AMOUNT_RETRY,
        september_unpaid_audit_mode: period === "202609",
        paid_no_amount_recovery_cooldown_minutes: 30,
        import_revalidation_share: IMPORT_REVALIDATION_SHARE,
        missing_billing_share: MISSING_BILLING_SHARE,
        missing_scan_window: MISSING_SCAN_WINDOW,
        missing_provider_400_cooldown_minutes: MISSING_PROVIDER_400_COOLDOWN_MINUTES,
        recovery_400_cooldown_minutes: RECOVERY_400_COOLDOWN_MINUTES,
        recovery_idpels: RECOVERY_IDPELS,
        request_timeout_ms: providerRequestTimeoutMs(),
        adaptive_rate_control: "CIRCUIT_BREAKER_BACKPRESSURE",
        biller_username: requestedBiller,
        priority_usernames: priorityUsernames,
        priority_only: PRIORITY_ONLY,
        priority_status_filter: "UNPAID",
        priority_max_per_batch: PRIORITY_MAX_PER_BATCH,
        retry_priority_order: ["HTTP_429","REQUEST_TIMEOUT","HTTP_5XX","PROVIDER_HTTP_400","PAID_NO_AMOUNT","OTHER"],
        selection_mode: (!requestedBiller && PRIORITY_ONLY) ? "FAIR_INTERLEAVE_ALL_USERS" : "REQUESTED_BILLER",
        round_robin_start_username: (!requestedBiller && PRIORITY_ONLY) ? priorityUsernames[roundRobinStartIndex] : null,
        round_robin_next_username: (!requestedBiller && PRIORITY_ONLY) ? roundRobinNextUsername : null,
        round_robin_cycle_started_at: (!requestedBiller && PRIORITY_ONLY) ? roundRobinCycleStartedAt : null,
        round_robin_distribution: (!requestedBiller && PRIORITY_ONLY) ? roundRobinDistribution : null,
        round_robin_slot_advance: (!requestedBiller && PRIORITY_ONLY) ? (roundRobinNextUsername !== priorityUsernames[roundRobinStartIndex] ? 1 : 0) : null,
        retry_queue_enqueued: errors,
        dead_paid_closed: deadSweepResult.paid_closed,
        dead_transient_requeued: deadSweepResult.requeued,
        dead_requeue_enabled: deadSweepResult.requeue_enabled,
        dead_requeue_health: deadSweepResult.requeue_health,
        dead_retry_sweep_error: deadSweepResult.error,
        retry_queue_reserve_per_batch: RETRY_RESERVE_PER_BATCH,
        backpressure_active: backpressureActive,
        pending_due_count: pendingDueCount,
        backpressure_threshold: RETRY_BACKPRESSURE_THRESHOLD,
        safe_batch_min: SAFE_BATCH_MIN,
        safe_batch_max: SAFE_BATCH_MAX,
        retry_queue_max_attempts: RETRY_MAX_ATTEMPTS,
        fair_max_per_user_per_batch: FAIR_MAX_PER_USER_PER_BATCH,
        round_robin_mode: (!requestedBiller && PRIORITY_ONLY),
        round_robin_strategy: (!requestedBiller && PRIORITY_ONLY) ? "FAIR_INTERLEAVE_ALL_USERS" : null
      }
    }).eq("id", jobId);
    return json({ success:true, provider:effectiveProviderLabel(), provider_mode:providerModeLabel(), provider_breakdown:providerBreakdown(), period, processed, updated, paid, unpaid, errors, no_bill:noBill, cooldown_skipped:cooldownSkipped, non_priority_skipped:nonPrioritySkipped, version_conflicts:versionConflicts, budget_exhausted:budgetExceeded, max_job_runtime_ms:MAX_JOB_RUNTIME_MS, concurrency:MAX_CONCURRENCY, retry_429:retry429, timeouts, retry_queue_enqueued:errors, dead_paid_closed:deadSweepResult.paid_closed, dead_transient_requeued:deadSweepResult.requeued, dead_requeue_enabled:deadSweepResult.requeue_enabled, dead_requeue_health:deadSweepResult.requeue_health, dead_retry_sweep_error:deadSweepResult.error, retry_queue_max_attempts:RETRY_MAX_ATTEMPTS, retry_queue_reserve_per_batch:RETRY_RESERVE_PER_BATCH, fair_max_per_user_per_batch:FAIR_MAX_PER_USER_PER_BATCH, revalidated_imports:revalidatedImports, created_missing_billings:createdMissingBillings, paid_nominal_backfilled_from_local_sources:paidNominalBackfilled, paid_nominal_recovery:paidNominalRecovery, legacy_unpaid_zero_amounts_backfilled_from_provider:legacyUnpaidNominalBackfilled, import_revalidation_share:IMPORT_REVALIDATION_SHARE, missing_billing_share:MISSING_BILLING_SHARE, missing_scan_window:MISSING_SCAN_WINDOW, missing_provider_400_cooldown_minutes:MISSING_PROVIDER_400_COOLDOWN_MINUTES, import_revalidation_candidates:importRevalidationCandidates, missing_billing_candidates:missingBillingCandidates, biller_username:requestedBiller, priority_usernames:priorityUsernames, priority_status_filter:"UNPAID", priority_max_per_batch:PRIORITY_MAX_PER_BATCH, request_timeout_ms:providerRequestTimeoutMs(), inter_request_gap_ms:0, admin_policy:"PRESERVE_BILLER_DATABASE", selection_mode:(!requestedBiller && PRIORITY_ONLY) ? "FAIR_INTERLEAVE_ALL_USERS" : "REQUESTED_BILLER", round_robin_start_username:(!requestedBiller && PRIORITY_ONLY) ? priorityUsernames[roundRobinStartIndex] : null, round_robin_next_username:(!requestedBiller && PRIORITY_ONLY) ? roundRobinNextUsername : null, round_robin_cycle_started_at:(!requestedBiller && PRIORITY_ONLY) ? roundRobinCycleStartedAt : null, round_robin_distribution:(!requestedBiller && PRIORITY_ONLY) ? roundRobinDistribution : null, round_robin_mode:(!requestedBiller && PRIORITY_ONLY), provider_pause:providerPauseEvent });
  } catch (e) {
    if (heartbeatTimer !== undefined) clearInterval(heartbeatTimer);
    // Jangan hilangkan provider_pause jika job gagal sebelum finalize: pause DigiPro
    // harus tetap terbaca oleh invocation berikutnya sampai masa pause berakhir.
    if (providerPauseEvent && pacerDb) {
      try {
        await pacerDb.from("system_configuration").upsert({
          config_key: providerAdaptiveStateKey(),
          config_value: {
            provider: configuredProviderLabel(),
            concurrency_ceiling: adaptiveConcurrency,
            request_gap_ms: adaptiveRequestGapMs,
            batch_limit: limit,
            cooldown_until: providerCircuitOpenUntil > Date.now()
              ? new Date(providerCircuitOpenUntil).toISOString()
              : null,
            provider_pause: providerPauseEvent,
            last_provider_throttle_count: providerThrottleEvents,
            last_outcomes: providerOutcomeCounts,
            updated_at: new Date().toISOString(),
          },
          description: `Persistent adaptive ${configuredProviderLabel()} throughput state with circuit breaker/backpressure.`,
          is_active: true,
          updated_at: new Date().toISOString(),
        }, { onConflict: "config_key" });
      } catch (_) {}
    }
    await db.from("sync_jobs").update({ status:"FAILED", completed_at:new Date().toISOString(), error_count:1, metadata:{provider:effectiveProviderLabel(), provider_mode:providerModeLabel(), provider_breakdown:providerBreakdown(), provider_pause:providerPauseEvent, mode:"DIRECT_BILLING_STATUS", category_policy:"PROVIDER_PERIOD_RAW_PRIORITY", admin_policy:"PRESERVE_BILLER_DATABASE", provider_admin_policy:"AUDIT_ONLY_NOT_BILLING", concurrency:MAX_CONCURRENCY, request_timeout_ms:providerRequestTimeoutMs(), inter_request_gap_ms:0, max_job_runtime_ms:MAX_JOB_RUNTIME_MS, max_concurrency:MAX_CONCURRENCY, initial_concurrency:INITIAL_CONCURRENCY, adaptive_concurrency_final:adaptiveConcurrency, adaptive_request_gap_ms:adaptiveRequestGapMs, initial_request_gap_ms:INITIAL_REQUEST_GAP_MS, provider_in_flight_max:providerMaxInFlight, provider_outcomes:providerOutcomeCounts, provider_throttle_events:providerThrottleEvents, adaptive_batch_limit_used:limit, runtime_ms:(Date.now()-jobStartedAt), recommended_batch_next:limit, biller_username:requestedBiller, ulp:laneUlp, priority_usernames:priorityUsernames, priority_status_filter:"UNPAID", priority_max_per_batch:PRIORITY_MAX_PER_BATCH, selection_mode:(!requestedBiller && PRIORITY_ONLY) ? "FAIR_INTERLEAVE_ALL_USERS" : "REQUESTED_BILLER", round_robin_next_username:(!requestedBiller && PRIORITY_ONLY) ? roundRobinNextUsername : null, round_robin_cycle_started_at:(!requestedBiller && PRIORITY_ONLY) ? roundRobinCycleStartedAt : null, error:String(e)} }).eq("id",jobId);
    return json({error:String(e)},500);
  }
});