/**
 * ============================================================================
 * PPOB MIDTRANS - TOP UP SALDO PER USER (SNAP + WEBHOOK + LEDGER)
 * ----------------------------------------------------------------------------
 * Menggantikan klaim delta saldo IAK agregat. Alur:
 *   1. User login (JWT) -> action "create": invoice unik + Snap redirect_url.
 *   2. User membayar QRIS/VA di halaman Midtrans.
 *   3. Webhook Midtrans (signature SHA-512 diverifikasi) -> RPC
 *      ppob_topup_invoice_settle mengkredit wallet + ledger secara idempoten.
 *   4. action "status": cek GET Status API Midtrans bila webhook terlambat.
 *
 * Kredensial dibaca dari Supabase Vault lewat RPC service_role
 * `ppob_midtrans_config` (MIDTRANS_SERVER_KEY, MIDTRANS_ENV). Tidak pernah
 * dikirim ke klien atau ditulis ke log.
 *
 * Catatan deployment (self-hosted): VERIFY_JWT=false di edge-runtime, sehingga
 * webhook Midtrans (tanpa Authorization) bisa masuk. Request aplikasi tetap
 * diverifikasi manual dengan auth.getUser(token).
 * ============================================================================
 */

import { createClient } from 'https://esm.sh/@supabase/supabase-js@2.7.1'

const corsHeaders = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': 'authorization, x-client-info, apikey, content-type',
}

const MIN_AMOUNT = 10_000
const MAX_AMOUNT = 50_000_000
const MAX_PENDING_PER_15_MIN = 5
const MIN_PENDING_AGE_MS = 15 * 60 * 1000

function jsonResponse(payload: unknown, status = 200): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { ...corsHeaders, 'Content-Type': 'application/json' },
  })
}

function env(key: string): string | undefined {
  return Deno.env.get(key)
}

function errorMessage(error: unknown): string {
  if (!error) return ''
  if (typeof error === 'string') return error
  if (error instanceof Error) return error.message
  const record = error as Record<string, unknown>
  return String(record.message ?? record.details ?? record.hint ?? '')
}

function asRecord(value: unknown): Record<string, unknown> | null {
  return value && typeof value === 'object' && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null
}

/** Samakan urutan decode; dipakai untuk error RPC/PostgREST yang kadang string JSON. */
function parseJsonMaybe(value: unknown): Record<string, unknown> | null {
  if (typeof value === 'string') {
    try {
      return asRecord(JSON.parse(value))
    } catch {
      return null
    }
  }
  return asRecord(value)
}

function hex(buffer: ArrayBuffer): string {
  return Array.from(new Uint8Array(buffer))
    .map((byte) => byte.toString(16).padStart(2, '0'))
    .join('')
}

async function sha512Hex(input: string): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-512', new TextEncoder().encode(input))
  return hex(digest)
}

function timingSafeEqual(a: string, b: string): boolean {
  if (a.length !== b.length) return false
  let diff = 0
  for (let i = 0; i < a.length; i += 1) diff |= a.charCodeAt(i) ^ b.charCodeAt(i)
  return diff === 0
}

function midtransBaseUrl(envName: string): { snap: string; api: string } {
  return envName === 'production'
    ? { snap: 'https://app.midtrans.com', api: 'https://api.midtrans.com' }
    : { snap: 'https://app.sandbox.midtrans.com', api: 'https://api.sandbox.midtrans.com' }
}

async function midtransFetch(
  url: string,
  init: RequestInit,
  timeoutMs = 15_000,
): Promise<{ httpStatus: number; ok: boolean; json: Record<string, unknown> | null }> {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)
  try {
    const response = await fetch(url, { ...init, signal: controller.signal })
    const text = await response.text().catch(() => '')
    let parsed: Record<string, unknown> | null = null
    try {
      parsed = asRecord(JSON.parse(text))
    } catch {
      parsed = null
    }
    return { httpStatus: response.status, ok: response.ok, json: parsed }
  } catch {
    return { httpStatus: 0, ok: false, json: null }
  } finally {
    clearTimeout(timer)
  }
}

type InvoiceClass = 'paid' | 'failed' | 'pending'

function classifyMidtrans(payload: Record<string, unknown> | null): InvoiceClass {
  if (!payload) return 'pending'
  const tx = String(payload.transaction_status ?? '').trim().toLowerCase()
  const fraud = String(payload.fraud_status ?? '').trim().toLowerCase()
  const code = String(payload.status_code ?? '').trim()

  // Best practice Midtrans: sukses = status_code 200 + fraud accept (bila ada)
  // + transaction_status settlement/capture.
  if (code === '200' && tx === 'settlement') return 'paid'
  if (code === '200' && tx === 'capture' && fraud === 'accept') return 'paid'
  if (tx === 'deny' || tx === 'cancel' || tx === 'expire' || tx === 'failure') return 'failed'
  return 'pending'
}

function parseMidtransTime(raw: unknown): string | null {
  const text = String(raw ?? '').trim()
  const match = /^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2}):(\d{2})$/.exec(text)
  if (!match) return null
  const parsed = new Date(`${match[1]}-${match[2]}-${match[3]}T${match[4]}:${match[5]}:${match[6]}+07:00`)
  return Number.isNaN(parsed.getTime()) ? null : parsed.toISOString()
}

interface InvoiceRow {
  id: string
  user_id: string
  order_id: string
  amount: number
  fee: number
  payment_type: 'QRIS' | 'BANK_TRANSFER'
  bank: string | null
  status: 'PENDING' | 'PAID' | 'EXPIRED' | 'FAILED' | 'CANCELLED'
  va_number: string | null
  qr_string: string | null
  qr_url: string | null
  redirect_url: string | null
  midtrans_transaction_id: string | null
  midtrans_status: string | null
  fraud_status: string | null
  paid_at: string | null
  expires_at: string | null
  created_at: string
}

function publicInvoice(row: InvoiceRow) {
  return {
    id: row.id,
    order_id: row.order_id,
    amount: Number(row.amount),
    fee: Number(row.fee),
    payment_type: row.payment_type,
    bank: row.bank,
    status: row.status,
    va_number: row.va_number,
    qr_string: row.qr_string,
    qr_url: row.qr_url,
    redirect_url: row.redirect_url,
    midtrans_transaction_id: row.midtrans_transaction_id,
    midtrans_status: row.midtrans_status,
    fraud_status: row.fraud_status,
    paid_at: row.paid_at,
    expires_at: row.expires_at,
    created_at: row.created_at,
  }
}

function failureHttpStatus(error: unknown): number {
  const raw = errorMessage(error)
  if (raw.includes('PPOB_TOPUP_INVOICE_NOT_FOUND')) return 404
  if (raw.includes('PPOB_TOPUP_AMOUNT_MISMATCH') || raw.includes('PPOB_TOPUP_STATUS_INVALID')) return 400
  return 500
}

async function loadConfig(admin: ReturnType<typeof createClient>): Promise<{ serverKey: string; envName: string } | null> {
  const { data, error } = await admin.rpc('ppob_midtrans_config')
  if (error) return null
  const cfg = parseJsonMaybe(data)
  if (!cfg) return null
  const serverKey = String(cfg.server_key ?? '').trim()
  if (!serverKey) return null
  const envName = String(cfg.env ?? 'sandbox').trim().toLowerCase() === 'production'
    ? 'production'
    : 'sandbox'
  return { serverKey, envName }
}

async function settleInvoice(
  admin: ReturnType<typeof createClient>,
  orderId: string,
  classification: InvoiceClass,
  payload: Record<string, unknown>,
) {
  const grossNumber = Number(payload.gross_amount)
  const paidAt = parseMidtransTime(payload.settlement_time ?? payload.transaction_time)
  const { data, error } = await admin.rpc('ppob_topup_invoice_settle', {
    p_order_id: orderId,
    p_success: classification === 'paid',
    p_status: String(payload.transaction_status ?? ''),
    p_transaction_id: payload.transaction_id ? String(payload.transaction_id) : null,
    p_gross_amount: Number.isFinite(grossNumber) ? grossNumber : null,
    p_raw: payload,
    p_paid_at: paidAt,
  })
  if (error) throw error
  return parseJsonMaybe(data) ?? {}
}

function newOrderId(): string {
  const random = crypto.randomUUID().replace(/-/g, '').slice(0, 10).toUpperCase()
  return `PPOBTP${Date.now().toString(36).toUpperCase()}${random}`
}

function snapEnabledPayments(channel: 'QRIS' | 'BANK_TRANSFER'): string[] {
  return channel === 'QRIS'
    ? ['other_qris']
    : ['bca_va', 'bni_va', 'bri_va', 'permata_va', 'echannel', 'cimb_va']
}

Deno.serve(async (req) => {
  if (req.method === 'OPTIONS') return new Response('ok', { headers: corsHeaders })

  try {
    const supabaseUrl = env('SUPABASE_URL') ?? ''
    const anonKey = env('SUPABASE_ANON_KEY') ?? ''
    const serviceKey = env('SUPABASE_SERVICE_ROLE_KEY') ?? ''
    if (!supabaseUrl || !anonKey || !serviceKey) {
      return jsonResponse(
        { success: false, code: 'SERVER_NOT_CONFIGURED', message: 'Konfigurasi server belum lengkap.' },
        500,
      )
    }

    const admin = createClient(supabaseUrl, serviceKey, { auth: { persistSession: false } })
    const body = parseJsonMaybe(await req.json().catch(() => ({}))) ?? {}

    // -----------------------------------------------------------------------
    // WEBHOOK MIDTRANS (POST tanpa JWT; wajib signature_key valid)
    // -----------------------------------------------------------------------
    if (req.method === 'POST' && typeof body.signature_key === 'string' && body.signature_key.length > 0) {
      const config = await loadConfig(admin)
      if (!config) {
        return jsonResponse(
          { success: false, code: 'MIDTRANS_NOT_CONFIGURED', message: 'Kredensial Midtrans belum diatur.' },
          503,
        )
      }

      const orderId = String(body.order_id ?? '').trim()
      const statusCode = String(body.status_code ?? '').trim()
      const grossRaw = String(body.gross_amount ?? '')
      const supplied = String(body.signature_key ?? '').trim().toLowerCase()
      const expected = await sha512Hex(`${orderId}${statusCode}${grossRaw}${config.serverKey}`)

      if (!orderId || !timingSafeEqual(expected, supplied)) {
        console.warn('ppob-midtrans webhook signature tidak valid', orderId.slice(0, 40))
        return jsonResponse(
          { success: false, code: 'INVALID_SIGNATURE', message: 'Signature tidak valid.' },
          403,
        )
      }

      const classification = classifyMidtrans(body)
      if (classification === 'pending') {
        return jsonResponse({ success: true, ignored: true, status: 'PENDING' })
      }

      try {
        const result = await settleInvoice(admin, orderId, classification, body)
        return jsonResponse({ success: true, ...result })
      } catch (error) {
        const status = failureHttpStatus(error)
        console.error('ppob-midtrans settle webhook gagal', orderId, status, errorMessage(error).slice(0, 200))
        return jsonResponse(
          {
            success: false,
            code: status === 500 ? 'SETTLE_TEMPORARY_FAILED' : 'SETTLE_REJECTED',
            message: 'Gagal mencatat pembayaran.',
          },
          status,
        )
      }
    }

    // -----------------------------------------------------------------------
    // REQUEST APLIKASI (wajib JWT user aktif)
    // -----------------------------------------------------------------------
    if (req.method !== 'POST') {
      return jsonResponse({ success: false, code: 'METHOD_NOT_ALLOWED', message: 'Metode tidak didukung.' }, 405)
    }

    const authHeader = req.headers.get('Authorization') ?? ''
    const token = authHeader.replace(/^Bearer\s+/i, '').trim()
    if (!token) {
      return jsonResponse(
        { success: false, code: 'UNAUTHORIZED', message: 'Sesi tidak valid. Silakan login kembali.' },
        401,
      )
    }

    const userClient = createClient(supabaseUrl, anonKey, {
      global: { headers: { Authorization: authHeader } },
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

    await userClient.rpc('ppob_ensure_member')
    const { data: memberData, error: memberError } = await admin
      .from('ppob_members')
      .select('user_id,active')
      .eq('user_id', userId)
      .maybeSingle()
    if (memberError || !memberData) {
      return jsonResponse(
        { success: false, code: 'PPOB_MEMBER_REQUIRED', message: 'Akun PPOB belum aktif.' },
        403,
      )
    }
    if (memberData.active !== true) {
      return jsonResponse(
        { success: false, code: 'PPOB_MEMBER_INACTIVE', message: 'Akun PPOB tidak aktif.' },
        403,
      )
    }

    const { data: settingsData } = await admin
      .from('ppob_settings')
      .select('enabled')
      .eq('id', 1)
      .maybeSingle()
    if (settingsData?.enabled !== true) {
      return jsonResponse(
        { success: false, code: 'PPOB_DISABLED', message: 'Fitur PPOB belum diaktifkan admin.' },
        403,
      )
    }

    const config = await loadConfig(admin)
    if (!config) {
      return jsonResponse(
        {
          success: false,
          code: 'MIDTRANS_NOT_CONFIGURED',
          message: 'Pembayaran top up belum tersedia. Kredensial Midtrans belum diatur admin.',
        },
        503,
      )
    }
    const bases = midtransBaseUrl(config.envName)
    const basicAuth = 'Basic ' + btoa(`${config.serverKey}:`)
    const action = String(body.action ?? '').trim().toLowerCase()

    // -----------------------------------------------------------------------
    // CREATE INVOICE (Snap redirect_url unik per user)
    // -----------------------------------------------------------------------
    if (action === 'create') {
      const amount = Number(body.amount)
      const rawMethod = String(body.method ?? 'QRIS').trim().toUpperCase()
      const channel: 'QRIS' | 'BANK_TRANSFER' | null =
        rawMethod === 'QRIS' ? 'QRIS'
          : rawMethod === 'VA' || rawMethod === 'BANK_TRANSFER' || rawMethod === 'TRANSFER' ? 'BANK_TRANSFER'
            : null

      if (!Number.isInteger(amount) || amount < MIN_AMOUNT || amount > MAX_AMOUNT) {
        return jsonResponse(
          {
            success: false,
            code: 'PPOB_INVALID_AMOUNT',
            message: 'Nominal top up harus antara Rp 10.000 dan Rp 50.000.000.',
          },
          422,
        )
      }
      if (!channel) {
        return jsonResponse(
          { success: false, code: 'PPOB_DEPOSIT_METHOD_INVALID', message: 'Metode top up tidak valid.' },
          422,
        )
      }

      const since = new Date(Date.now() - MIN_PENDING_AGE_MS).toISOString()
      const { count } = await admin
        .from('ppob_topup_invoices')
        .select('id', { count: 'exact', head: true })
        .eq('user_id', userId)
        .eq('status', 'PENDING')
        .gte('created_at', since)
      if ((count ?? 0) >= MAX_PENDING_PER_15_MIN) {
        return jsonResponse(
          {
            success: false,
            code: 'PPOB_TOPUP_RATE_LIMIT',
            message: 'Terlalu banyak tagihan top up yang belum dibayar. Selesaikan atau tunggu 15 menit.',
          },
          429,
        )
      }

      let orderId = newOrderId()
      let invoice: InvoiceRow | null = null
      for (let attempt = 0; attempt < 3 && !invoice; attempt += 1) {
        const { data, error } = await admin
          .from('ppob_topup_invoices')
          .insert({
            user_id: userId,
            order_id: orderId,
            amount,
            fee: 0,
            payment_type: channel,
            status: 'PENDING',
          })
          .select('*')
          .single()
        if (!error && data) {
          invoice = data as InvoiceRow
          break
        }
        if (!String(errorMessage(error)).toLowerCase().includes('duplicate')) {
          console.error('ppob-midtrans insert invoice gagal', errorMessage(error).slice(0, 200))
          return jsonResponse(
            { success: false, code: 'TOPUP_CREATE_FAILED', message: 'Tagihan top up gagal dibuat.' },
            500,
          )
        }
        orderId = newOrderId()
      }
      if (!invoice) {
        return jsonResponse(
          { success: false, code: 'TOPUP_CREATE_FAILED', message: 'Tagihan top up gagal dibuat.' },
          500,
        )
      }

      const { data: profile } = await admin
        .from('profiles')
        .select('full_name,email')
        .eq('id', userId)
        .maybeSingle()
      const fullName = String(profile?.full_name ?? '').trim().slice(0, 50) || 'Biller BMAX'
      const email = String(profile?.email ?? '').trim().slice(0, 120)

      const snapPayload: Record<string, unknown> = {
        transaction_details: {
          order_id: orderId,
          gross_amount: amount,
          expiry: { duration: 24, unit: 'hours' },
        },
        item_details: [{
          id: 'TOPUP',
          price: amount,
          quantity: 1,
          name: 'Top Up Saldo PPOB BMAX',
        }],
        customer_details: {
          first_name: fullName,
          ...(email.includes('@') ? { email } : {}),
        },
        enabled_payments: snapEnabledPayments(channel),
      }

      const snap = await midtransFetch(`${bases.snap}/snap/v1/transactions`, {
        method: 'POST',
        headers: {
          Accept: 'application/json',
          'Content-Type': 'application/json',
          Authorization: basicAuth,
        },
        body: JSON.stringify(snapPayload),
      }, 20_000)

      const redirectUrl = String(snap.json?.redirect_url ?? '').trim()
      const snapToken = String(snap.json?.token ?? '').trim()
      if (!snap.ok || !redirectUrl || !snapToken) {
        const errorMessages = Array.isArray(snap.json?.error_messages)
          ? (snap.json?.error_messages as unknown[]).map((item) => String(item)).slice(0, 3)
          : []
        await admin
          .from('ppob_topup_invoices')
          .update({
            status: 'FAILED',
            midtrans_status: 'snap_create_failed',
            raw_response: { stage: 'snap_create', http_status: snap.httpStatus, error_messages: errorMessages },
            updated_at: new Date().toISOString(),
          })
          .eq('id', invoice.id)
        console.error('ppob-midtrans snap create gagal', orderId, snap.httpStatus, errorMessages.join('; ').slice(0, 250))
        return jsonResponse(
          {
            success: false,
            code: 'MIDTRANS_CREATE_FAILED',
            message: 'Gagal membuat tagihan pembayaran Midtrans. Coba lagi beberapa saat.',
          },
          502,
        )
      }

      const { data: updated, error: updateError } = await admin
        .from('ppob_topup_invoices')
        .update({
          redirect_url: redirectUrl,
          snap_token: snapToken,
          raw_response: { stage: 'snap_create', token: snapToken, redirect_url: redirectUrl },
          updated_at: new Date().toISOString(),
        })
        .eq('id', invoice.id)
        .select('*')
        .single()
      if (updateError || !updated) {
        return jsonResponse(
          { success: false, code: 'TOPUP_CREATE_FAILED', message: 'Tagihan top up gagal disimpan.' },
          500,
        )
      }

      return jsonResponse({
        success: true,
        action: 'create',
        invoice: publicInvoice(updated as InvoiceRow),
      })
    }

    // -----------------------------------------------------------------------
    // CEK STATUS (verifikasi langsung ke GET Status API Midtrans)
    // -----------------------------------------------------------------------
    if (action === 'status') {
      const orderId = String(body.order_id ?? '').trim()
      if (!orderId) {
        return jsonResponse(
          { success: false, code: 'ORDER_ID_REQUIRED', message: 'order_id wajib diisi.' },
          422,
        )
      }

      const { data: invoiceData, error: invoiceError } = await admin
        .from('ppob_topup_invoices')
        .select('*')
        .eq('order_id', orderId)
        .maybeSingle()
      if (invoiceError || !invoiceData) {
        return jsonResponse(
          { success: false, code: 'INVOICE_NOT_FOUND', message: 'Tagihan top up tidak ditemukan.' },
          404,
        )
      }
      const invoice = invoiceData as InvoiceRow
      if (invoice.user_id !== userId) {
        return jsonResponse(
          { success: false, code: 'FORBIDDEN', message: 'Tagihan top up bukan milik akun ini.' },
          403,
        )
      }

      const finalStatuses = new Set(['PAID', 'EXPIRED', 'FAILED', 'CANCELLED'])
      if (finalStatuses.has(invoice.status)) {
        return jsonResponse({
          success: true,
          action: 'status',
          invoice: publicInvoice(invoice),
          wallet_balance: null,
        })
      }

      const statusRes = await midtransFetch(`${bases.api}/v2/${encodeURIComponent(orderId)}/status`, {
        method: 'GET',
        headers: { Accept: 'application/json', Authorization: basicAuth },
      })
      if (statusRes.httpStatus === 404) {
        // Normal untuk Snap yang belum dipilih metode pembayarannya.
        return jsonResponse({
          success: true,
          action: 'status',
          invoice: publicInvoice(invoice),
          message: 'Belum ada pembayaran. Selesaikan pembayaran di halaman Midtrans.',
        })
      }
      if (!statusRes.ok || !statusRes.json) {
        return jsonResponse(
          {
            success: false,
            code: 'MIDTRANS_STATUS_FAILED',
            message: 'Status pembayaran belum dapat dicek ke Midtrans. Coba lagi.',
          },
          502,
        )
      }
      if (statusRes.json.order_id && String(statusRes.json.order_id) !== orderId) {
        return jsonResponse(
          { success: false, code: 'MIDTRANS_STATUS_MISMATCH', message: 'Respons status tidak cocok.' },
          502,
        )
      }

      const classification = classifyMidtrans(statusRes.json)
      if (classification === 'pending') {
        return jsonResponse({
          success: true,
          action: 'status',
          invoice: publicInvoice({
            ...invoice,
            midtrans_status: String(statusRes.json.transaction_status ?? invoice.midtrans_status ?? '') || null,
          }),
          message: 'Pembayaran belum diterima Midtrans.',
        })
      }

      try {
        await settleInvoice(admin, orderId, classification, statusRes.json)
      } catch (error) {
        const status = failureHttpStatus(error)
        console.error('ppob-midtrans settle status gagal', orderId, status, errorMessage(error).slice(0, 200))
        return jsonResponse(
          {
            success: false,
            code: status === 500 ? 'SETTLE_TEMPORARY_FAILED' : 'SETTLE_REJECTED',
            message: 'Status pembayaran gagal dicatat. Coba lagi.',
          },
          status === 500 ? 502 : status,
        )
      }

      const { data: fresh } = await admin
        .from('ppob_topup_invoices')
        .select('*')
        .eq('id', invoice.id)
        .maybeSingle()
      const { data: wallet } = await admin
        .from('ppob_wallets')
        .select('balance')
        .eq('user_id', userId)
        .maybeSingle()
      return jsonResponse({
        success: true,
        action: 'status',
        invoice: publicInvoice((fresh ?? invoice) as InvoiceRow),
        wallet_balance: wallet?.balance ?? null,
      })
    }

    return jsonResponse(
      { success: false, code: 'INVALID_ACTION', message: 'Aksi tidak dikenal.' },
      400,
    )
  } catch (error) {
    console.error('ppob-midtrans server error', errorMessage(error).slice(0, 300))
    return jsonResponse(
      { success: false, code: 'SERVER_ERROR', message: 'Terjadi kesalahan server.' },
      500,
    )
  }
})
