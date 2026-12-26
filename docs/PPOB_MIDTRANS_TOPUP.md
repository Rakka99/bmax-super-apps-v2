# RETIRED (Phase 132)

Alur top up saldo mandiri per user via Midtrans sudah tidak digunakan. Edge function ppob-midtrans mengembalikan HTTP 410. Saldo biller hanya ditambahkan oleh Admin PPOB melalui RPC ppob_admin_topup_biller (ledger TOPUP / ADMIN_TOPUP), dengan saldo deposit DigiPro resmi (cek-saldo) sebagai referensi. Dokumen di bawah ini disimpan untuk histori/rollback.

---

# Top Up Saldo PPOB Per User via Midtrans (Phase 122)

Menggantikan top up mandiri berbasis delta saldo deposit IAK agregat. Setiap
user memiliki invoice Midtrans unik sehingga kredit saldo dapat diatribusikan
ke user tertentu, bukan tebakan delta saldo satu akun IAK.

## Alur

1. Android memanggil edge `ppob-midtrans` dengan `action=create`, `amount`,
   `method` (`QRIS`/`VA`) menggunakan JWT user.
2. Edge memvalidasi member aktif + `ppob_settings.enabled`, membuat baris
   `ppob_topup_invoices` (status `PENDING`, `order_id` unik `PPOBTP...`), lalu
   memanggil Midtrans Snap (`/snap/v1/transactions`) dengan `redirect_url`
   dan `expiry` 24 jam.
3. User membayar QRIS / Virtual Account di halaman Midtrans (browser).
4. Webhook Midtrans (`POST /functions/v1/ppob-midtrans` dengan
   `signature_key`) diverifikasi SHA-512
   `order_id + status_code + gross_amount + server_key`; status `settlement`
   atau `capture` + `fraud_status=accept` memanggil RPC
   `ppob_topup_invoice_settle`.
5. RPC mengunci invoice, memeriksa nominal, set `PAID`, insert `ppob_topups`
   `APPROVED auto_verified`, kredit `ppob_wallets`, insert ledger
   `kind=TOPUP` unik per topup, dan audit `MIDTRANS_TOPUP_SETTLED`.
   Idempoten: invoice yang sudah `PAID` mengembalikan `already=true`.
6. Tombol **Cek Status** memanggil `action=status`: edge membaca invoice
   milik user (403 bila bukan pemilik), lalu query GET Status API Midtrans
   dan menyelesaikan invoice bila sudah bayar (menangani webhook terlambat).

Status gagal dari Midtrans (`expire`, `cancel`, `deny`, `failure`) menandai
invoice `EXPIRED`/`FAILED` tanpa menyentuh saldo.

## Database (Phase 122, sudah diterapkan)

- Tabel `public.ppob_topup_invoices`: `order_id UNIQUE`, `amount`
  10.000–50.000.000, `payment_type` `QRIS`/`BANK_TRANSFER`, `status`
  `PENDING`/`PAID`/`EXPIRED`/`FAILED`/`CANCELLED`, kolom `redirect_url`,
  `snap_token`, `midtrans_*`, `paid_at`, `expires_at`, `raw_response`.
  RLS aktif; tidak ada grant langsung ke `authenticated`.
- RPC `public.ppob_midtrans_config()` (service_role saja) membaca Vault
  `MIDTRANS_SERVER_KEY` dan `MIDTRANS_ENV` (`sandbox`/`production`).
- RPC `public.ppob_topup_invoice_settle(...)` (service_role saja).
- RPC `public.ppob_my_topup_invoices(p_limit)` (authenticated) mengembalikan
  kolom aman milik user sendiri.

## Edge function

- Sumber: `supabase/functions/ppob-midtrans/index.ts`
- Deploy: `/opt/supabase-project/volumes/functions/ppob-midtrans/index.ts`
  (hot-load, tidak perlu restart container).
- Self-hosted `VERIFY_JWT=false`; request aplikasi tetap diverifikasi manual
  dengan `auth.getUser(token)`, webhook wajib signature valid.
- Rate limit: maksimal 5 invoice `PENDING` per user dalam 15 menit.
- Kredensial tidak pernah dikirim ke klien; error konfigurasi →
  `503 MIDTRANS_NOT_CONFIGURED`.

## Konfigurasi Vault

Sejak 17 Des 2026 Vault produksi berisi `MIDTRANS_SERVER_KEY` (key produksi
valid, 35 karakter, dari baris 1 `midtrans key.txt`) dan `MIDTRANS_ENV=production`.
Baris 2 file tersebut adalah server key tidak valid (ditolak 401 oleh Midtrans);
client key tidak dipakai server. File `midtrans key.txt` sudah masuk `.gitignore`.

Verifikasi: webhook tanpa signature valid ditolak `403 INVALID_SIGNATURE`.

### Aktivasi & temuan gateway (17 Des 2026)

- `ppob_settings.enabled=true`, `pay_enabled=true` diaktifkan atas permintaan
  owner; total saldo seluruh wallet saat aktivasi = 0.
- Uji create invoice nyata via edge (nominal 10.000 QRIS) gagal: Midtrans API
  mengembalikan `403 {"error":"Access denied"}` baik untuk Snap
  (`/snap/v1/transactions`) maupun Core charge (`/v2/charge`), pada server key
  produksi valid maupun server key sandbox (file `Sanbox key.txt`, 38 karakter,
  `SB-Mid-server-...`). Endpoint status (`/v2/{order_id}/status`) menerima
  kedua key (auth valid), jadi masalah ada di aktivasi/izin transaksi akun
  Midtrans (mis. Snap/kanal pembayaran belum aktif atau verifikasi merchant
  belum selesai). Owner mengonfirmasi status aktivasi Midtrans masih
  *in progress* (17 Des 2026); `enabled=true`/`pay_enabled=true` dibiarkan
  aktif atas permintaan owner. Invoice uji `FAILED` sudah dihapus lagi.
- Vault tetap memakai server key **produksi** (`MIDTRANS_ENV=production`).
  Server key sandbox sengaja TIDAK dipasang ke Vault produksi selama
  `enabled=true` karena top-up sandbox akan mengkredit saldo nyata yang bisa
  dipakai membayar tagihan PLN nyata.
- File `Sanbox key.txt` sudah masuk `.gitignore`.

Webhook URL untuk dashboard Midtrans:
`https://bmax.web.id/functions/v1/ppob-midtrans`

## Android

- DTO: `PpobMidtransRequest`, `PpobTopupInvoiceDto`, `PpobMidtransResponseDto`.
- Domain: `PpobTopupInvoice`, `PpobTopupRules` (validasi 10.000–50.000.000,
  label status).
- Repository: `loadTopupInvoices()`, `createMidtransTopup()`,
  `checkMidtransTopup()`; setelah `PAID` memuat ulang `home` dan `topups`.
- UI `PpobSelfTopUpScreen`: pilih nominal + QRIS/VA → **Buat Tagihan & Bayar**
  membuka `redirect_url` di browser; daftar **Tagihan Top Up** dengan tombol
  **Buka Pembayaran** dan **Cek Status**; riwayat saldo masuk tetap tampil.

## Verifikasi (17 Des 2026)

- Unit test PPOB: 25/25 lulus (`PpobMidtransTest` 4 test baru); log
  `.work/test-ppob-midtrans.log` EXIT=0.
- Uji RPC settle dalam transaksi `ROLLBACK` di produksi: nominal mismatch
  ditolak (`22023`), settlement pertama mengkredit wallet +100.000 dan
  ledger sekali, settlement kedua `already=true`, status invoice `PAID`.
- Probe edge: tanpa JWT → `401 UNAUTHORIZED`; webhook palsu tanpa Vault →
  `503 MIDTRANS_NOT_CONFIGURED`.
- Build release R8 sukses (59m 22s); artifact
  `app-release-2.7.0-ppob-midtrans.apk` (6.945.917 byte, SHA-256
  `E2FF1A9D2D927787682813A52A30A33168556DD934D098F79C8FFB6EEA62FE95`)
  terpasang di OPPO CPH2755 (`ed2ec207`).
- Verifikasi UI perangkat: layar Top Up menampilkan alur Midtrans (QRIS/VA,
  Buat Tagihan & Bayar, daftar Tagihan Top Up); karena `enabled=false` tombol
  menampilkan pesan ramah "Fitur PPOB belum diaktifkan admin." Bukti:
  `docs/evidence/ppob-midtrans-20261217/`.

## Belum tercakup

- Kredensial sandbox/production dan pengujian transaksi nyata (menunggu
  merchant Midtrans).
- Treasury owner dan worker rekonsiliasi `UNKNOWN`/retry monitoring.
