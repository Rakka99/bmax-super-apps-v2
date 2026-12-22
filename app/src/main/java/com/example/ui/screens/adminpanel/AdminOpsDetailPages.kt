package com.example.ui.screens.adminpanel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.util.admin.AdminIntegrityFinding
import com.example.util.admin.AdminOpsFormat
import com.example.util.admin.AdminOpsRequest
import com.example.util.admin.AdminOpsSeverity
import com.example.util.admin.AdminOpsViewModel
import com.example.util.admin.AdminSupabaseService

// =====================================================================================
// SUPABASE
// =====================================================================================

@Composable
fun OpsSupabasePage(vm: AdminOpsViewModel) {
    val state by vm.health.collectAsState()
    OpsAutoRefresh(vm)
    val supabase = state.data?.latest?.supabase

    LazyColumn(
        Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            OpsPageHeader("Supabase Local", "PostgreSQL dipisahkan dari Auth/REST/Realtime", state) { vm.refreshHealth() }
        }
        if (supabase == null) {
            item { OpsLoadingOrEmpty(state) { vm.refreshHealth() } }
        } else {
            item {
                OpsNote(
                    "Pemeriksaan memakai health endpoint lokal dan health container. Tidak ada " +
                        "password, service-role key, JWT, atau connection string yang ditampilkan.",
                    AdminUi.Blue
                )
            }
            item { AdminSectionTitle("Layanan Inti") }
            items(supabase.services.filter { it.critical }, key = { it.name }) { service ->
                SupabaseServiceCard(service)
            }
            item { AdminSectionTitle("Layanan Pendukung / Opsional") }
            items(supabase.services.filterNot { it.critical }, key = { it.name }) { service ->
                SupabaseServiceCard(service)
            }
            item {
                val down = supabase.services.filter { it.critical && !it.healthy }
                if (down.isEmpty()) {
                    OpsNote("Seluruh layanan inti melaporkan sehat pada pemeriksaan terakhir.", AdminUi.Green)
                } else {
                    OpsNote(
                        "Layanan inti bermasalah: ${down.joinToString { it.name }}. Periksa container dan log " +
                            "sebelum melakukan restart.",
                        AdminUi.Red
                    )
                }
                Text(
                    "Waktu pemeriksaan: ${shortTime(supabase.checkedAt)}",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item { OpsAutoRefreshHint() }
        }
    }
}

@Composable
private fun SupabaseServiceCard(service: AdminSupabaseService) {
    val color = when {
        service.healthy -> AdminUi.Green
        service.status.equals("STOPPED", true) -> AdminUi.Gray
        service.status.equals("DEGRADED", true) -> AdminUi.Amber
        else -> AdminUi.Red
    }
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(color, CircleShape))
            Spacer(Modifier.width(7.dp))
            Text(service.name, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.weight(1f))
            AdminStatusBadge(service.status)
        }
        Spacer(Modifier.height(4.dp))
        Row {
            Text("Latensi ${service.latencyMs?.let { "$it ms" } ?: "—"}", fontSize = 10.sp, modifier = Modifier.weight(1f))
            Text("HTTP ${service.httpStatus ?: "—"}", fontSize = 10.sp, modifier = Modifier.weight(1f))
            Text(if (service.critical) "Inti" else "Opsional", fontSize = 10.sp)
        }
        service.detail?.takeIf { it.isNotBlank() }?.let {
            Text(
                it.take(160),
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// =====================================================================================
// DATABASE POSTGRESQL
// =====================================================================================

@Composable
fun OpsDatabasePage(vm: AdminOpsViewModel) {
    val state by vm.health.collectAsState()
    OpsAutoRefresh(vm)
    val pg = state.data?.latest?.postgres

    LazyColumn(
        Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OpsPageHeader("PostgreSQL", "Koneksi, cache, lock, vacuum, dan kapasitas", state) { vm.refreshHealth() }
        }
        if (pg == null) {
            item { OpsLoadingOrEmpty(state) { vm.refreshHealth() } }
        } else {
            item {
                AdminCard {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { OpsMetricTile("Versi", pg.version ?: "—") }
                        Box(Modifier.weight(1f)) { OpsMetricTile("Ukuran DB", AdminOpsFormat.mb(pg.dbSizeMb)) }
                        Box(Modifier.weight(1f)) { OpsMetricTile("Cache hit", AdminOpsFormat.pct(pg.cacheHitPct), color = if ((pg.cacheHitPct ?: 100.0) < 95) AdminUi.Amber else AdminUi.Green) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { OpsMetricTile("Koneksi", "${pg.connections ?: "—"}/${pg.maxConnections ?: "—"}", "${AdminOpsFormat.pct(pg.connectionPct)} terpakai") }
                        Box(Modifier.weight(1f)) { OpsMetricTile("Aktif / idle", "${pg.active ?: "—"} / ${pg.idle ?: "—"}") }
                        Box(Modifier.weight(1f)) { OpsMetricTile("Lock menunggu", "${pg.locksWaiting ?: "—"}", color = if ((pg.locksWaiting ?: 0) > 0) AdminUi.Red else AdminUi.Green) }
                    }
                }
            }
            item {
                AdminCard {
                    AdminDetailRow("Transaksi idle > 5 menit", "${pg.longTx ?: "—"}")
                    AdminDetailRow("Query aktif > 30 detik", "${pg.slowQueries ?: "—"}")
                    AdminDetailRow("Deadlock tercatat", "${pg.deadlocks ?: "—"}")
                    AdminDetailRow("Dead tuple (4 tabel kunci)", AdminOpsFormat.number(pg.deadTuples))
                    AdminDetailRow("Ukuran 4 tabel kunci", AdminOpsFormat.mb(pg.keyTablesMb))
                    AdminDetailRow("Temp write kumulatif", AdminOpsFormat.mb(pg.tempMb))
                    AdminDetailRow("Autovacuum terakhir (billings)", shortTime(pg.lastAutovacuum))
                }
            }
            item {
                AdminSectionTitle("Rekomendasi Berbasis Bukti")
                val recommendations = buildList {
                    if ((pg.connectionPct ?: 0.0) >= 85) add("Koneksi mendekati batas. Periksa koneksi idle dan pooler; jangan menaikkan max_connections tanpa evaluasi RAM.")
                    if ((pg.cacheHitPct ?: 100.0) < 95) add("Cache hit rendah. Periksa query berulang dan working set; jangan langsung menambah shared_buffers.")
                    if ((pg.longTx ?: 0) > 0) add("Ada transaksi idle > 5 menit. Identifikasi sumbernya sebelum memutus koneksi.")
                    if ((pg.deadTuples ?: 0) > 100_000) add("Dead tuple tinggi. Jadwalkan ANALYZE/VACUUM terkontrol; VACUUM FULL tidak dijalankan otomatis.")
                    if ((pg.locksWaiting ?: 0) > 0) add("Ada lock menunggu. Periksa blocking dan dampak ke transaksi aktif.")
                    if ((pg.deadlocks ?: 0) > 0) add("Deadlock pernah terjadi. Tinjau pola akses dan urutan lock.")
                }
                if (recommendations.isEmpty()) {
                    OpsNote("Tidak ada anomali database yang melewati ambang pada snapshot ini.", AdminUi.Green)
                } else {
                    recommendations.forEach { OpsNote(it, AdminUi.Amber) }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Halaman ini read-only. Tidak ada index/vacuum/schema yang diubah otomatis.",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item { OpsAutoRefreshHint() }
        }
    }
}

// =====================================================================================
// WORKER & REDIS
// =====================================================================================

@Composable
fun OpsWorkerPage(vm: AdminOpsViewModel) {
    val state by vm.health.collectAsState()
    val action by vm.action.collectAsState()
    OpsAutoRefresh(vm)
    var confirmRestart by remember { mutableStateOf(false) }
    val worker = state.data?.latest?.worker
    val redis = state.data?.latest?.redis

    if (confirmRestart) {
        AlertDialog(
            onDismissRequest = { confirmRestart = false },
            title = { Text("Restart worker Bmax?") },
            text = {
                Text(
                    "Tindakan Level 2 akan meminta collector me-restart container worker. " +
                        "Collector membatalkan otomatis jika masih ada job sync RUNNING. " +
                        "Selama restart, inquiry/sinkronisasi berhenti sementara. Hasil dan " +
                        "verifikasi dicatat di riwayat insiden."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestart = false
                    vm.requestRunbook("restart_worker", confirmed = true)
                }) { Text("Ya, restart worker", color = AdminUi.Red) }
            },
            dismissButton = { TextButton(onClick = { confirmRestart = false }) { Text("Batal") } }
        )
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OpsPageHeader("Worker & Redis", "Heartbeat, antrean, retry, scheduler, dan cache", state) { vm.refreshHealth() }
        }
        item { OpsActionBanner(vm) }
        if (worker == null && redis == null) {
            item { OpsLoadingOrEmpty(state) { vm.refreshHealth() } }
        } else {
            item {
                AdminCard {
                    val running = worker?.containerState == "running"
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).background(if (running) AdminUi.Green else AdminUi.Red, CircleShape))
                        Spacer(Modifier.width(7.dp))
                        Text("Worker Bmax", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        AdminStatusBadge(worker?.containerState ?: "UNKNOWN")
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { OpsMetricTile("Job berjalan", AdminOpsFormat.number(worker?.syncRunning), color = if ((worker?.syncRunning ?: 0) > 0) AdminUi.Blue else AdminUi.Green) }
                        Box(Modifier.weight(1f)) { OpsMetricTile("Gagal 24 jam", AdminOpsFormat.number(worker?.syncFailed24h), color = if ((worker?.syncFailed24h ?: 0) > 0) AdminUi.Amber else AdminUi.Green) }
                        Box(Modifier.weight(1f)) { OpsMetricTile("Stuck > 15m", AdminOpsFormat.number(worker?.syncStuck), color = if ((worker?.syncStuck ?: 0) > 0) AdminUi.Red else AdminUi.Green) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { OpsMetricTile("Retry pending", AdminOpsFormat.number(worker?.retryPending), color = if ((worker?.retryPending ?: 0) >= 50) AdminUi.Amber else AdminUi.Green) }
                        Box(Modifier.weight(1f)) { OpsMetricTile("Retry DEAD", AdminOpsFormat.number(worker?.retryDead), color = if ((worker?.retryDead ?: 0) > 0) AdminUi.Amber else AdminUi.Green) }
                        Box(Modifier.weight(1f)) { OpsMetricTile("Retry tertua", "${worker?.oldestRetryAgeMin ?: "—"} mnt") }
                    }
                    Spacer(Modifier.height(6.dp))
                    AdminDetailRow("Inquiry terakhir", shortTime(worker?.lastInquiryAt))
                    AdminDetailRow("Sync selesai terakhir", shortTime(worker?.lastSyncAt))
                    AdminDetailRow("Job dimulai terakhir", shortTime(worker?.lastJobAt))
                    AdminDetailRow("Cron job aktif", "${worker?.schedulerJobs ?: "—"}")
                    if (!running) {
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { confirmRestart = true }, enabled = !action.busy) {
                            Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Restart Worker (L2)", fontSize = 11.sp)
                        }
                    }
                }
            }
            item {
                AdminCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).background(if (redis?.state == "running") AdminUi.Green else AdminUi.Red, CircleShape))
                        Spacer(Modifier.width(7.dp))
                        Text("Redis worker", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        AdminStatusBadge(redis?.state ?: "UNKNOWN")
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { OpsMetricTile("Memori", AdminOpsFormat.decimal(redis?.usedMemoryMb, " MB")) }
                        Box(Modifier.weight(1f)) { OpsMetricTile("Peak", AdminOpsFormat.decimal(redis?.peakMemoryMb, " MB")) }
                        Box(Modifier.weight(1f)) { OpsMetricTile("Client", "${redis?.connectedClients ?: "—"}") }
                    }
                    Spacer(Modifier.height(6.dp))
                    AdminDetailRow("Jumlah key", AdminOpsFormat.number(redis?.keys))
                    AdminDetailRow("Evicted key", AdminOpsFormat.number(redis?.evictedKeys))
                }
            }
            item {
                AdminSectionTitle("Analisis & Rekomendasi")
                val notes = buildList {
                    if (worker?.containerState != "running") add("Worker tidak berjalan. Restart hanya boleh setelah dipastikan tidak ada job aktif; gunakan tombol L2 di atas.")
                    if ((worker?.syncStuck ?: 0) > 0) add("Ada job berjalan > 15 menit. Periksa koneksi provider dan log worker sebelum retry.")
                    if ((worker?.retryPending ?: 0) > 0) add("Retry pending menua. Jangan menjalankan ulang seluruh antrean; proses per item dengan idempotensi.")
                    if ((worker?.retryDead ?: 0) > 0) add("Retry DEAD adalah kegagalan terminal. Tinjau error sebelum membuat job baru.")
                    if (worker?.lastInquiryAt == null) add("Belum ada inquiry tercatat; verifikasi worker dan koneksi provider.")
                    if (redis?.state != "running") add("Redis tidak berjalan; worker tidak dapat memproses antrean.")
                }
                if (notes.isEmpty()) {
                    OpsNote("Worker dan Redis sehat pada snapshot ini.", AdminUi.Green)
                } else {
                    notes.forEach { OpsNote(it, AdminUi.Amber) }
                }
            }
            item {
                OutlinedButton(onClick = { vm.requestRunbook("refresh_health") }, enabled = !action.busy) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Refresh Metrik (L1)", fontSize = 11.sp)
                }
            }
            item { OpsAutoRefreshHint() }
        }
    }
}

// =====================================================================================
// AUDIT DATA
// =====================================================================================

@Composable
fun OpsIntegrityPage(vm: AdminOpsViewModel) {
    val state by vm.health.collectAsState()
    val integrity by vm.integrity.collectAsState()
    LaunchedEffect(Unit) { vm.ensureLoaded(); vm.ensureIntegrityLoaded() }

    LazyColumn(
        Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            OpsPageHeader("Audit Data", "Pemeriksaan integritas read-only, tanpa perbaikan otomatis", state) { vm.refreshHealth() }
        }
        item {
            OpsNote(
                "Audit tidak mengubah data pelanggan, billing, pembayaran, atau status PAID. " +
                    "Temuan harus ditindaklanjuti dengan prosedur terkontrol dan bukti.",
                AdminUi.Blue
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { vm.runIntegrityAudit() }, enabled = !integrity.loading) {
                    Icon(Icons.Filled.FactCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(if (integrity.loading) "Menjalankan audit…" else "Jalankan Audit", fontSize = 11.sp)
                }
                Spacer(Modifier.width(10.dp))
                if (integrity.data != null) {
                    Text("Diperiksa ${shortTime(integrity.data?.checkedAt)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            integrity.error?.let { OpsNote(it, AdminUi.Amber) }
        }

        val audit = integrity.data
        if (audit != null) {
            item {
                AdminCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if ((audit.totalIssues ?: 0) == 0) Icons.Filled.CheckCircle else Icons.Filled.WarningAmber,
                            contentDescription = null,
                            tint = if ((audit.totalIssues ?: 0) == 0) AdminUi.Green else AdminUi.Amber
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${audit.totalIssues ?: 0} kategori berisi temuan", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("${audit.findings.size} pemeriksaan dijalankan", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            val issues = audit.issueFindings
            if (issues.isEmpty()) {
                item { OpsNote("Tidak ada temuan pada seluruh pemeriksaan.", AdminUi.Green) }
            } else {
                items(issues, key = { it.code }) { finding -> IntegrityFindingCard(finding) }
            }
            val clean = audit.findings.filterNot { it.hasIssue }
            if (clean.isNotEmpty()) {
                item { AdminSectionTitle("Pemeriksaan tanpa temuan") }
                items(clean, key = { "ok_" + it.code }) { finding ->
                    Row(
                        Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = AdminUi.Green, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(finding.label, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        Text("0", fontSize = 11.sp, color = AdminUi.Green, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else if (integrity.loading) {
            item { OpsNote("Menjalankan pemeriksaan read-only…", AdminUi.Blue) }
        }
    }
}

@Composable
private fun IntegrityFindingCard(finding: AdminIntegrityFinding) {
    val color = severityColor(finding.severityEnum)
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (finding.severityEnum == AdminOpsSeverity.CRITICAL) Icons.Filled.ErrorOutline else Icons.Filled.WarningAmber,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(7.dp))
            Text(finding.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(AdminOpsFormat.number(finding.count), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = color)
        }
        Spacer(Modifier.height(4.dp))
        Text(finding.detail, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (finding.sample.isNotEmpty()) {
            Text(
                "Contoh referensi: ${finding.sample.joinToString(", ")}",
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(integrityRecommendation(finding.code), fontSize = 10.sp, color = color)
    }
}

private fun integrityRecommendation(code: String): String = when (code) {
    "ORPHAN_BILLING" -> "Jangan hapus billing; relink atau karantina setelah bukti kepemilikan diverifikasi."
    "DUPLICATE_IDPEL" -> "Identifikasi baris master yang sah; penggabungan harus melalui prosedur dengan backup."
    "INVALID_PERIOD" -> "Perbaiki periode melalui pipeline terkontrol; jangan update massal langsung."
    "NEGATIVE_NOMINAL" -> "Periksa sumber inquiry dan audit nominal; jangan mengubah nominal tanpa bukti."
    "PAID_NO_AMOUNT" -> "Verifikasi bukti pembayaran. Jangan menganggap PAID sebagai lunas sah tanpa nominal."
    "PAID_NOMINAL_UNAVAILABLE" -> "Jalankan pemulihan nominal terkontrol; jangan menebak angka."
    "SYNC_STUCK" -> "Periksa worker dan provider; retry hanya setelah status dan idempotensi diverifikasi."
    "RETRY_PENDING_OLD" -> "Tinjau item satu per satu; jangan menjalankan ulang seluruh antrean."
    "RETRY_DEAD" -> "Tinjau error terminal; buat job baru hanya jika penyebabnya sudah diperbaiki."
    "STAGING_UNPROCESSED" -> "Periksa pipeline staging; jangan menghapus staging sebelum rekonsiliasi."
    else -> "Tinjau bukti dan jalankan prosedur terkontrol."
}

// =====================================================================================
// RIWAYAT INSIDEN / TINDAKAN
// =====================================================================================

@Composable
fun OpsHistoryPage(vm: AdminOpsViewModel) {
    val health by vm.health.collectAsState()
    val requests by vm.requests.collectAsState()
    var filter by remember { mutableStateOf("ALL") }
    OpsAutoRefresh(vm)

    LazyColumn(
        Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            OpsPageHeader("Riwayat Insiden & Tindakan", "Permintaan runbook, hasil, dan verifikasi", health) {
                vm.refreshHealth(showLoading = false)
                vm.refreshRequests(showLoading = true)
            }
        }
        item { OpsActionBanner(vm) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("ALL" to "Semua", "PENDING" to "Menunggu", "SUCCESS" to "Berhasil", "FAILED" to "Gagal").forEach { (id, label) ->
                    AdminFilterChip(label, filter == id, onClick = { filter = id })
                }
            }
        }
        val rows = requests.items.filter { filter == "ALL" || it.status == filter }
        if (rows.isEmpty()) {
            item {
                AdminCard {
                    Icon(Icons.Filled.History, contentDescription = null, tint = AdminUi.Gray)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (requests.loading) "Memuat riwayat…" else "Belum ada riwayat tindakan pada filter ini.",
                        fontSize = 12.sp
                    )
                    requests.error?.let { OpsNote(it, AdminUi.Amber) }
                }
            }
        } else {
            items(rows, key = { it.id }) { request -> OpsRequestCard(request, vm) }
        }
        item { OpsAutoRefreshHint() }
    }
}

@Composable
private fun OpsRequestCard(request: AdminOpsRequest, vm: AdminOpsViewModel) {
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(request.runbook, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.weight(1f))
            AdminStatusBadge(request.status)
        }
        Text(
            "${request.riskLevel} • diminta ${shortTime(request.requestedAt)} oleh ${request.requestedByName ?: "Admin"}",
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (request.startedAt != null) {
            Text("Mulai ${shortTime(request.startedAt)} • Selesai ${shortTime(request.finishedAt)}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        request.resultMessage?.let {
            Spacer(Modifier.height(5.dp))
            Text(it, fontSize = 11.sp)
        }
        request.error?.let {
            Spacer(Modifier.height(5.dp))
            Text(it, fontSize = 11.sp, color = AdminUi.Red)
        }
        request.verificationSummary?.let {
            Text("Verifikasi: $it", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
        }
        if (request.status == "PENDING") {
            TextButton(onClick = { vm.cancelRunbook(request.id) }) { Text("Batalkan", fontSize = 11.sp, color = AdminUi.Red) }
        }
    }
}

// =====================================================================================
// KONFIGURASI SISTEM (AMBANG MONITORING)
// =====================================================================================

@Composable
fun OpsSettingsPage(vm: AdminOpsViewModel, canManage: Boolean) {
    val health by vm.health.collectAsState()
    val settings by vm.settings.collectAsState()
    val action by vm.action.collectAsState()
    val loaded = settings.data

    var cpu by remember { mutableStateOf("85") }
    var ram by remember { mutableStateOf("85") }
    var disk by remember { mutableStateOf("80") }
    var diskFree by remember { mutableStateOf("15") }
    var retention by remember { mutableStateOf("14") }
    var polling by remember { mutableStateOf("120") }
    var confirmSave by remember { mutableStateOf(false) }
    var validation by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(loaded) {
        if (loaded != null) {
            cpu = (loaded.cpuWarnPct ?: 85).toString()
            ram = (loaded.ramWarnPct ?: 85).toString()
            disk = (loaded.diskWarnPct ?: 80).toString()
            diskFree = (loaded.diskFreeMinPct ?: 15).toString()
            retention = (loaded.snapshotRetentionDays ?: 14).toString()
            polling = (loaded.pollingSeconds ?: 120).toString()
        }
    }
    LaunchedEffect(Unit) { vm.ensureLoaded(); if (loaded == null) vm.refreshSettings() }

    if (confirmSave) {
        AlertDialog(
            onDismissRequest = { confirmSave = false },
            title = { Text("Simpan ambang monitoring?") },
            text = {
                Text(
                    "CPU $cpu% • RAM $ram% • Disk $disk% • ruang kosong minimal $diskFree% • " +
                        "retensi snapshot $retention hari. Perubahan hanya memengaruhi alert dan retensi " +
                        "monitoring, bukan aturan billing atau Role Biller."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSave = false
                    vm.saveSettings(
                        cpu.toIntOrNull() ?: 85,
                        ram.toIntOrNull() ?: 85,
                        disk.toIntOrNull() ?: 80,
                        diskFree.toIntOrNull() ?: 15,
                        retention.toIntOrNull() ?: 14,
                        polling.toIntOrNull() ?: 120
                    )
                }) { Text("Simpan") }
            },
            dismissButton = { TextButton(onClick = { confirmSave = false }) { Text("Batal") } }
        )
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OpsPageHeader("Konfigurasi Sistem", "Ambang alert, retensi snapshot, dan interval monitoring", health) {
                vm.refreshSettings()
            }
        }
        item { OpsActionBanner(vm) }
        item {
            OpsNote(
                "Nilai awal adalah kebijakan operasional, bukan kondisi server saat ini. " +
                    "Perubahan dicatat di Audit Log dan tidak memengaruhi nominal/status tagihan.",
                AdminUi.Blue
            )
        }
        item {
            AdminCard {
                Text("Ambang Peringatan", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("CPU (%)", cpu, !canManage, Modifier.weight(1f)) { cpu = it }
                    NumberField("RAM (%)", ram, !canManage, Modifier.weight(1f)) { ram = it }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Disk (%)", disk, !canManage, Modifier.weight(1f)) { disk = it }
                    NumberField("Ruang kosong min (%)", diskFree, !canManage, Modifier.weight(1f)) { diskFree = it }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Retensi snapshot (hari)", retention, !canManage, Modifier.weight(1f)) { retention = it }
                    NumberField("Interval (detik)", polling, !canManage, Modifier.weight(1f)) { polling = it }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Interval adalah target konfigurasi; timer collector VPS saat ini berjalan setiap 60 detik. " +
                        "Perubahan interval tidak mengubah timer server secara otomatis.",
                    fontSize = 9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            if (!canManage) {
                OpsNote("Role Supervisor hanya dapat melihat konfigurasi. Perubahan memerlukan akun Admin.", AdminUi.Amber)
            } else {
                Button(
                    onClick = {
                        validation = validateSettings(cpu, ram, disk, diskFree, retention, polling)
                        if (validation == null) confirmSave = true
                    },
                    enabled = !action.busy
                ) {
                    Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Simpan Konfigurasi", fontSize = 11.sp)
                }
            }
            validation?.let { OpsNote(it, AdminUi.Red) }
            loaded?.updatedAt?.let {
                Text("Terakhir diubah: ${shortTime(it)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            settings.error?.let { OpsNote(it, AdminUi.Amber) }
        }
        item {
            AdminSectionTitle("Batasan Tindakan")
            OpsNote(
                "Aplikasi tidak menyimpan password VPS/database dan tidak dapat mengirim perintah shell bebas. " +
                    "Tindakan hanya melalui runbook whitelist yang dieksekusi collector dengan pemeriksaan prasyarat.",
                AdminUi.Gray
            )
        }
    }
}

@Composable
private fun NumberField(
    label: String,
    value: String,
    readOnly: Boolean,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter { ch -> ch.isDigit() }.take(4)) },
        label = { Text(label, fontSize = 10.sp) },
        singleLine = true,
        readOnly = readOnly,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier
    )
}

private fun validateSettings(
    cpu: String, ram: String, disk: String, diskFree: String,
    retention: String, polling: String
): String? {
    fun inRange(raw: String, min: Int, max: Int) = raw.toIntOrNull()?.let { it in min..max } == true
    return when {
        !inRange(cpu, 1, 100) -> "CPU harus 1–100%."
        !inRange(ram, 1, 100) -> "RAM harus 1–100%."
        !inRange(disk, 1, 100) -> "Disk harus 1–100%."
        !inRange(diskFree, 1, 100) -> "Ruang kosong minimal harus 1–100%."
        !inRange(retention, 1, 90) -> "Retensi snapshot harus 1–90 hari."
        !inRange(polling, 30, 3600) -> "Interval harus 30–3600 detik."
        else -> null
    }
}
