/**
 * =====================================================================================
 * IAK (MobilePulsa) PLN INQUIRY CLIENT — PROVIDER CADANGAN PITUCODE
 * -------------------------------------------------------------------------------------
 * Modul ini TIDAK menyentuh database. Tugasnya hanya:
 *   1. membangun request `inq-pasca` yang sah untuk IAK (`sign = md5(username+api_key+ref_id)`),
 *   2. menormalkan respons IAK ke kontrak `PituProviderResponse`
 *      (`{ status, rescode, message, data:{ nomor_id_pelanggan, periode_tagihan,
 *      jumlah_tagihan_excl_fee, ... } }`) supaya validator `validatePituInquiry`
 *      berjalan tanpa perubahan aturan apa pun,
 *   3. menjaga kesehatan provider lewat circuit breaker per-provider (in-memory, per isolate).
 *
 * Aturan penting:
 *   * Kredensial hanya dibaca dari env server (`IAK_USERNAME`, `IAK_API_KEY`); tidak pernah
 *     dikirim ke klien dan tidak pernah dicetak ke log.
 *   * Respons non-`00` TIDAK dipaksa menjadi sukses: status dinormalkan menjadi `ERROR`
 *     sehingga validator menolaknya (fail-closed) dan tidak ada penulisan billing.
 *   * Kegagalan transport/timeout selalu menjadi `transport.error`, bukan data sah.
 *
 * Env yang dipakai:
 *   IAK_USERNAME            — nomor HP terdaftar di IAK (wajib)
 *   IAK_API_KEY             — API key IAK (wajib)
 *   IAK_MODE                — `production` (default) | `sandbox`
 *   IAK_INQUIRY_URL         — opsional, override URL endpoint
 *   IAK_PLN_PRODUCT_CODE    — opsional, default `PLNPOSTPAID`
 *   IAK_TIMEOUT_MS          — opsional, default 45000 (sandbox terukur ±9 detik)
 *   PLN_PROVIDER_PRIMARY    — default `PITUCODE`
 *   PLN_PROVIDER_FALLBACK   — default `IAK`, isi `NONE` untuk mematikan fallback
 *   PLN_BREAKER_FAILURE_THRESHOLD — default 4
 *   PLN_BREAKER_COOLDOWN_MS       — default 20000
 */

import type { PituProviderResponse } from './pitu-validation.ts'

export type ProviderName = 'PITUCODE' | 'IAK'

export type EnvReader = (key: string) => string | undefined

const IAK_URL = {
  production: 'https://postpaid.iak.id/api/v1/bill/check',
  sandbox: 'https://testpostpaid.mobilepulsa.net/api/v1/bill/check',
} as const

const MONTH_ABBR = ['JAN', 'FEB', 'MAR', 'APR', 'MEI', 'JUN', 'JUL', 'AGU', 'SEP', 'OKT', 'NOV', 'DES']

// -------------------------------------------------------------------------------------
// MD5 (RFC 1321) — IAK memakai md5 untuk `sign`, Web Crypto tidak menyediakannya.
// -------------------------------------------------------------------------------------

const MD5_SHIFTS = [
  7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
  5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
  4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
  6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
]

const MD5_K = Array.from({ length: 64 }, (_, i) => Math.floor(Math.abs(Math.sin(i + 1)) * 2 ** 32) >>> 0)

/** MD5 hex huruf kecil dari string UTF-8. */
export function md5Hex(input: string): string {
  const bytes = new TextEncoder().encode(input)
  const totalLen = Math.ceil((bytes.length + 9) / 64) * 64
  const padded = new Uint8Array(totalLen)
  padded.set(bytes)
  padded[bytes.length] = 0x80
  const view = new DataView(padded.buffer)
  const bitLen = bytes.length * 8
  view.setUint32(totalLen - 8, bitLen >>> 0, true)
  view.setUint32(totalLen - 4, Math.floor(bitLen / 2 ** 32) >>> 0, true)

  let a0 = 0x67452301
  let b0 = 0xefcdab89
  let c0 = 0x98badcfe
  let d0 = 0x10325476
  const M = new Uint32Array(16)

  for (let offset = 0; offset < totalLen; offset += 64) {
    for (let i = 0; i < 16; i += 1) M[i] = view.getUint32(offset + i * 4, true)
    let A = a0
    let B = b0
    let C = c0
    let D = d0

    for (let i = 0; i < 64; i += 1) {
      let F: number
      let g: number
      if (i < 16) {
        F = (B & C) | (~B & D)
        g = i
      } else if (i < 32) {
        F = (D & B) | (~D & C)
        g = (5 * i + 1) % 16
      } else if (i < 48) {
        F = B ^ C ^ D
        g = (3 * i + 5) % 16
      } else {
        F = C ^ (B | ~D)
        g = (7 * i) % 16
      }
      const rotated = (() => {
        const sum = (A + F + MD5_K[i] + M[g]) >>> 0
        const shift = MD5_SHIFTS[i]
        return ((sum << shift) | (sum >>> (32 - shift))) >>> 0
      })()
      const tmp = D
      D = C
      C = B
      B = (B + rotated) >>> 0
      A = tmp
    }

    a0 = (a0 + A) >>> 0
    b0 = (b0 + B) >>> 0
    c0 = (c0 + C) >>> 0
    d0 = (d0 + D) >>> 0
  }

  const out = new Uint8Array(16)
  const outView = new DataView(out.buffer)
  outView.setUint32(0, a0, true)
  outView.setUint32(4, b0, true)
  outView.setUint32(8, c0, true)
  outView.setUint32(12, d0, true)
  return Array.from(out, (b) => b.toString(16).padStart(2, '0')).join('')
}

/** `sign` inquiry IAK: md5(username + api_key + ref_id). */
export function iakInquirySign(username: string, apiKey: string, refId: string): string {
  return md5Hex(`${username}${apiKey}${refId}`)
}

// -------------------------------------------------------------------------------------
// Konfigurasi
// -------------------------------------------------------------------------------------

export interface IakConfig {
  username: string
  apiKey: string
  url: string
  productCode: string
  timeoutMs: number
  mode: 'production' | 'sandbox'
}

/** Baca konfigurasi IAK dari env; `missing` berisi nama env yang belum diisi. */
export function readIakConfig(env: EnvReader): { config: IakConfig | null; missing: string[] } {
  const username = (env('IAK_USERNAME') ?? '').trim()
  const apiKey = (env('IAK_API_KEY') ?? '').trim()
  const missing: string[] = []
  if (!username) missing.push('IAK_USERNAME')
  if (!apiKey) missing.push('IAK_API_KEY')
  if (missing.length > 0) return { config: null, missing }

  const mode = (env('IAK_MODE') ?? 'production').trim().toLowerCase() === 'sandbox' ? 'sandbox' : 'production'
  const timeoutRaw = Number(env('IAK_TIMEOUT_MS') ?? 45_000)
  return {
    config: {
      username,
      apiKey,
      url: (env('IAK_INQUIRY_URL') ?? '').trim() || IAK_URL[mode],
      productCode: (env('IAK_PLN_PRODUCT_CODE') ?? '').trim() || 'PLNPOSTPAID',
      timeoutMs: Number.isFinite(timeoutRaw) && timeoutRaw > 0 ? timeoutRaw : 45_000,
      mode,
    },
    missing,
  }
}

// -------------------------------------------------------------------------------------
// Circuit breaker (per provider, per isolate)
// -------------------------------------------------------------------------------------

export interface CircuitBreakerSnapshot {
  state: 'CLOSED' | 'OPEN' | 'HALF_OPEN'
  failures: number
  openedAt: number | null
  failureThreshold: number
  cooldownMs: number
}

export class CircuitBreaker {
  private failures = 0
  private openedAt: number | null = null
  private halfOpen = false

  constructor(
    private readonly failureThreshold: number,
    private readonly cooldownMs: number,
    private readonly now: () => number = () => Date.now(),
  ) {}

  /** True bila provider boleh dicoba. Saat cooldown lewat, breaker jadi HALF_OPEN (satu percobaan). */
  allow(): boolean {
    if (this.openedAt === null) return true
    if (this.halfOpen) return true
    if (this.now() - this.openedAt >= this.cooldownMs) {
      this.halfOpen = true // percobaan uji; gagal sekali lagi -> OPEN dengan cooldown baru
      return true
    }
    return false
  }

  recordSuccess(): void {
    this.failures = 0
    this.openedAt = null
    this.halfOpen = false
  }

  recordFailure(): void {
    this.failures += 1
    this.halfOpen = false
    if (this.failures >= this.failureThreshold) this.openedAt = this.now()
  }

  snapshot(): CircuitBreakerSnapshot {
    const state = this.openedAt === null
      ? 'CLOSED'
      : this.halfOpen || this.now() - this.openedAt >= this.cooldownMs
        ? 'HALF_OPEN'
        : 'OPEN'
    return {
      state,
      failures: this.failures,
      openedAt: this.openedAt,
      failureThreshold: this.failureThreshold,
      cooldownMs: this.cooldownMs,
    }
  }
}

const breakers = new Map<string, CircuitBreaker>()

/** Breaker untuk provider; parameter dari env (`PLN_BREAKER_*`). */
export function breakerFor(provider: ProviderName, env: EnvReader): CircuitBreaker {
  const key = provider
  const existing = breakers.get(key)
  if (existing) return existing
  const thresholdRaw = Number(env('PLN_BREAKER_FAILURE_THRESHOLD') ?? 4)
  const cooldownRaw = Number(env('PLN_BREAKER_COOLDOWN_MS') ?? 20_000)
  const breaker = new CircuitBreaker(
    Number.isFinite(thresholdRaw) && thresholdRaw > 0 ? thresholdRaw : 4,
    Number.isFinite(cooldownRaw) && cooldownRaw > 0 ? cooldownRaw : 20_000,
  )
  breakers.set(key, breaker)
  return breaker
}

/** Hanya untuk pengujian: lupakan semua breaker yang sudah dibuat. */
export function resetBreakersForTest(): void {
  breakers.clear()
}

// -------------------------------------------------------------------------------------
// Normalisasi respons IAK -> kontrak PituProviderResponse
// -------------------------------------------------------------------------------------

function toNumberOrNull(value: unknown): number | null {
  if (value === null || value === undefined || value === '') return null
  if (typeof value === 'number') return Number.isFinite(value) ? value : null
  const text = String(value).trim().replace(/^(rp|idr)\.?\s*/i, '')
  if (!/^-?\d+(\.\d+)?$/.test(text)) return null
  const n = Number(text)
  return Number.isFinite(n) ? n : null
}

function asRecord(value: unknown): Record<string, unknown> | null {
  return value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : null
}

/** Kumpulkan periode tagihan IAK (YYYYMM) dari `desc.tagihan.detail[]` atau `period`. */
export function collectIakPeriods(payload: Record<string, unknown> | null): string[] {
  if (!payload) return []
  const candidates: string[] = []
  const desc = asRecord(payload.desc)
  const tagihan = desc ? asRecord(desc.tagihan) : null
  const detail = tagihan?.detail
  if (Array.isArray(detail)) {
    for (const row of detail) {
      const record = asRecord(row)
      if (record?.periode !== undefined && record?.periode !== null) candidates.push(String(record.periode))
    }
  }
  if (candidates.length === 0 && payload.period !== undefined && payload.period !== null) {
    candidates.push(String(payload.period))
  }
  const months = candidates
    .map((raw) => raw.replace(/\D/g, ''))
    .filter((digits) => /^\d{6}$/.test(digits))
    .filter((month) => {
      const m = Number(month.slice(4, 6))
      return m >= 1 && m <= 12
    })
  return Array.from(new Set(months)).sort()
}

/**
 * Label periode bergaya PituCode yang dipahami `parseProviderPeriod`:
 *   ["202610"]             -> "OKT 2026 (1 Bulan)"
 *   ["202608","202609"]    -> "AGU 2026 - SEP 2026 (2 Bulan)"
 */
export function formatIakPeriodLabel(months: string[]): string | null {
  if (months.length === 0) return null
  const label = (month: string) => {
    const year = month.slice(0, 4)
    const index = Number(month.slice(4, 6)) - 1
    const abbr = MONTH_ABBR[index]
    return abbr ? `${abbr} ${year}` : null
  }
  const first = label(months[0])
  const last = label(months[months.length - 1])
  if (!first || !last) return null
  if (months.length === 1) return `${first} (1 Bulan)`
  return `${first} - ${last} (${months.length} Bulan)`
}

/** Ringkasan denda dari rincian tagihan IAK (0 bila tidak ada). */
function sumIakPenalty(payload: Record<string, unknown> | null): number | null {
  const desc = payload ? asRecord(payload.desc) : null
  const tagihan = desc ? asRecord(desc.tagihan) : null
  const detail = tagihan?.detail
  if (!Array.isArray(detail) || detail.length === 0) return null
  let total = 0
  let found = false
  for (const row of detail) {
    const record = asRecord(row)
    const value = toNumberOrNull(record?.denda)
    if (value !== null) {
      total += value
      found = true
    }
  }
  return found ? total : null
}

/**
 * Ubah respons mentah IAK menjadi bentuk yang dipakai validator PituCode.
 *
 * IAK `response_code = "00"` -> `status: "SUCCESS"`, `rescode: "00"`.
 * Kode lain (14 pelanggan tidak ditemukan, 20 produk tidak terdaftar, 102 IP diblok,
 * dst.) -> `status: "ERROR"` sehingga validator menolak dengan `PROVIDER_ERROR`.
 */
export function normalizeIakResponse(
  raw: unknown,
  ctx: { idpel: string; refId: string },
): PituProviderResponse {
  const root = asRecord(raw)
  const payload = root ? asRecord(root.data) : null
  const responseCode = payload?.response_code === undefined || payload?.response_code === null
    ? ''
    : String(payload.response_code).trim()
  const message = payload?.message === undefined || payload?.message === null
    ? null
    : String(payload.message).trim()
  const ok = responseCode === '00'

  if (!payload) {
    return { status: 'ERROR', rescode: responseCode || null, message, data: null }
  }

  const months = collectIakPeriods(payload)
  const periodLabel = formatIakPeriodLabel(months)
  const desc = asRecord(payload.desc)
  const data: Record<string, unknown> = {
    // IDPEL yang di-echo provider: validator membandingkan exact dengan IDPEL invoice.
    nomor_id_pelanggan: payload.hp === undefined || payload.hp === null ? ctx.idpel : String(payload.hp),
    periode_tagihan: periodLabel,
    jumlah_tagihan_excl_fee: toNumberOrNull(payload.nominal),
    jumlah_admin: toNumberOrNull(payload.admin),
    jumlah_denda: sumIakPenalty(payload),
    jumlah_tagihan_total: toNumberOrNull(payload.price),
    // Jejak operasional (tidak dipakai aturan validasi, aman untuk audit):
    provider_ref_id: String(payload.ref_id ?? ctx.refId),
    provider_tr_id: payload.tr_id ?? null,
    nama_pelanggan: payload.tr_name ?? null,
    tarif: desc?.tarif ?? null,
    daya: desc?.daya ?? null,
  }

  const standMeter = desc?.stand_meter ?? payload.stand_meter
  if (standMeter !== undefined && standMeter !== null && String(standMeter).trim() !== '') {
    data.stand_meter = String(standMeter).trim()
  }

  return {
    status: ok ? 'SUCCESS' : 'ERROR',
    rescode: responseCode || null,
    message,
    data,
  }
}

/** True bila respons provider layak dipakai (SUCCESS/00) — kriteria fallback. */
export function isProviderSuccess(response: PituProviderResponse | null): boolean {
  if (!response) return false
  const status = response.status === undefined || response.status === null ? '' : String(response.status).trim().toUpperCase()
  const rescode = response.rescode === undefined || response.rescode === null ? '' : String(response.rescode).trim()
  return status === 'SUCCESS' && rescode === '00'
}

// -------------------------------------------------------------------------------------
// Pemanggilan provider
// -------------------------------------------------------------------------------------

export interface ProviderTransport {
  error: 'TIMEOUT' | 'PROVIDER_ERROR' | null
  httpStatus: number | null
}

export interface ProviderAttempt {
  provider: ProviderName
  /** True bila transport sukses DAN provider menjawab SUCCESS/00. */
  ok: boolean
  latencyMs: number
  httpStatus: number | null
  transportError: 'TIMEOUT' | 'PROVIDER_ERROR' | null
  status: string | null
  rescode: string | null
  /** Alasan percobaan dilewati (mis. breaker OPEN / kredensial belum diisi). */
  skipped?: string
}

export interface ProviderCallResult {
  provider: ProviderName
  response: PituProviderResponse | null
  transport: ProviderTransport
  latencyMs: number
}

const DEFAULT_PITU_TIMEOUT_MS = 25_000

async function fetchJson(
  url: string,
  body: unknown,
  headers: Record<string, string>,
  timeoutMs: number,
): Promise<{ body: unknown; httpStatus: number | null; transport: ProviderTransport; latencyMs: number }> {
  const startedAt = Date.now()
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)
  try {
    const res = await fetch(url, {
      method: 'POST',
      headers,
      body: JSON.stringify(body),
      signal: controller.signal,
    })
    let parsed: unknown = null
    try {
      parsed = await res.json()
    } catch {
      parsed = null
    }
    return {
      body: parsed,
      httpStatus: res.status,
      transport: { error: res.ok ? null : 'PROVIDER_ERROR', httpStatus: res.status },
      latencyMs: Date.now() - startedAt,
    }
  } catch (error) {
    const aborted = error instanceof Error && (error.name === 'AbortError' || /abort/i.test(error.message))
    return {
      body: null,
      httpStatus: null,
      transport: { error: aborted ? 'TIMEOUT' : 'PROVIDER_ERROR', httpStatus: null },
      latencyMs: Date.now() - startedAt,
    }
  } finally {
    clearTimeout(timer)
  }
}

/** Inquiry ke PituCode (bentuk request tetap sama seperti sebelumnya). */
export async function callPituProvider(input: {
  url: string
  apiKey: string
  idpel: string
  period: string
  timeoutMs?: number
}): Promise<ProviderCallResult> {
  const timeoutMs = input.timeoutMs && input.timeoutMs > 0 ? input.timeoutMs : DEFAULT_PITU_TIMEOUT_MS
  const result = await fetchJson(
    input.url,
    { nomor_id_pelanggan: input.idpel, periode_tagihan: input.period },
    { 'Content-Type': 'application/json', Authorization: `Bearer ${input.apiKey}` },
    timeoutMs,
  )
  return {
    provider: 'PITUCODE',
    response: (result.body ?? null) as PituProviderResponse | null,
    transport: result.transport,
    latencyMs: result.latencyMs,
  }
}

/** `ref_id` IAK wajib unik per request. */
export function makeIakRefId(prefix = 'BMAX'): string {
  const random = Math.random().toString(36).slice(2, 10).toUpperCase()
  return `${prefix}${Date.now()}${random}`.slice(0, 40)
}

/** Inquiry ke IAK (`inq-pasca`), lalu dinormalkan ke kontrak PituCode. */
export async function callIakProvider(input: {
  config: IakConfig
  idpel: string
  refId?: string
}): Promise<ProviderCallResult> {
  const refId = input.refId ?? makeIakRefId()
  const body = {
    commands: 'inq-pasca',
    username: input.config.username,
    code: input.config.productCode,
    hp: input.idpel,
    ref_id: refId,
    sign: iakInquirySign(input.config.username, input.config.apiKey, refId),
  }
  const result = await fetchJson(
    input.config.url,
    body,
    { 'Content-Type': 'application/json' },
    input.config.timeoutMs,
  )
  const response = normalizeIakResponse(result.body, { idpel: input.idpel, refId })
  return {
    provider: 'IAK',
    response,
    transport: result.transport,
    latencyMs: result.latencyMs,
  }
}

// -------------------------------------------------------------------------------------
// Routing primary -> fallback
// -------------------------------------------------------------------------------------

export interface ProviderPlan {
  primary: ProviderName
  fallback: ProviderName | null
}

const KNOWN_PROVIDERS: ProviderName[] = ['PITUCODE', 'IAK']

/** Urutan provider dari flag env (`PLN_PROVIDER_PRIMARY` / `PLN_PROVIDER_FALLBACK`). */
export function resolveProviderPlan(env: EnvReader): ProviderPlan {
  const parse = (raw: string | undefined, def: ProviderName | null): ProviderName | null => {
    const value = (raw ?? '').trim().toUpperCase()
    if (!value) return def
    if (value === 'NONE' || value === 'OFF' || value === 'DISABLED') return null
    return (KNOWN_PROVIDERS as string[]).includes(value) ? (value as ProviderName) : def
  }
  const primary = parse(env('PLN_PROVIDER_PRIMARY'), 'PITUCODE') ?? 'PITUCODE'
  // Default cadangan = provider yang bukan primary (PITUCODE <-> IAK).
  const fallbackRaw = parse(env('PLN_PROVIDER_FALLBACK'), primary === 'PITUCODE' ? 'IAK' : 'PITUCODE')
  const fallback = fallbackRaw && fallbackRaw !== primary ? fallbackRaw : null
  return { primary, fallback }
}

export interface RoutedInquiryResult {
  /** Provider yang akhirnya dipakai (null bila semua gagal/dilewati). */
  usedProvider: ProviderName | null
  /** Respons dari provider yang dipakai (bisa berisi status ERROR milik provider tersebut). */
  response: PituProviderResponse | null
  transport: ProviderTransport
  attempts: ProviderAttempt[]
  /** True bila hasil akhir berasal dari provider cadangan. */
  usedFallback: boolean
}

/**
 * Coba provider utama; pindah ke cadangan HANYA bila provider utama gagal di tingkat
 * transport (timeout/HTTP error) atau tidak menjawab SUCCESS/00. Respons SUCCESS/00 tidak
 * pernah diganti provider lain — aturan validasi tetap milik satu respons yang sama.
 */
export async function inquireWithFallback(input: {
  idpel: string
  period: string
  env: EnvReader
  pitu?: { url: string; apiKey: string; timeoutMs?: number } | null
  iak?: IakConfig | null
}): Promise<RoutedInquiryResult> {
  const plan = resolveProviderPlan(input.env)
  const order: ProviderName[] = plan.fallback ? [plan.primary, plan.fallback] : [plan.primary]
  const attempts: ProviderAttempt[] = []
  // Provider terakhir yang benar-benar dihubungi — dipakai bila semua gagal, supaya alasan
  // asli provider (mis. "01 TAGIHAN SUDAH LUNAS") tetap masuk audit, bukan dilempar sebagai
  // error generik. Status non-SUCCESS tetap ditolak validator (tidak menulis apa pun).
  let lastCalled: { provider: ProviderName; response: PituProviderResponse | null; transport: ProviderTransport } | null = null

  for (const provider of order) {
    const breaker = breakerFor(provider, input.env)
    if (!breaker.allow()) {
      attempts.push({
        provider,
        ok: false,
        latencyMs: 0,
        httpStatus: null,
        transportError: null,
        status: null,
        rescode: null,
        skipped: 'CIRCUIT_OPEN',
      })
      continue
    }

    let result: ProviderCallResult | null = null
    if (provider === 'PITUCODE') {
      if (!input.pitu?.url || !input.pitu?.apiKey) {
        attempts.push({
          provider,
          ok: false,
          latencyMs: 0,
          httpStatus: null,
          transportError: null,
          status: null,
          rescode: null,
          skipped: 'MISSING_CREDENTIALS',
        })
        continue
      }
      result = await callPituProvider({
        url: input.pitu.url,
        apiKey: input.pitu.apiKey,
        idpel: input.idpel,
        period: input.period,
        timeoutMs: input.pitu.timeoutMs,
      })
    } else {
      if (!input.iak) {
        attempts.push({
          provider,
          ok: false,
          latencyMs: 0,
          httpStatus: null,
          transportError: null,
          status: null,
          rescode: null,
          skipped: 'MISSING_CREDENTIALS',
        })
        continue
      }
      // Data sandbox TIDAK boleh dipakai untuk pelanggan nyata: fallback otomatis hanya
      // aktif saat IAK_MODE=production. Sandbox khusus endpoint diagnostik/manual.
      if (input.iak.mode !== 'production') {
        attempts.push({
          provider,
          ok: false,
          latencyMs: 0,
          httpStatus: null,
          transportError: null,
          status: null,
          rescode: null,
          skipped: 'SANDBOX_MODE',
        })
        continue
      }
      result = await callIakProvider({ config: input.iak, idpel: input.idpel })
    }

    lastCalled = { provider, response: result.response, transport: result.transport }
    const ok = result.transport.error === null && isProviderSuccess(result.response)
    attempts.push({
      provider,
      ok,
      latencyMs: result.latencyMs,
      httpStatus: result.transport.httpStatus,
      transportError: result.transport.error,
      status: result.response?.status === undefined || result.response?.status === null
        ? null
        : String(result.response.status),
      rescode: result.response?.rescode === undefined || result.response?.rescode === null
        ? null
        : String(result.response.rescode),
    })

    if (ok) {
      breaker.recordSuccess()
      return {
        usedProvider: provider,
        response: result.response,
        transport: result.transport,
        attempts,
        usedFallback: provider !== plan.primary,
      }
    }

    breaker.recordFailure()
  }

  if (lastCalled) {
    return {
      usedProvider: lastCalled.provider,
      response: lastCalled.response,
      transport: lastCalled.transport,
      attempts,
      usedFallback: lastCalled.provider !== plan.primary,
    }
  }

  const last = attempts[attempts.length - 1]
  return {
    usedProvider: null,
    response: null,
    transport: { error: 'PROVIDER_ERROR', httpStatus: last?.httpStatus ?? null },
    attempts,
    usedFallback: false,
  }
}

/** Ringkasan status breaker untuk endpoint diagnostik (tanpa kredensial). */
export function breakerSnapshot(env: EnvReader): Record<string, CircuitBreakerSnapshot> {
  return {
    PITUCODE: breakerFor('PITUCODE', env).snapshot(),
    IAK: breakerFor('IAK', env).snapshot(),
  }
}
