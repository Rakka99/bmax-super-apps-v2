#!/usr/bin/env node
/** E2E: Dashboard -> kartu Profil teks 'Profil' -> Panel Admin. Read-only. */
import { execFileSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const ADB = 'C:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk\\platform-tools\\adb.exe';
const EVID = 'evidence/uia_2026-10-28_release_session';
mkdirSync(EVID, { recursive: true });
const sleep = (ms) => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
const log = ['=== E2E PANEL ADMIN v2 ==='];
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

// buka Dashboard dulu
tapWhere(n => n.desc === 'Dashboard', 'nav Dashboard', 2500);
// kartu profil: node dengan teks persis 'Profil' di area atas
tapWhere(n => (n.text || n.desc) === 'Profil' && n.bounds[1] < 700, 'kartu Profil', 3000);
cap('11_profil_admin');
const prof = texts();
log.push('PROFIL=' + prof.join(' | '));
// Panel Admin
const found = tapWhere(n => (n.text || '') === 'Panel Admin' || (n.text || '').startsWith('Panel Admin'), 'Panel Admin', 3500);
if (!found) {
  // fallback: cari di node mana pun termasuk teks partikel
  tapWhere(n => (n.text || '').includes('Admin Control'), 'Admin Control Center', 3500);
}
cap('12_adminpanel_0');
log.push('PANEL0=' + texts().join(' | '));
writeFileSync(join(EVID, 'steps_adminpanel.log'), log.join('\n'));
console.log(log.join('\n'));
