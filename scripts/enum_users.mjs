#!/usr/bin/env node
// ============================================================================================
// Enumerasi deterministik daftar pengguna/biller di panel Admin (perangkat nyata).
//
// Latar: LazyColumn hanya me-render item yang terlihat, sehingga pencarian dengan fling cepat
// bisa MELEWATI baris. Skrip ini menggulir satu layar demi satu layar (durasi 1600 ms = tanpa
// momentum) dan mendump setiap layar, lalu mengumpulkan username unik berurutan.
//
// Pemakaian: node scripts/enum_users.mjs [targetUsername]
// Berhenti saat dasar daftar tercapai (2 layar identik berturut-turut).
// ============================================================================================

import { execFileSync } from 'node:child_process'

const ADB =
  process.env.ADB ||
  'C:/Users/Administrator/AppData/Local/Android/Sdk/platform-tools/adb.exe'

const target = process.argv[2] ?? '53511.wildan'
const adb = (args) => execFileSync(ADB, args, { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

function visibleUsernames() {
  adb(['shell', 'uiautomator', 'dump', '--compressed', '/sdcard/enum.xml'])
  const xml = adb(['exec-out', 'cat', '/sdcard/enum.xml'])
  const out = []
  const re = /<node\b([^>]*?)\/?>/g
  let m
  while ((m = re.exec(xml)) !== null) {
    const attrs = m[1]
    const text = (attrs.match(/text="([^"]*)"/) ?? [])[1] ?? ''
    const bounds = (attrs.match(/bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/) ?? []).slice(1).map(Number)
    if (bounds.length === 4 && /^\d{5}\./.test(text.trim())) {
      out.push({ text: text.trim(), y: bounds[1] })
    }
  }
  return out.sort((a, b) => a.y - b.y)
}

const seen = new Set()
const order = []

function absorb(list) {
  let added = 0
  for (const { text } of list) {
    if (!seen.has(text)) {
      seen.add(text)
      order.push(text)
      added++
      console.log(`#${String(order.length).padStart(3, '0')}  ${text}`)
    }
  }
  return added
}

// 1) Kembali ke puncak daftar (fling cepat). Titik mulai WAJIB di dalam area daftar
//    (panel konten x≈473-720, daftar mulai y≈460), bukan di header.
for (let i = 0; i < 40; i++) {
  adb(['shell', 'input', 'swipe', '600', '600', '600', '1450', '120'])
}
await sleep(1500)

let stagnant = 0
for (let step = 1; step <= 140; step++) {
  const list = visibleUsernames()
  const added = absorb(list)
  console.log(`-- langkah ${step}: ${list.length} baris terlihat, ${added} baru, total ${order.length}`)
  if (added === 0) stagnant++
  else stagnant = 0
  if (stagnant >= 2) {
    console.log('DASAR DAFTAR TERCAPAI')
    break
  }
  // Satu layar minus sedikit tumpang tindih; durasi panjang = tanpa momentum (anti-skip).
  adb(['shell', 'input', 'swipe', '600', '1400', '600', '500', '1600'])
  await sleep(600)
}

console.log('\n===== RINGKASAN =====')
console.log(`Total username unik: ${order.length}`)
console.log(order.join('\n'))
console.log(
  seen.has(target)
    ? `\nHASIL: ${target} ADA di daftar (urutan #${order.indexOf(target) + 1})`
    : `\nHASIL: ${target} TIDAK ADA dalam ${order.length} username pertama yang dimuat klien`
)
