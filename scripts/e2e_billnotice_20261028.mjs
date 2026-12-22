#!/usr/bin/env node
/** E2E: kartu Informasi Tagihan Listrik (PRATUL/TUL) di Detail Pelanggan. Read-only + tile taps. */
import { execFileSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const ADB = 'C:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk\\platform-tools\\adb.exe';
const PKG = 'id.bmax.smdk';
const EVID = 'evidence/uia_2026-10-28_billnotice';
mkdirSync(EVID, { recursive: true });
const sleep = (ms) => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
const log = ['=== E2E BILL NOTICE (PRATUL/TUL) ==='];
const adb = (...a) => execFileSync(ADB, a, { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });

function nodes() {
  adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml');
  const xml = adb('shell', 'cat', '/sdcard/ui.xml');
  writeFileSync(join(EVID, 'ui_latest.xml'), xml);
  const out = [];
  const re = /<node\b([^>]*)\/?>/g;
  let m;
  while ((m = re.exec(xml)) !== null) {
    const a = m[1];
    const get = (n) => (new RegExp(`${n}="([^"]*)"`).exec(a) || [, ''])[1];
    const b = /bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"/.exec(a);
    out.push({
      text: get('text').replace(/&amp;/g, '&').replace(/&apos;/g, "'"),
      desc: get('content-desc').replace(/&amp;/g, '&'),
      bounds: b ? [+b[1], +b[2], +b[3], +b[4]] : null,
    });
  }
  return out;
}
const texts = () => nodes().filter(n => n.text || n.desc).map(n => `${n.text ? 'T:' + n.text : ''}${n.desc ? ' D:' + n.desc : ''}`).filter(Boolean);
const center = ([a, b, c, d]) => [Math.round((a + c) / 2), Math.round((b + d) / 2)];
function tapWhere(pred, label, wait = 2800) {
  const n = nodes().find(pred);
  if (!n || !n.bounds) { log.push(`SKIP ${label}`); return false; }
  const [x, y] = center(n.bounds);
  adb('shell', 'input', 'tap', String(x), String(y));
  sleep(wait);
  log.push(`TAP ${label} @${x},${y} OK`);
  return true;
}
function cap(name) {
  try { adb('shell', 'screencap', '-p', '/sdcard/shot.png'); adb('pull', '/sdcard/shot.png', `${EVID}/${name}.png`); } catch { log.push(`SCREEN ${name} GAGAL`); }
  writeFileSync(join(EVID, `${name}.txt`), texts().join('\n'));
  log.push(`CAP ${name}`);
}

// 1. buka app
try { adb('shell', 'am', 'force-stop', PKG); } catch {}
sleep(1200);
adb('shell', 'monkey', '-p', PKG, '-c', 'android.intent.category.LAUNCHER', '1');
sleep(9000);

const s0 = texts().join(' | ');
log.push('START=' + (s0.includes('Masuk ke Akun') ? 'LOGIN_SCREEN' : 'AUTHED'));
cap('01_start');

if (s0.includes('Masuk ke Akun')) {
  log.push('HARUS LOGIN MANUAL — berhenti di sini.');
} else if (s0.includes('Detail Pelanggan') || s0.includes('ID Pelanggan')) {
  // Sudah di detail pelanggan? lanjut.
} else {
  // 2. ke tab Pelanggan (biller nav: dashboard/pelanggan/tagihan/lainnya; admin nav 5)
  tapWhere(n => n.desc === 'Pelanggan', 'nav Pelanggan', 3500);
  cap('02_pelanggan');
  // 3. buka kartu pelanggan pertama: cari node teks panjang alamat / IDPEL (clickable kartu)
  const ok = tapWhere(n => (n.desc || '').includes('Total Pelanggan') === false && (n.text || '').length < 12 && /^\d[0-9.]{6,17}$/.test((n.text || '').trim()) && n.bounds[1] > 200 && n.bounds[1] < 1400, 'IDPEL pertama', 4000);
  if (!ok) {
    // fallback: ketuk kartu pertama di daftar (bounds berlatar putih) — coba node teks alamat
    tapWhere(n => (n.text || '').includes('Kec') || (n.text || '').includes('Jl'), 'item pertama (alamat)', 4000);
  }
  cap('03_detail_pelanggan');
}

const detail = texts().join(' | ');
log.push('DETAIL_HAS_CARD=' + detail.includes('Informasi Tagihan Listrik'));
log.push('DETAIL_BADGE_PRATUL=' + detail.includes('PRATUL'));
log.push('DETAIL_BADGE_TUL=' + (detail.includes('TUL') && !detail.includes('PRATUL')));
cap('04_info_tagihan');

// 4. verifikasi pratinjau template ada (monospace teks: PT PLN (PERSERO))
log.push('PREVIEW_HADIR=' + /PT PLN \(PERSERO\)/.test(detail));
log.push('TOMBOL_ADA=' + (detail.includes('T:Cetak') && detail.includes('T:Teks') && detail.includes('T:Gambar')));

writeFileSync(join(EVID, 'steps.log'), log.join('\n'));
console.log(log.join('\n'));
