package com.example.ui.screens.customer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.entity.CustomerEntity
import com.example.data.repository.BmaxRepository
import com.example.data.repository.CustomerListSummary
import com.example.data.repository.DataSyncManager
import com.example.data.repository.RefreshEvent
import com.example.ui.components.BmaxSmallChip
import com.example.ui.components.BillingComparisonIndicator
import com.example.ui.components.CompactSmartFilter
import com.example.ui.components.ElectricGlassCard
import com.example.ui.components.FilterChipRow
import com.example.ui.theme.*
import com.example.data.repository.UserRole
import com.example.util.CustomerSearchFilter
import com.example.util.ListScrollAnchor
import com.example.util.OperationalListOrder
import com.example.util.GlobalSearchScope
import com.example.util.BillingPeriod
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private const val CUSTOMER_PAGE_SIZE = 200

@Composable
fun CustomerListScreen(
    repository: BmaxRepository,
    onCustomerClick: (String) -> Unit,
    onBackClick: (() -> Unit)? = null,
    /** Preset filter RBM saat layar dibuka dari drill-down dashboard (memori UI saja). */
    initialRbmFilter: String? = null,
    /** Preset filter kategori (Preventif/Korektif/Irisan) dari drill-down dashboard. */
    initialCategoryFilter: String? = null
) {
    // Daftar pelanggan: scope biller + periode aktif sudah diterapkan di database, dan cache lokal
    // hanya dipakai untuk menampilkan baris yang sudah ter-scope tersebut.
    val customers by repository.scopedCustomers.collectAsState(initial = emptyList())
    val currentUser by repository.currentUser.collectAsState()
    val activePeriod by repository.activeBillingPeriod.collectAsState()
    // TOTAL pelanggan dari database (count), bukan jumlah baris cache/halaman pertama.
    val totalCustomers by repository.operationalCustomerTotal.collectAsState()
    val loadError by repository.operationalCustomerError.collectAsState()
    // Ringkasan LIVE (tagihan periode aktif + pelanggan master) dari database, sumber yang sama
    // dengan KPI dashboard. Cache Room TIDAK dipakai untuk angka Lunas/Belum karena cache bisa
    // memuat pelanggan yang belum ditagih (dulu salah dihitung sebagai "Belum Lunas").
    var liveSummary by remember { mutableStateOf<CustomerListSummary?>(null) }
    var summaryRefreshTick by remember { mutableStateOf(0) }
    // Identitas ringkasan (periode + user). Saat biller/ periode berganti, angka milik pengguna
    // sebelumnya TIDAK boleh tampil sesaat; refresh realtime pada identitas yang sama tidak
    // mengosongkan ringkasan agar tidak berkedip.
    var summaryIdentity by remember { mutableStateOf("") }
    LaunchedEffect(activePeriod, currentUser.id, summaryRefreshTick) {
        val identity = "$activePeriod|${currentUser.id}"
        if (identity != summaryIdentity) {
            summaryIdentity = identity
            liveSummary = null
        }
        if (currentUser.id.isBlank()) return@LaunchedEffect
        // Beberapa event Realtime/polling bisa datang beruntun; jeda kecil menggabungkannya.
        delay(250)
        repository.loadCustomerListSummary().onSuccess { liveSummary = it }
    }
    LaunchedEffect(Unit) {
        DataSyncManager.refreshEvents.collect { event ->
            if (event == RefreshEvent.BILLINGS ||
                event == RefreshEvent.CUSTOMERS ||
                event == RefreshEvent.DASHBOARD
            ) {
                summaryRefreshTick += 1
            }
        }
    }
    // Satu kotak pencarian = MULTI-FILTER: menerima ID pelanggan, nama, alamat, no meter, kode
    // RBM, gardu, tiang, tarif/daya, maupun wilker/biller. Pencarian GLOBAL (lintas biller)
    // dinonaktifkan — hasil dibatasi ke pelanggan milik biller yang login (menghemat beban
    // database). Preset RBM dari drill-down dashboard cukup mengisi kotak pencarian ini
    // (tidak ada dropdown RBM lagi).
    var searchQuery by rememberSaveable {
        mutableStateOf(initialRbmFilter?.takeIf { it.isNotBlank() && it != "Semua RBM" } ?: "")
    }
    var serverSearchResults by remember { mutableStateOf<List<CustomerEntity>?>(null) }
    var searchRunning by remember { mutableStateOf(false) }
    var searchTotal by remember { mutableStateOf(0L) }
    var searchPaid by remember { mutableStateOf(-1L) }
    var searchUnpaid by remember { mutableStateOf(-1L) }
    var searchOffset by remember { mutableStateOf(0) }
    var searchHasMore by remember { mutableStateOf(false) }
    var searchLoadingMore by remember { mutableStateOf(false) }
    var serverPageError by remember { mutableStateOf(false) }
    val pageScope = rememberCoroutineScope()
    // Halaman filter kategori/status berasal dari tabel billings di server. Ini menggantikan
    // pemotongan hasil pencarian di 500 baris: total dan offset dihitung database.
    var serverFilterResults by remember { mutableStateOf<List<CustomerEntity>?>(null) }
    var serverFilterTotal by remember { mutableStateOf(0L) }
    var serverFilterPaid by remember { mutableStateOf(-1L) }
    var serverFilterUnpaid by remember { mutableStateOf(-1L) }
    var serverFilterOffset by remember { mutableStateOf(0) }
    var serverFilterHasMore by remember { mutableStateOf(false) }
    var serverFilterLoading by remember { mutableStateOf(false) }
    var serverFilterLoadingMore by remember { mutableStateOf(false) }
    var selectedFilter by rememberSaveable {
        // Preset kategori dari drill-down dashboard (bila ada); else "Semua".
        mutableStateOf(initialCategoryFilter?.takeIf { it.isNotBlank() && it != "Semua" } ?: "Semua")
    }
    // Filter status pembayaran (LUNAS/BELUM LUNAS): menyaring baris tagihan periode aktif.
    var selectedPaymentFilter by rememberSaveable { mutableStateOf("Semua Status") }

    // PERIODE YANG DILIHAT. Default periode aktif; pengguna dapat berpindah ke periode
    // tepat sebelumnya untuk melihat IRISAN LUNAS dan tagihan lama. Saat periode sebelumnya
    // dipilih, daftar selalu berasal dari server untuk periode itu (bukan cache Room).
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

    val searchActive = searchQuery.trim().isNotEmpty()

    // Kata kunci dikompilasi SEKALI per ketikan, bukan sekali per pelanggan. Cache lokal bisa
    // berisi >10 ribu baris; memecah token + Regex di dalam loop pernah memicu ANR 5 detik.
    val searchMatcher = remember(searchQuery) { CustomerSearchFilter.compile(searchQuery) }

    // LANGKAH PELANGGAN (edit langkah di PDIL): satu filter kecil "Langkah PDIL" (toggle).
    // Aktif = hanya pelanggan yang SUDAH punya langkah PDIL; non-aktif = semua pelanggan.
    var langkahFilterAktif by rememberSaveable { mutableStateOf(false) }
    val customerSteps by repository.customerSteps.collectAsState()
    // Kartu menampilkan langkah dimuat ON-demand: baca ulang sekali per sesi layar (kecil).
    LaunchedEffect(Unit) {
        runCatching { repository.reloadCustomerSteps() }
    }
    val extraFilterCount = listOf(
        selectedPaymentFilter != "Semua Status",
        langkahFilterAktif
    ).count { it }
    val langkahCount = remember(customerSteps) { customerSteps.size }
    val activeLangkahCustomerIds: List<String>? = remember(langkahFilterAktif, customerSteps) {
        if (langkahFilterAktif) OperationalListOrder.orderedLangkahCustomerIds(customerSteps) else null
    }
    // Langkah PDIL adalah filter server-side: saat aktif, query dan count dibatasi ke
    // customer_id yang sama dengan halaman Tagihan — bukan dihitung dulu lalu disaring di UI.
    val filterActive = selectedFilter != "Semua" ||
        selectedPaymentFilter != "Semua Status" ||
        langkahFilterAktif ||
        periodActive
    fun langkahValueOf(c: CustomerEntity): Int? = c.serverId?.trim()?.takeIf { it.isNotBlank() }?.let { customerSteps[it] }

    // Ketikan dijalankan di server (multi-medan) dengan jeda singkat supaya tidak menembak query
    // tiap karakter. Sementara menunggu jawaban server, matcher lokal yang SAMA menampilkan hasil
    // dari cache lebih dulu — jadi kode RBM/nama/IDPEL langsung terlihat saat diketik.
    // Kunci efek = HANYA nilai yang benar-benar mengubah hasil. `currentUser` dipakai sebagai ID,
    // Kunci efek: searchQuery + ID user (bukan objeknya: setiap refresh JWT repository menulis
    // `_currentUser.value = _currentUser.value.copy(isOnline = true)` — instance baru yang membuat
    // efek ini restart dan membatalkan pencarian yang sedang berjalan). ID tidak berubah saat
    // refresh sesi, sehingga pencarian selesai dan hasil ter-scope biller ini benar-benar tampil.
    LaunchedEffect(searchQuery, filterActive, selectedFilter, selectedPaymentFilter, langkahFilterAktif, activeLangkahCustomerIds, currentUser?.id, activePeriod, effectiveViewPeriod) {
        val query = searchQuery.trim()
        if (query.isEmpty()) {
            serverSearchResults = null
            searchTotal = 0L
            searchPaid = -1L
            searchUnpaid = -1L
            searchOffset = 0
            searchHasMore = false
            searchRunning = false
            return@LaunchedEffect
        }
        searchRunning = true
        serverPageError = false
        delay(300)
        // Saat filter kategori/status aktif, pencarian dan filter dijalankan pada query server
        // YANG SAMA (billings JOIN customers). Total serta offset karenanya mewakili hasil
        // pencarian yang sudah difilter, bukan total pencarian mentah.
        if (filterActive) {
            val page = repository.loadCustomerFilterPage(
                category = selectedFilter.takeUnless { it == "Semua" },
                paymentStatus = selectedPaymentFilter.takeUnless { it == "Semua Status" },
                customerIds = activeLangkahCustomerIds,
                limit = CUSTOMER_PAGE_SIZE,
                offset = 0,
                query = query,
                period = effectiveViewPeriod
            ).getOrNull()
            serverSearchResults = page?.items ?: emptyList()
            searchTotal = page?.total ?: 0L
            searchPaid = page?.paid ?: -1L
            searchUnpaid = page?.unpaid ?: -1L
            // Offset mengikuti jumlah baris yang benar-benar diterima. Halaman terakhir bisa
            // lebih pendek dari CUSTOMER_PAGE_SIZE; memakai ukuran halaman tetap akan melewati
            // sisa baris bila total berubah saat pengguna menekan Muat Lebih Banyak.
            searchOffset = page?.rawCount ?: 0
            searchHasMore = page != null && page.items.isNotEmpty() && searchOffset.toLong() < searchTotal
            if (page == null) serverPageError = true
        } else {
            // GLOBAL SEARCH AKTIF: tiap biller boleh mencari/melihat SEMUA pelanggan di database
            // (termasuk data biller lain dan data master SAKOTAG/SAKOTAB) — misal wildan mencari
            // dan menemukan data milik master. Bila fitur dimatikan lewat GlobalSearchScope,
            // hasil otomatis kembali ter-scope ke biller yang login.
            // Ambil SATU halaman server + total. Halaman berikutnya dimuat lewat tombol Muat Lebih
            // Banyak, sehingga hasil tidak pernah berhenti di 500 baris.
            val page = repository.searchCustomersPage(
                query = query,
                limit = CUSTOMER_PAGE_SIZE,
                offset = 0,
                scoped = !GlobalSearchScope.GLOBAL_SEARCH_ENABLED
            ).getOrNull()
            serverSearchResults = page?.items ?: emptyList()
            searchTotal = page?.total ?: 0L
            searchPaid = -1L
            searchUnpaid = -1L
            searchOffset = page?.items?.size ?: 0
            searchHasMore = page != null && searchOffset < searchTotal
            if (page == null) serverPageError = true
        }
        searchRunning = false
    }

    LaunchedEffect(filterActive, selectedFilter, selectedPaymentFilter, langkahFilterAktif, activeLangkahCustomerIds, searchActive, currentUser?.id, activePeriod, effectiveViewPeriod) {
        if (!filterActive || searchActive) {
            serverFilterResults = null
            serverFilterTotal = 0L
            serverFilterPaid = -1L
            serverFilterUnpaid = -1L
            serverFilterOffset = 0
            serverFilterHasMore = false
            serverFilterLoading = false
            return@LaunchedEffect
        }
        serverFilterLoading = true
        serverPageError = false
        val page = repository.loadCustomerFilterPage(
            category = selectedFilter.takeUnless { it == "Semua" },
            paymentStatus = selectedPaymentFilter.takeUnless { it == "Semua Status" },
            customerIds = activeLangkahCustomerIds,
            limit = CUSTOMER_PAGE_SIZE,
            offset = 0,
            period = effectiveViewPeriod
        ).getOrNull()
        if (page != null) {
            serverFilterResults = page.items
            serverFilterTotal = page.total
            serverFilterPaid = page.paid
            serverFilterUnpaid = page.unpaid
            // Offset mengikuti baris mentah yang benar-benar diterima (bisa lebih pendek dari
            // CUSTOMER_PAGE_SIZE bila ada duplikasi customer), supaya halaman berikutnya tidak
            // melewati data dan total tetap sama dengan database.
            serverFilterOffset = page.rawCount
            serverFilterHasMore = page.items.isNotEmpty() && serverFilterOffset.toLong() < page.total
        } else {
            serverFilterResults = emptyList()
            serverFilterTotal = 0L
            serverFilterOffset = 0
            serverFilterHasMore = false
            serverPageError = true
        }
        serverFilterLoading = false
    }

    val filterOptions = listOf("Semua", "Preventif", "Korektif", "Irisan")
    val paymentFilterOptions = listOf("Semua Status", "Lunas", "Belum Lunas")

    // true = RPC pencarian lintas-biller ada di server; false = belum dipasang;
    // null = belum pernah dicoba (belum ada kata kunci).
    val globalSearchSupported by repository.globalCustomerSearchAvailable.collectAsState()

    // Pencarian global (tanpa filter billing) hanya memuat 200 baris pertama. Saat itulah UI
    // wajib menyatakan batasnya; filter kategori/status/langkah memakai count scoped penuh.
    val globalLimitActive = GlobalSearchScope.isLimitedGlobalSearch(
        searchActive = searchActive,
        hasBillingFilter = filterActive,
        rpcAvailable = globalSearchSupported
    )

    // Pencarian mengembalikan hasil dari SERVER (multi-medan, ter-scope ke biller ini) dan hasil
    // itu TIDAK disaring ulang dengan pencocokan lama yang hanya tahu beberapa kolom — itulah
    // sebabnya pencarian kode RBM/gardu/tiang/tarif dulu hilang walau server sudah menemukannya.
    // Saat server belum menjawab, cache lokal disaring dengan aturan yang sama ([CustomerSearchFilter]).
    val filteredCustomers by remember(customers, serverSearchResults, serverFilterResults, searchQuery, searchActive, filterActive, selectedFilter, selectedPaymentFilter, langkahFilterAktif, customerSteps) {
        derivedStateOf {
            val base = when {
                serverSearchResults != null -> serverSearchResults!!
                !searchActive && filterActive && serverFilterResults != null -> serverFilterResults!!
                else -> customers.filter { searchMatcher.matches(it) }
            }
            base.filter { customer ->
                val matchesFilter = when (selectedFilter) {
                    "Semua" -> true
                    // Pelanggan tanpa tagihan periode aktif tidak punya kategori billing nyata;
                    // jangan tampilkan sebagai Preventif/Korektif/Irisan.
                    "Preventif" -> customer.hasBilling && customer.category.equals("Preventif", ignoreCase = true)
                    "Korektif" -> customer.hasBilling && customer.category.equals("Korektif", ignoreCase = true)
                    "Irisan" -> customer.hasBilling && customer.category.equals("Irisan", ignoreCase = true)
                    else -> customer.hasBilling && customer.category.equals(selectedFilter, ignoreCase = true)
                }

                // Status pembayaran periode aktif: baris tanpa tagihan (belum ditagih) hanya
                // tampil pada "Semua Status" — tidak dihitung Lunas maupun Belum Lunas.
                val matchesPayment = when (selectedPaymentFilter) {
                    "Semua Status" -> true
                    "Lunas" -> customer.hasBilling && customer.isPaid
                    else -> customer.hasBilling && !customer.isPaid
                }

                // Filter LANGKAH PDIL: saat aktif, hanya pelanggan yang sudah dipasangi
                // langkah di PDIL (customer_steps) yang tampil; non-aktif = semua pelanggan.
                val langkahValueOfCustomer = langkahValueOf(customer)
                val matchesLangkah = !langkahFilterAktif || langkahValueOfCustomer != null

                matchesFilter && matchesPayment && matchesLangkah
            }
        }
    }

    // URUTAN DAFTAR (fix 2026-10-27):
    //  - Langkah PDIL aktif  → baris urut dari langkah pertama sampai akhir (1, 2, 3, ...).
    //  - Pencarian aktif     → data milik biller yang login dirangkai lebih dulu, data biller
    //                          lain setelahnya; masing-masing tetap grup kode RBM lalu nama.
    //  - Daftar biasa        → kelompok kode RBM (A→E) lalu nama agar terlihat rapih.
    val currentUserRole = currentUser?.role
    val ownBillerId = if (currentUserRole == UserRole.BILLER) currentUser?.id else null
    val orderedCustomers = remember(filteredCustomers, langkahFilterAktif, customerSteps, searchActive, ownBillerId) {
        when {
            // Kunci sortir dihitung sekali per baris (bukan per perbandingan) agar daftar
            // 10 ribu baris tidak memblokir main thread saat cache diperbarui.
            langkahFilterAktif -> OperationalListOrder.sortedByLangkahThenName(filteredCustomers, customerSteps)
            searchActive -> OperationalListOrder.sortedBySearchOrder(filteredCustomers, ownBillerId)
            else -> OperationalListOrder.sortedByRbmThenName(filteredCustomers)
        }
    }

    // Indikator NAIK/TURUN per kartu. Hanya dimuat untuk periode berjalan; pada chip
    // "Bulan Lalu" indikator disembunyikan agar tidak membandingkan periode yang salah.
    val comparisons by repository.customerComparisons.collectAsState()
    val comparisonIds = remember(orderedCustomers, periodActive) {
        if (periodActive) emptyList()
        else orderedCustomers.take(200).map { it.id.trim() }.filter { it.isNotBlank() }.distinct()
    }
    LaunchedEffect(comparisonIds, activePeriod) {
        if (comparisonIds.isEmpty()) return@LaunchedEffect
        delay(250)
        repository.loadComparisonForCustomers(orderedCustomers.take(200))
    }

    // POSISI DAFTAR SAAT MEMBUKA DETAIL PELANGGAN.
    // Navigasi ke detail melepas komposisi layar ini; tanpa jangkar, LazyColumn kembali dari
    // baris pertama dan pengguna harus menggulir ulang. Jangkar = pelanggan teratas yang
    // terlihat + offset-nya, disimpan di rememberSaveable agar selamat saat layar dilepas
    // (detail / pindah tab) maupun saat aktivitas dibuat ulang. Pemulihan menunggu daftar
    // benar-benar terisi supaya frame pertama yang masih kosong tidak membatalkan posisi.
    val customerListState = rememberLazyListState()
    var listAnchorCustomerId by rememberSaveable { mutableStateOf<String?>(null) }
    var listAnchorIndex by rememberSaveable { mutableStateOf(0) }
    var listAnchorOffset by rememberSaveable { mutableStateOf(0) }
    var listOpenedCustomerId by rememberSaveable { mutableStateOf<String?>(null) }
    // Sengaja `remember` (bukan saveable): setiap layar masuk komposisi lagi, posisi dipulihkan
    // tepat sekali. Setelah itu pengguna bebas menggulir tanpa diarahkan ulang.
    var listPositionRestored by remember { mutableStateOf(false) }
    val latestOrderedCustomers by rememberUpdatedState(orderedCustomers)

    LaunchedEffect(orderedCustomers, listPositionRestored) {
        if (listPositionRestored || orderedCustomers.isEmpty()) return@LaunchedEffect
        val targetIndex = ListScrollAnchor.restoreIndex(
            anchorId = listAnchorCustomerId,
            openedId = listOpenedCustomerId,
            savedIndex = listAnchorIndex,
            itemCount = orderedCustomers.size,
            indexOfId = { id -> orderedCustomers.indexOfFirst { it.id == id } }
        )
        // Offset hanya dipakai bila baris target memang pelanggan jangkar; saat jatuh ke
        // pelanggan yang dibuka (jangkar sudah tidak ada), tampilkan dari awal baris itu.
        val anchorStillPresent = listAnchorCustomerId != null &&
            orderedCustomers.getOrNull(targetIndex)?.id == listAnchorCustomerId
        customerListState.scrollToItem(
            targetIndex,
            if (anchorStillPresent) listAnchorOffset else 0
        )
        listPositionRestored = true
    }

    LaunchedEffect(customerListState, listPositionRestored) {
        if (!listPositionRestored) return@LaunchedEffect
        // Simpan saat gulir berhenti (bukan tiap frame) agar tidak memicu recomposition
        // terus-menerus pada daftar ribuan baris.
        snapshotFlow { customerListState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (scrolling) return@collect
                val index = customerListState.firstVisibleItemIndex
                listAnchorIndex = index
                listAnchorOffset = customerListState.firstVisibleItemScrollOffset
                listAnchorCustomerId = latestOrderedCustomers.getOrNull(index)?.id
            }
    }

    fun loadMoreSearchResults() {
        val query = searchQuery.trim()
        if (query.isEmpty() || searchLoadingMore || !searchHasMore) return
        searchLoadingMore = true
        serverPageError = false
        val categoryAtStart = selectedFilter
        val paymentAtStart = selectedPaymentFilter
        val filterAtStart = filterActive
        val langkahAtStart = activeLangkahCustomerIds
        val periodAtStart = effectiveViewPeriod
        pageScope.launch {
            val nextOffset = searchOffset
            val filterPage = if (filterAtStart) {
                repository.loadCustomerFilterPage(
                    category = categoryAtStart.takeUnless { it == "Semua" },
                    paymentStatus = paymentAtStart.takeUnless { it == "Semua Status" },
                    customerIds = langkahAtStart,
                    limit = CUSTOMER_PAGE_SIZE,
                    offset = nextOffset,
                    query = query,
                    period = effectiveViewPeriod
                ).getOrNull()
            } else null
            val searchPage = if (!filterAtStart) {
                repository.searchCustomersPage(
                    query = query,
                    limit = CUSTOMER_PAGE_SIZE,
                    offset = nextOffset,
                    scoped = !GlobalSearchScope.GLOBAL_SEARCH_ENABLED
                ).getOrNull()
            } else null
            // Abaikan respons halaman lama bila kata kunci/filter sudah berubah.
            if (searchQuery.trim() == query &&
                selectedFilter == categoryAtStart &&
                selectedPaymentFilter == paymentAtStart &&
                activeLangkahCustomerIds == langkahAtStart &&
                effectiveViewPeriod == periodAtStart
            ) {
                val pageItems = filterPage?.items ?: searchPage?.items
                val pageTotal = filterPage?.total ?: searchPage?.total
                if (pageItems != null && pageTotal != null) {
                    val knownIds = serverSearchResults.orEmpty().mapTo(HashSet()) { it.id }
                    serverSearchResults = serverSearchResults.orEmpty() + pageItems.filter { knownIds.add(it.id) }
                    searchTotal = pageTotal
                    searchOffset = nextOffset + (filterPage?.rawCount ?: pageItems.size)
                    searchHasMore = pageItems.isNotEmpty() && searchOffset < pageTotal
                    if (filterPage != null) {
                        // Halaman lanjutan tidak menghitung ulang ringkasan; pertahankan angka
                        // halaman pertama (-1 berarti tidak tersedia).
                        if (filterPage.paid >= 0) searchPaid = filterPage.paid
                        if (filterPage.unpaid >= 0) searchUnpaid = filterPage.unpaid
                    }
                } else {
                    serverPageError = true
                }
            }
            searchLoadingMore = false
        }
    }

    fun loadMoreFilterResults() {
        if (searchActive || serverFilterLoadingMore || !serverFilterHasMore) return
        val categoryAtStart = selectedFilter
        val paymentAtStart = selectedPaymentFilter
        val langkahAtStart = activeLangkahCustomerIds
        val periodAtStart = effectiveViewPeriod
        serverFilterLoadingMore = true
        serverPageError = false
        pageScope.launch {
            val nextOffset = serverFilterOffset
            val page = repository.loadCustomerFilterPage(
                category = categoryAtStart.takeUnless { it == "Semua" },
                paymentStatus = paymentAtStart.takeUnless { it == "Semua Status" },
                customerIds = langkahAtStart,
                limit = CUSTOMER_PAGE_SIZE,
                offset = nextOffset,
                period = periodAtStart
            ).getOrNull()
            if (selectedFilter == categoryAtStart &&
                selectedPaymentFilter == paymentAtStart &&
                activeLangkahCustomerIds == langkahAtStart &&
                effectiveViewPeriod == periodAtStart
            ) {
                if (page != null) {
                    val knownIds = serverFilterResults.orEmpty().mapTo(HashSet()) { it.id }
                    serverFilterResults = serverFilterResults.orEmpty() + page.items.filter { knownIds.add(it.id) }
                    serverFilterTotal = page.total
                    serverFilterOffset = nextOffset + page.rawCount.coerceAtLeast(page.items.size)
                    serverFilterHasMore = page.items.isNotEmpty() && serverFilterOffset.toLong() < page.total
                } else {
                    serverPageError = true
                }
            }
            serverFilterLoadingMore = false
        }
    }

    val pagingMode = searchActive || (filterActive && serverFilterResults != null)
    val pagingHasMore = if (searchActive) searchHasMore else serverFilterHasMore
    val pagingLoaded = if (searchActive) serverSearchResults?.size ?: 0 else serverFilterResults?.size ?: 0
    val pagingTotal = if (searchActive) searchTotal else serverFilterTotal

    // Periode yang benar-benar tampil. Saat filter IRISAN+LUNAS jatuh ke periode sebelumnya,
    // header mengikuti periode baris hasil (mis. November 2026), bukan periode aktif.
    val headerPeriod = when {
        !filterActive -> effectiveViewPeriod
        serverFilterResults != null && serverFilterResults!!.isNotEmpty() ->
            serverFilterResults!!.first().billPeriod.split(',').lastOrNull()?.trim()
                ?.takeIf { it.isNotBlank() } ?: effectiveViewPeriod
        serverSearchResults != null && serverSearchResults!!.isNotEmpty() ->
            serverSearchResults!!.first().billPeriod.split(',').lastOrNull()?.trim()
                ?.takeIf { it.isNotBlank() } ?: effectiveViewPeriod
        else -> effectiveViewPeriod
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                bmaxPageBackgroundBrush()
            )
            .statusBarsPadding()
            .testTag("customer_list_screen")
    ) {
        // ==========================================
        // 1. TOP HEADER (Back Arrow, Pelanggan, Filter Icon)
        // ==========================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onBackClick?.invoke() },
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
                Column {
                    Text(
                        text = "INFO PELANGGAN",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 20.sp
                        )
                    )
                    Text(
                        text = "Periode ${BillingPeriod.label(headerPeriod).ifBlank { "-" }}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    )
                }
            }

            // Total pelanggan dari database (bukan jumlah baris halaman pertama)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(bmaxTokens().surfaceVariant)
                        .border(1.dp, bmaxTokens().border, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.People,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = when {
                                searchActive -> if (globalLimitActive &&
                                    searchTotal >= GlobalSearchScope.GLOBAL_SEARCH_ROW_LIMIT.toLong()
                                ) {
                                    "$searchTotal+ hasil (batas)"
                                } else {
                                    "$searchTotal hasil"
                                }
                                filterActive -> "$serverFilterTotal Pelanggan"
                                else -> "${if (totalCustomers > 0) totalCustomers else customers.size.toLong()} Pelanggan"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            ),
                            modifier = Modifier.testTag("customer_total_badge")
                        )
                    }
                }
            }
        }

        // ==========================================
        // 2. SEARCH BAR MULTI-FILTER (ID pelanggan / nama / RBM / gardu / tiang / tarif-daya /
        //    wilker). Hasil diketik langsung tampil — cakupan tetap milik biller ini.
        // ==========================================
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Normal
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.weight(1f),
                            decorationBox = { innerTextField ->
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Cari ID pelanggan / nama / RBM / gardu / tiang / tarif-daya...",
                                        style = TextStyle(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 14.sp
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
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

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
                    .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bmaxTokens().warningContainer)
                    .border(1.dp, bmaxTokens().warning.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .testTag("customer_search_limit_notice")
            )
        }

        // ==========================================
        // 3. COMPACT SMART FILTER — kategori selalu terlihat, periode lewat dropdown,
        //    filter status & Langkah PDIL di balik tombol "Filter Lainnya".
        // ==========================================
        CompactSmartFilter(
            categories = filterOptions,
            selectedCategory = selectedFilter,
            onCategorySelected = { selectedFilter = it },
            currentPeriodLabel = BillingPeriod.shortLabel(activePeriod),
            previousPeriodLabel = previousPeriod?.let { BillingPeriod.shortLabel(it) },
            periodIsCurrent = !periodActive,
            onSelectCurrentPeriod = { viewPeriod = activePeriod },
            onSelectPreviousPeriod = { previousPeriod?.let { viewPeriod = it } },
            extraActiveCount = extraFilterCount
        ) {
            val statusColors = paymentFilterOptions.associateWith { pay ->
                when {
                    pay == "Lunas" -> bmaxTokens().success
                    pay == "Belum Lunas" -> MaterialTheme.colorScheme.error
                    else -> null
                }
            }
            FilterChipRow(
                options = paymentFilterOptions,
                selected = selectedPaymentFilter,
                onSelect = { selectedPaymentFilter = it },
                activeColorOf = { statusColors[it] },
                compact = true,
                tagPrefix = "filter_pembayaran"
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
                        onClick = { langkahFilterAktif = !langkahFilterAktif },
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

        Spacer(modifier = Modifier.height(10.dp))

        // ==========================================
        // Angka TIDAK diambil dari cache Room: cache bisa memuat pelanggan yang belum punya
        // tagihan periode aktif sehingga dulu tampil sebagai "Belum Lunas" padahal dashboard
        // menghitung 0. Sumber tanpa filter = ringkasan live (tabel billings + customers);
        // saat filter/pencarian aktif = count server untuk hasil filter yang sama.
        val summaryIsBilling = !searchActive || filterActive
        val summaryTotal = when {
            searchActive -> searchTotal
            filterActive && serverFilterResults != null -> serverFilterTotal
            filterActive -> 0L
            liveSummary != null -> liveSummary!!.billingTotal
            else -> filteredCustomers.count { it.hasBilling }.toLong()
        }
        val summaryPaid = when {
            searchActive && filterActive && searchPaid >= 0 -> searchPaid
            !searchActive && filterActive && serverFilterResults != null -> serverFilterPaid.coerceAtLeast(0L)
            filterActive -> 0L
            searchActive && !filterActive -> filteredCustomers.count { it.hasBilling && it.isPaid }.toLong()
            liveSummary != null -> liveSummary!!.paid
            else -> filteredCustomers.count { it.hasBilling && it.isPaid }.toLong()
        }
        val summaryUnpaid = when {
            searchActive && filterActive && searchUnpaid >= 0 -> searchUnpaid
            !searchActive && filterActive && serverFilterResults != null -> serverFilterUnpaid.coerceAtLeast(0L)
            filterActive -> 0L
            searchActive && !filterActive -> filteredCustomers.count { it.hasBilling && !it.isPaid }.toLong()
            liveSummary != null -> liveSummary!!.unpaid
            else -> filteredCustomers.count { it.hasBilling && !it.isPaid }.toLong()
        }
        val summaryCustomerTotal = liveSummary?.customerTotal ?: totalCustomers
        val summarySubtitle = if (summaryIsBilling && !searchActive && !filterActive && summaryCustomerTotal > 0) {
            val unbilled = liveSummary?.unbilled ?: 0L
            buildString {
                append("$summaryCustomerTotal pelanggan")
                if (unbilled > 0) append(" • $unbilled belum ditagih")
            }
        } else null
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(bmaxTokens().surfaceVariant)
                .border(1.dp, bmaxTokens().border, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f, fill = false)) {
                Icon(
                    imageVector = Icons.Outlined.People,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Column {
                    Text(
                        text = "$summaryTotal " + if (summaryIsBilling) "Tagihan" else "Pelanggan",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                    if (summarySubtitle != null) {
                        Text(
                            text = summarySubtitle,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 9.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Lunas: ",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                )
                Text(
                    text = "$summaryPaid",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = bmaxTokens().success)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Belum: ",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                )
                Text(
                    text = "$summaryUnpaid",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                )
            }
        }

        if (searchRunning || serverFilterLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .testTag("customer_page_loading")
            )
            Spacer(modifier = Modifier.height(6.dp))
        }

        Spacer(modifier = Modifier.height(8.dp))

        // ==========================================
        LazyColumn(
            state = customerListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(orderedCustomers, key = { "cust_" + it.id }) { customer ->
                CustomerCardItem(
                    customer = customer,
                    langkah = langkahValueOf(customer),
                    comparison = if (periodActive) null else {
                        comparisons[customer.id]
                            ?: customer.serverId?.let { comparisons[it] }
                    },
                    onClick = {
                        // Catat jangkar tepat sebelum navigasi: kembali dari detail harus
                        // menampilkan pelanggan yang tadi dibuka, bukan awal daftar.
                        val index = customerListState.firstVisibleItemIndex
                        listAnchorIndex = index
                        listAnchorOffset = customerListState.firstVisibleItemScrollOffset
                        listAnchorCustomerId = orderedCustomers.getOrNull(index)?.id
                        listOpenedCustomerId = customer.id
                        repository.selectCustomerView(customer)
                        onCustomerClick(customer.id)
                    }
                )
            }

            if (filteredCustomers.isEmpty() && !searchRunning && !serverFilterLoading) {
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
                            text = when {
                                loadError -> "Gagal memuat pelanggan dari server"
                                !periodActive &&
                                    selectedFilter.equals("Irisan", ignoreCase = true) &&
                                    selectedPaymentFilter == "Lunas" ->
                                    "Tidak ada IRISAN LUNAS pada periode ${BillingPeriod.label(effectiveViewPeriod)}. Pilih Bulan Lalu untuk melihat IRISAN LUNAS periode sebelumnya."
                                else -> "Tidak ada pelanggan ditemukan"
                            },
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = if (loadError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier.testTag("customer_empty_state")
                        )
                    }
                }
            }

            if (pagingMode && pagingTotal > 0) {
                item(key = "customer_pagination_footer") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp, bottom = 24.dp)
                            .testTag("customer_pagination_footer"),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (globalLimitActive &&
                                pagingTotal >= GlobalSearchScope.GLOBAL_SEARCH_ROW_LIMIT.toLong()
                            ) {
                                "${filteredCustomers.size} hasil pertama dimuat (batas 200)"
                            } else {
                                "${filteredCustomers.size} dari $pagingTotal hasil dimuat"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        if (pagingHasMore) {
                            OutlinedButton(
                                onClick = {
                                    if (searchActive) loadMoreSearchResults() else loadMoreFilterResults()
                                },
                                enabled = !searchLoadingMore && !serverFilterLoadingMore,
                                modifier = Modifier.testTag("customer_load_more")
                            ) {
                                if (searchLoadingMore || serverFilterLoadingMore) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Text("Muat Lebih Banyak")
                                }
                            }
                        } else {
                            val limitReached = globalLimitActive &&
                                pagingTotal >= GlobalSearchScope.GLOBAL_SEARCH_ROW_LIMIT.toLong()
                            Text(
                                text = if (limitReached) {
                                    "Batas ${GlobalSearchScope.GLOBAL_SEARCH_ROW_LIMIT} baris tercapai"
                                } else {
                                    "Semua hasil sudah dimuat"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (limitReached) bmaxTokens().warning else bmaxTokens().success,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            )
                        }
                        if (serverPageError) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Gagal memuat halaman berikutnya. Coba lagi.",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.error,
                                    fontSize = 11.sp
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
 * Customer List Item Card matching screenshot 04_customer_CLEAN_HD.png
 */
@Composable
fun CustomerCardItem(
    customer: CustomerEntity,
    langkah: Int?,
    onClick: () -> Unit,
    comparison: BmaxRepository.BillingComparisonItem? = null
) {
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("customer_card_${customer.id}"),
        borderColor = MaterialTheme.colorScheme.outline,
        brush = bmaxGlassCardBrush(),
        cornerRadius = 14.dp,
        // Kartu Info Pelanggan lebih compact (tanpa menghilangkan detail gardu/tiang):
        // padding konten & spasi dirapatkan, font baris detail tetap terbaca.
        contentPadding = 10.dp
    ) {
        // Text Selection: pengguna dapat menekan lama lalu menggeser handle
        // untuk memilih bagian teks tertentu (mis. hanya IDPEL) sebelum menyalin.
        SelectionContainer {
            Column(
                modifier = Modifier.fillMaxWidth().padding(0.dp)
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${customer.id} | ${customer.name}",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.sp,
                        letterSpacing = 0.5.sp
                    )
                )

                // Category Badge (Preventif / Korektif / Irisan / Belum Ditagih)
                // Tanpa tagihan periode aktif = "Belum Ditagih" (bukan tunggakan).
                val displayCategory = customer.categoryLabel
                val neutralBadge = !customer.hasBilling
                val catBg = if (neutralBadge) {
                    MaterialTheme.colorScheme.surfaceVariant
                } else {
                    when (displayCategory) {
                        "Preventif" -> bmaxCategoryColor("Preventif")
                        "Korektif" -> bmaxCategoryColor("Korektif")
                        "Irisan" -> bmaxCategoryColor("Irisan")
                        else -> bmaxCategoryColor("Preventif")
                    }
                }
                val catBorder = if (neutralBadge) {
                    MaterialTheme.colorScheme.outline
                } else {
                    when (displayCategory) {
                        "Preventif" -> bmaxCategoryColor("Preventif")
                        "Korektif" -> bmaxCategoryColor("Korektif")
                        "Irisan" -> bmaxCategoryColor("Irisan")
                        else -> bmaxCategoryColor("Preventif")
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(catBg)
                        .border(1.dp, catBorder.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = displayCategory,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(5.dp))
            Divider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
            Spacer(modifier = Modifier.height(5.dp))

            // STATUS PEMBAYARAN + INDIKATOR PERBANDINGAN sejajar satu baris.
            // Badge status membaca kolom yang sama dengan filter (isPaid/hasBilling);
            // indikator panah NAIK/TURUN dibaca dari RPC perbandingan dua periode.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CustomerPaymentStatusBadge(customer)
                if (comparison != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    BillingComparisonIndicator(
                        comparison = comparison,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Setiap baris hanya membaca kolom milik pelanggan ini (gardu/tiang/rbm/nama biller
            // sudah di-enrich per IDPEL di repository), jadi tidak ada nilai yang tertukar antar
            // pelanggan. "-" hanya muncul bila database memang tidak punya nilainya.
            CustomerDetailRow("ID PELANGGAN", customer.id)
            CustomerDetailRow("NO METER", customer.meterNumber.ifEmpty { "-" })
            CustomerDetailRow("GARDU", customer.gardu?.takeIf { it.isNotBlank() } ?: "-")
            CustomerDetailRow("TIANG", customer.tiang?.takeIf { it.isNotBlank() } ?: "-")
            CustomerDetailRow("TARIF / DAYA", "${customer.tariff.ifEmpty { "-" }} / ${customer.power.ifEmpty { "-" }}")
            CustomerDetailRow("RBM", customer.rbm?.takeIf { it.isNotBlank() } ?: "-")
            CustomerDetailRow("LANGKAH", langkah?.toString() ?: "-")
            CustomerDetailRow("WILKER / BILLER", customer.billerName.ifEmpty { "-" })
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "Teks dapat dipilih (tekan lama)",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = "Tekan lama untuk pilih teks",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        fontSize = 9.5.sp
                    )
                )
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onClick)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Detail",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Buka detail pelanggan",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * Badge status pembayaran yang tampil di SEMUA kartu pelanggan (Info Pelanggan, kategori,
 * hasil pencarian, dan drill-down). Sumber: hasBilling/isPaid dari baris billing yang sama
 * dengan filter — bukan teks yang dikarang.
 */
@Composable
fun CustomerPaymentStatusBadge(customer: CustomerEntity) {
    val label: String
    val color: Color
    when {
        !customer.hasBilling -> {
            label = "BELUM DITAGIH"
            color = MaterialTheme.colorScheme.onSurfaceVariant
        }
        customer.isPaid -> {
            label = "LUNAS"
            color = bmaxTokens().success
        }
        else -> {
            label = "BELUM BAYAR"
            color = MaterialTheme.colorScheme.error
        }
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .testTag("customer_payment_status")
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                color = color,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                letterSpacing = 0.4.sp
            )
        )
    }
}

/** `202611` → `Nov 26`; periode gabungan IRISAN ditampilkan berurutan. */
fun formatBillPeriod(raw: String): String {
    val parts = raw.split(',').map { it.trim() }.filter { it.isNotBlank() }
    if (parts.isEmpty()) return "-"
    return parts.joinToString(" / ") { BillingPeriod.tinyLabel(it) }
}

@Composable
fun CustomerDetailRow(label: String, value: String) {    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp
            ),
            modifier = Modifier.width(110.dp)
        )
        Text(
            text = ": ",
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp
            )
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp
            ),
            modifier = Modifier.weight(1f)
        )
    }
}

