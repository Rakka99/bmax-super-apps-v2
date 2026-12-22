package com.example.data.repository

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.*
import android.util.Log

enum class SyncState {
    OFFLINE, SYNCING, LIVE
}

enum class RefreshEvent {
    CUSTOMERS, BILLINGS, PAYMENTS, PDIL, TASKS, DASHBOARD
}

object DataSyncManager {
    /**
     * Polling sekarang fallback saja: Realtime `postgres_changes` pada `public.billings` adalah
     * mekanisme utama update status. Interval normal diperpanjang 6x (30s -> 3 menit) supaya
     * koneksi/query lebih hemat; backoff gagal tetap maks 2 menit.
     */
    const val DATA_REFRESH_INTERVAL = 30_000L
    const val FALLBACK_REFRESH_INTERVAL = 180_000L
    const val MAX_REFRESH_INTERVAL = 120_000L

    private val _syncState = MutableStateFlow(SyncState.OFFLINE)
    val syncState: StateFlow<SyncState> = _syncState

    private val _lastSyncTime = MutableStateFlow("-")
    val lastSyncTime: StateFlow<String> = _lastSyncTime

    private val _refreshEvents = MutableSharedFlow<RefreshEvent>(extraBufferCapacity = 10)
    val refreshEvents: SharedFlow<RefreshEvent> = _refreshEvents

    private var pollingJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var bmaxRepository: BmaxRepository? = null

    fun initialize(repository: BmaxRepository) {
        bmaxRepository = repository
    }

    fun startPolling() {
        if (pollingJob?.isActive == true) return
        Log.d("DataSyncManager", "SYNC START: DataSyncManager polling started")

        pollingJob = scope.launch {
            // Tunda refresh PERTAMA: Realtime mengirim perubahan status jauh lebih cepat, jadi
            // polling cukup menyusul sebagai fallback dan tidak perlu jalan di menit pertama.
            delay(FALLBACK_REFRESH_INTERVAL)
            var currentInterval = FALLBACK_REFRESH_INTERVAL
            while (isActive) {
                val success = performRefreshAll()
                // Interval berikutnya dihitung SETELAH refresh selesai dan delay DULU sebelum siklus
                // berikutnya. Pola lama (delay -> refresh) membagi dengan nol saat interval mencapai
                // backoff maksimum dan mengubah backoff menjadi loop tanpa jeda.
                //
                // Realtime-first: kalau channel status tagihan hidup, polling diperpanjang menjadi
                // fallback jarang (3 menit). Kalau Realtime tidak tersambung, kembali ke 30 detik
                // supaya status tetap segar tanpa channel.
                currentInterval = if (success) {
                    if (bmaxRepository?.realtimeStatusConnected?.value == true) {
                        FALLBACK_REFRESH_INTERVAL
                    } else {
                        DATA_REFRESH_INTERVAL
                    }
                } else {
                    (currentInterval * 2).coerceAtMost(MAX_REFRESH_INTERVAL)
                }
                delay(currentInterval)
            }
        }
    }

    fun stopPolling() {
        Log.d("DataSyncManager", "SYNC STOP: DataSyncManager polling stopped")
        pollingJob?.cancel()
        pollingJob = null
        _syncState.value = SyncState.OFFLINE
    }

    suspend fun refreshAll() {
        performRefreshAll()
    }

    suspend fun refreshCustomers() {
        Log.d("DataSyncManager", "SYNC: Manual refreshCustomers")
        // Sweep penuh dipaksa di sini (tarik ulang seluruh daftar pelanggan di latar belakang),
        // bukan tarik sinkron maxPages=10000 yang dulu memblokir pemanggil sampai selesai.
        if (bmaxRepository?.currentUser?.value?.role == UserRole.BILLER) {
            bmaxRepository?.loadOperationalCustomers(maxPages = 10_000, pageSize = 100, forceBackgroundSweep = true)
        }
        _refreshEvents.emit(RefreshEvent.CUSTOMERS)
    }

    /**
     * Dipanggil saat perubahan `billings.status` tiba lewat Realtime: layar yang menampilkan daftar
     * tagihan memuat ulang dananya dari database (database > cache) tanpa menunggu siklus polling.
     * Hanya memakai ulang event refresh existing — tidak membuat mekanisme sinkronisasi kedua.
     */
    fun notifyBillingStatusChanged() {
        _refreshEvents.tryEmit(RefreshEvent.BILLINGS)
    }

    suspend fun refreshBillings() {
        Log.d("DataSyncManager", "SYNC: Manual refreshBillings")
        bmaxRepository?.refreshDataFromBackend()
        _refreshEvents.emit(RefreshEvent.BILLINGS)
    }

    suspend fun refreshPayments() {
        Log.d("DataSyncManager", "SYNC: Manual refreshPayments")
        bmaxRepository?.refreshDataFromBackend()
        _refreshEvents.emit(RefreshEvent.PAYMENTS)
    }

    suspend fun refreshPdil() {
        Log.d("DataSyncManager", "SYNC: Manual refreshPdil")
        bmaxRepository?.refreshDataFromBackend()
        _refreshEvents.emit(RefreshEvent.PDIL)
    }

    suspend fun refreshTasks() {
        Log.d("DataSyncManager", "SYNC: Manual refreshTasks")
        bmaxRepository?.refreshDataFromBackend()
        _refreshEvents.emit(RefreshEvent.TASKS)
    }

    private suspend fun performRefreshAll(): Boolean {
        _syncState.value = SyncState.SYNCING
        val startTime = System.currentTimeMillis()
        Log.d("DataSyncManager", "SYNC START: performRefreshAll")
        
        try {
            val hasAuth = bmaxRepository?.isAuthenticated() == true
            if (!hasAuth) {
                Log.w("DataSyncManager", "SYNC FAILED: Not authenticated")
                _syncState.value = SyncState.OFFLINE
                return false
            }

            bmaxRepository?.refreshDataFromBackend()
            bmaxRepository?.refreshNotificationsFromBackend()
            
            RefreshEvent.values().forEach {
                _refreshEvents.emit(it)
            }

            val endTime = System.currentTimeMillis()
            _lastSyncTime.value = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            _syncState.value = SyncState.LIVE
            
            Log.d("DataSyncManager", "SYNC SUCCESS: Duration ${endTime - startTime}ms")
            Log.d("DataSyncManager", "LAST SYNC: ${_lastSyncTime.value}")
            return true
        } catch (e: Exception) {
            val endTime = System.currentTimeMillis()
            Log.e("DataSyncManager", "SYNC FAILED: Duration ${endTime - startTime}ms. Error: ${e.message}")
            _syncState.value = SyncState.OFFLINE
            return false
        }
    }
}
