package com.example.ui.screens.dashboard

import com.example.util.TagihanCalculator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.data.local.entity.CustomerEntity
import com.example.data.repository.DashboardOperationalStats
import com.example.data.repository.SupabaseRepository
import com.example.ui.components.ElectricGlassCard
import com.example.ui.theme.*

/**
 * State kosong bersama untuk kasus widget dipakai tanpa repository. Dibuat sekali di tingkat file
 * supaya tidak ada StateFlow baru pada setiap recomposition.
 */
private val noRbmCodesState = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())
private val noRbmBreakdownState =
    kotlinx.coroutines.flow.MutableStateFlow<Map<String, SupabaseRepository.RbmCategoryCounts>>(emptyMap())

/**
 * Deterministic helper to get RBM Zone from customer
 */
fun getCustomerRbm(customer: CustomerEntity): String =
    customer.rbm?.trim().takeUnless { it.isNullOrBlank() } ?: "RBM -"

/**
 * Kategori RBM mengikuti kolom `category` billing di database (PREVENTIF / KOREKTIF / IRISAN).
 *
 * Kategori adalah DATA, bukan hasil perhitungan tanggal: aplikasi tidak boleh "mengarang"
 * kategori KOREKTIF hanya karena sebuah tagihan sudah melewati tanggal jatuh tempo. Logika
 * berbasis tanggal yang lama itulah yang membuat dashboard menampilkan Korektif padahal
 * periode aktif tidak memiliki satu pun billing berkategori KOREKTIF.
 *
 * Bila kolom `category` kosong/asing, tagihan diperlakukan sebagai PREVENTIF (kategori default
 * master billing), bukan KOREKTIF.
 */
fun categorizeRbmBilling(customer: CustomerEntity): String =
    when (customer.category.trim().uppercase(java.util.Locale.ROOT)) {
        "KOREKTIF" -> "Korektif"
        "IRISAN" -> "Irisan"
        else -> "Preventif"
    }

/**
 * Summary Dashboard Widget & Expander Drill-Down Component for RBM (Report Business Management)
 * Visualizes the distribution of Preventif, Korektif, and Irisan tasks and allows interactive drill-down
 */
@Composable
fun RbmTaskDistributionWidget(
    customers: List<CustomerEntity>,
    kpi: DashboardOperationalStats? = null,
    repository: com.example.data.repository.BmaxRepository? = null,
    /** Buka daftar pelanggan sesuai RBM & kategori terpilih di drill-down (memori UI). */
    onOpenCustomersWithFilter: ((rbm: String, category: String) -> Unit)? = null,
    onNavigateToTasks: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    // Sumber nilai = pilihan RBM pengguna di drill-down (terbaca footer
    // "LIHAT SEMUA PELANGGAN"); default "Semua RBM".
    var selectedRbm by remember { mutableStateOf("Semua RBM") }

    // Daftar RBM diambil dari kolom `customers.rbm_code` milik scope user (dibaca dari database),
    // sehingga RBM tanpa pelanggan tidak pernah muncul dan tidak ada pencocokan prefix/tebakan.
    val dbRbmCodes by (repository?.scopeRbmCodes ?: noRbmCodesState).collectAsState()
    // Rincian kategori per RBM langsung dari baris billing periode aktif.
    val rbmBreakdownByCode by (repository?.rbmBreakdown ?: noRbmBreakdownState).collectAsState()

    val rbmList = remember(dbRbmCodes, customers) {
        val fromDb = dbRbmCodes.filter { it.isNotBlank() }
        val codes = if (fromDb.isNotEmpty()) {
            fromDb
        } else {
            customers.mapNotNull { it.rbm?.trim()?.takeIf(String::isNotBlank) }
        }
        listOf("Semua RBM") + codes.distinct().sorted()
    }

    val selectedRbmCounts = rbmBreakdownByCode[selectedRbm]
    var rbmKpi by remember { mutableStateOf<DashboardOperationalStats?>(null) }
    LaunchedEffect(selectedRbm, repository, selectedRbmCounts) {
        rbmKpi = when {
            selectedRbm == "Semua RBM" -> null
            // Angka per RBM dari rincian database yang sama dengan KPI periode: PREVENTIF,
            // KOREKTIF, dan IRISAN tiap RBM pasti konsisten dengan totalnya.
            selectedRbmCounts != null -> DashboardOperationalStats(
                totalCustomers = selectedRbmCounts.billingCount,
                totalAmount = selectedRbmCounts.totalAmount,
                preventifCount = selectedRbmCounts.preventiveCount,
                preventifAmount = selectedRbmCounts.preventiveAmount,
                korektifCount = selectedRbmCounts.correctiveCount,
                korektifAmount = selectedRbmCounts.correctiveAmount,
                irisanCount = selectedRbmCounts.intersectionCount,
                irisanAmount = selectedRbmCounts.intersectionAmount,
                periodBillingCount = selectedRbmCounts.billingCount
            )
            // Cadangan bila scope terlalu besar sehingga rincian baris tidak dibaca penuh.
            else -> repository?.fetchRbmKpi(selectedRbm)
        }
    }

    LaunchedEffect(rbmList) {
        if (selectedRbm !in rbmList) {
            selectedRbm = "Semua RBM"
        }
    }

    // Drill-Down Expander States
    var isExpanderOpen by remember { mutableStateOf(true) }
    var selectedCategoryFilter by remember { mutableStateOf("Semua") } // "Semua", "Preventif", "Korektif", "Irisan"
    var selectedStatusFilter by remember { mutableStateOf("Semua") } // "Semua", "Belum Lunas", "Lunas"
    var searchQuery by remember { mutableStateOf("") }
    var selectedSortOption by remember { mutableStateOf("Kategori") } // "Kategori", "Tagihan Tertinggi", "Tagihan Terendah", "Nama A-Z"
    var showSortMenu by remember { mutableStateOf(false) }

    // Dialog state for customer drill-down detail
    var selectedCustomerForDetail by remember { mutableStateOf<CustomerEntity?>(null) }

    // Filter customers according to selected RBM
    val scopedCustomers = remember(customers, selectedRbm) {
        if (selectedRbm == "Semua RBM") {
            customers
        } else {
            customers.filter { getCustomerRbm(it).equals(selectedRbm, ignoreCase = true) }
        }
    }

    // Distribute tasks across Preventif, Korektif, and Irisan
    val preventifList = remember(scopedCustomers) {
        scopedCustomers.filter { categorizeRbmBilling(it) == "Preventif" }
    }
    val korektifList = remember(scopedCustomers) {
        scopedCustomers.filter { categorizeRbmBilling(it) == "Korektif" }
    }
    val irisanList = remember(scopedCustomers) {
        scopedCustomers.filter { categorizeRbmBilling(it) == "Irisan" }
    }

    // -----------------------------------------------------------------
    // ATURAN TUGAS AKTIF: hanya UNPAID yang tampil sebagai tugas. PAID
    // adalah Lunas/histori dan tidak pernah masuk donut, legend, maupun
    // daftar penugasan. Filter "Lunas" di drill-down kini berarti mode
    // histori (membaca PAID) — default-nya tetap tugas aktif (UNPAID).
    // -----------------------------------------------------------------
    val unpaidScopedCustomers = remember(scopedCustomers) {
        scopedCustomers.filter { it.hasBilling && !it.isPaid }
    }
    val unpaidPreventifList = remember(unpaidScopedCustomers) { unpaidScopedCustomers.filter { categorizeRbmBilling(it) == "Preventif" } }
    val unpaidKorektifList = remember(unpaidScopedCustomers) { unpaidScopedCustomers.filter { categorizeRbmBilling(it) == "Korektif" } }
    val unpaidIrisanList = remember(unpaidScopedCustomers) { unpaidScopedCustomers.filter { categorizeRbmBilling(it) == "Irisan" } }

    // Angka yang DITAMPILKAN berasal dari KPI periode aktif di Supabase (scope biller + periode
    // aktif), sedangkan [scopedCustomers] hanya menyuplai daftar drill-down. Ini mencegah kategori
    // periode lama atau milik biller lain ikut terhitung pada kartu dashboard.
    // Jika RBM spesifik dipilih, kita mengambil KPI dari Supabase khusus untuk RBM tersebut.
    val activeKpi = if (selectedRbm == "Semua RBM") kpi else rbmKpi
    val useKpi = activeKpi != null

    // Angka tampilan = TUGAS AKTIF (UNPAID) dari KPI database. PAID tidak pernah dihitung
    // sebagai tugas; jumlah PAID per kategori hanya dipakai pada mode histori drill-down.
    val prevCount = if (useKpi) activeKpi!!.preventifCount.toInt() else unpaidPreventifList.size
    val korCount = if (useKpi) activeKpi!!.korektifCount.toInt() else unpaidKorektifList.size
    val irisanCount = if (useKpi) activeKpi!!.irisanCount.toInt() else unpaidIrisanList.size
    val totalCount = (prevCount + korCount + irisanCount).takeIf { it > 0 }
        ?: unpaidScopedCustomers.size.coerceAtLeast(1)

    val prevPercent = ((prevCount.toFloat() / totalCount.toFloat()) * 100f).coerceIn(0f, 100f)
    val korPercent = ((korCount.toFloat() / totalCount.toFloat()) * 100f).coerceIn(0f, 100f)
    val irisanPercent = ((irisanCount.toFloat() / totalCount.toFloat()) * 100f).coerceIn(0f, 100f)

    // Rupiah kategori = TOTAL TAGIHAN customer-facing (kalkulator terpusat), konsisten dgn invoice.
    val prevRupiah = if (useKpi) activeKpi!!.preventifAmount else unpaidPreventifList.sumOf { it.totalTagihan }
    val korRupiah = if (useKpi) activeKpi!!.korektifAmount else unpaidKorektifList.sumOf { it.totalTagihan }
    val irisanRupiah = if (useKpi) activeKpi!!.irisanAmount else unpaidIrisanList.sumOf { it.totalTagihan }
    val totalRupiah = prevRupiah + korRupiah + irisanRupiah


    // Animated Sweep angles for donut chart
    val animatedPrev by animateFloatAsState(targetValue = prevPercent, animationSpec = tween(700, easing = FastOutSlowInEasing), label = "prev")
    val animatedKor by animateFloatAsState(targetValue = korPercent, animationSpec = tween(700, easing = FastOutSlowInEasing), label = "kor")
    val animatedIrisan by animateFloatAsState(targetValue = irisanPercent, animationSpec = tween(700, easing = FastOutSlowInEasing), label = "irisan")

    // Filtered & Sorted Task List for Drill-Down
    // Default = TUGAS AKTIF (UNPAID). "Lunas" membuka mode HISTORI (PAID); keduanya tidak pernah
    // dicampur dalam satu daftar.
    val historyMode = selectedStatusFilter == "Lunas"
    val activePool = if (historyMode) scopedCustomers.filter { it.hasBilling && it.isPaid } else unpaidScopedCustomers
    val drillDownTasks = remember(activePool, selectedCategoryFilter, selectedStatusFilter, searchQuery, selectedSortOption) {
        var list = when (selectedCategoryFilter) {
            "Preventif" -> activePool.filter { categorizeRbmBilling(it) == "Preventif" }
            "Korektif" -> activePool.filter { categorizeRbmBilling(it) == "Korektif" }
            "Irisan" -> activePool.filter { categorizeRbmBilling(it) == "Irisan" }
            else -> activePool
        }

        // Apply Search Query
        if (searchQuery.isNotBlank()) {
            val q = searchQuery.trim().lowercase()
            list = list.filter {
                it.name.lowercase().contains(q) ||
                        it.id.contains(q) ||
                        it.meterNumber.contains(q) ||
                        it.address.lowercase().contains(q) ||
                        it.tariff.lowercase().contains(q)
            }
        }

        // Apply Sorting
        when (selectedSortOption) {
            "Tagihan Tertinggi" -> list.sortedByDescending { it.totalTagihan }
            "Tagihan Terendah" -> list.sortedBy { it.totalTagihan }
            "Nama A-Z" -> list.sortedBy { it.name.lowercase() }
            "ID Pelanggan" -> list.sortedBy { it.id }
            else -> {
                // Default: Sort by Category (Preventif -> Korektif -> Irisan) then bill amount desc
                list.sortedWith(
                    compareBy<CustomerEntity> {
                        when {
                            it.category.equals("Preventif", ignoreCase = true) -> 1
                            it.category.equals("Korektif", ignoreCase = true) -> 2
                            else -> 3
                        }
                    }.thenByDescending { it.totalTagihan }
                )
            }
        }
    }

    // Modal Customer Detail Dialog
    selectedCustomerForDetail?.let { cust ->
        CustomerDrillDownDetailDialog(
            customer = cust,
            onDismiss = { selectedCustomerForDetail = null }
        )
    }

    ElectricGlassCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag("rbm_task_distribution_widget"),
        borderColor = MaterialTheme.colorScheme.outline,
        brush = bmaxGlassCardBrush(),
        cornerRadius = 18.dp,
        contentPadding = 12.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // ==========================================
            // 1. WIDGET HEADER (RBM Title & Badge)
            // ==========================================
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
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primary)
                                )
                            )
                            .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Analytics,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(17.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "RBM (Report Business Management)",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.sp,
                                letterSpacing = 0.3.sp
                            )
                        )
                        Text(
                            text = "Distribusi & drill-down • hanya tugas UNPAID",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.secondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                // Expand/Collapse Header Button
                IconButton(
                    onClick = { isExpanderOpen = !isExpanderOpen },
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.13f))
                        .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.27f), CircleShape)
                        .testTag("btn_toggle_rbm_expander")
                ) {
                    val rotation by animateFloatAsState(
                        targetValue = if (isExpanderOpen) 180f else 0f,
                        animationSpec = tween(300),
                        label = "expanderChevron"
                    )
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = if (isExpanderOpen) "Tutup Drill-Down" else "Buka Drill-Down",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .size(18.dp)
                            .rotate(rotation)
                    )
                }
            }

            // ==========================================
            // 2. RBM CLUSTER PILL SELECTOR
            // ==========================================
            // Satu baris untuk seluruh pilihan RBM. Lebar dibagi rata; pada layar sempit font
            // dikecilkan agar kode RBM tetap utuh, bukan terpotong menjadi "SAAKK...".
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val compact = maxWidth < 320.dp
                val chipFontSize = when {
                    maxWidth < 270.dp -> 6.5.sp
                    compact -> 7.5.sp
                    else -> 8.5.sp
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    rbmList.forEach { rbm ->
                        val isSelected = selectedRbm == rbm
                        val bg by animateColorAsState(
                            targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                            label = "pill_bg"
                        )
                        val border = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
                        val textColor = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(bg)
                                .border(1.dp, border, RoundedCornerShape(8.dp))
                                .clickable { selectedRbm = rbm }
                                .padding(horizontal = if (compact) 1.dp else 2.dp, vertical = 3.dp)
                                .testTag("rbm_tab_${rbm.replace(" ", "_").lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (rbm == "Semua RBM") "Semua" else rbm,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = textColor,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = chipFontSize,
                                    letterSpacing = 0.sp
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)

            // ==========================================
            // 3. DONUT CHART & DISTRIBUTION METRICS
            // ==========================================
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // DONUT CHART CANVAS
                Box(
                    modifier = Modifier.size(100.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // Warna kategori dari token terpusat: PREVENTIF hijau muda, KOREKTIF kuning,
                    // IRISAN merah. Diambil di luar lambda Canvas karena bmaxCategoryColor()
                    // adalah fungsi @Composable.
                    val primaryColor = bmaxCategoryColor("Preventif")
                    val tertiaryColor = bmaxCategoryColor("Korektif")
                    val irisanColor = bmaxCategoryColor("Irisan")
                    val trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.13f)
                    Canvas(modifier = Modifier.size(96.dp)) {
                        val strokeWidth = 12.dp.toPx()
                        val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                        val topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f)
                        val primary = primaryColor
                        val tertiary = tertiaryColor

                        // Track Background
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeWidth)
                        )

                        var currentStartAngle = -90f

                        // 1. Preventif Arc (Electric Cyan / Sky Blue)
                        val prevSweep = (animatedPrev / 100f) * 360f
                        if (prevSweep > 0f) {
                            drawArc(
                                brush = Brush.sweepGradient(
                                    listOf(primary, primary)
                                ),
                                startAngle = currentStartAngle,
                                sweepAngle = prevSweep.coerceAtLeast(3f),
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                            )
                            currentStartAngle += prevSweep
                        }

                        // 2. Korektif Arc (Amber / Orange)
                        val korSweep = (animatedKor / 100f) * 360f
                        if (korSweep > 0f) {
                            drawArc(
                                brush = Brush.sweepGradient(
                                    listOf(tertiary, tertiary)
                                ),
                                startAngle = currentStartAngle,
                                sweepAngle = korSweep.coerceAtLeast(3f),
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                            )
                            currentStartAngle += korSweep
                        }

                        // 3. Irisan Arc (Purple / Violet)
                        val irisanSweep = (animatedIrisan / 100f) * 360f
                        if (irisanSweep > 0f) {
                            drawArc(
                                brush = Brush.sweepGradient(
                                    listOf(irisanColor, irisanColor)
                                ),
                                startAngle = currentStartAngle,
                                sweepAngle = irisanSweep.coerceAtLeast(3f),
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                            )
                        }
                    }

                    // Center Metrics
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "$totalCount",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 16.sp
                            )
                        )
                        Text(
                            text = "Tasks",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.secondary,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                // DISTRIBUTION SUMMARY ROWS (Clickable to filter drill-down)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Preventif Item
                    RbmDistributionLegendItem(
                        label = "Preventif",
                        color = bmaxCategoryColor("Preventif"),
                        count = prevCount,
                        percent = prevPercent.toInt(),
                        isSelected = selectedCategoryFilter == "Preventif",
                        onClick = {
                            selectedCategoryFilter = if (selectedCategoryFilter == "Preventif") "Semua" else "Preventif"
                            isExpanderOpen = true
                        }
                    )

                    // Korektif Item
                    RbmDistributionLegendItem(
                        label = "Korektif",
                        color = bmaxCategoryColor("Korektif"),
                        count = korCount,
                        percent = korPercent.toInt(),
                        isSelected = selectedCategoryFilter == "Korektif",
                        onClick = {
                            selectedCategoryFilter = if (selectedCategoryFilter == "Korektif") "Semua" else "Korektif"
                            isExpanderOpen = true
                        }
                    )

                    // Irisan Item
                    RbmDistributionLegendItem(
                        label = "Irisan",
                        color = bmaxCategoryColor("Irisan"),
                        count = irisanCount,
                        percent = irisanPercent.toInt(),
                        isSelected = selectedCategoryFilter == "Irisan",
                        onClick = {
                            selectedCategoryFilter = if (selectedCategoryFilter == "Irisan") "Semua" else "Irisan"
                            isExpanderOpen = true
                        }
                    )
                }
            }

            // ==========================================
            // 4. STACKED GLOWING PROPORTIONAL BAR
            // ==========================================
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Proporsi Tugas Lapangan",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    )
                    Text(
                        text = "Total Rp %,d".format(totalRupiah).replace(',', '.'),
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (prevPercent > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .weight(prevPercent.coerceAtLeast(1f))
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(bmaxCategoryColor("Preventif"), bmaxCategoryColor("Preventif"))
                                        )
                                    )
                            )
                        }
                        if (korPercent > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .weight(korPercent.coerceAtLeast(1f))
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(bmaxCategoryColor("Korektif"), bmaxCategoryColor("Korektif"))
                                        )
                                    )
                            )
                        }
                        if (irisanPercent > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .weight(irisanPercent.coerceAtLeast(1f))
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(bmaxCategoryColor("Irisan"), bmaxCategoryColor("Irisan"))
                                        )
                                    )
                            )
                        }
                    }
                }
            }

            // ==========================================
            // 5. THREE INTERACTIVE CATEGORY FILTER CARDS
            // ==========================================
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                maxItemsInEachRow = 3
            ) {
                // Preventif Mini Card
                RbmCategoryDetailCard(
                    modifier = Modifier.weight(1f),
                    title = "Preventif",
                    count = prevCount,
accentColor = bmaxCategoryColor("Preventif"),
                    bgColor = bmaxCategoryColor("Preventif").copy(alpha = 0.2f),
                    isSelected = selectedCategoryFilter == "Preventif",
                    onClick = {
                        selectedCategoryFilter = if (selectedCategoryFilter == "Preventif") "Semua" else "Preventif"
                        isExpanderOpen = true
                    }
                )

                // Korektif Mini Card
                RbmCategoryDetailCard(
                    modifier = Modifier.weight(1f),
                    title = "Korektif",
                    count = korCount,
accentColor = bmaxCategoryColor("Korektif"),
                    bgColor = bmaxCategoryColor("Korektif").copy(alpha = 0.2f),
                    isSelected = selectedCategoryFilter == "Korektif",
                    onClick = {
                        selectedCategoryFilter = if (selectedCategoryFilter == "Korektif") "Semua" else "Korektif"
                        isExpanderOpen = true
                    }
                )

                // Irisan Mini Card
                RbmCategoryDetailCard(
                    modifier = Modifier.weight(1f),
                    title = "Irisan",
                    count = irisanCount,
accentColor = bmaxCategoryColor("Irisan"),
                    bgColor = bmaxCategoryColor("Irisan").copy(alpha = 0.2f),
                    isSelected = selectedCategoryFilter == "Irisan",
                    onClick = {
                        selectedCategoryFilter = if (selectedCategoryFilter == "Irisan") "Semua" else "Irisan"
                        isExpanderOpen = true
                    }
                )
            }

            // ==========================================
            // 6. DRILL-DOWN EXPANDER TOGGLE BAR
            // ==========================================
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bmaxTokens().surfaceVariant)
                    .border(1.dp, if (isExpanderOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), RoundedCornerShape(10.dp))
                    .clickable { isExpanderOpen = !isExpanderOpen }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("btn_expand_rbm_drill_down"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isExpanderOpen) Icons.Default.ViewList else Icons.Default.AssignmentTurnedIn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isExpanderOpen) "Detail Penugasan ($selectedRbm • ${if (useKpi) totalCount else drillDownTasks.size} Tugas)" else "Buka Drill-Down Rincian Tugas ($selectedRbm)",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp
                        )
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                Row(
                    modifier = Modifier.wrapContentWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isExpanderOpen) "Tutup" else "Drill-Down",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        )
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = if (isExpanderOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }

            // ==========================================
            // 7. EXPANDABLE DRILL-DOWN TASK LIST COMPONENT
            // ==========================================
            AnimatedVisibility(
                visible = isExpanderOpen,
                enter = expandVertically(animationSpec = tween(350)) + fadeIn(),
                exit = shrinkVertically(animationSpec = tween(250)) + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Filter Tabs: Semua, Preventif, Korektif, Irisan — satu baris, lebar rata.
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val compact = maxWidth < 310.dp
                        val tabFontSize = if (compact) 7.5.sp else 8.5.sp
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val categoryTabs = listOf(
                                CategoryTabItem("Semua", "Semua ($totalCount)", MaterialTheme.colorScheme.primary),
                                CategoryTabItem("Preventif", "Preventif ($prevCount)", bmaxCategoryColor("Preventif")),
                                CategoryTabItem("Korektif", "Korektif ($korCount)", bmaxCategoryColor("Korektif")),
                                CategoryTabItem("Irisan", "Irisan ($irisanCount)", bmaxCategoryColor("Irisan"))
                            )

                            categoryTabs.forEach { tab ->
                                val isSelected = selectedCategoryFilter == tab.key
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 30.dp)
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                                        .border(
                                            width = 1.dp,
                                            color = if (isSelected) tab.color else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f),
                                            shape = RoundedCornerShape(7.dp)
                                        )
                                        .clickable { selectedCategoryFilter = tab.key }
                                        .padding(horizontal = if (compact) 1.dp else 2.dp, vertical = 4.dp)
                                        .testTag("filter_tab_${tab.key.lowercase()}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = tab.label,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = if (isSelected) tab.color else MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            fontSize = tabFontSize,
                                            letterSpacing = 0.sp
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    // Search and Sort Filter Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Search Bar
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("rbm_search_input"),
                            placeholder = {
                                Text(
                                    text = "Cari IDPEL, Nama, Tarif, Alamat...",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 10.sp
                                    )
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(
                                        onClick = { searchQuery = "" },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Hapus",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            shape = RoundedCornerShape(8.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                                focusedBorderColor = MaterialTheme.colorScheme.secondary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                            ),
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp)
                        )

                        // Status Filter Toggle (Semua / Belum Lunas / Lunas)
                        Box {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(bmaxTokens().surfaceVariant)
                                    .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.27f), RoundedCornerShape(8.dp))
                                    .clickable { showSortMenu = !showSortMenu }
                                    .padding(horizontal = 8.dp, vertical = 10.dp)
                                    .testTag("btn_rbm_sort_menu"),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Sort,
                                        contentDescription = "Urutkan",
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = selectedSortOption.take(8),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 9.sp
                                        )
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false },
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.surface)
                                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                            ) {
                                val sortOptions = listOf("Kategori", "Tagihan Tertinggi", "Tagihan Terendah", "Nama A-Z", "ID Pelanggan")
                                sortOptions.forEach { opt ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = opt,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    color = if (selectedSortOption == opt) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                                                    fontWeight = if (selectedSortOption == opt) FontWeight.Bold else FontWeight.Normal,
                                                    fontSize = 12.sp
                                                )
                                            )
                                        },
                                        onClick = {
                                            selectedSortOption = opt
                                            showSortMenu = false
                                        },
                                        leadingIcon = {
                                            if (selectedSortOption == opt) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.secondary,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Status Pill Filter Row (Semua, Belum Lunas, Lunas)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("Semua", "Belum Lunas", "Lunas").forEach { status ->
                            val isSel = selectedStatusFilter == status
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 32.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
                                    .border(
                                        1.dp,
                                        if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(6.dp)
                                    )
                                    .clickable { selectedStatusFilter = status }
                                    .padding(vertical = 3.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = status,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                        fontSize = 9.sp
                                    )
                                )
                            }
                        }
                    }

                    // Summary Stats Strip for Drill-Down
                    // Nominal strip = jumlah TOTAL TAGIHAN kartu yang benar-benar tampil
                    // (kalkulator terpusat), sehingga strip dan kartu tidak pernah beda rumus
                    // saat filter/search mengubah isi daftar.
                    val currentListRupiah = drillDownTasks.sumOf { it.totalTagihan }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.1f))
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (historyMode) "${drillDownTasks.size} Lunas (PAID)"
                                   else "${drillDownTasks.size} Tugas Aktif",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Rp %,d • ${if (historyMode) "PAID" else "UNPAID"}".format(currentListRupiah).replace(',', '.'),
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 9.5.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Individual Task Cards
                    if (drillDownTasks.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Default.SearchOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(36.dp)
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Tidak ada penugasan yang sesuai filter",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp
                                    )
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                TextButton(
                                    onClick = {
                                        selectedCategoryFilter = "Semua"
                                        selectedStatusFilter = "Semua"
                                        searchQuery = ""
                                    }
                                ) {
                                    Text(
                                        text = "Reset Filter",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = MaterialTheme.colorScheme.secondary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                }
                            }
                        }
                    } else {
                        // Tampilkan 20 kartu ringkas; sisanya dibuka lewat daftar pelanggan.
                        val displayTasks = drillDownTasks.take(20)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            displayTasks.forEach { customer ->
                                val taskCategory = when {
                                    customer.category.equals("Preventif", ignoreCase = true) -> "Preventif"
                                    customer.category.equals("Korektif", ignoreCase = true) -> "Korektif"
                                    else -> "Irisan"
                                }

                                RbmIndividualTaskCard(
                                    customer = customer,
                                    category = taskCategory,
                                    onViewDetail = { selectedCustomerForDetail = customer },
                                    onCopyIdpel = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val clip = ClipData.newPlainText("ID Pelanggan", customer.id)
                                        clipboard.setPrimaryClip(clip)
                                        Toast.makeText(context, "ID Pelanggan ${customer.id} disalin", Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }

                            if (drillDownTasks.size > 20) {
                                // Jalan pintas: daftar PELANGGAN sesuai RBM & kategori terpilih
                                // (menggantikan arahan ke layanan monitoring).
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f))
                                        .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f), RoundedCornerShape(10.dp))
                                        .clickable {
                                            onOpenCustomersWithFilter?.invoke(selectedRbm, selectedCategoryFilter)
                                        }
                                        .padding(vertical = 8.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Lihat ${drillDownTasks.size - 20} Pelanggan Lainnya sesuai RBM & Kategori",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = MaterialTheme.colorScheme.secondary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp
                                        )
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Individual Task Card for Drill-Down List
 */
@Composable
private fun RbmIndividualTaskCard(
    customer: CustomerEntity,
    category: String,
    onViewDetail: () -> Unit,
    onCopyIdpel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val categoryColor = when (category) {
        "Preventif" -> bmaxCategoryColor("Preventif")
        "Korektif" -> bmaxCategoryColor("Korektif")
        else -> bmaxCategoryColor("Irisan")
    }

    val categoryBg = when (category) {
        "Preventif" -> bmaxCategoryColor("Preventif").copy(alpha = 0.13f)
        "Korektif" -> bmaxCategoryColor("Korektif").copy(alpha = 0.13f)
        else -> bmaxCategoryColor("Irisan").copy(alpha = 0.13f)
    }
    val categoryTextColor = bmaxCategoryTextColor(category)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .border(1.dp, categoryColor.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
            .clickable(onClick = onViewDetail)
            .padding(horizontal = 8.dp, vertical = 7.dp)
            .testTag("task_item_${customer.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
        ) {
            // Content Column
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                // Top Row: Category Badge, RBM Tag & Status
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Category Chip
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(categoryBg)
                                .border(1.dp, categoryColor.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.5.dp)
                        ) {
                            Text(
                                text = category.uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = categoryTextColor,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 8.sp
                                )
                            )
                        }

                        // RBM Tag
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                                .padding(horizontal = 4.dp, vertical = 1.5.dp)
                        ) {
                            Text(
                                text = getCustomerRbm(customer),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 8.sp
                                )
                            )
                        }
                    }

                    // Status Chip (LUNAS / BELUM LUNAS)
                    if (customer.isPaid) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(bmaxTokens().success.copy(alpha = 0.13f))
                                .border(1.dp, bmaxTokens().success.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.5.dp)
                        ) {
                            Text(
                                text = "LUNAS",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = bmaxTokens().success,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 7.5.sp
                                )
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(bmaxTokens().danger.copy(alpha = 0.13f))
                                .border(1.dp, bmaxTokens().danger.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.5.dp)
                        ) {
                            Text(
                                text = "BELUM BAYAR",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    // Warna teks status merah (bukan errorContainer): terbaca
                                    // di semua tema (DARK/LIGHT/OUTDOOR) di atas pill merah muda.
                                    color = bmaxTokens().danger,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 7.5.sp
                                )
                            )
                        }
                    }
                }

                // Customer Name & Tariff
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = customer.name,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    Text(
                        text = "${customer.tariff}/${customer.power}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 9.sp
                        )
                    )
                }

                // IDPEL & Meter Number Row with Copy
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .heightIn(min = 22.dp)
                            .weight(1f)
                            .clickable(onClick = onCopyIdpel)
                    ) {
                        Text(
                            text = "IDPEL: ${customer.id}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 9.sp
                            )
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = "Salin IDPEL",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(10.dp)
                        )
                    }

                    if (customer.meterNumber.isNotBlank()) {
                        Text(
                            text = "Meter: ${customer.meterNumber}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 8.5.sp
                            )
                        )
                    }
                }

                // Address Snippet (disembunyikan bila data alamat kosong)
                if (customer.address.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.LocationOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(10.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = customer.address,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 9.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Bottom Row: Tagihan & Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Tagihan",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 8.5.sp
                            )
                        )
                        Text(
                            // Nominal customer-facing = kalkulator terpusat (satu sumber kebenaran).
                            text = TagihanCalculator.formatRupiahTagihan(customer.totalTagihan),
                            style = MaterialTheme.typography.labelLarge.copy(
                                color = if (customer.isPaid) bmaxTokens().success else bmaxTokens().warning,
                                fontWeight = FontWeight.Black,
                                fontSize = 12.sp
                            )
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // Detail Button
                        Box(
                            modifier = Modifier
                                .heightIn(min = 30.dp)
                                .widthIn(min = 46.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                                .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.27f), RoundedCornerShape(6.dp))
                                .clickable(onClick = onViewDetail)
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Detail",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 9.sp
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Modal Dialog for Detailed Customer Drill-Down
 */
@Composable
private fun CustomerDrillDownDetailDialog(
    customer: CustomerEntity,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val category = when {
        customer.category.equals("Preventif", ignoreCase = true) -> "Preventif"
        customer.category.equals("Korektif", ignoreCase = true) -> "Korektif"
        else -> "Irisan"
    }

    val categoryColor = when (category) {
        "Preventif" -> bmaxCategoryColor("Preventif")
        "Korektif" -> bmaxCategoryColor("Korektif")
        else -> bmaxCategoryColor("Irisan")
    }

    Dialog(onDismissRequest = onDismiss) {
        ElectricGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .testTag("dialog_customer_drilldown_detail"),
            borderColor = categoryColor.copy(alpha = 0.8f),
            brush = bmaxGlassCardBrush(),
            cornerRadius = 20.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(categoryColor.copy(alpha = 0.2f))
                                .border(1.dp, categoryColor, RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = null,
                                tint = categoryColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Detail Penugasan $category",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 14.sp
                                )
                            )
                            Text(
                                text = getCustomerRbm(customer),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 10.sp
                                )
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Tutup",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)

                // Info Rows
                DetailKeyValueRow("Nama Pelanggan", customer.name)
                DetailKeyValueRow("ID Pelanggan (IDPEL)", customer.id)
                DetailKeyValueRow("Nomor Meter", customer.meterNumber)
                DetailKeyValueRow("Tarif / Daya", "${customer.tariff} / ${customer.power}")
                DetailKeyValueRow("Kelompok Pelanggan", customer.customerGroup)
                DetailKeyValueRow("Alamat Lengkap", customer.address)
                // Periode dari backend/provider, utuh untuk IRISAN (mis. 202610 → SEP26/OKT26).
                DetailKeyValueRow("Periode Rekening", com.example.ui.screens.payment.InvoiceRenderer.displayPeriodForReceipt(customer.billPeriod, customer.category, customer.periodMonths))
                DetailKeyValueRow("Batas Jatuh Tempo", customer.dueDate)
                DetailKeyValueRow("Status Pembayaran", if (customer.isPaid) "Lunas" else "Belum Lunas", isHighlight = true, highlightColor = if (customer.isPaid) bmaxTokens().success else MaterialTheme.colorScheme.error)
                // RINCIAN TAGIHAN (spec §5/§10): RP TAG PLN + ADMIN BANK + DENDA = TOTAL BAYAR.
                // IRISAN memakai jumlah ketiganya; nominal tidak pernah dikarang Android.
                DetailKeyValueRow("RP TAG PLN", TagihanCalculator.formatRupiahTagihan(customer.billAmount))
                DetailKeyValueRow("ADMIN BANK", TagihanCalculator.formatRupiahTagihan(customer.adminBankAmount))
                DetailKeyValueRow("DENDA", TagihanCalculator.formatRupiahTagihan(customer.penaltyAmount))
                DetailKeyValueRow("TOTAL BAYAR", TagihanCalculator.formatRupiahTagihan(customer.totalTagihan), isHighlight = true, highlightColor = bmaxTokens().warning)

                Spacer(modifier = Modifier.height(4.dp))

                // Action Buttons (WhatsApp & Close)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            try {
                                val cleanPhone = (customer.phone ?: "").replace("+", "").replace(" ", "").replace("-", "")
                                val formattedPhone = if (cleanPhone.startsWith("0")) "62" + cleanPhone.substring(1) else cleanPhone
                                val msg = com.example.ui.screens.payment.InvoiceShareText.billingNotice(
                                    customerName = customer.name,
                                    idpel = customer.id,
                                    periodLabel = com.example.ui.screens.payment.InvoiceRenderer.displayPeriodForReceipt(customer.billPeriod, customer.category, customer.periodMonths),
                                    totalTagihan = customer.totalTagihan
                                )
                                val uri = Uri.parse("https://api.whatsapp.com/send?phone=$formattedPhone&text=${Uri.encode(msg)}")
                                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                }
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                Toast.makeText(context, "Tidak dapat membuka WhatsApp", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Chat,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "WhatsApp",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp
                            )
                        )
                    }

                    Button(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Text(
                            text = "Tutup",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailKeyValueRow(
    label: String,
    value: String,
    isHighlight: Boolean = false,
    highlightColor: Color = Color.Unspecified
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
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
                color = if (isHighlight) {
                     if (highlightColor == Color.Unspecified) MaterialTheme.colorScheme.onSurface else highlightColor
                } else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (isHighlight) FontWeight.Bold else FontWeight.Medium,
                fontSize = if (isHighlight) 12.sp else 11.sp
            ),
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private data class CategoryTabItem(
    val key: String,
    val label: String,
    val color: Color
)

@Composable
private fun RbmDistributionLegendItem(
    label: String,
    color: Color,
    count: Int,
    percent: Int,
    isSelected: Boolean = false,
    onClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 34.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (isSelected) color.copy(alpha = 0.15f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = if (isSelected) bmaxCategoryTextColor(label) else MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
            )
        }

        Text(
            text = "$count tugas ($percent%)",
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp
            )
        )
    }
}

@Composable
private fun RbmCategoryDetailCard(
    modifier: Modifier = Modifier,
    title: String,
    count: Int,
    accentColor: Color,
    bgColor: Color,
    isSelected: Boolean = false,
    onClick: () -> Unit = {}
) {
    Box(
        modifier = modifier
            .heightIn(min = 34.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (isSelected) accentColor.copy(alpha = 0.25f) else bgColor)
            .border(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = if (isSelected) accentColor else accentColor.copy(alpha = 0.4f),
                shape = RoundedCornerShape(9.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp)
            .testTag("rbm_cat_card_${title.lowercase()}")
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
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = bmaxCategoryTextColor(title),
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp,
                        letterSpacing = 0.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(3.dp))
            Text(
                text = "$count",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 11.sp,
                    letterSpacing = 0.sp
                ),
                maxLines = 1
            )
        }
    }
}

