# Perbaikan Status Riwayat Cetak — 11 Desember 2026

## Masalah

Backoffice menampilkan `invoice_print_logs.payment_status` yang merupakan **snapshot saat
invoice dicetak**. Jika billing berubah menjadi PAID setelah cetak, riwayat cetak tetap
menampilkan `BELUM DIBAYAR`.

## Audit produksi (sebelum perbaikan)

- Total log cetak: **360**; semua periode tunggal, tidak ada periode kosong.
- Snapshot: **17 LUNAS**, **343 BELUM DIBAYAR**.
- Setelah dibandingkan dengan `billings` terkini:
  - **233 log** berstatus billing PAID tetapi snapshot BELUM DIBAYAR.
  - **96** dari 233 mismatch terjadi dalam 7 hari terakhir.
  - **0** log berstatus LUNAS tetapi billing UNPAID.
  - **0** log tanpa billing/customer.
- Sebaran koreksi:
  - Sumedang Kota: 114 dari 170 log.
  - Tanjung Sari: 119 dari 190 log.
- Biller dengan koreksi terbanyak: `53517.deyan` 48, `53511.restumuhamad` 44,
  `53517.didin` 40, `53511.sholahudin` 20.

## Perbaikan

Migrasi: `supabase/migrations/phase_115_print_history_live_status.sql`

RPC `admin_invoice_print_logs` sekarang:

- join `invoice_print_logs.customer_id` ke `customers.id_pelanggan`;
- memecah `period` (mendukung satu atau beberapa periode);
- join ke `billings` terkini;
- status:
  - semua periode PAID → `LUNAS`;
  - ada periode UNPAID / billing hilang → `BELUM DIBAYAR`;
  - periode kosong → fallback snapshot lama.

Tabel log tidak diubah; histori cetak tetap utuh. Snapshot lama hanya menjadi cadangan
jika periode tidak tersedia.

## Hasil setelah perbaikan

RPC produksi (transaksi read-only):

| Status | Sebelum | Sesudah |
|---|---:|---:|
| LUNAS | 17 | **250** |
| BELUM DIBAYAR | 343 | **110** |
| Total | 360 | 360 |

- 233 log otomatis terkoreksi menjadi LUNAS.
- 0 log berubah dari LUNAS menjadi BELUM.
- Backoffice:
  - label “Status billing terkini”;
  - KPI “Belum dibayar” memakai status live;
  - footer menjelaskan status dihitung ulang dari billing.

## Rollback

Kembalikan fungsi lama dari `supabase/migrations/phase_93_invoice_print_logs.sql`
(menggantikan `admin_invoice_print_logs`). Tidak ada tabel/data yang perlu dihapus.

## Bukti query

- `.work/print-status-audit.sql`
- `.work/print-status-breakdown.sql`
- `.work/print-status-rpc-test.sql`
