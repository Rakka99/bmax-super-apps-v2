package com.example.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.BmaxRepository
import com.example.data.repository.UserRole
import com.example.ui.screens.dashboard.DashboardScreen
import com.example.ui.screens.fieldmanagement.FieldManagementScreen
import com.example.ui.screens.report.ReportScreen
import com.example.ui.theme.*

/**
 * Three core primary modules managed by BaseNavigationScaffold
 */
enum class BmaxModule(
    val title: String,
    val subtitle: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    DASHBOARD(
        title = "Dashboard",
        subtitle = "Ringkasan & Tagihan",
        selectedIcon = Icons.Filled.Dashboard,
        unselectedIcon = Icons.Outlined.Dashboard
    ),
    MONITORING(
        title = "Monitoring",
        subtitle = "Beban & RBM PLN",
        selectedIcon = Icons.Filled.Assessment,
        unselectedIcon = Icons.Outlined.Assessment
    ),
    FIELD_MANAGEMENT(
        title = "Field Management",
        subtitle = "Peta & Tugas Lapangan",
        selectedIcon = Icons.Filled.Map,
        unselectedIcon = Icons.Outlined.Map
    )
}

/**
 * Base Navigation Scaffold in Jetpack Compose managing navigation views between
 * Dashboard, Monitoring, and Field Management modules.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BaseNavigationScaffold(
    repository: BmaxRepository,
    onNavigateToCustomerDetail: (String) -> Unit = {},
    onNavigateToPaymentFlow: (String) -> Unit = {},
    onNavigateToMapping: () -> Unit = {},
    onNavigateToRanking: () -> Unit = {},
    onNavigateToPrinter: () -> Unit = {},
    onNavigateToSync: () -> Unit = {},
    onNavigateToPdil: (String) -> Unit = {},
    onLogout: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var activeModule by remember { mutableStateOf(BmaxModule.DASHBOARD) }
    val currentUser by repository.currentUser.collectAsState()
    val scopedCustomers by repository.scopedCustomers.collectAsState(initial = emptyList())
    val tokens = bmaxTokens()
    val scaffoldBg = tokens.background

    Scaffold(
        bottomBar = {
            BaseModuleBottomBar(
                activeModule = activeModule,
                onModuleSelected = { activeModule = it },
                isDark = tokens.isDark
            )
        },
        containerColor = scaffoldBg,
        modifier = modifier.testTag("base_navigation_scaffold")
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = paddingValues.calculateBottomPadding())
        ) {
            AnimatedContent(
                targetState = activeModule,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "ModuleTransition"
            ) { module ->
                when (module) {
                    BmaxModule.DASHBOARD -> {
                        DashboardScreen(
                            repository = repository,
                            onNavigateToCustomers = {
                                activeModule = BmaxModule.FIELD_MANAGEMENT
                            },
                            // Scaffold legacy: chip Tagihan membuka modul MONITORING (tidak ada
                            // modul daftar tagihan di scaffold ini); alur cetak langsung lama
                            // dipertahankan lewat onNavigateToTasks.
                            onNavigateToInvoiceList = {
                                activeModule = BmaxModule.MONITORING
                            },
                            onOpenCustomersWithFilter = { _, _ ->
                                activeModule = BmaxModule.FIELD_MANAGEMENT
                            },
                            onNavigateToMonitoring = {
                                activeModule = BmaxModule.MONITORING
                            },
                            onNavigateToMapping = {
                                activeModule = BmaxModule.FIELD_MANAGEMENT
                            },
                            onNavigateToRanking = onNavigateToRanking,
                            onNavigateToPrinter = onNavigateToPrinter,
                            onNavigateToSync = onNavigateToSync,
                            onNavigateToPdil = {
                                val target = scopedCustomers.firstOrNull()?.id ?: ""
                                onNavigateToPdil(target)
                            }
                        )
                    }
                    BmaxModule.MONITORING -> {
                        ReportScreen(
                            repository = repository
                        )
                    }
                    BmaxModule.FIELD_MANAGEMENT -> {
                        FieldManagementScreen(
                            repository = repository,
                            onStartVisit = { customerId ->
                                onNavigateToCustomerDetail(customerId)
                            },
                            onCustomerDetail = onNavigateToCustomerDetail,
                            onPdilClick = onNavigateToPdil
                        )
                    }
                }
            }
        }
    }
}

/**
 * Bottom Navigation Bar for the 3 core modules
 */
@Composable
fun BaseModuleBottomBar(
    activeModule: BmaxModule,
    onModuleSelected: (BmaxModule) -> Unit,
    isDark: Boolean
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
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BmaxModule.values().forEach { module ->
                    val isSelected = activeModule == module
                    ModuleNavItem(
                        module = module,
                        isSelected = isSelected,
                        isDark = tokens.isDark,
                        onClick = { onModuleSelected(module) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ModuleNavItem(
    module: BmaxModule,
    isSelected: Boolean,
    isDark: Boolean,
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
            .padding(vertical = 4.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .width(64.dp)
                .height(32.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (isSelected) activeBg else Color.Transparent)
                .then(
                    if (isSelected && isDark) Modifier.border(1.dp, tokens.navActiveBorder, RoundedCornerShape(16.dp))
                    else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isSelected) module.selectedIcon else module.unselectedIcon,
                contentDescription = module.title,
                tint = if (isSelected) activeIconTint else inactiveIconTint,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = module.title,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) activeTextTint else inactiveTextTint
            )
        )
    }
}
