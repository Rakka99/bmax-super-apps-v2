# Audit Dashboard Bmax terhadap Style Guide Cirrel

**Tanggal:** 6 November 2026  
**Cakupan:** `DashboardScreen.kt`, `InquiryRealtimeLineChart.kt`, `CirrelGlassComponents.kt`, `BmaxTokens.kt`, widget RBM di dialog status.  
**Metode:** audit kode statis, penelusuran call site, dan perhitungan kontras WCAG dari token/warna yang benar-benar dipakai. Tidak ada emulator/ADB pada lingkungan ini, jadi belum ada verifikasi visual di perangkat.

---

## 1. Kesimpulan

Fondasi Cirrel sudah masuk: hero performa, antrean tiga pelanggan, satu kolom mobile, jarak kartu 12 dp, dan token warna. Namun implementasinya belum konsisten. Dari 8 checklist: **1 lulus, 5 sebagian, 2 gagal**; aturan aksesibilitas (baris 9) juga belum terpenuhi.

> **Catatan status:** angka checklist di bawah adalah baseline audit sebelum implementasi P1 pada 6 November 2026. Baris 2 (tipografi/angka) dan 9 (aksesibilitas) sudah diperbaiki sebagian; rincian dan sisa pekerjaan ada di [§7](#7-status-implementasi-p1-6-november-2026). Baris lain tetap menggambarkan kondisi baseline.

Prioritas utama bukan menambah efek kaca. Yang paling berdampak adalah:

1. menegakkan skala tipografi dan angka tabular;
2. memperbaiki kontras serta target sentuh;
3. mengembalikan satu fokus dengan merampingkan blok inquiry;
4. menyeragamkan kartu 24–26 dp + gradient border;
5. memastikan Outdoor benar-benar solid dan terbaca.

### Skor checklist

| # | Checklist | Status | Bukti ringkas |
|---|---|---|---|
| 1 | Satu hero jelas | **Sebagian** | Hero `CirrelGlassCard` sudah ada, tetapi kartu inquiry berisi 4 KPI + gauge 200 dp + mini-stat + tabel batch + strip transaksi. Kompleksitasnya menyaingi hero. |
| 2 | Angka tabular & hierarki 34/22/15 | **Gagal** | Angka terbesar di layar hidup hanya 23 sp (ring) dan 21 sp (nominal). `CirrelTabularNumber` dipakai hanya di dalam ring; 5 angka lain memakai `fontFeatureSettings = "tnum"` manual. |
| 3 | Kartu 24–26 dp, rim 1 px, gradient border | **Gagal** | Hanya hero yang 26 dp + gradient. Antrean 20 dp, status 18 dp, inquiry/profil/aktivitas 22 dp, semuanya `ElectricGlassCard` dengan border solid. |
| 4 | Gap 12 dp & padding 18–20 dp | **Lulus** | Hero/antrean/status/inquiry/aktivitas memakai `vertical = 6.dp` atas+bawah (12 dp); profil 8+8 dp. Margin 16 dp dan padding isi 18 dp. |
| 5 | Warna status dari token, bukan warna data | **Sebagian** | Tidak ada literal `Color(0x…)` di `DashboardScreen`; status memakai token. Tetapi label kategori memakai pastel tetap yang gagal kontras di Light/Outdoor, dan palet grafik inquiry masih hex per tema. |
| 6 | Tidak menyalin sidebar/bento/tabel desktop | **Sebagian** | Tidak ada sidebar atau tabel lebar, tetapi ada 4 KPI sejajar, tabel batch 4 kolom di HP, dan 5 menu quick action sejajar. |
| 7 | Outdoor solid, kontras, tanpa glow | **Sebagian / belum diuji** | Kartu sudah opak karena `glassAlpha = 1.0`, tetapi `pageGradient` Outdoor masih bergradasi dan gradient border masih memiliki stop transparan. Tidak ada screenshot/test dashboard Outdoor. |
| 8 | Animasi bisa dimatikan dan tetap final | **Sebagian** | Ring hero, pulse inquiry, gauge, dan grafik menghormati `chartAnimationMode`. Widget RBM di dialog status masih memakai `tween(700)` dan expand/collapse tetap. |
| 9 | Target sentuh ≥48 dp, teks kritis ≥12 sp, kontras ≥4.5:1 | **Gagal** | Banyak label 7–11 sp; tombol 34/38 dp; teks kategori Light/Outdoor hanya 1,34–2,86:1. |

**Status 6 November 2026:** baris 2 dan 9 sudah diperbaiki sebagian melalui P1 (skala angka, tabular figures, kontras kategori, dan target sentuh). Angka di tabel dipertahankan sebagai baseline agar perbandingan audit tetap jelas; lihat §7 untuk yang sudah dan belum selesai.

---

## 2. Yang sudah tepat

- **Hero**: `CirrelGlassCard` 26 dp, `CirrelProgressRing` 104 dp, gradient border, dan ring mengikuti durasi animasi pengaturan (`DashboardScreen.kt:1517`, `:1556`, `:1573`).
- **Antrean tindakan**: tepat maksimal 3 pelanggan, difilter `!isPaid`, diurutkan nominal terbesar, dan setiap baris membuka daftar terfilter RBM/kategori (`:1817–1822`, `:1870`).
- **Mobile-first**: tidak ada sidebar 256 px, tidak ada grid bento desktop, dan seluruh konten satu kolom.
- **Spasi**: margin 16 dp, gap kartu 12 dp, padding kartu 18 dp, bottom content padding 96 dp. Ini adalah bagian yang paling dekat dengan guide.
- **Token**: layar utama tidak memakai hex mentah; status memakai `bmaxTokens()` dan kategori memakai `bmaxCategoryColor()`.
- **Tipografi brand**: Manrope/Inter tetap dipertahankan di `Type.kt`; tidak dipaksa menjadi Urbanist.
- **Test tag**: tag lama masih ada, termasuk `dashboard_ringkasan_tagihan`, `kpi_total_cust`, `kpi_paid_cust`, `kpi_unpaid_cust`, `kpi_saldo_rptag`, `dashboard_action_queue*`, `dashboard_status_operasional`, `chip_menu_tagihan`, `dashboard_aktivitas_terbaru`, dan `dashboard_quick_actions`.

---

## 3. Daftar perbaikan prioritas

### P1 — lakukan sebelum rilis berikutnya

#### P1.1 Tegakkan skala tipografi dan angka tabular
**Bukti**
- Angka hidup terbesar: ring 23 sp (`CirrelGlassComponents.kt:175`), nominal terkoleksi 21 sp (`DashboardScreen.kt:1622`), KPI hero 16 sp (`:1739`). Tidak ada angka 34 sp / judul 22 sp.
- Hanya ring yang memakai `CirrelTabularNumber`. Nominal hero dan antrean memakai `fontFeatureSettings = "tnum"` manual (`:1622`, `:1649`, `:1739`, `:1874`, `:2043`); KPI status, nominal di feed aktivitas, dan angka inquiry tidak tabular.
- Ada 69 deklarasi `fontSize` di bawah 12 sp di `DashboardScreen.kt` (termasuk komponen lama yang tidak dipakai). Contoh yang terlihat: label ring 7.5 sp, label `TERKOLEKSI`/`SALDO RPTAG` 9 sp, kategori antrean 8.5 sp, subteks status 8 sp, quick action 8 sp, KPI inquiry 7.5 sp, mini-stat 7 sp.

**Dampak:** hierarki “angka sebagai bintang” belum terasa; nominal bisa bergeser saat Realtime; teks sangat kecil sulit dibaca di HP dan saat font scale diperbesar.

**Perbaikan**
- Tambahkan style semantik, misalnya `BmaxType.metricHero` (30–34 sp, weight 700–800), `metricSecondary` (20–22 sp), `cardTitle` (15–17 sp), `body` (13–14 sp), `meta` (11–12 sp).
- Pakai `metricHero` untuk **satu** angka utama hero (kolektibilitas atau nominal terkoleksi), bukan dua-duanya.
- Semua nominal, persentase, dan hitungan memakai `CirrelTabularNumber` atau `withCirrelTabularFigures()`; hapus lima literal `"tnum"`.
- Label yang dapat dibaca minimal 12 sp; label 11 sp hanya untuk metadata non-kritis. Jangan mengecilkan teks untuk memaksa muat—pecah baris atau pindahkan detail.

**Ukuran:** M.

#### P1.2 Perbaiki kontras teks dan target sentuh
**Bukti kontras (estimasi blend sRGB di atas kartu):**

| Elemen | Light | Outdoor | Target |
|---|---:|---:|---:|
| Kategori Preventif `#81C784` | 1.91:1 | 1.92:1 | 4.5:1 |
| Kategori Korektif `#FFD54F` | 1.34:1 | 1.35:1 | 4.5:1 |
| Kategori Irisan `#E57373` | 2.83:1 | 2.86:1 | 4.5:1 |
| Chip status Light (success/warning/danger/secondary) | 4.38 / 4.39 / 4.13 / 3.62:1 | — | 4.5:1 |
| Pill periode biru | 3.52:1 | 6.72:1 | 4.5:1 |

- Label kategori antrean berukuran 8.5 sp (`:2030`, `:2053`), jadi bukan teks besar yang boleh memakai ambang 3:1.
- Target sentuh: tombol retry/sync 34 dp (`:469`, `:490`), tombol bawah dialog 38 dp (`:813`), “Lihat semua” hanya padding 4 dp di sekeliling teks 10 sp (`:1886`), dan chip rentang waktu hanya padding vertikal 6 dp (`InquiryRealtimeLineChart.kt:294`).
- Lima quick action memakai ikon 24 dp dan label 8 sp (`:3204`).

**Perbaikan**
- Pertahankan pastel kategori sebagai **fill/identitas**, tetapi tambahkan token teks kategori yang lebih gelap per tema (misalnya `onCategoryPreventif`) agar label 8.5–12 sp mencapai 4.5:1. Ini tidak perlu mengubah warna fill yang sudah dikunci test.
- Naikkan teks chip status minimal 11–12 sp atau perkuat kontras teks/latar.
- Bungkus kontrol kecil dengan `minimumInteractiveComponentSize()` atau `heightIn(min = 48.dp)`; jadikan seluruh header antrean dapat diketuk, bukan hanya teks “Lihat semua”.
- Uji `fontScale` 1.0, 1.3, dan 2.0 pada lebar 360 dp.

**Ukuran:** M.

#### P1.3 Kembalikan satu fokus: rampingkan blok inquiry
**Bukti**
- `InquiryStatusLiveCard` (`:533`) berisi 4 kartu KPI sejajar (`InquiryRealtimeLineChart.kt:364`), gauge 200 dp (`:641`), mini-stat tiles, tabel batch 4 kolom (`:1428`), dan strip “LUNAS terakhir”.
- Blok ini lebih besar dan lebih padat daripada hero, sehingga fokus berpindah dari “hasil → target → aksi” ke dashboard-dalam-dashboard. Tabel batch dan 4 KPI sejajar juga melanggar aturan “tanpa tabel desktop di HP”.
- Quick action 5 sejajar menambah kesan bento yang dipadatkan.

**Perbaikan**
- Pertahankan **satu** angka kolektibilitas + gauge/ring dan 2 metrik pendukung (Lunas/Belum).
- Pindahkan grid 4 KPI, rincian batch, dan mini-stat ke dialog/sheet “Detail Inquiry” atau halaman terpisah.
- Ganti tabel batch dengan dua baris per batch di HP: waktu + status, lalu total/Lunas/Belum.
- Ubah quick action menjadi 3+2 atau horizontal scroll; label minimal 11–12 sp.

**Ukuran:** L.

#### P1.4 Pastikan Outdoor benar-benar solid dan teruji
**Bukti**
- `BmaxOutdoorTokens.pageGradient` masih `#FFFFFF → #F8FAFC → #FFFFFF`, bukan satu warna solid.
- `CirrelGlassCard` selalu memakai gradient border dengan stop `Color.Transparent` (`CirrelGlassComponents.kt:78–85`); tidak ada cabang Outdoor yang menggantinya dengan border opak kuat.
- Shadow Outdoor turun ke 2 dp, tetapi bukan nol; belum ada test/screenshot dashboard Outdoor.

**Perbaikan**
- Di Outdoor, gunakan `background` solid, border 1–1.5 dp dari `glassBorderStrong`, tanpa gradient transparan dan tanpa shadow/glow.
- Pertahankan tipografi gelap dan pastikan kategori memakai token teks kontras tinggi.
- Tambahkan screenshot test dashboard pada DARK/LIGHT/OUTDOOR dan 360 dp; existing `InquiryThemeContrastAuditTest` hanya menguji zona grafik, bukan kartu/teks dashboard.

**Ukuran:** M.

### P2 — konsistensi visual berikutnya

#### P2.1 Seragamkan kontrak kartu
**Bukti:** hanya hero memakai `CirrelGlassCard` 26 dp + gradient border. Antrean 20 dp, status 18 dp, inquiry/profil/aktivitas 22 dp; semuanya border solid. Ini membuat “Cirrel” hanya terasa di satu kartu.

**Perbaikan:** gunakan `CirrelGlassCard` untuk semua kartu level atas: 26 dp untuk hero, 24 dp untuk kartu mobile/kompak; border gradient 1 dp; tile di dalam kartu 14–16 dp. Pertahankan `testTag` dan padding 18 dp. Banner error boleh tetap 16 dp karena bukan kartu konten.

**Ukuran:** M.

#### P2.2 Perbaiki kontrol yang menyesatkan
**Bukti:** “Profil” di `TopProfileCard` tampak seperti tombol (background, border, tag `dashboard_profile_switch_btn`) tetapi **tidak memiliki `.clickable`** dan `showRoleMenu` tidak pernah diset `true`; menu role karena itu tidak dapat dibuka. Ini defect fungsional, bukan sekadar styling.

**Perbaikan:** hubungkan ke aksi profil/role, atau hapus affordance tombolnya. Jika dipertahankan, beri target ≥48 dp dan semantics yang benar. Sekalian perbesar “Lihat semua” dan chip rentang waktu.

**Ukuran:** S.

### P3 — higiene dan pencegahan regresi

#### P3.1 Animasi di dialog status
**Bukti:** `RbmTaskDistributionWidget` memakai `tween(700)` untuk donut dan `expandVertically(tween(350))`/`shrinkVertically(tween(250))` untuk drill-down (`:220–222`, `:777–778`), tanpa membaca `chartAnimationMode`. Di layar utama, mode animasi sudah dihormati.

**Perbaikan:** teruskan durasi dari pengaturan; `0` harus `snap`/tanpa expand animation. Tambahkan test bahwa mode mati langsung menampilkan nilai akhir.

**Ukuran:** S.

#### P3.2 Hapus komponen dashboard lama yang tidak dipanggil
**Bukti:** `TotalPelangganSection`, `KpiMiniStatCard`, `SaldoAwalRupiahCard`, `RangkingBillerDashboardSection`, `DashboardPodiumPrimaryCard`, `DashboardPodiumSecondaryCard`, `RingkasanMonitoringCard`, `SummaryKpiRow`, `ProgressMonitoringVisualCard`, dan `CategoryProgressBar` tidak memiliki call site di `app/src/main` setelah restrukturisasi. Mereka menambah 1.000+ baris dan membuat audit berikutnya lebih mahal.

**Perbaikan:** hapus atau pindahkan ke preview/legacy dengan komentar jelas. Pastikan tidak ada test yang masih memakai tag lama sebelum dihapus.

**Ukuran:** M.

#### P3.3 Tambahkan guardrail desain
**Bukti:** test yang ada mengunci palette kategori identik di tiga tema (`DashboardSaldoKategoriTest`), dan `InquiryThemeContrastAuditTest` hanya menguji zona grafik dengan ambang 2.5:1—bukan teks dashboard 4.5:1. Tidak ada test layout 360 dp/font scale.

**Perbaikan**
- Tambahkan token teks kategori (bukan mengubah fill) agar test palette tetap valid.
- Tambahkan screenshot/semantics test untuk hero, antrean, status, inquiry pada DARK/LIGHT/OUTDOOR, lebar 360 dp, dan font scale 1.3/2.0.
- Assertion kontras untuk label kecil dan target sentuh minimal 48 dp.

**Ukuran:** M.

---

## 4. Urutan eksekusi yang disarankan

1. **Quick wins (≤1 hari):** ganti lima `"tnum"` manual dengan helper; perbesar “Lihat semua”/chip rentang; perbaiki tombol Profil; tambahkan token teks kategori.
2. **Fondasi (1–2 hari):** terapkan skala tipografi + `CirrelTabularNumber`; naikkan label kritis; uji 360 dp dan font scale.
3. **Struktur (2–3 hari):** rampingkan inquiry; ubah quick action menjadi 3+2; seragamkan kartu 24–26 dp + gradient border.
4. **Outdoor & regresi (1–2 hari):** solidkan Outdoor, hilangkan gradient transparan/shadow, tambah screenshot test tiga tema; bereskan animasi dialog dan komponen mati.

---

## 5. Guardrail saat memperbaiki

- Jangan mengubah kontrak data: Total = Sudah + Belum; Saldo RPTAG = `SUM(amount) UNPAID`.
- Jangan menghapus `testTag` lama tanpa memperbarui test.
- Jangan mengganti Manrope/Inter global ke Urbanist; Cirrel hanya menyumbang skala, bobot, dan tabular figures.
- Jangan memakai `Modifier.blur()` sebagai backdrop blur; Compose tidak memblur isi di belakang komponen.
- Jangan menyalin sidebar 256 px, bento 3 kolom, atau tabel lebar ke layar HP.
- Outdoor harus tetap solid dan terbaca; efek kaca tidak boleh mengalahkan kontras.

---

## 6. Batasan audit

Audit ini berbasis kode dan perhitungan warna, bukan tangkapan layar. `adb` tidak tersedia di lingkungan ini, sehingga tampilan aktual, clipping teks, ripple, dan hasil akhir gradient border belum dilihat di perangkat/emulator. Threshold kontras dihitung dari token dan alpha komposisi; hasil render dapat berbeda sedikit karena glass/tint bertumpuk. Setelah perbaikan, verifikasi visual pada 360 dp dan 412 dp di tiga tema tetap diperlukan.

---

## 7. Status implementasi P1 (6 November 2026)

Perbaikan yang sudah diterapkan:

- **Skala angka:** ring 30 sp, nominal hero 22 sp, KPI hero 18 sp, nominal antrean 15 sp, count status 17 sp, nilai KPI inquiry 16 sp, dan mini-stat inquiry 15 sp. Label ring 10 sp; label status 11 sp; quick action 12 sp dengan susunan 3+2 (tiga aksi utama + dua aksi pendukung).
- **Tabular figures:** angka utama dashboard dan inquiry memakai `withCirrelTabularFigures()` atau `CirrelTabularNumber`; literal `fontFeatureSettings = "tnum"` sudah tidak ada di dashboard/inquiry.
- **Kontras kategori:** fill pastel lama dipertahankan agar test palette tetap valid, sedangkan label dan inisial antrean memakai `bmaxCategoryTextColor()` dari token teks baru. Token yang sama dipakai pada badge tugas, judul kartu kategori, dan legenda RBM yang terpilih. Rasio teks kategori terhadap surface kini memenuhi ambang 4,5:1 di Dark, Light, dan Outdoor.
- **Status dan periode:** label/count status memakai `on*Container` yang sesuai; pill periode memakai `onPrimaryContainer` agar kontras tidak turun saat tema berubah.
- **Target sentuh:** quick action, chip status, “Lihat semua”, tombol kembali, close dialog, tombol dialog, dan chip rentang inquiry memakai minimum 48 dp. Di dialog status RBM, pill RBM, filter kategori/status, kolom pencarian, tombol sort, toggle drill-down, salin IDPEL, tombol detail, close detail, serta tombol WhatsApp/Tutup juga sudah 48 dp.

Verifikasi:

- `:app:compileDebugKotlin` berhasil (`BUILD SUCCESSFUL`, 19m 6s pada build final P1, lalu 6m 9s pada build P1.3).
- `:app:testDebugUnitTest --tests "com.example.DashboardSaldoKategoriTest"` berhasil: **10 test, 0 failure, 0 error**, termasuk test baru kontras teks kategori di tiga tema.
- Tidak ada emulator/`adb` pada lingkungan ini, sehingga clipping teks 30 sp, label 9,5–11 sp, dan tampilan aktual pada 360/412 dp serta font scale besar belum diverifikasi secara visual.

P1.3 selesai: kartu inquiry dirampingkan dan quick action diubah menjadi 3+2. Tile quick action memakai minimum 56 dp, ikon 28/16 dp, dan label 12 sp. Di luar P1 masih ada penyeragaman kartu 24–26 dp dan gradient border (P2), serta solidifikasi Outdoor dan verifikasi animasi (P1.4/P2). Label KPI/mini-stat di dialog masih kompromi kepadatan dan perlu diuji dengan font scale besar sebelum dianggap final.

---

## 8. Status implementasi P1.3 (8 November 2026)

**Kartu utama `InquiryStatusLiveCard`**
- Header disederhanakan menjadi `INQUIRY REALTIME` + indikator LIVE + tombol `DETAIL` 48 dp. Tombol membuka `InquiryDetailDialog` dan memakai `testTag("inquiry_detail_open")`.
- Isi kartu utama kini hanya pemilih rentang, gauge kolektibilitas 200 dp, dua metrik pendukung (LUNAS/BELUM BAYAR), dan satu baris keterangan total/titik/rentang/update.
- Grid 4 KPI, mini-stat, rincian batch, dan strip “LUNAS terakhir” tidak lagi dirender inline di dashboard; semuanya dipindahkan ke dialog.

**Quick action 3+2**
- Baris pertama: Pelanggan, Mapping, PDIL. Baris kedua: Laporan, Sync Data. Tidak ada lagi lima tile sejajar dalam satu baris.
- `QuickActionItem` memakai `heightIn(min = 56.dp)`, ikon 16 dp dalam wadah 28 dp, padding lebih lega, dan label 12 sp. Target sentuh tetap di atas 48 dp.
- `testTag("dashboard_quick_actions")` dipertahankan; filter role dan tujuan navigasi tidak berubah.

**Dialog Detail Inquiry**
- Grid KPI 2x2, mini-stat, rincian batch, LUNAS terakhir, dan keterangan sumber/zona/update berada dalam satu dialog scroll dengan close 48 dp (`inquiry_detail_close`).
- Rincian batch memakai dua baris per batch: waktu + status, lalu `Total … / Lunas … / Belum …`; bar komposisi lama dihapus agar tidak menyerupai tabel desktop.
- Tag `dashboard_inquiry_status_card`, `inquiry_time_range_selector`, `inquiry_range_*`, dan `inquiry_speedometer_gauge` dipertahankan. `inquiry_batch_breakdown` dan `inquiry_mini_stat_tiles` tetap ada, tetapi baru tersedia saat dialog dibuka.

**Verifikasi**
- `:app:compileDebugKotlin` berhasil, `BUILD SUCCESSFUL in 6m 9s` untuk inquiry/dialog, lalu **5m 31s** setelah quick action 3+2; `COMPILE_EXIT=0` pada build final.
- `:app:testDebugUnitTest --tests "com.example.InquiryRealtimeLineChartRenderTest"` berhasil: **22 test, 0 failure, 0 error**, termasuk test baru `dialog detail inquiry memuat KPI batch dan ringkasan`.
- Test render di atas mencakup kartu inquiry dan dialog; tata letak quick action 3+2 belum memiliki test render khusus. Verifikasi perangkat fisik terbaru ada di §9.

---

## 9. E2E perangkat fisik (8 November 2026)

**Build, install, perangkat**
- `:app:assembleDebug :app:testDebugUnitTest --tests "com.example.InquiryRealtimeLineChartRenderTest"` → `BUILD SUCCESSFUL in 17m 58s`; **23 test, 0 failure, 0 error**. Tes baru: `label realtime memakai event tercatat saat timestamp belum ada`.
- APK debug dipasang dengan `adb install -r` (versionName 2.3.2, `lastUpdateTime` 08-11-2026 17:37); sesi login tetap.
- Perangkat: CPH2755, Android 16, 720×1604, density 272, font scale 0.9, tema terang.

**Hasil E2E**
- Dashboard memuat hero performa tagihan dan kartu inquiry baru: gauge, LUNAS 308, BELUM BAYAR 970, tombol DETAIL; tidak ada KPI/batch inline.
- DETAIL membuka dialog berisi KPI 2×2, mini-stat, batch 20 menit dua baris, LUNAS terakhir, close 48 dp; close berfungsi.
- Quick action 3+2 tampil dua baris; Pelanggan, Mapping, PDIL, Laporan, Sync Data terbaca; navigasi Pelanggan berhasil.
- Dialog Status Operasional/RBM terbuka; strip ringkasan tidak lagi terpotong.
- Back hardware dari Pelanggan dan panah Back header sama-sama kembali ke Dashboard; activity tetap `id.bmax.smdk`. Logcat tidak memuat FATAL/ANR.

**Bug yang diperbaiki dari E2E**
- Footer inquiry menampilkan “menunggu event Realtime” meski Event Live terus bertambah. Sekarang memakai `inquiryRealtimeActivityLabel()`: timestamp bila ada, hitungan event bila timestamp kosong.
- Strip RBM terpotong di kanan dan memakai teks putih di latar pastel. Sekarang dua baris, `onSurface`, `maxLines`/ellipsis.
- Panah Back header Pelanggan tidak memiliki callback dan Back hardware keluar ke launcher. Sekarang keduanya kembali ke Dashboard.

**Catatan data dan batas**
- Layar Pelanggan menampilkan 1280 pelanggan (308 lunas/972 belum), sedangkan KPI tagihan dashboard 1278 (308/970); drill-down RBM menampilkan 972 baris cache. Ini perbedaan sumber data (cache pelanggan vs agregat tagihan periode), bukan pelanggaran Total = Sudah + Belum. Tidak diubah paksa; perlu keputusan produk bila ingin satu sumber.
- Verifikasi visual hanya tema terang, font scale 0.9, 720×1604. Dark/Outdoor, font scale besar, serta 360/412 dp belum diuji pada perangkat ini.
- Screenshot E2E tersimpan di `.work/e2e-01-dashboard.png` sampai `.work/e2e-14-header-back-dashboard.png`.
