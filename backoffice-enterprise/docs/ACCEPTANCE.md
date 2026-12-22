# Acceptance Checklist

Tanggal validasi: 6 Desember 2026

## Build

- [x] `npm run typecheck`
- [x] `npm run build` (Next.js 16.4.6, Turbopack)
- [x] 29 route ter-generate
- [x] Production server berjalan di port 3100
- [x] Smoke test 23 route: 23/23 HTTP 200, 0 console error

## Route

- [x] Dashboard Admin
- [x] Dashboard Supervisor
- [x] 6 halaman Operational
- [x] 5 halaman Data & Integration
- [x] 6 halaman Infrastructure
- [x] 4 halaman Administration
- [x] Login, logout, forbidden, 404, error boundary

## Interaksi

- [x] Login 3 role demo
- [x] RBAC: Billman ditolak dari route admin (`/database` → `/forbidden`)
- [x] Nav Admin 23 menu
- [x] Nav Supervisor hanya modul yang diizinkan
- [x] Nav Billman hanya 4 modul + bottom nav
- [x] Scope ULP: Billman Cimahi melihat 8 pelanggan
- [x] Tabel sorting/search/pagination (TanStack)
- [x] Form pelanggan RHF + Zod + RBM/No Meter/Gardu/Tiang
- [x] Dialog konfirmasi aksi simulasi
- [x] Toast simulasi
- [x] Peta MapLibre + worker lokal
- [x] Chart Recharts (area/bar/line/donut)
- [x] Demo/Live switch + Live disconnected guard
- [x] Error boundary + loading skeleton
- [x] Responsive: sidebar drawer + bottom nav di bawah 768px; sidebar tablet 834px
- [x] Theme V63 (default), V64, Electric Blue + persistensi localStorage
- [x] Hover lift `motion.div whileHover={{ y: -3 }}` (terukur -3px)
- [x] Count-up angka (contoh 145.756)
- [x] Tab transition `.tab-panel` dan page transition
- [x] Field RBM, No Meter, Gardu, Tiang tampil di detail pelanggan
- [x] V63 Clients layout: horizontal bar + donut + top list di Billman
- [x] V64 quick nav pada Dashboard Admin dan Supervisor
- [x] V64 auto-collapse sidebar (icon rail)
- [x] Axe contrast audit 23 route × 2 tema: 0 violations

## Keamanan

- [x] Tidak ada koneksi Supabase produksi
- [x] Tidak ada service role key di frontend
- [x] Session HttpOnly + HMAC
- [x] Route guard server-side
- [x] Aksi sensitif = simulasi + alasan + audit
- [x] Tidak ada DDL/DML

## Catatan

- Live Mode sengaja stub dan menampilkan `Disconnected`.
- Data GPS dan pelanggan adalah fiktif.
- MapLibre tile eksternal dapat gagal; fallback UI tetap tampil.

## Evidence

Screenshot desktop/tablet/mobile tersedia di `evidence/`.
Smoke test: `scripts/smoke.mjs`.
Capture evidence: `scripts/capture-evidence.mjs`.
