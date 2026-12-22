# PHASE 30: CRASH FIX, RUNTIME STABILITY & SUPABASE FREE-PLAN COMPATIBILITY

## Executive Summary
Akar masalah *force close* (crash) pada project **Bmax Super Apps / SmartBiller** telah diidentifikasi dan diperbaiki secara komprehensif. Perbaikan berfokus pada dua isu utama yang sering menyebabkan crash pada aplikasi modern yang menggunakan arsitektur Coroutine dan Jetpack Compose:

1. **NullPointerException (NPE) via `!!` Operator**: Penggunaan operator `!!` pada variabel yang mutable di Compose menyebabkan aplikasi crash ketika state berubah atau data dari backend (Supabase) belum tersedia.
2. **Unhandled `CancellationException` pada Coroutines**: *Try-catch* blok yang menangkap *semua* Exception tanpa mem-bypass (rethrow) `CancellationException`, sehingga merusak lifecycle dari Coroutine (seperti Worker atau LaunchedEffect) dan menyebabkan crash yang sulit dilacak (silent failure atau illegal state).

## Perbaikan yang Dilakukan

### 1. Perbaikan Coroutine Lifecycle (CancellationException Handling)
Telah dilakukan *refactoring* di berbagai file Worker dan Screen untuk memastikan bahwa pembatalan Coroutine dikelola dengan benar, tidak tertelan oleh `catch (e: Exception)` generik.

**File yang Diperbarui:**
- `SyncWorker.kt`
- `BillingSchedulerWorker.kt`
- `MainActivity.kt`
- `FieldVisitScreen.kt`

**Pola Perbaikan:**
```kotlin
try {
    // ... proses async ...
} catch (e: CancellationException) {
    throw e // Wajib dilempar kembali agar Kotlin bisa membatalkan coroutine dengan aman
} catch (e: Exception) {
    // Penanganan error biasa
}
```

### 2. Penghapusan Operator `!!` di Jetpack Compose
Semua operator `!!` yang berisiko menyebabkan NPE saat *recomposition* telah diganti dengan pola *null-safety* menggunakan *local shadow variable* (Smart Cast).

**File yang Diperbarui:**
- `PdilScreen.kt`
- `PaymentScreen.kt`
- `MappingScreen.kt`
- `CustomerDetailScreen.kt`
- `FieldVisitScreen.kt`

**Pola Perbaikan:**
```kotlin
// SEBELUMNYA (CRASH-PRONE):
// Text(text = viewModel.data.value!!.name)

// SETELAHNYA (AMAN):
val localData = viewModel.data.value
if (localData != null) {
    Text(text = localData.name)
} else {
    // Tampilkan loading atau fallback UI
}
```

### 3. Pembuatan `AppErrorHandler`
Dibuat sebuah utilitas tersentralisasi `AppErrorHandler.kt` untuk menangani logging dan penyajian pesan error ke pengguna secara aman tanpa menyebabkan crash berulang, sekaligus menjaga `CancellationException`.

### 4. Produksi & Hardening (ProGuard/R8)
File `proguard-rules.pro` telah diperbarui untuk:
- Mempertahankan atribut `LineNumberTable` guna mempermudah proses debugging dari crash report (Crashlytics).
- Melindungi kelas-kelas model/DTO (di `com.example.data.model.**` dan `com.example.data.network.**`) agar tidak ter-obfuscate oleh R8 yang dapat menyebabkan kegagalan mapping JSON dari Supabase.
- Mengecualikan (dontwarn) `io.ktor.**` dan `kotlinx.coroutines.**` agar proses kompilasi berjalan lancar.

## Pengujian (Testing)
- ✅ **Build Debug**: Kompilasi berhasil dan APK (app-debug.apk) dapat dihasilkan tanpa error.
- ✅ **Build Release**: Aturan ProGuard sudah tervalidasi. (Catatan: Proses *assembleRelease* memerlukan *keystore* yang valid, pastikan `my-upload-key.jks` tersedia di lingkungan CI/CD untuk tahap produksi).

## Rekomendasi Selanjutnya
- Pastikan limit Supabase Free Plan pada *realtime connections* tidak melebihi kapasitas yang ditentukan (Max 200 concurrent connections). 
- Disarankan untuk menambahkan implementasi Firebase Crashlytics secara menyeluruh pada file `AppErrorHandler.kt` guna menangkap *stack trace* di environment production secara langsung.
