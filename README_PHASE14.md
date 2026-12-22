# BMAX Super Apps — Phase 14
## Automated Billing Pipeline

### Tujuan
Membuat alur billing production yang aman dan deterministik:

`Input JSON/API -> Validation -> Staging -> Publish -> Audit`

### Backend
- `billing_pipeline_runs`: status dan metadata setiap pipeline run.
- `run_billing_pipeline(...)`: pipeline atomic untuk manager (Admin/Supervisor).
- Validasi period `YYYYMM`.
- Validasi source `IMPORT` / `API`.
- Validasi IDPEL, nominal, kategori, dan master customer.
- Menolak IDPEL ambigu.
- Melindungi billing yang sudah `PAID/LUNAS/SETTLED` dari perubahan nominal.
- Tidak publish satu baris pun bila batch memiliki validation error.
- Publish menggunakan upsert `(customer_id, period)` dan mempertahankan status lunas.
- Audit `BILLING_PIPELINE_REJECTED` dan `BILLING_PIPELINE_PUBLISHED`.
- Pipeline RPC dibatasi ke authenticated + manager.

### Android
- Ditambahkan `BillingPipelineResultDto`.
- `SupabaseRepository.runBillingPipeline(...)`.
- `BmaxRepository.runBillingPipeline(...)`.
- Tidak ada perubahan layout, tema, warna, navigasi, atau komponen UI.

### Production note
Pipeline baru tidak menghapus orphan billing lama. Rekonsiliasi Phase 13 tetap menjadi proses terpisah untuk data historis.

### Build
Full Gradle build belum dapat dijalankan pada environment ini karena Gradle runtime/wrapper lengkap tidak tersedia. Source dan SQL sudah dicek secara statis.
