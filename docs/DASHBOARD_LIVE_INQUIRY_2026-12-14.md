# Dashboard Live Inquiry, Ranking Medali, dan Speedometer Event

Tanggal: 14 Desember 2026
Rilis backoffice: `20261214T135147Z`

## Perubahan

- Panel **Live inquiry** memakai gaya dark-glass electric: header feed realtime,
  IDPEL, periode, nominal, dan status **LUNAS / BELUM**.
- Status pembayaran feed dihitung dari `billings` terkini, bukan snapshot
  `pitu_inquiry_audit`. Bila billing tidak terbaca, status audit
  `PAID`/`PAID_NO_AMOUNT` dipakai sebagai fallback dan diberi keterangan.
- Section **TOP Biller** dihapus dari dashboard.
- Section pengganti: **Speedometer Event Live inquiry** dengan gauge
  kolektibilitas periode, kartu LUNAS/BELUM, serta laju event inquiry 60 menit
  dan 15 menit terakhir.
- **Status Biller** diganti menjadi **Ranking biller** lengkap dari peringkat
  teratas sampai terbawah. Peringkat 1-10 memakai badge medali; daftar dapat
  digulir untuk seluruh biller.
- Auto-refresh dashboard 30 detik tetap dipakai; tidak ada websocket atau
  penulisan data baru.

## Sumber Data

- Ranking: RPC `app_get_biller_ranking(selectedPeriod)` yang sudah terscope RLS.
- Feed: 6 baris terbaru `pitu_inquiry_audit` + pemetaan `customers` dan
  `billings` untuk status pembayaran terkini.
- Event: count `pitu_inquiry_audit.last_queried_at` pada jendela 60 dan 15
  menit.
- Gauge: `collection_rate_count` dari `backoffice_billing_totals` periode
  aktif.

## Verifikasi

- `npm run typecheck`: lolos.
- `npm test`: 12 file, 65 test lolos (termasuk test pemilihan billing live).
- `npm run build`: lolos.
- Simulasi RLS sebagai admin global:
  - ranking mengembalikan 147 baris, 67 di antaranya memiliki tagihan;
  - 6 audit terbaru berhasil dipetakan ke billing (5 UNPAID, 1 PAID);
  - totals `202612`: 87.045 tagihan, 32.184 lunas, 54.861 belum,
    kolektibilitas 36,97%;
  - event 60 menit ±3.900 dan 15 menit ±938 saat pengujian.
- Produksi: container healthy, `/api/health` merilis
  `20261214T135147Z`, `/login` HTTP 200, log tanpa error.

## Pembaruan Tema Kartu (14 Desember 2026)

- Ukuran kartu **Live inquiry**, **Ranking biller**, dan **Speedometer** dibuat
  sama: tiga kolom `1fr` dan tinggi stretch dalam satu baris.
- Panel Live inquiry sekarang memuat 8 inquiry terbaru agar isi kartu mengisi
  tinggi yang sama dengan ranking.
- Seluruh kartu di backoffice memakai keluarga warna dark-glass yang sama
  dengan Live inquiry: panel, KPI, toolbar/filter, kartu form, tabel, badge,
  pagination, broadcast, alert operasional, dan detail GPS.
- **Latar halaman tidak diubah**; tetap gradien terang. Sidebar dan topbar juga
  tidak diubah.
- Kontras teks, input, tabel, badge, dan tautan di dalam kartu disesuaikan agar
  tetap terbaca pada permukaan navy.
- Speedometer disesuaikan untuk kartu gelap: jarum terang, track navy, label
  tick terang, serta kartu LUNAS/BELUM dan strip event berlatar gelap.

## Bukti Visual

- `backoffice/evidence/dashboard-live-20261214/preview-1440.png`
- `backoffice/evidence/dashboard-live-20261214/preview-390.png`
- `backoffice/evidence/dashboard-live-20261214/live-panel-2x.png`
- `backoffice/evidence/dashboard-live-20261214/live-row-2x.png`
- `backoffice/evidence/dashboard-live-20261214/theme-preview-1440.png`
- `backoffice/evidence/dashboard-live-20261214/theme-preview-390.png`
- `backoffice/evidence/dashboard-live-20261214/theme-preview-1366-sidebar.png`
- `backoffice/evidence/dashboard-live-20261214/theme-preview-filter-open.png`
