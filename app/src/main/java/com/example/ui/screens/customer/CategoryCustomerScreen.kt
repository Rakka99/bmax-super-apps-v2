package com.example.ui.screens.customer

import com.example.util.TagihanCalculator
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.entity.CustomerEntity
import com.example.data.repository.BmaxRepository
import com.example.ui.components.BmaxSearchBar
import com.example.ui.components.BmaxSmallChip
import com.example.ui.components.BmaxTopBar
import com.example.ui.components.ElectricGlassCard
import com.example.ui.theme.*
import com.example.util.BillingPeriod

/**
 * Halaman kategori pelanggan (Preventif / Korektif / Irisan).
 * Data murni dari `repository.scopedCustomers` yang difilter berdasarkan kategori
 * (case-insensitive) — tidak menambah query/repository baru.
 */
@Composable
fun CategoryCustomerScreen(
    repository: BmaxRepository,
    category: String,
    onBackClick: () -> Unit,
    onCustomerClick: (String) -> Unit
) {
    val customers by repository.scopedCustomers.collectAsState(initial = emptyList())
    val activePeriod by repository.activeBillingPeriod.collectAsState()
    var searchQuery by remember { mutableStateOf("") }

    // Periode: bulan berjalan (cache Room) atau bulan sebelumnya (server, termasuk LUNAS).
    var viewPeriod by rememberSaveable { mutableStateOf("") }
    val previousPeriod = remember(activePeriod) { BillingPeriod.previous(activePeriod) }
    LaunchedEffect(activePeriod) {
        if (viewPeriod.isBlank() ||
            (viewPeriod != activePeriod && viewPeriod != previousPeriod)
        ) {
            viewPeriod = activePeriod
        }
    }
    val effectiveViewPeriod = viewPeriod.ifBlank { activePeriod }
    val periodActive = effectiveViewPeriod.isNotBlank() && effectiveViewPeriod != activePeriod
    var serverCustomers by remember { mutableStateOf<List<CustomerEntity>?>(null) }
    var serverLoading by remember { mutableStateOf(false) }
    LaunchedEffect(category, effectiveViewPeriod, periodActive) {
        if (!periodActive) {
            serverCustomers = null
            return@LaunchedEffect
        }
        serverLoading = true
        serverCustomers = repository.loadCustomerFilterPage(
            category = category,
            limit = 500,
            offset = 0,
            period = effectiveViewPeriod
        ).getOrNull()?.items ?: emptyList()
        serverLoading = false
    }
    val sourceCustomers = if (periodActive) serverCustomers.orEmpty() else customers

    // LANGKAH PELANGGAN: badge kartu mengikuti langkah yang tersimpan di customer_steps.
    val customerSteps by repository.customerSteps.collectAsState()
    LaunchedEffect(Unit) {
        runCatching { repository.reloadCustomerSteps() }
    }
    fun langkahValueOf(c: CustomerEntity): Int? =
        c.serverId?.trim()?.takeIf { it.isNotBlank() }?.let { customerSteps[it] }

    val displayCategory = category.ifBlank { "Preventif" }

    val categoryCustomers = remember(sourceCustomers, category, periodActive) {
        // Pelanggan tanpa tagihan periode aktif tidak punya kategori billing nyata; jangan
        // dimasukkan ke Preventif/Korektif/Irisan (sumber angka dashboard = baris billing).
        sourceCustomers.filter { it.hasBilling && it.category.equals(category, ignoreCase = true) }
    }

    val filteredCustomers = remember(categoryCustomers, searchQuery) {
        if (searchQuery.isBlank()) {
            categoryCustomers
        } else {
            categoryCustomers.filter { customer ->
                customer.name.contains(searchQuery, ignoreCase = true) ||
                    customer.id.contains(searchQuery, ignoreCase = true) ||
                    customer.address.contains(searchQuery, ignoreCase = true) ||
                    customer.meterNumber.contains(searchQuery, ignoreCase = true)
            }
        }
    }

    val totalCount = categoryCustomers.size
    val paidCount = categoryCustomers.count { it.isPaid }
    // Total customer-facing = RP TAG + ADMIN PLN + DENDA (total_amount).
    // TOTAL TAGIHAN = kalkulator terpusat (satu sumber, konsisten dengan invoice).
    val totalBill = categoryCustomers.sumOf { it.totalTagihan }

    val accentColor = categoryAccentColor(displayCategory)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bmaxPageBackgroundBrush())
            .statusBarsPadding()
            .testTag("category_customer_screen")
    ) {
        BmaxTopBar(
            title = "Pelanggan $displayCategory",
            onBackClick = onBackClick
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BmaxSmallChip(
                label = "Bulan Ini · ${BillingPeriod.shortLabel(activePeriod)}",
                selected = !periodActive,
                onClick = { viewPeriod = activePeriod },
                activeColor = MaterialTheme.colorScheme.primary,
                testTag = "category_period_current"
            )
            if (!previousPeriod.isNullOrBlank()) {
                BmaxSmallChip(
                    label = "Bulan Lalu · ${BillingPeriod.shortLabel(previousPeriod)}",
                    selected = periodActive,
                    onClick = { viewPeriod = previousPeriod },
                    activeColor = bmaxTokens().info,
                    testTag = "category_period_previous"
                )
            }
        }
        if (serverLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            )
        }
        // Periode tampilan: Irisan = tagihan 2 bulan (sebelumnya + berjalan), selaras struk.
        if (displayCategory.equals("Irisan", ignoreCase = true) && effectiveViewPeriod.isNotBlank()) {
            Text(
                text = "Periode ${com.example.ui.screens.payment.InvoiceRenderer.displayPeriodForReceipt(effectiveViewPeriod, displayCategory, categoryCustomers.maxOfOrNull { it.periodMonths } ?: 2)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                ),
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Ringkasan kategori (jumlah, lunas, total tagihan)
        ElectricGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("category_summary_card"),
            borderColor = MaterialTheme.colorScheme.outline,
            brush = bmaxGlassCardBrush()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accentColor.copy(alpha = 0.16f))
                        .border(1.dp, accentColor.copy(alpha = 0.4f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.People,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "RINGKASAN ${displayCategory.uppercase()}",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        letterSpacing = 0.8.sp,
                        fontSize = 14.sp
                    )
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CategorySummaryStat(
                    label = "Pelanggan",
                    value = "$totalCount",
                    accentColor = accentColor,
                    modifier = Modifier.weight(1f)
                )
                CategorySummaryStat(
                    label = "Lunas",
                    value = "$paidCount",
                    accentColor = accentColor,
                    modifier = Modifier.weight(1f)
                )
                CategorySummaryStat(
                    label = "Total Tagihan",
                    value = TagihanCalculator.formatRupiahTagihan(totalBill),
                    accentColor = accentColor,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        BmaxSearchBar(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            modifier = Modifier.padding(horizontal = 16.dp),
            placeholder = "Cari ID / Nama / Alamat...",
            testTag = "category_search_bar"
        )

        Spacer(modifier = Modifier.height(12.dp))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(filteredCustomers, key = { "cat_" + it.id }) { customer ->
                CustomerCardItem(
                    customer = customer,
                    langkah = langkahValueOf(customer),
                    onClick = {
                        repository.selectCustomerView(customer)
                        onCustomerClick(customer.id)
                    }
                )
            }

            if (filteredCustomers.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 60.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SearchOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Belum ada pelanggan kategori ini.",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CategorySummaryStat(
    label: String,
    value: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, accentColor.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            ),
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = accentColor,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            ),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
@androidx.compose.runtime.ReadOnlyComposable
private fun categoryAccentColor(category: String): Color = when (category.lowercase()) {
    "korektif" -> bmaxCategoryColor("Korektif")
    "irisan" -> bmaxCategoryColor("Irisan")
    else -> bmaxCategoryColor("Preventif")
}
