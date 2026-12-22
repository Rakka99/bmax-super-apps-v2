#!/usr/bin/env node
// ============================================================================================
// Driver ADB kecil untuk E2E di perangkat nyata (tanpa dependensi npm).
//
// Perintah:
//   node scripts/adb_ui.mjs dump [filterRegex]      tampilkan node UI (text/contentDesc/bounds)
//   node scripts/adb_ui.mjs tap "Teks Tombol"       tap node yang text/contentDesc-nya persis
//   node scripts/adb_ui.mjs tap~ "regex"            tap node pertama yang cocok regex
//   node scripts/adb_ui.mjs tapxy 540 1200          tap koordinat
//   node scripts/adb_ui.mjs type "teks"             ketik teks (spasi -> %s)
//   node scripts/adb_ui.mjs key 66                 kirim keyevent (66=ENTER, 4=BACK)
//   node scripts/adb_ui.mjs scroll 0 -600           swipe (x y delta)
//   node scripts/adb_ui.mjs shot out.png            screenshot ke berkas
//   node scripts/adb_ui.mjs wait~ "regex" [ms]      tunggu sampai teks muncul
//   node scripts/adb_ui.mjs has~ "regex"            exit 0 bila ada, 1 bila tidak
//   node scripts/adb_ui.mjs current                 activity yang sedang tampil
//   node scripts/adb_ui.mjs log [tag] [n]           n baris logcat terakhir (default BMAX-ADMIN)
//
// Semua mode baca/tulis hanyalah pembungkus `adb`; tidak ada state tersembunyi.
// ============================================================================================

import { execFileSync } from 'node:child_process'
import { writeFileSync } from 'node:fs'

const ADB =
  process.env.ADB ||
  'C:/Users/Administrator/AppData/Local/Android/Sdk/platform-tools/adb.exe'

const adb = (args, opts = {}) =>
  execFileSync(ADB, args, { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024, ...opts })

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

/** Dump hierarki UI lalu kembalikan daftar node {text, desc, cls, bounds, clickable}. */
function dumpNodes() {
  const remote = '/sdcard/bmax_ui.xml'
  // Kompresi mempercepat dump; fallback ke dump biasa bila perangkat menolak.
  try {
    adb(['shell', 'uiautomator', 'dump', '--compressed', remote])
  } catch {
    adb(['shell', 'uiautomator', 'dump', remote])
  }
  const xml = adb(['exec-out', 'cat', remote])
  const nodes = []
  const re = /<node\b([^>]*?)\/?>/g
  let m
  while ((m = re.exec(xml)) !== null) {
    const attrs = m[1]
    const attr = (name) => {
      const am = attrs.match(new RegExp(`${name}="([^"]*)"`))
      return am ? am[1].replace(/&quot;/g, '"').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>') : ''
    }
    const bounds = attr('bounds')
    const bm = bounds.match(/\[(\d+),(\d+)\]\[(\d+),(\d+)\]/)
    if (!bm) continue
    const [x1, y1, x2, y2] = bm.slice(1).map(Number)
    nodes.push({
      text: attr('text'),
      desc: attr('content-desc'),
      cls: attr('class'),
      clickable: attr('clickable') === 'true',
      x1,
      y1,
      x2,
      y2,
      cx: Math.round((x1 + x2) / 2),
      cy: Math.round((y1 + y2) / 2),
      raw: attrs,
    })
  }
  return nodes
}

const label = (n) => (n.text && n.text.trim()) || (n.desc && n.desc.trim()) || ''

const visible = (n) => n.x2 - n.x1 > 1 && n.y2 - n.y1 > 1

/** Tap node terbaik untuk sebuah teks: node berlabel dulu, lalu induk clickable terdekat. */
async function tapLabel(nodes, predicate, description) {
  const matches = nodes.filter((n) => visible(n) && predicate(n))
  if (!matches.length) {
    console.error(`TIDAK DITEMUKAN: ${description}`)
    process.exit(2)
  }
  const target = matches[0]
  const clickable = nodes.find(
    (n) =>
      n.clickable &&
      visible(n) &&
      n.x1 <= target.cx &&
      n.x2 >= target.cx &&
      n.y1 <= target.cy &&
      n.y2 >= target.cy
  )
  const x = clickable ? Math.round((clickable.x1 + clickable.x2) / 2) : target.cx
  const y = clickable ? Math.round((clickable.y1 + clickable.y2) / 2) : target.cy
  console.log(`TAP "${label(target) || description}" @ ${x},${y}`)
  adb(['shell', 'input', 'tap', String(x), String(y)])
  await sleep(1200)
}

/**
 * Tap tombol "Reset Password" MILIK SATU BARIS tertentu (§8: akun target harus tepat).
 * Baris dicari dari node username yang persis sama, lalu tombol Reset Password pertama yang
 * berada DI BAWAH username itu (dalam kartu yang sama) dipakai. Mencegah salah baris pada
 * daftar yang memuat beberapa tombol Reset Password sekaligus (mis. 53511.wildan vs wildani).
 */
async function resetTapFor(username) {
  const nodes = dumpNodes()
  const userNode = nodes.find((n) => visible(n) && n.text.trim() === username)
  if (!userNode) {
    console.error(`TIDAK DITEMUKAN: baris ${username} tidak terlihat di layar`)
    process.exit(2)
  }
  const buttons = nodes
    .filter((n) => visible(n) && label(n) === 'Reset Password')
    .map((n) => ({ n, dy: n.cy - userNode.cy }))
    .filter((b) => b.dy > 0)
    .sort((a, b) => a.dy - b.dy)
  if (!buttons.length) {
    console.error(`TIDAK DITEMUKAN: tombol Reset Password untuk ${username}`)
    process.exit(2)
  }
  const btn = buttons[0]
  if (btn.dy > 500) {
    console.error(`JARAK TERLALU JAUH (${btn.dy}px): tombol mungkin milik baris lain — dibatalkan`)
    process.exit(3)
  }
  const clickable = nodes.find(
    (n) =>
      n.clickable &&
      visible(n) &&
      n.x1 <= btn.n.cx && n.x2 >= btn.n.cx && n.y1 <= btn.n.cy && n.y2 >= btn.n.cy
  )
  const x = clickable ? Math.round((clickable.x1 + clickable.x2) / 2) : btn.n.cx
  const y = clickable ? Math.round((clickable.y1 + clickable.y2) / 2) : btn.n.cy
  console.log(`TAP Reset Password untuk ${username} @ ${x},${y} (offset ${btn.dy}px dari baris)`)
  adb(['shell', 'input', 'tap', String(x), String(y)])
  await sleep(1500)
}

/** Gulir turun perlahan sampai username target terlihat (anti-skip, maks [maxSteps]). */
async function scrollUntilUser(username, maxSteps) {
  for (let i = 1; i <= maxSteps; i++) {
    const nodes = dumpNodes()
    if (nodes.some((n) => visible(n) && n.text.trim() === username)) {
      console.log(`OK: ${username} terlihat setelah ${i} langkah`)
      return
    }
    adb(['shell', 'input', 'swipe', '600', '1400', '600', '560', '1500'])
    await sleep(500)
  }
  console.error(`TIMEOUT: ${username} tidak ditemukan setelah ${maxSteps} langkah`)
  process.exit(1)
}

const [, , cmd, ...rest] = process.argv

switch (cmd) {
  case 'dump': {
    const filter = rest[0] ? new RegExp(rest[0], 'i') : null
    for (const n of dumpNodes()) {
      const l = label(n)
      if (!l && !n.clickable) continue
      if (filter && !(filter.test(l) || filter.test(n.desc) || filter.test(n.raw))) continue
      console.log(
        `${n.clickable ? '*' : ' '} [${n.x1},${n.y1}][${n.x2},${n.y2}] ${n.cls.split('.').pop()} :: ${l}`
      )
    }
    break
  }
  case 'tap': {
    const wanted = rest.join(' ')
    await tapLabel(dumpNodes(), (n) => label(n).toLowerCase() === wanted.toLowerCase(), wanted)
    break
  }
  case 'tap~': {
    const re = new RegExp(rest.join(' '), 'i')
    await tapLabel(dumpNodes(), (n) => re.test(label(n)), rest.join(' '))
    break
  }
  case 'tapxy': {
    const [x, y] = rest
    console.log(`TAP @ ${x},${y}`)
    adb(['shell', 'input', 'tap', x, y])
    await sleep(1000)
    break
  }
  case 'type': {
    const text = rest.join(' ').replace(/ /g, '%s')
    adb(['shell', 'input', 'text', text])
    await sleep(500)
    break
  }
  case 'key': {
    adb(['shell', 'input', 'keyevent', rest[0]])
    await sleep(800)
    break
  }
  case 'scroll': {
    const [x, y, dy] = rest
    // swipe dari (x,y) ke (x, y+dy)
    adb(['shell', 'input', 'swipe', x, y, x, String(Number(y) + Number(dy)), '400'])
    await sleep(1200)
    break
  }
  case 'shot': {
    const out = rest[0] ?? 'shot.png'
    const buf = adb(['exec-out', 'screencap', '-p'], { encoding: 'buffer' })
    writeFileSync(out, buf)
    console.log(`SCREENSHOT ${out} (${buf.length} bytes)`)
    break
  }
  case 'wait~': {
    const re = new RegExp(rest[0], 'i')
    const timeout = Number(rest[1] ?? 20000)
    const started = Date.now()
    for (;;) {
      if (dumpNodes().some((n) => re.test(label(n)))) {
        console.log('OK: ditemukan')
        break
      }
      if (Date.now() - started > timeout) {
        console.error('TIMEOUT menunggu: ' + rest[0])
        process.exit(1)
      }
      await sleep(1500)
    }
    break
  }
  case 'has~': {
    const re = new RegExp(rest[0], 'i')
    const hit = dumpNodes().find((n) => re.test(label(n)))
    console.log(hit ? `ADA: ${label(hit)}` : 'TIDAK ADA')
    process.exit(hit ? 0 : 1)
  }
  case 'reset-tap': {
    await resetTapFor(rest[0] ?? '')
    break
  }
  case 'scroll-to': {
    await scrollUntilUser(rest[0] ?? '', Number(rest[1] ?? 60))
    break
  }
  case 'current': {
    const out = adb(['shell', 'dumpsys', 'activity', 'activities'])
    const line = out.split('\n').find((l) => l.includes('topResumedActivity'))
    console.log(line?.trim() ?? '(tidak diketahui)')
    break
  }
  case 'log': {
    const tag = rest[0] ?? 'BMAX-ADMIN'
    const n = rest[1] ?? '80'
    const out = adb(['logcat', '-d', '-t', String(n), '-s', `${tag}:V`])
    console.log(out.trim())
    break
  }
  default:
    console.log(
      'Perintah: dump [filter] | tap "teks" | tap~ "regex" | reset-tap USER | scroll-to USER [n] | ' +
        'tapxy x y | type "teks" | key N | scroll x y dy | shot file.png | wait~ "regex" [ms] | ' +
        'has~ "regex" | current | log [tag] [n]'
    )
    process.exit(1)
}
