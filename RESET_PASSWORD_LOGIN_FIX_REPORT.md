# BMAX SuperApps — Reset Password / Biller Login Fix

Tanggal: 2026-09-06

## Root Cause
Reset password di Supabase sudah berhasil pada database/Auth layer, tetapi login Biller menggunakan username dan repository memetakan username ke domain yang salah.

- Auth identity Biller di `auth.users` / `profiles.email` menggunakan `<username>@bmax.local`.
- `app/build.gradle.kts` sebelumnya memiliki fallback `BMAX_AUTH_DOMAIN = bmax.co.id`.
- Akibatnya username `53511.wildan` diubah menjadi `53511.wildan@bmax.co.id`, sehingga Supabase Auth mengembalikan `Invalid login credentials` walaupun password sudah berhasil direset.

## Fix
- Fallback `BMAX_AUTH_DOMAIN` diubah menjadi `bmax.local`.
- `BmaxRepository.loginWithEmail()` mempertahankan email yang sudah mengandung `@` tanpa perubahan.
- Username Biller tanpa `@` sekarang selalu dipetakan ke `<username>@bmax.local`.
- Mekanisme reset password server-side existing `reset_biller_password` tidak dihapus atau diganti.

## Expected Flow
Admin reset password -> `reset_biller_password` -> password Auth berubah -> Biller input username -> app map ke `username@bmax.local` -> Supabase Auth `signInWith(Email)` -> login berhasil.

## Safety
Tidak ada service-role key di Android dan tidak ada password plaintext yang disimpan ke database/source.
