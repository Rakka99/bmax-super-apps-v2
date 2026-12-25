/**
 * =====================================================================================
 * PITUCODE PLN INQUIRY CLIENT
 * -------------------------------------------------------------------------------------
 * Modul tanpa akses database untuk memanggil endpoint PituCode
 * `GET /cek-tagihan-pln?customer_number=<idpel>` dan mengembalikan respons
 * dalam kontrak `PituProviderResponse` yang dipakai validator Bmax.
 *
 * Kredensial hanya dibaca server-side:
 *   PITUCODE_INQUIRY_URL — URL endpoint PituCode
 *   PITUCODE_API_KEY     — API key PituCode
 *   PITUCODE_TIMEOUT_MS  — opsional (default 15000)
 * =====================================================================================
 */

import type { PituProviderResponse } from './pitu-validation.ts'

export type PituTransportError = 'TIMEOUT' | 'PROVIDER_ERROR' | null

export interface PituTransport {
  error: PituTransportError
  httpStatus: number | null
}

export interface PituCallResult {
  provider: 'PITUCODE'
  response: PituProviderResponse | null
  transport: PituTransport
  latencyMs: number
}

const DEFAULT_PITU_TIMEOUT_MS = 15_000

/** Inquiry ke PituCode via GET (kontrak endpoint produksi: query `customer_number`). */
export async function callPituProvider(input: {
  url: string
  apiKey: string
  idpel: string
  timeoutMs?: number
}): Promise<PituCallResult> {
  const timeoutMs = input.timeoutMs && input.timeoutMs > 0 ? input.timeoutMs : DEFAULT_PITU_TIMEOUT_MS
  const startedAt = Date.now()
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)

  try {
    const url = new URL(input.url)
    url.searchParams.set('customer_number', input.idpel)
    const res = await fetch(url, {
      method: 'GET',
      headers: {
        'x-api-key': input.apiKey,
        Accept: 'application/json',
      },
      signal: controller.signal,
    })

    let parsed: unknown = null
    try {
      parsed = await res.json()
    } catch {
      parsed = null
    }

    const body = (parsed ?? null) as PituProviderResponse | null
    const bodyHttpStatus = Number((body as { http_status?: unknown } | null)?.http_status ?? 0) || 0
    const bodyStatus = String((body as { status?: unknown } | null)?.status ?? '').trim().toUpperCase()
    const bodyMessage = String((body as { message?: unknown } | null)?.message ?? '')
    const bodyTimeout = bodyStatus === 'ERROR' && /timeout|kesalahan jaringan/i.test(bodyMessage)

    const transport: PituTransport = bodyTimeout
      ? { error: 'TIMEOUT', httpStatus: res.status || bodyHttpStatus || null }
      : {
          error: res.ok ? null : 'PROVIDER_ERROR',
          httpStatus: res.status || null,
        }

    return {
      provider: 'PITUCODE',
      response: body,
      transport,
      latencyMs: Date.now() - startedAt,
    }
  } catch (error) {
    const aborted = error instanceof Error && (error.name === 'AbortError' || /abort/i.test(error.message))
    return {
      provider: 'PITUCODE',
      response: null,
      transport: { error: aborted ? 'TIMEOUT' : 'PROVIDER_ERROR', httpStatus: null },
      latencyMs: Date.now() - startedAt,
    }
  } finally {
    clearTimeout(timer)
  }
}
