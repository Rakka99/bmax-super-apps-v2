package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.TrendingDown
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.BmaxRepository
import com.example.ui.theme.bmaxTokens
import com.example.util.TagihanCalculator
import java.util.Locale

/**
 * Indikator panah perbandingan tagihan pada kartu pelanggan/tagihan.
 * Sumber: RPC `app_billing_comparison_lookup` (RPTAG dua periode).
 * Hanya UP/DOWN/SAME yang ditampilkan; nominal yang belum tersedia tidak dikarang.
 */
@Composable
fun BillingComparisonIndicator(
    comparison: BmaxRepository.BillingComparisonItem?,
    modifier: Modifier = Modifier
) {
    if (comparison == null) return
    if (comparison.changeType !in setOf("UP", "DOWN", "SAME")) return

    val tokens = bmaxTokens()
    val isUp = comparison.changeType == "UP"
    val isDown = comparison.changeType == "DOWN"
    val color = when {
        isUp -> tokens.warning
        isDown -> tokens.success
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = when {
        isUp -> "NAIK"
        isDown -> "TURUN"
        else -> "SAMA"
    }
    val icon = when {
        isUp -> Icons.Outlined.TrendingUp
        isDown -> Icons.Outlined.TrendingDown
        else -> null
    }
    val delta = comparison.deltaAmount
    val pct = comparison.deltaPercent

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("billing_comparison_indicator"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(color.copy(alpha = 0.13f))
                .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(7.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(12.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = color,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp,
                    letterSpacing = 0.3.sp
                )
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Perbandingan tagihan",
                tint = color,
                modifier = Modifier.size(13.dp)
            )
        }
        Text(
            text = when {
                delta == null -> "—"
                delta == 0L -> "Rp 0"
                else -> buildString {
                    if (delta > 0) append("+") else append("-")
                    append(TagihanCalculator.formatRupiahTagihan(kotlin.math.abs(delta)))
                    pct?.let {
                        append("  (")
                        append(String.format(Locale("id", "ID"), "%+.2f", it))
                        append("%)")
                    }
                }
            },
            style = MaterialTheme.typography.labelSmall.copy(
                color = color,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp
            ),
            maxLines = 1
        )
    }
}
