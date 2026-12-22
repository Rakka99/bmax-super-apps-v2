# Release 2.7.0-ppob (16 Desember 2026)

## Perubahan terakhir
- Judul aplikasi pada header Dashboard memakai font **Transformers Movie**
  (`app/src/main/res/font/transformers_movie.ttf`, 49.380 byte; Alphabet & Type,
  freeware personal & profesional; lisensi di `docs/fonts/transformers-movie-license.txt`),
  ditampilkan sebagai `BMAX SUPER APPS` warna primary. Spasi dirapatkan agar
  rapi: tracking `-0.9sp`, judul dipecah menjadi tiga kata dalam `Row` dengan
  jarak antar-kata `5dp` (menggantikan spasi bawaan font yang lebar); semantik
  aksesibilitas tetap `BMAX SUPER APPS`. Font ini hanya dipakai pada judul
  aplikasi; heading, tombol, angka, dan teks lain tetap Plus Jakarta Sans / Inter.
- Header Dashboard dirapikan: judul aplikasi di kiri dengan
  subjudul “Ringkasan operasional & penagihan”, lonceng notifikasi broadcast di
  kanan (target sentuh 44dp, badge unread tetap berfungsi). Widget tanggal-jam
  dan logo aplikasi di header dihapus.
- Padding bawah berlebih pada daftar Dashboard dikurangi (96dp → 16dp) karena
  Scaffold sudah menyediakan ruang bottom navigation, sehingga menu operasional
  cepat berada tepat di atas bottom nav tanpa area kosong besar.
- Build release R8 (`minifyEnabled=true`, `shrinkResources=true`) berhasil
  (16 Des 2026, 21:35 WIB; APK 6.929.533 byte).
- Bukti tampilan judul rapat:
  `docs/evidence/ppob-self-topup-20261215/13-release-judul-transformers-rapat.png`.

## Artifact
- `app-release-2.7.0-ppob.apk` di root proyek (6.945.917 byte, 17 Des 2026
  15:30 WIB), hasil `:app:assembleRelease` dengan font judul Transformers Movie
  dan perbaikan bug PPOB (lihat `docs/BUG_AUDIT_PPOB_2026-12-17.md`).
- `app-release-2.7.0-ppob-midtrans.apk` di root proyek (6.945.917 byte,
  17 Des 2026 18:44 WIB, SHA-256
  `E2FF1A9D2D927787682813A52A30A33168556DD934D098F79C8FFB6EEA62FE95`),
  berisi top up saldo per user via Midtrans (Phase 122, lihat
  `docs/PPOB_MIDTRANS_TOPUP.md`), terpasang di `ed2ec207`.
- Package `id.bmax.smdk`, `versionCode=30`, `versionName=2.7.0-ppob`,
  `minSdk=26`, `targetSdk=37`.
- Ditandatangani keystore release `smartbiller.jks`
  (CN=Smart Biller, O=Bmax, OU=Bmax Smdk, L=Sumedang, ST=Jawa Barat, C=ID);
  SHA-256 sertifikat `e02477c4d3dd720f45aef570c2452f78b28609d6dd814197c8360e3d1469a39b`.
- Terpasang dan terverifikasi di perangkat OPPO CPH2755 (`ed2ec207`);
  bukti: `docs/evidence/ppob-self-topup-20261215/09-release-dashboard-header-hanya-lonceng.png`.

## Status produksi
- `ppob_settings.enabled=false`, `pay_enabled=false`; data uji PPOB kosong;
  baseline saldo IAK 0; total saldo wallet 0.
