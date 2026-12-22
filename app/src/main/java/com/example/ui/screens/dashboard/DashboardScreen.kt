package com.example.ui.screens.dashboard

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.widget.Toast
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.data.local.entity.CustomerEntity
import com.example.data.local.entity.FieldVisitEntity
import com.example.data.local.entity.PaymentEntity
import com.example.data.repository.BillerRankingItem
import com.example.data.repository.BmaxRepository
import com.example.data.repository.DailyCollectionSummary
import com.example.data.repository.DashboardOperationalStats
import com.example.data.repository.PaidInquiryEvent
import com.example.util.BackendDiagnosticSummary
import com.example.util.BackendIssue
import com.example.util.DailyCollectionCalculator
import com.example.util.SaldoTargetCalculator
import com.example.util.SaldoTargetMilestone
import com.example.util.SaldoTargetSummary
import com.example.util.BillingPeriod
import com.example.util.TagihanCalculator
import com.example.data.repository.ProfilePhotoStore
import com.example.data.repository.UserRole
import com.example.data.repository.UserSession
import com.example.R
import com.example.ui.components.BillerRankBadge
import com.example.ui.components.CirrelGlassCard
import com.example.ui.components.CirrelProgressRing
import com.example.ui.components.resolveBillerRank
import com.example.ui.components.CirrelTabularNumber
import com.example.ui.components.ElectricGlassCard
import com.example.ui.components.withCirrelTabularFigures
import com.example.ui.components.SectionHeaderTitle
import com.example.ui.theme.*
import com.example.util.UlpIdentity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    repository: BmaxRepository,
    onNavigateToCustomers: () -> Unit,
    /** Chip Tagihan → halaman TAGIHAN (daftar invoice), bukan langsung cetak. */
    onNavigateToInvoiceList: () -> Unit,
    /** Drill-down → tab Pelanggan dengan filter RBM & kategori terpilih (memori UI). */
    onOpenCustomersWithFilter: (rbm: String, category: String) -> Unit,
    onNavigateToMonitoring: () -> Unit,
    onNavigateToMapping: () -> Unit,
    onNavigateToRanking: () -> Unit,
    onNavigateToPrinter: () -> Unit,
    onNavigateToSync: () -> Unit,
    onNavigateToPdil: () -> Unit,
    onNavigateToBroadcastInbox: () -> Unit = {},
    /** Membuka modul PPOB (pembayaran listrik pascabayar + saldo mitra). */
    onNavigateToPpob: () -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var isRefreshing by remember { mutableStateOf(false) }
    // Dialog "Lihat Detail" STATUS OPERASIONAL — kini memuat widget RBM + drill-down penugasan
    // yang sebelumnya tampil inline di dashboard (dashboard tetap satu layar ringkas).
    var showStatusDetail by remember { mutableStateOf(false) }
    // Dialog "Lihat Detail" pada kartu PERFORMA TAGIHAN: rincian perbandingan + grafik,
    // tanpa daftar pelanggan.
    var showPerformanceDetail by remember { mutableStateOf(false) }
    // Dialog rincian pelunasan hari ini (semua periode + IRISAN 2/3/4 bulan).
    var showDailyCollectionDetail by remember { mutableStateOf(false) }
    val pullToRefreshState = rememberPullToRefreshState()

    val currentUser by repository.currentUser.collectAsState()
    // Lencana lonceng khusus pesan resmi BROADCAST (bukan notifikasi operasional lain).
    val unreadBroadcastCount by repository.unreadBroadcastCount.collectAsState(initial = 0)
    val officerUlpName by repository.officerUlpName.collectAsState()
    val officerRegionName by repository.officerRegionName.collectAsState()
    val allPayments by repository.allPayments.collectAsState(initial = emptyList())
    val allVisits by repository.allVisits.collectAsState(initial = emptyList())
    val allPdil by repository.allPdil.collectAsState(initial = emptyList())

    // KPI dashboard: SELURUH angka periodik berasal dari Supabase (scope user + periode aktif),
    // bukan dari cache lokal Room. Cache bisa memuat biller/periode lain sehingga total pelanggan
    // membengkak dan kategori periode lama ikut terhitung.
    val stats by repository.dashboardStats.collectAsState()
    // Pelunasan hari ini lintas periode (termasuk periode lama & IRISAN 2/3/4 bulan).
    val dailyCollection by repository.dailyCollectionSummary.collectAsState()
    val dailyCollectionLoading by repository.dailyCollectionLoading.collectAsState()
    val dailyCollectionError by repository.dailyCollectionError.collectAsState()
    // Mode animasi grafik dari Pengaturan (0 = animasi mati / hemat baterai).
    val chartAnimationMode by repository.chartAnimationMode.collectAsState()
    val chartAnimationDurationMs = chartAnimationMode.durationMs

    val isBiller = currentUser.role == UserRole.BILLER

    val totalCustCount = stats.totalCustomers.toInt()
    val paidCustCount = stats.paidCustomers.toInt()
    val unpaidCustCount = stats.unpaidCustomers.toInt()

    // Kartu KPI "Total" memakai jumlah TAGIHAN periode aktif (satu baris billing = satu tagihan),
    // bukan jumlah pelanggan, supaya identitas Total = Sudah Bayar + Belum Bayar selalu terpenuhi.
    // Ketiga angka berasal dari query server yang sama (billings, scope biller, periode aktif).
    val totalBillingCount = stats.periodBillingCount.toInt()

    val totalBillAmount = stats.totalAmount
    val paidAmount = stats.paidAmount
    val unpaidAmount = stats.unpaidAmount

    // SALDO AWAL RUPIAH (parameter monitoring operasional, BUKAN wallet/PPOB):
    //   saldo berjalan = SUM(billings.amount WHERE status = 'UNPAID')  ← RPTAG saja
    //   (BUKAN SUM(total_amount): total_amount memuat denda & nominal customer-facing,
    //    saldo dashboard murni RPTAG — tanpa denda, tanpa admin.)
    // Hanya UNPAID yang dihitung sebagai saldo berjalan (outstanding). PAID = Lunas/histori:
    // tetap dihitung pada statistik Lunas & collection rate, tetapi tidak pernah masuk saldo.
    // Dibaca dari KPI server yang sama dengan kartu Total/Sudah Bayar, sehingga saat status
    // billing berubah (Realtime), jumlah Belum Bayar dan saldo bergerak bersamaan — tidak ada
    // kondisi "jumlah PAID sudah berubah tetapi saldo belum".
    val saldoAwalOperasional = stats.unpaidAmount
    val saldoBerjalan = BmaxRepository.runningOperationalBalance(saldoAwalOperasional, stats.unpaidAmount)

    // Status koneksi keep-online (watchdog di repository) untuk indikator dashboard.
    val connectionOnlineState by repository.connectionOnline.collectAsState()
    val backendOnlineState by repository.backendOnline.collectAsState()

    // Ranking Biller berbasis tagihan (billing) dari RPC app_get_biller_ranking.
    val billerBillingRankings by repository.billerBillingRankings.collectAsState()
    val billerBillingRankingLoading by repository.billerBillingRankingLoading.collectAsState()
    val billerBillingRankingError by repository.billerBillingRankingError.collectAsState()
    val billerBillingRankingPeriod by repository.billerBillingRankingPeriod.collectAsState()
    val activePeriod by repository.activeBillingPeriod.collectAsState()
    val lastRefreshTime by repository.lastRefreshTimestamp.collectAsState()

    // Perbandingan tagihan bulan lalu vs bulan berjalan (RPC phase_111, read-only).
    val comparisonSummary by repository.periodComparisonSummary.collectAsState()
    val comparisonLoading by repository.periodComparisonLoading.collectAsState()
    val comparisonError by repository.periodComparisonError.collectAsState()
    LaunchedEffect(activePeriod) {
        if (activePeriod.isNotBlank()) repository.loadPeriodComparisonSummary()
    }

    // Peringkat biller yang login — diambil dari baris ranking periode aktif; bila RLS hanya
    // mengembalikan baris sendiri, RPC app_get_my_biller_rank menjadi sumber cadangan. Nilai 0
    // berarti server belum menyediakan peringkat (ditampilkan "—", bukan #1 yang menyesatkan).
    val myBillerRank by repository.myBillerRank.collectAsState()
    // Sumber peringkat yang sama dipakai dashboard & halaman Pengaturan (komponen bersama).
    val dashboardBillerRank = remember(billerBillingRankings, myBillerRank, currentUser) {
        resolveBillerRank(currentUser, billerBillingRankings, myBillerRank)
    }

    // TARGET SALDO — memakai baris ranking RPTAG yang sudah dimuat dashboard. State milik
    // layar agar pilihan tanggal tetap sama saat kartu ringkas dan dialog detail dibuka.
    var targetMilestone by remember { mutableStateOf(SaldoTargetMilestone.defaultToday()) }
    val targetSaldoInputs = remember(
        billerBillingRankings,
        stats,
        currentUser,
        activePeriod,
        dashboardBillerRank
    ) {
        buildTargetSaldoInputs(
            rankings = billerBillingRankings,
            stats = stats,
            currentUser = currentUser,
            activePeriod = activePeriod,
            serverRank = dashboardBillerRank
        )
    }

    // Target harian memakai milestone default hari ini (bukan pilihan manual kartu Target
    // Saldo), agar strip "Hari Ini" tidak ikut berubah saat pengguna melihat milestone lain.
    val dailyMilestone = SaldoTargetMilestone.defaultToday()
    val dailyTargetSummary: SaldoTargetSummary? = remember(targetSaldoInputs, dailyMilestone) {
        val rows = SaldoTargetCalculator.calculateRows(targetSaldoInputs, dailyMilestone)
        SaldoTargetCalculator.summarize(rows)
    }
    val dailyTargetAmount: Long? = dailyTargetSummary?.let { summary ->
        DailyCollectionCalculator.targetForToday(
            sisaKeTarget = summary.sisaKeTarget,
            collectedCurrentPeriod = dailyCollection.currentPeriodAmount,
            remainingDays = DailyCollectionCalculator.remainingDaysInclusive(dailyMilestone)
        )
    }
    val dailyProgressPct: Double? = dailyTargetAmount?.let { target ->
        DailyCollectionCalculator.progressPercent(dailyCollection.paidAmount, target)
    }

    // Daftar tugas RBM / drill-down memakai pelanggan yang sudah di-scope ke biller yang login dan
    // periode aktif, sehingga kategori yang tampil tidak berasal dari biller lain maupun periode
    // lama. Sumbernya cache lokal yang sudah disaring (BmaxRepository.scopedCustomers); KPI di atas
    // tetap berasal dari tabel produksi Supabase.
    val scopedCustomers by repository.scopedCustomers.collectAsState(initial = emptyList())


    // Widget Inquiry Status Pembayaran: status kanal Realtime + hitungan event yang benar-benar
    // diterapkan, dan hasil inquiry LUNAS terbaru (widget Aktivitas Terbaru + notifikasi push).
    val realtimeConnected by repository.realtimeStatusConnected.collectAsState()
    val realtimeAppliedCount by repository.realtimeStatusAppliedCount.collectAsState()
    // Event audit inquiry realtime ikut dikurung ke indikATOR "EVENT LIVE" — widget bergerak
    // setiap inquiry pelanggan yang diproses engine, bukan hanya saat status tagihan berubah.
    val realtimeInquiryAuditCount by repository.realtimeInquiryAuditAppliedCount.collectAsState()
    val lastRealtimeUpdate by repository.lastRealtimeStatusUpdate.collectAsState()
    val paidInquiries by repository.recentPaidInquiries.collectAsState()
    // Gangguan backend (penyebab dashboard offline) diisi otomatis oleh watchdog repository.
    val backendIssue by repository.backendIssue.collectAsState()

    val formattedPeriod = remember(activePeriod) {
        if (activePeriod.length == 6) {
            val year = activePeriod.substring(0, 4)
            val month = activePeriod.substring(4, 6)
            val monthName = when (month) {
                "01" -> "Januari"; "02" -> "Februari"; "03" -> "Maret"
                "04" -> "April"; "05" -> "Mei"; "06" -> "Juni"
                "07" -> "Juli"; "08" -> "Agustus"; "09" -> "September"
                "10" -> "Oktober"; "11" -> "November"; "12" -> "Desember"
                else -> ""
            }
            if (monthName.isNotEmpty()) "$monthName $year" else activePeriod
        } else activePeriod
    }



    // Feed hasil inquiry LUNAS dimuat saat layar terbuka (idempoten; sumber: riwayat cache yang
    // sudah tersinkron + event Realtime) dan ringkasan pelunasan hari ini disegarkan.
    LaunchedEffect(Unit) {
        repository.refreshPaidInquiryFeed()
        repository.loadDailyCollectionSummary()
    }

    // Full Dark Navy Electric Glass Canvas Background with Pull To Refresh
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            coroutineScope.launch {
                isRefreshing = true
                repository.refreshDataFromBackend()
                repository.loadPeriodComparisonSummary(force = true)
                repository.refreshPaidInquiryFeed()
                isRefreshing = false
                Toast.makeText(context, "Data backend & status pembayaran berhasil diperbarui!", Toast.LENGTH_SHORT).show()
            }
        },
        state = pullToRefreshState,
        modifier = Modifier
            .fillMaxSize()
            .background(
                bmaxPageBackgroundBrush()
            )
            .statusBarsPadding()
            .testTag("dashboard_pull_to_refresh_box"),
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullToRefreshState,
                isRefreshing = isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter),
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                color = MaterialTheme.colorScheme.secondary
            )
        }
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("dashboard_scroll_container"),
            // Scaffold sudah menyisakan tinggi bottom navigation; sisakan hanya
            // napas tipis di bawah agar konten terakhir tidak menggantung kosong.
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            // ==========================================
            // 0. HEADER HALAMAN: judul aplikasi "Bmax Super Apps" + bell broadcast.
            //    Widget tanggal-jam sudah dihapus agar header ringkas.
            // ==========================================
            item {
                DashboardBrandHeader(
                    unreadBroadcastCount = unreadBroadcastCount,
                    onOpenBroadcastInbox = onNavigateToBroadcastInbox
                )
            }

            // ==========================================
            // 1. TOP PROFILE CARD
            // ==========================================
            item {
                TopProfileCard(
                    user = currentUser,
                    masterUlpName = officerUlpName,
                    regionName = officerRegionName,
                    connectionOnline = connectionOnlineState,
                    backendOnline = backendOnlineState,
                    billerRank = dashboardBillerRank
                )
            }

            // ==========================================
            // 1.5. BANNER GANGGUAN BACKEND (OTOMATIS)
            //      Muncul sendiri saat dashboard terdeteksi offline: watchdog menjalankan
            //      diagnostik read-only lalu menyusun penyebab ringkas (jalur mana yang gagal).
            // ==========================================
            item {
                backendIssue?.let { issue ->
                    BackendIssueBannerCard(
                        issue = issue,
                        onRetry = { coroutineScope.launch { repository.runBackendDiagnostics() } },
                        onOpenSync = onNavigateToSync
                    )
                }
            }

        // ==========================================
        // 2. HERO PERFORMA — KPI + kolektibilitas + komposisi (pola Cirrel "Sales studio").
        //    Kontrak saldo TIDAK berubah: RPTAG = SUM(amount) UNPAID saja.
        // ==========================================
        item {
            HeroPerformaCard(
                totalCount = totalBillingCount,
                paidCount = paidCustCount,
                unpaidCount = unpaidCustCount,
                paidAmount = paidAmount,
                saldoRptag = saldoBerjalan,
                period = formattedPeriod,
                lastUpdate = lastRefreshTime,
                realtimeConnected = realtimeConnected,
                animationDurationMs = chartAnimationDurationMs,
                dailyCollection = dailyCollection,
                dailyCollectionLoading = dailyCollectionLoading,
                dailyCollectionError = dailyCollectionError,
                dailyTargetAmount = dailyTargetAmount,
                dailyProgressPct = dailyProgressPct,
                dailyMilestone = dailyMilestone,
                onDailyCollectionClick = { showDailyCollectionDetail = true },
                onDetailClick = { showPerformanceDetail = true }
            )
        }

        // Antrean "Perlu Tindakan" tidak lagi ditampilkan di dashboard: prioritas penagihan
        // sudah tersedia di STATUS OPERASIONAL → RBM drill-down.

        // ==========================================
        // 3. STATUS OPERASIONAL — 4 chip ringkas (Preventif/Korektif/Irisan/Tagihan).
        //    Ketuk kartu = "Lihat Detail" (dialog berisi widget RBM + drill-down penugasan).
        //    Chip Tagihan membuka halaman TAGIHAN (daftar invoice).
        // ==========================================
        item {
            StatusOperasionalSection(
                preventifCount = stats.preventifCount,
                korektifCount = stats.korektifCount,
                irisanCount = stats.irisanCount,
                tagihanCount = unpaidCustCount,
                onNavigateToInvoiceList = onNavigateToInvoiceList,
                onOpenDetail = { showStatusDetail = true }
            )
        }

        // ==========================================
        // 3.2. TARGET SALDO — pencapaian tanggal 20/25/akhir bulan dengan grafik progres.
        //      Sumber: baris ranking RPTAG server yang sudah ada (saldo awal = total RPTAG,
        //      saldo berjalan = RPTAG UNPAID). Tidak ada query atau penulisan data baru.
        // ==========================================
        item {
            TargetSaldoPencapaianSection(
                inputs = targetSaldoInputs,
                milestone = targetMilestone,
                onMilestoneChange = { targetMilestone = it },
                period = activePeriod,
                animationDurationMs = chartAnimationDurationMs,
                onOpenDetail = { showStatusDetail = true },
                onRefresh = { coroutineScope.launch { repository.fetchBillerRanking() } }
            )
        }

        // ==========================================
        // 3.5. GRAFIK INQUIRY REALTIME — line chart tiga seri
        //      (EVENT LIVE cyan / LUNAS hijau muda terang / BELUM BAYAR merah terang).
        //      Hanya grafik yang ditampilkan: komponen non-esensial dihapus agar area
        //      grafik maksimal. Widget RBM + drill-down tetap di dialog STATUS OPERASIONAL.
        // ==========================================
        item {
            InquiryStatusLiveCard(
                realtimeConnected = realtimeConnected,
                realtimeAppliedCount = realtimeAppliedCount + realtimeInquiryAuditCount,
                lastRealtimeUpdate = lastRealtimeUpdate,
                paidCount = paidCustCount,
                unpaidCount = unpaidCustCount,
                lastPaid = paidInquiries.firstOrNull(),
                paidFeed = paidInquiries,
                animationDurationMs = chartAnimationDurationMs
            )
        }

        // Catatan restrukturisasi (desain satu layar):
        // - Ranking wilayah & ranking billing: tetap tersedia di halaman Ranking/Laporan.
        // - Ringkasan monitoring & progress bar: digantikan hero performa + antrean tindakan.

        // Catatan: angka tugas aktif tetap tersedia pada chip STATUS OPERASIONAL
        // (Preventif/Korektif/Irisan) dan daftar penugasan pada dialog Lihat Detail.

        // ==========================================
        // 4. AKTIVITAS TERBARU — hasil inquiry status LUNAS terbaru (tanggal + jam)
        // ==========================================
        item {
            AktivitasTerbaruCard(
                paidInquiries = paidInquiries,
                realtimeConnected = realtimeConnected
            )
        }

        // ==========================================
        // 9. QUICK ACTION (OPERATIONAL SHORTCUTS)
        // ==========================================
        item {
            QuickActionsSection(
                role = currentUser.role,
                onNavigateToCustomers = onNavigateToCustomers,
                onNavigateToMonitoring = onNavigateToMonitoring,
                onNavigateToMapping = onNavigateToMapping,
                onNavigateToPdil = onNavigateToPdil,
                onNavigateToRanking = onNavigateToRanking,
                onNavigateToSync = onNavigateToSync,
                onNavigateToPpob = onNavigateToPpob
            )
        }
    }
    }

    // ==========================================
    // 5. DIALOG STATUS OPERASIONAL (Lihat Detail)
    //    Widget RBM + drill-down penugasan yang dulu inline dipindah ke sini.
    // ==========================================
    if (showStatusDetail) {
        StatusOperasionalDetailDialog(
            repository = repository,
            stats = stats,
            customers = scopedCustomers,
            targetInputs = targetSaldoInputs,
            targetMilestone = targetMilestone,
            onTargetMilestoneChange = { targetMilestone = it },
            period = activePeriod,
            chartAnimationDurationMs = chartAnimationDurationMs,
            onNavigateToTasks = onNavigateToMonitoring,
            onOpenCustomersWithFilter = { rbm, category ->
                showStatusDetail = false
                onOpenCustomersWithFilter(rbm, category)
            },
            onDismiss = { showStatusDetail = false }
        )
    }

    if (showPerformanceDetail) {
        PerformanceDetailDialog(
            summary = comparisonSummary,
            loading = comparisonLoading,
            error = comparisonError,
            period = activePeriod,
            onRetry = {
                coroutineScope.launch { repository.loadPeriodComparisonSummary(force = true) }
            },
            onDismiss = { showPerformanceDetail = false }
        )
    }

    if (showDailyCollectionDetail) {
        DailyCollectionDetailDialog(
            summary = dailyCollection,
            targetAmount = dailyTargetAmount,
            progressPct = dailyProgressPct,
            milestone = dailyMilestone,
            onDismiss = { showDailyCollectionDetail = false }
        )
    }
}

/**
 * Banner gangguan backend untuk dashboard.
 *
 * Ditampilkan OTOMATIS dari state repository saat watchdog mendeteksi dashboard offline, dan
 * berisi: penyebab utama (jaringan perangkat ATAU backend tidak merespons ATAU jalur data wajib
 * gagal), daftar jalur yang gagal, jalur opsional yang ikut gagal, jam cek terakhir, serta
 * tombol periksa ulang & jalan pintas ke halaman Sinkronisasi Data. Semua penyebab berasal dari
 * diagnostik read-only — tidak ada penulisan data.
 */
/**
 * Kartu rangkuman perbandingan tagihan bulan lalu vs bulan berjalan.
 *
 * Semua angka berasal dari RPC `app_billing_period_comparison` (RPTAG = billings.amount)
 * dan hanya menghitung pelanggan yang nominalnya tersedia di KEDUA periode, sehingga
 * persentase tidak dibandingkan dengan nol palsu. Pelanggan tanpa nominal dicatat
 * terpisah dan tidak dimasukkan ke selisih.
 */
@Composable
fun PeriodComparisonSummaryCard(
    summary: BmaxRepository.BillingComparisonSummary?,
    loading: Boolean,
    error: Boolean,
    activePeriod: String,
    onOpenDetail: () -> Unit,
    onRetry: () -> Unit,
    showDetailAction: Boolean = true
) {
    val tokens = bmaxTokens()
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("dashboard_period_comparison"),
        borderColor = MaterialTheme.colorScheme.outline,
        brush = bmaxGlassCardBrush()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PERBANDINGAN TAGIHAN",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            letterSpacing = 0.8.sp
                        )
                    )
                    val periodLabel = if (summary != null) {
                        "${BillingPeriod.shortLabel(summary.previousPeriod)} → ${BillingPeriod.shortLabel(summary.period)}"
                    } else {
                        "Bulan lalu vs bulan berjalan"
                    }
                    Text(
                        text = periodLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    )
                }
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                } else if (showDetailAction) {
                    Text(
                        text = "Lihat rincian",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenDetail)
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                            .testTag("dashboard_period_detail")
                    )
                }
            }

            if (summary == null) {
                Text(
                    text = if (error) {
                        "Perbandingan belum bisa dimuat. Ketuk untuk mencoba lagi."
                    } else {
                        "Menghitung perbandingan dua periode..."
                    },
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    ),
                    modifier = Modifier.clickable { if (error) onRetry() }
                )
                return@Column
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ComparisonTotalTile(
                    label = "Bulan Lalu",
                    period = BillingPeriod.shortLabel(summary.previousPeriod),
                    amount = summary.previousTotal,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                ComparisonTotalTile(
                    label = "Bulan Ini",
                    period = BillingPeriod.shortLabel(summary.period),
                    amount = summary.currentTotal,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
            }

            val delta = summary.deltaAmount
            val deltaColor = when {
                delta > 0 -> tokens.warning
                delta < 0 -> tokens.success
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(deltaColor.copy(alpha = 0.10f))
                    .border(1.dp, deltaColor.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (delta > 0) "KENAIKAN" else if (delta < 0) "PENURUNAN" else "SELISIH",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = deltaColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        letterSpacing = 0.6.sp
                    )
                )
                Text(
                    text = buildString {
                        if (delta > 0) append("+") else if (delta < 0) append("-")
                        append(TagihanCalculator.formatRupiahTagihan(kotlin.math.abs(delta)))
                        summary.deltaPercent?.let {
                            append("  (")
                            append(String.format(java.util.Locale("id", "ID"), "%+.2f", it))
                            append("%)")
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = deltaColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    ),
                    modifier = Modifier.testTag("dashboard_period_delta")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ComparisonDirectionTile(
                    label = "NAIK",
                    customers = summary.upCustomers,
                    amount = summary.upAmount,
                    baseAmount = summary.previousTotal,
                    color = tokens.warning,
                    modifier = Modifier.weight(1f),
                    testTag = "dashboard_period_up"
                )
                ComparisonDirectionTile(
                    label = "TURUN",
                    customers = summary.downCustomers,
                    amount = summary.downAmount,
                    baseAmount = summary.previousTotal,
                    color = tokens.success,
                    modifier = Modifier.weight(1f),
                    testTag = "dashboard_period_down"
                )
            }

            Text(
                text = buildString {
                    append("Baru ${summary.newCustomers} pelanggan")
                    append(" • Hilang ${summary.missingCustomers}")
                    if (summary.unavailableCustomers > 0) {
                        append(" • Nominal belum tersedia ${summary.unavailableCustomers}")
                    }
                    append(" • Dibandingkan ${summary.matchedCustomers} pelanggan")
                },
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
            )
        }
    }
}

@Composable
private fun ComparisonTotalTile(
    label: String,
    period: String,
    amount: Long,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = "$label · $period",
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 9.5.sp
            )
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = TagihanCalculator.formatRupiahTagihan(amount),
            style = MaterialTheme.typography.bodyMedium.copy(
                color = color,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        )
    }
}

@Composable
private fun ComparisonDirectionTile(
    label: String,
    customers: Long,
    amount: Long,
    baseAmount: Long,
    color: Color,
    modifier: Modifier = Modifier,
    testTag: String? = null
) {
    val percent = if (baseAmount > 0) {
        kotlin.math.abs(amount).toDouble() * 100.0 / baseAmount.toDouble()
    } else null
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.09f))
            .border(1.dp, color.copy(alpha = 0.30f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .let { m -> testTag?.let { m.testTag(it) } ?: m }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = color,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.5.sp,
                    letterSpacing = 0.5.sp
                )
            )
            Text(
                text = "$customers pelanggan",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = (if (label == "NAIK") "+" else "-") + TagihanCalculator.formatRupiahTagihan(kotlin.math.abs(amount)),
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                fontSize = 11.5.sp
            )
        )
        if (percent != null) {
            Text(
                text = String.format(java.util.Locale("id", "ID"), "%.2f%% dari total bulan lalu", percent),
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
        }
    }
}

/**
 * Dialog "Lihat Detail" untuk PERFORMA TAGIHAN.
 * Hanya berisi rincian perbandingan dua periode + grafik batang. Tidak ada daftar pelanggan;
 * indikator per pelanggan tampil langsung di kartu Info Pelanggan/Tagihan.
 */
@Composable
private fun PerformanceDetailDialog(
    summary: BmaxRepository.BillingComparisonSummary?,
    loading: Boolean,
    error: Boolean,
    period: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = bmaxTokens()
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.9f)
                .testTag("dialog_performa_tagihan"),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "DETAIL PERFORMA TAGIHAN",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                letterSpacing = 0.6.sp
                            )
                        )
                        Text(
                            text = if (summary != null) {
                                "${BillingPeriod.label(summary.previousPeriod)} vs ${BillingPeriod.label(summary.period)}"
                            } else {
                                BillingPeriod.label(period)
                            },
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("TUTUP") }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (summary == null) {
                    Text(
                        text = when {
                            loading -> "Menghitung perbandingan dua periode..."
                            error -> "Perbandingan belum bisa dimuat."
                            else -> "Menunggu data periode..."
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = if (error) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                    if (error && !loading) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(onClick = onRetry) { Text("COBA LAGI") }
                    }
                    return@Column
                }

                ComparisonBarChart(summary = summary)
                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "RINCIAN PERBANDINGAN",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        fontSize = 10.sp
                    )
                )
                Spacer(modifier = Modifier.height(8.dp))

                DialogDetailRow("Total bulan lalu", TagihanCalculator.formatRupiahTagihan(summary.previousTotal))
                DialogDetailRow("Total bulan ini", TagihanCalculator.formatRupiahTagihan(summary.currentTotal))
                val deltaColor = when {
                    summary.deltaAmount > 0 -> tokens.warning
                    summary.deltaAmount < 0 -> tokens.success
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                DialogDetailRow(
                    label = "Selisih total",
                    value = buildString {
                        if (summary.deltaAmount > 0) append("+")
                        else if (summary.deltaAmount < 0) append("-")
                        append(TagihanCalculator.formatRupiahTagihan(kotlin.math.abs(summary.deltaAmount)))
                        summary.deltaPercent?.let {
                            append("  (")
                            append(String.format(java.util.Locale("id", "ID"), "%+.2f", it))
                            append("%)")
                        }
                    },
                    valueColor = deltaColor
                )
                DialogDetailRow(
                    label = "Pelanggan naik",
                    value = "${summary.upCustomers} • +${TagihanCalculator.formatRupiahTagihan(summary.upAmount)}",
                    valueColor = tokens.warning
                )
                DialogDetailRow(
                    label = "Pelanggan turun",
                    value = "${summary.downCustomers} • -${TagihanCalculator.formatRupiahTagihan(kotlin.math.abs(summary.downAmount))}",
                    valueColor = tokens.success
                )
                DialogDetailRow("Tidak berubah", "${summary.sameCustomers} pelanggan")
                DialogDetailRow("Pelanggan baru", "${summary.newCustomers}")
                DialogDetailRow("Pelanggan hilang", "${summary.missingCustomers}")
                if (summary.unavailableCustomers > 0) {
                    DialogDetailRow(
                        label = "Nominal belum tersedia",
                        value = "${summary.unavailableCustomers} pelanggan"
                    )
                }
                DialogDetailRow("Dibandingkan", "${summary.matchedCustomers} pelanggan")

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Perbandingan memakai RPTAG (amount). Pelanggan tanpa nominal di salah satu periode tidak dihitung ke selisih.",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.5.sp
                    )
                )
            }
        }
    }
}

@Composable
private fun ComparisonBarChart(summary: BmaxRepository.BillingComparisonSummary) {
    val tokens = bmaxTokens()
    val maxAmount = maxOf(summary.previousTotal, summary.currentTotal, 1L)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chart_perbandingan_tagihan")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            ChartBar(
                label = "Bulan Lalu",
                amount = summary.previousTotal,
                maxAmount = maxAmount,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            ChartBar(
                label = "Bulan Ini",
                amount = summary.currentTotal,
                maxAmount = maxAmount,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ComparisonDirectionTile(
                label = "NAIK",
                customers = summary.upCustomers,
                amount = summary.upAmount,
                baseAmount = summary.previousTotal,
                color = tokens.warning,
                modifier = Modifier.weight(1f)
            )
            ComparisonDirectionTile(
                label = "TURUN",
                customers = summary.downCustomers,
                amount = summary.downAmount,
                baseAmount = summary.previousTotal,
                color = tokens.success,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ChartBar(
    label: String,
    amount: Long,
    maxAmount: Long,
    color: Color,
    modifier: Modifier = Modifier
) {
    val fraction = (amount.toFloat() / maxAmount.toFloat()).coerceIn(0.02f, 1f)
    val barHeight = (110f * fraction).dp
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom
    ) {
        Text(
            text = TagihanCalculator.formatRupiahTagihan(amount),
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.55f)
                .height(barHeight)
                .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                .background(color)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 9.5.sp
            )
        )
    }
}

@Composable
private fun DialogDetailRow(
    label: String,
    value: String,
    valueColor: Color? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            ),
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                color = valueColor ?: MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp
            ),
            maxLines = 1
        )
    }
}

@Composable
private fun BackendIssueBannerCard(
    issue: BackendIssue,
    onRetry: () -> Unit,
    onOpenSync: () -> Unit
) {
    val accent = if (issue.offline) bmaxTokens().warning else bmaxTokens().danger
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("dashboard_backend_issue_banner"),
        cornerRadius = 16.dp,
        borderColor = accent.copy(alpha = 0.55f),
        backgroundColor = accent.copy(alpha = 0.12f)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (issue.offline) Icons.Default.CloudOff else Icons.Default.Warning,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = issue.title,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Black,
                        color = accent,
                        letterSpacing = 0.6.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Cek ${BackendDiagnosticSummary.timeLabel(issue.checkedAtMillis)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = issue.detail,
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 11.sp
            )
        )
        if (issue.fieldsFailed.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Jalur gagal: " + issue.fieldsFailed.joinToString(", "),
                style = MaterialTheme.typography.bodySmall.copy(
                    color = accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            )
        }
        if (issue.optionalFailed.isNotEmpty()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Jalur opsional juga gagal: " + issue.optionalFailed.joinToString(", "),
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.18f))
                    .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .clickable(onClick = onRetry)
                    .testTag("btn_backend_issue_retry"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "PERIKSA ULANG",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        letterSpacing = 0.6.sp,
                        fontSize = 11.sp
                    )
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                        RoundedCornerShape(10.dp)
                    )
                    .clickable(onClick = onOpenSync)
                    .testTag("btn_backend_issue_sync"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "BUKA SINKRONISASI",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary,
                        letterSpacing = 0.6.sp,
                        fontSize = 11.sp
                    )
                )
            }
        }
    }
}

/**
 * 3.5. KARTU INQUIRY REALTIME — SATU FOKUS (P1.3).
 *
 * Kartu utama hanya memuat gauge kolektibilitas + dua metrik pendukung (LUNAS/BELUM BAYAR).
 * Grid KPI, laju, rincian batch, dan LUNAS terakhir dipindahkan ke dialog DETAIL agar kartu ini
 * tidak menyaingi hero. Semua angka tetap berasal dari sumber yang sudah ada: KPI periode aktif
 * (scope role), feed inquiry LUNAS sebagai anchor waktu, dan penghitung event Realtime
 * `public.billings`; tidak ada polling baru, tabel/kolom baru, maupun penulisan database.
 */
@Composable
private fun InquiryStatusLiveCard(
    realtimeConnected: Boolean,
    realtimeAppliedCount: Long,
    lastRealtimeUpdate: String,
    paidCount: Int,
    unpaidCount: Int,
    lastPaid: PaidInquiryEvent?,
    /** Riwayat inquiry LUNAS terbaru — anchor waktu grafik live realtime. */
    paidFeed: List<PaidInquiryEvent> = emptyList(),
    /** Durasi basis animasi grafik dari Pengaturan (0 = animasi mati). */
    animationDurationMs: Long = 420L
) {
    val liveColor = if (realtimeConnected) bmaxTokens().success else bmaxTokens().danger
    // Palet identitas seri (biru TOTAL / cyan EVENT LIVE / hijau muda LUNAS / merah BELUM BAYAR)
    // + deret waktu tiap seri. Deret ini murni dibentuk di memori UI dari state yang sudah ada:
    // tidak menulis apa pun ke database.
    val chartPalette = rememberInquiryChartPalette()
    val seriesPoints = rememberInquirySeriesPoints(
        paidFeed = paidFeed,
        lunasCount = paidCount,
        belumBayarCount = unpaidCount,
        eventLiveCount = realtimeAppliedCount.toInt().coerceAtLeast(0)
    )
    var selectedRange by remember { mutableStateOf(InquiryTimeRange.H4) }
    var showInquiryDetail by remember { mutableStateOf(false) }
    val rangedPoints = remember(selectedRange, seriesPoints) {
        inquiryPointsForChart(seriesPoints, selectedRange)
    }
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("dashboard_inquiry_status_card"),
        borderColor = MaterialTheme.colorScheme.outlineVariant,
        brush = bmaxGlassCardBrush()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Sync,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "INQUIRY REALTIME",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        letterSpacing = 0.6.sp
                    ),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(liveColor)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = if (realtimeConnected) "LIVE" else "TERPUTUS",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = liveColor,
                        fontWeight = FontWeight.Black,
                        fontSize = 10.sp
                    )
                )
                Spacer(modifier = Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showInquiryDetail = true }
                        .padding(horizontal = 8.dp)
                        .testTag("inquiry_detail_open"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "DETAIL",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Black,
                            fontSize = 10.sp,
                            letterSpacing = 0.5.sp
                        ),
                        maxLines = 1
                    )
                }
            }
            Spacer(modifier = Modifier.height(9.dp))

            // Pemilih rentang waktu (15 MENIT / 1 JAM / 4 JAM — acuan tampilan) — state murni
            // di memori UI, tidak menyentuh repository/database.
            InquiryTimeRangeSelector(
                selected = selectedRange,
                onSelect = { selectedRange = it }
            )
            Spacer(modifier = Modifier.height(9.dp))

            // P1.3 — SATU FOKUS: gauge kolektibilitas + dua metrik pendukung. Grid KPI, laju,
            // batch, dan LUNAS terakhir dipindahkan ke dialog Detail Inquiry agar kartu ini tidak
            // menyaingi hero. Angka tetap berasal dari deret jendela rentang yang sama.
            InquirySpeedometerGauge(
                points = rangedPoints,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp),
                animationDurationMs = animationDurationMs,
                // Pemicu sentak jarum + kilat bingkai: penghitung event Realtime seri terakhir —
                // event baru diterapkan = satu sentakan (settle). Mode Mati tidak pernah menyentak.
                eventTrigger = rangedPoints.lastOrNull()?.eventLive?.toLong() ?: -1L
            )

            val latest = rangedPoints.lastOrNull()
            val lunasNow = latest?.lunas ?: paidCount
            val belumNow = latest?.belumBayar ?: unpaidCount
            Spacer(modifier = Modifier.height(7.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                InquirySupportMetric(
                    label = "LUNAS",
                    value = lunasNow,
                    color = chartPalette.lunas,
                    icon = Icons.Default.CheckCircle,
                    modifier = Modifier.weight(1f)
                )
                InquirySupportMetric(
                    label = "BELUM BAYAR",
                    value = belumNow,
                    color = chartPalette.belumBayar,
                    icon = Icons.Default.Error,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(7.dp))
            Text(
                text = "Total ${lunasNow + belumNow} inquiry  •  ${rangedPoints.size} titik  •  " +
                    "rentang ${selectedRange.chipLabel}  •  " +
                    inquiryRealtimeActivityLabel(lastRealtimeUpdate, latest?.eventLive ?: 0),
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
    if (showInquiryDetail) {
        InquiryDetailDialog(
            palette = chartPalette,
            points = rangedPoints,
            seriesPointCount = seriesPoints.size,
            timeRange = selectedRange,
            lastRealtimeUpdate = lastRealtimeUpdate,
            lastPaid = lastPaid,
            onDismiss = { showInquiryDetail = false }
        )
    }
}

/**
 * Dialog "Lihat Detail" STATUS OPERASIONAL: memuat widget RBM lengkap + drill-down penugasan
 * (fungsi drill-down yang sebelumnya inline di dashboard tetap utuh), plus jalan pintas ke
 * daftar penugasan lengkap. Data yang dipakai sama persis dengan widget inline sebelumnya.
 */
@Composable
private fun StatusOperasionalDetailDialog(
    repository: BmaxRepository,
    stats: DashboardOperationalStats,
    customers: List<com.example.data.local.entity.CustomerEntity>,
    targetInputs: List<com.example.util.SaldoTargetInput>,
    targetMilestone: SaldoTargetMilestone,
    onTargetMilestoneChange: (SaldoTargetMilestone) -> Unit,
    period: String,
    chartAnimationDurationMs: Long,
    onNavigateToTasks: () -> Unit,
    /** LIHAT SEMUA PELANGGAN sesuai RBM/kategori terpilih di drill-down. */
    onOpenCustomersWithFilter: (rbm: String, category: String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.97f)
                .fillMaxHeight(0.94f)
                .testTag("dialog_status_operasional"),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Engineering,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "STATUS OPERASIONAL",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                letterSpacing = 0.6.sp
                            ),
                            maxLines = 1
                        )
                        Text(
                            text = "Target saldo, distribusi tugas & drill-down per RBM",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            ),
                            maxLines = 1
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Tutup",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    thickness = 0.8.dp
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                ) {
                    TargetSaldoDetailContent(
                        inputs = targetInputs,
                        milestone = targetMilestone,
                        onMilestoneChange = onTargetMilestoneChange,
                        period = period,
                        animationDurationMs = chartAnimationDurationMs
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                        thickness = 0.8.dp
                    )
                    RbmTaskDistributionWidget(
                        customers = customers,
                        kpi = stats,
                        repository = repository,
                        onOpenCustomersWithFilter = { rbm, category ->
                            onOpenCustomersWithFilter(rbm, category)
                        },
                        onNavigateToTasks = {
                            onDismiss()
                            onNavigateToTasks()
                        }
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .height(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f))
                        .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .clickable {
                            onDismiss()
                            onOpenCustomersWithFilter("Semua RBM", "Semua")
                        }
                        .testTag("btn_status_detail_tasks"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "LIHAT SEMUA PELANGGAN",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary,
                            letterSpacing = 1.sp
                        )
                    )
                }
            }
        }
    }
}

/**
 * 0. HEADER BRAND: icon aplikasi + nama & subjudul di kiri, pill tanggal-jam berjalan di kanan
 * (posisi bekas lonceng). Indikator Online & lonceng dihapus dari header (status koneksi cukup
 * dibaca dari kartu profil di bawahnya).
 *
 * Tanggal-jam hidup dari ticker 1 detik yang hanya ada di memori UI — tidak menulis apa pun ke
 * repository/database.
 */
@Composable
private fun DashboardBrandHeader(
    unreadBroadcastCount: Int = 0,
    onOpenBroadcastInbox: () -> Unit = {}
) {
    // Header halaman: judul aplikasi di kiri, lonceng broadcast di kanan.
    // Widget tanggal-jam dihapus agar header tetap ringkas namun tidak kosong.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 2.dp)
            .testTag("dashboard_brand_header"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            val appTitleStyle = MaterialTheme.typography.titleLarge.copy(
                fontFamily = BmaxAppTitleFontFamily,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.primary,
                fontSize = 26.sp,
                lineHeight = 30.sp,
                // Font Transformers Movie punya side-bearing dan spasi kata lebar;
                // rapatkan tracking sedikit lalu atur jarak antar-kata manual agar
                // judul aplikasi tampil menyatu dan rapi.
                letterSpacing = (-0.9).sp
            )
            Row(
                modifier = Modifier.clearAndSetSemantics {
                    contentDescription = "BMAX SUPER APPS"
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                listOf("BMAX", "SUPER", "APPS").forEach { word ->
                    Text(
                        text = word,
                        style = appTitleStyle,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            Text(
                text = "Ringkasan operasional & penagihan",
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Lonceng broadcast: akses cepat ke inbox pesan resmi dari dashboard.
        Box {
            IconButton(
                onClick = onOpenBroadcastInbox,
                modifier = Modifier
                    .size(44.dp)
                    .testTag("dashboard_broadcast_bell")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Notifications,
                    contentDescription = if (unreadBroadcastCount > 0) {
                        "Broadcast, $unreadBroadcastCount belum dibaca"
                    } else {
                        "Broadcast"
                    },
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            if (unreadBroadcastCount > 0) {
                Badge(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 3.dp, end = 2.dp)
                ) {
                    Text(
                        text = if (unreadBroadcastCount > 99) "99+" else unreadBroadcastCount.toString(),
                        fontSize = 8.sp
                    )
                }
            }
        }
    }
}

/**
 * 1. Top Profile Glass Card
 */
@Composable
private fun TopProfileCard(
    user: UserSession,
    masterUlpName: String = "",
    regionName: String = "",
    connectionOnline: Boolean = true,
    backendOnline: Boolean = true,
    /** Peringkat biller dari server; 0 = belum tersedia (badge menampilkan "—"). */
    billerRank: Int = 0
) {
    val ulpDisplay = UlpIdentity.displayName(user.id, masterUlpName)
    val regionDisplay = UlpIdentity.regionDisplay(regionName)
    val showUlpOnly = user.role == UserRole.ADMIN || user.role == UserRole.SUPERVISOR
    // Sel ULP/Wilayah mengikuti lebar isinya (weight fill=false), bukan membagi rata
    // seluruh lebar kartu — nama pendek tidak lagi melebar dan menyisakan ruang kosong.
    // Admin dan Supervisor mendapat satu sel ULP selebar isinya.
    // Foto profil petugas (disimpan per-perangkat, bukan database) — tampil di avatar dashboard.
    val context = LocalContext.current
    val photoVersion by remember { mutableStateOf(ProfilePhotoStore.currentVersion(context)) }
    val photoBitmap = remember(photoVersion) { ProfilePhotoStore.load(context) }
    // Indikator koneksi hidup: butuh jaringan perangkat DAN komunikasi backend terakhir
    // berhasil — dipantau watchdog keep-online, bukan field statis sesi.
    val connectionLive = connectionOnline && backendOnline && user.isOnline

    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("dashboard_profile_card"),
        borderColor = MaterialTheme.colorScheme.outlineVariant,
        brush = bmaxGlassCardBrush()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Glowing Avatar
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)
                        )
                    )
                    .border(2.dp, MaterialTheme.colorScheme.secondary, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (photoBitmap != null) {
                    Image(
                        bitmap = photoBitmap.asImageBitmap(),
                        contentDescription = "Foto Profil",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = if (user.name.length >= 2) user.name.take(2).uppercase() else "PL",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 19.sp
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = user.name,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 16.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    // Lencana khusus untuk Admin/Supervisor; biller tetap memakai chip role biasa.
                    Box(
                        modifier = Modifier
                            .wrapContentWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f))
                            .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (showUlpOnly) {
                                Icon(
                                    imageVector = Icons.Outlined.Badge,
                                    contentDescription = "Lencana ${user.role.displayName}",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            Text(
                                text = user.role.displayName,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontSize = 11.sp
                                ),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (showUlpOnly) {
                    // Sel ULP mengikuti lebar intrinsik label/nama, dibatasi ruang tersedia;
                    // nama panjang tetap membungkus maksimal dua baris.
                    ProfilePlaceCell(
                        label = "ULP",
                        value = ulpDisplay,
                        modifier = Modifier.width(IntrinsicSize.Max),
                        testTag = "dashboard_profile_ulp"
                    )
                } else {
                    // Biller tetap melihat ULP dan wilayah berdampingan dengan lebar adaptif.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ProfilePlaceCell(
                            label = "ULP",
                            value = ulpDisplay,
                            modifier = Modifier.weight(1f, fill = false).fillMaxHeight(),
                            testTag = "dashboard_profile_ulp"
                        )
                        ProfilePlaceCell(
                            label = "WILAYAH",
                            value = regionDisplay,
                            modifier = Modifier.weight(1f, fill = false).fillMaxHeight(),
                            testTag = "dashboard_profile_wilayah"
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Online indicator
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (connectionLive) bmaxTokens().success else bmaxTokens().danger)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (connectionLive) "Online" else "Offline",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (connectionLive) bmaxTokens().success else bmaxTokens().danger,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                    }

                    // Last sync
                    Text(
                        text = "Sync: ${user.lastSync}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    )
                }
            }

            // Badge medali peringkat biller — menggantikan chip teks "Profil".
            if (user.role == UserRole.BILLER) {
                Spacer(modifier = Modifier.width(10.dp))
                BillerRankBadge(
                    rank = billerRank,
                    testTag = "dashboard_profile_rank_badge"
                )
            }
        }

    }
}

/** Sel berlabel untuk identitas ULP / Wilayah pada kartu profil dashboard. */
@Composable
private fun ProfilePlaceCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    testTag: String
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 9.dp, vertical = 6.dp)
            .testTag(testTag),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.Black,
                fontSize = 8.sp,
                letterSpacing = 0.7.sp
            ),
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(1.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                // Nama panjang otomatis memakai huruf sedikit lebih kecil agar tetap utuh
                // dalam kotaknya tanpa menggeser label atau tepi kotak.
                fontSize = if (value.length > 20) 10.5.sp else 12.sp,
                lineHeight = 14.sp
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 2. SALDO AWAL RUPIAH
 * Parameter monitoring operasional — BUKAN wallet / PPOB balance
 */
@Composable
private fun SaldoAwalRupiahCard(
    userRole: UserRole,
    amount: Long,
    saldoAwal: Long,
    terbayar: Long,
    paidCount: Int,
    unpaidCount: Int,
    period: String,
    lastUpdate: String
) {
    // Layout content-driven (wrapContentHeight) + ukuran font mengikuti lebar layar supaya
    // judul, chip, dan angka tidak pernah turun vertikal satu huruf per baris.
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("dashboard_saldo_awal_card")
    ) {
        val screenWidth = maxWidth
        val balanceTextStyle = when {
            screenWidth < 360.dp -> MaterialTheme.typography.headlineMedium
            screenWidth < 420.dp -> MaterialTheme.typography.headlineLarge
            else -> MaterialTheme.typography.displaySmall
        }
        ElectricGlassCard(
            modifier = Modifier.fillMaxWidth(),
            borderColor = MaterialTheme.colorScheme.outline,
            brush = bmaxGlassCardBrush()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                // Header: [icon + judul(weight 1f, tidak menyempit)] + [chip wrapContentWidth]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.AccountBalanceWallet,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "SALDO RPTAG PLN",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            letterSpacing = 0.6.sp,
                            fontSize = 12.sp
                        ),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    // Chip: wrapContentWidth — tidak pernah dipaksa sempit sehingga teksnya
                    // tidak mungkin turun vertikal. Bila layar terlalu sempit, Row bawah
                    // akan berpindah baris secara natural (weight judul menyerahkan ruang).
                    Box(
                        modifier = Modifier
                            .wrapContentWidth()
                            .heightIn(min = 30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.12f))
                            .border(0.8.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "Saldo Berjalan",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.secondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Nilai utama: satu baris penuh, font responsif lebar layar.
                Text(
                    text = "Rp %,d".format(amount).replace(',', '.'),
                    style = balanceTextStyle.copy(
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface,
                        letterSpacing = (-0.5).sp
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = if (period.isNotBlank()) "Periode $period" else "Periode -",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = "$unpaidCount tagihan UNPAID",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    // Hanya UNPAID yang dihitung; RP TAG PLN saja — admin dan denda tidak dihitung.
                    text = "Saldo = RP TAG PLN saja • admin dan denda tidak dihitung",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )

                // Timestamp opsional satu baris kecil di bawah, wrap natural — tidak pernah
                // dipaksa ke kolom sempit kanan (penyebab teks vertikal pada layout lama).
                if (lastUpdate.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Update $lastUpdate",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        ),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

/**
 * 3. TOTAL PELANGGAN KPI
 */
@Composable
private fun TotalPelangganSection(
    role: UserRole,
    totalCount: Int,
    paidCount: Int,
    unpaidCount: Int
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("dashboard_total_pelanggan_section")
    ) {
        Text(
            text = if (role == UserRole.BILLER) "TOTAL PELANGGAN SAYA" else "TOTAL PELANGGAN MONITORING",
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                letterSpacing = 0.8.sp
            )
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Total
            KpiMiniStatCard(
                modifier = Modifier.weight(1f),
                title = "Total",
                count = "$totalCount",
                subtext = "Tagihan",
                textColor = MaterialTheme.colorScheme.onSurface,
                borderColor = MaterialTheme.colorScheme.outline,
                bgColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                testTag = "kpi_total_cust"
            )

            // Sudah Bayar
            val paidPercent = if (totalCount > 0) ((paidCount.toFloat() / totalCount) * 100).toInt() else 0
            KpiMiniStatCard(
                modifier = Modifier.weight(1f),
                title = "Sudah Bayar",
                count = "$paidCount",
                subtext = "$paidPercent% Tercapai",
                textColor = bmaxTokens().success,
                borderColor = MaterialTheme.colorScheme.outline,
                bgColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                testTag = "kpi_paid_cust"
            )

            // Belum Bayar
            KpiMiniStatCard(
                modifier = Modifier.weight(1f),
                title = "Belum Bayar",
                count = "$unpaidCount",
                subtext = "Perlu Pantau",
                textColor = bmaxTokens().danger,
                borderColor = MaterialTheme.colorScheme.outline,
                bgColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                testTag = "kpi_unpaid_cust"
            )
        }
    }
}

@Composable
private fun KpiMiniStatCard(
    modifier: Modifier = Modifier,
    title: String,
    count: String,
    subtext: String,
    textColor: Color,
    borderColor: Color,
    bgColor: Color,
    testTag: String = ""
) {
    ElectricGlassCard(
        modifier = modifier.testTag(testTag),
        cornerRadius = 16.dp,
        borderColor = borderColor,
        backgroundColor = bgColor
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            ),
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = count,
            style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Black,
                color = textColor,
                fontSize = 20.sp
            )
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = subtext,
            style = MaterialTheme.typography.bodySmall.copy(
                color = textColor.copy(alpha = 0.85f),
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium
            ),
            maxLines = 1
        )
    }
}

/**
 * 2. HERO PERFORMA — ringkasan periode dalam satu kartu, mengikuti pola "Sales studio"
 * Cirrel: satu blok besar untuk membaca hasil, target, dan komposisi tanpa berpindah kartu.
 *
 * Kontrak angka TIDAK berubah:
 *  - Total = jumlah baris billing periode aktif (identitas: Sudah + Belum = Total),
 *  - Sudah/Belum = jumlah tagihan (bukan pelanggan unik),
 *  - Saldo RPTAG = SUM(amount) UNPAID, tanpa denda/admin.
 */
@Composable
private fun HeroPerformaCard(
    totalCount: Int,
    paidCount: Int,
    unpaidCount: Int,
    paidAmount: Long,
    saldoRptag: Long,
    period: String,
    lastUpdate: String,
    realtimeConnected: Boolean,
    animationDurationMs: Long,
    dailyCollection: DailyCollectionSummary,
    dailyCollectionLoading: Boolean,
    dailyCollectionError: Boolean,
    dailyTargetAmount: Long?,
    dailyProgressPct: Double?,
    dailyMilestone: SaldoTargetMilestone,
    onDailyCollectionClick: () -> Unit,
    onDetailClick: () -> Unit
) {
    val tokens = bmaxTokens()
    val percent = if (totalCount > 0) {
        (paidCount.toFloat() * 100f / totalCount.toFloat()).coerceIn(0f, 100f)
    } else {
        0f
    }
    val paidFraction = if (totalCount > 0) {
        paidCount.toFloat() / totalCount.toFloat()
    } else {
        0f
    }.coerceIn(0f, 1f)
    val liveColor = if (realtimeConnected) tokens.success else tokens.danger

    CirrelGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("dashboard_ringkasan_tagihan"),
        cornerRadius = 26.dp,
        contentPadding = 18.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "PERFORMA TAGIHAN",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 0.6.sp
                ),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(liveColor)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = if (realtimeConnected) "LIVE" else "OFFLINE",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = liveColor,
                    fontWeight = FontWeight.Black,
                    fontSize = 9.sp
                )
            )
            Spacer(modifier = Modifier.width(8.dp))
            PeriodPill(period)
        }
        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CirrelProgressRing(
                progress = percent / 100f,
                modifier = Modifier.size(104.dp),
                ringWidth = 9.dp,
                colors = listOf(tokens.success, tokens.secondary),
                animationDurationMs = animationDurationMs,
                label = "TERKOLEKSI"
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                HeroStatRow(
                    label = "Total tagihan",
                    value = "$totalCount",
                    color = MaterialTheme.colorScheme.onSurface,
                    testTag = "kpi_total_cust"
                )
                HeroStatRow(
                    label = "Sudah bayar",
                    value = "$paidCount",
                    color = tokens.success,
                    testTag = "kpi_paid_cust"
                )
                HeroStatRow(
                    label = "Belum bayar",
                    value = "$unpaidCount",
                    color = tokens.danger,
                    testTag = "kpi_unpaid_cust"
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "TERKOLEKSI",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        letterSpacing = 0.5.sp
                    )
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Rp %,d".format(paidAmount).replace(',', '.'),
                    style = MaterialTheme.typography.titleLarge.copy(
                        color = tokens.success,
                        fontWeight = FontWeight.Black,
                        fontSize = 22.sp
                    ).withCirrelTabularFigures(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(
                modifier = Modifier.testTag("kpi_saldo_rptag"),
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = "SALDO RPTAG",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        letterSpacing = 0.5.sp
                    )
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Rp %,d".format(saldoRptag).replace(',', '.'),
                    style = MaterialTheme.typography.titleSmall.copy(
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Black,
                        fontSize = 14.sp
                    ).withCirrelTabularFigures(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Bar komposisi: hijau = lunas, merah = belum (rasio KPI, bukan data baru).
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(tokens.danger.copy(alpha = 0.35f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(paidFraction)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(tokens.success)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HeroLegendDot(color = tokens.success, label = "$paidCount lunas")
            Spacer(modifier = Modifier.width(10.dp))
            HeroLegendDot(color = tokens.danger, label = "$unpaidCount belum")
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${percent.toInt()}% terkoleksi",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp
                ).withCirrelTabularFigures(),
                maxLines = 1
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            thickness = 0.8.dp
        )
        Spacer(modifier = Modifier.height(8.dp))
        DailyCollectionStrip(
            summary = dailyCollection,
            loading = dailyCollectionLoading,
            error = dailyCollectionError,
            targetAmount = dailyTargetAmount,
            progressPct = dailyProgressPct,
            milestone = dailyMilestone,
            onClick = onDailyCollectionClick
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (lastUpdate.isNotBlank()) "Update $lastUpdate" else "",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "Lihat Detail →",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp
                ),
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .clickable(onClick = onDetailClick)
                    .padding(horizontal = 7.dp, vertical = 4.dp)
                    .testTag("hero_performa_detail")
            )
        }
    }
}

/**
 * Strip "Hari Ini" di dalam Hero Performa.
 *
 * Total memakai [DailyCollectionSummary.paidAmount] yang mencakup SEMUA periode.
 * Progress bar memakai total tersebut terhadap target harian periode aktif; rincian
 * periode aktif vs periode lama ditampilkan agar konteksnya tidak hilang.
 */
@Composable
private fun DailyCollectionStrip(
    summary: DailyCollectionSummary,
    loading: Boolean,
    error: Boolean,
    targetAmount: Long?,
    progressPct: Double?,
    milestone: SaldoTargetMilestone,
    onClick: () -> Unit
) {
    val tokens = bmaxTokens()
    val dateLabel = SimpleDateFormat("EEE, d MMM", Locale("id", "ID")).format(Date())
    val targetAchieved = targetAmount != null && targetAmount <= 0L
    val progressColor = when {
        targetAchieved -> tokens.success
        progressPct == null -> MaterialTheme.colorScheme.onSurfaceVariant
        progressPct >= 100.0 -> tokens.success
        progressPct >= 60.0 -> tokens.warning
        else -> tokens.danger
    }
    val progressLabel = when {
        targetAchieved -> "Target tercapai"
        targetAmount == null -> "Target belum tersedia"
        targetAmount <= 0L -> "Target harian 0"
        progressPct != null -> String.format(
            Locale("id", "ID"),
            "%.0f%% target",
            progressPct
        )
        else -> "Target ${rupiahShort(targetAmount)}"
    }
    val emptyLabel = when {
        loading && !summary.hasPayments -> "Memuat pelunasan hari ini..."
        error && !summary.hasPayments -> "Data pelunasan hari ini belum tersedia"
        !summary.hasPayments -> "Belum ada pelunasan hari ini"
        else -> null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp)
            .testTag("daily_collection_strip")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.CalendarToday,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = "HARI INI • $dateLabel",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp,
                    letterSpacing = 0.4.sp
                ),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(progressColor.copy(alpha = 0.12f))
                    .border(0.7.dp, progressColor.copy(alpha = 0.3f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(
                    text = progressLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = progressColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp
                    ),
                    maxLines = 1
                )
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = TagihanCalculator.formatRupiahTagihan(summary.paidAmount),
                    style = MaterialTheme.typography.titleLarge.copy(
                        color = tokens.success,
                        fontWeight = FontWeight.Black,
                        fontSize = 19.sp
                    ).withCirrelTabularFigures(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("daily_collection_amount")
                )
                Text(
                    text = "${summary.paidCount} tagihan lunas • ${summary.paidCustomers} pelanggan",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (summary.hasOldPeriod) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Periode aktif ${rupiahShort(summary.currentPeriodAmount)} • " +
                    "periode lama ${rupiahShort(summary.oldPeriodAmount)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 8.5.sp
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("daily_collection_old_period")
            )
        }
        if (summary.hasMonthBreakdown) {
            val monthParts = buildList {
                if (summary.hasTwoMonth) add("2 bln ${rupiahShort(summary.twoMonthAmount)}")
                if (summary.hasThreeMonth) add("3 bln ${rupiahShort(summary.threeMonthAmount)}")
                if (summary.hasFourMonth) add("4 bln ${rupiahShort(summary.fourMonthAmount)}")
            }
            Text(
                text = "IRISAN • ${monthParts.joinToString(" • ")}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 8.5.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (targetAmount != null && targetAmount > 0L && progressPct != null) {
            Spacer(modifier = Modifier.height(5.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .testTag("daily_collection_progress")
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth((progressPct / 100.0).toFloat().coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(progressColor)
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Target harian ${rupiahShort(targetAmount)} • ${milestone.shortLabel}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 8.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = String.format(Locale("id", "ID"), "%.0f%%", progressPct),
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = progressColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 8.5.sp
                    ),
                    maxLines = 1
                )
            }
        } else if (targetAchieved) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "Target harian tercapai",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = tokens.success,
                    fontWeight = FontWeight.Bold,
                    fontSize = 8.5.sp
                )
            )
        } else if (targetAmount == null && !loading && !error) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "Target harian belum tersedia",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 8.5.sp
                )
            )
        }
        emptyLabel?.let { label ->
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DailyCollectionDetailDialog(
    summary: DailyCollectionSummary,
    targetAmount: Long?,
    progressPct: Double?,
    milestone: SaldoTargetMilestone,
    onDismiss: () -> Unit
) {
    val tokens = bmaxTokens()
    val dateLabel = SimpleDateFormat("EEEE, d MMMM yyyy", Locale("id", "ID")).format(Date())
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.88f)
                .testTag("dialog_daily_collection"),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "PELUNASAN HARI INI",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                letterSpacing = 0.6.sp
                            )
                        )
                        Text(
                            text = "$dateLabel • semua periode",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("TUTUP") }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = TagihanCalculator.formatRupiahTagihan(summary.paidAmount),
                    style = MaterialTheme.typography.headlineSmall.copy(
                        color = tokens.success,
                        fontWeight = FontWeight.Black
                    ).withCirrelTabularFigures(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${summary.paidCount} tagihan lunas • ${summary.paidCustomers} pelanggan",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.5.sp
                    )
                )
                Spacer(modifier = Modifier.height(12.dp))
                DailyCollectionTargetBar(
                    summary = summary,
                    targetAmount = targetAmount,
                    progressPct = progressPct,
                    milestone = milestone
                )
                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "RINCIAN PERIODE",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        fontSize = 10.sp
                    )
                )
                Spacer(modifier = Modifier.height(6.dp))
                DialogDetailRow(
                    "Periode aktif",
                    "${TagihanCalculator.formatRupiahTagihan(summary.currentPeriodAmount)} • ${summary.currentPeriodCount} tagihan"
                )
                DialogDetailRow(
                    "Periode lama",
                    "${TagihanCalculator.formatRupiahTagihan(summary.oldPeriodAmount)} • ${summary.oldPeriodCount} tagihan"
                )
                if (summary.hasTwoMonth) {
                    DialogDetailRow(
                        "IRISAN 2 bulan",
                        "${TagihanCalculator.formatRupiahTagihan(summary.twoMonthAmount)} • ${summary.twoMonthCount} tagihan"
                    )
                }
                if (summary.hasThreeMonth) {
                    DialogDetailRow(
                        "IRISAN 3 bulan",
                        "${TagihanCalculator.formatRupiahTagihan(summary.threeMonthAmount)} • ${summary.threeMonthCount} tagihan"
                    )
                }
                if (summary.hasFourMonth) {
                    DialogDetailRow(
                        "IRISAN 4 bulan",
                        "${TagihanCalculator.formatRupiahTagihan(summary.fourMonthAmount)} • ${summary.fourMonthCount} tagihan"
                    )
                }
                if (summary.irisanCount > 0) {
                    DialogDetailRow(
                        "Total IRISAN",
                        "${TagihanCalculator.formatRupiahTagihan(summary.irisanAmount)} • ${summary.irisanCount} tagihan"
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Total pelunasan mencakup semua periode. Target harian dihitung dari saldo periode aktif (${milestone.shortLabel}); periode lama tetap masuk total.",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.5.sp,
                        lineHeight = 14.sp
                    )
                )
            }
        }
    }
}

@Composable
private fun DailyCollectionTargetBar(
    summary: DailyCollectionSummary,
    targetAmount: Long?,
    progressPct: Double?,
    milestone: SaldoTargetMilestone
) {
    val tokens = bmaxTokens()
    val achieved = targetAmount != null && targetAmount <= 0L
    val progressColor = when {
        achieved -> tokens.success
        progressPct == null -> MaterialTheme.colorScheme.onSurfaceVariant
        progressPct >= 100.0 -> tokens.success
        progressPct >= 60.0 -> tokens.warning
        else -> tokens.danger
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "TARGET HARIAN • ${milestone.shortLabel}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp
                )
            )
            Text(
                text = when {
                    achieved -> "TERCAPAI"
                    targetAmount == null -> "BELUM TERSEDIA"
                    targetAmount <= 0L -> "0"
                    progressPct != null -> String.format(Locale("id", "ID"), "%.0f%%", progressPct)
                    else -> "-"
                },
                style = MaterialTheme.typography.labelSmall.copy(
                    color = progressColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp
                )
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = if (targetAmount != null) TagihanCalculator.formatRupiahTagihan(targetAmount) else "-",
            style = MaterialTheme.typography.titleMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            ).withCirrelTabularFigures()
        )
        if (targetAmount != null && targetAmount > 0L && progressPct != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth((progressPct / 100.0).toFloat().coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(progressColor)
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "Sisa target ${TagihanCalculator.formatRupiahTagihan((targetAmount - summary.paidAmount).coerceAtLeast(0L))}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
        }
    }
}

/** Format ringkas untuk rincian di strip agar tidak mendorong layout. */
private fun rupiahShort(value: Long): String {
    val safe = value.coerceAtLeast(0L)
    return when {
        safe >= 1_000_000_000L -> "Rp %.1f M".format(Locale("id", "ID"), safe / 1_000_000_000.0)
        safe >= 1_000_000L -> "Rp %.1f jt".format(Locale("id", "ID"), safe / 1_000_000.0)
        safe >= 1_000L -> "Rp %.0f rb".format(Locale("id", "ID"), safe / 1_000.0)
        else -> TagihanCalculator.formatRupiahTagihan(safe)
    }
}

/** Satu baris KPI hero: label kiri, angka tabular tebal di kanan. */
@Composable
private fun HeroStatRow(
    label: String,
    value: String,
    color: Color,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            ),
            maxLines = 1
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                color = color,
                fontWeight = FontWeight.Black,
                fontSize = 18.sp
            ).withCirrelTabularFigures(),
            maxLines = 1
        )
    }
}

/** Titik legenda kecil untuk bar komposisi hero. */
@Composable
private fun HeroLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium
            ),
            maxLines = 1
        )
    }
}

/** Pill periode di header hero (mis. "November 2026"). */
@Composable
private fun PeriodPill(period: String) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.CalendarMonth,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(11.dp)
        )
        Spacer(modifier = Modifier.width(3.dp))
        Text(
            text = if (period.isBlank()) "Periode -" else period,
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.Bold,
                fontSize = 9.sp
            ),
            maxLines = 1
        )
    }
}

/**
 * 3. ANTREAN TINDAKAN — padanan "Packing queue" Cirrel untuk operasional tagihan:
 * maksimal tiga pelanggan UNPAID dengan nominal terbesar, satu ketukan menuju daftar
 * pelanggan yang sudah terfilter RBM/kategori. Data dari [scopedCustomers] (cache yang
 * sudah diskop ke biller + periode aktif) — bukan query baru.
 */
@Composable
private fun ActionQueueCard(
    customers: List<CustomerEntity>,
    unpaidCount: Int,
    period: String,
    onOpenAll: () -> Unit,
    onOpenFiltered: (rbm: String, category: String) -> Unit
) {
    val priority = remember(customers) {
        customers.asSequence()
            .filter { it.hasBilling && !it.isPaid }
            .sortedByDescending { it.billAmount }
            .take(3)
            .toList()
    }

    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("dashboard_action_queue"),
        cornerRadius = 20.dp,
        borderColor = MaterialTheme.colorScheme.outline,
        brush = bmaxGlassCardBrush()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Bolt,
                contentDescription = null,
                tint = bmaxTokens().warning,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "PERLU TINDAKAN",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        letterSpacing = 0.6.sp
                    ),
                    maxLines = 1
                )
                Text(
                    text = "Prioritas penagihan $period",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.5.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(bmaxTokens().danger.copy(alpha = 0.14f))
                    .border(
                        0.8.dp,
                        bmaxTokens().danger.copy(alpha = 0.30f),
                        RoundedCornerShape(8.dp)
                    )
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "$unpaidCount",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = bmaxTokens().danger,
                        fontWeight = FontWeight.Black,
                        fontSize = 11.sp
                    ).withCirrelTabularFigures(),
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenAll)
                    .padding(horizontal = 8.dp)
                    .testTag("dashboard_action_queue_view_all"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Lihat semua",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    ),
                    maxLines = 1
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))

        if (priority.isEmpty()) {
            // Cache pelanggan bisa belum terisi walau KPI server sudah memuat tagihan UNPAID.
            // Jangan tampilkan "semua lunas" pada kondisi itu — beri status menunggu sinkronisasi.
            val waitingSync = unpaidCount > 0
            val stateColor = if (waitingSync) bmaxTokens().warning else bmaxTokens().success
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(stateColor.copy(alpha = 0.10f))
                    .border(
                        0.8.dp,
                        stateColor.copy(alpha = 0.28f),
                        RoundedCornerShape(14.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (waitingSync) Icons.Default.Sync else Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = stateColor,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = if (waitingSync) "Menunggu sinkronisasi" else "Tidak ada tunggakan",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = stateColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    )
                    Text(
                        text = if (waitingSync) {
                            "$unpaidCount tagihan belum tampil di perangkat. Buka daftar pelanggan."
                        } else {
                            "Semua tagihan periode ini sudah lunas."
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    )
                }
            }
        } else {
            priority.forEachIndexed { index, customer ->
                if (index > 0) Spacer(modifier = Modifier.height(6.dp))
                ActionQueueRow(
                    customer = customer,
                    index = index,
                    onClick = {
                        onOpenFiltered(
                            customer.rbm?.takeIf { it.isNotBlank() } ?: "Semua RBM",
                            actionCategoryLabel(customer.category)
                        )
                    }
                )
            }
        }
    }
}

/** Satu baris antrean: avatar inisial, identitas, nominal, dan chevron aksi. */
@Composable
private fun ActionQueueRow(
    customer: CustomerEntity,
    index: Int,
    onClick: () -> Unit
) {
    val categoryColor = bmaxCategoryColor(customer.category)
    val categoryTextColor = bmaxCategoryTextColor(customer.category)
    val initial = customer.name.trim().take(1).uppercase().ifBlank { "?" }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(0.8.dp, categoryColor.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 10.dp, vertical = 9.dp)
            .testTag("dashboard_action_queue_item_$index"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(categoryColor.copy(alpha = 0.18f))
                .border(1.dp, categoryColor.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleSmall.copy(
                    color = categoryTextColor,
                    fontWeight = FontWeight.Black,
                    fontSize = 15.sp
                )
            )
        }
        Spacer(modifier = Modifier.width(9.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = customer.name.ifBlank { "Pelanggan" },
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = buildString {
                    append("IDPEL ").append(customer.id.ifBlank { "-" })
                    customer.rbm?.takeIf { it.isNotBlank() }?.let { append(" • ").append(it) }
                },
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.5.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = actionCategoryLabel(customer.category),
                style = MaterialTheme.typography.labelSmall.copy(
                    color = categoryTextColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                ),
                maxLines = 1
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "Rp %,d".format(customer.billAmount).replace(',', '.'),
                style = MaterialTheme.typography.titleSmall.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Black,
                    fontSize = 15.sp
                ).withCirrelTabularFigures(),
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Tindak",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.5.sp
                ),
                maxLines = 1
            )
        }
        Spacer(modifier = Modifier.width(2.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
            contentDescription = "Tindak lanjut",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp)
        )
    }
}

/** Label kategori yang dipakai filter Pelanggan (Preventif/Korektif/Irisan). */
private fun actionCategoryLabel(raw: String): String = when (raw.trim().uppercase()) {
    "KOREKTIF" -> "Korektif"
    "IRISAN" -> "Irisan"
    "PREVENTIF" -> "Preventif"
    else -> raw.trim().ifBlank { "Tagihan" }
        .lowercase(Locale.getDefault())
        .replaceFirstChar { it.uppercase() }
}

/**
 * 3. STATUS OPERASIONAL — 4 chip ringkas (Preventif / Korektif / Irisan / PDIL).
 * Ketuk kartu membuka bottom sheet berisi widget RBM lengkap + drill-down Detail Penugasan.
 */
@Composable
private fun StatusOperasionalSection(
    preventifCount: Long,
    korektifCount: Long,
    irisanCount: Long,
    tagihanCount: Int,
    /** Chip Tagihan → halaman TAGIHAN (daftar invoice), bukan langsung cetak. */
    onNavigateToInvoiceList: () -> Unit,
    onOpenDetail: () -> Unit
) {
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clickable(onClick = onOpenDetail)
            .testTag("dashboard_status_operasional"),
        cornerRadius = 18.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Engineering,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "STATUS OPERASIONAL",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 0.6.sp
                ),
                modifier = Modifier.weight(1f),
                maxLines = 1
            )
            Text(
                text = "Lihat Detail",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.SemiBold
                )
            )
            Spacer(modifier = Modifier.width(2.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(14.dp)
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        // Empat tile satu baris: Preventif / Korektif / Irisan / Tagihan (versi sebelumnya —
        // kembali menggantikan PDIL sesuai permintaan). Tile Tagihan membuka halaman TAGIHAN
        // (daftar invoice), bukan langsung halaman cetak.
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusChip(
                "Preventif", preventifCount, "tugas aktif", bmaxTokens().success,
                bmaxTokens().onSuccessContainer, Modifier.weight(1f)
            )
            StatusChip(
                "Korektif", korektifCount, "tugas aktif", bmaxTokens().warning,
                bmaxTokens().onWarningContainer, Modifier.weight(1f)
            )
            StatusChip(
                "Irisan", irisanCount, "tugas aktif", bmaxTokens().danger,
                bmaxTokens().onDangerContainer, Modifier.weight(1f)
            )
            StatusChip(
                label = "Tagihan",
                count = tagihanCount.toLong(),
                subtext = "daftar invoice",
                color = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f).testTag("chip_menu_tagihan"),
                onClick = onNavigateToInvoiceList
            )
        }
    }
}

/**
 * Chip ringkas status operasional. Ukurannya diperkecil mengikuti desain satu layar
 * (menu operasional kecil & padat). Bila [onClick] diberikan, chip menjadi tombol
 * mandiri — ketukan tidak diteruskan ke kartu induk ("Lihat Detail").
 */
@Composable
private fun StatusChip(
    label: String,
    count: Long,
    subtext: String,
    color: Color,
    contentColor: Color = color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.10f))
            .border(0.8.dp, color.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                color = contentColor,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp
            ),
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(1.dp))
        CirrelTabularNumber(
            text = "$count",
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Black,
                fontSize = 17.sp
            ),
            color = contentColor,
            maxLines = 1
        )
        Text(
            text = subtext,
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp
            ),
            maxLines = 1
        )
    }
}
/**
 * 4. RANGKING BILLER (Dua Kategori: Per Wilayah & Per ULP)
 */
@Composable
private fun RangkingBillerDashboardSection(
    rankingsWilayah: List<BillerRankingItem>,
    onNavigateToRanking: () -> Unit
) {
    // Peringkat cukup satu dimensi: per Wilayah (UP3). Tab "Per ULP Unit" dihapus karena
    // tidak dipakai operasional; sumber data ranking dashboard kini satu jalur yang sama.
    val currentRankings = rankingsWilayah
    val top3 = currentRankings.take(3)
    val restOfRankings = currentRankings.drop(3).take(3)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("dashboard_rangking_biller_section")
    ) {
        // Section Header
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
                    Icon(
                        imageVector = Icons.Default.EmojiEvents,
                        contentDescription = "Ranking Icon",
                        tint = bmaxTokens().onMedal,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "RANGKING BILLER",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.primary,
                            letterSpacing = 1.sp,
                            fontSize = 15.sp
                        )
                    )
                    Text(
                        text = "Kinerja Terbaik Berdasarkan Wilayah (UP3)",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    )
                }
            }

            TextButton(
                onClick = onNavigateToRanking,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.testTag("btn_dashboard_lihat_ranking_lengkap")
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Lihat Semua",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp
                        )
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Tab toggle dihapus — peringkat cukup per Wilayah (UP3).

        Spacer(modifier = Modifier.height(2.dp))

        // Top 3 Podium Cards (Rank 1 Highlighted, Rank 2 & 3 Side by Side)
        if (top3.isNotEmpty()) {
            val rank1 = top3[0]
            DashboardPodiumPrimaryCard(item = rank1, onCardClick = onNavigateToRanking)

            if (top3.size >= 2) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val rank2 = top3[1]
                    DashboardPodiumSecondaryCard(
                        modifier = Modifier.weight(1f),
                        item = rank2,
                        rankNumber = 2,
                        badgeColor = bmaxTokens().medalSilver,
                        badgeBg = bmaxTokens().medalSilver.copy(alpha = 0.2f),
                        onCardClick = onNavigateToRanking
                    )

                    if (top3.size >= 3) {
                        val rank3 = top3[2]
                        DashboardPodiumSecondaryCard(
                            modifier = Modifier.weight(1f),
                            item = rank3,
                            rankNumber = 3,
                            badgeColor = bmaxTokens().medalBronze,
                            badgeBg = bmaxTokens().medalBronze.copy(alpha = 0.2f),
                            onCardClick = onNavigateToRanking
                        )
                    }
                }
            }
        }

        // Rest of the ranks (#4 to #6)
        if (restOfRankings.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                restOfRankings.forEach { item ->
                    DashboardRankingListRow(item = item, onCardClick = onNavigateToRanking)
                }
            }
        }
    }
}

/**
 * Top Rank #1 Champion Podium Card
 */
@Composable
private fun DashboardPodiumPrimaryCard(
    item: BillerRankingItem,
    onCardClick: () -> Unit
) {
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_podium_rank_1"),
        borderColor = MaterialTheme.colorScheme.outline,
        brush = if (LocalIsDarkTheme.current) bmaxGlassCardBrush()
        else bmaxGlassCardBrush(),
        onClick = onCardClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(bmaxTokens().medalGold, bmaxTokens().medalGold.copy(alpha = 0.8f))
                            )
                        )
                        .border(1.5.dp, bmaxTokens().medalGold.copy(alpha = 0.55f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "🥇",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 20.sp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = bmaxTokens().textPrimary,
                                fontSize = 14.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(bmaxTokens().medalGold.copy(alpha = 0.22f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "#1 TOP",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = bmaxTokens().medalGold,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 9.sp
                                )
                            )
                        }
                    }

                    Text(
                        text = "${item.unitOrWilayah} • ID: ${item.billerId}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = bmaxTokens().medalGold.copy(alpha = 0.85f),
                            fontSize = 11.sp
                        )
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "%.1f Pts".format(item.score),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Black,
                        color = bmaxTokens().medalGold,
                        fontSize = 15.sp
                    )
                )
                Text(
                    text = "CR: %.1f%%".format(item.collectionRate),
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = bmaxTokens().success,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = bmaxTokens().medalGold.copy(alpha = 0.25f), thickness = 0.8.dp)
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Terkumpul:",
                    style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                )
                Text(
                    text = "Rp %,d".format(item.totalCollected).replace(',', '.'),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = bmaxTokens().medalGold,
                        fontSize = 13.sp
                    )
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Transaksi:",
                    style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                )
                Text(
                    text = "${item.transactions} Tx",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp
                    )
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "Kunjungan:",
                    style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                )
                Text(
                    text = "${item.visitCount} Lokasi",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = bmaxTokens().success,
                        fontSize = 12.sp
                    )
                )
            }
        }
    }
}

/**
 * Secondary Podium Card (Rank 2 & Rank 3)
 */
@Composable
private fun DashboardPodiumSecondaryCard(
    modifier: Modifier = Modifier,
    item: BillerRankingItem,
    rankNumber: Int,
    badgeColor: Color,
    badgeBg: Color,
    onCardClick: () -> Unit
) {
    val medalEmoji = if (rankNumber == 2) "🥈" else "🥉"

    ElectricGlassCard(
        modifier = modifier.testTag("dashboard_podium_rank_$rankNumber"),
        borderColor = badgeColor.copy(alpha = 0.5f),
        brush = bmaxGlassCardBrush(),
        onClick = onCardClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(badgeBg)
                        .border(1.dp, badgeColor.copy(alpha = 0.6f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = medalEmoji,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 14.sp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "#$rankNumber",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Black,
                        color = badgeColor,
                        fontSize = 12.sp
                    )
                )
            }

            Text(
                text = "%.1f%%".format(item.collectionRate),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = bmaxTokens().success,
                    fontSize = 11.sp
                )
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = item.name,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Text(
            text = item.unitOrWilayah,
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Rp %,d".format(item.totalCollected).replace(',', '.'),
            style = MaterialTheme.typography.bodySmall.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                fontSize = 11.sp
            )
        )
    }
}

/**
 * Clean List Row for Ranks #4, #5, #6
 */
@Composable
private fun DashboardRankingListRow(
    item: BillerRankingItem,
    onCardClick: () -> Unit
) {
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_ranking_row_${item.rank}"),
        borderColor = MaterialTheme.colorScheme.outline,            brush = Brush.horizontalGradient(
                listOf(
                    bmaxTokens().card.copy(alpha = 0.90f),
                    bmaxTokens().surfaceVariant.copy(alpha = 0.90f)
                )
            ),
        onClick = onCardClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${item.rank}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 11.sp
                        )
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = item.unitOrWilayah,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "Rp %,d".format(item.totalCollected).replace(',', '.'),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 11.sp
                        )
                    )
                    Text(
                        text = "CR: %.1f%% • %.1f Pts".format(item.collectionRate, item.score),
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = bmaxTokens().success,
                            fontSize = 9.sp
                        )
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * 5. RINGKASAN MONITORING CARD
 */
@Composable
private fun RingkasanMonitoringCard(
    totalCustomers: Int,
    totalBill: Long,
    paidBill: Long,
    unpaidBill: Long,
    collectionRate: Double
) {
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("dashboard_ringkasan_monitoring_card"),
        borderColor = MaterialTheme.colorScheme.outline,
        brush = bmaxGlassCardBrush()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Assessment,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "RINGKASAN MONITORING",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        letterSpacing = 0.8.sp,
                        fontSize = 14.sp
                    )
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(bmaxTokens().success.copy(alpha = 0.16f))
                    .border(1.dp, bmaxTokens().success.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "Rate: %.1f%%".format(collectionRate),
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = bmaxTokens().success,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Grid Summary Rows
        SummaryKpiRow(label = "TOTAL PELANGGAN", value = "$totalCustomers", isBold = true)
        Spacer(modifier = Modifier.height(6.dp))
        SummaryKpiRow(label = "TOTAL TAGIHAN", value = "Rp %,d".format(totalBill).replace(',', '.'), isBold = true)
        Spacer(modifier = Modifier.height(6.dp))
        SummaryKpiRow(label = "SUDAH BAYAR", value = "Rp %,d".format(paidBill).replace(',', '.'), valueColor = bmaxTokens().success)
        Spacer(modifier = Modifier.height(6.dp))
        SummaryKpiRow(label = "BELUM BAYAR", value = "Rp %,d".format(unpaidBill).replace(',', '.'), valueColor = bmaxTokens().danger)
        Spacer(modifier = Modifier.height(6.dp))
        SummaryKpiRow(label = "COLLECTION RATE", value = "%.1f%%".format(collectionRate), valueColor = MaterialTheme.colorScheme.secondary, isBold = true)
    }
}

@Composable
private fun SummaryKpiRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    isBold: Boolean = false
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
                fontSize = 12.sp,
                fontWeight = if (isBold) FontWeight.SemiBold else FontWeight.Normal
            )
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = valueColor,
                fontWeight = if (isBold) FontWeight.Black else FontWeight.Bold,
                fontSize = 13.sp
            )
        )
    }
}

/**
 * 6. PROGRESS MONITORING VISUAL
 */
@Composable
private fun ProgressMonitoringVisualCard(
    prevProgress: Int,
    korProgress: Int,
    irisanProgress: Int
) {
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("dashboard_progress_monitoring_visual"),
        borderColor = MaterialTheme.colorScheme.outline
    ) {
        Text(
            text = "MONITORING PROGRESS",
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                letterSpacing = 0.8.sp
            )
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Preventif Progress Bar
        CategoryProgressBar(
            label = "Preventif",
            percent = prevProgress,
            barColor = bmaxCategoryColor("Preventif")
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Korektif Progress Bar
        CategoryProgressBar(
            label = "Korektif",
            percent = korProgress,
            barColor = bmaxCategoryColor("Korektif")
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Irisan Progress Bar
        CategoryProgressBar(
            label = "Irisan",
            percent = irisanProgress,
            barColor = bmaxCategoryColor("Irisan")
        )
    }
}

@Composable
private fun CategoryProgressBar(
    label: String,
    percent: Int,
    barColor: Color
) {
    val animatedWidth by animateFloatAsState(
        targetValue = (percent / 100f).coerceIn(0f, 1f),
        label = "progress_bar_$label"
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            )
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = barColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            )
        }
        Spacer(modifier = Modifier.height(5.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(barColor)
            )
        }
    }
}

/**
 * 7. PRIORITAS TINDAK LANJUT
 */
/**
 * 4. AKTIVITAS TERBARU — hasil inquiry status pembayaran yang berakhir LUNAS.
 *
 * Sumber: event Realtime `public.billings` (status PAID), audit inquiry PAID
 * (`pitu_inquiry_audit`), dan riwayat pembayaran cache perangkat. Setiap baris menampilkan
 * identitas pelanggan, nominal RPTAG, serta TANGGAL dan JAM hasil inquiry. Tidak ada
 * tabel/kolom baru dan tidak ada penulisan database.
 */
@Composable
private fun AktivitasTerbaruCard(
    paidInquiries: List<PaidInquiryEvent>,
    realtimeConnected: Boolean
) {
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("dashboard_aktivitas_terbaru"),
        borderColor = MaterialTheme.colorScheme.outline
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "AKTIVITAS TERBARU",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        letterSpacing = 0.8.sp
                    )
                )
            }

            Text(
                text = if (realtimeConnected) "Live Log" else "Riwayat",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = if (realtimeConnected) bmaxTokens().success else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (paidInquiries.isEmpty()) {
            Text(
                text = "Belum ada hasil inquiry LUNAS. Status akan muncul otomatis begitu " +
                    "pembayaran pelanggan tercatat di server.",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
            )
        } else {
            // Maks 5 hasil terbaru: LUNAS + tanggal & jam (waktu perangkat/server yang sama
            // dengan notifikasi push).
            paidInquiries.take(5).forEachIndexed { index, event ->
                if (index > 0) Spacer(modifier = Modifier.height(8.dp))
                ActivityFeedItem(
                    time = event.timeLabel,
                    date = event.dateLabel,
                    // Nama pelanggan SELALU nama asli (displayName tidak pernah memakai
                    // UUID billings) — IDPEL tampil pada baris "desc" di bawahnya.
                    name = event.displayName,
                    desc = buildString {
                        append("LUNAS")
                        if (event.displayId.isNotBlank()) append(" • IDPEL ").append(event.displayId)
                        append(" • ")
                        if (event.amount > 0L) {
                            append("Rp ").append("%,d".format(event.amount).replace(',', '.'))
                        } else {
                            // PAID_NO_AMOUNT: status lunas sah, nominal belum tersedia.
                            append("Nominal belum tersedia")
                        }
                    },
                    badgeText = "Lunas",
                    badgeColor = bmaxTokens().success
                )
            }
        }
    }
}

@Composable
private fun ActivityFeedItem(
    time: String,
    name: String,
    desc: String,
    badgeText: String,
    badgeColor: Color,
    date: String = ""
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .border(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = time,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                ).withCirrelTabularFigures()
            )
            if (date.isNotBlank()) {
                Text(
                    text = date,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    ),
                    maxLines = 1
                )
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 13.sp
                )
            )
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                ).withCirrelTabularFigures(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(badgeColor.copy(alpha = 0.2f))
                .border(1.dp, badgeColor.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
            Text(
                text = badgeText,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = badgeColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
            )
        }
    }
}

/**
 * 9. QUICK ACTION (OPERATIONAL SHORTCUTS + PPOB)
 */
@Composable
private fun QuickActionsSection(
    role: UserRole,
    onNavigateToCustomers: () -> Unit,
    onNavigateToMonitoring: () -> Unit,
    onNavigateToMapping: () -> Unit,
    onNavigateToPdil: () -> Unit,
    onNavigateToRanking: () -> Unit,
    onNavigateToSync: () -> Unit,
    onNavigateToPpob: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("dashboard_quick_actions")
    ) {
        Text(
            text = "MENU OPERASIONAL CEPAT",
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                letterSpacing = 0.8.sp
            )
        )

        Spacer(modifier = Modifier.height(8.dp))

        // 3+2: tiga aksi utama di baris pertama, dua aksi pendukung di baris kedua. Tile lebih
        // lega daripada lima kolom sejajar agar dashboard tidak terasa seperti bento padat.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            QuickActionItem(
                title = "Pelanggan",
                icon = Icons.Default.People,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
                onClick = onNavigateToCustomers
            )
            QuickActionItem(
                title = "Mapping",
                icon = Icons.Default.Map,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f),
                onClick = onNavigateToMapping
            )
            QuickActionItem(
                title = "PDIL",
                icon = Icons.Default.EditNote,
                color = bmaxTokens().warning,
                modifier = Modifier.weight(1f),
                onClick = onNavigateToPdil
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            QuickActionItem(
                title = "Laporan",
                icon = Icons.Default.Leaderboard,
                color = bmaxTokens().success,
                modifier = Modifier.weight(1f),
                onClick = onNavigateToRanking
            )
            QuickActionItem(
                title = "Sync Data",
                icon = Icons.Default.Sync,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f),
                onClick = onNavigateToSync
            )
            QuickActionItem(
                title = "PPOB",
                icon = Icons.Default.Lightbulb,
                color = bmaxTokens().warning,
                modifier = Modifier.weight(1f),
                onClick = onNavigateToPpob
            )
        }
    }
}

@Composable
private fun QuickActionItem(
    title: String,
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    // Tile 3+2 lebih lega; label 12 sp dan tinggi sentuh tetap di atas 48 dp.
    Box(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
            .border(0.8.dp, color.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(color.copy(alpha = 0.15f))
                    .border(0.8.dp, color.copy(alpha = 0.3f), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = color,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp,
                    lineHeight = 14.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

