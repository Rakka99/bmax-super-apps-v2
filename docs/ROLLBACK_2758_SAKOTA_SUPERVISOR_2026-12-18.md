# Rollback 2.758 Pelanggan Baru + Scope Supervisor SAKOTA - 18 Desember 2026

Tindak lanjut keputusan user:
- `DAYA BESAR` = RBM berprefix `SAKOTA` (`SAKOTA`, `SAKOTAG`, `SAKOTAB`) masuk **scope shared Supervisor**, bukan tagihan biller.
- Seluruh **2.758 pelanggan baru** hasil update master 16 Des 2026 ditarik kembali, setelah backup penuh dan pembersihan dependensi.
- 84 pelanggan baru ber-RBM `SAKOTA` ikut dihapus; aturan `SAKOTA` Supervisor tetap dipasang untuk data berikutnya.

## 1. Scope Supervisor RBM SAKOTA (Phase 123)

Migrasi: `supabase/migrations/phase_123_sakota_supervisor_rbm.sql`
(SHA-256 `A2EA0A6B8DAE714F2E253AA030BE02D7A349AC92014F47EA1B78BDA55951CB64`).

- `public.is_shared_supervisor_rbm(text)` sekarang `true` untuk prefix `SAKOTA%` (sebelumnya hanya `SAKOTAG`, `SAKOTAB`).
  - RLS `customers_select_scoped` dan `billings_select_scoped` otomatis: biller tidak bisa melihat/menagih; Supervisor/Admin tetap melihat sesuai ULP.
- `public.sweep_dead_retry_queue(...)` memakai `is_shared_supervisor_rbm(c.rbm_code)`, bukan hardcode.
- Edge `supabase/functions/pln-status-engine/index.ts` memakai helper `isSharedSupervisorRbm(rbm)` (prefix `SAKOTA`) dan filter `.ilike("rbm_code", "SAKOTA%")`, menggantikan seluruh hardcode `SAKOTAG`/`SAKOTAB`.
  - SHA-256 lokal = remote `B2461498AE04B1927181C1C1AF2DA024CE68B4F1D387FA64714D30292A7474F7`.
  - Backup remote sebelum deploy: `/opt/supabase-project/volumes/functions/pln-status-engine/index.ts.bak-sakota-20261218`.
  - `deno check` EXIT=0; `deno test` 33 passed, 0 failed.
- `NOTIFY pgrst, 'reload schema'` dijalankan.
- Baris lama `CIMALAKA` (1 pelanggan) tidak diubah.

### Uji rollback RLS (dalam transaksi, di-ROLLBACK)
- Helper: `SAKOTA=true`, `SAKOTAG=true`, `SAKOTAB=true`, `' sakota '=true`, `SAAKKA=false`.
- Dummy pelanggan + billing RBM `SAKOTA`, biller `DAYA BESAR`, ULP Sumedang:
  - Biller DAYA BESAR: customer 0, billing 0.
  - Biller `53511.wildan`: customer 0, billing 0.
  - Supervisor ULP Sumedang: customer 1, billing 1.
  - Admin: customer 1, billing 1.

## 2. Tarik kembali 2.758 pelanggan baru

Script: `.work/rollback_2758_20261218.py`
Log: `.work/rollback_2758_20261218.log`
Backup lokal: `.work/rollback_2758_20261218/`

Target: 2.758 IDPEL di `.work/customers_inserted_20261216.csv`, semuanya batch `created_at >= 2026-12-16`.

Satu transaksi DB (dengan lock `FOR UPDATE` baris target):
- Backup CSV sebelum hapus: `customers.csv` (2.758), `billings.csv` (743), `pitu_inquiry_audit.csv` (773), `pitu_stand_meter_queue.csv` (740).
- Hapus:
  - `pitu_inquiry_audit`: 773 baris yang tertaut pelanggan target.
  - `pitu_stand_meter_queue`: 740 baris.
  - `billings`: 743 baris periode `202612` (735 PAID, 8 UNPAID; 0 payments).
  - `customers`: 2.758 baris.
- Tidak dihapus:
  - 4 baris audit historis dengan IDPEL sama tetapi tidak tertaut pelanggan target (tetap ada).
  - 21.803 update lama (alamat/no_meter) dari master 16 Des tidak disentuh.
  - Pelanggan Tanjung Sari tidak disentuh.
  - Tabel historis/staging (`stage_c_hold_20261122`, `pdil_customer_master`, backup lama, staging import) tidak disentuh.

### Verifikasi pasca-commit

| Item | Hasil |
|---|---|
| Total `public.customers` | **200.021** |
| Pelanggan baru `created_at >= 2026-12-16` | **0** |
| Billing pelanggan target | **0** |
| Antrean `pitu_stand_meter_queue` target | **0** |
| Audit tertaut pelanggan target | **0** |
| Audit historis IDPEL sama (tidak tertaut) | **4** (tetap) |
| `billings` target sebelum hapus | 743 |
| `pitu_inquiry_audit` target sebelum hapus | 773 |
| `pitu_stand_meter_queue` target sebelum hapus | 740 |
| `DAYA BESAR` lama (`SAKOTAG` 1.327 + `SAKOTAB` 24 + `CIMALAKA` 1) | 1.352 (utuh) |

### SHA-256 backup

- `customers.csv`: `BCBD99094F21933D01E2F408D4E5F8869C001169A4303824EAEF067D7AC6EB60`
- `billings.csv`: `5B7E4E9D24C860438E51DD9FB8E53A7206E5AC6A4B674FBBB4C8BD93295816B9`
- `pitu_inquiry_audit.csv`: `8D8BF6F6726D1BF475AAB5A9EEAEBF1F6D95D30A5C94AB83A61BAFE60417B6CB`
- `pitu_stand_meter_queue.csv`: `5123BFBDB5C31E7D343BD6EFDF36C8FD95A11DE4E2AA6D75734F2EEA2F3FF369`

### Catatan restore manual
Jika suatu saat perlu restore, gunakan CSV di atas dengan urutan: `customers` -> `billings` -> `pitu_inquiry_audit` / `pitu_stand_meter_queue` (ID pelanggan UUID dan ID billing sudah tersimpan di CSV). Pembersihan 743 billing dan dependensi sudah diverifikasi sebelum dihapus; tidak ada payment untuk target.
