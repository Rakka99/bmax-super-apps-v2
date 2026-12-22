# Themes — V63, V64, Electric Blue

## Cara pakai

- Klik ikon **palette** di topbar atau halaman login, pilih tema.
- Atau buka **Pengaturan Sistem → Umum → Tema Visual**.
- Preferensi disimpan di `localStorage` (`bmax-theme`) dan dipasang sebagai `data-theme` pada `<html>`.

Default: **V63 Warm Burgundy**.

## Tema

| ID | Nama | Karakter |
|---|---|---|
| `v63` | V63 Warm Burgundy | Sidebar burgundy, glass krem/peach, coral/burgundy charts, premium editorial. |
| `v64` | V64 Violet Light | Light mode, sidebar putih-lavender, topbar pill, ungu/magenta/oranye. |
| `electric` | Electric Blue | Tema awal BMAX: navy, electric blue, cyan, ice blue. |

## Implementasi

- `lib/theme.ts` — ID, nama, deskripsi, swatch.
- `components/layout/theme-provider.tsx` — state + localStorage + `data-theme`.
- `components/theme-switcher.tsx` — dropdown dan kartu tema.
- `app/globals.css` — blok `[data-theme="..."]` berisi CSS variables.
- `app/layout.tsx` — default `data-theme="v63"` + inline script anti-flash.
- Semua komponen memakai variabel:
  - `--text`, `--text-soft`, `--muted`, `--border`, `--surface`, `--surface-soft`
  - `--primary`, `--primary-strong`, `--primary-soft`, `--cyan`
  - `--success`, `--warning`, `--danger`, `--violet`
  - `--sidebar-*`, `--glass-*`, `--chart-*`, `--hero-*`, `--topbar`

## Referensi video

- V63: `https://www.facebook.com/share/r/1Kovim87fY/`
- V64: `https://www.facebook.com/share/r/18jujuDxMW/`

Frame referensi: `evidence/references/`.

## Batasan

- V63/V64 adalah adaptasi tema, bukan clone 1:1 layout video.
- V64 otomatis memakai sidebar compact/icon rail; tombol collapse tetap bisa membuka manual.
- Warna muted diperkuat agar lolos WCAG AA pada teks kecil.
- MapLibre tiles mengikuti penyedia OpenFreeMap dan tidak diwarnai oleh tema.
