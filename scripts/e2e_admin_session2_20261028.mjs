#!/usr/bin/env node
/**
 * E2E ADMIN lanjutan: sweep tab bottom-nav & menu Lainnya. Read-only.
 */
import { execFileSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const ADB = 'C:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk\\platform-tools\\adb.exe';
const EVID = 'evidence/uia_2026-10-28_release_session';
mkdirSync(EVID, { recursive: true });
const sleep = (ms) => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
const log = ['=== E2E ADMIN LANJUT ==='];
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

function tapDesc(desc, wait = 2600) {
  const n = nodes().find(n => n.desc === desc && n.bounds);
  if (!n) { log.push(`SKIP desc=${desc} (tidak ada)`); return false; }
  const [x, y] = center(n.bounds);
  adb('shell', 'input', 'tap', String(x), String(y));
  sleep(wait);
  log.push(`TAP D:${desc} @${x},${y} OK`);
  return true;
}
function tapText(preds, label, wait = 2600) {
  const n = nodes().find(n => n.bounds && preds.some(p => (n.text || '').includes(p)) && (n.bounds[3] - n.bounds[1]) < 300);
  if (!n) { log.push(`SKIP ${label} (tidak ada)`); return false; }
  const [x, y] = center(n.bounds);
  adb('shell', 'input', 'tap', String(x), String(y));
  sleep(wait);
  log.push(`TAP T:${label} @${x},${y} OK`);
  return true;
}

function cap(name) {
  try { adb('shell', 'screencap', '-p', '/sdcard/shot.png'); adb('pull', '/sdcard/shot.png', `${EVID}/${name}.png`); } catch { log.push(`SCREEN ${name} GAGAL`); }
  writeFileSync(join(EVID, `${name}.txt`), texts().join('\n'));
  log.push(`CAP ${name}`);
}

// --- NAV BUILD 1: bottom nav sekarang = Lainnya(index 4) ---
// posisi umum: 5 tab pada y~1533: x ≈ 72, 216, 361, 505, 649
// TAP Lainnya via desc
tapDesc('Lainnya', 3000);
cap('07_lainnya_admin');

// --- PELANGGAN (admin) ---
tapDesc('Pelanggan', 3000);
cap('08_pelanggan_admin');

// --- TAGIHAN (admin) ---
tapDesc('Tagihan', 3000);
cap('09_tagihan_admin');

// --- DASHBOARD (kembali) ---
tapDesc('Dashboard', 3000);
cap('10_dashboard_admin_kembali');

// --- Lainnya: daftar menu admin (dump saja, tidak tap luar) ---
tapDesc('Lainnya', 3000);
const lain = texts();
log.push('LAINNYA_ADMIN=' + lain.join(' | '));
writeFileSync(join(EVID, 'steps_admin2.log'), log.join('\n'));
console.log(log.join('\n'));
