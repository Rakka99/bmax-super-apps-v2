# Backoffice Theme Port — V63 / V64

Tanggal: 6 Desember 2026
Aplikasi: `backoffice/` (aplikasi live `backoffice.bmax.web.id`)
Status: **Terpasang di source, build lulus, belum di-deploy ke production.**

## Tujuan

Mengubah tema dan layout backoffice yang sudah berjalan tanpa mengganti aplikasi,
tanpa mengubah auth/data/CRUD, dan tanpa cutover domain.

## Tema

| ID | Nama | Karakter |
|---|---|---|
| `v63` | V63 Warm Burgundy | Sidebar burgundy, glass krem/peach, coral/burgundy. **Default baru.** |
| `v64` | V64 Violet Light | Light mode, ungu/magenta, sidebar compact/icon rail. |
| `legacy` | Legacy Light | Tema Tuester/backoffice lama (putih + indigo). |

Pemilih tema ada di topbar (ikon palette). Preferensi disimpan di
`localStorage` (`bmax-backoffice-theme`), dipasang sebagai `data-theme` pada `<html>`.

## File yang diubah

| File | Perubahan |
|---|---|
| `app/theme-v63-v64.css` | Baru. Override tema di atas globals + jarvis; V63/V64 + compact sidebar. |
| `app/theme-provider.tsx` | Baru. State tema, localStorage, `data-theme`. |
| `app/theme-switcher.tsx` | Baru. Dropdown tema di topbar. |
| `app/layout.tsx` | `data-theme="v63"`, inline anti-flash script, ThemeProvider, import CSS tema. |
| `app/dashboard/layout.tsx` | Menambahkan `ThemeSwitcher` di topbar. |
| `app/dashboard/sidebar-nav.tsx` | `aria-label` + `title` pada link (penting untuk V64 icon rail). |
| `app/dashboard/trend-chart.tsx` | Warna chart memakai CSS variables. |

Tidak ada perubahan pada:

- `lib/auth.ts`, `lib/supabase/*`, `proxy.ts` (guard auth tetap).
- API routes, CRUD, RLS, database, deployment scripts.
- Route, URL, atau data produksi.

## Layout

- **V63**: sidebar penuh, konten cream/peach, panel glass hangat.
- **V64**: pada desktop ≥961px sidebar otomatis menjadi icon rail 5.4rem;
  label, search, scope, dan footer sidebar disembunyikan. Mobile tetap memakai
  drawer yang sudah ada.
- **Legacy**: tampilan lama tanpa override.

## Animasi

- Hover lift pada KPI card/panel dashboard.
- Chart trend memakai warna tema.
- Tema lama sudah memiliki motion reveal/transition; tidak ada perubahan data.
- `prefers-reduced-motion` tetap dihormati oleh CSS lama dan baru.

## Validasi

- `npx tsc --noEmit` lulus.
- `npm run build` lulus.
- `/preview` sementara sudah dihapus; `/preview` kembali `307` ke login.
- `/dashboard` tanpa sesi tetap `307` ke `/login` (guard auth utuh).
- Preview visual: `evidence/backoffice-theme-preview/`.

## Preview lokal

```bash
cd backoffice
npm run dev
```

Buka `/login` atau `/dashboard` (butuh akun staff) lalu ganti tema lewat ikon palette.

## Deploy

Belum dijalankan. Saat disetujui, deploy memakai alur lama:

```bash
DEPLOY_HOST=root@IP_VPS DEPLOY_PORT=20241 bash backoffice/deploy/deploy.sh
```

Itu mengganti image container `bmax-backoffice`, bukan cutover domain.
Rollback tersedia lewat `backoffice/deploy/rollback.sh`.
