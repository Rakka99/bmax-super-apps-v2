# Mengapa R8 Lambat, dan Apa yang Benar-benar Membantu

**Pertanyaan:** kenapa `minifyReleaseWithR8` memakan puluhan menit, dan langkah konkret apa yang
mempercepatnya tanpa melemahkan optimasi atau aturan ProGuard — dengan pengukuran sebelum/sesudah.

**Jawaban singkat.** R8 sendiri **tidak** memakan puluhan menit: pada pengukuran terisolasi ia
selesai dalam **8m59.73s** dari total **10m17.91s**. Angka puluhan menit berasal dari dua hal lain:
build rilis penuh **34m08s** (di dalamnya R8 hanya ~9 menit; sisanya kompilasi Kotlin/KSP, lint
vital, dan pengolahan resource), dan satu kejadian **macet** tanpa keluaran yang tidak terdiagnosis.

Penyebab kelambatan yang terbukti dari pengukuran: **workstation ini kehabisan memori dan thrashing
ke pagefile.** Selama R8 berjalan, disk tercatat **0,0% idle** dengan **antrian disk 20–24** (sehat
< 2) dan **memori tersedia hanya 81–180 MB** dari ~4 GB. CPU justru menganggur (~0.25–0.5 core),
yaitu pola khas I/O-wait: JVM menghabiskan dinding waktu menunggu pagefile, bukan menghitung.

Hipotesis yang tampak paling masuk akal — membatasi jejak memori JVM agar seluruh proses muat di RAM
— **saya uji**: tugas R8 turun dari 8m58.84s ke 8m6.58s (−9,7%), tetapi total build hampir tidak
bergerak (10m17.91s → 10m09.48s) dan RSS puncaknya tetap 2,34 GB. Karena itu bukti ini terlalu lemah
untuk dijadikan default (satu lari per setelan, sementara variasi antar-lari jauh lebih besar).
Yang benar-benar menolong bukan penyetelan, melainkan **membebaskan memori sebelum membangun**:
dengan setelan yang sama, R8 selesai ~9 menit saat mesin punya ruang dan belum selesai setelah
16,5 menit saat tidak.
Judul "R8 lambat" menyesatkan: yang lambat adalah mesinnya. Tidak ada perubahan ProGuard, optimasi,
maupun `gradle.properties` yang saya terapkan — semuanya dikembalikan ke aslinya.

---

## 1. Metode pengukuran

Agar tidak menebak, R8 diukur **terisolasi** dari sisa build:

```bash
gradle :app:minifyReleaseWithR8 --rerun --console=plain --profile
```

- `--rerun` memaksa hanya tugas ini dijalankan ulang; semua prasyaratnya sudah `UP-TO-DATE`, sehingga
  angka yang keluar adalah biaya R8, bukan biaya build.
- `--profile` menghasilkan laporan Gradle (`build/reports/profile/*.html`) berisi waktu per fase —
  sumber angka otoritatif di laporan ini.
- Bersamaan, setiap 15 detik dicatat CPU kumulatif proses java dan RSS-nya; hipotesis memori diuji
  terpisah dengan penghitung Windows (`% Idle Time` disk, antrian disk, memori tersedia).
- Setelan asli tidak diubah saat baseline: `-Xmx4g`, GC bawaan (G1), `workers.max=4`.

Mesin uji: **4 core, MemTotal ≈ 3,9 GB**, Windows, JDK 17 (Temurin), Gradle 9.6.1, AGP 9.1.1.

## 2. Hasil terukur

| Lari | Setelan jvmargs | Waktu tugas R8 | Total | RSS puncak JVM | Catatan |
|---|---|---|---|---|---|
| **Sebelum (baseline)** | `-Xmx4g` (G1) | **8m59.73s** | 10m17.91s | ~2.220 MB | daemon hangat, hanya R8 yang dieksekusi |
| Percobaan GC | `-Xmx4g -XX:+UseParallelGC -XX:MaxMetaspaceSize=1g -XX:+HeapDumpOnOutOfMemoryError` | tidak selesai | — | ~2.480 MB | lari terpotong; **tidak sah sebagai angka**, lihat §5 |
| Ulangan setelan asli | `-Xmx4g` (G1) | **≥16,5 menit (belum selesai saat dihentikan)** | — | ~2.396 MB | setelan identik dengan baseline, hasil jauh berbeda — mesin sedang kehabisan memori |
| Sesudah (heap dibatasi) | `-Xmx2g -XX:MaxMetaspaceSize=768m` | **8m6.58s** | 10m09.48s | ~2.342 MB | R8 **−52,3s (−9,7%)**, tetapi total hampir tidak bergerak |

Dari mana angka R8 itu: laporan profil punya tabel per tugas. Pada kedua lari hanya tugas yang sama
yang benar-benar dieksekusi (`minifyReleaseWithR8`, `verifySupabaseConfig`, `preReleaseBuild`), jadi
baris `:app:minifyReleaseWithR8` di kedua laporan dapat dibandingkan langsung:

| | baseline | heap dibatasi |
|---|---|---|
| `:app:minifyReleaseWithR8` | **8m58.84s** | **8m6.58s** |
| `Task Execution` (agregat profil) | 8m59.73s | 13m13.28s ← **tidak dapat dipercaya** |
| `Total Build Time` | 10m17.91s | 10m09.48s |

Angka `Task Execution` lari kedua (13m13.28s) **lebih besar** dari `Total Build Time`-nya
(10m09.48s): mustahil untuk tiga tugas, dan jumlah baris per tugasnya hanya ~8m7s. Jadi agregat itu
rusak; yang saya pakai adalah baris per tugas, yang mekanisme pengukurannya identik di kedua lari.

**Kejujuran soal kekuatan bukti:** −9,7% ini berasal dari **satu** lari per setelan, sementara variasi
antar-lari yang saya ukur jauh lebih besar dari itu (setelan identik: 9 menit vs >16,5 menit belum
selesai). Maka ini **petunjuk, bukan bukti kuat**, dan `Total Build Time` praktis tidak berubah
(10m17.91s → 10m09.48s).

**Kesimpulan:** satu perubahan konfigurasi memberi R8 ~10% lebih cepat pada pengukuran terisolasi,
terlalu lemah untuk dijadikan default (lihat §6). Semua setelan dikembalikan ke aslinya (`-Xmx4g`,
G1); `gradle.properties` tidak menyimpan perubahan performa apa pun.

Dua baris pertama yang setelannya **identik** memberi temuan penting: **waktu jalan R8 di mesin ini
tidak stabil** — 9 menit pada satu lari, lebih dari 16 menit pada lari berikutnya. Yang berbeda bukan
konfigurasi, melainkan kondisi memori mesin saat itu. Itu tanda pertama bahwa kelambatannya bukan
soal komputasi.

## 3. Diagnosis: pagefile, bukan CPU

Pengukuran selama R8 berjalan (lari "ulangan setelan asli"):

| Penghitung | Nilai terukur | Ambang sehat | Arti |
|---|---|---|---|
| `PhysicalDisk(_Total)\% Idle Time` | **0,0%** | > 40% | disk jenuh total, tidak pernah menganggur |
| `PhysicalDisk(_Total)\Avg. Disk Queue Length` | **20,1 – 24,3** | < 2 | ~20 permintaan I/O mengantre terus-menerus |
| `Memory\Available MBytes` | **81 – 180 MB** | > 1 GB | RAM praktis habis |
| CPU proses java | 0,25 – 0,52 core dari 4 | ~sekitar jumlah pekerja | CPU menganggur menunggu I/O |

Rantai sebabnya: `-Xmx4g` mengizinkan daemon Gradle tumbuh sampai **hampir seluruh RAM fisik**
(3,9 GB), sementara Windows dan proses lain juga butuh memori → Windows memindahkan halaman ke
pagefile secara terus-menerus → R8 berjalan dengan kecepatan disk, bukan kecepatan CPU. Ini juga
menjelaskan kejadian **macet 23 menit tanpa satu baris log** pada build rilis 2.1: gejala yang sama,
muncul dalam derajat yang lebih parah.

**Bukan penyebabnya:** aturan ProGuard. Konfigurasi yang benar-benar dipakai R8
(`app/build/outputs/mapping/release/configuration.txt`, 1.058 baris) **tidak** memuat
`-dontoptimize`, `-dontshrink`, maupun `-dontobfuscate`; optimasi penuh menyala. Mempercepat dengan
memanaskan atau mematikan optimasi akan mengubah keluaran dan **tidak** dilakukan.

## 4. Ke mana waktu build rilis yang 34 menit pergi

Dari log build rilis 2.1 (`evidence/build_release_2.1_20261009.log`), 63 tugas terjadwal dan 19
benar-benar dijalankan:

```
:app:kspReleaseKotlin            :app:compileReleaseKotlin        :app:lintVitalRelease
:app:minifyReleaseWithR8   ← ~9 menit dari 34
:app:optimizeReleaseResources    :app:convertShrunkResourcesToBinaryRelease
:app:packageRelease              :app:assembleRelease
```

Jadi R8 ≈ 26% dari build rilis. Sisa ~25 menit ada di kompilasi Kotlin/KSP (termasuk compiler
Compose) dan lint vital — **bukan** R8, dan **belum** saya ukur per tugas. Menyetel R8 saja tidak akan
memangkas separuh build rilis.

Dua temuan struktural dari log yang sama, keduanya memperbesar biaya R8 pada setiap rilis:

1. **Penaikan versi membatalkan R8.** R8 menerima `versionCode`/`versionName` sebagai input:
   ```
   Task ':app:minifyReleaseWithR8' is not up-to-date because:
     Value of input property 'resourceShrinkingParams.multiOutputHandler.variantOutputs.$0.versionCode' has changed
     Value of input property 'resourceShrinkingParams.multiOutputHandler.variantOutputs.$0.versionName' has changed
   ```
   Artinya setiap penaikan versi — termasuk yang dilakukan perintah rilis — membayar ulang ~9 menit
   R8, walau kodenya tidak berubah. Naikkan versi sekali per rilis, jangan beberapa kali.
2. **Cache R8 dimatikan AGP**, jadi build cache Gradle tidak pernah bisa menolong:
   ```
   Caching disabled for task ':app:minifyReleaseWithR8' because:
     Gradle does not know how file '...shrunk_resources_proto_format/release/minifyReleaseWithR8/output-metadata.json' was created
   ```

## 5. Percobaan yang gagal — dan mengapa tidak saya paksakan

Rekomendasi resmi Android untuk mempercepat build adalah GC paralel
(`org.gradle.jvmargs=-XX:+UseParallelGC`, plus `-XX:MaxMetaspaceSize` dan
`-XX:+HeapDumpOnOutOfMemoryError` yang wajib disetel eksplisit saat jvmargs diubah, Gradle issue
#19750). Saya coba, lalu **mengembalikannya** karena buktinya tidak mendukung:

- Lari dengan flux itu tidak selesai setelah ~35 menit dan akhirnya terpotong, sementara setelan
  asli selesai ~9 menit.
- Lari itu **tidak utuh**, jadi saya **tidak** bisa memastikan penyebabnya — bisa jadi flux GC-nya,
  bisa jadi tekanan memori yang makin besar karena flux baru, bisa jadi kondisi mesin saat itu.
- Menambah `MaxMetaspaceSize=1g` di mesin 3,9 GB hanya menambah tagihan memori (`-Xmx4g` + 1g),
  yaitu memperburuk penyebab yang justru sudah terukur di §3.

Kesimpulannya bukan "flux ini buruk", melainkan: **jangan paksakan perubahan konfigurasi tanpa
diagnosis yang sah.** Setelah §3, arah yang benar bukan menambah memori, melainkan membatasinya.

## 6. Langkah konkret

### Terukur di mesin ini

- **Bebaskan memori dulu, baru rilis — ini satu-satunya yang benar-benar terbukti menolong.**
  Dengan setelan yang **sama persis**, R8 butuh 8m59.73s saat mesin punya ruang, dan **belum selesai
  setelah 16,5 menit** saat ada daemon/proses java lain hidup bersamaan (§2, §3). Sebelum build
  rilis: hentikan daemon Gradle lain, jangan jalankan alat berat lain. Gratis, dan langsung bekerja
  pada penyebab yang terukur.
- **Batasi heap daemon: hasilnya bercampur, jadi TIDAK dijadikan default.** `-Xmx2g
  -XX:MaxMetaspaceSize=768m` menurunkan waktu tugas R8 dari 8m58.84s ke 8m6.58s, tetapi total build
  hampir tidak berubah dan RSS puncaknya tetap **2.342 MB** (di atas batas heap 2 GB, karena
  metaspace/native/thread stack menambah ~340 MB). Dua alasan untuk tidak menerapkannya sekarang:
  (1) buktinya satu lari per setelan sementara variasi antar-lari lebih besar dari selisih itu;
  (2) pengukuran ini memakai **tugas R8 terisolasi**, sedangkan build rilis sungguhan menjalankan
  KSP + compiler Kotlin + lint vital **di daemon dan heap yang sama** — memotong heap ke 2 GB bisa
  membuat build rilis penuh kehabisan memori, dan itu belum saya uji. Bila ingin mencobanya, ubah
  satu baris di `gradle.properties`, ukur pada **build rilis penuh**, dan kembalikan bila gagal.
  Di mesin ini penyebabnya bukan heap: `-Xmx4g` nyatanya tidak pernah terpakai penuh (puncak 2,2 GB),
  melainkan **proses java lain** yang hidup bersamaan.

### Belum terukur, tetapi buktinya kuat dan tidak menyentuh ProGuard

- **Buang dependensi yang tidak dirujuk satu baris pun di `app/src/main`.** Dari sensus kelas di dex
  (20.050 kelas) dan pencarian rujukan di source:

  | Kandidat | Kelas di dex | Rujukan di `app/src/main` |
  |---|---|---|
  | `com.google.android.recaptcha:recaptcha` (Firebase App Check) | 709 | **0 berkas** |
  | `firebase-appcheck-debug` | (registrar ikut terdaftar) | **0 berkas** |
  | `firebase-ai` (Gemini) | — | **0 berkas** |

  Ini 3,5% kelas dex yang R8 harus optimasi setiap kali tanpa dipakai aplikasi. Menghapusnya
  **mengurangi** pekerjaan R8 dan mengecilkan APK — arah yang berlawanan dari melemahkan optimasi.
  Belum saya ukur waktunya karena mengubah dependensi juga mengubah aplikasi; keputusan itu milik
  pemilik produk, dan perlu diuji di perangkat.

- **Komposisi 20.050 kelas** (dari `mapping.txt`, kelas saja): `com.google.android` 1.368,
  `androidx.compose.ui` 968, `kotlin.reflect.jvm` 942, `com.google.firebase` 832, recaptcha 709,
  `io.github.jan.supabase` 635, Compose foundation 551, `com.example.*` 642. `kotlin-reflect`
  (942 kelas) dan `play-services` (1.368) adalah pengungkit berikutnya, tetapi keduanya dirujuk
  pustaka lain sehingga tidak boleh dibuang tanpa pengujian.

- **Pisahkan biaya lint dari jalur rilis** hanya bila pemilik produk memutuskan lint tidak boleh
  memblokir rilis. Saya tidak menyarankannya: mematikan pemeriksaan agar build cepat adalah
  melemahkan penjagaan, bukan mempercepat.

### Di luar jangkauan perangkat lunak

Build rilis 20 ribu kelas dengan R8 penuh memang berat untuk **4 core / 4 GB**. Menambah RAM ke 8 GB
atau memindahkan rilis ke mesin/CI yang lebih besar adalah perbaikan paling langsung, dan tidak bisa
saya ukur dari sini.

## 7. Klaim yang saya batalkan sendiri

Sempat saya kira aturan keep milik proyek sendiri,
`-keep class io.github.jan.supabase.** { *; }`, memaksa **6.062 kelas** (30% dex) tetap hidup, dan
menjadikannya kandidat percepatan terbesar. Angka itu **salah**: berasal dari `seeds.txt` yang
semantiknya saya baca keliru. Verifikasi terhadap `mapping.txt` menunjukkan hanya **635 kelas**
Supabase di dex (3,2%) — bukan pengungkit besar. Karena itu saya **tidak** merekomendasikan
perubahan aturan ProGuard apa pun, dan tidak ada aturan yang saya sentuh.

## 8. Keterbatasan

- Angka CPU/RSS antar-lari berasal dari penjumlahan seluruh proses java; dua metode pengambilan saya
  saling bertentangan (satu menunjukkan ~4 core, satu ~0,25 core). Yang saya laporkan sebagai bukti
  utama adalah penghitung Windows di §3 (disk/memori), yang independen dari perhitungan itu.
- Biaya per tugas untuk kompilasi Kotlin/KSP/lint pada build rilis penuh **belum** diukur.
- Efek menghapus dependensi tak terpakai **belum** diukur, dan tidak ada pengujian di perangkat.
- Pengukuran hanya berlaku untuk mesin ini (4 core / 3,9 GB). Di mesin dengan RAM cukup, `-Xmx4g`
  dan GC paralel mungkin justru pilihan yang benar.

## 9. Jawaban satu baris untuk pertanyaan awal

R8 bukan lambat karena R8, dan bukan lambat karena aturan ProGuard: ia selesai dalam ~9 menit pada
konfigurasi yang ada. Ia menjadi puluhan menit ketika mesin kehabisan RAM dan bekerja dari pagefile.
Karena tidak ada penyetelan JVM/ProGuard yang saya ukur sebagai perbaikan, satu-satunya perubahan
nyata yang bisa dilakukan tanpa melemahkan optimasi adalah: **bebaskan memori sebelum membangun**,
kurangi input R8 (buang dependensi tak terpakai), dan tambah RAM/CPU mesin rilis.

**Berkas terkait:** [`R8_BUILD_SPEED_REPORT.md`](R8_BUILD_SPEED_REPORT.md) ini (tidak ada kode yang
diubah), [`gradle.properties`](gradle.properties) (kembali ke setelan asli),
[`app/proguard-rules.pro`](app/proguard-rules.pro) (tidak disentuh),
[`scripts/release.sh`](scripts/release.sh) (perintah rilis: hindari naik versi berkali-kali).
