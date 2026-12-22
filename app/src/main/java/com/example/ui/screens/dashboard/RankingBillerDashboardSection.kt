package com.example.ui.screens.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.BillerBillingRanking
import com.example.data.repository.UserRole
import com.example.data.repository.UserSession
import com.example.ui.components.ElectricGlassCard
import com.example.ui.theme.bmaxTokens
import com.example.ui.theme.bmaxGlassCardBrush
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 4.5. RANKING BILLER (BERBASIS TAGIHAN / BILLING)
 *
 * Data murni dari RPC server `app_get_biller_ranking` (RLS sudah membatasi baris di server).
 * Tidak ada filter client berbasis role: ADMIN/SUPERVISOR melihat semua baris yang
 * dikembalikan RPC, dan BILLER hanya mendapat highlight "Peringkat Saya" pada baris
 * milik akun login — tanpa mengubah isi data yang dikembalikan.
 */
@Composable
fun RankingBillerDashboardSection(
    items: List<BillerBillingRanking>,
    isLoading: Boolean,
    hasError: Boolean,
    period: String,
    user: UserSession,
    onRefresh: () -> Unit
) {
    val isBiller = user.role == UserRole.BILLER

    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("dashboard_ranking_biller_billing_section"),
        borderColor = MaterialTheme.colorScheme.outline,
        brush = bmaxGlassCardBrush()
    ) {
        // ==========================================
        // SECTION HEADER (Judul + Label Periode)
        // ==========================================
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(bmaxTokens().medalGold, bmaxTokens().medalGold.copy(alpha = 0.75f))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "🏆",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "RANKING BILLER",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.primary,
                            letterSpacing = 1.sp,
                            fontSize = 15.sp
                        )
                    )
                    Text(
                        text = "Periode ${formatPeriodLabel(period)} • Berbasis Tagihan (Billing)",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    )
                }
            }

            if (!isLoading && !hasError && items.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(bmaxTokens().success.copy(alpha = 0.12f))
                        .border(0.8.dp, bmaxTokens().success.copy(alpha = 0.3f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "${items.size} Biller",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = bmaxTokens().success,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        )
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // ==========================================
        // CONTENT BERDASARKAN STATE (loading/error/empty/data)
        // ==========================================
        when {
            isLoading -> RankingBillerSkeleton()
            hasError -> RankingBillerError(onRefresh = onRefresh)
            items.isEmpty() -> RankingBillerEmpty()
            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .testTag("ranking_biller_billing_list"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items) { item ->
                    RankingBillerRow(
                        item = item,
                        isMine = isBiller && matchesCurrentBiller(item, user)
                    )
                }
            }
        }
    }
}

/**
 * Mengubah kode periode "yyyyMM" (mis. "202609") menjadi label bulan yang
 * dihitung saat runtime — tanpa hardcode nama bulan.
 */
private fun formatPeriodLabel(period: String): String {
    val trimmed = period.trim()
    return runCatching {
        val parsed = SimpleDateFormat("yyyyMM", Locale.US).parse(trimmed)
        if (parsed == null) trimmed
        else SimpleDateFormat("MMMM yyyy", Locale("id", "ID")).format(parsed)
    }.getOrDefault(trimmed)
}

/**
 * Pencocokan baris ranking milik biller yang sedang login. Name/username dari RPC
 * dicocokkan case-insensitive terhadap full_name (session.name) dan id (session.id).
 */
private fun matchesCurrentBiller(item: BillerBillingRanking, user: UserSession): Boolean {
    val targets = listOf(user.name.trim(), user.id.trim()).filter { it.isNotBlank() }
    return targets.any { target ->
        item.name.trim().equals(target, ignoreCase = true) ||
            item.username.trim().equals(target, ignoreCase = true)
    }
}

@Composable
private fun RankingBillerRow(
    item: BillerBillingRanking,
    isMine: Boolean
) {
    val highlightBorder = if (isMine) MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline
    val highlightBg = if (isMine) MaterialTheme.colorScheme.secondary.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
    val rankBadgeColor = when {
        item.rank == 1 -> bmaxTokens().medalGold
        item.rank == 2 -> bmaxTokens().medalSilver
        item.rank == 3 -> bmaxTokens().medalBronze
        else -> MaterialTheme.colorScheme.secondary
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(highlightBg)
            .border(1.dp, highlightBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .testTag("ranking_biller_row_${item.rank}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Badge posisi (rank dari DB, urutan tampil mengikuti hasil RPC)
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(rankBadgeColor.copy(alpha = 0.18f))
                    .border(1.dp, rankBadgeColor.copy(alpha = 0.5f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "${item.rank}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Black,
                        color = rankBadgeColor,
                        fontSize = 12.sp
                    )
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 13.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = true)
                    )
                    if (isMine) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f))
                                .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "Peringkat Saya",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 8.5.sp
                                )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = buildString {
                        append(if (item.username.isBlank()) "-" else "@${item.username}")
                        if (item.ulpName.isNotBlank()) append(" • ${item.ulpName}")
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(4.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${formatCount(item.billingCount)} Tagihan",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp
                        )
                    )
                    Text(
                        text = "  •  ${formatCount(item.paidCount)} Lunas",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = bmaxTokens().success,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp
                        )
                    )
                    Text(
                        text = "  •  ${formatCount(item.unpaidCount)} Belum Bayar",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = bmaxTokens().danger,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp
                        )
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = "Total: Rp ${formatCount(item.totalAmount)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${formatRate(item.paymentRatePct)}%",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Black,
                        color = bmaxTokens().success,
                        fontSize = 14.sp
                    )
                )
                Text(
                    text = "Payment Rate",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp
                    )
                )
            }
        }
    }
}

/**
 * Skeleton sederhana saat memuat — bukan layar blank.
 */
@Composable
private fun RankingBillerSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        repeat(3) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.6f)
                            .height(12.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                    )
                }
                Box(
                    modifier = Modifier
                        .width(52.dp)
                        .height(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(bmaxTokens().success.copy(alpha = 0.2f))
                )
            }
        }
    }
}

/**
 * Error state generik — tanpa stack trace / URL / credential.
 */
@Composable
private fun RankingBillerError(onRefresh: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.CloudOff,
            contentDescription = null,
            tint = bmaxTokens().danger,
            modifier = Modifier.size(30.dp)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Ranking Biller belum dapat dimuat",
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            )
        )
        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                .clickable(onClick = onRefresh)
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .testTag("btn_ranking_biller_refresh")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Refresh",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                )
            }
        }
    }
}

@Composable
private fun RankingBillerEmpty() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.EmojiEvents,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(30.dp)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Belum ada data ranking Biller.",
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            )
        )
    }
}

/** Format angka dengan pemisah ribuan titik (gaya tampilan existing: "1.653"). */
private fun formatCount(value: Long): String = "%,d".format(value).replace(',', '.')

/** Format persentase dengan dua desimal dan titik desimal tetap ("51.42"). */
private fun formatRate(value: Double): String = String.format(Locale.US, "%.2f", value)