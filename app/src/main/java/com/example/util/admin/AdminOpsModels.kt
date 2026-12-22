package com.example.util.admin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.util.Locale

/**
 * MODEL PUSAT OPERASIONAL ADMIN.
 *
 * Semua angka berasal dari snapshot collector VPS (`system_health_snapshots`) dan RPC
 * read-only di database. Modul ini MURNI (tanpa Android/Compose) supaya parser dapat diuji
 * dengan fixture terkontrol.
 *
 * Aturan nilai:
 *  - `null` berarti metrik TIDAK TERSEDIA / gagal diambil. UI wajib menampilkan "—" dan
 *    bukan angka 0 (§17 spesifikasi).
 *  - Tidak ada nilai bisnis (RPTAG/status bayar) yang diubah di sini.
 */

enum class AdminOpsSeverity(val rank: Int) {
    INFO(0), WARN(1), CRITICAL(2);

    companion object {
        fun from(raw: String?): AdminOpsSeverity = when (raw?.trim()?.uppercase(Locale.ROOT)) {
            "CRITICAL", "ERROR", "HIGH" -> CRITICAL
            "WARN", "WARNING", "DEGRADED", "MEDIUM" -> WARN
            else -> INFO
        }
    }
}

data class AdminOpsAlert(
    val code: String = "",
    val level: String = "WARN",
    val message: String = ""
) {
    val severity: AdminOpsSeverity get() = AdminOpsSeverity.from(level)
}

data class AdminHostMetrics(
    val cpuCount: Int? = null,
    val cpuPct: Double? = null,
    val load1: Double? = null,
    val load5: Double? = null,
    val load15: Double? = null,
    val memTotalMb: Long? = null,
    val memAvailableMb: Long? = null,
    val memUsedMb: Long? = null,
    val swapTotalMb: Long? = null,
    val swapUsedMb: Long? = null,
    val diskTotalGb: Double? = null,
    val diskUsedGb: Double? = null,
    val diskAvailGb: Double? = null,
    val uptimeSeconds: Long? = null,
    val psiSomeAvg10: Double? = null
) {
    val memUsedPct: Double?
        get() {
            val total = memTotalMb ?: return null
            val available = memAvailableMb ?: return null
            if (total <= 0) return null
            return (total - available) * 100.0 / total
        }

    val diskUsedPct: Double?
        get() {
            val total = diskTotalGb ?: return null
            val used = diskUsedGb ?: return null
            if (total <= 0.0) return null
            return used * 100.0 / total
        }

    val diskFreePct: Double?
        get() = diskUsedPct?.let { 100.0 - it }

    val loadPerCore: Double?
        get() {
            val cores = cpuCount ?: return null
            val load = load1 ?: return null
            if (cores <= 0) return null
            return load / cores
        }

    val uptimeLabel: String?
        get() = uptimeSeconds?.let {
            val days = it / 86_400
            val hours = (it % 86_400) / 3_600
            val minutes = (it % 3_600) / 60
            "${days}h ${hours}j ${minutes}m"
        }
}

data class AdminContainerMetric(
    val name: String = "",
    val state: String = "",
    val health: String? = null,
    val critical: Boolean = false,
    val optional: Boolean = false,
    val unhealthy: Boolean = false,
    val restarts: Int = 0,
    val memMb: Double? = null,
    val cpuPct: Double? = null
) {
    val isRunning: Boolean get() = state.equals("running", ignoreCase = true)
    val statusLabel: String
        get() = when {
            !isRunning && optional -> "STOPPED (opsional)"
            !isRunning -> "STOPPED"
            health.equals("unhealthy", true) -> "UNHEALTHY"
            health.equals("starting", true) -> "STARTING"
            else -> "RUNNING"
        }
}

data class AdminDockerMetrics(
    val total: Int? = null,
    val running: Int? = null,
    val unhealthy: Int? = null,
    val criticalTotal: Int? = null,
    val containers: List<AdminContainerMetric> = emptyList()
)

data class AdminPostgresMetrics(
    val version: String? = null,
    val dbSizeMb: Long? = null,
    val connections: Int? = null,
    val maxConnections: Int? = null,
    val active: Int? = null,
    val idle: Int? = null,
    val longTx: Int? = null,
    val locksWaiting: Int? = null,
    val cacheHitPct: Double? = null,
    val slowQueries: Int? = null,
    val deadlocks: Int? = null,
    val tempMb: Long? = null,
    val deadTuples: Long? = null,
    val keyTablesMb: Long? = null,
    val lastAutovacuum: String? = null
) {
    val connectionPct: Double?
        get() {
            val max = maxConnections ?: return null
            val used = connections ?: return null
            if (max <= 0) return null
            return used * 100.0 / max
        }
}

data class AdminWorkerMetrics(
    val containerState: String? = null,
    val syncRunning: Long? = null,
    val syncFailed24h: Long? = null,
    val syncStuck: Long? = null,
    val retryPending: Long? = null,
    val retryDead: Long? = null,
    val oldestRetryAgeMin: Long? = null,
    val lastJobAt: String? = null,
    val lastInquiryAt: String? = null,
    val lastSyncAt: String? = null,
    val schedulerJobs: Int? = null
)

data class AdminRedisMetrics(
    val state: String? = null,
    val usedMemoryMb: Double? = null,
    val peakMemoryMb: Double? = null,
    val connectedClients: Int? = null,
    val evictedKeys: Long? = null,
    val keys: Long? = null
)

data class AdminSupabaseService(
    val name: String = "",
    val status: String = "UNKNOWN",
    val latencyMs: Int? = null,
    val httpStatus: Int? = null,
    val detail: String? = null,
    val critical: Boolean = false
) {
    val healthy: Boolean get() = status.equals("HEALTHY", ignoreCase = true)
}

data class AdminSupabaseMetrics(
    val checkedAt: String? = null,
    val services: List<AdminSupabaseService> = emptyList()
)

data class AdminHealthSnapshot(
    val capturedAt: String? = null,
    val collectorVersion: String? = null,
    val host: AdminHostMetrics? = null,
    val docker: AdminDockerMetrics? = null,
    val postgres: AdminPostgresMetrics? = null,
    val worker: AdminWorkerMetrics? = null,
    val redis: AdminRedisMetrics? = null,
    val supabase: AdminSupabaseMetrics? = null,
    val alerts: List<AdminOpsAlert> = emptyList()
) {
    val criticalAlerts: List<AdminOpsAlert> get() = alerts.filter { it.severity == AdminOpsSeverity.CRITICAL }
    val worstSeverity: AdminOpsSeverity
        get() = alerts.maxByOrNull { it.severity.rank }?.severity ?: AdminOpsSeverity.INFO
}

data class AdminOpsHealth(
    val latest: AdminHealthSnapshot? = null,
    val history: List<AdminHealthSnapshot> = emptyList(),
    val generatedAt: String? = null
) {
    val hasData: Boolean get() = latest != null
}

data class AdminOpsCounts(
    val period: String? = null,
    val customersTotal: Long? = null,
    val customersActive: Long? = null,
    val billingsTotal: Long? = null,
    val billingsPeriod: Long? = null,
    val paidPeriod: Long? = null,
    val unpaidPeriod: Long? = null,
    val rptagPeriod: Long? = null,
    val unpaidRptagPeriod: Long? = null,
    val billersActive: Long? = null,
    val adminsActive: Long? = null,
    val syncRunning: Long? = null,
    val syncFailed24h: Long? = null,
    val retryPending: Long? = null,
    val retryDead: Long? = null,
    val stagingPending: Long? = null,
    val lastInquiryAt: String? = null,
    val lastSyncAt: String? = null,
    val lastBillingUpdateAt: String? = null,
    val lastHealthCaptureAt: String? = null,
    val generatedAt: String? = null
)

data class AdminIntegrityFinding(
    val code: String = "",
    val label: String = "",
    val severity: String = "MEDIUM",
    val count: Long? = null,
    val detail: String = "",
    val sample: List<String> = emptyList()
) {
    val severityEnum: AdminOpsSeverity get() = AdminOpsSeverity.from(severity)
    val hasIssue: Boolean get() = (count ?: 0) > 0
}

data class AdminIntegrityAudit(
    val checkedAt: String? = null,
    val findings: List<AdminIntegrityFinding> = emptyList(),
    val totalIssues: Int? = null
) {
    val issueFindings: List<AdminIntegrityFinding> get() = findings.filter { it.hasIssue }
}

data class AdminOpsRequest(
    val id: String = "",
    val runbook: String = "",
    val target: String? = null,
    val riskLevel: String = "L1",
    val status: String = "PENDING",
    val requestedByName: String? = null,
    val requestedAt: String? = null,
    val startedAt: String? = null,
    val finishedAt: String? = null,
    val result: String? = null,
    val verification: String? = null,
    val error: String? = null
) {
    val resultMessage: String?
        get() = extractJsonMessage(result)
    val verificationSummary: String?
        get() = extractJsonMessage(verification)
}

data class AdminRunbookRequestResult(
    val id: String = "",
    val runbook: String = "",
    val riskLevel: String = "L1",
    val status: String = "PENDING",
    val requestedAt: String? = null
)

data class AdminMonitoringSettings(
    val cpuWarnPct: Int? = null,
    val ramWarnPct: Int? = null,
    val diskWarnPct: Int? = null,
    val diskFreeMinPct: Int? = null,
    val snapshotRetentionDays: Int? = null,
    val pollingSeconds: Int? = null,
    val updatedAt: String? = null
)

/**
 * Parser tunggal untuk seluruh payload Pusat Operasional. Tidak melempar exception ke UI:
 * payload rusak/kosong dikembalikan sebagai objek default agar layar menampilkan
 * "Belum dapat diverifikasi" alih-alih crash.
 */
object AdminOpsJson {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseHealth(raw: String?): AdminOpsHealth {
        val root = raw.asObject() ?: return AdminOpsHealth()
        return AdminOpsHealth(
            latest = root.obj("latest")?.let(::snapshot),
            history = root.objects("history").map(::snapshot),
            generatedAt = root.str("generated_at")
        )
    }

    fun parseCounts(raw: String?): AdminOpsCounts {
        val root = raw.asObject() ?: return AdminOpsCounts()
        return AdminOpsCounts(
            period = root.str("period"),
            customersTotal = root.long("customers_total"),
            customersActive = root.long("customers_active"),
            billingsTotal = root.long("billings_total"),
            billingsPeriod = root.long("billings_period"),
            paidPeriod = root.long("paid_period"),
            unpaidPeriod = root.long("unpaid_period"),
            rptagPeriod = root.long("rptag_period"),
            unpaidRptagPeriod = root.long("unpaid_rptag_period"),
            billersActive = root.long("billers_active"),
            adminsActive = root.long("admins_active"),
            syncRunning = root.long("sync_running"),
            syncFailed24h = root.long("sync_failed_24h"),
            retryPending = root.long("retry_pending"),
            retryDead = root.long("retry_dead"),
            stagingPending = root.long("staging_pending"),
            lastInquiryAt = root.str("last_inquiry_at"),
            lastSyncAt = root.str("last_sync_at"),
            lastBillingUpdateAt = root.str("last_billing_update_at"),
            lastHealthCaptureAt = root.str("last_health_capture_at"),
            generatedAt = root.str("generated_at")
        )
    }

    fun parseIntegrity(raw: String?): AdminIntegrityAudit {
        val root = raw.asObject() ?: return AdminIntegrityAudit()
        return AdminIntegrityAudit(
            checkedAt = root.str("checked_at"),
            findings = root.objects("findings").map { f ->
                AdminIntegrityFinding(
                    code = f.str("code").orEmpty(),
                    label = f.str("label").orEmpty(),
                    severity = f.str("severity") ?: "MEDIUM",
                    count = f.long("count"),
                    detail = f.str("detail").orEmpty(),
                    sample = f.strings("sample")
                )
            },
            totalIssues = root.int("total_issues")
        )
    }

    fun parseRequests(raw: String?): List<AdminOpsRequest> {
        val element = raw.asElement() ?: return emptyList()
        val array = when (element) {
            is JsonArray -> element
            is JsonObject -> element["requests"] as? JsonArray ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        return array.mapNotNull { (it as? JsonObject)?.let(::request) }
    }

    fun parseRequestResult(raw: String?): AdminRunbookRequestResult? {
        val root = raw.asObject() ?: return null
        return AdminRunbookRequestResult(
            id = root.str("id").orEmpty(),
            runbook = root.str("runbook").orEmpty(),
            riskLevel = root.str("risk_level") ?: "L1",
            status = root.str("status") ?: "PENDING",
            requestedAt = root.str("requested_at")
        )
    }

    fun parseSettings(raw: String?): AdminMonitoringSettings {
        val root = raw.asObject() ?: return AdminMonitoringSettings()
        return AdminMonitoringSettings(
            cpuWarnPct = root.int("cpu_warn_pct"),
            ramWarnPct = root.int("ram_warn_pct"),
            diskWarnPct = root.int("diskWarnPct") ?: root.int("disk_warn_pct"),
            diskFreeMinPct = root.int("disk_free_min_pct"),
            snapshotRetentionDays = root.int("snapshot_retention_days"),
            pollingSeconds = root.int("polling_seconds"),
            updatedAt = root.str("updated_at")
        )
    }

    fun parseBoolean(raw: String?): Boolean = raw?.trim()?.equals("true", ignoreCase = true) == true

    // ---------------------------------------------------------------------------------
    // Parser internal
    // ---------------------------------------------------------------------------------

    private fun snapshot(root: JsonObject): AdminHealthSnapshot = AdminHealthSnapshot(
        capturedAt = root.str("captured_at"),
        collectorVersion = root.str("collector_version"),
        host = root.obj("host")?.let(::host),
        docker = root.obj("docker")?.let(::docker),
        postgres = root.obj("postgres")?.let(::postgres),
        worker = root.obj("worker")?.let(::worker),
        redis = root.obj("redis")?.let(::redis),
        supabase = root.obj("supabase")?.let(::supabase),
        alerts = root.objects("alerts").map {
            AdminOpsAlert(
                code = it.str("code").orEmpty(),
                level = it.str("level") ?: "WARN",
                message = it.str("message").orEmpty()
            )
        }
    )

    private fun host(o: JsonObject) = AdminHostMetrics(
        cpuCount = o.int("cpu_count"),
        cpuPct = o.double("cpu_pct"),
        load1 = o.double("load1"),
        load5 = o.double("load5"),
        load15 = o.double("load15"),
        memTotalMb = o.long("mem_total_mb"),
        memAvailableMb = o.long("mem_available_mb"),
        memUsedMb = o.long("mem_used_mb"),
        swapTotalMb = o.long("swap_total_mb"),
        swapUsedMb = o.long("swap_used_mb"),
        diskTotalGb = o.double("disk_total_gb"),
        diskUsedGb = o.double("disk_used_gb"),
        diskAvailGb = o.double("disk_avail_gb"),
        uptimeSeconds = o.long("uptime_seconds"),
        psiSomeAvg10 = o.double("psi_some_avg10")
    )

    private fun docker(o: JsonObject) = AdminDockerMetrics(
        total = o.int("total"),
        running = o.int("running"),
        unhealthy = o.int("unhealthy"),
        criticalTotal = o.int("critical_total"),
        containers = o.objects("containers").map { c ->
            AdminContainerMetric(
                name = c.str("name").orEmpty(),
                state = c.str("state").orEmpty(),
                health = c.str("health"),
                critical = c.bool("critical") ?: false,
                optional = c.bool("optional") ?: false,
                unhealthy = c.bool("unhealthy") ?: false,
                restarts = c.int("restarts") ?: 0,
                memMb = c.double("mem_mb"),
                cpuPct = c.double("cpu_pct")
            )
        }
    )

    private fun postgres(o: JsonObject) = AdminPostgresMetrics(
        version = o.str("version"),
        dbSizeMb = o.long("db_size_mb"),
        connections = o.int("connections"),
        maxConnections = o.int("max_connections"),
        active = o.int("active"),
        idle = o.int("idle"),
        longTx = o.int("long_tx"),
        locksWaiting = o.int("locks_waiting"),
        cacheHitPct = o.double("cache_hit_pct"),
        slowQueries = o.int("slow_queries"),
        deadlocks = o.int("deadlocks"),
        tempMb = o.long("temp_mb"),
        deadTuples = o.long("dead_tuples"),
        keyTablesMb = o.long("key_tables_mb"),
        lastAutovacuum = o.str("last_autovacuum")
    )

    private fun worker(o: JsonObject) = AdminWorkerMetrics(
        containerState = o.str("container_state"),
        syncRunning = o.long("sync_running"),
        syncFailed24h = o.long("sync_failed_24h"),
        syncStuck = o.long("sync_stuck"),
        retryPending = o.long("retry_pending"),
        retryDead = o.long("retry_dead"),
        oldestRetryAgeMin = o.long("oldest_retry_age_min"),
        lastJobAt = o.str("last_job_at"),
        lastInquiryAt = o.str("last_inquiry_at"),
        lastSyncAt = o.str("last_sync_at"),
        schedulerJobs = o.int("scheduler_jobs")
    )

    private fun redis(o: JsonObject) = AdminRedisMetrics(
        state = o.str("state"),
        usedMemoryMb = o.double("used_memory_mb"),
        peakMemoryMb = o.double("peak_memory_mb"),
        connectedClients = o.int("connected_clients"),
        evictedKeys = o.long("evicted_keys"),
        keys = o.long("keys")
    )

    private fun supabase(o: JsonObject) = AdminSupabaseMetrics(
        checkedAt = o.str("checked_at"),
        services = o.objects("services").map { s ->
            AdminSupabaseService(
                name = s.str("name").orEmpty(),
                status = s.str("status") ?: "UNKNOWN",
                latencyMs = s.int("latency_ms"),
                httpStatus = s.int("http_status"),
                detail = s.str("detail"),
                critical = s.bool("critical") ?: false
            )
        }
    )

    private fun request(o: JsonObject) = AdminOpsRequest(
        id = o.str("id").orEmpty(),
        runbook = o.str("runbook").orEmpty(),
        target = o.str("target"),
        riskLevel = o.str("risk_level") ?: "L1",
        status = o.str("status") ?: "PENDING",
        requestedByName = o.str("requested_by_name"),
        requestedAt = o.str("requested_at"),
        startedAt = o.str("started_at"),
        finishedAt = o.str("finished_at"),
        result = o.str("result") ?: o.raw("result"),
        verification = o.str("verification") ?: o.raw("verification"),
        error = o.str("error")
    )

}

/** Mengambil pesan manusiawi dari result/verification JSON; fallback ke teks JSON. */
private fun extractJsonMessage(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    return runCatching {
        val element = Json.parseToJsonElement(raw)
        when (element) {
            is JsonObject -> element.str("message") ?: element.toString()
            is JsonPrimitive -> element.contentOrNull
            else -> element.toString()
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }
}

// -------------------------------------------------------------------------------------
// Akses JSON aman (null = tidak tersedia, bukan nol)
// -------------------------------------------------------------------------------------

private fun String?.asElement(): JsonElement? {
    if (this.isNullOrBlank()) return null
    return runCatching { Json.parseToJsonElement(this) }.getOrNull()
}

private fun String?.asObject(): JsonObject? = asElement() as? JsonObject

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.raw(key: String): String? {
    val value = this[key] ?: return null
    return if (value is JsonNull) null else value.toString()
}

private fun JsonObject.str(key: String): String? = when (val value = this[key]) {
    null, is JsonNull -> null
    is JsonPrimitive -> value.contentOrNull
    else -> null
}

private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

private fun JsonObject.double(key: String): Double? =
    (this[key] as? JsonPrimitive)?.doubleOrNull

private fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.objects(key: String): List<JsonObject> =
    ((this[key] as? JsonArray) ?: JsonArray(emptyList())).mapNotNull { it as? JsonObject }

private fun JsonObject.strings(key: String): List<String> =
    ((this[key] as? JsonArray) ?: JsonArray(emptyList())).mapNotNull {
        (it as? JsonPrimitive)?.contentOrNull
    }

/** Format angka aman untuk UI: nilai tidak tersedia tidak pernah menjadi "0". */
object AdminOpsFormat {
    fun number(value: Long?): String = value?.let { String.format(Locale.US, "%,d", it) } ?: "—"
    fun int(value: Int?): String = value?.toString() ?: "—"
    fun decimal(value: Double?, suffix: String = "", digits: Int = 1): String =
        value?.let { String.format(Locale.US, "%.${digits}f%s", it, suffix) } ?: "—"
    fun pct(value: Double?): String = value?.let { String.format(Locale.US, "%.0f%%", it) } ?: "—"
    fun text(value: String?): String = value?.takeIf { it.isNotBlank() } ?: "—"
    fun mb(value: Long?): String = value?.let { "${number(it)} MB" } ?: "—"
    fun gb(value: Double?): String = value?.let { String.format(Locale.US, "%.1f GB", it) } ?: "—"
}

fun friendlyAdminOpsError(error: Throwable?, fallback: String): String {
    val message = error?.message?.trim().orEmpty()
    if (message.isBlank()) return fallback
    return when {
        message.contains("FORBIDDEN_GLOBAL_OPERATION", true) -> "Fitur ini hanya untuk Admin global (tanpa ULP)."
        message.contains("FORBIDDEN_ADMIN_ONLY", true) -> "Fitur ini hanya untuk Admin."
        message.contains("FORBIDDEN", true) -> "Akun ini tidak memiliki izin Admin untuk tindakan tersebut."
        message.contains("CONFIRMATION_REQUIRED", true) -> "Tindakan ini memerlukan konfirmasi Admin."
        message.contains("RUNBOOK_ALREADY_QUEUED", true) -> "Permintaan yang sama masih diproses."
        message.contains("RUNBOOK_NOT_ALLOWED", true) -> "Runbook tidak diizinkan oleh kebijakan server."
        message.contains("AUTH_REQUIRED", true) -> "Sesi berakhir. Silakan login ulang."
        message.contains("timeout", true) -> "Server tidak merespons tepat waktu. Data lama tetap ditampilkan."
        else -> fallback
    }
}
