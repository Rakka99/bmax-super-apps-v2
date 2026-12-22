#!/usr/bin/env node
/**
 * audit_apk_secrets.mjs — audit berkas APK/AAB untuk kebocoran kredensial.
 *
 * Prinsip utama: SKRIP INI TIDAK PERNAH MENCETAK NILAI RAHASIA.
 * Yang dicetak hanya: nama kunci, status ada/tidak, jumlah kemunculan, lokasi
 * berkas, dan sidik jari (sha256 8 karakter pertama) supaya dua pemeriksaan bisa
 * dibandingkan tanpa menyingkap isinya.
 *
 * Dua lapis pemeriksaan:
 *   1. Pencarian eksak — apakah nilai kredensial build (dari .env, local.properties,
 *      secrets.properties, atau environment) benar-benar masuk ke dalam paket.
 *      Inilah bukti langsung "kunci ini ikut terbundel".
 *   2. Pola generik — token/kunci yang tidak terdaftar di sumber build (service_role,
 *      private key, kunci cloud pihak ketiga, URL DB berpassword, dsb) supaya
 *      kredensial yang tidak diketahui asalnya pun tertangkap.
 *
 * Pemakaian:
 *   node scripts/audit_apk_secrets.mjs dist/app.apk [--workdir /tmp/audit] [--json out.json]
 *
 * Kode keluar: 0 = tidak ada temuan CRITICAL, 1 = ada CRITICAL, 2 = gagal jalan.
 */

import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

// ── Klasifikasi ───────────────────────────────────────────────────────────────
const CRITICAL = 'CRITICAL';
const HIGH = 'HIGH';
const INFO = 'INFO';

// Kunci yang MEMANG publik menurut desain dan wajar ada di APK. Tetap dilaporkan
// (INFO) supaya terlihat, tapi tidak dianggap kebocoran.
const PUBLIC_BY_DESIGN = new Set([
  'SUPABASE_URL',
  'SUPABASE_ANON_KEY',
  'SUPABASE_PUBLISHABLE_KEY',
  'MAPS_API_KEY',
  'GOOGLE_MAPS_API_KEY',
]);

// Nama kunci yang, kalau NILAINYA ada di dalam paket, berarti kegagalan serius.
const PRIVILEGED_NAMES = [
  'SUPABASE_SERVICE_ROLE_KEY',
  'SUPABASE_SERVICE_KEY',
  'SUPABASE_SECRET_KEY',
  'SUPABASE_DB_URL',
  'SUPABASE_DB_PASSWORD',
  'DATABASE_URL',
  'SMARTBILLER_STORE_PASSWORD',
  'SMARTBILLER_KEY_PASSWORD',
  'STORE_PASSWORD',
  'KEY_PASSWORD',
  'KEYSTORE_PATH',
  'SMARTBILLER_STORE_FILE',
  'FIREBASE_APPCHECK_DEBUG_TOKEN',
  'BMAX_TEST_BEARER',
];

const SECRET_NAME_RE = /(PASSWORD|SECRET|TOKEN|_KEY|APIKEY|API_KEY|PRIVATE|CREDENTIAL|BEARER|SERVICE_ROLE|DB_URL|CONNECTION_STRING)/i;
const IGNORABLE_NAMES = new Set(['SDK_DIR', 'STOREFILE_ABSOLUTE_PATH', 'SMARTBILLER_KEY_ALIAS', 'BMAX_AUTH_DOMAIN']);

// ── Pola generik ──────────────────────────────────────────────────────────────
const GENERIC_PATTERNS = [
  { id: 'private-key-pem', sev: CRITICAL, re: /-----BEGIN [A-Z ]{0,24}PRIVATE KEY-----/g, note: 'Blok private key PEM' },
  { id: 'supabase-secret-key', sev: CRITICAL, re: /\bsb_secret_[A-Za-z0-9_-]{10,}/g, note: 'Kunci rahasia Supabase gaya baru' },
  { id: 'service-role-literal', sev: CRITICAL, re: /service_role/gi, note: 'Literal service_role (kunci privileged Supabase)' },
  { id: 'service-role-jwt', sev: CRITICAL, re: /"role"\s*:\s*"service_role"/g, note: 'Payload JWT dengan role service_role' },
  { id: 'aws-access-key', sev: CRITICAL, re: /\bAKIA[0-9A-Z]{16}\b/g, note: 'AWS access key id' },
  { id: 'github-token', sev: CRITICAL, re: /\b(?:ghp|gho|ghu|ghs)_[A-Za-z0-9]{36}\b|\bgithub_pat_[A-Za-z0-9_]{20,}\b/g, note: 'Token GitHub' },
  { id: 'slack-token', sev: CRITICAL, re: /\bxox[abprs]-[A-Za-z0-9-]{10,}/g, note: 'Token Slack' },
  { id: 'stripe-live-secret', sev: CRITICAL, re: /\b(?:sk|rk)_live_[A-Za-z0-9]{16,}/g, note: 'Kunci rahasia Stripe live' },
  { id: 'anthropic-key', sev: CRITICAL, re: /\bsk-ant-[A-Za-z0-9_-]{20,}/g, note: 'Kunci Anthropic' },
  { id: 'openai-key', sev: HIGH, re: /\bsk-[A-Za-z0-9]{40,}\b/g, note: 'Kunci bergaya OpenAI (perlu konfirmasi)' },
  { id: 'db-url-with-password', sev: CRITICAL, re: /(?:postgres(?:ql)?|mysql|mongodb(?:\+srv)?):\/\/[^\s"'<>\\)]{2,}:[^\s"'<>\\)@]{3,}@/g, note: 'URL koneksi DB yang memuat password' },
  { id: 'jwt', sev: null, re: /\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}/g, note: 'Token JWT' },
  { id: 'google-api-key', sev: null, re: /\bAIza[0-9A-Za-z_-]{35}\b/g, note: 'Google API key' },
  { id: 'supabase-url', sev: null, re: /https:\/\/[a-z0-9]{16,}\.supabase\.co/g, note: 'URL proyek Supabase' },
  { id: 'appcheck-debug-provider', sev: HIGH, re: /DebugAppCheckProvider|FIREBASE_APPCHECK_DEBUG_TOKEN|com\.google\.firebase\.appcheck\.debug/g, note: 'Provider App Check mode debug ikut terkirim di paket release' },
  { id: 'keystore-material', sev: HIGH, re: /\.(?:jks|keystore|p12|pfx)\b/gi, note: 'Rujukan berkas keystore' },
];

const SENSITIVE_FILE_RE = /\.(?:jks|keystore|p12|pfx|pem|key|env)$|(?:^|\/)\.env|secrets?\.properties$|credentials\.json$/i;

//
// Aturan redaksi: yang tidak pernah ditulis ke keluaran (layar maupun berkas bukti)
// adalah NILAI KREDENSIAL — kunci, token, sandi, dan URL yang memuat sandi.
// Identifier yang memang publik dan dikirim setiap klien dalam bentuk terbuka
// (URL proyek Supabase, nama paket, host) boleh muncul karena tidak ada rahasia di dalamnya.
const REDACT_SAMPLE = new Set([
  'jwt', 'google-api-key', 'db-url-with-password', 'private-key-pem', 'aws-access-key',
  'github-token', 'slack-token', 'stripe-live-secret', 'anthropic-key', 'openai-key', 'supabase-secret-key',
]);
const isRedacted = (pattern) => REDACT_SAMPLE.has(pattern);

// ── Utilitas ──────────────────────────────────────────────────────────────────
const sha8 = (s) => createHash('sha256').update(s).digest('hex').slice(0, 8);
const redact = (name, value) => `${name}[len=${value.length} fp=${sha8(value)}]`;

function parseProperties(file) {
  const out = new Map();
  if (!fs.existsSync(file)) return out;
  for (const raw of fs.readFileSync(file, 'utf8').split(/\r?\n/)) {
    const line = raw.trim();
    if (!line || line.startsWith('#') || line.startsWith('!')) continue;
    const eq = line.indexOf('=');
    if (eq === -1) continue;
    const k = line.slice(0, eq).trim();
    const v = line.slice(eq + 1).trim().replace(/^["']|["']$/g, '');
    if (k && v) out.set(k, v);
  }
  return out;
}

function walk(dir) {
  const files = [];
  const stack = [dir];
  while (stack.length) {
    const cur = stack.pop();
    for (const entry of fs.readdirSync(cur, { withFileTypes: true })) {
      const p = path.join(cur, entry.name);
      if (entry.isDirectory()) stack.push(p);
      else if (entry.isFile()) files.push(p);
    }
  }
  return files;
}

/**
 * Cari kemunculan byte eksak pada buffer, dalam penyandian UTF-8 DAN UTF-16LE.
 * Keduanya wajib dihitung: string pool di AndroidManifest.xml biner disimpan UTF-16,
 * sedangkan dex menyimpan MUTF-8/ASCII. Menghitung satu penyandian saja menghasilkan
 * negatif palsu — kunci terbundel tapi dilaporkan "tidak ada".
 */
function countOccurrences(buf, needle) {
  const encodings = [];
  let count = 0;
  const utf8 = Buffer.from(needle, 'utf8');
  const utf16 = Buffer.from(needle, 'utf16le');
  if (utf8.length >= 4 && utf8.indexOf(0) === -1) {
    let idx = 0;
    while ((idx = buf.indexOf(utf8, idx)) !== -1) { count += 1; idx += utf8.length; }
    if (count > 0) encodings.push('utf8');
  }
  if (utf16.length >= 8) {
    let utf16Count = 0;
    let idx = 0;
    while ((idx = buf.indexOf(utf16, idx)) !== -1) { utf16Count += 1; idx += utf16.length; }
    if (utf16Count > 0) { count += utf16Count; encodings.push('utf16le'); }
  }
  return { count, encodings };
}

/** Ambil string printable yang kelihatan dari buffer biner (dex/arsc sangat cocok). */
function extractStrings(buf, minLen = 6) {
  const out = [];
  const text = buf.toString('latin1');
  const re = /[\x20-\x7E]{6,}/g;
  let m;
  while ((m = re.exec(text)) !== null) if (m[0].length >= minLen) out.push(m[0]);
  // runtun UTF-16LE (karakter ASCII ganjil-genap dengan byte nol)
  const re16 = /(?:[\x20-\x7E]\x00){6,}/g;
  while ((m = re16.exec(text)) !== null) {
    const s = Buffer.from(m[0], 'latin1').toString('utf16le');
    if (s.length >= minLen && /^[\x20-\x7E]+$/.test(s)) out.push(s);
  }
  return out;
}

function decodeJwt(token) {
  try {
    const [h, p] = token.split('.');
    const dec = (s) => JSON.parse(Buffer.from(s.replace(/-/g, '+').replace(/_/g, '/'), 'base64').toString('utf8'));
    const header = dec(h);
    const payload = dec(p);
    return {
      role: payload.role ?? '(tidak ada claim role)',
      ref: payload.ref ?? '(tidak ada claim ref)',
      iss: payload.iss ?? '-',
      exp: payload.exp ? new Date(payload.exp * 1000).toISOString() : '-',
      alg: header.alg ?? '-',
      typ: header.typ ?? '-',
    };
  } catch {
    return null;
  }
}

// ── Program utama ─────────────────────────────────────────────────────────────
function main() {
  const args = process.argv.slice(2);
  const apk = args.find((a) => !a.startsWith('--'));
  const argOf = (flag) => { const i = args.indexOf(flag); return i === -1 ? null : args[i + 1]; };
  if (!apk || !fs.existsSync(apk)) {
    console.error('Pemakaian: node scripts/audit_apk_secrets.mjs <file.apk> [--workdir DIR] [--json OUT.json]');
    process.exit(2);
  }
  const root = process.cwd();
  const workdir = argOf('--workdir') ?? fs.mkdtempSync(path.join(os.tmpdir(), 'apk-audit-'));
  const jsonOut = argOf('--json');

  // 1. Kredensial yang dipakai saat build
  const sources = ['.env', 'local.properties', 'secrets.properties', 'secrets.defaults.properties'];
  const known = [];
  for (const rel of sources) {
    const abs = path.join(root, rel);
    for (const [name, value] of parseProperties(abs)) {
      known.push({ name, value, origin: rel });
    }
  }
  const envNames = [...PRIVILEGED_NAMES, 'SUPABASE_URL', 'SUPABASE_ANON_KEY', 'SUPABASE_PUBLISHABLE_KEY', 'MAPS_API_KEY'];
  for (const name of envNames) {
    const v = process.env[name];
    if (v && v.trim().length >= 6) known.push({ name, value: v.trim(), origin: 'environment' });
  }
  // dedupe per nama: nilai terpanjang menang — kecuali nama ada di .env/local.properties,
  // yang memang sumber kanonik. Nilai identik di banyak berkas hanya dihitung sekali.
  const knownByName = new Map();
  for (const k of known) {
    const prev = knownByName.get(k.name);
    if (!prev || k.value.length > prev.value.length) knownByName.set(k.name, k);
  }

  // 2. Bongkar paket
  fs.rmSync(workdir, { recursive: true, force: true });
  fs.mkdirSync(workdir, { recursive: true });
  execFileSync('unzip', ['-qq', '-o', path.resolve(apk), '-d', workdir], { stdio: 'inherit' });
  const files = walk(workdir);

  // Kunci peta dinormalkan ke '/' supaya pencocokan pola berkas (mis. res/...) bekerja
  // sama di Windows maupun POSIX.
  const bytesOf = new Map();
  for (const f of files) bytesOf.set(path.relative(workdir, f).split(path.sep).join('/'), fs.readFileSync(f));

  // 3. Lapis 1 — pencarian eksak nilai kredensial build
  const exact = new Map(); // name -> {name, origin, expectedPublic, hits: [{file, count, encodings}]}
  for (const [name, info] of knownByName) {
    const hits = [];
    for (const [rel, buf] of bytesOf) {
      const { count, encodings } = countOccurrences(buf, info.value);
      if (count > 0) hits.push({ file: rel, count, encodings });
    }
    exact.set(name, { ...info, expectedPublic: PUBLIC_BY_DESIGN.has(name), hits });
  }

  // 4. Lapis 2 — pola generik atas string yang terekstrak
  const findings = [];
  for (const [rel, buf] of bytesOf) {
    const isText = /\.(?:xml|properties|json|txt|html|js|css|kt|java)$/i.test(rel);
    const strings = extractStrings(buf).filter((s) => s.length < 4096);
    for (const pat of GENERIC_PATTERNS) {
      const seen = new Set();
      for (const s of strings) {
        pat.re.lastIndex = 0;
        let m;
        while ((m = pat.re.exec(s)) !== null) {
          const match = m[0];
          if (match.length < 8) continue;
          const key = `${pat.id}|${sha8(match)}`;
          if (seen.has(key)) continue;
          seen.add(key);
          findings.push({ pattern: pat.id, severity: pat.sev, note: pat.note, file: rel, sample: match, textFile: isText });
        }
      }
    }
  }

  // 5. Klasifikasi JWT & Google key
  const jwtFindings = findings.filter((f) => f.pattern === 'jwt');
  const jwtReport = [];
  const jwtSeen = new Set();
  for (const f of jwtFindings) {
    const fp = sha8(f.sample);
    if (jwtSeen.has(fp)) continue;
    jwtSeen.add(fp);
    const decoded = decodeJwt(f.sample);
    jwtReport.push({ fingerprint: fp, file: f.file, decoded });
  }
  const googleKeys = [...new Set(findings.filter((f) => f.pattern === 'google-api-key').map((f) => sha8(f.sample)))];
  const supabaseUrls = [...new Set(findings.filter((f) => f.pattern === 'supabase-url').map((f) => f.sample))];

  // 6. Verdict
  const exactCritical = [...exact.values()].filter((e) => !e.expectedPublic && e.hits.length > 0);
  const jwtCritical = jwtReport.filter((j) => j.decoded && /service_role/i.test(j.decoded.role));
  const genericCritical = findings.filter((f) => f.severity === CRITICAL);
  const sensitiveFiles = [...bytesOf.keys()].filter((f) => SENSITIVE_FILE_RE.test(f));
  // Satu temuan pola dihitung sekali, bukan sekali per berkas.
  const genericCriticalUniq = new Set(genericCritical.map((f) => f.pattern));
  const highUniq = new Set(findings.filter((f) => f.severity === HIGH).map((f) => f.pattern));
  // Keystore/private key yang ikut terbundel selalu kritikal: berkas itu memuat
  // kunci penandatanganan, bukan sekadar kata sandi.
  const keystoreFiles = sensitiveFiles.filter((f) => /\.(?:jks|keystore|p12|pfx|pem|key)$/i.test(f));
  const otherSensitiveFiles = sensitiveFiles.filter((f) => !keystoreFiles.includes(f));
  const criticalCount = exactCritical.length + jwtCritical.length + genericCriticalUniq.size + (keystoreFiles.length ? 1 : 0);

  // ── Laporan ────────────────────────────────────────────────────────────────
  const L = [];
  const push = (s = '') => L.push(s);
  const stat = fs.statSync(apk);
  push('='.repeat(78));
  push('AUDIT KEBOCORAN KREDENSIAL PADA PAKET ANDROID');
  push('='.repeat(78));
  push(`Paket    : ${apk}`);
  push(`Ukuran   : ${stat.size} byte`);
  push(`sha256   : ${createHash('sha256').update(fs.readFileSync(apk)).digest('hex')}`);
  push(`Entri    : ${files.length} berkas`);
  push(`Waktu    : ${new Date().toISOString()}`);
  push('');
  push('Nilai rahasia tidak pernah dicetak. Sidik jari = 8 karakter pertama sha256 nilai.');
  push('');

  push('─ A. KREDENSIAL BUILD: APAKAH NILAINYA MASUK KE PAKET? ─────────────────');
  push('   (dibandingkan dengan nilai eksak dari .env / local.properties / secrets.properties / env)');
  const order = [...exact.values()].sort((a, b) => {
    const ac = a.hits.length > 0 && !a.expectedPublic ? 0 : a.expectedPublic ? 1 : 2;
    const bc = b.hits.length > 0 && !b.expectedPublic ? 0 : b.expectedPublic ? 1 : 2;
    return ac - bc || a.name.localeCompare(b.name);
  });
  for (const e of order) {
    const verdict = e.hits.length === 0
      ? (e.expectedPublic ? 'TIDAK ADA (tidak wajib)' : 'TIDAK ADA  ✔')
      : (e.expectedPublic ? `ADA (publik by design) — ${e.hits.length} berkas` : `ADA  ✘ BOCOR — ${e.hits.length} berkas`);
    push(`   ${e.name.padEnd(30)} asal=${String(e.origin).padEnd(18)} ${verdict}`);
    if (e.hits.length) {
      push(`      ${redact(e.name, e.value)}`);
      for (const h of e.hits.slice(0, 6)) push(`      → ${h.file} (${h.count}x, ${h.encodings.join('+')})`);
      if (e.hits.length > 6) push(`      → … ${e.hits.length - 6} berkas lain`);
    }
  }
  const absent = order.filter((e) => e.hits.length === 0).map((e) => e.name);
  push('');
  push(`   Ringkas: ${order.length} nama kunci diperiksa; ${order.length - absent.length} ada di paket, ${absent.length} tidak.`);
  push('');

  push('─ B. TOKEN JWT DI DALAM PAKET (peran dibaca dari payload) ────────────────');
  if (!jwtReport.length) push('   tidak ada JWT ditemukan');
  for (const j of jwtReport) {
    const d = j.decoded;
    const cls = d && /service_role/i.test(d.role) ? 'CRITICAL — kunci privileged!' : d && /anon|authenticated|publishable/i.test(d.role) ? 'INFO — kunci publik' : 'HIGH — peran tidak dikenali';
    push(`   fp=${j.fingerprint} alg=${d?.alg ?? '-'} role=${d?.role ?? '-'} ref=${d?.ref ?? '-'} exp=${d?.exp ?? '-'}`);
    push(`      ${cls}; lokasi: ${j.file}`);
  }
  push('');

  push('─ C. POLA GENERIK (kredensial yang mungkin tidak terdaftar di build) ─────');
  const byPattern = new Map();
  for (const f of findings) {
    const arr = byPattern.get(f.pattern) ?? [];
    arr.push(f);
    byPattern.set(f.pattern, arr);
  }
  if (!byPattern.size) push('   tidak ada pola cocok');
  for (const [pid, arr] of byPattern) {
    const uniq = [...new Map(arr.map((a) => [sha8(a.sample), a])).values()];
    const sev = arr[0].severity ?? 'INFO';
    push(`   [${String(sev).padEnd(8)}] ${pid.padEnd(24)} ${uniq.length} kecocokan unik — ${arr[0].note}`);
    for (const u of uniq.slice(0, 8)) {
      const preview = isRedacted(u.pattern)
        ? `<disunting len=${u.sample.length} fp=${sha8(u.sample)}>`
        : JSON.stringify(u.sample.slice(0, 60));
      push(`        ${preview}  @ ${u.file}`);
    }
    if (uniq.length > 8) push(`        … ${uniq.length - 8} kecocokan lain`);
  }
  push('');
  push(`   URL Supabase ditemukan : ${supabaseUrls.length ? supabaseUrls.join(', ') : 'tidak ada'}`);
  push(`   Google API key (fp)    : ${googleKeys.length ? googleKeys.join(', ') : 'tidak ada'}`);
  push('');

  push('─ D. BERKAS SENSITIF / TAK TERDUGA DI DALAM PAKET ──────────────────────');
  if (!sensitiveFiles.length) push('   tidak ada berkas berkredensial (keystore/.env/*.pem/credentials.json)');
  for (const f of sensitiveFiles) push(`   ${f} — ${bytesOf.get(f).length} byte`);
  const weird = [...bytesOf.keys()].filter((f) => !/^(res\/|META-INF\/|lib\/|assets\/|kotlin\/|okhttp3\/|classes\d*\.dex$|resources\.arsc$|AndroidManifest\.xml$)/.test(f));
  const weirdTop = [...new Set(weird.map((f) => f.split('/')[0]))];
  push(`   entri di luar res/META-INF/lib/assets/kotlin/okhttp3: ${weird.length} berkas`);
  push(`   dikelompokkan per direktori teratas: ${weirdTop.length ? weirdTop.join(', ') : 'tidak ada'}`);
  push(`   daftar lengkap: ${weird.length ? weird.join(', ') : 'tidak ada'}`);
  push('');

  push('─ E. KESIMPULAN ────────────────────────────────────────────────────────');
  push(`   Temuan kritikal, dirinci per jenis (satu kredensial bisa muncul di beberapa jenis):`);
  push(`     • nilai kredensial non-publik bocor ke paket : ${exactCritical.length ? exactCritical.map((e) => e.name).join(', ') : 'tidak ada'}`);
  push(`     • JWT berperan privileged                   : ${jwtCritical.length}`);
  push(`     • pola kredensial generik                   : ${[...genericCriticalUniq].join(', ') || 'tidak ada'}`);
  push(`     • berkas keystore/private key di dalam paket: ${keystoreFiles.length ? keystoreFiles.join(', ') : 'tidak ada'}`);
  push(`   Temuan HIGH: ${highUniq.size} jenis (${[...highUniq].join(', ') || '-'})`);
  push(`   Berkas sensitif lain (non-keystore): ${otherSensitiveFiles.length ? otherSensitiveFiles.join(', ') : 'tidak ada'}`);
  push(`   Jumlah temuan kritikal (kategori, bukan kredensial unik): ${criticalCount}`);
  if (criticalCount === 0) push('   Tidak ada kredensial privileged terbundel. Paket memuat hanya kunci publik.');
  else push('   ADA TEMUAN CRITICAL — jangan distribusikan sebelum diperbaiki.');
  push('');

  const report = L.join('\n');
  process.stdout.write(report + '\n');
  process.stdout.write(`AUDIT_WORKDIR=${workdir}\n`);
  process.stdout.write(`AUDIT_CRITICAL=${criticalCount}\n`);

  if (jsonOut) {
    fs.writeFileSync(jsonOut, JSON.stringify({
      apk: path.resolve(apk),
      sha256: createHash('sha256').update(fs.readFileSync(apk)).digest('hex'),
      generatedAt: new Date().toISOString(),
      exactChecks: [...exact.values()].map((e) => ({
        name: e.name, origin: e.origin, expectedPublic: e.expectedPublic,
        found: e.hits.length > 0, hits: e.hits,
        fingerprint: sha8(e.value), length: e.value.length,
      })),
      jwt: jwtReport,
      findings: findings.map((f) => ({
        ...f,
        sample: isRedacted(f.pattern) ? undefined : f.sample,
        sampleLength: f.sample.length,
        fingerprint: sha8(f.sample),
      })),
      sensitiveFiles,
      keystoreFiles,
      summary: {
        critical: criticalCount,
        criticalPatterns: [...genericCriticalUniq],
        high: highUniq.size,
        highPatterns: [...highUniq],
        privilegedLeaks: exactCritical.map((e) => e.name),
      },
    }, null, 2) + '\n');
    process.stdout.write(`AUDIT_JSON=${jsonOut}\n`);
  }
  process.exit(criticalCount === 0 ? 0 : 1);
}

try {
  main();
} catch (err) {
  console.error('audit gagal:', err?.message ?? err);
  process.exit(2);
}
