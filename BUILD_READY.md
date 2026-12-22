> Historical certification note: this document records an earlier SDK baseline. The current source uses compileSdk/targetSdk 37.

# BMAX Super Apps — Build Ready (Phase 29)

This package is prepared for the final Android Studio build gate.

## Configuration
- Kotlin 2.2.10
- Android Gradle Plugin 9.1.1
- Gradle 9.3.1 (wrapper properties)
- compileSdk 36.1 / targetSdk 36 / minSdk 26
- Java/Kotlin JVM target: 17
- Release: R8 + resource shrinking
- Cleartext HTTP disabled
- Android backup disabled
- Supabase privileged RPCs are authenticated-only

## Before build
1. Install Android Studio with Android SDK 36.
2. Use JDK 17+ (JDK 21 is also acceptable for AGP 9.1.1).
3. Copy `.env.example` to `.env` and provide the Supabase URL, Supabase anon/publishable key, and Maps key.
4. Do not put a Supabase service-role/secret key in the Android project.
5. For release signing, set `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD`, and ensure the configured `keyAlias` exists.

## Build commands
- Debug: `./gradlew :app:assembleDebug`
- Release APK: `./gradlew :app:assembleRelease`
- Release AAB: `./gradlew :app:bundleRelease`

The repository does not bundle a Gradle wrapper JAR because the build environment used to package this archive cannot fetch binary Gradle distribution assets. Android Studio can import the project and use the configured Gradle version; if command-line wrapper execution is required, regenerate the wrapper with Gradle 9.3.1.

## Rilis satu perintah

`scripts/release.sh` menjalankan seluruh rangkaian rilis: naikkan versi, bangun APK rilis,
verifikasi artefak, publikasikan ke `dist/` dengan checksum, tulis catatan rilis, lalu audit
kredensial paket.

```bash
scripts/release.sh --version 2.2                      # versionCode naik otomatis (+1)
scripts/release.sh --version 2.2 --code 4 --notes "Perbaikan Stand Meter"
scripts/release.sh --version 2.2 --notes-file CHANGELOG_RILIS.md
scripts/release.sh --version 2.2 --dry-run            # pra-pemeriksaan + rencana saja
scripts/release.sh --version 2.1 --skip-build         # publikasikan APK yang sudah dibangun
scripts/release.sh --help                             # seluruh opsi
```

Yang dijaga:

- **Gagal cepat pada kredensial kurang.** Sekurang-kurangnya `SMARTBILLER_STORE_FILE`,
  `SMARTBILLER_STORE_PASSWORD`, `SMARTBILLER_KEY_PASSWORD`, `SUPABASE_URL`, dan
  `SUPABASE_ANON_KEY` harus lengkap sebelum build dimulai — kegagalan muncul dalam detik,
  bukan setelah R8 puluhan menit. Keystore juga dibuka sekali dengan `keytool` sehingga
  password salah tertangkap di awal. Kunci yang terlihat `service_role`/`sb_secret_` ditolak.
- **Tanda tangan tidak berubah tanpa disengaja.** Sertifikat keystore dibandingkan dengan rilis
  terakhir di `dist/`; bila berbeda, rilis dihentikan agar update di atas pemasangan lama tidak
  diam-diam rusak (lewati dengan `--allow-new-signer` bila rotasi memang disengaja).
- **Versi tidak tertinggal separuh jalan.** Versi dinaikkan di `app/build.gradle.kts`; bila build
  gagal, perubahan itu dikembalikan otomatis.
- **Artefak yang sudah terbit tidak ditimpa.** Bila berkas tujuan sudah ada dengan isi berbeda,
  rilis ditolak (`--overwrite` untuk kasus yang disengaja).
- **Setiap rilis diaudit.** Paket yang baru dipublikasikan diperiksa
  (`scripts/audit_apk_secrets.mjs`); temuan kritikal membuat rilis keluar dengan status bukan nol.

Status keluar: `0` rilis selesai, `1` verifikasi artefak gagal, `2` pra-pemeriksaan/build gagal,
`3` ditolak (artefak sudah ada, atau tidak ada yang perlu diubah).

## Database
The Supabase migrations through Phase 28 are included. Production reconciliation must still be executed from an authenticated ADMIN/SUPERVISOR session; an admin SQL editor session without `auth.uid()` must not be used as proof of zero orphan billing.
