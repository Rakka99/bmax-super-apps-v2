package com.example.ui.screens.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.BillDto
import com.example.data.repository.BmaxRepository
import com.example.ui.components.ElectricGlassCard
import com.example.ui.theme.*
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

enum class BillFilter(val label: String) {
    ALL("Semua"),
    UNPAID("Belum Lunas"),
    OVERDUE("Tertunggak"),
    PAID("Lunas")
}

/**
 * Composable dashboard widget that fetches and displays the current electricity bill status
 * from the Supabase 'bills' table using Postgrest.
 */
@Composable
fun ElectricityBillStatusWidget(
    repository: BmaxRepository,
    onPayClick: (String) -> Unit = {},
    onCustomerClick: (String) -> Unit = {},
    onPdilClick: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(false) }
    var billsList by remember { mutableStateOf<List<BillDto>>(emptyList()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var selectedFilter by remember { mutableStateOf(BillFilter.ALL) }
    var isPostgrestLive by remember { mutableStateOf(true) }

    var isExpanded by remember { mutableStateOf(false) }

    fun loadBills() {
        coroutineScope.launch {
            isLoading = true
            errorMessage = null
            repository.fetchElectricityBills().collect { result ->
                isLoading = false
                result.onSuccess { list ->
                    billsList = list
                    isPostgrestLive = true
                }.onFailure { error ->
                    errorMessage = error.localizedMessage ?: "Gagal memuat tagihan dari Supabase"
                    isPostgrestLive = false
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        loadBills()
    }

    val isDark = LocalIsDarkTheme.current
    val indonesianFormat = remember { NumberFormat.getCurrencyInstance(Locale("in", "ID")) }

    // Summary calculations
    // TOTAL TAGIHAN customer-facing via kalkulator terpusat (satu sumber, anti double-admin).
    val totalBillAmount = billsList.sumOf { it.totalTagihan }
    val unpaidBills = billsList.filter { it.status == "UNPAID" || it.status == "OVERDUE" }
    val unpaidAmount = unpaidBills.sumOf { it.totalTagihan }
    val paidCount = billsList.count { it.status == "PAID" }
    val unpaidCount = unpaidBills.size

    val filteredBills = remember(billsList, selectedFilter) {
        when (selectedFilter) {
            BillFilter.ALL -> billsList
            BillFilter.UNPAID -> billsList.filter { it.status == "UNPAID" }
            BillFilter.OVERDUE -> billsList.filter { it.status == "OVERDUE" }
            BillFilter.PAID -> billsList.filter { it.status == "PAID" }
        }
    }

    ElectricGlassCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("electricity_bill_status_widget")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp)
        ) {
            // Header with Supabase Postgrest indicator
            Row(
                modifier = Modifier.fillMaxWidth().clickable { isExpanded = !isExpanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(MaterialTheme.colorScheme.secondary.copy(alpha = 0.8f), MaterialTheme.colorScheme.secondary)
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lightbulb,
                            contentDescription = "Tagihan Listrik",
                            tint = bmaxTokens().onPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Column {
                        Text(
                            text = "Status Tagihan Listrik",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 16.sp
                            )
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (isPostgrestLive) bmaxTokens().success else bmaxTokens().warning)
                            )
                            Text(
                                text = "Supabase Postgrest � table: bills",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp
                                )
                            )
                        }
                    }
                }
                
                Icon(
                    imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = "Drill Down",
                    tint = MaterialTheme.colorScheme.secondary
                )
            }

            AnimatedVisibility(visible = isExpanded) {
                Column {
                    Spacer(modifier = Modifier.height(16.dp))

            // Primary Total Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (isDark) {
                            Brush.horizontalGradient(
                                listOf(bmaxTokens().primaryContainer, bmaxTokens().cardElevated)
                            )
                        } else {
                            Brush.horizontalGradient(
                                listOf(bmaxTokens().primaryContainer, bmaxTokens().surfaceVariant)
                            )
                        }
                    )
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.outline,
                        RoundedCornerShape(14.dp)
                    )
                    .padding(16.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "TOTAL TUNGGAKAN AKTIF",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = bmaxTokens().warning,
                                letterSpacing = 0.8.sp
                            )
                        )

                        Text(
                            text = "$unpaidCount Pelanggan Belum Bayar",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 11.sp
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = indonesianFormat.format(unpaidAmount).replace(",00", ""),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 24.sp
                        )
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // Secondary Quick Stats
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        BillMiniStat(
                            title = "Lunas",
                            value = "$paidCount",
                            color = bmaxTokens().success,
                            isDark = isDark
                        )
                        BillMiniStat(
                            title = "Tertunggak",
                            value = "$unpaidCount",
                            color = bmaxTokens().warning,
                            isDark = isDark
                        )
                        BillMiniStat(
                            title = "Total Tagihan",
                            value = indonesianFormat.format(totalBillAmount).replace(",00", ""),
                            color = MaterialTheme.colorScheme.secondary,
                            isDark = isDark
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Filter Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BillFilter.values().forEach { filter ->
                    val isSelected = selectedFilter == filter
                    val filterCount = when (filter) {
                        BillFilter.ALL -> billsList.size
                        BillFilter.UNPAID -> billsList.count { it.status == "UNPAID" }
                        BillFilter.OVERDUE -> billsList.count { it.status == "OVERDUE" }
                        BillFilter.PAID -> billsList.count { it.status == "PAID" }
                    }

                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedFilter = filter },
                        label = {
                            Text(
                                text = "${filter.label} ($filterCount)",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 12.sp
                                )
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.secondary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            labelColor = MaterialTheme.colorScheme.onSurface
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = MaterialTheme.colorScheme.outline,
                            selectedBorderColor = Color.Transparent
                        ),
                        shape = RoundedCornerShape(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Bills horizontal list / card carousel
            if (filteredBills.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.ReceiptLong,
                            contentDescription = null,
                            tint = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Tidak ada tagihan dalam kategori ini",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(filteredBills, key = { it.id }) { bill ->
                        ElectricityBillCard(
                            bill = bill,
                            isDark = isDark,
                            currencyFormat = indonesianFormat,
                            onPayClick = { bill.customerId?.let { onPayClick(it) } },
                            onDetailClick = { bill.customerId?.let { onCustomerClick(it) } },
                            onPdilClick = { bill.customerId?.let { onPdilClick(it) } }
                        )
                    }
                }
            }
                }
            }
        }
    }
}

@Composable
private fun BillMiniStat(
    title: String,
    value: String,
    color: Color,
    isDark: Boolean
) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                color = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant
            )
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = color
            )
        )
    }
}

@Composable
fun ElectricityBillCard(
    bill: BillDto,
    isDark: Boolean,
    currencyFormat: NumberFormat,
    onPayClick: () -> Unit,
    onDetailClick: () -> Unit,
    onPdilClick: () -> Unit
) {
    val isPaid = bill.status == "PAID"
    val isOverdue = bill.status == "OVERDUE"

    val statusColor = when {
        isPaid -> bmaxTokens().success
        isOverdue -> bmaxTokens().warning
        else -> MaterialTheme.colorScheme.primary
    }

    val statusText = when {
        isPaid -> "LUNAS"
        isOverdue -> "TERTUNGGAK"
        else -> "BELUM LUNAS"
    }

    val totalNominal = bill.totalTagihan

    Box(
        modifier = Modifier
            .width(260.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                MaterialTheme.colorScheme.surface
            )
            .border(
                1.dp,
                if (isDark) MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant,
                RoundedCornerShape(14.dp)
            )
            .clickable { onDetailClick() }
            .padding(14.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Top: Customer Name + Status Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = bill.customerName ?: "Pelanggan PLN",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 14.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(statusColor.copy(alpha = 0.15f))
                        .border(1.dp, statusColor.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = statusColor,
                            fontSize = 9.sp
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Sub info: ID Pel / Tarif Daya / kWh
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ID: ${bill.customerId ?: bill.meterNumber ?: "-"}",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.secondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                )
                Text(
                    text = "�",
                    color = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
                Text(
                    text = "${bill.tariff}/${bill.powerWatt}",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                )
            }

            if ((bill.kwhUsage ?: 0.0) > 0) {
                Text(
                    text = "Pemakaian: ${String.format("%.1f", bill.kwhUsage)} kWh",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(
                color = MaterialTheme.colorScheme.surfaceVariant,
                thickness = 1.dp
            )
            Spacer(modifier = Modifier.height(10.dp))

            // Nominal & Action
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Total Tagihan",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    )
                    Text(
                        text = currencyFormat.format(totalNominal).replace(",00", ""),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.secondary,
                            fontSize = 15.sp
                        )
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onPdilClick,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp),
                        border = BorderStroke(1.dp, bmaxTokens().warning)
                    ) {
                        Text(
                            text = "PDIL",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = bmaxTokens().warning
                            )
                        )
                    }

                    if (!isPaid) {
                        Button(
                            onClick = onPayClick,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(
                                text = "Bayar",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = onDetailClick,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp),
                            border = BorderStroke(1.dp, if (isDark) MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f) else MaterialTheme.colorScheme.onSurfaceVariant)
                        ) {
                            Text(
                                text = "Detail",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

