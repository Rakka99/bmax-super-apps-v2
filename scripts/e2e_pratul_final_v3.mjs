#!/usr/bin/env node
/** Verifikasi akhir PRATUL v3: detail → kartu → pratinjau + share teks. */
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
const texts = () => nodes().map(n => n.text.trim()).filter(Boolean);
const report = (name) => {
  const t = texts(); writeFileSync(`${EV}/${name}.txt`, t.join(' | '));
  const j = t.join(' | ');
  console.log(`[${name}]`);
  console.log('KARTU=' + (j.includes('Informasi Tagihan Listrik') ? 'OK' : 'MISS'));
  console.log('TITLE=' + (j.match(/PEMBERITAHUAN[^|]*/) || ['?'])[0].slice(0, 80));
  console.log('PRA_TUL_LABEL=' + (j.includes('(PRA-TUL)') ? 'MASIH ADA' : 'SUDAH HILANG'));
  console.log('DUP_BLOCK=' + (j.match(/NO REF/g) || []).length);
  console.log('STATUS=' + (j.match(/Belum jatuh tempo[^|]*(\|[^|]*)?/) || ['?'])[0].slice(0, 90));
};

tap(n => n.text.trim() === 'Preventif', 'filter Preventif'); sleep(3200);
tap(n => /^535111193129/.test(n.text.trim()) && n.bounds[1] > 400, 'kartu PRATUL'); sleep(4500);
adb('shell', 'input', 'swipe', '360', '1450', '360', '500', '400'); sleep(2200);
report('15_pratul_final_v3');

if (tap(n => n.text.trim() === 'Teks', 'Teks')) {
  sleep(4000);
  adb('shell', 'screencap', '-p', '/sdcard/shot.png');
  adb('pull', '/sdcard/shot.png', `${EV}/16_share_teks_pratul_final.png`);
  const sheet = texts();
  const js = sheet.join(' | ');
  console.log('SHARE_TEKS_JUDUL=' + (js.includes('PEMBERITAHUAN TAGIHAN REKENING LISTRIK') ? 'OK' : 'CEK'));
  console.log('SHARE_TEKS_RP=' + ((js.match(/Rp[\. ]126\.383/g) || []).join(',')));
  console.log('SHARE_TEKS_TANPA_LABEL=' + (!js.includes('(PRA-TUL)') ? 'OK' : 'MASIH'));
  writeFileSync(`${EV}/16_share_teks_pratul_final_dump.txt`, sheet.join(' | '));
}
