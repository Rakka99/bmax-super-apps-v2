#!/usr/bin/env node
/**
 * E2E sesi hidup di PERANGKAT (adb) untuk APK RELEASE v2.3.2 (code 8).
 * Read-only: hanya tap/tipe, dump UI, screenshot, simpan bukti.
 * Pemakaian: node scripts/e2e_release_session_20261028.mjs
 */
import { execFileSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const ADB = 'C:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk\\platform-tools\\adb.exe';
const PKG = 'id.bmax.smdk';
const EVID = 'evidence/uia_2026-10-28_release_session';
mkdirSync(EVID, { recursive: true });

const sleep = (ms) => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
const log = [];

const adb = (...a) => execFileSync(ADB, a, { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });

function nodes() {
  try {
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
        clickable: get('clickable') === 'true',
        bounds: b ? [+b[1], +b[2], +b[3], +b[4]] : null,
      });
    }
    return out;
  } catch { return []; }
}

const texts = () => nodes().filter(n => (n.text || n.desc)).map(n => `${n.text ? 'T:' + n.text : ''}${n.desc ? ' D:' + n.desc : ''}`).filter(Boolean);

function tap(x, y) { adb('shell', 'input', 'tap', String(x), String(y)); sleep(1800); }
function center(b) { return [Math.round((b[0] + b[2]) / 2), Math.round((b[1] + b[3]) / 2)]; }

function tapNode(pred, label) {
  const n = nodes().find(pred);
  if (n && n.bounds) {
    const [x, y] = center(n.bounds);
    adb('shell', 'input', 'tap', String(x), String(y));
    sleep(2200);
    log.push(`TAP ${label} @${x},${y} -> OK`);
    return true;
  }
  log.push(`TAP ${label} -> NODE TIDAK ADA`);
  return false;
}

function shot(name) {
  const p = `${EVID}/${name}.png`;
  try { adb('shell', 'screencap', '-p', '/sdcard/shot.png'); adb('pull', '/sdcard/shot.png', p); log.push(`SCREEN ${name} -> ${p}`); } catch (e) { log.push(`SCREEN ${name} GAGAL`); }
}

function dump(name) { shot(`${name}_screen`); writeFileSync(join(EVID, `${name}.txt`), texts().join('\n')); }

// === 1. Dashboard (biller) sudah terbuka ===
log.push('=== TAB DASHBOARD (biller) ===');
dump('01_dashboard_biller');

// === 2. Tagihan ===
log.push('=== TAB TAGIHAN ===');
tap(447, 1532);
sleep(2500);
dump('02_tagihan');
// filter Lunas/Belum ada? cari node teks
const t2 = texts();
log.push('LUNAS_FILTER_ADA=' + (t2.some(t => /Lunas/.test(t))));
log.push('BELUM_FILTER_ADA=' + (t2.some(t => /Belum\s*Lunas|Belum Bayar/.test(t))));

// === 3. Pelanggan ===
log.push('=== TAB PELANGGAN ===');
tap(273, 1532);
sleep(2500);
dump('03_pelanggan');

// === 4. Lainnya (menu admin bila ada) ===
log.push('=== TAB LAINNYA ===');
tap(623, 1532);
sleep(2500);
dump('04_lainnya');

writeFileSync(join(EVID, 'steps.log'), log.join('\n'));
console.log(log.join('\n'));
