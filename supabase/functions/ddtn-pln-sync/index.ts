/**
 * DDTN PLN Sync Edge Function
 *
 * Verifies PLN payment status via DDTN API and updates public.billings
 * based on the DDTN response. The DDTN API key is stored in Supabase
 * Secrets and never exposed to the client.
 *
 * Rules:
 * - is_paid=true  -> billings.status = 'PAID'
 * - is_paid=false -> billings.status = 'UNPAID'
 * - is_paid=null  -> DO NOT change billing status (leave as-is)
 * - Provider errors (4xx/5xx/timeout) -> DO NOT change billing status
 */

import { createClient } from 'https://esm.sh/@supabase/supabase-js@2.7.1'

const corsHeaders = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': 'authorization, x-client-info, apikey, content-type',
}

interface DdtnResult {
  customer_no: string
  customer_name?: string
  provider_http_status?: number
  payment_status?: string
  is_paid: boolean | null
  reason?: string
  provider_rc?: string
  period?: string
  total_due?: number
  currency?: string
  checked_at?: string
  scope?: string
}

interface DdtnResponse {
  success: boolean
  request_id?: string
  meta?: {
    total: number
    lunas: number
    belum_lunas: number
    belum_terverifikasi: number
  }
  data: DdtnResult[]
}

Deno.serve(async (req) => {
  if (req.method === 'OPTIONS') {
    return new Response('ok', { headers: corsHeaders })
  }

  try {
    const authHeader = req.headers.get('Authorization')
    const token = authHeader ? authHeader.replace('Bearer ', '') : ''

    // Create Supabase client with user session for RLS
    const supabaseClient = createClient(
      Deno.env.get('SUPABASE_URL') ?? '',
      Deno.env.get('SUPABASE_ANON_KEY') ?? '',
      { global: { headers: { Authorization: authHeader ?? '' } } }
    )

    // Verify JWT and get user context
    const { data: { user }, error: userError } = await supabaseClient.auth.getUser(token)
    if (userError || !user) {
      return new Response(
        JSON.stringify({ success: false, message: 'Session tidak valid. Silakan login kembali.', error_code: 'UNAUTHORIZED' }),
        { headers: { ...corsHeaders, 'Content-Type': 'application/json' }, status: 401 }
      )
    }

    // Get user role and scope
    const { data: profile, error: profileError } = await supabaseClient
      .from('profiles')
      .select('role, active, biller_id, ulp_id')
      .eq('id', user.id)
      .single()

    if (profileError || !profile || !profile.active) {
      return new Response(
        JSON.stringify({ success: false, message: 'Akses ditolak. Akun tidak aktif atau tidak ditemukan.', error_code: 'FORBIDDEN' }),
        { headers: { ...corsHeaders, 'Content-Type': 'application/json' }, status: 403 }
      )
    }

    const userRole = profile.role?.toUpperCase()
    const userBillerId = profile.biller_id

    // Validate request body
    const contentType = req.headers.get('content-type') ?? ''
    if (!contentType.toLowerCase().includes('application/json')) {
      return new Response(
        JSON.stringify({ success: false, message: 'Request harus menggunakan Content-Type application/json.', error_code: 'INVALID_CONTENT_TYPE' }),
        { headers: { ...corsHeaders, 'Content-Type': 'application/json' }, status: 400 }
      )
    }

    const body = await req.json()
    const customerNos: unknown = body?.customer_nos

    if (!Array.isArray(customerNos) || customerNos.length === 0) {
      return new Response(
        JSON.stringify({ success: false, message: 'customer_nos harus berupa array dengan minimal 1 ID pelanggan.', error_code: 'INVALID_REQUEST' }),
        { headers: { ...corsHeaders, 'Content-Type': 'application/json' }, status: 400 }
      )
    }

    // Manual verification phase: max 5 IDPEL per request (check-bulk batch, no client loop).
    if (customerNos.length > 5) {
      return new Response(
        JSON.stringify({ success: false, message: 'Maksimal 5 ID pelanggan per pemeriksaan pada tahap ini.', error_code: 'TOO_MANY_CUSTOMERS' }),
        { headers: { ...corsHeaders, 'Content-Type': 'application/json' }, status: 400 }
      )
    }

    // Validate each customer number (IDPEL format: 8-20 digits)
    const normalizedNos = customerNos
      .map((n: unknown) => String(n).trim())
      .filter((n: string) => n.length >= 8 && n.length <= 20 && /^\d+$/.test(n))

    if (normalizedNos.length === 0) {
      return new Response(
        JSON.stringify({ success: false, message: 'Tidak ada ID pelanggan yang valid.', error_code: 'INVALID_REQUEST' }),
        { headers: { ...corsHeaders, 'Content-Type': 'application/json' }, status: 400 }
      )
    }

    // Biller scope check: billers can only check their own customers
    if (userRole === 'BILLER' && !userBillerId) {
      return new Response(
        JSON.stringify({ success: false, message: 'Biller tidak memiliki scope pelanggan. Hubungi admin.', error_code: 'FORBIDDEN' }),
        { headers: { ...corsHeaders, 'Content-Type': 'application/json' }, status: 403 }
      )
    }

    // Fetch DDTN API key from Supabase Secrets (server-side only)
    const ddtnApiKey = Deno.env.get('DDTN_API_KEY')
    if (!ddtnApiKey) {
      console.error('DDTN_API_KEY not configured in Supabase Secrets')
      return new Response(
        JSON.stringify({ success: false, message: 'Konfigurasi DDTN API key belum tersedia di server.', error_code: 'SERVER_ERROR' }),
        { headers: { ...corsHeaders, 'Content-Type': 'application/json' }, status: 500 }
      )
    }

    // Call DDTN API
    const ddtnResponse = await fetch('https://api.ddtn.co.id/v1/pln/check-bulk', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Authorization': `Bearer ${ddtnApiKey}`,
      },
      body: JSON.stringify({ customer_nos: normalizedNos }),
    })

    const ddtnStatus = ddtnResponse.status
    let ddtnData: DdtnResponse

    try {
      ddtnData = await ddtnResponse.json() as DdtnResponse
    } catch (parseError) {
      console.error('DDTN response parse error:', parseError)
      return new Response(
        JSON.stringify({
          success: false,
          message: `Gagal memproses respons dari DDTN (HTTP ${ddtnStatus}).`,
          error_code: 'DDTN_PARSE_ERROR',
          provider_http_status: ddtnStatus,
        }),
        { headers: { ...corsHeaders, 'Content-Type': 'application/json' }, status: ddtnStatus >= 500 ? 502 : 400 }
      )
    }

    if (!ddtnData.success) {
      console.error('DDTN API returned success=false:', ddtnData)
      return new Response(
        JSON.stringify({
          success: false,
          message: `DDTN API returned error: ${ddtnData.meta?.belum_terverifikasi || 'unknown error'}`,
          error_code: 'DDTN_API_ERROR',
          provider_http_status: ddtnStatus,
        }),
        { headers: { ...corsHeaders, 'Content-Type': 'application/json' }, status: ddtnStatus >= 500 ? 502 : 400 }
      )
    }

    // Process each DDTN result and update billings
    const results = ddtnData.data || []
    let updatedCount = 0
    let skippedCount = 0
    let errorCount = 0
    const updateErrors: string[] = []

    for (const result of results) {
      try {
        const customerNo = result.customer_no
        const isPaid = result.is_paid
        const checkedAt = result.checked_at

        // Find the customer in the database
        const { data: customer, error: customerError } = await supabaseClient
          .from('customers')
          .select('id, biller_id, ulp_id, id_pelanggan')
          .eq('id_pelanggan', customerNo)
          .single()

        if (customerError || !customer) {
          console.warn(`Customer not found for IDPEL: ${customerNo}`)
          skippedCount++
          continue
        }

        // Biller scope check for each customer
        if (userRole === 'BILLER' && customer.biller_id !== userBillerId) {
          console.warn(`Biller scope violation: tried to check customer ${customerNo} not belonging to biller ${userBillerId}`)
          skippedCount++
          continue
        }

        // Find the billing record for this customer
        const { data: billing, error: billingError } = await supabaseClient
          .from('billings')
          .select('id, customer_id, period, status')
          .eq('customer_id', customer.id)
          .eq('period', result.period || '')
          .order('period', { ascending: false })
          .limit(1)
          .single()

        if (billingError || !billing) {
          // No billing found for this period - skip
          console.warn(`No billing found for customer ${customerNo}, period ${result.period}`)
          skippedCount++
          continue
        }

        // Apply status update based on is_paid
        if (isPaid === null) {
          // is_paid=null: DO NOT change status
          skippedCount++
          continue
        }

        // is_paid is the single source of truth: true -> PAID, false -> UNPAID.
        const newStatus = isPaid ? 'PAID' : 'UNPAID'

        // Update the billing record (only status/source/synced_at/updated_at).
        const { error: updateError } = await supabaseClient
          .from('billings')
          .update({
            status: newStatus,
            source: 'API',
            synced_at: checkedAt ? new Date(checkedAt).toISOString() : new Date().toISOString(),
            updated_at: new Date().toISOString(),
          })
          .eq('id', billing.id)

        if (updateError) {
          console.error(`Failed to update billing ${billing.id}:`, updateError)
          errorCount++
          updateErrors.push(`Billing ${billing.id}: ${updateError.message}`)
          continue
        }

        updatedCount++
      } catch (perResultError) {
        console.error(`Error processing result for ${result.customer_no}:`, perResultError)
        errorCount++
      }
    }

    // Log the sync job
    try {
      await supabaseClient.from('sync_jobs').insert({
        job_type: 'DDTN_PLN_SYNC',
        source: 'EDGE_FUNCTION',
        status: errorCount > 0 ? 'COMPLETED_WITH_ERRORS' : 'COMPLETED',
        actor_id: user.id,
        total_records: normalizedNos.length,
        updated_records: updatedCount,
        skipped_records: skippedCount,
        failed_records: errorCount,
        period: results[0]?.period || null,
        scope: 'manual_verification',
        metadata: {
          request_id: ddtnData.request_id,
          provider_http_status: ddtnStatus,
          results_summary: {
            total: ddtnData.meta?.total || 0,
            lunas: ddtnData.meta?.lunas || 0,
            belum_lunas: ddtnData.meta?.belum_lunas || 0,
            belum_terverifikasi: ddtnData.meta?.belum_terverifikasi || 0,
          },
          updated_count: updatedCount,
          skipped_count: skippedCount,
          error_count: errorCount,
        },
      })
    } catch (logError) {
      console.warn('Failed to log sync job:', logError)
      // Don't fail the whole request if logging fails
    }

    return new Response(
      JSON.stringify({
        success: true,
        message: `Sinkronisasi selesai. Diperbarui: ${updatedCount}, Dilewati: ${skippedCount}, Error: ${errorCount}`,
        request_id: ddtnData.request_id,
        provider_http_status: ddtnStatus,
        data: results,
        meta: ddtnData.meta,
        summary: {
          updated: updatedCount,
          skipped: skippedCount,
          errors: errorCount,
          update_errors: updateErrors.length > 0 ? updateErrors.slice(0, 5) : undefined,
        },
      }),
      { headers: { ...corsHeaders, 'Content-Type': 'application/json' }, status: 200 }
    )
  } catch (error) {
    console.error('Edge Function error:', error)
    return new Response(
      JSON.stringify({
        success: false,
        message: 'Terjadi kesalahan pada server.',
        error_code: 'INTERNAL_ERROR',
        error_detail: error?.message || String(error),
      }),
      { headers: { ...corsHeaders, 'Content-Type': 'application/json' }, status: 500 }
    )
  }
})
