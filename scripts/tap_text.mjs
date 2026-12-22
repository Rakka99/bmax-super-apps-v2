#!/usr/bin/env node
/** Helper: tap node by text regex on device. */
import { execFileSync } from 'node:child_process';
const ADB = 'C:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk\\platform-tools\\adb.exe';
const [,, pattern, waitMs] = process.argv;
const xml = execFileSync(ADB, ['shell', 'cat', '/sdcard/ui.xml'], { encoding: 'utf8', maxBuffer: 64e6 });
const re = /<node\b([^>]*)\/?>/g; let m; const out = [];
while ((m = re.exec(xml)) !== null) {
  const a = m[1]; const get = n => (new RegExp(`${n}="([^"]*)"`).exec(a) || [, ''])[1];
  const b = /bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"/.exec(a);
  out.push({ text: (get('text') + get('content-desc')).replace(/&amp;/g, '&').replace(/&#10;/g, '\n').replace(/&apos;/g, "'"), bounds: b ? [+b[1], +b[2], +b[3], +b[4]] : null });
}
const rx = new RegExp(pattern, 'i');
const n = out.find(o => rx.test(o.text) && o.bounds && o.bounds[2] - o.bounds[0] < 900 && o.bounds[3] - o.bounds[1] < 900 && o.bounds[1] > 250);
if (!n) { console.error('NO_MATCH'); process.exit(2); }
const [x, y] = [Math.round((n.bounds[0] + n.bounds[2]) / 2), Math.round((n.bounds[1] + n.bounds[3]) / 2)];
execFileSync(ADB, ['shell', 'input', 'tap', String(x), String(y)]);
console.log(`TAP ${x},${y} on "${n.text.slice(0, 40)}"`);
setTimeout(() => {}, Number(waitMs || 1500));
