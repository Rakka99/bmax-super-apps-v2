# BMAX SuperApps — Invoice Payment & Print Performance Fix

Tanggal: 2026-09-09

## Root cause yang diperbaiki

1. **Total billing server terbaca tidak valid**
   - Nilai numeric Supabase dapat diterima sebagai decimal, misalnya `29297.00`.
   - Parser lama memakai `toLongOrNull()` sehingga nilai decimal dianggap invalid.
   - Client sekarang melakukan parsing numeric yang toleran terhadap skala decimal tanpa mengubah kontrak/RPC/database.

2. **Invoice lokal berpotensi menampilkan nominal berbeda dari transaksi server**
   - Transaksi tetap memakai total authoritative dari database melalui RPC existing.
   - Setelah transaksi berhasil, `PaymentEntity` sekarang menyimpan nominal yang benar-benar diterima server (`result.amount` dan `result.total_amount`).
   - Tidak ada perubahan entity/table/migration.

3. **Cetak invoice lambat**
   - Implementasi lama mengirim data gambar satu byte per write ke Bluetooth.
   - Implementasi baru membangun satu payload ESC/POS lalu mengirimnya sebagai satu blok.
   - Konversi bitmap dipindahkan ke worker IO dan memakai pembacaan pixel per baris untuk mengurangi overhead.

4. **Double tap / cetak bersamaan**
   - Tombol 58mm dan 80mm dikunci selama proses pencetakan.
   - State dikembalikan pada `finally`, termasuk saat terjadi exception.

5. **Riwayat cetak**
   - `InvoicePrintHistoryStore.markPrinted()` tetap hanya dipanggil pada `Result.success` dari proses print.
   - Print gagal tidak membuat riwayat baru.
   - Penyimpanan tetap memakai SharedPreferences; tidak membuat struktur database baru.

## Integritas yang dipertahankan

- Tidak ada perubahan schema/migration Supabase.
- Tidak ada tabel Room baru.
- Tidak ada kolom Room baru.
- Tidak ada perubahan navigation utama.
- Tidak ada rewrite aplikasi.
- RPC `create_billing_payment` tetap digunakan.
- Payment method UI tetap dinormalisasi ke kontrak backend (`CASH`, `TRANSFER`, `QRIS`, `VA`, `OTHER`).

## File utama yang dipatch

- `app/src/main/java/com/example/data/repository/SupabaseRepository.kt`
- `app/src/main/java/com/example/data/repository/BmaxRepository.kt`
- `app/src/main/java/com/example/ui/screens/payment/InvoicePreviewScreen.kt`
- `app/src/main/java/com/example/ui/screens/printer/BluetoothPrinterManager.kt`

## Verifikasi yang wajib dilakukan pada perangkat

- Login Biller existing.
- Pilih customer/billing.
- Pastikan nilai invoice sesuai data database atau gunakan tombol `Gunakan Nilai Database`.
- Pilih `Titip Bayar (Tunai)`.
- Pastikan pembayaran sukses dan halaman Cetak Invoice terbuka.
- Uji printer 58mm dan 80mm.
- Pastikan riwayat baru muncul hanya setelah print sukses.
- Putuskan printer lalu uji print gagal; pastikan tidak ada history baru.

## Build note

Environment source ini tidak menyediakan `gradle-wrapper.jar` dan Android SDK/ADB yang siap pakai, sehingga APK final perlu dibuild pada environment Android/CI yang memiliki Android SDK dan wrapper lengkap.
