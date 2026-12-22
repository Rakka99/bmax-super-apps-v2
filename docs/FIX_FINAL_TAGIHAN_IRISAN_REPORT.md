# FIX FINAL TAGIHAN IRISAN — BMAX SUPERAPPS

Tanggal: 1 Oktober 2026
Paket: `id.bmax.smdk` (debug), versionName 1.1 / versionCode 2

## 0. Ringkasan (TL;DR)

- **Akar masalah ditemukan dengan bukti langsung dari database produksi**, bukan dugaan:
  `billings.total_amount` pada baris IRISAN **tidak memuat denda**, sedangkan aplikasi lama
  memakai kolom itu sebagai TOTAL BAYAR → EMAN SULAEMAN tampil **Rp521.655** padahal tagihan PLN
  **Rp527.655**.
- Sekarang: **satu model, satu rumus** —
  `BillingAmount(rptagPln, adminPln, penalty)` dengan `invoiceTotal = rptagPln + adminPln + penalty`
  dipakai di seluruh jalur (repository → DTO → Room → ViewModel/StateFlow → Compose → Cetak/Gambar/PDF/WhatsApp).
- `billings.total_amount` / `biller_total_amount` **tidak diubah** dan **tidak dipakai** untuk IRISAN.
  Denda **selalu dibaca dari `billings.penalty`** (Android tidak menghitung/mengarang denda).
- **SALDO Dashboard tetap `SUM(amount)` (RPTAG saja)** — denda/admin tidak pernah masuk saldo.
- Unit test: **267 test, 0 failure, 0 error**.

## 1. Bukti data produksi (diverifikasi langsung via REST, sesi akun app)

Baris `public.billings` — IDPEL **535110183619 / EMAN SULAEMAN** (customer_id `674eaed1-e700-433c-b31b-3b9efad54acd`):

| period | category | status | amount | admin_bank | penalty | total_amount | biller_total_amount |
|--------|----------|--------|--------|------------|---------|--------------|---------------------|
| 202610 | IRISAN | UNPAID | **521.655** | **0** | **6.000** | **521.655** | 521.655 |
| 202609 | KOREKTIF | UNPAID | 255.095 | 14.439 | 0 | 269.534 | – |
| 202608 | KOREKTIF | UNPAID | 516.464 | 30.988 | 9.000 | 547.452 | – |

Kesimpulan penting:

1. `total_amount = amount + admin_bank` (lihat baris 202609: 255.095 + 14.439 = 269.534) dan
   **denda terpisah** (`penalty`). Jadi memakai `total_amount` untuk IRISAN = **kehilangan denda**.
2. Baris IRISAN lain dengan admin bank (produksi 202609: amount 173.835 + admin_bank 8.692 + penalty 15.000,
   total_amount 182.527) juga membuktikan konvensi yang sama.
3. Seluruh 12 baris IRISAN periode **202610** ber-denda **Rp6.000** → nominal kategori bertambah
   Rp72.000 dari nilai RPTAG-nya.

Akibatnya: `521.655 + 0 + 6.000 = 527.655` — **sesuai inquiry PLN/PituCode & PLN Mobile**.

## 2. Keputusan sumber data (§3 spec)

| Sumber yang disebut spec | Status hasil audit | Keputusan |
|---|---|---|
| RPC `get_billing_detail()` | **TIDAK ADA** di backend (`POST /rest/v1/rpc/get_billing_detail` → `PGRST202`) | tidak dipakai |
| View `invoice_billing_display` | **Tidak bisa dibaca**: `GET /rest/v1/invoice_billing_display` → `42501 permission denied for view` (GRANT SELECT ke role `authenticated` tidak ada). Selain itu rumusnya **tidak memuat denda periode berjalan**: untuk EMAN memberi `rptag_pln = 521.655`, `penalty = 0` (denda periode sebelumnya) → `invoice_total = 521.655` = **tetap salah** | jalur ini **dihapus** dari kode |
| Kolom mentah `billings.amount / admin_bank / penalty` | Konsisten dengan PLN pada semua baris yang diperiksa | **dipakai sebagai satu-satunya sumber** |

Jalur view dihapus dari `SupabaseRepository` (DTo `InvoiceBillingDto`, `fetchInvoiceBillingDisplay`,
cache TTL, `selectCanonicalInvoices`, `enrichKpiRowsWithCanonicalInvoice`) beserta 4 titik pemanggilannya,
sehingga tidak ada lagi jalur kedua yang dapat menghasilkan nominal berbeda
(sekaligus menghilangkan burst `UnknownRestException` yang sebelumnya muncul saat view gagal dibaca).

## 3. Rumus terpusat (§1, §3, §5, §7, §9, §10, §11)

`app/src/main/java/com/example/util/TagihanCalculator.kt`

```kotlin
data class BillingAmount(rptagPln: Long, adminPln: Long, penalty: Long) {
    val invoiceTotal: Long get() = rptagPln + adminPln + penalty   // TOTAL BAYAR
}

fun resolveBillingAmount(category, rptagPln, adminPln, penalty, canonicalTotal): BillingAmount =
    if (isIrisanCategory(category)) BillingAmount(rptagPln, adminPln, penalty) // total_amount DIABAIKAN
    else /* perilaku lama: total_amount kanonik apa adanya, admin tak dipisah */
```

Dipakai oleh (semua jalur, tanpa rumus lokal):

- `SupabaseRepository.buildOperationalDto()` → `bill_amount`, `penalty_amount`, `admin_bank_amount`, `invoice_total`
- `OperationalCustomerDto.totalTagihan` / `.billingAmount`
- `CustomerEntity.totalTagihan` / `.billingAmount` (Room cache)
- `InvoiceRenderer` (Cetak/Gambar/PDF/WhatsApp) lewat `PaymentEntity` + `documentTotalWithAdminFee()`
- Layar Compose: Dashboard/RBM sheet, Detail pelanggan, Daftar Tagihan, Detail/Entry Invoice, Preview, Riwayat

Aturan yang dipertahankan:

- **Non-IRISAN tidak berubah**: total = `billings.total_amount` apa adanya (kasus denda tersembunyi
  tetap dipulihkan lewat `total − RPTAG`), admin tidak pernah ditampilkan terpisah.
- **SALDO Dashboard = `SUM(amount)`** (UNPAID) — tidak tersentuh.
- Jumlah kategori pada lembar RBM/halaman kategori tetap memakai agregat server (aturan saldo),
  sedangkan nominal **per pelanggan** memakai TOTAL BAYAR.

## 4. Kolom `admin_bank` kini benar-benar dibaca (§9)

- `ScopeBillingRowDto` + field `admin_bank`; select `billings` ditambah kolom itu
  (4 titik: halaman billing, ringkasan invoice, baris KPI, baris per pelanggan untuk pencarian).
- `buildOperationalDto` menyalin `admin_bank` **hanya untuk kategori IRISAN** (kategori lain tetap 0
  agar nominal dokumen lama tidak berubah).
- Penyimpanan ke Room (`CustomerEntity.adminBankAmount`) dan prefilling form (Entry/Payment/Preview)
  memakai nilai yang sama, sehingga baris **ADMIN BANK** pada invoice tidak lagi "Rp 0" hasil tebakan.

## 5. Periode IRISAN (§6)

`InvoiceRenderer.displayPeriodForReceipt(period, category)`:

- IRISAN: `202610` → **SEP26/OKT26** (bulan sebelumnya + bulan tagihan) — sesuai PLN Mobile.
- Periode gabungan dari backend (mis. `202608,202609`) diteruskan **utuh**, tidak dipaksa 2 bulan.
- Kini dipakai juga di: **Detail pelanggan** (Periode Tagihan), **sheet Status Operasional**
  (Periode Rekening), pesan **WhatsApp**; daftar/kartu/preview/cetak memang sudah memakainya.

## 6. Cache & state (§8)

- Nominal tidak pernah disimpan sebagai nilai jadi di UI: `totalTagihan`/`billingAmount` adalah
  **computed getter** dari komponen backend, sehingga begitu baris Room/StateFlow diperbarui,
  seluruh screen otomatis ikut (tanpa nilai lama tertahan).
- `invoice_total` (nilai kanonik lama, mis. 521.655) **diabaikan untuk IRISAN** sehingga cache lama
  tidak bisa menahan total yang salah.
- Refresh baris pelanggan (upsert per primary key) menulis ulang `billAmount`, `penaltyAmount`,
  `adminBankAmount`, `invoiceTotal` dari server pada setiap sinkronisasi dashboard.
- Form dokumen (TAMBAH DENDA / ADMIN BANK) tetap `remember(customerId)` — itu input operator,
  bukan cache tagihan.

## 7. Audit 13 layar (§4)

| # | Layar | Sumber nominal | Hasil |
|---|---|---|---|
| 1 | Dashboard Monitoring | saldo `SUM(amount)`, kartu RBM `totalTagihan` | benar (saldo tidak berubah) |
| 2 | Daftar kategori IRISAN | `sumOf { it.totalTagihan }` | benar |
| 3 | Detail pelanggan | RP TAG PLN / ADMIN BANK / DENDA / TOTAL BAYAR | ditambah rincian (§5) |
| 4 | Status Operasional (sheet) | idem + Periode Rekening gabungan | ditambah rincian |
| 5 | Detail tagihan (Entry Invoice) | RPTAG + ADMIN BANK + DENDA = TOTAL BAYAR | label & total diperbaiki |
| 6 | Preview Invoice | idem (model dokumen yang sama) | diperbaiki |
| 7 | Cetak Invoice (ESC/POS) | `InvoiceRenderer` | RP TAG/DENDA/ADMIN BANK/TOTAL BAYAR |
| 8 | Generate Gambar (PNG) | `generateInvoiceBitmap` | sama |
| 9 | Generate PDF | `PdfDocument` dari bitmap/teks yang sama | sama |
| 10 | Share WhatsApp | teks struk + pesan pelanggan | total & periode sama |
| 11 | Riwayat/detail monitoring | `totalTagihan` | benar |
| 12 | Field Task | `AssignedFieldTask.billAmount = totalTagihan` | benar |
| 13 | Dialog/bottom sheet | `totalTagihan` | benar |

Pencarian global pola berisiko (`totalAmount|total_amount|biller_total_amount|amount + admin|amount + penalty|admin + penalty`)
sudah dijalankan; sisa penggunaan `total_amount` yang ada adalah:
agregat saldo dashboard (sengaja RPTAG, §11), kolom dokumen `PaymentEntity.totalAmount`
(total dokumen yang memang = RPTAG + ADMIN + DENDA), dan DTO legacy `BillDto` (tabel `public.bills`
**tidak ada lagi** di backend → tidak pernah menghasilkan nominal; sudah diberi catatan).

## 8. Unit test (§13)

`IrisanBillingAmountTest` (7 test) + `IrisanInvoiceTotalTest` (10 test) + `TagihanCalculatorTest` (14)
+ `CanonicalTotalAllCategoriesTest` (7) — termasuk **5 vektor wajib**:

1. `521.655 + 0 + 6.000 = 527.655` (vektor produksi EMAN) ✔
2. `100.000 + 5.000 + 6.000 = 111.000` ✔
3. Non-IRISAN tidak berubah (KOREKTIF/PREVENTIF, termasuk baris ber-denda) ✔
4. Null safety: semua null → 0 (tanpa crash, tanpa negatif) ✔
5. Cache refresh: nilai lama 521.655 → setelah data denda masuk menjadi 527.655 (nilai kanonik lama
   tidak boleh menahan) ✔

Hasil: **267 test, 0 failure, 0 error** (`./gradlew :app:testDebugUnitTest`).

## 9. Build (§16, §17)

- `./gradlew :app:testDebugUnitTest :app:assembleDebug` → **BUILD SUCCESSFUL**
- APK debug: `app/build/outputs/apk/debug/app-debug.apk` (≈29,6 MB) — **terpasang via adb** (`Success`)
- `./gradlew :app:assembleRelease` (signing `smartbiller.jks` terkonfigurasi) → dijalankan ulang setelah perubahan terakhir;
  tahap R8/lint-vital masih berjalan saat laporan ini ditulis (log: `/tmp/rel2.log`). Artefak lama di
  `app/build/outputs/apk/release/` masih milik build 30 Sep 2026 — jangan dipakai sampai build selesai.

## 10. E2E device (EMAN SULAEMAN 535110183619)

Alur wajib: Monitoring IRISAN → Detail → Status Operasional → Preview → Cetak → Gambar → PDF → WhatsApp,
semua harus **Rp527.655**.

Perangkat: Oppo `ed2ec207` (720×1604), paket `id.bmax.smdk`, APK debug 1 Okt 2026 17:29 WIB.

| Alur | Bukti yang dibaca dari layar/berkas | Hasil |
|---|---|---|
| Dashboard → Status Operasional (chip **Irisan**) | drill-down “Menampilkan 13 Tugas Aktif (UNPAID) — **Rp 2.243.580 • UNPAID**” (sebelumnya RPTAG saja: 2.165.580) | ✔ |
| Baris EMAN di daftar tugas | `Nominal Tagihan` = **Rp 527.655** (MAMAN SUPARMAN 535110963138 = 435.936 = 429.936 + 6.000) | ✔ |
| Detail pelanggan (sheet “Detail Penugasan Irisan”) | Periode Rekening **SEP26/OKT26**, RP TAG PLN **Rp 521.655**, ADMIN BANK **Rp 0**, DENDA **Rp 6.000**, TOTAL BAYAR **Rp 527.655** | ✔ |
| Cetak Invoice (cari 535110183619) | kartu **INV/PLN/202610/183619**, `Periode: SEP26/OKT26`, `Total Tagihan Invoice` **Rp 527.655**, header ringkasan **Total Rp 527.655** | ✔ |
| Preview Invoice (“Buka Invoice”) | Bulan/Tahun **SEP26/OKT26**; RINGKASAN TAGIHAN: RP TAG PLN **Rp 521.655,00**, DENDA **Rp 6.000,00**, ADMIN BANK **0**, TOTAL BAYAR **Rp 527.655,00** | ✔ |
| Generate Gambar | berkas `cache/invoices/STRUK_535110183619_OKT26.png` (133.880 byte) terbentuk & siap dibagikan | ✔ |
| Generate PDF | berkas `cache/invoices/STRUK_535110183619_OKT26.pdf` (105.462 byte, PDF 1.4 valid) terbentuk & siap dibagikan | ✔ |
| Share WhatsApp | `ACTION_SEND image/png` → `STRUK_535110183619_OKT26.png` terkirim ke pemilih kontak WhatsApp (isi struk = model dokumen yang sama: RP TAG PLN 521.655 / DENDA 6.000 / ADMIN BANK 0 / TOTAL BAYAR 527.655) | ✔ |

Catatan cara verifikasi: struk CETAK/GAMBAR/PDF adalah bitmap hasil `InvoiceRenderer` (bukan teks),
sehingga angka di dalamnya diverifikasi melalui (a) model dokumen yang tampil di layar Preview
(`PaymentEntity` yang sama) dan (b) unit test renderer (`ReceiptTextContractTest`,
`InvoiceDocumentTotalTest`, `ReceiptIrisanPeriodTest`). Berkas PNG/PDF-nya sendiri diverifikasi ada dan valid.

Bukti gambar: `evidence/e2e2_01_dashboard.png`, `e2e2_03_sheet_eman_527655.png`,
`e2e2_04_detail_eman_breakdown.png`, `e2e2_06_preview_eman_527655.png`.

## 11. Batasan yang disengaja (agar tidak melanggar aturan bisnis)

1. **Non-IRISAN tidak diubah** (spec §10/§13 test 3): baris KOREKTIF/PREVENTIF dengan denda
   tetap memakai `total_amount` seperti sebelumnya (mis. baris 202608 EMAN: 547.452, bukan 556.452).
2. **Saldo dashboard & agregat kategori** tetap `SUM(amount)`/agregat server → nominal per pelanggan
   (TOTAL BAYAR) sengaja lebih besar dari agregat saldo; ini konsekuensi langsung §11.
3. Tidak ada perubahan skema database, tidak ada `UPDATE` ke `billings`, tidak ada RPC produksi
   (`merge_billing_master`/`refresh_master_customers`) yang dijalankan.
