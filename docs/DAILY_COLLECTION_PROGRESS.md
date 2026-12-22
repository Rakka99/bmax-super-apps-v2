# Progres Pelunasan Hari Ini (Android)

Tanggal: 14 Desember 2026
Versi aplikasi: **2.6.7** (versionCode **29**)
APK: `app-debug-2.6.7-daily-collection.apk`

## Penempatan

Strip ringkas **“Hari Ini”** berada di dalam kartu **Hero Performa Tagihan**,
setelah komposisi bulanan dan sebelum footer update/detail. Tujuannya agar
metrik harian terlihat tanpa menambah kartu baru dan dashboard tetap ringkas.

Isi strip:

- total pelunasan hari ini (Rp),
- jumlah tagihan lunas dan pelanggan,
- rincian periode aktif vs periode lama,
- rincian IRISAN 2/3/4 bulan,
- progress bar terhadap target harian,
- tap untuk membuka dialog rincian.

## Definisi angka

“Pelunasan hari ini” adalah **semua baris `billings` yang berstatus PAID pada
tanggal berjalan**, bukan hanya periode aktif.

- Zona waktu: `Asia/Jakarta`.
- Timestamp: `COALESCE(synced_at, updated_at)`.
- Nominal: `billings.amount` (RPTAG).
- Baris bernominal 0 tidak dihitung sebagai pelunasan.
- Periode lama dan IRISAN 2/3/4 bulan ikut total.
- `current_period_*` dan `old_period_*` hanya rincian, bukan filter.

## Target harian

Target memakai Target Saldo yang sudah ada dengan milestone default hari ini:

```text
sisa awal hari = sisa ke target + pelunasan periode aktif hari ini
target harian  = ceil(sisa awal hari / sisa hari menuju milestone)
progres        = total pelunasan hari ini / target harian
```

Periode aktif ditambahkan kembali karena saldo berjalan sudah berkurang oleh
pembayaran hari ini. Total pelunasan (semua periode) boleh melebihi 100%.
Target harian tetap dihitung dari saldo periode aktif; periode lama tetap masuk
total pelunasan.

## Backend

Migrasi: `supabase/migrations/phase_117_daily_collection_summary.sql`

RPC: `public.app_daily_collection_summary(p_active_period text, p_date date)`

Mengembalikan satu baris:

- `paid_amount`, `paid_count`, `paid_customers`
- `current_period_amount`, `current_period_count`
- `old_period_amount`, `old_period_count`
- `two_month_amount/count`, `three_month_amount/count`,
  `four_month_amount/count`
- `irisan_amount/count`

Scope role:

- ADMIN global: semua ULP
- ADMIN ULP: ULP profil
- SUPERVISOR: ULP profil; tanpa ULP = nol
- BILLER: `biller_id` sendiri

RPC read-only, `SECURITY DEFINER`, grant hanya untuk `authenticated` dan
`service_role`.

## Android

- DTO: `app/src/main/java/com/example/data/network/DailyCollectionSummaryDto.kt`
- Domain: `app/src/main/java/com/example/data/repository/DailyCollectionSummary.kt`
- Kalkulator target: `app/src/main/java/com/example/util/DailyCollectionProgress.kt`
- Repository: `BmaxRepository.dailyCollectionSummary`,
  `loadDailyCollectionSummary()`, refresh setelah event Realtime billing.
- UI: `DashboardScreen.kt` — `DailyCollectionStrip` dan
  `DailyCollectionDetailDialog`.

## Verifikasi

- RPC diuji sebagai ADMIN global, BILLER, dan SUPERVISOR.
- Uji data historis `2026-11-30`: total mencakup periode lama, 2 bulan, dan
  IRISAN; baris IRISAN bernominal 0 tidak ikut.
- Unit test kalkulator target, flag ringkasan, dan decode DTO.
- Build APK debug bertanda tangan release berhasil; `aapt` membaca
  `versionCode=29`, `versionName=2.6.7`, package `id.bmax.smdk`.

## Build release R8 (2.6.7)

- `./gradlew :app:assembleRelease` berhasil, 16m18s.
- Artefak: `app/build/outputs/apk/release/app-release.apk` (6,47 MB),
  disalin ke `app-release-2.6.7-daily-collection.apk`.
- `aapt`: package `id.bmax.smdk`, `versionCode=29`, `versionName=2.6.7`,
  `minSdk=26`, `targetSdk=37`.
- `apksigner`: verifikasi OK, Signature Scheme v2, sertifikat
  `CN=Smart Biller, O=Bmax` (SHA-256
  `e02477c4d3dd720f45aef570c2452f78b28609d6dd814197c8360e3d1469a39b`).
  v1/v3 tidak aktif: `minSdk=26` sudah cukup dengan v2.
- SHA-256 APK:
  `C027657191B28CF7B6077134783A7E2F444F2759A5AB8001875BDF0A509DB011`.
- R8 gagal `OutOfMemoryError` pada heap Gradle 1280 MiB. Heap dinaikkan ke
  `-Xmx2g -XX:MaxMetaspaceSize=768m` di `gradle.properties`; build berikutnya
  lolos. Mesin ~4 GB, jadi build memakai pagefile: lambat, bukan gagal.
- Diuji di perangkat fisik 15 Des 2026 (lihat
  `docs/DAILY_COLLECTION_E2E_2026-12-15.md`): upgrade 2.6.6 → 2.6.7,
  strip "Hari Ini" tampil dengan angka yang cocok dengan DB, dialog rincian
  terbuka/tertutup, cold start ulang, layout 360dp/412dp, tanpa crash.
  Pemanggilan RPC dan decode DTO `kotlinx.serialization` terbukti jalan
  pada build release R8.
