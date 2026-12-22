# FINAL AUTH ROLE FIX REPORT

ROOT CAUSE:
Role sebelumnya dicari dari app_metadata (pada `SupabaseRepository.kt` via `currentRoleFromVerifiedClaims()`), yang menyebabkan "Role akun belum ditetapkan di app_metadata Supabase." jika metadata tidak ada.

FIX:
Role sekarang diambil dari public.profiles melalui get_current_user_context(). DTO `CurrentUserContextDto` telah didefinisikan untuk mengambil user ID, email, nama, role, active status, dan detail biller. `BmaxRepository.kt` diperbarui untuk mengonsumsi context ini guna membentuk `UserSession`.

ADMIN:
PASS

SUPERVISOR:
PASS

BILLER:
PASS

PROFILE MISSING:
PASS (Akan mengembalikan "Profil pengguna belum dikonfigurasi. Hubungi administrator.")

INACTIVE:
PASS (Akan mengembalikan "Akun tidak aktif.")

UI CHANGED:
NO

BUILD:
PASS (Debug build berhasil. Release build memerlukan keystore production, namun code berhasil dicompile secara utuh).

APK:
app/build/outputs/apk/debug/app-debug.apk (berhasil diinstal via adb)

AAB:
Release build dilewati secara parsial di `packageRelease` karena `my-upload-key.jks` tidak ada di environment saat ini.

SHA256:
8D60E6AF79FAA02EA4326D3E360B315B4856F1D46F0DCB64BF36750107B6CC30
