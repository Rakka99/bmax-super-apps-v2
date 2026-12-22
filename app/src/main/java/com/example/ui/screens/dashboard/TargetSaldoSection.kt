package com.example.ui.screens.dashboard

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.BillerBillingRanking
import com.example.data.repository.DashboardOperationalStats
import com.example.data.repository.UserRole
import com.example.data.repository.UserSession
import com.example.ui.components.CirrelProgressRing
import com.example.ui.components.ElectricGlassCard
import com.example.ui.theme.bmaxGlassCardBrush
import com.example.ui.theme.bmaxTokens
import com.example.util.SaldoTargetCalculator
import com.example.util.SaldoTargetInput
import com.example.util.SaldoTargetMilestone
import com.example.util.SaldoTargetResult
import com.example.util.SaldoTargetSummary
import java.util.Locale

/**
 * Mengubah ranking biller (sumber RPTAG yang sudah dipakai dashboard) menjadi input target.
 *
 * Saldo awal = total RPTAG periode. Saldo berjalan = RPTAG yang masih UNPAID. Keduanya
 * berasal dari baris ranking yang dihitung server; tidak ada query/tabel baru. Bila ranking
 * belum tersedia, KPI scope yang sudah ada dipakai sebagai satu baris cadangan agar kartu
 * tidak menebak angka.
 */
fun buildTargetSaldoInputs(
    rankings: List<BillerBillingRanking>,
    stats: DashboardOperationalStats,
    currentUser: UserSession,
    activePeriod: String,
    /** Peringkat biller dari RPC app_get_my_biller_rank; 0/null = belum tersedia. */
    serverRank: Int? = null
): List<SaldoTargetInput> {
    val periodRows = rankings.filter { row ->
        activePeriod.isBlank() || row.period.isBlank() || row.period == activePeriod
    }
    val userTargets = listOf(currentUser.name.trim(), currentUser.id.trim())
        .filter { it.isNotBlank() }
    val scopedRows = if (currentUser.role == UserRole.BILLER && userTargets.isNotEmpty()) {
        periodRows.filter { row ->
            userTargets.any { target ->
                row.name.trim().equals(target, ignoreCase = true) ||
                    row.username.trim().equals(target, ignoreCase = true)
            }
        }
    } else {
        periodRows
    }

    val rows = scopedRows.mapNotNull { row ->
        val saldoAwal = row.totalAmount.takeIf { it > 0L }
            ?: (row.paidAmount + row.unpaidAmount).takeIf { it > 0L }
            ?: return@mapNotNull null
        val saldoBerjalan = when {
            row.totalAmount > 0L -> row.unpaidAmount.coerceAtLeast(0L)
            row.unpaidAmount > 0L -> row.unpaidAmount
            row.paidAmount > 0L -> (saldoAwal - row.paidAmount).coerceAtLeast(0L)
            else -> 0L
        }
        SaldoTargetInput(
            id = row.username.ifBlank { row.name },
            name = row.name.ifBlank { row.username.ifBlank { "Petugas" } },
            rank = row.rank,
            billingCount = row.billingCount,
            saldoAwal = saldoAwal,
            saldoBerjalan = saldoBerjalan
        )
    }.sortedWith(
        compareBy<SaldoTargetInput>(
            { if (it.rank > 0) it.rank else Int.MAX_VALUE },
            { it.name.lowercase(Locale.ROOT) }
        )
    )

    // BILLER: KPI scope sudah merupakan angka milik akun ini dan diperbarui oleh jalur Realtime
    // saat ada tagihan berubah menjadi LUNAS. Pakai KPI sebagai sumber saldo berjalan supaya
    // progres target bergerak bersamaan dengan KPI, tanpa menunggu baris ranking di-refresh.
    // Baris ranking tetap dipakai untuk mempertahankan nama, peringkat, dan jumlah tagihan.
    val kpiSaldoAwal = stats.totalAmount.takeIf { it > 0L }
        ?: (stats.paidAmount + stats.unpaidAmount).takeIf { it > 0L }
    if (currentUser.role == UserRole.BILLER && kpiSaldoAwal != null) {
        val rankingRow = rows.firstOrNull()
        return listOf(
            SaldoTargetInput(
                id = currentUser.id,
                name = rankingRow?.name?.takeIf { it.isNotBlank() }
                    ?: currentUser.name.ifBlank { "Biller" },
                // Peringkat HARUS peringkat server. Peringkat baris ranking hanya dipakai bila
                // daftar memuat lebih dari satu biller (bukan fallback RLS satu baris yang
                // selalu berperingkat 1). Bila tidak ada, biarkan 0 — UI menampilkan nama
                // tanpa nomor daripada mengarang #1.
                rank = serverRank?.takeIf { it > 0 }
                    ?: rankingRow?.rank?.takeIf { it > 0 && periodRows.size > 1 }
                    ?: 0,
                billingCount = stats.periodBillingCount.takeIf { it > 0L }
                    ?: rankingRow?.billingCount ?: 0L,
                saldoAwal = kpiSaldoAwal,
                saldoBerjalan = stats.unpaidAmount.coerceAtLeast(0L)
            )
        )
    }
    if (rows.isNotEmpty()) return rows

    val saldoAwal = kpiSaldoAwal ?: return emptyList()
    return listOf(
        SaldoTargetInput(
            id = currentUser.id,
            name = if (currentUser.role == UserRole.BILLER) {
                currentUser.name.ifBlank { "Biller" }
            } else {
                "TOTAL SCOPE"
            },
            rank = serverRank?.takeIf { it > 0 } ?: 0,
            billingCount = stats.periodBillingCount,
            saldoAwal = saldoAwal,
            saldoBerjalan = stats.unpaidAmount.coerceAtLeast(0L)
        )
    )
}

/** Kartu ringkas di bawah STATUS OPERASIONAL; detail penuh dibuka lewat [onOpenDetail]. */
@Composable
fun TargetSaldoPencapaianSection(
    inputs: List<SaldoTargetInput>,
    milestone: SaldoTargetMilestone,
    onMilestoneChange: (SaldoTargetMilestone) -> Unit,
    period: String,
    animationDurationMs: Long,
    onOpenDetail: () -> Unit,
    onRefresh: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val rows = remember(inputs, milestone) {
        SaldoTargetCalculator.calculateRows(inputs, milestone)
    }
    // Grafik pencapaian selalu diurutkan dari progres tertinggi ke terendah.
    // Peringkat server tetap dipakai untuk akun BILLER (satu baris); untuk
    // ADMIN/SUPERVISOR nomor ditampilkan ulang 1..N di dalam ULP masing-masing.
    val sortedRows = remember(rows) {
        rows.sortedByDescending { it.progressPct }
    }
    val useLocalRank = sortedRows.size > 1
    val summary = remember(rows) { SaldoTargetCalculator.summarize(rows) }
    val accent = targetProgressColor(summary?.progressPct ?: 0.0)

    ElectricGlassCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("target_saldo_card"),
        cornerRadius = 18.dp,
        borderColor = accent.copy(alpha = 0.38f),
        brush = bmaxGlassCardBrush(),
        contentPadding = 16.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Flag,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(19.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "TARGET SALDO",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.primary,
                        letterSpacing = 0.7.sp
                    ),
                    maxLines = 1
                )
                Text(
                    text = "${milestone.title} • ${milestone.targetDateLabel(period)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onRefresh != null) {
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("target_saldo_refresh")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Muat ulang target saldo",
                        tint = accent,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        TargetMilestoneTabs(
            selected = milestone,
            onSelect = onMilestoneChange
        )
        Spacer(modifier = Modifier.height(12.dp))

        if (summary == null) {
            Text(
                text = "Data saldo per petugas belum tersedia. Tarik layar untuk menyegarkan data.",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
            )
            return@ElectricGlassCard
        }

        val progressColor = targetProgressColor(summary.progressPct)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CirrelProgressRing(
                progress = (summary.progressPct / 100.0).toFloat().coerceIn(0f, 1f),
                modifier = Modifier.size(86.dp),
                ringWidth = 8.dp,
                colors = listOf(progressColor, MaterialTheme.colorScheme.secondary),
                animationDurationMs = animationDurationMs,
                label = "PROGRES",
                percentDecimals = 1
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Target saldo",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp
                    )
                )
                Text(
                    text = rupiah(summary.targetSaldo),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = "Sisa ke target • ${sisaLabel(summary.sisaKeTarget)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = progressColor,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 10.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Saldo berjalan • ${rupiah(summary.saldoBerjalan)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        TargetProgressBar(
            progressPct = summary.progressPct,
            color = progressColor,
            height = 7.dp,
            animationDurationMs = animationDurationMs
        )

        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "GRAFIK PENCAPAIAN",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp,
                    fontSize = 9.sp
                ),
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${sortedRows.size} petugas",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        sortedRows.take(3).forEachIndexed { index, result ->
            TargetSaldoMiniRow(
                result = result,
                animationDurationMs = animationDurationMs,
                displayRank = if (useLocalRank) index + 1 else result.input.rank
            )
        }
        if (sortedRows.size > 3) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "+${sortedRows.size - 3} petugas lainnya",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
        }

        Spacer(modifier = Modifier.height(9.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.12f))
                .border(
                    0.8.dp,
                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f),
                    RoundedCornerShape(10.dp)
                )
                .clickable(onClick = onOpenDetail)
                .testTag("target_saldo_open_detail"),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "LIHAT GRAFIK LENGKAP",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.7.sp,
                    fontSize = 10.sp
                )
            )
        }
    }
}

/** Isi lengkap target saldo di dalam dialog STATUS OPERASIONAL. */
@Composable
fun TargetSaldoDetailContent(
    inputs: List<SaldoTargetInput>,
    milestone: SaldoTargetMilestone,
    onMilestoneChange: (SaldoTargetMilestone) -> Unit,
    period: String,
    animationDurationMs: Long
) {
    val rows = remember(inputs, milestone) {
        SaldoTargetCalculator.calculateRows(inputs, milestone)
    }
    val sortedRows = remember(rows) {
        rows.sortedByDescending { it.progressPct }
    }
    val useLocalRank = sortedRows.size > 1
    val summary = remember(rows) { SaldoTargetCalculator.summarize(rows) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("target_saldo_detail_content")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Flag,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(7.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "TARGET SALDO",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.primary,
                        letterSpacing = 0.8.sp
                    )
                )
                Text(
                    text = "${milestone.title} • ${milestone.targetDateLabel(period)}",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        TargetMilestoneTabs(selected = milestone, onSelect = onMilestoneChange)
        Spacer(modifier = Modifier.height(12.dp))

        if (summary == null) {
            Text(
                text = "Data target saldo belum tersedia pada periode ini.",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
            )
            return@Column
        }

        TargetSaldoSummaryPanel(summary, animationDurationMs)
        Spacer(modifier = Modifier.height(10.dp))
        TargetSaldoFormulaCard()
        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "GRAFIK PENCAPAIAN PER PETUGAS",
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                fontSize = 10.sp
            )
        )
        Spacer(modifier = Modifier.height(5.dp))
        sortedRows.forEachIndexed { index, result ->
            TargetSaldoDetailRow(
                result = result,
                animationDurationMs = animationDurationMs,
                displayRank = if (useLocalRank) index + 1 else result.input.rank
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        TotalTargetSaldoRow(summary, animationDurationMs)
    }
}

@Composable
private fun TargetMilestoneTabs(
    selected: SaldoTargetMilestone,
    onSelect: (SaldoTargetMilestone) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        SaldoTargetMilestone.values().forEach { milestone ->
            val isSelected = milestone == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(
                        if (isSelected) {
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        }
                    )
                    .border(
                        0.8.dp,
                        if (isSelected) {
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                        },
                        RoundedCornerShape(9.dp)
                    )
                    .clickable { onSelect(milestone) }
                    .testTag("target_milestone_${milestone.name.lowercase(Locale.ROOT)}"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = milestone.shortLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = if (isSelected) FontWeight.Black else FontWeight.SemiBold,
                        fontSize = 9.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun TargetSaldoSummaryPanel(
    summary: SaldoTargetSummary,
    animationDurationMs: Long
) {
    val accent = targetProgressColor(summary.progressPct)
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("target_saldo_summary"),
        borderColor = accent.copy(alpha = 0.35f),
        contentPadding = 14.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CirrelProgressRing(
                progress = (summary.progressPct / 100.0).toFloat().coerceIn(0f, 1f),
                modifier = Modifier.size(92.dp),
                ringWidth = 9.dp,
                colors = listOf(accent, MaterialTheme.colorScheme.secondary),
                animationDurationMs = animationDurationMs,
                label = "PROGRES",
                percentDecimals = 1
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "TARGET SALDO",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp
                    )
                )
                Text(
                    text = rupiah(summary.targetSaldo),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 16.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Sisa ke target • ${sisaLabel(summary.sisaKeTarget)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 10.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Saldo awal • ${rupiah(summary.saldoAwal)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Saldo berjalan • ${rupiah(summary.saldoBerjalan)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        TargetProgressBar(
            progressPct = summary.progressPct,
            color = accent,
            height = 8.dp,
            animationDurationMs = animationDurationMs
        )
    }
}

@Composable
private fun TargetSaldoFormulaCard() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Default.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "CARA HITUNG",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.5.sp,
                    fontSize = 9.sp
                )
            )
            Text(
                text = "Target = saldo awal × rasio sisa target (20: 19,742% • 25: 15,042% • akhir: 0,508%).",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
            Text(
                text = "Progres = (saldo awal − saldo berjalan) ÷ (saldo awal − target).",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
            Text(
                text = "Saldo awal = total RPTAG periode; saldo berjalan = RPTAG belum bayar.",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp,
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                )
            )
        }
    }
}

@Composable
private fun TargetSaldoMiniRow(
    result: SaldoTargetResult,
    animationDurationMs: Long,
    displayRank: Int = result.input.rank
) {
    val color = targetProgressColor(result.progressPct)
    Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                // Medali untuk 3 besar, nomor peringkat untuk posisi lain — mengikuti
                // urutan ranking biller dari database, bukan nomor urut tampilan.
                text = targetRankLabel(displayRank, result.input.name),
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 9.sp
                ),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = percent(result.progressPct),
                style = MaterialTheme.typography.labelSmall.copy(
                    color = color,
                    fontWeight = FontWeight.Black,
                    fontSize = 10.sp
                ),
                maxLines = 1
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        TargetProgressBar(
            progressPct = result.progressPct,
            color = color,
            height = 5.dp,
            animationDurationMs = animationDurationMs
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Target ${rupiah(result.targetSaldo)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 8.sp
                ),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Sisa ${sisaLabel(result.sisaKeTarget)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 8.sp
                ),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TargetSaldoDetailRow(
    result: SaldoTargetResult,
    animationDurationMs: Long,
    displayRank: Int = result.input.rank
) {
    val color = targetProgressColor(result.progressPct)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val tokens = bmaxTokens()
            val rankColor = when (displayRank) {
                1 -> tokens.medalGold
                2 -> tokens.medalSilver
                3 -> tokens.medalBronze
                else -> color
            }
            val rankMedal = when (displayRank) {
                1 -> "🥇"
                2 -> "🥈"
                3 -> "🥉"
                else -> null
            }
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(rankColor.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = rankMedal ?: if (displayRank > 0) "$displayRank" else "•",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = rankColor,
                        fontWeight = FontWeight.Black,
                        fontSize = if (rankMedal != null) 11.sp else 9.sp
                    )
                )
            }
            Spacer(modifier = Modifier.width(7.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = result.input.name,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${result.input.billingCount} tagihan",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 8.sp
                    )
                )
            }
            Text(
                text = percent(result.progressPct),
                style = MaterialTheme.typography.labelMedium.copy(
                    color = color,
                    fontWeight = FontWeight.Black,
                    fontSize = 12.sp
                )
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        TargetProgressBar(
            progressPct = result.progressPct,
            color = color,
            height = 6.dp,
            animationDurationMs = animationDurationMs
        )
        Spacer(modifier = Modifier.height(3.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Target ${rupiah(result.targetSaldo)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                ),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Sisa ${sisaLabel(result.sisaKeTarget)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                ),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TotalTargetSaldoRow(
    summary: SaldoTargetSummary,
    animationDurationMs: Long
) {
    val color = targetProgressColor(summary.progressPct)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 9.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "TOTAL",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.5.sp,
                    fontSize = 10.sp
                ),
                modifier = Modifier.weight(1f)
            )
            Text(
                text = percent(summary.progressPct),
                style = MaterialTheme.typography.labelMedium.copy(
                    color = color,
                    fontWeight = FontWeight.Black,
                    fontSize = 12.sp
                )
            )
        }
        Spacer(modifier = Modifier.height(5.dp))
        TargetProgressBar(
            progressPct = summary.progressPct,
            color = color,
            height = 6.dp,
            animationDurationMs = animationDurationMs
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Target ${rupiah(summary.targetSaldo)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                ),
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "Sisa ${sisaLabel(summary.sisaKeTarget)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
        }
    }
}

@Composable
private fun TargetProgressBar(
    progressPct: Double,
    color: Color,
    height: Dp,
    animationDurationMs: Long
) {
    val target = (progressPct / 100.0).toFloat().coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = target,
        animationSpec = if (animationDurationMs > 0L) {
            tween(durationMillis = animationDurationMs.toInt())
        } else {
            snap()
        },
        label = "target_saldo_progress"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(animated)
                .clip(RoundedCornerShape(50))
                .background(
                    Brush.horizontalGradient(
                        listOf(color, color.copy(alpha = 0.65f))
                    )
                )
        )
    }
}

@Composable
private fun targetProgressColor(progressPct: Double): Color {
    val tokens = bmaxTokens()
    return when {
        progressPct >= 100.0 -> tokens.success
        progressPct >= 75.0 -> MaterialTheme.colorScheme.secondary
        else -> tokens.warning
    }
}

private fun rupiah(value: Long): String =
    "Rp %,d".format(value).replace(',', '.')

private fun sisaLabel(value: Long): String =
    if (value < 0L) "Lebih ${rupiah(-value)}" else rupiah(value)

private fun targetRankLabel(rank: Int, name: String): String {
    val prefix = when (rank) {
        1 -> "🥇"
        2 -> "🥈"
        3 -> "🥉"
        else -> if (rank > 0) "#$rank" else ""
    }
    return listOf(prefix, name).filter { it.isNotBlank() }.joinToString(" ")
}

private fun percent(value: Double): String =
    String.format(Locale("id", "ID"), "%.2f%%", value)
