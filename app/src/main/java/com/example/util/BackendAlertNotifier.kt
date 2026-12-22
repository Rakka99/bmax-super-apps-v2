package com.example.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.example.R

/**
 * Notifikasi lokal untuk gangguan jalur data utama/backend yang terdeteksi diagnostik
 * (watchdog keep-online), supaya petugas tahu tanpa harus membuka aplikasi.
 *
 * Tidak ada tabel/kolom/endpoint baru: pemicunya murni hasil pemeriksaan read-only yang
 * sudah ada. Satu notifikasi gangguan tunggal (id stabil) sehingga kondisi terbaru selalu
 * menimpa yang lama, dan dicabut otomatis saat ping backend kembali sehat.
 */
object BackendAlertNotifier {

    const val CHANNEL_ID = "bmax_backend_alert"
    const val NOTIFICATION_ID = 0x0BACE /* "BACKACE" — id stabil gangguan backend */

    /** Extra pada PendingIntent: ketukan notifikasi harus membuka Sinkronisasi Data. */
    const val EXTRA_OPEN_SYNC = "extra_open_sync"

    /** Extra periode tagihan (yyyyMM) saat notifikasi diterbitkan — dipakai panel diagnostik. */
    const val EXTRA_PERIOD = "extra_period"
    private const val REQUEST_CODE = 47822

    private const val CHANNEL_NAME = "Gangguan Backend"
    private const val CHANNEL_DESC = "Pemberitahuan saat jalur data utama atau backend tidak dapat dijangkau"

    /** Membuat channel notifikasi (idempoten). Dipanggil saat sesi diterapkan & sebelum kirim. */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = CHANNEL_DESC
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    /** Benar bila notifikasi boleh dikirim (izin POST_NOTIFICATIONS di API 33+). */
    fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** Jalur yang gagal, diringkas jadi satu baris: "KPI periode aktif, Riwayat status". */
    internal fun failedLine(fields: List<String>): String =
        fields.take(3).joinToString(", ").ifBlank { "Jalur data utama" }

    /**
     * Intent ketukan notifikasi: membuka aplikasi lalu langsung ke halaman Sinkronisasi Data
     * (panel diagnostik lengkap). Target dikirim sebagai extra dan ditangkap MainActivity;
     * null dengan aman berarti ketukan hanya membuka aplikasi seperti biasa.
     */
    internal fun contentIntent(context: Context, period: String = ""): PendingIntent? = try {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            putExtra(EXTRA_OPEN_SYNC, true)
            if (!period.isBlank()) putExtra(EXTRA_PERIOD, period)
        } ?: return null
        PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    } catch (e: Exception) {
        null
    }

    /** Membangun notifikasi gangguan (dipisahkan agar mudah diuji). */
    internal fun buildNotification(
        context: Context,
        title: String,
        body: String,
        period: String = ""
    ): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        return builder
            .setContentIntent(contentIntent(context, period))
            .setSmallIcon(R.drawable.ic_pln_logo_vector)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setCategory(Notification.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setOngoing(false)
            .build()
    }

    /**
     * Menerbitkan notifikasi gangguan. Mengembalikan true bila benar-benar dikirim.
     * Gagal izin/SecurityException tidak pernah melempar — jalur data tidak boleh terganggu.
     */
    fun notifyFailure(
        context: Context,
        title: String,
        failedFields: List<String>,
        body: String,
        period: String = ""
    ): Boolean {
        if (!hasPermission(context)) return false
        ensureChannel(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        val text = buildString {
            append(body.trim().ifBlank { "Jalur data utama gagal dibaca dari server." })
            val line = failedLine(failedFields)
            if (line.isNotBlank()) append("\nJalur: ").append(line)
        }
        return try {
            // Periode ikut di-PendingIntent supaya ketukan membuka panel dengan periode yang sama
            // dengan yang diperiksa notifikasi ini.
            manager.notify(
                NOTIFICATION_ID,
                buildNotification(context, title, text, period)
            )
            true
        } catch (e: SecurityException) {
            false
        }
    }

    /** Mencabut notifikasi gangguan (dipanggil saat ping backend/diagnostik kembali sehat). */
    fun clear(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        try {
            manager.cancel(NOTIFICATION_ID)
        } catch (e: Exception) {
            // Pembatalan notifikasi tidak boleh memengaruhi jalur data.
        }
    }
}
