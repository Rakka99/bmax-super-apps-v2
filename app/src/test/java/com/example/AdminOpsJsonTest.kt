package com.example

import com.example.util.admin.AdminOpsJson
import com.example.util.admin.AdminOpsSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminOpsJsonTest {

    private val healthPayload = """
        {
          "generated_at": "2026-10-25T11:06:00+00:00",
          "latest": {
            "captured_at": "2026-10-25T11:05:58.746589+00:00",
            "collector_version": "1.1.0",
            "host": {
              "cpu_count": 4, "cpu_pct": 12.5, "load1": 0.63, "load5": 0.43,
              "load15": 0.36, "mem_total_mb": 15991, "mem_available_mb": 5721,
              "mem_used_mb": 10270, "swap_total_mb": 4095, "swap_used_mb": 0,
              "disk_total_gb": 116.0, "disk_used_gb": 21.0, "disk_avail_gb": 96.0,
              "uptime_seconds": 972000, "psi_some_avg10": 0.0
            },
            "docker": {
              "total": 14, "running": 12, "unhealthy": 0, "critical_total": 9,
              "containers": [
                {"name": "supabase-db", "state": "running", "health": "healthy",
                 "critical": true, "optional": false, "unhealthy": false,
                 "restarts": 0, "mem_mb": 367.1, "cpu_pct": 6.75},
                {"name": "supabase-studio", "state": "exited", "health": "unhealthy",
                 "critical": false, "optional": true, "unhealthy": false,
                 "restarts": 0, "mem_mb": null, "cpu_pct": null}
              ]
            },
            "postgres": {
              "version": "PostgreSQL 17.6", "db_size_mb": 558, "connections": 29,
              "max_connections": 100, "active": 2, "idle": 27, "long_tx": 0,
              "locks_waiting": 0, "cache_hit_pct": 99.7, "slow_queries": 1,
              "deadlocks": 0, "temp_mb": 67530, "dead_tuples": 1083,
              "key_tables_mb": 379, "last_autovacuum": "2026-10-25 10:41:24+00"
            },
            "worker": {
              "container_state": "running", "sync_running": 0, "sync_failed_24h": 27,
              "sync_stuck": 0, "retry_pending": 1, "retry_dead": 300,
              "oldest_retry_age_min": 883, "last_job_at": "2026-10-25 11:04:00+00",
              "last_inquiry_at": "2026-10-25 11:04:34+00", "last_sync_at": "2026-10-25 11:04:34+00",
              "scheduler_jobs": 4
            },
            "redis": {
              "state": "running", "used_memory_mb": 2.2, "peak_memory_mb": 3.1,
              "connected_clients": 3, "evicted_keys": 0, "keys": 19
            },
            "supabase": {
              "checked_at": "2026-10-25T11:05:58+00:00",
              "services": [
                {"name": "Auth", "status": "HEALTHY", "latency_ms": 3, "http_status": 200,
                 "detail": "GoTrue", "critical": true},
                {"name": "Studio", "status": "STOPPED", "latency_ms": null, "http_status": null,
                 "detail": "container=exited", "critical": false}
              ]
            },
            "alerts": [
              {"code": "RETRY_OLD", "level": "WARN", "message": "Retry tertua 883 menit."}
            ]
          },
          "history": [
            {"captured_at": "2026-10-25T11:05:58+00:00", "host": {"cpu_pct": 12.5}, "alerts": []}
          ]
        }
    """.trimIndent()

    @Test
    fun `health snapshot parses real metrics and never turns unavailable into zero`() {
        val health = AdminOpsJson.parseHealth(healthPayload)
        val latest = health.latest
        requireNotNull(latest)
        assertEquals("1.1.0", latest.collectorVersion)
        assertEquals(4, latest.host?.cpuCount ?: -1)
        assertEquals(12.5, latest.host?.cpuPct ?: 0.0, 0.001)
        assertEquals(64.2, latest.host?.memUsedPct ?: 0.0, 0.1)
        assertEquals(14, latest.docker?.total ?: -1)
        assertEquals(2, latest.docker?.containers?.size)
        assertNull(latest.docker?.containers?.first { it.name == "supabase-studio" }?.memMb)
        assertTrue(latest.docker?.containers?.first { it.name == "supabase-studio" }?.optional == true)
        assertEquals(29, latest.postgres?.connections ?: -1)
        assertEquals(100, latest.postgres?.maxConnections ?: -1)
        assertEquals(29.0, latest.postgres?.connectionPct ?: 0.0, 0.01)
        assertEquals(300L, latest.worker?.retryDead ?: -1L)
        assertEquals(2.2, latest.redis?.usedMemoryMb ?: 0.0, 0.01)
        assertEquals(2, latest.supabase?.services?.size)
        assertEquals(AdminOpsSeverity.WARN, latest.alerts.first().severity)
        assertEquals(1, health.history.size)
    }

    @Test
    fun `counts and integrity payload parse with explicit unavailable values`() {
        val counts = AdminOpsJson.parseCounts(
            """{"period":"202610","customers_total":145756,"customers_active":145755,
                "billings_total":202365,"billings_period":29934,"paid_period":25905,
                "unpaid_period":4029,"rptag_period":2143062802,"unpaid_rptag_period":403444974,
                "billers_active":106,"admins_active":2,"sync_running":0,"sync_failed_24h":27,
                "retry_pending":1,"retry_dead":300,"staging_pending":0,
                "last_inquiry_at":"2026-10-25T11:04:34+00:00","last_sync_at":null,
                "last_billing_update_at":null,"last_health_capture_at":null,
                "generated_at":"2026-10-25T11:06:00+00:00"}"""
        )
        assertEquals("202610", counts.period)
        assertEquals(145756L, counts.customersTotal ?: -1L)
        assertEquals(4029L, counts.unpaidPeriod ?: -1L)
        assertNull(counts.lastSyncAt)

        val audit = AdminOpsJson.parseIntegrity(
            """{"checked_at":"2026-10-25T11:04:25+00:00","total_issues":2,
                "findings":[
                  {"code":"PAID_NO_AMOUNT","label":"PAID tanpa nominal valid","severity":"HIGH",
                   "count":10892,"detail":"Status PAID tanpa nominal.","sample":["a","b"]},
                  {"code":"ORPHAN_BILLING","label":"Billing tanpa pelanggan","severity":"HIGH",
                   "count":0,"detail":"Tidak ada.","sample":[]}
                ]}"""
        )
        assertEquals(2, audit.totalIssues)
        assertEquals(1, audit.issueFindings.size)
        assertEquals(10892L, audit.issueFindings.first().count ?: -1L)
        assertEquals(AdminOpsSeverity.CRITICAL, audit.issueFindings.first().severityEnum)
        assertEquals(0L, audit.findings.last().count ?: -1L)
    }

    @Test
    fun `runbook history keeps result and verification and tolerates bad json`() {
        val rows = AdminOpsJson.parseRequests(
            """[
                {"id":"r1","runbook":"refresh_health","risk_level":"L1","status":"SUCCESS",
                 "requested_by_name":"Administrator Bmax","requested_at":"2026-10-25T11:06:11+00:00",
                 "result":{"message":"Metrik terbaru berhasil diambil.","alerts":1},
                 "verification":{"worker_state":"running","sync_running":0},"error":null}
            ]"""
        )
        assertEquals(1, rows.size)
        assertEquals("Metrik terbaru berhasil diambil.", rows.first().resultMessage)
        assertTrue(rows.first().verificationSummary?.contains("worker_state") == true)

        assertEquals(0, AdminOpsJson.parseRequests("not-json").size)
        assertTrue(!AdminOpsJson.parseHealth(null).hasData)
        assertNull(AdminOpsJson.parseCounts("{broken").customersTotal)
    }

    @Test
    fun `settings parse thresholds`() {
        val settings = AdminOpsJson.parseSettings(
            """{"cpu_warn_pct":85,"ram_warn_pct":85,"disk_warn_pct":80,
                "disk_free_min_pct":15,"snapshot_retention_days":14,
                "polling_seconds":120,"updated_at":"2026-10-25T11:04:17+00:00"}"""
        )
        assertEquals(85, settings.cpuWarnPct ?: -1)
        assertEquals(80, settings.diskWarnPct ?: -1)
        assertEquals(14, settings.snapshotRetentionDays ?: -1)
        assertEquals(120, settings.pollingSeconds ?: -1)
    }
}
