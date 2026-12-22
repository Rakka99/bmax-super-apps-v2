#!/usr/bin/env node
/** Share TUL as image: single clean flow, no extra backs, capture sheet. Read-only taps. */
import { execFileSync } from 'node:child_process';
import { writeFileSync } from 'node:fs';
const ADB = 'C:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk\\platform-tools\\adb.exe';
const EV = 'evidence/uia_2026-10-28_billnotice';
const sleep = (ms) => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
const adb = (...a) => execFileSync(ADB, a, { encoding: 'utf8', maxBuffer: 96e6 });
function nodes() {
  adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml');
  const xml = adb('shell', 'cat', '/sdcard/ui.xml');
  const out = []; const re = /<node\b([^>]*)\/?>/g; let m;
  while ((m = re.exec(xml)) !== null) {
    const a = m[1]; const get = n => (new RegExp(`${n}="([^"]*)"`).exec(a) || [, ''])[1];
    const b = /bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"/.exec(a);
    out.push({ text: (get('text') + ' ' + get('content-desc')).replace(/&amp;/g, '&'), bounds: b ? [+b[1], +b[2], +b[3], +b[4]] : null });
  }
  return out;
}
function tap(pred, label) {
  const n = nodes().find(pred);
  if (!n || !n.bounds) { console.log('MISS ' + label); return false; }
  const [x, y] = [Math.round((n.bounds[0] + n.bounds[2]) / 2), Math.round((n.bounds[1] + n.bounds[3]) / 2)];
  adb('shell', 'input', 'tap', String(x), String(y));
  console.log(`TAP ${label} @${x},${y}`);
  return true;
}
const show = (name) => { writeFileSync(EV + '/' + name + '.txt', nodes().map(n => n.text.trim()).filter(Boolean).join(' | ')); };

adb('shell', 'am', 'force-stop', 'id.bmax.smdk'); sleep(900);
adb('shell', 'monkey', '-p', 'id.bmax.smdk', '-c', 'android.intent.category.LAUNCHER', '1'); sleep(9000);
tap(n => n.text.trim() === 'Pelanggan' && n.bounds[1] > 1400, 'nav');
sleep(4000);
tap(n => n.text.trim() === 'Korektif', 'filter'); sleep(3500);
tap(n => /^535111196070/.test(n.text.trim()) && n.bounds[1] > 400, 'card AAD'); sleep(4500);
adb('shell', 'input', 'swipe', '360', '1450', '360', '500', '400'); sleep(2200);
show('11_naving_ke_gambar');
if (tap(n => n.text.trim() === 'Gambar', 'Gambar')) {
  sleep(4000);
  adb('shell', 'screencap', '-p', '/sdcard/shot.png');
  adb('pull', '/sdcard/shot.png', `${EV}/11_share_tul_sheet.png`);
  show('11_share_tul_sheet');
}
