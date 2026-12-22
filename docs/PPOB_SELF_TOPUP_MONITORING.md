# Top Up Mandiri IAK, Font Baru, dan Sinkronisasi Lunas ke Monitoring (Phase 120)

> **Status (17 Des 2026):** layar top up user kini memakai invoice Midtrans per
> user (lihat `docs/PPOB_MIDTRANS_TOPUP.md`). Edge `ppob-iak` `topup_claim` dan
> RPC `ppob_self_topup_claim` masih ada di server tetapi tidak lagi dipanggil UI.
> `ppob_settings.enabled` dan `pay_enabled` tetap `false` di produksi.

## Ringkasan perubahan

### 1. Top up mandiri semua user (tanpa pengajuan/approval admin)
- Tombol **Isi Saldo** di hub PPOB (satu-satunya tombol; tile ganda dihapus)
  membuka layar **Top Up Deposit** untuk semua user.
- Layar menampilkan formulir resmi IAK: `Kode Deposit`, `Nominal`,
  `Biaya Layanan`, `Jumlah Transfer`, tombol **Cek Notifikasi** dan
  **Pindai QRIS**.
- **Pindai QRIS** langsung membuka halaman resmi IAK
  `https://iak.id/webapp/deposit/topup` (Chrome/browser).
- **Cek Notifikasi** memanggil edge `topup_claim`:
  1. Edge memanggil **Check Balance API resmi IAK**.
  2. RPC `ppob_self_topup_claim` membandingkan saldo IAK dengan baseline
     (`ppob_iak_balance_state.last_balance`, dikurangi `selling_price` setiap
     pembayaran sukses).
  3. Bila selisih >= nominal, top up otomatis `APPROVED`, saldo user langsung
     bertambah lewat ledger (`TOPUP`), tanpa admin.
  4. Bila dana belum masuk, catatan `PENDING` disimpan; user tinggal menekan
     Cek Notifikasi lagi setelah membayar.
- Kode deposit unik; satu kode tidak bisa dipakai akun lain. Retry dengan kode
  yang sama mengembalikan status yang sama (idempoten).

Catatan resmi IAK: top up deposit tidak tersedia lewat API; QRIS/kode deposit
dibuat di halaman resmi iak.id. Aplikasi hanya membuka halaman resmi tersebut
dan memverifikasi pertambahan saldo lewat Check Balance.

### 2. Sinkronisasi status lunas ke monitoring
- Setelah `pay-pasca` sukses, edge memanggil RPC
  `ppob_sync_monitoring_paid(idpel, period_codes, ref_id, serial)`.
- RPC menandai baris `public.billings` milik pelanggan (IDPEL cocok) pada
  periode IAK (`period_codes`, fallback periode aktif) menjadi `PAID`,
  `synced_at=now()`, dan `external_reference=ref_id`.
- Baris `IRISAN_CARRY` tidak disentuh agar guard transisi IRISAN tetap aman.
- Perubahan ini memicu Realtime monitoring yang sudah ada sehingga dashboard,
  saldo, daily collection, dan KPI ikut melihat status LUNAS.
- Periode IAK diambil dari `desc.tagihan.detail[].periode` pada respons inquiry
  resmi.

### 3. Tombol Bayar di Info Pelanggan & Tagihan
- **Info Pelanggan (CustomerDetailScreen)**: tombol **BAYAR** (primary) membuka
  rute PPOB dengan IDPEL terisi otomatis dan langsung inquiry di layar Bayar
  Listrik. Tombol **BUKA INVOICE** tetap ada sebagai aksi sekunder.
- **Daftar Tagihan (InvoicePaymentListScreen)**: tombol aksi pada kartu tagihan
  yang belum lunas berubah menjadi **Bayar** dan membuka PPOB dengan IDPEL
  otomatis; ketuk kartu tetap membuka invoice.
- Rute: `ppob?idpel={idpel}`; `PpobScreen(initialIdpel)` memulai di layar Bayar
  dan otomatis menjalankan inquiry.

### 4. Tampilan, font, ikon, istilah
- Font heading aplikasi diganti ke **Plus Jakarta Sans** (variable, OFL) dan
  body tetap **Inter**; ukuran/line-height default dinaikkan agar lebih jelas
  di semua halaman.
- Ikon Bayar Listrik Pascabayar memakai **ikon lampu** (`Lightbulb`); ikon
  petir dihapus dari tombol **Cek Tagihan** (hub maupun layar Bayar). Tile
  **PPOB** di Menu Operasional Cepat Dashboard dan widget **Status Tagihan
  Listrik** juga memakai ikon lampu (bukan petir lagi).
- Label peran **Mitra** diubah menjadi **Biller** di seluruh tampilan PPOB
  (nilai internal database tetap `MITRA` agar kompatibel).
- Tombol **Isi Saldo** ganda dihapus; tersisa satu tombol utama di kartu saldo.

## Database (phase 120)

`supabase/migrations/phase_120_ppob_self_topup_monitoring.sql`
- Kolom baru: `ppob_transactions.provider_deduct`; `ppob_topups.deposit_code`,
  `fee`, `total_transfer`, `iak_balance_after`, `auto_verified`.
- Tabel `ppob_iak_balance_state` (baseline saldo IAK, seed 0 sesuai saldo aktual).
- RPC: `ppob_self_topup_claim`, `ppob_admin_set_iak_balance_baseline`,
  `ppob_sync_monitoring_paid`; update `ppob_begin_payment` (simpan
  `selling_price`) dan `ppob_finish_payment` (kurangi baseline saat sukses).

## Verifikasi yang sudah dijalankan

- Migrasi phase 120 diuji kering (rollback) lalu diterapkan aditif.
- Uji SQL rollback:
  - begin payment menyimpan `provider_deduct=92752` (selling_price),
    finish sukses mengurangi baseline 500.000 -> 407.248.
  - klaim top up nominal 100.000 dengan saldo IAK 507.248 terverifikasi
    otomatis: wallet 206.048, ledger TOPUP, baseline 507.248; klaim ulang
    kode sama mengembalikan `already=true`.
  - klaim tanpa pertambahan saldo menjadi `PENDING` dan saldo tetap 0.
  - `ppob_sync_monitoring_paid` mengubah 1 baris tagihan UNPAID menjadi PAID
    (diuji rollback).
- Edge `topup_claim` dengan JWT user: HTTP 200, `verified=false` saat saldo IAK
  0, catatan PENDING dibuat; data uji `EDGETEST1` sudah dihapus.
- Tampilan & alur perangkat (OPPO CPH2755, Android 17, `ed2ec207`) setelah build
  APK 2.7.0-ppob:
  - Hub PPOB: ikon lampu pada kartu Bayar Listrik, tombol Cek Tagihan tanpa
    ikon petir, pill peran `Biller`, hanya satu tombol `Isi Saldo`.
  - Top up mandiri: formulir Kode Deposit/Nominal/Biaya Layanan/Jumlah Transfer,
    `Cek Notifikasi` untuk kode `E2E120` membuat catatan `PENDING` (Check
    Balance IAK 0) dan menampilkan pesan belum terdeteksi; `Pindai QRIS`
    membuka Chrome ke halaman resmi IAK.
  - Daftar Tagihan: tombol aksi kartu berubah menjadi `Bayar`; menekan Bayar
    membuka PPOB rute `ppob?idpel=535111193129` langsung ke layar Bayar dan
    otomatis inquiry (tagihan ditemukan, potongan saldo Rp 94.496).
  - Info Pelanggan (Detail Pelanggan `535111193129`): tombol `BAYAR` (primary)
    dan `BUKA INVOICE` (sekunder); menekan BAYAR membuka layar Bayar PPOB
    dengan IDPEL terisi dan inquiry berhasil.
  - Build final dipasang ulang: tile PPOB Dashboard menampilkan ikon lampu
    (`08-dashboard-tile-ppob-lampu.png`).
  - Bukti tangkapan layar di `docs/evidence/ppob-self-topup-20261215/`.
  - APK final: `app-debug-2.7.0-ppob.apk` (±34 MB, versionCode 30,
    versionName 2.7.0-ppob, package `id.bmax.smdk`).
- Data uji `E2E120` sudah dihapus; `ppob_settings.enabled=false`,
  `pay_enabled=false`; `ppob_topups/transactions/ledger/audit=0`; baseline
  saldo IAK 0; total saldo wallet 0.
- Catatan: pembayaran nyata ke IAK belum dijalankan karena deposit IAK saat ini
  Rp 0 (IAK akan menolak `pay-pasca`); sinkronisasi `billings` PAID terverifikasi
  lewat uji SQL rollback, dan pemanggilan edge `syncMonitoringPaid` terpasang di
  jalur `pay` dan `status` setelah IAK `SUCCESS`.

## Batasan yang perlu diketahui

- Model ini memakai satu akun/deposit IAK (Owner). Verifikasi otomatis berbasis
  selisih saldo agregat Check Balance; jangan membagikan kode deposit ke banyak
  user sekaligus dan hindari top up bersamaan. Jika saldo IAK diubah di luar
  aplikasi, Owner dapat menyetel ulang baseline lewat RPC
  `ppob_admin_set_iak_balance_baseline`.
- Untuk self-service penuh multi-user yang benar-benar teratribusi per user,
  diperlukan payment gateway per-user (QRIS/VA + webhook) atau dukungan IAK
  berupa akun/sub-akun deposit terpisah.
