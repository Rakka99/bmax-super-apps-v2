# BMAX SuperApps — Enterprise Control Center

Prototype backoffice enterprise untuk operasional **Bmax SuperApps / PLN Electricity Services**.
Dibangun sebagai aplikasi terpisah dari `backoffice/` production, sehingga database, auth, VPS, Docker, dan worker produksi tidak tersentuh.

> **Status:** Demo interaktif. Tidak terhubung Supabase, VPS, Docker, Redis, atau API Pitucode produksi.

## Highlights

- 23 menu utama dengan halaman yang benar-benar dapat dibuka dan dioperasikan.
- **3 tema visual**: V63 Warm Burgundy (default), V64 Violet Light, Electric Blue.
- 3 role demo: **Admin Global**, **Supervisor**, **Billman**.
- RBAC server-side: route admin memakai guard `requireRole`, bukan sekadar menyembunyikan menu.
- Demo Mode default dengan data lokal deterministik.
- Live Mode menampilkan status **Disconnected** — tidak ada fallback data demo.
- Dashboard Admin & Supervisor dengan KPI, chart Recharts, peta MapLibre, dan animasi.
- Riwayat Cetak, Riwayat Insiden, Riwayat Lokasi GPS, dan Riwayat Monitoring Wilayah.
- Tabel TanStack dengan sorting, search, pagination, dan card view di mobile.
- Form pelanggan dengan React Hook Form + Zod.
- Data domain PLN: IDPEL, RBM, No Meter, Gardu, Tiang, Tarif, Daya, Alamat.
- Aksi sensitif (restart, retry, optimasi DB) hanya simulasi: konfirmasi + alasan + checkbox + audit.
- Error boundary, loading skeleton, empty state, dan `prefers-reduced-motion`.

## Stack

| Layer | Teknologi |
|---|---|
| Framework | Next.js 16 App Router, React 19, TypeScript strict |
| Styling | Tailwind CSS v4, design token Electric Blue Glass |
| UI | shadcn-style components + Radix UI primitives, Lucide Icons |
| Animasi | Motion (Framer Motion) + CSS transitions |
| Grafik | Recharts |
| Tabel | TanStack Table v8 |
| Form | React Hook Form + Zod |
| Peta | MapLibre GL + OpenFreeMap |
| Auth | Demo session HttpOnly cookie + HMAC, server-side RBAC |

## Menjalankan

```bash
cd backoffice-enterprise
npm install
npm run dev
```

Buka `http://localhost:3000`. Untuk port lain:

```bash
npm run dev -- -p 3100
```

Production:

```bash
npm run build
npm run start -- -p 3100
```

Typecheck:

```bash
npm run typecheck
```

## Login Demo

Tidak perlu password. Pilih persona di halaman `/login`:

| Role | Email demo | Scope |
|---|---|---|
| Admin Global | `admin@bmax.id` | Semua ULP, semua modul |
| Supervisor | `supervisor.bandung@bmax.id` | ULP Bandung, operasional + analytics |
| Billman | `billman.cimahi@bmax.id` | ULP Cimahi, pelanggan/tagihan/mapping/invoice |

Session disimpan pada cookie `bmax_demo_session` (HttpOnly, SameSite=Lax, HMAC SHA-256).
Logout tersedia lewat menu profil atau route `/logout`.

## Route & RBAC

| Grup | Route | Admin | Supervisor | Billman |
|---|---|:---:|:---:|:---:|
| Overview | `/dashboard-admin` | ✅ | — | — |
| Overview | `/dashboard-supervisor` | ✅ | ✅ | — |
| Operational | `/customers` | ✅ | ✅ | ✅ baca |
| Operational | `/billings` | ✅ | ✅ | ✅ baca |
| Operational | `/billers` | ✅ | ✅ | — |
| Operational | `/field-mapping` | ✅ | ✅ | ✅ baca |
| Operational | `/invoices` | ✅ | ✅ | ✅ baca |
| Operational | `/reports` | ✅ | ✅ | — |
| Data & Integration | `/pitucode-sync` | ✅ | — | — |
| Data & Integration | `/sync-queue` | ✅ | — | — |
| Data & Integration | `/retry-queue` | ✅ | — | — |
| Data & Integration | `/database` | ✅ | — | — |
| Data & Integration | `/data-integrity` | ✅ | — | — |
| Infrastructure | `/vps` | ✅ | — | — |
| Infrastructure | `/docker` | ✅ | — | — |
| Infrastructure | `/workers` | ✅ | — | — |
| Infrastructure | `/redis` | ✅ | — | — |
| Infrastructure | `/logs` | ✅ | — | — |
| Infrastructure | `/performance` | ✅ | ✅ baca | — |
| Administration | `/users` | ✅ | — | — |
| Administration | `/roles` | ✅ | — | — |
| Administration | `/settings` | ✅ | — | — |
| Administration | `/audit` | ✅ | — | — |

Route group `(admin)` dilindungi `requireRole(["ADMIN"])`; route group `(supervisor)` dilindungi `requireRole(["ADMIN","SUPERVISOR"])`.
Akses langsung oleh role yang tidak berhak diarahkan ke `/forbidden`.

## Fitur Riwayat

| Fitur | Lokasi |
|---|---|
| Riwayat Cetak | Invoice & Pembayaran → tab Riwayat Cetak |
| Riwayat Insiden | System Logs → tab Riwayat Insiden |
| Riwayat Lokasi GPS | Mapping Lapangan → tab Riwayat Lokasi |
| Riwayat Monitoring Wilayah | Laporan Operasional → tab Riwayat Monitoring Wilayah |
| Transaksi billing | Manajemen Tagihan → tab Transaksi |
| Billman Master | Manajemen Billman → tab Billman Master |

## Demo vs Live

- **Demo Mode** (default): generator lokal, label DEMO, grafik bergerak, tidak ada request keluar.
- **Live Mode**: switch tersedia di topbar. Tanpa konfigurasi backend, seluruh konten diganti panel **LIVE • DISCONNECTED**. Tidak ada data demo yang ditampilkan sebagai data live.
- Live adapter belum diaktifkan dan tidak boleh memakai service role key di frontend.

Lihat `docs/DEMO_LIVE.md`.

## Struktur

```text
backoffice-enterprise/
  app/
    (control)/            # shell + auth guard
      (admin)/            # 14 route admin-only
      (supervisor)/       # dashboard supervisor, billers, reports, performance
      customers/          # route operasional
      ...
    login/                # demo login
    forbidden/            # 403
    logout/               # clear session
    error.tsx             # error boundary
  components/
    ui/                   # button, card, badge, dialog, tabs, toast
    layout/               # sidebar, topbar, mode, session, splash
    charts.tsx            # Recharts wrapper
    data-table.tsx        # TanStack Table
    maps/field-map.tsx    # MapLibre + OpenFreeMap
    forms/customer-form.tsx
  lib/
    demo-data.ts          # deterministic demo generator
    session.ts            # HMAC cookie + guards
    nav.ts                # 23 menu + RBAC matrix
    scope.ts              # ULP scoping
    ...
  public/
    maplibre-gl-worker.mjs
  docs/
```

## Batasan Keamanan

- Tidak ada koneksi Supabase produksi.
- Tidak ada shell, Docker, VPS, atau worker command.
- Aksi sensitif hanya simulasi dan memerlukan konfirmasi + alasan.
- Tidak ada DROP/TRUNCATE/DELETE massal/ALTER/migrasi schema.
- Tidak ada secret di frontend. `SESSION_SECRET` hanya untuk signing cookie demo.
- Data pelanggan, GPS, dan transaksi adalah fiktif.

## Dokumentasi

- `docs/ARCHITECTURE.md`
- `docs/ROUTES_AND_RBAC.md`
- `docs/DEMO_LIVE.md`
- `docs/THEMES.md`
- `docs/AUDIT_V63_V64_20261206.md`
- `docs/ACCEPTANCE.md`
- `docs/IMPLEMENTATION_REPORT.md`
- `evidence/README.md`

## Tema

Default **V63 Warm Burgundy**. Pilih **V64 Violet Light** atau **Electric Blue** lewat ikon palette di topbar/login atau Settings → Umum. Preferensi tersimpan lokal.

## Scripts

```bash
node scripts/smoke.mjs            # smoke test 23 route (server harus berjalan)
node scripts/capture-evidence.mjs # screenshot desktop/tablet/mobile (Chrome lokal)
```

## Catatan

- Aplikasi production lama di `../backoffice/` sudah memakai tema V63/V64 sejak rilis
  `20261206T132212Z` (live di `backoffice.bmax.web.id`).
- MapLibre worker disajikan dari `public/maplibre-gl-worker.mjs` agar bundling Next/Turbopack stabil.
- Jika tile OpenFreeMap tidak dapat dimuat, peta menampilkan fallback yang jelas tanpa memblokir halaman.
- Screenshot evidence memakai viewport (bukan full-page) agar chart Recharts tetap ter-render.
