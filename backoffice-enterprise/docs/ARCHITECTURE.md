# Architecture — BMAX Enterprise Control Center

## Prinsip

1. **Terpisah dari production.** Aplikasi ini berada di `backoffice-enterprise/`, bukan `backoffice/`.
2. **Demo-first.** Semua data berasal dari generator lokal deterministik.
3. **Server-side authorization.** Menu yang disembunyikan bukan kontrol keamanan; route group memakai guard server.
4. **No fake live data.** Live Mode tanpa backend selalu `Disconnected`.
5. **Simulated actions.** Aksi sensitif tidak memanggil backend nyata.

## Layer

```text
app/layout.tsx                 root metadata + global CSS + MapLibre CSS
app/login                      demo persona login
app/(control)/layout.tsx       requireSession + navFor(role) + providers
app/(control)/(admin)          requireRole(["ADMIN"])
app/(control)/(supervisor)     requireRole(["ADMIN","SUPERVISOR"])
app/(control)/...              authenticated operational routes
components/layout              AppShell, Sidebar, Topbar, Mode/Session providers
components/ui                  shadcn-style primitives built on Radix
components/charts.tsx          Recharts wrappers (area/bar/line/donut/live)
components/data-table.tsx      TanStack Table v8 + responsive cards
components/maps/field-map.tsx  MapLibre GL + OpenFreeMap + fallback
lib/demo-data.ts               deterministic seeded demo dataset
lib/session.ts                 HMAC session cookie + requireSession/requireRole
lib/nav.ts                     23 menu items, role matrix, role home
lib/scope.ts                   ULP/customer scoping for non-admin roles
```

## Request flow

1. Request masuk ke `(control)/layout.tsx`.
2. `requireSession()` membaca cookie HttpOnly, memverifikasi HMAC, lalu mengembalikan session.
3. `navFor(role)` memfilter 23 menu sesuai role.
4. Route group `(admin)` / `(supervisor)` menjalankan guard role tambahan di server.
5. Page client merender data demo dan komponen interaktif.
6. `ModeProvider` menentukan Demo/Live; `LiveGuard` mengganti konten dengan status disconnected saat Live.
7. Aksi sensitif membuka dialog konfirmasi, meminta alasan, lalu menampilkan toast simulasi.

## Session

- Cookie: `bmax_demo_session`
- Format: `base64url(JSON).HMAC-SHA256`
- Payload: nama, email, role, ULP, inisial
- HttpOnly, SameSite=Lax, Secure di production, max-age 8 jam
- Secret: `SESSION_SECRET` (fallback lokal hanya untuk demo)

## RBAC

`lib/nav.ts` adalah sumber tunggal untuk menu dan role. Route group guard memastikan
role yang tidak berhak ditolak di server. `lib/scope.ts` membatasi data demo
Supervisor/Billman ke ULP masing-masing.

## Data demo

`lib/demo-data.ts` memakai seeded PRNG (`seededRandom(20261206)`) sehingga angka
stabil antara server dan client. Dataset mencakup:

- 48 pelanggan, 60 tagihan, 24 biller
- 30 invoice, 30 pembayaran, 36 riwayat cetak
- 30 sync job, 24 queue item
- 10 tabel database prioritas + slow query
- 7 container, 4 worker, 42 log, 12 insiden
- 18 user, 36 audit entry, 8 region, 12 GPS biller

Agregat dashboard memakai baseline prompt: 145.756 pelanggan, 189.124 tagihan,
106 biller, 87.043 invoice, 77.250 pembayaran.

## Chart & map

Recharts dipakai untuk area, bar, line, dan donut. `LiveMetricChart` menambahkan
ticker 2,2 detik untuk CPU/RAM VPS. Semua chart diberi tooltip dan responsive container.

MapLibre memakai style OpenFreeMap. Worker disalin ke `public/maplibre-gl-worker.mjs`
dan didaftarkan via `maplibregl.setWorkerUrl(...)` untuk menghindari masalah bundling
Turbopack. Jika style/tile gagal, komponen menampilkan fallback yang jelas.

## Styling

- Tailwind CSS v4 + CSS variables di `app/globals.css`.
- Palet Electric Blue Glass: electric blue, cyan, ice blue, navy.
- Efek glass dibatasi pada kartu, sidebar, dan dialog.
- `prefers-reduced-motion` menonaktifkan animasi CSS.
- Breakpoint: mobile <640, tablet 640–1023, desktop ≥1024.

## Yang belum diimplementasikan

- Live adapter Supabase (sengaja stub)
- Auth produksi/SSO
- Aksi backend nyata (restart, retry, DB optimization)
- Deployment Docker untuk demo ini
- Playwright end-to-end suite
