#!/usr/bin/env node
/**
 * E2E DI PERANGKAT — DENDA & TOTAL INVOICE (spec denda §9).
 *
 * Alur yang diuji persis seperti yang dipakai biller:
 *   Dashboard → tab Tagihan → cari IDPEL → "Buka Tagihan" → layar CETAK INVOICE
 *   (CETAK / GAMBAR / PDF / BAGIKAN KE WHATSAPP) → RINGKASAN TAGIHAN.
 *
 * Yang dibuktikan:
 *   1. DENDA tampil sebesar nilai tersimpan backend (bukan Rp 0).
 *   2. TOTAL BAYAR = RP TAG PLN + ADMIN BANK + DENDA (setiap komponen sekali).
 *   3. Tombol GAMBAR dan PDF membuka alur berbagi tanpa crash (model dokumen sama).
 *
 * Hanya MEMBACA layar dan mengetik pencarian; tidak ada operasi tulis ke database.
 * Pemakaian: node scripts/e2e_device_denda_invoice.mjs [idpel]
 */
import { execFileSync } from 'node:child_process'
import { mkdirSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const ADB = 'C:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk\\platform-tools\\adb.exe'
const PKG = 'id.bmax.smdk'
const IDPEL = process.argv[2] || '535111196540' // EMUS — kasus audit 27.578 + 3.000 = 30.578
const EXPECT = {
  rptag: 'Rp 27.578,00',
  denda: 'Rp 3.000,00',
  total: 'Rp 30.578,00'
}
const EVIDENCE = 'evidence'

const sleep = (ms) => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms)
const results = []
const adb = (...args) => execFileSync(ADB, args, { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 })

function nodes() {
  try {
    adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml')
    const xml = adb('exec-out', 'cat', '/sdcard/ui.xml')
    writeFileSync(join(tmpdir(), 'denda_ui.xml'), xml)
    const out = []
    for (const m of xml.matchAll(/<node[^>]*>/g)) {
      const s = m[0]
      const get = (n) => ((new RegExp(`${n}="([^"]*)"`)).exec(s) || [, ''])[1]
      const b = /bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"/.exec(s)
      out.push({
        text: get('text').replace(/&amp;/g, '&').replace(/&#39;/g, "'"),
        desc: get('content-desc'),
        cls: get('class'),
        bounds: b ? [+b[1], +b[2], +b[3], +b[4]] : null
      })
    }
    return out
  } catch {
    return []
  }
}

const has = (ns, needle) => ns.some((n) => n.text === needle || (n.text || '').includes(needle))
const find = (ns, needle) => ns.find((n) => n.text === needle) || ns.find((n) => (n.text || '').includes(needle))
const center = (n) => [Math.floor((n.bounds[0] + n.bounds[2]) / 2), Math.floor((n.bounds[1] + n.bounds[3]) / 2)]

function tapNode(n) {
  const [x, y] = center(n)
  adb('shell', 'input', 'tap', String(x), String(y))
  sleep(1300)
}

function check(ok, label, detail = '') {
  results.push([ok, label])
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${label}${detail ? `  [${detail}]` : ''}`)
}

function shot(name) {
  try {
    mkdirSync(EVIDENCE, { recursive: true })
    const buf = execFileSync(ADB, ['exec-out', 'screencap', '-p'], { maxBuffer: 64 * 1024 * 1024 })
    const file = join(EVIDENCE, name)
    writeFileSync(file, buf)
    console.log(`      bukti layar: ${file}`)
  } catch (e) {
    console.log(`      (gagal menyimpan bukti layar: ${e.message})`)
  }
}

function waitFor(pred, timeoutMs = 30000, stepMs = 1500) {
  const deadline = Date.now() + timeoutMs
  let last = []
  while (Date.now() < deadline) {
    last = nodes()
    const value = pred(last)
    if (value) return { ok: true, nodes: last, value }
    sleep(stepMs)
  }
  return { ok: false, nodes: last, value: null }
}

/** Nilai di kanan label pada baris yang sama (label & nilai adalah node terpisah). */
function valueFor(ns, label) {
  const l = ns.find((n) => n.text === label && n.bounds)
  if (!l) return null
  const cy = (l.bounds[1] + l.bounds[3]) / 2
  const candidates = ns.filter((n) => {
    if (!n.bounds || !n.text || n === l) return false
    const c = (n.bounds[1] + n.bounds[3]) / 2
    return Math.abs(c - cy) <= 14 && n.bounds[0] > l.bounds[2]
  })
  return candidates.sort((a, b) => a.bounds[0] - b.bounds[0])[0]?.text ?? null
}

function searchField(ns) {
  // HANYA kotak pencarian di bagian atas daftar (y < 320). EditText lain di layar
  // (mis. TAMBAH DENDA / ADMIN BANK di layar invoice) tidak boleh menerima query.
  return ns.find((n) => n.cls === 'android.widget.EditText' && n.bounds && n.bounds[1] < 320)
}

function typeQuery(ns, text) {
  // Bersihkan lewat tombol Clear bila ada, lalu backspace sebagai cadangan.
  const clearBtn = ns.find((n) => n.desc === 'Clear' && n.bounds)
  if (clearBtn) tapNode(clearBtn)
  const field = searchField(nodes()) || searchField(ns)
  if (!field) return false
  const [x, y] = center(field)
  adb('shell', 'input', 'tap', String(x), String(y))
  sleep(700)
  adb('shell', 'input', 'keyevent', 'KEYCODE_MOVE_END')
  for (let i = 0; i < 60; i++) adb('shell', 'input', 'keyevent', '67')
  sleep(500)
  if ((searchField(nodes())?.text ?? '') !== '') return false
  for (let attempt = 0; attempt < 3; attempt++) {
    adb('shell', 'input', 'text', text)
    sleep(900)
    const current = searchField(nodes())?.text ?? ''
    if (current === text) return true
    // Karakter nyasar dari IME: bersihkan dan ulangi.
    adb('shell', 'input', 'keyevent', 'KEYCODE_MOVE_END')
    for (let i = 0; i < 40; i++) adb('shell', 'input', 'keyevent', '67')
    sleep(400)
  }
  return false
}

// ---------------------------------------------------------------------------------
// 1) Buka aplikasi & tab Tagihan (mulai dari proses bersih agar layar deterministik)
// ---------------------------------------------------------------------------------
adb('shell', 'am', 'force-stop', PKG)
sleep(1000)
adb('shell', 'monkey', '-p', PKG, '-c', 'android.intent.category.LAUNCHER', '1')
let dash = waitFor((ns) => has(ns, 'Total Pelanggan') || has(ns, 'RINGKASAN TAGIHAN PLN'), 45000)
if (!dash.ok) {
  // Layar bisa saja mewarisi backstack lama: mundur sampai dashboard terlihat.
  for (let i = 0; i < 3 && !dash.ok; i++) {
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    sleep(1500)
    dash = waitFor((ns) => has(ns, 'Total Pelanggan'), 8000)
  }
}
check(dash.ok, 'Aplikasi terbuka (dashboard termuat)')

// Bottom navigation selalu berada di y > 1400 (720x1604); hindari judul/kartu "Tagihan" lain.
const tagihanTab = dash.nodes.find(
  (n) => n.text === 'Tagihan' && n.bounds && n.bounds[1] > 1400
) || find(dash.nodes, 'Tagihan')
if (tagihanTab?.bounds) tapNode(tagihanTab)
const list = waitFor((ns) => has(ns, 'Daftar tagihan periode aktif'), 25000)
check(list.ok, 'Tab Tagihan terbuka')

// ---------------------------------------------------------------------------------
// 2) Cari IDPEL EMUS → buka tagihan
// ---------------------------------------------------------------------------------
check(typeQuery(list.nodes, IDPEL), 'Kotak pencarian tagihan terisi', IDPEL)
const found = waitFor(
  (ns) => has(ns, IDPEL) && has(ns, 'Buka Tagihan') && !has(ns, 'Tidak ada tagihan ditemukan'),
  30000
)
check(found.ok, 'Baris tagihan EMUS ditemukan')

// Header "Total Rp" ringkasan harus sama dengan kartu (bukan total_amount polos tanpa denda).
const headerTotal = found.nodes.find((n) => n.text && n.text.startsWith('Total Rp'))?.text ?? null
check(
  headerTotal === 'Total Rp 30.578',
  'Header ringkasan "Total Rp" ikut memuat denda (30.578)',
  String(headerTotal)
)

// Daftar bisa selesai render sesudah dump: ambil ulang koordinat tepat sebelum tap.
function tapOpen() {
  const fresh = nodes()
  const btn = fresh.filter((n) => n.text === 'Buka Tagihan' && n.bounds)
    .sort((a, b) => a.bounds[1] - b.bounds[1])[0]
  if (btn) tapNode(btn)
  return Boolean(btn)
}
let preview = { ok: false, nodes: [] }
for (let attempt = 0; attempt < 2 && !preview.ok; attempt++) {
  tapOpen()
  sleep(1500)
  preview = waitFor((ns) => has(ns, 'CETAK INVOICE'), 20000)
}
check(preview.ok, 'Layar CETAK INVOICE terbuka')

// ---------------------------------------------------------------------------------
// 3) Verifikasi rincian (setelah menggulir ke RINGKASAN TAGIHAN)
// ---------------------------------------------------------------------------------
if (!has(preview.nodes, 'TOTAL BAYAR')) {
  adb('shell', 'input', 'swipe', '360', '1100', '360', '350', '350')
  sleep(1500)
}
const sum = waitFor((ns) => has(ns, 'RINGKASAN TAGIHAN') && has(ns, 'TOTAL BAYAR'), 20000)
const ns = sum.ok ? sum.nodes : nodes()

const rptag = valueFor(ns, 'RP TAG PLN')
const denda = valueFor(ns, 'DENDA')
const total = valueFor(ns, 'TOTAL BAYAR')
console.log(`      layar: RP TAG PLN=${rptag} | DENDA=${denda} | TOTAL BAYAR=${total}`)

check(rptag === EXPECT.rptag, 'RP TAG PLN sesuai billing (27.578)', String(rptag))
check(denda === EXPECT.denda, 'DENDA tampil 3.000 (dulu Rp 0)', String(denda))
check(total === EXPECT.total, 'TOTAL BAYAR 30.578 = RPTAG + DENDA', String(total))
shot('denda_e2e_ringkasan_emus.png')

// Tombol output wajib ada di layar yang sama (satu model dokumen).
check(has(ns, 'CETAK') || has(ns, 'GAMBAR'), 'Tombol CETAK/GAMBAR tersedia')
check(has(ns, 'PDF'), 'Tombol PDF tersedia')
check(has(ns, 'BAGIKAN KE WHATSAPP'), 'Tombol BAGIKAN KE WHATSAPP tersedia')

// ---------------------------------------------------------------------------------
// 4) Alur GAMBAR & PDF: harus membuka pemilih berbagi (bukan crash)
// ---------------------------------------------------------------------------------
function tryShare(label, expectedChooserText) {
  const ns2 = nodes()
  const btn = ns2.find((n) => n.text === label && n.bounds)
  if (!btn) return check(false, `Tombol ${label} tidak ditemukan`)
  tapNode(btn)
  const chooser = waitFor(
    (n) => has(n, expectedChooserText) || has(n, 'Bagikan') || has(n, 'Share'),
    15000
  )
  check(chooser.ok, `Alur ${label} membuka pemilih berbagi`)
  adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
  sleep(1200)
}

tryShare('PDF', 'PDF')
tryShare('GAMBAR', 'Gambar')

// ---------------------------------------------------------------------------------
// 5) Ringkasan
// ---------------------------------------------------------------------------------
const passed = results.filter(([ok]) => ok).length
console.log(`\nHASIL: ${passed}/${results.length} PASS`)
process.exit(results.every(([ok]) => ok) ? 0 : 1)
