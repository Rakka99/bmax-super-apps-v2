package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import com.example.R
import com.example.data.repository.BmaxRepository
import com.example.data.repository.InquiryRunPhase
import com.example.data.repository.PaidInquiryEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch

/** Ringkasan notifikasi foreground yang sudah siap dipasang. */
internal data class InquiryForegroundSummary(val title: String, val text: String)

/**
 * Membangun teks notifikasi foreground dari fase inquiry. Dipisahkan dari Service agar
 * perilaku "tidak menggantung" (PROCESSING selalu punya fase akhir) dapat diuji tanpa
 * menyalakan service atau menunggu siklus jaringan.
 */
internal fun buildInquirySummary(
    phase: InquiryRunPhase,
    lastPaid: PaidInquiryEvent?,
    lastUpdate: String,
    period: String
): InquiryForegroundSummary {
    val title = if (phase == InquiryRunPhase.PAID) {
        "BMAX • Tagihan Lunas"
    } else {
        "BMAX • Inquiry Realtime"
    }
    // Waktu pada notifikasi LUNAS harus berasal dari provider (`updated_at` feed), bukan
    // jam sinkronisasi service. `lastUpdate` tetap dipakai hanya saat belum ada event PAID.
    val providerTime = lastPaid?.let { paid ->
        listOf(paid.dateLabel.trim(), paid.timeLabel.trim())
            .filter { it.isNotBlank() }
            .joinToString(" ")
    }.orEmpty()
    val text = buildString {
        when (phase) {
            InquiryRunPhase.PROCESSING -> append("Memproses hasil inquiry…")
            InquiryRunPhase.PAID -> {
                if (lastPaid != null) {
                    // IDPEL bila sudah terpetak; kalau belum, tampilkan NAMA PELANGGAN —
                    // UUID `billings.customer_id` tidak pernah dicetak sebagai IDPEL.
                    if (lastPaid.displayId.isNotBlank()) append("IDPEL ${lastPaid.displayId}")
                    else append(lastPaid.displayName)
                    if (period.isNotBlank()) append(" — periode $period")
                    append(" telah LUNAS.")
                    append(" • Rp %,d".format(lastPaid.amount).replace(',', '.'))
                    if (providerTime.isNotBlank()) append(" • ").append(providerTime)
                } else {
                    append("Hasil LUNAS diterima dari server.")
                }
            }
            InquiryRunPhase.UNPAID -> append("Belum lunas — terakhir diperiksa ")
            InquiryRunPhase.ERROR -> append("Gagal mengambil hasil inquiry • akan dicoba lagi")
            InquiryRunPhase.TIMEOUT -> append("Timeout hasil inquiry • percobaan ulang otomatis")
            InquiryRunPhase.WAITING -> {
                if (lastPaid != null) {
                    append("LUNAS terakhir: ${lastPaid.displayName} • ")
                    append("Rp %,d".format(lastPaid.amount).replace(',', '.'))
                    if (providerTime.isNotBlank()) append(" • ").append(providerTime)
                } else {
                    append("Menunggu hasil inquiry LUNAS…")
                }
            }
        }
        if (phase == InquiryRunPhase.UNPAID) {
            append(if (lastUpdate.isNotBlank() && lastUpdate != "-") lastUpdate else "baru saja")
        }
        if (phase != InquiryRunPhase.PAID &&
            !(phase == InquiryRunPhase.WAITING && lastPaid != null) &&
            lastUpdate.isNotBlank() && lastUpdate != "-"
        ) {
            append(" • $lastUpdate")
        }
    }
    return InquiryForegroundSummary(title = title, text = text)
}

private const val FGS_LOG_TAG = "BMAX-SERVICE"
private const val FGS_STATE_PREFS = "inquiry_fgs_state"
private const val FGS_STATE_BLOCKED_UNTIL = "blocked_until_ms"

/**
 * Batas runtime foreground yang dipatuhi sendiri, DI BAWAH kuota Android 15 untuk tipe
 * `dataSync` (6 jam per 24 jam bergulir). Satu jam margin dipakai supaya service berhenti
 * dengan rapi sebelum sistem memanggil [android.app.Service.onTimeout].
 */
internal const val INQUIRY_FOREGROUND_RUNTIME_BUDGET_MS = 5 * 60 * 60 * 1000L

/** Jeda sebelum service boleh dimulai lagi setelah kuota foreground dianggap habis. */
internal const val INQUIRY_FOREGROUND_QUOTA_COOLDOWN_MS = 6 * 60 * 60 * 1000L

/**
 * Apakah kegagalan memulai foreground service berasal dari kuota/izin OS
 * (`ForegroundServiceStartNotAllowedException`, termasuk pesan "Time limit already exhausted
 * for foreground service type dataSync")? Dicocokkan lewat NAMA KELAS karena tipe itu baru ada
 * sejak API 31 — referensi langsung akan gagal dimuat di perangkat lama.
 */
internal fun isForegroundStartBlocked(error: Throwable): Boolean {
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 5) {
        if (current.javaClass.name.endsWith("ForegroundServiceStartNotAllowedException")) return true
        current = current.cause
        depth++
    }
    return false
}

/** Service wajib berhenti sendiri bila sudah berjalan melewati anggaran runtime-nya. */
internal fun foregroundStartBudgetExhausted(
    elapsedMs: Long,
    budgetMs: Long = INQUIRY_FOREGROUND_RUNTIME_BUDGET_MS
): Boolean = elapsedMs >= budgetMs

/** Sisa jeda kuota dalam milidetik (0 = boleh dimulai sekarang). */
internal fun foregroundQuotaCooldownRemainingMs(nowMs: Long, blockedUntilMs: Long): Long =
    if (blockedUntilMs > nowMs) blockedUntilMs - nowMs else 0L

/** Batas waktu (epoch ms) sampai service tidak boleh dimulai; 0 = tidak ada jeda. */
internal fun inquiryForegroundCooldownUntilMs(context: Context): Long =
    context.getSharedPreferences(FGS_STATE_PREFS, Context.MODE_PRIVATE)
        .getLong(FGS_STATE_BLOCKED_UNTIL, 0L)

/** Catat jeda kuota: mencegah worker/aktivitas memicu ulang service yang pasti ditolak OS. */
internal fun markInquiryForegroundQuotaCooldown(context: Context, durationMs: Long) {
    runCatching {
        context.getSharedPreferences(FGS_STATE_PREFS, Context.MODE_PRIVATE).edit()
            .putLong(FGS_STATE_BLOCKED_UNTIL, System.currentTimeMillis() + durationMs)
            .apply()
    }.onFailure { Log.w(FGS_LOG_TAG, "tidak bisa menyimpan jeda kuota: ${it.javaClass.simpleName}") }
}

/**
 * Foreground service "Inquiry Realtime": menjaga jalur inquiry status pembayaran tetap hidup
 * di latar belakang setelah aplikasi ditutup/dipindah dari layar.
 *
 * Yang dilakukan tiap siklus (60 detik, SEMUA read-only):
 *  1. Memastikan jalur ke backend ONLINE: ping ringan + pemulihan sesi/JWT bila perlu + kanal
 *     Realtime `public.billings` ter-subscribe (idempoten) + watchdog keep-online tetap menyala.
 *  2. Inquiry ringan: membaca baris LUNAS terbaru periode aktif dan menyegarkan feed
 *     "Inquiry Status Pembayaran" + mengirim notifikasi LUNAS bila ada pembayaran baru.
 *  3. Memperbarui isi notifikasi "Inquiry berjalan" dengan ringkasan terakhir.
 *
 * PENTING: service memakai SATU instance [BmaxRepository] yang sama dengan UI
 * ([getOrCreateRepository]) sehingga feed realtime tidak pernah terduplikasi —
 * bila dashboard aktif, loop realtime UI yang memegang kendali; bila aplikasi
 * ditutup, service yang men-subscribe ulang. Tidak ada polling berat, tidak ada
 * penulisan database, tidak ada perubahan formula tagihan.
 */
class InquiryForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Waktu ([SystemClock.elapsedRealtime]) saat service berhasil masuk status foreground. */
    private var foregroundStartedAtElapsedMs = 0L

    /** False bila OS menolak status foreground (kuota `dataSync` habis) — service berhenti sendiri. */
    private var foregroundStarted = false

    /** Loop pemantauan tunggal (dijaga [ensureLoop] supaya tidak pernah mati diam-diam). */
    private var inquiryLoopJob: Job? = null

    /** Kolektor fase inquiry: notifikasi diperbarui seketika saat fase berubah. */
    private var phaseCollectorJob: Job? = null

    /** Jaring pengaman yang membangun-ulang [inquiryLoopJob] bila mati diam-diam. */
    private var serviceWatchdogJob: Job? = null

    /** Ringkasan terakhir yang sudah ditampilkan — mencegah notifikasi dipasang ulang tanpa perubahan. */
    private var lastSummary: String? = null
    private var lastSummaryTitle: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        foregroundStartedAtElapsedMs = SystemClock.elapsedRealtime()
        // Kuota `dataSync` Android 15 bisa SUDAH habis dari sesi sebelumnya. Bila status
        // foreground ditolak OS, service harus berhenti tanpa crash (dulu: proses mati di sini).
        foregroundStarted = runCatching {
            startForegroundCompat(buildNotification(this, "Inquiry realtime aktif • menyambungkan…"))
            true
        }.getOrElse { error ->
            Log.w(
                FGS_LOG_TAG,
                "startForeground ditolak (${error.javaClass.simpleName}); service berhenti tanpa crash"
            )
            if (isForegroundStartBlocked(error)) markQuotaCooldown()
            false
        }
        if (!foregroundStarted) {
            isRunning = false
            stopSelf()
            return
        }
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Tanpa status foreground yang sah, loop backgound hanya akan memicu pelanggaran
        // berikutnya — jangan pernah dijalankan.
        if (!foregroundStarted) return START_NOT_STICKY
        ensureLoop()
        startServiceWatchdog()
        startPhaseCollector()
        return START_STICKY
    }

    /**
     * Dipanggil sistem (API 35+) saat kuota tipe `dataSync` habis. Kontraknya: service harus
     * berhenti dalam hitungan detik. Tanpa override ini sistem melempar
     * `ForegroundServiceDidNotStopInTimeException` dan MEMBUNUH PROSES aplikasi.
     * Kerjanya harus seminimal mungkin: hentikan diri dulu, baru catat jeda kuota.
     */
    override fun onTimeout(startId: Int) {
        isRunning = false
        stopSelf()
        markQuotaCooldown()
        Log.w(FGS_LOG_TAG, "onTimeout(startId=$startId): kuota foreground dataSync habis; berhenti")
    }

    private fun markQuotaCooldown(durationMs: Long = INQUIRY_FOREGROUND_QUOTA_COOLDOWN_MS) {
        markInquiryForegroundQuotaCooldown(applicationContext, durationMs)
    }

    /**
     * Pembarui notifikasi foreground SEGERA setiap fase inquiry berubah (state machine) —
     * tidak menunggu siklus berikutnya. Ini yang memastikan "Menunggu hasil inquiry LUNAS…"
     * langsung berubah menjadi notifikasi LUNAS begitu hasil PAID diterima (Realtime/polling),
     * dan tidak pernah menggantung selamanya.
     */
    private fun startPhaseCollector() {
        if (phaseCollectorJob?.isActive == true) return
        val repository = getOrCreateRepository(applicationContext)
        phaseCollectorJob = serviceScope.launch {
            repository.inquiryRunPhase.collect { updateSummary(repository) }
        }
    }

    override fun onDestroy() {
        isRunning = false
        if (foregroundStarted) {
            foregroundStarted = false
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        }
        serviceWatchdogJob?.cancel()
        serviceWatchdogJob = null
        inquiryLoopJob?.cancel()
        inquiryLoopJob = null
        phaseCollectorJob?.cancel()
        phaseCollectorJob = null
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * Menjalankan (atau membangunkan ulang) satu-satunya loop pemantauan. Penting untuk
     * latar belakang: bila loop pernah mati karena kesalahan tak terduga sementara service masih
     * hidup, onStartCommand TIDAK dipanggil lagi oleh OS — tanpa bangun-ulang ini pemantauan
     * inquiry akan diam-diam berhenti walau notifikasi "Inquiry Realtime" masih tampil.
     */
    private fun ensureLoop() {
        if (inquiryLoopJob?.isActive == true) return
        inquiryLoopJob = serviceScope.launch { runInquiryLoop() }
    }

    /**
     * Jaring pengaman watchdog service: bila loop pemantauan mati diam-diam (exception tak
     * terduga, atau proses dibangunkan OS tanpa onStartCommand baru), pemeriksa ringan ini
     * membangunkannya kembali. Interval 30 detik, hanya memeriksa status job — tanpa I/O.
     */
    private fun startServiceWatchdog() {
        if (serviceWatchdogJob?.isActive == true) return
        serviceWatchdogJob = serviceScope.launch {
            while (serviceScope.isActive) {
                delay(SERVICE_WATCHDOG_INTERVAL_MS)
                // Berhenti SEBELUM kuota OS habis: satu-satunya jalan agar sistem tidak
                // pernah memanggil onTimeout dan proses tidak dibunuh.
                val elapsed = SystemClock.elapsedRealtime() - foregroundStartedAtElapsedMs
                if (foregroundStartBudgetExhausted(elapsed)) {
                    Log.w(
                        FGS_LOG_TAG,
                        "anggaran foreground ${INQUIRY_FOREGROUND_RUNTIME_BUDGET_MS / 60_000} menit habis; service berhenti rapi"
                    )
                    markQuotaCooldown()
                    isRunning = false
                    stopSelf()
                    return@launch
                }
                if (inquiryLoopJob?.isActive != true) ensureLoop()
            }
        }
    }

    private suspend fun runInquiryLoop() {
        while (serviceScope.isActive) {
            // Seluruh isi siklus dijaga: kegagalan satu siklus (mis. sesi/jaringan sedang
            // berubah) tidak boleh mematikan loop pemantauan di latar belakang.
            runCatching { runInquiryCycle() }
                .onFailure { Log.w(TAG, "siklus inquiry gagal (${it.javaClass.simpleName}); lanjut") }
            delay(INTERVAL_MS)
        }
    }

    private suspend fun runInquiryCycle() {
        val repository = getOrCreateRepository(applicationContext)
        // Jalur online DIPASTIKAN tiap siklus: ping + pemulihan sesi/JWT + subscribe ulang
        // Realtime bila perlu. Tanpa ini sesi yang kedaluwarsa (JWT 1 jam) hanya pulih setelah
        // interaksi UI — di latar belakang app jadi terlihat "terputus" padahal jaringan ada.
        // Read-only: ping hanya membaca satu baris.
        runCatching { withTimeout(90_000L) { repository.ensureOnlineSession() } }
            .onFailure { Log.w(TAG, "ensureOnline gagal/timeout (${it.javaClass.simpleName}); lanjut") }
        // 1) Kanal realtime + watchdog keep-online (idempoten: bila loop UI masih aktif,
        //    panggilan ini no-op; bila UI tertutup, service yang men-subscribe).
        repository.startRealtimeBillingStatus()
        // 2) Inquiry LUNAS ringan + notifikasi bila ada pembayaran baru (read-only). State
        //    machine internal menandai PROCESSING → PAID/WAITING/UNPAID/ERROR/TIMEOUT.
        runCatching { repository.runBackgroundInquiryWithState() }
            .onFailure { Log.w(TAG, "inquiry latar belakang gagal/timeout (${it.javaClass.simpleName}); lanjut") }
        // 3) Ringkasan pada notifikasi foreground (hanya bila isinya berubah — lihat updateSummary).
        updateSummary(repository)
    }

    /**
     * Isi notifikasi mengikuti STATE MACHINE fase inquiry ([BmaxRepository.inquiryRunPhase]):
     * WAITING "Menunggu hasil inquiry LUNAS…", PROCESSING "Memproses…", PAID → judul
     * "BMAX • Tagihan Lunas" + "IDPEL X — periode Y telah LUNAS.", UNPAID "Belum lunas",
     * ERROR "Gagal", TIMEOUT "Timeout (percobaan ulang otomatis)". Tidak pernah menggantung:
     * setiap fase memiliki teks finalnya sendiri.
     */
    private suspend fun updateSummary(repository: BmaxRepository) {
        val summary = buildInquirySummary(
            phase = repository.inquiryRunPhase.value,
            lastPaid = repository.recentPaidInquiries.value.firstOrNull(),
            lastUpdate = repository.lastRealtimeStatusUpdate.value,
            period = repository.activeBillingPeriod.value.trim()
        )
        if (summary.text == lastSummary && summary.title == lastSummaryTitle) return
        lastSummary = summary.text
        lastSummaryTitle = summary.title
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching {
            manager.notify(
                NOTIF_ID,
                buildNotification(this@InquiryForegroundService, summary.text, summary.title)
            )
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    companion object {
        private const val TAG = "BMAX-SERVICE"
        // Channel foreground sengaja rendah/senyap: notifikasi service tetap wajib ada,
        // tetapi tidak boleh muncul sebagai bubble/heads-up di atas layar (mis. Tagihan
        // per Wilayah). Channel lama tidak dapat diturunkan importance-nya oleh aplikasi,
        // jadi memakai id baru lalu menghapus channel lama.
        const val CHANNEL_ID = "bmax_inquiry_service_quiet_v1"
        private const val LEGACY_CHANNEL_ID = "bmax_inquiry_service"
        const val CHANNEL_NAME = "Inquiry Realtime (Latar Belakang)"
        const val NOTIF_ID = 4242
        private const val INTERVAL_MS = 60_000L
        private const val SERVICE_WATCHDOG_INTERVAL_MS = 30_000L

        @Volatile
        var isRunning: Boolean = false
            private set

        /**
         * SATU instance repository untuk seluruh aplikasi (UI + service). Dibuat sekali dan
         * dipakai bersama supaya feed realtime, notifikasi, dan loop koneksi tidak ganda.
         */
        @Volatile
        private var appRepository: BmaxRepository? = null

        fun getOrCreateRepository(context: Context): BmaxRepository =
            appRepository ?: synchronized(this) {
                appRepository ?: BmaxRepository(context.applicationContext).also { appRepository = it }
            }

        /**
         * Mulai service (aman dipanggil berulang; onStartCommand hanya memperbarui siklus).
         *
         * Dua penjaga supaya pemanggil (MainActivity, BackendKeepAliveWorker) tidak pernah
         * memicu `ForegroundServiceStartNotAllowedException` yang tidak tertangani:
         *  1. Selama jeda kuota aktif, permintaan dilewati tanpa menyentuh OS.
         *  2. Kegagalan start dari OS ditangkap, dicatat, dan (bila kuota) memulai jeda.
         */
        fun start(context: Context) {
            val remaining = foregroundQuotaCooldownRemainingMs(
                System.currentTimeMillis(),
                inquiryForegroundCooldownUntilMs(context)
            )
            if (remaining > 0) {
                Log.i(
                    FGS_LOG_TAG,
                    "service tidak dimulai: jeda kuota foreground sisa ${remaining / 60_000} menit"
                )
                return
            }
            runCatching {
                val intent = Intent(context, InquiryForegroundService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { error ->
                Log.w(
                    FGS_LOG_TAG,
                    "gagal memulai service (${error.javaClass.simpleName}); dilewati tanpa crash"
                )
                if (isForegroundStartBlocked(error)) {
                    markInquiryForegroundQuotaCooldown(context, INQUIRY_FOREGROUND_QUOTA_COOLDOWN_MS)
                }
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, InquiryForegroundService::class.java))
        }

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            runCatching {
                if (manager.getNotificationChannel(LEGACY_CHANNEL_ID) != null) {
                    manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
                }
            }
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menjaga inquiry status pembayaran tetap berjalan di latar belakang."
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        }

        /** Notifikasi foreground "Inquiry berjalan" — ketukan membuka aplikasi seperti biasa. */
        fun buildNotification(
            context: Context,
            text: String,
            title: String = "BMAX • Inquiry Realtime"
        ): Notification {
            ensureChannel(context)
            val openApp = try {
                val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    )
                }
                PendingIntent.getActivity(
                    context,
                    4243,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } catch (e: Exception) {
                null
            }
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(context, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(context)
            }
            return builder
                .setSmallIcon(R.drawable.ic_pln_logo_vector)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(openApp)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
        }
    }
}
