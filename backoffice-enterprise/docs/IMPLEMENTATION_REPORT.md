# Implementation Report — BMAX Enterprise Control Center

Tanggal: 6 Desember 2026
Lokasi: `backoffice-enterprise/`
Status: **Demo prototype selesai dan tervalidasi**

## Ringkasan

Dibangun aplikasi backoffice enterprise terpisah dari `backoffice/` production.
Seluruh 23 menu utama memiliki halaman yang dapat dibuka, data demo, interaksi,
chart, tabel, filter, role guard, dan responsive layout.

Aplikasi **tidak** terhubung ke Supabase, VPS, Docker, Redis, worker, atau API
Pitucode produksi. Aplikasi `backoffice/` lama juga sudah memakai tema V63/V64
sejak rilis `20261206T132212Z`.

## Stack

- Next.js 16.4.6 App Router, React 19.3.1, TypeScript strict
- Tailwind CSS v4 + design token Electric Blue Glass
- shadcn-style components + Radix UI + Lucide
- Motion + CSS transitions
- Recharts
- TanStack Table v8
- React Hook Form + Zod
- MapLibre GL + OpenFreeMap
- Playwright Core untuk smoke test & evidence

## Cakupan

### 23 halaman

1. Dashboard Admin
2. Dashboard Supervisor
3. Manajemen Pelanggan
4. Manajemen Tagihan
5. Manajemen Billman
6. Mapping Lapangan
7. Invoice & Pembayaran
8. Laporan Operasional
9. Sinkronisasi Pitucode
10. Sync Queue
11. Retry Queue
12. Database Management
13. Data Integrity
14. VPS Monitoring
15. Docker Monitoring
16. Worker Monitoring
17. Redis Monitoring
18. System Logs
19. Performance Analytics
20. User Management
21. Role & Permission
22. Pengaturan Sistem
23. Audit Trail

### Tema visual (V63/V64)

- **V63 Warm Burgundy** (default): sidebar burgundy, glass peach/cream, aksen coral, chart burgundy.
- **V64 Violet Light**: light mode, sidebar putih-lavender, aksen ungu/magenta/oranye, quick nav pill.
- **Electric Blue**: tema awal BMAX.
- Theme switcher di topbar/login + kartu tema di Settings; persistensi `localStorage`.
- V64 otomatis memakai sidebar compact/icon rail; V63 sidebar penuh.
- Audit lengkap: `docs/AUDIT_V63_V64_20261206.md`; frame referensi: `evidence/references/`.

### Fitur riwayat

- Riwayat Cetak — tab Invoice & Pembayaran
- Riwayat Insiden — tab System Logs
- Riwayat Lokasi GPS — tab Mapping Lapangan, 30 hari + route playback + timeline
- Riwayat Monitoring Wilayah — tab Laporan Operasional
- Transaksi billing — tab Manajemen Tagihan
- Billman Master — tab Manajemen Billman

### Demo data

- 145.756 pelanggan, 189.124 tagihan, 106 billman, 87.043 invoice, 77.250 pembayaran
- 48 pelanggan, 60 tagihan, 24 billman, 30 invoice, 30 pembayaran
- 10 tabel database prioritas, slow query, audit integritas
- 7 container, 4 worker, 42 log, 12 insiden
- 12 GPS billman, 18 titik riwayat
- 18 user, 36 audit entry
- Field domain: IDPEL, RBM, No Meter, Gardu, Tiang, Tarif, Daya, Alamat.

## Keamanan

- Session demo HttpOnly cookie + HMAC SHA-256, 8 jam.
- `requireSession()` di control layout.
- `requireRole(["ADMIN"])` untuk route group admin.
- `requireRole(["ADMIN","SUPERVISOR"])` untuk route group supervisor.
- Billman yang membuka `/database` diarahkan ke `/forbidden`.
- Billman hanya melihat 8 pelanggan ULP Cimahi (scope demo).
- Aksi restart/retry/optimasi hanya simulasi: konfirmasi, alasan, checkbox, toast, audit.
- Tidak ada secret produksi di frontend.
- Live Mode tanpa backend menampilkan `LIVE • DISCONNECTED`, tanpa fallback demo.

## Validasi

| Pemeriksaan | Hasil |
|---|---|
| `npm run typecheck` | Lulus |
| `npm run build` | Lulus, 29 route |
| Smoke test 23 route (Chrome headless) | 23/23 HTTP 200, 0 console error |
| Login Admin | Lulus |
| Login Supervisor | Lulus |
| Login Billman | Lulus |
| Billman → `/database` | Redirect `/forbidden` |
| Scope Billman | 8 pelanggan ULP Cimahi |
| Peta MapLibre | Canvas aktif, worker lokal, marker tampil |
| Responsive desktop 1440 | Sidebar + 4 kolom stat |
| Responsive tablet 834 | Sidebar + 2 kolom stat |
| Responsive mobile 390 | Kartu bertumpuk + bottom nav |
| Chart Recharts | Area/bar/line/donut tampil |
| Form pelanggan | RHF + Zod |
| Demo/Live switch | Live → disconnected guard |

## Evidence

`evidence/`:

- Desktop 1440: login, admin, database, VPS, Pitucode, GPS, customers, roles, supervisor, reports
- Tablet 834: admin, customers
- Mobile 390: admin, customers, GPS

Lihat `evidence/README.md`.

## Batasan

- Live adapter belum diimplementasikan.
- Aksi backend nyata belum tersedia (sengaja).
- Auth masih demo persona, bukan SSO/Supabase Auth.
- MapLibre membutuhkan koneksi tile OpenFreeMap; fallback UI tersedia.
- Belum ada Dockerfile untuk demo ini.
- Belum ada Playwright test suite penuh; smoke test tersedia di `scripts/smoke.mjs`.

## Menjalankan

```bash
cd backoffice-enterprise
npm install
npm run dev
```

Production:

```bash
npm run build
npm run start -- -p 3100
```

Smoke test (server harus berjalan):

```bash
node scripts/smoke.mjs
```

Capture evidence (Chrome lokal):

```bash
node scripts/capture-evidence.mjs
```

## Dokumentasi terkait

- `README.md`
- `docs/ARCHITECTURE.md`
- `docs/ROUTES_AND_RBAC.md`
- `docs/DEMO_LIVE.md`
- `docs/ACCEPTANCE.md`
