#!/usr/bin/env node
/** Verifikasi edit dokumen v4b: TAMBAH DENDA 3000 → DENDA Rp. 3.000, TOTAL Rp. 129.383. */
import { execFileSync } from 'node:child_process';
import { writeFileSync } from 'node:fs';
const ADB = 'C:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk\\platform-tools\\adb.exe';
const EV = 'evidence/uia_2026-10-29_billnotice_v4';
const sleep = (ms) => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
const adb = (...a) => execFileSync(ADB, a, { encoding: 'utf8', maxBuffer: 96e6 });
const PKG = 'id.bmax.smdk';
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
const texts = () => nodes().map(n => n.text.trim()).filter(Boolean);
function find(pred) {
  return nodes().find(pred);
}
function tapAt(x, y, label) {
  adb('shell', 'input', 'tap', String(x), String(y));
  console.log(`TAP ${label} @${x},${y}`);
}
const dump = (name) => {
  const t = texts(); writeFileSync(`${EV}/${name}.txt`, t.join('\n')); return t.join(' | ');
};
const shot = (name) => {
  adb('shell', 'screencap', '-p', '/sdcard/shot.png');
  adb('pull', '/sdcard/shot.png', `${EV}/${name}.png`);
};

// App sudah terbuka di halaman detail pelanggan PRATUL (upsil 535111193129).
let j = dump('08_v4b_start');
console.log('START_HAS_EDITS=' + (j.includes('TAMBAH DENDA') ? 'OK' : 'MISS'));

// Cari baris "TAMBAH DENDA" lalu tap field (sisi kanan, x≈300).
const row = find(n => /TAMBAH DENDA/.test(n.text.trim()) && n.bounds);
if (row) {
  const [x1, y1, x2, y2] = row.bounds;
  tapAt(Math.max(x2 + 60, 300), Math.round((y1 + y2) / 2), 'field TAMBAH DENDA (kanan label)');
  sleep(1600);
  adb('shell', 'input', 'text', '3000'); sleep(1600);
  adb('shell', 'input', 'keyevent', '66'); sleep(1400); // Enter → tutup IME
  const after = dump('09_v4b_typed');
  console.log('TYPED_VALUE=' + (after.includes('3000') ? 'OK' : 'MISS'));
} else {
  console.log('MISS row TAMBAH DENDA');
}

// Scroll naik sedikit agar pratinjau DENDA/TOTAL terlihat lalu dump.
adb('shell', 'input', 'swipe', '360', '1150', '360', '750', '400'); sleep(1800);
j = dump('10_v4b_preview');
console.log('[SETelah TAMBAH DENDA 3000]');
console.log('DENDA_3000=' + (j.replace(/\|/g, ' ').includes('DENDA       : Rp. 3.000') ? 'OK' : 'MISS'));
console.log('TOTAL_129383=' + (j.replace(/\|/g, ' ').includes('Rp. 129.383') ? 'OK' : 'MISS'));
shot('11_v4b_preview');
