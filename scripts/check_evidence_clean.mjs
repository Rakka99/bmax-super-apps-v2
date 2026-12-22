#!/usr/bin/env node
/**
 * check_evidence_clean.mjs — gerbang higienitas untuk berkas bukti hasil audit.
 *
 * Alat audit ([audit_apk_secrets.mjs](audit_apk_secrets.mjs)) menulis berkas bukti ke
 * `evidence/`. Berkas itu ikut masuk repo, jadi sebelum di-commit harus dipastikan tidak
 * ada NILAI KREDENSIAL yang ikut tertulis.
 *
 * Aturan yang dipakai:
 *   - DILARANG muncul: kunci API (termasuk kunci Maps, dalam bentuk utuh mana pun),
 *     kata sandi, kunci publik/publishable Supabase, token.
 *   - BOLEH muncul: identifier yang publik dan dikirim setiap klien dalam bentuk
 *     terbuka — URL proyek Supabase, nama paket, host, sidik jari, panjang nilai.
 *
 * Pemakaian: node scripts/check_evidence_clean.mjs [berkas ...]
 * Kode keluar: 0 = bersih, 1 = ada kredensial utuh di berkas bukti, 2 = gagal jalan.
 */

import fs from 'node:fs';
import path from 'node:path';

const CREDENTIAL_NAMES = [
  'MAPS_API_KEY',
  'SUPABASE_ANON_KEY',
  'SUPABASE_PUBLISHABLE_KEY',
  'SMARTBILLER_STORE_PASSWORD',
  'SMARTBILLER_KEY_PASSWORD',
  'STORE_PASSWORD',
  'KEY_PASSWORD',
];

// Identifier publik yang sengaja diizinkan muncul di bukti.
const ALLOWED_IN_EVIDENCE = new Set(['SUPABASE_URL']);

function parseProperties(file) {
  const out = new Map();
  if (!fs.existsSync(file)) return out;
  for (const raw of fs.readFileSync(file, 'utf8').split(/\r?\n/)) {
    const line = raw.trim();
    if (!line || line.startsWith('#') || line.startsWith('!')) continue;
    const eq = line.indexOf('=');
    if (eq === -1) continue;
    const k = line.slice(0, eq).trim();
    const v = line.slice(eq + 1).trim().replace(/^["']|["']$/g, '');
    if (k && v) out.set(k, v);
  }
  return out;
}

function main() {
  const args = process.argv.slice(2);
  const targets = args.length
    ? args
    : ['APK_SECRET_AUDIT_v2.1.md', ...fs.readdirSync('evidence')
      .filter((f) => f.startsWith('apk21'))
      .map((f) => path.join('evidence', f))];

  const secrets = new Map();
  for (const src of ['.env', 'local.properties', 'secrets.properties']) {
    for (const [name, value] of parseProperties(src)) {
      if (CREDENTIAL_NAMES.includes(name) && value.length >= 8) secrets.set(`${src}:${name}`, value);
    }
  }
  for (const name of CREDENTIAL_NAMES) {
    const v = process.env[name];
    if (v && v.trim().length >= 8) secrets.set(`environment:${name}`, v.trim());
  }

  let bad = 0;
  let checked = 0;
  for (const t of targets) {
    if (!fs.existsSync(t)) continue;
    checked += 1;
    const text = fs.readFileSync(t, 'utf8');
    const problems = [];
    for (const [label, value] of secrets) {
      const nameOf = label.split(':')[1];
      if (ALLOWED_IN_EVIDENCE.has(nameOf)) continue;
      if (text.includes(value)) problems.push(`nilai ${nameOf}`);
    }
    const fullGoogleKeys = (text.match(/AIza[0-9A-Za-z_-]{35}/g) || []).length;
    if (fullGoogleKeys) problems.push(`${fullGoogleKeys} kunci Google utuh`);
    if (problems.length) bad += 1;
    console.log(`${t.padEnd(48)} ${problems.length ? `BERMASALAH — ${problems.join(', ')}` : 'BERSIH'}`);
  }

  console.log(`\nberkas diperiksa: ${checked}; bermasalah: ${bad}`);
  console.log(`nilai kredensial yang dibandingkan: ${secrets.size} (${[...secrets.keys()].join(', ')})`);
  process.exit(bad === 0 ? 0 : 1);
}

try {
  main();
} catch (err) {
  console.error('pemeriksaan gagal:', err?.message ?? err);
  process.exit(2);
}
