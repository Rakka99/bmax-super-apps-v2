/**
 * =====================================================================================
 * IAK PLN INQUIRY — ADAPTER PROVIDER CADANGAN (READ-ONLY)
 * -------------------------------------------------------------------------------------
 * Endpoint ini adalah adapter IAK untuk PLN Pascabayar. Dipakai untuk:
 *   * memverifikasi kredensial/IP whitelist IAK dari server (sandbox maupun produksi),
 *   * melihat hasil normalisasi respons IAK ke kontrak `pitu-pln-inquiry`.
 *
 * PENTING: endpoint ini TIDAK menulis apa pun ke database (tanpa audit, tanpa update
 * billing). Jalur yang benar-benar memakai IAK sebagai cadangan otomatis adalah
 * `pitu-pln-inquiry` (flag `PLN_PROVIDER_PRIMARY` / `PLN_PROVIDER_FALLBACK`), yang tetap
 * melewati seluruh gerbang validasi §1–§26 sebelum menulis.
 *
 * Body: { "customer_no": "530000000000" }  (atau "idpel")
 * Respons tidak pernah memuat API key; nomor akun IAK ditampilkan tersamar.
 */

import { createClient } from 'https://esm.sh/@supabase/supabase-js@2.7.1'

import {
  breakerFor,
  callIakProvider,
  normalizeIakResponse,
  readIakConfig,
} from '../_shared/iak-pln-client.ts'
import { normalizeIdpel } from '../_shared/pitu-validation.ts'

const corsHeaders = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': 'authorization, x-client-info, apikey, content-type',
}

function jsonResponse(payload: unknown, status = 200): Response {
  return new Response(JSON.stringify(payload), {
    headers: { ...corsHeaders, 'Content-Type': 'application/json' },
    status,
  })
}

/** 081776900616 -> 0817****0616 (tidak pernah mengirim nomor utuh ke klien). */
function maskPhone(value: string): string {
  if (value.length < 8) return '****'
  return `${value.slice(0, 4)}****${value.slice(-4)}`
}

Deno.serve(async (req) => {
  if (req.method === 'OPTIONS') return new Response('ok', { headers: corsHeaders })

  try {
    const authHeader = req.headers.get('Authorization')
    const token = authHeader ? authHeader.replace('Bearer ', '') : ''

    const supabaseClient = createClient(
      Deno.env.get('SUPABASE_URL') ?? '',
      Deno.env.get('SUPABASE_ANON_KEY') ?? '',
      { global: { headers: { Authorization: authHeader ?? '' } } },
    )

    const { data: { user }, error: userError } = await supabaseClient.auth.getUser(token)
    if (userError || !user) {
      return jsonResponse(
        { success: false, message: 'Session tidak valid. Silakan login kembali.', error_code: 'UNAUTHORIZED' },
        401,
      )
    }

    const { data: profile, error: profileError } = await supabaseClient
      .from('profiles')
      .select('role, active')
      .eq('id', user.id)
      .single()

    if (profileError || !profile || profile.active !== true) {
      return jsonResponse(
        { success: false, message: 'Akses ditolak. Akun tidak aktif atau tidak ditemukan.', error_code: 'FORBIDDEN' },
        403,
      )
    }

    const role = String(profile.role ?? '').toUpperCase()
    if (!['ADMIN', 'SUPERVISOR', 'BILLER', 'SUPER_ADMIN'].includes(role)) {
      return jsonResponse({ success: false, message: 'Peran tidak dikenal.', error_code: 'FORBIDDEN' }, 403)
    }

    const contentType = req.headers.get('content-type') ?? ''
    if (!contentType.toLowerCase().includes('application/json')) {
      return jsonResponse(
        { success: false, message: 'Request harus menggunakan Content-Type application/json.', error_code: 'INVALID_CONTENT_TYPE' },
        400,
      )
    }

    const body = await req.json()
    const idpel = normalizeIdpel(body?.customer_no ?? body?.idpel ?? body?.customer_nos?.[0])
    if (!idpel || !/^\d{8,20}$/.test(idpel)) {
      return jsonResponse(
        { success: false, message: 'customer_no wajib berupa 8–20 digit ID pelanggan PLN.', error_code: 'INVALID_REQUEST' },
        400,
      )
    }

    const { config, missing } = readIakConfig((key) => Deno.env.get(key))
    if (!config) {
      return jsonResponse(
        {
          success: false,
          message: `Kredensial IAK belum dikonfigurasi di server (${missing.join(', ')}).`,
          error_code: 'SERVER_ERROR',
        },
        500,
      )
    }

    const breaker = breakerFor('IAK', (key) => Deno.env.get(key))
    if (!breaker.allow()) {
      return jsonResponse(
        {
          success: false,
          message: 'Circuit breaker IAK sedang terbuka. Coba lagi setelah cooldown.',
          error_code: 'PROVIDER_CIRCUIT_OPEN',
          breaker: breaker.snapshot(),
        },
        503,
      )
    }

    const result = await callIakProvider({ config, idpel })
    const normalized = result.response ?? normalizeIakResponse(null, { idpel, refId: '' })
    const ok = result.transport.error === null && normalized.status === 'SUCCESS' && normalized.rescode === '00'

    if (ok) breaker.recordSuccess()
    else breaker.recordFailure()

    const payload = (normalized.data ?? {}) as Record<string, unknown>

    return jsonResponse({
      success: ok,
      provider: 'IAK',
      mode: config.mode,
      product_code: config.productCode,
      account: maskPhone(config.username),
      idpel,
      latency_ms: result.latencyMs,
      http_status: result.transport.httpStatus,
      transport_error: result.transport.error,
      response: {
        status: normalized.status ?? null,
        rescode: normalized.rescode ?? null,
        message: normalized.message ?? null,
        // Normalisasi ke kontrak pitu-pln-inquiry (field yang dipakai validator):
        nomor_id_pelanggan: payload.nomor_id_pelanggan ?? null,
        periode_tagihan: payload.periode_tagihan ?? null,
        jumlah_tagihan_excl_fee: payload.jumlah_tagihan_excl_fee ?? null,
        jumlah_admin: payload.jumlah_admin ?? null,
        jumlah_denda: payload.jumlah_denda ?? null,
        jumlah_tagihan_total: payload.jumlah_tagihan_total ?? null,
        stand_meter: payload.stand_meter ?? null,
        nama_pelanggan: payload.nama_pelanggan ?? null,
        tarif: payload.tarif ?? null,
        daya: payload.daya ?? null,
        provider_tr_id: payload.provider_tr_id ?? null,
        provider_ref_id: payload.provider_ref_id ?? null,
      },
      breaker: breaker.snapshot(),
    }, ok ? 200 : 502)
  } catch (error) {
    console.error('Edge Function IAK error:', (error as Error)?.message ?? String(error))
    return jsonResponse(
      { success: false, message: 'Terjadi kesalahan pada server.', error_code: 'INTERNAL_ERROR' },
      500,
    )
  }
})
