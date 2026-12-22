/**
 * =====================================================================================
 * JEMBATAN IAK UNTUK `pln-status-engine`
 * -------------------------------------------------------------------------------------
 * Engine cron menulis status `billings` dari respons PituCode berbentuk
 * `{ status, rescode, data:{...} }`. Modul ini memetakan klien IAK
 * (`iak-pln-client.ts`) ke bentuk yang sama, supaya engine bisa memakai IAK
 * tanpa mengubah aturan validasi, klasifikasi periode, maupun jalur tulis.
 *
 * Flag (semua default = perilaku lama, tidak ada perubahan):
 *   PLN_IAK_ENABLED   — `1|true|on|yes` untuk mengaktifkan. Selain itu: mati.
 *   PLN_IAK_MODE      — `fallback` (default) | `primary`
 *                       fallback: PituCode dulu, IAK hanya bila PituCode gagal.
 *                       primary : IAK dulu; PituCode hanya bila IAK tidak tersedia.
 *   PLN_IAK_STICKY_MS — default 60000. Setelah PituCode gagal di tingkat transport,
 *                       panggilan berikutnya dalam jendela ini langsung ke IAK
 *                       (menghemat anggaran runtime isolate saat provider down).
 *
 * Aturan keselamatan:
 *   * Kredensial hanya dibaca dari env server; tidak pernah dicetak/dikembalikan.
 *   * `01 TAGIHAN SUDAH LUNAS` dipetakan ke `detail.code = "50"`, satu-satunya
 *     sinyal PAID yang sudah dipahami `classify()` engine.
 *   * Kode lain (14/20/44/45/102/dll.) menjadi `status: "ERROR"` sehingga engine
 *     menolaknya (fail-closed) dan tidak menulis apa pun.
 *   * Tanpa kredensial IAK, modul mengembalikan `null` dan engine memakai PituCode.
 */

import { callIakProvider, isProviderSuccess, readIakConfig } from './iak-pln-client.ts'
import type { EnvReader, ProviderCallResult } from './iak-pln-client.ts'

export type IakMode = 'off' | 'fallback' | 'primary'

const TRUTHY = new Set(['1', 'true', 'on', 'yes', 'y'])

/** Mode IAK dari env; `off` bila flag tidak dinyalakan. */
export function iakModeFromEnv(env: EnvReader): IakMode {
  const enabled = String(env('PLN_IAK_ENABLED') ?? '').trim().toLowerCase()
  if (!TRUTHY.has(enabled)) return 'off'
  const mode = String(env('PLN_IAK_MODE') ?? 'fallback').trim().toLowerCase()
  return mode === 'primary' ? 'primary' : 'fallback'
}

/** Jendela "sticky fallback" setelah PituCode gagal transport (ms). */
export function iakStickyMs(env: EnvReader): number {
  const raw = Number(env('PLN_IAK_STICKY_MS') ?? 60_000)
  return Number.isFinite(raw) && raw >= 0 ? Math.min(raw, 600_000) : 60_000
}

/**
 * Bentuk respons engine dari hasil klien IAK.
 * `ok` hanya true untuk `00` (tagihan ada) dan `01` (sudah lunas).
 */
export function buildIakProviderResponse(result: ProviderCallResult): any {
  const response = result.response
  const rescode = response?.rescode === undefined || response?.rescode === null
    ? null
    : String(response.rescode).trim()
  const isPaid = rescode === '01'
  const isOk = result.transport.error === null && (isProviderSuccess(response) || isPaid)
  const payload: any = response?.data ?? null
  const httpStatus = result.transport.httpStatus ?? (result.transport.error === null ? 200 : 0)
  const attempts = 1

  if (!isOk) {
    return {
      http_status: httpStatus,
      ok: false,
      data: {
        status: 'ERROR',
        rescode,
        message: response?.message ?? result.transport.error ?? null,
        http_status: httpStatus,
      },
      elapsed_ms: result.latencyMs,
      attempts,
      provider: 'IAK',
      timeout: result.transport.error === 'TIMEOUT',
    }
  }

  if (isPaid) {
    // Engine mengenali PAID dari `detail.code === "50"`; tanpa nominal berarti
    // engine akan menempuh jalur PAID_NO_AMOUNT (pemulihan nominal dari sumber lokal).
    return {
      http_status: httpStatus,
      ok: true,
      data: {
        status: 'SUCCESS',
        rescode: rescode ?? '01',
        message: response?.message ?? 'TAGIHAN SUDAH LUNAS',
        detail: { code: '50' },
      },
      elapsed_ms: result.latencyMs,
      attempts,
      provider: 'IAK',
    }
  }

  return {
    http_status: httpStatus,
    ok: true,
    data: {
      status: 'SUCCESS',
      rescode: rescode ?? '00',
      message: response?.message ?? 'INQUIRY SUCCESS',
      data: {
        nomor_id_pelanggan: payload?.nomor_id_pelanggan ?? null,
        periode_tagihan: payload?.periode_tagihan ?? null,
        jumlah_tagihan_excl_fee: payload?.jumlah_tagihan_excl_fee ?? null,
        jumlah_admin: payload?.jumlah_admin ?? null,
        jumlah_denda: payload?.jumlah_denda ?? 0,
        jumlah_tagihan_total: payload?.jumlah_tagihan_total ?? null,
        stand_meter: payload?.stand_meter ?? null,
        nama_pelanggan: payload?.nama_pelanggan ?? null,
      },
    },
    elapsed_ms: result.latencyMs,
    attempts,
    provider: 'IAK',
  }
}

export interface IakInquiryOptions {
  idpel: string
  env: EnvReader
  /** Slot pacing engine (opsional) supaya IAK ikut aturan concurrency yang sama. */
  acquire?: () => Promise<void>
  release?: () => void
  /** Perekam outcome provider engine (opsional). */
  record?: (result: any) => void
}

/** Inquiry IAK; `null` bila flag mati / kredensial tidak lengkap / mode sandbox. */
export async function inquireViaIak(options: IakInquiryOptions): Promise<any | null> {
  const { config, missing } = readIakConfig(options.env)
  if (!config || missing.length > 0) return null
  // Data sandbox tidak boleh dipakai untuk pelanggan nyata.
  if (config.mode !== 'production') return null

  if (options.acquire) {
    try {
      await options.acquire()
    } catch (error) {
      // Deadline engine tercapai saat menunggu slot/circuit. Kembalikan error
      // terklasifikasi agar baris ditangani sebagai ERROR, bukan job stale.
      const shaped = {
        http_status: 0,
        ok: false,
        skipped: true,
        skip_reason: 'JOB_DEADLINE_EXCEEDED',
        data: { status: 'ERROR', message: 'JOB_DEADLINE_EXCEEDED', http_status: 0 },
        elapsed_ms: 0,
        attempts: 1,
        provider: 'IAK',
        timeout: false,
      }
      if (options.record) options.record(shaped)
      return shaped
    }
  }
  try {
    const result = await callIakProvider({ config, idpel: options.idpel })
    const shaped = buildIakProviderResponse(result)
    if (options.record) options.record(shaped)
    return shaped
  } catch (error) {
    const shaped = {
      http_status: 0,
      ok: false,
      data: { status: 'ERROR', message: String(error).slice(0, 200), http_status: 0 },
      elapsed_ms: 0,
      attempts: 1,
      provider: 'IAK',
      timeout: false,
    }
    if (options.record) options.record(shaped)
    return shaped
  } finally {
    if (options.release) options.release()
  }
}
