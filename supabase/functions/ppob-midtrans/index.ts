/**
 * ============================================================================
 * PPOB MIDTRANS - RETIRED (PHASE 132)
 * ----------------------------------------------------------------------------
 * Alur top up saldo mandiri via Midtrans (QRIS/VA + webhook + ledger) sudah
 * tidak digunakan. Saldo biller hanya ditambahkan oleh Admin PPOB melalui RPC
 * `ppob_admin_topup_biller`. Endpoint ini sengaja mengembalikan HTTP 410 agar
 * klien lama yang masih memanggilnya mendapat pesan yang jelas tanpa menyentuh
 * data keuangan.
 *
 * Kredensial Midtrans tidak dibaca di sini; tidak ada akses DB/ledger.
 * ============================================================================
 */

const corsHeaders = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': 'authorization, x-client-info, apikey, content-type',
}

Deno.serve(async (req) => {
  if (req.method === 'OPTIONS') {
    return new Response('ok', { headers: corsHeaders })
  }

  return new Response(
    JSON.stringify({
      success: false,
      action: 'retired',
      code: 'ACTION_RETIRED',
      message:
        'Top up saldo mandiri via Midtrans sudah tidak digunakan. Saldo biller ditambahkan oleh Admin PPOB.',
    }),
    {
      status: 410,
      headers: { ...corsHeaders, 'Content-Type': 'application/json' },
    },
  )
})
