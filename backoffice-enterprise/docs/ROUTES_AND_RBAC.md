# Routes & RBAC

Sumber otorisasi: `lib/nav.ts` dan layout route group.

| # | Route | Menu | Admin | Supervisor | Billman | Fitur kunci |
|---:|---|---|:---:|:---:|:---:|---|
| 1 | `/dashboard-admin` | Dashboard Admin | ✅ | — | — | 8 KPI, tren, donut, performa biller, status sistem |
| 2 | `/dashboard-supervisor` | Dashboard Supervisor | ✅ | ✅ | — | KPI wilayah, peta, PDIL, biller, pelanggan bermasalah |
| 3 | `/customers` | Manajemen Pelanggan | ✅ | ✅ | ✅ baca | Tabel, filter, detail, form RHF+Zod |
| 4 | `/billings` | Manajemen Tagihan | ✅ | ✅ | ✅ baca | Tab Tagihan/Transaksi, filter status/kategori |
| 5 | `/billers` | Manajemen Billman | ✅ | ✅ | — | Tab Performa/Billman Master, detail |
| 6 | `/field-mapping` | Mapping Lapangan | ✅ | ✅ | ✅ baca | Peta live, detail GPS, riwayat 30 hari |
| 7 | `/invoices` | Invoice & Pembayaran | ✅ | ✅ | ✅ baca | Invoice, pembayaran, riwayat cetak |
| 8 | `/reports` | Laporan Operasional | ✅ | ✅ | — | Laporan periode, riwayat monitoring wilayah |
| 9 | `/pitucode-sync` | Sinkronisasi Pitucode | ✅ | — | — | Inquiry, queue, config, manual inquiry |
| 10 | `/sync-queue` | Sync Queue | ✅ | — | — | Inquiry/retry/dead, clear stale simulasi |
| 11 | `/retry-queue` | Retry Queue | ✅ | — | — | Backoff timeline, dead-letter |
| 12 | `/database` | Database Management | ✅ | — | — | Telemetry, tabel, slow query, audit, preview optimasi |
| 13 | `/data-integrity` | Data Integrity | ✅ | — | — | Temuan, severity, preview perbaikan |
| 14 | `/vps` | VPS Monitoring | ✅ | — | — | CPU/RAM/disk/network, service, container |
| 15 | `/docker` | Docker Monitoring | ✅ | — | — | Container, resource, log, restart simulasi |
| 16 | `/workers` | Worker Monitoring | ✅ | — | — | Heartbeat, queue, job, restart simulasi |
| 17 | `/redis` | Redis Monitoring | ✅ | — | — | Memory, hit rate, keyspace, command stats |
| 18 | `/logs` | System Logs | ✅ | — | — | System events, riwayat insiden, worker/db logs |
| 19 | `/performance` | Performance Analytics | ✅ | ✅ baca | — | p50/p95/p99, throughput, endpoint, SLO |
| 20 | `/users` | User Management | ✅ | — | — | Daftar user, tambah user demo, detail |
| 21 | `/roles` | Role & Permission | ✅ | — | — | Matriks 23 modul × 3 role |
| 22 | `/settings` | Pengaturan Sistem | ✅ | — | — | Umum, sync, monitoring, keamanan |
| 23 | `/audit` | Audit Trail | ✅ | — | — | Filter role/status, detail audit |

## Guard

- `(control)/layout.tsx` → `requireSession()`
- `(control)/(admin)/layout.tsx` → `requireRole(["ADMIN"])`
- `(control)/(supervisor)/layout.tsx` → `requireRole(["ADMIN","SUPERVISOR"])`
- `/forbidden` → halaman 403
- Billman yang membuka route admin/supervisor diarahkan ke `/forbidden`

## Scope data

- **Admin**: semua ULP.
- **Supervisor**: ULP Bandung.
- **Billman**: ULP Cimahi, aksi tulis dibatasi (tombol tambah pelanggan disabled).
