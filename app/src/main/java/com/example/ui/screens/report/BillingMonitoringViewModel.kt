package com.example.ui.screens.report

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.network.BillingDailyTrendDto
import com.example.data.network.BillingMonitoringSummaryDto
import com.example.data.repository.BmaxRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.example.data.repository.DashboardStats
import com.example.data.repository.DataSyncManager
import com.example.data.repository.RefreshEvent
import com.example.data.repository.SyncState

enum class BillingMonitoringTimeRange(val displayName: String) {
    REALTIME_24H("24 Jam"),
    WEEK_7D("7 Hari"),
    MONTH_30D("30 Hari"),
    THIS_MONTH("Bulan Ini"),
    LAST_MONTH("Bulan Lalu")
}

data class BillingMonitoringUiState(
    val isLoading: Boolean = true,
    val isLiveStreaming: Boolean = true,
    val timeRange: BillingMonitoringTimeRange = BillingMonitoringTimeRange.THIS_MONTH,
    val summary: BillingMonitoringSummaryDto = BillingMonitoringSummaryDto(),
    val trend: List<BillingDailyTrendDto> = emptyList(),
    val error: String? = null,
    val isOffline: Boolean = false,
    val isInForeground: Boolean = true,
    val syncState: SyncState = SyncState.OFFLINE,
    val lastSyncTime: String = "-",
    val lastMonitoringRefreshTime: String = "-"
)

class BillingMonitoringViewModel(
    private val repository: BmaxRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(BillingMonitoringUiState())
    val uiState: StateFlow<BillingMonitoringUiState> = _uiState.asStateFlow()

    private var syncJob: Job? = null
    private var monitoringPollingJob: Job? = null
    private val refreshMutex = Mutex()
    private val displayTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    companion object {
        // Lightweight server-side aggregate refresh for this screen. The screen never downloads
        // the full billing dataset during polling.
        private const val MONITORING_REFRESH_INTERVAL_MS = 10_000L

        // Header HTTP (mis. Authorization: Bearer ...) tidak boleh sampai ke UI apa adanya.
        // Dua pola: token bearer dibusur pertama (bisa muncul tanpa label header),
        // lalu label header sensitif beserta nilainya.
        private val bearerTokenPattern = Regex("(?i)bearer\\s+\\S+")
        private val sensitiveHeaderPattern = Regex(
            "(?i)(authorization|apikey|api[_-]key|cookie|set-cookie|service[_-]role|access[_-]token|refresh[_-]token)\\s*[:=]\\s*\\S+"
        )

        /** Sanitasi pesan error untuk UI: satu baris, tanpa header/token, dibatasi panjangnya. */
        internal fun sanitizeError(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val first = raw.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return null
            val redacted = sensitiveHeaderPattern.replace(
                bearerTokenPattern.replace(first, "Bearer ***"),
                "$1=***"
            )
            return if (redacted.length > 140) redacted.take(140) + "…" else redacted
        }
    }

    init {
        loadData()
        startMonitoringPolling()
        startListeningToSyncEvents()
    }

    /** UI (ReportScreen) melaporkan foreground/background: stop polling di background,
     *  refresh 1x saat kembali foreground. */
    fun onScreenResumed() {
        if (!_uiState.value.isInForeground) {
            _uiState.update { it.copy(isInForeground = true) }
            if (_uiState.value.isLiveStreaming) loadData()
            startMonitoringPolling()
        }
    }

    fun onScreenPaused() {
        if (_uiState.value.isInForeground) {
            _uiState.update { it.copy(isInForeground = false) }
            monitoringPollingJob?.cancel()
            monitoringPollingJob = null
        }
    }

    fun setTimeRange(range: BillingMonitoringTimeRange) {
        if (_uiState.value.timeRange == range) return
        _uiState.update { it.copy(timeRange = range, isLoading = true, error = null) }
        loadData()
    }

    fun toggleLiveStreaming() {
        val newState = !_uiState.value.isLiveStreaming
        _uiState.update { it.copy(isLiveStreaming = newState) }

        if (newState) {
            loadData() // Refresh data when re-enabled
        }
    }

    fun refresh() {
        loadData()
    }

    private fun startMonitoringPolling() {
        monitoringPollingJob?.cancel()
        monitoringPollingJob = viewModelScope.launch {
            while (true) {
                delay(MONITORING_REFRESH_INTERVAL_MS)
                // Anti-overlap: jangan memulai refresh baru bila request sebelumnya masih berjalan.
                if (_uiState.value.isLiveStreaming && _uiState.value.isInForeground && !_uiState.value.isLoading) {
                    // Perlombaan berkala berjalan senyap: state "Memuat..." hanya untuk
                    // pemuatan pertama / pergantian rentang, bukan untuk setiap polling.
                    loadData(silent = true)
                }
            }
        }
    }

    /**
     * Satu siklus refresh monitoring: tren harian + ringkasan KPI. Keduanya dihitung oleh
     * agregat server-side, sehingga perangkat tidak pernah mengunduh daftar billing.
     *
     * Sumber KPI (berurutan, tanpa mengubah data menjadi 0 saat gagal):
     *   1. RPC get_billing_monitoring_summary (paling lengkap, bila function di server sehat).
     *   2. Turunan dari tren harian (agregat server-side yang sama) - nilai per kategori tetap
     *      berasal dari database.
     */
    private fun loadData(silent: Boolean = false) {
        viewModelScope.launch {
            refreshMutex.withLock {
                if (!silent) {
                    _uiState.update { it.copy(isLoading = true) }
                }

                val range = _uiState.value.timeRange
                val now = LocalDateTime.now()

                val (start, end) = getTimestamps(range, now)
                val (prevStart, prevEnd) = getPreviousTimestamps(range, now)

                val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
                val zone = ZoneId.systemDefault()

                val startStr = start.atZone(zone).format(formatter)
                val endStr = end.atZone(zone).format(formatter)
                val prevStartStr = prevStart?.atZone(zone)?.format(formatter)
                val prevEndStr = prevEnd?.atZone(zone)?.format(formatter)

                try {
                    // 1) Tren harian: agregat server-side per tanggal (total, pelanggan, paid,
                    //    unpaid, dan nominal per kategori).
                    val trendResult = fetchTrendWithRetry(startStr, endStr)
                    val trendRows = trendResult.getOrNull()
                    val prevTrendRows = if (prevStartStr != null && prevEndStr != null) {
                        fetchTrendWithRetry(prevStartStr, prevEndStr).getOrNull()
                    } else {
                        null
                    }

                    // 2) Ringkasan KPI. Bila RPC monitoring belum sehat di server, KPI diturunkan
                    //    dari tren harian yang baru saja dibaca - bukan dari nol dan bukan dari cache.
                    var summary = repository
                        .getBillingMonitoringSummary(startStr, endStr, prevStartStr, prevEndStr)
                        .getOrNull()

                    if (summary == null && trendRows != null) {
                        val derived = deriveSummaryFromTrend(
                            current = trendRows,
                            previous = prevTrendRows ?: emptyList(),
                            retained = _uiState.value.summary
                        )
                        // Tren harian hanya memuat nominal per kategori; jumlah pelanggan per
                        // kategori diambil dari agregat operasional existing (scope role yang sama).
                        summary = derived.withCategoryCustomerCounts(
                            opStats = repository.getOperationalDashboardStats().getOrNull()
                        )
                    }

                    if (summary != null || trendRows != null) {
                        val refreshedAt = LocalDateTime.now().format(displayTimeFormatter)
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                summary = summary ?: it.summary,
                                trend = trendRows ?: it.trend,
                                error = null,
                                isOffline = false,
                                syncState = SyncState.LIVE,
                                lastMonitoringRefreshTime = refreshedAt
                            )
                        }
                    } else {
                        // ERROR != ZERO: seluruh sumber gagal. Data valid terakhir dipertahankan
                        // dan status jujur berubah; KPI tidak di-nol-kan.
                        val rawMsg = trendResult.exceptionOrNull()?.message
                            ?: "Tidak dapat memuat data monitoring."
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                error = sanitizeError(rawMsg) ?: "Tidak dapat memuat data monitoring.",
                                isOffline = true,
                                syncState = SyncState.OFFLINE
                            )
                        }
                    }
                } catch (e: Exception) {
                    // Data valid terakhir TIDAK dihapus saat error; hanya status yang berubah.
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = sanitizeError(e.message) ?: "Terjadi kesalahan yang tidak terduga.",
                            isOffline = true,
                            syncState = SyncState.OFFLINE
                        )
                    }
                }
            }
        }
    }

    /**
     * RPC tren harian bisa gagal pada panggilan pertama setelah plan-nya kedaluwarsa
     * (statement timeout server-side). Percobaan kedua memakai plan yang sudah hangat,
     * jadi satu retry singkat sudah cukup dan tidak pernah menjadi loop.
     */
    private suspend fun fetchTrendWithRetry(
        startDate: String,
        endDate: String
    ): Result<List<BillingDailyTrendDto>> {
        val first = repository.getBillingDailyTrend(startDate, endDate)
        if (first.isSuccess) return first
        delay(700)
        return repository.getBillingDailyTrend(startDate, endDate)
    }

    private fun startListeningToSyncEvents() {
        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            // Status monitoring ditentukan oleh hasil request monitoring itu sendiri. Status
            // sinkronisasi global tidak boleh menurunkan LIVE menjadi OFFLINE selama data
            // monitoring terakhir masih valid.
            launch {
                DataSyncManager.syncState.collect { state ->
                    if (_uiState.value.isLoading) return@collect
                    if (state == SyncState.OFFLINE && _uiState.value.lastMonitoringRefreshTime == "-") {
                        _uiState.update {
                            it.copy(syncState = SyncState.OFFLINE, isOffline = true)
                        }
                    }
                }
            }

            // Observe last sync time
            launch {
                DataSyncManager.lastSyncTime.collect { time ->
                    _uiState.update { it.copy(lastSyncTime = time) }
                }
            }

            // Observe refresh events
            launch {
                DataSyncManager.refreshEvents.collect { event ->
                    if (event == RefreshEvent.BILLINGS || event == RefreshEvent.DASHBOARD) {
                        if (_uiState.value.isLiveStreaming) loadData()
                    }
                }
            }
        }
    }

    private fun getTimestamps(range: BillingMonitoringTimeRange, now: LocalDateTime): Pair<LocalDateTime, LocalDateTime> {
        return when (range) {
            BillingMonitoringTimeRange.REALTIME_24H -> Pair(now.minusHours(24), now)
            BillingMonitoringTimeRange.WEEK_7D -> Pair(now.minusDays(7), now)
            BillingMonitoringTimeRange.MONTH_30D -> Pair(now.minusDays(30), now)
            BillingMonitoringTimeRange.THIS_MONTH -> Pair(
                LocalDate.of(now.year, now.month, 1).atStartOfDay(),
                now
            )
            BillingMonitoringTimeRange.LAST_MONTH -> {
                val lastMonthDate = now.minusMonths(1)
                val lastMonthEnd = LocalDate.of(lastMonthDate.year, lastMonthDate.month, lastMonthDate.month.length(lastMonthDate.toLocalDate().isLeapYear)).atTime(23, 59, 59)
                Pair(
                    LocalDate.of(lastMonthDate.year, lastMonthDate.month, 1).atStartOfDay(),
                    lastMonthEnd
                )
            }
        }
    }

    private fun getPreviousTimestamps(range: BillingMonitoringTimeRange, now: LocalDateTime): Pair<LocalDateTime?, LocalDateTime?> {
        return when (range) {
            BillingMonitoringTimeRange.REALTIME_24H -> Pair(now.minusHours(48), now.minusHours(24))
            BillingMonitoringTimeRange.WEEK_7D -> Pair(now.minusDays(14), now.minusDays(7))
            BillingMonitoringTimeRange.MONTH_30D -> Pair(now.minusDays(60), now.minusDays(30))
            BillingMonitoringTimeRange.THIS_MONTH -> {
                // Same days length but last month (e.g. 1-15 Sept vs 1-15 Aug)
                val lastMonthSameDay = now.minusMonths(1)
                Pair(
                    LocalDate.of(lastMonthSameDay.year, lastMonthSameDay.month, 1).atStartOfDay(),
                    lastMonthSameDay
                )
            }
            BillingMonitoringTimeRange.LAST_MONTH -> {
                // The month before last month
                val twoMonthsAgo = now.minusMonths(2)
                val twoMonthsAgoEnd = LocalDate.of(twoMonthsAgo.year, twoMonthsAgo.month, twoMonthsAgo.month.length(twoMonthsAgo.toLocalDate().isLeapYear)).atTime(23, 59, 59)
                Pair(
                    LocalDate.of(twoMonthsAgo.year, twoMonthsAgo.month, 1).atStartOfDay(),
                    twoMonthsAgoEnd
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        syncJob?.cancel()
        monitoringPollingJob?.cancel()
    }
}

/**
 * Ringkasan KPI yang diturunkan dari baris tren harian (hasil agregat server-side untuk rentang
 * yang sama). Setiap baris billing hanya masuk ke satu tanggal, sehingga penjumlahan per tanggal
 * tidak menghitung pelanggan/nominal dua kali.
 *
 * Field yang tidak tersedia di tren harian (jumlah pelanggan per kategori) dipertahankan dari
 * nilai valid terakhir - tidak di-nol-kan.
 */
internal fun deriveSummaryFromTrend(
    current: List<BillingDailyTrendDto>,
    previous: List<BillingDailyTrendDto>,
    retained: BillingMonitoringSummaryDto
): BillingMonitoringSummaryDto {
    val cTotal = current.sumOf { it.totalAmount }
    val pTotal = previous.sumOf { it.totalAmount }
    val cCustomers = current.sumOf { it.customerCount }
    val pCustomers = previous.sumOf { it.customerCount }

    val cPaid = current.sumOf { it.paidAmount }
    val cUnpaid = current.sumOf { it.unpaidAmount }

    val cPreventive = current.sumOf { it.preventiveAmount }
    val pPreventive = previous.sumOf { it.preventiveAmount }
    val cCorrective = current.sumOf { it.correctiveAmount }
    val pCorrective = previous.sumOf { it.correctiveAmount }
    val cIntersection = current.sumOf { it.intersectionAmount }
    val pIntersection = previous.sumOf { it.intersectionAmount }

    fun pct(cur: Double, prev: Double): Double = if (prev > 0) ((cur - prev) / prev) * 100.0 else 0.0
    fun pctL(cur: Long, prev: Long): Double = if (prev > 0) ((cur - prev).toDouble() / prev.toDouble()) * 100.0 else 0.0

    return retained.copy(
        currentTotal = cTotal,
        previousTotal = pTotal,
        difference = cTotal - pTotal,
        percentage = pct(cTotal, pTotal),

        currentCustomers = cCustomers,
        previousCustomers = pCustomers,
        customerDifference = cCustomers - pCustomers,
        customerPercentage = pctL(cCustomers, pCustomers),

        currentPaid = cPaid,
        currentUnpaid = cUnpaid,

        currentPreventive = cPreventive,
        previousPreventive = pPreventive,
        preventiveDifference = cPreventive - pPreventive,
        preventivePercentage = pct(cPreventive, pPreventive),

        currentCorrective = cCorrective,
        previousCorrective = pCorrective,
        correctiveDifference = cCorrective - pCorrective,
        correctivePercentage = pct(cCorrective, pCorrective),

        currentIntersection = cIntersection,
        previousIntersection = pIntersection,
        intersectionDifference = cIntersection - pIntersection,
        intersectionPercentage = pct(cIntersection, pIntersection)
    )
}

/**
 * Jumlah pelanggan per kategori tidak tersedia di tren harian, sehingga dilengkapi dari agregat
 * operasional server-side existing. Aturannya:
 *   * rentang benar-benar kosong -> nol menyeluruh (bukan nol nominal dengan jumlah pelanggan
 *     dari periode lain);
 *   * agregat operasional gagal -> nilai valid terakhir dipertahankan (error != zero).
 */
internal fun BillingMonitoringSummaryDto.withCategoryCustomerCounts(
    opStats: DashboardStats?
): BillingMonitoringSummaryDto {
    return when {
        currentCustomers <= 0L -> copy(
            currentPreventiveCustomers = 0,
            currentCorrectiveCustomers = 0,
            currentIntersectionCustomers = 0
        )
        opStats != null -> copy(
            currentPreventiveCustomers = opStats.preventif_count,
            currentCorrectiveCustomers = opStats.korektif_count,
            currentIntersectionCustomers = opStats.irisan_count
        )
        else -> this
    }
}

/**
 * Pemetaan cadangan dari agregat operasional existing (get_operational_dashboard_stats,
 * scope role + periode aktif yang sama) bila nilai per kategori perlu dilengkapi dari server
 * dan RPC monitoring belum tersedia.
 */
private fun DashboardStats.toMonitoringSummary(previous: BillingMonitoringSummaryDto): BillingMonitoringSummaryDto {
    return previous.copy(
        currentTotal = total_amount.toDouble(),
        currentCustomers = total_customers,
        currentPaid = paid_amount.toDouble(),
        currentUnpaid = unpaid_amount.toDouble(),
        currentPaidCustomers = paid_customers,
        currentUnpaidCustomers = unpaid_customers,
        currentPreventive = preventif_amount.toDouble(),
        currentPreventiveCustomers = preventif_count,
        currentCorrective = korektif_amount.toDouble(),
        currentCorrectiveCustomers = korektif_count,
        currentIntersection = irisan_amount.toDouble(),
        currentIntersectionCustomers = irisan_count
    )
}
