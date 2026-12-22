# Update Master Pelanggan Smdk — 16 Desember 2026

Sumber: `Master Pelanggan Lengkap Smdk - Data_Pelanggan_RBM.csv` (149.158 baris).
Keputusan: cakupan **ULP Sumedang + pelanggan DAYA BESAR**, NOMET **Opsi A ikuti
master**, format NOMET lama yang non-standar ikut di-update, dan 2.758 pelanggan
baru di-insert. **ULP Tanjung Sari tidak diubah.**

## Cakupan
- 146.400 IDPEL master cocok dengan database:
  - 145.131 ULP Sumedang terpetakan (`ulp_id`/biller ULP Sumedang)
  - 1.269 pelanggan DAYA BESAR (tanpa ULP tag, dimasukkan sesuai keputusan)
- 0 pelanggan Tanjung Sari di master; 53.246 pelanggan Tanjung Sari tidak disentuh.
- 2.758 IDPEL master belum ada di database → di-insert.

## Hasil eksekusi
- **21.803 pelanggan existing di-update** dalam satu transaksi:
  - 7 alamat dilengkapi dari master.
  - 14.021 `no_meter` kosong diisi dari master (termasuk 2.326 format NOMET
    lama/non-digit yang sebelumnya dianggap invalid).
  - 7.782 `no_meter` existing diubah mengikuti master (Opsi A; mis.
    `0866536` → `0866536000`).
- **2.758 pelanggan baru di-insert**:
  - seluruhnya `status='ACTIVE'` dan `ulp_id='c7c2bd75-43e7-418b-b999-2ef873883def'`
    (ULP Sumedang);
  - 2.605 dipetakan ke biller via `billers.code = RBM`, termasuk 84 pelanggan
    DAYA BESAR (`biller_id='DAYA BESAR'`);
  - 153 pelanggan memakai kode RBM baru yang belum ada biller-nya
    (`SAAPNZ` 145, `SAAKKL` 3, `SACMAJ` 3, `SACMAM` 2) → `biller_id=NULL`,
    tetap terdaftar di ULP Sumedang.
- Normalisasi NOMET: seluruh whitespace dihapus dari nilai master
  (contoh `161064776               000` → `161064776000`).

## Verifikasi pasca-update
- Total `public.customers`: **202.779** (200.021 + 2.758), semua IDPEL unik.
- Seluruh 149.158 IDPEL master ada di DB; mismatch alamat/no_meter = **0**.
- Perubahan vs backup: 21.803 baris (alamat 7, no_meter 21.803).
- Insert verified: 2.758/2.758 sesuai master; 2.605 biller terisi, 153 null.
- Tanjung Sari terdampak: **0** (history check + guard query).
- `customer_change_history`: 21.803 baris audit, aktor
  `18552ac2-27da-4cf0-9f4a-d75cb32cec18` (RAHMAT KARDIAT) via `service_role`;
  tidak ada kolom lain di luar alamat/no_meter/updated_at yang berubah.
- Blank akhir: alamat 431, no_meter 501 (sisa pelanggan di luar master/DB-only).
- Dry-run transaksi (`ROLLBACK`) dijalankan sebelum `COMMIT`.

## Backup & rollback
- Snapshot nilai lama 146.400 pelanggan matched:
  `.work/customers_backup_20261216_pre_master.csv`
- Daftar 2.758 pelanggan baru + target biller/ULP:
  `.work/customers_inserted_20261216.csv`
- Script eksekusi: `.work/master_update_121.py` (mode dry-run / `--commit`).
- Rollback: restore alamat/no_meter dari backup untuk 21.803 baris dan
  `DELETE FROM public.customers WHERE id_pelanggan IN (2.758 IDPEL baru)`.

## Update 18 Des 2026 - rollback 2.758 pelanggan baru
- 2.758 pelanggan baru (termasuk 84 RBM `SAKOTA`) telah ditarik kembali pada
  18 Des 2026; total `customers` kembali **200.021**.
- Dependensi ikut dibersihkan dalam satu transaksi setelah backup penuh:
  743 billings (735 PAID, 8 UNPAID), 773 audit tertaut, 740 antrean; 4 audit
  historis IDPEL sama yang tidak tertaut dipertahankan.
- Aturan RBM prefix `SAKOTA` (`SAKOTA`/`SAKOTAG`/`SAKOTAB`) sekarang menjadi
  scope shared Supervisor (Phase 123 + edge `pln-status-engine`).
- Detail backup, SHA-256, verifikasi, dan rollback:
  `docs/ROLLBACK_2758_SAKOTA_SUPERVISOR_2026-12-18.md`.
