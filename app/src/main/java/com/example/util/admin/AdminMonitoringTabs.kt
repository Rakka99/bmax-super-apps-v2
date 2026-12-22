package com.example.util.admin

import com.example.data.local.entity.SyncQueueEntity
import com.example.data.repository.BillerBillingRanking
import com.example.data.repository.SupabaseRepository
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/**
 * TAB MONITORING PANEL ADMIN (§6) — tujuh tab, semuanya membaca SERVER.
 *
 * Modul ini MURNI (tanpa Android/Compose/Room runtime) supaya aturan yang mudah salah dapat
 * diuji otomatis:
 *  - pengelompokan tren harian server menjadi per bulan (termasuk kolom RPTAG yang mungkin
 *    belum dikirim server → ditandai, BUKAN diganti 0 atau dicampur dengan kolom lain),
 *  - pengelompokan ranking biller (server) menjadi per wilayah, dengan ember eksplisit untuk
 *    biller yang belum punya wilayah di server,
 *  - rincian status tagihan dari KPI periode server (aktif = UNPAID, histori = PAID),
 *  - KEBIJAKAN REFRESH SEMPIT: hanya tab yang sedang dilihat dan hanya bila tab itu memang
 *    memakai data `billings` yang disegarkan saat event Realtime masuk,
 *  - pelaporan status koneksi NYATA (tidak pernah menyatakan tersambung bila langganan belum
 *    SUBSCRIBED atau perangkat offline).
 *
 * Prinsip nilai (WARISI, tidak diubah): RPTAG = `amount` (tanpa admin PLN/denda); nilai yang
 * tidak tersedia ditampilkan sebagai "—" atau null, tidak pernah dikarang menjadi 0.
 */
object AdminMonitoringTabs {

    /** Satu tab Monitoring beserta sumber datanya (dipakai UI untuk label kejujuran sumber). */
    data class Tab(val id: String, val title: String, val source: String)

    const val REALTIME = "realtime"
    const val PER_BILLER = "per_biller"
    const val PER_BULAN = "per_bulan"
    const val PER_WILAYAH = "per_wilayah"
    const val STATUS_TAGIHAN = "status_tagihan"
    const val AKTIVITAS_BILLER = "aktivitas_biller"
    const val STATUS_SINKRONISASI = "status_sinkronisasi"

    /**
     * Urutan tujuh tab sesuai spesifikasi §6. Tab "Transaksi" (menu tersendiri §10) tidak lagi
     * berada di sini supaya jumlah tab Monitoring tepat tujuh; daftar tagihan tetap tersedia
     * lengkap di menu Transaksi, dan drill-down dari Per Biller mengarah ke Aktivitas Biller.
     */
    val TABS: List<Tab> = listOf(
        Tab(REALTIME, "Real-time", "feed event sesi + langganan Realtime sempit (periode aktif)"),
        Tab(PER_BILLER, "Per Biller", "RPC app_get_biller_ranking (angka dihitung server)"),
        Tab(PER_BULAN, "Per Bulan", "RPC get_billing_daily_trend (agregat harian server)"),
        Tab(PER_WILAYAH, "Per Wilayah", "RPC app_get_biller_ranking + wilayah biller dari admin_list_billers"),
        Tab(STATUS_TAGIHAN, "Status Tagihan", "KPI periode server (customers + billings)"),
        Tab(AKTIVITAS_BILLER, "Aktivitas Biller", "RPC admin_list_billings (filter biller/periode)"),
        Tab(STATUS_SINKRONISASI, "Status Sinkronisasi", "antrean Room + pending_sync server")
    )

    /** Tab yang angkanya berasal dari tabel `billings` di server. */
    val BILLING_FED_TABS: Set<String> = setOf(
        PER_BILLER, PER_BULAN, PER_WILAYAH, STATUS_TAGIHAN, AKTIVITAS_BILLER
    )

    fun tab(id: String): Tab? = TABS.firstOrNull { it.id == id }

    fun indexOf(id: String): Int = TABS.indexOfFirst { it.id == id }.coerceAtLeast(0)

    fun isKnown(id: String): Boolean = TABS.any { it.id == id }

    /**
     * KEBUAKAN SEMPIT: event Realtime hanya menyegarkan tab yang SEDANG DILIHAT, dan hanya bila
     * tab itu memang memakai data `billings`. Tab lain tidak ditembak ulang ke server — supaya
     * satu event tidak menghasilkan lima permintaan RPC.
     */
    fun shouldRefreshOnBillingEvent(activeTabId: String, eventsSinceRefresh: Long): Boolean =
        eventsSinceRefresh > 0L && activeTabId in BILLING_FED_TABS

    /**
     * Sebagian tab memakai hasil RPC yang sama (ranking). Dokumentasi pemetaan ini dipakai UI
     * dan test supaya tidak ada tab yang "disegarkan" tanpa dasar.
     */
    fun refreshReason(activeTabId: String): String? = when (activeTabId) {
        PER_BILLER -> "app_get_biller_ranking"
        PER_WILAYAH -> "app_get_biller_ranking (dikelompokkan ulang per wilayah)"
        PER_BULAN -> "get_billing_daily_trend"
        STATUS_TAGIHAN -> "KPI periode server"
        AKTIVITAS_BILLER -> "admin_list_billings"
        else -> null
    }

    // =================================================================================
    // PER BULAN (§6) — agregat server per hari → per bulan
    // =================================================================================

    /** Satu titik tren harian dari server (`get_billing_daily_trend`). */
    data class TrendPoint(
        val dateVal: String,
        val customerCount: Long,
        /** null = server belum mengirim kolom rptag (mis. migrasi phase_60 belum diterapkan). */
        val totalRptag: Long? = null,
        val paidRptag: Long? = null,
        val unpaidRptag: Long? = null
    )

    /** Agregat satu bulan. Semua nominal BERBASIS RPTAG (tanpa admin PLN/denda). */
    data class MonthlyStat(
        val month: String,
        val label: String,
        val days: Int,
        val billingCount: Long,
        val totalRptag: Long?,
        val paidRptag: Long?,
        val unpaidRptag: Long?,
        val rptagMissingDays: Int
    ) {
        /** True hanya bila SETIAP hari di bulan itu benar-benar mengirim kolom RPTAG. */
        val rptagComplete: Boolean get() = days > 0 && rptagMissingDays == 0

        val collectionPct: Double?
            get() {
                val paid = paidRptag ?: return null
                val unpaid = unpaidRptag ?: return null
                val base = paid + unpaid
                return if (base <= 0L) null else paid * 100.0 / base
            }
    }

    const val UNKNOWN_MONTH = "TIDAK DIKENAL"

    private val MONTH_LABELS = listOf(
        "Jan", "Feb", "Mar", "Apr", "Mei", "Jun", "Jul", "Agu", "Sep", "Okt", "Nov", "Des"
    )

    private val MONTH_KEY = Regex("^(\\d{4})-(\\d{2})")

    /** Kunci bulan "yyyy-MM" dari `date_val` server; tanggal tak dikenali masuk ember sendiri. */
    fun monthKeyOf(dateVal: String): String {
        val match = MONTH_KEY.find(dateVal.trim()) ?: return UNKNOWN_MONTH
        return "${match.groupValues[1]}-${match.groupValues[2]}"
    }

    fun monthLabel(key: String): String {
        if (key == UNKNOWN_MONTH) return UNKNOWN_MONTH
        val parts = key.split("-")
        val year = parts.getOrNull(0).orEmpty()
        val month = parts.getOrNull(1)?.toIntOrNull() ?: return key
        val name = MONTH_LABELS.getOrNull(month - 1) ?: return key
        return "$name $year"
    }

    /**
     * Mengelompokkan titik tren harian menjadi statistik bulanan, urut terbaru lebih dulu.
     * Nominal bulan hanya diisi bila SELURUH hari di bulan itu mengirim kolom RPTAG; bila ada
     * satu hari yang kosong, kolom nominal bulan tersebut null (UI menampilkan "—" + penanda)
     * — bukan jumlah sebagian yang bisa dibaca sebagai total bulan.
     */
    fun monthlyStats(points: List<TrendPoint>): List<MonthlyStat> {
        val buckets = LinkedHashMap<String, MutableList<TrendPoint>>()
        points.forEach { p -> buckets.getOrPut(monthKeyOf(p.dateVal)) { mutableListOf() }.add(p) }
        return buckets.map { (key, list) -> buildMonth(key, list) }.sortedByDescending { it.month }
    }

    private fun buildMonth(key: String, list: List<TrendPoint>): MonthlyStat {
        val missing = list.count { it.totalRptag == null || it.paidRptag == null || it.unpaidRptag == null }
        val complete = missing == 0
        return MonthlyStat(
            month = key,
            label = monthLabel(key),
            days = list.size,
            billingCount = list.sumOf { it.customerCount },
            totalRptag = if (complete) list.sumOf { it.totalRptag ?: 0L } else null,
            paidRptag = if (complete) list.sumOf { it.paidRptag ?: 0L } else null,
            unpaidRptag = if (complete) list.sumOf { it.unpaidRptag ?: 0L } else null,
            rptagMissingDays = missing
        )
    }

    /** Rentang tanggal untuk tren beberapa bulan terakhir (zona server Indonesia). */
    data class TrendRange(val startIso: String, val endIso: String, val label: String, val months: Int)

    fun trendRange(monthsBack: Int, nowMs: Long, zoneId: String = "Asia/Jakarta"): TrendRange {
        val zone = ZoneId.of(zoneId)
        val months = monthsBack.coerceIn(1, 24)
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val endMonth = YearMonth.from(today)
        val startMonth = endMonth.minusMonths((months - 1).toLong())
        val start = startMonth.atDay(1).atStartOfDay(zone).format(fmt)
        val end = endMonth.atEndOfMonth().atTime(23, 59, 59).atZone(zone).format(fmt)
        return TrendRange(start, end, "${startMonth}…${endMonth}", months)
    }

    // =================================================================================
    // PER WILAYAH (§6) — ranking server dikelompokkan per wilayah biller
    // =================================================================================

    const val UNMAPPED_WILAYAH = "TANPA WILAYAH"

    /** Statistik satu wilayah; jumlah baris di dalamnya = jumlah baris ranking server. */
    data class WilayahStat(
        val wilayah: String,
        val billerCount: Int,
        val billingCount: Long,
        val paidCount: Long,
        val unpaidCount: Long,
        val totalAmount: Long,
        val unpaidAmount: Long
    ) {
        val unmapped: Boolean get() = wilayah == UNMAPPED_WILAYAH
        val paymentRatePct: Double
            get() = if (billingCount <= 0L) 0.0 else paidCount * 100.0 / billingCount
        val unpaidRatePct: Double
            get() = if (billingCount <= 0L) 0.0 else unpaidCount * 100.0 / billingCount
    }

    /**
     * Wilayah satu biller dari peta server (`region_id`, fallback `ulp_id`). Peta kosong atau
     * wilayah kosong → [UNMAPPED_WILAYAH]: baris TIDAK PERNAH dibuang dan wilayah TIDAK PERNAH
     * ditebak dari nama/prefix biller.
     */
    fun wilayahOf(username: String, name: String, wilayahByBiller: Map<String, String>): String {
        val keys = listOf(username.trim(), name.trim()).filter { it.isNotBlank() }
        keys.forEach { key ->
            val found = wilayahByBiller[key.lowercase(Locale.ROOT)]?.trim()
            if (!found.isNullOrBlank()) return found
        }
        return UNMAPPED_WILAYAH
    }

    /**
     * Mengelompokkan ranking biller per wilayah. Total seluruh wilayah = total ranking server
     * (tidak ada baris yang dihitung dua kali: satu biller hanya masuk satu kelompok).
     */
    fun wilayahStats(
        rankings: List<BillerBillingRanking>,
        wilayahByBiller: Map<String, String>
    ): List<WilayahStat> {
        val grouped = LinkedHashMap<String, MutableList<BillerBillingRanking>>()
        rankings.forEach { row ->
            val wilayah = wilayahOf(row.username, row.name, wilayahByBiller)
            grouped.getOrPut(wilayah) { mutableListOf() }.add(row)
        }
        return grouped.map { (wilayah, rows) ->
            WilayahStat(
                wilayah = wilayah,
                billerCount = rows.size,
                billingCount = rows.sumOf { it.billingCount },
                paidCount = rows.sumOf { it.paidCount },
                unpaidCount = rows.sumOf { it.unpaidCount },
                totalAmount = rows.sumOf { it.totalAmount },
                unpaidAmount = rows.sumOf { it.unpaidAmount }
            )
        }.sortedWith(
            compareBy<WilayahStat> { if (it.unmapped) 1 else 0 }
                .thenByDescending { it.billingCount }
                .thenBy { it.wilayah }
        )
    }

    // =================================================================================
    // STATUS TAGIHAN (§6) — dari KPI periode server
    // =================================================================================

    /** Nilai KPI periode server yang dibutuhkan rincian status (tanpa tipe repository). */
    data class StatusInput(
        val period: String = "",
        val customerCount: Long = 0,
        val billingCount: Long = 0,
        val paidCount: Long = 0,
        val unpaidCount: Long = 0,
        val totalAmount: Long = 0,
        val paidAmount: Long = 0,
        val unpaidAmount: Long = 0,
        /** Tugas AKTIF per kategori = hanya baris UNPAID kategori tersebut. */
        val activePreventive: Long = 0,
        val activeCorrective: Long = 0,
        val activeIntersection: Long = 0,
        val activePreventiveAmount: Long = 0,
        val activeCorrectiveAmount: Long = 0,
        val activeIntersectionAmount: Long = 0,
        /** Histori LUNAS per kategori (tidak pernah masuk tugas aktif). */
        val paidPreventive: Long = 0,
        val paidCorrective: Long = 0,
        val paidIntersection: Long = 0,
        val paidPreventiveAmount: Long = 0,
        val paidCorrectiveAmount: Long = 0,
        val paidIntersectionAmount: Long = 0
    )

    /** Satu baris rincian status: [activeCount]/[activeAmount] = tugas aktif, sisanya histori. */
    data class StatusTagihanRow(
        val label: String,
        val activeCount: Long,
        val activeAmount: Long,
        val paidCount: Long,
        val paidAmount: Long,
        val note: String = ""
    )

    /** Memetakan KPI periode server ke input rincian status (tanpa perhitungan ulang nominal). */
    fun statusInput(kpi: SupabaseRepository.ScopedPeriodKpi): StatusInput = StatusInput(
        period = kpi.period,
        customerCount = kpi.customerCount,
        billingCount = kpi.billingCount,
        paidCount = kpi.paidCount,
        unpaidCount = kpi.unpaidCount,
        totalAmount = kpi.totalAmount,
        paidAmount = kpi.paidAmount,
        unpaidAmount = kpi.unpaidAmount,
        activePreventive = kpi.preventiveCount,
        activeCorrective = kpi.correctiveCount,
        activeIntersection = kpi.intersectionCount,
        activePreventiveAmount = kpi.preventiveAmount,
        activeCorrectiveAmount = kpi.correctiveAmount,
        activeIntersectionAmount = kpi.intersectionAmount,
        paidPreventive = kpi.preventivePaidCount,
        paidCorrective = kpi.correctivePaidCount,
        paidIntersection = kpi.intersectionPaidCount,
        paidPreventiveAmount = kpi.preventivePaidAmount,
        paidCorrectiveAmount = kpi.correctivePaidAmount,
        paidIntersectionAmount = kpi.intersectionPaidAmount
    )

    /**
     * Rincian status tagihan periode aktif. Aturan §4 dipegang: baris PAID masuk LUNAS dan
     * TIDAK PERNAH muncul sebagai tugas aktif (Korektif/Irisan/Preventif).
     */
    fun statusTagihanRows(input: StatusInput): List<StatusTagihanRow> = listOf(
        StatusTagihanRow(
            label = "BELUM LUNAS (UNPAID)",
            activeCount = input.unpaidCount,
            activeAmount = input.unpaidAmount,
            paidCount = 0L,
            paidAmount = 0L,
            note = "Tugas aktif periode ${input.period.ifBlank { "—" }}"
        ),
        StatusTagihanRow(
            label = "LUNAS (PAID)",
            activeCount = 0L,
            activeAmount = 0L,
            paidCount = input.paidCount,
            paidAmount = input.paidAmount,
            note = "Histori; PAID tidak pernah dibalik menjadi UNPAID"
        ),
        StatusTagihanRow(
            label = "PREVENTIF",
            activeCount = input.activePreventive,
            activeAmount = input.activePreventiveAmount,
            paidCount = input.paidPreventive,
            paidAmount = input.paidPreventiveAmount,
            note = "Aktif = UNPAID kategori ini"
        ),
        StatusTagihanRow(
            label = "KOREKTIF",
            activeCount = input.activeCorrective,
            activeAmount = input.activeCorrectiveAmount,
            paidCount = input.paidCorrective,
            paidAmount = input.paidCorrectiveAmount,
            note = "Aktif = UNPAID kategori ini"
        ),
        StatusTagihanRow(
            label = "IRISAN",
            activeCount = input.activeIntersection,
            activeAmount = input.activeIntersectionAmount,
            paidCount = input.paidIntersection,
            paidAmount = input.paidIntersectionAmount,
            note = "Aktif = UNPAID kategori ini"
        )
    )

    /**
     * Ketidakkonsistenan angka SERVER yang harus ditampilkan apa adanya (bukan disembunyikan
     * atau diperbaiki di klien). Kosong = angka konsisten.
     */
    fun statusTagihanWarnings(input: StatusInput): List<String> {
        val warnings = mutableListOf<String>()
        if (input.billingCount > 0L && input.paidCount + input.unpaidCount != input.billingCount) {
            warnings += "Server: lunas ${input.paidCount} + belum ${input.unpaidCount} ≠ " +
                "total tagihan ${input.billingCount}."
        }
        if (input.billingCount > 0L && input.totalAmount <= 0L && input.paidAmount <= 0L) {
            warnings += "Server: nominal periode masih 0 walau ada ${input.billingCount} tagihan — " +
                "indikasi agregat nominal belum terisi (baris dibaca sebagian)."
        }
        if (input.paidCount > 0L && input.paidAmount <= 0L) {
            warnings += "Server: ${input.paidCount} baris LUNAS tanpa nominal (anomali §23; " +
                "sistem tidak mengubahnya otomatis)."
        }
        val categoryActive = input.activePreventive + input.activeCorrective + input.activeIntersection
        if (categoryActive > input.unpaidCount) {
            warnings += "Server: tugas aktif per kategori ($categoryActive) melebihi total UNPAID " +
                "(${input.unpaidCount})."
        }
        return warnings
    }

    // =================================================================================
    // STATUS SINKRONISASI (§6)
    // =================================================================================

    /** Item antrean sinkronisasi (dipetakan dari entitas Room tanpa membawa tipe Room ke UI). */
    data class SyncItem(
        val status: String = "PENDING",
        val timestampMs: Long = 0L,
        val retryCount: Int = 0,
        val lastError: String? = null
    )

    data class SyncMonitor(
        val pending: Int = 0,
        val synced: Int = 0,
        val failed: Int = 0,
        val retries: Int = 0,
        val oldestPendingMs: Long? = null,
        val oldestFailedMs: Long? = null,
        val serverPending: Long? = null,
        val serverNote: String = ""
    ) {
        val queueTotal: Int get() = pending + synced + failed
        val hasWork: Boolean get() = pending > 0 || failed > 0
    }

    /**
     * Ringkasan antrean sinkronisasi + jumlah antrean versi SERVER. Bila `pending_sync` server
     * tidak tersedia (health check gagal), [SyncMonitor.serverPending] tetap null dan
     * [SyncMonitor.serverNote] menjelaskannya — tidak diisi 0 yang bisa dibaca "tidak ada antrean".
     */
    fun syncMonitor(items: List<SyncItem>, serverPending: Long?, nowMs: Long): SyncMonitor {
        val pending = items.filter { it.status == "PENDING" }
        val failed = items.filter { it.status == "FAILED" }
        return SyncMonitor(
            pending = pending.size,
            synced = items.count { it.status == "SYNCED" },
            failed = failed.size,
            retries = items.sumOf { it.retryCount },
            oldestPendingMs = pending.minOfOrNull { it.timestampMs }?.let { (nowMs - it).coerceAtLeast(0L) },
            oldestFailedMs = failed.minOfOrNull { it.timestampMs }?.let { (nowMs - it).coerceAtLeast(0L) },
            serverPending = serverPending,
            serverNote = if (serverPending == null) {
                "pending_sync server belum terbaca (health check tidak tersedia pada sesi ini)"
            } else {
                "pending_sync server: $serverPending"
            }
        )
    }

    // =================================================================================
    // STATUS KONEKSI NYATA (§6) — fakta langganan sempit, bukan label dekoratif
    // =================================================================================

    /**
     * Fakta langganan Realtime sempit. Semua nilai berasal dari perilaku nyata langganan
     * (SUBSCRIBED, event yang benar-benar diterima, jumlah putus) — tidak ada nilai yang
     * dikarang untuk membuat panel tampak "LIVE".
     */
    data class ConnectionFact(
        val state: String = "IDLE",
        val period: String = "",
        val channel: String = "",
        val filter: String = "",
        val subscribed: Boolean = false,
        val networkUp: Boolean = true,
        val appliedEvents: Long = 0L,
        val lastEventAtMs: Long = 0L,
        val lastEventSummary: String = "-",
        val reconnectCount: Int = 0,
        val lastError: String? = null
    )

    data class ConnectionReport(
        val label: String,
        val detail: String,
        val severity: AdminActivityEvent.Severity,
        /** Usia event terakhir (detik); null = belum ada event sejak langganan dibuka. */
        val quietSeconds: Long?,
        /** True HANYA bila langganan benar-benar SUBSCRIBED dan jaringan tersedia. */
        val live: Boolean
    )

    const val QUIET_WARN_SECONDS = 300L

    fun connectionReport(fact: ConnectionFact, nowMs: Long): ConnectionReport {
        val quiet = if (fact.lastEventAtMs > 0L) ((nowMs - fact.lastEventAtMs) / 1000L).coerceAtLeast(0L) else null
        val scope = buildString {
            append("langganan sempit ")
            append(if (fact.channel.isBlank()) "(belum dibuka)" else fact.channel)
            if (fact.filter.isNotBlank()) append(" • filter ").append(fact.filter)
        }
        return when {
            !fact.networkUp -> ConnectionReport(
                "OFFLINE (jaringan perangkat)",
                "$scope • menunggu jaringan kembali; tidak ada event yang diklaim masuk",
                AdminActivityEvent.Severity.ERROR, quiet, false
            )
            fact.subscribed -> {
                val quietNote = when {
                    quiet == null -> "belum ada event sejak langganan dibuka"
                    quiet >= QUIET_WARN_SECONDS -> "tidak ada event ${ageLabel(quiet)} (langganan tetap tersambung)"
                    else -> "event terakhir ${ageLabel(quiet)}: ${fact.lastEventSummary}"
                }
                ConnectionReport(
                    "TERSAMBUNG (SUBSCRIBED)",
                    "$scope • ${fact.appliedEvents} event diterapkan • $quietNote",
                    if (quiet != null && quiet >= QUIET_WARN_SECONDS) AdminActivityEvent.Severity.WARNING
                    else AdminActivityEvent.Severity.INFO,
                    quiet,
                    true
                )
            }
            fact.state == "RECONNECTING" || fact.state == "CONNECTING" -> ConnectionReport(
                if (fact.state == "CONNECTING") "MENGHUBUNGKAN" else "MENYAMBUNG ULANG",
                "$scope • percobaan ke-${fact.reconnectCount.coerceAtLeast(1)}" +
                    (fact.lastError?.let { " • error terakhir: $it" } ?: ""),
                AdminActivityEvent.Severity.WARNING, quiet, false
            )
            fact.state == "IDLE" -> ConnectionReport(
                "BELUM DIBUKA",
                "$scope • ${fact.lastError ?: "periode aktif belum diketahui"}",
                AdminActivityEvent.Severity.WARNING, null, false
            )
            else -> ConnectionReport(
                if (fact.state == "ERROR") "GAGAL TERSAMBUNG" else "TERPUTUS",
                "$scope • ${fact.lastError?.let { "error: $it" } ?: "kanal tidak SUBSCRIBED"} • " +
                    "percobaan ulang ke-${fact.reconnectCount.coerceAtLeast(0)}",
                AdminActivityEvent.Severity.ERROR, quiet, false
            )
        }
    }

    /** Label usia event/zaman yang jujur: null berarti belum ada event, bukan "0 dtk". */
    fun ageLabel(seconds: Long?): String {
        if (seconds == null) return "belum ada event"
        return when {
            seconds < 60L -> "$seconds dtk lalu"
            seconds < 3_600L -> "${seconds / 60L} mnt lalu"
            seconds < 86_400L -> "${seconds / 3_600L} jam lalu"
            else -> "${seconds / 86_400L} hari lalu"
        }
    }

    /** Label permintaan drill-down dari Per Biller ke Aktivitas Biller. */
    fun aktivitasFilterFor(username: String, name: String): String =
        username.trim().ifBlank { name.trim() }

    /** Ringkas jumlah baris tagihan yang sudah dimuat (dipakai label cakupan, bukan KPI). */
    fun loadedLabel(loaded: Int, hasMore: Boolean): String =
        if (hasMore) "$loaded baris termuat (masih ada halaman berikutnya)"
        else "$loaded baris termuat (akhir data dari server)"

    fun rupiahOrDash(amount: Long?): String =
        if (amount == null) "—" else AdminUiFormat.compact(amount)

    fun rupiah(amount: Long?): String = if (amount == null) "—" else AdminUiFormat.rupiah(amount)

    fun pctOrDash(value: Double?): String =
        if (value == null) "—" else "%.1f%%".format(Locale.ROOT, value)

    fun roundAmount(value: Double?): Long? = value?.let { it.roundToLong() }

    fun asLocalDate(dateVal: String): LocalDate? =
        runCatching { LocalDate.parse(dateVal.trim().take(10)) }.getOrNull()
}

/** Pemetaan entitas antrean Room ke item sinkronisasi murni (tanpa membawa tipe Room ke UI). */
fun SyncQueueEntity.toSyncItem(): AdminMonitoringTabs.SyncItem = AdminMonitoringTabs.SyncItem(
    status = status.uppercase(Locale.ROOT),
    timestampMs = timestamp,
    retryCount = retryCount,
    lastError = lastError
)

/**
 * Pemformatan ringkas TANPA Compose supaya modul ini tetap murni dan dapat diuji di JVM.
 * Isinya SAMA PERSIS dengan tampilan panel (§`AdminUi.compact`/`rupiah`), dan UI kini
 * mendelegasikan ke sini supaya hanya ada satu sumber aturan format.
 */
object AdminUiFormat {
    fun rupiah(amount: Long): String =
        "Rp" + java.text.NumberFormat.getIntegerInstance(Locale("id", "ID")).format(amount)

    fun compact(amount: Long): String = when {
        amount >= 1_000_000_000L -> "%.1f M".format(amount / 1_000_000_000.0)
        amount >= 1_000_000L -> "%.1f jt".format(amount / 1_000_000.0)
        amount >= 1_000L -> "%.0f rb".format(amount / 1_000.0)
        else -> amount.toString()
    }
}
