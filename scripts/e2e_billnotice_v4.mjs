#!/usr/bin/env node
/** Verifikasi PRATUL/TUL v4:
 * 1) PETUGAS & ALAMAT hilang dari struk (PRATUL + TUL)
 * 2) PRATUL penutup = KETERLAMBATAN PEMBAYARAN AKAN DIKENAKAN SANKSI PEMUTUSAN
 * 3) "(belum jatuh tempo)" hilang; tanggal jatuh tempo format 20-10-2026
 * 4) Edit dokumen: TAMBAH DENDA → DENDA & TOTAL ikut berubah, ADMIN BANK terisi
 *      (dokumen saja — tidak mengubah data tagihan)
 * 5) Bagikan teks memuat tanggal dd-MM-yyyy dan tanpa Petugas/Alamat
 */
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
function tap(pred, label) {
  const n = nodes().find(pred);
  if (!n || !n.bounds) { console.log('MISS ' + label); return false; }
  const [x, y] = [Math.round((n.bounds[0] + n.bounds[2]) / 2), Math.round((n.bounds[1] + n.bounds[3]) / 2)];
  adb('shell', 'input', 'tap', String(x), String(y));
  console.log(`TAP ${label} @${x},${y}`);
  return true;
}
const texts = () => nodes().map(n => n.text.trim()).filter(Boolean);
const dump = (name) => {
  const t = texts(); writeFileSync(`${EV}/${name}.txt`, t.join('\n')); return t.join(' | ');
};
const shot = (name) => {
  adb('shell', 'screencap', '-p', '/sdcard/shot.png');
  adb('pull', '/sdcard/shot.png', `${EV}/${name}.png`);
};

// --- Luncurkan aplikasi (sesi aktif dipertahankan) ---
adb('shell', 'monkey', '-p', PKG, '-c', 'android.intent.category.LAUNCHER', '1');
sleep(9000);
let j = dump('01_dashboard');
if (!j.includes('Dashboard')) {
  console.log('INFO: belum di dashboard, dump:\n' + texts().slice(0, 10).join('|'));
}
// Tab Pelanggan
tap(n => n.text.trim() === 'Pelanggan' && n.bounds[1] > 1500, 'tab Pelanggan'); sleep(4500);
// Filter Preventif → kartu PRATUL
tap(n => n.text.trim() === 'Preventif', 'filter Preventif'); sleep(3200);
tap(n => /^535111193129/.test(n.text.trim()) && n.bounds[1] > 400, 'kartu PRATUL'); sleep(5000);
adb('shell', 'input', 'swipe', '360', '1450', '360', '500', '400'); sleep(2200);
adb('shell', 'input', 'swipe', '360', '1450', '360', '900', '400'); sleep(2000);
j = dump('02_pratul');
console.log('[PRATUL]');
console.log('PETUGAS_ABSEN=' + (!j.includes('PETUGAS') ? 'OK' : 'MASIH'));
console.log('ALAMAT_ABSEN=' + (!j.includes('ALAMAT') || j.includes('Alamat Pelanggan') || j.includes('ALAMAT:') ? '(selection)' : 'OK'));
console.log('SANKSI=' + (j.replace(/\|/g, ' ').includes('SANKSI') || j.replace(/\|/g, ' ').includes('PEMUTUSAN') ? 'OK' : 'MISS'));
console.log('BELUM_JATUH_TEMPO=' + (j.includes('(belum jatuh tempo') ? 'MASIH' : 'OK'));
console.log('TANGGAL_DDMMYYYY=' + (j.replace(/\|/g, ' ').includes('20-10-2026') ? 'OK' : (j.includes('2026-10-20') ? 'FORMAT LAMA' : 'MISS')));
console.log('TAIMBANG=' + ((j.match(/TAMBAH DENDA/) ? 'EDIT_ROW_OK' : 'MISS')));
console.log('ADMIN_INPUT=' + ((j.match(/ADMIN BANK/g) || []).length + 'x'));
shot('03_pratul');

// --- Edit dokumen: tambah denda 3000 ---
let okRow = tap(n => /TAMBAH DENDA/.test(n.text.trim()) && n.bounds && n.bounds[3] - n.bounds[1] < 200, 'row TAMBAH DENDA');
// Ugh: baris label kecil — coba field di kanannya (OutlinedTextField berbounds besar).
if (!okRow) okRow = tap(n => /TAMBAH DENDA/.test(n.text.trim()), 'row TAMBAH DENDA (fallback)');
sleep(1500);
adb('shell', 'input', 'text', '3000'); sleep(1500);
screenshotKeyboardDismiss: adb('shell', 'input', 'keyevent', '66'); sleep(1200);
// Scroll balik ke pratinjau
adb('shell', 'input', 'swipe', '360', '1200', '360', '700', '400'); sleep(1800);
j = dump('04_pratul_denda_soup');
console.log('[PRATUL SETELAH TAMBAH DENDA 3000]');
console.log('DENDA_BARU=' + (j.replace(/\|/g, ' ').includes('3.000') ? 'OK' : 'MISS'));
console.log('TOTAL_BARU=' + (j.replace(/\|/g, ' ').includes('129.383') ? 'OK' : 'MISS'));
shot('05_pratul_denda');

// --- Bagikan teks: cek tanggal + tanpa Petugas/Alamat ---
adb('shell', 'input', 'swipe', '360', '900', '360', '1500', '400'); sleep(1800);
if (tap(n => n.text.trim() === 'Teks', 'Teks')) {
  sleep(4000);
  shot('06_share_teks');
  const sheet = texts();
  const js = sheet.join(' | ');
  console.log('[SHARE TEKS]');
  console.log('SHARE_TANGGAL=' + (js.includes('20-10-2026') ? 'OK' : 'MISS/' + (js.match(/tanggal[^|]{0,24}/) || ['?'])[0]));
  console.log('SHARE_PETUGAS=' + (js.includes('Petugas') ? 'MASIH' : 'OK'));
  writeFileSync(`${EV}/06_share_teks_dump.txt`, sheet.join(' | '));
  adb('shell', 'input', 'keyevent', '4'); sleep(2000);
}

// --- Balik ke detail: kembali ke daftar → Korektif → TUL ---
adb('shell', 'input', 'keyevent', '4'); sleep(2000);
tap(n => n.text.trim() === 'Korektif', 'filter Korektif'); sleep(3200);
tap(n => /^535111196070/.test(n.text.trim()) && n.bounds[1] > 400, 'kartu TUL'); sleep(5000);
adb('shell', 'input', 'swipe', '360', '1450', '360', '500', '400'); sleep(2200);
j = dump('07_tul');
console.log('[TUL]');
console.log('TITLE_TUL=' + (j.replace(/\|/g, ' ').includes('PEMBERITAHUAN PEMUTUSAN SEMENTARA') ? 'OK' : 'MISS'));
console.log('TUL_PETUGAS=' + (j.includes('PETUGAS') ? 'MASIH' : 'OK'));
console.log('TUL_TANGGAL=' + (j.replace(/\|/g, ' ').includes('20-10-2026') ? 'OK' : 'MISS'));
console.log('TUL_DENDA_WAJIB=' + ((j.replace(/\|/g, ' ').match(/DENDA[^|]*/) || ['MISS'])[0]));
shot('08_tul');

// --- Cek crash ---
const log = adb('logcat', '-d', '-t', '400', '-s', 'AndroidRuntime:E');
console.log('CRASH=' + (log.includes('FATAL EXCEPTION') ? 'ADA: ' + log.split('FATAL EXCEPTION')[1].slice(0, 400) : 'TIDAK'));
