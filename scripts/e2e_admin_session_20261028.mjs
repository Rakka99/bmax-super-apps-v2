#!/usr/bin/env node
/**
 * E2E sesi ADMIN di PERANGKAT (adb), APK RELEASE v2.3.2 (code 8). Read-only.
 * Nav selalu berbasis bounds elemen yang di-dump (tidak koord. mentah).
 * Pemakaian: node scripts/e2e_admin_session_20261028.mjs
 */
import { execFileSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const ADB = 'C:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk\\platform-tools\\adb.exe';
const EVID = 'evidence/uia_2026-10-28_release_session';
mkdirSync(EVID, { recursive: true });

const sleep = (ms) => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
const log = ['=== E2E ADMIN SESSION (release 2.3.2) ==='];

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

function tapNode(pred, label) {
  const n = nodes().find(pred);
  if (n && n.bounds) {
    const [x, y] = center(n.bounds);
    adb('shell', 'input', 'tap', String(x), String(y));
    sleep(2600);
    log.push(`TAP ${label} @${x},${y} OK`);
    return true;
  }
  log.push(`TAP ${label} TIDAK DITEMUKAN`);
  return false;
}

function shot(name) {
  try {
    adb('shell', 'screencap', '-p', '/sdcard/shot.png');
    adb('pull', '/sdcard/shot.png', `${EVID}/${name}.png`);
  } catch { log.push(`SCREEN ${name} GAGAL`); }
}

function cap(name) {
  shot(`${name}_screen`);
  writeFileSync(join(EVID, `${name}.txt`), texts().join('\n'));
  log.push(`CAP ${name}`);
}

// 05: dashboard admin (saat ini)
cap('05_dashboard_admin');

// 06: Monitoring — tab pertama monitoring
if (tapNode(n => n.desc === 'Monitoring' || n.text === 'Monitoring', 'Monitoring(nav)')) {
  sleep(1200);
  cap('06_monitoring_1');
}

// Daftar teks halaman monitoring pertama untuk mencari tab berikutnya
const m1 = texts();
log.push('MONITORING_TXT=' + m1.join(' | '));

// Coba tab - tab di area monitoring: cari teks pendek yang bisa klik di header (kategori chip)
// Ambil semua node yang text>=2..20 dan clickable-ish; tap yang belum pernah: enumerasi manual di bawah
writeFileSync(join(EVID, 'steps_admin.log'), log.join('\n'));
console.log(log.join('\n'));
