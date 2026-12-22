#!/usr/bin/env node
// ============================================================================================
// DIAGNOSTIK BER-AUTENTIKASI (read-only) — memakai sesi Biller yang SAH untuk membedakan:
//   * RPC TIDAK ADA di server        -> PGRST202 / 404 "Could not find the function"
//   * RPC ADA tapi caller bukan ADMIN-> error peran dari dalam fungsi (mis. FORBIDDEN_NOT_ADMIN)
//   * RPC ADA + boleh                -> 200 + data
// Kontrol positif dipakai `admin_list_billers` (terbukti ada karena panel memuat 100 user).
//
// Password diambil dari berkas (argumen ke-3 = path), TIDAK PERNAH dicetak. Access token juga
// tidak pernah dicetak — hanya status/kode/pesan dan potongan kolom non-rahasia.
//
// Pemakaian: node scripts/diag_audit_authed.mjs <username> <path-password-file>
// ============================================================================================

import { readFileSync } from 'node:fs'

const [username, passwordFile] = process.argv.slice(2)
if (!username || !passwordFile) {
  console.error('Pemakaian: node scripts/diag_audit_authed.mjs <username> <path-password-file>')
  process.exit(2)
}

const env = {}
for (const l of readFileSync(new URL('../.env', import.meta.url), 'utf8').split(/\r?\n/)) {
  const m = l.match(/^([A-Z0-9_]+)=(.*)$/)
  if (m) env[m[1]] = m[2].trim()
}
const password = readFileSync(passwordFile, 'utf8').trim()
const email = username.includes('@') ? username : `${username}@bmax.local`

// --- 1) Ambil access token (jalur login yang sama dengan aplikasi) -------------------------
const tokenRes = await fetch(`${env.SUPABASE_URL}/auth/v1/token?grant_type=password`, {
  method: 'POST',
  headers: { apikey: env.SUPABASE_ANON_KEY, 'Content-Type': 'application/json' },
  body: JSON.stringify({ email, password }),
})
const tokenBody = await tokenRes.json().catch(() => ({}))
if (!tokenRes.ok || !tokenBody.access_token) {
  console.error(`GAGAL mendapat token: status=${tokenRes.status} (tidak melanjutkan)`)
  process.exit(1)
}
console.log(`Sesi uji: ${email} — token diperoleh (200), role=${tokenBody.user?.role ?? '?'} (nilai token tidak dicetak)`)

const auth = { apikey: env.SUPABASE_ANON_KEY, Authorization: `Bearer ${tokenBody.access_token}`, 'Content-Type': 'application/json' }

async function rpc(label, fn, args) {
  const res = await fetch(`${env.SUPABASE_URL}/rest/v1/rpc/${fn}`, { method: 'POST', headers: auth, body: JSON.stringify(args) })
  const body = await res.text()
  let code = '', message = ''
  try { const j = JSON.parse(body); code = j.code ?? ''; message = j.message ?? '' } catch { message = body.slice(0, 140) }
  console.log(`RPC ${label}: status=${res.status} code=${code} message="${message}"`)
}

async function rest(label, path) {
  const res = await fetch(`${env.SUPABASE_URL}/rest/v1/${path}`, { headers: auth })
  const body = await res.text()
  let summary
  try {
    const j = JSON.parse(body)
    summary = Array.isArray(j) ? `${j.length} baris` : JSON.stringify(j).slice(0, 160)
  } catch { summary = body.slice(0, 140) }
  console.log(`REST ${label}: status=${res.status} -> ${summary}`)
  return body
}

// --- 2) Kontrol positif + dua RPC audit ----------------------------------------------------
await rpc('admin_list_billers   (KONTROL, terbukti ada)', 'admin_list_billers', { p_search: '', p_limit: 1, p_offset: 0 })
await rpc('admin_list_audit_logs (baca riwayat audit)  ', 'admin_list_audit_logs', { p_search: '', p_limit: 1, p_offset: 0 })
await rpc('admin_log_audit       (tulis audit admin)    ', 'admin_log_audit', { p_action: 'PROBE_READONLY', p_module: 'PROBE' })

// --- 3) Apakah baris audit reset password BENAR-BENAR ada di tabel? -----------------------
const rows = await rest('audit_logs (baris reset password)', 'audit_logs?action=like.ADMIN_PASSWORD_RESET*&select=action,entity,entity_id,details,created_at&order=created_at.desc&limit=6')
try {
  const parsed = JSON.parse(rows)
  for (const r of parsed) {
    console.log(`   • ${r.created_at} ${r.action} ${r.entity}:${r.entity_id} details=${String(r.details).slice(0, 200)}`)
  }
} catch { /* bukan array */ }
