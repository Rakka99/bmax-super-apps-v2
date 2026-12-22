/**
 * ============================================================================
 * IAK PPOB CLIENT — PLN PASCABAYAR (INQUIRY / PAY / STATUS)
 * ----------------------------------------------------------------------------
 * Modul baru, TERPISAH dari `iak-pln-client.ts` yang dipakai monitoring.
 * Tujuannya: menambah jalur pembayaran IAK tanpa mengubah perilaku
 * `pitu-pln-inquiry` / PLN status engine yang sedang berjalan.
 *
 * Kredensial dibaca dari env yang SUDAH ADA di edge-runtime:
 *   IAK_USERNAME, IAK_API_KEY, IAK_MODE, IAK_INQUIRY_URL,
 *   IAK_PLN_PRODUCT_CODE, IAK_TIMEOUT_MS
 *
 * Tidak ada kredensial yang dikirim ke klien atau ditulis ke log.
 * ============================================================================
 */

import { md5Hex } from './iak-pln-client.ts'

export interface IakPpobConfig {
  username: string
  apiKey: string
  url: string
  prepaidUrl: string
  productCode: string
  timeoutMs: number
  mode: 'production' | 'sandbox'
}

const DEFAULT_URL = {
  production: 'https://postpaid.iak.id/api/v1/bill/check',
  sandbox: 'https://testpostpaid.mobilepulsa.net/api/v1/bill/check',
} as const

const DEFAULT_PREPAID_URL = {
  production: 'https://prepaid.iak.id',
  sandbox: 'https://prepaid.iak.dev',
} as const

export type IakPpobAction = 'inquiry' | 'pay' | 'status'

export function readIakPpobConfig(env: (key: string) => string | undefined): {
  config: IakPpobConfig | null
  missing: string[]
} {
  const username = (env('IAK_USERNAME') ?? '').trim()
  const apiKey = (env('IAK_API_KEY') ?? '').trim()
  const missing: string[] = []
  if (!username) missing.push('IAK_USERNAME')
  if (!apiKey) missing.push('IAK_API_KEY')
  if (missing.length > 0) return { config: null, missing }

  const mode = (env('IAK_MODE') ?? 'production').trim().toLowerCase() === 'sandbox'
    ? 'sandbox'
    : 'production'
  const timeoutRaw = Number(env('IAK_TIMEOUT_MS') ?? 12_000)
  return {
    config: {
      username,
      apiKey,
      url: (env('IAK_INQUIRY_URL') ?? '').trim() || DEFAULT_URL[mode],
      prepaidUrl: (env('IAK_PREPAID_URL') ?? '').trim().replace(/\/+$/, '') || DEFAULT_PREPAID_URL[mode],
      productCode: (env('IAK_PLN_PRODUCT_CODE') ?? '').trim() || 'PLNPOSTPAID',
      timeoutMs: Number.isFinite(timeoutRaw) && timeoutRaw > 0 ? timeoutRaw : 12_000,
      mode,
    },
    missing,
  }
}

/** Sign IAK untuk inq/pay/check-status: md5(username + api_key + ref_id). */
export function iakPpobSign(username: string, apiKey: string, refId: string): string {
  return md5Hex(`${username}${apiKey}${refId}`)
}

export function makePpobRefId(): string {
  const random = Math.random().toString(36).slice(2, 10).toUpperCase()
  return `PPOB${Date.now()}${random}`.slice(0, 40)
}

function asRecord(value: unknown): Record<string, unknown> | null {
  return value && typeof value === 'object' && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null
}

function toNumber(value: unknown): number | null {
  if (value === null || value === undefined || value === '') return null
  if (typeof value === 'number') return Number.isFinite(value) ? value : null
  const text = String(value).trim().replace(/^(rp|idr)\.?\s*/i, '').replace(/,/g, '')
  if (!/^-?\d+(\.\d+)?$/.test(text)) return null
  const n = Number(text)
  return Number.isFinite(n) ? n : null
}

function toInt(value: unknown): number {
  const n = toNumber(value)
  return n === null ? 0 : Math.round(n)
}

function collectPeriods(data: Record<string, unknown> | null): string[] {
  if (!data) return []
  const desc = asRecord(data.desc)
  const tagihan = desc ? asRecord(desc.tagihan) : null
  const detail = tagihan?.detail
  const found: string[] = []
  if (Array.isArray(detail)) {
    for (const row of detail) {
      const record = asRecord(row)
      const raw = record?.periode
      if (raw === null || raw === undefined) continue
      const digits = String(raw).replace(/\D/g, '')
      if (/^\d{6}$/.test(digits)) found.push(digits)
    }
  }
  if (found.length === 0 && data.period !== null && data.period !== undefined) {
    const digits = String(data.period).replace(/\D/g, '')
    if (/^\d{6}$/.test(digits)) found.push(digits)
  }
  return Array.from(new Set(found)).sort()
}

function sumPenalty(data: Record<string, unknown> | null): number {
  if (!data) return 0
  const desc = asRecord(data.desc)
  const tagihan = desc ? asRecord(desc.tagihan) : null
  const detail = tagihan?.detail
  if (!Array.isArray(detail)) return 0
  let total = 0
  for (const row of detail) {
    const record = asRecord(row)
    total += toInt(record?.denda)
  }
  return total
}

const MONTHS = ['JAN', 'FEB', 'MAR', 'APR', 'MEI', 'JUN', 'JUL', 'AGU', 'SEP', 'OKT', 'NOV', 'DES']

export function formatPeriodLabel(periods: string[]): string | null {
  if (periods.length === 0) return null
  const label = (period: string) => {
    const month = Number(period.slice(4, 6)) - 1
    const abbr = MONTHS[month]
    return abbr ? `${abbr} ${period.slice(0, 4)}` : null
  }
  const first = label(periods[0])
  const last = label(periods[periods.length - 1])
  if (!first || !last) return null
  return periods.length === 1 ? first : `${first} - ${last} (${periods.length} bulan)`
}

export interface IakPpobTransaction {
  idpel: string
  customerName: string | null
  period: string | null
  tariff: string | null
  power: string | null
  billAmount: number
  penalty: number
  providerAdmin: number
  providerCost: number
  /** Harga yang benar-benar memotong deposit IAK (price - komisi). */
  sellingPrice: number
  periodCodes: string[]
  code: string
  message: string | null
  providerRef: string | null
  serial: string | null
}

export interface IakPpobResult {
  success: boolean
  /** checkstatus IAK: 0 belum diterima, 1 sukses, 2 gagal, 3 diproses. */
  providerStatus: number | null
  /** Kode 39/05 atau status 3 = masih diproses, JANGAN refund otomatis. */
  pending: boolean
  transportError: 'TIMEOUT' | 'PROVIDER_ERROR' | null
  httpStatus: number | null
  latencyMs: number
  code: string
  message: string | null
  transaction: IakPpobTransaction | null
}

async function postIak(
  config: IakPpobConfig,
  body: Record<string, unknown>,
  url: string = config.url,
): Promise<{ body: unknown; httpStatus: number | null; transportError: 'TIMEOUT' | 'PROVIDER_ERROR' | null; latencyMs: number }> {
  const startedAt = Date.now()
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), config.timeoutMs)
  try {
    const response = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
      signal: controller.signal,
    })
    let parsed: unknown = null
    try {
      parsed = await response.json()
    } catch {
      parsed = null
    }
    return {
      body: parsed,
      httpStatus: response.status,
      transportError: response.ok ? null : 'PROVIDER_ERROR',
      latencyMs: Date.now() - startedAt,
    }
  } catch (error) {
    const aborted = error instanceof Error && (error.name === 'AbortError' || /abort/i.test(error.message))
    return {
      body: null,
      httpStatus: null,
      transportError: aborted ? 'TIMEOUT' : 'PROVIDER_ERROR',
      latencyMs: Date.now() - startedAt,
    }
  } finally {
    clearTimeout(timer)
  }
}

function normalize(
  raw: unknown,
  input: { idpel: string; refId: string },
): IakPpobResult {
  const root = asRecord(raw)
  const data = root ? asRecord(root.data) : null
  const code = data?.response_code === null || data?.response_code === undefined
    ? ''
    : String(data.response_code).trim()
  const message = data?.message === null || data?.message === undefined
    ? null
    : String(data.message).trim()

  if (!data) {
    return {
      success: false,
      providerStatus: null,
      pending: false,
      transportError: null,
      httpStatus: null,
      latencyMs: 0,
      code,
      message,
      transaction: null,
    }
  }

  const periods = collectPeriods(data)
  const desc = asRecord(data.desc)
  const nominal = toInt(data.nominal)
  const providerAdmin = toInt(data.admin)
  const penalty = sumPenalty(data)
  const price = toInt(data.price)
  const computed = nominal + providerAdmin + penalty
  const providerCost = price > 0 ? price : computed
  const sellingPriceRaw = toInt(data.selling_price)
  const sellingPrice = sellingPriceRaw > 0 ? sellingPriceRaw : providerCost

  const transaction: IakPpobTransaction = {
    idpel: data.hp === null || data.hp === undefined ? input.idpel : String(data.hp),
    customerName: data.tr_name === null || data.tr_name === undefined ? null : String(data.tr_name),
    period: formatPeriodLabel(periods),
    tariff: desc?.tarif === null || desc?.tarif === undefined ? null : String(desc.tarif),
    power: desc?.daya === null || desc?.daya === undefined ? null : String(desc.daya),
    billAmount: nominal,
    penalty,
    providerAdmin,
    providerCost,
    sellingPrice,
    periodCodes: periods,
    code,
    message,
    providerRef: data.tr_id === null || data.tr_id === undefined ? null : String(data.tr_id),
    serial: data.sn === null || data.sn === undefined
      ? (data.serial_number === null || data.serial_number === undefined ? null : String(data.serial_number))
      : String(data.sn),
  }

  const providerStatus = toNumber(data.status)
  const pending = code === '39' || code === '05' || providerStatus === 3

  return {
    // checkstatus: kode 00 + status 1 = pembayaran sukses. Status lain bukan sukses.
    success: code === '00' && (providerStatus === null || providerStatus === 1),
    providerStatus,
    pending,
    transportError: null,
    httpStatus: null,
    latencyMs: 0,
    code,
    message,
    transaction,
  }
}

export async function callIakPpob(
  config: IakPpobConfig,
  action: IakPpobAction,
  input: { idpel?: string; refId: string; trId?: string | null },
): Promise<IakPpobResult> {
  const refId = input.refId
  let body: Record<string, unknown>

  if (action === 'inquiry') {
    // inq-pasca: sign = md5(username + api_key + ref_id)
    body = {
      commands: 'inq-pasca',
      username: config.username,
      code: config.productCode,
      hp: input.idpel ?? '',
      ref_id: refId,
      sign: iakPpobSign(config.username, config.apiKey, refId),
    }
  } else if (action === 'pay') {
    // pay-pasca WAJIB memakai tr_id dari respons inquiry, bukan ref_id.
    const trId = (input.trId ?? '').trim()
    body = {
      commands: 'pay-pasca',
      username: config.username,
      tr_id: trId,
      sign: iakPpobSign(config.username, config.apiKey, trId),
    }
  } else {
    // checkstatus: sign = md5(username + api_key + 'cs'), ref_id inquiry.
    body = {
      commands: 'checkstatus',
      username: config.username,
      ref_id: refId,
      sign: iakPpobSign(config.username, config.apiKey, 'cs'),
    }
  }

  const response = await postIak(config, body)
  const normalized = normalize(response.body, { idpel: input.idpel ?? '', refId })
  return {
    ...normalized,
    transportError: response.transportError,
    httpStatus: response.httpStatus,
    latencyMs: response.latencyMs,
  }
}

export interface IakBalanceResult {
  success: boolean
  balance: number | null
  rc: string
  message: string | null
  transportError: 'TIMEOUT' | 'PROVIDER_ERROR' | null
  latencyMs: number
}

/**
 * Check Balance resmi IAK (prepaid core v2):
 *   POST {prepaid}/api/check-balance
 *   body { username, sign: md5(username + api_key + 'bl') }
 *   response data { balance, message, rc }
 *
 * Dipakai untuk memverifikasi deposit IAK yang masuk dan menampilkan saldo
 * deposit resmi di layar Admin. Read-only.
 */
export async function checkIakBalance(config: IakPpobConfig): Promise<IakBalanceResult> {
  const body = {
    username: config.username,
    sign: md5Hex(`${config.username}${config.apiKey}bl`),
  }
  const response = await postIak(config, body, `${config.prepaidUrl}/api/check-balance`)
  const root = asRecord(response.body)
  const data = root ? asRecord(root.data) : null
  const rc = data?.rc === null || data?.rc === undefined ? '' : String(data.rc).trim()
  const message = data?.message === null || data?.message === undefined
    ? null
    : String(data.message).trim()
  const balance = toNumber(data?.balance)
  return {
    success: !response.transportError && rc === '00' && balance !== null,
    balance,
    rc,
    message,
    transportError: response.transportError,
    latencyMs: response.latencyMs,
  }
}
