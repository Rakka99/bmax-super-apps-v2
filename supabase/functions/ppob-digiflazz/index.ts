/**
 * ============================================================================
 * PPOB DIGIFLAZZ — INQUIRY / PAY / STATUS (PLN PASCABAYAR)
 * ----------------------------------------------------------------------------
 * Menggantikan `ppob-iak`. Semua nominal tagihan berasal dari re-inquiry Digiflazz
 * di server; nominal dari klien tidak pernah dipercaya.
 *
 * Keamanan:
 *   * Wajib JWT user aktif (Supabase Auth).
 *   * Member PPOB wajib aktif; fitur & pembayaran dikunci ppob_settings.
 *   * ref_id lokal klien (PPOB...) untuk idempotensi; ref_id Digiflazz khusus
 *     (provider_ref_id) dipakai ulang untuk pay-pasca & status-pasca.
 *   * Wallet dipotong atomik lewat RPC; refund HANYA pada outcome FAILED yang
 *     refundable. UNKNOWN/PENDING tidak pernah direfund dan tidak pernah SUCCESS.
 *   * Aksi top up lama (`iak_balance`, `topup_claim`) sudah dipensiunkan (410);
 *     saldo biller hanya ditambahkan Admin PPOB lewat RPC ledger.
 *   * Aksi `balance` khusus PPOB ADMIN/OWNER aktif: baca saldo deposit Digiflazz
 *     resmi lewat cek-saldo. Kredensial hanya dari env server.
 *
 * Body:
 *   { "action": "inquiry", "idpel": "53511..." }
 *   { "action": "pay", "idpel": "53511...", "admin_fee": 3000, "ref_id": "PPOB..." }
 *   { "action": "status", "ref_id": "PPOB..." }
 *   { "action": "balance" }
 * ============================================================================
 */

import { createClient } from 'https://esm.sh/@supabase/supabase-js@2.7.1'

import {
  DIGIFLAZZ_CLIENT_REASONS,
  type DigiflazzRcDisposition,
} from '../_shared/digiflazz-rc.ts'
import { callDigiflazzBalance } from '../_shared/digiflazz-balance.ts'
import {
  DIGIFLAZZ_STATUS_REASONS,
  callDigiflazzInquiry,
  callDigiflazzPay,
  callDigiflazzStatus,
  createDigiflazzRefId,
  evaluateDigiflazzStatusAge,
  normalizeDigiflazzInquiryResponse,
  normalizeDigiflazzPaymentResponse,
} from '../_shared/digiflazz-pln-client.ts'
import {
  buildDigiflazzPpobPaymentExpectation,
  decideDigiflazzPpobPayment,
  describeDigiflazzPpobFailure,
  extractPpobInquiryFromDigiflazz,
  parseStoredPpobPeriodCodes,
  readDigiflazzPpobConfig,
  type DigiflazzPpobConfig,
  type PpobDigiflazzInquiry,
  type PpobPaymentDecision,
} from '../_shared/digiflazz-ppob.ts'

const corsHeaders = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': 'authorization, x-client-info, apikey, content-type',
}

function jsonResponse(payload: unknown, status = 200): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { ...corsHeaders, 'Content-Type': 'application/json' },
  })
}

function env(key: string): string | undefined {
  return Deno.env.get(key)
}

function normalizeIdpelValue(raw: unknown): string {
  return String(raw ?? '').replace(/\D/g, '')
}

function isValidIdpel(idpel: string): boolean {
  return /^\d{11,12}$/.test(idpel)
}

function toInteger(value: unknown): number | null {
  const n = Number(value)
  if (!Number.isFinite(n) || n < 0) return null
  return Math.round(n)
}

function errorMessage(error: unknown): string {
  if (!error) return ''
  if (typeof error === 'string') return error
  if (error instanceof Error) return error.message
  const record = error as Record<string, unknown>
  return String(record.message ?? record.details ?? record.hint ?? '')
}

interface MemberRow {
  user_id: string
  role: 'OWNER' | 'ADMIN' | 'MITRA' | 'KASIR'
  active: boolean
  admin_fee_default: number
  admin_fee_min: number
  admin_fee_max: number
  can_edit_fee: boolean
}

interface TransactionRow {
  id: string
  user_id: string
  ref_id: string
  idpel: string
  customer_name: string | null
  period: string | null
  tariff: string | null
  power: string | null
  bill_amount: number
  penalty: number
  provider_admin: number
  provider_cost: number
  provider_deduct: number | null
  inquiry: Record<string, unknown> | null
  admin_fee: number
  total_customer: number
  status: 'PENDING' | 'PROCESSING' | 'SUCCESS' | 'FAILED' | 'UNKNOWN'
  provider: string | null
  provider_ref_id: string | null
  inquiry_ref: string | null
  provider_ref: string | null
  serial: string | null
  error_code: string | null
  error_message: string | null
  created_at: string
  paid_at: string | null
}

function inquiryPayload(tx: PpobDigiflazzInquiry) {
  return {
    idpel: tx.idpel,
    customer_name: tx.customerName,
    period: tx.periodLabel,
    tariff: tx.tariff,
    power: tx.power,
    bill_amount: tx.billAmount,
    penalty: tx.penalty,
    provider_admin: tx.providerAdmin,
    provider_cost: tx.providerCost,
    code: tx.code,
    message: tx.message,
    provider_ref: tx.providerRefId,
    serial: null,
  }
}

function normalizePayRef(raw: unknown): string {
  return String(raw ?? '').trim().toUpperCase().replace(/[^A-Z0-9]/g, '')
}

function periodCodesOf(inquiry: Record<string, unknown> | null | undefined): string[] {
  return parseStoredPpobPeriodCodes(inquiry) ?? []
}

async function syncMonitoringPaid(
  admin: ReturnType<typeof createClient>,
  refId: string,
  idpel: string,
  periodCodes: string[],
  serial: string | null,
): Promise<boolean> {
  try {
    const { error } = await admin.rpc('ppob_sync_monitoring_paid', {
      p_idpel: idpel,
      p_periods: periodCodes,
      p_ref_id: refId,
      p_serial: serial,
    })
    if (error) {
      console.error('ppob_sync_monitoring_paid gagal', refId, errorMessage(error))
      return false
    }
    return true
  } catch (error) {
    // Pembayaran sudah sukses di provider; kegagalan sinkronisasi monitoring
    // tidak boleh membalik status uang. Akan dicoba ulang saat status dicek.
    console.error('ppob_sync_monitoring_paid exception', refId, errorMessage(error))
    return false
  }
}

function inquiryFailureResponse(normalized: {
  reason: string | null
  rc: string | null
  disposition: DigiflazzRcDisposition | null
  rawMessage: string | null
  timeout: boolean
  networkError: string | null
  parseError: boolean
  httpStatus: number | null
}): Response {
  const failure = describeDigiflazzPpobFailure({
    reason: normalized.reason,
    rc: normalized.rc,
    disposition: normalized.disposition,
    rawMessage: normalized.rawMessage,
    timeout: normalized.timeout,
    networkError: normalized.networkError,
    parseError: normalized.parseError,
    httpStatus: normalized.httpStatus,
  })
  return jsonResponse(
    { success: false, code: failure.code, message: failure.message },
    failure.httpStatus,
  )
}

async function runDigiflazzInquiry(
  config: DigiflazzPpobConfig,
  idpel: string,
  refId: string,
): Promise<
  | { ok: true; inquiry: PpobDigiflazzInquiry }
  | {
      ok: false
      response: Response
    }
> {
  const call = await callDigiflazzInquiry({
    url: config.url,
    username: config.username,
    apiKey: config.apiKey,
    inquiryCode: config.inquiryCode,
    idpel,
    timeoutMs: config.timeoutMs,
    refId,
  })
  const normalized = normalizeDigiflazzInquiryResponse({
    raw: call.raw,
    httpStatus: call.httpStatus,
    timeout: call.timeout,
    networkError: call.networkError,
    parseError: call.parseError,
    requestedIdpel: idpel,
    refId: call.refId,
  })
  const extracted = extractPpobInquiryFromDigiflazz(normalized, idpel)
  if (!extracted.ok) {
    return {
      ok: false,
      response: inquiryFailureResponse({
        reason: extracted.reason,
        rc: normalized.rc,
        disposition: normalized.disposition,
        rawMessage: normalized.rawMessage,
        timeout: normalized.timeout,
        networkError: normalized.networkError,
        parseError: normalized.parseError,
        httpStatus: normalized.httpStatus,
      }),
    }
  }
  return { ok: true, inquiry: extracted.inquiry }
}

function paymentCheckPayload(decision: PpobPaymentDecision, extra: Record<string, unknown> = {}) {
  return {
    code: decision.code ?? null,
    message: decision.message,
    ...extra,
  }
}

Deno.serve(async (req) => {
  if (req.method === 'OPTIONS') return new Response('ok', { headers: corsHeaders })

  try {
    const authHeader = req.headers.get('Authorization') ?? ''
    const token = authHeader.replace(/^Bearer\s+/i, '').trim()
    if (!token) {
      return jsonResponse(
        { success: false, code: 'UNAUTHORIZED', message: 'Sesi tidak valid. Silakan login kembali.' },
        401,
      )
    }

    const supabaseUrl = env('SUPABASE_URL') ?? ''
    const anonKey = env('SUPABASE_ANON_KEY') ?? ''
    const serviceKey = env('SUPABASE_SERVICE_ROLE_KEY') ?? ''
    if (!supabaseUrl || !anonKey || !serviceKey) {
      return jsonResponse(
        { success: false, code: 'SERVER_NOT_CONFIGURED', message: 'Konfigurasi server belum lengkap.' },
        500,
      )
    }

    const userClient = createClient(supabaseUrl, anonKey, {
      global: { headers: { Authorization: authHeader } },
      auth: { persistSession: false },
    })
    const admin = createClient(supabaseUrl, serviceKey, {
      auth: { persistSession: false },
    })

    const { data: userData, error: userError } = await userClient.auth.getUser(token)
    if (userError || !userData?.user) {
      return jsonResponse(
        { success: false, code: 'UNAUTHORIZED', message: 'Sesi tidak valid. Silakan login kembali.' },
        401,
      )
    }
    const userId = userData.user.id

    // Provisioning lazy hanya untuk user sendiri (RPC memakai auth.uid()).
    await userClient.rpc('ppob_ensure_member')

    const { data: memberData, error: memberError } = await admin
      .from('ppob_members')
      .select('user_id,role,active,admin_fee_default,admin_fee_min,admin_fee_max,can_edit_fee')
      .eq('user_id', userId)
      .maybeSingle()

    if (memberError || !memberData) {
      return jsonResponse(
        { success: false, code: 'PPOB_MEMBER_REQUIRED', message: 'Akun PPOB belum aktif.' },
        403,
      )
    }
    const member = memberData as MemberRow
    if (member.active !== true) {
      return jsonResponse(
        { success: false, code: 'PPOB_MEMBER_INACTIVE', message: 'Akun PPOB tidak aktif.' },
        403,
      )
    }

    const { data: settingsData } = await admin
      .from('ppob_settings')
      .select('enabled,pay_enabled')
      .eq('id', 1)
      .maybeSingle()
    const settings = (settingsData ?? {}) as { enabled?: boolean; pay_enabled?: boolean }

    const body = await req.json().catch(() => ({})) as Record<string, unknown>
    const action = String(body.action ?? '').trim().toLowerCase()

    // Aksi top up lama (IAK/Midtrans) sudah dipensiunkan. Saldo biller hanya
    // ditambahkan oleh Admin PPOB lewat RPC ledger `ppob_admin_topup_biller`.
    if (action === 'iak_balance' || action === 'topup_claim') {
      return jsonResponse(
        {
          success: false,
          action,
          code: 'ACTION_RETIRED',
          message: 'Top up saldo mandiri sudah tidak digunakan. Saldo biller ditambahkan oleh Admin PPOB.',
        },
        410,
      )
    }

    // -----------------------------------------------------------------------
    // BALANCE (khusus admin PPOB aktif; baca deposit Digiflazz resmi)
    // -----------------------------------------------------------------------
    if (action === 'balance') {
      if (member.role !== 'OWNER' && member.role !== 'ADMIN') {
        return jsonResponse(
          {
            success: false,
            action: 'balance',
            code: 'FORBIDDEN',
            message: 'Hanya Admin PPOB yang dapat melihat saldo Digiflazz.',
          },
          403,
        )
      }

      const balanceResult = await callDigiflazzBalance({
        username: env('DIGIFLAZZ_USERNAME') ?? '',
        apiKey: env('DIGIFLAZZ_API_KEY') ?? '',
        url: env('DIGIFLAZZ_BALANCE_URL'),
        timeoutMs: Number(env('DIGIFLAZZ_TIMEOUT_MS') ?? '') || undefined,
      })
      if (!balanceResult.ok) {
        const status = balanceResult.code === 'DIGIFLAZZ_NOT_CONFIGURED'
          ? 500
          : balanceResult.code === 'DIGIFLAZZ_TIMEOUT'
            ? 504
            : 502
        return jsonResponse(
          {
            success: false,
            action: 'balance',
            provider: 'DIGIFLAZZ',
            code: balanceResult.code ?? 'DIGIFLAZZ_BALANCE_ERROR',
            message: balanceResult.message ?? 'Saldo Digiflazz belum dapat dibaca.',
          },
          status,
        )
      }

      return jsonResponse({
        success: true,
        action: 'balance',
        provider: 'DIGIFLAZZ',
        balance: balanceResult.balance,
      })
    }

    if (action !== 'inquiry' && action !== 'pay' && action !== 'status') {
      return jsonResponse(
        { success: false, code: 'INVALID_ACTION', message: 'Aksi tidak dikenal.' },
        400,
      )
    }

    if (settings.enabled !== true) {
      return jsonResponse(
        { success: false, code: 'PPOB_DISABLED', message: 'Fitur PPOB belum diaktifkan admin.' },
        403,
      )
    }

    const digiflazz = readDigiflazzPpobConfig(env)
    if (!digiflazz.config) {
      return jsonResponse(
        {
          success: false,
          code: DIGIFLAZZ_CLIENT_REASONS.NOT_CONFIGURED,
          message: 'Konfigurasi provider Digiflazz belum lengkap.',
        },
        500,
      )
    }
    const config = digiflazz.config

    // -----------------------------------------------------------------------
    // INQUIRY (hanya pratinjau; tidak menyimpan transaksi)
    // -----------------------------------------------------------------------
    if (action === 'inquiry') {
      const idpel = normalizeIdpelValue(body.idpel)
      if (!isValidIdpel(idpel)) {
        return jsonResponse(
          { success: false, code: 'INVALID_IDPEL', message: 'IDPEL harus 11 atau 12 digit.' },
          422,
        )
      }

      const result = await runDigiflazzInquiry(config, idpel, createDigiflazzRefId())
      if (!result.ok) return result.response

      return jsonResponse({
        success: true,
        action: 'inquiry',
        pay_enabled: settings.pay_enabled === true,
        inquiry: inquiryPayload(result.inquiry),
      })
    }

    // -----------------------------------------------------------------------
    // PAY
    // -----------------------------------------------------------------------
    if (action === 'pay') {
      if (settings.pay_enabled !== true) {
        return jsonResponse(
          { success: false, code: 'PPOB_PAY_DISABLED', message: 'Pembayaran PPOB belum diaktifkan admin.' },
          403,
        )
      }

      const idpel = normalizeIdpelValue(body.idpel)
      if (!isValidIdpel(idpel)) {
        return jsonResponse(
          { success: false, code: 'INVALID_IDPEL', message: 'IDPEL harus 11 atau 12 digit.' },
          422,
        )
      }

      const requestedFee = body.admin_fee === undefined || body.admin_fee === null
        ? Number(member.admin_fee_default)
        : toInteger(body.admin_fee)
      if (
        requestedFee === null
        || requestedFee < Number(member.admin_fee_min)
        || requestedFee > Number(member.admin_fee_max)
      ) {
        return jsonResponse(
          {
            success: false,
            code: 'FEE_OUT_OF_RANGE',
            message: `Biaya admin harus antara ${member.admin_fee_min} dan ${member.admin_fee_max}.`,
          },
          422,
        )
      }

      // ref_id dibuat klien dan WAJIB dipakai ulang saat retry.
      const clientRef = normalizePayRef(body.ref_id)
      if (!/^PPOB[A-Z0-9]{8,32}$/.test(clientRef)) {
        return jsonResponse(
          { success: false, code: 'INVALID_REF_ID', message: 'ref_id pembayaran tidak valid.' },
          422,
        )
      }

      // Idempotensi sebelum provider disentuh: retry dengan ref yang sama selalu
      // mengembalikan transaksi yang sudah ada.
      const { data: existingData } = await admin
        .from('ppob_transactions')
        .select('*')
        .eq('ref_id', clientRef)
        .maybeSingle()
      if (existingData) {
        const existing = existingData as TransactionRow
        if (existing.user_id !== userId) {
          return jsonResponse(
            { success: false, code: 'FORBIDDEN', message: 'Transaksi bukan milik akun ini.' },
            403,
          )
        }
        if (existing.status === 'SUCCESS') {
          await syncMonitoringPaid(
            admin,
            existing.ref_id,
            existing.idpel,
            periodCodesOf(existing.inquiry),
            existing.serial,
          )
        }
        return jsonResponse({
          success: existing.status === 'SUCCESS',
          action: 'pay',
          status: existing.status,
          ref_id: existing.ref_id,
          transaction: existing,
          balance: null,
        })
      }

      // Re-inquiry WAJIB: nominal dan validitas tagihan tidak dipercaya dari klien.
      const inquiryRef = createDigiflazzRefId()
      const inquiryResult = await runDigiflazzInquiry(config, idpel, inquiryRef)
      if (!inquiryResult.ok) return inquiryResult.response

      const tx = inquiryResult.inquiry
      const refId = clientRef

      const { data: beginData, error: beginError } = await admin.rpc('ppob_begin_payment', {
        p_user_id: userId,
        p_actor: userId,
        p_ref_id: refId,
        p_idpel: tx.idpel,
        p_customer_name: tx.customerName,
        p_period: tx.periodLabel,
        p_tariff: tx.tariff,
        p_power: tx.power,
        p_bill_amount: tx.billAmount,
        p_penalty: tx.penalty,
        p_provider_admin: tx.providerAdmin,
        p_provider_cost: tx.providerCost,
        p_admin_fee: requestedFee,
        p_inquiry: {
          provider: 'DIGIFLAZZ',
          code: tx.code,
          message: tx.message,
          provider_ref_id: tx.providerRefId,
          digiflazz_ref_id: tx.providerRefId,
          period_codes: tx.periodCodes,
          digiflazz_period_months: tx.periods,
          period_label: tx.periodLabel,
          bill_amount: tx.billAmount,
          penalty: tx.penalty,
          provider_admin: tx.providerAdmin,
          provider_cost: tx.providerCost,
          stand_meter: tx.standMeter,
          tariff: tx.tariff,
          power: tx.power,
        },
      })

      if (beginError) {
        const raw = errorMessage(beginError)
        if (raw.includes('PPOB_INSUFFICIENT_BALANCE')) {
          return jsonResponse(
            {
              success: false,
              code: 'INSUFFICIENT_BALANCE',
              message: 'Saldo tidak cukup. Silakan isi saldo terlebih dahulu.',
            },
            409,
          )
        }
        if (raw.includes('PPOB_PAY_DISABLED')) {
          return jsonResponse(
            { success: false, code: 'PPOB_PAY_DISABLED', message: 'Pembayaran PPOB belum diaktifkan admin.' },
            403,
          )
        }
        if (raw.includes('PPOB_REF_FORBIDDEN')) {
          return jsonResponse(
            { success: false, code: 'FORBIDDEN', message: 'Transaksi bukan milik akun ini.' },
            403,
          )
        }
        if (raw.includes('PPOB_PROVIDER_REF_REQUIRED') || raw.includes('PPOB_INVALID_PROVIDER')) {
          return jsonResponse(
            { success: false, code: 'PAYMENT_NOT_STARTED', message: 'Data inquiry provider tidak valid. Saldo tidak terpotong.' },
            502,
          )
        }
        if (raw.includes('PPOB_FEE_OUT_OF_RANGE')) {
          return jsonResponse(
            { success: false, code: 'FEE_OUT_OF_RANGE', message: 'Biaya admin di luar batas.' },
            422,
          )
        }
        console.error('ppob_begin_payment gagal', refId, raw)
        return jsonResponse(
          { success: false, code: 'PAYMENT_NOT_STARTED', message: 'Transaksi gagal dimulai. Saldo tidak terpotong.' },
          500,
        )
      }

      const begin = (beginData ?? {}) as {
        already?: boolean
        transaction?: TransactionRow
        balance?: number
      }

      // Idempotensi: ref yang sama tidak boleh dikirim ulang ke Digiflazz.
      if (begin.already === true && begin.transaction) {
        if (begin.transaction.user_id !== userId) {
          return jsonResponse(
            { success: false, code: 'FORBIDDEN', message: 'Transaksi bukan milik akun ini.' },
            403,
          )
        }
        if (begin.transaction.status === 'SUCCESS') {
          await syncMonitoringPaid(
            admin,
            begin.transaction.ref_id,
            begin.transaction.idpel,
            periodCodesOf(begin.transaction.inquiry),
            begin.transaction.serial,
          )
        }
        return jsonResponse({
          success: begin.transaction.status === 'SUCCESS',
          action: 'pay',
          status: begin.transaction.status,
          ref_id: begin.transaction.ref_id,
          transaction: begin.transaction,
          balance: begin.balance ?? null,
        })
      }

      const { error: markError } = await admin.rpc('ppob_mark_processing', { p_ref_id: refId })
      if (markError) {
        await admin.rpc('ppob_finish_payment', {
          p_ref_id: refId,
          p_status: 'UNKNOWN',
          p_message: 'Gagal menandai transaksi diproses.',
          p_error_code: 'LOCAL_MARK_FAILED',
        })
        return jsonResponse(
          { success: false, code: 'PAYMENT_STATE_ERROR', message: 'Status transaksi tidak dapat diproses.', ref_id: refId },
          500,
        )
      }

      const payCall = await callDigiflazzPay({
        url: config.url,
        username: config.username,
        apiKey: config.apiKey,
        paymentCode: config.paymentCode,
        idpel: tx.idpel,
        timeoutMs: config.timeoutMs,
        refId: tx.providerRefId,
      })
      const normalized = normalizeDigiflazzPaymentResponse({
        commands: 'pay-pasca',
        raw: payCall.raw,
        httpStatus: payCall.httpStatus,
        timeout: payCall.timeout,
        networkError: payCall.networkError,
        parseError: payCall.parseError,
        expectedIdpel: tx.idpel,
        refId: tx.providerRefId,
        expectedPeriods: tx.periods,
        expectedAmount: tx.billAmount + tx.penalty,
        expectedProviderPrice: tx.providerCost,
      })
      const decision = decideDigiflazzPpobPayment(normalized)

      if (decision.finishStatus === 'SUCCESS') {
        const { data: finishData, error: finishError } = await admin.rpc('ppob_finish_payment', {
          p_ref_id: refId,
          p_status: 'SUCCESS',
          p_provider_ref: decision.providerRefId || tx.providerRefId,
          p_serial: decision.serial,
          p_message: decision.message,
        })
        if (finishError) {
          // Provider sudah sukses; jangan pernah refund. Biarkan admin/status
          // menyelesaikan pencatatan.
          console.error('ppob_finish_payment SUCCESS gagal', refId, errorMessage(finishError))
          return jsonResponse(
            {
              success: false,
              action: 'pay',
              status: 'UNKNOWN',
              ref_id: refId,
              code: 'FINALIZE_FAILED',
              message: 'Pembayaran berhasil di provider tetapi gagal dicatat. Hubungi admin dengan ref di atas.',
            },
            202,
          )
        }
        await syncMonitoringPaid(admin, refId, tx.idpel, tx.periodCodes, decision.serial ?? null)
        const finished = (finishData ?? {}) as { status?: string; transaction?: TransactionRow }
        return jsonResponse({
          success: true,
          action: 'pay',
          status: finished.status ?? 'SUCCESS',
          ref_id: refId,
          transaction: finished.transaction ?? null,
          balance: begin.balance ?? null,
        })
      }

      if (decision.finishStatus === 'FAILED' && decision.refundable === true) {
        const { data: finishData, error: finishError } = await admin.rpc('ppob_finish_payment', {
          p_ref_id: refId,
          p_status: 'FAILED',
          p_message: decision.message,
          p_error_code: decision.code ?? 'DIGIFLAZZ_REJECTED',
        })
        if (finishError) {
          console.error('ppob_finish_payment FAILED gagal', refId, errorMessage(finishError))
        }
        const finished = (finishData ?? {}) as { status?: string; transaction?: TransactionRow }
        return jsonResponse(
          {
            success: false,
            action: 'pay',
            status: 'FAILED',
            ref_id: refId,
            transaction: finished.transaction ?? null,
            code: decision.code ?? 'DIGIFLAZZ_REJECTED',
            message: decision.message,
          },
          422,
        )
      }

      // UNKNOWN / PENDING: tahan saldo, jangan refund, jangan sukses.
      const { error: unknownError } = await admin.rpc('ppob_finish_payment', {
        p_ref_id: refId,
        p_status: 'UNKNOWN',
        p_message: decision.message,
        p_error_code: decision.code ?? 'DIGIFLAZZ_UNKNOWN',
      })
      if (unknownError) {
        console.error('ppob_finish_payment UNKNOWN gagal', refId, errorMessage(unknownError))
      }
      return jsonResponse(
        {
          success: false,
          action: 'pay',
          status: 'UNKNOWN',
          ref_id: refId,
          code: decision.code ?? (decision.outcome === 'PENDING' ? DIGIFLAZZ_CLIENT_REASONS.PAYMENT_PENDING : 'DIGIFLAZZ_UNKNOWN'),
          message: decision.message,
        },
        202,
      )
    }

    // -----------------------------------------------------------------------
    // STATUS (status-pasca memakai provider_ref_id yang sama; guard 90 hari)
    // -----------------------------------------------------------------------
    if (action === 'status') {
      const refId = String(body.ref_id ?? '').trim()
      if (!refId) {
        return jsonResponse(
          { success: false, code: 'REF_REQUIRED', message: 'ref_id wajib diisi.' },
          422,
        )
      }

      const { data: txData, error: txError } = await admin
        .from('ppob_transactions')
        .select('*')
        .eq('ref_id', refId)
        .maybeSingle()
      if (txError || !txData) {
        return jsonResponse(
          { success: false, code: 'TRANSACTION_NOT_FOUND', message: 'Transaksi tidak ditemukan.' },
          404,
        )
      }
      const current = txData as TransactionRow
      const isAdmin = member.role === 'OWNER' || member.role === 'ADMIN'
      if (!isAdmin && current.user_id !== userId) {
        return jsonResponse(
          { success: false, code: 'FORBIDDEN', message: 'Transaksi bukan milik akun ini.' },
          403,
        )
      }
      if (current.status === 'SUCCESS' || current.status === 'FAILED') {
        if (current.status === 'SUCCESS') {
          await syncMonitoringPaid(
            admin,
            current.ref_id,
            current.idpel,
            periodCodesOf(current.inquiry),
            current.serial,
          )
        }
        return jsonResponse({
          success: current.status === 'SUCCESS',
          action: 'status',
          status: current.status,
          ref_id: current.ref_id,
          transaction: current,
        })
      }

      if (String(current.provider ?? '').trim().toUpperCase() !== 'DIGIFLAZZ') {
        // Transaksi lama provider IAK tidak dapat direkonsiliasi otomatis;
        // admin dapat menyelesaikannya lewat RPC admin resolve.
        return jsonResponse({
          success: false,
          action: 'status',
          status: current.status,
          ref_id: current.ref_id,
          transaction: current,
          code: 'LEGACY_PROVIDER_UNSUPPORTED',
          message: 'Transaksi lama provider IAK tidak dapat dicek otomatis. Hubungi admin.',
          provider_check: {
            attempted: false,
            available: false,
            code: 'LEGACY_PROVIDER_UNSUPPORTED',
            message: null,
          },
        })
      }

      const expected = buildDigiflazzPpobPaymentExpectation(current)
      if (!expected.ok) {
        return jsonResponse(
          {
            success: false,
            action: 'status',
            status: current.status,
            ref_id: current.ref_id,
            transaction: current,
            code: expected.reason,
            message: 'Data transaksi tidak lengkap untuk pengecekan status.',
            provider_check: {
              attempted: false,
              available: false,
              code: expected.reason,
              message: null,
            },
          },
          422,
        )
      }
      const expectation = expected.expectation

      const age = evaluateDigiflazzStatusAge({ referenceCreatedAt: current.created_at })
      if (!age.allowed) {
        return jsonResponse({
          success: false,
          action: 'status',
          status: current.status,
          ref_id: current.ref_id,
          transaction: current,
          code: age.reason ?? DIGIFLAZZ_STATUS_REASONS.AGE_UNKNOWN,
          message: 'Transaksi terlalu lama untuk dicek otomatis ke provider. Hubungi admin.',
          provider_check: {
            attempted: false,
            available: false,
            code: age.reason ?? DIGIFLAZZ_STATUS_REASONS.AGE_UNKNOWN,
            message: null,
          },
        })
      }

      const statusCall = await callDigiflazzStatus({
        url: config.url,
        username: config.username,
        apiKey: config.apiKey,
        paymentCode: config.paymentCode,
        idpel: expectation.idpel,
        timeoutMs: config.timeoutMs,
        refId: expectation.providerRefId,
        referenceCreatedAt: current.created_at,
      })
      const normalized = normalizeDigiflazzPaymentResponse({
        commands: 'status-pasca',
        raw: statusCall.raw,
        httpStatus: statusCall.httpStatus,
        timeout: statusCall.timeout,
        networkError: statusCall.networkError,
        parseError: statusCall.parseError,
        skipped: statusCall.skipped,
        skipReason: statusCall.skipReason,
        expectedIdpel: expectation.idpel,
        refId: expectation.providerRefId,
        expectedPeriods: expectation.periods,
        expectedAmount: expectation.amount,
        expectedProviderPrice: expectation.providerPrice,
      })
      const decision = decideDigiflazzPpobPayment(normalized)

      if (decision.finishStatus === 'SUCCESS') {
        const { data: finishData, error: finishError } = await admin.rpc('ppob_finish_payment', {
          p_ref_id: current.ref_id,
          p_status: 'SUCCESS',
          p_provider_ref: decision.providerRefId || expectation.providerRefId,
          p_serial: decision.serial,
          p_message: decision.message,
        })
        if (!finishError) {
          const finished = (finishData ?? {}) as { status?: string; transaction?: TransactionRow }
          const finalTx = finished.transaction ?? current
          await syncMonitoringPaid(
            admin,
            current.ref_id,
            current.idpel,
            expectation.periods,
            finalTx.serial ?? null,
          )
          return jsonResponse({
            success: true,
            action: 'status',
            status: finished.status ?? 'SUCCESS',
            ref_id: current.ref_id,
            transaction: finalTx,
          })
        }
        console.error('ppob_finish_payment SUCCESS (status) gagal', current.ref_id, errorMessage(finishError))
        return jsonResponse(
          {
            success: false,
            action: 'status',
            status: 'UNKNOWN',
            ref_id: current.ref_id,
            code: 'FINALIZE_FAILED',
            message: 'Pembayaran berhasil di provider tetapi gagal dicatat. Hubungi admin dengan ref di atas.',
          },
          202,
        )
      }

      if (decision.finishStatus === 'FAILED' && decision.refundable === true) {
        const { data: finishData, error: finishError } = await admin.rpc('ppob_finish_payment', {
          p_ref_id: current.ref_id,
          p_status: 'FAILED',
          p_message: decision.message,
          p_error_code: decision.code ?? 'DIGIFLAZZ_FAILED',
        })
        if (finishError) {
          console.error('ppob_finish_payment FAILED (status) gagal', current.ref_id, errorMessage(finishError))
        }
        const finished = (finishData ?? {}) as { status?: string; transaction?: TransactionRow }
        return jsonResponse({
          success: false,
          action: 'status',
          status: finished.status ?? 'FAILED',
          ref_id: current.ref_id,
          transaction: finished.transaction ?? current,
          code: decision.code ?? null,
          message: decision.message,
          provider_check: paymentCheckPayload(decision, {
            attempted: true,
            available: !normalized.timeout && !normalized.networkError,
          }),
        })
      }

      // Status provider belum meyakinkan: JANGAN ubah status/saldo.
      return jsonResponse({
        success: false,
        action: 'status',
        status: current.status,
        ref_id: current.ref_id,
        transaction: current,
        code: decision.code ?? null,
        message: decision.message,
        provider_check: paymentCheckPayload(decision, {
          attempted: true,
          available: !normalized.timeout && !normalized.networkError,
        }),
      })
    }

    // unreachable
    return jsonResponse(
      { success: false, code: 'INVALID_ACTION', message: 'Aksi tidak dikenal.' },
      400,
    )
  } catch (error) {
    return jsonResponse(
      {
        success: false,
        code: 'SERVER_ERROR',
        message: 'Terjadi kesalahan server.',
        detail: error instanceof Error ? error.message : undefined,
      },
      500,
    )
  }
})
