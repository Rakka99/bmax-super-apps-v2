package com.example.util.admin

import java.util.Locale

/**
 * MODEL & KEBIJAKAN ADMIN PANEL Bmax SuperApps (Enterprise Monitoring & Control Center).
 *
 * Aturan nilai (WARISI existing, TIDAK diubah di sini):
 *  - RPTAG  = `CustomerEntity.billAmount` (SALDO/dashboard TIDAK PERNAH memakai admin PLN).
 *  - Total invoice = hasil kanonik `TagihanCalculator.resolveBillingAmount(...)`
 *    (RPTAG + Admin PLN + denda sesuai aturan kategori/periode — lihat §3 spesifikasi).
 * Modul ini hanya MEMBACA dan MERANGKUM; tidak pernah menulis status/nominal tagihan.
 */

/** KPI utama dashboard admin. */
data class AdminKpi(
    val title: String,
    val value: String,
    val detail: String,
    val changePercent: Double? = null,
    val accentHex: String = "#1E77FF"
)

/** Baris pelanggan untuk tabel admin (denormalisasi ringan dari CustomerEntity). */
data class AdminCustomerRow(
    val idpel: String,
    val name: String,
    val tariff: String,
    val power: String,
    val period: String,
    val category: String,
    val status: String,          // LUNAS / UNPAID
    val rptag: Long,             // RPTAG murni (tanpa admin PLN) — §3
    val adminPln: Long,
    val penalty: Long,
    val invoiceTotal: Long,      // kanonik dari TagihanCalculator
    val username: String,        // billerName sebagai username pelaksana
    val biller: String,
    val region: String = "-",        // unit/wilayah biller
    val supervisor: String = "-",    // mapping best-effort dari daftar user
    val lastSyncLabel: String = "-",
    val lat: Double? = null,
    val lng: Double? = null,
    /**
     * True bila kolom tagihan baris tersedia: phase_74 mengirimnya dari SERVER (`bill_*`),
     * dengan cache lokal sebagai fallback bila server belum mengirim kolom tersebut.
     * Baris tanpa keduanya menampilkan "—" — bukan angka 0 yang menyesatkan (§17).
     */
    val cacheEnriched: Boolean = false
)

/** Filter tabel pelanggan/monitoring. */
data class AdminCustomerFilter(
    val query: String = "",
    val biller: String? = null,
    val supervisor: String? = null,
    val region: String? = null,
    val category: String? = null,   // PREVENTIF/KOREKTIF/IRISAN/LUNAS
    val paidOnly: Boolean? = null,  // null = semua
    val period: String? = null
) {
    fun matches(row: AdminCustomerRow): Boolean {
        if (query.isNotBlank()) {
            val q = query.trim().lowercase(Locale.ROOT)
            val hay = "${row.idpel} ${row.name} ${row.username} ${row.biller}".lowercase(Locale.ROOT)
            if (q !in hay) return false
        }
        if (biller != null && row.biller != biller) return false
        if (supervisor != null && !row.supervisor.equals(supervisor, ignoreCase = true)) return false
        if (region != null && row.region != region) return false
        if (category != null) {
            if (category == "LUNAS") {
                if (row.status != "LUNAS") return false
            } else {
                // Aturan §4: data PAID masuk status LUNAS dan tidak lagi tampil pada
                // daftar kategori Korektif/Irisan/Preventif.
                if (row.status == "LUNAS") return false
                if (!row.category.equals(category, ignoreCase = true)) return false
            }
        }
        if (paidOnly != null) {
            val isPaid = row.status == "LUNAS"
            if (paidOnly != isPaid) return false
        }
        if (period != null && row.period != period) return false
        return true
    }
}

/** Statistik satu biller untuk ranking performa. */
data class AdminBillerStat(
    val username: String,
    val name: String,
    val customers: Int = 0,
    val paid: Int = 0,
    val unpaid: Int = 0,
    val rptag: Long = 0L,
    val unpaidRptag: Long = 0L,
    val validated: Int = 0,
    val synced: Int = 0
) {
    val paymentRate: Double get() = if (customers == 0) 0.0 else paid * 100.0 / customers
    val validationRate: Double get() = if (customers == 0) 0.0 else validated * 100.0 / customers
}

/** Item feed aktivitas real-time. */
data class AdminActivityEvent(
    val timestampMs: Long,
    val kind: Kind,
    val title: String,
    val detail: String,
    val severity: Severity = Severity.INFO
) {
    enum class Kind { PAYMENT, STATUS_CHANGE, CUSTOMER_UPDATE, INVOICE, SYNC_OK, SYNC_FAIL, RETRY, LOGIN, LOGOUT, GPS, PROVIDER_ERROR, DB }
    enum class Severity { INFO, WARNING, ERROR, CRITICAL }
}

/** Kesehatan komponen sistem untuk widget System Health. */
data class AdminSystemHealth(
    val database: Component = Component("Database", "UNKNOWN"),
    val realtime: Component = Component("Realtime", "UNKNOWN"),
    val syncEngine: Component = Component("Sync Engine", "UNKNOWN"),
    val provider: Component = Component("Provider", "UNKNOWN"),
    val queue: Component = Component("Queue", "UNKNOWN")
) {
    data class Component(val label: String, val status: String, val detail: String = "", val updatedAtMs: Long = 0L) {
        /**
         * Severity dibaca dari TOKEN status sebelum ":" (bukan substring bebas) supaya
         * "ERROR: DISCONNECTED" tidak salah dibaca INFO karena mengandung "CONNECTED".
         */
        val severity: AdminActivityEvent.Severity
            get() {
                val head = status.substringBefore(":").trim().uppercase(Locale.ROOT)
                return when (head) {
                    "ONLINE", "CONNECTED", "RUNNING", "HEALTHY", "NORMAL" -> AdminActivityEvent.Severity.INFO
                    "UNKNOWN" -> AdminActivityEvent.Severity.WARNING
                    else -> if (head.contains("WARN") || head.contains("DEGRADED") || head.contains("PENDING")) {
                        AdminActivityEvent.Severity.WARNING
                    } else AdminActivityEvent.Severity.ERROR
                }
            }
    }
    val worst: AdminActivityEvent.Severity
        get() = listOf(database, realtime, syncEngine, provider, queue).maxOf { it.severity }
}

/** Status GPS satu user (berbasis data lokasi NYATA yang pernah diterima). */
data class AdminGpsUser(
    val username: String,
    val name: String,
    val role: String,
    val region: String,
    /** Username/kode petugas asli; dipakai di detail tanpa mengganti nama tampilan. */
    val billerUsername: String = "",
    val billerId: String = "",
    /** URL foto profil dari server bila tersedia; null = tampilkan avatar inisial. */
    val photoUrl: String? = null,
    val lat: Double,
    val lng: Double,
    val accuracyM: Float? = null,
    val gpsTimestampMs: Long?,
    val onlineHint: Boolean = false,
    val sourceLabel: String
) {
    val gpsStatus: GpsStatus
        get() = when {
            gpsTimestampMs == null -> GpsStatus.NO_LOCATION
            isLive(gpsTimestampMs) -> GpsStatus.LIVE
            isRecent(gpsTimestampMs) -> GpsStatus.RECENT
            isStale(gpsTimestampMs) -> GpsStatus.STALE
            else -> GpsStatus.OFFLINE
        }

    companion object {
        const val LIVE_MS = 2 * 60_000L        // ≤2 menit: LIVE
        const val RECENT_MS = 15 * 60_000L     // ≤15 menit: RECENT
        const val STALE_MS = 60 * 60_000L      // ≤1 jam: STALE, selebihnya OFFLINE
        fun isLive(ts: Long, now: Long = System.currentTimeMillis()) = now - ts <= LIVE_MS
        fun isRecent(ts: Long, now: Long = System.currentTimeMillis()) = now - ts <= RECENT_MS
        fun isStale(ts: Long, now: Long = System.currentTimeMillis()) = now - ts <= STALE_MS
    }

    enum class GpsStatus(val label: String, val dotHex: String) {
        LIVE("LIVE", "#22C55E"),
        RECENT("RECENT", "#16A34A"),
        STALE("STALE", "#EAB308"),
        OFFLINE("OFFLINE", "#EF4444"),
        NO_LOCATION("NO LOCATION", "#9CA3AF")
    }
}

/** RBAC sederhana untuk panel (§34). Role di luar ini tidak melihat panel. */
enum class UserRoleEnum { SUPER_ADMIN, ADMIN, SUPERVISOR, BILLER }

object AdminPermissions {
    const val GPS_MONITORING_VIEW = "GPS_MONITORING_VIEW"
    const val GPS_LOCATION_DETAIL_VIEW = "GPS_LOCATION_DETAIL_VIEW"
    const val GPS_LOCATION_HISTORY_VIEW = "GPS_LOCATION_HISTORY_VIEW"
    const val GPS_AUDIT_VIEW = "GPS_AUDIT_VIEW"
    const val GPS_CONFIGURATION_MANAGE = "GPS_CONFIGURATION_MANAGE"

    private val full = setOf(
        GPS_MONITORING_VIEW, GPS_LOCATION_DETAIL_VIEW, GPS_LOCATION_HISTORY_VIEW,
        GPS_AUDIT_VIEW, GPS_CONFIGURATION_MANAGE
    )

    fun gpsPermissions(role: UserRoleEnum): Set<String> = when (role) {
        UserRoleEnum.SUPER_ADMIN -> full
        UserRoleEnum.ADMIN -> full - GPS_CONFIGURATION_MANAGE
        UserRoleEnum.SUPERVISOR -> setOf(GPS_MONITORING_VIEW, GPS_LOCATION_DETAIL_VIEW)
        UserRoleEnum.BILLER -> emptySet()
    }

    fun canManageSettings(role: UserRoleEnum): Boolean =
        role == UserRoleEnum.SUPER_ADMIN || role == UserRoleEnum.ADMIN

    fun canManageUsers(role: UserRoleEnum): Boolean =
        role == UserRoleEnum.SUPER_ADMIN || role == UserRoleEnum.ADMIN
}

/**
 * Audit log aksi admin: buffer in-memory per sesi (selalu aktif, tetap bekerja offline)
 * PLUS sink opsional ke server (`admin_log_audit`) yang dipasang panel saat dibuka — §15.
 * Kegagalan persistensi ke server TIDAK boleh menutupi aksi: entri sesi tetap tercatat.
 */
object AdminAuditLog {
    data class Entry(
        val timestampMs: Long,
        val actor: String,
        val role: String,
        val activity: String,
        val module: String,
        val objectAffected: String,
        val previousValue: String? = null,
        val newValue: String? = null,
        val status: String = "OK",
        val detail: String? = null
    )

    private val entries = ArrayDeque<Entry>()
    private const val MAX = 500

    /** Sink persistensi server (best-effort). Dipasang/dilepas oleh panel (§15). */
    @Volatile
    private var sink: ((Entry) -> Unit)? = null

    @Synchronized
    fun setSink(newSink: ((Entry) -> Unit)?) {
        sink = newSink
    }

    @Synchronized
    fun record(
        actor: String, role: String, activity: String, module: String,
        objectAffected: String, previousValue: String? = null, newValue: String? = null,
        status: String = "OK", nowMs: Long = System.currentTimeMillis(), detail: String? = null
    ) {
        val entry = Entry(nowMs, actor, role, activity, module, objectAffected, previousValue, newValue, status, detail)
        entries.addFirst(entry)
        while (entries.size > MAX) entries.removeLast()
        // Dicatat dulu ke buffer sesi; persistensi server hanya usaha tambahan.
        sink?.invoke(entry)
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.toList()

    @Synchronized
    fun recordGpsAccess(admin: String, role: String, targetUser: String) {
        record(admin, role, "Melihat detail lokasi GPS", "GPS", targetUser)
    }

    @Synchronized
    fun clearForTest() = entries.clear()
    @Synchronized
    fun sizeForTest(): Int = entries.size
}

// -------------------------------------------------------------------------------------
// HELPER PERIODE & DENDA IRISAN
// -------------------------------------------------------------------------------------

object AdminPeriodUtil {
    private val MONTHS = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "mei" to 5, "may" to 5, "jun" to 6,
        "jul" to 7, "agu" to 8, "ags" to 8, "aug" to 8, "sep" to 9, "okt" to 10, "oct" to 10,
        "nov" to 11, "des" to 12, "dec" to 12
    )

    /** Parse "MMM / YYYY" (id/en, toleran spasi) → (year, month). Null bila tak dikenali. */
    fun parsePeriod(period: String?): Pair<Int, Int>? {
        if (period.isNullOrBlank()) return null
        val cleaned = period.trim().lowercase(Locale.ROOT).replace("/", " ").split(Regex("\\s+"))
        if (cleaned.size < 2) return null
        val month = MONTHS[cleaned[0].take(3)] ?: return null
        val year = cleaned[1].toIntOrNull() ?: return null
        return year to month
    }

    /**
     * Jumlah bulan tunggakan periode [period] terhadap [nowYear]/[nowMonth] (1=Jan).
     * Pergeseran lintas tahun dihitung linear; periode masa depan → 0.
     */
    fun overdueMonths(period: String?, nowYear: Int, nowMonth: Int): Int {
        val parsed = parsePeriod(period) ?: return 0
        val (y, m) = parsed
        val diff = (nowYear - y) * 12 + (nowMonth - m)
        return diff.coerceAtLeast(0)
    }

    /**
     * PREVIEW denda irisan: [penaltyPerMonth] × jumlah bulan tunggakan (1 bulan = 1× denda,
     * 2 bulan = 2× denda, dst. — §4). Nilai TIDAK menimpa data; hanya rekomendasi tampilan.
     */
    fun irisPenaltyPreview(currentPenalty: Long, period: String?, penaltyPerMonth: Long, nowYear: Int, nowMonth: Int): Long {
        if (penaltyPerMonth <= 0) return currentPenalty
        val months = overdueMonths(period, nowYear, nowMonth)
        return penaltyPerMonth * months
    }
}

// -------------------------------------------------------------------------------------
// FEATURE FLAG & KILL SWITCH MIGRASI (Fase 12–14, §49, §54)
// -------------------------------------------------------------------------------------

/**
 * Feature flag migrasi dashboard V2 (§49). Default aman: hanya ADMIN/SUPERVISOR yang
 * mendapat dashboard baru; BILLER TIDAK PERNAH punya flag (§49: BILLER_DASHBOARD_V2=FALSE).
 * Setel `false` untuk kill switch darurat tanpa deploy ulang (§54).
 */
object AdminFeatureFlags {
    @Volatile var ADMIN_DASHBOARD_V2: Boolean = true
    @Volatile var SUPERVISOR_DASHBOARD_V2: Boolean = true
    @Volatile var GPS_MONITORING_V2: Boolean = true
    @Volatile var REALTIME_MONITORING_V2: Boolean = true
    @Volatile var REPORTING_V2: Boolean = true
    @Volatile var ADMIN_CONTROL_V2: Boolean = true

    /** Kill switch darurat: matikan dashboard V2 untuk semua role tanpa sentuh Biller. */
    fun emergencyDisableAll() {
        ADMIN_DASHBOARD_V2 = false
        SUPERVISOR_DASHBOARD_V2 = false
    }

    fun restoreDefaults() {
        ADMIN_DASHBOARD_V2 = true
        SUPERVISOR_DASHBOARD_V2 = true
    }

    /**
     * Matriks role-router (§2, §49): ADMIN/SUPER_ADMIN → flag Admin; SUPERVISOR → flag
     * Supervisor; BILLER SELALU false tanpa kecuali (tidak tersedia flag Biller).
     */
    fun panelAllowedForRole(role: UserRoleEnum): Boolean = when (role) {
        UserRoleEnum.SUPER_ADMIN, UserRoleEnum.ADMIN -> ADMIN_DASHBOARD_V2
        UserRoleEnum.SUPERVISOR -> SUPERVISOR_DASHBOARD_V2
        UserRoleEnum.BILLER -> false
    }
}

// -------------------------------------------------------------------------------------
// SCOPE DASHBOARD PER ROLE (Fase 3 & 6, §16, §27, §62)
// -------------------------------------------------------------------------------------

/**
 * Scope data dashboard (§16): ADMIN = SELURUH SISTEM, SUPERVISOR = wilayah/unit
 * tanggung jawabnya (`UserSession.unit` = ulp_id dari server). BILLER tidak pernah
 * memakai dashboard ini (role router mengarahkan ke sistem existing).
 */
data class AdminDashboardScope(
    val isGlobal: Boolean,
    val unit: String,
    /** Nama ULP untuk tampilan; [unit] tetap ID ULP agar pencocokan baris tidak berubah. */
    val displayUnit: String = unit
) {
    val label: String
        get() = when {
            isGlobal -> "SELURUH SISTEM"
            unit.isBlank() -> "ULP BELUM DITETAPKAN"
            displayUnit.isBlank() -> "ULP"
            else -> "ULP ${displayUnit.trim().uppercase(Locale.ROOT)}"
        }

    /** Row lolos scope? Global = semua; supervisor = hanya region/supervisor/unit-nya. */
    fun matches(row: AdminCustomerRow): Boolean {
        if (isGlobal) return true
        if (unit.isBlank()) return false // supervisor tanpa assignment tidak melihat apa pun
        return row.region.equals(unit, ignoreCase = true) ||
            row.supervisor.equals(unit, ignoreCase = true) ||
            row.username.equals(unit, ignoreCase = true)
    }

    companion object {
        fun forRole(
            role: UserRoleEnum,
            unit: String,
            displayUnit: String = unit
        ): AdminDashboardScope =
            if (role == UserRoleEnum.ADMIN || role == UserRoleEnum.SUPER_ADMIN) {
                AdminDashboardScope(isGlobal = true, unit = unit, displayUnit = displayUnit)
            } else {
                AdminDashboardScope(isGlobal = false, unit = unit, displayUnit = displayUnit)
            }
    }
}

/**
 * Deteksi anomali data (§23, §61): PAID tanpa nominal wajib terdeteksi 100%, dan
 * sistem TIDAK PERNAH mengubah PAID → UNPAID (helper ini hanya menandai, tidak menulis).
 */
object AdminAnomaly {
    fun paidWithoutNominal(row: AdminCustomerRow): Boolean =
        row.status == "LUNAS" && row.rptag <= 0L && row.invoiceTotal <= 0L
}

/** Builder CSV sederhana (escape tanda kutip & koma) untuk export laporan. */
object AdminCsv {
    fun escape(field: String): String =
        if (field.contains('"') || field.contains(',') || field.contains('\n')) {
            "\"${field.replace("\"", "\"\"")}\""
        } else field

    fun build(header: List<String>, rows: List<List<String>>): String =
        buildString {
            append(header.joinToString(",") { escape(it) }).append("\r\n")
            rows.forEach { row -> append(row.joinToString(",") { escape(it) }).append("\r\n") }
        }
}
