package com.example.ui.screens.sync

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.realtime.RealtimeManager
import com.example.data.repository.BmaxRepository
import com.example.data.repository.InquiryCycleDiagnostics
import com.example.data.repository.InquiryCycleHistoryEntry
import com.example.data.repository.InquiryRunPhase
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.util.BackendDiagnosticSummary
import com.example.util.BackendProbeResult
import kotlinx.coroutines.launch

@Composable
fun SyncScreen(
    repository: BmaxRepository,
    initialPeriod: String = "",
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val pendingCount by repository.pendingSyncCount.collectAsState(initial = 0)

    // Panel diagnostik backend: status berhasil/gagal tiap jalur data penting + waktu cek
    // terakhir. Pemeriksaan hanya MEMBACA (read-only) dan dijalankan otomatis saat layar
    // terbuka supaya kegagalan hak akses server langsung terlihat tanpa membuka log.
    val diagnostics by repository.backendDiagnostics.collectAsState()
    val realtimeConnected by repository.realtimeStatusConnected.collectAsState()
    // Metrik panel diagnostik inquiry: hanya membaca state yang sudah dimiliki repository.
    // Tidak membuka koneksi/subscription baru dan tidak menyentuh data tagihan.
    val inquiryCycle by repository.inquiryCycleDiagnostics.collectAsState()
    val inquiryPhase by repository.inquiryRunPhase.collectAsState()
    val realtimeSnapshot by repository.realtimeDebug.collectAsState()
    val inquiryAuditApplied by repository.realtimeInquiryAuditAppliedCount.collectAsState()
    // Status "sedang memeriksa" berasal dari repository supaya tombol PERIKSA ULANG konsisten
    // dengan pemeriksaan otomatis yang berjalan saat layar baru dibuka.
    val diagnosticsRunning by repository.diagnosticsRunning.collectAsState()
    // Periode eksplisit (mis. dibawa notifikasi gangguan backend) dipakai langsung oleh
    // pemeriksaan otomatis pertama supaya hasilnya konsisten dengan yang dilaporkan notifikasi.
    LaunchedEffect(Unit) { repository.runBackendDiagnostics(initialPeriod) }

    Scaffold(
        topBar = {
            BmaxTopBar(
                title = "Sinkronisasi Data Operasional",
                onBackClick = onBackClick
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                // Dapat digulir: kartu diagnostik menambah beberapa baris sehingga seluruh
                // isi tetap terjangkau di layar kecil.
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Overall Status Card
            BmaxGlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = MaterialTheme.colorScheme.outline,
                backgroundColor = if (pendingCount == 0) bmaxTokens().successContainer.copy(alpha = 0.4f) else bmaxTokens().warningContainer.copy(alpha = 0.4f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(if (pendingCount == 0) bmaxTokens().successContainer else bmaxTokens().warningContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (pendingCount == 0) Icons.Default.CloudDone else Icons.Default.CloudSync,
                                contentDescription = null,
                                tint = if (pendingCount == 0) bmaxTokens().success else bmaxTokens().onWarningContainer,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = if (pendingCount == 0) "Semua Data Tersinkron" else "$pendingCount Antrian Menunggu Sync",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                            )
                            Text(
                                text = "Status diperbarui berdasarkan sinkronisasi terakhir",
                                style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                        }
                    }

                    BmaxBadge(
                        text = if (pendingCount == 0) "Synced" else "Pending",
                        badgeColor = if (pendingCount == 0) bmaxTokens().success else bmaxTokens().onWarningContainer,
                        containerColor = if (pendingCount == 0) bmaxTokens().successContainer else bmaxTokens().warningContainer
                    )
                }
            }

            // Sync Modules Breakdown
            Text(
                text = "MODUL OFFLINE-FIRST & STORAGE",
                style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
            )

            BmaxGlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = MaterialTheme.colorScheme.outline,
                backgroundColor = MaterialTheme.colorScheme.surface
            ) {
                SyncModuleItem(title = "Master Data Pelanggan", count = "Server", status = "Synced", isSuccess = true)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))
                SyncModuleItem(title = "Transaksi & Pembayaran", count = "Server", status = "Synced", isSuccess = true)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))
                SyncModuleItem(title = "Kunjungan / Field Visit", count = "Server", status = "Synced", isSuccess = true)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))
                SyncModuleItem(title = "Pemutakhiran Data PDIL", count = "Server", status = "Synced", isSuccess = true)
            }

            // ==========================================
            // PANEL DIAGNOSTIK BACKEND (READ-ONLY)
            // ==========================================
            BackendDiagnosticPanel(
                results = diagnostics,
                realtimeConnected = realtimeConnected,
                isRunning = diagnosticsRunning,
                onRun = {
                    coroutineScope.launch {
                        // Tetap pakai periode yang sama dengan pemeriksaan otomatis, supaya tombol
                        // PERIKSA ULANG tidak diam-diam berpindah ke periode berjalan.
                        repository.runBackendDiagnostics(initialPeriod)
                    }
                },
                periodLabel = initialPeriod
            )

            // ==========================================
            // PANEL DIAGNOSTIK INQUIRY (READ-ONLY)
            // ==========================================
            InquiryDiagnosticPanel(
                cycle = inquiryCycle,
                phase = inquiryPhase,
                snapshot = realtimeSnapshot,
                auditAppliedCount = inquiryAuditApplied
            )

            // ==========================================
            // PANEL DEBUG REALTIME (HANYA DEBUG BUILD)
            // ==========================================
            if (com.example.BuildConfig.DEBUG) {
                RealtimeDebugPanel(repository = repository)
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Tombol aksi utama layar ini = DIAGNOSTIK BACKEND (pilot DDTN dihapus karena
            // sudah tidak berfungsi; pemeriksaan murni read-only lewat panel di atas).
            BmaxPrimaryButton(
                text = if (diagnosticsRunning) "MEMERIKSA JALUR DATA…" else "DIAGNOSTIK BACKEND",
                enabled = !diagnosticsRunning,
                onClick = {
                    coroutineScope.launch {
                        repository.runBackendDiagnostics(initialPeriod)
                    }
                },
                containerColor = MaterialTheme.colorScheme.primary,
                leadingIcon = Icons.Default.NetworkCheck
            )
        }
    }
}

/**
 * Panel diagnostik backend: satu baris per jalur data penting (KPI periode, ranking biller,
 * peringkat akun sendiri, riwayat status terbaru, ping backend) berisi status berhasil/gagal,
 * ringkasan hasil, jam cek terakhir, dan durasinya. Kanal Realtime ditampilkan sebagai baris
 * informasi karena ia kanal koneksi, bukan RPC.
 */
@Composable
private fun BackendDiagnosticPanel(
    results: List<BackendProbeResult>,
    realtimeConnected: Boolean,
    isRunning: Boolean,
    onRun: () -> Unit,
    /** Periode (yyyyMM) yang diminta eksplisit — kosong berarti periode berjalan. */
    periodLabel: String = ""
) {
    val allOk = BackendDiagnosticSummary.allOk(results)
    val accent = when (allOk) {
        true -> bmaxTokens().success
        false -> bmaxTokens().onWarningContainer
        null -> MaterialTheme.colorScheme.outline
    }
    BmaxGlassCard(
        modifier = Modifier.fillMaxWidth().testTag("sync_diagnostic_panel"),
        borderColor = accent.copy(alpha = 0.45f),
        backgroundColor = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isRunning) Icons.Default.Sync else Icons.Default.NetworkCheck,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "DIAGNOSTIK BACKEND",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.primary,
                            letterSpacing = 0.6.sp
                        )
                    )
                    Text(
                        text = if (isRunning) "Memeriksa jalur data…"
                        else BackendDiagnosticSummary.summaryLine(results) +
                            if (periodLabel.isBlank()) "" else "  •  periode $periodLabel",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        ),
                        maxLines = 2
                    )
                }
            }
            TextButton(
                onClick = onRun,
                enabled = !isRunning,
                modifier = Modifier.testTag("btn_diagnostik_ulang")
            ) {
                Text(
                    text = if (isRunning) "MEMERIKSA…" else "PERIKSA ULANG",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = if (isRunning) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.secondary
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        results.forEach { result ->
            DiagnosticRow(result = result)
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                thickness = 0.8.dp,
                modifier = Modifier.padding(vertical = 6.dp)
            )
        }

        // Baris informasi: kanal Realtime (koneksi, bukan RPC).
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Kanal Realtime status tagihan",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp
                )
            )
            Text(
                text = if (realtimeConnected) "Tersambung" else "Belum tersambung",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = if (realtimeConnected) bmaxTokens().success else bmaxTokens().onWarningContainer
                )
            )
        }

        if (results.any { !it.ok }) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Jalur bermasalah: " +
                    BackendDiagnosticSummary.failedLabels(results).joinToString(", ") +
                    ". Bila berulang, periksa hak akses (GRANT) fungsi/view terkait di server.",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
            )
        }
    }
}

@Composable
private fun DiagnosticRow(result: BackendProbeResult) {
    val color = if (result.ok) bmaxTokens().success else bmaxTokens().onWarningContainer
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                // Jalur opsional ditandai agar jelas kenapa kegagalannya tidak memunculkan
                // banner gangguan di dashboard.
                text = result.label + if (result.critical) "" else " • opsional",
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp
                ),
                maxLines = 1
            )
            Text(
                text = result.detail,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                ),
                maxLines = 2
            )
            Text(
                text = "Cek ${BackendDiagnosticSummary.timeLabel(result.checkedAtMillis)} • ${result.durationMs} ms",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (result.ok) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = if (result.ok) "OK" else "GAGAL",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Black,
                    color = color,
                    fontSize = 10.sp
                )
            )
        }
    }
}

@Composable
private fun SyncModuleItem(
    title: String,
    count: String,
    status: String,
    isSuccess: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(text = title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface))
            Text(text = count, style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (isSuccess) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = if (isSuccess) bmaxTokens().success else bmaxTokens().onWarningContainer,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = status,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = if (isSuccess) bmaxTokens().success else bmaxTokens().onWarningContainer
                )
            )
        }
    }
}

/**
 * Panel diagnostik inquiry: durasi & jumlah event siklus terakhir, plus status tiap kanal
 * Realtime (`billings`, `user_notifications`, `pitu_inquiry_audit`). Seluruh nilai berasal
 * dari state read-only repository; panel tidak memulai koneksi atau mengubah data tagihan.
 */
@Composable
private fun InquiryDiagnosticPanel(
    cycle: InquiryCycleDiagnostics,
    phase: InquiryRunPhase,
    snapshot: RealtimeManager.DebugSnapshot,
    auditAppliedCount: Long
) {
    val hasCycle = cycle.lastCompletedAtMs > 0L
    val accent = when (phase) {
        InquiryRunPhase.PAID -> bmaxTokens().success
        InquiryRunPhase.PROCESSING -> MaterialTheme.colorScheme.secondary
        InquiryRunPhase.UNPAID,
        InquiryRunPhase.ERROR,
        InquiryRunPhase.TIMEOUT -> bmaxTokens().onWarningContainer
        InquiryRunPhase.WAITING -> MaterialTheme.colorScheme.outline
    }
    val channels = snapshot.channels.ifEmpty {
        listOf(
            RealtimeManager.ChannelStatus("", "billings", "INSERT,UPDATE", false),
            RealtimeManager.ChannelStatus("", "user_notifications", "INSERT", false),
            RealtimeManager.ChannelStatus("", "pitu_inquiry_audit", "INSERT,UPDATE", false)
        )
    }

    BmaxGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sync_inquiry_diagnostic_panel"),
        borderColor = accent.copy(alpha = 0.45f),
        backgroundColor = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.NetworkCheck,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "DIAGNOSTIK INQUIRY",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.primary,
                            letterSpacing = 0.6.sp
                        )
                    )
                    Text(
                        text = "Durasi & event siklus + status kanal Realtime",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    )
                }
            }
            BmaxBadge(
                text = inquiryPhaseLabel(phase),
                badgeColor = accent,
                containerColor = accent.copy(alpha = 0.12f)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            thickness = 0.8.dp
        )
        Spacer(modifier = Modifier.height(8.dp))

        DebugRow(
            "Durasi siklus",
            if (hasCycle) inquiryDurationLabel(cycle.lastDurationMs) else "-"
        )
        DebugRow(
            "Jumlah event siklus",
            if (hasCycle) cycle.lastEventCount.toString() else "-"
        )
        DebugRow(
            "Event audit inquiry",
            if (hasCycle) cycle.lastAuditEventCount.toString() else "-"
        )
        DebugRow(
            "Total sesi",
            "$auditAppliedCount audit • ${snapshot.appliedEvents} realtime"
        )
        DebugRow(
            "Selesai",
            if (hasCycle) BackendDiagnosticSummary.timeLabel(cycle.lastCompletedAtMs) else "-"
        )
        DebugRow("Fase siklus", inquiryPhaseLabel(cycle.lastPhase))

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            thickness = 0.8.dp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "RIWAYAT SIKLUS (${cycle.recentCycles.size}/5)",
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                letterSpacing = 0.5.sp
            )
        )
        Spacer(modifier = Modifier.height(4.dp))
        if (cycle.recentCycles.isEmpty()) {
            Text(
                text = "Belum ada siklus yang selesai.",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
            )
        } else {
            cycle.recentCycles.forEach { entry -> InquiryHistoryRow(entry) }
        }

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            thickness = 0.8.dp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "STATUS KANAL REALTIME",
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                letterSpacing = 0.5.sp
            )
        )
        Spacer(modifier = Modifier.height(4.dp))
        channels.forEach { channel -> RealtimeChannelStatusRow(channel) }
        if (snapshot.channels.isEmpty()) {
            Text(
                text = "Realtime belum aktif pada sesi ini.",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
            )
        }
    }
}

@Composable
private fun InquiryHistoryRow(entry: InquiryCycleHistoryEntry) {
    val color = when (entry.phase) {
        InquiryRunPhase.PAID -> bmaxTokens().success
        InquiryRunPhase.PROCESSING -> MaterialTheme.colorScheme.secondary
        InquiryRunPhase.UNPAID,
        InquiryRunPhase.ERROR,
        InquiryRunPhase.TIMEOUT -> bmaxTokens().onWarningContainer
        InquiryRunPhase.WAITING -> MaterialTheme.colorScheme.outline
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${BackendDiagnosticSummary.timeLabel(entry.completedAtMs)} • " +
                    inquiryDurationLabel(entry.durationMs),
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp
                )
            )
            Text(
                text = "${entry.eventCount} event • ${entry.auditEventCount} audit",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = inquiryPhaseLabel(entry.phase),
            style = MaterialTheme.typography.labelSmall.copy(
                color = color,
                fontWeight = FontWeight.Black,
                fontSize = 9.sp
            )
        )
    }
}

@Composable
private fun RealtimeChannelStatusRow(channel: RealtimeManager.ChannelStatus) {
    val color = if (channel.connected) bmaxTokens().success else bmaxTokens().onWarningContainer
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = channel.table,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp
                )
            )
            Text(
                text = buildString {
                    append(channel.events)
                    if (channel.name.isNotBlank()) append(" • ${channel.name}")
                },
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = if (channel.connected) "TERSAMBUNG" else "BELUM AKTIF",
            style = MaterialTheme.typography.labelSmall.copy(
                color = color,
                fontWeight = FontWeight.Black,
                fontSize = 9.sp
            )
        )
    }
}

private fun inquiryPhaseLabel(phase: InquiryRunPhase): String = when (phase) {
    InquiryRunPhase.WAITING -> "MENUNGGU"
    InquiryRunPhase.PROCESSING -> "MEMPROSES"
    InquiryRunPhase.PAID -> "LUNAS"
    InquiryRunPhase.UNPAID -> "BELUM LUNAS"
    InquiryRunPhase.ERROR -> "GAGAL"
    InquiryRunPhase.TIMEOUT -> "TIMEOUT"
}

/** Format ringkas durasi siklus; milidetik di bawah satu detik tetap ditampilkan apa adanya. */
private fun inquiryDurationLabel(durationMs: Long): String {
    if (durationMs < 1_000L) return "$durationMs ms"
    if (durationMs < 60_000L) {
        val seconds = durationMs / 1_000L
        val tenths = (durationMs % 1_000L) / 100L
        return "$seconds,$tenths s"
    }
    val minutes = durationMs / 60_000L
    val seconds = (durationMs % 60_000L) / 1_000L
    return "$minutes m $seconds s"
}

/**
 * PANEL DEBUG REALTIME — hanya dirender pada build DEBUG
 * (lihat pemanggil di [SyncScreen]). Isinya berasal dari [RealtimeManager.DebugSnapshot]:
 * status koneksi, daftar channel + event yang disubscribe, event terakhir, jumlah reconnect,
 * dan error terakhir — supaya developer tidak perlu membuka logcat untuk audit realtime.
 */
@Composable
private fun RealtimeDebugPanel(repository: BmaxRepository) {
    val snapshot by repository.realtimeDebug.collectAsState()
    val conflicts by repository.realtimeConflicts.collectAsState()
    val appliedCount by repository.realtimeStatusAppliedCount.collectAsState()
    val lastUpdate by repository.lastRealtimeStatusUpdate.collectAsState()

    Text(
        text = "DEBUG REALTIME (HANYA BUILD DEBUG)",
        style = MaterialTheme.typography.labelSmall.copy(
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )
    )

    BmaxGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("realtime_debug_panel"),
        borderColor = MaterialTheme.colorScheme.outline,
        backgroundColor = MaterialTheme.colorScheme.surface
    ) {
        DebugRow("Realtime", snapshot.state.name)
        DebugRow("Jaringan", if (snapshot.networkUp) "ONLINE" else "OFFLINE")
        DebugRow("Reconnect", snapshot.reconnectCount.toString())
        DebugRow("Event diterapkan", "$appliedCount (konflik PAID ditolak: $conflicts)")
        DebugRow("Event terakhir", snapshot.lastEventSummary)
        DebugRow("Waktu event terakhir", if (snapshot.lastEventAtMs > 0L) {
            java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss", java.util.Locale.getDefault())
                .format(java.util.Date(snapshot.lastEventAtMs))
        } else "-")
        DebugRow("Update status terakhir", lastUpdate)
        DebugRow("Error", snapshot.lastError ?: "TIDAK ADA")
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp, modifier = Modifier.padding(vertical = 6.dp))
        Text(
            text = "SUBSCRIPTION",
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp
            )
        )
        snapshot.channels.forEach { channel ->
            DebugRow(
                channel.table,
                "${channel.events} • channel=${channel.name} • " +
                    (if (channel.connected) "TERSAMBUNG" else "BELUM")
            )
        }
    }
}

@Composable
private fun DebugRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            )
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        )
    }
}
