package com.example.ui.screens.adminpanel

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.repository.BmaxRepository
import com.example.util.admin.AdminContainerMetric
import com.example.util.admin.AdminHealthSnapshot
import com.example.util.admin.AdminHostMetrics
import com.example.util.admin.AdminOpsAlert
import com.example.util.admin.AdminOpsFormat
import com.example.util.admin.AdminOpsSeverity
import com.example.util.admin.AdminOpsViewModel
import com.example.util.admin.AdminOpsViewModel.HealthState
import kotlinx.coroutines.delay

// =====================================================================================
// COMMON
// =====================================================================================

fun adminOpsFactory(repository: BmaxRepository) = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        AdminOpsViewModel(repository) as T
}

@Composable
fun rememberAdminOpsViewModel(repository: BmaxRepository): AdminOpsViewModel =
    viewModel(factory = adminOpsFactory(repository))

/**
 * Refresh hanya selama halaman terlihat. Efek dibatalkan saat pengguna pindah menu,
 * sehingga tidak ada polling yatim yang membebani database/server.
 */
@Composable
fun OpsAutoRefresh(vm: AdminOpsViewModel) {
    LaunchedEffect(Unit) {
        vm.ensureLoaded()
        while (true) {
            delay(60_000)
            vm.refreshHealth(showLoading = false)
            vm.refreshCounts()
            vm.refreshRequests()
        }
    }
}

@Composable
fun OpsPageHeader(
    title: String,
    subtitle: String,
    state: HealthState,
    onRefresh: () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onRefresh) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (state.loading) "Memuat…" else "Muat ulang", fontSize = 12.sp)
            }
        }
        val captured = state.data?.latest?.capturedAt
        Text(
            if (captured != null) "Snapshot VPS: ${shortTime(captured)}" else "Belum ada snapshot VPS",
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (state.error != null) {
            Spacer(Modifier.height(6.dp))
            OpsNote(state.error, AdminUi.Amber)
        }
    }
}

@Composable
fun OpsAutoRefreshHint() {
    Text(
        "Diperbarui otomatis setiap 60 detik selama halaman ini terbuka. Collector berjalan " +
            "di VPS setiap menit; aplikasi tidak pernah menyimpan kredensial server.",
        fontSize = 10.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp)
    )
}

@Composable
fun OpsNote(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Row(
        Modifier.fillMaxWidth()
            .background(color.copy(alpha = 0.10f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(Modifier.size(7.dp).padding(top = 4.dp).background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun OpsActionBanner(vm: AdminOpsViewModel) {
    val action by vm.action.collectAsState()
    val text = action.error ?: action.message
    if (text == null) return
    Row(
        Modifier.fillMaxWidth()
            .background(
                (if (action.error != null) AdminUi.Red else AdminUi.Green).copy(alpha = 0.12f),
                RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text,
            fontSize = 11.sp,
            modifier = Modifier.weight(1f),
            color = if (action.error != null) AdminUi.Red else MaterialTheme.colorScheme.onSurface
        )
        TextButton(onClick = { vm.clearAction() }) { Text("Tutup", fontSize = 11.sp) }
    }
}

@Composable
fun OpsLoadingOrEmpty(state: HealthState, onRetry: () -> Unit) {
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (state.loading) Icons.Filled.MonitorHeart else Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = if (state.loading) AdminUi.Blue else AdminUi.Amber
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (state.loading) "Mengambil snapshot kesehatan…" else "Snapshot kesehatan belum tersedia",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
                Text(
                    state.error ?: "Collector VPS mungkin belum berjalan atau migrasi phase_71/72 belum diterapkan.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onRetry) { Text("Coba lagi", fontSize = 12.sp) }
    }
}

@Composable
private fun OpsStatusTile(
    title: String,
    value: String,
    detail: String,
    severity: AdminOpsSeverity,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    val color = severityColor(severity)
    Box(
        Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
            .padding(12.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Box(Modifier.size(8.dp).background(color, CircleShape))
            }
            Spacer(Modifier.height(7.dp))
            Text(value, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = color)
            Text(detail, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }
}

@Composable
fun OpsMetricTile(label: String, value: String, detail: String? = null, color: Color = MaterialTheme.colorScheme.onSurface) {
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(10.dp)
    ) {
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = color)
        if (!detail.isNullOrBlank()) {
            Text(detail, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }
}

@Composable
fun OpsMetricBar(label: String, valuePct: Double?, valueText: String, warn: Boolean, critical: Boolean = false) {
    val color = when {
        critical -> AdminUi.Red
        warn -> AdminUi.Amber
        else -> AdminUi.Green
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text(valueText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color)
        }
        Spacer(Modifier.height(3.dp))
        Box(
            Modifier.fillMaxWidth().height(6.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(999.dp))
        ) {
            Box(
                Modifier.fillMaxWidth(((valuePct ?: 0.0) / 100.0).coerceIn(0.0, 1.0).toFloat())
                    .height(6.dp)
                    .background(color, RoundedCornerShape(999.dp))
            )
        }
    }
}

@Composable
fun OpsHistoryBars(values: List<Double?>, color: Color, suffix: String = "%") {
    val clean = values.filterNotNull().takeLast(48)
    if (clean.isEmpty()) {
        Text("Histori belum tersedia (collector baru berjalan).", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Column {
        Canvas(Modifier.fillMaxWidth().height(48.dp).padding(top = 4.dp)) {
            val max = 100.0
            val gap = 2.dp.toPx()
            val barWidth = ((size.width - gap * (clean.size - 1)) / clean.size).coerceAtLeast(1f)
            clean.forEachIndexed { index, value ->
                val h = (value / max).coerceIn(0.0, 1.0).toFloat() * size.height
                drawRect(
                    color = color.copy(alpha = 0.8f),
                    topLeft = androidx.compose.ui.geometry.Offset(index * (barWidth + gap), size.height - h),
                    size = androidx.compose.ui.geometry.Size(barWidth, h)
                )
            }
        }
        Text(
            "Histori ${clean.size} snapshot terakhir (${AdminOpsFormat.decimal(clean.last(), suffix)})",
            fontSize = 9.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

fun severityColor(severity: AdminOpsSeverity): Color = when (severity) {
    AdminOpsSeverity.INFO -> AdminUi.Green
    AdminOpsSeverity.WARN -> AdminUi.Amber
    AdminOpsSeverity.CRITICAL -> AdminUi.Red
}

fun shortTime(raw: String?): String = raw
    ?.replace("T", " ")
    ?.substringBefore(".")
    ?.removeSuffix("+00:00")
    ?.let { if (it.length >= 19) it.take(19) else it }
    ?: "—"

private fun hostSeverity(host: AdminHostMetrics?): AdminOpsSeverity {
    if (host == null) return AdminOpsSeverity.WARN
    val mem = host.memUsedPct ?: 0.0
    val disk = host.diskUsedPct ?: 0.0
    val load = host.loadPerCore ?: 0.0
    return when {
        mem >= 92 || disk >= 90 || load >= 2 -> AdminOpsSeverity.CRITICAL
        mem >= 85 || disk >= 80 || load >= 1 || (host.swapUsedMb ?: 0) > 512 -> AdminOpsSeverity.WARN
        else -> AdminOpsSeverity.INFO
    }
}

private fun dockerSeverity(snapshot: AdminHealthSnapshot): AdminOpsSeverity =
    if ((snapshot.docker?.unhealthy ?: 0) > 0) AdminOpsSeverity.CRITICAL else AdminOpsSeverity.INFO

private fun postgresSeverity(snapshot: AdminHealthSnapshot): AdminOpsSeverity {
    val pg = snapshot.postgres ?: return AdminOpsSeverity.WARN
    return when {
        (pg.connectionPct ?: 0.0) >= 85 || (pg.longTx ?: 0) > 0 -> AdminOpsSeverity.WARN
        (pg.locksWaiting ?: 0) > 0 || (pg.deadlocks ?: 0) > 0 -> AdminOpsSeverity.WARN
        else -> AdminOpsSeverity.INFO
    }
}

private fun workerSeverity(snapshot: AdminHealthSnapshot): AdminOpsSeverity {
    val worker = snapshot.worker
    return when {
        worker == null -> AdminOpsSeverity.WARN
        worker.containerState != "running" -> AdminOpsSeverity.CRITICAL
        (worker.syncStuck ?: 0) > 0 || (worker.retryPending ?: 0) >= 50 -> AdminOpsSeverity.WARN
        else -> AdminOpsSeverity.INFO
    }
}

private fun redisSeverity(snapshot: AdminHealthSnapshot): AdminOpsSeverity =
    if (snapshot.redis?.state != "running") AdminOpsSeverity.CRITICAL else AdminOpsSeverity.INFO

private fun supabaseSeverity(snapshot: AdminHealthSnapshot): AdminOpsSeverity {
    val services = snapshot.supabase?.services ?: return AdminOpsSeverity.WARN
    return if (services.any { it.critical && !it.healthy }) AdminOpsSeverity.CRITICAL else AdminOpsSeverity.INFO
}

private fun recommendationFor(alert: AdminOpsAlert): String = when (alert.code) {
    "RAM_HIGH", "RAM_CRITICAL" ->
        "Buka halaman VPS/Docker untuk melihat container dengan memori terbesar. Jangan restart PostgreSQL; " +
            "hentikan hanya proses yang terbukti tidak diperlukan."
    "DISK_HIGH", "DISK_CRITICAL", "DISK_FREE_LOW" ->
        "Periksa log, image, dan volume Docker. Jangan hapus database, WAL, backup, atau volume bisnis."
    "CONTAINER_UNHEALTHY" ->
        "Buka Docker & Service, periksa log container. Restart service kritis memerlukan konfirmasi dan " +
            "pemeriksaan transaksi aktif."
    "WORKER_DOWN" ->
        "Buka Worker & Redis. Restart worker hanya setelah job RUNNING = 0; collector memeriksa prasyarat ini."
    "SYNC_STUCK" ->
        "Periksa job yang berjalan dan koneksi provider. Jangan menjalankan ulang seluruh antrean."
    "RETRY_BACKLOG", "RETRY_OLD" ->
        "Tinjau retry queue; retry berulang harus memakai idempotensi dan batas percobaan."
    "PG_CONNECTIONS_HIGH" ->
        "Periksa koneksi aktif/idle dan pooler. Jangan menaikkan max_connections tanpa evaluasi memori."
    "PG_LONG_TX", "PG_LOCKS" -> "Periksa transaksi aktif dan blocking; jangan memutus koneksi tanpa bukti."
    "SUPABASE_SERVICE" -> "Buka halaman Supabase untuk memisahkan gangguan API/Auth dari PostgreSQL."
    "LOAD_HIGH", "LOAD_CRITICAL" -> "Bandingkan lonjakan load dengan worker, query, dan container CPU tertinggi."
    "SWAP_USED" -> "Periksa tekanan memori; swap tinggi meningkatkan latensi database."
    else -> "Buka halaman terkait dan verifikasi dari metrik aktual sebelum mengambil tindakan."
}

private fun alertPage(code: String): String = when {
    code.startsWith("RAM") || code.startsWith("DISK") || code.startsWith("LOAD") || code == "SWAP_USED" -> "vps"
    code.startsWith("CONTAINER") -> "docker"
    code.startsWith("PG") -> "database"
    code.startsWith("WORKER") || code.startsWith("SYNC") || code.startsWith("RETRY") || code == "REDIS_DOWN" -> "worker"
    code.startsWith("SUPABASE") -> "supabase"
    else -> "operations"
}

// =====================================================================================
// PUSAT OPERASIONAL
// =====================================================================================

@Composable
fun OpsCenterPage(vm: AdminOpsViewModel, onOpenPage: (String) -> Unit) {
    val state by vm.health.collectAsState()
    val counts by vm.counts.collectAsState()
    val requests by vm.requests.collectAsState()
    OpsAutoRefresh(vm)

    LazyColumn(
        Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OpsPageHeader(
                "Pusat Operasional",
                "Diagnosis, bukti, tindakan terotorisasi, dan verifikasi",
                state
            ) { vm.refreshAll() }
        }
        item { OpsActionBanner(vm) }

        val snapshot = state.data?.latest
        if (snapshot == null) {
            item { OpsLoadingOrEmpty(state) { vm.refreshHealth() } }
        } else {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        OpsStatusTile(
                            "VPS", severityLabel(hostSeverity(snapshot.host)),
                            "CPU ${AdminOpsFormat.pct(snapshot.host?.cpuPct)} • RAM ${AdminOpsFormat.pct(snapshot.host?.memUsedPct)}",
                            hostSeverity(snapshot.host), Icons.Filled.Dns
                        ) { onOpenPage("vps") }
                    }
                    Box(Modifier.weight(1f)) {
                        OpsStatusTile(
                            "Docker", "${snapshot.docker?.running ?: 0}/${snapshot.docker?.total ?: 0}",
                            "${snapshot.docker?.unhealthy ?: 0} bermasalah",
                            dockerSeverity(snapshot), Icons.Filled.Memory
                        ) { onOpenPage("docker") }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        OpsStatusTile(
                            "PostgreSQL", "${snapshot.postgres?.connections ?: "—"}/${snapshot.postgres?.maxConnections ?: "—"}",
                            "Cache ${AdminOpsFormat.pct(snapshot.postgres?.cacheHitPct)} • lock ${snapshot.postgres?.locksWaiting ?: 0}",
                            postgresSeverity(snapshot), Icons.Filled.Storage
                        ) { onOpenPage("database") }
                    }
                    Box(Modifier.weight(1f)) {
                        OpsStatusTile(
                            "Worker", AdminOpsFormat.text(snapshot.worker?.containerState),
                            "Retry ${snapshot.worker?.retryPending ?: 0} • sync ${snapshot.worker?.syncRunning ?: 0}",
                            workerSeverity(snapshot), Icons.Filled.MonitorHeart
                        ) { onOpenPage("worker") }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        OpsStatusTile(
                            "Supabase", severityLabel(supabaseSeverity(snapshot)),
                            "${snapshot.supabase?.services?.count { it.healthy } ?: 0}/${snapshot.supabase?.services?.size ?: 0} layanan sehat",
                            supabaseSeverity(snapshot), Icons.Filled.Cloud
                        ) { onOpenPage("supabase") }
                    }
                    Box(Modifier.weight(1f)) {
                        OpsStatusTile(
                            "Redis", AdminOpsFormat.text(snapshot.redis?.state),
                            "${AdminOpsFormat.decimal(snapshot.redis?.usedMemoryMb, " MB")} • ${snapshot.redis?.keys ?: "—"} key",
                            redisSeverity(snapshot), Icons.Filled.Memory
                        ) { onOpenPage("worker") }
                    }
                }
            }

            item {
                AdminSectionTitle("Insiden Aktif (${snapshot.alerts.size})")
                if (snapshot.alerts.isEmpty()) {
                    AdminCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = AdminUi.Green)
                            Spacer(Modifier.width(8.dp))
                            Text("Tidak ada alert pada snapshot terakhir.", fontSize = 12.sp)
                        }
                        Text(
                            "Status hijau hanya berlaku untuk metrik yang berhasil diambil pada snapshot ini.",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            items(snapshot.alerts, key = { it.code + it.message }) { alert ->
                val color = severityColor(alert.severity)
                AdminCard(Modifier.clickable { onOpenPage(alertPage(alert.code)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (alert.severity == AdminOpsSeverity.CRITICAL) Icons.Filled.ErrorOutline else Icons.Filled.WarningAmber,
                            contentDescription = null,
                            tint = color,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(alert.code, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = color)
                        Spacer(Modifier.weight(1f))
                        AdminStatusBadge(alert.level)
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(alert.message, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text("Rekomendasi: ${recommendationFor(alert)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Buka halaman terkait ›", fontSize = 10.sp, color = AdminUi.Blue, fontWeight = FontWeight.SemiBold)
                }
            }

            item {
                AdminSectionTitle("Ringkasan Operasional")
                val c = counts.data
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { OpsMetricTile("Pelanggan", AdminOpsFormat.number(c?.customersTotal), "aktif ${AdminOpsFormat.number(c?.customersActive)}") }
                    Box(Modifier.weight(1f)) { OpsMetricTile("Billing ${c?.period ?: ""}", AdminOpsFormat.number(c?.billingsPeriod), "total ${AdminOpsFormat.number(c?.billingsTotal)}") }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { OpsMetricTile("Belum bayar", AdminOpsFormat.number(c?.unpaidPeriod), "PAID ${AdminOpsFormat.number(c?.paidPeriod)}", AdminUi.Amber) }
                    Box(Modifier.weight(1f)) { OpsMetricTile("Retry pending", AdminOpsFormat.number(c?.retryPending), "DEAD ${AdminOpsFormat.number(c?.retryDead)}", if ((c?.retryPending ?: 0) > 0) AdminUi.Amber else AdminUi.Green) }
                }
                if (counts.error != null) {
                    Spacer(Modifier.height(6.dp))
                    OpsNote(counts.error ?: "", AdminUi.Amber)
                }
            }

            item {
                AdminSectionTitle("Tindakan Cepat")
                AdminCard {
                    Text(
                        "Refresh metrik bersifat read-only (L1). Restart worker (L2) hanya muncul jika worker " +
                            "terbukti tidak berjalan dan wajib dikonfirmasi.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { vm.requestRunbook("refresh_health") },
                            enabled = !vm.action.collectAsState().value.busy
                        ) { Text("Refresh Metrik", fontSize = 11.sp) }
                        if ((snapshot.worker?.containerState ?: "") != "running") {
                            OutlinedButton(onClick = { onOpenPage("worker") }) {
                                Text("Periksa Worker", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            item {
                AdminSectionTitle("Riwayat Tindakan Terbaru")
                if (requests.items.isEmpty()) {
                    Text("Belum ada permintaan runbook.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    requests.items.take(5).forEach { req ->
                        AdminCard(Modifier.padding(bottom = 6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(req.runbook, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                AdminStatusBadge(req.status)
                            }
                            Text(
                                "${req.riskLevel} • ${shortTime(req.requestedAt)} • ${req.requestedByName ?: "Admin"}",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            (req.resultMessage ?: req.error)?.let {
                                Text(it, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                            }
                        }
                    }
                    TextButton(onClick = { onOpenPage("history") }) { Text("Lihat semua riwayat", fontSize = 11.sp) }
                }
            }
            item { OpsAutoRefreshHint() }
        }
    }
}

private fun severityLabel(severity: AdminOpsSeverity): String = when (severity) {
    AdminOpsSeverity.INFO -> "SEHAT"
    AdminOpsSeverity.WARN -> "PERHATIAN"
    AdminOpsSeverity.CRITICAL -> "KRITIS"
}

// =====================================================================================
// VPS
// =====================================================================================

@Composable
fun OpsVpsPage(vm: AdminOpsViewModel) {
    val state by vm.health.collectAsState()
    OpsAutoRefresh(vm)
    val snapshot = state.data?.latest
    val host = snapshot?.host

    LazyColumn(
        Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OpsPageHeader("Monitoring VPS", "CPU, RAM, disk, load, swap, uptime", state) { vm.refreshHealth() }
        }
        if (host == null) {
            item { OpsLoadingOrEmpty(state) { vm.refreshHealth() } }
        } else {
            item {
                AdminCard {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { OpsMetricTile("CPU", AdminOpsFormat.pct(host.cpuPct), "${host.cpuCount ?: "—"} core") }
                        Box(Modifier.weight(1f)) { OpsMetricTile("Load 1m", AdminOpsFormat.decimal(host.load1), "per core ${AdminOpsFormat.decimal(host.loadPerCore, "", 2)}") }
                        Box(Modifier.weight(1f)) { OpsMetricTile("Uptime", host.uptimeLabel ?: "—") }
                    }
                }
            }
            item {
                AdminCard {
                    OpsMetricBar("RAM terpakai", host.memUsedPct, "${AdminOpsFormat.mb(host.memUsedMb)} / ${AdminOpsFormat.mb(host.memTotalMb)}", warn = (host.memUsedPct ?: 0.0) >= 85, critical = (host.memUsedPct ?: 0.0) >= 92)
                    OpsMetricBar("Disk terpakai", host.diskUsedPct, "${AdminOpsFormat.gb(host.diskUsedGb)} / ${AdminOpsFormat.gb(host.diskTotalGb)}", warn = (host.diskUsedPct ?: 0.0) >= 80, critical = (host.diskUsedPct ?: 0.0) >= 90)
                    val swapPct = if ((host.swapTotalMb ?: 0) > 0) (host.swapUsedMb ?: 0) * 100.0 / host.swapTotalMb!! else null
                    OpsMetricBar("Swap", swapPct, "${AdminOpsFormat.mb(host.swapUsedMb)} / ${AdminOpsFormat.mb(host.swapTotalMb)}", warn = (host.swapUsedMb ?: 0) > 512)
                    AdminDetailRow("Memori tersedia", AdminOpsFormat.mb(host.memAvailableMb))
                    AdminDetailRow("Ruang disk kosong", "${AdminOpsFormat.pct(host.diskFreePct)} (${AdminOpsFormat.gb(host.diskAvailGb)})")
                    AdminDetailRow("Load 5m / 15m", "${AdminOpsFormat.decimal(host.load5)} / ${AdminOpsFormat.decimal(host.load15)}")
                    AdminDetailRow("Tekanan memori (PSI)", AdminOpsFormat.decimal(host.psiSomeAvg10, "", 2))
                }
            }
            item {
                AdminCard {
                    Text("Histori CPU", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    OpsHistoryBars(state.data?.history?.map { it.host?.cpuPct }.orEmpty(), AdminUi.Blue)
                    Spacer(Modifier.height(10.dp))
                    Text("Histori RAM", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    OpsHistoryBars(state.data?.history?.map { it.host?.memUsedPct }.orEmpty(), AdminUi.Violet)
                }
            }
            item {
                val alerts = snapshot?.alerts?.filter {
                    it.code.startsWith("RAM") || it.code.startsWith("DISK") ||
                        it.code.startsWith("LOAD") || it.code == "SWAP_USED"
                }.orEmpty()
                AdminSectionTitle("Ambang & Rekomendasi")
                if (alerts.isEmpty()) {
                    OpsNote("Tidak ada ambang VPS yang terlampaui pada snapshot ini.", AdminUi.Green)
                } else {
                    alerts.forEach { alert ->
                        AdminCard(Modifier.padding(bottom = 6.dp)) {
                            Text("${alert.code} • ${alert.level}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = severityColor(alert.severity))
                            Text(alert.message, fontSize = 12.sp)
                            Text(recommendationFor(alert), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item { OpsAutoRefreshHint() }
        }
    }
}

// =====================================================================================
// DOCKER
// =====================================================================================

@Composable
fun OpsDockerPage(vm: AdminOpsViewModel) {
    val state by vm.health.collectAsState()
    OpsAutoRefresh(vm)
    var filter by remember { mutableStateOf("all") }
    val docker = state.data?.latest?.docker

    LazyColumn(
        Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            OpsPageHeader("Docker & Service", "Daftar container aktual, health, CPU, dan memori", state) { vm.refreshHealth() }
        }
        if (docker == null) {
            item { OpsLoadingOrEmpty(state) { vm.refreshHealth() } }
        } else {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { OpsMetricTile("Berjalan", "${docker.running ?: 0}/${docker.total ?: 0}") }
                    Box(Modifier.weight(1f)) { OpsMetricTile("Bermasalah", "${docker.unhealthy ?: 0}", "termasuk container kritis berhenti", if ((docker.unhealthy ?: 0) > 0) AdminUi.Red else AdminUi.Green) }
                    Box(Modifier.weight(1f)) { OpsMetricTile("Kritis", "${docker.criticalTotal ?: 0}") }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AdminFilterChip("Semua", filter == "all", onClick = { filter = "all" })
                    AdminFilterChip("Bermasalah", filter == "bad", onClick = { filter = "bad" })
                    AdminFilterChip("Opsional", filter == "optional", onClick = { filter = "optional" })
                }
            }
            val rows = docker.containers.filter {
                when (filter) {
                    "bad" -> it.unhealthy
                    "optional" -> it.optional
                    else -> true
                }
            }.sortedWith(compareByDescending<AdminContainerMetric> { it.unhealthy }.thenBy { it.name })
            items(rows, key = { it.name }) { container ->
                val color = when {
                    container.unhealthy -> AdminUi.Red
                    !container.isRunning && container.optional -> AdminUi.Gray
                    !container.isRunning -> AdminUi.Red
                    container.health == "starting" -> AdminUi.Amber
                    else -> AdminUi.Green
                }
                AdminCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(color, CircleShape))
                        Spacer(Modifier.width(7.dp))
                        Text(container.name, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        AdminStatusBadge(container.statusLabel)
                    }
                    Spacer(Modifier.height(4.dp))
                    Row {
                        Text("CPU ${AdminOpsFormat.decimal(container.cpuPct, "%")}", fontSize = 10.sp, modifier = Modifier.weight(1f))
                        Text("RAM ${AdminOpsFormat.decimal(container.memMb, " MB")}", fontSize = 10.sp, modifier = Modifier.weight(1f))
                        Text("Restart ${container.restarts}", fontSize = 10.sp)
                    }
                    Text(
                        if (container.critical) "Container kritis aplikasi" else if (container.optional) "Container opsional" else "Container pendukung",
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            item { OpsAutoRefreshHint() }
        }
    }
}
