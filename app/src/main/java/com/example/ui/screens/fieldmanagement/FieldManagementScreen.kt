package com.example.ui.screens.fieldmanagement

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.AssignedFieldTask
import com.example.data.repository.BmaxRepository
import com.example.ui.components.ElectricGlassCard
import com.example.ui.theme.*
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.*
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

enum class FieldTaskFilter(val label: String) {
    ALL("Semua Tugas"),
    KOREKTIF("Tunggakan (Korektif)"),
    PREVENTIF("Catat Meter (Preventif)"),
    PDIL("Inspeksi PDIL"),
    COMPLETED("Selesai")
}

enum class FieldViewMode {
    MAP, LIST
}

/**
 * Field Management Screen with an integrated Google Maps view to visualize assigned task locations
 * using the configured MAPS_API_KEY.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FieldManagementScreen(
    repository: BmaxRepository,
    onStartVisit: (String) -> Unit = {},
    onCustomerDetail: (String) -> Unit = {},
    onPdilClick: (String) -> Unit = {},
    onBackClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val isDark = LocalIsDarkTheme.current
    val indonesianFormat = remember { NumberFormat.getCurrencyInstance(Locale("in", "ID")) }

    val assignedTasks by repository.assignedTasks.collectAsState(initial = emptyList())
    var selectedFilter by remember { mutableStateOf(FieldTaskFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedTask by remember { mutableStateOf<AssignedFieldTask?>(null) }
    var viewMode by remember { mutableStateOf(FieldViewMode.MAP) }

    // Filter tasks
    val filteredTasks = remember(assignedTasks, selectedFilter, searchQuery) {
        assignedTasks.filter { task ->
            val matchesFilter = when (selectedFilter) {
                FieldTaskFilter.ALL -> true
                FieldTaskFilter.KOREKTIF -> task.category.contains("Korektif", ignoreCase = true) || task.category.contains("Tunggakan", ignoreCase = true)
                FieldTaskFilter.PREVENTIF -> task.category.contains("Preventif", ignoreCase = true) || task.category.contains("Cater", ignoreCase = true)
                FieldTaskFilter.PDIL -> task.category.contains("PDIL", ignoreCase = true)
                FieldTaskFilter.COMPLETED -> task.status == "SELESAI"
            }
            val matchesSearch = searchQuery.isBlank() ||
                    task.customerName.contains(searchQuery, ignoreCase = true) ||
                    task.customerId.contains(searchQuery, ignoreCase = true) ||
                    task.address.contains(searchQuery, ignoreCase = true)

            matchesFilter && matchesSearch
        }
    }

    // Default center around Sumedang / task locations
    val defaultLocation = remember(assignedTasks) {
        if (assignedTasks.isNotEmpty()) {
            LatLng(assignedTasks.first().latitude, assignedTasks.first().longitude)
        } else {
            LatLng(-6.8584, 107.9242)
        }
    }

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(defaultLocation, 14f)
    }

    var mapType by remember { mutableStateOf(MapType.NORMAL) }

    val mapUiSettings by remember {
        mutableStateOf(
            MapUiSettings(
                zoomControlsEnabled = false,
                compassEnabled = true,
                myLocationButtonEnabled = false,
                mapToolbarEnabled = true
            )
        )
    }

    val mapProperties by remember(mapType) {
        mutableStateOf(
            MapProperties(
                isMyLocationEnabled = false,
                mapType = mapType
            )
        )
    }

    Scaffold(
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f))
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (onBackClick != null) {
                            IconButton(
                                onClick = onBackClick,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Kembali",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        Column {
                            Text(
                                text = "Field Management",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 17.sp
                                )
                            )
                            Text(
                                text = "${filteredTasks.size} Lokasi Tugas Lapangan",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontSize = 11.sp
                                )
                            )
                        }
                    }

                    // Mode switch (Map vs List)
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
                            .padding(2.dp)
                    ) {
                        IconButton(
                            onClick = { viewMode = FieldViewMode.MAP },
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(if (viewMode == FieldViewMode.MAP) (bmaxTokens().navActiveIcon) else Color.Transparent)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Map,
                                contentDescription = "Peta",
                                tint = if (viewMode == FieldViewMode.MAP) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        IconButton(
                            onClick = { viewMode = FieldViewMode.LIST },
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(if (viewMode == FieldViewMode.LIST) (bmaxTokens().navActiveIcon) else Color.Transparent)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FormatListBulleted,
                                contentDescription = "Daftar Tugas",
                                tint = if (viewMode == FieldViewMode.LIST) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                // Filter chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FieldTaskFilter.values().forEach { filter ->
                        val isSelected = selectedFilter == filter
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedFilter = filter },
                            label = {
                                Text(
                                    text = filter.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                    )
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = bmaxTokens().navActiveIcon,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSelected,
                                borderColor = MaterialTheme.colorScheme.outline,
                                selectedBorderColor = Color.Transparent
                            ),
                            shape = RoundedCornerShape(16.dp)
                        )
                    }
                }

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    thickness = 1.dp
                )
            }
        },
        containerColor = bmaxTokens().background,
        modifier = modifier.testTag("field_management_screen")
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            if (viewMode == FieldViewMode.MAP) {
                // ==========================================
                // GOOGLE MAPS VIEW
                // ==========================================
                GoogleMap(
                    modifier = Modifier.fillMaxSize(),
                    cameraPositionState = cameraPositionState,
                    properties = mapProperties,
                    uiSettings = mapUiSettings,
                    onMapClick = { selectedTask = null }
                ) {
                    filteredTasks.forEach { task ->
                        val taskPosition = LatLng(task.latitude, task.longitude)
                        val isTaskCompleted = task.status == "SELESAI"
                        val isTaskOverdue = task.priority == "TINGGI"

                        val markerHue = when {
                            isTaskCompleted -> BitmapDescriptorFactory.HUE_GREEN
                            isTaskOverdue -> BitmapDescriptorFactory.HUE_RED
                            task.category.contains("PDIL") -> BitmapDescriptorFactory.HUE_ORANGE
                            else -> BitmapDescriptorFactory.HUE_AZURE
                        }

                        Marker(
                            state = MarkerState(position = taskPosition),
                            title = task.customerName,
                            snippet = "${task.category} • ${indonesianFormat.format(task.billAmount).replace(",00", "")}",
                            icon = BitmapDescriptorFactory.defaultMarker(markerHue),
                            onClick = {
                                selectedTask = task
                                coroutineScope.launch {
                                    cameraPositionState.animate(
                                        CameraUpdateFactory.newLatLngZoom(taskPosition, 16f),
                                        500
                                    )
                                }
                                true
                            }
                        )
                    }
                }

                // Floating Map Controls (Layer & Center)
                Column(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallFloatingActionButton(
                        onClick = {
                            mapType = if (mapType == MapType.NORMAL) MapType.HYBRID else MapType.NORMAL
                        },
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = bmaxTokens().navActiveIcon,
                        shape = CircleShape
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Layers,
                            contentDescription = "Ganti Tipe Peta"
                        )
                    }

                    SmallFloatingActionButton(
                        onClick = {
                            coroutineScope.launch {
                                cameraPositionState.animate(
                                    CameraUpdateFactory.newLatLngZoom(defaultLocation, 14f),
                                    600
                                )
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = bmaxTokens().navActiveIcon,
                        shape = CircleShape
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MyLocation,
                            contentDescription = "Pusatkan Peta"
                        )
                    }
                }

                // Selected Task Card (Bottom Sheet Card)
                AnimatedVisibility(
                    visible = selectedTask != null,
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp)
                ) {
                    selectedTask?.let { task ->
                        SelectedTaskCard(
                            task = task,
                            isDark = isDark,
                            currencyFormat = indonesianFormat,
                            onClose = { selectedTask = null },
                            onStartVisit = { onStartVisit(task.customerId) },
                            onCustomerDetail = { onCustomerDetail(task.customerId) },
                            onPdil = { onPdilClick(task.customerId) },
                            onNavigateRoute = {
                                val gmmIntentUri = Uri.parse("google.navigation:q=${task.latitude},${task.longitude}")
                                val mapIntent = Intent(Intent.ACTION_VIEW, gmmIntentUri)
                                mapIntent.setPackage("com.google.android.apps.maps")
                                try {
                                    context.startActivity(mapIntent)
                                } catch (_: Exception) {
                                    val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${task.latitude},${task.longitude}"))
                                    context.startActivity(webIntent)
                                }
                            }
                        )
                    }
                }
            } else {
                // ==========================================
                // LIST VIEW OF TASKS
                // ==========================================
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(filteredTasks, key = { it.taskId }) { task ->
                        FieldTaskListItem(
                            task = task,
                            isDark = isDark,
                            currencyFormat = indonesianFormat,
                            onItemClick = {
                                selectedTask = task
                                viewMode = FieldViewMode.MAP
                                coroutineScope.launch {
                                    cameraPositionState.position = CameraPosition.fromLatLngZoom(
                                        LatLng(task.latitude, task.longitude), 16f
                                    )
                                }
                            },
                            onVisitClick = { onStartVisit(task.customerId) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedTaskCard(
    task: AssignedFieldTask,
    isDark: Boolean,
    currencyFormat: NumberFormat,
    onClose: () -> Unit,
    onStartVisit: () -> Unit,
    onCustomerDetail: () -> Unit,
    onPdil: () -> Unit,
    onNavigateRoute: () -> Unit
) {
    ElectricGlassCard(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (task.priority == "TINGGI") MaterialTheme.colorScheme.error.copy(alpha = 0.20f)
                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                            )
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = task.category,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = if (task.priority == "TINGGI") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                                fontSize = 10.sp
                            )
                        )
                    }

                    Text(
                        text = task.taskId,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    )
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Tutup",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = task.customerName,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 16.sp
                )
            )

            Text(
                text = "ID: ${task.customerId} • ${task.tariff}/${task.power} • No Meter: ${task.meterNumber}",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.secondary,
                    fontSize = 12.sp
                )
            )

            Text(
                text = task.address,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Total Tagihan & Tunggakan",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    )
                    Text(
                        text = currencyFormat.format(task.billAmount).replace(",00", ""),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Black,
                            color = bmaxTokens().navActiveIcon,
                            fontSize = 16.sp
                        )
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onNavigateRoute,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Navigation,
                            contentDescription = "Rute",
                            modifier = Modifier.size(14.dp),
                            tint = bmaxTokens().navActiveIcon
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Rute", fontSize = 11.sp)
                    }

                    Button(
                        onClick = onStartVisit,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = bmaxTokens().navActiveIcon,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.DirectionsWalk,
                            contentDescription = "Visit",
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Kunjungan", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun FieldTaskListItem(
    task: AssignedFieldTask,
    isDark: Boolean,
    currencyFormat: NumberFormat,
    onItemClick: () -> Unit,
    onVisitClick: () -> Unit
) {
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onItemClick() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (task.priority == "TINGGI") MaterialTheme.colorScheme.error.copy(alpha = 0.20f) else MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f)
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = task.category,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (task.priority == "TINGGI") MaterialTheme.colorScheme.error else (bmaxTokens().navActiveIcon),
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp
                            )
                        )
                    }
                    Text(
                        text = task.taskId,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    )
                }

                Text(
                    text = currencyFormat.format(task.billAmount).replace(",00", ""),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = bmaxTokens().navActiveIcon,
                        fontSize = 13.sp
                    )
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = task.customerName,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp
                )
            )

            Text(
                text = "${task.tariff}/${task.power} • ID: ${task.customerId}",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.secondary,
                    fontSize = 11.sp
                )
            )

            Text(
                text = task.address,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Button(
                    onClick = onVisitClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = bmaxTokens().navActiveIcon,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Text("Catat Kunjungan", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

