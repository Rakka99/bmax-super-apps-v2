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
 * Notifikasi Android untuk pesan BROADCAST dari backoffice.
 *
 * Berbeda dari [LunasStatusNotifier] yang menimpa notifikasi per pelanggan, broadcast adalah
 * pesan satu kali: id notifikasi deterministik dari id baris `user_notifications` sehingga
 * event Realtime dan fallback polling tidak pernah menampilkan notifikasi ganda. Ketukan
 * membawa id broadcast + id notifikasi untuk deep link ke inbox.
 */
object BroadcastNotifier {

    /** Channel id baru supaya IMPORTANCE_HIGH berlaku sejak pembuatan pertama. */
    const val CHANNEL_ID = "bmax_broadcast_v1"

    /** Extra pada PendingIntent: ketukan membuka inbox broadcast. */
    const val EXTRA_OPEN_BROADCAST = "extra_open_broadcast"
    const val EXTRA_BROADCAST_ID = "extra_broadcast_id"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"

    private const val CHANNEL_NAME = "Broadcast BMAX"
    private const val CHANNEL_DESC = "Pesan resmi dari admin atau supervisor untuk biller"

    /** Jendela anti-duplikat pengiriman notifikasi yang sama (Realtime + fallback polling). */
    private const val DEDUP_WINDOW_MS = 10 * 60_000L

    private val recentKeys = java.util.LinkedHashMap<String, Long>()

    @Synchronized
    private fun firstSend(key: String): Boolean {
        val now = System.currentTimeMillis()
        val iterator = recentKeys.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value >= DEDUP_WINDOW_MS) iterator.remove()
        }
        val previous = recentKeys[key]
        if (previous != null && now - previous < DEDUP_WINDOW_MS) return false
        recentKeys[key] = now
        if (recentKeys.size > 64) {
            val first = recentKeys.keys.iterator()
            if (first.hasNext()) {
                first.next()
                first.remove()
            }
        }
        return true
    }

    /**
     * Membuat channel broadcast (idempoten). IMPORTANCE_HIGH = heads-up + suara + getar;
     * channel yang sudah ada tidak diubah agar preferensi pengguna di setelan Android tetap
     * dihormati.
     */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = CHANNEL_DESC
            setShowBadge(true)
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 220L, 120L, 220L)
            val soundUri = android.provider.Settings.System.DEFAULT_NOTIFICATION_URI
            if (soundUri != null) {
                setSound(
                    soundUri,
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            }
        }
        manager.createNotificationChannel(channel)
    }

    /** Benar bila notifikasi boleh dikirim (izin POST_NOTIFICATIONS di API 33+). */
    fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    /**
     * Intent ketukan notifikasi: membuka aplikasi lalu inbox broadcast. Target dikirim sebagai
     * extra dan ditangkap MainActivity (cold start maupun onNewIntent).
     */
    internal fun contentIntent(
        context: Context,
        broadcastId: String,
        notificationId: String
    ): PendingIntent? = try {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            putExtra(EXTRA_OPEN_BROADCAST, true)
            putExtra(EXTRA_BROADCAST_ID, broadcastId)
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
        } ?: return null
        PendingIntent.getActivity(
            context,
            notificationIdFor(notificationId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    } catch (e: Exception) {
        null
    }

    /** Membangun notifikasi broadcast (dipisahkan agar mudah diuji). */
    internal fun buildNotification(
        context: Context,
        broadcastId: String,
        notificationId: String,
        title: String,
        message: String
    ): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
                .setPriority(Notification.PRIORITY_HIGH)
                .setDefaults(Notification.DEFAULT_ALL)
        }
        return builder
            .setContentIntent(contentIntent(context, broadcastId, notificationId))
            .setSmallIcon(R.drawable.ic_pln_logo_vector)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .build()
    }

    /**
     * Menerbitkan notifikasi broadcast. Mengembalikan true bila benar-benar dikirim.
     * Izin ditolak / kegagalan sistem tidak pernah melempar ke jalur data.
     */
    fun notifyBroadcast(
        context: Context,
        notificationId: String,
        broadcastId: String,
        title: String,
        message: String
    ): Boolean {
        val id = notificationId.trim()
        if (id.isBlank()) return false
        if (!hasPermission(context)) return false
        if (!firstSend("broadcast:$id")) return false
        ensureChannel(context)
        val manager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false

        val safeTitle = title.trim().ifBlank { "Broadcast" }
        val safeMessage = message.trim().ifBlank { "Pesan baru dari backoffice." }
        return try {
            manager.notify(
                notificationIdFor(id),
                buildNotification(
                    context = context,
                    broadcastId = broadcastId.trim(),
                    notificationId = id,
                    title = safeTitle,
                    message = safeMessage
                )
            )
            true
        } catch (e: SecurityException) {
            false
        }
    }

    /** Id notifikasi deterministik dari id baris `user_notifications`. */
    internal fun notificationIdFor(notificationId: String): Int =
        ("bmax-broadcast-" + notificationId.trim().lowercase())
            .hashCode() and 0x0FFFFFFF

    /** Untuk pengujian: kosongkan riwayat kunci notifikasi. */
    internal fun resetDedupForTest() = recentKeys.clear()

    /** Untuk pengujian: kirim-kunci langsung (tanpa izin/NotificationManager). */
    internal fun firstSendForTest(key: String): Boolean = firstSend(key)
}
