# Laporan E2E Pelunasan Hari Ini (Android 2.6.7) — 15 Desember 2026

Perangkat: OPPO CPH2755, Android 17 (SDK 37), layar fisik 720×1604,
density fisik 320 dengan override 272 (≈423dp), zona waktu `Asia/Jakarta`.
APK: `app-release-2.6.7-daily-collection.apk` (release R8, versionCode 29,
versionName 2.6.7, SHA-256
`C027657191B28CF7B6077134783A7E2F444F2759A5AB8001875BDF0A509DB011`).
Bukti tangkapan layar: `docs/evidence/daily-collection-e2e-20261215/`.

## Persiapan

- Perangkat terhubung via ADB (`ed2ec207`).
- Versi terpasang sebelumnya: 2.6.6 (versionCode 28), sesi login biller
  **RAHMAT KARDIAT** (ULP Sumedang Kota, `biller_id = 53511.wildan`).
- `adb install -r` → `Success`. `dumpsys package` membaca versionCode 29 /
  versionName 2.6.7; sesi login lama tetap dipakai (tidak perlu login ulang).

## Skenario dan hasil

| # | Uji | Hasil | Bukti |
|---|---|---|---|
| 1 | Upgrade 2.6.6 → 2.6.7 via `adb install -r` | Lulus | `Success`; versionCode 29, versionName 2.6.7 |
| 2 | Cold start, splash versi | Lulus | Splash menampilkan `v2.6.7` — `03-splash-v267.png` |
| 3 | Strip "HARI INI" tampil di dalam Hero Performa Tagihan | Lulus | `HARI INI • Sel, 15 Des`; `Rp 358.281`; `3 tagihan lunas • 3 pelanggan`; badge `3% target`; progress bar; `Target harian Rp 12,4 jt • TGL 20`; `3%` — `01-strip-dashboard.png` |
| 4 | Ketuk strip → dialog rincian | Lulus | `PELUNASAN HARI INI`, `Selasa, 15 Desember 2026 • semua periode`; `Rp 358.281`; `3 tagihan lunas • 3 pelanggan`; `TARGET HARIAN • TGL 20` `Rp 12.383.019` `3%`; `Sisa target Rp 12.024.738`; `Periode aktif Rp 358.281 • 3 tagihan`; `Periode lama Rp 0 • 0 tagihan` — `02-dialog-detail.png` |
| 5 | Tutup dialog via tombol `TUTUP` | Lulus | Dialog tertutup, dashboard utuh |
| 6 | Tutup dialog via tombol Back | Lulus | Dialog tertutup, dashboard utuh |
| 7 | Ketuk area lain pada strip (bukan teks) | Lulus | Dialog tetap terbuka; seluruh area strip responsif |
| 8 | Ketuk `Lihat Detail →` milik Hero | Lulus | Membuka dialog detail Hero (fitur lama), bukan dialog pelunasan |
| 9 | Cold start ulang (`force-stop` → start) | Lulus | Data dimuat ulang dari RPC; strip kembali `Rp 358.281`; `Sync: 15/12/2026 01:35`; status `LIVE`; crash buffer kosong |
| 10 | Layout 360dp (`wm density 320`) | Lulus | Hero tidak terpotong; strip & dialog utuh — `04-layout-360dp.png`, `05-dialog-360dp.png` |
| 11 | Layout 412dp (`wm density 280`) | Lulus | Hero tidak terpotong; strip & dialog utuh — `06-layout-412dp.png` |
| 12 | Kembalikan density 272 | Lulus | Override kembali 272; proses aplikasi hidup; strip tampil — `07-restored-423dp.png` |
| 13 | Log crash & error aplikasi | Lulus | `logcat -b crash` kosong; level E hanya noise ColorOS (`BufferQueueConsumer`, `OplusPredictiveBackController`, `OplusBracketLog`) |

## Verifikasi silang angka dengan database produksi

Query langsung `public.billings` untuk `biller_id = 53511.wildan`, tanggal
`2026-12-15` WIB (`COALESCE(synced_at, updated_at)`), `status = PAID`,
`amount > 0`, periode valid bukan `209912`:

| Waktu lunas (WIB) | Periode | amount | period_months | category |
|---|---|---|---|---|
| 15 Des 00:46 | 202612 | 65.924 | 1 | PREVENTIF |
| 15 Des 01:09 | 202612 | 83.121 | 1 | PREVENTIF |
| 15 Des 01:12 | 202612 | 209.236 | 1 | PREVENTIF |

Total = **358.281**, 3 baris, 3 pelanggan — sama dengan strip dan dialog.
Baris 14 Des 23:33 (7.149 dst.) dan 23:36 (78.933) WIB tidak ikut terhitung,
sesuai batas tanggal Asia/Jakarta.

### Target harian

- Saldo awal periode 202612 = PAID 72.021.981 + UNPAID 109.843.702 =
  181.865.683.
- Target saldo TGL 20 = `round(181.865.683 × 0,197419713)` = 35.903.871.
- Sisa ke target = 109.843.702 − 35.903.871 = 73.939.831.
- Sisa awal hari = 73.939.831 + 358.281 = 74.298.112.
- Sisa hari inklusif 15..20 Des = 6.
- Target harian = `ceil(74.298.112 / 6)` = **12.383.019** — sama dengan
  dialog (`Rp 12.383.019`).
- Sisa target harian = 12.383.019 − 358.281 = **12.024.738** — sama.
- Progres = 358.281 / 12.383.019 = 2,89% → label dibulatkan `3%` — sama.

## Catatan

- Pada uji ini tidak ada pelunasan periode lama, jadi baris "Periode lama"
  bernilai Rp 0; pencabangan `hasOldPeriod`, IRISAN 2/3/4 bulan, dan
  rincian periode lama sudah diverifikasi sebelumnya lewat RPC pada data
  historis 2026-11-30 dan unit test. Di perangkat, tampilan hanya
  menampilkan periode lama/IRISAN bila nilainya bukan nol.
- Refresh otomatis setelah event Realtime billing nyata tidak dipicu agar
  tidak menulis data ke produksi. Status Realtime di perangkat teramati
  `LIVE`; strip termuat pada pembukaan dashboard dan cold start.
- Pengamatan: tepat setelah `wm density` diubah (activity dibuat ulang),
  dua tap pertama pada strip belum membuka dialog; setelah UI stabil, tap
  pada seluruh area strip membuka dialog. Tidak terjadi pada kondisi
  pemakaian normal.
