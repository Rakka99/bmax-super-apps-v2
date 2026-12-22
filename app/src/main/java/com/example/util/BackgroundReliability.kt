package com.example.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log

/**
 * KEANDALAN LATAR BELAKANG (background reliability).
 * =================================================
 *
 * Dipakai jalur notifikasi gangguan backend supaya aplikasi tetap terpantau di latar belakang
 * TANPA memunculkan notifikasi palsu.
 *
 * Dua kondisi yang membuat kegagalan ping TIDAK bisa disimpulkan sebagai backend mati:
 *  1. Perangkat sedang tertidur (Doze / `isDeviceIdleMode`) — sistem membekukan jaringan seluruh
 *     aplikasi, jadi tidak ada respons bukan berarti server bermasalah.
 *  2. Aplikasi sedang di LATAR BELAKANG — pemantauan tetap berjalan lewat layanan foreground,
 *     tetapi notifikasi gangguan tidak lagi diterbitkan berulang di luar layar; banner di
 *     dashboard (yang hanya terlihat saat aplikasi dibuka) tetap menjelaskan keadaan sebenarnya.
 *
 * Kegagalan pada dua kondisi di atas tetap dihitung dan tetap ditampilkan sebagai banner di
 * dashboard. Notifikasi hanya diterbitkan saat aplikasi sedang dibuka, sehingga petugas tidak
 * diterpa "backend terputus" berulang setiap beberapa menit di latar belakang.
 *
 * Penentuannya murni ([shouldSuppressOutageAlert]) supaya bisa diuji tanpa Android; pembungkus
 * [shouldSuppressOutageAlert] hanya membaca keadaan perangkat lewat PowerManager.
 */
object BackgroundReliability {

    private const val PREFS = "bmax_background_prefs"
    private const val KEY_EXEMPTION_ASKED = "battery_exemption_asked"
    private const val TAG = "BMAX-BACKGROUND"

    /** Keadaan aplikasi di layar (diisi MainActivity lewat onResume/onPause). */
    @Volatile
    private var appInForeground: Boolean = false

    fun setAppInForeground(value: Boolean) {
        appInForeground = value
    }

    fun isAppInForeground(): Boolean = appInForeground

    /** True bila perangkat sedang dalam mode tertidur (Doze) — jaringan dibekukan sistem. */
    fun isDeviceIdle(context: Context): Boolean {
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching { power.isDeviceIdleMode }.getOrDefault(false)
    }

    /**
     * True bila aplikasi sudah dikecualikan dari optimasi baterai. Bila status tidak dapat
     * dibaca, anggap SUDAH dikecualikan supaya notifikasi gangguan nyata tidak ikut tertahan.
     */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return runCatching { power.isIgnoringBatteryOptimizations(context.packageName) }
            .getOrDefault(true)
    }

    /**
     * Keputusan murni: apakah kegagalan ping saat ini tidak layak dinotifikasi?
     *
     * Notifikasi hanya untuk aplikasi yang sedang DIBUKA (pasif di latar belakang cukup dengan
     * banner dashboard), dan ditahan juga saat perangkat tertidur. Di luar dua kondisi itu
     * (aplikasi di layar, perangkat aktif) kegagalan backend tetap diberitahukan.
     */
    fun shouldSuppressOutageAlert(deviceIdle: Boolean, appInForeground: Boolean): Boolean =
        deviceIdle || !appInForeground

    /** Keputusan di atas dibaca langsung dari keadaan perangkat. */
    fun shouldSuppressOutageAlert(context: Context): Boolean = shouldSuppressOutageAlert(
        deviceIdle = isDeviceIdle(context),
        appInForeground = appInForeground
    )

    /**
     * Meminta pengecualian optimasi baterai (dialog sistem "Tanpa batas") SATU KALI per
     * pemasangan. Tanpa pengecualian ini, Doze menangguhkan jaringan aplikasi sehingga pemantauan
     * inquiry di latar belakang berhenti sesaat dan status pembayaran baru bisa tertunda.
     *
     * Aman dipanggil berulang: dilewati bila sudah dikecualikan, pernah ditanyakan, atau bila
     * perangkat/OS tidak menyediakan dialognya.
     */
    fun requestBatteryOptimizationExemptionOnce(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        if (isIgnoringBatteryOptimizations(context)) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_EXEMPTION_ASKED, false)) return
        prefs.edit().putBoolean(KEY_EXEMPTION_ASKED, true).apply()
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure { Log.w(TAG, "dialog pengecualian baterai tidak tersedia") }
    }
}
