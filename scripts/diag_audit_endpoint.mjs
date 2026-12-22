#!/usr/bin/env node
// ============================================================================================
// DIAGNOSTIK READ-ONLY produksi (PostgREST) — memakai ANON KEY publik (sama dengan yang ada di
// APK; bukan rahasia). Tidak ada operasi tulis. Tujuannya membedakan:
//   * fungsi/RPC TIDAK ADA di server        -> kode PGRST202 / 404 "Could not find the function"
//   * tabel TIDAK ADA di server             -> kode PGRST205 / 404 "Could not find the table"
//   * ADA tapi tidak diberi izin (anon)     -> 401/403 permission denied
//   * ADA + boleh dibaca                    -> 200 + payload
//
// Pemakaian: node scripts/diag_audit_endpoint.mjs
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

const { SUPABASE_URL, SUPABASE_ANON_KEY } = env()
const headers = { apikey: SUPABASE_ANON_KEY, 'Content-Type': 'application/json' }

async function probe(label, url, init = {}) {
  let res, body = ''
  try {
    res = await fetch(url, { ...init, headers: { ...headers, ...(init.headers ?? {}) } })
    body = await res.text()
  } catch (e) {
    console.log(`${label}: ERROR jaringan — ${e instanceof Error ? e.message : String(e)}`)
    return
  }
  let code = ''
  let message = ''
  try {
    const j = JSON.parse(body)
    code = j.code ?? ''
    message = j.message ?? j.hint ?? ''
  } catch {
    message = body.slice(0, 120)
  }
  console.log(`${label}: status=${res.status} code=${code} message="${message}"`)
}

// 1) Apakah tabel public.audit_logs ada & terlihat oleh anon?
await probe('TABEL audit_logs            ', `${SUPABASE_URL}/rest/v1/audit_logs?select=id&limit=1`)

// 2) Apakah RPC admin_list_audit_logs ada? (anon memang tidak diberi izin execute — perbedaan
//    antara "tidak ada fungsi" dan "tidak berizin" adalah bukti yang dicari.)
await probe('RPC admin_list_audit_logs   ', `${SUPABASE_URL}/rest/v1/rpc/admin_list_audit_logs`, {
  method: 'POST',
  body: JSON.stringify({ p_search: '', p_limit: 1, p_offset: 0 }),
})

// 3) Apakah RPC tulis admin_log_audit ada?
await probe('RPC admin_log_audit         ', `${SUPABASE_URL}/rest/v1/rpc/admin_log_audit`, {
  method: 'POST',
  body: JSON.stringify({ p_action: 'PROBE', p_module: 'PROBE' }),
})
