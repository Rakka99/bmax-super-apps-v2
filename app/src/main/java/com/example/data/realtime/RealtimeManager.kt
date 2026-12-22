package com.example.data.realtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.data.repository.NotificationDto
import com.example.data.repository.SupabaseRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Komponen TERPUSAT untuk seluruh jalur Supabase Realtime aplikasi.
 *
 * Tanggung jawab (satu tempat, bukan tersebar):
 *  1. Membuat & mengelola SEMUA channel: `billings` (INSERT/UPDATE),
 *     `user_notifications` (INSERT, filter `user_id = auth uid`),
 *     `pitu_inquiry_audit` (INSERT/UPDATE).
 *  2. Menangani event + memanggil balik repository (Room/StateFlow ada di sana).
 *  3. Deduplikasi event (record ID + updated_at/last_queried_at + tipe) supaya event
 *     kembar tidak menggandakan update Room, notifikasi, atau hitungan.
 *  4. State koneksi internal: CONNECTED / RECONNECTING / DISCONNECTED / ERROR +
 *     `lastRealtimeEventAt`, jumlah reconnect, ringkasan event terakhir, error terakhir
 *     (untuk debug panel & diagnosa). * 5. Network callback AKTIF (ConnectivityManager): kehilangan jaringan langsung
 *     menandai DISCONNECTED & memberi sinyal reconnect; jaringan kembali memicu
 *     pemulihan sesi + sinkronisasi delta lewat callback [onNetworkAvailable].
 *     `onLost` tahan race: bila `activeNetwork` masih terisi saat event datang
 *     (teardown radio/jaringan pengganti disiapkan), kehilangan dikonfirmasi ulang
 *     setelah jeda kecil sebelum dicatat offline — transisi offline selalu tercatat.
 *  6. Structured log: REALTIME_CONNECT / SUBSCRIBED / EVENT / RECONNECT / ERROR /
 *     DISCONNECTED / NOTIFICATION — tanpa pernah mencatat token/JWT/kredensial.
 *
 * Manajer TIDAK memiliki loop reconnect sendiri: loop + watchdog tetap di
 * [com.example.data.repository.BmaxRepository] yang memanggil [observeChannels] dan
 * menyambung ulang saat exception — sehingga hanya ada SATU subscriber per channel
 * (tidak ada subscription ganda walau UI + foreground service hidup bersamaan).
 */
class RealtimeManager(
    private val context: Context,
    private val supabaseRepo: SupabaseRepository
) {

    enum class State { CONNECTED, RECONNECTING, DISCONNECTED, ERROR }

    /** Status satu channel logis untuk debug panel. */
    data class ChannelStatus(
        val name: String,
        val table: String,
        val events: String,
        val connected: Boolean
    )

    /** Cuplikan debug realtime (dipakai panel developer DEBUG-only). */
    data class DebugSnapshot(
        val state: State = State.DISCONNECTED,
        val channels: List<ChannelStatus> = emptyList(),
        val lastEventAtMs: Long = 0L,
        val lastEventSummary: String = "-",
        val reconnectCount: Int = 0,
        val lastError: String? = null,
        val appliedEvents: Long = 0L,
        val networkUp: Boolean = true
    )

    private companion object {
        const val TAG = "BMAX-REALTIME"
        const val CHANNEL_BILLING = "bmax-billings-status"
        const val CHANNEL_NOTIFICATIONS = "bmax-user-notifications"
        const val CHANNEL_INQUIRY = "bmax-inquiry-audit"

        /**
         * Jeda konfirmasi ulang `onLost` bila [isNetworkOnline] masih melapor online.
         * Menutup race teardown jaringan di sebagian perangkat: `onLost` datang lebih
         * dulu daripada `activeNetwork` diperbarui, sehingga cek sekali-jalan bisa
         * salah menyimpulkan "masih online" dan transisi offline tidak tercatat.
         */
        const val OFFLINE_CONFIRM_DELAY_MS = 500L
    }

    private val _state = MutableStateFlow(State.DISCONNECTED)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _debug = MutableStateFlow(DebugSnapshot())
    val debug: StateFlow<DebugSnapshot> = _debug.asStateFlow()

    @Volatile private var networkUp = true
    @Volatile private var billingConnected = false
    @Volatile private var notificationsConnected = false
    @Volatile private var inquiryConnected = false

    /** True bila channel notifikasi memang di-subscribe pada sesi ini (auth uid tersedia). */
    @Volatile private var notificationsExpected = false

    /** Sinyal "coba reconnect sekarang" dari network callback / permintaan manual. */
    private val _reconnectSignal = MutableStateFlow(0L)

    /**
     * Sinyal RE-JOIN KHUSUS kanal `billings` (rotasi JWT/sesi). Menaikkan nilai = ada
     * permintaan re-join baru; langganan billing melepas & join ulang kanal YANG SAMA
     * dengan token segar, sedangkan `user_notifications` dan `pitu_inquiry_audit` tidak
     * pernah diputus (tidak ada churn tiga kanal).
     */
    private val _billingRejoinSignal = MutableStateFlow(0L)

    /**
     * Sinyal RE-JOIN KHUSUS kanal `user_notifications` (rotasi JWT/sesi). Pola identik dengan
     * sinyal billing: kanal YANG SAMA dilepas lalu join ulang dengan token segar tanpa
     * membatalkan kolektor event. Dulu rejoin hanya kanal billing — kanal notifikasi yang
     * join dengan token lama tetap tampak "tersambung" tapi berhenti menerima INSERT
     * `user_notifications`, sehingga notifikasi LUNAS diam padahal indikator Realtime hijau.
     */
    private val _notificationsRejoinSignal = MutableStateFlow(0L)

    /** True selama [observeChannels] berjalan (sinyal re-join bermakna). */
    @Volatile private var observingChannels = false

    /** Deduplikasi event Realtime (lihat [EventDedup]). */
    internal val dedup = EventDedup()

    private var connectivityCallback: ConnectivityManager.NetworkCallback? = null

    /** Handler utama untuk konfirmasi ulang `onLost` yang tertunda (lazy: aman di JVM test). */
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    /** Tugas konfirmasi ulang yang sedang tertunda (null = tidak ada). */
    private var offlineConfirmRunnable: Runnable? = null

    /** Pengganti [isNetworkOnline] untuk pengujian (null = probe nyata). */
    @Volatile private var networkOnlineProbe: (() -> Boolean)? = null

    /** Callback dipasang repository; dipanggil saat jaringan kembali (pulihkan sesi + delta). */
    @Volatile var onNetworkAvailable: (() -> Unit)? = null

    /**
     * Menyiapkan pemantauan jaringan AKTIF. Aman dipanggil berulang (idempoten).
     * Tidak membuat channel apa pun — channel dibuat oleh [observeChannels] di dalam
     * loop milik repository.
     */
    fun start() {
        networkUp = isNetworkOnline()
        registerNetworkCallback()
        _state.value = if (networkUp) State.RECONNECTING else State.DISCONNECTED
        publish()
        log("CONNECT", "state=${_state.value} networkUp=$networkUp")
    }

    /** Melepas channel saat logout & menghentikan pemantauan jaringan. */
    fun stop() {
        unregisterNetworkCallback()
        cancelOfflineConfirm()
        observingChannels = false
        billingConnected = false
        notificationsConnected = false
        inquiryConnected = false
        notificationsExpected = false
        _state.value = State.DISCONNECTED
        publish()
        log("DISCONNECTED", "realtime dihentikan (logout/tutup sesi)")
    }

    @Volatile private var attemptCount = 0

    /** Ditandai repository tiap akan mencoba subscribe (menaikkan hitungan reconnect). */
    fun markReconnectAttempt() {
        attemptCount += 1
        // reconnectCount = jumlah percobaan ULANG setelah percobaan pertama.
        _debug.value = _debug.value.copy(reconnectCount = (attemptCount - 1).coerceAtLeast(0))
        _state.value = if (!networkUp) State.DISCONNECTED else State.RECONNECTING
        publish()
    }

    /** Dicatat repository saat jaringan perangkat hilang (dilengkapi network callback). */
    fun markOffline() {
        networkUp = false
        _state.value = State.DISCONNECTED
        publish()
        log("DISCONNECTED", "jaringan perangkat hilang; kanal ditutup")
    }

    /** Menunggu sinyal reconnect (jaringan kembali) atau habisnya backoff — non-busy. */
    suspend fun awaitReconnectSignal(timeoutMs: Long) {
        val current = _reconnectSignal.value
        withTimeoutOrNull(timeoutMs) {
            _reconnectSignal.first { it != current }
        }
    }

    /** Sinyal reconnect dipakai network callback & jalur pemulihan lain. */
    fun requestReconnect(reason: String) {
        _reconnectSignal.value = System.currentTimeMillis()
        log("RECONNECT", "sinyal reconnect: $reason")
    }

    /**
     * Meminta RE-JOIN kanal `billings` SAJA (biasanya karena JWT/sesi diperbarui setelah
     * kanal join). Berbeda dengan restart penuh: `user_notifications` dan
     * `pitu_inquiry_audit` TIDAK diputus — tidak ada churn tiga kanal dan tidak ada jendela
     * kehilangan event notifikasi/audit. Kanal billing yang sama dilepas lalu join ulang di
     * dalam langganannya sendiri; sinyal lama diabaikan (baseline diambil saat kolektor mulai).
     *
     * @return true bila ada langganan billing yang hidup untuk menerima sinyal.
     */
    internal fun requestBillingChannelRejoin(reason: String): Boolean {
        if (!observingChannels) return false
        _billingRejoinSignal.value = _billingRejoinSignal.value + 1
        log("RECONNECT", "re-join kanal $CHANNEL_BILLING saja: $reason")
        return true
    }

    /**
     * Meminta RE-JOIN kanal `user_notifications` SAJA (rotasi JWT/sesi). @return true bila
     * sinyal diterima oleh langganan yang hidup.
     */
    internal fun requestNotificationChannelRejoin(reason: String): Boolean {
        if (!observingChannels) return false
        _notificationsRejoinSignal.value = _notificationsRejoinSignal.value + 1
        log("RECONNECT", "re-join kanal $CHANNEL_NOTIFICATIONS: $reason")
        return true
    }

    /** Re-join billing + notifikasi sekaligus (dipakai pembaruan JWT setelah kanal join). */
    internal fun requestUserFacingChannelsRejoin(reason: String): Boolean {
        if (!observingChannels) return false
        val billing = requestBillingChannelRejoin(reason)
        val notifications = requestNotificationChannelRejoin(reason)
        return billing || notifications
    }

    /**
     * Membuka SEMUA channel realtime sekaligus dan mengalirkan event sampai salah satu
     * child gagal/dibatalkan (channel hilang → exception → loop repository menyambung ulang
     * dengan backoff). Event kembar dibuang di sini sebelum menyentuh Room/UI/notifikasi.
     *
     * Kanal billing memiliki jalur RE-JOIN mandiri (lihat [requestBillingChannelRejoin]):
     * rotasi JWT hanya melepas & join ulang kanal billing, sedangkan notifikasi & audit
     * inquiry TIDAK tersentuh (mereka berjalan sampai scope ini dibatalkan).
     *
     * @param authUserId UUID pengguna Supabase (filter notifikasi dikirim ke SERVER).
     */
    suspend fun observeChannels(
        authUserId: String?,
        onBillingUpdate: suspend (SupabaseRepository.BillingStatusUpdate) -> Unit,
        onNotificationInsert: suspend (NotificationDto) -> Unit,
        onInquiryAudit: suspend (SupabaseRepository.InquiryAuditRecord) -> Unit,
        onPrimaryConnected: () -> Unit = {}
    ) {
        val uid = authUserId?.takeIf { it.isNotBlank() }
        notificationsExpected = !authUserId.isNullOrBlank()
        observingChannels = true
        try {
            kotlinx.coroutines.coroutineScope {
                launch {
                    supabaseRepo.observeBillingChanges(
                        onConnected = {
                            billingConnected = true
                            _state.value = State.CONNECTED
                            clearErrorIfAllConnected()
                            publish()
                            log("SUBSCRIBED", "channel=$CHANNEL_BILLING tabel=billings events=INSERT,UPDATE")
                            onPrimaryConnected()
                        },
                        rejoinSignal = _billingRejoinSignal,
                        onRejoined = {
                            // Re-join DI TEMPAT selesai: kanal billing kembali SUBSCRIBED dengan
                            // JWT segar; kanal notifikasi & audit tidak pernah diputus.
                            billingConnected = true
                            _state.value = State.CONNECTED
                            clearErrorIfAllConnected()
                            publish()
                            log("SUBSCRIBED", "channel=$CHANNEL_BILLING tabel=billings (re-join JWT segar)")
                            onPrimaryConnected()
                        },
                        onUpdate = { update ->
                            val key = "billings|${update.billingId ?: update.customerId}|${update.status}|${update.updatedAt.orEmpty()}"
                            if (!dedup.firstSeen(key)) {
                                log("EVENT", "table=billings duplikat dilewati id=${update.billingId ?: "-"}")
                            } else {
                                recordEvent("billings UPDATE id=${update.billingId ?: "-"} status=${update.status ?: "-"}")
                                onBillingUpdate(update)
                            }
                        }
                    )
                }
                if (uid != null) {
                    launch {
                        supabaseRepo.observeUserNotificationInserts(
                            authUserId = uid,
                            onConnected = {
                                notificationsConnected = true
                                clearErrorIfAllConnected()
                                publish()
                                log("SUBSCRIBED", "channel=$CHANNEL_NOTIFICATIONS tabel=user_notifications events=INSERT filter=user_id")
                            },
                            rejoinSignal = _notificationsRejoinSignal,
                            onRejoined = {
                                notificationsConnected = true
                                clearErrorIfAllConnected()
                                publish()
                                log("SUBSCRIBED", "channel=$CHANNEL_NOTIFICATIONS tabel=user_notifications (re-join JWT segar)")
                            },
                            onInsert = { dto ->
                                val key = "user_notifications|${dto.id}"
                                if (!dedup.firstSeen(key)) {
                                    log("EVENT", "table=user_notifications duplikat dilewati id=${dto.id}")
                                } else {
                                    recordEvent("user_notifications INSERT type=${dto.type} entity=${dto.entity_id ?: "-"}")
                                    onNotificationInsert(dto)
                                }
                            }
                        )
                    }
                }
                launch {
                    supabaseRepo.observeInquiryAuditChanges(
                        onConnected = {
                            inquiryConnected = true
                            clearErrorIfAllConnected()
                            publish()
                            log("SUBSCRIBED", "channel=$CHANNEL_INQUIRY tabel=pitu_inquiry_audit events=INSERT,UPDATE")
                        },
                        onEvent = { rec ->
                            val key = "pitu_inquiry_audit|${rec.id}|${rec.lastQueriedAt.orEmpty()}|${rec.validationStatus}|${rec.providerHttpStatus}"
                            if (!dedup.firstSeen(key)) {
                                log("EVENT", "table=pitu_inquiry_audit duplikat dilewati id=${rec.id ?: rec.idpel ?: "-"}")
                            } else {
                                recordEvent("pitu_inquiry_audit idpel=${rec.idpel ?: "-"} validation=${rec.validationStatus ?: "-"} provider=${rec.providerStatus ?: "-"}")
                                onInquiryAudit(rec)
                            }
                        }
                    )
                }
            }
        } finally {
            observingChannels = false
        }
    }

    /**
     * Error terakhir hanya relevan selama ada channel yang belum pulih. Begitu KETIGA
     * channel tersambung kembali, error lama dibersihkan supaya debug panel tidak
     * menampilkan gangguan yang sudah selesai.
     */
    private fun clearErrorIfAllConnected() {
        if (billingConnected && inquiryConnected && (!notificationsExpected || notificationsConnected)) {
            _debug.value = _debug.value.copy(lastError = null)
        }
    }

    /** Dicatat repository saat channel terputus dengan exception (indikator ERROR/offline). */
    fun markChannelLost(error: Throwable) {
        billingConnected = false
        notificationsConnected = false
        inquiryConnected = false
        val cls = error.javaClass.simpleName
        _state.value = if (!networkUp) State.DISCONNECTED else State.ERROR
        _debug.value = _debug.value.copy(lastError = cls)
        publish()
        log("ERROR", "kanal terputus ($cls); menunggu reconnect")
    }

    private fun recordEvent(summary: String) {
        _debug.value = _debug.value.copy(
            lastEventAtMs = System.currentTimeMillis(),
            lastEventSummary = summary,
            appliedEvents = _debug.value.appliedEvents + 1
        )
        log("EVENT", summary)
    }

    /** Log terstruktur accessor untuk repository (mis. notifikasi terkirim). */
    fun logNotification(summary: String) {
        _debug.value = _debug.value.copy(appliedEvents = _debug.value.appliedEvents)
        log("NOTIFICATION", summary)
    }

    private fun publish() {
        _debug.value = _debug.value.copy(
            state = _state.value,
            networkUp = networkUp,
            channels = listOf(
                ChannelStatus(CHANNEL_BILLING, "billings", "INSERT,UPDATE", billingConnected),
                ChannelStatus(CHANNEL_NOTIFICATIONS, "user_notifications", "INSERT", notificationsConnected),
                ChannelStatus(CHANNEL_INQUIRY, "pitu_inquiry_audit", "INSERT,UPDATE", inquiryConnected)
            )
        )
    }

    private fun isNetworkOnline(): Boolean {
        networkOnlineProbe?.let { return it() }
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    internal fun createNetworkCallback(): ConnectivityManager.NetworkCallback {
        return object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // Pemulihan selalu membatalkan konfirmasi offline yang tertunda supaya
                // penandaan basi tidak menyala setelah jaringan kembali.
                cancelOfflineConfirm()
                val wasDown = !networkUp
                networkUp = true
                if (wasDown) {
                    _state.value = State.RECONNECTING
                    publish()
                    log("RECONNECT", "jaringan kembali; memicu pemulihan sesi + delta")
                    onNetworkAvailable?.invoke()
                }
                requestReconnect("network available")
            }

            override fun onLost(network: Network) {
                if (!networkUp) return // sudah offline tercatat; cegah log ganda
                if (!isNetworkOnline()) {
                    cancelOfflineConfirm()
                    markOffline()
                    requestReconnect("network lost")
                    return
                }
                // RACE: probe masih melapor online padahal onLost sudah datang (urutan
                // update activeNetwork antar thread / jaringan pengganti sedang disiapkan).
                // Jangan langsung percaya; konfirmasi ulang setelah jeda kecil supaya
                // transisi offline SELALU tercatat (bug: event hilang diam-diam).
                scheduleOfflineConfirm()
            }
        }
    }

    private fun scheduleOfflineConfirm() {
        if (offlineConfirmRunnable != null) return // sudah terjadwal; jangan gandakan
        val task = Runnable {
            offlineConfirmRunnable = null
            confirmOfflineIfStillDown()
        }
        offlineConfirmRunnable = task
        mainHandler.postDelayed(task, OFFLINE_CONFIRM_DELAY_MS)
    }

    private fun confirmOfflineIfStillDown() {
        if (!networkUp) return // fast path sudah menandai offline
        if (!isNetworkOnline()) {
            markOffline()
            requestReconnect("network lost")
        }
    }

    private fun cancelOfflineConfirm() {
        offlineConfirmRunnable?.let { mainHandler.removeCallbacks(it) }
        offlineConfirmRunnable = null
    }

    private fun registerNetworkCallback() {
        if (connectivityCallback != null) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = createNetworkCallback()
        runCatching { cm.registerDefaultNetworkCallback(callback) }
            .onSuccess { connectivityCallback = callback }
            .onFailure { log("ERROR", "register network callback gagal (${it.javaClass.simpleName})") }
    }

    private fun unregisterNetworkCallback() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        connectivityCallback = null
    }

    private fun log(token: String, message: String) {
        Log.i(TAG, "REALTIME_$token $message")
    }

    /**
     * Deduplikasi event berbasis kunci (record ID + updated/last_queried + tipe + status).
     * Berjendela waktu supaya perubahan sah di kemudian hari (update_at baru) tetap lolos,
     * sementara pengiriman ulang event yang sama persis diabaikan.
     */
    internal class EventDedup(
        private val maxEntries: Int = 256,
        private val windowMs: Long = 5 * 60_000L
    ) {
        private val seen = LinkedHashMap<String, Long>()

        @Synchronized
        fun firstSeen(key: String, nowMs: Long = System.currentTimeMillis()): Boolean {
            prune(nowMs)
            val prev = seen[key]
            if (prev != null && nowMs - prev < windowMs) return false
            seen[key] = nowMs
            if (seen.size > maxEntries) {
                val it = seen.keys.iterator()
                if (it.hasNext()) { it.next(); it.remove() }
            }
            return true
        }

        @Synchronized
        fun sizeForTest(): Int = seen.size

        @Synchronized
        fun clearForTest() = seen.clear()

        private fun prune(nowMs: Long) {
            val it = seen.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (nowMs - e.value >= windowMs) it.remove()
            }
        }
    }

    // ------------------------------------------------------------------------------------
    // Hook pengujian (dipakai lewat BmaxRepository)
    // ------------------------------------------------------------------------------------

    internal fun simulateConnectedForTest() {
        billingConnected = true
        _state.value = State.CONNECTED
        publish()
    }

    /** Hook pengujian re-join parsial (lihat RealtimeBillingPartialRejoinTest). */
    internal fun setObservingChannelsForTest(active: Boolean) { observingChannels = active }
    internal fun observingChannelsForTest(): Boolean = observingChannels
    internal fun billingRejoinSignalForTest(): Long = _billingRejoinSignal.value
    internal fun billingRejoinSignalFlowForTest(): kotlinx.coroutines.flow.Flow<Long> = _billingRejoinSignal

    internal fun simulateDisconnectedForTest() {
        billingConnected = false
        notificationsConnected = false
        inquiryConnected = false
        _state.value = State.DISCONNECTED
        publish()
    }

    internal fun setNetworkUpForTest(up: Boolean) { networkUp = up }
    internal fun networkUpForTest(): Boolean = networkUp
    internal fun billingConnectedForTest(): Boolean = billingConnected

    /** Callback jaringan untuk pengujian langsung (tanpa registrasi ConnectivityManager). */
    internal fun networkCallbackForTest(): ConnectivityManager.NetworkCallback = createNetworkCallback()

    /** Paksa hasil probe [isNetworkOnline] (null = kembali ke probe nyata). */
    internal fun setNetworkOnlineProbeForTest(probe: (() -> Boolean)?) { networkOnlineProbe = probe }

    /** True bila konfirmasi ulang offline sedang tertunda. */
    internal fun offlineConfirmPendingForTest(): Boolean = offlineConfirmRunnable != null
}
