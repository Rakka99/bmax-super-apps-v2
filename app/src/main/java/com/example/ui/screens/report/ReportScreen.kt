package com.example.ui.screens.report

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.data.repository.BmaxRepository
import com.example.data.repository.ProfilePhotoStore
import com.example.data.network.BillingDailyTrendDto
import com.example.ui.components.ElectricGlassCard
import com.example.ui.theme.*
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

private fun formatRupiah(value: Double): String {
    val nf = NumberFormat.getNumberInstance(Locale("id", "ID"))
    nf.maximumFractionDigits = 0
    return "Rp ${nf.format(value)}"
}

private fun formatPercentage(value: Double): String {
    val prefix = if (value > 0) "+" else ""
    return "$prefix${String.format("%.1f", value)}%"
}

@Composable
fun ReportScreen(
    repository: BmaxRepository,
    onBackClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    
    val factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return BillingMonitoringViewModel(repository) as T
        }
    }
    val viewModel: BillingMonitoringViewModel = viewModel(factory = factory)
    val uiState by viewModel.uiState.collectAsState()

    // Background: stop polling 10s. Foreground kembali: refresh 1x lalu lanjut polling.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onScreenResumed()
                Lifecycle.Event.ON_PAUSE -> viewModel.onScreenPaused()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var selectedPointIndex by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                bmaxPageBackgroundBrush()
            )
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 96.dp)
            .testTag("report_monitoring_screen")
    ) {
        // ==========================================
        // 1. TOP BAR (Monitoring Header)
        // ==========================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onBackClick != null) {
                    IconButton(
                        onClick = { onBackClick() },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = "Monitoring & Tren Tagihan",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 19.sp
                    )
                )

                // Foto profil petugas — konsisten dengan avatar Dashboard/Pengaturan.
                Spacer(modifier = Modifier.width(10.dp))
                val monitorPhotoVersion = remember { ProfilePhotoStore.currentVersion(context) }
                val monitorPhotoBitmap = remember(monitorPhotoVersion) { ProfilePhotoStore.load(context) }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (monitorPhotoBitmap != null) {
                        Image(
                            bitmap = monitorPhotoBitmap.asImageBitmap(),
                            contentDescription = "Foto Profil",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.AccountCircle,
                            contentDescription = "Profil Petugas",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // Live Telemetry Stream Indicator Pill
            Column(horizontalAlignment = Alignment.End) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(100.dp))
                        .background(
                            when (uiState.syncState) {
                                com.example.data.repository.SyncState.LIVE -> bmaxTokens().infoContainer
                                com.example.data.repository.SyncState.SYNCING -> bmaxTokens().warningContainer
                                com.example.data.repository.SyncState.OFFLINE -> bmaxTokens().dangerContainer
                            }
                        )
                        .border(
                            1.dp,
                            when (uiState.syncState) {
                                com.example.data.repository.SyncState.LIVE -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)
                                com.example.data.repository.SyncState.SYNCING -> bmaxTokens().warning.copy(alpha = 0.45f)
                                com.example.data.repository.SyncState.OFFLINE -> bmaxTokens().danger.copy(alpha = 0.45f)
                            },
                            RoundedCornerShape(100.dp)
                        )
                        .clickable { viewModel.refresh() }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when (uiState.syncState) {
                                    com.example.data.repository.SyncState.LIVE -> MaterialTheme.colorScheme.secondary
                                    com.example.data.repository.SyncState.SYNCING -> MaterialTheme.colorScheme.tertiary
                                    com.example.data.repository.SyncState.OFFLINE -> MaterialTheme.colorScheme.error
                                }
                            )
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when (uiState.syncState) {
                            com.example.data.repository.SyncState.LIVE -> "LIVE"
                            com.example.data.repository.SyncState.SYNCING -> "SYNCING"
                            com.example.data.repository.SyncState.OFFLINE -> "OFFLINE"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = when (uiState.syncState) {
                                com.example.data.repository.SyncState.LIVE -> MaterialTheme.colorScheme.secondary
                                com.example.data.repository.SyncState.SYNCING -> MaterialTheme.colorScheme.tertiary
                                com.example.data.repository.SyncState.OFFLINE -> MaterialTheme.colorScheme.errorContainer
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            letterSpacing = 0.5.sp
                        )
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Terakhir: ${uiState.lastMonitoringRefreshTime}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp
                    )
                )
            }
        }
        
        if (uiState.isOffline && uiState.error != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.5f))
                    .padding(8.dp)
            ) {
                Text(
                    text = "Mode Offline: ${uiState.error}",
                    color = MaterialTheme.colorScheme.errorContainer,
                    fontSize = 12.sp
                )
            }
        }

        // ==========================================
        // 2. TIME RANGE CHIPS SELECTOR
        // ==========================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            BillingMonitoringTimeRange.values().forEach { range ->
                val isSelected = uiState.timeRange == range
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant)
                        .border(
                            1.dp,
                            if (isSelected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                            RoundedCornerShape(12.dp)
                        )
                        .clickable {
                            viewModel.setTimeRange(range)
                            selectedPointIndex = null
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = range.displayName,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        
        // ==========================================
        // WIDGET TOTAL TAGIHAN & PELANGGAN
        // ==========================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SummaryMetricCard(
                title = "Total Tagihan",
                // ERROR != ZERO: saat error dan belum ada data valid, tampilkan "-"
                // (bukan "Rp 0" yang bisa dibaca sebagai data nol dari database).
                // "Memuat..." hanya untuk pemuatan pertama. Rentang yang benar-benar kosong tetap
                // menampilkan Rp 0 (hasil query sukses), bukan "Memuat..." yang berkepanjangan.
                value = when {
                    uiState.isLoading && uiState.lastMonitoringRefreshTime == "-" -> "Memuat..."
                    uiState.error != null && uiState.summary.currentTotal == 0.0 -> "-"
                    else -> formatRupiah(uiState.summary.currentTotal)
                },
                percentage = uiState.summary.percentage,
                icon = Icons.Default.MonetizationOn,
                glowColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            SummaryMetricCard(
                title = "Total Pelanggan",
                value = when {
                    uiState.isLoading && uiState.lastMonitoringRefreshTime == "-" -> "..."
                    uiState.error != null && uiState.summary.currentCustomers == 0L -> "-"
                    else -> "${uiState.summary.currentCustomers}"
                },
                percentage = uiState.summary.customerPercentage,
                icon = Icons.Default.People,
                glowColor = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.weight(1f)
            )
        }
        
        Spacer(modifier = Modifier.height(16.dp))

        // ==========================================
        // 3. INTERACTIVE NEON GLOWING LINE GRAPH CARD
        // ==========================================
        val trendPoints = uiState.trend
        val activePoint = selectedPointIndex?.let { trendPoints.getOrNull(it) } ?: trendPoints.lastOrNull()
        
        ElectricGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .testTag("report_chart_card"),
            borderColor = MaterialTheme.colorScheme.outline,
            brush = bmaxGlassCardBrush(),
            cornerRadius = 20.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header & Scrubber Telemetry Inspection Banner
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column {
                        Text(
                            text = "TREN TAGIHAN HARIAN",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                                fontSize = 11.sp
                            )
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        if (activePoint != null) {
                            Text(
                                text = formatRupiah(activePoint.totalAmount),
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontWeight = FontWeight.Black,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 20.sp,
                                    letterSpacing = (-0.5).sp
                                )
                            )
                            Text(
                                text = "${activePoint.customerCount} Pelanggan",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = 12.sp
                                )
                            )
                        } else {
                            Text(
                                text = "Data Kosong",
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontWeight = FontWeight.Black,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 20.sp
                                )
                            )
                        }
                    }

                    // Interactive Point HUD Tooltip Display
                    if (activePoint != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f))
                                .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = activePoint.dateVal,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = MaterialTheme.colorScheme.secondary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp
                                    )
                                )
                                Text(
                                    text = "Paid: ${formatRupiah(activePoint.paidAmount)}",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.secondary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp
                                    )
                                )
                                Text(
                                    text = "Unpaid: ${formatRupiah(activePoint.unpaidAmount)}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = MaterialTheme.colorScheme.error,
                                        fontSize = 10.sp
                                    )
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Interactive Cyan Neon Glowing Chart Indicator Canvas
                InteractiveTrendChart(
                    points = trendPoints,
                    selectedIndex = selectedPointIndex,
                    onSelectIndex = { selectedPointIndex = it },
                    isLiveStreaming = uiState.isLiveStreaming,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Timeline X-Axis Labels
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    trendPoints.forEachIndexed { index, pt ->
                        if (index == 0 || index == trendPoints.size / 2 || index == trendPoints.size - 1) {
                            val dtLabel = pt.dateVal.takeLast(5)
                            Text(
                                text = dtLabel,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = if (activePoint?.dateVal == pt.dateVal) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = if (activePoint?.dateVal == pt.dateVal) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 10.sp
                                )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "💡 Sentuh dan geser kurva grafik untuk inspeksi detail.",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )
                )
            }
        }
        
        Spacer(modifier = Modifier.height(24.dp))

        // ==========================================
        // 4. TREND TAGIHAN PER KATEGORI
        // ==========================================
        Text(
            text = "TREND TAGIHAN PER KATEGORI",
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 1.sp,
                fontSize = 13.sp
            ),
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp)
        )

        Spacer(modifier = Modifier.height(8.dp))

        ElectricGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            borderColor = MaterialTheme.colorScheme.outline,
            brush = bmaxGlassCardBrush(),
            cornerRadius = 20.dp
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 1. Preventif (Hijau)
                CategoryMetricRow(
                    label = "Preventif (Lancar)",
                    amount = uiState.summary.currentPreventive,
                    percentage = uiState.summary.preventivePercentage,
                    customerCount = uiState.summary.currentPreventiveCustomers,
                    iconGradient = listOf(bmaxCategoryColor("Preventif"), bmaxCategoryColor("Preventif"))
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)

                // 2. Korektif (Kuning)
                CategoryMetricRow(
                    label = "Korektif (Tunggakan/P2TL)",
                    amount = uiState.summary.currentCorrective,
                    percentage = uiState.summary.correctivePercentage,
                    customerCount = uiState.summary.currentCorrectiveCustomers,
                    iconGradient = listOf(bmaxCategoryColor("Korektif"), bmaxCategoryColor("Korektif"))
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)

                // 3. Irisan (Merah)
                CategoryMetricRow(
                    label = "Irisan (Kritis)",
                    amount = uiState.summary.currentIntersection,
                    percentage = uiState.summary.intersectionPercentage,
                    customerCount = uiState.summary.currentIntersectionCustomers,
                    iconGradient = listOf(bmaxCategoryColor("Irisan"), bmaxCategoryColor("Irisan"))
                )
            }
        }
    }
}

/**
 * Metric Card Component for Summary Metrics (Total Tagihan & Pelanggan)
 */
@Composable
private fun SummaryMetricCard(
    title: String,
    value: String,
    percentage: Double,
    icon: ImageVector,
    glowColor: Color,
    modifier: Modifier = Modifier
) {
    val isUp = percentage > 0
    val isDown = percentage < 0
    val trendColor = if (isUp) MaterialTheme.colorScheme.secondary else if (isDown) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    
    ElectricGlassCard(
        modifier = modifier,
        borderColor = glowColor.copy(alpha = 0.35f),
        cornerRadius = 16.dp,
        brush = bmaxGlassCardBrush()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(glowColor.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = glowColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp
                )
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isUp || isDown) {
                    Icon(
                        imageVector = if (isUp) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
                        contentDescription = null,
                        tint = trendColor,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = "${formatPercentage(percentage)} vs sebelumnya",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = trendColor,
                        fontSize = 10.sp
                    )
                )
            }
        }
    }
}

/**
 * Metric row in Kategori card
 */
@Composable
private fun CategoryMetricRow(
    label: String,
    amount: Double,
    percentage: Double,
    customerCount: Long,
    iconGradient: List<Color>
) {
    val isUp = percentage > 0
    val isDown = percentage < 0
    val trendColor = if (isUp) MaterialTheme.colorScheme.secondary else if (isDown) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(iconGradient)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Circle,
                    contentDescription = label,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(12.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp
                    )
                )
                Text(
                    text = "$customerCount Pelanggan",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = formatRupiah(amount),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp
                )
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isUp || isDown) {
                    Icon(
                        imageVector = if (isUp) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
                        contentDescription = null,
                        tint = trendColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = formatPercentage(percentage),
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = trendColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }
    }
}

/**
 * Interactive High-Tech Cyan Neon Glowing Line Chart with real-time gesture scrubber
 */
@Composable
private fun InteractiveTrendChart(
    points: List<BillingDailyTrendDto>,
    selectedIndex: Int?,
    onSelectIndex: (Int) -> Unit,
    isLiveStreaming: Boolean,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "live_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    val secondaryColor = MaterialTheme.colorScheme.secondary
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val primaryColor = MaterialTheme.colorScheme.primary

    // Chart colours come from semantic tokens so the chart re-themes with the
    // app (DARK / LIGHT / OUTDOOR) without any screen-level colour literals.
    val chartTokens = bmaxTokens()
    val cGrid = chartTokens.chartGrid
    val cTransparent = chartTokens.chartSecondary.copy(alpha = 0f)
    val cFillTop = chartTokens.chartSecondary.copy(alpha = 0.22f)
    val cFillMid = chartTokens.chartSecondary.copy(alpha = 0.08f)
    val cGlowMid = chartTokens.chartSecondary.copy(alpha = 0.53f)
    val cCoreHighlight = chartTokens.textPrimary
    val cCursorGlow = chartTokens.chartSecondary.copy(alpha = 0.60f)

    Canvas(
        modifier = modifier
            .pointerInput(points) {
                detectDragGestures(
                    onDragStart = { offset ->
                        val idx = calculateNearestPointIndex(offset.x, size.width.toFloat(), points.size)
                        onSelectIndex(idx)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val idx = calculateNearestPointIndex(change.position.x, size.width.toFloat(), points.size)
                        onSelectIndex(idx)
                    }
                )
            }
            .pointerInput(points) {
                detectTapGestures { offset ->
                    val idx = calculateNearestPointIndex(offset.x, size.width.toFloat(), points.size)
                    onSelectIndex(idx)
                }
            }
    ) {
        val w = size.width
        val h = size.height

        if (points.isEmpty()) return@Canvas

        val maxVal = (points.maxOfOrNull { it.totalAmount } ?: 1.0)
        val minVal = ((points.minOfOrNull { it.totalAmount } ?: 0.0) * 0.7)
        val valRange = (maxVal - minVal).coerceAtLeast(1.0)

        val mappedOffsets = points.mapIndexed { index, pt ->
            val x = (index.toFloat() / (points.size - 1).coerceAtLeast(1)) * (w * 0.90f) + (w * 0.05f)
            val normalizedY = ((pt.totalAmount - minVal) / valRange).toFloat()
            val y = (h * 0.85f) - (normalizedY * (h * 0.65f))
            Offset(x, y)
        }

        // 1. Grid lines (horizontal subtle cyan lines)
        val gridLevels = 3
        for (i in 0..gridLevels) {
            val gy = (h * 0.20f) + ((h * 0.65f) / gridLevels) * i
            drawLine(
                color = cGrid,
                start = Offset(0f, gy),
                end = Offset(w, gy),
                strokeWidth = 1.dp.toPx()
            )
        }

        if (mappedOffsets.size > 1) {
            // 2. Construct smoothed curve path
            val path = Path().apply {
                moveTo(mappedOffsets[0].x, mappedOffsets[0].y)
                for (i in 0 until mappedOffsets.size - 1) {
                    val p0 = mappedOffsets[i]
                    val p1 = mappedOffsets[i + 1]
                    val cx = (p0.x + p1.x) / 2
                    cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                }
            }

            // 3. Vertical laser ray lines below nodes
            mappedOffsets.forEachIndexed { _, pt ->
                drawLine(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            secondaryColor.copy(alpha = 0.2f),
                            cTransparent
                        ),
                        startY = pt.y,
                        endY = h
                    ),
                    start = pt,
                    end = Offset(pt.x, h),
                    strokeWidth = 1.2.dp.toPx()
                )
            }

            // 4. Area gradient fill under neon curve
            val fillPath = Path().apply {
                addPath(path)
                lineTo(mappedOffsets.last().x, h)
                lineTo(mappedOffsets.first().x, h)
                close()
            }

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        cFillTop,
                        cFillMid,
                        Color.Transparent
                    ),
                    startY = 0f,
                    endY = h
                )
            )
            
            // 5. Outer Wide Neon Glow
            drawPath(
                path = path,
                color = secondaryColor.copy(alpha = 0.2f),
                style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
            )

            // 6. Mid Neon Glow Stroke
            drawPath(
                path = path,
                color = cGlowMid,
                style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round)
            )

            // 7. Sharp Core Line (Cyan to Electric Sky)
            drawPath(
                path = path,
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        primaryColor,
                        primaryColor,
                        cCoreHighlight
                    )
                ),
                style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        // 8. Glowing Data Nodes
        mappedOffsets.forEachIndexed { index, pt ->
            val isCurrentActive = (selectedIndex == index) || (selectedIndex == null && index == mappedOffsets.size - 1)

            // Halo glow
            drawCircle(
                color = if (isCurrentActive) secondaryColor.copy(alpha = 0.4f) else secondaryColor.copy(alpha = 0.2f),
                radius = if (isCurrentActive) 10.dp.toPx() else 6.dp.toPx(),
                center = pt
            )
            // Vibrant Cyan Dot
            drawCircle(
                color = secondaryColor,
                radius = if (isCurrentActive) 5.5.dp.toPx() else 3.8.dp.toPx(),
                center = pt
            )
            // White core
            drawCircle(
                color = onSurfaceColor,
                radius = if (isCurrentActive) 3.dp.toPx() else 2.dp.toPx(),
                center = pt
            )
        }

        // 9. Interactive Active Cursor Line & Halo Scanner
        val activeIndex = selectedIndex ?: (mappedOffsets.size - 1)
        if (activeIndex in mappedOffsets.indices) {
            val activePt = mappedOffsets[activeIndex]

            // Vertical glowing cursor guide line
            drawLine(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        cCursorGlow,
                        secondaryColor.copy(alpha = 0.2f),
                        Color.Transparent
                    ),
                    startY = 0f,
                    endY = h
                ),
                start = Offset(activePt.x, 0f),
                end = Offset(activePt.x, h),
                strokeWidth = 1.8.dp.toPx(),
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                    floatArrayOf(8.dp.toPx(), 4.dp.toPx())
                )
            )

            // Dynamic Pulsing Ring around active node
            if (isLiveStreaming) {
                drawCircle(
                    color = secondaryColor.copy(alpha = pulseAlpha * 0.6f),
                    radius = 16.dp.toPx(),
                    center = activePt,
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }
    }
}

private fun calculateNearestPointIndex(touchX: Float, width: Float, totalPoints: Int): Int {
    if (totalPoints <= 1) return 0
    val usableStart = width * 0.05f
    val usableEnd = width * 0.95f
    val clampedX = touchX.coerceIn(usableStart, usableEnd)
    val fraction = (clampedX - usableStart) / (usableEnd - usableStart)
    return (fraction * (totalPoints - 1)).toInt().coerceIn(0, totalPoints - 1)
}

