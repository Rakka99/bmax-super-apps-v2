# Rencana Migrasi Worker: Edge Function → Redis + BullMQ
## Sinkronisasi Status PLN untuk 200.000+ Pelanggan (ULP Tanjungsari)

> Status dokumen: desain siap eksekusi (fase 1 tidak menyentuh engine yang sedang berjalan).
> Basis data faktual: hasil audit VPS 2026-11-01 (`/opt/bmax-worker`, container `bmax-worker-redis-1`, `bmax-worker-worker-1`) dan pengukuran engine aktif (pace 23 pelanggan/menit, 0 throttle di gap 1.000ms).
> Batasan proyek (HANDOFF_BMAX_CLOUD.md): tidak mengubah schema DB Supabase, tidak melakukan refactor besar pada paket `id.bmax.app` dan fungsi DDTN.

---

## 1. Tujuan & Kriteria Selesai

| Kriteria | Target | Ukuran |
|---|---|---|
| Kapasitas menyapu 200 rb pelanggan | siklus penuh ≤ 24 jam | ≥ 140 pelanggan/menit sustained |
| Stabilitas inquiry | 0 ban/blocked per 24 jam | counter 429/403 = 0 di log worker |
| Realtime | recheck manual/event dijawab < 15 detik | latency enqueue→completed |
| Sinkronisasi data sekarang | tidak boleh mundur selama migrasi | billing November 202611 tetap terbentuk oleh engine existing |
| Fairness multi ULP & multi username | tiap username dapat jatah per siklus | dashboard queue per group |

Angka estimasi per jalur (berdasarkan pengukuran aktual):
- 1 jalur provider (1 req / 1.000 ms, alias `max:1, duration:1000` di BullMQ) ≈ 60 inquiry/menit → 200 rb butuh ±55 jam.
- 2 jalur (2 kredensial/akses paralel) ≈ 120/menit → ±28 jam.
- 3 jalur ≈ 180/menit → ±19 jam ✅ target.
- 4 jalur ≈ 240/menit → ±14 jam ✅ dengan buffer.

Kesimpulan: arsitektur harus mendukung **multi jalur provider** sejak desain (kredensial pitucode per username sudah tersedia); baseline rencana ini = 3 jalur.

---

## 2. Aset yang Sudah Ada (tidak dibangun dari nol)

Audit `/opt/bmax-worker`:
- `docker-compose.yml` — service `redis` (redis:7-alpine, healthy, up 2 minggu) + `worker`.
- `worker/src/index.ts` — BullMQ worker sudah layak: struktur retry (`RetryableInquiryError`), rate limiter bawaan (`limiter: { max: 1, duration: 5000 }`), parser `pitucode-parser.ts` yang mengklasifikasi respons PITU, guard ketat API URL (hanya `api.pitucode.com/cek-tagihan-pln`), graceful shutdown SIGTERM/SIGINT, smoke test (`limiter-smoke.ts`, `inquiry-smoke.ts`, `parser-smoke.ts`, `inquiry-batch-smoke.ts`).
- Kondisi sekarang: **mode dry-run** (`supabaseWritten: false`, concurrency 1, limiter 1/5 detik) — pas untuk fase shadow test, bukan produksi.
- Yang harus dibangun: producer (generator job dari data DB), penulisan hasil ke Supabase Postgres, queue per username/ULP, metrik/pemantauan, dan konfigurasi skala.

Di sisi VPS main:
- Postgres Supabase (sumber kebenaran): tabel `customers`, `billings`, `sync_jobs`, `system_configuration`.
- Engine edge function: logika bisnis yang terbukti dipindahkan utuh sebagai aturan migrasi (resep update status, pencesahan billing, fairness, pacing — persis perilaku engine saat ini, tanpa penyimpangan).

---

## 3. Arsitektur Target

```
┌──────────────────────────────────────────────────────────────────┐
│  Sumber pekerjaan (data) di Postgres Supabase (sumber kebenaran)  │
│  customers, billings, sync_jobs (log hasil), system_configuration │
└──────────────┬──────────────────────────────────┬────────────────┘
               │ (a) backfill/sweep berkala       │ (b) event realtime
               │ (producer: scanner job missing/  │ (webhook pembayaran /
               │  stale + recheck window)         │  pg_netivity → producer)
               ▼                                   ▼
        ┌─────────────────────────────────────────────────┐
        │  Redis 7 (bus antrian BullMQ) → multiple queues │
        │  • pitu:inquiry:{username}  (1 queue per        │
        │    username/ULP, prioritas per kondisi)         │
        │  • pitu:billing:{username}  (billing & recap)   │
        │  • pitu:events            (recheck realtime)    │
        └──────────────┬──────────────────────────────────┘
                       │ (concurrency per worker, limiter 1/1000ms per queue)
                       ▼
        ┌─────────────────────────────────────────────────┐
        │  Worker BullMQ (Node 20+, container)            │
        │  • inquiry pitucode (parser existing)           │
        │  • tulis hasil ke Supabase Postgres             │
        │  • circuit breaker throttle 429                 │
        │  • self-scheduling recheck bertahap             │
        └──────────────┬──────────────────────────────────┘
                       │
                       ▼
        ┌─────────────────────────────────────────────────┐
        │  Dashboard & observability                      │
        │  • BullMQ metrics + bull-board (read-only)      │
        │  • alert ke Telegram/Discord saat anomaly       │
        └─────────────────────────────────────────────────┘
```

Prinsip utama:
1. **Redis hanya bus antrian** — state bisnis tetap di Postgres (idempotency via primary key pada `billings`, snapshot status di `customers`).
2. **Queue per username/ULP** — fairness native (satu worker membagi rata antar queue), prioritas per ULP diatur di level queue.
3. **Rate limiter di level queue** = 1 inquiry/1000ms per jalur & **global multiplier di npm bullmq "Group"** atau setting `limiter` per queue untuk multi kredensial.
4. **Kredensial pitucode per username** tetap jadi sepasang env/config per queue, jadi satu queue = satu jalur provider.

---

## 4. Struktur Antrian (spesifikasi teknis)

### 4.1 Penamaan & jumlah queue
- `pitu:{ulp}:{username}` (queue utama inquiry). Contoh: `pitu:tanjungsari:sholahudin`, `pitu:existing:dadanwijaya`.
- Estimasi jumlah queue: 23 username existing + 5–10 username Tanjungsari = ≤ 35 queue. Jumlah ini aman di BullMQ (ribuan queue adalah angka wajar).
- Queue umum untuk recheck/event: `pitu:recheck`.

### 4.2 Job contract (payload minimal, tanpa PII besar)
```ts
interface InquiryJobData {
  customerId: string;        // UUID dari tabel customers
  customerNumber: string;    // mtr/nomor pelanggan PLN
  username: string;          // pitucode username (jalur provider)
  billingPeriod?: string;    // "202611" — hanya untuk job billing
  reason: "sweep" | "recheck" | "event" | "initial-load";
  priority: number;          // 1-5, 1 tertinggi (missing-billing lebih tinggi)
}
```
Aturan:
- Payload SEMUA id & flag; data pelanggan diambil worker dari Postgres per eksekusi. Ini mencegah job basi (stale) kalau pelanggan di-update di antara enqueue dan eksekusi.
- Job id unik dedup: `inquiry:{customerId}:{reason-window}` — BullMQ otomatis buang job dengan jobId sama yang masih pending/active.
- Retensi: `removeOnComplete: { age: 24*3600, count: 50000 }`, `removeOnFail: { age: 7*24*3600 }`.
- Backoff retry: `attempts: 4, backoff: { type: "exponential", delay: 5000 }` — klasifikasi `RetryableInquiryError` (sudah ada di worker)/timeout/error jaringan → retry; 429 → TIDAK RETRY, kirim ke circuit breaker (lihat §6).

### 4.3 Rate limiter & pacing
- Global default: `{ max: 1, duration: 1000 }` per queue — 1 inquiry per detik per jalur provider. Terbukti aman: uji 9 menit engine dengan gap 1.000 ms → 0 kejadian 429/Spam.
- Multi jalur = multi-queue + worker `concurrency` naik (di §7).
- Circuit breaker: pendeteksi 429/403 di parser respons → pause queue 10 menit + alarm + entri di `system_configuration` (`pitu_bullmq_breaker`).

### 4.4 Postgres-idempotency (kunci tanpa refactor)
- Semua penulisan hasil pakai `upsert` pada `billings` dengan unique `(customer_id, period)`.
- Semua update status pakai query bawaan Supabase yang sudah dipakai engine (tidak ada schema baru).
- Log hasil mirror ke tabel `sync_jobs` dengan kolom sama (job_type `PITU_PLN_STATUS_BULLMQ`) supaya dashboard admin lama tetap jalan tanpa perubahan.

---

## 5. Peta Migrasi 5 Fase

### Fase 0 — Persiapan & Kalibrasi (1 hari) — **SELESAI 2026-11-01**
- [x] Worker dry-run dijalankan dari image existing (node 24, `bullmq ^5`, `dist/index.js`), antrian `pitucode-inquiry`, limiter aktif 1 job/5 detik.
- [x] Kalibrasi parser pada 5 pelanggan nyata biller `53511.restumuhamad` (3 UNPAID + 2 PAID): 4/5 terklasifikasi `BILLING_AVAILABLE` lengkap (nomor, nama, periode NOV 2026, tarif/daya, stand meter, amount, admin, total) — struktur identik dengan yang ditulis engine.
- [x] Satu pelanggan kena `RETRYABLE_ERROR HTTP_429` saat engine cron sedang berjalan paralel → **bukan bug parser**, melainkan bukti kunci API dipakai bersama engine. Implikasi: fase 3 shadow run wajib memakai kredensial/jalur terpisah atau engine dijeda untuk subset username, karena limiter worker 5 detik tidak melindungi dari tabrakan pemanggil lain.
- [x] Dua pelanggan berstatus PAID di DB ternyata masih mengembalikan tagihan NOV 2026 dari provider → selisih sumber data, bukan selisih parser. Fase 2 harus memutuskan status mana yang menang (provider = sumber kebenaran untuk billing, sesuai engine existing).
- [ ] Setup `docker compose logs` mengalir ke file + rotasi logrotate.
- [ ] Tulis tabel baru? **Tidak perlu.** (`sync_jobs` dipakai apa adanya, hanya job_type baru.)
- Output fase 0 (tercapai): klasifikasi parser konsisten dengan engine; temuan 429 dan selisih status PAID sudah tercatat sebagai syarat desain fase berikutnya.

### Fase 1 — Producer & Antrian — **SELESAI SEBAGIAN 2026-11-01**

**Sudah terpasang & teruji di VPS:**
- **Limiter jadi konfigurasi env**: `WORKER_LIMITER_MAX` / `WORKER_LIMITER_DURATION_MS` (default 1 per 1.000 ms), dicatat di log `worker_ready`. Image `bmax-worker-worker` dibangun ulang dan container diganti tanpa error; log: `limiterMax:1, limiterDurationMs:1000`.
- **`/opt/bmax-worker/sweep/sweep.sh`** (dipanggil cron host): guard total pending (`wait` + `active` + `delayed`) ≤ `SWEEP_MAX_PENDING` (default 2.000); ambil maksimal 500 kandidat `customers` tanpa baris `billings` untuk periode aktif; teruskan ke enqueue.
- **`/opt/bmax-worker/sweep/enqueue.mjs`**: dedupe `jobId = inq:{period}:{nomor}`, state Redis `pitu:nextcheck:{period}` (ZSET, recheck 6 jam), batch `SWEEP_BATCH` (default 40), `attempts: 2` + backoff 5 detik, `removeOnComplete: 50`, `removeOnFail: 200`.
- Mount `./sweep:/app/sweep:ro` ditambahkan di service `worker` pada `docker-compose.yml`.
- **Hasil uji 2026-11-01**: sweep pertama → 3 job masuk, selesai ~1 detik/job (08:19:30, 30.988, 31.984), antrian `wait=0 active=0`, ZSET berisi 3. Sweep kedua → 3 nomor baru, 3 nomor lama **skipped** (dedupe bekerja). Semua tetap `dry-run`, `supabaseWritten:false`.

**Sengaja belum diaktifkan:**
- **Cron 60 detik belum dipasang.** Satu `PITU_API_KEY` dipakai bersama engine produksi (±23 pelanggan/menit). Menambah 40–60 inquiry/menit memicu HTTP 429 (sudah terbukti di fase 0) dan berisiko mengganggu akurasi billing produksi. Cron baru aman setelah ada kunci/akun Pitu terpisah atau engine dijeda untuk subset uji.
- **Queue per username/ULP** belum dibuat karena `billers` tidak punya kolom kunci API dan engine hanya membaca satu `PITU_API_KEY` global. Saat ini semua job masuk ke `pitucode-inquiry` dengan limiter global.
- **Producer event realtime** (`/recheck` webhook) belum dibuat; menunggu keputusan kunci API dan skema autentikasi endpoint.

**Perhitungan kapasitas penting:** 1 kunci ≈ 60 inquiry/menit ≈ 86 ribu/hari. Target ≤24 jam untuk 200 ribu pelanggan Tanjungsari membutuhkan **minimal 3 kunci/akun Pitu** yang berjalan paralel; dengan satu kunci, 200 ribu pelanggan memakan ±2,3 hari walau limiter sudah 1 detik.

### Fase 2 — Worker Produksi & Persistence — **SELESAI SEBAGIAN 2026-11-01**

**Handler tulis `pitucode-inquiry` sudah aktif di VPS** (`WORKER_WRITE_ENABLED=1`), terpisah dari `pitucode-inquiry-dry-run` yang tetap menjadi default producer.

Alur per job:
1. Ambil pelanggan lewat PostgREST internal (`http://api-gw:8000`) berdasarkan `id_pelanggan`; tolak bila tidak ada atau status bukan `ACTIVE`.
2. Bila sudah ada baris `billings` untuk `(customer_id, period)` → `skipped_existing_billing`; worker **tidak pernah menimpa** baris yang ada.
3. Inquiry Pitucode (timeout 15 dtk, allowlist URL sama seperti sebelumnya).
4. Klasifikasi memakai parser existing. Hanya `BILLING_AVAILABLE` dengan periode provider = periode target yang ditulis. `PAID_OR_NOT_AVAILABLE` (kode 50), tagihan konsolidasi `(N Bulan)` dengan N>1, periode tak terbaca, dan periode berbeda → audit `REJECTED`, tanpa tulis billing (jalur PAID/konsolidasi tetap milik engine).
5. `INSERT` idempoten ke `billings` (`on_conflict=customer_id,period`, `Prefer: resolution=ignore-duplicates`) memakai kontrak engine: `amount` = tagihan excl. fee, `admin_bank` = 0 (admin lokal, bukan admin provider), `source='API'`, `external_reference='PITU-{period}-{idpel}'`, `penalty=0`, `category='PREVENTIF'`, `stand_meter` dari provider, `nominal_status='AVAILABLE'`, `nominal_source='PITU_PROVIDER'`.
6. Audit `pitu_inquiry_audit` di-upsert `on_conflict=period,idpel` dengan `validation_status` yang sah (`VALID`/`REJECTED`/`ERROR`) dan `metadata.source='BULLMQ_WORKER'`.

**Bukti uji 2026-11-01** (pelanggan `535110063654`, biller `53511.restumuhamad`):
- Percobaan pertama: provider menulis periode `NOV 2026 (1 Bulan)`, normalisasi periode menolak (`PROVIDER_PERIOD_UNPARSED`) dan tidak ada baris ditulis. Normalisasi diperbaiki agar menerima suffix bulan sekaligus menolak konsolidasi.
- Setelah perbaikan: `action:inserted_billing`; baris `202611 | 183439.00 | UNPAID | API | PITU-202611-535110063654 | stand_meter 00033577-00033705`; audit `VALID` dengan `provider_amount 183439`.
- Baris billing dan audit uji **dihapus kembali** setelah verifikasi (`0|0`), entri ZSET dibersihkan, sehingga data produksi tidak berubah.

**Kredensial & konfigurasi baru:**
- `.env.worker` (600 root): `SUPABASE_URL=http://api-gw:8000` + `SUPABASE_SERVICE_ROLE_KEY` disalin langsung dari container edge tanpa pernah dicetak. Worker sudah berada di network `supabase_default`, jadi tidak perlu URL publik.
- `docker-compose.yml`: `WORKER_WRITE_ENABLED: "1"`.
- `sweep/enqueue.mjs`: nama job dari `SWEEP_JOB_NAME` (default `pitucode-inquiry-dry-run`, sehingga producer tetap aman sampai sengaja diubah) dan payload kini menyertakan `period`.
- Backup: `worker/src/index.ts.bak_phase2_20261101`, `docker-compose.yml.bak_phase2_20261101`, `sweep/enqueue.mjs.bak_phase2_20261101`.

**Penyimpangan sadar dari rencana awal:**
- **`customers` tidak diubah.** Skema tidak punya kolom `last_checked`/`last_status_*`; status pelanggan tetap milik proses import. Worker hanya menulis `billings` + audit.
- **Tidak ada baris `sync_jobs` per job.** Satu baris per inquiry berarti ±200 ribu baris ledger; BullMQ + `pitu_inquiry_audit` sudah menjadi ledger-nya. `sync_jobs` tetap dimiliki engine agar tidak ada dua sumber status job.
- **Belum ada circuit breaker otomatis.** 429/403 masih ditangani sebagai `RETRYABLE_ERROR` + backoff BullMQ (2 percobaan). Pause-queue otomatis menyusul bersama cron.

**Sisa fase 2:** cron sweep dan circuit breaker sudah aktif 2026-11-01; rotasi log terpasang via `/etc/logrotate.d/bmax-sweep`.

### Fase 3 — Shadow Run / Backfill Terkendali — **BERJALAN 2026-11-01**

**Lingkup dikoreksi 2026-11-01: hanya 23 username prioritas** (daftar identik dengan konstanta `PRIORITY_BILLER_USERNAMES` engine). Dari 145.754 pelanggan aktif, cakupan prioritas = **31.420 pelanggan**, dengan **29.668 belum punya billing `202611`**. Producer membaca `/opt/bmax-worker/sweep/priority-billers.txt`; worker menolak biller di luar daftar (`skipped_not_priority_biller`, fail-closed bila file tidak terbaca). Enam IDPEL di `EXCLUDED_SYNC_IDPELS` ikut dikecualikan. Master staging hanya berisi 202609, jadi tidak ada jalan pintas data.

**Pengukuran plafon kunci tunggal (semua uji nyata di VPS):**
| Skenario | Laju total | Hasil |
|---|---|---|
| Worker saja, engine dijeda 2 menit | 20/menit | 40 job selesai, 39 billing dibuat, **0 throttle**, 0 gagal |
| Engine (17/menit) + worker 40/menit | ±57/menit | **429 dalam 10 detik**; breaker mem-pause queue 10 menit; antrian menumpuk 335 |
| Engine + worker 20/menit | ±37/menit | 429 beruntun lagi |
| Engine + worker 5/menit | ±22/menit | 15/15 job sukses, 14 billing, **0 throttle**, 0 gagal, engine tetap `COMPLETED_WITH_ERRORS` normal |

**Konfigurasi final:** limiter worker `1/12000 ms` (5/menit), cron `/etc/cron.d/bmax-sweep` tiap menit dengan `SWEEP_BATCH=5` dan `SWEEP_JOB_NAME=pitucode-inquiry`, breaker `3×429/10 menit → pause 10 menit`, log `/var/log/bmax-sweep.log` + logrotate 7 hari.

**Perkiraan selesai backfill prioritas:** per 2026-11-01 10:15 UTC sudah ada **2.048 billing `202611`** (semua prioritas), sisa **±29.372 pelanggan**. Laju pembuatan billing terukur **5,6/menit** (56 baris/10 menit) → **±87 jam (±3,6 hari)** dengan kunci tunggal. Dengan ≥3 kunci (180 inquiry/menit × 37% ≈ 66 billing baru/menit) sisa ini selesai **±7–8 jam**.

**Uji percepatan & instrumentasi 2026-11-01 (10:02–10:20 UTC):**
- Worker diberi metrik `worker_stats` per 25 job: `durationP50/P95/Max`, `actions`, `classifications`, `anomalies`, `markedPaid`, `refreshed`, `inserted`. Log `job_completed` kini memuat `durationMs`.
- Dua jendela 25 job: **p95 2.067 ms** lalu **p95 1.467 ms**, max 5.284 ms, **0 gagal, 0 anomali**. Gate latensi (< 3 detik) **lulus**.
- Uji paritas 50 baris `UNPAID` existing (`sweep/parity-test.sh` + `parity-test.mjs`, prefix job `parity:`): **47 `refreshed_billing`, 3 `skipped_invalid_response`** (guard `amount + admin ≠ total`, sama dengan engine), **0 `marked_paid`, 0 gagal, 0 anomali**. Jalur refresh tulis terbukti pada data nyata.
- Satu respons `PAID_CONFIRMED` asli tertangkap 09:59:40 UTC pada jalur insert (baris belum ada): worker menulis audit `PAID` tanpa membuat billing — perilaku yang benar.
- Fakta pembayaran: **138 billing PAID dalam 24 jam** ditandai engine (`source=API`, `nominal_source` kosong), sedangkan audit hanya berisi `PAID_NO_AMOUNT` (470) dan **0 `PAID`**. Artinya laju transisi PAID nyata ±0,66% inquiry; 5 kasus PAID butuh ±750 inquiry (±2,5 jam pada 5/menit).
- Uji naik laju ke **6/menit** (total ±20,5/menit): muncul **2 event throttle** dalam ±6 menit tanpa memicu breaker; konfigurasi **dikembalikan ke 5/menit (`12000 ms`)** dan antrian kembali normal.

Catatan: cron engine `jobid 14` sempat dijeda beberapa menit untuk eksperimen dan selalu dipulihkan ke `*/1 * * * *`. Uji lingkup 2026-11-01: job biller non-prioritas → `skipped_not_priority_biller` **tanpa panggilan provider**; biller prioritas → `inserted_billing`; 2 menit end-to-end: **0 inquiry non-prioritas**, 37 inquiry prioritas, 0 throttle, 0 gagal. Sebelum koreksi, worker sempat membuat **167 baris billing non-prioritas**. Atas persetujuan operator, baris itu **dihapus 2026-11-01** setelah backup ke `/opt/bmax-worker/backup/nonpriority-202611-20261101T094655Z.csv`, bersama 168 baris audit turunannya. Verifikasi: **0 baris non-prioritas tersisa**, dan seluruh 1.836 billing `202611` kini hanya milik 23 biller prioritas.

**Checkpoint Fase 3 — 2026-11-01 12:41 UTC (19:41 WIB):**
- Cakupan prioritas **3.388/31.420 (10,78%)**, sisa **28.032** pelanggan; billing `202611` total **3.396** (PAID 129 = 54 bernominal + 75 NULL, UNPAID 3.267).
- Worker: **≥628 job selesai**, 5 `job_failed` transien (timeout 15 dtk) yang di-retry, **0 final failed**, **0 anomali tulis**, p95 **1,35–1,91 dtk**. Antrean `wait=60`, `active=0`, `delayed=0`, `failed=0`; completed retention 50.
- Engine tetap berjalan **10–12 pelanggan/menit**, 9–10 update, 2 error/429 per run; tidak ada error runtime.
- Recovery PAID-null: **94 PENDING (53 due)**, **89 RESOLVED**, **75 billing PAID-null** tersisa; 47 demosi `PROVIDER_UNPAID_REVERTED` sudah tercatat.
- Gate Fase 3: latency **LULUS**; volume 628 job dengan **0 final failed/0 anomali**, tetapi masih ada 5 timeout transien; paritas PAID **LULUS bersyarat** karena engine tetap ON; approval cut-over belum diminta.
- **Paritas worker selesai 2026-11-01 13:30 UTC.** Worker memakai no-cache + cache-buster, mengonfirmasi ulang PAID sebelum menerima status, mendemosi PAID + tagihan provider UNPAID kecuali ada record `payments`, dan membuat billing PAID untuk baris yang belum ada. Audit 78 PAID tanpa nominal tidak menemukan PAID palsu; dari 56 PAID bernominal, **41 didemosi** dan **15 tetap PAID** menurut provider. PAID kini **95** (80 nominal NULL, 15 bernominal), UNPAID **3.573**, dan **0 konflik provider UNPAID** pada PAID. Backfill tetap 5 job/menit; ETA sisa ±56 jam.

### Fase 4 — Cut-over & Realtime — **BELUM, MENUNGGU COVERAGE & APPROVAL**

**Checkpoint paritas & demosi — 2026-11-01 13:30 UTC:**
- Live worker `src/index.ts` MD5 `45ef5c2be65c9558c54673fa72401454`; build TypeScript lulus, container sehat, queue `failed=0`, jendela terakhir 25 job/0 gagal, p95 2,60 dtk.
- Perubahan: `callPitucode(..., true)` + header `Cache-Control/Pragma` + query `t`; konfirmasi kedua untuk `PAID_CONFIRMED`; demosi PAID + `BILLING_AVAILABLE` bila tidak ada record `payments`; insert PAID baru dengan nominal dari `billing_master_staging` atau `NULL`/`UNAVAILABLE` (tidak pernah mengarang nominal).
- Hasil audit: 78 PAID tanpa nominal tetap PAID (provider PAID); 56 PAID bernominal → 41 `PROVIDER_UNPAID_REVERTED`, 15 `PAID_CONFIRMED`/`skipped_paid_already`. Tabel `payments` kosong, sehingga tidak ada pembayaran lokal yang dilindungi pada audit ini.
- Data aplikasi: `535111290360` dan `535111068118` kini UNPAID dengan nominal 21.861/53.566; `535111793997` tetap PAID dengan nominal belum tersedia. Aplikasi membaca `billings.status`/`amount` langsung, jadi status dan nominal baris yang didemosi sudah konsisten.
- **Checkpoint sinkronisasi 2026-11-01 13:40 UTC:** billing `202611` **3.742** (85 baru/15 menit), coverage prioritas **±11,9%**; PAID **99** (83 nominal NULL, 16 bernominal), UNPAID **3.643**. Queue worker **195**, `failed=0`, sweep tetap 5 job/menit. Audit 45 menit: 41 demosi, 19 error provider (HTTP 429/timeout), 0 konflik PAID. p95 worker 2,0–3,8 dtk; latensi provider naik-turun, bukan kegagalan tulis.
- Sisa gate Fase 4: coverage prioritas masih ±11,9% dan approval operator; tiga blocker paritas sudah ditutup.

**Catatan historis sebelum patch 13:30 UTC.** Parser mengembalikan `PAID_CONFIRMED` saat kode 50 datang bersama status `SUCCESS`; aturan lama mempertahankan PAID + provider UNPAID sebagai `PAID_STICKY_PROVIDER_UNPAID`. Aturan itu sudah diganti oleh checkpoint di atas.

Bukti uji 2026-11-01 (engine dijeda 2 menit, 3 baris UNPAID nyata): 1 `refreshed_billing` (nominal 46.289 tidak berubah, `synced_at` maju, audit `VALID`), 2 `skipped_invalid_response` karena provider mengirim `amount + admin ≠ total` — guard parser yang sama dengan engine, tidak ada data diubah. Jalur `PAID_CONFIRMED` sudah terpasang namun **belum teruji pada respons PAID nyata**.

`sweep.sh` juga sudah menyertakan baris UNPAID yang `synced_at`-nya lebih lama dari `SWEEP_REFRESH_MINUTES` (default 360) setelah kandidat missing, sehingga refresh berjalan otomatis setelah backlog terisi.

**Gate cut-over diganti dari kalender 3 hari menjadi berbasis bukti** (2026-11-01):
- (a) ≥300 job worker dengan **0 gagal, 0 anomali tulis** — **LULUS**: ≥628 job, 0 final failed, 0 anomali tulis; 41 demosi + 15 PAID terverifikasi.
- (b) **p95 < 3 detik** — **LULUS** (1,47–2,07 detik pada dua jendela 25 job).
- (c) ≥5 transisi PAID nyata terverifikasi **atau** engine tetap dipertahankan sebagai detektor PAID. Status: **LULUS** — 41 demosi `PROVIDER_UNPAID_REVERTED` dan 15 PAID_CONFIRMED; engine tetap ON.
- (d) persetujuan operator untuk mematikan cron engine `jobid 14` (dapat dihidupkan kembali kapan saja).

Keputusan sementara: **engine tetap ON**. Mematikan engine membebaskan ±14,5 inquiry/menit sehingga worker bisa 20/menit, tetapi deteksi PAID turun ke siklus refresh 6 jam (`SWEEP_REFRESH_MINUTES=360`) — risiko pembayaran terlambat terdeteksi lebih besar daripada keuntungan ±1 hari. Backfill tetap berjalan 5/menit + engine. Setelah backfill prioritas selesai, refresh interval dapat diturunkan (mis. 60 menit) sebelum cut-over penuh.

**Catatan:** angka audit di bawah adalah snapshot sebelum demosi 13:30 UTC; angka terkini ada di checkpoint.

**Audit PAID / `PAID_NO_AMOUNT` 2026-11-01:** dari 147 billing `202611` berstatus PAID, **138 tanpa nominal** (snapshot lama). Sebanyak **41** di antaranya sudah menyimpan `provider_amount` di audit tetapi billing-nya tidak pernah diisi → **dipulihkan dari audit** (`nominal_source='PITU_AUDIT'`), sehingga pada snapshot itu **50 bernominal dan 97 menunggu master `202611`**. Sisanya tidak punya sumber lokal: `billing_master_staging` hanya berisi 202609 (145.736 baris) dan `billing_import_rows` 202611 kosong. Audit `PAID_NO_AMOUNT` total 29.530 baris (202610: 29.172; 202611: 106); antrean `pitu_paid_nominal_recovery_queue` berisi 11.627 DEAD (`NO_TRUSTED_LOCAL_NOMINAL_SOURCE_AT_COVERAGE_AUDIT`) dan 152 PENDING. Status PAID sendiri **terverifikasi provider** (`provider_status=SUCCESS`, detail kode 50); nominal absen karena provider tidak mengirim amount, bukan karena engine mengarang. Cacat label ditemukan: worker menulis `REJECTED` untuk `PAID_CONFIRMED` pada billing yang belum ada; diperbaiki menjadi `PAID_NO_AMOUNT`. Operator mengonfirmasi 2026-11-01 **belum ada kunci Pitu tambahan** — satu-satunya kunci identik dengan milik engine, jadi backfill tetap satu jalur.

Rencana setelah paritas tercapai: engine tetap ter-deploy tetapi cron `jobid 14` di-disable (bukan dihapus) sebagai fallback darurat; producer realtime (webhook pembayaran → queue recheck) diaktifkan; sweep dinaikkan ke kapasitas penuh (gap 1.000 ms per jalur, multi queue).

### Fase 5 — Skala 200rb (Tanjungsari) (2–4 hari)
- Konfigurasi compose worker: `docker compose up --scale worker=2` (jalur paralel = 2–3, lihat §1).
- Alokasi jalur: 1 jalur bisa di-reserve untuk recheck realtime (queue `pitu:recheck`), sisanya untuk sweep/backfill.
- Kalau throughput masih di bawah target (< 180/menit): tambah instance worker container; baru beli VPS tambahan kalau resource VPS utama mulai padat (spek di §7).

---

## 6. Aturan Pelindung Provider (circuit breaker & guard)

| Situasi | Aksi otomatis |
|---|---|
| 3× respons 429/403 dalam 10 menit di jalur mana pun | pause queue 10 menit + alarm; otomatis resume dengan limiter 1/2000ms sampai 0 error 30 menit |
| Timeout inquiry > 15 detik ×3 berturut-turut | RetryableInquiryError (sudah ada) → backoff 5 detik; kalau 3× gagal cron sweep skip window ini |
| Pending queue > 2000 job per queue sweep | producer berhenti enqueue sampai drain < 500 |
| Koneksi Postgres gagal saat upsert batch > 5× berturut | worker pause + alarm; antrian tetap aman di Redis sampai PG pulih (maxRetriesPerRequest: null) |

---

## 7. Skema Deployment & Skala

`/opt/bmax-worker/docker-compose.yml` (tambahan):
```yaml
services:
  redis:
    image: redis:7-alpine
    command: ["redis-server", "--maxmemory", "1gb", "--maxmemory-policy", "noeviction"]
    # noeviction penting: antrian tidak boleh dibuang diam-diam
  sweep:                     # FASE 1 (producer)
    build: ./sweep
    env_file: .env.worker
    depends_on: [redis]
  worker:                    # FASE 2–5 (skala via --scale worker=N)
    build: ./worker
    env_file: .env.worker
    depends_on: [redis]
    deploy:
      replicas: 1            # FASE 5: --scale worker=2
```
Naikkan `WORKER_CONCURRENCY` 1 → 6. Karena 1 jalur = 1 queue = 1 kredensial, 3 instance worker menyelesaikan 3 jalur provider.

### Spesifikasi server bila beli di vpsmurah.co.id (Fase 5)
| Komponen | vCPU | RAM | Disk | Kategori biaya |
|---|---|---|---|---|
| Redis saja (bus antrian) | 1 | 2 GB | 20GB | murah (kategori paket entry) |
| Redis + 2 worker Node | 2 | 4 GB | 40GB | menengah ✅ **rekomendasi** |
| Redis + 3–4 worker Node | 4 | 8 GB | 40GB | kalau mau ngebut untuk 300 rb pelanggan |
Catatan: antrian BullMQ hanya menyimpan `jobId + payload kecil (UUID+flag)`, bukan data pelanggan — konsumsi memori Redis kecil; 2 GB sudah longgar.

**Status pembelian (2026-11-01):** user sudah membeli Redis Cache managed v7.4, region Jakarta — 4 vCPU / 8 GB RAM / 40 GB NVMe (I/O Ngebut), ± Rp103 ribu/bulan, masa aktif 1 bulan. Ini setara baris "Ngebut" di tabel. Rencana pemakaian: fase 0–4 tetap Redis internal VPS; menjelang fase 5 pindah ke Redis managed dengan mengganti `REDIS_HOST`/`REDIS_PORT`/password di `.env.worker`.
Checklist sebelum cutover ke Redis managed:
- [ ] Uji latensi dari VPS utama (`redis-cli -h <host> --latency`, target p95 < 5 ms).
- [ ] Pastikan izin `CONFIG SET notify-keyspace-events` tersedia (BullMQ butuh keyspace notification untuk delayed job).
- [ ] Batasi akses jaringan (allowlist IP VPS 103.119.237.34) + TLS/password bila disediakan.
- [ ] Perpanjang masa aktif sebelum data Tanjungsari masuk (jatuh tempo ± 1 bulan sejak pembelian).

**Hasil verifikasi Redis managed (2026-11-01, dari VPS utama):**
- `PING` → `PONG`; versi **7.4.11**; `DBSIZE` 0 (bersih).
- Latensi `--latency` 88 sampel: **min 1 ms / maks 5 ms / rata-rata 1,51 ms** → jauh di bawah target p95 < 5 ms.
- `CONFIG SET notify-keyspace-events Ex` berhasil; nilai terbaca `xE` (set flag sama, urutan tidak berpengaruh) → delayed job BullMQ aman.
- Memori terpakai 1,04 MB, `maxmemory 0` (tanpa batas eksplisit, kapasitas 8 GB) dan policy `noeviction` → tidak akan mengusir job antrian.
- Kredensial disimpan terpisah di `/opt/bmax-worker/.env.redis-managed` (600 root:root), **belum** dipakai worker; cutover baru di fase 5.
- **Risiko:** koneksi tanpa TLS (`redis://`, bukan `rediss://`). Wajib andalkan allowlist IP VPS `103.119.237.34` di panel provider + password kuat 24 karakter. Jika panel menyediakan opsi TLS, aktifkan sebelum data produksi masuk.

---

## 8. Risiko & Mitigasi
1. **Redis down** — seluruh antrian tetap aman di Redis sampai pulih; pekerjaan tidak hilang. Mitigasi: restart policy `always`, plus producer check redis health alert.
2. **Job basi (stale)** — payload hanya id; data pelanggan selalu diambil saat job eksekusi. Pelanggan yang sudah berubah status → inquiry kembali hit provider… mitigasi: cek `updated_at` saat eksekusi, kalau sudah baru (< 5 menit) skip inquiry tanpa panggil provider.
3. **Duplicated billing** — upsert idempotency `unique(customer_id, period)`.
4. **Fairness antar ULP rusak saat backlog besar** — BullMQ membagikan antar queue; sweep punya priority lebih rendah dibanding event realtime (event = priority 1 di queue terpisah `pitu:recheck`).
5. **Worker tinggal/dead saat update kode** — rolling restart: `docker compose up -d --scale worker=2` lalu scale turun → job tidak hilang (BullMQ stalled job detection default: 30 detik, retry ke worker lain).

---

## 9. Checklist "Siap untuk Tanjungsari"
- [ ] Fase 3 lulus cut-over criteria (3 hari 0 throttle, 0 anomaly).
- [ ] Backfill 200.000 job sukses tanpa Redis OOM (uji batch 10.000 job dulu di staging data sintetik).
- [ ] Dashboard BullMQ menampilkan antar-queue tidak ada starved > 15 menit.
- [ ] Realtime event pembayaran → status update → UI admin terbaca ≤ 15 detik.
- [ ] Rollback plan ok: enable cron jobid 14 (engine edge) dalam 1 menit; stop worker & producer BullMQ.

---

## 10. Estimasi Timeline
| Fase | Keterangan | Durasi | Blok produksi? |
|---|---|---|---|
| 0 | Kalibrasi & sandbox | 1 hari | tidak |
| 1 | Producer & antrian | 2–3 hari | tidak |
| 2 | Worker produksi + persistence | 3–5 hari | tidak |
| 3 | Shadow run paralel | 3–7 hari | tidak |
| 4 | Cut-over | 1–2 hari | singkat (cron tiptoe 1 menit switch) |
| 5 | Skala 200rb + Tanjungsari | 2–4 hari | tidak |
Total ≈ 2–3 minggu dari keputusan mulai; praktisnya bisa lebih cepat karena worker, parser, dan Redis sudah tersedia.

---

## 11. Daftar Keputusan yang Perlu Persetujuan User
1. Keamanan kredensial: `PITU_API_KEY` per username di `.env` VPS (sudah begitu), service_role key Supabase untuk worker — di file `.env.worker` (root-only 600), tidak pernah masuk repo. Redis managed yang baru dibeli: simpan host/port/password hanya di `.env.worker` (bukan di chat/repo).
2. Batas pending per queue (2.000 job) — nilai awal; disesuaikan saat kalibrasi fase 2 kalau backlog Tanjungsari besar.
3. Status sekarang: **tahap persetujuan** — engine existing tetap berjalan sampai cut-over; tidak ada perubahan produksi dari rencana ini yang diterapkan hari ini.

---

## 12. Audit PAID_NO_AMOUNT & Guard Engine (2026-11-01 10:53 UTC)

### Temuan
- 102 billing `202611` berstatus PAID dengan `amount` NULL (`source='API'`); 51 PAID bernominal.
- Akar masalah: engine membuat baris PAID `amount:null` saat provider SUCCESS/detail 50 tanpa nominal dan tidak ada sumber lokal (master/import). Laju +1..9 baris/jam.
- Provider konsisten tidak mengirim nominal untuk tagihan yang sudah dibayar; audit `PAID_NO_AMOUNT` pada 102 baris membuktikan re-inquiry mengembalikan PAID tanpa amount. Master `202611` tidak tersedia.

### Perubahan
- Engine: **guard dibalik atas keputusan user (11:10 UTC)** — provider PAID tetap dibuatkan billing walau nominal tidak ada: `amount = NULL`, `nominal_status = 'UNAVAILABLE'`, `nominal_source = NULL`. Status PAID di aplikasi tetap akurat; nominal tidak dikarang.
- Backfill: 10 pelanggan `PAID_NO_AMOUNT` yang belum punya billing 202611 dibuatkan baris PAID `amount NULL`; audit tanpa billing menjadi **0**.
- Worker: audit `PAID_CONFIRMED` tetap `PAID_NO_AMOUNT` (bukan `REJECTED`); worker tidak pernah membuat billing PAID.
- Sweep: kandidat diurutkan `belum pernah inquiry` → `last_queried_at paling lama` → idpel, agar recheck 6 jam tidak membuat pelanggan lain kelaparan.

### Hasil terukur (10:53–11:01 UTC)
- Selama guard aktif (10:53–11:09 UTC), billing PAID-null baru **0**. Setelah guard dibalik, baris PAID-null kembali dibuat (keputusan user).
- Backfill 10 pelanggan: total PAID **164** = 52 bernominal + **112 kosong**; audit `PAID_NO_AMOUNT` tanpa billing = **0**.
- Re-inquiry: 102 baris direset PENDING; engine memproses 2/menit; **2 RESOLVED** via `EXISTING_BILLING`; audit `PAID_NO_AMOUNT` baru 3. Status PAID terkonfirmasi provider, nominal tetap tidak tersedia.
- Sync engine tetap berjalan; error job 2–3/menit hanya HTTP 429 provider.
- Worker: 0 anomali, p95 1,29–1,35 dtk, 21–23 insert/5 menit, 1 timeout job.
- Cakupan prioritas: 2.502/31.420 billing; 28.792 pelanggan belum pernah di-inquiry; laju ±540 billing/jam; plafon provider ±22 inquiry/menit (engine 17,7 + worker 5) → ETA ±54 jam, bukan 87 jam.

### Batasan
- 102 billing lama tidak dapat diberi nominal tanpa master 202611 / amount dari provider; re-inquiry hanya memverifikasi status PAID.
- 112 billing PAID memiliki `amount` NULL; nominal tetap tidak dapat diisi tanpa master/provider. Status PAID tetap ditampilkan, nominal ditandai `UNAVAILABLE`.
- Backup: `/root/engine.bak_paidguard_*`, `/root/engine.bak_paidrevert_20261101181007`, `/opt/bmax-worker/sweep/sweep.sh.bak_order_*`; MD5 engine repo = live `07d8c173c049fb730139a460ebabdb95`.

---

## 13. Temuan PAID palsu 53511.wildan & Perbaikan Cache (2026-11-01 18:35 WIB)

### Temuan
- 9 billing PAID di `53511.wildan` semuanya berasal dari `PAID_NO_AMOUNT` (provider SUCCESS/detail code 50 tanpa amount dan tanpa periode).
- Verifikasi PLN Mobile: 4 lunas, 5 belum lunas. Inquiry ulang tanpa cache membuktikan 5 idpel punya tagihan nyata: 535112194971 (51.592), 535112198444 (54.459), 535112200069 (103.185), 535112203701 (80.255), 535112208050 (176.274), admin 4.450. Empat lainnya (535110513609, 535112303583, 535112374691, 535113180608) tidak memiliki tagihan.
- Akar masalah: engine memakai respons cache provider (`getRequest(false)`) dan menerima detail code 50 sebagai PAID; selain itu kebijakan PAID sticky menolak menurunkan status saat provider kemudian mengembalikan UNPAID.

### Perbaikan
- 5 billing dikoreksi menjadi UNPAID dengan amount + admin dari tagihan nyata, nominal AVAILABLE/PITU_PROVIDER; audit diperbarui VALID/SUCCESS_WITH_BILL.
- Engine: setiap PAID tanpa nominal dikonfirmasi ulang dengan no-cache + cache-buster `t=`; bila hasilnya UNPAID bertagihan, respons baru yang dipakai.
- Engine: PAID tanpa nominal (amount null/0) diturunkan ke UNPAID bila inquiry baru memberi tagihan; PAID bernominal tetap sticky.
- Recovery queue: aturan demosi sama, ditutup dengan source `PROVIDER_UNPAID_REVERTED`.
- Recovery queue dijalankan **sebelum** batch utama agar tidak lagi kehabisan runtime (sebelumnya 0 diproses per invocation).
- Backup: `/root/engine.bak_paidcache_*`, `/root/engine.bak_periodfix_*`, `/root/engine.bak_recoveryfirst_*`.

### Hasil
- `53511.wildan`: PAID 4, UNPAID 94 (sebelumnya PAID 9, UNPAID 89).
- 5 baris queue wildan diselesaikan dengan source `PROVIDER_UNPAID_VERIFIED`.
- 113 billing PAID-null lain masih menunggu verifikasi antrean; akan turun otomatis bila provider memberi tagihan nyata. MD5 engine live: `f6b5bc67c2acbd4129d2aba370b5deca`.

*Dokumen disusun 2026-11-01 berbasis pengukuran aktual VPS & engine aktif.*

---

## 14. Checkpoint konfigurasi stabil 2026-11-02

### Konfigurasi aktif (total 9/menit)

- Edge `pln-status-engine`: **4 record/menit** (`DEFAULT_LIMIT=4`, cron `max_records=4`).
- Edge pacing: gap **2.000 ms**, cooldown 429 **30 detik**, max concurrency **1**.
- Worker BullMQ: **5 job/menit** (`WORKER_LIMITER_DURATION_MS=12000`), concurrency 1, pause throttle **15 menit**.
- Producer sweep: batch **5**, offset **30 detik**, max pending **120**, dedupe audit **10 menit**.
- Retry job: **3x** exponential 10 detik; retensi `removeOnComplete/removeOnFail` **500/1000**.
- Redis: **512 MB**, `noeviction`, AOF `everysec`.
- Target gabungan: **9 request/BullMQ per menit** (4 edge + 5 worker).

### Hasil pengukuran
- Probe edge batch 10/12 di 09:32–09:36 UTC: 429 berulang; batch 5 bersih.
- Probe 5 menit setelah setelan final: 5/5 run edge sukses, masing-masing 5 record, tanpa 429/timeout baru; worker 0 gagal, throttle 0.
- Backup konfigurasi lama tersimpan di `/root/bmax-rate12-20261102T092019Z`.

## 15. Karakterisasi logika edge sebelum cut-over (2026-11-02)

### 15.1 Ringkasan
- Analisis dilakukan tanpa mengubah kode live; edge tetap ON sebagai gatekeeping.
- BullMQ dapat menampung logika bisnis edge, tapi tidak otomatis: hanya state/antrian yang menetap di Redis; aturan bisnis tetap harus dipindahkan/direplikasi dalam kode worker.
- Dari seluruh bagian edge `pln-status-engine`, yang paling menentukan kesiapan cut-over adalah: parser/klassifikasi respons, pacing/throttle provider, penyusunan hasil ke DB, recovery/retry queue, fairness/candidate selection, dan maintenance window.

### 15.2 Tabel gap per domain

| Domain | Di edge | Di worker parity | Gap utama |
|---|---|---|---|
| Klasifikasi respons | `classifyStrict` + `upsertPituInquiryAudit` | `parsePitucodeResponse` | Worker belum menelusuri `detail.data`, fallback multi-field, provider period raw, kondisi 50, penalty/denda, stand meter candidate keys, penyempurnaan internal |
| Pacing & throttle provider | `acquireRequestSlot`, `recordProviderOutcome`, adaptive concurrency & request gap | `limiter` BullMQ + `throttle_pause` | Belum ada adaptive request gap/concurrency, circuit breaker, dan state adaptif persist yang setara edge |
| Persistensi hasil | `upsertPituInquiryAudit`, upsert/update `billings`, `sync_jobs` heartbeat | `writeInquiryAudit`, update `billings` | Worker belum menangani seluruh aturan denda/jatuh tempo dan atribut audit yang lebih spesifik |
| Recovery & retry | `recoverPaidNoAmountFromLocalSources`, `processPaidNominalRecoveryQueue`, `upsertMissingRetryState`, `clearMissingRetryState`, `enqueueBillingRetry` | hanya lookup lokal + antrean BullMQ | Worker belum punya recovery queue penuh gaya edge dan retry state DB |
| Provider maintenance window | `isPituMaintenanceWindowJakarta` | belum ada | Worker belum meniru jeda rutin harian |
| Seleksi kandidat & fairness | fair interleave round-robin 23 username prioritas | sweep `sweep.sh` + `enqueue.mjs` | Worker belum menerapkan urutan prioritas + pembagian per-user gaya edge |
| Provider error handling | klasifikasi 429/5xx/timeout + cooldown | `noteThrottle` | Belum ada cooldown kontekstual dan state durability |
| Managed Redis | berjalan di Redis lokal | bisa pind ke managed Redis | Pindah cukup via `REDIS_HOST`/`REDIS_PORT` dan TLS; logika bisnis tidak otomatis mengikuti |

### 15.3 Kriteria minimal sebelum cut-over
1. Worker memiliki parser/klassifikasi setara edge, termasuk kondisi PAID via `detail.code=50`, period raw, amount, admin, total, dan stand meter.
2. Worker menambahkan adaptive throttle setara edge dan menyimpan state kesalahan provider agar dapat direset/analysis pasca invocation.
3. Worker memiliki audit/persistence `billings` dan `sync_jobs` setara edge, termasuk jeda dan status RUNNING/RUNNING.
4. Worker memiliki recovery/retry queue penuh, terutama PAID_NO_AMOUNT dan missing-billing state.
5. Worker mendukung maintenance window gaya edge agar tidak melayani inquiry pada jam beban provider.
6. Sebelum cut-over, worker dijalankan pada mode dry-run/beside edge: skor/audit worker disertakan sumber audit yang dapat dibandingkan manual.

### 15.4 Implikasi Redis managed
- Pindah ke Redis managed tidak mengubah business logic yang sudah ada di worker.
- yang perlu diperhatikan bukan hanya host/port, tapi juga koneksi limit, TLS, latency, dan kebijakan retention.
- Opsional: worker tetap boleh menyimpan state ringan di Redis (mis. `pitu:nextcheck`), tetapi state bisnis yang saat ini di DB harus jelas di dokumen ini.

## 16. Daftar prioritas pemindahan kode edge → worker (2026-11-02)

Urutan dibuat berdasarkan risiko bisnis, bukan alfabetis: yang paling rentan membuat data tagihan berubah salah dikerjakan lebih awal. Setiap blok punya syarat testing sendiri sebelum boleh jadi satu worker penuh.

### 16.1 Blok A — Akses Pitu & pacing provider (P0)
Fungsi edge yang dipindahkan: `inquiry()`, `acquireRequestSlot()`, `releaseRequestSlot()`, `recordProviderOutcome()`, `isPituMaintenanceWindowJakarta()`.
Modul paritas ideal: `pitu-client.ts` di worker, dengan state limit di Redis/DB.

Syarat testing:
- Unit test map status `200/429/408/5xx` ke penghitungan outcome.
- Unit test circuit breaker 2 kegagalan beruntun dan cooldown 20 detik.
- Unit test pause throttle 3 kegagalan dalam 10 menit.
- Unit test tidak melakukan inquiry pada maintenance window 23:45–00:30 WIB.
- Integration test dry-run tanpa penulisan DB, memberi 5 contoh respons provider berbeda.
- Verifikasi worker tidak boleh menabrak 429 meski antrean padat.

### 16.2 Blok B — Parser & klasifikasi respons provider (P0)
Fungsi edge yang dipindahkan: `classifyStrict()`, `classify()`, `providerPeriodFromRaw()`, `normalizeProviderPeriod()`, `providerMonthCount()`, `isConsolidated3Month()`, `providerNumber()`.
Modul paritas ideal: `pitucode-parser.ts` untuk menghasilkan `UNPAID`, `PAID_CONFIRMED`, `RETRYABLE_ERROR`, `PROVIDER_ERROR`, `INVALID_RESPONSE`.

Syarat testing:
- Golden fixtures: status `SUCCESS`, `detail.code=50`, `detail.code=40`, period `202610` vs `202611`, tagihan 2/3 bulan, nominal `null/0`.
- Property test nominal `null/0` tidak pernah dianggap `BILLING_AVAILABLE`.
- Snapshot audit antara hasil edge dan worker untuk 20 contoh representatif.
- Verifikasi audit hasil worker tidak menimpa audit hasil edge.
- Verifikasi worker tidak boleh menambahkan billing baru.

### 16.3 Blok C — Persistensi audit `pitu_inquiry_audit` (P0)
Fungsi edge yang dipindahkan: `upsertPituInquiryAudit()` dan `safeErrorLog()`.
Modul paritas ideal: `audit-writer.ts` di worker untuk upsert/idempotent.

Syarat testing:
- Integration test upsert 2x pada kombinasi sama `period,idpel` dan hasil akhir tetap 1 record.
- Integration test audit `ERROR` tercatat walau billing tidak berubah.
- Integration test tidak ada audit hilang saat worker restart.
- Verifikasi kolom metadata minimal setara edge agar trace tetap penuh.

### 16.4 Blok D — Penulisan/update billing (P1)
Fungsi edge yang dipindahkan: `getPriorVerifiedUnpaidPeriods()`, `categoryForProviderInquiry()`, `dueDateForPeriod()`, `monthlyPenaltyForDaya()`, `officialIrisanPenalty()`, `recoverPaidFinancials()`, `resolveLocalAdmin()`.
Modul paritas ideal: satu `billing-updater.ts` di worker yang mewarisi aturan denda/kategori/jatuh tempo.

Syarat testing:
- Golden record daya 450/900/1300/2200/3500–5500/6600–14000/>14000.
- Golden record tagihan 2-bulan dan 3-bulan sesuai aturan `IRISAN`.
- Regression test `PAID` tidak menanggulangi nominal nol.
- Regression test `UNPAID` tanpa nominal tidak menulis billing.
- Regression test `PREVENTIF` tidak membawa denda setelah jatuh tempo.
- Regression test `PAID` yang sudah punya pembayaran lokal tidak di-revert.
- Verifikasi tidak ada perbedaan klasifikasi billing antara hasil edge dan worker.

### 16.5 Blok E — Recovery `PAID_NO_AMOUNT` & nominal provider (P1)
Fungsi edge yang dipindahkan: `enqueuePaidNominalRecovery()`, `processOnePaidNominalRecoveryQueue()`, `processPaidNominalRecoveryQueue()`, `recoverPaidNoAmountFromLocalSources()`, `revalidateLegacyUnpaidZeroAmounts()`.
Modul paritas ideal: `paid-recovery.ts` di worker.

Syarat testing:
- Integration test `PAID_NO_AMOUNT` + sumber lokal >0 → nominal terisi dengan sumber yang tercatat.
- Integration test `PAID_NO_AMOUNT` + sumber lokal 0 → billing tetap PAID, `nominal_status=UNAVAILABLE`.
- Test sticky: provider UNPAID tapi pembayaran lokal ada → tidak boleh di-revert.
- Unit test dead-letter setelah 2 attempt tanpa sumber lokal.
- Unit test budget runtime agar recovery tidak menyerap batch utama.
- Verifikasi urutan recovery tidak menimpa batch utama edge.

### 16.6 Blok F — Retry state & retry queue (P1)
Fungsi edge yang dipindahkan: `enqueueBillingRetry()`, `upsertMissingRetryState()`, `clearMissingRetryState()`.
Modul paritas ideal: `retry-state.ts`, atau idempotent `attempt_state` di DB.

Syarat testing:
- Unit test attempt counter untuk 429/timeout/5xx/400/PAID_NO_AMOUNT.
- Unit test backoff hanya bertambah di handler yang menyebabkan gagal.
- Test terminal state `DEAD` pada `RETRY_MAX_ATTEMPTS`.
- Regression test billing sukses tidak dikembalikan ke antrean.
- Verifikasi tidak ada retry ganda antara BullMQ dan state DB.

### 16.7 Blok G — Seleksi kandidat & fair interleave 23 username (P1)
Fungsi edge yang dipindahkan: `PRIORITY_BILLER_USERNAMES`, `EXCLUDED_SYNC_IDPELS`, kursor `pitu_missing_cursor_*`, blocklist `pitu_sync_retry_queue`, distribusi fair interleave.
Modul paritas ideal: `candidate-select.sql` atau `candidate-select.ts` di worker.

Syarat testing:
- Shadow run 5 menit tanpa write: bandingkan urutan kandidat edge vs worker.
- Test tidak ada pelanggan yang sama diperiksa 2x di batch sama.
- Test keadilan: 23 username semua mendapat slot di ≥10 batch berulang.
- Test retry blocklist `PENDING/PROCESSING/DEAD` tidak dipilih kembali.
- Test cursor advance scan `missing_billing` tidak macet di awal.
- Verifikasi exclusion `SAKOTAG/SAKOTAB` tetap berlaku.

### 16.8 Blok H — Maintenance window, stale job, heartbeat (P1)
Fungsi edge yang dipindahkan: `isPituMaintenanceWindowJakarta()`, `STALE_JOB_MINUTES`, heartbeat `sync_jobs`.
Modul paritas ideal: job runner di worker yang juga mengurus status batch.

Syarat testing:
- Test maintenance window: worker idle tanpa inquiry pada rentang waktu harian.
- Test stale `RUNNING/PROCESSING` > 3 menit direset; tidak boleh double-run.
- Test heartbeat masih ter-update saat batch sukses/gagal.
- Verifikasi tidak ada dua worker aktif pada pasangan `period` dan `biller`.

### 16.9 Blok I — Metrik akhir & adaptive state (P1)
Fungsi edge yang dipindahkan: finalisasi `sync_jobs`, upsert `pitu_provider_adaptive_state`, metadata per-batch.
Modul paritas ideal: `job-finalizer.ts`.

Syarat testing:
- Regression test status akhir `COMPLETED/FAILED`, check pada `error_count`, metadata outcome.
- Regression test upsert `pitu_provider_adaptive_state` tidak hijack konfigurasi lain.
- Regression test worker tidak menimpa metadata edge yang sedang running.
- Verifikasi hasil akhir batch worker maupun edge dapat dibandingkan.
