# LAPORAN PERBAIKAN PERMANEN DENDA & TOTAL INVOICE BMAX SUPERAPPS

**Tanggal:** 21 Oktober 2026 · **Device:** `ed2ec207` (Android 16, 720×1604) · **Build:** release (R8) `versionCode 5 / versionName 2.2`
**Bukti E2E:** 14/14 PASS di perangkat, APK hasil build ini terpasang lewat `adb install -r`.
**Test:** 456 unit test / 58 suite / **0 gagal / 0 error** (7 dilewati) — tidak ada regresi.

---

## A. AKAR MASALAH

Jalur data invoice yang benar-benar dipakai APK (diverifikasi sebelum mengubah apa pun):

`public.billings` (kolom mentah `amount`, `admin_bank`, `penalty`, `total_amount`, `status`, `category`)
→ SELECT/RPC `ScopeBillingRowDto` di [SupabaseRepository.kt](app/src/main/java/com/example/data/repository/SupabaseRepository.kt)
→ `buildOperationalDto(...)` → `OperationalCustomerDto`
→ `BmaxRepository.toLocalEntity()` → Room `CustomerEntity` (`scopedCustomers`)
→ **`InvoicePreviewScreen`** (layar yang punya tombol **CETAK / GAMBAR / PDF / BAGIKAN KE WHATSAPP**)
→ `PaymentEntity` (model dokumen bersama) → `InvoiceRenderer` (bitmap preview/PNG/PDF + teks ESC/POS cetak) dan `ReceiptScreen`.

Catatan audit jalur: view `public.invoice_billing_display` **tidak dipakai** aplikasi (sejak audit 1 Okt 2026 — `42501 permission denied for view`, dan `get_billing_detail` tidak ada / `PGRST202`); jalur kanonik yang hidup adalah kolom mentah `billings` + kalkulator terpusat.

**Akar bug (3 titik):**

1. **[TagihanCalculator.kt:106](app/src/main/java/com/example/util/TagihanCalculator.kt#L106) — denda tersimpan dibuang.**
   Untuk kategori **non-IRISAN**, nilai denda tampilan lama dihitung `total_amount − amount` dan **mengabaikan `billings.penalty`**. Pada produksi `total_amount` hanya berisi RPTAG (+admin), sehingga denda yang tersimpan hilang:
   - EMUS `535111196540` (KOREKTIF, OKT26): `amount 27.578`, `admin_bank 0`, **`penalty 3.000`**, `total_amount 27.578`
     → lama: DENDA **Rp 0**, TOTAL **27.578** (bukti: [evidence/denda_before_fix_emus.png](evidence/denda_before_fix_emus.png))
     → benar: DENDA **Rp 3.000**, TOTAL **30.578**.
2. **[SupabaseRepository.kt:2289](app/src/main/java/com/example/data/repository/SupabaseRepository.kt#L2289) — header ringkasan ikut salah.**
   `BillingKpiRowDto.invoiceAmount` (sumber “Total Rp” di layar Tagihan) memakai `total_amount` mentah untuk non-IRISAN → ringkasan tidak rekonsiliasi dengan kartu di bawahnya.
3. **Status nominal tidak ada.** `penalty = null` (kolom tidak dikirim) dilebur menjadi `0`, sehingga nominal “tidak tersedia” dipresentasikan sebagai nol yang sah (§6) — tanpa indikator apa pun.

Denda yang dihitung **tidak pernah dinaikkan/dikarang di Android**: nilai berasal seluruhnya dari `billings.penalty`.

---

## B. PERUBAHAN PERMANEN

| File | Perubahan |
|---|---|
| [TagihanCalculator.kt](app/src/main/java/com/example/util/TagihanCalculator.kt#L29) | `BillingAmount` kini membawa `total` (kanonik ternormalisasi) + `penaltyKnown`. `resolveBillingAmount` (L106) memakai satu rumus untuk semua kategori: **DENDA = kolom `billings.penalty`** (fallback selisih kanonik hanya bila kolom itu nol), **TOTAL = `max(kanonik, RPTAG + ADMIN + DENDA)`** → tiap komponen **tepat satu kali**, tidak pernah ada penggandaan. `isPaid = true` → total mengikuti nilai kanonik (riwayat lunas, tanpa denda baru, §4). IRISAN tetap memakai `amount + admin_bank + penalty` dan mengabaikan `total_amount` (aturan lama dipertahankan). |
| [Entities.kt](app/src/main/java/com/example/data/local/entity/Entities.kt#L31) | Kolom cache `penaltyKnown` (`@ColumnInfo(defaultValue="1")`); `CustomerEntity.billingAmount` meneruskan `penalty = null` bila tidak tersedia + `isPaid`. |
| [AppDatabase.kt](app/src/main/java/com/example/data/local/AppDatabase.kt#L110) | Room **v9 → v10**, `MIGRATION_9_10` (`ALTER TABLE customers ADD COLUMN penaltyKnown INTEGER NOT NULL DEFAULT 1`). Migrasi dijalankan pada install upgrade dan terbukti tidak memutus sesi (E2E). |
| [OperationalCustomerDto.kt](app/src/main/java/com/example/data/network/OperationalCustomerDto.kt) | `penalty_amount: Long?` (null = nominal tidak tersedia) + `penaltyKnown`, `billingAmount` memakai kalkulator + `is_paid`. |
| [BmaxRepository.kt](app/src/main/java/com/example/data/repository/BmaxRepository.kt#L2652) | `toLocalEntity`: `penaltyAmount = penalty_amount ?: 0L`, `penaltyKnown = penalty_amount != null`. |
| [SupabaseRepository.kt](app/src/main/java/com/example/data/repository/SupabaseRepository.kt#L2101) | `buildOperationalDto` meneruskan `isPaid` ke kalkulator (DENDA tidak pernah dibuang); `BillingKpiRowDto.invoiceAmount` (L2289) kini memakai kalkulator terpusat → header **“Total Rp”** rekonsiliasi dengan kartu & struk. |
| [InvoicePreviewScreen.kt](app/src/main/java/com/example/ui/screens/payment/InvoicePreviewScreen.kt#L150) | Baris **DENDA** memakai nilai billing (atau “Belum tersedia” bila nominal tidak ada); **ADMIN BANK** diisi dari `billings.admin_bank` (bukan 0 karangan); total dokumen = `c.totalTagihan + tambahan biller`, sehingga hanya **selisih** admin/denda input biller yang menambah total (anti-dobel). Indikator anomali §4 + `Log.w("BMAX-INVOICE", ...)` untuk KOREKTIF UNPAID tanpa denda. |
| [InvoiceIntegrity.kt](app/src/main/java/com/example/util/InvoiceIntegrity.kt#L21) *(baru)* | Fungsi murni `dendaNote(...)` — indikator anomali tanpa mengubah nominal. |
| [app/build.gradle.kts](app/build.gradle.kts) | `versionCode 4 → 5` (penanda rilis; `versionName 2.2`). |

Tidak ada perubahan pada data billing, status pembayaran, RPTAG, stand meter, saldo dashboard (`netAmount` tetap kolom `amount`), navigasi, maupun UI lain di luar baris DENDA/ADMIN/TOTAL invoice.

**Kontrak total yang berlaku (satu rumus, semua output):**
`TOTAL BAYAR = RPTAG PLN + ADMIN BANK + DENDA`, dengan nilai kanonik `total_amount` dipakai bila sudah mencakup seluruh komponen, dan hanya dinaikkan bila jelas belum memuat komponen tersimpan → **tidak pernah ada denda dua kali**.

---

## C. PENGUJIAN

**Suite baru: [DendaInvoiceContractTest.kt](app/src/test/java/com/example/DendaInvoiceContractTest.kt) — 11 test, semua LULUS**, memetakan 10 kasus wajib:

| # | Kasus wajib | Test |
|---|---|---|
| 1 | KOREKTIF–UNPAID 450 VA, denda Rp3.000 → total Rp30.578 | `EMUS KOREKTIF 450VA - denda tersimpan 3000 tampil dan total 30578` |
| 2 | Admin nonnol dijumlahkan sekali | `KOREKTIF admin nonnol dijumlahkan satu kali` |
| 3 | PREVENTIF tanpa denda → tanpa denda otomatis | `PREVENTIF tanpa denda tidak mendapat denda otomatis` |
| 4 | PAID/LUNAS tidak mendapat denda baru | `PAID LUNAS tidak memperoleh denda baru dari kolom penalty`, `PAID LUNAS denda yang sudah termuat tetap tampil sekali` |
| 5 | IRISAN tanpa penggandaan | `IRISAN menghitung denda tunggakan satu kali` |
| 6 | Nominal tidak tersedia ≠ nol | `denda tidak tersedia ditandai dan tidak menghasilkan total palsu` |
| 7 | Total sumber sudah memuat denda → tidak ditambah | `total source yang sudah memuat denda tidak ditambah lagi` |
| 8 | Layar = cetak = gambar/PDF/WA | `nilai layar sama dengan struk teks dan total dokumen` (memeriksa baris `RP TAG PLN/DENDA/TOTAL BAYAR` pada `buildReceiptText` **dan** `documentTotalWithAdminFee`) |
| 9 | Mapping DTO tidak mengembalikan penalty ke nol | `DTO server mempertahankan penalty 3000`, `mapping billing mentah ke DTO operasional tidak membuang denda` |
| 10 | Gerbang regresi (jalan tiap kali kode invoice berubah) | `entity cache dan DTO menghasilkan total identik`, `ringkasan header memakai nominal invoice yang sama` + seluruh suite `testDebugUnitTest` |

**Hasil menjalankan (kode final):**
- `./gradlew :app:testDebugUnitTest` → **BUILD SUCCESSFUL — 456 test / 58 suite / 0 gagal / 0 error / 7 dilewati.**
- Kontrak lama yang sengaja diperbarui (dengan komentar alasan): `IrisanBillingAmountTest` (admin & denda non-IRISAN kini ikut terbawa), `TagihanCalculatorTest` (admin dijumlahkan untuk semua kategori), `CanonicalTotalAllCategoriesTest` (fallback selisih tetap, ditambah kasus total kanonik < RPTAG), `IrisanInvoiceTotalTest` (admin dibawa dari backend). Tidak ada assertion yang dihapus/dilemahkan.
- Gerbang statis CI lokal: `scripts/verify-build-ready.sh` → **PASS**; `scripts/phase37-auth-role-gate.sh` → **PASS**.

---

## D. BUILD DAN RILIS

- `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL in 34m 3s** (R8 + lintVital selesai, tidak ada error kompilasi).
- Artefak: [app/build/outputs/apk/release/app-release.apk](app/build/outputs/apk/release/app-release.apk) — **5.861.623 byte**, SHA-256 `03ff8d4d2ecf9225a25d06449a9191c6ab13484e4371c0d5038158d9278ab713`, `versionCode 5 / versionName 2.2`, penandatangan `CN=Smart Biller` (SHA-256 sertifikat `e02477c4…469a39b`), **tidak debuggable**.
- `adb install -r` → **Success**; instalasi menimpa versi sebelumnya (penandatangan sama) sehingga sesi Biller utuh (`RAHMAT KARDIAT • 53511.wildan • Online`); `dumpsys` memastikan `versionCode=5` terpasang.
- **E2E perangkat** (`node scripts/e2e_device_denda_invoice.mjs`) → **14/14 PASS**, termasuk:
  - header ringkasan **`Total Rp 30.578`** (sebelumnya `27.578` — tanpa denda),
  - rincian layar **RP TAG PLN `Rp 27.578,00` · DENDA `Rp 3.000,00` · TOTAL BAYAR `Rp 30.578,00`** (sebelum perbaikan: `DENDA Rp 0,00` dan `TOTAL Rp 27.578,00`),
  - tombol **CETAK/GAMBAR/PDF/BAGIKAN KE WHATSAPP** tersedia; alur **GAMBAR** dan **PDF** membuka pemilih berbagi tanpa crash,
  - nol `FATAL EXCEPTION` di logcat sepanjang sesi.
  - Bukti layar: [evidence/denda_before_fix_emus.png](evidence/denda_before_fix_emus.png) (sebelum), [evidence/denda_e2e_struk_emus.png](evidence/denda_e2e_struk_emus.png) (struk preview), [evidence/denda_e2e_ringkasan_emus.png](evidence/denda_e2e_ringkasan_emus.png) (rincian setelah).
- **CI (GitHub Actions):** tidak dapat dijalankan di lingkungan ini — checkout ini **bukan repositori Git** (tidak ada `.git`), sehingga **branch/commit rilis tidak bisa dibuat**. Sebagai gantinya seluruh gerbang workflow dijalankan lokal: `verify-build-ready.sh` PASS, `phase37-auth-role-gate.sh` PASS, `testDebugUnitTest` PASS, `assembleRelease` PASS. Changelog/nomor rilis dicatat pada laporan ini (`versionCode 5`).

**Keterbatasan yang dilaporkan terus terang (bukan klaim lulus):**
1. Cetak **fisik** via Bluetooth printer tidak diuji (tidak ada printer di uji); teks ESC/POS yang dicetak diverifikasi lewat unit test `buildReceiptText` dengan model dokumen yang sama dengan yang dipakai preview/PNG/PDF.
2. Isi teks di dalam PNG/PDF dibuktikan lewat kesamaan model (`PaymentEntity` tunggal) + kode renderer, bukan OCR hasil ekspor.
3. GitHub CI & commit/branch rilis tidak dijalankan (lihat di atas).

---

## E. PERLINDUNGAN REGRESI

1. **`DendaInvoiceContractTest`** (11 test) — mengunci rumus total, anti-duplikasi, status nominal, dan kesetaraan layar/struk/PDF/WA. Gagal bila ada perubahan mapping kolom `penalty`.
2. **Kontrak DTO** — `penalty_amount` null-aware + `GlobalSearchRpcDecodeTest` (payload RPC berisi `penalty_amount`) memastikan kolom tidak jatuh ke nol saat berubah.
3. **Room migration test-path** — kolom `penaltyKnown` berversi; nilai default dipakai untuk baris lama.
4. **Suite existing** yang menyentuh nominal (`IrisanBillingAmountTest`, `IrisanInvoiceTotalTest`, `CanonicalTotalAllCategoriesTest`, `TagihanCalculatorTest`, `InvoiceDocumentTotalTest`, `ReceiptTextContractTest`, `AdminServerTableTest`) tetap berjalan penuh pada `testDebugUnitTest` — inilah gerbang CI (workflow `android-production-gate.yml` menjalankan `assembleDebug` + `testDebugUnitTest` sebelum rilis).
5. **E2E skrip** [scripts/e2e_device_denda_invoice.mjs](scripts/e2e_device_denda_invoice.mjs) dapat diulang kapan saja pada perangkat untuk memastikan denda tetap tampil pada build berikutnya.
