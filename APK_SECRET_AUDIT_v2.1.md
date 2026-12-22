# Audit Kredensial — APK Release v2.1 (`id.bmax.smdk`)

**Pertanyaan yang dijawab:** apakah APK rilis 2.1 hanya memuat kunci publik Supabase dan API key Maps — tanpa kunci privileged, token, atau kredensial lain?

**Artefak yang diaudit**

| | |
|---|---|
| Berkas | `dist/id.bmax.smdk-v2.1-20261009.apk` |
| Ukuran | 5.816.811 byte |
| sha256 | `62a8bf8f9c46345a172ae0fa93e1e6a314ea626e202e112384b46cf426596b44` |
| Cocok dengan `dist/*.sha256` | ya (diverifikasi `sha256sum -c`) |
| Entri di dalam paket | 501 berkas |
| Tanggal audit | 10 Oktober 2026 |
| Alat | [`scripts/audit_apk_secrets.mjs`](scripts/audit_apk_secrets.mjs) (baru) + `aapt2` + `unzip` |

**Kesimpulan satu baris:** tidak ada kunci privileged, token, atau kredensial penandatanganan di dalam APK. Satu temuan kelas tinggi non-kredensial: provider **App Check mode debug** ikut terkirim dan terdaftar di rilis. Kunci Maps ikut terbundel dalam bentuk terbaca — itu inheren pada SDK Maps Android, tetapi **pembatasannya belum terverifikasi**.

---

## 1. Kelas risiko: KRITIS — tidak ada temuan

Semua nilai kredensial build diuji **eksak** terhadap seluruh 501 berkas di dalam paket (UTF-8 dan UTF-16LE, karena string pool `AndroidManifest.xml` biner memakai UTF-16):

| Nama rahasia | Asal | Di dalam APK? |
|---|---|---|
| `SMARTBILLER_STORE_PASSWORD` | local.properties | **tidak** ✔ |
| `SMARTBILLER_KEY_PASSWORD` | local.properties | **tidak** ✔ |
| `SMARTBILLER_STORE_FILE` | local.properties | **tidak** ✔ |
| `SMARTBILLER_KEY_ALIAS` | local.properties | **tidak** ✔ |
| `sdk.dir` | local.properties | **tidak** ✔ |
| `SUPABASE_DB_URL` / `DATABASE_URL` | (tidak ada di berkas build) | tidak ada pola URL DB berpassword |
| `SUPABASE_SERVICE_ROLE_KEY` | (tidak ada di berkas build) | tidak ada |

Yang juga tidak ditemukan: blok private key PEM, kunci AWS/GitHub/Slack/Stripe/OpenAI/Anthropic, literal `service_role`, JWT berperan `service_role`, berkas keystore/`.pem`/`credentials.json` di dalam paket, dan `mapping.txt`.

Dua bukti yang membuat klaim ini kuat, bukan sekadar "tidak ketemu":

1. **Tidak ada jalur kode ke kunci privileged.** Satu-satunya literal nama variabel sensitif di dalam `classes.dex` adalah `SUPABASE_URL` dan `ANON_KEY`. Tidak ada `SERVICE_ROLE`, `SERVICE_KEY`, `DB_URL`, `SECRET_KEY`, atau `CONNECTION_STRING` sama sekali — jadi paket ini tidak punya cara membaca kunci privileged, bahkan bila nanti disediakan.
2. **Kontrol positif membuktikan alat ini memang menangkap.** Paket buatan berisi kredensial sengaja ditanamkan (password keystore **nyata** dari `local.properties`, JWT `role=service_role`, `AKIA…EXAMPLE`, berkas `smartbiller.jks`) → alat keluar `EXIT=1` dengan 6 temuan kritikal, termasuk dua password nyata tersebut dan JWT privileged. Bukti: [evidence/apk21_audit_positive_control.txt](evidence/apk21_audit_positive_control.txt). Tanpa langkah ini, "0 temuan" hanya berarti "tidak tahu cara mencari".

---

## 2. Kelas risiko: TINGGI — provider App Check debug terkirim di rilis

**Temuan.** `com.google.firebase.appcheck.debug` ikut masuk ke APK produksi dan terdaftar otomatis sebagai Firebase Component:

- `AndroidManifest.xml` memuat `com.google.firebase.components:com.google.firebase.appcheck.debug.FirebaseAppCheckDebugRegistrar` beserta `…appcheck.recaptcha…`, `…appcheck.FirebaseAppCheckKtxRegistrar`, `…appcheck.FirebaseAppCheckRegistrar`.
- Nama registrar itu juga ada di `classes.dex`, dan **`app/build/outputs/mapping/release/mapping.txt` membuktikan** metodenya selamat sampai dex rilis: `com.google.firebase.appcheck.debug.internal.DebugAppCheckProvider.getConsoleUrl()` dan `logDebugSecret()`.

**Sebab.** [`app/build.gradle.kts:236`](app/build.gradle.kts#L236) memakai `implementation(libs.firebase.appcheck.debug)` — bukan `debugImplementation`, sehingga artefak debug ikut ke varian release.

**Dampak yang wajar diklaim.** Aplikasi **tidak pernah** memasang provider App Check (`grep -rn "AppCheck" app/src` → kosong; tidak ada di `main`, `test`, maupun `androidTest`). Jadi hari ini App Check tidak aktif dan tidak ada token yang dipakai; ini bukan kebocoran kredensial. Risikonya bersifat bersiap: bila App Check kelak diaktifkan dan ditegakkan di sisi server, paket rilis yang masih membawa provider debug memberi jalur bagi klien yang dimodifikasi untuk memakai token debug. Kelas ini bukan "kebocoran" melainkan permukaan serangan yang tidak perlu ada di produksi.

**Bukan regresi v2.1.** Registrar yang sama sudah ada di v1.0 — lihat [evidence/apk21_release_comparison.txt](evidence/apk21_release_comparison.txt).

**Perbaikan yang disarankan (belum diterapkan, satu baris):** ubah menjadi `debugImplementation(libs.firebase.appcheck.debug)`, lalu bangun ulang dan pastikan registrar hilang dari manifest rilis. Sekaligus menghapus bobot mati dari APK.

---

## 3. Kelas risiko: SEDANG — API key Maps terbundel dalam bentuk terbaca

**Fakta.** `AndroidManifest.xml` di dalam APK memuat kunci Google Maps (`AIza…`, 39 karakter, sidik jari `fp=80484b73`) sebagai teks biasa. Nilainya identik dengan `MAPS_API_KEY` di `local.properties` dan `secrets.properties` — jadi jalur injeksi placeholder `manifestPlaceholders["MAPS_API_KEY"]` memang bekerja, bukan tertimpa nilai lain.

**Kenapa kelas sedang, bukan kritis.** Kunci Maps di aplikasi Android selalu bisa diekstrak dari APK mana pun; yang melindunginya bukan kerahasiaan, melainkan pembatasan aplikasi (nama paket + sidik jari SHA-1) di Google Cloud Console. Karena itu pertanyaan sebenarnya bukan "apakah bocor" tetapi "apakah terbatas".

**Belum terverifikasi — dan saya tidak akan mengklaim sebaliknya.** Probe satu kali ke Google Geocoding API dari mesin ini dijawab `REQUEST_DENIED: This API is not activated on your API project`, yaitu blokir pada level *enablement API*, dievaluasi sebelum pembatasan carrier — sehingga tidak membuktikan ada atau tidaknya pembatasan. [evidence/apk21_maps_key_restriction.txt](evidence/apk21_maps_key_restriction.txt). Yang bisa saya katakan: kunci dikenali sebagai kunci sah, dan tidak ada pesan penolakan pembatasan pada respons itu. Konfirmasi akhir ada di konsol (APIs & Services → Credentials): pastikan pembatasan **Android apps** dengan paket `id.bmax.smdk` + SHA-1 sertifikat rilis aktif, dan API yang benar-benar dipakai saja yang diizinkan.

**Catatan tambahan.** Kunci yang sama dipakai sejak v1.0 (30 Sep) sampai v2.1 (9 Okt) tanpa rotasi. Selama pembatasan aplikasi aktif, berbagi kunci antar rilis adalah praktik normal; bila ternyata tidak terbatas, rotasi perlu.

**Catatan transparansi.** Saat mendekode manifest dengan `aapt2 dump xmltree`, nilai kunci itu tercetak apa adanya di transkrip terminal — kunci ini memang dapat diekstrak siapa pun dari APK, tetapi bila Anda memperlakukannya sebagai rahasia, rotasikan. Laporan ini hanya memakai sidik jari; berkas bukti sudah disunting dan diverifikasi tidak memuat kunci utuh.

**Berkas contoh.** `local.properties.example` memuat nilai `MAPS_API_KEY` sepanjang 39 karakter yang *berbentuk* seperti kunci (`fp=c374e89c`), bukan kunci nyata yang terpakai, tetapi bentuknya tidak bisa dibedakan dari kunci asli hanya dengan mata. Layak diganti placeholder yang jelas.

---

## 4. Kelas risiko: INFORMASI — kunci publik menurut desain

Ini memang harus ada di APK; dicatat agar ekspektasinya terukur, bukan dianggap kebocoran.

| Item | Lokasi | Catatan |
|---|---|---|
| `SUPABASE_URL` (`fp=299794bf`) | `classes.dex` | host proyek Supabase, publik |
| `SUPABASE_ANON_KEY` (`fp=0fcfb73d`) | `classes.dex` | **kunci publishable gaya baru** (`sb_publishable_…`, 46 karakter) — bukan JWT, bukan `sb_secret_`; diverifikasi lewat bentuk, bukan asumsi |
| `MAPS_API_KEY` (`fp=80484b73`) | `AndroidManifest.xml` | lihat §3 |

Karena kuncinya `sb_publishable_`, paparannya tidak berarti apa-apa tanpa RLS yang benar di sisi database — keamanan sebenarnya ada di kebijakan RLS dan RPC, bukan di kerahasiaan kunci ini.

**Tidak ada kebocoran informasi build:** pemindaian 501 berkas untuk jalur pengguna/mesin (`C:\Users\…`, `/Users/…`, `/home/…`) tidak menemukan apa pun. Tidak ada `mapping.txt`, tidak ada berkas sumber, tidak ada `res/raw`. `build-data.properties`, `DebugProbesKt.bin`, dan `*.properties` milik dependensi (play-services, recaptcha, integrity) adalah artefak normal pustaka.

---

## 5. Metode

Dua lapis, supaya tidak bergantung pada satu teknik saja:

1. **Pencarian nilai eksak.** Nilai setiap kredensial dari `.env`, `local.properties`, `secrets.properties`, dan environment dicari sebagai byte di seluruh isi paket, di penyandian UTF-8 **dan** UTF-16LE.
2. **Pola generik.** Seluruh isi paket diekstrak menjadi string printable (termasuk runtun UTF-16LE) lalu dicocokkan ke pola kredensial: private key PEM, `sb_secret_`, `service_role`, JWT, kunci AWS/GitHub/Slack/Stripe/Anthropic/OpenAI, URL koneksi DB berpassword, kunci Google.

**Aturan redaksi yang dipakai.** Yang tidak pernah ditulis — baik ke layar maupun ke berkas bukti — adalah **nilai kredensial**: kunci API, token, kata sandi, dan URL yang memuat kata sandi. Yang boleh muncul adalah identifier yang publik dan dikirim setiap klien dalam bentuk terbuka: URL proyek Supabase, nama paket, host, sidik jari, dan panjang nilai. Sidik jari (8 karakter pertama sha256) hanya bermakna sebagai pembanding antar-pemeriksaan, bukan untuk direkonstruksi.

Karena berkas bukti ikut masuk repo, aturan itu ditegakkan oleh gerbang terpisah: [`scripts/check_evidence_clean.mjs`](scripts/check_evidence_clean.mjs) membandingkan berkas bukti dengan nilai sebenarnya di `.env`/`local.properties` dan gagal (`EXIT=1`) bila ada yang bocor. Status sekarang: 7 berkas, 0 bermasalah.

**Kesalahan yang ditemukan dan diperbaiki di alat ini saat audit berlangsung** — dicatat karena keduanya sempat menghasilkan kesimpulan salah:

- **Negatif palsu pada layer 1.** Versi pertama hanya menghitung kemunculan UTF-8, sehingga `MAPS_API_KEY` dilaporkan "TIDAK ADA" padahal ada di manifest (UTF-16). Sebuah alat audit yang bilang "aman" untuk kredensial yang benar-benar ada lebih buruk daripada tidak ada alat. Kini kedua penyandian dihitung.
- **Berkas keystore tidak dihitung kritikal**, dan ringkasan mencampur kategori sehingga satu kredensial bisa terbaca berkali-kali. Kini keystore/private key di dalam paket otomatis kritikal, dan ringkasan dirinci per jenis.
- **Berkas JSON bukti menyimpan sampel kunci Maps dan URL Supabase apa adanya.** Gerbang higienitas di atas yang menangkapnya. Kini sampel untuk pola berkredensial diganti sidik jari + panjang, dan lulus pemeriksaan.

Setelah redaksi ditambahkan, kontrol positif **tetap** keluar `EXIT=1`, jadi kemampuan deteksinya tidak ikut melemah.

---

## 6. Keterbatasan yang jujur

- **Pembatasan kunci Maps belum terverifikasi** (butuh konsol Google Cloud; probe API tidak konklusif, §3).
- **Verifikasi git tidak bisa dilakukan**: workspace ini tidak punya direktori `.git` (`fatal: not a git repository`), jadi klaim "berkas rahasia tidak dilacak git" **tidak** bisa saya buktikan di sini. Yang bisa dibaca: `.gitignore` sudah memuat `local.properties`, `.env`, `secrets.properties`, `*.jks`, `*.keystore`.
- **Belum dijalankan di perangkat**: temuan App Check dibuktikan pada isi paket dan mapping R8, bukan dengan menyerang klien asli.
- Audit ini memeriksa **isi paket**, bukan perilaku runtime aplikasi (mis. apa yang dicatat ke logcat atau dikirim ke server saat berjalan).

---

## 7. Cara menjalankan ulang

```bash
# audit paket: keluar 0 bila bersih, 1 bila ada temuan kritikal
node scripts/audit_apk_secrets.mjs dist/id.bmax.smdk-v2.1-20261009.apk --json evidence/apk21_secret_audit.json

# kontrol positif (harus keluar 1): menanam kredensial privileged ke paket buatan
node /tmp/make_control.mjs && node scripts/audit_apk_secrets.mjs "$TEMP/apkctrl.apk"

# gerbang higienitas: berkas bukti tidak boleh memuat nilai kredensial (harus keluar 0)
node scripts/check_evidence_clean.mjs
```

Bukti audit ini: [evidence/apk21_secret_audit.txt](evidence/apk21_secret_audit.txt) (laporan penuh), [evidence/apk21_secret_audit.json](evidence/apk21_secret_audit.json) (hasil terstruktur), [evidence/apk21_manifest_appcheck.txt](evidence/apk21_manifest_appcheck.txt) (entri App Check di manifest, disunting), [evidence/apk21_audit_positive_control.txt](evidence/apk21_audit_positive_control.txt), [evidence/apk21_release_comparison.txt](evidence/apk21_release_comparison.txt), [evidence/apk21_maps_key_restriction.txt](evidence/apk21_maps_key_restriction.txt).
