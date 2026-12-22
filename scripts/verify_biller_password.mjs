#!/usr/bin/env node
// ============================================================================================
// VERIFIKASI INDEPENDEN kredensial Biller — di LUAR aplikasi Android.
//
// Menguji jalur yang sama dengan login Biller: Supabase Auth `grant_type=password` dengan
// pemetaan username -> `<username>@bmax.local` (lihat BmaxRepository.loginWithEmail).
// Bukti yang dihasilkan hanya VERDICT (status HTTP + ada/tidaknya access token) — password,
// access token, dan refresh token TIDAK PERNAH dicetak.
//
// Pemakaian: node scripts/verify_biller_password.mjs <username> <password>
// Keluaran : "DITERIMA" (200 + access token) atau "DITOLAK" (<kode> <pesan>) atau "ERROR ..."
// Exit     : 0 = diterima, 1 = ditolak, 2 = error tak terduga (jaringan/konfigurasi)
// ============================================================================================

import { readFileSync } from 'node:fs'

function env() {
  const out = {}
  const raw = readFileSync(new URL('../.env', import.meta.url), 'utf8')
  for (const line of raw.split(/\r?\n/)) {
    const m = line.match(/^([A-Z0-9_]+)=(.*)$/)
    if (m) out[m[1]] = m[2].trim()
  }
  return out
}

const [username, password] = process.argv.slice(2)
if (!username || !password) {
  console.error('Pemakaian: node scripts/verify_biller_password.mjs <username> <password>')
  process.exit(2)
}

const { SUPABASE_URL, SUPABASE_ANON_KEY } = env()
if (!SUPABASE_URL || !SUPABASE_ANON_KEY) {
  console.error('ERROR: SUPABASE_URL/SUPABASE_ANON_KEY tidak ditemukan di .env')
  process.exit(2)
}

const email = username.includes('@') ? username : `${username}@bmax.local`

let res
try {
  res = await fetch(`${SUPABASE_URL}/auth/v1/token?grant_type=password`, {
    method: 'POST',
    headers: {
      apikey: SUPABASE_ANON_KEY,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({ email, password }),
  })
} catch (e) {
  console.error(`ERROR jaringan: ${e instanceof Error ? e.message : String(e)}`)
  process.exit(2)
}

let payload = {}
try {
  payload = await res.json()
} catch {
  /* body kosong/ bukan JSON */
}

const hasToken = typeof payload.access_token === 'string' && payload.access_token.length > 0
const role = payload?.user?.role ?? payload?.user?.user_metadata?.role ?? '(tidak dilaporkan)'

if (res.ok && hasToken) {
  console.log(`DITERIMA  status=200  email=${email}  access_token=YES  role=${role}`)
  process.exit(0)
}

const code = payload.error_code ?? payload.error ?? '(tanpa kode)'
const msg = payload.msg ?? payload.error_description ?? '(tanpa pesan)'
console.log(`DITOLAK   status=${res.status}  email=${email}  code=${code}  pesan="${msg}"`)
process.exit(1)
