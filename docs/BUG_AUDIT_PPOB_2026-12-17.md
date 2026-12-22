# Audit Bug & Perbaikan — 17 Desember 2026

## Ruang lingkup
Audit difokuskan pada alur berisiko tinggi yang baru berjalan: PPOB (edge function
`ppob-iak`, RPC `phase_120`, repository/UI Android), integrasi tombol Bayar → PPOB,
serta jalur error/uang. Audit ini bukan audit menyeluruh seluruh layar aplikasi.

## Bug ditemukan & diperbaiki

### 1. Sinkronisasi LUNAS ke monitoring tidak pernah diulang bila gagal
- **Lokasi:** `supabase/functions/ppob-iak/index.ts` (`syncMonitoringPaid`).
- **Masalah:** `admin.rpc('ppob_sync_monitoring_paid', ...)` mengembalikan objek
  `{ data, error }` tanpa melempar exception; error diabaikan. Selain itu, aksi
  `status` langsung return untuk transaksi `SUCCESS` sebelum sinkronisasi dicoba,
  sehingga bila sinkronisasi pertama gagal setelah IAK sukses, tagihan monitoring
  tidak pernah menjadi PAID.
- **Perbaikan:** error RPC sekarang diperiksa dan dicatat; sinkronisasi diulang
  secara idempoten saat `status`/`pay` idempotent mendapati transaksi `SUCCESS`.
- **Verifikasi:** edge `ppob-iak` dideploy ulang (SHA-256 lokal = remote), probe
  edge merespons `PPOB_DISABLED` 403 normal (modul baru termuat tanpa error).

### 2. Race `ref_id` yang sama lintas user bisa membocorkan transaksi user lain
- **Lokasi:** `supabase/migrations/phase_121_ppob_ref_guard.sql`,
  `supabase/functions/ppob-iak/index.ts` (`action = pay`).
- **Masalah:** bila dua user mengirim `pay` dengan `ref_id` sama hampir bersamaan,
  request kedua yang kalah advisory lock menerima `already=true` beserta baris
  transaksi milik user pertama.
- **Perbaikan:** RPC `ppob_begin_payment` menolak existing ref milik user lain dengan
  `PPOB_REF_FORBIDDEN`; edge memeriksa `user_id` sebelum mengembalikan `already`
  dan memetakan error tersebut ke HTTP 403 `FORBIDDEN`.
- **Verifikasi:** migrasi phase 121 dry-run ROLLBACK lalu diterapkan; uji rollback
  dua user aktif membuktikan user pertama `already=false`, user kedua mendapat
  `ERROR: PPOB_REF_FORBIDDEN`. Tidak ada perubahan tersisa di database.

### 3. Error HTTP edge ditampilkan sebagai JSON mentah ke pengguna
- **Lokasi:** `app/src/main/java/com/example/ppob/domain/PpobErrorMessage.kt`,
  `PpobRepository.kt`.
- **Masalah:** `functions.invoke` melempar `RestException` untuk status non-2xx
  dengan body JSON edge di dalam pesan exception. `friendlyError` lama hanya
  mencocokkan substring kode tertentu; kode seperti `INSUFFICIENT_BALANCE`,
  `FEE_OUT_OF_RANGE`, `IAK_REJECTED`, `PPOB_DEPOSIT_*` dari topup claim, dan
  pesan Indonesia dari server tampil sebagai JSON mentah.
- **Perbaikan:** parser mengekstrak `code`/`message` JSON (termasuk JSON yang
  terbungkus prefix exception dan string escape), memprioritaskan pesan server
  yang sudah dilokalkan, lalu fallback ke peta kode lama.
- **Verifikasi:** unit test `PpobErrorMessageTest` 6/6 lulus.

### 4. Saldo tidak di-refresh setelah pembayaran gagal & kartu hasil gagal tidak tampil
- **Lokasi:** `PpobRepository.pay`.
- **Masalah:** refresh `loadHome` hanya saat `result.success`; ketika edge
  mengembalikan HTTP 422 berisi transaksi `FAILED` (setelah refund), exception
  membuat UI hanya menampilkan banner error dan saldo tetap terlihat terpotong.
- **Perbaikan:** body error terstruktur ber-`status` transaksi di-parse menjadi
  `PpobPayResult` sehingga UI menampilkan kartu “Pembayaran Gagal” + ref; refresh
  saldo dilakukan saat status final dan saat server merespons error HTTP.
- **Verifikasi:** kompilasi Kotlin + unit test PPOB lulus.

### 5. Notifikasi top-up pending berwarna hijau sukses
- **Lokasi:** `app/src/main/java/com/example/ppob/ui/PpobScreen.kt`
  (`PpobSelfTopUpScreen`).
- **Masalah:** `Cek Notifikasi` selalu menampilkan `PpobNotice(..., PpobTone.SUCCESS)`,
  termasuk saat dana belum terdeteksi (`verified=false`) atau saat hanya membuka
  halaman IAK.
- **Perbaikan:** tambah state `noticeTone`; sukses verifikasi = SUCCESS, dana belum
  terdeteksi = WARNING, info halaman resmi = INFO.

## Tindak lanjut: Top up per user via Midtrans (Phase 122)
- Migrasi `phase_122_midtrans_topup.sql` diterapkan ke produksi (aditif):
  tabel `ppob_topup_invoices`, RPC `ppob_midtrans_config`,
  `ppob_topup_invoice_settle`, `ppob_my_topup_invoices`.
- Edge `ppob-midtrans` terdeploy (SHA-256 lokal = remote
  `D696EF5D1A7516654BA96C523877C5144EBCBFD0D05F611C45633BCCB0242055`):
  create Snap (QRIS/VA), cek status GET Status API, webhook signature
  SHA-512 + settlement idempoten.
- Android `PpobSelfTopUpScreen` diubah ke alur invoice Midtrans (buat tagihan,
  buka pembayaran, cek status, riwayat invoice). Unit test PPOB jadi 25/25
  lulus (`PpobMidtransTest` 4). Detail: `docs/PPOB_MIDTRANS_TOPUP.md`.
- Tanpa Vault `MIDTRANS_SERVER_KEY`/`MIDTRANS_ENV`, edge mengembalikan
  `503 MIDTRANS_NOT_CONFIGURED` (tidak bocor ke klien).
- RPC settle diuji rollback di produksi: mismatch nominal ditolak, kredit
  wallet + ledger sekali, panggilan kedua idempoten (`already=true`).
- Build release R8 sukses; `app-release-2.7.0-ppob-midtrans.apk`
  (6.945.917 byte, SHA-256 `E2FF1A9D2D927787682813A52A30A33168556DD934D098F79C8FFB6EEA62FE95`)
  terpasang di OPPO CPH2755; layar top up Midtrans tampil dan pesan
  `PPOB_DISABLED` ramah saat fitur masih nonaktif.

## Catatan risiko desain (sudah digantikan untuk top up user)
- Top up mandiri lama memverifikasi kenaikan saldo deposit IAK agregat (satu akun owner).
  User yang lebih dulu menekan `Cek Notifikasi` dengan nominal ≤ delta dapat
  menerima kredit meski bukan pembayar; kelebihan delta di luar nominal yang
  diklaim juga di-reset oleh baseline. Ini keterbatasan API IAK (tidak ada top up
  per-user/webhook); solusi penuh memerlukan payment gateway QRIS/VA per-user atau
  sub-akun deposit IAK. Tidak diubah otomatis karena mengubah keputusan produk.

## Verifikasi akhir
- Unit test PPOB (termasuk regresi error parser): 21/21 lulus
  (`PpobDtoDecodeTest` 3, `PpobErrorMessageTest` 6, `PpobFeePolicyTest` 6,
  `PpobIakDepositRulesTest` 6).
- Edge function terdeploy dengan SHA-256 sama dengan sumber lokal.
- Database produksi bersih: `ppob_settings.enabled=false`, `pay_enabled=false`,
  transaksi/topup/ledger/saldo/baseline = 0.
- Build release R8 sukses (32m 25s); `app-release-2.7.0-ppob.apk` diperbarui
  (6.945.917 byte, 17 Des 2026 15:30 WIB, versionCode 30, versionName
  2.7.0-ppob) dan terpasang/terverifikasi berjalan di perangkat OPPO CPH2755
  (`ed2ec207`).
- Perubahan schema: hanya penggantian fungsi `ppob_begin_payment` via
  `supabase/migrations/phase_121_ppob_ref_guard.sql` (aditif, tanpa tabel baru).
