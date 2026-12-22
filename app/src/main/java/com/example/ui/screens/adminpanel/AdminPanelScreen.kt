package com.example.ui.screens.adminpanel

import android.content.Intent
import android.graphics.BitmapFactory
import android.location.Geocoder
import androidx.compose.foundation.Image
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.entity.SyncQueueEntity
import com.example.data.repository.AdminBillerDto
import com.example.data.repository.BmaxRepository
import com.example.data.repository.UserRole
import com.example.util.admin.AdminActivityEvent
import com.example.util.admin.AdminAuditLog
import com.example.util.admin.AdminCsv
import com.example.util.admin.AdminCustomerFilter
import com.example.util.admin.AdminCustomerRow
import com.example.util.admin.AdminGpsUser
import com.example.util.admin.AdminLiveGps
import com.example.util.admin.AdminMonitoringTabs
import com.example.util.admin.AdminUserSearch
import com.example.util.admin.AdminWilayahTagihan
import com.example.util.admin.AdminOpsFormat
import com.example.util.admin.AdminOpsViewModel
import com.example.util.admin.AdminPasswordPolicy
import com.example.util.admin.AdminPermissions
import com.example.util.admin.AdminTablePager
import com.example.util.admin.AdminTableState
import com.example.util.admin.AdminTransactionRow
import com.example.util.admin.serverKey
import com.example.util.admin.AdminSystemHealth
import com.example.util.admin.AdminPanelViewModel
import com.example.util.admin.UserRoleEnum
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import java.util.Locale

// =====================================================================================
// SHELL: SIDEBAR + HEADER + KONTEN (§1, §39)
// =====================================================================================

private data class AdminMenu(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val badge: (AdminPanelViewModel.DashboardData) -> Int = { 0 }
)

/** Halaman yang hanya boleh dibuka Admin; dicek juga saat render, bukan hanya menu. */
private val ADMIN_ONLY_PAGES = setOf(
    "operations", "vps", "docker", "supabase", "database", "worker",
    "integrity", "history", "sinkronisasi", "pengaturan", "masterdata"
)

/** Grup menu panel; urutan grup dan isinya ditentukan role. */
private data class AdminMenuGroup(
    val title: String,
    val menus: List<AdminMenu>
)

/**
 * Menu panel P0. ADMIN mendapat seluruh modul; SUPERVISOR hanya modul operasional
 * ULP dan tidak pernah mendapat VPS/Docker/Supabase/PostgreSQL/Worker, konfigurasi,
 * sinkronisasi global, master data, atau pusat operasional infrastruktur.
 * Ini hanya pembatas navigasi — RPC/RLS tetap menjadi kontrol otoritatif di server.
 */
private fun adminMenuGroups(role: UserRole): List<AdminMenuGroup> = when (role) {
    UserRole.ADMIN -> listOf(
        AdminMenuGroup(
            "UTAMA", listOf(
                AdminMenu("dashboard", "Ringkasan", Icons.Filled.Dashboard),
                AdminMenu("operations", "Pusat Operasional", Icons.Filled.MonitorHeart)
            )
        ),
        AdminMenuGroup(
            "DATA", listOf(
                AdminMenu("pelanggan", "Pelanggan", Icons.Filled.Groups),
                AdminMenu("tagihan", "Tagihan", Icons.Filled.ReceiptLong),
                AdminMenu("transaksi", "Transaksi", Icons.Filled.ReceiptLong),
                AdminMenu("monitoring", "Monitoring", Icons.Filled.BarChart),
                AdminMenu("gps", "Monitoring GPS", Icons.Filled.LocationOn) { it.gpsOffline }
            )
        ),
        AdminMenuGroup(
            "ORGANISASI", listOf(
                AdminMenu("pengguna", "Pengguna / Biller", Icons.Filled.Person),
                AdminMenu("laporan", "Laporan", Icons.Filled.Description),
                AdminMenu("masterdata", "Master Data", Icons.Filled.List)
            )
        ),
        AdminMenuGroup(
            "SISTEM", listOf(
                AdminMenu("vps", "Monitoring VPS", Icons.Filled.Dns),
                AdminMenu("docker", "Docker & Service", Icons.Filled.Memory),
                AdminMenu("supabase", "Supabase Local", Icons.Filled.Cloud),
                AdminMenu("database", "PostgreSQL", Icons.Filled.Storage),
                AdminMenu("worker", "Worker & Redis", Icons.Filled.Build),
                AdminMenu("integrity", "Audit Data", Icons.Filled.FactCheck),
                AdminMenu("history", "Riwayat Insiden", Icons.Filled.History),
                AdminMenu("sinkronisasi", "Sinkronisasi", Icons.Filled.Sync) { it.syncFailed },
                AdminMenu("pengaturan", "Konfigurasi Sistem", Icons.Filled.Settings),
                AdminMenu("audit", "Audit Aktivitas", Icons.Filled.History)
            )
        ),
        AdminMenuGroup(
            "AKUN", listOf(
                AdminMenu("notifikasi", "Notifikasi", Icons.Filled.Notifications) { it.unreadNotifications }
            )
        )
    )

    UserRole.SUPERVISOR -> listOf(
        AdminMenuGroup(
            "HARI INI", listOf(
                AdminMenu("dashboard", "Ringkasan", Icons.Filled.Dashboard)
            )
        ),
        AdminMenuGroup(
            "WILAYAH", listOf(
                AdminMenu("pelanggan", "Pelanggan", Icons.Filled.Groups),
                AdminMenu("tagihan", "Tagihan", Icons.Filled.ReceiptLong),
                AdminMenu("transaksi", "Transaksi", Icons.Filled.ReceiptLong),
                AdminMenu("monitoring", "Monitoring", Icons.Filled.BarChart),
                AdminMenu("gps", "Monitoring GPS", Icons.Filled.LocationOn) { it.gpsOffline }
            )
        ),
        AdminMenuGroup(
            "TIM", listOf(
                AdminMenu("pengguna", "Biller & Aktivitas", Icons.Filled.Person),
                AdminMenu("laporan", "Laporan", Icons.Filled.Description),
                AdminMenu("audit", "Audit Aktivitas", Icons.Filled.History)
            )
        ),
        AdminMenuGroup(
            "LAINNYA", listOf(
                AdminMenu("notifikasi", "Notifikasi", Icons.Filled.Notifications) { it.unreadNotifications }
            )
        )
    )

    // Role router tidak membuka panel untuk BILLER; daftar kosong menjaga kontrak UI aman.
    else -> emptyList()
}

@Composable
fun AdminPanelScreen(repository: BmaxRepository, onBack: () -> Unit, onLogout: () -> Unit) {
    val vm: AdminPanelViewModel = viewModel(factory = simpleAdminFactory(repository))
    val opsVm = rememberAdminOpsViewModel(repository)
    val dash by vm.dashboard.collectAsState()
    val user by repository.currentUser.collectAsState()
    val compact = LocalConfiguration.current.screenWidthDp < 700
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var sidebarOpen by remember { mutableStateOf(!compact) }
    var selected by remember { mutableStateOf("dashboard") }
    var globalQuery by remember { mutableStateOf("") }

    LaunchedEffect(compact) {
        sidebarOpen = !compact
        if (compact) drawerState.close()
    }
    LaunchedEffect(globalQuery) {
        vm.filter.value = vm.filter.value.copy(query = globalQuery)
    }

    val isAdmin = user.role == UserRole.ADMIN
    val menuGroups = remember(user.role) { adminMenuGroups(user.role) }
    val menus = remember(menuGroups) { menuGroups.flatMap { it.menus } }

    // Bila role/izin berubah, halaman yang tidak lagi tersedia tidak boleh tetap terbuka.
    LaunchedEffect(menus) {
        if (menus.none { it.id == selected }) {
            selected = menus.firstOrNull()?.id ?: "dashboard"
        }
    }

    val openMenu: (String) -> Unit = { id ->
        selected = id
        if (compact) scope.launch { drawerState.close() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = compact,
        drawerContent = {
            ModalDrawerSheet {
                AdminSidebar(
                    groups = menuGroups, selected = selected, onSelect = openMenu,
                    dash = dash, user = user, isAdmin = isAdmin,
                    onCollapse = { scope.launch { drawerState.close() } },
                    onLogout = onLogout,
                    modifier = Modifier.fillMaxHeight().width(300.dp)
                )
            }
        }
    ) {
        Scaffold(
            bottomBar = {
                if (compact) {
                    AdminBottomBar(
                        selected = selected,
                        isAdmin = isAdmin,
                        onSelect = openMenu,
                        onMore = { scope.launch { drawerState.open() } }
                    )
                }
            }
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.background)) {
                if (!compact && sidebarOpen) {
                    AdminSidebar(
                        groups = menuGroups, selected = selected, onSelect = openMenu,
                        dash = dash, user = user, isAdmin = isAdmin,
                        onCollapse = { sidebarOpen = false },
                        onLogout = onLogout,
                        modifier = Modifier.width(264.dp)
                    )
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    AdminHeader(
                        title = menus.firstOrNull { it.id == selected }?.label ?: "Dashboard",
                        query = globalQuery, onQueryChange = { globalQuery = it },
                        sidebarOpen = if (compact) drawerState.isOpen else sidebarOpen,
                        onToggleSidebar = {
                            if (compact) scope.launch { drawerState.open() } else sidebarOpen = !sidebarOpen
                        },
                        dash = dash, user = user, onLogout = onLogout,
                        compact = compact
                    )
                    Box(Modifier.weight(1f)) {
                        if (!isAdmin && selected in ADMIN_ONLY_PAGES) {
                            AdminRestrictedPage()
                        } else when (selected) {
                            "dashboard" -> DashboardPage(vm, dash, opsVm, isAdmin = isAdmin, onOpenMenu = openMenu)
                            "operations" -> OpsCenterPage(opsVm, onOpenPage = openMenu)
                            "vps" -> OpsVpsPage(opsVm)
                            "docker" -> OpsDockerPage(opsVm)
                            "supabase" -> OpsSupabasePage(opsVm)
                            "database" -> OpsDatabasePage(opsVm)
                            "worker" -> OpsWorkerPage(opsVm)
                            "integrity" -> OpsIntegrityPage(opsVm)
                            "history" -> OpsHistoryPage(opsVm)
                            "pelanggan" -> PelangganPage(vm)
                            "tagihan" -> TagihanPage(vm)
                            "monitoring" -> MonitoringPage(vm)
                            "gps" -> GpsPage(vm, dash)
                            "pengguna" -> PenggunaPage(vm)
                            "laporan" -> LaporanPage(vm, dash)
                            "transaksi" -> TransaksiPage(vm)
                            "sinkronisasi" -> SinkronisasiPage(vm, dash)
                            "masterdata" -> MasterDataPage(vm, dash)
                            "notifikasi" -> NotifikasiPage(vm)
                            "pengaturan" -> OpsSettingsPage(
                                opsVm,
                                canManage = user.role == UserRole.ADMIN
                            )
                            "audit" -> AuditPage(vm)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminRestrictedPage() {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text("Halaman ini hanya untuk Admin", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Supervisor tidak memiliki akses ke infrastruktur, konfigurasi global, " +
                "sinkronisasi global, atau master data. Data operasional ULP tetap tersedia di menu Wilayah dan Tim.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun AdminBottomBar(
    selected: String,
    isAdmin: Boolean,
    onSelect: (String) -> Unit,
    onMore: () -> Unit
) {
    // Supervisor tidak diberi pintu masuk ke Pusat Operasional/infrastruktur dari bottom bar.
    val core = if (isAdmin) listOf(
        Triple("dashboard", "Ringkasan", Icons.Filled.Dashboard),
        Triple("pelanggan", "Pelanggan", Icons.Filled.Groups),
        Triple("monitoring", "Monitoring", Icons.Filled.BarChart),
        Triple("operations", "Operasional", Icons.Filled.MonitorHeart)
    ) else listOf(
        Triple("dashboard", "Ringkasan", Icons.Filled.Dashboard),
        Triple("pelanggan", "Pelanggan", Icons.Filled.Groups),
        Triple("tagihan", "Tagihan", Icons.Filled.ReceiptLong),
        Triple("monitoring", "Monitoring", Icons.Filled.BarChart)
    )
    val opsPages = setOf("operations", "vps", "docker", "supabase", "database", "worker", "integrity", "history")
    NavigationBar {
        core.forEach { (id, label, icon) ->
            val active = selected == id || (id == "operations" && selected in opsPages)
            NavigationBarItem(
                selected = active,
                onClick = { onSelect(id) },
                icon = { Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp)) },
                label = { Text(label, fontSize = 9.sp) }
            )
        }
        NavigationBarItem(
            selected = false,
            onClick = onMore,
            icon = { Icon(Icons.Filled.MoreHoriz, contentDescription = "Menu", modifier = Modifier.size(20.dp)) },
            label = { Text("Menu", fontSize = 9.sp) }
        )
    }
}

private fun simpleAdminFactory(repository: BmaxRepository) = object : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
        AdminPanelViewModel(repository) as T
}

// =====================================================================================
// SIDEBAR (§1)
// =====================================================================================

@Composable
private fun AdminSidebar(
    groups: List<AdminMenuGroup>,
    selected: String,
    onSelect: (String) -> Unit,
    dash: AdminPanelViewModel.DashboardData,
    user: com.example.data.repository.UserSession,
    isAdmin: Boolean,
    onCollapse: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
            Box(
                Modifier.size(34.dp).background(AdminUi.Blue, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) { Text("B", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Bmax SuperApps", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(
                    if (isAdmin) "Admin · seluruh ULP" else "Supervisor · ${dash.scopeLabel}",
                    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            groups.forEach { group ->
                Text(
                    group.title,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 10.dp, top = 12.dp, bottom = 4.dp)
                )
                group.menus.forEach { menu ->
                    val active = menu.id == selected
                    val badge = menu.badge(dash)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (active) AdminUi.Blue.copy(alpha = 0.12f) else Color.Transparent, RoundedCornerShape(10.dp))
                            .clickable { onSelect(menu.id) }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            menu.icon, contentDescription = menu.label, modifier = Modifier.size(19.dp),
                            tint = if (active) AdminUi.Blue else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            menu.label, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) AdminUi.Blue else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        if (badge > 0) {
                            Box(
                                Modifier.background(AdminUi.Red, CircleShape).padding(horizontal = 6.dp, vertical = 1.dp)
                            ) { Text("$badge", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        AdminCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(if (dash.totalCustomers > 0) AdminUi.Green else AdminUi.Gray, CircleShape))
                Spacer(Modifier.width(6.dp))
                Text("DB", fontSize = 11.sp)
                Spacer(Modifier.width(12.dp))
                Box(
                    Modifier.size(8.dp).background(
                        if (dash.health.realtime.severity == AdminActivityEvent.Severity.INFO) AdminUi.Green
                        else if (dash.health.realtime.severity == AdminActivityEvent.Severity.WARNING) AdminUi.Amber
                        else AdminUi.Red, CircleShape
                    )
                )
                Spacer(Modifier.width(6.dp))
                Text("Realtime", fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
            Box(
                Modifier.size(32.dp).background(AdminUi.Violet.copy(alpha = 0.2f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    user.name.take(1).uppercase().ifBlank { "A" },
                    color = AdminUi.Violet, fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(user.name.ifBlank { "Admin" }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(user.role.displayName, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onLogout) { Text("Keluar", fontSize = 11.sp, color = AdminUi.Red) }
        }
    }
}

// =====================================================================================
// HEADER (§1)
// =====================================================================================

@Composable
private fun AdminHeader(
    title: String,
    query: String,
    onQueryChange: (String) -> Unit,
    sidebarOpen: Boolean,
    onToggleSidebar: () -> Unit,
    dash: AdminPanelViewModel.DashboardData,
    user: com.example.data.repository.UserSession,
    onLogout: () -> Unit,
    compact: Boolean
) {
    var showProfileMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 14.dp, vertical = 8.dp)) {
        if (compact) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onToggleSidebar) {
                    Icon(Icons.Filled.Menu, contentDescription = "Menu")
                }
                Column(Modifier.weight(1f)) {
                    Text("Bmax SuperApps", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(title, fontSize = 10.sp, color = AdminUi.Blue, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    Modifier.size(34.dp).background(AdminUi.Violet.copy(alpha = 0.2f), CircleShape)
                        .clickable { showProfileMenu = !showProfileMenu },
                    contentAlignment = Alignment.Center
                ) {
                    Text(user.name.take(1).uppercase().ifBlank { "A" }, color = AdminUi.Violet, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = query, onValueChange = onQueryChange,
                placeholder = { Text("Cari IDPEL / nama / biller…", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, Modifier.size(18.dp)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(12.dp)
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onToggleSidebar) {
                    Icon(if (sidebarOpen) Icons.Filled.Close else Icons.Filled.Menu, contentDescription = "Menu")
                }
                Column(Modifier.width(150.dp)) {
                    Text("Bmax SuperApps", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(title, fontSize = 10.sp, color = AdminUi.Blue, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = query, onValueChange = onQueryChange,
                    placeholder = { Text("Cari IDPEL / nama / biller…", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, Modifier.size(18.dp)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f).height(52.dp),
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.width(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(if (dash.totalCustomers > 0) AdminUi.Green else AdminUi.Gray, CircleShape))
                    Spacer(Modifier.width(4.dp))
                    Text("DB", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier.size(8.dp).background(
                            when (dash.health.realtime.severity) {
                                AdminActivityEvent.Severity.INFO -> AdminUi.Green
                                AdminActivityEvent.Severity.WARNING -> AdminUi.Amber
                                else -> AdminUi.Red
                            }, CircleShape
                        )
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        dash.health.realtime.status.substringBefore(":"),
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier.size(34.dp).background(AdminUi.Violet.copy(alpha = 0.2f), CircleShape)
                        .clickable { showProfileMenu = !showProfileMenu },
                    contentAlignment = Alignment.Center
                ) {
                    Text(user.name.take(1).uppercase().ifBlank { "A" }, color = AdminUi.Violet, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (showProfileMenu) {
            Spacer(Modifier.height(6.dp))
            AdminCard {
                AdminDetailRow("Nama", user.name.ifBlank { "-" })
                AdminDetailRow("Role", user.role.displayName)
                AdminDetailRow("Cakupan", dash.scopeLabel)
                TextButton(onClick = onLogout) { Text("Logout", color = AdminUi.Red) }
            }
        }
    }
}

// =====================================================================================
// DASHBOARD (§2, §39)
// =====================================================================================

@Composable
private fun DashboardPage(
    vm: AdminPanelViewModel,
    dash: AdminPanelViewModel.DashboardData,
    opsVm: AdminOpsViewModel,
    isAdmin: Boolean,
    onOpenMenu: (String) -> Unit
) {
    val title = if (isAdmin) "Dashboard Admin" else "Dashboard Supervisor"
    val scopeLabel = dash.scopeLabel
    val ops by opsVm.health.collectAsState()
    // P0: satu filter periode untuk grafik — tidak ada dua baris chip yang saling bertentangan.
    var period by remember { mutableStateOf("6 bulan") }
    LaunchedEffect(isAdmin) { if (isAdmin) opsVm.refreshHealth(showLoading = false) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        item {
            Column(Modifier.padding(top = 12.dp)) {
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (isAdmin) {
                        "Scope: $scopeLabel • Monitoring layanan, pelanggan, sinkronisasi, dan aktivitas Bmax SuperApps secara real-time."
                    } else {
                        "Scope: $scopeLabel • Pelanggan, tagihan, kinerja biller, dan aktivitas ULP Anda."
                    },
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Periode",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScrollable()) {
                    listOf("7 hari", "30 hari", "6 bulan", "12 bulan").forEach { chip ->
                        AdminFilterChip(chip, chip == period, { period = chip })
                    }
                }
                Spacer(Modifier.height(12.dp))
                // KPI (§2): RPTAG = billAmount murni, TANPA admin PLN (§3).
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AdminKpiCard(
                        "Total Pelanggan", "${dash.totalCustomers}",
                        dash.paidChangePercent?.let { "Periode aktif: ${dash.activePeriodLabel} • %+,.1f%% vs bulan lalu".format(it) }
                            ?: "Periode aktif: ${dash.activePeriodLabel}",
                        AdminUi.Blue, Modifier.weight(1f)
                    )
                    AdminKpiCard(
                        "Tagihan Aktif", "${dash.unpaidCount}",
                        "Korektif ${dash.korektifCount} • Irisan ${dash.irisanCount} • Preventif ${dash.preventifCount}" +
                            if (dash.paidAnomalies > 0) " • ⚠ ${dash.paidAnomalies} PAID tanpa nominal" else "",
                        AdminUi.Orange, Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AdminKpiCard(
                        "Sudah Dibayar", "${dash.paidCount}",
                        "%.1f%% lunas dari total".format(dash.paidPercent), AdminUi.Green, Modifier.weight(1f)
                    )
                    AdminKpiCard(
                        "Total RPTAG", AdminUi.compact(dash.totalRptag),
                        "Outstanding (tanpa admin PLN) • invoice ${AdminUi.compact(dash.invoiceOutstanding)}",
                        AdminUi.Violet, Modifier.weight(1f)
                    )
                }
            }
        }
        if (isAdmin) {
            item {
                val snap = ops.data?.latest
            AdminSectionTitle("Infrastruktur & Operasional")
            if (snap == null) {
                AdminCard {
                    Text(
                        ops.error ?: "Snapshot VPS belum tersedia. Buka Pusat Operasional untuk memuat metrik aktual.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = { onOpenMenu("operations") }) {
                        Text("Buka Pusat Operasional →", fontSize = 11.sp)
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f).clickable { onOpenMenu("vps") }) {
                        AdminKpiCard(
                            "VPS", AdminOpsFormat.pct(snap.host?.cpuPct),
                            "RAM ${AdminOpsFormat.pct(snap.host?.memUsedPct)} • disk ${AdminOpsFormat.pct(snap.host?.diskUsedPct)}",
                            AdminUi.Blue
                        )
                    }
                    Box(Modifier.weight(1f).clickable { onOpenMenu("docker") }) {
                        AdminKpiCard(
                            "Docker", "${snap.docker?.running ?: 0}/${snap.docker?.total ?: 0}",
                            "${snap.docker?.unhealthy ?: 0} container bermasalah",
                            if ((snap.docker?.unhealthy ?: 0) > 0) AdminUi.Red else AdminUi.Green
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f).clickable { onOpenMenu("database") }) {
                        AdminKpiCard(
                            "PostgreSQL", "${snap.postgres?.connections ?: "—"}/${snap.postgres?.maxConnections ?: "—"}",
                            "Cache ${AdminOpsFormat.pct(snap.postgres?.cacheHitPct)} • lock ${snap.postgres?.locksWaiting ?: 0}",
                            AdminUi.Violet
                        )
                    }
                    Box(Modifier.weight(1f).clickable { onOpenMenu("worker") }) {
                        AdminKpiCard(
                            "Worker Bmax", AdminOpsFormat.text(snap.worker?.containerState),
                            "Retry ${snap.worker?.retryPending ?: 0} • sync ${snap.worker?.syncRunning ?: 0}",
                            if (snap.worker?.containerState == "running") AdminUi.Green else AdminUi.Red
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${snap.alerts.size} alert • ${snap.alerts.count { it.severity == com.example.util.admin.AdminOpsSeverity.CRITICAL }} kritis • snapshot ${shortTime(snap.capturedAt)}",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { onOpenMenu("operations") }) {
                        Text("Pusat Operasional →", fontSize = 11.sp)
                    }
                }
            }
        }
        }
        item {
            AdminSectionTitle("Grafik Pembayaran")
            AdminCard {
                if (dash.paymentBuckets.isEmpty() && dash.paymentMonthly6.isEmpty()) {
                    EmptyHint("Belum ada pembayaran tersimpan")
                }
                when (period) {
                    "7 hari" -> dash.paymentBuckets.take(7).forEach { b ->
                        val maxCount = dash.paymentBuckets.maxOfOrNull { it.paidCount }?.coerceAtLeast(1) ?: 1
                        AdminBarRow(b.label, "${b.paidCount} bayar • ${AdminUi.compact(b.amount)}", b.paidCount.toDouble() / maxCount, AdminUi.Blue)
                    }
                    "30 hari" -> dash.paymentBuckets.forEach { b ->
                        val maxCount = dash.paymentBuckets.maxOfOrNull { it.paidCount }?.coerceAtLeast(1) ?: 1
                        AdminBarRow(b.label, "${b.paidCount} bayar • ${AdminUi.compact(b.amount)}", b.paidCount.toDouble() / maxCount, AdminUi.Blue)
                    }
                    "6 bulan" -> dash.paymentMonthly6.forEach { b ->
                        val max = dash.paymentMonthly6.maxOfOrNull { it.paidCount }?.coerceAtLeast(1) ?: 1
                        AdminBarRow(b.label, "${b.paidCount} bayar • ${AdminUi.compact(b.amount)}", b.paidCount.toDouble() / max, AdminUi.Blue)
                    }
                    else -> dash.paymentMonthly12.forEach { b ->
                        val max = dash.paymentMonthly12.maxOfOrNull { it.paidCount }?.coerceAtLeast(1) ?: 1
                        AdminBarRow(b.label, "${b.paidCount} bayar • ${AdminUi.compact(b.amount)}", b.paidCount.toDouble() / max, AdminUi.Blue)
                    }
                }
            }
        }
        item {
            AdminSectionTitle("Status Tagihan")
            AdminCard {
                val total = dash.totalCustomers.coerceAtLeast(1)
                AdminBarRow("Lunas", "${dash.paidCount}", dash.paidCount.toDouble() / total, AdminUi.Green)
                AdminBarRow("Korektif", "${dash.korektifCount}", dash.korektifCount.toDouble() / total, AdminUi.Amber)
                AdminBarRow("Irisan", "${dash.irisanCount}", dash.irisanCount.toDouble() / total, AdminUi.Red)
                AdminBarRow("Preventif", "${dash.preventifCount}", dash.preventifCount.toDouble() / total, AdminUi.Sky)
            }
        }
        item {
            AdminSectionTitle("Performa Biller (Top 5)")
            AdminCard {
                if (dash.billerStats.isEmpty()) EmptyHint("Belum ada data biller")
                dash.billerStats.take(5).forEach { b ->
                    AdminBarRow(
                        b.username, "${b.customers} plg • ${b.paymentRate.toInt()}% lunas • ${AdminUi.compact(b.unpaidRptag)} belum",
                        b.customers.toDouble() / (dash.billerStats.maxOfOrNull { it.customers }?.coerceAtLeast(1) ?: 1),
                        AdminUi.Violet
                    )
                }
            }
        }
        item {
            AdminSectionTitle("Aktivitas Real-time")
            AdminCard {
                if (dash.events.isEmpty()) EmptyHint("Belum ada aktivitas")
                dash.events.take(12).forEach { AdminActivityRow(it) }
            }
        }
        if (isAdmin) {
            item {
                AdminSectionTitle("Sinkronisasi")
            AdminCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val validated = if (dash.syncTotal == 0) 0.0 else dash.syncSuccess * 100.0 / dash.syncTotal
                    AdminProgressRing(validated, "${validated.toInt()}%", "${dash.syncSuccess}/${dash.syncTotal} tervalidasi")
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text("SUCCESS ${dash.syncSuccess}", fontSize = 12.sp, color = AdminUi.Green)
                        Text("PENDING ${dash.syncPending}", fontSize = 12.sp, color = AdminUi.Amber)
                        Text("FAILED ${dash.syncFailed}", fontSize = 12.sp, color = AdminUi.Red)
                        Spacer(Modifier.height(6.dp))
                        TextButton(onClick = { onOpenMenu("sinkronisasi") }) { Text("Buka antrean →", fontSize = 12.sp) }
                    }
                }
            }
        }
        }
        item {
            AdminSectionTitle("GPS User")
            AdminCard {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    GpsChip("LIVE", dash.gpsLive, AdminUi.Green)
                    GpsChip("RECENT", dash.gpsRecent, AdminUi.Sky)
                    GpsChip("STALE", dash.gpsStale, AdminUi.Amber)
                    GpsChip("OFFLINE", dash.gpsOffline, AdminUi.Red)
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { onOpenMenu("gps") }) { Text("Buka Monitoring GPS →", fontSize = 12.sp) }
            }
        }
        if (isAdmin) {
            item {
                AdminSectionTitle("System Health")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminHealthCard(dash.health.database, Modifier.weight(1f))
                AdminHealthCard(dash.health.realtime, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminHealthCard(dash.health.syncEngine, Modifier.weight(1f))
                AdminHealthCard(dash.health.provider, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            AdminHealthCard(dash.health.queue)
        }
        }
        item {
            AdminSectionTitle("Error / Alert Terakhir")
            AdminCard {
                val errors = dash.events.filter { it.severity >= AdminActivityEvent.Severity.WARNING }
                if (errors.isEmpty()) EmptyHint("Tidak ada error terkini")
                errors.take(6).forEach { AdminActivityRow(it) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun Modifier.horizontalScrollable(): Modifier = this

/**
 * Footer tabel server: status pemuatan, tombol halaman berikutnya, batas aman memori, dan
 * keadaan akhir. Dipakai tabel Pelanggan dan Transaksi (§17) — TIDAK ada batas tampilan tetap.
 */
@Composable
private fun <T> TableLoadMoreFooter(
    state: AdminTableState<T>,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    emptyText: String
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        when {
            state.loading -> Text("Memuat dari server…", fontSize = 11.sp, color = AdminUi.Blue)
            state.error != null -> TextButton(onClick = onRetry) { Text("Gagal memuat — coba lagi", fontSize = 12.sp) }
            state.showEmpty -> EmptyHint(emptyText)
            state.loadingMore -> Text("Memuat halaman berikutnya…", fontSize = 11.sp, color = AdminUi.Blue)
            state.atCap -> Text(
                "Batas aman ${AdminTablePager.MAX_ROWS} baris tercapai — persempit pencarian/periode " +
                    "untuk melihat sisanya.",
                fontSize = 11.sp, color = AdminUi.Orange
            )
            state.hasMore -> TextButton(onClick = onLoadMore) {
                Text("Muat ${AdminTablePager.PAGE_SIZE} baris berikutnya", fontSize = 12.sp)
            }
            else -> Text(
                "Semua baris yang cocok sudah dimuat.",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun GpsChip(label: String, count: Int, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(5.dp))
        Text("$label $count", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun EmptyHint(text: String) {
    Text(
        text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 10.dp)
    )
}

// =====================================================================================
// PELANGGAN (§8, §9)
// =====================================================================================

@Composable
private fun PelangganPage(vm: AdminPanelViewModel) {
    // Sumber tabel = SERVER (`admin_list_customers`), bukan cache Room dengan batas tampilan.
    val table by vm.pelangganTable.collectAsState()
    // phase_74: chip LUNAS/UNPAID diterapkan DI SERVER (p_pay_status) sehingga jumlah baris
    // per biller konsisten dengan data tagihan `billings` — bukan disaring dari cache lokal.
    val payFilter by vm.pelangganPayStatus.collectAsState()
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<AdminCustomerRow?>(null) }

    // Halaman pertama dimuat saat menu dibuka.
    LaunchedEffect(Unit) { if (table.items.isEmpty()) vm.loadPelanggan(reset = true) }
    // Pencarian sisi server dengan jeda 400 ms agar tidak menembak RPC setiap ketikan.
    LaunchedEffect(query) {
        if (query.trim() == vm.pelangganQueryValue()) return@LaunchedEffect
        delay(400)
        vm.loadPelanggan(reset = true, query = query)
    }

    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Text(
            "Pelanggan — ${table.items.size} baris termuat",
            fontSize = 15.sp, fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Cari IDPEL / nama / biller (server)", fontSize = 12.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdminFilterChip(
                "Semua",
                selected = payFilter == null,
                onClick = { vm.setPelangganPayStatus(null) }
            )
            AdminFilterChip(
                "LUNAS",
                selected = payFilter == "PAID",
                onClick = { vm.setPelangganPayStatus("PAID") }
            )
            AdminFilterChip(
                "UNPAID",
                selected = payFilter == "UNPAID",
                onClick = { vm.setPelangganPayStatus("UNPAID") }
            )
        }
        Spacer(Modifier.height(6.dp))
        // Cakupan dinyatakan terbuka: daftar tidak lagi dipotong ukuran cache.
        Text(
            "${table.sourceLabel} • filter LUNAS/UNPAID diterapkan di server (phase_74)",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        table.error?.let { err ->
            Spacer(Modifier.height(4.dp))
            Text(err, fontSize = 11.sp, color = AdminUi.Red)
        }
        Spacer(Modifier.height(6.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(table.items, key = { it.serverKey() }) { row ->
                AdminCard(Modifier.padding(vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { selected = row }) {
                        Column(Modifier.weight(1f)) {
                            Text(row.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(
                                "IDPEL ${row.idpel} • ${row.period} • ${row.category} • ${row.biller}",
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                // Kolom tagihan kini DIKIRIM SERVER (phase_74); tampilkan "—"
                                // hanya bila baris benar-benar belum ditagih pada periode itu.
                                if (row.cacheEnriched)
                                    "RPTAG ${AdminUi.rupiah(row.rptag)} • Invoice ${AdminUi.rupiah(row.invoiceTotal)}"
                                else
                                    "Tagihan: — (belum tersedia dari server)",
                                fontSize = 11.sp
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        AdminStatusBadge(row.status)
                    }
                }
            }
            item {
                TableLoadMoreFooter(
                    state = table,
                    onLoadMore = { vm.loadMorePelanggan() },
                    onRetry = { vm.loadPelanggan(reset = true) },
                    emptyText = "Tidak ada pelanggan di server untuk pencarian ini."
                )
            }
        }
    }

    selected?.let { row ->
        AlertDialog(
            onDismissRequest = { selected = null },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Tutup") } },
            title = { Text(row.name, fontSize = 16.sp) },
            text = {
                Column {
                    Text("Identitas", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    AdminDetailRow("IDPEL", row.idpel)
                    AdminDetailRow("Tarif / Daya", "${row.tariff} / ${row.power}")
                    AdminDetailRow("Biller", row.biller)
                    Spacer(Modifier.height(8.dp))
                    Text("Tagihan", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    AdminDetailRow("Periode", row.period)
                    AdminDetailRow("RPTAG", AdminUi.rupiah(row.rptag))
                    AdminDetailRow("Admin PLN", AdminUi.rupiah(row.adminPln))
                    AdminDetailRow("Denda", AdminUi.rupiah(row.penalty))
                    AdminDetailRow("Total Invoice", AdminUi.rupiah(row.invoiceTotal))
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Status: ", fontSize = 12.sp)
                        AdminStatusBadge(row.status)
                    }
                }
            }
        )
    }
}

// =====================================================================================
// MONITORING (§6) — TUJUH TAB, SELURUHNYA SUMBER SERVER, LANGGANAN REALTIME SEMPIT
// -------------------------------------------------------------------------------------
// Tujuh tab, masing-masing menyebut sumber datanya sendiri dan tidak menebak angka dari
// cache lokal. Status koneksi yang ditampilkan adalah FAKTA langganan (SUBSCRIBED, jumlah
// event yang benar-benar diterapkan, waktu event terakhir, jumlah percobaan ulang, kelas
// error) — bukan label "LIVE" dekoratif.
// =====================================================================================

/** Jeda tenang sebelum tab aktif disegarkan setelah event Realtime masuk (redam ledakan event). */
private const val MONITORING_REFRESH_DEBOUNCE_MS = 800L

/** Selang pembaruan label status koneksi supaya usia event ikut menua tanpa event baru. */
private const val MONITORING_STATUS_TICK_MS = 30_000L

@Composable
private fun MonitoringPage(vm: AdminPanelViewModel) {
    val dash by vm.dashboard.collectAsState()
    val tabs = vm.monitoringTabs
    var tabIndex by remember { mutableStateOf(0) }
    val activeTab = tabs[tabIndex.coerceIn(0, tabs.lastIndex)]

    // Langganan Realtime SEMPIT hidup hanya selama halaman Monitoring tampil; saat halaman
    // ditinggalkan kanal dilepas (tidak menumpuk langganan lebar milik sesi aplikasi).
    DisposableEffect(Unit) {
        vm.openMonitoringWatch()
        onDispose { vm.closeMonitoringWatch() }
    }

    val watch by vm.monitoringWatch.collectAsState()

    // Label status ikut menua (usia event terakhir) walau tidak ada event baru: satu detak
    // berkala kecil, bukan animasi palsu.
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(MONITORING_STATUS_TICK_MS)
            tick += 1
        }
    }
    val connection = remember(watch, tick) {
        AdminMonitoringTabs.connectionReport(watch.toConnectionFact(), System.currentTimeMillis())
    }

    // PENYEGARAN SEMPIT: hanya tab yang SEDANG dilihat, dan hanya bila tab itu memang memakai
    // data `billings` di server. Ledakan event diredam dengan jeda tenang.
    var handledEvents by remember { mutableStateOf(0L) }
    LaunchedEffect(watch.appliedEvents, activeTab.id) {
        val delta = watch.appliedEvents - handledEvents
        handledEvents = watch.appliedEvents
        if (delta <= 0L) return@LaunchedEffect
        if (!AdminMonitoringTabs.shouldRefreshOnBillingEvent(activeTab.id, delta)) return@LaunchedEffect
        delay(MONITORING_REFRESH_DEBOUNCE_MS)
        vm.refreshMonitoringTab(activeTab.id)
    }

    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Monitoring", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { vm.refreshMonitoring() }) {
                Text("Muat ulang data server", fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        MonitoringConnectionStrip(connection)
        Spacer(Modifier.height(8.dp))
        ScrollableTabRow(selectedTabIndex = tabIndex, edgePadding = 0.dp) {
            tabs.forEachIndexed { i, t ->
                Tab(
                    selected = tabIndex == i,
                    onClick = { tabIndex = i },
                    text = { Text(t.title, fontSize = 12.sp) }
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "${activeTab.title} • sumber: ${activeTab.source}" +
                (
                    AdminMonitoringTabs.refreshReason(activeTab.id)?.let { " • disegarkan event: $it" }
                        ?: " • tidak ikut disegarkan event tagihan"
                    ),
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        when (activeTab.id) {
            AdminMonitoringTabs.REALTIME -> MonitoringRealtimeTab(dash, connection, watch)
            AdminMonitoringTabs.PER_BILLER -> MonitoringPerBillerTab(
                vm,
                onOpenAktivitas = { biller ->
                    vm.loadAktivitas(reset = true, biller = biller)
                    tabIndex = AdminMonitoringTabs.indexOf(AdminMonitoringTabs.AKTIVITAS_BILLER)
                }
            )
            AdminMonitoringTabs.PER_BULAN -> MonitoringPerBulanTab(vm)
            AdminMonitoringTabs.PER_WILAYAH -> MonitoringPerWilayahTab(vm)
            AdminMonitoringTabs.STATUS_TAGIHAN -> MonitoringStatusTagihanTab(vm)
            AdminMonitoringTabs.AKTIVITAS_BILLER -> MonitoringAktivitasTab(vm)
            else -> MonitoringSinkronisasiTab(vm)
        }
    }
}

/** Fakta langganan dari repository → fakta yang dipahami modul aturan (tanpa Android). */
private fun BmaxRepository.MonitoringWatchFact.toConnectionFact(): AdminMonitoringTabs.ConnectionFact =
    AdminMonitoringTabs.ConnectionFact(
        state = state,
        period = period,
        channel = channel,
        filter = filter,
        subscribed = subscribed,
        networkUp = networkUp,
        appliedEvents = appliedEvents,
        lastEventAtMs = lastEventAtMs,
        lastEventSummary = lastEventSummary,
        reconnectCount = reconnectCount,
        lastError = lastError
    )

@Composable
private fun MonitoringConnectionStrip(connection: AdminMonitoringTabs.ConnectionReport) {
    val color = when (connection.severity) {
        AdminActivityEvent.Severity.INFO -> AdminUi.Green
        AdminActivityEvent.Severity.WARNING -> AdminUi.Amber
        else -> AdminUi.Red
    }
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(color, CircleShape))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Realtime (langganan sempit): ${connection.label}",
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color
                )
                Text(
                    connection.detail,
                    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3
                )
            }
        }
    }
}

// -------------------------------------------------------------------------------------
// TAB 1 — REAL-TIME
// -------------------------------------------------------------------------------------

@Composable
private fun MonitoringRealtimeTab(
    dash: AdminPanelViewModel.DashboardData,
    connection: AdminMonitoringTabs.ConnectionReport,
    watch: BmaxRepository.MonitoringWatchFact
) {
    Column(Modifier.fillMaxSize()) {
        AdminCard {
            AdminDetailRow("Status langganan", connection.label)
            AdminDetailRow("Kanal", watch.channel.ifBlank { "—" })
            AdminDetailRow("Filter (dikirim server)", watch.filter.ifBlank { "—" })
            AdminDetailRow("Periode", watch.period.ifBlank { "—" })
            AdminDetailRow("Event diterapkan", "${watch.appliedEvents}")
            AdminDetailRow(
                "Event terakhir",
                if (watch.lastEventAtMs > 0L) {
                    "${AdminMonitoringTabs.ageLabel(connection.quietSeconds)} • ${watch.lastEventSummary}"
                } else {
                    "belum ada event sejak langganan dibuka"
                }
            )
            AdminDetailRow("Percobaan ulang", "${watch.reconnectCount}")
            AdminDetailRow("Error terakhir", watch.lastError ?: "—")
            AdminDetailRow("Cakupan data", dash.scopeLabel)
            Text(
                connection.detail,
                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(8.dp))
        AdminSectionTitle("Feed event sesi (Room + state realtime)")
        LazyColumn(Modifier.weight(1f)) {
            items(dash.events, key = { "${it.timestampMs}-${it.title}-${it.detail.hashCode()}" }) {
                AdminActivityRow(it)
            }
            if (dash.events.isEmpty()) item {
                EmptyHint("Belum ada aktivitas pada sesi ini.")
            }
        }
    }
}

// -------------------------------------------------------------------------------------
// TAB 2 — PER BILLER
// -------------------------------------------------------------------------------------

@Composable
private fun MonitoringPerBillerTab(vm: AdminPanelViewModel, onOpenAktivitas: (String) -> Unit) {
    val rankings by vm.billerRankings.collectAsState()
    val period by vm.monitoringPeriod.collectAsState()
    // Muat awal hanya bila belum ada baris — penyegaran berikutnya datang dari tombol
    // "Muat ulang data server" dan dari event langganan sempit (bukan dua permintaan ganda).
    LaunchedEffect(Unit) { if (rankings.isEmpty()) vm.refreshBillerRankings() }
    Column(Modifier.fillMaxSize()) {
        Text(
            "Angka per biller dihitung server (app_get_biller_ranking) untuk periode " +
                "${period.ifBlank { "aktif" }} — bukan agregat cache lokal.",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        LazyColumn {
            items(rankings, key = { it.username.ifBlank { it.name } + "#" + it.rank }) { b ->
                AdminCard(Modifier.padding(vertical = 4.dp)) {
                    Text(
                        "#${b.rank} ${b.username.ifBlank { b.name }}",
                        fontWeight = FontWeight.SemiBold, fontSize = 13.sp
                    )
                    AdminDetailRow("Tagihan", "${b.billingCount} • Lunas ${b.paidCount} • Belum ${b.unpaidCount}")
                    AdminDetailRow("Pembayaran", "%.1f%%".format(b.paymentRatePct))
                    AdminDetailRow("RPTAG", AdminUi.compact(b.totalAmount))
                    AdminDetailRow("RPTAG belum", AdminUi.compact(b.unpaidAmount))
                    if (b.period.isNotBlank()) AdminDetailRow("Periode baris", b.period)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            onOpenAktivitas(AdminMonitoringTabs.aktivitasFilterFor(b.username, b.name))
                        }) { Text("Baris tagihan biller ini (server)", fontSize = 11.sp) }
                    }
                }
            }
            if (rankings.isEmpty()) item {
                EmptyHint(
                    "Belum ada angka per biller dari server untuk periode ini. " +
                        "Ketuk \"Muat ulang data server\", atau pastikan RPC app_get_biller_ranking tersedia."
                )
            }
        }
    }
}

// -------------------------------------------------------------------------------------
// TAB 3 — PER BULAN
// -------------------------------------------------------------------------------------

@Composable
private fun MonitoringPerBulanTab(vm: AdminPanelViewModel) {
    val state by vm.monitoringTrend.collectAsState()
    LaunchedEffect(Unit) { if (state.monthly.isEmpty() && !state.loading) vm.loadMonitoringTrend() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Tren harian server (get_billing_daily_trend) untuk ${state.range?.label ?: "—"}, " +
                    "dikelompokkan per bulan.",
                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { vm.loadMonitoringTrend() }) { Text("Muat ulang", fontSize = 11.sp) }
        }
        if (state.rptagUnavailable) {
            Text(
                "Server belum mengirim kolom RPTAG untuk rentang ini (mis. migrasi phase_60 belum " +
                    "diterapkan pada RPC). Nominal bulan ditampilkan \"—\" dan TIDAK dihitung dari " +
                    "kolom total_amount.",
                fontSize = 10.sp, color = AdminUi.Amber
            )
        }
        state.error?.let { err ->
            Spacer(Modifier.height(4.dp))
            Text(err, fontSize = 11.sp, color = AdminUi.Red)
        }
        Spacer(Modifier.height(6.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(state.monthly, key = { it.month }) { m ->
                AdminCard(Modifier.padding(vertical = 4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(m.label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${m.billingCount} baris • ${m.days} hari",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    AdminDetailRow("RPTAG", AdminMonitoringTabs.rupiahOrDash(m.totalRptag))
                    AdminDetailRow("RPTAG lunas", AdminMonitoringTabs.rupiahOrDash(m.paidRptag))
                    AdminDetailRow("RPTAG belum", AdminMonitoringTabs.rupiahOrDash(m.unpaidRptag))
                    AdminDetailRow("Rasio koleksi", AdminMonitoringTabs.pctOrDash(m.collectionPct))
                    if (!m.rptagComplete) {
                        Text(
                            "${m.rptagMissingDays} hari tanpa kolom RPTAG → nominal bulan ini " +
                                "ditampilkan \"—\" (tidak diisi angka sebagian).",
                            fontSize = 10.sp, color = AdminUi.Amber
                        )
                    }
                }
            }
            item {
                when {
                    state.loading && state.monthly.isEmpty() ->
                        Text("Memuat dari server…", fontSize = 11.sp, color = AdminUi.Blue)
                    state.monthly.isEmpty() && state.error == null ->
                        EmptyHint("Server tidak mengembalikan baris tren untuk rentang ini.")
                    else -> Unit
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------
// TAB 4 — PER WILAYAH
// -------------------------------------------------------------------------------------

@Composable
private fun MonitoringPerWilayahTab(vm: AdminPanelViewModel) {
    val stats by vm.wilayahStats.collectAsState()
    val period by vm.monitoringPeriod.collectAsState()
    // Ranking adalah sumbernya; cukup dimuat sekali bila masih kosong (lihat tab Per Biller).
    LaunchedEffect(Unit) {
        if (vm.billerRankings.value.isEmpty()) vm.refreshBillerRankings()
    }
    Column(Modifier.fillMaxSize()) {
        Text(
            "Sumber: baris ranking server (periode ${period.ifBlank { "aktif" }}) dikelompokkan " +
                "memakai wilayah biller dari admin_list_billers (region_id, fallback ulp_id). " +
                "Biller tanpa wilayah masuk ember \"${AdminMonitoringTabs.UNMAPPED_WILAYAH}\" — tidak " +
                "dibuang dan wilayahnya tidak ditebak dari nama.",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(stats, key = { it.wilayah }) { w ->
                AdminCard(Modifier.padding(vertical = 4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(w.wilayah, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${w.billerCount} biller", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AdminDetailRow("Tagihan", "${w.billingCount} • lunas ${w.paidCount} • belum ${w.unpaidCount}")
                    AdminDetailRow("Rasio koleksi", AdminMonitoringTabs.pctOrDash(w.paymentRatePct))
                    AdminDetailRow("Rasio belum lunas", AdminMonitoringTabs.pctOrDash(w.unpaidRatePct))
                    AdminDetailRow("RPTAG", AdminUi.compact(w.totalAmount))
                    AdminDetailRow("RPTAG belum", AdminUi.compact(w.unpaidAmount))
                    if (w.unmapped) {
                        Text(
                            "${w.billerCount} biller ini belum punya wilayah di server (region_id/ulp_id " +
                                "kosong) — bukan wilayah bernama \"${AdminMonitoringTabs.UNMAPPED_WILAYAH}\".",
                            fontSize = 10.sp, color = AdminUi.Amber
                        )
                    }
                }
            }
            item {
                if (stats.isEmpty()) {
                    EmptyHint("Belum ada baris ranking server; pengelompokan wilayah belum bisa dihitung.")
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------
// TAB 5 — STATUS TAGIHAN
// -------------------------------------------------------------------------------------

@Composable
private fun MonitoringStatusTagihanTab(vm: AdminPanelViewModel) {
    val state by vm.monitoringKpi.collectAsState()
    val period by vm.monitoringPeriod.collectAsState()
    LaunchedEffect(period) {
        if (state.input == null && !state.loading) vm.loadMonitoringKpi(period.ifBlank { null })
    }
    val input = state.input
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "KPI periode dari tabel produksi (scope role), tanpa menghitung ulang nominal di klien. " +
                    "Periode: ${input?.period?.ifBlank { null } ?: period.ifBlank { "belum diketahui" }}",
                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { vm.loadMonitoringKpi() }) { Text("Muat ulang", fontSize = 11.sp) }
        }
        input?.let {
            AdminDetailRow("Pelanggan dalam scope", "${it.customerCount}")
            AdminDetailRow("Total tagihan periode", "${it.billingCount} baris")
        }
        state.error?.let { err ->
            Spacer(Modifier.height(4.dp))
            Text(err, fontSize = 11.sp, color = AdminUi.Red)
        }
        state.warnings.forEach { warning ->
            Spacer(Modifier.height(4.dp))
            Text(warning, fontSize = 10.sp, color = AdminUi.Amber)
        }
        Spacer(Modifier.height(6.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(state.rows, key = { it.label }) { r ->
                AdminCard(Modifier.padding(vertical = 4.dp)) {
                    Text(r.label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    AdminDetailRow("Aktif (UNPAID)", "${r.activeCount} • ${AdminUi.rupiah(r.activeAmount)}")
                    AdminDetailRow("Histori lunas", "${r.paidCount} • ${AdminUi.rupiah(r.paidAmount)}")
                    Text(r.note, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                when {
                    state.loading && state.rows.isEmpty() ->
                        Text("Memuat KPI periode dari server…", fontSize = 11.sp, color = AdminUi.Blue)
                    state.rows.isEmpty() && state.error == null ->
                        EmptyHint("KPI periode belum dimuat dari server. Ketuk \"Muat ulang\".")
                    else -> Unit
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------
// TAB 6 — AKTIVITAS BILLER
// -------------------------------------------------------------------------------------

@Composable
private fun MonitoringAktivitasTab(vm: AdminPanelViewModel) {
    val table by vm.aktivitasTable.collectAsState()
    val summary by vm.aktivitasSummary.collectAsState()
    var biller by remember { mutableStateOf("") }
    var period by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { if (table.items.isEmpty()) vm.loadAktivitas(reset = true) }
    // Filter dikirim ke SERVER (bukan disaring di klien); jeda 400 ms meredam ketikan.
    LaunchedEffect(biller, period) {
        val active = vm.aktivitasFilterValue()
        if (biller.trim() == active.first && period.trim() == active.second) return@LaunchedEffect
        delay(400)
        vm.loadAktivitas(reset = true, biller = biller, period = period)
    }

    Column(Modifier.fillMaxSize()) {
        Text(
            "Baris tagihan dari server (admin_list_billings) dengan filter yang ikut dikirim ke " +
                "server: p_search (biller/IDPEL/nama/status) dan p_period. Urutan baris adalah urutan " +
                "server — RPC tidak mengirim kolom waktu, jadi tabel ini tidak diklaim \"terbaru\".",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = biller,
                onValueChange = { biller = it },
                label = { Text("Biller (p_search)", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = period,
                onValueChange = { period = it },
                label = { Text("Periode (p_period)", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(0.6f)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "${table.sourceLabel} • lunas ${summary.paid} • belum ${summary.unpaid} • " +
                "RPTAG ${AdminUi.compact(summary.rptag)} (cakupan baris termuat, bukan total sistem)",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        table.error?.let { err ->
            Spacer(Modifier.height(4.dp))
            Text(err, fontSize = 11.sp, color = AdminUi.Red)
        }
        Spacer(Modifier.height(6.dp))
        TransaksiList(
            table = table,
            onLoadMore = { vm.loadMoreAktivitas() },
            onRetry = { vm.loadAktivitas(reset = true) },
            emptyText = "Belum ada baris tagihan di server untuk filter ini."
        )
    }
}

// -------------------------------------------------------------------------------------
// TAB 7 — STATUS SINKRONISASI
// -------------------------------------------------------------------------------------

@Composable
private fun MonitoringSinkronisasiTab(vm: AdminPanelViewModel) {
    val monitor by vm.syncMonitor.collectAsState()
    val items by vm.syncItems.collectAsState()
    Column(Modifier.fillMaxSize()) {
        AdminCard {
            AdminDetailRow(
                "Antrean sesi (Room)",
                "${monitor.queueTotal} baris • pending ${monitor.pending} • synced ${monitor.synced} • " +
                    "failed ${monitor.failed} • retry ${monitor.retries}"
            )
            AdminDetailRow(
                "Menunggu tertua",
                AdminMonitoringTabs.ageLabel(monitor.oldestPendingMs?.let { it / 1000L })
            )
            AdminDetailRow(
                "Gagal tertua",
                AdminMonitoringTabs.ageLabel(monitor.oldestFailedMs?.let { it / 1000L })
            )
            AdminDetailRow("Antrean server", monitor.serverNote)
            Text(
                "Aksi start/pause/resume/retry-terpilih belum tersedia karena backend belum " +
                    "mengeksposnya (§11); tombol di bawah memakai jalur SyncWorker yang sudah ada. " +
                    "Pending/failed di atas adalah antrean PERANGKAT ini, bukan seluruh sistem.",
                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = {
                vm.repositoryTriggerSync()
                AdminAuditLog.record(
                    vm.actorName(), "ADMIN", "Memicu sinkronisasi manual", "SYNC", "offline-sync"
                )
            }) { Text("Minta sinkronisasi ulang (SyncWorker existing)", fontSize = 12.sp) }
        }
        Spacer(Modifier.height(8.dp))
        AdminSectionTitle("Antrean (${items.size})")
        LazyColumn(Modifier.weight(1f)) {
            items(items.take(100), key = { it.id }) { s -> SyncRow(s) }
            if (items.size > 100) item {
                Text(
                    "Menampilkan 100 antrean pertama dari ${items.size} — sisanya tidak ditampilkan " +
                        "di sini, bukan berarti kosong.",
                    fontSize = 10.sp, color = AdminUi.Amber
                )
            }
            if (items.isEmpty()) item { EmptyHint("Antrean kosong — semua data tersinkron") }
        }
    }
}

// =====================================================================================
// TRANSAKSI (§10 detail transaksi)
// =====================================================================================

@Composable
private fun TransaksiPage(vm: AdminPanelViewModel) {
    // Sumber tabel = SERVER (`admin_list_billings`), bukan cache Room dengan batas tampilan.
    val table by vm.transaksiTable.collectAsState()
    val summary by vm.transaksiSummary.collectAsState()
    var query by remember { mutableStateOf("") }
    var period by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { if (table.items.isEmpty()) vm.loadTransaksi(reset = true) }
    // Filter dikirim ke server (bukan disaring di klien); jeda 400 ms meredam ketikan.
    LaunchedEffect(query, period) {
        val active = vm.transaksiFilterValue()
        if (query.trim() == active.first && period.trim() == active.second) return@LaunchedEffect
        delay(400)
        vm.loadTransaksi(reset = true, query = query, period = period)
    }

    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Text(
            "Transaksi — ${table.items.size} baris termuat",
            fontSize = 15.sp, fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Cari IDPEL / nama / status (server)", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = period,
                onValueChange = { period = it },
                label = { Text("Periode", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(0.6f)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "${table.sourceLabel} • lunas ${summary.paid} • belum ${summary.unpaid} • " +
                "RPTAG ${AdminUi.compact(summary.rptag)} • invoice ${AdminUi.compact(summary.invoiceTotal)}",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        table.error?.let { err ->
            Spacer(Modifier.height(4.dp))
            Text(err, fontSize = 11.sp, color = AdminUi.Red)
        }
        Spacer(Modifier.height(6.dp))
        TransaksiList(
            table = table,
            onLoadMore = { vm.loadMoreTransaksi() },
            onRetry = { vm.loadTransaksi(reset = true) }
        )
    }
}

/**
 * Daftar transaksi dari `admin_list_billings`. Nominal ditampilkan apa adanya dari server
 * (RPTAG = amount, Admin PLN = admin_bank, Total Invoice = total_amount) tanpa dihitung ulang.
 * Dipakai menu Transaksi dan tab Aktivitas Biller Monitoring (state tabel yang berbeda).
 */
@Composable
private fun TransaksiList(
    table: AdminTableState<AdminTransactionRow>,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    emptyText: String = "Belum ada transaksi di server untuk filter ini."
) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(table.items, key = { it.key }) { p ->
            AdminCard(Modifier.padding(vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${p.name.ifBlank { "-" }} • IDPEL ${p.idpel}",
                            fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1
                        )
                        Text(
                            "${p.period} • ${p.biller.ifBlank { "-" }} • jatuh tempo ${p.dueDate.ifBlank { "-" }}",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "RPTAG ${AdminUi.rupiah(p.rptag)} • Admin PLN ${AdminUi.rupiah(p.adminPln)} • " +
                                "Total ${AdminUi.rupiah(p.totalAmount)}",
                            fontSize = 11.sp
                        )
                        Text(
                            "${p.category.ifBlank { "-" }}" +
                                (if (p.ulp.isNotBlank()) " • ULP ${p.ulp}" else "") +
                                (if (p.rbm.isNotBlank()) " • RBM ${p.rbm}" else ""),
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    AdminStatusBadge(p.status)
                }
            }
        }
        item {
            TableLoadMoreFooter(
                state = table,
                onLoadMore = onLoadMore,
                onRetry = onRetry,
                emptyText = emptyText
            )
        }
    }
}

// =====================================================================================
// TAGIHAN PER WILAYAH — 8 wilayah operasional (Utara, Selatan, Situraja, Cimalaka,
// Sekarwangi, Tanjungkerta, Tomo, Jatigede). Angka per biller dihitung SERVER (RPC ranking);
// wilayah dipetakan dari region_id/ulp_id + nama tabel master. Tidak ada nominal dihitung
// ulang di klien, dan wilayah tanpa biller ditampilkan "belum ada data" (bukan nol palsu).
// =====================================================================================

/**
 * Halaman "Tagihan per Wilayah" untuk tab BILLING milik ADMIN/SUPERVISOR di navigasi
 * utama. Memakai ViewModel + agregat server yang sama dengan menu Tagihan panel Admin,
 * tetapi tanpa shell/sidebar panel. Role BILLER tidak pernah memakai layar ini.
 */
@Composable
fun AdminWilayahTagihanScreen(repository: BmaxRepository) {
    val vm: AdminPanelViewModel = viewModel(factory = simpleAdminFactory(repository))
    TagihanPage(vm)
}

@Composable
private fun TagihanPage(vm: AdminPanelViewModel) {
    val state by vm.tagihan.collectAsState()
    val detailState by vm.tagihanBiller.collectAsState()
    var detail by remember { mutableStateOf<AdminWilayahTagihan.WilayahCard?>(null) }

    LaunchedEffect(Unit) { if (state.cards.isEmpty() && !state.loading) vm.loadTagihan() }
    LaunchedEffect(detail?.wilayah) {
        detail?.let { d -> if (d.wilayah != AdminWilayahTagihan.UNMAPPED) vm.loadTagihanBiller(d.wilayah) }
    }

    val cards = state.cards
    // 8 wilayah operasional selalu tampil walau server mengembalikan 0 tagihan untuk periode
    // ini (mis. billing bulan berjalan belum masuk) — ditandai jujur, bukan angka karangan.
    val pinnedRows = AdminWilayahTagihan.PINNED.map { pin ->
        pin to cards.firstOrNull { AdminWilayahTagihan.pinnedIndex(it.wilayah) == AdminWilayahTagihan.pinnedIndex(pin) }
    }
    val extraRows = cards.filter { AdminWilayahTagihan.pinnedIndex(it.wilayah) == null }
    val totalBilling = cards.sumOf { it.billingCount }
    val totalPaid = cards.sumOf { it.paidCount }
    val totalAmount = cards.sumOf { it.totalAmount }

    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Tagihan per Wilayah", fontSize = 15.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { vm.loadTagihan() }) { Text("Muat ulang", fontSize = 12.sp) }
        }
        Text(
            "Periode ${state.period.ifBlank { "-" }} • ${cards.sumOf { it.billerCount }} biller • " +
                "$totalBilling tagihan",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "Data nyata dari server: wilayah diturunkan dari prefix RBM pelanggan ke kode wilayah, " +
                "nominal RPTAG = jumlah tagihan tanpa admin bank. Ketuk kartu untuk rincian biller.",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        state.error?.let { err ->
            Spacer(Modifier.height(4.dp))
            Text(
                "Tagihan wilayah tidak terbaca: $err — pastikan migrasi phase_71 terpasang di server.",
                fontSize = 10.sp, color = AdminUi.Red
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatChip("TAGIHAN", "$totalBilling", AdminUi.Blue)
            StatChip("LUNAS", "$totalPaid", AdminUi.Green)
            StatChip("RPTAG", AdminUi.compact(totalAmount), AdminUi.Amber)
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(pinnedRows, key = { it.first }) { (name, card) ->
                AdminCard(
                    Modifier.padding(vertical = 4.dp).clickable { if (card != null) detail = card }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        AdminStatusBadge(
                            if (card == null) "BELUM ADA DATA"
                            else if (card.billingCount == 0L) "BELUM ADA TAGIHAN"
                            else "${card.billerCount} BILLER"
                        )
                    }
                    if (card == null) {
                        Text(
                            "Wilayah ini belum dikembalikan server (cek migrasi phase_71).",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (card.billingCount == 0L) {
                        Text(
                            "${card.billerCount} biller • ${AdminUi.compact(card.totalAmount)} • " +
                                "belum ada tagihan periode ${state.period.ifBlank { "ini" }} di server.",
                            fontSize = 11.sp, color = AdminUi.Amber
                        )
                    } else {
                        AdminDetailRow("Tagihan", "${card.billingCount} • lunas ${card.paidCount} • belum ${card.unpaidCount}")
                        AdminDetailRow("Rasio koleksi", AdminMonitoringTabs.pctOrDash(card.paymentRatePct))
                        AdminDetailRow("RPTAG", AdminUi.rupiah(card.totalAmount))
                        AdminDetailRow("RPTAG belum", AdminUi.rupiah(card.unpaidAmount))
                    }
                }
            }
            if (extraRows.isNotEmpty()) {
                item {
                    Text(
                        "Wilayah lain", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                    )
                }
                items(extraRows, key = { it.wilayah }) { card ->
                    AdminCard(Modifier.padding(vertical = 4.dp).clickable { detail = card }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(card.wilayah, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            AdminStatusBadge("${card.billerCount} BILLER")
                        }
                        AdminDetailRow("Tagihan", "${card.billingCount} • lunas ${card.paidCount} • belum ${card.unpaidCount}")
                        AdminDetailRow("RPTAG", AdminUi.rupiah(card.totalAmount))
                    }
                }
            }
            item {
                when {
                    state.loading && cards.isEmpty() ->
                        Text("Memuat tagihan per wilayah dari server…", fontSize = 11.sp, color = AdminUi.Blue)
                    cards.isEmpty() && state.error == null ->
                        EmptyHint("Server belum mengembalikan baris wilayah untuk periode ini.")
                    else -> Unit
                }
            }
        }
    }

    detail?.let { card ->
        val label = card.wilayah
        AlertDialog(
            onDismissRequest = { detail = null },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("Tutup") } },
            title = { Text("Rincian $label", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    AdminDetailRow("Periode", state.period.ifBlank { "-" })
                    AdminDetailRow("Pelanggan di wilayah", "${card.let { it.billerCount }} biller terpantau")
                    AdminDetailRow("Tagihan", "${card.billingCount} • lunas ${card.paidCount} • belum ${card.unpaidCount}")
                    AdminDetailRow("RPTAG", AdminUi.rupiah(card.totalAmount))
                    AdminDetailRow("RPTAG belum", AdminUi.rupiah(card.unpaidAmount))
                    Spacer(Modifier.height(8.dp))
                    Text("Biller di wilayah ini", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    when {
                        detailState.loading -> Text("Memuat rincian biller…", fontSize = 11.sp, color = AdminUi.Blue)
                        detailState.error != null -> Text(
                            "Rincian biller gagal dibaca: ${detailState.error}",
                            fontSize = 11.sp, color = AdminUi.Red
                        )
                        detailState.rows.isEmpty() -> Text(
                            "Belum ada biller dengan tagihan pada periode ini.",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        else -> LazyColumn(Modifier.height(280.dp)) {
                            items(detailState.rows, key = { (it.biller_id ?: "") + (it.biller_name ?: "") }) { m ->
                                Column(Modifier.padding(vertical = 6.dp)) {
                                    Text(
                                        m.biller_name?.ifBlank { null } ?: m.biller_id ?: "-",
                                        fontWeight = FontWeight.SemiBold, fontSize = 12.sp
                                    )
                                    Text(
                                        "${m.billing_count} tagihan • lunas ${m.paid_count} • belum ${m.unpaid_count} • " +
                                            "${m.customer_count} pelanggan",
                                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        "RPTAG ${AdminUi.rupiah(m.total_amount.toLong())} • belum ${AdminUi.rupiah(m.unpaid_amount.toLong())}",
                                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun StatChip(label: String, value: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        Text(value, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

// =====================================================================================
// MONITORING GPS (§12–§15) — POSISI LIVE BILLER real-time (heartbeat server), bukan
// kunjungan lapangan terakhir. Kunjungan lapangan hanya dipakai sebagai fallback berlabel.
// =====================================================================================

@Composable
private fun GpsPage(vm: AdminPanelViewModel, dash: AdminPanelViewModel.DashboardData) {
    val role = vm.adminRole()
    val canView = AdminPermissions.gpsPermissions(role).contains(AdminPermissions.GPS_MONITORING_VIEW)
    var selected by remember { mutableStateOf<AdminGpsUser?>(null) }
    val scope = rememberCoroutineScope()
    var mapFitted by remember { mutableStateOf(false) }
    val camera = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(LatLng(-6.9, 107.6), 10f)
    }
    val live by vm.gpsLive.collectAsState()
    val users = live.users
    val counts = remember(users) { AdminLiveGps.counts(users) }

    // Polling ringan 15 detik HANYA saat halaman GPS terbuka; berhenti otomatis saat
    // composable keluar (pindah menu) sehingga tidak membebani server saat tidak dilhat.
    LaunchedEffect(Unit) {
        while (true) {
            vm.refreshGpsLive()
            delay(15_000L)
        }
    }

    // Peta langsung menampilkan seluruh biller yang punya posisi valid. Setelah itu Admin
    // bebas menggeser dan zoom; polling 15 detik tidak memaksa kamera kembali ke pusat.
    LaunchedEffect(users) {
        if (users.isEmpty() || mapFitted) return@LaunchedEffect
        val points = users.map { LatLng(it.lat, it.lng) }
        if (points.size == 1) {
            camera.position = CameraPosition.fromLatLngZoom(points.first(), 16f)
        } else {
            val bounds = LatLngBounds.builder().apply { points.forEach { include(it) } }.build()
            camera.animate(CameraUpdateFactory.newLatLngBounds(bounds, 90))
        }
        mapFitted = true
    }

    if (!canView) {
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            Text("Monitoring GPS", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            EmptyHint("Role ${role.name} tidak memiliki izin GPS_MONITORING_VIEW.")
            return
        }
    }

    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                GpsChip("LIVE", counts.live, AdminUi.Green)
                GpsChip("RECENT", counts.recent, AdminUi.Green)
                GpsChip("STALE", counts.stale, AdminUi.Amber)
                GpsChip("OFFLINE", counts.offline, AdminUi.Red)
            }
            TextButton(onClick = { vm.refreshGpsLive() }) { Text("Segarkan", fontSize = 11.sp) }
        }
        Text(
            "Posisi live ${users.size} biller • " +
                (if (live.loadedAtMs > 0) "diperbarui ${((System.currentTimeMillis() - live.loadedAtMs) / 1000).coerceAtLeast(0)} dtk lalu" else "belum dimuat") +
                " • otomatis tiap 15 detik",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        live.error?.let { err ->
            Spacer(Modifier.height(4.dp))
            Text(
                "Posisi live tidak terbaca: $err" + if (users.isEmpty()) " — jalankan migrasi phase_70_biller_live_locations.sql di server." else "",
                fontSize = 10.sp, color = if (users.isEmpty()) AdminUi.Red else AdminUi.Amber
            )
        }
        Spacer(Modifier.height(8.dp))

        if (users.isNotEmpty()) {
            Card(Modifier.fillMaxWidth().height(320.dp), shape = RoundedCornerShape(16.dp)) {
                GoogleMap(
                    modifier = Modifier.fillMaxSize(),
                    cameraPositionState = camera,
                    properties = MapProperties(
                        isMyLocationEnabled = false,
                        isTrafficEnabled = false
                    ),
                    uiSettings = MapUiSettings(
                        zoomControlsEnabled = true,
                        compassEnabled = true,
                        scrollGesturesEnabled = true,
                        zoomGesturesEnabled = true,
                        tiltGesturesEnabled = true,
                        rotationGesturesEnabled = true,
                        mapToolbarEnabled = false,
                        myLocationButtonEnabled = false
                    )
                ) {
                    users.forEach { u ->
                        val statusColor = when (u.gpsStatus) {
                            AdminGpsUser.GpsStatus.LIVE,
                            AdminGpsUser.GpsStatus.RECENT -> com.google.android.gms.maps.model.BitmapDescriptorFactory.HUE_GREEN
                            AdminGpsUser.GpsStatus.STALE -> com.google.android.gms.maps.model.BitmapDescriptorFactory.HUE_ORANGE
                            else -> com.google.android.gms.maps.model.BitmapDescriptorFactory.HUE_RED
                        }
                        Marker(
                            state = MarkerState(position = LatLng(u.lat, u.lng)),
                            title = u.name.ifBlank { u.username },
                            snippet = listOfNotNull(
                                u.region.takeIf { it.isNotBlank() && it != "-" },
                                u.gpsStatus.label,
                                u.gpsTimestampMs?.let { AdminLiveGps.ageText(System.currentTimeMillis() - it) }
                            ).joinToString(" • "),
                            icon = com.google.android.gms.maps.model.BitmapDescriptorFactory.defaultMarker(statusColor),
                            onClick = {
                                AdminAuditLog.recordGpsAccess(
                                    vm.actorName(), role.name, u.name.ifBlank { u.username }
                                )
                                selected = u
                                scope.launch {
                                    camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(u.lat, u.lng), 17f), 450)
                                }
                                true
                            },
                            onInfoWindowClick = { selected = u }
                        )
                    }
                }
            }
            Text(
                "Geser peta untuk melihat area lain • cubit atau tombol + / − untuk zoom • ketuk marker untuk foto, alamat, dan koordinat terakhir.",
                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 5.dp)
            )
            Spacer(Modifier.height(10.dp))
        }

        Text("Biller terpantau (${users.size})", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        LazyColumn(Modifier.weight(1f)) {
            items(users, key = { it.username.ifBlank { "${it.lat},${it.lng}" } }) { u ->
                AdminCard(Modifier.padding(vertical = 4.dp).clickable {
                    AdminAuditLog.recordGpsAccess(vm.actorName(), role.name, u.name.ifBlank { u.username })
                    selected = u
                }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).background(colorOf(u.gpsStatus.dotHex), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                u.name.ifBlank { u.username }, fontWeight = FontWeight.SemiBold, fontSize = 13.sp
                            )
                            Text(
                                "${u.role} • wilayah ${u.region.ifBlank { "-" }}",
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "Lat %.5f, Lng %.5f • %s".format(
                                    u.lat, u.lng,
                                    u.accuracyM?.let { "akurasi ~${it.toInt()} m" } ?: "akurasi -"
                                ),
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "Update: ${u.gpsTimestampMs?.let { AdminUi.clock(it) } ?: "-"} (" +
                                    (u.gpsTimestampMs?.let { AdminLiveGps.ageText(System.currentTimeMillis() - it) } ?: "-") + ")",
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        AdminStatusBadge(u.gpsStatus.label)
                    }
                }
            }
            if (users.isEmpty()) item {
                Column {
                    EmptyHint(
                        "Belum ada heartbeat posisi dari biller. Posisi muncul setelah aplikasi Biller " +
                            "terbuka dan mengirim lokasi (butuh migrasi phase_70 di server)."
                    )
                    if (dash.gpsUsers.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Posisi kunjungan lapangan terakhir (BUKAN live, hanya fallback):",
                            fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AdminUi.Amber
                        )
                        Spacer(Modifier.height(4.dp))
                        dash.gpsUsers.take(10).forEach { u ->
                            AdminCard(Modifier.padding(vertical = 3.dp)) {
                                Text(u.name.ifBlank { u.username }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Kunjungan ${u.gpsTimestampMs?.let { AdminUi.clock(it) } ?: "-"} • " +
                                        "${u.gpsStatus.label}",
                                    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    selected?.let { u ->
        val address = rememberGpsAddress(u.lat, u.lng)
        AlertDialog(
            onDismissRequest = { selected = null },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Tutup") } },
            title = { Text(u.name.ifBlank { u.username }, fontSize = 16.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GpsProfileAvatar(
                            name = u.name.ifBlank { u.username },
                            photoUrl = u.photoUrl,
                            size = 68
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                u.name.ifBlank { u.username },
                                fontWeight = FontWeight.Bold, fontSize = 14.sp
                            )
                            Text(
                                "${u.role} • ${u.gpsStatus.label}",
                                fontSize = 11.sp,
                                color = colorOf(u.gpsStatus.dotHex)
                            )
                            if (u.billerUsername.isNotBlank()) {
                                Text(
                                    "Username: ${u.billerUsername}",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Identitas Biller", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    AdminDetailRow("Nama", u.name.ifBlank { u.username })
                    if (u.billerUsername.isNotBlank()) AdminDetailRow("Username", u.billerUsername)
                    if (u.billerId.isNotBlank()) AdminDetailRow("Biller ID", u.billerId)
                    AdminDetailRow("Role", u.role)
                    AdminDetailRow("Wilayah", u.region.ifBlank { "-" })
                    Spacer(Modifier.height(8.dp))
                    Text("Posisi Terkini", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    AdminDetailRow("Latitude", "%.6f".format(u.lat))
                    AdminDetailRow("Longitude", "%.6f".format(u.lng))
                    Text(
                        "Alamat posisi terakhir",
                        fontWeight = FontWeight.SemiBold, fontSize = 12.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    Text(
                        address,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    AdminDetailRow("Accuracy", u.accuracyM?.let { "${it.toInt()} m" } ?: "-")
                    AdminDetailRow("GPS timestamp", u.gpsTimestampMs?.let { AdminUi.clock(it) } ?: "-")
                    AdminDetailRow("Umur posisi", u.gpsTimestampMs?.let { AdminLiveGps.ageText(System.currentTimeMillis() - it) } ?: "-")
                    AdminDetailRow("Status", u.gpsStatus.label)
                    AdminDetailRow("Sumber", u.sourceLabel)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Akses lokasi ini tercatat di Log Aktivitas (audit GPS). Data posisi hanya dibaca; " +
                            "tidak mengubah data pelanggan/tagihan.",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
    }
}

/**
 * Alamat detail dari koordinat posisi terakhir (Geocoder perangkat Admin). Tidak memerlukan
 * izin lokasi dan tidak menulis apa pun; bila layanan alamat tidak tersedia, koordinat tetap
 * ditampilkan dan UI menyatakan alamat tidak terbaca (bukan mengarang alamat).
 */
@Composable
private fun rememberGpsAddress(lat: Double, lng: Double): String {
    val context = LocalContext.current
    var address by remember(lat, lng) { mutableStateOf("Mencari alamat posisi terakhir…") }
    LaunchedEffect(lat, lng) {
        address = withContext(Dispatchers.IO) {
            runCatching {
                if (!Geocoder.isPresent()) return@runCatching null
                @Suppress("DEPRECATION")
                val found = Geocoder(context, Locale("id", "ID"))
                    .getFromLocation(lat, lng, 1)
                    ?.firstOrNull()
                    ?: return@runCatching null
                listOf(
                    found.getAddressLine(0),
                    found.locality,
                    found.subAdminArea,
                    found.adminArea,
                    found.countryName
                ).filterNotNull().map { it.trim() }.filter { it.isNotBlank() }
                    .distinct().joinToString("\n")
            }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: "Alamat tidak terbaca dari layanan perangkat. Koordinat tetap dapat digunakan."
        }
    }
    return address
}

/** Avatar profil biller; memuat foto dari URL server bila ada, selain itu inisial nama. */
@Composable
private fun GpsProfileAvatar(name: String, photoUrl: String?, size: Int) {
    var bitmap by remember(photoUrl) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(photoUrl) {
        bitmap = withContext(Dispatchers.IO) {
            photoUrl?.takeIf { it.isNotBlank() }?.let { url ->
                runCatching {
                    URL(url).openConnection().apply {
                        connectTimeout = 5_000
                        readTimeout = 5_000
                    }.getInputStream().use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
            }
        }
    }
    Box(
        modifier = Modifier.size(size.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))
            .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = "Foto profil $name",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                name.trim().take(1).uppercase().ifBlank { "B" },
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                fontSize = (size * 0.38f).sp
            )
        }
    }
}

private fun colorOf(hex: String): Color = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}.getOrDefault(AdminUi.Gray)

// =====================================================================================
// PENGGUNA / BILLER (§11)
// =====================================================================================

@Composable
private fun PenggunaPage(vm: AdminPanelViewModel) {
    val usersAll by vm.users.collectAsState()
    val dash by vm.dashboard.collectAsState()
    val action by vm.userAction.collectAsState()
    val canManage = vm.manageUsersAllowed()

    // PENCARIAN PENGUNA/BILLER (§11): filter klien penuh atas seluruh daftar server yang
    // dimuat (semua halaman, bukan halaman pertama saja). Memakai AdminUserSearch sehingga
    // nomor/kode/nama/nama lengkap semuanya ditemukan.
    var userQuery by remember { mutableStateOf("") }
    val users = remember(usersAll, userQuery) {
        if (userQuery.isBlank()) usersAll else usersAll.filter {
            AdminUserSearch.matches(
                username = it.username, fullName = it.full_name,
                billerId = it.biller_id, billerCode = it.biller_code,
                kodePetugas = it.kode_petugas, ulpId = it.ulp_id,
                role = it.role, email = it.email, query = userQuery
            )
        }
    }

    var resetTarget by remember { mutableStateOf<AdminBillerDto?>(null) }
    var activeTarget by remember { mutableStateOf<Pair<AdminBillerDto, Boolean>?>(null) }

    // Hasil aksi datang asinkron dari backend: dialog reset hanya ditutup bila BERHASIL
    // (gagal = biarkan terbuka agar Admin bisa memperbaiki, §8 poin 6).
    LaunchedEffect(action.completedProfileId, action.isError) {
        val done = action.completedProfileId
        if (done != null && resetTarget?.profile_id == done && !action.isError) resetTarget = null
        if (done != null && activeTarget?.first?.profile_id == done) activeTarget = null
    }

    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Pengguna / Biller " + AdminUserSearch.headerLabel(usersAll.size, users.size, userQuery.isNotBlank()),
                fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { vm.refreshUsers() }) { Text("Muat ulang", fontSize = 12.sp) }
        }
        Spacer(Modifier.height(4.dp))

        // Kolom pencarian dengan tombol bersihkan (X) bila berisi teks.
        OutlinedTextField(
            value = userQuery,
            onValueChange = { userQuery = it },
            label = { Text("Cari username / nama / kode petugas / ULP", fontSize = 12.sp) },
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (userQuery.isNotEmpty()) {
                    IconButton(onClick = { userQuery = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = "Hapus pencarian")
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))

        action.message?.let { msg ->
            AdminCard(Modifier.padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Tiga keadaan dibedakan: sukses (hijau), gagal jelas (merah), dan
                    // hasil BELUM PASTI seperti timeout (kuning) — yang terakhir tidak boleh
                    // diperlakukan sebagai "gagal" karena permintaan pertama mungkin berhasil.
                    val color = when {
                        action.unknownResult -> AdminUi.Amber
                        action.isError -> AdminUi.Red
                        else -> AdminUi.Green
                    }
                    Text(
                        if (action.unknownResult) "STATUS BELUM DIKETAHUI — $msg" else msg,
                        fontSize = 12.sp,
                        color = color,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { vm.clearUserAction() }) { Text("Tutup", fontSize = 11.sp) }
                }
            }
        }

        if (!canManage) {
            Text(
                "Role Anda tidak berwenang mengelola akun (hanya lihat). Tombol aksi disembunyikan " +
                    "dan backend tetap menolak permintaan tanpa izin.",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
        }

        LazyColumn {
            items(users, key = { it.profile_id }) { u ->
                AdminCard(Modifier.padding(vertical = 4.dp)) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${u.username ?: u.biller_id ?: u.profile_id}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text(
                                    "${u.full_name ?: "-"} • role ${u.role} • unit ${u.ulp_id ?: "-"}",
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                val plg = dash.billerStats.firstOrNull { it.username == (u.username ?: "") }
                                Text(
                                    if (plg != null) "Pelanggan: ${plg.customers} • Lunas: ${plg.paid}" else "Belum ada pelanggan terpetakan",
                                    fontSize = 11.sp
                                )
                            }
                            AdminStatusBadge(if (u.profile_active) "ACTIVE" else "INACTIVE")
                        }
                        if (canManage) {
                            val busy = action.inProgressProfileId == u.profile_id
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    enabled = !busy,
                                    onClick = { vm.clearUserAction(); resetTarget = u }
                                ) { Text("Reset Password", fontSize = 11.sp) }
                                TextButton(
                                    enabled = !busy,
                                    onClick = { vm.clearUserAction(); activeTarget = u to !u.profile_active }
                                ) { Text(if (u.profile_active) "Nonaktifkan" else "Aktifkan", fontSize = 11.sp) }
                                if (busy) Text("Memproses…", fontSize = 11.sp, color = AdminUi.Blue)
                            }
                        }
                    }
                }
            }
            if (users.isEmpty()) item {
                EmptyHint("Daftar user dimuat dari server (tabel profiles/billers). Tidak tersedia saat offline.")
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Reset password dijalankan backend resmi (Edge Function admin-password-reset + kredensial server yang " +
                "tidak pernah ada di aplikasi). Aktivasi/suspend memakai RPC admin_set_profile_active. Setiap aksi " +
                "tercatat di Log Aktivitas.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    resetTarget?.let { target ->
        ResetPasswordDialog(
            target = target,
            inProgress = action.inProgressProfileId == target.profile_id,
            onDismiss = { vm.clearUserAction(); resetTarget = null },
            onConfirm = { pwd, confirm ->
                vm.resetUserPassword(target.profile_id, target.username, target.role, pwd, confirm)
            }
        )
    }

    activeTarget?.let { (target, activate) ->
        AlertDialog(
            onDismissRequest = { vm.clearUserAction(); activeTarget = null },
            title = { Text(if (activate) "Aktifkan akun" else "Nonaktifkan akun", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        "${target.username ?: target.profile_id} (${target.full_name ?: "-"} • ${target.role})",
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (activate) "Akun akan dapat login kembali setelah diaktifkan."
                        else "Akun tidak akan bisa login sampai diaktifkan kembali. Data pelanggan dan tagihan TIDAK diubah.",
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.setUserActive(target.profile_id, target.username, target.role, activate)
                }) { Text("Lanjutkan", fontSize = 12.sp) }
            },
            dismissButton = {
                TextButton(onClick = { vm.clearUserAction(); activeTarget = null }) { Text("Batal", fontSize = 12.sp) }
            }
        )
    }
}

/**
 * Dialog reset password akun (§8). Menampilkan identitas target untuk konfirmasi, mencegah
 * password lemah sebelum dikirim, dan tidak pernah menampilkan/menyimpan password lama.
 */
@Composable
private fun ResetPasswordDialog(
    target: AdminBillerDto,
    inProgress: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    // SHOW/HIDE password: dua kolom masing-masing punya toggle sendiri supaya Admin bisa
    // memeriksa ketikan sebelum reset (mencegah salah ketik / salah target). Nilai tetap
    // tidak pernah disimpan atau dicatat.
    var showPassword by remember { mutableStateOf(false) }
    var showConfirmation by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!inProgress) onDismiss() },
        title = { Text("Reset Password", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("Akun target", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    target.username ?: target.biller_id ?: target.profile_id,
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                )
                Text("${target.full_name ?: "-"} • role ${target.role}", fontSize = 11.sp)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; localError = null },
                    label = { Text("Password baru", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !inProgress,
                    visualTransformation = if (showPassword) androidx.compose.ui.text.input.VisualTransformation.None
                        else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { if (!inProgress) showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Filled.Visibility
                                    else Icons.Filled.VisibilityOff,
                                contentDescription = if (showPassword) "Sembunyikan password" else "Tampilkan password"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = confirmation,
                    onValueChange = { confirmation = it; localError = null },
                    label = { Text("Konfirmasi password", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !inProgress,
                    visualTransformation = if (showConfirmation) androidx.compose.ui.text.input.VisualTransformation.None
                        else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { if (!inProgress) showConfirmation = !showConfirmation }) {
                            Icon(
                                imageVector = if (showConfirmation) Icons.Filled.Visibility
                                    else Icons.Filled.VisibilityOff,
                                contentDescription = if (showConfirmation) "Sembunyikan konfirmasi password" else "Tampilkan konfirmasi password"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                // Kesalahan validasi lokal WAJIB terlihat: tanpa ini Admin menekan "Reset"
                // dan tidak tahu kenapa tidak ada yang terjadi.
                localError?.let { err ->
                    Spacer(Modifier.height(6.dp))
                    Text(err, fontSize = 11.sp, color = AdminUi.Red)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Password lama tidak pernah ditampilkan. Nilai password tidak dicatat ke log maupun audit. " +
                        "Sampaikan password baru ke Biller lewat jalur aman.",
                    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !inProgress,
                onClick = {
                    val verdict = AdminPasswordPolicy.validate(password, confirmation, target.username)
                    if (!verdict.ok) localError = verdict.message else onConfirm(password, confirmation)
                }
            ) { Text(if (inProgress) "Memproses…" else "Reset", fontSize = 12.sp) }
        },
        dismissButton = {
            TextButton(enabled = !inProgress, onClick = onDismiss) { Text("Batal", fontSize = 12.sp) }
        }
    )
}

// =====================================================================================
// LAPORAN (§29)
// =====================================================================================

@Composable
private fun LaporanPage(vm: AdminPanelViewModel, dash: AdminPanelViewModel.DashboardData) {
    val context = LocalContext.current
    val rows by vm.customerRows.collectAsState()
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Text("Laporan (CSV — dapat difilter dulu)", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        val reports = listOf(
            "Laporan Pelanggan" to {
                AdminCsv.build(
                    listOf("IDPEL", "Nama", "Periode", "Kategori", "Status", "RPTAG", "AdminPLN", "Denda", "TotalInvoice", "Biller"),
                    rows.map {
                        listOf(it.idpel, it.name, it.period, it.category, it.status, "${it.rptag}", "${it.adminPln}", "${it.penalty}", "${it.invoiceTotal}", it.biller)
                    }
                )
            },
            "Laporan Tagihan (per biller)" to {
                AdminCsv.build(
                    listOf("Biller", "Pelanggan", "Lunas", "Unpaid", "RPTAG", "RPTAG_Belum", "Invoice_Outstanding"),
                    dash.billerStats.map {
                        listOf(it.username, "${it.customers}", "${it.paid}", "${it.unpaid}", "${it.rptag}", "${it.unpaidRptag}", "${it.unpaidRptag}")
                    }
                )
            },
            "Laporan Kategori" to {
                AdminCsv.build(
                    listOf("Kategori", "Jumlah"),
                    listOf(
                        listOf("Lunas", "${dash.paidCount}"), listOf("Korektif", "${dash.korektifCount}"),
                        listOf("Irisan", "${dash.irisanCount}"), listOf("Preventif", "${dash.preventifCount}")
                    )
                )
            },
            "Laporan Sinkronisasi" to {
                AdminCsv.build(
                    listOf("Metrik", "Nilai"),
                    listOf(
                        listOf("Total", "${dash.syncTotal}"), listOf("Success", "${dash.syncSuccess}"),
                        listOf("Pending", "${dash.syncPending}"), listOf("Failed", "${dash.syncFailed}")
                    )
                )
            }
        )
        reports.forEach { (label, buildCsv) ->
            AdminCard(Modifier.padding(vertical = 5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        scope.launch {
                            shareCsv(context, label.replace(" ", "_"), buildCsv())
                        }
                    }) { Text("Export CSV", fontSize = 12.sp) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Export PDF/Excel mengikuti format server berikutnya; CSV dapat dibuka langsung di Excel.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun shareCsv(context: android.content.Context, name: String, csvRaw: String) {
    // Scope-aware (§42, §71): baris tanpa wilayah terpetakan tidak diekspor
    // (mencegah data kosong tercampur sebagai baris valid).
    val csv = csvRaw.lineSequence()
        .filterIndexed { idx, line ->
            idx == 0 || line.split(',').drop(1).any { it.isNotBlank() }
        }.joinToString("\r\n")
    if (csv.lines().size <= 1) return
    runCatching {
        val dir = java.io.File(context.cacheDir, "admin_export").apply { mkdirs() }
        val file = java.io.File(dir, "$name.csv")
        file.writeText(csv)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, androidx.core.content.FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", file
            ))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Bagikan $name"))
    }
}

// =====================================================================================
// SINKRONISASI (§26)
// =====================================================================================

@Composable
private fun SinkronisasiPage(vm: AdminPanelViewModel, dash: AdminPanelViewModel.DashboardData) {
    val items by vm.syncItems.collectAsState()
    val serverSync by vm.syncServer.collectAsState()
    val context = LocalContext.current
    val canReadServer = vm.canReadServerSyncJobs()
    LaunchedEffect(canReadServer) { if (canReadServer) vm.loadSyncServerAggregate() }
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Text("Sinkronisasi", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        AdminCard {
            Text("ANTREAN PERANGKAT (Room)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AdminUi.Gray)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val validated = if (dash.syncTotal == 0) 0.0 else dash.syncSuccess * 100.0 / dash.syncTotal
                AdminProgressRing(validated, "${validated.toInt()}%", "${dash.syncSuccess}/${dash.syncTotal}")
                Spacer(Modifier.width(16.dp))
                Column {
                    Text("SUCCESS ${dash.syncSuccess}", color = AdminUi.Green, fontSize = 12.sp)
                    Text("PENDING ${dash.syncPending}", color = AdminUi.Amber, fontSize = 12.sp)
                    Text("FAILED ${dash.syncFailed}", color = AdminUi.Red, fontSize = 12.sp)
                    TextButton(onClick = {
                        vm.repositoryTriggerSync()
                        AdminAuditLog.record(vm.actorName(), "ADMIN", "Memicu sinkronisasi manual", "SYNC", "offline-sync")
                    }) { Text("Minta sinkronisasi ulang (SyncWorker existing)", fontSize = 12.sp) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        AdminCard {
            Text("RIWAYAT JOB SERVER (sync_jobs)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AdminUi.Gray)
            when {
                !canReadServer -> AdminDetailRow("Akses", "Hanya role ADMIN (RLS sync_jobs)")
                serverSync.loading && serverSync.data == null -> AdminDetailRow("Status", "Memuat agregat server…")
                serverSync.data == null -> {
                    AdminDetailRow("Status", serverSync.error ?: "Belum dapat diverifikasi")
                    TextButton(onClick = { vm.loadSyncServerAggregate() }) { Text("Coba lagi", fontSize = 12.sp) }
                }
                else -> {
                    val s = serverSync.data!!
                    AdminDetailRow("Total job", s.total?.toString() ?: "—")
                    AdminDetailRow("Berjalan", s.running?.toString() ?: "—")
                    AdminDetailRow("Gagal", s.failed?.toString() ?: "—")
                    AdminDetailRow("Selesai", s.completed?.toString() ?: "—")
                    if (serverSync.loadedAtMs > 0L) {
                        Text(
                            "Diambil ${AdminUi.clock(serverSync.loadedAtMs)} • sumber: tabel sync_jobs",
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        AdminSectionTitle("Queue (${items.size})")
        LazyColumn {
            items(items.take(100), key = { it.id }) { s ->
                SyncRow(s)
            }
            if (items.isEmpty()) item { EmptyHint("Antrean kosong — semua data tersinkron") }
        }
    }
}

@Composable
private fun SyncRow(s: SyncQueueEntity) {
    AdminCard(Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${s.entityType} • ${s.entityId}", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1)
                Text(
                    "retry=${s.retryCount} • ${s.lastError ?: "tanpa error"}",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                )
                Text(AdminUi.clock(s.timestamp), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AdminStatusBadge(s.status)
        }
    }
}

// =====================================================================================
// MASTER DATA (§30 — read-only ringkas)
// =====================================================================================

@Composable
private fun MasterDataPage(vm: AdminPanelViewModel, dash: AdminPanelViewModel.DashboardData) {
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Text("Master Data", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        AdminCard {
            AdminDetailRow("Billers aktif", "${dash.billerStats.size}")
            AdminDetailRow("Kategori terpakai", "Preventif, Korektif, Irisan")
            AdminDetailRow("Periode aktif", dash.activePeriodLabel)
            AdminDetailRow("Total pelanggan", "${dash.totalCustomers}")
        }
        Spacer(Modifier.height(8.dp))
        EmptyHint("Pengelolaan master data (wilayah, unit, tarif, parameter) dilakukan di server dan tervalidasi RLS; perubahan dari panel akan hadir setelah endpoint konfigurasi tersedia.")
    }
}

// =====================================================================================
// NOTIFIKASI (§31)
// =====================================================================================

@Composable
private fun NotifikasiPage(vm: AdminPanelViewModel) {
    val notifications by vm.notifications.collectAsState()
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Text("Notifikasi (${notifications.size})", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        LazyColumn {
            items(notifications.take(100), key = { it.id }) { n ->
                AdminCard(Modifier.padding(vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(8.dp).background(
                                if (n.readAt == null) AdminUi.Blue else AdminUi.Gray, CircleShape
                            )
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(n.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(n.message, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                            Text(n.createdAt, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (notifications.isEmpty()) item { EmptyHint("Belum ada notifikasi") }
        }
    }
}

// =====================================================================================
// PENGATURAN (§33, §34)
// =====================================================================================

@Composable
private fun PengaturanPage(vm: AdminPanelViewModel) {
    val role = vm.adminRole()
    val canManage = AdminPermissions.canManageSettings(role)
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Text("Pengaturan Sistem", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        AdminCard {
            Text("Konfigurasi efektif (baca-saja)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            AdminDetailRow("Batch sync", "20 inquiry/batch (default)")
            AdminDetailRow("Retry policy", "max 3 • exponential backoff")
            AdminDetailRow("GPS target (aktif)", "30 detik")
            AdminDetailRow("GPS target (background)", "1–3 menit")
            AdminDetailRow("Denda Irisan", "1 bulan = 1× denda (konfigurasi server)")
        }
        Spacer(Modifier.height(8.dp))
        AdminCard {
            Text("Permission GPS (${role.name})", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            AdminPermissions.gpsPermissions(role).sorted().forEach { p ->
                Text("• $p", fontSize = 12.sp)
            }
            if (AdminPermissions.gpsPermissions(role).isEmpty()) Text("• (tanpa izin GPS)", fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        if (!canManage) {
            EmptyHint("Role ${role.name} tidak memiliki izin mengubah konfigurasi (butuh Super Admin/Admin).")
        } else {
            EmptyHint("Editor konfigurasi tersambung setelah endpoint konfigurasi server tersedia; perubahan akan dicatat di Audit Log.")
        }
    }
}

// =====================================================================================
// AUDIT LOG (§32)
// =====================================================================================

@Composable
private fun AuditPage(vm: AdminPanelViewModel) {
    var sessionEntries by remember { mutableStateOf(AdminAuditLog.snapshot()) }
    val serverEntries by vm.serverAudit.collectAsState()
    val serverNote by vm.serverAuditNote.collectAsState()

    LaunchedEffect(Unit) { vm.refreshAuditLog() }

    // Riwayat server (bila tersedia) digabung dengan aksi sesi ini — aksi sesi tetap tampil
    // walau persistensi server belum siap, dan tidak pernah dilaporkan sebagai "kosong".
    val shown = (sessionEntries + serverEntries)
        .distinctBy { auditKey(it) }
        .sortedByDescending { it.timestampMs }

    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Log Aktivitas (${shown.size}) • ${if (serverEntries.isNotEmpty()) "server" else "sesi ini"}",
                fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { sessionEntries = AdminAuditLog.snapshot(); vm.refreshAuditLog() }) {
                Text("Muat ulang", fontSize = 12.sp)
            }
        }
        serverNote?.let { note ->
            Text(note, fontSize = 11.sp, color = AdminUi.Amber)
            Spacer(Modifier.height(4.dp))
        }
        LazyColumn {
            items(shown, key = { auditKey(it) }) { e ->
                AdminCard(Modifier.padding(vertical = 4.dp)) {
                    Text(e.activity, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Text(
                        "${AdminUi.clock(e.timestampMs)} • ${e.actor} (${e.role}) • modul ${e.module} • " +
                            "objek ${e.objectAffected} • ${e.status}",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    e.detail?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            if (shown.isEmpty()) item {
                EmptyHint(
                    "Belum ada aktivitas admin tercatat. Aksi kritis (reset password, aktivasi akun, " +
                        "akses detail GPS, pemicu sinkronisasi) otomatis tercatat di sini."
                )
            }
        }
    }
}

/** Kunci unik entri audit (dipakai untuk dedup sesi+server dan key LazyColumn). */
private fun auditKey(e: AdminAuditLog.Entry): String =
    "${e.timestampMs}|${e.actor}|${e.activity}|${e.objectAffected}"
