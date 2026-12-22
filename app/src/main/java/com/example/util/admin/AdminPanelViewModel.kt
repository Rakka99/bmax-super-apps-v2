package com.example.util.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.CustomerEntity
import com.example.data.local.entity.FieldVisitEntity
import com.example.data.local.entity.PaymentEntity
import com.example.data.local.entity.SyncQueueEntity
import com.example.data.repository.AdminBillerDto
import com.example.data.repository.BillerBillingRanking
import com.example.data.repository.BmaxRepository
import com.example.data.repository.UserRole
import com.example.data.repository.WilayahMasterNames
import com.example.util.UlpIdentity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * ViewModel Admin Panel — MERANGKUM data yang sudah ada (Room + state realtime + health
 * backend) menjadi KPI, grafik, monitoring, GPS, dan system health.
 *
 * Prinsip (§46–47):
 *  - HANYA MEMBACA: tidak ada penulisan status/nominal tagihan; RPTAG = `billAmount` murni
 *    (tanpa admin PLN — §3), total invoice tetap dari `CustomerEntity.totalTagihan` kanonik.
 *  - GPS memakai lokasi kunjungan lapangan NYATA; lokasi lama TIDAK disebut LIVE (§12, §44).
 *  - Perubahan tampil mengikuti Room Flow → otomatis tanpa refresh manual (§6).
 */
class AdminPanelViewModel(private val repository: BmaxRepository) : ViewModel() {

    // ---------------------------------------------------------------------------------
    // Filter global (periode, wilayah, biller, kategori, pencarian)
    // ---------------------------------------------------------------------------------
    val filter = MutableStateFlow(AdminCustomerFilter())

    // Health backend (server) — diambil sekali saat panel dibuka.
    private val healthHealthy = MutableStateFlow<Boolean?>(null)
    private val healthCheckedAt = MutableStateFlow<String?>(null)
    private val healthPendingSync = MutableStateFlow<Long?>(null)
    private val healthPeriod = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            runCatching { repository.fetchProductionHealth() }.onSuccess { result ->
                result.getOrNull()?.let { dto ->
                    healthHealthy.value = dto.healthy
                    healthCheckedAt.value = dto.checked_at.ifBlank { null }
                    healthPendingSync.value = dto.pending_sync
                    healthPeriod.value = dto.current_period.ifBlank { null }
                } ?: run { healthHealthy.value = null }
            }
        }
    }

    // ---------------------------------------------------------------------------------
    // Baris pelanggan (dari Room) — denormalisasi + wilayah NYATA per biller (server)
    // ---------------------------------------------------------------------------------

    /**
     * Region pelanggan = wilayah biller pelaksana dari server (`AdminBillerDto.region_id`,
     * fallback ulp_id). Tanpa region server → "-" (belum terpetakan;
     * supervisor scope TIDAK menebak-nebak wilayah — §62).
     */
    private fun regionFor(billerName: String): String {
        val dto = users.value.firstOrNull {
            it.username.equals(billerName, true) || it.full_name.equals(billerName, true)
        }
        return dto?.region_id?.ifBlank { null }
            ?: dto?.ulp_id?.ifBlank { null }
            ?: "-"
    }

    private val rowsFlow = repository.allCustomers.combine(repository.currentUser) { list, _ ->
        list.filterNot { AdminDataGuard.isTestIdpel(it.id) || AdminDataGuard.isTestPeriod(it.billPeriod) }
            .map { c -> c.toRow().copy(region = regionFor(c.billerName)) }
    }

    private fun CustomerEntity.toRow(): AdminCustomerRow = AdminCustomerRow(
        idpel = id,
        name = name,
        tariff = tariff,
        power = power,
        period = billPeriod,
        category = category.uppercase(Locale.ROOT),
        status = if (isPaid) "LUNAS" else "UNPAID",
        rptag = billAmount,
        adminPln = adminBankAmount,
        penalty = penaltyAmount,
        invoiceTotal = totalTagihan, // kanonik TagihanCalculator (RPTAG + admin + denda utk IRISAN)
        username = billerName,
        biller = billerName,
        region = "-",
        lastSyncLabel = "-"
    )

    // ---------------------------------------------------------------------------------
    // Scope dashboard (Fase 3 & 6): ADMIN=global, SUPERVISOR=wilayah unit-nya (§16, §62)
    // ---------------------------------------------------------------------------------
    val scope: StateFlow<AdminDashboardScope> = combine(
        repository.currentUser,
        repository.officerUlpName
    ) { u, ulpName ->
        val role = when (u.role) {
            UserRole.ADMIN -> UserRoleEnum.ADMIN
            UserRole.SUPERVISOR -> UserRoleEnum.SUPERVISOR
            else -> UserRoleEnum.BILLER
        }
        // `unit` tetap ID ULP untuk kecocokan baris; label memakai nama master/kode ULP.
        val displayName = if (role == UserRoleEnum.ADMIN) "" else
            UlpIdentity.displayNameOrNull(u.id, ulpName).orEmpty()
        AdminDashboardScope.forRole(role, u.unit, displayName)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AdminDashboardScope(isGlobal = true, unit = ""))

    val customerRows: StateFlow<List<AdminCustomerRow>> =
        combine(rowsFlow, filter, scope) { rows, f, s ->
            rows.filter { s.matches(it) && f.matches(it) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // =================================================================================
    // TABEL SERVER (§17) — Pelanggan & Transaksi dari RPC paginasi, bukan cache terbatas
    // ---------------------------------------------------------------------------------
    // Sebelumnya tabel panel membaca cache Room dan memotong tampilan (150 pelanggan,
    // 120 transaksi). Sekarang baris dibaca halaman demi halaman LANGSUNG dari server lewat
    // RPC yang sudah ada: `admin_list_customers` dan `admin_list_billings`.
    //  - KPI/agregat dashboard tetap memakai jalur lama (tidak diubah di sini).
    //  - phase_74: RPC pelanggan mengirim kolom tagihan (bill_*) dan menerima filter
    //    p_pay_status — chip LUNAS/UNPAID tabel Pelanggan diterapkan DI SERVER agar
    //    jumlah per biller konsisten dengan data `billings` (bukan cache lokal).
    // =================================================================================

    /** Cuplikan cache pelanggan (kunci = IDPEL) untuk memperkaya baris server. */
    @Volatile
    private var customerCache: Map<String, CustomerEntity> = emptyMap()

    private val _pelangganTable = MutableStateFlow(AdminTableState<AdminCustomerRow>())
    val pelangganTable: StateFlow<AdminTableState<AdminCustomerRow>> = _pelangganTable

    private var pelangganQuery: String = ""
    private var pelangganJob: Job? = null

    /**
     * Filter status bayar yang AKTIF di server untuk tabel Pelanggan:
     * "PAID" (LUNAS), "UNPAID", atau null (semua). Nilai dikirim apa adanya ke
     * `p_pay_status` — server membandingkan status tagihan `billings`, bukan cache.
     */
    private val _pelangganPayStatus = MutableStateFlow<String?>(null)
    val pelangganPayStatus: StateFlow<String?> = _pelangganPayStatus

    /** Ubah filter LUNAS/UNPAID tabel Pelanggan; selalu muat ulang dari halaman pertama. */
    fun setPelangganPayStatus(value: String?) {
        val next = value?.trim()?.uppercase(Locale.ROOT)?.ifBlank { null }
        if (next == _pelangganPayStatus.value) return
        _pelangganPayStatus.value = next
        loadPelanggan(reset = true)
    }

    private val _transaksiTable = MutableStateFlow(AdminTableState<AdminTransactionRow>())
    val transaksiTable: StateFlow<AdminTableState<AdminTransactionRow>> = _transaksiTable

    private var transaksiQuery: String = ""
    private var transaksiPeriod: String = ""
    private var transaksiJob: Job? = null

    /** Query/pencarian yang sedang aktif di tabel Pelanggan (dipakai UI agar tidak menembak ulang). */
    fun pelangganQueryValue(): String = pelangganQuery

    /** Filter yang sedang aktif di tabel Transaksi. */
    fun transaksiFilterValue(): Pair<String, String> = transaksiQuery to transaksiPeriod

    /**
     * Memuat tabel Pelanggan dari server. [reset] = mulai dari halaman pertama.
     * Pemuatan tambahan dilewati bila sudah di akhir data, sedang memuat, atau halaman gagal.
     */
    fun loadPelanggan(reset: Boolean, query: String? = null) {
        if (query != null) pelangganQuery = query.trim()
        val current = _pelangganTable.value
        if (!reset && (current.loading || current.loadingMore || !current.hasMore)) return
        if (!reset && current.error != null) return

        pelangganJob?.cancel()
        val offset = if (reset) 0 else AdminTablePager.nextOffset(current.items.size)
        _pelangganTable.value = current.copy(
            loading = reset,
            loadingMore = !reset,
            error = null,
            lastQuery = pelangganQuery
        )

        pelangganJob = viewModelScope.launch {
            val result = runCatching {
                repository.fetchAdminCustomers(
                    search = pelangganQuery,
                    limit = AdminTablePager.fetchLimit(),
                    offset = offset,
                    payStatus = _pelangganPayStatus.value
                )
            }.getOrElse { Result.failure(it) }

            val page = result.getOrNull()
            if (page == null) {
                _pelangganTable.value = current.copy(
                    loading = false,
                    loadingMore = false,
                    error = "Gagal memuat pelanggan dari server (admin_list_customers)."
                )
                return@launch
            }

            val mapped = page.map { dto ->
                val row = dto.toServerRow(customerCache[dto.id_pelanggan])
                if (row.region == "-") row.copy(region = regionFor(row.biller)) else row
            }
            val base = if (reset) AdminTableState<AdminCustomerRow>(lastQuery = pelangganQuery) else current
            _pelangganTable.value = base.copy(
                items = AdminTablePager.append(base.items, mapped) { it.serverKey() },
                loading = false,
                loadingMore = false,
                error = null,
                endReached = AdminTablePager.isEndReached(page.size),
                loadedPages = base.loadedPages + 1,
                lastQuery = pelangganQuery
            )
        }
    }

    fun loadMorePelanggan() = loadPelanggan(reset = false)

    /**
     * Memuat tabel Transaksi dari server (`admin_list_billings`). Filter `query` (IDPEL/nama/
     * status) dan `period` dikirim ke server, bukan disaring di klien.
     */
    fun loadTransaksi(reset: Boolean, query: String? = null, period: String? = null) {
        if (query != null) transaksiQuery = query.trim()
        if (period != null) transaksiPeriod = period.trim()
        val current = _transaksiTable.value
        if (!reset && (current.loading || current.loadingMore || !current.hasMore)) return
        if (!reset && current.error != null) return

        transaksiJob?.cancel()
        val offset = if (reset) 0 else AdminTablePager.nextOffset(current.items.size)
        _transaksiTable.value = current.copy(
            loading = reset,
            loadingMore = !reset,
            error = null,
            lastQuery = transaksiQuery
        )

        transaksiJob = viewModelScope.launch {
            val result = runCatching {
                repository.fetchAdminBillings(
                    search = transaksiQuery,
                    period = transaksiPeriod,
                    limit = AdminTablePager.fetchLimit(),
                    offset = offset
                )
            }.getOrElse { Result.failure(it) }

            val page = result.getOrNull()
            if (page == null) {
                _transaksiTable.value = current.copy(
                    loading = false,
                    loadingMore = false,
                    error = "Gagal memuat transaksi dari server (admin_list_billings)."
                )
                return@launch
            }

            val mapped = page.map { it.toTransactionRow() }
            val base = if (reset) AdminTableState<AdminTransactionRow>(lastQuery = transaksiQuery) else current
            _transaksiTable.value = base.copy(
                items = AdminTablePager.append(base.items, mapped) { it.key },
                loading = false,
                loadingMore = false,
                error = null,
                endReached = AdminTablePager.isEndReached(page.size),
                loadedPages = base.loadedPages + 1,
                lastQuery = transaksiQuery
            )
        }
    }

    fun loadMoreTransaksi() = loadTransaksi(reset = false)

    /** Ringkasan baris transaksi yang SUDAH dimuat (bukan KPI total sistem — §17). */
    val transaksiSummary: StateFlow<AdminLoadedSummary> =
        _transaksiTable.map { AdminLoadedSummary.of(it.items) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AdminLoadedSummary())

    // ---------------------------------------------------------------------------------
    // MONITORING per-Biller dari SERVER (`app_get_biller_ranking`, angka per biller dihitung
    // server). Bukan agregat cache lokal.
    // ---------------------------------------------------------------------------------
    val billerRankings: StateFlow<List<BillerBillingRanking>> = repository.billerBillingRankings

    fun refreshBillerRankings() {
        viewModelScope.launch { runCatching { repository.fetchBillerRanking() } }
    }

    // =================================================================================
    // MONITORING (§6) — TUJUH TAB, SELURUHNYA SUMBER SERVER
    // ---------------------------------------------------------------------------------
    //  Real-time          : feed event sesi + FAKTA langganan Realtime sempit (periode aktif)
    //  Per Biller         : RPC app_get_biller_ranking
    //  Per Bulan          : RPC get_billing_daily_trend (titik harian server → agregat bulan)
    //  Per Wilayah        : ranking server dikelompokkan dengan wilayah biller dari server
    //  Status Tagihan     : KPI periode server (scope role, tanpa hitung ulang di klien)
    //  Aktivitas Biller   : RPC admin_list_billings (filter biller/periode, paginasi)
    //  Status Sinkronisasi: antrean Room + pending_sync server + fakta langganan
    // Tidak ada tab yang mengarang angka dari cache lokal: nilai yang tidak dikirim server
    // ditampilkan "—", konsistensi angka server yang janggal DITAMPILKAN sebagai peringatan.
    // =================================================================================

    /** Definisi tujuh tab (satu sumber urutan & sumber data untuk UI). */
    val monitoringTabs: List<AdminMonitoringTabs.Tab> = AdminMonitoringTabs.TABS

    /** Periode aktif dari DATABASE (fallback cache) — dasar filter langganan & KPI periode. */
    val monitoringPeriod: StateFlow<String> = repository.activeBillingPeriod

    /** Periode aktif: dari state dulu, kalau belum ada dibaca dari server (max billings.period). */
    private suspend fun currentMonitoringPeriod(): String {
        val local = repository.activeBillingPeriod.value.trim()
        if (local.isNotBlank()) return local
        // RPC periode bisa gagal (offline); hasilnya dikosongkan dan UI menyatakan "belum diketahui".
        return runCatching { repository.fetchActiveBillingPeriod().getOrNull() }
            .getOrNull()
            .orEmpty()
            .trim()
    }

    // --- Tab Real-time: kendali langganan sempit ---

    /** Fakta langganan Realtime sempit (state, kanal, filter, jumlah event, error) apa adanya. */
    val monitoringWatch: StateFlow<BmaxRepository.MonitoringWatchFact> = repository.monitoringWatch

    /** Membuka langganan sempit untuk periode aktif (dipanggil saat halaman Monitoring tampil). */
    fun openMonitoringWatch() {
        viewModelScope.launch {
            val period = currentMonitoringPeriod()
            // Periode kosong TIDAK membuka kanal tanpa filter; statusnya dilaporkan sebagai IDLE.
            repository.startMonitoringWatch(period)
        }
    }

    /** Menutup langganan sempit saat halaman Monitoring ditinggalkan. */
    fun closeMonitoringWatch() = repository.stopMonitoringWatch()

    // --- Tab Per Bulan ---

    data class TrendState(
        val monthly: List<AdminMonitoringTabs.MonthlyStat> = emptyList(),
        val range: AdminMonitoringTabs.TrendRange? = null,
        val loading: Boolean = false,
        val error: String? = null,
        /** True bila server belum mengirim kolom RPTAG (mis. phase_60 belum diterapkan). */
        val rptagUnavailable: Boolean = false,
        val loadedAtMs: Long = 0L
    )

    private val _monitoringTrend = MutableStateFlow(TrendState())
    val monitoringTrend: StateFlow<TrendState> = _monitoringTrend
    private var trendJob: Job? = null

    /** Memuat tren harian server [monthsBack] bulan terakhir lalu mengelompokkannya per bulan. */
    fun loadMonitoringTrend(monthsBack: Int = 6) {
        val range = AdminMonitoringTabs.trendRange(monthsBack, System.currentTimeMillis())
        _monitoringTrend.value = _monitoringTrend.value.copy(loading = true, error = null, range = range)
        trendJob?.cancel()
        trendJob = viewModelScope.launch {
            val result = runCatching { repository.getBillingDailyTrend(range.startIso, range.endIso) }
                .getOrElse { Result.failure(it) }
            val rows = result.getOrNull()
            if (rows == null) {
                _monitoringTrend.value = _monitoringTrend.value.copy(
                    loading = false,
                    error = "Gagal membaca tren harian server (get_billing_daily_trend) untuk ${range.label}."
                )
                return@launch
            }
            val points = rows.map { dto ->
                AdminMonitoringTabs.TrendPoint(
                    dateVal = dto.dateVal,
                    customerCount = dto.customerCount,
                    // null dibiarkan null: nominal bulan TIDAK dihitung dari kolom lain.
                    totalRptag = AdminMonitoringTabs.roundAmount(dto.totalRptag),
                    paidRptag = AdminMonitoringTabs.roundAmount(dto.paidRptag),
                    unpaidRptag = AdminMonitoringTabs.roundAmount(dto.unpaidRptag)
                )
            }
            val monthly = AdminMonitoringTabs.monthlyStats(points)
            _monitoringTrend.value = TrendState(
                monthly = monthly,
                range = range,
                loading = false,
                error = null,
                rptagUnavailable = monthly.isNotEmpty() && monthly.all { it.rptagMissingDays > 0 },
                loadedAtMs = System.currentTimeMillis()
            )
        }
    }

    // --- Tab Status Tagihan ---

    data class PeriodKpiState(
        val input: AdminMonitoringTabs.StatusInput? = null,
        val rows: List<AdminMonitoringTabs.StatusTagihanRow> = emptyList(),
        val warnings: List<String> = emptyList(),
        val loading: Boolean = false,
        val error: String? = null,
        val loadedAtMs: Long = 0L
    )

    private val _monitoringKpi = MutableStateFlow(PeriodKpiState())
    val monitoringKpi: StateFlow<PeriodKpiState> = _monitoringKpi
    private var kpiJob: Job? = null

    /** KPI periode dari server (scope role) → rincian status + peringatan konsistensi. */
    fun loadMonitoringKpi(period: String? = null) {
        _monitoringKpi.value = _monitoringKpi.value.copy(loading = true, error = null)
        kpiJob?.cancel()
        kpiJob = viewModelScope.launch {
            val target = period?.trim().orEmpty().ifBlank { currentMonitoringPeriod() }
            if (target.isBlank()) {
                _monitoringKpi.value = _monitoringKpi.value.copy(
                    loading = false,
                    error = "Periode aktif belum diketahui (database belum terbaca); KPI periode tidak dimuat."
                )
                return@launch
            }
            val result = runCatching { repository.getMonitoringPeriodKpi(target) }
                .getOrElse { Result.failure(it) }
            val kpi = result.getOrNull()
            if (kpi == null) {
                _monitoringKpi.value = _monitoringKpi.value.copy(
                    loading = false,
                    error = "Gagal membaca KPI periode $target dari server. Angka lama dipertahankan."
                )
                return@launch
            }
            val input = AdminMonitoringTabs.statusInput(kpi)
            _monitoringKpi.value = PeriodKpiState(
                input = input,
                rows = AdminMonitoringTabs.statusTagihanRows(input),
                warnings = AdminMonitoringTabs.statusTagihanWarnings(input),
                loading = false,
                error = null,
                loadedAtMs = System.currentTimeMillis()
            )
        }
    }

    // (Tab Per Wilayah didefinisikan setelah daftar user server dimuat — lihat bagian
    //  "Per Wilayah" di dekat [repositoryTriggerSync], karena peta wilayah berasal dari
    //  `admin_list_billers` yang dimuat lewat `_users`.)

    // --- Tab Aktivitas Biller ---

    private val _aktivitasTable = MutableStateFlow(AdminTableState<AdminTransactionRow>())
    val aktivitasTable: StateFlow<AdminTableState<AdminTransactionRow>> = _aktivitasTable

    private var aktivitasBiller: String = ""
    private var aktivitasPeriod: String = ""
    private var aktivitasJob: Job? = null

    /** Filter aktif tab Aktivitas Biller (biller, periode) — dikirim ke server. */
    fun aktivitasFilterValue(): Pair<String, String> = aktivitasBiller to aktivitasPeriod

    /**
     * Aktivitas biller = baris tagihan dari `admin_list_billings` dengan filter yang dikirim ke
     * server. Urutan baris adalah urutan server (tidak diurut ulang di klien supaya tidak
     * terkesan ada kolom waktu yang sebenarnya tidak dikirim RPC).
     */
    fun loadAktivitas(reset: Boolean, biller: String? = null, period: String? = null) {
        if (biller != null) aktivitasBiller = biller.trim()
        if (period != null) aktivitasPeriod = period.trim()
        val current = _aktivitasTable.value
        if (!reset && (current.loading || current.loadingMore || !current.hasMore)) return
        if (!reset && current.error != null) return

        aktivitasJob?.cancel()
        val offset = if (reset) 0 else AdminTablePager.nextOffset(current.items.size)
        _aktivitasTable.value = current.copy(loading = reset, loadingMore = !reset, error = null, lastQuery = aktivitasBiller)

        aktivitasJob = viewModelScope.launch {
            val result = runCatching {
                repository.fetchAdminBillings(
                    search = aktivitasBiller,
                    period = aktivitasPeriod,
                    limit = AdminTablePager.fetchLimit(),
                    offset = offset
                )
            }.getOrElse { Result.failure(it) }

            val page = result.getOrNull()
            if (page == null) {
                _aktivitasTable.value = current.copy(
                    loading = false,
                    loadingMore = false,
                    error = "Gagal memuat aktivitas biller dari server (admin_list_billings)."
                )
                return@launch
            }
            val mapped = page.map { it.toTransactionRow() }
            val base = if (reset) AdminTableState<AdminTransactionRow>(lastQuery = aktivitasBiller) else current
            _aktivitasTable.value = base.copy(
                items = AdminTablePager.append(base.items, mapped) { it.key },
                loading = false,
                loadingMore = false,
                error = null,
                endReached = AdminTablePager.isEndReached(page.size),
                loadedPages = base.loadedPages + 1,
                lastQuery = aktivitasBiller
            )
        }
    }

    fun loadMoreAktivitas() = loadAktivitas(reset = false)

    /** Ringkasan baris aktivitas yang sudah dimuat (label cakupan, BUKAN KPI). */
    val aktivitasSummary: StateFlow<AdminLoadedSummary> =
        _aktivitasTable.map { AdminLoadedSummary.of(it.items) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AdminLoadedSummary())

    // --- Penyegaran sempit saat event Realtime masuk ---

    /**
     * Menyegarkan HANYA tab yang memakai sumber data yang berubah (§6). Dipanggil UI setelah
     * event Realtime periode aktif diterapkan; tab lain tidak ditembak ulang ke server.
     */
    fun refreshMonitoringTab(tabId: String) {
        when (tabId) {
            AdminMonitoringTabs.PER_BILLER, AdminMonitoringTabs.PER_WILAYAH -> refreshBillerRankings()
            AdminMonitoringTabs.PER_BULAN -> loadMonitoringTrend()
            AdminMonitoringTabs.STATUS_TAGIHAN -> loadMonitoringKpi()
            AdminMonitoringTabs.AKTIVITAS_BILLER -> loadAktivitas(reset = true)
            else -> Unit
        }
    }

    /** Pemuat awal seluruh tab Monitoring (dipakai tombol Muat ulang di panel). */
    fun refreshMonitoring() {
        refreshBillerRankings()
        loadMonitoringTrend()
        loadMonitoringKpi()
    }

    init {
        // Cuplikan cache pelanggan untuk memperkaya kolom tagihan tabel Pelanggan.
        viewModelScope.launch {
            repository.allCustomers.collect { list -> customerCache = list.associateBy { it.id } }
        }
    }

    val periods: StateFlow<List<String>> =
        rowsFlow.map { rows ->
            rows.map { it.period }
                .filter { it.isNotBlank() && AdminDataGuard.isDisplayablePeriod(it) }
                .distinct()
                .sorted()
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val billerNames: StateFlow<List<String>> =
        rowsFlow.map { rows -> rows.map { it.username }.distinct().sorted() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---------------------------------------------------------------------------------
    // KPI dashboard (§2) — RPTAG tanpa admin PLN
    // ---------------------------------------------------------------------------------
    data class DashboardData(
        val totalCustomers: Int = 0,
        val totalCustomersPrevPeriod: Int = 0,
        val unpaidCount: Int = 0,
        val korektifCount: Int = 0,
        val irisanCount: Int = 0,
        val preventifCount: Int = 0,
        val paidCount: Int = 0,
        val paidAnomalies: Int = 0,
        val paidPercent: Double = 0.0,
        val totalRptag: Long = 0L,        // RPTAG outstanding (unpaid) — TANPA admin PLN
        val paidRptag: Long = 0L,
        val invoiceOutstanding: Long = 0L,
        val activePeriodLabel: String = "-",
        val billerStats: List<AdminBillerStat> = emptyList(),
        val syncTotal: Int = 0,
        val syncSuccess: Int = 0,
        val syncFailed: Int = 0,
        val syncPending: Int = 0,
        val gpsUsers: List<AdminGpsUser> = emptyList(),
        val gpsLive: Int = 0,
        val gpsRecent: Int = 0,
        val gpsStale: Int = 0,
        val gpsOffline: Int = 0,
        val events: List<AdminActivityEvent> = emptyList(),
        val health: AdminSystemHealth = AdminSystemHealth(),
        val unreadNotifications: Int = 0,
        val paymentBuckets: List<PaymentBucket> = emptyList(),
        val paymentMonthly6: List<PaymentBucket> = emptyList(),
        val paymentMonthly12: List<PaymentBucket> = emptyList(),
        val paidChangePercent: Double? = null,
        val scopeLabel: String = "SELURUH SISTEM",
        val realtimeStatus: String = "UNKNOWN",
        val realtimeCheckedAt: String = "-"
    )

    data class PaymentBucket(val label: String, val paidCount: Int, val amount: Long)

    val dashboard: StateFlow<DashboardData> = combine(
        rowsFlow,
        repository.allPayments,
        repository.allSyncItems,
        repository.allVisits,
        repository.notifications,
        repository.realtimeManager.debug,
        healthHealthy,
        healthCheckedAt,
        healthPendingSync,
        healthPeriod,
        scope,
        repository.dashboardStats
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val rows = values[0] as List<AdminCustomerRow>
        val payments = values[1] as List<PaymentEntity>
        val syncs = values[2] as List<SyncQueueEntity>
        val visits = values[3] as List<FieldVisitEntity>
        val notifications = values[4] as List<com.example.data.local.entity.NotificationEntity>
        val rtDebug = values[5] as com.example.data.realtime.RealtimeManager.DebugSnapshot
        val healthy = values[6] as Boolean?
        val checkedAt = values[7] as String?
        val pendingSyncServer = values[8] as Long?
        val serverPeriod = values[9] as String?
        val sc = values[10] as AdminDashboardScope
        val serverStats = values[11] as com.example.data.repository.DashboardOperationalStats

        // Scope dipaksa di sini juga: seluruh agregat dashboard hanya dari baris dalam scope.
        buildDashboard(rows.filter { sc.matches(it) }, payments, syncs, visits, notifications, rtDebug, healthy, checkedAt, pendingSyncServer, serverPeriod, sc, serverStats)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardData())

    private fun buildDashboard(
        rows: List<AdminCustomerRow>,
        payments: List<PaymentEntity>,
        syncs: List<SyncQueueEntity>,
        visits: List<FieldVisitEntity>,
        notifications: List<com.example.data.local.entity.NotificationEntity>,
        rtDebug: com.example.data.realtime.RealtimeManager.DebugSnapshot,
        healthy: Boolean?,
        checkedAt: String?,
        pendingSyncServer: Long?,
        serverPeriod: String?,
        sc: AdminDashboardScope,
        serverStats: com.example.data.repository.DashboardOperationalStats
    ): DashboardData {
        val paid = rows.count { it.status == "LUNAS" }
        val paidAnomalies = rows.count { AdminAnomaly.paidWithoutNominal(it) }
        val unpaidRows = rows.filter { it.status != "LUNAS" }
        // FALLBACK SERVER (RPTAG): cache Room kosong (sinkronisasi belum jalan) → nominal
        // diambil dari KPI server periode aktif (SUM amount = RPTAG, scope role sama).
        // Cache terisi → perilaku lama persis (jumlah dari baris cache). TANPA denda/admin.
        val useServerAmounts = rows.isEmpty() && serverStats.totalAmount > 0L
        val korektif = unpaidRows.count { it.category == "KOREKTIF" }
        val irisan = unpaidRows.count { it.category == "IRISAN" }
        val preventif = unpaidRows.count { it.category == "PREVENTIF" }
        val activePeriod = rows.groupingBy { it.period }.eachCount().maxByOrNull { it.value }?.key
            ?.takeIf { AdminDataGuard.isDisplayablePeriod(it) }
            ?: serverPeriod?.let { formatServerPeriod(it) }
                ?.takeIf { AdminDataGuard.isDisplayablePeriod(it) }
            ?: "-"
        val billerStats = rows.groupBy { it.username }.map { (user, list) ->
            AdminBillerStat(
                username = user, name = user,
                customers = list.size,
                paid = list.count { it.status == "LUNAS" },
                unpaid = list.count { it.status != "LUNAS" },
                rptag = list.sumOf { it.rptag },
                unpaidRptag = list.filter { it.status != "LUNAS" }.sumOf { it.rptag }
            )
        }.sortedByDescending { it.customers }

        // GPS dari kunjungan lapangan (lokasi nyata; LIVE hanya ≤2 menit).
        val now = System.currentTimeMillis()
        val gpsUsers = visits
            .filter { it.latitude != 0.0 || it.longitude != 0.0 }
            .groupBy { it.billerName.ifBlank { it.billerId } }
            .map { (user, list) ->
                val last = list.maxByOrNull { parseVisitTs(it.timestamp) ?: 0L } ?: return@map null
                AdminGpsUser(
                    username = user, name = user, role = "Biller",
                    region = "-", lat = last.latitude, lng = last.longitude,
                    gpsTimestampMs = parseVisitTs(last.timestamp),
                    onlineHint = AdminGpsUser.isLive(parseVisitTs(last.timestamp) ?: 0L, now),
                    sourceLabel = "Kunjungan lapangan"
                )
            }.filterNotNull()
            .sortedByDescending { it.gpsTimestampMs ?: 0L }
        val gpsLive = gpsUsers.count { it.gpsStatus == AdminGpsUser.GpsStatus.LIVE }
        val gpsRecent = gpsUsers.count { it.gpsStatus == AdminGpsUser.GpsStatus.RECENT }
        val gpsStale = gpsUsers.count { it.gpsStatus == AdminGpsUser.GpsStatus.STALE }
        val gpsOffline = gpsUsers.count { it.gpsStatus == AdminGpsUser.GpsStatus.OFFLINE }

        val events = buildEvents(rows, payments, syncs, visits, notifications)
        val health = AdminSystemHealth(
            database = AdminSystemHealth.Component(
                "Database", if (rows.isNotEmpty()) "ONLINE" else "UNKNOWN",
                if (rows.isEmpty()) "Data pelanggan lokal kosong" else "${rows.size} pelanggan tersinkron",
                now
            ),
            realtime = AdminSystemHealth.Component(
                "Realtime",
                when (rtDebug.state.name) {
                    "CONNECTED" -> "CONNECTED"
                    "RECONNECTING" -> "WARNING: RECONNECTING"
                    else -> "ERROR: ${rtDebug.state.name}"
                },
                rtDebug.lastError ?: "-", rtDebug.lastEventAtMs
            ),
            syncEngine = AdminSystemHealth.Component(
                "Sync Engine", if (syncs.any { it.status == "PENDING" }) "RUNNING" else "RUNNING",
                "${syncs.count { it.status == "PENDING" }} antrean menunggu", now
            ),
            provider = AdminSystemHealth.Component(
                "Provider",
                when (healthy) {
                    true -> "HEALTHY"
                    false -> "WARNING: DEGRADED"
                    null -> "UNKNOWN"
                },
                checkedAt ?: "Belum diperiksa", now
            ),
            queue = AdminSystemHealth.Component(
                "Queue",
                when {
                    syncs.count { it.status == "FAILED" } > 10 -> "ERROR"
                    syncs.count { it.status == "PENDING" } > 50 -> "WARNING: PENDING >50"
                    else -> "NORMAL"
                },
                "FAILED=${syncs.count { it.status == "FAILED" }} • server pending=${pendingSyncServer ?: "-"}", now
            )
        )

        return DashboardData(
            totalCustomers = rows.size,
            unpaidCount = unpaidRows.size,
            korektifCount = korektif,
            irisanCount = irisan,
            preventifCount = preventif,
            paidCount = paid,
            paidAnomalies = paidAnomalies,
            paidPercent = if (rows.isEmpty()) 0.0 else paid * 100.0 / rows.size,
            totalRptag = if (useServerAmounts) serverStats.unpaidAmount else unpaidRows.sumOf { it.rptag },
            paidRptag = if (useServerAmounts) serverStats.paidAmount else rows.filter { it.status == "LUNAS" }.sumOf { it.rptag },
            invoiceOutstanding = unpaidRows.sumOf { it.invoiceTotal },
            activePeriodLabel = activePeriod,
            billerStats = billerStats,
            syncTotal = syncs.size,
            syncSuccess = syncs.count { it.status == "SYNCED" },
            syncFailed = syncs.count { it.status == "FAILED" },
            syncPending = syncs.count { it.status == "PENDING" },
            gpsUsers = gpsUsers,
            gpsLive = gpsLive, gpsRecent = gpsRecent, gpsStale = gpsStale, gpsOffline = gpsOffline,
            events = events,
            health = health,
            unreadNotifications = notifications.count { it.readAt == null },
            paymentBuckets = paymentBuckets(payments),
            paymentMonthly6 = paymentMonthBuckets(payments, 6),
            paymentMonthly12 = paymentMonthBuckets(payments, 12),
            paidChangePercent = paidDeltaPercent(payments),
            scopeLabel = sc.label,
            realtimeStatus = rtDebug.state.name,
            realtimeCheckedAt = rtDebug.lastEventAtMs.takeIf { it > 0 }
                ?.let { SimpleDateFormat("HH:mm:ss", Locale.US).format(java.util.Date(it)) } ?: "-"
        )
    }

    /** Grafik pembayaran per bucket (hari/minggu/bulan/tahun) dari pembayaran tersimpan. */
    private fun paymentBuckets(payments: List<PaymentEntity>): List<PaymentBucket> {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val byDay = payments.mapNotNull { p -> parseVisitTs(p.paymentDate)?.let { it to p } }
            .groupBy { fmt.format(java.util.Date(it.first)).substring(0, 10) }
        return byDay.entries.sortedByDescending { it.key }.take(14).map { (day, list) ->
            PaymentBucket(day, list.size, list.sumOf { it.second.totalAmount })
        }
    }

    /** Bucket bulanan (6–12 bulan terakhir) untuk filter grafik §7 — dari data nyata. */
    private fun paymentMonthBuckets(payments: List<PaymentEntity>, months: Int): List<PaymentBucket> {
        val fmt = SimpleDateFormat("yyyy-MM", Locale.US)
        return payments.mapNotNull { p -> parseVisitTs(p.paymentDate)?.let { it to p } }
            .groupBy { fmt.format(java.util.Date(it.first)) }
            .entries.sortedByDescending { it.key }.take(months)
            .map { (m, list) -> PaymentBucket(m, list.size, list.sumOf { it.second.totalAmount }) }
    }

    /**
     * Perubahan pembayaran bulan ini vs bulan lalu (%) — dihitung dari data nyata,
     * bukan angka statis (§5). Null bila bulan lalu kosong (tak bisa dibandingkan).
     */
    fun paidDeltaPercent(payments: List<PaymentEntity>): Double? {
        val fmt = SimpleDateFormat("yyyy-MM", Locale.US)
        val now = fmt.format(java.util.Date())
        val cal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.MONTH, -1) }
        val prev = fmt.format(cal.time)
        val c = payments.count { parseVisitTs(it.paymentDate)?.let { ms -> fmt.format(java.util.Date(ms)) } == now }
        val p = payments.count { parseVisitTs(it.paymentDate)?.let { ms -> fmt.format(java.util.Date(ms)) } == prev }
        if (p == 0) return null
        return (c - p) * 100.0 / p
    }

    /** Parser stempel waktu multi-format (ISO-Z, epoch, "yyyy-MM-dd HH:mm", dll). */
    private fun parseVisitTs(raw: String): Long? =
        com.example.util.LunasTimeFormat.parseMillis(raw)

    /** "202610" → "2026-10" untuk label periode aktif dari server. */
    private fun formatServerPeriod(p: String): String =
        if (p.length == 6) "${p.substring(0, 4)}-${p.substring(4)}" else p

    /** Feed aktivitas real-time (§6) — gabungan event nyata dari sumber Room + notifikasi. */
    private fun buildEvents(
        rows: List<AdminCustomerRow>,
        payments: List<PaymentEntity>,
        syncs: List<SyncQueueEntity>,
        visits: List<FieldVisitEntity>,
        notifications: List<com.example.data.local.entity.NotificationEntity>
    ): List<AdminActivityEvent> {
        val events = mutableListOf<AdminActivityEvent>()
        payments.take(10).forEach { p ->
            events += AdminActivityEvent(
                parseVisitTs(p.paymentDate) ?: 0L, AdminActivityEvent.Kind.PAYMENT,
                "Pembayaran tercatat", "IDPEL ${p.customerId} • ${p.billerName} • Rp${p.totalAmount} • ${p.status}"
            )
        }
        syncs.take(10).forEach { s ->
            val (kind, sev) = when (s.status) {
                "SYNCED" -> AdminActivityEvent.Kind.SYNC_OK to AdminActivityEvent.Severity.INFO
                "FAILED" -> AdminActivityEvent.Kind.SYNC_FAIL to AdminActivityEvent.Severity.ERROR
                else -> AdminActivityEvent.Kind.RETRY to AdminActivityEvent.Severity.WARNING
            }
            events += AdminActivityEvent(
                s.timestamp, kind, "Sinkronisasi ${s.entityType}",
                "${s.entityId} • ${s.status} • retry=${s.retryCount}", sev
            )
        }
        visits.take(10).forEach { v ->
            events += AdminActivityEvent(
                parseVisitTs(v.timestamp) ?: 0L, AdminActivityEvent.Kind.GPS,
                "GPS Update", "${v.billerName} • ${(v.latitude * 1000).toInt() / 1000.0},${(v.longitude * 1000).toInt() / 1000.0}"
            )
        }
        notifications.take(10).forEach { n ->
            events += AdminActivityEvent(
                parseVisitTs(n.createdAt) ?: 0L, AdminActivityEvent.Kind.DB,
                n.title.ifBlank { "Notifikasi" }, n.message
            )
        }
        return events.sortedByDescending { it.timestampMs }.take(30)
    }

    // ---------------------------------------------------------------------------------
    // Monitoring sinkronisasi (§26) — hanya baca; aksi retry milik SyncWorker existing
    // ---------------------------------------------------------------------------------
    val syncItems: StateFlow<List<SyncQueueEntity>> =
        repository.allSyncItems.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Pembayaran tersimpan (detail transaksi §10). */
    val payments: StateFlow<List<PaymentEntity>> =
        repository.allPayments.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Notifikasi (§31). */
    val notifications: StateFlow<List<com.example.data.local.entity.NotificationEntity>> =
        repository.notifications.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Daftar user/biller dari server (read-only, kosong saat offline). */
    private val _users = MutableStateFlow<List<AdminBillerDto>>(emptyList())
    val users: StateFlow<List<AdminBillerDto>> = _users

    init {
        viewModelScope.launch { loadUsers() }
    }

    /** Minta sinkronisasi ulang lewat jalur existing (SyncWorker). */
    fun repositoryTriggerSync() { repository.triggerSync() }

    // --- Nama wilayah master (regions + ulps) — dipakai menu Tagihan & Monitoring GPS ---

    private val wilayahNames = MutableStateFlow(WilayahMasterNames())

    /** Peta nama master; kosong = belum terbaca (label jatuh ke id mentah, bukan tebakan). */
    val wilayahMasterNames: StateFlow<WilayahMasterNames> = wilayahNames

    private val _wilayahNamesError = MutableStateFlow<String?>(null)
    val wilayahNamesError: StateFlow<String?> = _wilayahNamesError

    private var wilayahNamesJob: Job? = null

    fun loadWilayahNames() {
        if (wilayahNamesJob?.isActive == true) return
        if (wilayahNames.value.names.isNotEmpty()) return
        wilayahNamesJob = viewModelScope.launch {
            val result = runCatching { repository.fetchWilayahMasterNames() }
                .getOrElse { Result.failure(it) }
            val data = result.getOrNull()
            if (data == null) {
                _wilayahNamesError.value = result.exceptionOrNull()?.message
                    ?: "Nama wilayah master (regions/ulps) tidak terbaca."
            } else {
                wilayahNames.value = data
                _wilayahNamesError.value = null
            }
        }
    }

    // --- Tab Per Wilayah (setelah daftar user server tersedia) ---

    /**
     * Peta wilayah biller dari SERVER (`admin_list_billers`: `region_id`, fallback `ulp_id`),
     * kunci huruf kecil berisi username DAN nama lengkap. Wilayah TIDAK ditebak dari nama.
     */
    val billerWilayah: StateFlow<Map<String, String>> =
        combine(_users, wilayahNames) { list, names ->
            val map = LinkedHashMap<String, String>()
            list.forEach { dto ->
                // Nama region dipilih lebih dulu, lalu nama ULP; tanpa wilayah → dilewati
                // (masuk ember TANPA WILAYAH di Agregat, bukan ditebak dari nama biller).
                val label = AdminWilayahTagihan.labelOf(dto.region_id, dto.ulp_id, names.names)
                if (label == AdminWilayahTagihan.UNMAPPED) return@forEach
                val username = dto.username?.trim()?.lowercase(Locale.ROOT).orEmpty()
                val fullName = dto.full_name?.trim()?.lowercase(Locale.ROOT).orEmpty()
                if (username.isNotBlank()) map[username] = label
                if (fullName.isNotBlank()) map[fullName] = label
            }
            map
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Ranking server dikelompokkan per wilayah (baris tanpa wilayah masuk ember eksplisit). */
    val wilayahStats: StateFlow<List<AdminMonitoringTabs.WilayahStat>> =
        combine(billerRankings, billerWilayah) { rankings, wilayahMap ->
            AdminMonitoringTabs.wilayahStats(rankings, wilayahMap)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---------------------------------------------------------------------------------
    // MENU TAGIHAN PER WILAYAH (data nyata dari RPC phase_71)
    // ---------------------------------------------------------------------------------

    /** Status menu Tagihan: kartu wilayah + periode + waktu muat, tanpa angka karangan. */
    data class TagihanState(
        val loading: Boolean = false,
        val cards: List<AdminWilayahTagihan.WilayahCard> = emptyList(),
        val period: String = "",
        val error: String? = null,
        val loadedAtMs: Long = 0L
    )

    private val _tagihan = MutableStateFlow(TagihanState())
    val tagihan: StateFlow<TagihanState> = _tagihan
    private var tagihanJob: Job? = null

    /** Rincian per biller untuk satu wilayah (dialog). */
    data class TagihanBillerState(
        val wilayah: String = "",
        val loading: Boolean = false,
        val rows: List<com.example.data.repository.WilayahBillerTagihanDto> = emptyList(),
        val error: String? = null
    )

    private val _tagihanBiller = MutableStateFlow(TagihanBillerState())
    val tagihanBiller: StateFlow<TagihanBillerState> = _tagihanBiller
    private var tagihanBillerJob: Job? = null

    /**
     * Memuat agregat tagihan 8 wilayah dari server. [period] null/kosong = periode terbesar
     * di database (server yang menentukan). RPC hanya untuk ADMIN/SUPERVISOR.
     */
    fun loadTagihan(period: String? = null) {
        if (tagihanJob?.isActive == true) return
        _tagihan.value = _tagihan.value.copy(loading = true, error = null)
        tagihanJob = viewModelScope.launch {
            val result = runCatching { repository.fetchAdminTagihanPerWilayah(period) }
                .getOrElse { Result.failure(it) }
            val rows = result.getOrNull()
            if (rows == null) {
                _tagihan.value = _tagihan.value.copy(
                    loading = false,
                    error = result.exceptionOrNull()?.message?.ifBlank { null }
                        ?: "Tagihan per wilayah tidak terbaca dari server."
                )
            } else {
                _tagihan.value = TagihanState(
                    loading = false,
                    cards = AdminWilayahTagihan.order(rows.map { AdminWilayahTagihan.cardOf(it) }),
                    period = rows.firstOrNull()?.period_used?.trim().orEmpty(),
                    loadedAtMs = System.currentTimeMillis()
                )
            }
        }
    }

    /** Memuat rincian per biller satu wilayah (dipanggil saat kartu ditekan). */
    fun loadTagihanBiller(wilayah: String) {
        if (tagihanBillerJob?.isActive == true) return
        _tagihanBiller.value = TagihanBillerState(wilayah = wilayah, loading = true)
        tagihanBillerJob = viewModelScope.launch {
            val result = runCatching {
                repository.fetchAdminTagihanBillerPerWilayah(wilayah, _tagihan.value.period.ifBlank { null })
            }.getOrElse { Result.failure(it) }
            val rows = result.getOrNull()
            _tagihanBiller.value = if (rows == null) {
                TagihanBillerState(
                    wilayah = wilayah,
                    loading = false,
                    error = result.exceptionOrNull()?.message?.ifBlank { null }
                        ?: "Rincian biller wilayah $wilayah tidak terbaca."
                )
            } else {
                TagihanBillerState(
                    wilayah = wilayah,
                    loading = false,
                    rows = AdminWilayahTagihan.billerRows(rows)
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------
    // POSISI LIVE BILLER (Monitoring GPS real-time)
    // ---------------------------------------------------------------------------------

    /**
     * Status pembacaan posisi live: daftar user + waktu muat + error. Kosong berarti server
     * belum memiliki heartbeat posisi (bukan berarti semua biller offline).
     */
    data class GpsLiveState(
        val loading: Boolean = false,
        val users: List<AdminGpsUser> = emptyList(),
        val error: String? = null,
        val loadedAtMs: Long = 0L
    )

    private val _gpsLive = MutableStateFlow(GpsLiveState())
    val gpsLive: StateFlow<GpsLiveState> = _gpsLive
    private var gpsLiveJob: Job? = null

    /**
     * Memuat posisi live biller dari server. Dipanggil berulang saat halaman GPS terbuka;
     * pemanggilan ganda tidak menumpuk (job yang masih berjalan dilewati).
     */
    fun refreshGpsLive() {
        if (gpsLiveJob?.isActive == true) return
        _gpsLive.value = _gpsLive.value.copy(loading = true, error = null)
        gpsLiveJob = viewModelScope.launch {
            val result = runCatching { repository.fetchAdminLiveBillerLocations() }
                .getOrElse { Result.failure(it) }
            val rows = result.getOrNull()
            if (rows == null) {
                _gpsLive.value = _gpsLive.value.copy(
                    loading = false,
                    error = result.exceptionOrNull()?.message?.ifBlank { null }
                        ?: "Posisi live biller tidak terbaca dari server."
                )
            } else {
                _gpsLive.value = GpsLiveState(
                    loading = false,
                    users = AdminLiveGps.toUsers(rows),
                    loadedAtMs = System.currentTimeMillis()
                )
            }
        }
    }

    // --- Tab Status Sinkronisasi (setelah antrean Room tersedia) ---

    /** Antrean sinkronisasi (Room) + jumlah antrean versi server, tanpa nilai karangan. */
    val syncMonitor: StateFlow<AdminMonitoringTabs.SyncMonitor> =
        combine(syncItems, healthPendingSync) { items, serverPending ->
            AdminMonitoringTabs.syncMonitor(
                items.map { it.toSyncItem() },
                serverPending,
                System.currentTimeMillis()
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AdminMonitoringTabs.SyncMonitor())

    /**
     * Agregat `sync_jobs` SERVER untuk kartu Sinkronisasi.
     *
     * Antrean Room (perangkat) dan riwayat job server sengaja dipisah: perangkat baru yang belum
     * punya antrean menampilkan 0 secara jujur, sementara angka server (mis. 22.899 job) tetap
     * terbaca. Nilai `null` berarti belum/tidak terbaca dan ditampilkan "—", bukan nol.
     */
    data class SyncServerState(
        val loading: Boolean = false,
        val data: com.example.data.repository.SupabaseRepository.SyncJobAggregate? = null,
        val error: String? = null,
        val loadedAtMs: Long = 0L
    )

    private val _syncServer = MutableStateFlow(SyncServerState())
    val syncServer: StateFlow<SyncServerState> = _syncServer
    private var syncServerJob: Job? = null

    /** Hanya role ADMIN yang lolos RLS `sync_jobs`; role lain tidak boleh melihat angka palsu. */
    fun canReadServerSyncJobs(): Boolean = adminRole() == UserRoleEnum.ADMIN

    fun loadSyncServerAggregate() {
        if (syncServerJob?.isActive == true) return
        _syncServer.value = _syncServer.value.copy(loading = true, error = null)
        syncServerJob = viewModelScope.launch {
            val result = repository.fetchAdminSyncJobAggregate()
            val data = result.getOrNull()
            _syncServer.value = if (data == null) {
                _syncServer.value.copy(
                    loading = false,
                    error = "Gagal membaca agregat sync_jobs server (RLS hanya untuk ADMIN)."
                )
            } else {
                SyncServerState(loading = false, data = data, loadedAtMs = System.currentTimeMillis())
            }
        }
    }

    /** Nama aktor untuk audit log. */
    fun actorName(): String = repository.currentUser.value.name
        .ifBlank { repository.currentUser.value.id.ifBlank { "admin" } }

    // ---------------------------------------------------------------------------------
    // RBAC (§34)
    // ---------------------------------------------------------------------------------
    fun adminRole(): UserRoleEnum = when (repository.currentUser.value.role) {
        UserRole.ADMIN -> UserRoleEnum.ADMIN
        UserRole.SUPERVISOR -> UserRoleEnum.SUPERVISOR
        UserRole.BILLER -> UserRoleEnum.BILLER
    }

    /**
     * Panel V2 untuk ADMIN & SUPERVISOR (role router §2); Biller TIDAK PERNAH (§1, §49).
     * Feature flag = kill switch darurat tanpa deploy ulang (§54).
     */
    fun canOpenPanel(): Boolean = AdminFeatureFlags.panelAllowedForRole(adminRole())

    // =================================================================================
    // MANAJEMEN USER & RESET PASSWORD BILLER (§8, §18, §15)
    // ---------------------------------------------------------------------------------
    // Aturan yang dipegang:
    //  * Otorisasi dicek di sini (UX) DAN di backend (RPC/Edge Function) — menyembunyikan
    //    tombol BUKAN pengamanan (§18).
    //  * Nilai password tidak pernah disimpan di state, dicatat ke log, atau masuk audit.
    //  * Reset hanya dianggap berhasil bila backend mengembalikan sukses (§8 poin 6).
    // =================================================================================

    /** Status satu aksi manajemen user (tanpa nilai sensitif). */
    data class UserActionState(
        val inProgressProfileId: String? = null,
        val message: String? = null,
        val isError: Boolean = false,
        val completedProfileId: String? = null,
        /**
         * Hasil BELUM PASTI (timeout / server tidak mengonfirmasi) — berbeda dari gagal yang
         * jelas: UI menandainya khusus dan Admin diminta memeriksa sebelum mengulang (§9).
         */
        val unknownResult: Boolean = false
    )

    private val _userAction = MutableStateFlow(UserActionState())
    val userAction: StateFlow<UserActionState> = _userAction

    /** Apakah role pemanggil berwenang mengelola akun (§8, §18). */
    fun manageUsersAllowed(): Boolean = AdminUserActionPolicy.canManageUsers(adminRole())

    /** Identitas akun pemanggil (untuk mencegah admin mengubah akunnya sendiri). */
    private fun actorProfileId(): String = repository.currentUser.value.id

    fun clearUserAction() { _userAction.value = UserActionState() }

    /** Muat ulang daftar user/biller dari server (mis. setelah aksi sukses). */
    fun refreshUsers() {
        viewModelScope.launch { loadUsers() }
    }

    private suspend fun loadUsers() {
        // Muat seluruh daftar (bukan hanya halaman pertama) dengan guard anti-tak-terhingga:
        // jika server ternyata selalu mengirim halaman penuh, berhenti di MAX_PAGES.
        val pageSize = 100
        val all = mutableListOf<AdminBillerDto>()
        var lastSize = pageSize
        var page = 0
        while (page < AdminUserSearch.MAX_PAGES && lastSize >= pageSize) {
            val result = runCatching {
                repository.fetchAdminBillersForAdmin(
                    search = "", limit = pageSize, offset = page * pageSize, fallbackLocal = true
                )
            }.getOrElse { Result.failure(it) }
            val rows = result.getOrNull().orEmpty()
            if (rows.isEmpty() && all.isEmpty() && page == 0) {
                // Gagal total di halaman pertama: biarkan daftar kosong (jujur), tanpa retry.
                return
            }
            all += rows
            lastSize = rows.size
            page++
        }
        _users.value = all.distinctBy { it.profile_id }
    }

    /**
     * Reset password akun (Biller/Supervisor) melalui Edge Function resmi
     * `admin-password-reset` — kredensial server tidak pernah ada di aplikasi (§8, §18).
     * [newPassword] hanya hidup selama pemanggilan fungsi ini dan tidak disimpan.
     */
    fun resetUserPassword(
        profileId: String,
        username: String?,
        targetRole: String?,
        newPassword: String,
        confirmation: String
    ) {
        val actor = actorName()
        val role = adminRole()
        val label = AdminUserAudit.targetLabel(username, profileId)
        val me = actorProfileId()

        if (!AdminUserActionPolicy.mayResetPassword(role, me, profileId, targetRole)) {
            val reason = AdminUserActionPolicy.denialReason(role, me, profileId, targetRole)
            AdminUserAudit.passwordReset(actor, role, label, success = false, reason = reason)
            _userAction.value = UserActionState(message = reason, isError = true)
            return
        }

        val verdict = AdminPasswordPolicy.validate(newPassword, confirmation, username)
        if (!verdict.ok) {
            // Validasi klien mencegah permintaan tak berguna; backend tetap validasi ulang (§8).
            AdminUserAudit.passwordReset(actor, role, label, success = false, reason = verdict.message)
            _userAction.value = UserActionState(message = verdict.message, isError = true)
            return
        }

        _userAction.value = UserActionState(inProgressProfileId = profileId)
        viewModelScope.launch {
            val result = runCatching { repository.resetBillerPassword(profileId, newPassword) }
                .getOrElse { Result.failure(it) }
            val error = result.exceptionOrNull()?.message.orEmpty()
            if (result.isSuccess) {
                AdminUserAudit.passwordReset(actor, role, label, success = true)
                _userAction.value = UserActionState(
                    message = "Password $label berhasil direset. Sampaikan password baru lewat jalur aman.",
                    isError = false,
                    completedProfileId = profileId
                )
            } else {
                val kind = (result.exceptionOrNull() as? PasswordResetException)?.kind
                AdminUserAudit.passwordReset(actor, role, label, success = false, reason = error)
                _userAction.value = UserActionState(
                    message = error.ifBlank { "Reset password gagal di server." },
                    isError = true,
                    completedProfileId = profileId,
                    unknownResult = kind == PasswordResetFailureKind.UNKNOWN_RESULT
                )
            }
        }
    }

    /** Aktifkan/nonaktifkan akun melalui RPC `admin_set_profile_active` (server-side guard). */
    fun setUserActive(profileId: String, username: String?, targetRole: String?, active: Boolean) {
        val actor = actorName()
        val role = adminRole()
        val label = AdminUserAudit.targetLabel(username, profileId)
        val me = actorProfileId()

        val allowed = AdminUserActionPolicy.maySetActive(role, me, profileId, targetRole)
        if (!allowed) {
            val reason = AdminUserActionPolicy.denialReason(role, me, profileId, targetRole)
            AdminUserAudit.activeChange(actor, role, label, active, success = false, reason = reason)
            _userAction.value = UserActionState(message = reason, isError = true)
            return
        }

        _userAction.value = UserActionState(inProgressProfileId = profileId)
        viewModelScope.launch {
            val result = runCatching { repository.setAdminUserActive(profileId, active) }
                .getOrElse { Result.failure(it) }
            val error = result.exceptionOrNull()?.message.orEmpty()
            if (result.isSuccess) {
                // Hanya setelah backend sukses daftar diperbarui — bukan optimistis (§18).
                _users.value = _users.value.map { if (it.profile_id == profileId) it.copy(profile_active = active) else it }
                AdminUserAudit.activeChange(actor, role, label, active, success = true)
                _userAction.value = UserActionState(
                    message = if (active) "Akun $label diaktifkan." else "Akun $label dinonaktifkan.",
                    isError = false,
                    completedProfileId = profileId
                )
            } else {
                AdminUserAudit.activeChange(actor, role, label, active, success = false, reason = error)
                _userAction.value = UserActionState(
                    message = error.ifBlank { "Perubahan status akun gagal di server." },
                    isError = true,
                    completedProfileId = profileId
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------
    // AUDIT LOG SERVER (§15) — buffer sesi selalu ada; riwayat server bila RPC tersedia
    // ---------------------------------------------------------------------------------

    private val _serverAudit = MutableStateFlow<List<AdminAuditLog.Entry>>(emptyList())

    /** Riwayat audit dari server; kosong bila belum dimuat/gagal (lihat [serverAuditNote]). */
    val serverAudit: StateFlow<List<AdminAuditLog.Entry>> = _serverAudit

    private val _serverAuditNote = MutableStateFlow<String?>(null)

    /**
     * Catatan jujur untuk UI: null = riwayat server berhasil dimuat; selain itu alasannya
     * (mis. migrasi `phase_67` belum diterapkan di server). Tidak pernah menampilkan nol
     * seolah-olah "tidak ada aktivitas" ketika pembacaan gagal (§17).
     */
    val serverAuditNote: StateFlow<String?> = _serverAuditNote

    fun refreshAuditLog(search: String = "") {
        viewModelScope.launch {
            val result = runCatching { repository.fetchAdminAuditLogs(search, limit = 200) }
                .getOrElse { Result.failure(it) }
            val rows = result.getOrNull()
            if (rows != null) {
                _serverAudit.value = rows.map { it.toAuditEntry() }
                _serverAuditNote.value = null
            } else {
                _serverAuditNote.value =
                    "Riwayat audit server belum tersedia (RPC admin_list_audit_logs). " +
                        "Terapkan migrasi phase_67_admin_audit_log.sql lalu muat ulang. " +
                        "Aktivitas di bawah ini hanya dari sesi ini."
            }
        }
    }

    init {
        // Persistensi audit ke server: dipasang selama panel hidup, dilepas saat ditutup.
        AdminAuditLog.setSink { entry ->
            val detail = listOfNotNull(entry.previousValue, entry.newValue)
                .joinToString(" | ")
                .take(500)
            viewModelScope.launch {
                runCatching {
                    repository.logAdminAudit(
                        action = entry.activity,
                        module = entry.module,
                        entity = entry.objectAffected,
                        entityId = "",
                        details = detail,
                        result = entry.status
                    )
                }
            }
        }
    }

    override fun onCleared() {
        // Langganan sempit Monitoring tidak boleh hidup lebih lama dari panel.
        repository.stopMonitoringWatch()
        AdminAuditLog.setSink(null)
        super.onCleared()
    }

    // ---------------------------------------------------------------------------------
    // Util
    // ---------------------------------------------------------------------------------
}
