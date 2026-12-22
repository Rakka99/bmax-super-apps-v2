#!/usr/bin/env node
// Helper eksplorasi: dump node UI (text/content-desc/bounds) dari perangkat.
// Pemakaian: node scripts/dev_ui_dump.mjs [filter]
import { execFileSync } from 'node:child_process'

const ADB = 'C:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk\\platform-tools\\adb.exe'
const filter = process.argv[2] || ''
const xml = execFileSync(ADB, ['shell', 'uiautomator', 'dump', '/sdcard/ui.xml'], { encoding: 'utf8' })
execFileSync(ADB, ['shell', 'cat', '/sdcard/ui.xml'], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 })
const raw = execFileSync(ADB, ['exec-out', 'cat', '/sdcard/ui.xml'], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 })
for (const m of raw.matchAll(/<node[^>]*>/g)) {
  const s = m[0]
  const g = (n) => ((new RegExp(`${n}="([^"]*)"`)).exec(s) || [, ''])[1]
  const t = g('text')
  const d = g('content-desc')
  const b = g('bounds')
  if (!t && !d) continue
  const line = `${JSON.stringify(t)} | ${JSON.stringify(d)} | ${b}`
  if (!filter || line.toLowerCase().includes(filter.toLowerCase())) console.log(line)
}
