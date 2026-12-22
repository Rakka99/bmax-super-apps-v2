package com.example

import android.os.Bundle
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.repository.AppThemeMode
import com.example.data.repository.BmaxRepository
import com.example.data.repository.UserRole
import com.example.location.BillerGpsGate
import com.example.ui.components.BroadcastOverlayHost
import com.example.ui.navigation.BmaxScreen
import com.example.ppob.data.PpobRepository
import com.example.ppob.ui.PpobScreen
import com.example.ui.screens.MainScreen
import com.example.ui.screens.auth.BiometricAuthScreen
import com.example.ui.screens.broadcast.BroadcastInboxScreen
import com.example.util.BroadcastNotifier
import com.example.ui.screens.customer.CustomerDetailScreen
import com.example.ui.screens.customer.CategoryCustomerScreen
import com.example.ui.screens.fieldvisit.FieldVisitScreen
import com.example.ui.screens.login.LoginScreen
import com.example.ui.screens.mapping.MappingScreen
import com.example.ui.screens.payment.InvoiceEntryScreen
import com.example.ui.screens.payment.InvoiceHistoryScreen
import com.example.ui.screens.payment.InvoicePreviewScreen
import com.example.ui.screens.pdil.PdilMenuScreen
import com.example.ui.screens.pdil.PdilScreen
import com.example.ui.screens.printer.PrinterScreen
import com.example.ui.screens.ranking.RankingScreen
import com.example.ui.screens.splash.SplashScreen
import com.example.ui.screens.sync.SyncScreen
import com.example.ui.screens.admin.AdminDashboardScreen
import com.example.ui.screens.admin.BillerManagementScreen
import com.example.ui.screens.admin.BillingManagementScreen
import com.example.ui.screens.admin.CustomerManagementScreen
import com.example.ui.screens.admin.DatabaseSyncScreen
import com.example.ui.screens.admin.SystemConfigurationScreen
import com.example.ui.screens.admin.UserManagementScreen
import com.example.ui.theme.BmaxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * FragmentActivity is required by AndroidX BiometricPrompt (BiometricAuthScreen /
 * BiometricAuthModal cast the context to FragmentActivity). Compose is hosted via a
 * ComposeView — the standard pattern for FragmentActivity + Jetpack Compose.
 */
class MainActivity : FragmentActivity() {
    companion object {
        /**
         * Target layar yang diminta notifikasi gangguan backend ("buka Sinkronisasi Data").
         * Snapshot state supaya perubahan dari onNewIntent (app sudah terbuka) tetap teramati
         * recomposition — bukan sekadar flag volatile yang dibaca sekali.
         */
        internal var pendingOpenSync by androidx.compose.runtime.mutableStateOf(false)

        /**
         * Periode (yyyyMM) yang dibawa notifikasi gangguan backend; kosong berarti panel
         * memakai periode default repository (periode berjalan).
         */
        internal var pendingSyncPeriod by androidx.compose.runtime.mutableStateOf("")

        /**
         * Baris `user_notifications` BROADCAST yang harus dibuka di inbox setelah ketukan
         * notifikasi. Penanda waktu memaksa recomposition walau id yang diketuk sama dua kali.
         */
        internal var pendingBroadcastNotificationId by androidx.compose.runtime.mutableStateOf("")
        internal var pendingBroadcastAt by androidx.compose.runtime.mutableStateOf(0L)

        /** Dipanggil ketukan notifikasi gangguan backend (cold start maupun app sudah terbuka). */
        internal fun requestOpenSync(period: String) {
            pendingSyncPeriod = period
            pendingOpenSync = true
        }

        /** Dipanggil ketukan notifikasi broadcast (cold start maupun app sudah terbuka). */
        internal fun requestOpenBroadcast(notificationId: String) {
            pendingBroadcastNotificationId = notificationId
            pendingBroadcastAt = System.currentTimeMillis()
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        // App sudah berjalan (singleTop): ketukan notifikasi tetap harus membuka Sinkronisasi,
        // membawa periode aktif saat notifikasi diterbitkan supaya panel memeriksa periode yang
        // sama dengan yang dilaporkan notifikasi.
        if (intent.getBooleanExtra(com.example.util.BackendAlertNotifier.EXTRA_OPEN_SYNC, false)) {
            requestOpenSync(
                intent.getStringExtra(com.example.util.BackendAlertNotifier.EXTRA_PERIOD).orEmpty()
            )
        }
        if (intent.getBooleanExtra(BroadcastNotifier.EXTRA_OPEN_BROADCAST, false)) {
            requestOpenBroadcast(
                intent.getStringExtra(BroadcastNotifier.EXTRA_NOTIFICATION_ID).orEmpty()
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Cold start dari ketukan notifikasi gangguan backend (beserta periode aktifnya).
        if (intent?.getBooleanExtra(com.example.util.BackendAlertNotifier.EXTRA_OPEN_SYNC, false) == true) {
            requestOpenSync(
                intent.getStringExtra(com.example.util.BackendAlertNotifier.EXTRA_PERIOD).orEmpty()
            )
        }
        // Cold start dari ketukan notifikasi broadcast: inbox dibuka setelah sesi siap.
        if (intent?.getBooleanExtra(BroadcastNotifier.EXTRA_OPEN_BROADCAST, false) == true) {
            requestOpenBroadcast(
                intent.getStringExtra(BroadcastNotifier.EXTRA_NOTIFICATION_ID).orEmpty()
            )
        }

        // SATU instance repository untuk UI + foreground service inquiry (feed realtime
        // tidak terduplikasi; service bisa jalan tanpa UI).
        val repository = com.example.service.InquiryForegroundService.getOrCreateRepository(applicationContext)
        // Penjadwalan WorkManager dipindah dari jalur kritis first-frame: inisialisasi
        // WorkManager (database+preferences) tidak perlu menahan cold start — sumber ANR
        // "BMAX tidak menanggapi" saat perangkat sedang berbeban.
        kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch {
            com.example.data.repository.BillingSchedulerWorker.schedule(applicationContext)
            // Jaring pengaman keep-online: walau proses dibekukan OS (Doze/OEM), WorkManager
            // tetap memastikan sesi segar + service inquiry hidup setiap ±15 menit.
            com.example.data.repository.BackendKeepAliveWorker.schedule(applicationContext)
            // Notifikasi status LUNAS tetap terkirim meski aplikasi ditutup: worker periodik
            // memakai jalur data yang sama (runBackgroundInquiry -> feed -> LunasStatusNotifier).
            com.example.data.repository.LunasStatusWorker.schedule(applicationContext)
        }
        // Pemanasan online cold start: sesuai permintaan produk, app harus LANGSUNG terlihat
        // online saat dibuka — bukan menunggu 30 detik (watchdog) atau 3 menit (polling pertama).
        // Ping + pemulihan sesi read-only berjalan di IO; splash 650 ms menutupi sebagian besar.
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            repository.ensureOnlineSession()
        }
        // Pembersihan cache ekspor struk lama (PNG/PDF) setiap aplikasi dibuka —
        // fire-and-forget di IO, tidak menyentuh jalur first-frame.
        kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch {
            com.example.ui.screens.payment.InvoiceRenderer.cleanupOldReceiptExports(applicationContext)
        }

        val composeView = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@MainActivity)
            setViewTreeSavedStateRegistryOwner(this@MainActivity)
            setContent {
                // Global theme is restored from persisted preferences before the
                // first frame so the selected theme survives app restarts.
                val activeTheme by repository.appTheme.collectAsState()
                // Gate GPS hanya untuk sesi Biller yang sudah terhidrasi. Sesi ADMIN/
                // SUPERVISOR dan layar login/splash tidak pernah terkena gate.
                val session by repository.currentUser.collectAsState()
                val billerGpsGateEnabled =
                    session.role == UserRole.BILLER && session.id.isNotBlank()
                BmaxTheme(themeMode = activeTheme) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            BmaxAppNavigation(repository = repository)
                            BillerGpsGate(enabled = billerGpsGateEnabled)
                        }
                    }
                }
            }
        }
        setContentView(
            composeView,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        requestLunasNotificationPermission()
        // Inquiry realtime tetap berjalan di latar belakang (foreground service):
        // menjaga kanal Realtime + feed LUNAS + notifikasi meski aplikasi ditutup.
        com.example.util.LunasStatusNotifier.ensureChannel(applicationContext)
        BroadcastNotifier.ensureChannel(applicationContext)
        com.example.service.InquiryForegroundService.ensureChannel(applicationContext)
        com.example.service.InquiryForegroundService.start(this)
        // Keandalan latar belakang: minta pengecualian optimasi baterai SEKALI per pemasangan,
        // supaya OS tidak menangguhkan jaringan aplikasi dan pemantauan inquiry tetap jalan
        // saat aplikasi tidak dibuka. Dilewati otomatis bila sudah dikecualikan.
        com.example.util.BackgroundReliability.requestBatteryOptimizationExemptionOnce(applicationContext)
    }

    /**
     * Izin notifikasi (API 33+) untuk push hasil inquiry status LUNAS real time. Diminta sekali
     * saat aplikasi dibuka; bila ditolak, seluruh fitur lain tetap berjalan seperti biasa dan
     * notifikasi cukup dilewati (tidak ada alur data yang bergantung pada izin ini).
     */
    private fun requestLunasNotificationPermission() {
        com.example.util.LunasStatusNotifier.ensureChannel(applicationContext)
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
        val granted = checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) return
        runCatching {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
    }
    override fun onResume() {
        super.onResume()
        // Dipakai keputusan notifikasi: kegagalan ping di latar belakang tanpa pengecualian
        // baterai tidak otomatis dianggap "backend terputus" (lihat BackgroundReliability).
        com.example.util.BackgroundReliability.setAppInForeground(true)
        com.example.data.repository.DataSyncManager.startPolling()
    }

    override fun onPause() {
        super.onPause()
        com.example.util.BackgroundReliability.setAppInForeground(false)
        com.example.data.repository.DataSyncManager.stopPolling()
    }
}

@Composable
fun BmaxAppNavigation(repository: BmaxRepository) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()

    Box(modifier = Modifier.fillMaxSize()) {
    NavHost(
        navController = navController,
        startDestination = BmaxScreen.Splash.route
    ) {
        composable(route = BmaxScreen.Splash.route) {
            val scope = rememberCoroutineScope()
            SplashScreen(
                onSplashComplete = {
                    scope.launch {
                        // Fast path: local session probe only (no profile hydration,
                        // no cache warm-up). Those continue in the repository background.
                        val destination =
                            if (repository.hasActiveSession()) BmaxScreen.Main.route else BmaxScreen.Login.route
                        navController.navigate(destination) {
                            popUpTo(BmaxScreen.Splash.route) { inclusive = true }
                        }
                    }
                }
            )
        }

        composable(route = BmaxScreen.Login.route) {
            LoginScreen(
                repository = repository,
                onLoginSuccess = {
                    navController.navigate(BmaxScreen.Main.route) {
                        popUpTo(BmaxScreen.Login.route) { inclusive = true }
                    }
                },
                onNavigateToBiometric = {
                    navController.navigate(BmaxScreen.BiometricAuth.route)
                }
            )
        }

        composable(route = BmaxScreen.Main.route) {
            // Ketukan notifikasi gangguan backend: konsumsi target (reaktif terhadap onNewIntent),
            // lalu langsung buka halaman Sinkronisasi Data (panel diagnostik lengkap).
            LaunchedEffect(MainActivity.pendingOpenSync) {
                if (MainActivity.pendingOpenSync) {
                    MainActivity.pendingOpenSync = false
                    if (navController.currentDestination?.route == BmaxScreen.Main.route) {
                        val period = MainActivity.pendingSyncPeriod
                        MainActivity.pendingSyncPeriod = ""
                        if (period.isBlank()) {
                            navController.navigate(BmaxScreen.Sync.route)
                        } else {
                            navController.navigate(BmaxScreen.Sync.createRoute(period))
                        }
                    }
                }
            }
            MainScreen(
                repository = repository,
                onNavigateToPdilMenu = {
                    navController.navigate(BmaxScreen.PdilMenu.route)
                },
                onNavigateToBroadcastInbox = {
                    navController.navigate(BmaxScreen.BroadcastInbox.createRoute()) {
                        launchSingleTop = true
                    }
                },
                onNavigateToCustomerDetail = { customerId ->
                    navController.navigate(BmaxScreen.CustomerDetail.createRoute(customerId))
                },
                onNavigateToInvoiceEntry = { customerId ->
                    navController.navigate(BmaxScreen.InvoicePreview.createRoute(customerId))
                },
                onNavigateToInvoiceHistory = {
                    navController.navigate(BmaxScreen.InvoiceHistory.route)
                },
                onNavigateToMapping = {
                    navController.navigate(BmaxScreen.Mapping.route)
                },
                onNavigateToRanking = {
                    navController.navigate(BmaxScreen.Ranking.route)
                },
                onNavigateToPrinter = {
                    navController.navigate(BmaxScreen.Printer.route)
                },
                onNavigateToSync = {
                    navController.navigate(BmaxScreen.Sync.route)
                },
                onNavigateToPdil = { customerId ->
                    navController.navigate(BmaxScreen.Pdil.createRoute(customerId))
                },
                onNavigateToFieldManagement = {
                    navController.navigate(BmaxScreen.FieldManagement.route)
                },
                onNavigateToCategoryCustomers = { category ->
                    navController.navigate(BmaxScreen.CategoryCustomers.createRoute(category))
                },
                onNavigateToAdminBillerManagement = { navController.navigate(BmaxScreen.BillerManagement.route) },
                onNavigateToAdminUserManagement = { navController.navigate(BmaxScreen.UserManagement.route) },
                onNavigateToAdminCustomerManagement = { navController.navigate(BmaxScreen.CustomerManagement.route) },
                onNavigateToAdminBillingManagement = { navController.navigate(BmaxScreen.BillingManagement.route) },
                onNavigateToAdminDatabaseSync = { navController.navigate(BmaxScreen.DatabaseSync.route) },
                onNavigateToAdminPanel = { navController.navigate(BmaxScreen.AdminDashboard.route) },
                onNavigateToPpob = { navController.navigate(BmaxScreen.Ppob.createRoute()) },
                onNavigateToPpobPay = { idpel ->
                    navController.navigate(BmaxScreen.Ppob.createRoute(idpel))
                },
                onLogout = {
                    scope.launch {
                        PpobRepository.reset()
                        repository.logout()
                        navController.navigate(BmaxScreen.Login.route) {
                            popUpTo(BmaxScreen.Main.route) { inclusive = true }
                        }
                    }
                }
            )
        }

        composable(
            route = BmaxScreen.CustomerDetail.route,
            arguments = listOf(navArgument("customerId") { type = NavType.StringType })
        ) { backStackEntry ->
            val customerId = backStackEntry.arguments?.getString("customerId") ?: ""
            CustomerDetailScreen(
                customerId = customerId,
                repository = repository,
                onBackClick = { navController.popBackStack() },
                onInvoiceClick = { id ->
                    navController.navigate(BmaxScreen.InvoicePreview.createRoute(id))
                },
                onPayClick = { idpel ->
                    navController.navigate(BmaxScreen.Ppob.createRoute(idpel))
                },
                onStartVisitClick = { id ->
                    navController.navigate(BmaxScreen.FieldVisit.createRoute(id))
                },
                onPdilClick = { id ->
                    navController.navigate(BmaxScreen.Pdil.createRoute(id))
                },
                onMappingClick = {
                    navController.navigate(BmaxScreen.Mapping.route)
                }
            )
        }

        composable(
            route = BmaxScreen.CategoryCustomers.route,
            arguments = listOf(navArgument("category") { type = NavType.StringType })
        ) { backStackEntry ->
            val category = backStackEntry.arguments?.getString("category") ?: "Preventif"
            CategoryCustomerScreen(
                repository = repository,
                category = category,
                onBackClick = { navController.popBackStack() },
                onCustomerClick = { customerId ->
                    navController.navigate(BmaxScreen.CustomerDetail.createRoute(customerId))
                }
            )
        }

        // MONITORING MODE: invoice entry replaces the payment screen. No RPC is
        // involved — the invoice document is created locally for print/share.
        composable(
            route = BmaxScreen.InvoiceEntry.route,
            arguments = listOf(navArgument("customerId") { type = NavType.StringType })
        ) { backStackEntry ->
            val customerId = backStackEntry.arguments?.getString("customerId") ?: ""
            InvoiceEntryScreen(
                customerId = customerId,
                repository = repository,
                onBackClick = { navController.popBackStack() },
                onInvoiceReady = { customerId ->
                    navController.navigate(BmaxScreen.InvoicePreview.createRoute(customerId)) {
                        popUpTo(BmaxScreen.InvoiceEntry.route) { inclusive = true }
                    }
                }
            )
        }

        composable(route = BmaxScreen.InvoiceHistory.route) {
            InvoiceHistoryScreen(
                repository = repository,
                onBackClick = { navController.popBackStack() },
                onInvoiceClick = { customerId ->
                    navController.navigate(BmaxScreen.InvoicePreview.createRoute(customerId))
                }
            )
        }

        composable(
            route = BmaxScreen.InvoicePreview.route,
            arguments = listOf(navArgument("customerId") { type = NavType.StringType })
        ) { backStackEntry ->
            val customerId = backStackEntry.arguments?.getString("customerId") ?: ""
            InvoicePreviewScreen(
                customerId = customerId,
                repository = repository,
                onBackClick = {
                    navController.popBackStack()
                }
            )
        }

        composable(route = BmaxScreen.FieldManagement.route) {
            com.example.ui.screens.fieldmanagement.FieldManagementScreen(
                repository = repository,
                onBackClick = { navController.popBackStack() },
                onCustomerDetail = { customerId ->
                    navController.navigate(BmaxScreen.CustomerDetail.createRoute(customerId))
                },
                onStartVisit = { customerId ->
                    navController.navigate(BmaxScreen.FieldVisit.createRoute(customerId))
                },
                onPdilClick = { customerId ->
                    navController.navigate(BmaxScreen.Pdil.createRoute(customerId))
                }
            )
        }

        composable(route = BmaxScreen.Mapping.route) {
            MappingScreen(
                repository = repository,
                onBackClick = { navController.popBackStack() },
                onCustomerDetail = { customerId ->
                    navController.navigate(BmaxScreen.CustomerDetail.createRoute(customerId))
                },
                onStartVisit = { customerId ->
                    navController.navigate(BmaxScreen.FieldVisit.createRoute(customerId))
                }
            )
        }

        composable(
            route = BmaxScreen.FieldVisit.route,
            arguments = listOf(navArgument("customerId") { type = NavType.StringType })
        ) { backStackEntry ->
            val customerId = backStackEntry.arguments?.getString("customerId") ?: ""
            FieldVisitScreen(
                customerId = customerId,
                repository = repository,
                onBackClick = { navController.popBackStack() }
            )
        }

        composable(route = BmaxScreen.PdilMenu.route) {
            PdilMenuScreen(
                repository = repository,
                onBackClick = { navController.popBackStack() },
                onOpenPdil = { customerId ->
                    navController.navigate(BmaxScreen.Pdil.createRoute(customerId))
                }
            )
        }

        composable(
            route = BmaxScreen.Ppob.ROUTE,
            arguments = listOf(navArgument("idpel") {
                type = NavType.StringType
                defaultValue = ""
            })
        ) { backStackEntry ->
            val idpel = backStackEntry.arguments?.getString("idpel") ?: ""
            PpobScreen(
                onBackClick = { navController.popBackStack() },
                initialIdpel = idpel
            )
        }

        composable(
            route = BmaxScreen.Pdil.route,
            arguments = listOf(navArgument("customerId") { type = NavType.StringType })
        ) { backStackEntry ->
            val customerId = backStackEntry.arguments?.getString("customerId") ?: ""
            PdilScreen(
                customerId = customerId,
                repository = repository,
                onBackClick = { navController.popBackStack() }
            )
        }

        composable(route = BmaxScreen.Ranking.route) {
            RankingScreen(
                repository = repository,
                onBackClick = { navController.popBackStack() }
            )
        }

        composable(route = BmaxScreen.Printer.route) {
            PrinterScreen(
                onBackClick = { navController.popBackStack() }
            )
        }

        composable(
            route = BmaxScreen.Sync.ROUTE_WITH_PERIOD,
            arguments = listOf(
                navArgument("period") {
                    type = NavType.StringType
                    defaultValue = ""
                }
            )
        ) { backStackEntry ->
            SyncScreen(
                repository = repository,
                initialPeriod = backStackEntry.arguments?.getString("period").orEmpty(),
                onBackClick = { navController.popBackStack() }
            )
        }

        composable(route = BmaxScreen.BiometricAuth.route) {
            BiometricAuthScreen(
                title = "Verifikasi Biometrik",
                subtitle = "Otentikasi Kredensial untuk Akses Data Tagihan Sensitif",
                reason = "Akses Rekap Finansial & Tagihan Pelanggan PLN",
                onAuthSuccess = {
                    // Login senyap memakai kredensial tersimpan (terenkripsi Keystore).
                    // Jika tidak ada/kadaluarsa, kembali ke login normal.
                    scope.launch {
                        val context = navController.context
                        val creds = com.example.ui.screens.login.BiometricCredentialsStore.load(context)
                        if (creds == null) {
                            android.widget.Toast.makeText(
                                context,
                                "Kredensial biometrik belum tersedia. Login normal dulu.",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                            navController.popBackStack()
                        } else {
                            val result = repository.loginWithEmail(creds.first, creds.second)
                            if (result.isSuccess) {
                                navController.navigate(BmaxScreen.Main.route) {
                                    popUpTo(0) { inclusive = true }
                                }
                            } else {
                                com.example.ui.screens.login.BiometricCredentialsStore.clear(context)
                                android.widget.Toast.makeText(
                                    context,
                                    com.example.ui.screens.login.loginErrorMessage(result.exceptionOrNull()),
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                                navController.popBackStack()
                            }
                        }
                    }
                },
                onBackClick = { navController.popBackStack() }
            )
        }

        composable(route = BmaxScreen.AdminDashboard.route) {
            val user by repository.currentUser.collectAsState()
            // ROLE ROUTER (§2): panel V2 hanya ADMIN & SUPERVISOR; Biller TIDAK PERNAH
            // diarahkan ke sini (§1). Kill switch flag = fallback tanpa deploy ulang (§54).
            val v2Allowed = when (user.role) {
                com.example.data.repository.UserRole.ADMIN -> com.example.util.admin.AdminFeatureFlags.ADMIN_DASHBOARD_V2
                com.example.data.repository.UserRole.SUPERVISOR -> com.example.util.admin.AdminFeatureFlags.SUPERVISOR_DASHBOARD_V2
                else -> false
            }
            if (v2Allowed) {
                val scope = rememberCoroutineScope()
                com.example.ui.screens.adminpanel.AdminPanelScreen(
                    repository = repository,
                    onBack = { navController.popBackStack() },
                    onLogout = {
                        scope.launch {
                            repository.logout()
                            navController.navigate(BmaxScreen.Login.route) {
                                popUpTo(BmaxScreen.Main.route) { inclusive = true }
                            }
                        }
                    }
                )
            } else {
                // Fallback aman: Biller/tanpa izin kembali ke sistem existing (rollback §53).
                LaunchedEffect(Unit) { navController.popBackStack() }
            }
        }

        composable(route = BmaxScreen.DatabaseSync.route) {
            DatabaseSyncScreen(repository = repository, onBack = { navController.popBackStack() })
        }
        composable(route = BmaxScreen.BillerManagement.route) {
            BillerManagementScreen(repository = repository, onBack = { navController.popBackStack() })
        }
        composable(route = BmaxScreen.UserManagement.route) {
            UserManagementScreen(repository = repository, onBack = { navController.popBackStack() })
        }
        composable(route = BmaxScreen.CustomerManagement.route) {
            CustomerManagementScreen(repository = repository, onBack = { navController.popBackStack() })
        }
        composable(route = BmaxScreen.BillingManagement.route) {
            BillingManagementScreen(repository = repository, onBack = { navController.popBackStack() })
        }
        composable(route = BmaxScreen.SystemConfiguration.route) {
            SystemConfigurationScreen(repository = repository, onBack = { navController.popBackStack() })
        }

        composable(
            route = BmaxScreen.BroadcastInbox.ROUTE,
            arguments = listOf(
                navArgument("notificationId") {
                    type = NavType.StringType
                    defaultValue = ""
                }
            )
        ) { backStackEntry ->
            BroadcastInboxScreen(
                repository = repository,
                openNotificationId = backStackEntry.arguments?.getString("notificationId").orEmpty(),
                onBackClick = { navController.popBackStack() }
            )
        }
    }

    // Ketukan notifikasi broadcast: konsumsi target di ROOT navigasi supaya inbox langsung
    // terbuka dari layar mana pun (detail pelanggan, ranking, dsb), bukan hanya dari Dashboard.
    val session by repository.currentUser.collectAsState()
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentBackStackEntry?.destination?.route
    LaunchedEffect(
        MainActivity.pendingBroadcastAt,
        session.id,
        currentRoute
    ) {
        if (MainActivity.pendingBroadcastAt <= 0L || session.id.isBlank()) {
            return@LaunchedEffect
        }
        // Splash/login belum punya tujuan yang aman; tunggu sampai layar utama tampil.
        if (currentRoute == null ||
            currentRoute == BmaxScreen.Splash.route ||
            currentRoute == BmaxScreen.Login.route
        ) {
            return@LaunchedEffect
        }
        val notificationId = MainActivity.pendingBroadcastNotificationId
        MainActivity.pendingBroadcastNotificationId = ""
        MainActivity.pendingBroadcastAt = 0L
        navController.navigate(BmaxScreen.BroadcastInbox.createRoute(notificationId)) {
            launchSingleTop = true
        }
    }

    // Overlay broadcast mengambang di atas seluruh layar (root navigasi), hanya saat sesi
    // aktif. Pesan background tidak lewat sini - jalurnya notifikasi Android + inbox.
    BroadcastOverlayHost(
        repository = repository,
        enabled = session.id.isNotBlank(),
        onOpenInbox = { notificationId ->
            navController.navigate(BmaxScreen.BroadcastInbox.createRoute(notificationId)) {
                launchSingleTop = true
            }
        }
    )
    }
}
