#!/usr/bin/env node
/**
 * E2E di PERANGKAT (adb) untuk perubahan yang diminta biller:
 *
 *  1. Pencarian GLOBAL (semua biller) di menu Info Pelanggan & Tagihan:
 *     - kotak pencarian multi-filter: IDPEL, nama, kode RBM, gardu, tiang, tarif/daya, biller;
 *     - hasil langsung tampil saat diketik (tanpa tombol "Cari");
 *     - tombol filter lama (dropdown RBM, "Filter Lainnya", switch global) sudah tidak ada,
 *       sedangkan filter kategori tagihan + status pembayaran tetap ada;
 *     - jumlah tagihan pada halaman Tagihan saat mencari melebihi jumlah data milik biller
 *       yang login (bukti scope biller dilepas = pencarian global).
 *  2. Halaman CETAK INVOICE memakai judul "STRUK PEMBAYARAN TAGIHAN LISTRIK".
 *
 * Skrip HANYA membaca layar, mengetik di kotak pencarian, dan menyimpan tangkapan layar bukti
 * di evidence/. Tidak ada operasi tulis ke database.
 *
 * Pemakaian: node scripts/e2e_device_search_receipt.mjs
 */
import { execFileSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const ADB = 'C:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk\\platform-tools\\adb.exe';
const PKG = 'id.bmax.smdk';
const ACTIVITY = `${PKG}/com.example.MainActivity`;
const NAV = { dashboard: [97, 1532], pelanggan: [273, 1532], tagihan: [447, 1532], lainnya: [623, 1532] };
const EVIDENCE = 'evidence';
const UI_XML = join(tmpdir(), 'ui_e2e.xml');

const sleep = (ms) => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
const results = [];

const adb = (...args) => execFileSync(ADB, args, { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });

function nodes() {
  try {
    adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml');
    const xml = adb('shell', 'cat', '/sdcard/ui.xml');
    writeFileSync(UI_XML, xml);
    const out = [];
    const re = /<node\b([^>]*)\/?>/g;
    let m;
    while ((m = re.exec(xml)) !== null) {
      const a = m[1];
      const get = (n) => (new RegExp(`${n}="([^"]*)"`).exec(a) || [, ''])[1];
      const b = /bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"/.exec(a);
      out.push({
        text: get('text').replace(/&amp;/g, '&').replace(/&#39;/g, "'"),
        desc: get('content-desc'),
        cls: get('class'),
        bounds: b ? [+b[1], +b[2], +b[3], +b[4]] : null,
      });
    }
    return out;
  } catch {
    return [];
  }
}

const texts = (ns) => ns.filter((n) => n.text).map((n) => n.text);
const has = (ns, needle) => ns.some((n) => n.text === needle || (n.text || '').includes(needle));
const find = (ns, needle) => ns.find((n) => n.text === needle) || ns.find((n) => (n.text || '').includes(needle));
const center = (n) => [Math.floor((n.bounds[0] + n.bounds[2]) / 2), Math.floor((n.bounds[1] + n.bounds[3]) / 2)];

function tapNode(n) {
  const [x, y] = center(n);
  adb('shell', 'input', 'tap', String(x), String(y));
  sleep(1200);
}

function check(ok, label, detail = '') {
  results.push([ok, label]);
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${label}${detail ? `  [${detail}]` : ''}`);
}

function screenshot(name) {
  try {
    mkdirSync(EVIDENCE, { recursive: true });
    const buf = execFileSync(ADB, ['exec-out', 'screencap', '-p'], { maxBuffer: 64 * 1024 * 1024 });
    const file = join(EVIDENCE, name);
    writeFileSync(file, buf);
    console.log(`      bukti layar: ${file}`);
  } catch (e) {
    console.log(`      (gagal menyimpan bukti layar: ${e.message})`);
  }
}

/** Menunggu sampai [pred] benar-benar terpenuhi pada dump layar (animasi/loading sangat umum). */
function waitFor(pred, timeoutMs = 25000, stepMs = 1500) {
  const deadline = Date.now() + timeoutMs;
  let last = [];
  while (Date.now() < deadline) {
    last = nodes();
    const value = pred(last);
    if (value) return { ok: true, nodes: last, value };
    sleep(stepMs);
  }
  return { ok: false, nodes: last, value: null };
}

function searchField(ns) {
  return ns.find((n) => n.cls === 'android.widget.EditText' && n.bounds) ||
    ns.find((n) => (n.text || '').startsWith('Cari ') && n.bounds);
}

function typeQuery(ns, text) {
  const field = searchField(ns);
  if (!field) return false;
  const [x, y] = center(field);
  adb('shell', 'input', 'tap', String(x), String(y));
  sleep(700);
  adb('shell', 'input', 'keyevent', 'KEYCODE_MOVE_END');
  for (let i = 0; i < 40; i++) adb('shell', 'input', 'keyevent', '67');
  sleep(400);
  adb('shell', 'input', 'text', text.replace(/ /g, '%s'));
  sleep(600);
  return true;
}

/** Menutup papan ketik HANYA bila sedang tampil (BACK di IME tidak sampai ke aplikasi). */
function hideKeyboard() {
  try {
    const state = adb('shell', 'dumpsys', 'input_method');
    if (/mInputShown=true/.test(state)) {
      adb('shell', 'input', 'keyevent', '4');
      sleep(900);
    }
  } catch {
    /* biarkan */
  }
}

/** Baris pelanggan pada kartu: "<IDPEL> | <NAMA>". */
const rows = (ns) => texts(ns).filter((t) => /^\d{6,}\s*\|/.test(t));

/** Nilai medan kartu (mis. setelah label "RBM" / "GARDU"): node berisi ":" lalu nilainya. */
function cardValue(ns, label) {
  const all = cardValues(ns, label);
  return all[0] || '';
}

/** SEMUA nilai medan kartu untuk [label] — satu layar memuat beberapa kartu pelanggan. */
function cardValues(ns, label) {
  const out = [];
  for (let i = 0; i < ns.length; i++) {
    if (ns[i].text === label) {
      for (let j = i + 1; j < Math.min(i + 3, ns.length); j++) {
        const t = (ns[j].text || '').trim();
        if (t && t !== ':') { out.push(t); break; }
      }
    }
  }
  return out;
}

/**
 * Pasangan (IDPEL, BILLER) per kartu pelanggan: baris "<IDPEL> | <NAMA>" diikuti medan
 * "WILKER / BILLER". Dipakai membuktikan hasil pencarian memuat pelanggan milik BILLER LAIN.
 */
function cardBillerPairs(ns) {
  const pairs = [];
  let idpel = '';
  for (let i = 0; i < ns.length; i++) {
    const t = (ns[i].text || '').trim();
    if (/^\d{6,}\s*\|/.test(t)) { idpel = t.split('|')[0].trim(); continue; }
    if (t === 'WILKER / BILLER') {
      for (let j = i + 1; j < Math.min(i + 3, ns.length); j++) {
        const v = (ns[j].text || '').trim();
        if (v && v !== ':') { pairs.push({ idpel, biller: v }); break; }
      }
    }
  }
  return pairs;
}

/** Angka "N Inv" pada halaman Tagihan. */
function invoiceCount(ns) {
  const t = texts(ns).find((v) => /^\d[\d.]*\s*Inv$/.test(v.trim()));
  return t ? Number(t.replace(/[^\d]/g, '')) : -1;
}

function main() {
  adb('wait-for-device');
  adb('shell', 'am', 'force-stop', PKG);
  adb('logcat', '-c');
  adb('shell', 'am', 'start', '-n', ACTIVITY);

  let d = waitFor((ns) => has(ns, 'RINGKASAN TAGIHAN PLN'), 30000);
  check(d.ok, 'aplikasi terbuka dan dashboard termuat');

  // Status LUNAS memakai NAMA pelanggan, bukan UUID `billings.customer_id`
  // (kontrak PaidInquiryNameDisplayTest). Diperiksa bila feed "AKTIVITAS TERBARU" terlihat.
  const uuidRe = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
  const feedRows = d.nodes.filter((n) => (n.text || '').startsWith('LUNAS \u2022'));
  if (feedRows.length > 0) {
    const names = [];
    for (const node of feedRows) {
      const idx = d.nodes.indexOf(node);
      for (let j = idx - 1; j >= Math.max(0, idx - 3); j--) {
        const t = (d.nodes[j].text || '').trim();
        if (t && !/^\d{1,2}:\d{2}$/.test(t) && !/^\d{1,2}\s+[A-Za-z]/.test(t)) { names.push(t); break; }
      }
    }
    check(names.length > 0 && !names.some((n) => uuidRe.test(n)),
      'feed LUNAS menampilkan NAMA pelanggan (bukan UUID)', names.slice(0, 2).join(' | '));
  } else {
    console.log('      (feed LUNAS belum terlihat di layar awal — kontrak nama diuji PaidInquiryNameDisplayTest)');
  }

  // ---------------------------- INFO PELANGGAN ----------------------------
  adb('shell', 'input', 'tap', ...NAV.pelanggan.map(String));
  d = waitFor((ns) => has(ns, 'INFO PELANGGAN'), 15000);
  let ns = d.nodes;
  check(d.ok, 'tab Info Pelanggan terbuka');
  check(has(ns, 'Pencarian mencakup semua biller'), 'keterangan cakupan pencarian global tampil');
  check(!has(ns, 'Semua RBM'), 'dropdown RBM lama sudah hilang');
  check(!has(ns, 'Filter Lainnya'), 'tombol Filter Lainnya lama sudah hilang');
  check(!has(ns, 'Pencarian global (semua biller)'), 'switch pencarian global lama sudah hilang');
  check(has(ns, 'Preventif') && has(ns, 'Korektif') && has(ns, 'Irisan'), 'filter kategori tagihan tetap ada');
  check(has(ns, 'Belum Lunas') && has(ns, 'Lunas'), 'filter status pembayaran tetap ada');

  // Nilai nyata dari kartu pertama -> dipakai sebagai kata kunci uji (RBM, gardu, tiang)
  d = waitFor((ns) => rows(ns).length > 0, 20000);
  ns = d.nodes;
  const firstIdpel = (rows(ns)[0] || '').split('|')[0].trim();
  const rbm = cardValue(ns, 'RBM');
  const gardu = cardValue(ns, 'GARDU');
  const tiang = cardValue(ns, 'TIANG');
  // Tanpa kata kunci, daftar = pelanggan milik biller yang login (lihat label cakupan),
  // jadi nilai WILKER / BILLER pada kartu pertama = biller akun ini.
  const ourBiller = cardValue(ns, 'WILKER / BILLER');
  console.log(`      data uji dari kartu: IDPEL=${firstIdpel} RBM=${rbm} GARDU=${gardu} TIANG=${tiang} BILLER=${ourBiller}`);
  check(!!firstIdpel && !!rbm, 'kartu pelanggan menampilkan IDPEL dan kode RBM');

  // 1) IDPEL
  check(typeQuery(ns, firstIdpel.slice(0, 10)), 'ketik IDPEL pada kotak pencarian (tanpa tombol Cari)');
  d = waitFor((ns) => rows(ns).some((r) => r.includes(firstIdpel)), 25000);
  check(d.ok, 'hasil pencarian IDPEL langsung tampil', `${rows(d.nodes).length} baris terlihat`);
  screenshot('e2e_01_cari_idpel.png');

  // 2) Kode RBM (dulu hanya bisa lewat dropdown milik biller sendiri)
  ns = nodes();
  check(typeQuery(ns, rbm), `ketik kode RBM "${rbm}" pada kotak pencarian`);
  d = waitFor((ns) => rows(ns).length > 0, 30000);
  check(d.ok, 'hasil pencarian kode RBM langsung tampil', `${rows(d.nodes).length} baris terlihat`);
  check(cardValue(d.nodes, 'RBM') === rbm, 'kartu hasil cocok dengan kode RBM yang diketik', cardValue(d.nodes, 'RBM'));
  screenshot('e2e_02_cari_rbm.png');

  // 3) Gardu + RBM sekaligus (multi-token AND)
  ns = nodes();
  check(typeQuery(ns, `${gardu} ${rbm}`), `ketik gardu+RBM "${gardu} ${rbm}" (multi-filter AND)`);
  d = waitFor((ns) => rows(ns).length > 0, 30000);
  check(d.ok, 'gabungan dua kata kunci tetap menemukan pelanggan', `${rows(d.nodes).length} baris`);

  // 4) Tarif/daya (mis. "R1/900")
  ns = nodes();
  const tarifDaya = cardValue(ns, 'TARIF / DAYA');
  const tarifQuery = tarifDaya.replace(/\s*VA$/, '').trim();
  if (tarifQuery) {
    check(typeQuery(ns, tarifQuery), `ketik tarif/daya "${tarifQuery}" pada kotak pencarian`);
    d = waitFor((ns) => rows(ns).length > 0, 30000);
    check(d.ok, 'hasil pencarian tarif/daya langsung tampil', `${rows(d.nodes).length} baris`);
  }

  // 4b) BUKTI LINTAS-BILLER: kata kunci umum "R1" harus menemukan pelanggan dari LEBIH DARI
  // SATU biller ketika RPC pencarian global (phase_68) aktif di server. Selama migrasi itu
  // belum dipasang, aplikasi jatuh ke jalur ter-scope dan pemeriksaan ini GAGAL dengan
  // alasan yang jelas (bukan pura-pura lulus).
  ns = nodes();
  check(typeQuery(ns, 'R1'), 'ketik kata kunci umum "R1" pada kotak pencarian');
  d = waitFor((ns) => rows(ns).length > 0, 30000);
  // Label cakupan SETELAH pencarian berjalan: bila RPC gagal, aplikasi menggantinya menjadi
  // "...belum aktif di server...". Pemeriksaan awal (sebelum ada kata kunci) saja tidak cukup
  // karena keadaan "belum pernah dicoba" juga menampilkan label optimistis.
  const scopeAfterSearch = texts(d.nodes).find((t) => /Pencarian/i.test(t)) || '';
  check(
    /Pencarian mencakup semua biller/.test(scopeAfterSearch),
    'label cakupan tetap "semua biller" setelah pencarian (RPC pencarian global benar-benar berjalan)',
    scopeAfterSearch.includes('belum aktif') ? 'label menyebut belum aktif — RPC gagal' : '',
  );
  // Kartu dibaca dari BEBERAPA LAYAR (gulir), bukan hanya layar pertama: hasil diurutkan menurut
  // nama pelanggan, sehingga beberapa kartu teratas bisa saja masih milik biller yang login —
  // pemeriksaan lintas-biller yang hanya melihat layar pertama bisa gagal walau server sudah
  // mengembalikan banyak biller (atau sebaliknya, tampak lulus tanpa alasan).
  hideKeyboard(); // papan ketik bisa menutupi daftar sehingga gerakan gulir tidak sampai ke daftar
  const collected = [];
  const seenIdpel = new Set();
  let prevSeen = -1;
  let stagnant = 0;
  for (let i = 0; i < 10; i++) {
    const snap = i === 0 ? d.nodes : nodes();
    collected.push(...cardBillerPairs(snap));
    for (const t of texts(snap)) {
      const m = /^(\d{6,})\s*\|/.exec(t.trim());
      if (m) seenIdpel.add(m[1]);
    }
    // Berhenti hanya setelah DUA guliran berturut-turut tanpa kartu baru: satu guliran bisa saja
    // belum menggeser daftar (animasi/papan ketik), sehingga satu henti terlalu dini.
    stagnant = seenIdpel.size === prevSeen ? stagnant + 1 : 0;
    if (stagnant >= 2) break;
    prevSeen = seenIdpel.size;
    adb('shell', 'input', 'swipe', '360', '1150', '360', '350', '400');
    sleep(2500);
  }
  // Kembalikan tampilan ke atas agar kotak pencarian terlihat lagi untuk langkah berikutnya.
  for (let i = 0; i < 12; i++) {
    adb('shell', 'input', 'swipe', '360', '350', '360', '1150', '250');
    sleep(500);
  }
  const pairs = collected;
  const billers = [...new Set(pairs.map((p) => p.biller).filter(Boolean))];
  const crossBiller = pairs.find((p) => p.biller && ourBiller && p.biller !== ourBiller) || null;
  check(
    billers.length >= 2,
    'hasil pencarian memuat pelanggan dari \u22652 biller berbeda (pencarian global aktif)',
    billers.length ? `biller: ${billers.slice(0, 3).join(' / ')} (dari ${pairs.length} kartu)` : 'label WILKER / BILLER tidak terbaca di kartu',
  );
  if (crossBiller) console.log(`      pelanggan biller lain untuk uji Tagihan: ${crossBiller.idpel} (${crossBiller.biller})`);
  screenshot('e2e_02b_cari_lintas_biller.png');

  // 5) Kata kunci yang pasti tidak ada -> hasil kosong (bukan data karangan)
  ns = nodes();
  check(typeQuery(ns, 'ZZQQXX'), 'ketik kata kunci yang tidak ada');
  d = waitFor((ns) => has(ns, 'Tidak ada pelanggan ditemukan'), 25000);
  check(d.ok, 'kata kunci tanpa hasil menampilkan keadaan kosong, bukan baris karangan');

  // ---------------------------- TAGIHAN ----------------------------
  ns = nodes();
  hideKeyboard();
  adb('shell', 'input', 'tap', ...NAV.tagihan.map(String));
  d = waitFor((ns) => has(ns, 'Daftar tagihan periode aktif') && invoiceCount(ns) >= 0, 25000);
  ns = d.nodes;
  const scopedCount = invoiceCount(ns);
  check(d.ok, 'tab Tagihan terbuka dan jumlah tagihan tampil', `tanpa kata kunci: ${scopedCount} Inv`);
  check(has(ns, 'Cari No. Invoice'), 'kotak pencarian multi-filter Tagihan tampil');
  check(!has(ns, 'Semua RBM'), 'dropdown RBM lama di Tagihan sudah hilang');
  check(!has(ns, 'Filter Lainnya'), 'tombol Filter Lainnya lama di Tagihan sudah hilang');
  check(has(ns, 'Preventif') && has(ns, 'Belum Lunas'), 'filter kategori + status Tagihan tetap ada');
  screenshot('e2e_03_tagihan_tanpa_kata_kunci.png');

  // Bukti scope dilepas pada Tagihan: cari tagihan milik pelanggan BILLER LAIN yang ditemukan
  // lewat pencarian global di Info Pelanggan (variabel crossBiller dari langkah 4b).
  // Jumlah "N Inv" TIDAK dipakai sebagai bukti karena RPC membatasi jumlah pelanggan
  // per pencarian, sehingga hasil bisa lebih kecil daripada total ter-scope.
  if (crossBiller && crossBiller.idpel) {
    check(typeQuery(ns, crossBiller.idpel), `ketik IDPEL pelanggan biller lain (${crossBiller.biller}) pada kotak pencarian Tagihan`);
    hideKeyboard();
    d = waitFor((ns) => !!(find(ns, 'Buka Tagihan') || find(ns, 'CETAK ULANG STRUK')) || has(ns, 'Tidak ada tagihan ditemukan untuk filter ini'), 40000, 2000);
    const crossRow = find(d.nodes, 'Buka Tagihan') || find(d.nodes, 'CETAK ULANG STRUK');
    check(!!crossRow, 'tagihan pelanggan biller lain tampil di Tagihan (scope biller dilepas)',
      crossRow ? `IDPEL ${crossBiller.idpel} • biller ${crossBiller.biller}` : 'server tidak mengembalikan baris untuk IDPEL lintas-biller');
  } else {
    check(false, 'tagihan pelanggan biller lain tampil di Tagihan (scope biller dilepas)',
      `hasil pencarian di Info Pelanggan belum memuat biller lain (biller akun ini: ${ourBiller}) — ` +
      'periksa migrasi phase_68 + perbaikan phase_69 di server lalu ulangi E2E');
  }
  screenshot('e2e_04_tagihan_global.png');

  // ---------------------------- CETAK INVOICE ----------------------------
  ns = nodes();
  check(typeQuery(ns, firstIdpel.slice(0, 10)), 'ketik IDPEL pada kotak pencarian Tagihan');
  hideKeyboard();
  d = waitFor((ns) => !!(find(ns, 'Buka Tagihan') || find(ns, 'CETAK ULANG STRUK')), 40000);
  check(d.ok, 'baris tagihan hasil pencarian muncul');
  const row = find(d.nodes, 'Buka Tagihan') || find(d.nodes, 'CETAK ULANG STRUK');
  if (row) tapNode(row);
  d = waitFor((ns) => has(ns, 'STRUK PEMBAYARAN TAGIHAN LISTRIK') || has(ns, 'CETAK INVOICE'), 30000);
  check(d.ok, 'halaman CETAK INVOICE terbuka dari baris tagihan');
  ns = d.nodes;
  check(has(ns, 'STRUK PEMBAYARAN TAGIHAN LISTRIK'), 'judul halaman = STRUK PEMBAYARAN TAGIHAN LISTRIK');
  check(!has(ns, 'REKENING TAGIHAN LISTRIK'), 'judul lama REKENING TAGIHAN LISTRIK tidak dipakai lagi');
  check(has(ns, 'INFORMASI PELANGGAN'), 'informasi pelanggan tetap tampil di halaman cetak');
  // Dokumen struk dirender sebagai GAMBAR (bitmap InvoiceRenderer); baris ADMIN BANK &
  // TOTAL BAYAR ada di kartu RINGKASAN di bawah dokumen, jadi layar digulir dulu agar
  // node teksnya terbaca. Isi gambar dokumen diuji ReceiptStrukLayoutTest/ReceiptTextContractTest.
  // Area gulir layar ini hanya y≈173-1250 (di bawahnya kartu tombol CETAK/GAMBAR/PDF),
  // jadi gulir dilakukan DI DALAM area itu. Diulang sampai baris ringkasan terbaca.
  let summaryVisible = false;
  for (let i = 0; i < 6 && !summaryVisible; i++) {
    adb('shell', 'input', 'swipe', '360', '1150', '360', '300', '500');
    sleep(1100);
    summaryVisible = has(nodes(), 'ADMIN BANK') && has(nodes(), 'TOTAL BAYAR');
  }
  check(summaryVisible, 'ringkasan ADMIN BANK & TOTAL BAYAR tampil di halaman cetak invoice',
    summaryVisible ? 'baris ringkasan terbaca setelah gulir' : 'baris ringkasan tidak ditemukan setelah 6 gulir');
  screenshot('e2e_05_cetak_invoice.png');

  // ---------------------------- CRASH ----------------------------
  let crash = '';
  try {
    crash = adb('logcat', '-d', '-b', 'crash');
  } catch {
    crash = '';
  }
  const fatal = crash.split('\n').filter((l) => l.includes(PKG));
  check(fatal.length === 0, 'tidak ada crash aplikasi selama alur E2E', fatal.slice(0, 1).join(' ').slice(0, 120));

  const failed = results.filter(([ok]) => !ok).map(([, label]) => label);
  console.log('\n=== RINGKASAN ===');
  console.log(`${results.length - failed.length}/${results.length} pemeriksaan lulus`);
  failed.forEach((label) => console.log(`  GAGAL: ${label}`));
  process.exit(failed.length === 0 ? 0 : 1);
}

try {
  main();
} catch (e) {
  console.error('ERROR', e.message);
  process.exit(1);
}
