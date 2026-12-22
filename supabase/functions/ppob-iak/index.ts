/**
 * ============================================================================
 * PPOB IAK — INQUIRY / PAY / STATUS (PLN PASCABAYAR)
 * ----------------------------------------------------------------------------
 * Fungsi baru. Tidak mengubah `pitu-pln-inquiry`, `pln-status-engine`, atau
 * fungsi monitoring lain yang sedang produksi.
 *
 * Keamanan:
 *   * Wajib JWT user aktif (Supabase Auth).
 *   * Member PPOB wajib aktif; fitur & pembayaran dikunci ppob_settings.
 *   * Nominal tagihan SELALU dari re-inquiry IAK di server, bukan dari klien.
 *   * Saldo dipotong lewat RPC atomik; gagal kirim = refund otomatis.
 *   * ref_id unik per pembayaran; request ganda tidak menagih dua kali.
 *
 * Body:
 *   { "action": "inquiry", "idpel": "53511..." }
 *   { "action": "pay", "idpel": "53511...", "admin_fee": 3000 }
 *   { "action": "status", "ref_id": "PPOB..." }
 * ============================================================================
 */

import { createClient } from 'https://esm.sh/@supabase/supabase-js@2.7.1'

import {
  callIakPpob,
  checkIakBalance,
  makePpobRefId,
  readIakPpobConfig,
  type IakPpobTransaction,
} from '../_shared/iak-ppob-client.ts'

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

function normalizeIdpel(raw: unknown): string {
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
  inquiry_ref: string | null
  provider_ref: string | null
  serial: string | null
  error_code: string | null
  error_message: string | null
  created_at: string
  paid_at: string | null
}

function inquiryPayload(tx: IakPpobTransaction) {
  return {
    idpel: tx.idpel,
    customer_name: tx.customerName,
    period: tx.period,
    tariff: tx.tariff,
    power: tx.power,
    bill_amount: tx.billAmount,
    penalty: tx.penalty,
    provider_admin: tx.providerAdmin,
    provider_cost: tx.providerCost,
    selling_price: tx.sellingPrice,
    period_codes: tx.periodCodes,
    code: tx.code,
    message: tx.message,
    provider_ref: tx.providerRef,
    serial: tx.serial,
  }
}

function normalizePayRef(raw: unknown): string {
  return String(raw ?? '').trim().toUpperCase().replace(/[^A-Z0-9]/g, '')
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
    // Pembayaran sudah sukses di IAK; kegagalan sinkronisasi monitoring tidak
    // boleh membalik status uang. Akan dicoba ulang saat status/retry dicek.
    console.error('ppob_sync_monitoring_paid exception', refId, errorMessage(error))
    return false
  }
}

function periodCodesOf(inquiry: Record<string, unknown> | null | undefined): string[] {
  const raw = inquiry?.period_codes
  if (!Array.isArray(raw)) return []
  return raw.map((item) => String(item ?? '').replace(/\D/g, '')).filter((item) => /^\d{6}$/.test(item))
}

function errorMessage(error: unknown): string {
  if (!error) return ''
  if (typeof error === 'string') return error
  if (error instanceof Error) return error.message
  const record = error as Record<string, unknown>
  return String(record.message ?? record.details ?? record.hint ?? '')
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

    const iak = readIakPpobConfig(env)
    if (!iak.config) {
      return jsonResponse(
        {
          success: false,
          code: 'IAK_NOT_CONFIGURED',
          message: `Kredensial IAK belum lengkap: ${iak.missing.join(', ')}`,
        },
        500,
      )
    }
    const config = iak.config

    // -----------------------------------------------------------------------
    // CHECK BALANCE IAK (khusus ADMIN/OWNER; read-only)
    // -----------------------------------------------------------------------
    if (action === 'iak_balance') {
      if (member.role !== 'OWNER' && member.role !== 'ADMIN') {
        return jsonResponse(
          { success: false, code: 'FORBIDDEN', message: 'Hanya admin yang dapat melihat saldo deposit IAK.' },
          403,
        )
      }
      const balance = await checkIakBalance(config)
      if (!balance.success) {
        return jsonResponse(
          {
            success: false,
            code: balance.transportError ? 'IAK_UNAVAILABLE' : (balance.rc || 'IAK_BALANCE_FAILED'),
            message: balance.transportError
              ? 'Provider IAK tidak merespons saat cek saldo.'
              : (balance.message || 'Saldo deposit IAK tidak dapat dibaca.'),
          },
          502,
        )
      }
      return jsonResponse({
        success: true,
        action: 'iak_balance',
        balance: balance.balance,
        message: balance.message,
        rc: balance.rc,
        fetched_at: new Date().toISOString(),
      })
    }

    if (settings.enabled !== true) {
      return jsonResponse(
        { success: false, code: 'PPOB_DISABLED', message: 'Fitur PPOB belum diaktifkan admin.' },
        403,
      )
    }

    // -----------------------------------------------------------------------
    // TOP UP MANDIRI IAK (semua user; auto-verifikasi Check Balance)
    // -----------------------------------------------------------------------
    if (action === 'topup_claim') {
      const depositCode = String(body.deposit_code ?? '').trim().toUpperCase()
      const nominal = toInteger(body.nominal)
      const fee = body.fee === undefined || body.fee === null ? 0 : toInteger(body.fee)
      const method = String(body.method ?? 'QRIS').trim().toUpperCase()

      if (depositCode.length < 4 || depositCode.length > 40) {
        return jsonResponse(
          { success: false, code: 'PPOB_DEPOSIT_CODE_INVALID', message: 'Kode deposit tidak valid (4–40 karakter).' },
          422,
        )
      }
      if (nominal === null) {
        return jsonResponse(
          { success: false, code: 'PPOB_DEPOSIT_MIN', message: 'Nominal deposit tidak valid.' },
          422,
        )
      }
      if (fee === null) {
        return jsonResponse(
          { success: false, code: 'PPOB_DEPOSIT_FEE_INVALID', message: 'Biaya layanan tidak valid.' },
          422,
        )
      }
      if (method !== 'QRIS' && method !== 'TRANSFER') {
        return jsonResponse(
          { success: false, code: 'PPOB_DEPOSIT_METHOD_INVALID', message: 'Metode deposit tidak valid.' },
          422,
        )
      }

      // Cek saldo resmi IAK. Tidak ada API top up deposit; dana harus dibuat
      // user di halaman resmi iak.id, lalu pertambahan saldo diverifikasi di sini.
      const balance = await checkIakBalance(config)
      if (!balance.success || balance.balance === null) {
        return jsonResponse(
          {
            success: false,
            code: balance.transportError ? 'IAK_UNAVAILABLE' : 'IAK_BALANCE_FAILED',
            message: 'Saldo deposit IAK tidak dapat dicek. Coba lagi beberapa saat.',
          },
          502,
        )
      }

      const { data: claimData, error: claimError } = await admin.rpc('ppob_self_topup_claim', {
        p_user_id: userId,
        p_deposit_code: depositCode,
        p_nominal: nominal,
        p_fee: fee,
        p_method: method,
        p_iak_balance: Math.round(balance.balance),
      })

      if (claimError) {
        const raw = errorMessage(claimError)
        const known = [
          'PPOB_DISABLED', 'PPOB_MEMBER_INACTIVE', 'PPOB_DEPOSIT_CODE_INVALID',
          'PPOB_DEPOSIT_MIN', 'PPOB_DEPOSIT_MAX', 'PPOB_DEPOSIT_MULTIPLE',
          'PPOB_DEPOSIT_FEE_INVALID', 'PPOB_DEPOSIT_METHOD_INVALID',
          'PPOB_DEPOSIT_CODE_USED', 'PPOB_DEPOSIT_REJECTED', 'PPOB_DEPOSIT_AMOUNT_MISMATCH',
        ]
        const code = known.find((item) => raw.includes(item)) ?? 'TOPUP_CLAIM_FAILED'
        return jsonResponse(
          {
            success: false,
            code,
            message: code === 'PPOB_DEPOSIT_CODE_USED'
              ? 'Kode deposit sudah dipakai akun lain.'
              : code === 'PPOB_DEPOSIT_AMOUNT_MISMATCH'
                ? 'Nominal berbeda dengan catatan deposit sebelumnya.'
                : 'Top up belum dapat diproses.',
          },
          code === 'PPOB_DEPOSIT_CODE_USED' ? 409 : 422,
        )
      }

      const claim = (claimData ?? {}) as {
        verified?: boolean
        already?: boolean
        wallet_balance?: number
        iak_balance?: number
        topup?: unknown
        message?: string
      }
      return jsonResponse({
        success: true,
        action: 'topup_claim',
        verified: claim.verified === true,
        already: claim.already === true,
        wallet_balance: claim.wallet_balance ?? null,
        iak_balance: claim.iak_balance ?? null,
        topup: claim.topup ?? null,
        message: claim.message ?? null,
      })
    }

    // -----------------------------------------------------------------------
    // INQUIRY
    // -----------------------------------------------------------------------
    if (action === 'inquiry') {
      const idpel = normalizeIdpel(body.idpel)
      if (!isValidIdpel(idpel)) {
        return jsonResponse(
          { success: false, code: 'INVALID_IDPEL', message: 'IDPEL harus 11 atau 12 digit.' },
          422,
        )
      }

      const result = await callIakPpob(config, 'inquiry', { idpel, refId: makePpobRefId() })
      if (result.transportError || !result.transaction) {
        return jsonResponse(
          {
            success: false,
            code: result.transportError === 'TIMEOUT' ? 'IAK_TIMEOUT' : 'IAK_UNAVAILABLE',
            message: 'Provider IAK tidak merespons. Coba lagi beberapa saat.',
          },
          502,
        )
      }
      if (!result.success || result.transaction.providerCost <= 0) {
        return jsonResponse(
          {
            success: false,
            code: result.code || 'IAK_REJECTED',
            message: result.message || 'Tagihan tidak ditemukan atau tidak dapat dibayar.',
            inquiry: inquiryPayload(result.transaction),
          },
          422,
        )
      }

      return jsonResponse({
        success: true,
        action: 'inquiry',
        pay_enabled: settings.pay_enabled === true,
        inquiry: inquiryPayload(result.transaction),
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

      const idpel = normalizeIdpel(body.idpel)
      if (!isValidIdpel(idpel)) {
        return jsonResponse(
          { success: false, code: 'INVALID_IDPEL', message: 'IDPEL harus 11 atau 12 digit.' },
          422,
        )
      }

      const requestedFee = body.admin_fee === undefined || body.admin_fee === null
        ? Number(member.admin_fee_default)
        : toInteger(body.admin_fee)
      if (requestedFee === null || requestedFee < Number(member.admin_fee_min) || requestedFee > Number(member.admin_fee_max)) {
        return jsonResponse(
          {
            success: false,
            code: 'FEE_OUT_OF_RANGE',
            message: `Biaya admin harus antara ${member.admin_fee_min} dan ${member.admin_fee_max}.`,
          },
          422,
        )
      }

      // ref_id dibuat klien dan WAJIB dipakai ulang saat retry. Ini yang membuat
      // respons jaringan yang hilang tidak bisa memicu pembayaran kedua.
      const clientRef = normalizePayRef(body.ref_id)
      if (!/^PPOB[A-Z0-9]{8,32}$/.test(clientRef)) {
        return jsonResponse(
          { success: false, code: 'INVALID_REF_ID', message: 'ref_id pembayaran tidak valid.' },
          422,
        )
      }

      // Idempotensi sebelum provider disentuh: retry dengan ref yang sama selalu
      // mengembalikan transaksi yang sudah ada, termasuk bila tagihan sudah lunas.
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
      const inquiryRef = makePpobRefId()
      const inquiry = await callIakPpob(config, 'inquiry', { idpel, refId: inquiryRef })
      if (inquiry.transportError || !inquiry.transaction) {
        return jsonResponse(
          {
            success: false,
            code: inquiry.transportError === 'TIMEOUT' ? 'IAK_TIMEOUT' : 'IAK_UNAVAILABLE',
            message: 'Provider IAK tidak merespons. Tagihan belum dibayar.',
          },
          502,
        )
      }
      if (!inquiry.success || inquiry.transaction.providerCost <= 0) {
        return jsonResponse(
          {
            success: false,
            code: inquiry.code || 'IAK_REJECTED',
            message: inquiry.message || 'Tagihan tidak dapat dibayar.',
          },
          422,
        )
      }
      const tx = inquiry.transaction
      const trId = tx.providerRef
      if (!trId) {
        // pay-pasca memakai tr_id; tanpa itu pembayaran tidak boleh dimulai.
        return jsonResponse(
          {
            success: false,
            code: 'IAK_NO_TR_ID',
            message: 'Provider tidak mengembalikan ID transaksi. Tagihan belum dibayar.',
          },
          502,
        )
      }
      const refId = clientRef

      const { data: beginData, error: beginError } = await admin.rpc('ppob_begin_payment', {
        p_user_id: userId,
        p_actor: userId,
        p_ref_id: refId,
        p_idpel: tx.idpel,
        p_customer_name: tx.customerName,
        p_period: tx.period,
        p_tariff: tx.tariff,
        p_power: tx.power,
        p_bill_amount: tx.billAmount,
        p_penalty: tx.penalty,
        p_provider_admin: tx.providerAdmin,
        p_provider_cost: tx.providerCost,
        p_admin_fee: requestedFee,
        p_inquiry: {
          provider: 'IAK',
          code: tx.code,
          message: tx.message,
          provider_ref: tx.providerRef,
          iak_ref_id: inquiryRef,
          inquiry_periods: tx.period,
          bill_amount: tx.billAmount,
          penalty: tx.penalty,
          provider_admin: tx.providerAdmin,
          provider_cost: tx.providerCost,
          selling_price: tx.sellingPrice,
          period_codes: tx.periodCodes,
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

      // Idempotensi: ref yang sama tidak boleh dikirim ulang ke IAK.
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

      const pay = await callIakPpob(config, 'pay', { refId: inquiryRef, trId })

      if (pay.transportError) {
        await admin.rpc('ppob_finish_payment', {
          p_ref_id: refId,
          p_status: 'UNKNOWN',
          p_message: pay.transportError === 'TIMEOUT' ? 'Timeout dari provider IAK.' : 'Provider IAK tidak tersedia.',
          p_error_code: pay.transportError === 'TIMEOUT' ? 'IAK_TIMEOUT' : 'IAK_UNAVAILABLE',
        })
        return jsonResponse(
          {
            success: false,
            action: 'pay',
            status: 'UNKNOWN',
            ref_id: refId,
            code: pay.transportError === 'TIMEOUT' ? 'IAK_TIMEOUT' : 'IAK_UNAVAILABLE',
            message: 'Status pembayaran belum pasti. Jangan ulangi pembayaran; cek status terlebih dahulu.',
          },
          202,
        )
      }

      if (pay.pending) {
        await admin.rpc('ppob_finish_payment', {
          p_ref_id: refId,
          p_status: 'UNKNOWN',
          p_message: pay.message || 'Pembayaran masih diproses provider.',
          p_error_code: pay.code || 'IAK_PENDING',
        })
        return jsonResponse(
          {
            success: false,
            action: 'pay',
            status: 'UNKNOWN',
            ref_id: refId,
            code: pay.code || 'IAK_PENDING',
            message: 'Pembayaran masih diproses IAK. Jangan ulangi; cek status terlebih dahulu.',
          },
          202,
        )
      }

      if (!pay.success) {
        await admin.rpc('ppob_finish_payment', {
          p_ref_id: refId,
          p_status: 'FAILED',
          p_message: pay.message || 'Pembayaran ditolak provider.',
          p_error_code: pay.code || 'IAK_REJECTED',
        })
        return jsonResponse(
          {
            success: false,
            action: 'pay',
            status: 'FAILED',
            ref_id: refId,
            code: pay.code || 'IAK_REJECTED',
            message: pay.message || 'Pembayaran ditolak provider. Saldo dikembalikan.',
          },
          422,
        )
      }

      const { data: finishData, error: finishError } = await admin.rpc('ppob_finish_payment', {
        p_ref_id: refId,
        p_status: 'SUCCESS',
        p_provider_ref: pay.transaction?.providerRef ?? trId,
        p_serial: pay.transaction?.serial ?? null,
        p_message: pay.message,
      })
      if (finishError) {
        // Provider sudah sukses; jangan pernah refund. Biarkan admin menyelesaikan.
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

      await syncMonitoringPaid(admin, refId, tx.idpel, tx.periodCodes, pay.transaction?.serial ?? null)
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

    // -----------------------------------------------------------------------
    // STATUS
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
        // Status SUCCESS bersifat idempoten: bila sinkronisasi monitoring sempat
        // gagal setelah pembayaran sukses, cek status berikutnya mencoba ulang.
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

      const check = await callIakPpob(config, 'status', {
        refId: current.inquiry_ref ?? current.ref_id,
      })

      if (!check.transportError && check.providerStatus === 2) {
        await admin.rpc('ppob_finish_payment', {
          p_ref_id: current.ref_id,
          p_status: 'FAILED',
          p_message: check.message || 'Provider menyatakan pembayaran gagal.',
          p_error_code: check.code || 'IAK_FAILED',
        })
        return jsonResponse({
          success: false,
          action: 'status',
          status: 'FAILED',
          ref_id: current.ref_id,
          transaction: current,
          provider_check: {
            code: check.code || null,
            message: check.message ?? null,
            provider_status: check.providerStatus,
          },
        })
      }

      if (!check.transportError && check.success) {
        const { data: finishData, error: finishError } = await admin.rpc('ppob_finish_payment', {
          p_ref_id: current.ref_id,
          p_status: 'SUCCESS',
          p_provider_ref: check.transaction?.providerRef ?? current.provider_ref,
          p_serial: check.transaction?.serial ?? current.serial,
          p_message: check.message,
        })
        if (!finishError) {
          const finished = (finishData ?? {}) as { status?: string; transaction?: TransactionRow }
          const finalTx = finished.transaction ?? current
          await syncMonitoringPaid(
            admin,
            current.ref_id,
            current.idpel,
            periodCodesOf(current.inquiry),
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
      }

      // check-status yang tidak meyakinkan TIDAK mengubah saldo/status.
      return jsonResponse({
        success: current.status === 'SUCCESS',
        action: 'status',
        status: current.status,
        ref_id: current.ref_id,
        transaction: current,
        provider_check: {
          attempted: true,
          code: check.code || null,
          message: check.message ?? null,
          available: !check.transportError,
        },
      })
    }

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
