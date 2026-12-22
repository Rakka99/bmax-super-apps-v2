package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Compact Smart Filter untuk Info Pelanggan dan Tagihan.
 *
 * Baris 1: kategori utama selalu terlihat (Semua / Preventif / Korektif / Irisan).
 * Baris 2: pemilih periode + tombol "Filter Lainnya N" untuk membuka filter tambahan
 * (status pembayaran, Langkah PDIL) secara ringkas.
 */
@Composable
fun CompactSmartFilter(
    categories: List<String>,
    selectedCategory: String,
    onCategorySelected: (String) -> Unit,
    currentPeriodLabel: String,
    previousPeriodLabel: String?,
    periodIsCurrent: Boolean,
    onSelectCurrentPeriod: () -> Unit,
    onSelectPreviousPeriod: () -> Unit,
    extraActiveCount: Int,
    modifier: Modifier = Modifier,
    extraContent: @Composable ColumnScope.() -> Unit
) {
    var periodMenuOpen by remember { mutableStateOf(false) }
    var extraOpen by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .padding(10.dp)
            .testTag("compact_smart_filter"),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            categories.forEach { category ->
                SmartCategoryChip(
                    label = category,
                    selected = selectedCategory.equals(category, ignoreCase = true),
                    onClick = { onCategorySelected(category) }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.30f), RoundedCornerShape(50))
                        .clickable { periodMenuOpen = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("smart_filter_period"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.CalendarToday,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = if (periodIsCurrent) currentPeriodLabel else {
                            previousPeriodLabel ?: currentPeriodLabel
                        },
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        ),
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = "Pilih periode",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = periodMenuOpen,
                    onDismissRequest = { periodMenuOpen = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Bulan Ini · $currentPeriodLabel") },
                        onClick = {
                            periodMenuOpen = false
                            onSelectCurrentPeriod()
                        }
                    )
                    if (!previousPeriodLabel.isNullOrBlank()) {
                        DropdownMenuItem(
                            text = { Text("Bulan Lalu · $previousPeriodLabel") },
                            onClick = {
                                periodMenuOpen = false
                                onSelectPreviousPeriod()
                            }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .border(
                        1.dp,
                        if (extraOpen || extraActiveCount > 0) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.30f)
                        },
                        RoundedCornerShape(50)
                    )
                    .clickable { extraOpen = !extraOpen }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("smart_filter_other"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = "Filter Lainnya",
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                )
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "$extraActiveCount",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp
                        )
                    )
                }
            }
        }

        AnimatedVisibility(visible = extraOpen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
                    .testTag("smart_filter_extra_content"),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                extraContent()
            }
        }
    }
}

@Composable
private fun SmartCategoryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val (icon, accent) = categoryVisual(label)
    val background = if (selected) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.surface
    val contentColor = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(background)
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                RoundedCornerShape(50)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("smart_filter_category_$label"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(if (selected) Color.White.copy(alpha = 0.20f) else accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) Color.White else accent,
                modifier = Modifier.size(12.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                color = contentColor,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp
            ),
            maxLines = 1
        )
    }
}

private fun categoryVisual(label: String): Pair<ImageVector, Color> = when (label.lowercase()) {
    "preventif" -> Icons.Outlined.VerifiedUser to Color(0xFF16A34A)
    "korektif" -> Icons.Outlined.Build to Color(0xFFF59E0B)
    "irisan" -> Icons.Outlined.Bolt to Color(0xFF7C3AED)
    else -> Icons.Default.Check to Color(0xFF2563EB)
}
