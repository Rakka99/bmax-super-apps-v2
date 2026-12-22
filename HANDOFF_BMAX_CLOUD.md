# HANDOFF — Bmax Super Apps (untuk thread baru / Freebuff Cloud)

Workspace asli di PC: `C:\Users\Administrator\Documents\antigravity\mysterious-rutherford\Bmax Super Apps V2`
Projek Android Kotlin/Jetpack Compose, OS build di PC: Windows (Git Bash).

## Catatan penting: DDTN SUDAH TIDAK DIPAKAI
Integrasi DDTN sudah dihentikan. JANGAN mengerjakan, memperbaiki, atau mengetes apa pun
yang berkaitan dengan DDTN (Edge Function `ddtn-pln-sync`, `DdtnPlnRepository.kt`,
`SyncScreen` sinkronisasi DDTN, IDPEL pilot, tabel `sync_jobs`, dan lainnya).
File-file laporan DDTN (`DDTN_INTEGRATION.md`, `DDTN_INTEGRATION_REPORT.md`,
`DDTN_PILOT_FIX_REPORT.md`) sudah dihapus dari root project. Referensi lain ke DDTN
yang mungkin muncul di dokumen lama yang tersisa (mis. `AUDIT_LATEST_SOURCE.md`,
`BUILD_READY.md`, phase report) harus diabaikan juga.

## Integritas aplikasi (senantiasa berlaku)
- Package name & applicationId: `id.bmax.app` — jangan diubah.
- Jangan mengubah struktur database Supabase, migration, tabel, kolom, RPC, dan RLS.
- Jangan menghapus fitur existing; jangan mengganti navigation atau architecture;
  jangan melakukan refactor besar-besaran.
- Role existing (ADMIN / SUPERVISOR / BILLER) memakai resolver server-side
  (`get_current_user_context`), bukan `app_metadata`.
- Jangan menaruh credential rahasia di source Android (API key, service role key, token hardcoded).

## Tugas lanjutan
Tugas DDTN sudah dihapus (lihat catatan di atas). Task aktif berikutnya ditentukan
oleh permintaan user di thread baru — mulai dari sana, bukan dari riwayat lanjutan sebelumnya.

## Jika dibutuhkan: build & QA APK (prosedur standar)
1. Pre-check: root project, gradlew executable, Java, Android SDK, adb, compileSdk/minSdk/targetSdk,
   BuildConfig env (Supabase URL + publishable key dari konfig build yang benar).
2. `./gradlew clean :app:assembleDebug`.
3. Validasi APK di `app/build/outputs/apk/debug/` (path, size, package = id.bmax.app;
   `apksigner verify --verbose <APK>` bila tersedia).
4. `adb devices` — harus status `device` (unauthorized jangan dibypass; minta izin USB debugging).
5. `adb install -r "<APK>"` — tunggu output `Success`; jangan uninstall existing.
   - `INSTALL_FAILED_UPDATE_INCOMPATIBLE` → laporkan dulu, jangan langsung uninstall.
6. `adb shell pm list packages | grep id.bmax.app`, lalu launch:
   `adb shell monkey -p id.bmax.app 1` (jangan mengarang nama Activity).
7. `adb logcat -c`, launch, `adb logcat -d` — cek FATAL EXCEPTION / AndroidRuntime /
   SecurityException / Compose errors. Jangan membocorkan credential dari log.
8. Regression check: Login, Dashboard, Pelanggan, Monitoring, Tagihan, Pengaturan, PDIL,
   Field Visit, Profile, Admin Panel tetap dapat dibuka.
9. Laporan akhir: build status, APK path + size, ADB status, install/launch dengan bukti
   `Success`, security check, regression check. Jangan mengklaim sesuatu yang belum
   benar-benar diuji. Bila device tidak terdeteksi: laporkan apa adanya.
