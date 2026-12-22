package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.bmaxTokens

/**
 * Komponen filter REUSABLE (presentation layer) untuk halaman Pelanggan & Tagihan.
 *
 * Aturan komponen ini:
 * - Semua warna dari [bmaxTokens] / MaterialTheme.colorScheme — NOL warna literal, adaptif
 *   Dark / Light / Outdoor Light secara otomatis.
 * - Satu pilihan aktif per grup; active chip = primary theme + icon check (state jelas tanpa
 *   mengandalkan warna saja).
 * - Touch target chip minimal 44dp (tinggi baris), sesuai kriteria aksesibilitas.
 * - Tidak berinteraksi dengan data/repository: menerima daftar opsi + nilai terpilih +
 *   callback — seluruh logic query tetap milik layar pemanggil.
 */

/** Satu chip filter pilihan tunggal (active = primary, inactive = surface).
 *  compact = versi kecil (28dp, 11sp) — dipakai baris kategori/status agar halaman lapang. */
@Composable
fun FilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    activeColor: androidx.compose.ui.graphics.Color? = null,
    compact: Boolean = false,
    testTag: String? = null
) {
    if (compact) {
        BmaxSmallChip(
            label = label,
            selected = selected,
            onClick = onClick,
            modifier = modifier,
            activeColor = activeColor,
            testTag = testTag
        )
        return
    }
    val tokens = bmaxTokens()
    val bg = when {
        selected && activeColor != null -> activeColor
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val border = if (selected) MaterialTheme.colorScheme.secondary
        else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    val textColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(12.dp))
            .clickable(onClickLabel = label) { onClick() }
            .defaultMinSize(minHeight = 44.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .let { m -> testTag?.let { m.testTag(it) } ?: m },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(13.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = textColor,
                fontSize = 12.sp
            )
        )
    }
}

/**
 * Chip KECIL (28dp, teks 11sp) untuk filter sekunder seperti "Langkah PDIL" — hemat ruang
 * vertikal supaya halaman terasa lapang. Warna & state mengikuti [FilterChip] (tokens/theme,
 * check icon saat aktif) dengan touch target yang tetap nyaman dalam baris compact.
 */
@Composable
fun BmaxSmallChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    activeColor: androidx.compose.ui.graphics.Color? = null,
    testTag: String? = null
) {
    val bg = when {
        selected && activeColor != null -> activeColor
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val border = if (selected) MaterialTheme.colorScheme.secondary
        else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    val textColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(9.dp))
            .clickable { onClick() }
            .defaultMinSize(minHeight = 28.dp)
            .padding(horizontal = 10.dp, vertical = 3.dp)
            .let { m -> testTag?.let { m.testTag(it) } ?: m },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(11.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = textColor,
                fontSize = 11.sp
            )
        )
    }
}

/** Baris chip horizontal-scroll; tidak pernah membungkus/menggeser layout vertikal. */
@Composable
fun FilterChipRow(
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    activeColorOf: ((String) -> androidx.compose.ui.graphics.Color?)? = null,
    compact: Boolean = false,
    tagPrefix: String = "filter"
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { option ->
            FilterChip(
                label = option,
                selected = option == selected,
                onClick = { onSelect(option) },
                activeColor = activeColorOf?.invoke(option),
                compact = compact,
                testTag = "${tagPrefix}_${option.replace(" ", "_").lowercase()}"
            )
        }
    }
}

/**
 * Dropdown compact untuk filter utama (mis. "Semua RBM ▼" / "September 2026 ▼").
 * Memakai [DropdownMenu] M3 (popup window) sehingga TIDAK menggeser layout di bawahnya.
 */
@Composable
fun FilterDropdownField(
    label: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null
) {
    var expanded by remember { mutableStateOf(false) }
    val tokens = bmaxTokens()
    val isDefault = selected == label
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(if (isDefault) MaterialTheme.colorScheme.primary else tokens.surfaceVariant)
                .border(
                    1.dp,
                    if (isDefault) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                    RoundedCornerShape(12.dp)
                )
                .clickable(onClickLabel = label) { expanded = true }
                .defaultMinSize(minHeight = 44.dp)
                .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
                .let { m -> testTag?.let { m.testTag(it) } ?: m },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = selected,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = if (isDefault) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                )
            )
            Icon(
                imageVector = Icons.Default.ArrowDropDown,
                contentDescription = "Buka pilihan $label",
                tint = if (isDefault) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = if (option == selected) FontWeight.Bold else FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = if (option == selected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                            modifier = Modifier.size(14.dp)
                        )
                    },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    }
                )
            }
        }
    }
}

/** Baris [Filter Dropdown] + [Filter Lainnya (badge)] — baris filter utama global. */
@Composable
fun FilterMainBar(
    dropdownLabel: String,
    dropdownOptions: List<String>,
    dropdownSelected: String,
    onDropdownSelect: (String) -> Unit,
    extraFilterCount: Int,
    onOpenExtraFilters: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilterDropdownField(
            label = dropdownLabel,
            options = dropdownOptions,
            selected = dropdownSelected,
            onSelect = onDropdownSelect,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(modifier = Modifier.weight(1f))
        FilterLainnyaButton(count = extraFilterCount, onClick = onOpenExtraFilters)
    }
}

/** Tombol "Filter Lainnya" dengan badge jumlah filter tambahan aktif (selain search/kategori/status). */
@Composable
fun FilterLainnyaButton(
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = bmaxTokens()
    val active = count > 0
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) MaterialTheme.colorScheme.primary else tokens.surfaceVariant)
            .border(
                1.dp,
                if (active) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                RoundedCornerShape(12.dp)
            )
            .clickable(onClickLabel = "Filter Lainnya") { onClick() }
            .defaultMinSize(minHeight = 44.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("filter_lainnya_button"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = Icons.Default.FilterList,
            contentDescription = null,
            tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = "Filter Lainnya",
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
            )
        )
        if (active) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.secondary),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondary
                    )
                )
            }
        }
    }
}

/** Judul section di dalam Filter Sheet (uppercase kecil, token textSecondary). */
@Composable
fun FilterSectionTitle(title: String, modifier: Modifier = Modifier) {
    val tokens = bmaxTokens()
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = tokens.textSecondary
        ),
        modifier = modifier.padding(top = 14.dp, bottom = 6.dp)
    )
}

/**
 * Satu baris pilihan dropdown di dalam sheet: label kiri, dropdown kanan (compact).
 * [onSelect] sengaja parameter TERAKHIR supaya trailing lambda pemanggil terikat kepadanya.
 */
@Composable
fun FilterOptionRow(
    label: String,
    options: List<String>,
    selected: String,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier.weight(0.42f)
        )
        FilterDropdownField(
            label = label,
            options = options,
            selected = selected,
            onSelect = onSelect,
            modifier = Modifier.weight(0.58f)
        )
    }
}

/**
 * Bottom Sheet "Filter Lainnya": drag handle, title, body scroll, sticky footer
 * [Batal | Terapkan (n)] + [Reset Filter]. Filter flow: perubahan disimpan sementara
 * (draft) sampai Terapkan; Batal membuang draft tanpa query baru.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSheet(
    title: String,
    onDismiss: () -> Unit,
    onReset: () -> Unit,
    onApply: () -> Unit,
    activeCount: Int,
    content: @Composable ColumnScope.() -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tokens = bmaxTokens()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.cardElevated,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 3.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .testTag("filter_sheet")
        ) {
            // Drag handle + title
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier.weight(1f)
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .clickable(onClickLabel = "Reset Filter") { onReset() }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("filter_reset"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.RestartAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Reset",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    )
                }
            }
            // Body scrollable
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                content()
            }
            // Sticky footer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(tokens.surfaceVariant)
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                        .clickable(onClickLabel = "Batal") { onDismiss() }
                        .padding(vertical = 12.dp)
                        .testTag("filter_batal"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Batal",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable(onClickLabel = "Terapkan") { onApply() }
                        .padding(vertical = 12.dp)
                        .testTag("filter_terapkan"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (activeCount > 0) "Terapkan ($activeCount)" else "Terapkan",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    )
                }
            }
        }
    }
}
