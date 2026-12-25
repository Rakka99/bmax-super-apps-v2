/**
 * =====================================================================================
 * PITUCODE PLN INQUIRY — WORKER VALIDASI IDPEL + PERIODE
 * -------------------------------------------------------------------------------------
 * Jalur inquiry PLN/PituCode dengan gerbang validasi §1–§26 SEBELUM menyentuh data Bmax:
 *
 *   parse → normalize IDPEL → normalize periode → cari customer → exact IDPEL match →
 *   periode target tercakup → jumlah bulan konsisten → SUCCESS/00 → amount →
 *   reconciliation → BARU update billing
 *
 * Prinsip yang ditegakkan:
 *   * IDPEL EXACT match (`bmax_idpel_key`) — tidak ada LIKE/ILIKE/contains/prefix (§3, §23).
 *   * Periode target wajib tercakup + window 1/2/3 bulan (§9–§11, §22).
 *   * Nominal provider TIDAK PERNAH meng-overwrite `billings.amount` — selisih masuk
 *     `pitu_amount_reconciliation` (§16, §17, AC-AMOUNT-01).
 *   * Kegagalan/timeout provider TIDAK menghapus data billing yang valid (§25 AC-SAFETY-01).
 *   * Penulisan hanya lewat RPC `bmax_record_pitu_inquiry` yang memvalidasi ULANG di sisi
 *     database + trigger `trg_bmax_guard_pitu_billing_write` (phase_65).
 *
 * Secret yang dibutuhkan (server-side, JANGAN pernah dikirim ke klien):
 *   PLN_INQUIRY_PROVIDER — `PITUCODE` (default) atau `DIGIPRO`; tanpa fallback otomatis.
 *   PITUCODE_INQUIRY_URL — URL lengkap endpoint inquiry (dari dashboard PituCode).
 *   PITUCODE_API_KEY     — kredensial inquiry.
 *   PITUCODE_TIMEOUT_MS  — opsional (default 15000).
 *   DIGIPRO_API_URL      — opsional (default endpoint transaksi DigiPro SB).
 *   DIGIPRO_USERNAME     — username H2H DigiPro.
 *   DIGIPRO_API_KEY      — API key H2H DigiPro.
 *   DIGIPRO_PLN_CODE     — opsional (default `PLNP`, SKU aktif akun production).
 *   DIGIPRO_TIMEOUT_MS   — opsional (default 15000).
 *
 * Provider inquiry dipilih eksplisit dari env (default PituCode, tanpa fallback
 * otomatis). Hasil provider tetap harus lolos seluruh gerbang validasi di bawah
 * sebelum menyentuh `billings`.
 */

import { createClient } from 'https://esm.sh/@supabase/supabase-js@2.7.1'

import { callPituProvider } from '../_shared/pitucode-pln-client.ts'
import {
  inquiryProviderLabel,
  resolveInquiryProvider,
} from '../_shared/digipro-rc.ts'
import {
  callDigiProProvider,
  DEFAULT_DIGIPRO_API_URL,
  DEFAULT_DIGIPRO_PLN_CODE,
} from '../_shared/digipro-pln-client.ts'
import {
  buildAuditRow,
  decideBillingUpdate,
  normalizeBillingPeriod,
  normalizeIdpel,
  validatePituInquiry,
  type PituProviderResponse,
} from '../_shared/pitu-validation.ts'

const corsHeaders = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': 'authorization, x-client-info, apikey, content-type',
}

/** Batas pemeriksaan manual per request (sama dengan jalur DDTN yang sudah berjalan). */
const MAX_IDPELS_PER_REQUEST = 5
const DEFAULT_TIMEOUT_MS = 15_000

function jsonResponse(payload: unknown, status = 200): Response {
  return new Response(JSON.stringify(payload), {
    headers: { ...corsHeaders, 'Content-Type': 'application/json' },
    status,
  })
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
      .select('role, active, biller_id, ulp_id')
      .eq('id', user.id)
      .single()

    if (profileError || !profile || profile.active !== true) {
      return jsonResponse(
        { success: false, message: 'Akses ditolak. Akun tidak aktif atau tidak ditemukan.', error_code: 'FORBIDDEN' },
        403,
      )
    }

    const userRole = String(profile.role ?? '').toUpperCase()
    const userBillerId = profile.biller_id as string | null

    if (!['ADMIN', 'SUPERVISOR', 'BILLER', 'SUPER_ADMIN'].includes(userRole)) {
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
    const rawIdpels: unknown = body?.customer_nos ?? body?.idpels
    const targetPeriod = normalizeBillingPeriod(body?.period)

    if (!targetPeriod) {
      return jsonResponse(
        {
          success: false,
          message: 'periode tagihan wajib dikirim dalam format YYYYMM (contoh 202610).',
          error_code: 'INVALID_PERIOD_FORMAT',
        },
        400,
      )
    }

    if (!Array.isArray(rawIdpels) || rawIdpels.length === 0) {
      return jsonResponse(
        { success: false, message: 'customer_nos harus berupa array dengan minimal 1 ID pelanggan.', error_code: 'INVALID_REQUEST' },
        400,
      )
    }

    if (rawIdpels.length > MAX_IDPELS_PER_REQUEST) {
      return jsonResponse(
        {
          success: false,
          message: `Maksimal ${MAX_IDPELS_PER_REQUEST} ID pelanggan per pemeriksaan pada tahap ini.`,
          error_code: 'TOO_MANY_CUSTOMERS',
        },
        400,
      )
    }

    const idpels = rawIdpels
      .map((value: unknown) => normalizeIdpel(value))
      .filter((value: string) => value.length >= 8 && value.length <= 20 && /^\d+$/.test(value))

    if (idpels.length === 0) {
      return jsonResponse(
        { success: false, message: 'Tidak ada ID pelanggan yang valid.', error_code: 'INVALID_REQUEST' },
        400,
      )
    }

    if (userRole === 'BILLER' && !userBillerId) {
      return jsonResponse(
        { success: false, message: 'Biller tidak memiliki scope pelanggan. Hubungi admin.', error_code: 'FORBIDDEN' },
        403,
      )
    }

    const selectedProvider = resolveInquiryProvider(Deno.env.get('PLN_INQUIRY_PROVIDER'))
    const providerLabel = inquiryProviderLabel(selectedProvider)
    const providerPlan = { primary: selectedProvider, fallback: null }

    const inquiryUrl = Deno.env.get('PITUCODE_INQUIRY_URL') ?? ''
    const apiKey = Deno.env.get('PITUCODE_API_KEY') ?? ''
    const timeoutMs = Number(Deno.env.get('PITUCODE_TIMEOUT_MS') ?? DEFAULT_TIMEOUT_MS) || DEFAULT_TIMEOUT_MS
    const digiproUrl = (Deno.env.get('DIGIPRO_API_URL') ?? '').trim() || DEFAULT_DIGIPRO_API_URL
    const digiproUsername = (Deno.env.get('DIGIPRO_USERNAME') ?? '').trim()
    const digiproApiKey = (Deno.env.get('DIGIPRO_API_KEY') ?? '').trim()
    const digiproPlnCode = (Deno.env.get('DIGIPRO_PLN_CODE') ?? '').trim() || DEFAULT_DIGIPRO_PLN_CODE
    const digiproTimeoutMs = Number(Deno.env.get('DIGIPRO_TIMEOUT_MS') ?? DEFAULT_TIMEOUT_MS) || DEFAULT_TIMEOUT_MS

    const providerConfigured = selectedProvider === 'DIGIPRO'
      ? Boolean(digiproUsername && digiproApiKey)
      : Boolean(inquiryUrl && apiKey)
    if (!providerConfigured) {
      console.warn(selectedProvider === 'DIGIPRO'
        ? 'DIGIPRO_USERNAME / DIGIPRO_API_KEY belum dikonfigurasi'
        : 'PITUCODE_INQUIRY_URL / PITUCODE_API_KEY belum dikonfigurasi')
      return jsonResponse(
        {
          success: false,
          message: `Konfigurasi endpoint/kredensial inquiry ${providerLabel} belum tersedia di server.`,
          error_code: 'SERVER_ERROR',
        },
        500,
      )
    }

    let updated = 0
    let skipped = 0
    let errors = 0
    const results: Array<Record<string, unknown>> = []
    const updateErrors: string[] = []

    for (const idpel of idpels) {
      try {
        // §4/§24 langkah 4–6: cari customer DULU, exact match, dengan scope peran.
        const { data: customerRow, error: customerError } = await supabaseClient
          .rpc('bmax_find_customer_by_idpel', { p_idpel: idpel })

        if (customerError) {
          console.error(`Pencarian customer gagal untuk IDPEL ${idpel}:`, customerError)
        }

        const customer = (customerRow ?? null) as Record<string, unknown> | null
        const customerFound = !customerError && customer !== null

        // Scope biller lapis kedua di worker (RPC juga memeriksa; pelanggaran = tidak diproses).
        if (customerFound && userRole === 'BILLER' && String(customer?.biller_id ?? '') !== String(userBillerId)) {
          skipped += 1
          results.push({ idpel, validation_status: 'INVALID_IDPEL', reason: 'BILLER_SCOPE_VIOLATION', billing_update: {} })
          continue
        }

        // Billing periode target (exact eq — periode tidak pernah ditebak).
        let billing: Record<string, unknown> | null = null
        if (customerFound) {
          const { data: billingRow, error: billingError } = await supabaseClient
            .from('billings')
            .select('id, customer_id, period, amount, stand_meter, category, status, source')
            .eq('customer_id', customer?.id ?? '')
            .eq('period', targetPeriod)
            .limit(1)

          if (billingError) {
            console.error(`Pembacaan billing gagal untuk IDPEL ${idpel} periode ${targetPeriod}:`, billingError)
          }
          billing = ((billingRow ?? [])[0] ?? null) as Record<string, unknown> | null
        }

        // Provider inquiry dipilih dari env (PituCode default/rollback, atau DigiPro).
        // Tidak ada fallback otomatis antar provider.
        let response: PituProviderResponse | null = null
        let transport: { error: 'TIMEOUT' | 'PROVIDER_ERROR' | null; httpStatus: number | null } = {
          error: null,
          httpStatus: null,
        }
        let providerTrace: Record<string, unknown>
        if (selectedProvider === 'DIGIPRO') {
          const call = await callDigiProProvider({
            url: digiproUrl,
            username: digiproUsername,
            apiKey: digiproApiKey,
            plnCode: digiproPlnCode,
            idpel,
            timeoutMs: digiproTimeoutMs,
          })
          response = call.response
          transport = call.transport
          providerTrace = {
            provider_used: call.provider,
            used_fallback: false,
            ref_id: call.refId,
            provider_reason: call.reason ?? null,
            rc: call.rc ?? null,
            attempts: [{
              provider: call.provider,
              ok: transport.error === null && response.status === 'SUCCESS' && response.rescode === '00',
              skipped: null,
              http_status: transport.httpStatus,
              status: response.status,
              rescode: response.rescode,
              latency_ms: call.latencyMs,
              ref_id: call.refId,
              provider_reason: call.reason ?? null,
              rc: call.rc ?? null,
            }],
          }
        } else {
          const call = await callPituProvider({
            url: inquiryUrl,
            apiKey,
            idpel,
            timeoutMs,
          })
          response = call.response
          transport = call.transport
          providerTrace = {
            provider_used: call.provider,
            used_fallback: false,
            attempts: [{
              provider: call.provider,
              ok: transport.error === null && response?.status === 'SUCCESS' && response?.rescode === '00',
              skipped: null,
              http_status: transport.httpStatus,
              status: response?.status ?? null,
              rescode: response?.rescode ?? null,
              latency_ms: call.latencyMs,
            }],
          }
        }

        // Validasi murni (§24) — hasilnya yang menentukan boleh/tidaknya data dipakai.
        const validation = validatePituInquiry({
          idpel,
          period: targetPeriod,
          response,
          transport,
          customerFound,
          customer: customer
            ? {
                id: String(customer.id ?? ''),
                idpel: String(customer.id_pelanggan ?? ''),
                nama: customer.nama === null || customer.nama === undefined ? null : String(customer.nama),
                tarif: customer.tarif === null || customer.tarif === undefined ? null : String(customer.tarif),
                daya: (customer.daya ?? null) as number | string | null,
              }
            : null,
          billing: billing
            ? {
                id: String(billing.id ?? ''),
                customerId: String(billing.customer_id ?? ''),
                period: billing.period === null || billing.period === undefined ? null : String(billing.period),
                amount: (billing.amount ?? null) as number | string | null,
                standMeter: billing.stand_meter === null || billing.stand_meter === undefined
                  ? null
                  : String(billing.stand_meter),
                category: billing.category === null || billing.category === undefined ? null : String(billing.category),
                status: billing.status === null || billing.status === undefined ? null : String(billing.status),
                source: billing.source === null || billing.source === undefined ? null : String(billing.source),
              }
            : null,
        })

        const auditRow = buildAuditRow(validation, {
          response,
          queriedAt: new Date().toISOString(),
        })

        // Satu gerbang tulis: audit + (bila diizinkan) update billing yang sudah divalidasi ulang.
        const { data: rpcData, error: rpcError } = await supabaseClient.rpc('bmax_record_pitu_inquiry', {
          p_idpel: idpel,
          p_period: targetPeriod,
          p_audit: auditRow,
          p_provider_months: validation.providerMonths,
        })

        if (rpcError) {
          console.error(`Pencatatan inquiry gagal untuk IDPEL ${idpel}:`, rpcError)
          errors += 1
          updateErrors.push(`${idpel}: ${rpcError.message}`)
          results.push({
            idpel,
            validation_status: validation.validationStatus,
            reasons: validation.reasons,
            billing_update: {},
            provider: providerTrace,
            error: rpcError.message,
          })
          continue
        }

        const applied = (rpcData?.billing_update ?? {}) as Record<string, unknown>
        const decision = decideBillingUpdate(validation)
        const wroteSomething = Object.keys(applied).length > 0
        if (wroteSomething) updated += 1
        else skipped += 1

        results.push({
          idpel,
          validation_status: validation.validationStatus,
          reasons: validation.reasons,
          provider_period_text: validation.providerPeriodLabel,
          provider_months: validation.providerMonths,
          amount_match: validation.amountMatch,
          needs_reconciliation: validation.needsReconciliation,
          stand_meter_eligible: validation.standMeterEligible,
          provider: providerTrace,
          billing_update: applied,
          // Jejak keputusan worker vs hasil database (audit silang, tanpa nilai finansial).
          worker_decision: {
            planned_fields: Object.keys(decision.update).sort(),
            blocked_financial_fields: decision.blockedFinancialFields,
            reason: decision.reason,
          },
          database_result: rpcData,
        })
      } catch (perIdpelError) {
        console.error(`Error memproses IDPEL ${idpel}:`, perIdpelError)
        errors += 1
        updateErrors.push(`${idpel}: ${(perIdpelError as Error)?.message ?? String(perIdpelError)}`)
      }
    }

    // Observability: catat job seperti jalur provider lain (tanpa nilai finansial sensitif).
    try {
      await supabaseClient.from('sync_jobs').insert({
        job_type: selectedProvider === 'DIGIPRO' ? 'DIGIPRO_PLN_INQUIRY' : 'PITUCODE_PLN_INQUIRY',
        source: 'EDGE_FUNCTION',
        status: errors > 0 ? 'COMPLETED_WITH_ERRORS' : 'COMPLETED',
        actor_id: user.id,
        total_records: idpels.length,
        updated_records: updated,
        skipped_records: skipped,
        failed_records: errors,
        period: targetPeriod,
        scope: userRole,
        metadata: {
          provider: providerLabel,
          provider_mode: selectedProvider === 'DIGIPRO' ? 'digipro_only' : 'pitu_only',
          results_summary: results.map((r) => ({
            idpel: r.idpel,
            validation_status: r.validation_status,
            provider_used: (r.provider as { provider_used?: string | null } | undefined)?.provider_used ?? null,
          })),
          provider_plan: providerPlan,
          providers_used: Array.from(
            new Set(
              results
                .map((r) => (r.provider as { provider_used?: string | null } | undefined)?.provider_used)
                .filter((value): value is string => Boolean(value)),
            ),
          ),
          updated_count: updated,
          skipped_count: skipped,
          error_count: errors,
        },
      })
    } catch (logError) {
      console.warn('Failed to log sync job:', logError)
    }

    return jsonResponse({
      success: true,
      message: `Inquiry selesai. Diperbarui: ${updated}, Dilewati: ${skipped}, Error: ${errors}`,
      period: targetPeriod,
      data: results,
      summary: {
        updated,
        skipped,
        errors,
        update_errors: updateErrors.length > 0 ? updateErrors.slice(0, 5) : undefined,
      },
    })
  } catch (error) {
    console.error('Edge Function error:', error)
    return jsonResponse(
      {
        success: false,
        message: 'Terjadi kesalahan pada server.',
        error_code: 'INTERNAL_ERROR',
        error_detail: (error as Error)?.message ?? String(error),
      },
      500,
    )
  }
})
