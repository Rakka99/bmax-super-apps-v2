package com.example.ui.screens.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.BmaxRepository
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.bmaxPageBackgroundBrush

@Composable
fun AdminDashboardScreen(
    repository: BmaxRepository,
    onNavigateToBillerManagement: () -> Unit,
    onNavigateToUserManagement: () -> Unit,
    onNavigateToCustomerManagement: () -> Unit,
    onNavigateToBillingManagement: () -> Unit,
    onNavigateToDatabaseSync: () -> Unit,
    onNavigateToSystemConfiguration: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val textColor = MaterialTheme.colorScheme.onBackground
    val surfaceColor = MaterialTheme.colorScheme.surface

    // Fetch health data on launch
    var healthData by remember { mutableStateOf<com.example.data.repository.ProductionHealthDto?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            val result = repository.fetchProductionHealth()
            if (result.isSuccess) {
                healthData = result.getOrNull()
                isLoading = false
            } else {
                error = result.exceptionOrNull()?.message ?: "Gagal memuat data"
                isLoading = false
            }
        } catch (e: Exception) {
            error = e.message
            isLoading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bmaxPageBackgroundBrush())
            .padding(16.dp)
    ) {
        Text(
            text = "Admin Control Center",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = textColor,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                AdminModuleCard(
                    title = "Database Sync",
                    icon = Icons.Filled.Sync,
                    color = MaterialTheme.colorScheme.primary,
                    onClick = onNavigateToDatabaseSync,
                    isDark = isDark
                )
            }
            item {
                AdminModuleCard(
                    title = "Biller Management",
                    icon = Icons.Filled.People,
                    color = MaterialTheme.colorScheme.secondary,
                    onClick = onNavigateToBillerManagement,
                    isDark = isDark
                )
            }
            item {
                AdminModuleCard(
                    title = "Customer Management",
                    icon = Icons.Filled.Contacts,
                    color = MaterialTheme.colorScheme.tertiary,
                    onClick = onNavigateToCustomerManagement,
                    isDark = isDark
                )
            }
            item {
                AdminModuleCard(
                    title = "Billing Management",
                    icon = Icons.Filled.Receipt,
                    color = MaterialTheme.colorScheme.tertiary,
                    onClick = onNavigateToBillingManagement,
                    isDark = isDark
                )
            }
            item {
                AdminModuleCard(
                    title = "User Management",
                    icon = Icons.Filled.ManageAccounts,
                    color = MaterialTheme.colorScheme.error,
                    onClick = onNavigateToUserManagement,
                    isDark = isDark
                )
            }
            item {
                AdminModuleCard(
                    title = "System Configuration",
                    icon = Icons.Filled.Settings,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = onNavigateToSystemConfiguration,
                    isDark = isDark
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = "Database Health Overview",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = textColor,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = surfaceColor,
            shadowElevation = 2.dp
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                } else if (error != null) {
                    Text("Error: $error", color = MaterialTheme.colorScheme.error)
                } else {
                    val health = healthData
                    if (health == null) {
                        Text("Data health belum tersedia.", color = textColor)
                    } else {
                        Text("Pelanggan: ${health.customer_count}", color = textColor)
                        Text("Tagihan: ${health.billing_count}", color = textColor)
                        Text("Pembayaran: ${health.payment_count}", color = textColor)
                        Text("Orphan billing: ${health.orphan_billing}", color = textColor)
                        Text("Sync tertunda: ${health.pending_sync}", color = textColor)
                    }
                }
            }
        }
    }
}

@Composable
fun AdminModuleCard(
    title: String,
    icon: ImageVector,
    color: Color,
    onClick: () -> Unit,
    isDark: Boolean
) {
    val bg = MaterialTheme.colorScheme.surface
    val textColor = MaterialTheme.colorScheme.onSurface

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        color = bg,
        shadowElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = color,
                modifier = Modifier.size(40.dp).padding(bottom = 8.dp)
            )
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}
