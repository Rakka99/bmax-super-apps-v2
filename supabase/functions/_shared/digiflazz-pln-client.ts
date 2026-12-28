/**
 * =====================================================================================
 * DIGIFLAZZ SB PLN INQUIRY CLIENT + RESPONSE ADAPTER
 * -------------------------------------------------------------------------------------
 * Modul murni tanpa akses database. Kontrak Digiflazz:
 *   POST {DIGIFLAZZ_API_URL}
 *   body JSON: { commands: "inq-pasca", username, buyer_sku_code, customer_no, ref_id, testing?, sign }
 *   sign = md5(username + apiKey + ref_id)
 *   respons: { data: { ref_id, customer_no, name, code, admin, message, status, sn,
 *                       rc, balance, price, selling_price, desc: { tarif, daya,
 *                       lembar_tagihan, detail: [{ periode, nilai_tagihan, admin, denda }] } } }
 *
 * Respons mentah dinormalkan menjadi bentuk yang kompatibel dengan dua konsumen Bmax:
 *   1. `classifyStrict`/`classify` engine (membaca resp.data.{status,rescode,detail,data})
 *   2. `validatePituInquiry` worker manual (membaca response.{status,rescode} + response.data)
 *
 * Aturan fail-closed:
 *   * `price`/`selling_price` tidak dipakai sebagai nominal tagihan (bill principal),
 *     tetapi `price` tetap disimpan sebagai provider_cost (audit) di adapter PPOB;
 *   * `jumlah_tagihan_excl_fee` = Σ `nilai_tagihan` + Σ `denda` dari `desc.detail`
 *     (kontrak PituCode: denda sudah termasuk pokok tagihan, admin terpisah).
 *     Bukti production 2026-12-25: Digiflazz `nilai_tagihan` TIDAK termasuk denda
 *     (42131 + denda 3000 = 45131 = PituCode `jumlah_tagihan_excl_fee`), sehingga
 *     menjumlah `nilai_tagihan` saja akan menurunkan total tagihan Rp3.000;
 *   * admin tetap audit-only (`jumlah_admin`) dan tidak masuk nominal tagihan;
 *   * `denda` wajib tersimpan di audit (`jumlah_denda`); nilai non-numerik ditolak;
 *   * IDPEL/customer_no wajib exact match dengan request;
 *   * `lembar_tagihan` wajib konsisten dengan jumlah baris detail DAN jumlah periode;
 *   * respons consolidated Digiflazz production dapat berisi beberapa periode dalam satu
 *     `periode` dipisah koma (mis. "202611,202612") dan baris `{}` sebagai padding;
 *     baris padding hanya diterima persis objek kosong, bukan data setengah lengkap;
 *   * periode detail wajib valid, unik, berurutan;
 *   * field hilang/bertentangan -> respons ERROR tanpa nominal dan tanpa izin tulis.
 * =====================================================================================
 */

import { md5Hex } from "./md5.ts";
import {
  DEFAULT_DIGIFLAZZ_API_URL,
  DEFAULT_DIGIFLAZZ_INQUIRY_CODE,
  DEFAULT_DIGIFLAZZ_PAYMENT_CODE,
  DIGIFLAZZ_CLIENT_REASONS,
  classifyDigiflazzRc,
  isDigiflazzDocumentedFailureRc,
  isDigiflazzRefundableFailureRc,
  normalizeDigiflazzRc,
  type DigiflazzRcDisposition,
} from "./digiflazz-rc.ts";
import {
  normalizeBillingPeriod,
  normalizeIdpel,
  type PituProviderResponse,
} from "./pitu-validation.ts";

export type PituTransportError = "TIMEOUT" | "PROVIDER_ERROR" | null;

export type DigiflazzCommand = "inq-pasca" | "pay-pasca" | "status-pasca";

export type DigiflazzRequestPayload = {
  commands: DigiflazzCommand;
  username: string;
  buyer_sku_code: string;
  customer_no: string;
  ref_id: string;
  testing?: boolean;
  sign: string;
};

export type DigiflazzTransportMeta = {
  commands: DigiflazzCommand;
  code: string;
  customer_no: string;
  ref_id: string;
  testing?: boolean;
};

export type DigiflazzCallResult = {
  provider: "DIGIFLAZZ";
  raw: unknown;
  httpStatus: number | null;
  networkError: string | null;
  timeout: boolean;
  parseError: boolean;
  latencyMs: number;
  refId: string;
  request: DigiflazzTransportMeta;
  /** Hanya untuk status-pasca: request tidak dikirim ke provider. */
  skipped?: boolean;
  skipReason?: string | null;
};

export type DigiflazzProvidedResponse = PituProviderResponse & {
  status: "SUCCESS" | "ERROR";
  rescode: string | null;
  message: string;
  data: Record<string, unknown>;
  http_status: number | null;
  provider_reason?: string | null;
};

export type DigiflazzNormalizedInquiry = {
  response: DigiflazzProvidedResponse;
  /** null hanya bila RC 00 dan seluruh payload lolos validasi adapter. */
  reason: string | null;
  rc: string | null;
  disposition: DigiflazzRcDisposition | null;
  rawStatus: string | null;
  rawMessage: string | null;
  refId: string;
  httpStatus: number | null;
  timeout: boolean;
  parseError: boolean;
  networkError: string | null;
  raw: unknown;
};

export type DigiflazzProviderCallResult = {
  provider: "DIGIFLAZZ";
  response: DigiflazzProvidedResponse;
  transport: { error: PituTransportError; httpStatus: number | null };
  latencyMs: number;
  refId: string;
  reason: string | null;
  rc: string | null;
  raw: unknown;
};

const DEFAULT_DIGIFLAZZ_TIMEOUT_MS = 15_000;
const MIN_TIMEOUT_MS = 1_000;
const MAX_TIMEOUT_MS = 30_000;
const MONTH_LABELS = [
  "JAN", "FEB", "MAR", "APR", "MEI", "JUN",
  "JUL", "AGU", "SEP", "OKT", "NOV", "DES",
] as const;

let refSequence = 0;

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

function clampTimeout(value: unknown): number {
  const n = Number(value);
  if (!Number.isFinite(n) || n <= 0) return DEFAULT_DIGIFLAZZ_TIMEOUT_MS;
  return Math.max(MIN_TIMEOUT_MS, Math.min(MAX_TIMEOUT_MS, Math.floor(n)));
}

/** ref_id unik per request (dipakai juga untuk rekonsiliasi status-pasca). */
export function createDigiflazzRefId(nowMs = Date.now()): string {
  refSequence = (refSequence + 1) % 1_000_000;
  const rand = Math.floor(Math.random() * 0xffffffff).toString(16).padStart(8, "0");
  return `BMAX-${nowMs.toString(36)}-${refSequence.toString(36)}-${rand}`;
}

/** Tanda tangan resmi Digiflazz: md5(username + apiKey + ref_id). */
export function buildDigiflazzRequestSign(input: {
  username: string;
  apiKey: string;
  refId: string;
}): string {
  return md5Hex(`${input.username}${input.apiKey}${input.refId}`);
}

/** Alias kompatibilitas untuk request inquiry. */
export function buildDigiflazzInquirySign(input: {
  username: string;
  apiKey: string;
  refId: string;
}): string {
  return buildDigiflazzRequestSign(input);
}

function requireDigiflazzRefId(value: unknown): string {
  const refId = String(value ?? "").trim();
  if (!refId) throw new Error("DIGIFLAZZ_REF_REQUIRED");
  return refId;
}

/** Body request bertanda tangan; `testing` hanya dikirim sebagai boolean true bila diminta. */
function buildDigiflazzSignedPayload(input: {
  commands: DigiflazzCommand;
  username: string;
  apiKey: string;
  code: string;
  idpel: string;
  refId: string;
  testing?: boolean;
}): DigiflazzRequestPayload {
  const payload: DigiflazzRequestPayload = {
    commands: input.commands,
    username: input.username,
    buyer_sku_code: input.code,
    customer_no: String(input.idpel).replace(/\s+/g, "").trim(),
    ref_id: input.refId,
    sign: buildDigiflazzRequestSign({
      username: input.username,
      apiKey: input.apiKey,
      refId: input.refId,
    }),
  };
  if (input.testing === true) payload.testing = true;
  return payload;
}

/** Body request `inq-pasca`; `testing` hanya dikirim sebagai boolean true bila diminta. */
export function buildDigiflazzInquiryPayload(input: {
  username: string;
  apiKey: string;
  inquiryCode?: string | null;
  idpel: string;
  refId: string;
  testing?: boolean;
}): DigiflazzRequestPayload {
  return buildDigiflazzSignedPayload({
    ...input,
    commands: "inq-pasca",
    code: String(input.inquiryCode ?? "").trim() || DEFAULT_DIGIFLAZZ_INQUIRY_CODE,
  });
}

/** Body request `pay-pasca`; ref_id WAJIB sama dengan ref_id inquiry yang tersimpan. */
export function buildDigiflazzPayPayload(input: {
  username: string;
  apiKey: string;
  paymentCode?: string | null;
  idpel: string;
  refId: string;
  testing?: boolean;
}): DigiflazzRequestPayload {
  const refId = requireDigiflazzRefId(input.refId);
  return buildDigiflazzSignedPayload({
    ...input,
    commands: "pay-pasca",
    code: String(input.paymentCode ?? "").trim() || DEFAULT_DIGIFLAZZ_PAYMENT_CODE,
    refId,
  });
}

/** Body request `status-pasca`; ref_id WAJIB sama dengan transaksi pay-pasca. */
export function buildDigiflazzStatusPayload(input: {
  username: string;
  apiKey: string;
  paymentCode?: string | null;
  idpel: string;
  refId: string;
  testing?: boolean;
}): DigiflazzRequestPayload {
  const refId = requireDigiflazzRefId(input.refId);
  return buildDigiflazzSignedPayload({
    ...input,
    commands: "status-pasca",
    code: String(input.paymentCode ?? "").trim() || DEFAULT_DIGIFLAZZ_PAYMENT_CODE,
    refId,
  });
}

function redactNetworkError(error: unknown): string {
  if (error instanceof Error) return `${error.name}: ${error.message}`.slice(0, 300);
  return String(error ?? "network_error").slice(0, 300);
}

function transportMetaOf(payload: DigiflazzRequestPayload): DigiflazzTransportMeta {
  const meta: DigiflazzTransportMeta = {
    commands: payload.commands,
    code: payload.buyer_sku_code,
    customer_no: payload.customer_no,
    ref_id: payload.ref_id,
  };
  if (payload.testing === true) meta.testing = true;
  return meta;
}

/** Kirim satu request transaksi Digiflazz (POST JSON). Tidak melakukan retry/DB. */
async function postDigiflazzPayload(input: {
  payload: DigiflazzRequestPayload;
  refId: string;
  url?: string | null;
  timeoutMs?: number | null;
  fetchImpl?: typeof fetch;
}): Promise<DigiflazzCallResult> {
  const url = String(input.url ?? "").trim() || DEFAULT_DIGIFLAZZ_API_URL;
  const timeoutMs = clampTimeout(input.timeoutMs);
  const payload = input.payload;
  const requestMeta = transportMetaOf(payload);
  const refId = input.refId;

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort("digiflazz_request_timeout"), timeoutMs);
  const startedAt = Date.now();
  const fetchImpl = input.fetchImpl ?? fetch;

  try {
    const res = await fetchImpl(url, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Accept: "application/json",
      },
      body: JSON.stringify(payload),
      signal: controller.signal,
    });
    const text = await res.text();
    let raw: unknown = null;
    let parseError = false;
    if (text.trim()) {
      try {
        raw = JSON.parse(text);
      } catch {
        parseError = true;
      }
    } else {
      parseError = true;
    }
    return {
      provider: "DIGIFLAZZ",
      raw,
      httpStatus: res.status || null,
      networkError: null,
      timeout: false,
      parseError,
      latencyMs: Date.now() - startedAt,
      refId,
      request: requestMeta,
      skipped: false,
      skipReason: null,
    };
  } catch (error) {
    const message = redactNetworkError(error);
    const aborted = (error instanceof Error && (error.name === "AbortError" || /abort/i.test(error.message)))
      || /digiflazz_request_timeout|timed?\s*out/i.test(message);
    return {
      provider: "DIGIFLAZZ",
      raw: null,
      httpStatus: aborted ? 408 : null,
      networkError: aborted ? null : message,
      timeout: aborted,
      parseError: false,
      latencyMs: Date.now() - startedAt,
      refId,
      request: requestMeta,
      skipped: false,
      skipReason: null,
    };
  } finally {
    clearTimeout(timer);
  }
}

/** Panggil `inq-pasca` Digiflazz. Tidak melakukan retry/DB. */
export async function callDigiflazzInquiry(input: {
  url?: string | null;
  username: string;
  apiKey: string;
  inquiryCode?: string | null;
  idpel: string;
  timeoutMs?: number | null;
  testing?: boolean;
  refId?: string | null;
  fetchImpl?: typeof fetch;
}): Promise<DigiflazzCallResult> {
  const refId = String(input.refId ?? "").trim() || createDigiflazzRefId();
  const payload = buildDigiflazzInquiryPayload({
    username: input.username,
    apiKey: input.apiKey,
    inquiryCode: input.inquiryCode,
    idpel: input.idpel,
    refId,
    testing: input.testing,
  });
  return postDigiflazzPayload({
    payload,
    refId,
    url: input.url,
    timeoutMs: input.timeoutMs,
    fetchImpl: input.fetchImpl,
  });
}

/**
 * Panggil `pay-pasca` Digiflazz. `refId` wajib adalah ref_id inquiry yang sudah
 * tersimpan (bukan ref_id lokal klien) agar pay dan status merujuk transaksi yang sama.
 */
export async function callDigiflazzPay(input: {
  url?: string | null;
  username: string;
  apiKey: string;
  paymentCode?: string | null;
  idpel: string;
  timeoutMs?: number | null;
  testing?: boolean;
  refId: string;
  fetchImpl?: typeof fetch;
}): Promise<DigiflazzCallResult> {
  const refId = requireDigiflazzRefId(input.refId);
  const payload = buildDigiflazzPayPayload({
    username: input.username,
    apiKey: input.apiKey,
    paymentCode: input.paymentCode,
    idpel: input.idpel,
    refId,
    testing: input.testing,
  });
  return postDigiflazzPayload({
    payload,
    refId,
    url: input.url,
    timeoutMs: input.timeoutMs,
    fetchImpl: input.fetchImpl,
  });
}

export const DIGIFLAZZ_STATUS_MAX_AGE_DAYS = 90;
export const DIGIFLAZZ_STATUS_REASONS = {
  TOO_OLD: "DIGIFLAZZ_STATUS_TOO_OLD",
  AGE_UNKNOWN: "DIGIFLAZZ_STATUS_AGE_UNKNOWN",
} as const;

function parseReferenceTimestamp(value: string | number | Date | null | undefined): number | null {
  if (value instanceof Date) return Number.isFinite(value.getTime()) ? value.getTime() : null;
  if (typeof value === "number") return Number.isFinite(value) ? value : null;
  if (typeof value === "string" && value.trim()) {
    const parsed = Date.parse(value.trim());
    return Number.isFinite(parsed) ? parsed : null;
  }
  return null;
}

/**
 * status-pasca Digiflazz DILARANG untuk transaksi > 90 hari karena dapat membuat
 * transaksi BARU. Usia tidak diketahui juga fail-closed (tidak dikirim).
 */
export function evaluateDigiflazzStatusAge(input: {
  referenceCreatedAt?: string | number | Date | null;
  nowMs?: number;
  maxAgeDays?: number;
}): { allowed: boolean; reason: string | null; ageDays: number | null } {
  const created = parseReferenceTimestamp(input.referenceCreatedAt);
  if (created === null) {
    return { allowed: false, reason: DIGIFLAZZ_STATUS_REASONS.AGE_UNKNOWN, ageDays: null };
  }
  const nowMsRaw = input.nowMs;
  const nowMs = typeof nowMsRaw === "number" && Number.isFinite(nowMsRaw) ? nowMsRaw : Date.now();
  const maxAgeDaysRaw = Number(input.maxAgeDays);
  const maxAgeDays = Number.isFinite(maxAgeDaysRaw) && maxAgeDaysRaw > 0
    ? maxAgeDaysRaw
    : DIGIFLAZZ_STATUS_MAX_AGE_DAYS;
  const ageMs = nowMs - created;
  if (ageMs > maxAgeDays * 86_400_000) {
    return { allowed: false, reason: DIGIFLAZZ_STATUS_REASONS.TOO_OLD, ageDays: ageMs / 86_400_000 };
  }
  return { allowed: true, reason: null, ageDays: ageMs / 86_400_000 };
}

/** Panggil `status-pasca` Digiflazz dengan ref_id transaksi yang sama + guard 90 hari. */
export async function callDigiflazzStatus(input: {
  url?: string | null;
  username: string;
  apiKey: string;
  paymentCode?: string | null;
  idpel: string;
  timeoutMs?: number | null;
  testing?: boolean;
  refId: string;
  referenceCreatedAt?: string | number | Date | null;
  nowMs?: number;
  maxAgeDays?: number;
  fetchImpl?: typeof fetch;
}): Promise<DigiflazzCallResult> {
  const refId = requireDigiflazzRefId(input.refId);
  const payload = buildDigiflazzStatusPayload({
    username: input.username,
    apiKey: input.apiKey,
    paymentCode: input.paymentCode,
    idpel: input.idpel,
    refId,
    testing: input.testing,
  });
  const age = evaluateDigiflazzStatusAge({
    referenceCreatedAt: input.referenceCreatedAt,
    nowMs: input.nowMs,
    maxAgeDays: input.maxAgeDays,
  });
  if (!age.allowed) {
    return {
      provider: "DIGIFLAZZ",
      raw: null,
      httpStatus: null,
      networkError: null,
      timeout: false,
      parseError: false,
      latencyMs: 0,
      refId,
      request: transportMetaOf(payload),
      skipped: true,
      skipReason: age.reason,
    };
  }
  return postDigiflazzPayload({
    payload,
    refId,
    url: input.url,
    timeoutMs: input.timeoutMs,
    fetchImpl: input.fetchImpl,
  });
}

function parseMoney(value: unknown): number | null {
  if (value === null || value === undefined || value === "") return null;
  if (typeof value === "number") return Number.isFinite(value) && value >= 0 ? value : null;
  const text = String(value).trim().replace(/^(rp|idr)\.?\s*/i, "");
  if (!text) return null;
  if (/^\d+$/.test(text)) {
    const n = Number(text);
    return Number.isFinite(n) ? n : null;
  }
  if (/^\d{1,3}(\.\d{3})+$/.test(text) || /^\d{1,3}(,\d{3})+$/.test(text)) {
    const n = Number(text.replace(/[.,]/g, ""));
    return Number.isFinite(n) ? n : null;
  }
  if (/^\d+[.,]\d{1,2}$/.test(text)) {
    const n = Number(text.replace(",", "."));
    return Number.isFinite(n) ? n : null;
  }
  return null;
}

function parseCount(value: unknown): number | null {
  if (typeof value === "number") {
    return Number.isInteger(value) && value >= 0 ? value : null;
  }
  if (typeof value === "string" && /^\d+$/.test(value.trim())) {
    const n = Number(value.trim());
    return Number.isInteger(n) && n >= 0 ? n : null;
  }
  return null;
}

/**
 * `desc.detail[].periode` production dapat berupa satu periode ("202612") atau
 * daftar periode consolidated dipisah koma ("202611,202612"). Koma di dalam satu
 * baris berarti SATU agregat nominal untuk seluruh periode tersebut.
 */
function parseDetailPeriods(value: unknown): string[] | null {
  if (value === null || value === undefined) return null;
  const text = String(value).trim();
  if (!text) return null;
  const tokens = text.split(",").map((token) => token.trim());
  if (tokens.some((token) => token === "")) return null;
  const periods: string[] = [];
  for (const token of tokens) {
    const period = normalizeBillingPeriod(token);
    if (!period || periods.includes(period)) return null;
    periods.push(period);
  }
  return periods.length > 0 ? periods : null;
}

function periodIndex(period: string): number {
  return Number(period.slice(0, 4)) * 12 + (Number(period.slice(4, 6)) - 1);
}

function buildPeriodLabel(months: readonly string[]): string {
  const labelOf = (period: string) => {
    const month = Number(period.slice(4, 6));
    return `${MONTH_LABELS[month - 1]} ${period.slice(0, 4)}`;
  };
  if (months.length === 1) return `${labelOf(months[0])} (1 Bulan)`;
  return `${labelOf(months[0])} - ${labelOf(months[months.length - 1])} (${months.length} Bulan)`;
}

function extractStandMeter(inner: Record<string, unknown>, desc: Record<string, unknown>): string | null {
  const keys = ["stand_meter", "standmeter", "standMeter", "meter_stand", "meter_awal_akhir"];
  const read = (obj: Record<string, unknown>): string | null => {
    for (const key of keys) {
      const value = obj[key];
      if (value !== undefined && value !== null && String(value).trim() !== "") {
        return String(value).trim().slice(0, 128);
      }
    }
    return null;
  };
  const fromInner = read(inner);
  if (fromInner) return fromInner;
  const fromDesc = read(desc);
  if (fromDesc) return fromDesc;
  const details = Array.isArray(desc.detail) ? desc.detail : [];
  for (const item of details) {
    if (!isRecord(item)) continue;
    const fromDetail = read(item);
    if (fromDetail) return fromDetail;
  }
  // Bentuk production Digiflazz: meter dipecah `meter_awal` dan `meter_akhir`
  // (mis. "00013400" + "00013499" -> "00013400 - 00013499", paritas PituCode).
  for (const item of details) {
    if (!isRecord(item)) continue;
    const awalRaw = item.meter_awal;
    const akhirRaw = item.meter_akhir;
    const awal = awalRaw === undefined || awalRaw === null ? "" : String(awalRaw).trim();
    const akhir = akhirRaw === undefined || akhirRaw === null ? "" : String(akhirRaw).trim();
    if (awal && akhir) return `${awal} - ${akhir}`.slice(0, 128);
  }
  return null;
}

function sumDetailNumber(details: readonly Record<string, unknown>[], key: string): number | null {
  let found = false;
  let total = 0;
  for (const item of details) {
    if (item[key] === undefined || item[key] === null || item[key] === "") continue;
    const parsed = parseMoney(item[key]);
    if (parsed === null) continue;
    found = true;
    total += parsed;
  }
  return found ? total : null;
}

type DigiflazzParsedDetail = {
  periods: string[];
  amountSum: number;
  adminAudit: number | null;
  penaltyAudit: number | null;
  billPrincipal: number;
  totalAudit: number;
  standMeter: string | null;
  tarif: unknown;
  daya: unknown;
  declaredCount: number;
  periodLabel: string;
};

/**
 * Validasi ketat `desc.detail` Digiflazz (dipakai bersama oleh inquiry, pay-pasca,
 * dan status-pasca). Semua aturan fail-closed yang sama berlaku.
 */
function parseDigiflazzBillDetail(
  inner: Record<string, unknown>,
  descRaw: unknown,
): { ok: true; detail: DigiflazzParsedDetail } | { ok: false; reason: string } {
  const bad = (reason: string) => ({ ok: false as const, reason });
  if (!isRecord(descRaw)) return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_INVALID);
  const desc = descRaw;
  const rawDetails = desc.detail;
  if (!Array.isArray(rawDetails) || rawDetails.length === 0) {
    return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_INVALID);
  }

  const declaredCount = parseCount(desc.lembar_tagihan);
  if (declaredCount === null || declaredCount < 1) {
    return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_INVALID);
  }
  if (declaredCount !== rawDetails.length) {
    return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_COUNT_MISMATCH);
  }

  const detailItems: Record<string, unknown>[] = [];
  const periods: string[] = [];
  let amountSum = 0;
  for (const item of rawDetails) {
    if (!isRecord(item)) return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_INVALID);
    // Digiflazz mem-pad `desc.detail` dengan objek kosong {} hingga sejumlah
    // lembar_tagihan. Hanya {} persis yang dianggap padding; objek berisi
    // sebagian field tetap divalidasi ketat / fail-closed.
    if (Object.keys(item).length === 0) continue;
    const itemPeriods = parseDetailPeriods(item.periode);
    if (!itemPeriods) return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID);
    for (const period of itemPeriods) {
      if (periods.includes(period)) return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID);
      periods.push(period);
    }
    const amount = parseMoney(item.nilai_tagihan);
    if (amount === null) return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID);
    // Denda ikut menentukan nominal tagihan; admin audit-only. Field yang ada
    // tetapi tidak valid (termasuk nilai negatif) = fail-closed.
    for (const key of ["denda", "admin"]) {
      const raw = item[key] as unknown;
      if (raw !== undefined && raw !== null && String(raw).trim() !== "") {
        if (parseMoney(raw) === null) return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID);
      }
    }
    amountSum += amount;
    detailItems.push(item);
  }
  if (detailItems.length === 0) return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_INVALID);
  // Jumlah periode (bisa beberapa bulan dalam satu baris) wajib sama dengan lembar_tagihan.
  if (periods.length !== declaredCount) {
    return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_COUNT_MISMATCH);
  }
  if (!Number.isFinite(amountSum) || amountSum <= 0 || periods.length > 36) {
    return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID);
  }

  periods.sort();
  for (let i = 1; i < periods.length; i += 1) {
    if (periodIndex(periods[i]) !== periodIndex(periods[i - 1]) + 1) {
      return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_PERIOD_INVALID);
    }
  }

  const periodLabel = buildPeriodLabel(periods);
  const adminAudit = sumDetailNumber(detailItems, "admin") ?? parseMoney(inner.admin);
  const penaltyAudit = sumDetailNumber(detailItems, "denda") ?? parseMoney(inner.denda);
  for (const [value, audit] of [[inner.admin, adminAudit], [inner.denda, penaltyAudit]] as const) {
    if (audit === null && value !== undefined && value !== null && String(value).trim() !== "") {
      return bad(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_AMOUNT_INVALID);
    }
  }
  // Kontrak PituCode: `jumlah_tagihan_excl_fee` = pokok + denda (tanpa admin).
  const billPrincipal = amountSum + (penaltyAudit ?? 0);
  const totalAudit = billPrincipal + (adminAudit ?? 0);
  return {
    ok: true,
    detail: {
      periods,
      amountSum,
      adminAudit,
      penaltyAudit,
      billPrincipal,
      totalAudit,
      standMeter: extractStandMeter(inner, desc),
      tarif: desc.tarif,
      daya: desc.daya,
      declaredCount,
      periodLabel,
    },
  };
}

function normalizeExpectedPeriods(periods: readonly string[] | null | undefined): string[] | null {
  if (!periods || periods.length === 0) return null;
  const normalized: string[] = [];
  for (const raw of periods) {
    const period = normalizeBillingPeriod(String(raw ?? "").replace(/\D/g, ""));
    if (!period) return null;
    if (!normalized.includes(period)) normalized.push(period);
  }
  return normalized.length > 0 ? normalized.sort() : null;
}

function errorResponse(input: {
  reason: string;
  rc: string | null;
  rawStatus: string | null;
  rawMessage: string | null;
  refId: string;
  httpStatus: number | null;
  rawCustomerNo?: string | null;
  rawStatusValue?: string | null;
}): DigiflazzProvidedResponse {
  return {
    status: "ERROR",
    rescode: input.rc,
    message: input.rawMessage || input.reason,
    http_status: input.httpStatus,
    provider_reason: input.reason,
    data: {
      error: input.reason,
      provider_reason: input.reason,
      rc: input.rc,
      raw_status: input.rawStatus,
      raw_message: input.rawMessage,
      ref_id: input.refId,
      reference: input.refId,
      inquiry_id: input.refId,
      nomor_id_pelanggan: input.rawCustomerNo ?? null,
    },
  };
}

function hasHttpFailure(httpStatus: number | null): boolean {
  return httpStatus !== null && (httpStatus < 200 || httpStatus >= 300);
}

function httpFailureReason(httpStatus: number): string {
  if (httpStatus === 401 || httpStatus === 403) return DIGIFLAZZ_CLIENT_REASONS.AUTH_REJECTED;
  if (httpStatus === 400) return DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_INVALID;
  return `PROVIDER_HTTP_${httpStatus}`;
}

/**
 * Normalisasi respons mentah Digiflazz -> kontrak PituCode ganda (engine + manual).
 * Semua kegagalan menghasilkan `status:"ERROR"` + `provider_reason` dan TIDAK
 * memiliki field nominal tagihan.
 */
export function normalizeDigiflazzInquiryResponse(input: {
  raw: unknown;
  httpStatus: number | null;
  timeout?: boolean;
  networkError?: string | null;
  parseError?: boolean;
  requestedIdpel: string;
  refId: string;
  rawRequestStatus?: string | null;
  /** Kegagalan sebelum request dikirim (mis. kredensial belum dikonfigurasi). */
  preflightError?: string | null;
}): DigiflazzNormalizedInquiry {
  const raw = input.raw ?? null;
  const httpStatus = input.httpStatus ?? null;
  const timeout = input.timeout === true;
  const networkError = input.networkError ?? null;
  const parseError = input.parseError === true;
  const requestedIdpel = normalizeIdpel(input.requestedIdpel);
  const refId = String(input.refId ?? "").trim();
  const fail = (
    reason: string,
    extra: {
      rc?: string | null;
      rawStatus?: string | null;
      rawMessage?: string | null;
      disposition?: DigiflazzRcDisposition | null;
      rawCustomerNo?: string | null;
      httpStatus?: number | null;
    } = {},
  ): DigiflazzNormalizedInquiry => {
    const effectiveHttp = extra.httpStatus !== undefined ? extra.httpStatus : httpStatus;
    const rc = extra.rc ?? null;
    const rawStatus = extra.rawStatus ?? null;
    const rawMessage = extra.rawMessage ?? null;
    return {
      response: errorResponse({
        reason,
        rc,
        rawStatus,
        rawMessage,
        refId,
        httpStatus: effectiveHttp,
        rawCustomerNo: extra.rawCustomerNo ?? null,
      }),
      reason,
      rc,
      disposition: extra.disposition ?? null,
      rawStatus,
      rawMessage,
      refId,
      httpStatus: effectiveHttp,
      timeout,
      parseError,
      networkError,
      raw,
    };
  };

  const preflightError = String(input.preflightError ?? "").trim();
  if (timeout) return fail("REQUEST_TIMEOUT", { httpStatus: 408 });
  if (preflightError) {
    return fail(preflightError, {
      httpStatus: httpStatus ?? 0,
      disposition: "ACCOUNT_CONFIG",
    });
  }
  if (networkError) return fail(DIGIFLAZZ_CLIENT_REASONS.NETWORK_ERROR, { httpStatus: httpStatus ?? 0 });
  if (httpStatus !== null && httpStatus === 429) {
    return fail("PROVIDER_HTTP_429", { httpStatus, disposition: "TRANSIENT" });
  }
  // 5xx tetap dinormalkan sebagai kegagalan upstream meskipun body bukan JSON
  // (mis. halaman error gateway), supaya kebijakan retry/dead-queue konsisten.
  if (httpStatus !== null && httpStatus >= 500) {
    return fail(`PROVIDER_HTTP_${httpStatus}`, { httpStatus, disposition: "TRANSIENT" });
  }
  if (httpStatus !== null && hasHttpFailure(httpStatus)) {
    return fail(httpFailureReason(httpStatus), {
      httpStatus,
      disposition: httpStatus === 401 || httpStatus === 403 ? "ACCOUNT_CONFIG" : "PAYLOAD_BUG",
    });
  }
  if (parseError || raw === null) {
    return fail(DIGIFLAZZ_CLIENT_REASONS.RESPONSE_MALFORMED, { httpStatus, disposition: "TRANSIENT" });
  }
  if (!isRecord(raw)) {
    return fail(DIGIFLAZZ_CLIENT_REASONS.RESPONSE_MALFORMED, { httpStatus, disposition: "TRANSIENT" });
  }

  const wrapper = raw;
  const innerRaw = wrapper.data;
  if (innerRaw !== undefined && !isRecord(innerRaw)) {
    return fail(DIGIFLAZZ_CLIENT_REASONS.RESPONSE_MALFORMED, { httpStatus, disposition: "TRANSIENT" });
  }
  const inner = isRecord(innerRaw) ? innerRaw : wrapper;
  const rawStatusValue = inner.status ?? wrapper.status;
  const rawStatus = rawStatusValue === null || rawStatusValue === undefined
    ? null
    : String(rawStatusValue).trim();
  const rawMessageValue = inner.message ?? wrapper.message;
  const rawMessage = rawMessageValue === null || rawMessageValue === undefined
    ? null
    : String(rawMessageValue).trim().slice(0, 500);
  const rcRaw = inner.rc ?? wrapper.rc;
  const rcNormalized = normalizeDigiflazzRc(rcRaw);
  const rcInfo = classifyDigiflazzRc(rcRaw);
  const rawCustomerRaw = inner.customer_no ?? wrapper.customer_no;
  const rawCustomerNo = rawCustomerRaw === null || rawCustomerRaw === undefined
    ? null
    : String(rawCustomerRaw).trim();

  // Semua RC non-00 (termasuk unknown) fail-closed tanpa nominal dan tanpa izin tulis.
  if (rcInfo.disposition !== "SUCCESS") {
    return fail(rcInfo.reason ?? DIGIFLAZZ_CLIENT_REASONS.UNKNOWN_RC_PENDING, {
      rc: rcInfo.rc,
      rawStatus,
      rawMessage,
      disposition: rcInfo.disposition,
      rawCustomerNo,
    });
  }

  const failPayload = (
    reason: string,
    extra: { rc?: string | null; rawStatus?: string | null; rawMessage?: string | null } = {},
  ) => fail(reason, {
    rc: extra.rc ?? rcNormalized,
    rawStatus: extra.rawStatus ?? rawStatus,
    rawMessage: extra.rawMessage ?? rawMessage,
    disposition: "PAYLOAD_BUG",
    rawCustomerNo,
  });

  const statusUpper = String(rawStatus ?? "").trim().toUpperCase();
  if (statusUpper !== "SUKSES" && statusUpper !== "SUCCESS") {
    return failPayload(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_INVALID);
  }

  if (!rawCustomerNo || !requestedIdpel || normalizeIdpel(rawCustomerNo) !== requestedIdpel) {
    return failPayload(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH);
  }

  const echoedRefId = inner.ref_id ?? wrapper.ref_id;
  if (echoedRefId !== undefined && echoedRefId !== null && String(echoedRefId).trim() !== "") {
    if (String(echoedRefId).trim() !== refId) {
      return failPayload(DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_INVALID);
    }
  }

  const parsedDetail = parseDigiflazzBillDetail(inner, inner.desc);
  if (!parsedDetail.ok) return failPayload(parsedDetail.reason);
  const {
    periods,
    amountSum,
    adminAudit,
    penaltyAudit,
    billPrincipal,
    totalAudit,
    standMeter,
    tarif: tarifRaw,
    daya: dayaRaw,
    declaredCount,
    periodLabel,
  } = parsedDetail.detail;
  const customerNameRaw = inner.customer_name ?? inner.name ?? wrapper.customer_name ?? wrapper.name;
  const customerName = customerNameRaw === null || customerNameRaw === undefined
    ? null
    : String(customerNameRaw).trim() || null;

  const payloadData: Record<string, unknown> = {
    nomor_id_pelanggan: rawCustomerNo,
    idpel: rawCustomerNo,
    nomor_pelanggan: rawCustomerNo,
    periode_tagihan: periodLabel,
    periode: periodLabel,
    period: periodLabel,
    jumlah_tagihan_excl_fee: billPrincipal,
    jumlah_tagihan: billPrincipal,
    amount: billPrincipal,
    digiflazz_nilai_tagihan: amountSum,
    jumlah_admin: adminAudit,
    admin: adminAudit,
    jumlah_denda: penaltyAudit,
    denda: penaltyAudit,
    penalty: penaltyAudit,
    jumlah_tagihan_total: totalAudit,
    total_tagihan: totalAudit,
    // Tagihan rc 00 dengan detail valid adalah tagihan yang dapat dibayar (belum lunas).
    // Perilaku tagihan sudah dibayar Digiflazz belum terverifikasi; karena itu respons
    // tanpa detail valid selalu fail-closed dan tidak pernah diklaim PAID.
    lunas: false,
    is_paid: false,
    sudah_bayar: false,
    stand_meter: standMeter,
    nama: customerName,
    reference: refId,
    inquiry_id: refId,
    transaction_ref: refId,
    ref_id: refId,
    digiflazz_rc: rcNormalized,
    digiflazz_status: rawStatus,
    digiflazz_ref_id: refId,
    digiflazz_tarif: tarifRaw ?? null,
    digiflazz_daya: dayaRaw ?? null,
    digiflazz_period_months: periods,
    digiflazz_lembar_tagihan: declaredCount,
    price: parseMoney(inner.price ?? wrapper.price),
    selling_price: parseMoney(inner.selling_price ?? wrapper.selling_price),
    digiflazz_price: parseMoney(inner.price ?? wrapper.price),
    digiflazz_selling_price: parseMoney(inner.selling_price ?? wrapper.selling_price),
  };

  return {
    response: {
      status: "SUCCESS",
      rescode: "00",
      message: rawMessage ?? "",
      http_status: httpStatus,
      data: payloadData,
    },
    reason: null,
    rc: "00",
    disposition: "SUCCESS",
    rawStatus,
    rawMessage,
    refId,
    httpStatus,
    timeout: false,
    parseError: false,
    networkError: null,
    raw,
  };
}

export type DigiflazzPaymentOutcome = "SUCCESS" | "FAILED" | "PENDING" | "UNKNOWN";

export type DigiflazzPaymentSettlement = {
  periods: string[];
  /** Jumlah tagihan yang dibayar = Σ(nilai_tagihan + denda), tanpa admin. */
  amount: number;
  amountSum: number;
  adminAudit: number | null;
  penaltyAudit: number | null;
  totalAudit: number;
  standMeter: string | null;
  tariff: string | null;
  power: string | null;
  declaredCount: number;
  periodLabel: string;
};

export type DigiflazzNormalizedPayment = {
  commands: "pay-pasca" | "status-pasca";
  outcome: DigiflazzPaymentOutcome;
  /**
   * true HANYA bila outcome FAILED, RC termasuk allowlist refundable
   * (conclusive failure; bukan timeout/not-found/ambiguous), status tidak
   * bertentangan, dan tidak ada mismatch idpel/ref. Hanya pada kondisi ini
   * edge PPOB boleh merefund wallet.
   */
  refundable: boolean;
  /** true bila settlement detail tervalidasi ketat terhadap hasil inquiry. */
  detailValidated: boolean;
  reason: string | null;
  rc: string | null;
  disposition: DigiflazzRcDisposition | null;
  rawStatus: string | null;
  rawMessage: string | null;
  refId: string;
  httpStatus: number | null;
  timeout: boolean;
  parseError: boolean;
  networkError: string | null;
  skipped: boolean;
  raw: unknown;
  sn: string | null;
  providerCustomerNo: string | null;
  customerName: string | null;
  settlement: DigiflazzPaymentSettlement | null;
};

type DigiflazzPaymentStatusToken = "SUCCESS" | "FAILED" | "PENDING" | "INVALID" | "MISSING";

function parseDigiflazzPaymentStatus(rawStatus: string | null): DigiflazzPaymentStatusToken {
  const text = String(rawStatus ?? "").trim().toUpperCase();
  if (!text) return "MISSING";
  if (text === "SUKSES" || text === "SUCCESS") return "SUCCESS";
  if (text === "GAGAL" || text === "FAILED" || text === "FAIL") return "FAILED";
  if (["PENDING", "PROSES", "PROCESS", "PROCESSING", "MENUNGGU", "WAITING"].includes(text)) return "PENDING";
  return "INVALID";
}

function nullableText(value: unknown): string | null {
  if (value === null || value === undefined) return null;
  const text = String(value).trim();
  return text ? text : null;
}

function samePeriodList(a: readonly string[], b: readonly string[]): boolean {
  if (a.length !== b.length) return false;
  for (let i = 0; i < a.length; i += 1) {
    if (a[i] !== b[i]) return false;
  }
  return true;
}

/**
 * Normalisasi respons `pay-pasca` / `status-pasca` menjadi outcome yang aman
 * untuk ledger wallet PPOB:
 *   * SUCCESS hanya bila RC "00" + status Sukses + idpel cocok + ref cocok
 *     (bila diecho) + bukti settlement tervalidasi.
 *     - `pay-pasca` WAJIB membawa `desc.detail` valid dengan periode & nominal
 *       yang sama persis dengan hasil inquiry.
 *     - `status-pasca` boleh tanpa `desc` (RC 00 + Sukses + idpel cocok);
 *       bila `desc` ada, ia tetap divalidasi ketat terhadap ekspektasi.
 *     - bila respons menyertakan `price`, nilainya wajib sama dengan price
 *       inquiry (`expectedProviderPrice`).
 *   * FAILED HANYA untuk RC Gagal terdokumentasi dengan status Gagal/kosong
 *     dan tanpa mismatch idpel/ref. `refundable` true hanya untuk RC yang
 *     masuk allowlist refund conclusive (02/40-45/51-...); RC timeout/ambigu
 *     (01/50/70) tetap FAILED tetapi tidak refundable.
 *   * PENDING untuk RC 03/99, RC tak dikenal, atau status pending yang konsisten.
 *   * UNKNOWN untuk timeout/network/HTTP non-2xx/429/5xx/body rusak/RC 00
 *     dengan payload tidak valid/kontradiksi. UNKNOWN & PENDING TIDAK PERNAH
 *     refundable; transaksi direkonsiliasi lewat status-pasca/admin.
 */
export function normalizeDigiflazzPaymentResponse(input: {
  commands: "pay-pasca" | "status-pasca";
  raw: unknown;
  httpStatus: number | null;
  timeout?: boolean;
  networkError?: string | null;
  parseError?: boolean;
  skipped?: boolean;
  skipReason?: string | null;
  preflightError?: string | null;
  expectedIdpel: string;
  refId: string;
  expectedPeriods: readonly string[];
  /** Σ nilai_tagihan + Σ denda dari inquiry; dibandingkan dengan `desc.detail`. */
  expectedAmount: number;
  /** `price` Digiflazz yang dipotong dari deposit; dibandingkan bila respons memuat `price`. */
  expectedProviderPrice?: number | null;
}): DigiflazzNormalizedPayment {
  const commands = input.commands;
  const raw = input.raw ?? null;
  const httpStatus = input.httpStatus ?? null;
  const timeout = input.timeout === true;
  const networkError = input.networkError ?? null;
  const parseError = input.parseError === true;
  const skipped = input.skipped === true;
  const expectedIdpel = normalizeIdpel(input.expectedIdpel);
  const refId = String(input.refId ?? "").trim();
  const expectedPeriods = normalizeExpectedPeriods(input.expectedPeriods);
  const expectedAmountRaw = Number(input.expectedAmount);
  const expectedAmount = Number.isFinite(expectedAmountRaw) && expectedAmountRaw > 0
    ? expectedAmountRaw
    : null;
  const expectedProviderPriceProvided = input.expectedProviderPrice !== undefined && input.expectedProviderPrice !== null;
  const expectedProviderPriceRaw = expectedProviderPriceProvided ? Number(input.expectedProviderPrice) : null;
  const expectedProviderPrice = expectedProviderPriceRaw !== null
    && Number.isFinite(expectedProviderPriceRaw)
    && expectedProviderPriceRaw > 0
    ? expectedProviderPriceRaw
    : null;

  const result = (
    outcome: DigiflazzPaymentOutcome,
    reason: string | null,
    extra: {
      rc?: string | null;
      rawStatus?: string | null;
      rawMessage?: string | null;
      disposition?: DigiflazzRcDisposition | null;
      httpStatus?: number | null;
      sn?: string | null;
      providerCustomerNo?: string | null;
      customerName?: string | null;
      detailValidated?: boolean;
      settlement?: DigiflazzPaymentSettlement | null;
      refundable?: boolean;
    } = {},
  ): DigiflazzNormalizedPayment => ({
    commands,
    outcome,
    refundable: extra.refundable ?? outcome === "FAILED",
    detailValidated: extra.detailValidated === true,
    reason,
    rc: extra.rc ?? null,
    disposition: extra.disposition ?? null,
    rawStatus: extra.rawStatus ?? null,
    rawMessage: extra.rawMessage ?? null,
    refId,
    httpStatus: extra.httpStatus !== undefined ? extra.httpStatus : httpStatus,
    timeout,
    parseError,
    networkError,
    skipped,
    raw,
    sn: extra.sn ?? null,
    providerCustomerNo: extra.providerCustomerNo ?? null,
    customerName: extra.customerName ?? null,
    settlement: extra.settlement ?? null,
  });

  // Ekspektasi lokal wajib lengkap; tanpa itu settlement tidak dapat dibuktikan.
  if (
    !expectedIdpel
    || !refId
    || !expectedPeriods
    || expectedAmount === null
    || (expectedProviderPriceProvided && expectedProviderPrice === null)
  ) {
    return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYMENT_EXPECTED_INVALID, {
      disposition: "PAYLOAD_BUG",
    });
  }

  if (skipped) {
    return result("UNKNOWN", String(input.skipReason ?? "").trim() || DIGIFLAZZ_STATUS_REASONS.AGE_UNKNOWN);
  }
  if (timeout) return result("UNKNOWN", "REQUEST_TIMEOUT", { httpStatus: 408 });
  const preflightError = String(input.preflightError ?? "").trim();
  if (preflightError) {
    return result("UNKNOWN", preflightError, {
      httpStatus: httpStatus ?? 0,
      disposition: "ACCOUNT_CONFIG",
    });
  }
  if (networkError) {
    return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.NETWORK_ERROR, { httpStatus: httpStatus ?? 0 });
  }
  if (httpStatus !== null && httpStatus === 429) {
    return result("UNKNOWN", "PROVIDER_HTTP_429", { httpStatus, disposition: "TRANSIENT" });
  }
  if (httpStatus !== null && httpStatus >= 500) {
    return result("UNKNOWN", `PROVIDER_HTTP_${httpStatus}`, { httpStatus, disposition: "TRANSIENT" });
  }
  if (httpStatus !== null && hasHttpFailure(httpStatus)) {
    return result("UNKNOWN", httpFailureReason(httpStatus), {
      httpStatus,
      disposition: httpStatus === 401 || httpStatus === 403 ? "ACCOUNT_CONFIG" : "PAYLOAD_BUG",
    });
  }
  if (parseError || raw === null) {
    return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.RESPONSE_MALFORMED, {
      httpStatus,
      disposition: "TRANSIENT",
    });
  }
  if (!isRecord(raw)) {
    return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.RESPONSE_MALFORMED, {
      httpStatus,
      disposition: "TRANSIENT",
    });
  }
  const wrapper = raw;
  const innerRaw = wrapper.data;
  if (innerRaw !== undefined && !isRecord(innerRaw)) {
    return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.RESPONSE_MALFORMED, {
      httpStatus,
      disposition: "TRANSIENT",
    });
  }
  const inner = isRecord(innerRaw) ? innerRaw : wrapper;

  const rawStatusValue = inner.status ?? wrapper.status;
  const rawStatus = rawStatusValue === null || rawStatusValue === undefined
    ? null
    : String(rawStatusValue).trim();
  const rawMessageValue = inner.message ?? wrapper.message;
  const rawMessage = rawMessageValue === null || rawMessageValue === undefined
    ? null
    : String(rawMessageValue).trim().slice(0, 500);
  const rcRaw = inner.rc ?? wrapper.rc;
  const rcInfo = classifyDigiflazzRc(rcRaw);
  const rcNormalized = normalizeDigiflazzRc(rcRaw);
  const rawCustomerRaw = inner.customer_no ?? wrapper.customer_no;
  const rawCustomerNo = rawCustomerRaw === null || rawCustomerRaw === undefined
    ? null
    : String(rawCustomerRaw).trim() || null;
  const customerNameRaw = inner.customer_name ?? inner.name ?? wrapper.customer_name ?? wrapper.name;
  const customerName = customerNameRaw === null || customerNameRaw === undefined
    ? null
    : String(customerNameRaw).trim().slice(0, 200) || null;
  const snRaw = inner.sn ?? wrapper.sn;
  const sn = snRaw === null || snRaw === undefined
    ? null
    : String(snRaw).trim().slice(0, 255) || null;
  const echoedRefId = inner.ref_id ?? wrapper.ref_id;
  const echoedRef = echoedRefId === null || echoedRefId === undefined
    ? ""
    : String(echoedRefId).trim();

  const meta = {
    rc: rcNormalized,
    rawStatus,
    rawMessage,
    sn,
    providerCustomerNo: rawCustomerNo,
    customerName,
  };

  // Mismatch idpel/ref yang diecho = respons bukan untuk transaksi ini: jangan
  // pernah sukses maupun gagal (refund).
  if (rawCustomerNo !== null && normalizeIdpel(rawCustomerNo) !== expectedIdpel) {
    return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH, {
      ...meta,
      disposition: "PAYLOAD_BUG",
    });
  }
  if (echoedRef !== "" && echoedRef !== refId) {
    return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_INVALID, {
      ...meta,
      disposition: "PAYLOAD_BUG",
    });
  }

  const statusToken = parseDigiflazzPaymentStatus(rawStatus);
  const idpelMatches = rawCustomerNo !== null && normalizeIdpel(rawCustomerNo) === expectedIdpel;

  if (rcNormalized === "00") {
    if (statusToken !== "SUCCESS") {
      const reason = statusToken === "PENDING" || statusToken === "FAILED"
        ? DIGIFLAZZ_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION
        : DIGIFLAZZ_CLIENT_REASONS.PAYMENT_STATUS_INVALID;
      return result("UNKNOWN", reason, { ...meta, disposition: "PAYLOAD_BUG" });
    }
    if (!idpelMatches) {
      return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYLOAD_IDPEL_MISMATCH, {
        ...meta,
        disposition: "PAYLOAD_BUG",
      });
    }

    // price = nominal yang dipotong dari deposit Bmax. Bila respons
    // menyertakannya, nilainya wajib sama dengan price hasil inquiry.
    const responsePrice = parseMoney(inner.price ?? wrapper.price);
    if (
      expectedProviderPrice !== null
      && responsePrice !== null
      && responsePrice !== expectedProviderPrice
    ) {
      return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYMENT_AMOUNT_MISMATCH, {
        ...meta,
        disposition: "PAYLOAD_BUG",
      });
    }

    const hasDesc = inner.desc !== undefined;
    if (!hasDesc) {
      if (commands === "status-pasca") {
        return result("SUCCESS", null, {
          ...meta,
          disposition: "SUCCESS",
          detailValidated: false,
        });
      }
      return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYMENT_DETAIL_REQUIRED, {
        ...meta,
        disposition: "PAYLOAD_BUG",
      });
    }

    const parsedDetail = parseDigiflazzBillDetail(inner, inner.desc);
    if (!parsedDetail.ok) {
      return result("UNKNOWN", parsedDetail.reason, { ...meta, disposition: "PAYLOAD_BUG" });
    }
    const detail = parsedDetail.detail;
    if (!samePeriodList(detail.periods, expectedPeriods)) {
      return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYMENT_PERIOD_MISMATCH, {
        ...meta,
        disposition: "PAYLOAD_BUG",
      });
    }
    if (detail.billPrincipal !== expectedAmount) {
      return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYMENT_AMOUNT_MISMATCH, {
        ...meta,
        disposition: "PAYLOAD_BUG",
      });
    }
    const settlement: DigiflazzPaymentSettlement = {
      periods: detail.periods,
      amount: detail.billPrincipal,
      amountSum: detail.amountSum,
      adminAudit: detail.adminAudit,
      penaltyAudit: detail.penaltyAudit,
      totalAudit: detail.totalAudit,
      standMeter: detail.standMeter,
      tariff: nullableText(detail.tarif),
      power: nullableText(detail.daya),
      declaredCount: detail.declaredCount,
      periodLabel: detail.periodLabel,
    };
    return result("SUCCESS", null, {
      ...meta,
      disposition: "SUCCESS",
      detailValidated: true,
      settlement,
    });
  }

  if (isDigiflazzDocumentedFailureRc(rcRaw)) {
    if (statusToken === "SUCCESS" || statusToken === "PENDING") {
      return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION, {
        ...meta,
        disposition: rcInfo.disposition,
      });
    }
    if (statusToken === "INVALID") {
      return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYMENT_STATUS_INVALID, {
        ...meta,
        disposition: rcInfo.disposition,
      });
    }
    return result("FAILED", rcInfo.reason ?? `DIGIFLAZZ_RC_${rcNormalized ?? "UNKNOWN"}_FAILED`, {
      ...meta,
      disposition: rcInfo.disposition,
      // Hanya RC gagal yang conclusively refundable yang boleh memicu refund.
      refundable: isDigiflazzRefundableFailureRc(rcRaw),
    });
  }

  // RC pending (03/99), RC tak dikenal, atau RC kosong: dokumentasi Digiflazz
  // meminta diperlakukan pending; tidak boleh sukses maupun refund.
  if (statusToken === "SUCCESS") {
    return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION, {
      ...meta,
      disposition: rcInfo.disposition,
    });
  }
  if (statusToken === "INVALID") {
    return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYMENT_STATUS_INVALID, {
      ...meta,
      disposition: rcInfo.disposition,
    });
  }
  if (rcNormalized === null && statusToken === "MISSING") {
    return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.RESPONSE_MALFORMED, {
      ...meta,
      disposition: "TRANSIENT",
    });
  }
  if (statusToken === "FAILED" && rcNormalized !== null && (rcNormalized === "03" || rcNormalized === "99")) {
    return result("UNKNOWN", DIGIFLAZZ_CLIENT_REASONS.PAYMENT_STATUS_CONTRADICTION, {
      ...meta,
      disposition: rcInfo.disposition,
    });
  }
  return result("PENDING", rcInfo.reason ?? DIGIFLAZZ_CLIENT_REASONS.UNKNOWN_RC_PENDING, {
    ...meta,
    disposition: rcInfo.disposition,
  });
}

/** Client + adapter sekaligus untuk worker manual (kontrak mirip `callPituProvider`). */
export async function callDigiflazzProvider(input: {
  url?: string | null;
  username: string;
  apiKey: string;
  inquiryCode?: string | null;
  idpel: string;
  timeoutMs?: number | null;
  testing?: boolean;
  refId?: string | null;
  fetchImpl?: typeof fetch;
}): Promise<DigiflazzProviderCallResult> {
  const call = await callDigiflazzInquiry(input);
  const normalized = normalizeDigiflazzInquiryResponse({
    raw: call.raw,
    httpStatus: call.httpStatus,
    timeout: call.timeout,
    networkError: call.networkError,
    parseError: call.parseError,
    requestedIdpel: input.idpel,
    refId: call.refId,
  });
  const transportError: PituTransportError = normalized.timeout
    ? "TIMEOUT"
    : (normalized.networkError
      || normalized.httpStatus === null
      || normalized.httpStatus < 200
      || normalized.httpStatus >= 300
      ? "PROVIDER_ERROR"
      : null);
  return {
    provider: "DIGIFLAZZ",
    response: normalized.response,
    transport: { error: transportError, httpStatus: normalized.httpStatus },
    latencyMs: call.latencyMs,
    refId: call.refId,
    reason: normalized.reason,
    rc: normalized.rc,
    raw: normalized.raw,
  };
}

export {
  DEFAULT_DIGIFLAZZ_API_URL,
  DEFAULT_DIGIFLAZZ_INQUIRY_CODE,
  DEFAULT_DIGIFLAZZ_PAYMENT_CODE,
};
