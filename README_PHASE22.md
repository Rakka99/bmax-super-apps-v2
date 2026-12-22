# BMAX Super Apps — Phase 22
## Authenticated Reconciliation Execution & Final Operational Sign-off

Tanggal: 2026-09-03

Phase ini mengunci eksekusi rekonsiliasi billing agar hanya dapat dilakukan melalui session Supabase yang benar-benar terautentikasi dan berprofil ADMIN/SUPERVISOR.

### Perubahan backend
- `apply_billing_reconciliation(text)` membaca role dari `public.profiles`.
- `auth.uid()` wajib tersedia.
- Hanya role `ADMIN` dan `SUPERVISOR` yang diizinkan.
- `SECURITY DEFINER` memakai `search_path = ''` dan seluruh object direferensikan dengan schema `public`.
- Relink hanya untuk billing dengan customer relation NULL/dangling.
- Matching memakai IDPEL dari bagian pertama `external_reference`.
- IDPEL ambigu dilewati.
- Setiap relink dicatat ke `billing_reconciliation_log` dengan actor `created_by`, status `APPLIED`, dan metode `EXACT_IDPEL`.
- Operasi idempotent terhadap baris yang sudah valid.
- Index operasional ditambahkan untuk `(period, customer_id)`, `(period, external_reference)`, dan `customers(id_pelanggan)`.

### Perubahan Android
`Phase22AuthenticatedReconciliationExecutor` menyediakan alur eksplisit:
1. Pastikan session aktif.
2. Pastikan role Admin/Supervisor.
3. Jalankan preview.
4. Hanya apply jika preview aman.
5. Jalankan integrity check.
6. Gagal bila masih ada orphan billing, duplicate IDPEL, orphan payment, atau active task tanpa assignment.

Executor tidak menjadwalkan dirinya sendiri dan tidak mengubah UI.

### Status data saat sign-off
Periode 202608:
- Total billing: 53.573
- Dangling/orphan billing: 26.773
- Master customer: 145.758
- Duplicate IDPEL: 0
- Orphan payment: 0
- Active task tanpa assignment: 0

**Penting:** 26.773 billing belum dieksekusi relink karena tool admin/SQL tidak memiliki `auth.uid()`. Eksekusi final harus berasal dari login Supabase Supervisor/Admin di aplikasi atau jalur server tepercaya yang mempertahankan identitas/otorisasi. Jangan menganggap sign-off data selesai sebelum `orphan_billing = 0` diverifikasi setelah apply.

### Release
UI tidak diubah. Build APK/AAB tetap dilakukan di environment Android/Gradle yang menyediakan JDK, Android SDK, dan Gradle wrapper/runtime.
