#!/usr/bin/env node
/**
 * =====================================================================================
 * IAK RECONCILE — menandai tagihan UNPAID yang menurut IAK sudah lunas.
 * -------------------------------------------------------------------------------------
 * Aturan keselamatan (semua aktif secara default):
 *   * DRY-RUN: tidak ada tulisan apa pun kecuali `--apply` diberikan eksplisit.
 *   * Jalur tulis resmi: RPC `apply_billing_write` (optimistic version + audit +
 *     trigger DB). Tidak pernah UPDATE mentah.
 *   * Cakupan: hanya baris `status = UNPAID` dan `irisan_kind != IRISAN_CARRY`.
 *   * Batas batch: default 200, maksimum keras 1000 per pemanggilan.
 *   * Idempotent: baris yang sudah PAID tidak pernah dipilih lagi; audit memakai
 *     upsert on conflict `(period, idpel)`; penulisan ulang menghasilkan no-op.
 *   * Audit memakai enum yang sah: 01 -> PAID, 00 -> VALID, lainnya -> ERROR.
 *   * Every-state record: setiap perubahan menulis before-state ke log JSONL yang
 *     bisa dipakai `--rollback`.
 *
 * Pemakaian:
 *   node scripts/iak-reconcile.mjs --period 202609 --limit 200            # dry-run
 *   node scripts/iak-reconcile.mjs --period 202609 --limit 200 --apply
 *   node scripts/iak-reconcile.mjs --rollback iak-reconcile-<ts>.jsonl --apply
 *
 * Env: SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, IAK_USERNAME, IAK_API_KEY,
 *      IAK_MODE (production|sandbox), IAK_PLN_PRODUCT_CODE, IAK_TIMEOUT_MS.
 */
import { appendFileSync, existsSync, readFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { tmpdir } from "node:os";
import { join } from "node:path";

const HARD_MAX_BATCH = 1000;
const DEFAULT_LIMIT = 200;
const DEFAULT_CONCURRENCY = 5;
const HARD_MAX_CONCURRENCY = 8;

function parseArgs(argv) {
  const out = { apply: false, period: null, limit: DEFAULT_LIMIT, concurrency: DEFAULT_CONCURRENCY, rollback: null, log: null, idpel: null };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if (a === "--apply") out.apply = true;
    else if (a === "--dry-run") out.apply = false;
    else if (a === "--period") out.period = String(argv[++i] ?? "");
    else if (a === "--limit") out.limit = Number(argv[++i]);
    else if (a === "--concurrency") out.concurrency = Number(argv[++i]);
    else if (a === "--rollback") out.rollback = String(argv[++i] ?? "");
    else if (a === "--log") out.log = String(argv[++i] ?? "");
    else if (a === "--idpel") out.idpel = String(argv[++i] ?? "");
    else if (a === "--help" || a === "-h") out.help = true;
    else throw new Error(`argumen tidak dikenal: ${a}`);
  }
  return out;
}

function usage() {
  return [
    "iak-reconcile [--period YYYYMM] [--limit N] [--concurrency N] [--idpel LIST] [--apply] [--log FILE]",
    "  --idpel: batasi ke IDPEL tertentu (dipisah koma), mis. --idpel 535110011805,535111586916",
    "iak-reconcile --rollback FILE [--apply]",
    "",
    `Default: dry-run, limit ${DEFAULT_LIMIT} (maks ${HARD_MAX_BATCH}), concurrency ${DEFAULT_CONCURRENCY} (maks ${HARD_MAX_CONCURRENCY}).`,
  ].join("\n");
}

const args = parseArgs(process.argv.slice(2));
if (args.help) { console.log(usage()); process.exit(0); }

const SB = (process.env.SUPABASE_URL ?? "").replace(/\/$/, "");
const KEY = process.env.SUPABASE_SERVICE_ROLE_KEY ?? "";
if (!SB || !KEY) { console.error(JSON.stringify({ error: "SUPABASE_URL / SUPABASE_SERVICE_ROLE_KEY belum diset" })); process.exit(2); }
const HEADERS = { apikey: KEY, Authorization: `Bearer ${KEY}`, "Content-Type": "application/json" };

const IAK_URL = (process.env.IAK_MODE ?? "production").toLowerCase() === "sandbox"
  ? "https://testpostpaid.mobilepulsa.net/api/v1/bill/check"
  : "https://postpaid.iak.id/api/v1/bill/check";
const IAK_CODE = process.env.IAK_PLN_PRODUCT_CODE || "PLNPOSTPAID";
const IAK_TIMEOUT = Number(process.env.IAK_TIMEOUT_MS ?? 45000) || 45000;

const logPath = args.log || join(tmpdir(), `iak-reconcile-${new Date().toISOString().replace(/[:.]/g, "-")}.jsonl`);

function log(entry) {
  if (!args.apply) return;
  appendFileSync(logPath, JSON.stringify(entry) + "\n");
}

async function sbJson(path, init) {
  const res = await fetch(`${SB}${path}`, init);
  const text = await res.text();
  let body = null;
  try { body = text ? JSON.parse(text) : null; } catch { body = text; }
  return { ok: res.ok, status: res.status, body };
}

async function applyBillingWrite({ billingId, expectedVersion, patch, reason, allowPaidOverride = false }) {
  const res = await sbJson("/rest/v1/rpc/apply_billing_write", {
    method: "POST",
    headers: HEADERS,
    body: JSON.stringify({
      p_billing_id: billingId,
      p_expected_version: Number(expectedVersion),
      p_patch: patch,
      p_writer: "WORKER",
      p_job_id: null,
      p_reason: reason,
      p_allow_paid_override: allowPaidOverride,
    }),
  });
  const body = res.body ?? {};
  return { ok: body?.ok === true, code: body?.code ?? (res.ok ? "UNKNOWN" : `HTTP_${res.status}`), body };
}

async function iakInquiry(idpel) {
  const ref = `RC${Date.now()}${Math.random().toString(36).slice(2, 7).toUpperCase()}`;
  const sign = createHash("md5").update(`${process.env.IAK_USERNAME ?? ""}${process.env.IAK_API_KEY ?? ""}${ref}`).digest("hex");
  const started = Date.now();
  const ac = new AbortController();
  const timer = setTimeout(() => ac.abort(), IAK_TIMEOUT);
  try {
    const res = await fetch(IAK_URL, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        commands: "inq-pasca",
        username: process.env.IAK_USERNAME,
        code: IAK_CODE,
        hp: idpel,
        ref_id: ref,
        sign,
      }),
      signal: ac.signal,
    });
    const json = await res.json().catch(() => null);
    const d = json?.data ?? null;
    return {
      http: res.status,
      ms: Date.now() - started,
      rescode: d?.response_code == null ? null : String(d.response_code),
      message: d?.message ? String(d.message).slice(0, 120) : null,
      trId: d?.tr_id ?? null,
      nominal: d?.nominal ?? null,
      admin: d?.admin ?? null,
      price: d?.price ?? null,
      periodRaw: d?.period ?? null,
      standMeter: d?.desc?.stand_meter ?? null,
    };
  } catch (error) {
    return { http: 0, ms: Date.now() - started, rescode: "TIMEOUT", message: String(error?.name ?? error).slice(0, 80), trId: null };
  } finally {
    clearTimeout(timer);
  }
}

/** Enum `validation_status` yang sah: VALID | PAID | PAID_NO_AMOUNT | REJECTED | ERROR. */
function auditStatusFor(rescode) {
  if (rescode === "01") return "PAID";
  if (rescode === "00") return "VALID";
  return "ERROR";
}

async function upsertAudit({ row, idpel, period, r, source }) {
  const body = [{
    period,
    idpel,
    customer_id: row.customer_id ?? null,
    biller_id: row.biller_id ?? null,
    provider_status: r.rescode === "01" ? "PAID" : r.rescode === "00" ? "SUCCESS" : "ERROR",
    provider_http_status: r.http || null,
    provider_rescode: r.rescode,
    provider_reason: r.message,
    provider_reference: r.trId == null ? null : String(r.trId),
    provider_period_raw: r.periodRaw == null ? null : String(r.periodRaw),
    provider_amount: r.nominal ?? null,
    provider_admin: r.admin ?? null,
    provider_total: r.price ?? null,
    validation_status: auditStatusFor(r.rescode),
    last_queried_at: new Date().toISOString(),
    metadata: { source, provider: "IAK", elapsed_ms: r.ms, attempts: 1 },
    stand_meter: r.standMeter ? String(r.standMeter) : null,
  }];
  const res = await sbJson("/rest/v1/pitu_inquiry_audit?on_conflict=period,idpel", {
    method: "POST",
    headers: { ...HEADERS, Prefer: "resolution=merge-duplicates,return=minimal" },
    body: JSON.stringify(body),
  });
  return res.ok ? { ok: true } : { ok: false, error: `${res.status}` };
}

async function pickCandidates(period, limit, idpels = []) {
  const qs = new URLSearchParams({
    select: "id,version,period,status,irisan_kind,amount,customer_id,biller_id,customers!inner(id_pelanggan)",
    period: `eq.${period}`,
    status: "eq.UNPAID",
    order: "synced_at.asc.nullslast,id.asc",
    limit: String(limit),
  });
  // Filter opsional: hanya baris untuk IDPEL yang diminta (dipakai saat mengoreksi
  // baris tertentu; tetap melewati jalur inquiry + apply_billing_write yang sama).
  if (idpels.length) qs.set("customers.id_pelanggan", `in.(${idpels.join(",")})`);
  const res = await sbJson(`/rest/v1/billings?${qs.toString()}`, { headers: HEADERS });
  if (!res.ok) throw new Error(`candidate_lookup_failed:${res.status}`);
  return (res.body ?? []).filter((row) => String(row.irisan_kind ?? "").toUpperCase() !== "IRISAN_CARRY");
}

async function runReconcile() {
  const period = args.period ?? "";
  if (!/^\d{6}$/.test(period)) { console.error(JSON.stringify({ error: "--period wajib YYYYMM" })); process.exit(2); }
  const limit = Math.max(1, Math.min(HARD_MAX_BATCH, Number.isFinite(args.limit) && args.limit > 0 ? args.limit : DEFAULT_LIMIT));
  const concurrency = Math.max(1, Math.min(HARD_MAX_CONCURRENCY, Number.isFinite(args.concurrency) && args.concurrency > 0 ? args.concurrency : DEFAULT_CONCURRENCY));

  const idpels = String(args.idpel ?? "").split(/[,\s]+/).map((s) => s.trim()).filter(Boolean);
  if (idpels.length && !idpels.every((v) => /^\d{6,20}$/.test(v))) {
    console.error(JSON.stringify({ error: "--idpel harus berupa angka (pisahkan dengan koma)" }));
    process.exit(2);
  }
  const rows = await pickCandidates(period, limit, idpels);
  const result = { event: "iak_reconcile", dryRun: !args.apply, period, limit, concurrency, idpel_filter: idpels.length ? idpels : null, candidates: rows.length, paid: 0, stillUnpaid: 0, errors: 0, writes: 0, writeFails: 0, versionConflicts: 0, auditFails: 0, details: [] };

  let cursor = 0;
  async function worker() {
    for (;;) {
      const index = cursor++;
      if (index >= rows.length) return;
      const row = rows[index];
      const idpel = String(row.customers?.id_pelanggan ?? "").trim();
      if (!idpel) { result.errors++; result.details.push({ id: row.id, error: "NO_IDPEL" }); continue; }

      const r = await iakInquiry(idpel);
      const entry = { id: row.id, idpel, rescode: r.rescode, ms: r.ms };

      if (r.rescode === "01") result.paid++;
      else if (r.rescode === "00") result.stillUnpaid++;
      else result.errors++;

      if (!args.apply) { result.details.push(entry); continue; }

      const audit = await upsertAudit({ row, idpel, period, r, source: "IAK_RECONCILE" });
      if (!audit.ok) { result.auditFails++; entry.audit = audit.error; }

      if (r.rescode === "01") {
        log({ at: new Date().toISOString(), kind: "before", billing_id: row.id, idpel, period, version: row.version, status: row.status, amount: row.amount, tr_id: r.trId });
        const now = new Date().toISOString();
        let write = await applyBillingWrite({
          billingId: row.id,
          expectedVersion: row.version,
          patch: { status: "PAID", synced_at: now, updated_at: now },
          reason: "IAK_RECONCILE_PAID_01",
        });
        if (!write.ok && write.code === "VERSION_CONFLICT") {
          result.versionConflicts++;
          const fresh = await sbJson(`/rest/v1/billings?id=eq.${row.id}&select=version,status`, { headers: HEADERS });
          const current = Array.isArray(fresh.body) ? fresh.body[0] : null;
          if (current && String(current.status).toUpperCase() === "UNPAID") {
            write = await applyBillingWrite({
              billingId: row.id,
              expectedVersion: current.version,
              patch: { status: "PAID", synced_at: now, updated_at: now },
              reason: "IAK_RECONCILE_PAID_01",
            });
          }
        }
        entry.write = write.ok ? "PAID" : write.code;
        if (write.ok) result.writes++; else result.writeFails++;
      }
      result.details.push(entry);
      await new Promise((resolve) => setTimeout(resolve, 150));
    }
  }

  await Promise.all(Array.from({ length: Math.min(concurrency, Math.max(rows.length, 1)) }, () => worker()));

  const summary = { ...result };
  if (args.apply && result.writes > 0) summary.logPath = logPath;
  delete summary.details;
  console.log(JSON.stringify(summary));
  if (result.details.length && (result.errors > 0 || result.writeFails > 0)) {
    console.log(JSON.stringify({ problemDetails: result.details.filter((d) => d.error || d.write || d.audit).slice(0, 20) }));
  }
}

async function runRollback() {
  const file = args.rollback;
  if (!file || !existsSync(file)) { console.error(JSON.stringify({ error: `file rollback tidak ditemukan: ${file}` })); process.exit(2); }
  // Menerima JSONL maupun file JSON array; entri tanpa `kind` dianggap before-state.
  const raw = readFileSync(file, "utf8").trim();
  const parsed = raw.startsWith("[")
    ? JSON.parse(raw)
    : raw.split("\n").map((l) => l.trim()).filter(Boolean).map((l) => JSON.parse(l));
  const entries = (Array.isArray(parsed) ? parsed : [parsed])
    .filter((e) => e && typeof e === "object" && (!e.kind || e.kind === "before") && e.billing_id);
  const result = { event: "iak_rollback", dryRun: !args.apply, entries: entries.length, reverted: 0, skipped: 0, failed: 0, details: [] };

  for (const entry of entries) {
    const res = await sbJson(`/rest/v1/billings?id=eq.${entry.billing_id}&select=version,status`, { headers: HEADERS });
    const current = Array.isArray(res.body) ? res.body[0] : null;
    if (!current) { result.failed++; result.details.push({ id: entry.billing_id, error: "NOT_FOUND" }); continue; }
    if (String(current.status).toUpperCase() !== "PAID") { result.skipped++; result.details.push({ id: entry.billing_id, skip: `status=${current.status}` }); continue; }
    if (!args.apply) { result.reverted++; continue; }

    const now = new Date().toISOString();
    const write = await applyBillingWrite({
      billingId: entry.billing_id,
      expectedVersion: current.version,
      patch: { status: "UNPAID", synced_at: now, updated_at: now },
      reason: "IAK_RECONCILE_ROLLBACK",
      allowPaidOverride: true,
    });
    if (write.ok) { result.reverted++; log({ at: now, kind: "rollback", billing_id: entry.billing_id, idpel: entry.idpel, period: entry.period }); }
    else { result.failed++; result.details.push({ id: entry.billing_id, error: write.code }); }
  }
  console.log(JSON.stringify(result));
}

try {
  if (args.rollback) await runRollback();
  else await runReconcile();
} catch (error) {
  console.error(JSON.stringify({ event: "iak_reconcile_failed", message: String(error?.message ?? error) }));
  process.exit(1);
}
