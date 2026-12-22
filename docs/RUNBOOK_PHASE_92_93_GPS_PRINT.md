# Runbook — Phase 92 & 93 (GPS Biller + Riwayat Cetak)

Dokumen ini dipakai untuk menerapkan:

- `supabase/migrations/phase_92_biller_location_detail_history.sql`
- `supabase/migrations/phase_93_invoice_print_logs.sql`

Keduanya **idempotent** dan tidak mengubah tabel bisnis. Jalankan berurutan pada
environment yang sama dengan aplikasi/backoffice.

> **Aturan utama:** database lebih dulu, APK baru belakangan. APK baru memanggil
> `upsert_biller_live_location_v2` dan `log_invoice_print`; bila migrasi belum ada,
> heartbeat GPS gagal dan outbox cetak akan retry/DEAD.

## 1. Prasyarat

- Akses SQL Editor Supabase proyek yang benar (bukan project lain).
- Backup/logika pemulihan environment sesuai kebijakan operasi.
- Tidak perlu menaruh kredensial server-side di chat atau source code.
- Pastikan file migrasi yang dipakai adalah versi terbaru di repository ini.

## 2. Terapkan migrasi

Buka **Supabase Dashboard → SQL Editor**, lalu jalankan berurutan:

1. Isi `supabase/migrations/phase_92_biller_location_detail_history.sql` → **Run**.
2. Isi `supabase/migrations/phase_93_invoice_print_logs.sql` → **Run**.

Jangan menjalankan phase 93 lebih dulu. Phase 92 membuat detail live, riwayat
posisi, dan RPC v2; phase 93 membuat log cetak dan RPC baca/tulisnya.

Jika environment sudah pernah menjalankan versi lama file ini, jalankan ulang
**file utuh** terbaru. Phase 92 melakukan `drop function`/`create` untuk
`admin_live_biller_locations` karena return type berubah, sedangkan fungsi lain
memakai `create or replace`; keduanya aman dijalankan ulang. Jangan memotong isi
file karena setiap file sudah dibungkus `begin; ... commit;`.

## 3. Reload schema cache PostgREST

Jalankan di SQL Editor:

```sql
notify pgrst, 'reload schema';
```

Jika Dashboard menyediakan tombol **Reload schema cache**, tombol itu juga boleh
dipakai. Tunggu beberapa detik sebelum menguji backoffice.

## 4. Verifikasi objek database

Jalankan query berikut dan pastikan hasilnya lengkap.

```sql
-- Tabel baru
select
  to_regclass('public.biller_location_history') as history_table,
  to_regclass('public.invoice_print_logs') as print_table;

-- Kolom detail heartbeat
select column_name, data_type
from information_schema.columns
where table_schema = 'public'
  and table_name = 'biller_live_locations'
  and column_name in (
    'provider', 'is_mocked', 'battery_pct', 'is_charging',
    'speed_mps', 'heading_deg', 'app_version', 'background_granted'
  )
order by column_name;

-- Kolom tabel riwayat dan log cetak (harus tidak ada baris hasil)
with expected(table_name, column_name) as (values
  ('biller_location_history', 'id'),
  ('biller_location_history', 'profile_id'),
  ('biller_location_history', 'biller_id'),
  ('biller_location_history', 'username'),
  ('biller_location_history', 'full_name'),
  ('biller_location_history', 'ulp_id'),
  ('biller_location_history', 'region_id'),
  ('biller_location_history', 'latitude'),
  ('biller_location_history', 'longitude'),
  ('biller_location_history', 'accuracy_m'),
  ('biller_location_history', 'provider'),
  ('biller_location_history', 'is_mocked'),
  ('biller_location_history', 'battery_pct'),
  ('biller_location_history', 'is_charging'),
  ('biller_location_history', 'speed_mps'),
  ('biller_location_history', 'heading_deg'),
  ('biller_location_history', 'background_granted'),
  ('biller_location_history', 'recorded_at'),
  ('invoice_print_logs', 'id'),
  ('invoice_print_logs', 'client_event_id'),
  ('invoice_print_logs', 'profile_id'),
  ('invoice_print_logs', 'biller_id'),
  ('invoice_print_logs', 'username'),
  ('invoice_print_logs', 'full_name'),
  ('invoice_print_logs', 'ulp_id'),
  ('invoice_print_logs', 'transaction_id'),
  ('invoice_print_logs', 'customer_id'),
  ('invoice_print_logs', 'customer_name'),
  ('invoice_print_logs', 'period'),
  ('invoice_print_logs', 'category'),
  ('invoice_print_logs', 'amount'),
  ('invoice_print_logs', 'admin_bank'),
  ('invoice_print_logs', 'penalty'),
  ('invoice_print_logs', 'total_amount'),
  ('invoice_print_logs', 'payment_method'),
  ('invoice_print_logs', 'payment_status'),
  ('invoice_print_logs', 'stand_meter'),
  ('invoice_print_logs', 'tarif_daya'),
  ('invoice_print_logs', 'meter_no'),
  ('invoice_print_logs', 'printed_at'),
  ('invoice_print_logs', 'recorded_at'),
  ('invoice_print_logs', 'app_version'),
  ('invoice_print_logs', 'paper_width')
)
select e.table_name, e.column_name
from expected e
left join information_schema.columns c
  on c.table_schema = 'public'
 and c.table_name::text = e.table_name
 and c.column_name::text = e.column_name
where c.column_name is null
order by e.table_name, e.column_name;

-- RPC utama
select proname, pg_get_function_identity_arguments(oid) as args
from pg_proc
where pronamespace = (select oid from pg_namespace where nspname = 'public')
  and proname in (
    'upsert_biller_live_location_v2',
    'upsert_biller_live_location',
    'admin_live_biller_locations',
    'admin_biller_location_history',
    'prune_biller_location_history',
    'log_invoice_print',
    'admin_invoice_print_logs',
    'prune_invoice_print_logs'
  )
order by proname;
```

Yang harus ada:

- `biller_location_history` dan `invoice_print_logs` tidak `NULL`.
- 8 kolom detail heartbeat di atas.
- Query kolom tabel riwayat/log mengembalikan **nol baris** (tidak ada kolom yang
  hilang).
- RPC dengan signature berikut:
  - `upsert_biller_live_location_v2(double precision, double precision, double precision, text, boolean, integer, boolean, double precision, double precision, text, boolean, timestamptz)`
  - `upsert_biller_live_location(double precision, double precision, double precision)`
  - `admin_live_biller_locations()`
  - `admin_biller_location_history(uuid, timestamptz, timestamptz, integer)`
  - `prune_biller_location_history()`
  - `log_invoice_print(jsonb)`
  - `admin_invoice_print_logs(timestamptz, timestamptz, text, text, integer, integer)`
  - `prune_invoice_print_logs()`
- Wrapper lama `upsert_biller_live_location` tetap ada agar APK lama masih bisa
  mengirim posisi selama masa transisi.

Opsional, cek cron retensi **hanya bila ekstensi `pg_cron` terpasang**:

```sql
select jobname, schedule
from cron.job
where jobname in ('biller-location-history-prune', 'invoice-print-logs-prune')
order by jobname;
```

Jadwal yang diharapkan: `biller-location-history-prune` = `15 3 * * *` dan
`invoice-print-logs-prune` = `30 3 * * *`. Bila `pg_cron` tidak tersedia, jangan
menjalankan query `cron.job`. Retensi riwayat lokasi tetap dibersihkan saat
heartbeat; retensi log cetak (1 tahun) perlu dijadwalkan terpisah atau dipanggil
manual dengan `select public.prune_invoice_print_logs();`.

## 5. Smoke test backoffice GPS

Masuk sebagai ADMIN/SUPERVISOR yang memiliki scope ULP:

1. Buka `/dashboard/gps`.
2. Pastikan daftar posisi live tampil tanpa banner error.
3. Pilih satu biller.
4. Periksa detail: alamat OpenStreetMap, provider, baterai, status pengisian,
   kecepatan, versi aplikasi, izin latar belakang, dan indikator lokasi mock
   bila perangkat melaporkannya.
5. Pilih rentang jejak 6 jam, 24 jam, atau 30 hari.
6. Pastikan garis jejak, titik awal, dan titik terbaru muncul, tanpa pesan
   “Riwayat posisi tidak dapat dimuat”.
7. Pastikan APK lama yang masih terpasang tetap memperbarui posisi live
   (kompatibilitas wrapper v1).

Catatan: trail dibatasi 2.000 titik terbaru oleh RPC. UI akan menyebutkan bila
batas itu tercapai; data lama tetap tersimpan sesuai retensi 30 hari.

## 6. Smoke test Riwayat Cetak

Riwayat baru terisi setelah ada cetak **berhasil** dari aplikasi Biller versi
yang mengirim outbox `INVOICE_PRINT`.

1. Buka `/dashboard/print-history`.
2. Atur tanggal mencakup waktu cetak uji.
3. Pastikan baris muncul dan filter biller/pencarian bekerja.
4. Pastikan invoice berstatus **BELUM DIBAYAR** juga tampil, bukan hanya LUNAS.
5. Periksa total invoice, admin bank, denda, metode, versi aplikasi, dan lebar
   kertas.

Cek langsung di SQL Editor:

```sql
select count(*) as total, max(printed_at) as terakhir
from public.invoice_print_logs;
```

Bila kosong setelah cetak, periksa koneksi perangkat dan antrean outbox
`sync_queue` (tipe `INVOICE_PRINT`) pada aplikasi Biller.

Retensi data: riwayat lokasi dibersihkan setelah 30 hari; log cetak disimpan
hingga 1 tahun.

## 7. Uji canary APK baru sebelum rilis

Lakukan pada **satu perangkat/perangkat uji**, bukan seluruh armada:

1. Build/install APK baru.
2. Login sebagai Biller.
3. Pastikan gate meminta izin lokasi dan **Allow all the time**.
4. Aktifkan GPS sistem, lalu biarkan aplikasi di latar belakang.
5. Tunggu heartbeat (±60 detik), lalu cek `/dashboard/gps`:
   - posisi live berubah;
   - detail provider/baterai/izin latar belakang terisi;
   - indikator mock sesuai kondisi perangkat;
   - titik riwayat bertambah.
6. Cetak satu invoice, termasuk invoice monitoring yang belum dibayar.
7. Cek `/dashboard/print-history`: baris baru muncul dengan status yang benar.
8. Cek console/network browser: tidak ada error schema cache.
9. Uji satu akun ADMIN/SUPERVISOR lain untuk memastikan scope ULP tetap benar.

## 8. Urutan rilis APK

1. Phase 92 diterapkan.
2. Phase 93 diterapkan.
3. Schema cache di-reload.
4. Verifikasi objek database lulus.
5. Smoke test canary APK lulus (GPS + cetak + riwayat).
6. Baru naikkan `versionCode`/rilis APK ke seluruh biller.
7. Pantau heartbeat GPS dan jumlah log cetak masuk selama periode awal.

Jangan merilis APK lebih dulu walaupun backoffice sudah diperbarui.

## 9. Tanda masalah dan tindakan cepat

| Gejala | Penyebab umum | Tindakan |
|---|---|---|
| `Could not find the function ... in the schema cache` | Migrasi belum jalan atau cache belum reload | Jalankan migrasi yang kurang, lalu `notify pgrst, 'reload schema'` |
| GPS live lama tetap ada tetapi detail kosong | Phase 92 belum diterapkan | Terapkan phase 92 dan reload cache |
| Trail selalu error | RPC `admin_biller_location_history` belum ada | Cek objek SQL dan terapkan phase 92 |
| Heartbeat APK baru gagal | `upsert_biller_live_location_v2` belum ada | Terapkan phase 92 sebelum APK baru |
| Riwayat Cetak kosong | Belum ada cetak sukses atau phase 93 belum ada | Cetak dari APK baru, cek outbox, terapkan phase 93 |
| Outbox `INVOICE_PRINT` DEAD | RPC `log_invoice_print` belum ada | Terapkan phase 93; pertahankan payload agar bisa di-retry |
| Data lintas ULP terlihat | Scope RPC/RLS tidak sesuai | Periksa role dan `ulp_id` akun; jangan memakai akun global untuk uji supervisor |

## 10. Rollback

Tidak ada rollback otomatis untuk tabel/riwayat. Migrasi tidak menghapus data
atau tabel bisnis, dan wrapper v1 dipertahankan sehingga APK lama tetap dapat
mengirim posisi. Jika APK baru bermasalah, hentikan rollout dan pertahankan
database; jangan menghapus tabel riwayat untuk “mengembalikan” aplikasi.
