package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.BmaxRepository
import com.example.data.repository.UserRole
import com.example.ui.screens.adminpanel.AdminWilayahTagihanScreen
import com.example.ui.navigation.MainTab
import com.example.ui.screens.admin.AdminDashboardScreen
import com.example.ui.screens.dashboard.DashboardScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.example.ui.screens.customer.CustomerListScreen
import com.example.ui.screens.payment.InvoicePaymentListScreen
import com.example.ui.screens.profile.ProfileScreen
import com.example.ui.screens.report.ReportScreen
import com.example.ui.theme.*

/**
 * Base Navigation Scaffold in Jetpack Compose to manage views between
 * Dashboard, Monitoring, and Field Management modules.
 */
@Composable
fun MainScreen(
    repository: BmaxRepository,
    onNavigateToCustomerDetail: (String) -> Unit,
    onNavigateToInvoiceEntry: (String) -> Unit,
    onNavigateToInvoiceHistory: () -> Unit = {},
    onNavigateToMapping: () -> Unit,
    onNavigateToRanking: () -> Unit,
    onNavigateToPrinter: () -> Unit,
    onNavigateToSync: () -> Unit,
    onNavigateToPdil: (String) -> Unit,
    onNavigateToPdilMenu: () -> Unit = {},
    onNavigateToBroadcastInbox: () -> Unit = {},
    onNavigateToFieldManagement: () -> Unit = {},
    onNavigateToCategoryCustomers: (String) -> Unit = {},
    onNavigateToAdminBillerManagement: () -> Unit = {},
    onNavigateToAdminUserManagement: () -> Unit = {},
    onNavigateToAdminCustomerManagement: () -> Unit = {},
    onNavigateToAdminBillingManagement: () -> Unit = {},
    onNavigateToAdminDatabaseSync: () -> Unit = {},
    onNavigateToAdminSystemConfiguration: () -> Unit = {},
    onNavigateToAdminPanel: () -> Unit = {},
    onNavigateToPpob: () -> Unit = {},
    onNavigateToPpobPay: (String) -> Unit = {},
    onLogout: () -> Unit
) {
    var currentTab by rememberSaveable { mutableStateOf(MainTab.HOME) }
    // Back hardware mengikuti panah Back di header Pelanggan: kembali ke Dashboard dari tab
    // mana pun. Di Dashboard, Back tetap memakai perilaku sistem (keluar aplikasi).
    BackHandler(enabled = currentTab != MainTab.HOME) {
        currentTab = MainTab.HOME
    }
    // Preset filter layar pelanggan saat dibuka dari dashboard (drill-down RBM/kategori).
    // Hidup di memori UI saja — tidak menyentuh repository/database.
    var customerTabPresetRbm by rememberSaveable { mutableStateOf<String?>(null) }
    var customerTabPresetCategory by rememberSaveable { mutableStateOf<String?>(null) }
    val customers by repository.scopedCustomers.collectAsState(initial = emptyList())
    val currentUser by repository.currentUser.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // Biller hanya melihat 4 tab (tanpa Monitoring); Admin/Supervisor melihat kelima tab.
    val visibleTabs = remember(currentUser.role) {
        if (currentUser.role == UserRole.BILLER) {
            listOf(MainTab.HOME, MainTab.CUSTOMER, MainTab.BILLING, MainTab.SETTINGS)
        } else {
            listOf(MainTab.HOME, MainTab.CUSTOMER, MainTab.MONITORING, MainTab.BILLING, MainTab.SETTINGS)
        }
    }

    // Label tab per role: BILLER TIDAK PERNAH berubah (tampilan biller dipertahankan persis);
    // ADMIN/SUPERVISOR melihat tab tagihan sebagai "Tagihan per Wilayah".
    val tabLabels = remember(currentUser.role) {
        if (currentUser.role == UserRole.BILLER) {
            emptyMap()
        } else {
            mapOf(MainTab.BILLING to "Tagihan per Wilayah")
        }
    }

    // Guard: bila role berubah sehingga tab aktif tidak lagi terlihat, kembali ke Dashboard.
    LaunchedEffect(visibleTabs, currentTab) {
        if (currentTab !in visibleTabs) {
            currentTab = MainTab.HOME
        }
    }

    // HEARTBEAT POSISI BILLER untuk Monitoring GPS Admin/Supervisor.
    // Hanya berjalan saat role BILLER dan aplikasi terbuka (tanpa service latar, tanpa
    // mengubah layar/alur kerja Biller). Best-effort: izin kurang / GPS mati / jaringan
    // gagal tidak pernah memunculkan error ke Biller. Server menolak role selain BILLER.
    LaunchedEffect(currentUser.role, currentUser.id) {
        if (currentUser.role != UserRole.BILLER) return@LaunchedEffect
        val provider = com.example.location.OperationalLocationProvider(context)
        while (true) {
            val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.ACCESS_FINE_LOCATION
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (granted) {
                runCatching {
                    provider.getFreshLocation(8_000L)?.let { loc ->
                        repository.publishBillerLiveLocation(
                            lat = loc.latitude, lng = loc.longitude, accuracyM = loc.accuracy.toDouble()
                        )
                    }
                }
            }
            delay(60_000L)
        }
    }

    val activeTokens = bmaxTokens()
    val isDark = activeTokens.isDark
    val scaffoldBg = activeTokens.background

    Scaffold(
        bottomBar = {
            BmaxBottomNavigation(
                currentTab = currentTab,
                visibleTabs = visibleTabs,
                tabLabels = tabLabels,
                onTabSelected = { currentTab = it },
                isDarkTheme = isDark
            )
        },
        containerColor = scaffoldBg
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = paddingValues.calculateBottomPadding())
        ) {
            // SaveableStateProvider per tab: state `rememberSaveable` tiap layar (filter,
            // pencarian, halaman, scroll) selamat saat pindah tab — termasuk ganti tema via
            // tab Lainnya — tanpa reset ke nilai awal.
            val tabStateHolder = rememberSaveableStateHolder()
            tabStateHolder.SaveableStateProvider(currentTab.name) {
                when (currentTab) {
                MainTab.HOME -> {
                    DashboardScreen(
                        repository = repository,
                        onNavigateToCustomers = { currentTab = MainTab.CUSTOMER },
                        onNavigateToInvoiceList = { currentTab = MainTab.BILLING },
                        onOpenCustomersWithFilter = { rbm, category ->
                            // Buka tab Pelanggan dengan filter RBM & kategori terpilih
                            // di drill-down STATUS OPERASIONAL.
                            customerTabPresetRbm = rbm
                            customerTabPresetCategory = category
                            currentTab = MainTab.CUSTOMER
                        },
                        onNavigateToMonitoring = { currentTab = MainTab.MONITORING },
                        onNavigateToMapping = onNavigateToMapping,
                        onNavigateToRanking = onNavigateToRanking,
                        onNavigateToPrinter = onNavigateToPrinter,
                        onNavigateToSync = onNavigateToSync,
                        onNavigateToPdil = {
                            // Menu PDIL tingkat scope: pilih RBM lalu pelanggan (bukan pelanggan pertama).
                            onNavigateToPdilMenu()
                        },
                        onNavigateToBroadcastInbox = onNavigateToBroadcastInbox,
                        onNavigateToPpob = onNavigateToPpob
                    )
                }
                MainTab.CUSTOMER -> {
                    CustomerListScreen(
                        repository = repository,
                        initialRbmFilter = customerTabPresetRbm,
                        initialCategoryFilter = customerTabPresetCategory,
                        onBackClick = { currentTab = MainTab.HOME },
                        onCustomerClick = onNavigateToCustomerDetail
                    )
                }
                MainTab.MONITORING -> {
                    ReportScreen(
                        repository = repository
                    )
                }
                MainTab.BILLING -> {
                    // BILLER tetap memakai daftar tagihan/invoice yang sudah ada. ADMIN dan
                    // SUPERVISOR melihat agregat tagihan per wilayah (bukan daftar invoice
                    // biller) supaya tab "Tagihan per Wilayah" benar-benar berisi data wilayah.
                    if (currentUser.role == UserRole.BILLER) {
                        InvoicePaymentListScreen(
                            repository = repository,
                            onInvoiceClick = onNavigateToInvoiceEntry,
                            onNavigateToHistory = onNavigateToInvoiceHistory,
                            onPayClick = onNavigateToPpobPay
                        )
                    } else {
                        AdminWilayahTagihanScreen(repository = repository)
                    }
                }
                MainTab.SETTINGS -> {
                    ProfileScreen(
                        repository = repository,
                        onNavigateToPrinter = onNavigateToPrinter,
                        onNavigateToSync = onNavigateToSync,
                        onNavigateToAdminPanel = onNavigateToAdminPanel,
                        onNavigateToFieldTask = onNavigateToFieldManagement,
                        onNavigateToCategory = onNavigateToCategoryCustomers,
                        onNavigateToPdilMenu = {
                            // Menu PDIL tingkat scope: pilih RBM lalu pelanggan (bukan pelanggan pertama).
                            onNavigateToPdilMenu()
                        },
                        onLogout = onLogout
                    )
                }
                }
            }

        }
    }
}

@Composable
fun BmaxBottomNavigation(
    currentTab: MainTab,
    visibleTabs: List<MainTab>,
    tabLabels: Map<MainTab, String> = emptyMap(),
    onTabSelected: (MainTab) -> Unit,
    isDarkTheme: Boolean = false,
) {
    val tokens = bmaxTokens()

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        color = tokens.navBackground,
        shadowElevation = if (tokens.isDark) 8.dp else 12.dp
    ) {
        Column {
            HorizontalDivider(color = tokens.navBorder, thickness = 1.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp)
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                visibleTabs.forEach { tab ->
                    val (selectedIcon, unselectedIcon) = tabIcons(tab)
                    BottomNavItem(
                        tab = tab,
                        label = tabLabels[tab] ?: tab.title,
                        selectedIcon = selectedIcon,
                        unselectedIcon = unselectedIcon,
                        isSelected = currentTab == tab,
                        isDarkTheme = isDarkTheme,
                        onClick = { onTabSelected(tab) }
                    )
                }
            }
        }
    }
}

private fun tabIcons(tab: MainTab): Pair<ImageVector, ImageVector> = when (tab) {
    MainTab.HOME -> Icons.Filled.Dashboard to Icons.Outlined.Dashboard
    MainTab.CUSTOMER -> Icons.Filled.People to Icons.Outlined.People
    MainTab.MONITORING -> Icons.Filled.Assessment to Icons.Outlined.Assessment
    MainTab.BILLING -> Icons.Filled.ReceiptLong to Icons.Outlined.ReceiptLong
    MainTab.SETTINGS -> Icons.Filled.Settings to Icons.Outlined.Settings
}

@Composable
private fun BottomNavItem(
    tab: MainTab,
    label: String,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    isSelected: Boolean,
    isDarkTheme: Boolean = false,
    onClick: () -> Unit
) {
    val tokens = bmaxTokens()
    val activeBg = tokens.navActiveContainer
    val activeIconTint = tokens.navActiveIcon
    val inactiveIconTint = tokens.navInactiveIcon
    val activeTextTint = tokens.navActiveIcon
    val inactiveTextTint = tokens.navInactiveIcon

    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(32.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (isSelected) activeBg else Color.Transparent)
                .then(
                    if (isSelected && isDarkTheme) Modifier.border(1.dp, tokens.navActiveBorder, RoundedCornerShape(16.dp))
                    else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isSelected) selectedIcon else unselectedIcon,
                contentDescription = label,
                tint = if (isSelected) activeIconTint else inactiveIconTint,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) activeTextTint else inactiveTextTint
            )
        )
    }
}

