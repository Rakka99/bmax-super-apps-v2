# Deposit IAK Resmi & Tampilan PPOB (Phase 119)

## Dasar resmi IAK

Referensi:
- Top Up Deposit: https://api.iak.id/developer/deposit/topup-deposit
- FAQ Top Up Deposit: https://api.iak.id/faq/faq
- Check Balance (prepaid core v2): https://api.iak.id/api/prepaid/core/v2/check-balance
- Halaman top up resmi: https://iak.id/webapp/deposit/topup

Fakta dari dokumentasi resmi:

1. **Top up deposit tidak tersedia lewat API.** Deposit dilakukan di halaman
   resmi iak.id (`Top Up`), login ke akun IAK. Aplikasi tidak boleh membuat
   Kode Deposit/QRIS sendiri karena berisiko dana tidak masuk ke deposit IAK.
2. Nominal default IAK: minimal Rp 100.000, kelipatan Rp 100.000, maksimal
   Rp 1.000.000. Nominal bebas hanya jika akun diberi izin khusus oleh IAK
   (`ppob_settings.iak_free_nominal`).
3. Biaya layanan ditampilkan terpisah; jumlah transfer = nominal + biaya
   layanan (contoh di halaman IAK: Rp 100.000 + Rp 705 = Rp 100.705).
4. Pembayaran via QRIS/transfer di halaman resmi IAK. Deposit setelah pukul
   21.00 WIB diproses IAK pada hari berikutnya.
5. Yang tersedia via API: **Check Balance**:
   `POST {prepaid}/api/check-balance` dengan
   `sign = md5(username + api_key + 'bl')`, respons `data.balance`.

## Implementasi aplikasi

### Backend (phase 119)

Tabel `public.ppob_iak_deposits`: catatan deposit IAK yang dibuat admin
(`deposit_code`, `method`, `nominal`, `fee`, `total_transfer`, `status`,
`iak_balance_after`, `verified_by`, audit).

RPC:
- `ppob_admin_iak_deposits()` — daftar catatan deposit (admin).
- `ppob_admin_record_iak_deposit(p_deposit_code, p_nominal, p_fee, p_method, p_note)` —
  mencatat deposit PENDING sesuai aturan nominal resmi IAK; kode deposit unik.
- `ppob_admin_verify_iak_deposit(p_id, p_approve, p_iak_balance, p_note)` —
  hanya OWNER; menandai VERIFIED/REJECTED dan menyimpan saldo IAK hasil
  verifikasi.

Edge function `ppob-iak`:
- Aksi baru `iak_balance` (khusus ADMIN/OWNER) → Check Balance API resmi IAK.
  Tidak memerlukan API top up deposit karena memang tidak ada.
- Aksi `inquiry`, `pay`, `status` tetap seperti phase 118.

### Alur aplikasi

Mitra:
- **Isi Saldo** menjelaskan bahwa dana masuk ke deposit IAK, bukan rekening
  pribadi. Metode QRIS IAK / Transfer Bank. Pengajuan menunggu verifikasi admin
  dan saldo baru bertambah setelah dana terverifikasi di deposit IAK.
- Nominal mengikuti aturan IAK: min Rp 100.000, kelipatan Rp 100.000.

Admin/Owner:
- Kartu **Saldo Deposit IAK** menampilkan saldo resmi dari Check Balance API,
  kewajiban saldo mitra, dan status kecukupan deposit.
- Layar **Top Up Deposit** mengikuti formulir iak.id:
  `Kode Deposit`, `Nominal`, `Biaya Layanan`, `Jumlah Transfer`,
  tombol **Kembali**, **Cek Notifikasi**, **Pindai QRIS**.
  - **Pindai QRIS** membuka halaman resmi `https://iak.id/webapp/deposit/topup`
    di browser; QRIS/kode deposit resmi dibuat oleh IAK.
  - **Cek Notifikasi** mencatat deposit (jika valid) lalu memanggil Check
    Balance API dan menampilkan perubahan saldo IAK.
  - Riwayat deposit IAK dapat diverifikasi Owner setelah dana masuk.
- Verifikasi deposit hanya menandai aset IAK sudah diterima; penambahan saldo
  mitra tetap lewat menu Saldo (ledger internal) agar pembukuan tidak ganda.

### Tampilan

Halaman PPOB dirapikan: font Manrope (heading/angka, tabular figures) dan
Inter (body), palet navy–electric blue–gold, kartu lembut dengan border
halus, ikon outlined dalam badge lingkaran, hero saldo gradien, hierarki
tipografi lebih jelas, dan dukungan tema terang/gelap lewat token MaterialTheme.

## Verifikasi 15 Desember 2026

Perangkat OPPO CPH2755 (Android 17), APK `2.7.0-ppob` (code 30).

- Migrasi `phase_119_ppob_iak_deposit.sql` diuji kering (rollback) lalu
  diterapkan aditif ke produksi.
- Uji RPC dalam transaksi rollback: catat deposit `DEP517971984`
  (QRIS, Rp 100.000, fee Rp 705, total Rp 100.705) berhasil; kode ganda
  ditolak; nominal bukan kelipatan ditolak; verifikasi oleh OWNER berhasil;
  MITRA ditolak.
- Edge `iak_balance`: admin → HTTP 200 saldo **0**; mitra → HTTP 403.
  Saldo 0 sesuai Check Balance API resmi (deposit IAK owner belum diisi).
- UI perangkat:
  - Hub PPOB baru (hero saldo, tile ikon, kartu Deposit IAK & Admin).
  - Admin PPOB menampilkan **Saldo Deposit IAK Rp 0**, kewajiban saldo mitra,
    label "Deposit IAK kosong", dan tombol **Top Up Deposit IAK**.
  - Form **Top Up Deposit**: Kode Deposit, Nominal (preset Rp 100 rb–1 jt),
    Biaya Layanan, Jumlah Transfer otomatis (Rp 100.000 + Rp 705 = Rp 100.705),
    tombol Kembali, Cek Notifikasi, Pindai QRIS.
  - Cek Notifikasi merekam catatan deposit `E2ETEST1` (PENDING) di database
    lalu menampilkan saldo IAK terkini (Rp 0) dari Check Balance API.
  - Pindai QRIS membuka Chrome ke domain resmi `iak.id`.
  - Riwayat deposit menampilkan status Menunggu; dialog Tinjau & Verifikasi
    berjalan; aksi Tolak mengubah status menjadi Ditolak.
  - Inquiry PLN dari layar Bayar tetap berjalan (WINDA SEPTIANI, Rp 89.952 +
    admin PLN Rp 4.000 = Rp 93.952; total pelanggan Rp 96.952; tombol bayar
    nonaktif karena saldo kurang & flag pembayaran mati).
  - Layar Isi Saldo mitra menampilkan penjelasan deposit resmi IAK, nominal
    min Rp 100.000 kelipatan Rp 100.000, metode QRIS IAK / Transfer Bank.
- Perbaikan visual setelah uji: header PPOB kini memakai `statusBarsPadding()`
  sehingga judul tidak tertimpa jam/ikon status bar; diverifikasi ulang pada
  build final.
- Bukti tangkapan layar build final ada di
  `docs/evidence/ppob-deposit-ui-20261215/` (hub baru, admin IAK, form Top Up
  Deposit, halaman resmi IAK di browser).
- Pembersihan setelah uji: catatan deposit `E2ETEST1` dan auditnya dihapus;
  peran user uji kembali MITRA; `ppob_settings.enabled=false`,
  `pay_enabled=false`; topup/transaksi/ledger/audit = 0; total saldo 0.

Belum diuji dengan dana nyata: deposit IAK owner masih Rp 0 dan pembayaran
masih dimatikan. Deposit nyata harus dilakukan Owner di halaman resmi
`https://iak.id/webapp/deposit/topup` (QRIS/transfer), lalu dicatat dan
diverifikasi lewat layar Admin PPOB.

## Catatan keamanan

- Kode deposit/QRIS tidak pernah dibuat atau dikarang aplikasi.
- Aplikasi tidak menyimpan kredensial iak.id; admin membuka halaman resmi IAK
  lewat browser.
- Saldo deposit IAK tetap milik Owner; saldo mitra adalah kewajiban internal
  yang harus tercakup deposit IAK.
