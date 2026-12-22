# SUPABASE ANDROID CONFIGURATION GUIDE

This document explains how to configure Supabase for BMAX Super Apps. The Android app requires real credentials at build-time to avoid placeholder misconfigurations that cause login failures (`YOUR_PROJECT.supabase.co`).

## 1. Cara mengambil Project URL
- Buka dashboard Supabase (https://app.supabase.com).
- Pilih project `Bmax-Super-Apps` (Ref: `pcvzfthpbytrydsvrhtg`).
- Masuk ke menu **Project Settings -> API**.
- Pada bagian **Project URL**, salin URL (contoh: `https://pcvzfthpbytrydsvrhtg.supabase.co`).

## 2. Cara mengambil Publishable Key
- Di halaman **Project Settings -> API** yang sama.
- Pada bagian **Project API keys**, salin key yang bernama `anon` `public`.
- **JANGAN PERNAH** menggunakan `service_role` atau `secret key` di aplikasi Android.

## 3. Cara mengisi local.properties
Buat file `local.properties` di root project Android (sejajar dengan `build.gradle.kts` root).
Isi dengan:
```properties
SUPABASE_URL=https://pcvzfthpbytrydsvrhtg.supabase.co
SUPABASE_PUBLISHABLE_KEY=salinan_anon_key_disini
```

## 4. Cara build Debug
Jalankan perintah berikut di terminal:
```bash
./gradlew assembleDebug
```
APK Debug akan dihasilkan dan tetap menggunakan kredensial dari `local.properties` atau `.env.example` jika tidak tersedia (namun akan memunculkan error Konfigurasi Server di UI jika menggunakan placeholder).

## 5. Cara build Release
Jalankan perintah berikut:
```bash
./gradlew assembleRelease
```
**Penting:** Build Release memiliki validasi strict. Jika `SUPABASE_URL` atau `SUPABASE_PUBLISHABLE_KEY` berisi placeholder seperti `YOUR_`, build akan **GAGAL** dengan pesan `Production Supabase configuration is missing or still uses placeholder values.`.

## 6. Cara setup GitHub Secrets
Untuk CI/CD via GitHub Actions, tambahkan secret berikut di repositori:
- `SUPABASE_URL`
- `SUPABASE_PUBLISHABLE_KEY`

CI harus membaca environment variable ini untuk melewati build gate.

## 7. Cara memastikan APK tidak memakai YOUR_PROJECT.supabase.co
- Build release akan otomatis mencegahnya.
- Pada Debug, saat aplikasi dijalankan, layar Login akan mengecek validitas URL. Jika masih `YOUR_PROJECT`, layar Login akan menahan proses autentikasi dan menampilkan pesan *"Konfigurasi server belum tersedia"*, sehingga tidak ada network request nyasar ke endpoint placeholder.

## 8. Cara troubleshooting login
- Jika mendapat error "Konfigurasi server belum tersedia", periksa file `local.properties` dan pastikan kunci terisi benar tanpa kata `YOUR_`.
- Jika mendapat error "Server sedang tidak dapat dihubungi", periksa koneksi internet perangkat/emulator.
- Jika tidak bisa login biometrik, pastikan email/password login berhasil terlebih dahulu untuk menginisiasi sesi.
