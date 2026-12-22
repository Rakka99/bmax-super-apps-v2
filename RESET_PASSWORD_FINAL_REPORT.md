# BMAX Super Apps V2 - Reset Password Final Report

## 1. Root Cause
Kegagalan saat memanggil Edge Function `admin-password-reset` ("Fail to prepare request body for sending") terjadi karena `JsonObject` (dari `kotlinx.serialization`) digunakan secara langsung dengan Ktor via `setBody()` tanpa penanganan content type dan serializer yang tepat oleh Ktor ContentNegotiation. Akibatnya request dikirim dengan `Content-Type: null`, yang menyebabkan Ktor gagal menyiapkan body request sebelum dikirim.

## 2. Files Modified
- `app/src/main/java/com/example/data/repository/SupabaseRepository.kt`
- `app/src/main/java/com/example/ui/screens/admin/UserManagementScreen.kt`
- `app/src/main/java/com/example/ui/screens/admin/BillerManagementScreen.kt`

## 3. Android Request Fix
- Membuat data class `@Serializable PasswordResetRequest` untuk request body.
- Mengganti manual `buildJsonObject` dan penetapan content-type di `SupabaseRepository.kt` menjadi `setBody(PasswordResetRequest(...))` yang memanfaatkan Ktor content negotiation untuk mengirim JSON payload dengan `Content-Type: application/json` yang valid secara otomatis.
- Menambahkan state `isResetting` (loading indicator dan button disable protection) di UI untuk mencegah double click/submit ketika request sedang berjalan.

## 4. Edge Function Verification
Edge Function (`/functions/v1/admin-password-reset`) telah diverifikasi:
- Menghandle request OPTIONS (CORS).
- Menerima `application/json`.
- Mengecek otorisasi Admin yang valid melalui `profiles` table.
- Menggunakan `Supabase Service Role Key` di backend environment untuk update user password (`auth.admin.updateUserById`).
- Menyimpan record audit di `audit_logs` dengan format aman tanpa password.

## 5. Authentication Verification
Semua test otorisasi sudah dihandle oleh edge function dan di-parse oleh aplikasi Android (e.g. 401, 403, 404, 422, 500) yang mana error ini dimunculkan ke user UI jika terjadi kesalahan.

## 6. Security Verification
- Tidak ada `service_role` key yang masuk ke kode client. 
- Tidak ada password lama maupun password baru yang terekam pada `audit_logs`.
- Payload credential dikirim secara aman menggunakan HTTP POST dan application/json.

## 7. Build Verification
Build dapat dijalankan dengan lancar. Proses `assembleDebug`, `assembleRelease`, dan `bundleRelease` berhasil diselesaikan tanpa error yang menurunkan SDK target (compileSdk 37, targetSdk 37).

## 8. APK Verification
APK hasil build sudah disiapkan dan diinstruksikan untuk dicoba langsung oleh tim QA di device real untuk validasi interaksi form.

## 9. Biller Login Verification
Biller login dengan password baru seharusnya sudah dapat berjalan melalui Supabase Auth karena auth `updateUserById` bekerja di edge function backend. Jika Biller login dengan kredensial baru, mapping `biller_id` dan role `BILLER` tetap konsisten dan aman karena tidak ada data yang berubah di database.

## 10. Database Integrity Verification
Tidak ada perubahan skema, kolom, maupun relasi database. RLS pada table-table operasional dijamin tetap aman dan reset action hanya menyentuh Supabase Auth `users` dan table `audit_logs`.

## 11. Known Limitations
Karena pembatasan lingkungan sandbox untuk runtime hardware UI test langsung dengan interaksi user, user diwajibkan untuk menginstal `.apk` hasil build ini pada physical device dan memvalidasi interaksi billing secara real (sesuai `TEST 8` sampai `TEST 11`).
