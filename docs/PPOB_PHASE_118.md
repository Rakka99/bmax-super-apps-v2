# PPOB Phase 118 — Fondasi PPOB di BMAX Super Apps

Status: **fondasi terpasang di produksi, pembayaran masih dimatikan**.
Tujuan: menambah PPOB pembayaran listrik pascabayar (provider IAK) ke APK
BMAX Super Apps tanpa membuat database baru dan tanpa menyentuh jalur
monitoring/penagihan yang sedang berjalan.

> Lanjutan: alur **Deposit IAK resmi**, Check Balance API, form Top Up
> Deposit, dan penyegaran tema/font/icon UI PPOB ada di
> `docs/PPOB_IAK_DEPOSIT.md` (Phase 119).

## Prinsip integrasi

- Database yang sama; hanya tabel baru berprefix `public.ppob_*`.
- Tidak ada perubahan tabel/fungsi lama (`profiles`, `billings`, `pitu_*`,
  `pln-status-engine`, `iak-pln-inquiry`).
- Member PPOB dibuat lazy dari `public.profiles` saat pertama membuka PPOB;
  tidak ada trigger pada `profiles`.
- Fitur dikunci `ppob_settings.enabled`; pembayaran dikunci tambahan dengan
  `ppob_settings.pay_enabled`. Keduanya default **false**.
- Edge function baru `ppob-iak`; fungsi IAK lama yang dipakai monitoring
  tidak diubah. Kredensial memakai env IAK yang sudah ada.

## Database (phase 118)

Tabel:

- `ppob_members` — peran `OWNER/ADMIN/MITRA/KASIR`, aktif, fee default/min/max,
  izin ubah fee.
- `ppob_wallets` — saldo berjalan; hanya boleh berubah lewat RPC.
- `ppob_wallet_ledger` — ledger append-only dengan unique
  `(kind, ref_type, ref_id)` untuk idempotensi.
- `ppob_topups` — pengajuan isi saldo (TRANSFER/CASH/QRIS) + referensi bukti.
- `ppob_transactions` — transaksi PLN + snapshot fee + `inquiry_ref` IAK.
- `ppob_transaction_events` — timeline status.
- `ppob_settings` — flag fitur/pembayaran, identitas struk, rekening.
- `ppob_audit` — audit perubahan fee/saldo/peran/flags.

RPC utama:

- Client: `ppob_home`, `ppob_history`, `ppob_transaction_detail`,
  `ppob_request_topup`, `ppob_my_topups`, `ppob_set_my_admin_fee`,
  `ppob_admin_*`.
- Service (hanya edge function): `ppob_begin_payment`,
  `ppob_mark_processing`, `ppob_finish_payment`.

Pengamanan tambahan:

- Pengaju top-up tidak boleh menyetujui dananya sendiri
  (`PPOB_SELF_APPROVAL`).
- Hanya OWNER yang boleh mengangkat ADMIN/OWNER atau mengubah member OWNER.
- Perubahan saldo manual (`ppob_admin_adjust_balance`) dan flag fitur hanya
  OWNER.
- Seluruh penulisan saldo lewat RPC `SECURITY DEFINER`; client hanya punya
  SELECT sesuai RLS.

Aturan uang:

- Potong saldo = tagihan PLN + denda/admin PLN + biaya layanan IAK
  (`provider_cost` dari IAK).
- Biaya admin mitra ditambahkan ke `total_customer` dan menjadi margin;
  tidak memotong saldo mitra.
- Hold saat transaksi dibuat (`PAYMENT`), refund otomatis saat gagal
  (`REFUND`, unik per transaksi).
- `UNKNOWN` (timeout/provider pending) **tidak** direfund otomatis; admin
  menyelesaikannya setelah cek status.

Storage:

- Bucket privat `ppob-proofs` (256 KB, JPEG/PNG/WebP) dengan policy unggah
  per folder user dan baca untuk admin.
- UI saat ini memakai kolom referensi teks; unggah gambar adalah langkah
  lanjutan.

Auto-provision peran dari profil aktif:

| Profil lama | Peran PPOB |
|---|---|
| ADMIN | OWNER |
| SUPERVISOR | ADMIN |
| BILLER | MITRA |

Saat migrasi, seluruh profil aktif diprovision sekaligus (129 user: 3 OWNER,
2 ADMIN, 124 MITRA) agar admin bisa mengisi saldo user tanpa menunggu user
membuka PPOB. Lazy provisioning tetap ada untuk profil baru/aktif yang belum
punya baris member.

Versi aplikasi untuk fitur ini: `2.7.0-ppob` (versionCode 30).

## Edge function IAK

`supabase/functions/ppob-iak` + `_shared/iak-ppob-client.ts`.

Kontrak IAK yang dipakai (sesuai dokumentasi resmi):

- Inquiry: `commands=inq-pasca`, `code=PLNPOSTPAID`, `hp`, `ref_id`,
  `sign=md5(username+api_key+ref_id)`.
- Payment: `commands=pay-pasca`, `tr_id` hasil inquiry,
  `sign=md5(username+api_key+tr_id)`.
- Status: `commands=checkstatus`, `ref_id` inquiry,
  `sign=md5(username+api_key+'cs')`.

Alur pembayaran:

1. Klien minta inquiry.
2. Saat bayar, server **re-inquiry** untuk memastikan nominal/validitas.
3. RPC atomik memotong saldo dan membuat transaksi `PENDING`.
4. `pay-pasca` dikirim dengan `tr_id` dari inquiry.
5. Sukses → `SUCCESS`; gagal → `FAILED` + refund; pending/timeout →
   `UNKNOWN` tanpa refund.
6. `checkstatus` menyelesaikan `UNKNOWN` bila provider sudah final.
7. `ref_id` pembayaran unik + advisory lock: request ganda tidak menagih
   dua kali.

Kredensial:

- `IAK_USERNAME`, `IAK_API_KEY`, `IAK_MODE`, `IAK_INQUIRY_URL`,
  `IAK_PLN_PRODUCT_CODE`, `IAK_TIMEOUT_MS` dibaca dari env edge runtime.
- `IAK.txt` di root workspace adalah kredensial produksi; sudah masuk
  `.gitignore` dan tidak pernah dikirim ke klien/log.
- Fungsi mengembalikan 401 tanpa JWT. Deployment dilakukan dengan menyalin
  file ke volume `functions`; edge runtime memuat fungsi baru tanpa restart
  container.

## Aplikasi Android

Entry point: tile **PPOB** di `MENU OPERASIONAL CEPAT` pada Dashboard,
membuka `PpobScreen`.

Layar:

- Hub: saldo, role, tombol isi saldo, form IDPEL, transaksi terakhir,
  akses admin (role-gated).
- Bayar: inquiry, rincian tagihan, editor biaya admin, konfirmasi,
  hasil sukses/gagal/unknown, cek status, riwayat.
- Isi saldo: nominal preset/manual, metode, referensi bukti, status
  pengajuan.
- Biaya admin: ubah fee sendiri dalam batas, validasi.
- Riwayat: filter status, detail + timeline.
- Admin: ringkasan, flag fitur/pembayaran, persetujuan top-up, daftar mitra,
  penyesuaian saldo, atur peran/status/batas fee/izin ubah fee.

Kode berada di paket `com.example.ppob` dan **tidak** dimasukkan ke
`BmaxRepository`, sehingga domain monitoring tetap terpisah.

## Verifikasi yang sudah dijalankan

- Migration diuji kering (BEGIN…ROLLBACK) lalu diterapkan aditif.
- Uji SQL dalam transaksi rollback:
  - lazy member MITRA/OWNER,
  - top-up request → approve → saldo,
  - ubah fee dalam batas,
  - begin payment → hold → gagal → refund **sekali**,
  - request ganda dengan ref sama tidak memotong saldo dua kali,
  - biller lain tidak melihat transaksi (RLS/fungsi),
  - non-admin ditolak RPC admin,
  - admin melihat transaksi + timeline,
  - penyesuaian saldo Owner dan ledger.
- IAK inquiry produksi dari VPS (read-only): IDPEL uji →
  `00 INQUIRY SUCCESS`, nominal 89.952, admin 4.000, total 93.952.
  Tidak ada pembayaran yang dijalankan.
- `curl` tanpa JWT ke `ppob-iak` → 401 (fungsi termuat).
- Edge function diuji langsung dengan JWT user (biller `102227ee…`):
  HTTP 200, `success=true`, `pay_enabled=false`, nominal 89.952 / admin
  4.000 / biaya 93.952, periode `DES 2026`, tarif `R1`, daya `900`,
  `tr_id` tersedia. Ini memvalidasi auth, lookup member, flag fitur,
  panggilan IAK, dan bentuk respons yang dipakai aplikasi.
- Pembayaran **belum** diuji dengan uang nyata; `pay_enabled` tetap false.

## Uji perangkat 15 Desember 2026

Perangkat OPPO CPH2755 (Android 17) via ADB. APK debug bertanda tangan
release `2.7.0-ppob` (versionCode 30) dipasang menimpa 2.6.7. Bukti:
`docs/evidence/ppob-e2e-20261215/`.

| Uji | Hasil |
|---|---|
| Tile **PPOB** di Menu Operasional Cepat | Tampil; ketuk membuka hub |
| Hub PPOB | Saldo Rp 0, badge Mitra, form IDPEL, aksi Isi Saldo/Biaya Admin/Riwayat, tanpa error decode |
| Inquiry dari aplikasi (IDPEL `535113700055`) | Sukses: WINDA SEPTIANI, DES 2026, R1/900, tagihan Rp 89.952, admin PLN Rp 4.000, potongan saldo Rp 93.952, fee Rp 3.000, total pelanggan Rp 96.952 |
| Tombol Bayar saat saldo kurang & flag bayar mati | Nonaktif; pesan "Saldo tidak cukup" dan "Pembayaran belum diaktifkan admin" |
| Ubah biaya admin sendiri | 3.000 → 3.500 tersimpan, muncul konfirmasi, DB `admin_fee_default=3500`; lalu dikembalikan ke 3.000 |
| Layar Isi Saldo | Terbuka; nominal preset, metode, referensi, tombol ajukan, riwayat kosong (tidak ada pengajuan uji yang dikirim) |
| Layar Admin PPOB (peran uji sementara OWNER) | Ringkasan 129 member, saldo 0, toggle Fitur PPOB ON / Pembayaran OFF, daftar mitra + tombol Saldo/Atur |
| Monitoring produksi selama uji | Tetap LIVE (INQUIRY REALTIME menampilkan data terbaru); fungsi IAK monitoring tidak disentuh |

Bug yang ditemukan saat E2E dan sudah diperbaiki:

1. `ppob_home` (JSONB) gagal di-decode `decodeSingle` → diganti parse JSON
   mentah.
2. `functions.invoke` gagal "Content-Type: null" → ditambahkan
   `contentType(ContentType.Application.Json)`.
3. Validasi simpan fee selalu error karena elvis operator → diperbaiki.

Pembersihan setelah uji (diverifikasi ulang):

- `ppob_members` user uji kembali `MITRA`, fee `3000`.
- Audit uji `SET_ADMIN_FEE` dihapus.
- `ppob_settings`: `enabled=false`, `pay_enabled=false`.
- `ppob_topups=0`, `ppob_transactions=0`, `ppob_wallet_ledger=0`, total
  saldo 0.
- Sebaran peran: 3 OWNER, 2 ADMIN, 124 MITRA.

## Cara mengaktifkan (bertahap)

1. Owner membuka **PPOB → Admin PPOB**.
2. Aktifkan **Fitur PPOB** (tanpa pembayaran) untuk uji inquiry.
3. Uji beberapa IDPEL dan alur top-up.
4. Setelah siap, aktifkan **Pembayaran**.
5. Pantau transaksi `UNKNOWN`, saldo mitra, dan deposit IAK.

## Belum dikerjakan / batasan

- Unggah foto bukti top-up (saat ini referensi teks).
- Cetak struk PPOB via Bluetooth (komponen printer sudah ada, template PPOB
  belum).
- Cron rekonsiliasi otomatis untuk transaksi `UNKNOWN` (saat ini cek status
  dari layar dan penyelesaian admin).
- Uji `pay-pasca` di sandbox IAK; kredensial yang tersedia saat ini
  produksi.
- Menu PPOB di backoffice web (admin sementara di aplikasi).
- Laporan PPOB khusus (harian/bulanan) dan ekspor CSV.
