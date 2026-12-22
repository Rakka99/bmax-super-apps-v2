# Cirrel → Bmax — Style Guide Ringkas

Panduan visual untuk tim desain Bmax. Sumber angka: demo **Cirrel** (`https://demo.codeandchill.store/cirrel/`), diukur 6 November 2026 pada viewport 1440×1000 dan 300×900, tema gelap aktif. Nilai adalah referensi; implementasi Bmax tetap memakai `BmaxTokens`, bukan hardcode hex.

> **Prinsip:** Cirrel bukan template untuk disalin. Yang diambil adalah cara bercerita dalam satu layar — hasil → target → aksi → asal — dengan kaca gelap, satu aksen biru, dan angka yang menjadi bintang.

---

## 1. Warna

### Tema gelap (acuan utama)

| Peran | Nilai | Pemakaian |
|---|---|---|
| Kanvas | `#04070D` | Latar halaman |
| Kaca kartu | `rgba(14,18,27,0.50)` | Kartu utama |
| Kaca sidebar | `rgba(18,22,33,0.56)` | Panel navigasi |
| Rim | `#FFFFFF14` (8%) | Garis dalam 1 px |
| Rim kuat | `#FFFFFF26` (15%) | Batas aktif/hover |
| Teks utama | `#F2F5FA` | Angka & judul |
| Teks sekunder | `#B6BFCD` | Label, metadata |
| Aksen | `#0A84FF` | Aksi, tautan, fokus |
| Aksen terang | `#3D9BFF` | Hover/gradient |
| Aksen lembut | `#0A84FF2E` | Latar chip/pil |
| Sukses | `#30D1A0` | Lunas, sehat |
| Peringatan | `#FFB340` | Perlu perhatian |
| Bahaya | `#FF6F66` | Tunggakan, gagal |
| Info | `#6CB4FF` | Netral informatif |
| Netral | `#8D97A8` | Status pasif |
| Data 2 | `#64D2FF` | Seri grafik kedua |
| Oranye data | `#FF9F0A` | Kanal/komparasi |

Warna data (grafik): `#0A84FF`, `#30D1A0`, `#FFB340`, `#F2603A`, `#56657F`, `#5F8F1F`.

### Tema terang

| Peran | Nilai |
|---|---|
| Kanvas | `#E7ECF3` |
| Kaca kartu | `#FFFFFF94` (±58%) |
| Teks utama | `#0B1220` |
| Teks sekunder | `#4C5566` |
| Garis | `#0F192D14` |
| Aksen | `#007AFF` |
| Sukses / peringatan / bahaya | `#0F8F6E` / `#975400` / `#C4261C` |

### Pemetaan ke token Bmax

| Kebutuhan | Token Compose |
|---|---|
| Kanvas | `bmaxTokens().background` |
| Isi kartu | `bmaxTokens().card` + `bmaxGlassCardBrush()` |
| Garis kaca | `glassBorder`, `glassBorderStrong`, `glassBorderSubtle` |
| Aksen | `primary` / `secondary` |
| Status | `success`, `warning`, `danger`, `info` |
| Teks | `textPrimary`, `textSecondary` |
| Kategori | `categoryPreventif`, `categoryKorektif`, `categoryIrisan` |

Jangan memakai oranye/amber/mint Cirrel sebagai pengganti status Bmax; warna itu untuk data dan aksen, bukan makna kategori.

---

## 2. Resep kaca (glass)

**Kartu gelap:**
- Isi: `rgba(14,18,27,0.50)`
- Backdrop: `blur(30px) saturate(1.5) brightness(0.5)`
- Grain: `textures/grain.png` sangat halus (2–4%)
- Rim: `inset 0 0 0 1px #FFFFFF14`
- Highlight atas: `inset 0 1px 0 #FFFFFF38`
- Inner glow: `inset 0 18px 30px -24px #FFFFFF2E`
- Shadow luar: `0 1px 2px #0000004D, 0 20px 44px -22px #000000BF`
- Sheen `::before`: `linear-gradient(rgba(255,255,255,0.07), transparent 40%)`

```css
.card {
  background: rgba(14, 18, 27, 0.5);
  backdrop-filter: blur(30px) saturate(150%) brightness(0.5);
  border-radius: 26px; /* 24px pada viewport ≤760px */
  box-shadow:
    inset 0 0 0 1px #ffffff14,
    inset 0 1px 0 #ffffff38,
    inset 0 18px 30px -24px #ffffff2e,
    0 1px 2px #0000004d,
    0 20px 44px -22px #000000bf;
}
```

**Kartu terang:** `#FFFFFF94`, `blur(34px) saturate(190%)`, rim `#0F192D14`.

**Di Compose:** Cirrel asli memakai inset ring; komponen Bmax `CirrelGlassCard` memakai **border gradient** (putih → transparan → biru) untuk meniru kilau tepi. `Modifier.blur()` tidak memblur latar belakang, jadi jangan dipakai sebagai backdrop blur — gunakan isi transparan + gradient border + grain statis. Mode **Outdoor** wajib solid, tanpa blur/glow.

---

## 3. Radius & spasi

| Radius | Pemakaian |
|---|---|
| 12 px | Input, chip kecil |
| 16 px | Tile di dalam kartu |
| 24 px | Kartu di mobile (≤760 px) |
| 26 px | Kartu desktop |
| 30 px | Sidebar, modal |
| 99 px | Pill, tombol bulat |
| 50% | Avatar, icon button |

**Spasi:** skala 4-based `4 / 8 / 12 / 16 / 20 / 24 / 32`; pengecualian yang terukur:
- Padding kartu: `18px 20px 20px`
- Jarak header → isi: `14px`; gap ikon/judul: `10px`
- Gap antar kartu: `18px` desktop, `12px` mobile
- Konten maksimum: `1480px`; sidebar `256px` (rail `84px`)
- Padding konten desktop: `4px 28px 48px 0`; mobile: `0 14px 100px`
- Grid desktop: hero `749px`, rail `340px`, tiga kartu `357px`, tabel `729px` + `360px`

Untuk Bmax di HP: margin halaman **16 dp**, gap kartu **12 dp**, padding kartu **18 dp**, satu kolom.

---

## 4. Tipografi

**Font:** Urbanist, fallback `system-ui`. Body `14px/1.45`, weight 500; seluruh body memakai `font-variant-numeric: tabular-nums`.

| Peran | Ukuran | Weight | Line-height | Letter-spacing |
|---|---|---|---|---|
| Display / KPI besar | 34 px (clamp 28–38) | 600 | 1.04 | −0.025em |
| H2 section | 22 px | 700 | 1.15 | −0.02em |
| H3 / judul kartu | 17 px | 600 | 1.25 | −0.005em |
| Judul kartu kecil | 15 px | 600 | 1.25 | — |
| Body | 14 px | 500 | 1.45 | — |
| Body kecil | 13.5 / 12.5 px | 500 | 1.4 | — |
| Caption | 12 px | 600 | 1.35 | — |
| Micro/uppercase | 11 px | 600 | 1.3 | 0.06em |

Angka: besar, tebal, dan **tabular**. Label tetap kecil dan tenang; jangan menaikkan semua teks agar hero tetap punya hierarki.

**Bmax:** pertahankan Manrope (heading/angka) + Inter (body) agar konsisten dengan aplikasi. Yang ditiru adalah skala, bobot, dan tabular figures — bukan mengganti font global ke Urbanist. Gunakan `CirrelTabularNumber` untuk nominal/persentase.

---

## 5. Pola komponen

1. **Hero performa** — satu nilai besar + delta + grafik/ring; filter rentang berbentuk pill.
2. **Goal ring** — ring persentase di kiri, tiga baris label/nilai di kanan (booked, pace, bulan lalu).
3. **Live strip** — angka besar + sparkline + 2–3 metrik + pill status sehat.
4. **Action queue** — maksimal 3 baris: avatar/inisial, nama, metadata, nominal, aksi.
5. **Komposisi** — bar 100% + legenda jumlah/persentase; bukan donut baru.
6. **Daftar transaksi** — di HP dua baris (identitas + nominal, lalu waktu + chip status); tabel hanya desktop.
7. **Leaderboard** — peringkat, nama, nilai, unit, progress bar.
8. **Kontrol** — primer gradient biru, sekunder kaca, pill 99 px, icon button 50%.

---

## 6. Aturan adaptasi Bmax

- **Mobile first:** tanpa sidebar 256 px, tanpa bento 3 kolom, tanpa tabel lebar. Satu kolom + bottom navigation.
- **Warna dari token:** jangan salin `#04070D`/`#0A84FF` mentah ke layar; pakai `BmaxTokens` agar Light/Outdoor benar.
- **Outdoor:** solid, border lebih kuat, tanpa blur/glow; efek kaca tidak boleh mengorbankan keterbacaan.
- **Animasi:** hormati `chartAnimationMode`; mode mati = snap, bukan animasi tersembunyi.
- **Aksesibilitas:** target sentuh ≥48 dp, teks kritis ≥12 sp, kontras teks minimal 4.5:1.
- **Komponen siap pakai:** `CirrelGlassCard`, `CirrelProgressRing`, `CirrelTabularNumber` di `app/src/main/java/com/example/ui/components/CirrelGlassComponents.kt`.

---

## 7. Checklist cepat

- [ ] Satu hero jelas; tidak ada dua blok yang bersaing menjadi fokus.
- [ ] Angka utama memakai tabular figures dan hierarki 34/22/15 px.
- [ ] Kartu memakai radius 24–26 px, rim 1 px, dan gradient border tipis.
- [ ] Gap kartu 12 px di HP; padding dalam 18–20 px.
- [ ] Warna status konsisten dengan token, bukan warna data.
- [ ] Tidak menyalin sidebar/bento/tabel desktop ke layar HP.
- [ ] Tema Outdoor diuji: solid, kontras, tanpa glow.
- [ ] Animasi bisa dimatikan dan tetap menyampaikan nilai akhir.

---

## Sumber

- Demo: `https://demo.codeandchill.store/cirrel/` (judul “Dashboard — Cirrel”, brand demo Kiln & Leaf).
- Stylesheet: `/cirrel/assets/index-B0WIpPzr.css`.
- Pengukuran: computed style pada 1440×1000 dan 300×900, 6 November 2026.
- Catatan: radius kartu berubah 26 → 24 px pada `@media (width<=760px)`; blur kartu di tema terang 34 px/190%.
