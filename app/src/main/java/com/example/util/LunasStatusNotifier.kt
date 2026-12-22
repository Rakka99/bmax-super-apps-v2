package com.example.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.example.R

/**
 * Push notifikasi lokal untuk hasil inquiry status pembayaran REAL TIME (status LUNAS).
 *
 * Notifikasi dibangkitkan dari jalur Realtime `public.billings` yang sudah ada: tidak ada
 * tabel, kolom, endpoint, atau penulisan database baru. Satu notifikasi per pelanggan
 * (id notifikasi diturunkan dari ID pelanggan) sehingga status terbaru menggantikan yang lama.
 */
object LunasStatusNotifier {

    /**
     * Id channel v13: id BARU (bukan "bmax_status_lunas" lama) supaya IMPORTANCE_HIGH
     * benar-benar berlaku. Android (dan beberapa OEM seperti ColorOS) tidak menerapkan
     * kenaikan importance pada channel yang sudah pernah dibuat — channel id baru
     * menjamin suara + getar + badge sejak pertama kali dibuat.
     */
    const val CHANNEL_ID = "bmax_realtime_lunas_v4"
    /** Channel senyap saat aplikasi sedang terbuka: notifikasi tetap ada, tanpa heads-up. */
    private const val QUIET_CHANNEL_ID = "bmax_realtime_lunas_quiet_v1"
    // v1 tanpa URI suara; v2 URI default konkret bisa dinolkan; v3 URI konkrit dinolkan
    // OEM saat pembuatan (kasus terverifikasi). v4 memakai URI lazy settings + feedback
    // manual di perangkat yang menolak konfigurasi channel.
    private const val LEGACY_CHANNEL_ID = "bmax_realtime_lunas"
    private const val LEGACY_CHANNEL_ID_V2 = "bmax_realtime_lunas_v2"
    private const val LEGACY_CHANNEL_ID_V3 = "bmax_realtime_lunas_v3"
    private const val CHANNEL_NAME = "BMAX Realtime — Tagihan Lunas"
    private const val CHANNEL_DESC = "Pemberitahuan saat tagihan pelanggan berubah menjadi LUNAS"

    /** Jendela anti-duplikat: event beruntun untuk pelanggan/entity yang sama tidak diulang. */
    private const val DEDUP_WINDOW_MS = 60_000L

    /** Kunci notifikasi yang baru dikirim (semantik: idpel/entity + periode + jenis). */
    private val recentKeys = java.util.LinkedHashMap<String, Long>()

    /** Benar bila kunci ini belum pernah dikirim dalam jendela anti-duplikat. */
    @Synchronized
    private fun firstSend(key: String): Boolean {
        val now = System.currentTimeMillis()
        val it = recentKeys.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value >= DEDUP_WINDOW_MS) it.remove()
        }
        val prev = recentKeys[key]
        if (prev != null && now - prev < DEDUP_WINDOW_MS) return false
        recentKeys[key] = now
        if (recentKeys.size > 64) {
            val first = recentKeys.keys.iterator()
            if (first.hasNext()) { first.next(); first.remove() }
        }
        return true
    }

    /**
     * Membuat channel notifikasi (idempoten). Dipanggil saat aplikasi menerapkan sesi dan
     * sebelum mengirim notifikasi sehingga channel selalu ada di perangkat API 26+.
     *
     * IMPORTANCE_HIGH (suara + getar + badge) sesuai kebutuhan operasional: notifikasi
     * LUNAS tidak boleh tenggelam. Karena Android tidak menerapkan kenaikan importance pada
     * channel yang sudah pernah dibuat, channel memakai ID BARU [CHANNEL_ID] sehingga
     * IMPORTANCE_HIGH berlaku sejak pembuatan pertama di setiap perangkat.
     */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        // Channel lama (v1–v3) dihapus agar tidak menumpuk di daftar channel perangkat.
        runCatching {
            if (manager.getNotificationChannel(LEGACY_CHANNEL_ID) != null) {
                manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
            }
            if (manager.getNotificationChannel(LEGACY_CHANNEL_ID_V2) != null) {
                manager.deleteNotificationChannel(LEGACY_CHANNEL_ID_V2)
            }
            if (manager.getNotificationChannel(LEGACY_CHANNEL_ID_V3) != null) {
                manager.deleteNotificationChannel(LEGACY_CHANNEL_ID_V3)
            }
        }
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = CHANNEL_DESC
                setShowBadge(true)
                enableVibration(true)
                // SUARA EKSPLISIT + JAMINAN: default sistem bisa null (suara notifikasi
                // sistem perangkat = silent) — bila null, ambil suara notifikasi PERTAMA
                // yang tersedia di perangkat; bila perangkat tidak punya suara sama sekali,
                // pakai aset bawaan aplikasi (res/raw/lunas_alert.wav) sehingga SELALU bunyi.
                val soundUri = resolveNotificationSound(context)
                android.util.Log.i("BMAX-LUNAS", "channel $CHANNEL_ID dibuat; sound=$soundUri")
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
        // In-app bubble/heads-up tidak boleh menutupi layar Admin. Saat aplikasi terlihat,
        // notifikasi LUNAS tetap dicatat di shade tetapi memakai channel LOW tanpa bunyi/getar.
        if (manager.getNotificationChannel(QUIET_CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    QUIET_CHANNEL_ID,
                    "BMAX LUNAS (saat aplikasi terbuka)",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Hasil LUNAS saat aplikasi sedang digunakan; tanpa heads-up."
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                }
            )
        }
    }

    /**
     * URI suara notifikasi dengan rantai cadangan: (1) default sistem perangkat,
     * (2) suara notifikasi pertama yang terdaftar di perangkat, (3) aset bawaan
     * aplikasi `res/raw/lunas_alert.wav`. Mengembalikan null hanya bila semua gagal
     * (maka notifikasi tetap tampil tanpa suara — tidak pernah mengganggu jalur data).
     */
    private fun resolveNotificationSound(context: Context): android.net.Uri? {
        // (1) URI LAZY SETELAN SISTEM (content://settings/system/notification_sound):
        // selalu tersimpan di channel (terbukti: channel bmax_inquiry_service) dan
        // di-resolve sistem saat pemutaran ke suara notifikasi sistem terkini.
        runCatching {
            return android.provider.Settings.System.DEFAULT_NOTIFICATION_URI
        }
        // (2) URI default konkret dari setelan perangkat.
        runCatching {
            android.media.RingtoneManager.getActualDefaultRingtoneUri(
                context, android.media.RingtoneManager.TYPE_NOTIFICATION
            )?.let { return it }
        }
        // (2) enumerasi suara notifikasi perangkat — pilih yang pertama yang valid.
        runCatching {
            val rm = android.media.RingtoneManager(context)
            rm.setType(android.media.RingtoneManager.TYPE_NOTIFICATION)
            val cursor = rm.cursor
            if (cursor != null && cursor.moveToFirst()) {
                val uri = rm.getRingtoneUri(0)
                if (uri != null) return uri
            }
        }
        // (3) aset bawaan aplikasi (selalu ada di APK).
        return runCatching {
            android.net.Uri.parse(
                "android.resource://${context.packageName}/raw/lunas_alert"
            )
        }.getOrNull()
    }

    /** Benar bila notifikasi boleh dikirim (izin POST_NOTIFICATIONS di API 33+). */
    fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    /**
     * Mengirim notifikasi "LUNAS" untuk satu pelanggan. Mengembalikan true bila notifikasi
     * benar-benar dikirim (berguna untuk pengujian & log), false bila izin belum ada atau
     * notifikasi duplikat dalam jendela anti-duplikat.
     */
    fun notifyPaid(
        context: Context,
        customerId: String,
        customerName: String,
        amountLabel: String,
        timeLabel: String,
        period: String = "",
        billingId: String? = null
    ): Boolean {
        if (!hasPermission(context)) return false
        // Kunci DEDUP BERSAMA lintas jalur (lihat [paidBillingKey]): jalur `billings` dan
        // jalur `user_notifications` untuk pembayaran yang sama memakai kunci identik di
        // namespace billing id, sehingga notifikasi ganda tidak pernah terjadi.
        if (!firstSend(paidBillingKey(billingId, customerId, period))) return false

        ensureChannel(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        // IDPEL asli tidak mengandung strip; UUID `billings.customer_id` (36 karakter
        // ber-strip) tidak pernah ditampilkan sebagai IDPEL — notifikasi memakai NAMA.
        val idpel = customerId.trim().takeIf { it.isNotEmpty() && !it.contains('-') }
        val name = customerName.trim().ifBlank { idpel ?: "Pelanggan" }
        val title = "Tagihan Lunas"
        val text = buildString {
            if (idpel != null) append("Tagihan IDPEL $idpel") else append("Tagihan $name")
            if (period.isNotBlank()) append(" periode $period")
            append(" telah LUNAS.")
            if (amountLabel.isNotBlank()) append(" • ").append(amountLabel)
            if (idpel != null && name.isNotBlank() && name != idpel) append(" • ").append(name)
            if (timeLabel.isNotBlank()) append(" • ").append(timeLabel)
        }
        val channelId = if (BackgroundReliability.isAppInForeground()) QUIET_CHANNEL_ID else CHANNEL_ID
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val now = System.currentTimeMillis()
        val notification = builder
            .setSmallIcon(R.drawable.ic_pln_logo_vector)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setWhen(now)
            .setShowWhen(true)
            .build()
        return try {
            manager.notify(notificationIdFor(customerId), notification)
            // Jaminan bunyi/getar: bila channel di perangkat kehilangan konfigurasi
            // (OEM menolak/menol URI saat pembuatan channel — kasus nyata), bunyi
            // diputar manual dari aset aplikasi tepat setelah notifikasi terkirim.
            ensureAudibleFeedback(context)
            true
        } catch (e: SecurityException) {
            // Izin dicabut setelah pengecekan: notifikasi dilewati, jalur data tidak terganggu.
            false
        }
    }

    /**
     * Notifikasi untuk satu baris `user_notifications` (type = BILLING_PAID). Id
     * DETERMINISTIK dari `entity_id + type` (bukan acak) sehingga pengiriman ulang event
     * yang sama selalu menimpa notifikasi lama — tidak pernah ada notifikasi ganda.
     * Teks memakai judul/pesan dari backend bila tersedia (tidak mengarang nominal).
     */
    fun notifyBackendEvent(
        context: Context,
        entityId: String,
        type: String,
        idpel: String,
        serverTitle: String,
        serverMessage: String
    ): Boolean {
        if (!hasPermission(context)) return false
        val entityKey = entityId.trim().ifBlank { type.trim() }
        // `entity_id` pada `user_notifications` tipe BILLING_PAID adalah id billing —
        // kunci yang sama dipakai jalur `billings` (lihat [paidBillingKey]).
        val dedupKey = if (type.equals("BILLING_PAID", ignoreCase = true)) {
            paidBillingKey(billingId = entityKey, customerId = "", period = "")
        } else {
            "entity:$entityKey|jenis:${type.trim()}"
        }
        if (!firstSend(dedupKey)) return false

        ensureChannel(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        val title = serverTitle.trim().ifBlank { "Tagihan Lunas" }
        val text = serverMessage.trim().ifBlank {
            "Tagihan IDPEL ${idpel.trim().ifBlank { entityKey }} telah LUNAS."
        }
        val channelId = if (BackgroundReliability.isAppInForeground()) QUIET_CHANNEL_ID else CHANNEL_ID
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(R.drawable.ic_pln_logo_vector)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .build()
        return try {
            manager.notify(notificationIdForEntity(entityId.ifBlank { type }), notification)
            ensureAudibleFeedback(context)
            true
        } catch (e: SecurityException) {
            false
        }
    }

    /**
     * JAMINAN BUNYI/GETAR di perangkat yang menolak konfigurasi suara channel
     * (kasus terverifikasi: OEM menol URI konkrit saat pembuatan channel sehingga
     * `channel.sound == null` padahal setelan sistem memasang suara). Bila channel
     * memang bermasalah: bunyi aset `res/raw/lunas_alert.wav` diputar lewat MediaPlayer
     * (STREAM notifikasi via USAGE_NOTIFICATION) dan getar singkat dipicu manual.
     * Bila channel sehat → tidak ada tindakan (channel yang menangani bunyi+getar,
     * tidak pernah ada bunyi ganda).
     */
    private fun ensureAudibleFeedback(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return
        val soundMissing = channel.sound == null
        val vibrationMissing = !channel.shouldVibrate()
        if (!soundMissing && !vibrationMissing) return
        android.util.Log.i(
            "BMAX-LUNAS",
            "channel tanpa konfigurasi (sound=${channel.sound != null}, vibration=${channel.shouldVibrate()}); feedback manual diputar"
        )
        if (soundMissing) playBundledAlert(context)
        if (vibrationMissing) vibrateOnce(context)
    }

    /** Memutar aset bawaan aplikasi (±0,6 dtk dua nada) di stream notifikasi. */
    private fun playBundledAlert(context: Context) {
        runCatching {
            val player = android.media.MediaPlayer()
            context.resources.openRawResourceFd(R.raw.lunas_alert).use { afd ->
                player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            player.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            player.prepare()
            player.setOnCompletionListener { it.release() }
            player.start()
        }
    }

    /** Getar singkat satu kali (pola 120 ms) bila channel getar tidak berlaku. */
    private fun vibrateOnce(context: Context) {
        runCatching {
            val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                vibrator?.vibrate(
                    android.os.VibrationEffect.createOneShot(120L, android.os.VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(120L)
            }
        }
    }

    /**
     * Kunci dedup LINTAS JALUR: bila id billing diketahui, kunci berbasis billing id
     * (`paid-billing:<id>`) — sama persis untuk jalur `billings` maupun `user_notifications`.
     * Bila tidak, kunci berbasis pelanggan+periode sebagai cadangan.
     */
    internal fun paidBillingKey(billingId: String?, customerId: String, period: String): String {
        val billing = billingId?.trim().orEmpty()
        return if (billing.isNotBlank()) "paid-billing:$billing"
        else "paid-idpel:${customerId.trim()}|periode:${period.trim()}|LUNAS"
    }

    /** Untuk pengujian: kosongkan riwayat kunci notifikasi. */
    internal fun resetDedupForTest() = recentKeys.clear()

    /** Untuk pengujian: kirim-kunci langsung (tanpa izin/NotificationManager). */
    internal fun firstSendForTest(key: String): Boolean = firstSend(key)

    /** Id notifikasi stabil per pelanggan supaya status terbaru menimpa yang lama. */
    internal fun notificationIdFor(customerId: String): Int =
        ("bmax-lunas-" + customerId.trim().lowercase()).hashCode() and 0x0FFFFFFF

    /** Id notifikasi deterministik dari `entity_id + type` (event backend yang sama = id sama). */
    internal fun notificationIdForEntity(entityId: String, type: String = ""): Int =
        ("bmax-rt-" + entityId.trim().lowercase() + "-" + type.trim().lowercase())
            .hashCode() and 0x0FFFFFFF
}
