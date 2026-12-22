package com.example.ui.screens.payment

import android.widget.Toast
import com.example.util.TagihanCalculator
import androidx.compose.material3.MaterialTheme

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.entity.CustomerEntity
import com.example.data.repository.BmaxRepository
import com.example.data.repository.DataSyncManager
import com.example.data.repository.RefreshEvent
import com.example.ui.components.BmaxSmallChip
import com.example.ui.components.BmaxStatusTone
import com.example.ui.components.BillingComparisonIndicator
import com.example.ui.components.CompactSmartFilter
import com.example.ui.components.ElectricGlassCard
import com.example.ui.components.FilterChipRow
import com.example.ui.components.statusToneColor
import com.example.ui.theme.*
import com.example.util.GlobalSearchScope
import com.example.util.OperationalListOrder
import com.example.util.BillingPeriod
import kotlinx.coroutines.delay

/**
 * Helper to assign deterministic RBM code based on customer ID
 */
fun getCustomerRbm(customer: CustomerEntity): String =
    customer.rbm?.trim().takeUnless { it.isNullOrBlank() } ?: "RBM -"

/**
 * Nomor invoice (format INV/PLN/<periode>/<6 digit IDPEL>) adalah SATU-SATUNYA bentuk yang
 * dipecah; kata kunci lain dipakai apa adanya supaya "R1/450" tetap utuh sebagai tarif/daya.
 *
 * Fungsi ini dipakai di DUA tempat: saat komposisi DAN di dalam collector refresh berjala —
 * membaca nilai `searchQuery` dari state setiap kali dipanggil, sehingga hasil pencarian tidak
 * pernah ditimpa oleh refresh berkala dengan kata kunci lama (terbukti di perangkat
 * 2026-10-13: setelah pencarian "ARIPIN" berhasil, polling DataSyncManager memuat ulang daftar
 * dengan query kosong sehingga hasil kembali penuh walau kotak pencarian masih terisi).
 */
fun normalizeInvoiceSearchQuery(raw: String): String {
    val text = raw.trim()
    return if (text.uppercase().startsWith("INV") && text.contains("/")) {
        text.substringAfterLast("/").trim()
    } else {
        text
    }
}

fun getInvoiceNumber(customer: CustomerEntity): String {
    // Periode rangkap IRISAN ("202608,202609") memakai periode BERJALAN untuk nomor invoice;
    // periode tunggal tetap apa adanya sehingga nomor invoice lama tidak berubah.
    val periodCode = customer.billPeriod.split(',').last().trim().replace(" ", "").replace("/", "")
    val lastSix = customer.id.takeLast(6)
    return "INV/PLN/$periodCode/$lastSix"
}

@Composable
fun InvoicePaymentListScreen(
    repository: BmaxRepository,
    onInvoiceClick: (String) -> Unit,
    onNavigateToHistory: (() -> Unit)? = null,
    onBackClick: (() -> Unit)? = null,
    onPayClick: (String) -> Unit = {}
) {
    // ---------------------------------------------------------------------------------
    // Sumber daftar invoice = tabel `billings` periode aktif, di-scope ke biller yang login.
    // Filter RBM dan kategori DIKIRIM KE DATABASE (bukan disaring di UI), dan TOTAL diambil dari
    // count database. Dengan begitu seluruh tagihan periode tidak pernah berhenti di 100 baris pertama dan
    // filter benar-benar mewakili seluruh periode, bukan cuma halaman yang sedang tampil.
    // ---------------------------------------------------------------------------------
    val realtimeConnected by repository.realtimeStatusConnected.collectAsState()
    val lastRealtimeUpdate by repository.lastRealtimeStatusUpdate.collectAsState()
    val realtimeAppliedCount by repository.realtimeStatusAppliedCount.collectAsState()
    val invoiceRows by repository.invoicePage.collectAsState()
    val invoiceTotal by repository.invoiceTotal.collectAsState()
    val invoiceLoading by repository.invoiceLoading.collectAsState()
    val invoiceError by repository.invoiceError.collectAsState()
    val invoiceSummary by repository.invoiceSummary.collectAsState()
    val activePeriod by repository.activeBillingPeriod.collectAsState()
    val context = LocalContext.current

    // rememberSaveable: filter/pencarian/halaman selamat saat pindah tab & ganti tema
    // (screen keluar-masuk composition) maupun rekonfigurasi — tidak reset ke awal.
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategoryFilter by rememberSaveable { mutableStateOf("Semua") }
    var selectedStatusFilter by rememberSaveable { mutableStateOf("Semua Status") }
    var currentPage by rememberSaveable { mutableStateOf(0) }
    // Periode yang dilihat: bulan berjalan (default) atau bulan tepat sebelumnya.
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
    // Filter compact: kategori selalu terlihat; status & langkah di Filter Lainnya.
    val categoryFilterOptions = listOf("Semua", "Preventif", "Korektif", "Irisan")
    val statusFilterOptions = listOf("Semua Status", "Belum Lunas", "Lunas")
    val pageSize = 100

    // LANGKAH PDIL (edit langkah di PDIL): satu filter kecil "Langkah PDIL" (toggle).
    // Aktif = hanya tagihan milik pelanggan yang sudah dipasangi langkah; non-aktif = semua
    // tagihan periode aktif. Nilai langkah disimpan server-side (customer_steps).
    var langkahFilterAktif by rememberSaveable { mutableStateOf(false) }
    val customerSteps by repository.customerSteps.collectAsState()
    LaunchedEffect(Unit) {
        runCatching { repository.reloadCustomerSteps() }
    }
    val langkahCount = remember(customerSteps) { customerSteps.size }
    val extraFilterCount = listOf(
        selectedStatusFilter != "Semua Status",
        langkahFilterAktif
    ).count { it }
    fun langkahValueOfInvoice(c: CustomerEntity): Int? =
        c.serverId?.trim()?.takeIf { it.isNotBlank() }?.let { customerSteps[it] }

    // Identitas pelanggan server (UUID customers.id) untuk penyaringan di DATABASE: tagihan
    // disaring lewat customer_id IN (pelanggan berlangkah) sehingga pagination & ringkasan
    // mengikuti langkah di seluruh periode — bukan hanya 100 baris halaman aktif.
    val activeLangkahCustomerIds: List<String>? =
        remember(langkahFilterAktif, customerSteps) {
            // FIX 2026-10-27: urutan dikirim menurut NILAI langkah (1..N), bukan urutan UUID —
            // supaya daftar yang difilter berjalan urut dari langkah pertama sampai akhir.
            if (langkahFilterAktif) OperationalListOrder.orderedLangkahCustomerIds(customerSteps) else null
        }

    // Nomor invoice dipecah (INV/PLN/<periode>/<6 digit IDPEL>); kata kunci lain dipakai apa
    // adanya supaya "R1/450" tetap utuh sebagai tarif/daya.
    val customerQuery = remember(searchQuery) { normalizeInvoiceSearchQuery(searchQuery) }
    val searchActive = customerQuery.isNotEmpty()
    // true = RPC pencarian lintas-biller (phase_68) ada di server; false = belum dipasang;
    // null = belum pernah dicoba. Dipakai untuk menyatakan cakupan pencarian apa adanya.
    val globalSearchSupported by repository.globalCustomerSearchAvailable.collectAsState()

    // Pencarian global (tanpa filter billing) hanya memuat 200 baris pertama dari RPC.
    // Filter kategori/status/langkah memakai jalur scoped yang menghitung seluruh baris.
    val globalLimitActive = GlobalSearchScope.isLimitedGlobalSearch(
        searchActive = searchActive,
        hasBillingFilter = selectedCategoryFilter != "Semua" ||
            selectedStatusFilter != "Semua Status" ||
            langkahFilterAktif,
        rpcAvailable = globalSearchSupported
    )

    // LIMIT (fix 2026-10-27): saat filter langkah aktif, ambil SELURUH baris pelanggan
    // berlangkah (maks 500) dalam satu eksekusi supaya bisa diurutkan menurut nilai langkah
    // (1..N) tanpa terpotong batas halaman 100. Filter lain tetap pagination normal 100.
    val langkahLimit = if (langkahFilterAktif && !activeLangkahCustomerIds.isNullOrEmpty())
        maxOf(pageSize, activeLangkahCustomerIds.size).coerceAtMost(500)
    else pageSize

    // URUTAN DAFTAR (fix 2026-10-27): kelompok kode RBM (A→E) lalu nama; saat filter langkah
    // aktif urutan mengikuti nilai langkah; saat pencarian global data milik biller ini dulu.
    val currentUser by repository.currentUser.collectAsState()
    val ownBillerId = if (currentUser.role == com.example.data.repository.UserRole.BILLER) currentUser.id else null
    val filteredInvoices = remember(invoiceRows, langkahFilterAktif, customerSteps, customerQuery, ownBillerId) {
        when {
            // Kunci sortir dihitung sekali per baris; lihat OperationalListOrder.
            langkahFilterAktif -> OperationalListOrder.sortedByLangkahThenName(invoiceRows, customerSteps)
            searchActive -> OperationalListOrder.sortedBySearchOrder(invoiceRows, ownBillerId)
            else -> OperationalListOrder.sortedByRbmThenName(invoiceRows)
        }
    }

    // Indikator NAIK/TURUN per kartu tagihan (hanya periode berjalan).
    val comparisons by repository.customerComparisons.collectAsState()
    val comparisonIds = remember(filteredInvoices, periodActive) {
        if (periodActive) emptyList()
        else filteredInvoices.take(200).map { it.id.trim() }.filter { it.isNotBlank() }.distinct()
    }
    LaunchedEffect(comparisonIds, activePeriod) {
        if (comparisonIds.isEmpty()) return@LaunchedEffect
        delay(250)
        repository.loadComparisonForCustomers(filteredInvoices.take(200))
    }

    // Ketikan langsung mencari (jeda singkat 300 ms agar tidak menembak query tiap karakter).
    // Saat ada kata kunci, pencarian bersifat GLOBAL — mencakup pelanggan seluruh biller.
    //
    // EDGE-CASE 2026-10-28 (tap pertama Langkah PDIL): setiap TAP memutar anggota intransition;
    // sistem menyimpan hasil 1-2-...  bukan menampilkan semua langkah — bila tombol [Langkah
    // PDIL] disentuh PERTAMA kali, hal yang ditampilkan 14 Inv (bukan 1280 Inv) —
    // sehingga pemuatan tetap bener di semua kondisi.
    LaunchedEffect(selectedCategoryFilter, selectedStatusFilter, langkahFilterAktif, customerQuery, currentPage, activePeriod, effectiveViewPeriod, customerSteps) {
        if (searchActive) delay(300)
        repository.loadInvoicePage(
            category = selectedCategoryFilter.takeUnless { it == "Semua" },
            status = selectedStatusFilter.takeUnless { it == "Semua Status" }?.let { if (it == "Lunas") "PAID" else "UNPAID" },
            query = customerQuery,
            limit = langkahLimit,
            offset = currentPage * langkahLimit,
            customerIds = activeLangkahCustomerIds,
            period = effectiveViewPeriod
        )
    }

    // Halaman direset dari handler filter/pencarian (bukan efek terpisah) supaya perubahan
    // filter hanya memicu SATU pemuatan dan tidak berbalapan dengan halaman lama.
    // Refresh manual/polling (DataSyncManager): tarik ulang halaman aktif dari DATABASE agar
    // daftar & ringkasan mengikuti database near-real-time (database > cache).
    //
    // PENTING: LaunchedEffect(Unit) hanya sekali jalan, sehingga `customerQuery` yang dipanggil
    // di sini adalah nilai saat komposisi PERTAMA (bisa kosong/lama). Kata kunci dan filter
    // karena itu dibaca ulang dari STATE setiap event — tanpa ini polling menimpa hasil
    // pencarian dengan daftar penuh padahal kotak pencarian masih terisi.
    LaunchedEffect(langkahFilterAktif, customerSteps, effectiveViewPeriod, activePeriod) {
        DataSyncManager.refreshEvents.collect { event ->
            if (event == RefreshEvent.BILLINGS || event == RefreshEvent.DASHBOARD) {
                repository.loadInvoicePage(
                    category = selectedCategoryFilter.takeUnless { it == "Semua" },
                    status = selectedStatusFilter.takeUnless { it == "Semua Status" }?.let { if (it == "Lunas") "PAID" else "UNPAID" },
                    query = normalizeInvoiceSearchQuery(searchQuery),
                    limit = langkahLimit,
                    offset = currentPage * langkahLimit,
                    customerIds = activeLangkahCustomerIds,
                    period = effectiveViewPeriod
                )
            }
        }
    }

    val totalInvoices = invoiceTotal.toInt()
    val unpaidInvoices = invoiceSummary.unpaid.toInt()
    val paidInvoices = invoiceSummary.paid.toInt()
    val totalBillSum = (invoiceSummary.paidAmount + invoiceSummary.unpaidAmount).toInt()
    val totalPages = if (invoiceTotal > 0) ((invoiceTotal + langkahLimit - 1) / langkahLimit).toInt() else 1
    // Periode baris yang benar-benar tampil (fallback IRISAN LUNAS bisa dari bulan lalu).
    val headerPeriod = if (invoiceRows.isNotEmpty()) {
        invoiceRows.first().billPeriod.split(',').lastOrNull()?.trim()
            ?.takeIf { it.matches(Regex("\\d{6}")) } ?: effectiveViewPeriod
    } else {
        effectiveViewPeriod
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                bmaxPageBackgroundBrush()
            )
            .statusBarsPadding()
            .testTag("invoice_payment_screen")
    ) {
        // ==========================================
        // 1. TOP HEADER (Invoice Pembayaran)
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
                        onClick = onBackClick,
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
                Column {
                    Text(
                        text = "Tagihan",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 20.sp
                        )
                    )
                    Text(
                        text = "Periode ${BillingPeriod.label(headerPeriod)} — salin IDPEL dengan tekan lama",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.secondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            }

            // Summary Indicator Badge
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f))
                    .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.40f), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.ReceiptLong,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (globalLimitActive &&
                            totalInvoices >= GlobalSearchScope.GLOBAL_SEARCH_ROW_LIMIT
                        ) {
                            "$totalInvoices+ Inv (batas)"
                        } else {
                            "$totalInvoices Inv"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    )
                }
            }
        }

        // ==========================================
        // 2. SEARCH BAR MULTI-FILTER: No. Invoice, ID pelanggan, nama, RBM, gardu, tiang,
        //    tarif/daya, atau wilker — hasil tampil begitu diketik. Tanpa filter billing jalur
        //    global dibatasi 200 baris pertama; dengan filter, count scoped dihitung penuh.
        // ==========================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .testTag("invoice_search_box")
            ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = "Search",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                BasicTextField(
                    value = searchQuery,
                    onValueChange = {
                        // Reset halaman bersamaan dengan kata kunci. Tanpa ini, pemuatan
                        // halaman lama dan halaman 0 bisa berbalapan dan menampilkan hasil
                        // filter yang salah/kosong sesaat.
                        searchQuery = it
                        if (currentPage != 0) currentPage = 0
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.secondary),
                    modifier = Modifier.weight(1f),
                    decorationBox = { innerTextField ->
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Cari No. Invoice / ID pel / nama / RBM / gardu / tiang / tarif-daya...",
                                style = TextStyle(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 13.sp
                                )
                            )
                        }
                        innerTextField()
                    }
                )
                if (searchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = { searchQuery = "" },
                        modifier = Modifier.size(20.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            }

            if (onNavigateToHistory != null) {
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                            RoundedCornerShape(14.dp)
                        )
                        .clickable(onClick = onNavigateToHistory)
                        .padding(horizontal = 12.dp)
                        .testTag("invoice_history_button"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = "Riwayat Tagihan",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Riwayat",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        ),
                        maxLines = 1
                    )
                }
            }
        }

        // Pencarian multi-medan + lintas biller bisa memakan beberapa detik; tanpa indikator ini
        // kotak pencarian terlihat "tidak berfungsi" padahal hasil sedang dimuat server.
        if (invoiceLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp)
                    .testTag("invoice_search_progress"),
                color = MaterialTheme.colorScheme.secondary
            )
        }

        if (globalLimitActive) {
            Text(
                text = GlobalSearchScope.limitedSearchNotice(),
                style = MaterialTheme.typography.labelSmall.copy(
                    color = bmaxTokens().onWarningContainer,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Medium
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bmaxTokens().warningContainer)
                    .border(1.dp, bmaxTokens().warning.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .testTag("invoice_search_limit_notice")
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        // ==========================================
        // 3. COMPACT SMART FILTER — kategori selalu terlihat, periode lewat dropdown,
        //    status & Langkah PDIL di balik tombol "Filter Lainnya".
        //    Pintasan Riwayat berada di samping kotak pencarian.
        // ==========================================
        CompactSmartFilter(
            categories = categoryFilterOptions,
            selectedCategory = selectedCategoryFilter,
            onCategorySelected = {
                if (selectedCategoryFilter != it) {
                    selectedCategoryFilter = it
                    currentPage = 0
                }
            },
            currentPeriodLabel = BillingPeriod.shortLabel(activePeriod),
            previousPeriodLabel = previousPeriod?.let { BillingPeriod.shortLabel(it) },
            periodIsCurrent = !periodActive,
            onSelectCurrentPeriod = {
                if (viewPeriod != activePeriod) {
                    viewPeriod = activePeriod
                    currentPage = 0
                }
            },
            onSelectPreviousPeriod = {
                previousPeriod?.let { previous ->
                    if (viewPeriod != previous) {
                        viewPeriod = previous
                        currentPage = 0
                    }
                }
            },
            extraActiveCount = extraFilterCount
        ) {
            val statusColors = statusFilterOptions.associateWith { st ->
                when {
                    st == "Lunas" -> bmaxTokens().success
                    st == "Belum Lunas" -> MaterialTheme.colorScheme.error
                    else -> null
                }
            }
            FilterChipRow(
                options = statusFilterOptions,
                selected = selectedStatusFilter,
                onSelect = {
                    if (selectedStatusFilter != it) {
                        selectedStatusFilter = it
                        currentPage = 0
                    }
                },
                activeColorOf = { statusColors[it] },
                compact = true,
                tagPrefix = "filter_status"
            )

            // LANGKAH PDIL — hanya tampil bila ada pelanggan berlangkah.
            if (langkahCount > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BmaxSmallChip(
                        label = "Langkah PDIL",
                        selected = langkahFilterAktif,
                        onClick = {
                            langkahFilterAktif = !langkahFilterAktif
                            currentPage = 0
                        },
                        activeColor = bmaxTokens().info,
                        testTag = "filter_langkah_pdil"
                    )
                    Text(
                        text = "$langkahCount pelanggan berlangkah",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // ==========================================
        // 4. RINGKASAN TAGIHAN (mengikuti semua filter: RBM/kategori/status/teknis)
        //    Segmented strip: Pelanggan | Lunas | Belum Lunas | Total Tagihan.
        // ==========================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bmaxTokens().surfaceVariant)
                .border(1.dp, bmaxTokens().border, RoundedCornerShape(14.dp))
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            InvoiceSummarySegment(
                icon = Icons.Default.People,
                label = "Pelanggan",
                value = "$totalInvoices",
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.weight(1.05f),
                showRealtimeDot = true,
                realtimeConnected = realtimeConnected
            )
            InvoiceSummaryDivider()
            InvoiceSummarySegment(
                icon = Icons.Default.CheckCircle,
                label = "Lunas",
                value = "$paidInvoices",
                tint = bmaxTokens().success,
                modifier = Modifier.weight(0.95f)
            )
            InvoiceSummaryDivider()
            InvoiceSummarySegment(
                icon = Icons.Default.Error,
                label = "Belum Lunas",
                value = "$unpaidInvoices",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1.05f)
            )
            InvoiceSummaryDivider()
            InvoiceSummarySegment(
                icon = Icons.Default.ReceiptLong,
                label = "Total Tagihan",
                value = "Rp %,d".format(totalBillSum).replace(',', '.'),
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.weight(1.35f)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // ==========================================
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(filteredInvoices, key = { it.serverId.orEmpty().ifBlank { it.id } }) { customer ->
                InvoiceCardItem(
                    customer = customer,
                    langkah = langkahValueOfInvoice(customer),
                    comparison = if (periodActive) null else {
                        comparisons[customer.id]
                            ?: customer.serverId?.let { comparisons[it] }
                    },
                    onPayClick = { onPayClick(customer.id) },
                    onInvoiceClick = {
                        if (periodActive) {
                            Toast.makeText(
                                context,
                                "Periode ${BillingPeriod.label(effectiveViewPeriod)} hanya riwayat. Pilih Bulan Ini untuk membuka/mencetak invoice.",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            onInvoiceClick(customer.id)
                        }
                    }
                )
            }

            // Keadaan memuat / galat / kosong dibedakan: kegagalan query tidak boleh disamarkan
            // sebagai "tidak ada data".
            if (invoiceLoading && filteredInvoices.isEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 40.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Memuat tagihan periode $activePeriod...",
                            style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    }
                }
            } else if (invoiceError && filteredInvoices.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 60.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Gagal memuat tagihan dari server",
                            style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.error)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Periksa koneksi lalu coba lagi. Data yang gagal dibaca tidak dianggap kosong.",
                            style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            } else if (filteredInvoices.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 60.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ReceiptLong,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Tidak ada tagihan ditemukan untuk filter ini",
                            style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    }
                }
            }

            // Pagination: halaman berikutnya dimuat dari database, bukan dari daftar yang sama.
            if (totalPages > 1) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PaginationStep(
                            label = "Sebelumnya",
                            enabled = currentPage > 0 && !invoiceLoading,
                            onClick = { if (currentPage > 0) currentPage-- }
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Hal ${currentPage + 1} / $totalPages",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        PaginationStep(
                            label = "Berikutnya",
                            enabled = currentPage < totalPages - 1 && !invoiceLoading,
                            onClick = { if (currentPage < totalPages - 1) currentPage++ }
                        )
                    }
                }
            }
        }

    }
}

/**
 * Indikator kecil status Realtime tagihan: titik hijau saat channel `public.billings` hidup,
 * abu-abu saat terputus, plus jam event terakhir dan jumlah event yang diterapkan (×N).
 * Semua warna dari token tema — tidak ada warna hardcoded.
 */
@Composable
private fun InvoiceSummarySegment(
    icon: ImageVector,
    label: String,
    value: String,
    tint: Color,
    modifier: Modifier = Modifier,
    showRealtimeDot: Boolean = false,
    realtimeConnected: Boolean = false
) {
    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showRealtimeDot) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(
                            if (realtimeConnected) bmaxTokens().success
                            else MaterialTheme.colorScheme.outline
                        )
                )
                Spacer(modifier = Modifier.width(3.dp))
            }
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(
                color = tint,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun InvoiceSummaryDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(28.dp)
            .background(bmaxTokens().border.copy(alpha = 0.75f))
    )
}

@Composable
private fun RealtimeStatusDot(connected: Boolean, lastUpdate: String, appliedCount: Long) {
    val tone = if (connected) BmaxStatusTone.SUCCESS else BmaxStatusTone.NEUTRAL
    val dotColor = statusToneColor(tone).first
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(modifier = Modifier.width(6.dp))
        if (lastUpdate != "-") {
            Text(
                text = lastUpdate,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        if (appliedCount > 0) {
            Text(
                text = "×$appliedCount",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                )
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
    }
}

@Composable
private fun PaginationStep(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (enabled) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                fontWeight = FontWeight.Bold
            )
        )
    }
}

/**
 * Modern Invoice Card Item with RBM & Payment Actions.
 *
 * IDPEL bisa disalin lewat TEKAN LAMA pada baris ID (clipboard + Toast) — ketukan biasa
 * tetap membuka detail tagihan sehingga alur lama tidak berubah. Data gardu/tiang pelanggan
 * (topologi per biller) ditampilkan bila tersedia dari backend.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun InvoiceCardItem(
    customer: CustomerEntity,
    langkah: Int?,
    comparison: BmaxRepository.BillingComparisonItem? = null,
    onPayClick: () -> Unit,
    onInvoiceClick: () -> Unit
) {
    val rbmCode = getCustomerRbm(customer)
    val invoiceNumber = getInvoiceNumber(customer)
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    // Total customer-facing = kalkulator terpusat (satu sumber kebenaran). Saldo dashboard
    // memakai RP TAG saja — keduanya sengaja tidak sama.
    val totalFormatted = TagihanCalculator.formatRupiahTagihan(customer.totalTagihan)

    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("invoice_card_${customer.id}"),
        onClick = onInvoiceClick,
        borderColor = if (customer.isPaid) bmaxTokens().success.copy(alpha = 0.35f) else MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f),
        brush = bmaxGlassCardBrush(),
        cornerRadius = 14.dp,
        // Kartu lebih compact (target -15..25% tinggi): padding konten dikurangi, spasi antar
        // seksi dirapatkan, dan satu baris body dihilangkan — SEMUA detail lain tetap ada.
        contentPadding = 11.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Header: Invoice No + RBM Badge + Status Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = invoiceNumber,
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                letterSpacing = 0.3.sp
                            )
                        )
                        Text(
                            // Irisan = tagihan 2 bulan: tampil AUG26/SEP26 (selaras struk cetak).
                            text = "Periode: ${InvoiceRenderer.displayPeriodForReceipt(customer.billPeriod, customer.category, customer.periodMonths)}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                        )
                    }
                }

                // RBM Badge
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .border(1.dp, MaterialTheme.colorScheme.secondary, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = rbmCode,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        )
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)

            // Middle: Customer Details
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = customer.name.ifBlank { "-" },
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            // Nama pelanggan di badan kartu: onSurface mengikuti tema
                            // (gelap pada tema terang, terang pada tema gelap).
                            // onPrimary menyebabkan teks putih tak terlihat di kartu terang.
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 14.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = "ID: ${customer.id} • ${customer.tariff}/${customer.power}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        ),
                        // Tekan lama = salin IDPEL (ketukan biasa tetap membuka detail tagihan).
                        modifier = Modifier
                            .combinedClickable(
                                onLongClick = {
                                    clipboard.setText(AnnotatedString(customer.id))
                                    Toast.makeText(context, "IDPEL ${customer.id} disalin", Toast.LENGTH_SHORT).show()
                                },
                                onClick = onInvoiceClick
                            )
                            .testTag("idpel_copy_${customer.id}")
                    )
                     val topologyLine = listOfNotNull(
                        customer.gardu?.trim()?.takeIf { it.isNotBlank() }?.let { "Gardu: $it" },
                        customer.tiang?.trim()?.takeIf { it.isNotBlank() }?.let { "Tiang: $it" },
                        langkah?.let { "Langkah: $it" }
                    ).joinToString(" • ")
                    if (topologyLine.isNotBlank()) {
                        Text(
                            text = topologyLine,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Indikator panah NAIK/TURUN bulan lalu vs bulan berjalan (RPTAG).
            BillingComparisonIndicator(comparison = comparison)

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)

            // Footer: Total Amount & Action Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Total Tagihan",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    )
                    Text(
                        text = totalFormatted,
                        style = MaterialTheme.typography.titleMedium.copy(
                            color = if (customer.isPaid) bmaxTokens().success else bmaxTokens().warning,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    )
                }

                // Action Button: Bayar Invoice / Lunas
                if (customer.isPaid) {
                    // Sudah lunas: tetap bisa membuka struk untuk CETAK ULANG / bukti pelunasan
                    // tanpa mengubah status maupun data tagihan di database.
                    Column(horizontalAlignment = Alignment.End) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(bmaxTokens().successContainer)
                                .border(1.dp, bmaxTokens().success, RoundedCornerShape(10.dp))
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = bmaxTokens().success,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "LUNAS",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = bmaxTokens().success,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp
                                    )
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "CETAK ULANG STRUK",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onInvoiceClick)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)
                                )
                            )
                            .clickable(onClick = onPayClick)
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {                            Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Bayar",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
