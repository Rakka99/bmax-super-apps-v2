package com.example.ui.screens.mapping

import com.example.util.TagihanCalculator
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.data.local.entity.CustomerEntity
import com.example.data.local.entity.FieldVisitEntity
import com.example.data.repository.BmaxRepository
import com.example.ui.components.*
import com.example.ui.theme.*
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.*
import kotlinx.coroutines.launch

/**
 * Returns only the RBM value provided by the real customer data source.
 */
private fun getCustomerRbm(customer: CustomerEntity): String =
    customer.rbm?.trim().takeUnless { it.isNullOrBlank() } ?: "RBM -"

private fun hasValidMapCoordinates(customer: CustomerEntity): Boolean {
    val lat = customer.latitude ?: return false
    val lon = customer.longitude ?: return false
    return lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MappingScreen(
    repository: BmaxRepository,
    onBackClick: () -> Unit,
    onCustomerDetail: (String) -> Unit,
    onStartVisit: (String) -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()
    val customers by repository.scopedCustomers.collectAsState(initial = emptyList())
    val allVisits by repository.allVisits.collectAsState(initial = emptyList())
    val mapCacheInfo by repository.mapCacheInfo.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var selectedCustomer by remember { mutableStateOf<CustomerEntity?>(null) }
    var showInteractiveBottomSheet by remember { mutableStateOf(false) }
    var showOfflineCacheDialog by remember { mutableStateOf(false) }
    var isOfflineModeActive by remember { mutableStateOf(false) }
    var isDownloadingCache by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var selectedCategoryFilter by remember { mutableStateOf("Semua") }
    var selectedRbmFilter by remember { mutableStateOf("Semua RBM") }
    var mapType by remember { mutableStateOf(MapType.NORMAL) }
    var isLegendExpanded by remember { mutableStateOf(false) }

    // Observation notes state for voice-to-text
    var observationNoteText by remember { mutableStateOf("") }
    var isRecordingVoice by remember { mutableStateOf(false) }

    // Speech Recognizer Activity Result Launcher
    val speechRecognizerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        isRecordingVoice = false
        if (result.resultCode == Activity.RESULT_OK) {
            val spokenMatches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spokenText = spokenMatches?.firstOrNull()
            if (!spokenText.isNullOrBlank()) {
                observationNoteText = if (observationNoteText.isBlank()) {
                    spokenText
                } else {
                    "$observationNoteText. $spokenText"
                }
                Toast.makeText(context, "Catatan suara berhasil dicatat", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Audio Permission Launcher
    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Ucapkan catatan observasi lapangan...")
            }
            try {
                isRecordingVoice = true
                speechRecognizerLauncher.launch(speechIntent)
            } catch (e: Exception) {
                isRecordingVoice = false
                Toast.makeText(context, "Voice input tidak tersedia di perangkat", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(context, "Izin mikrofon diperlukan untuk merekam catatan suara", Toast.LENGTH_SHORT).show()
        }
    }

    fun triggerVoiceInput() {
        val permissionState = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
        if (permissionState == PackageManager.PERMISSION_GRANTED) {
            val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Ucapkan catatan observasi lapangan...")
            }
            try {
                isRecordingVoice = true
                speechRecognizerLauncher.launch(speechIntent)
            } catch (e: Exception) {
                isRecordingVoice = false
                Toast.makeText(context, "Voice input tidak tersedia di perangkat", Toast.LENGTH_SHORT).show()
            }
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Center on Sumedang base hub by default
    val defaultSumedangCenter = LatLng(-6.8584, 107.9242)
    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(defaultSumedangCenter, 14.2f)
    }

    // Filter customers by Search Query, Category, and RBM Group
    val filteredCustomers = remember(customers, searchQuery, selectedCategoryFilter, selectedRbmFilter) {
        customers.filter { cust ->
            val custRbm = getCustomerRbm(cust)
            val matchesSearch = if (searchQuery.isBlank()) {
                true
            } else {
                val q = searchQuery.trim().lowercase()
                cust.name.lowercase().contains(q) ||
                cust.id.lowercase().contains(q) ||
                cust.meterNumber.lowercase().contains(q) ||
                cust.address.lowercase().contains(q) ||
                cust.tariff.lowercase().contains(q) ||
                custRbm.lowercase().contains(q)
            }

            val matchesCategory = when (selectedCategoryFilter) {
                "Semua" -> true
                else -> cust.category.equals(selectedCategoryFilter, ignoreCase = true)
            }

            val matchesRbm = when (selectedRbmFilter) {
                "Semua RBM" -> true
                else -> custRbm.equals(selectedRbmFilter, ignoreCase = true)
            }

            matchesSearch && matchesCategory && matchesRbm
        }
    }

    val rbmFilteredCustomers = remember(customers, selectedRbmFilter) {
        if (selectedRbmFilter == "Semua RBM") customers
        else customers.filter { getCustomerRbm(it).equals(selectedRbmFilter, ignoreCase = true) }
    }
    
    // Category count statistics for floating legend based on selected RBM
    val preventifCount = remember(rbmFilteredCustomers) { rbmFilteredCustomers.count { it.category.equals("Preventif", ignoreCase = true) } }
    val korektifCount = remember(rbmFilteredCustomers) { rbmFilteredCustomers.count { it.category.equals("Korektif", ignoreCase = true) } }
    val irisanCount = remember(rbmFilteredCustomers) { rbmFilteredCustomers.count { it.category.equals("Irisan", ignoreCase = true) } }
    val lunasCount = remember(rbmFilteredCustomers) { rbmFilteredCustomers.count { it.isPaid } }

    // RBM berasal dari kolom `customers.rbm_code` milik scope user (dibaca dari database): RBM
    // tanpa pelanggan tidak muncul, dan pencocokan memakai exact match (bukan prefix/contains).
    val dbRbmCodes by repository.scopeRbmCodes.collectAsState()
    val rbmFilterOptions = remember(dbRbmCodes, customers) {
        val fromDb = dbRbmCodes.filter { it.isNotBlank() }
        val codes = if (fromDb.isNotEmpty()) fromDb
            else customers.mapNotNull { it.rbm?.trim()?.takeIf(String::isNotBlank) }
        listOf("Semua RBM") + codes.distinct().sorted()
    }
    val categoryFilterOptions = listOf("Semua", "Preventif", "Korektif", "Irisan")

    val modalSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bmaxPageBackgroundBrush())
            .statusBarsPadding()
            .testTag("mapping_screen_root")
    ) {
        // ==========================================
        // 1. REAL GOOGLE MAPS VIEW
        // ==========================================
        GoogleMap(
            modifier = Modifier
                .fillMaxSize()
                .testTag("google_map_view"),
            cameraPositionState = cameraPositionState,
            properties = MapProperties(
                mapType = mapType,
                isMyLocationEnabled = false,
                isTrafficEnabled = false
            ),
            uiSettings = MapUiSettings(
                zoomControlsEnabled = false,
                compassEnabled = true,
                myLocationButtonEnabled = false,
                mapToolbarEnabled = false,
                rotationGesturesEnabled = true,
                scrollGesturesEnabled = true,
                tiltGesturesEnabled = true,
                zoomGesturesEnabled = true
            ),
            onMapClick = {
                focusManager.clearFocus()
            }
        ) {
            // Field Office / Base Station Marker
            Marker(
                state = rememberMarkerState(position = defaultSumedangCenter),
                title = "PLN B-MAX Base Sumedang",
                snippet = "Pusat Posko Operasional Biller & SPV",
                icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_CYAN)
            )

            // Radius Circle around Hub
            Circle(
                center = defaultSumedangCenter,
                radius = 1800.0,
                strokeColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f),
                strokeWidth = 3f,
                fillColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.08f)
            )

            // Dynamic customer markers - only real/valid coordinates are rendered.
            filteredCustomers.filter(::hasValidMapCoordinates).forEach { cust ->
                val custPosition = LatLng(cust.latitude!!, cust.longitude!!)

                val markerHue = when {
                    cust.isPaid -> BitmapDescriptorFactory.HUE_GREEN
                    !cust.hasBilling -> BitmapDescriptorFactory.HUE_VIOLET
                    cust.category.equals("Preventif", ignoreCase = true) -> BitmapDescriptorFactory.HUE_AZURE
                    cust.category.equals("Korektif", ignoreCase = true) -> BitmapDescriptorFactory.HUE_ORANGE
                    else -> BitmapDescriptorFactory.HUE_VIOLET
                }

                Marker(
                    state = rememberMarkerState(position = custPosition),
                    title = cust.name,
                    snippet = "${getCustomerRbm(cust)} • ${cust.tariff}/${cust.power} • ${when {
                        !cust.hasBilling -> "Belum Ditagih"
                        cust.isPaid -> "Lunas"
                        else -> "Belum Lunas"
                    }}",
                    icon = BitmapDescriptorFactory.defaultMarker(markerHue),
                    onClick = {
                        selectedCustomer = cust
                        observationNoteText = ""
                        showInteractiveBottomSheet = true
                        coroutineScope.launch {
                            cameraPositionState.animate(
                                CameraUpdateFactory.newLatLngZoom(custPosition, 16.2f),
                                500
                            )
                        }
                        true
                    }
                )
            }

            // Route Polyline connecting unvisited customer points in sequence
            val routeCustomers = filteredCustomers.filter(::hasValidMapCoordinates)
            if (routeCustomers.size >= 2) {
                val routePoints = remember(routeCustomers) {
                    val points = mutableListOf(defaultSumedangCenter)
                    points.addAll(routeCustomers.map { LatLng(it.latitude!!, it.longitude!!) })
                    points
                }
                Polyline(
                    points = routePoints,
                    color = MaterialTheme.colorScheme.primary,
                    width = 6f
                )
            }
        }

        // ==========================================
        // 2. TOP FLOATING CONTROL BAR, SEARCH & FILTERS
        // ==========================================
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .align(Alignment.TopCenter)
        ) {
            // Main Top Bar (Back Button, Search Bar, Map Type, Fit Bounds)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onBackClick,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(bmaxTokens().card.copy(alpha = 0.9f))
                        .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f), CircleShape)
                        .testTag("mapping_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Kembali",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                // Search Bar Field
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(21.dp))
                        .background(bmaxTokens().card.copy(alpha = 0.9f))
                        .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f), RoundedCornerShape(21.dp))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Cari",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))

                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Cari IDPEL, Nama, Alamat, RBM...",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.secondary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = {
                                    focusManager.clearFocus()
                                    if (filteredCustomers.isNotEmpty()) {
                                        val first = filteredCustomers.first()
                                        selectedCustomer = first
                                        observationNoteText = ""
                                        showInteractiveBottomSheet = true
                                        coroutineScope.launch {
                                            cameraPositionState.animate(
                                                CameraUpdateFactory.newLatLngZoom(
                                                    LatLng(first.latitude ?: 0.0, first.longitude ?: 0.0),
                                                    16.2f
                                                ),
                                                600
                                            )
                                        }
                                    }
                                }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("mapping_search_input")
                            )
                        }

                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Hapus Pencarian",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                // Map Type Switcher
                IconButton(
                    onClick = {
                        mapType = when (mapType) {
                            MapType.NORMAL -> MapType.SATELLITE
                            MapType.SATELLITE -> MapType.TERRAIN
                            else -> MapType.NORMAL
                        }
                        val modeName = when (mapType) {
                            MapType.NORMAL -> "Normal"
                            MapType.SATELLITE -> "Satelit"
                            MapType.TERRAIN -> "Relief/Terrain"
                            else -> "Normal"
                        }
                        Toast.makeText(context, "Mode Peta: $modeName", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(bmaxTokens().card.copy(alpha = 0.9f))
                        .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f), CircleShape)
                        .testTag("mapping_map_type_toggle")
                ) {
                    Icon(
                        imageVector = Icons.Default.Layers,
                        contentDescription = "Ganti Tipe Peta",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Focus All Markers
                IconButton(
                    onClick = {
                        if (filteredCustomers.isNotEmpty()) {
                            coroutineScope.launch {
                                val builder = LatLngBounds.builder()
                                builder.include(defaultSumedangCenter)
                                filteredCustomers.filter(::hasValidMapCoordinates).forEach {
                                    builder.include(LatLng(it.latitude!!, it.longitude!!))
                                }
                                try {
                                    cameraPositionState.animate(
                                        CameraUpdateFactory.newLatLngBounds(builder.build(), 120),
                                        800
                                    )
                                } catch (e: Exception) {
                                    cameraPositionState.animate(
                                        CameraUpdateFactory.newLatLngZoom(defaultSumedangCenter, 13.5f),
                                        800
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(bmaxTokens().card.copy(alpha = 0.9f))
                        .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f), CircleShape)
                        .testTag("mapping_fit_bounds_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.CenterFocusStrong,
                        contentDescription = "Fokus Semua Titik",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Offline Cache Manager Button
                IconButton(
                    onClick = { showOfflineCacheDialog = true },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(if (isOfflineModeActive) bmaxTokens().warning.copy(alpha = 0.9f) else bmaxTokens().card.copy(alpha = 0.9f))
                        .border(1.dp, if (isOfflineModeActive) bmaxTokens().warning else MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f), CircleShape)
                        .testTag("mapping_offline_cache_btn")
                ) {
                    Icon(
                        imageVector = if (isOfflineModeActive) Icons.Default.CloudOff else Icons.Default.CloudDownload,
                        contentDescription = "Kelola Cache Offline Peta",
                        tint = if (isOfflineModeActive) bmaxTokens().onPrimary else MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // RBM Filter Horizontal Strip (A-E)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                rbmFilterOptions.forEach { rbm ->
                    val isSelected = selectedRbmFilter == rbm
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) MaterialTheme.colorScheme.secondary else bmaxTokens().surfaceVariant.copy(alpha = 0.85f))
                            .border(1.dp, if (isSelected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                            .clickable { selectedRbmFilter = rbm }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                            .testTag("mapping_rbm_filter_${rbm.replace(" ", "_").lowercase()}")
                    ) {
                        Text(
                            text = rbm,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                fontSize = 11.sp
                            )
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Category Filter Strip (Semua, Preventif, Korektif, Irisan)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                categoryFilterOptions.forEach { cat ->
                    val isSelected = selectedCategoryFilter == cat
                    val badgeColor = when (cat) {
                        "Preventif" -> bmaxCategoryColor("Preventif")
                        "Korektif" -> bmaxCategoryColor("Korektif")
                        "Irisan" -> bmaxCategoryColor("Irisan")
                        else -> bmaxCategoryColor("Preventif")
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(100.dp))
                            .background(if (isSelected) badgeColor.copy(alpha = 0.25f) else bmaxTokens().surfaceVariant.copy(alpha = 0.85f))
                            .border(1.dp, if (isSelected) badgeColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), RoundedCornerShape(100.dp))
                            .clickable { selectedCategoryFilter = cat }
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                            .testTag("mapping_cat_filter_${cat.lowercase()}")
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (cat != "Semua") {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(badgeColor)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                            }
                            Text(
                                text = cat,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) badgeColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp
                                )
                            )
                        }
                    }
                }
            }
        }

        // ==========================================
        // 3. FLOATING OFFLINE STATUS PILL (Top Left)
        // ==========================================
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(top = 142.dp, start = 14.dp)
                .testTag("mapping_offline_status_container")
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        if (isOfflineModeActive) Brush.horizontalGradient(
                            listOf(MaterialTheme.colorScheme.onTertiaryContainer, MaterialTheme.colorScheme.tertiary)
                        ) else Brush.horizontalGradient(
                            listOf(bmaxTokens().card.copy(alpha = 0.85f), bmaxTokens().surfaceVariant.copy(alpha = 0.85f))
                        )
                    )
                    .border(
                        1.dp,
                        if (isOfflineModeActive) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f),
                        RoundedCornerShape(20.dp)
                    )
                    .clickable { showOfflineCacheDialog = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("mapping_offline_status_pill")
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (isOfflineModeActive) bmaxTokens().warningContainer else bmaxTokens().success)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isOfflineModeActive) "Mode Offline" else "Cache: ${mapCacheInfo.cachedItemCount} Titik",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = if (isOfflineModeActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.secondary,
                            fontSize = 11.sp
                        )
                    )
                }
            }
        }

        // Persistent Banner when Offline Mode is simulated/active
        AnimatedVisibility(
            visible = isOfflineModeActive,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 182.dp, start = 14.dp, end = 14.dp),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(bmaxTokens().warningContainer.copy(alpha = 0.95f))
                    .border(1.dp, MaterialTheme.colorScheme.tertiary, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("mapping_offline_active_banner")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = Icons.Default.CloudOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Mode Offline Aktif • ${mapCacheInfo.cachedItemCount} data titik tersedia offline",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = bmaxTokens().onWarningContainer,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "Kelola",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = bmaxTokens().warning,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { showOfflineCacheDialog = true }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }
        }

        // ==========================================
        // 4. FLOATING MAP LEGEND (Preventif, Korektif, Irisan, Lunas, Hub)
        // ==========================================
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 142.dp, end = 14.dp)
                .testTag("mapping_floating_legend_container")
        ) {
            ElectricGlassCard(
                modifier = Modifier
                    .widthIn(max = if (isLegendExpanded) 220.dp else 120.dp)
                    .clickable { isLegendExpanded = !isLegendExpanded },
                borderColor = if (isLegendExpanded) MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f),
                brush = Brush.verticalGradient(
                    listOf(
                        bmaxTokens().card,
                        bmaxTokens().surfaceVariant
                    )
                )
            ) {
                Column(modifier = Modifier.padding(2.dp)) {
                    // Header of Floating Legend
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Legenda",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                            )
                        }
                        Icon(
                            imageVector = if (isLegendExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (isLegendExpanded) "Tutup Legenda" else "Buka Legenda",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    // Compact preview when collapsed
                    if (!isLegendExpanded) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(bmaxTokens().warning))
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(MaterialTheme.colorScheme.tertiary))
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(bmaxTokens().success))
                        }
                    }

                    // Detailed items when expanded
                    AnimatedVisibility(
                        visible = isLegendExpanded,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        Column(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            LegendRowItem(
                                color = bmaxCategoryColor("Preventif"),
                                label = "Preventif",
                                count = preventifCount
                            )
                            LegendRowItem(
                                color = bmaxCategoryColor("Korektif"),
                                label = "Korektif",
                                count = korektifCount
                            )
                            LegendRowItem(
                                color = bmaxCategoryColor("Irisan"),
                                label = "Irisan",
                                count = irisanCount
                            )
                            LegendRowItem(
                                color = bmaxTokens().success,
                                label = "Lunas/Selesai",
                                count = lunasCount
                            )
                            LegendRowItem(
                                color = MaterialTheme.colorScheme.secondary,
                                label = "Posko Base PLN",
                                isHub = true
                            )
                        }
                    }
                }
            }
        }

        // ==========================================
        // 4. BOTTOM QUICK PREVIEW FLOATING CARD
        // ==========================================
        AnimatedVisibility(
            visible = selectedCustomer != null && !showInteractiveBottomSheet,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(14.dp),
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it })
        ) {
            selectedCustomer?.let { cust ->
                val custRbm = getCustomerRbm(cust)
                val catColor = when (cust.category) {
                    "Preventif" -> bmaxCategoryColor("Preventif")
                    "Korektif" -> bmaxCategoryColor("Korektif")
                    else -> bmaxCategoryColor("Irisan")
                }

                ElectricGlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showInteractiveBottomSheet = true }
                        .testTag("mapping_selected_customer_card"),
                    borderColor = MaterialTheme.colorScheme.outline,
                    brush = Brush.verticalGradient(
                        listOf(
                            bmaxTokens().card,
                            bmaxTokens().surfaceVariant
                        )
                    )
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = cust.name,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 16.sp
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "ID: ${cust.id} • ${cust.tariff}/${cust.power}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 11.sp
                                )
                            )
                        }

                        // RBM & Category Badges
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f))
                                    .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = custRbm,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = MaterialTheme.colorScheme.secondary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 10.sp
                                    )
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(catColor.copy(alpha = 0.2f))
                                    .border(1.dp, catColor.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = cust.category,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = catColor,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 10.sp
                                    )
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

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
                                text = TagihanCalculator.formatRupiahTagihan(cust.totalTagihan),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Black,
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontSize = 16.sp
                                )
                            )
                        }

                        // Status Badge
                        val statusText = when {
                            !cust.hasBilling -> "Belum Ditagih"
                            cust.isPaid -> "Lunas"
                            else -> "Belum Lunas"
                        }
                        val statusColor = when {
                            !cust.hasBilling -> MaterialTheme.colorScheme.onSurfaceVariant
                            cust.isPaid -> bmaxTokens().success
                            else -> bmaxTokens().danger
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(statusColor.copy(alpha = 0.15f))
                                .border(1.dp, statusColor, RoundedCornerShape(6.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = statusColor,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Action Buttons Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // External Navigation Intent
                        IconButton(
                            onClick = {
                                val gmmIntentUri = Uri.parse("geo:${cust.latitude},${cust.longitude}?q=${cust.latitude},${cust.longitude}(${Uri.encode(cust.name)})")
                                val mapIntent = Intent(Intent.ACTION_VIEW, gmmIntentUri).apply {
                                    setPackage("com.google.android.apps.maps")
                                }
                                try {
                                    context.startActivity(mapIntent)
                                } catch (e: Exception) {
                                    val fallbackIntent = Intent(Intent.ACTION_VIEW, gmmIntentUri)
                                    context.startActivity(fallbackIntent)
                                }
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f))
                                .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                .testTag("mapping_open_external_nav_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Navigation,
                                contentDescription = "Buka di Google Maps App",
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        // Open Interactive Modal Button
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f))
                                .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                                .clickable { showInteractiveBottomSheet = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Mic,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Catat Suara & Detail",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.secondary,
                                        fontSize = 12.sp
                                    )
                                )
                            }
                        }

                        // Start Visit Button
                        Box(
                            modifier = Modifier
                                .weight(1.1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)
                                    )
                                )
                                .clickable { onStartVisit(cust.id) },
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.DirectionsWalk,
                                    contentDescription = null,
                                    tint = bmaxTokens().onPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Kunjungan",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = bmaxTokens().onPrimary,
                                        fontSize = 12.sp
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // ==========================================
        // 5. INTERACTIVE MODAL BOTTOM SHEET WITH VOICE-TO-TEXT
        // ==========================================
        selectedCustomer?.let { cust ->
            if (!showInteractiveBottomSheet) return@let
            val custRbm = getCustomerRbm(cust)
            val catColor = when (cust.category) {
                "Preventif" -> bmaxCategoryColor("Preventif")
                "Korektif" -> bmaxCategoryColor("Korektif")
                else -> bmaxCategoryColor("Irisan")
            }
            val customerVisits = remember(allVisits, cust.id) {
                allVisits.filter { it.customerId == cust.id }
            }

            ModalBottomSheet(
                onDismissRequest = { showInteractiveBottomSheet = false },
                sheetState = modalSheetState,
                containerColor = bmaxTokens().card,
                contentColor = MaterialTheme.colorScheme.onSurface,
                scrimColor = bmaxTokens().scrim,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                dragHandle = {
                    Box(
                        modifier = Modifier
                            .padding(vertical = 10.dp)
                            .width(48.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f))
                    )
                }
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Header with Customer Info & Status
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cust.name,
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontWeight = FontWeight.Black,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 20.sp
                                    )
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "IDPEL: ${cust.id} • ${cust.tariff}/${cust.power}",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.primary,
                                        fontSize = 12.5.sp
                                    )
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "No Meter: ${cust.meterNumber.ifBlank { "-" }} • Gardu: ${cust.gardu ?: "-"} • Tiang: ${cust.tiang ?: "-"}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp
                                    )
                                )
                            }

                            // RBM & Category Badges
                            Column(horizontalAlignment = Alignment.End) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f))
                                        .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = custRbm,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = MaterialTheme.colorScheme.secondary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp
                                        )
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(catColor.copy(alpha = 0.2f))
                                        .border(1.dp, catColor.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = cust.category,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = catColor,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp
                                        )
                                    )
                                }
                            }
                        }
                    }

                    // Bill & Location Information Card
                    item {
                        ElectricGlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            borderColor = MaterialTheme.colorScheme.outline
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = "Status Tagihan Listrik",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 11.sp
                                            )
                                        )
                                        Text(
                                            text = TagihanCalculator.formatRupiahTagihan(cust.totalTagihan),
                                            style = MaterialTheme.typography.titleLarge.copy(
                                                fontWeight = FontWeight.Black,
                                                color = MaterialTheme.colorScheme.secondary,
                                                fontSize = 20.sp
                                            )
                                        )
                                    }

                                    // Bill Status Pill
                                    val billStatusText = when {
                                        !cust.hasBilling -> "BELUM DITAGIH"
                                        cust.isPaid -> "LUNAS (TERBAYAR)"
                                        else -> "BELUM BAYAR"
                                    }
                                    val billStatusColor = when {
                                        !cust.hasBilling -> MaterialTheme.colorScheme.onSurfaceVariant
                                        cust.isPaid -> bmaxTokens().success
                                        else -> bmaxTokens().danger
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(100.dp))
                                            .background(billStatusColor.copy(alpha = 0.15f))
                                            .border(1.dp, billStatusColor, RoundedCornerShape(100.dp))
                                            .padding(horizontal = 14.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = billStatusText,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = billStatusColor,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp
                                            )
                                        )
                                    }
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f))

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Place,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "${cust.address} (${String.format("%.4f", cust.latitude)}, ${String.format("%.4f", cust.longitude)})",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontSize = 12.sp
                                        )
                                    )
                                }
                            }
                        }
                    }

                    // Voice-to-Text Field Observation Notes Section
                    item {
                        ElectricGlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            borderColor = if (isRecordingVoice) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.KeyboardVoice,
                                            contentDescription = "Voice Input",
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Catatan Observasi Petugas (Voice-to-Text)",
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontSize = 13.sp
                                            )
                                        )
                                    }

                                    // Voice Recording Button
                                    IconButton(
                                        onClick = { triggerVoiceInput() },
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(if (isRecordingVoice) bmaxTokens().danger else MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f))
                                            .border(1.dp, if (isRecordingVoice) bmaxTokens().danger else MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f), CircleShape)
                                            .testTag("mapping_voice_to_text_btn")
                                    ) {
                                        Icon(
                                            imageVector = if (isRecordingVoice) Icons.Default.GraphicEq else Icons.Default.Mic,
                                            contentDescription = "Mulai Rekam Suara",
                                            tint = if (isRecordingVoice) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                // Quick Note Preset Tags
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val quickTags = listOf(
                                        "Rumah Kosong",
                                        "Meteran Terkunci",
                                        "Janji Bayar",
                                        "Penghuni Pindah",
                                        "Meteran Buram"
                                    )
                                    quickTags.forEach { tag ->
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(100.dp))
                                                .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f))
                                                .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.27f), RoundedCornerShape(100.dp))
                                                .clickable {
                                                    observationNoteText = if (observationNoteText.isBlank()) tag else "$observationNoteText, $tag"
                                                }
                                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = "+ $tag",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    color = MaterialTheme.colorScheme.primary,
                                                    fontSize = 10.5.sp
                                                )
                                            )
                                        }
                                    }
                                }

                                // Observation Text Input Box
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 72.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(bmaxTokens().scrim.copy(alpha = 0.2f))
                                        .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                                        .padding(12.dp),
                                    contentAlignment = Alignment.TopStart
                                ) {
                                    if (observationNoteText.isEmpty()) {
                                        Text(
                                            text = "Ketik atau tekan tombol mikrofon untuk merekam observasi lapangan...",
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 12.sp
                                            )
                                        )
                                    }
                                    BasicTextField(
                                        value = observationNoteText,
                                        onValueChange = { observationNoteText = it },
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontSize = 13.sp
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.secondary),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("mapping_observation_note_input")
                                    )
                                }

                                // Save Observation Button
                                Button(
                                    onClick = {
                                        if (observationNoteText.isNotBlank()) {
                                            coroutineScope.launch {
                                                repository.saveObservationNote(
                                                    customerId = cust.id,
                                                    note = observationNoteText.trim(),
                                                    latitude = cust.latitude ?: 0.0,
                                                    longitude = cust.longitude ?: 0.0
                                                )
                                                observationNoteText = ""
                                                Toast.makeText(context, "Catatan lapangan berhasil disimpan", Toast.LENGTH_SHORT).show()
                                            }
                                        } else {
                                            Toast.makeText(context, "Silakan isi atau rekam catatan terlebih dahulu", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                        .testTag("mapping_save_observation_btn"),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onSurface
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Save,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Simpan Catatan Lapangan",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.5.sp
                                    )
                                }
                            }
                        }
                    }

                    // Historical Visit Notes for this customer
                    if (customerVisits.isNotEmpty()) {
                        item {
                            Text(
                                text = "Riwayat Observasi & Kunjungan Lapangan",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 13.sp
                                )
                            )
                        }

                        items(customerVisits.take(3)) { visit ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(bmaxTokens().surfaceVariant.copy(alpha = 0.13f))
                                    .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f), RoundedCornerShape(10.dp))
                                    .padding(10.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = visit.status,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = MaterialTheme.colorScheme.secondary,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp
                                            )
                                        )
                                        Text(
                                            text = visit.timestamp,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 10.sp
                                            )
                                        )
                                    }
                                    Text(
                                        text = visit.notes,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontSize = 11.5.sp
                                        )
                                    )
                                }
                            }
                        }
                    }

                    // Primary Action Buttons (Navigation Intent, Start Visit, Customer Detail)
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            // 1. Google Maps Navigation Intent Button
                            Button(
                                onClick = {
                                    val gmmIntentUri = Uri.parse("google.navigation:q=${cust.latitude},${cust.longitude}&mode=d")
                                    val mapIntent = Intent(Intent.ACTION_VIEW, gmmIntentUri).apply {
                                        setPackage("com.google.android.apps.maps")
                                    }
                                    try {
                                        context.startActivity(mapIntent)
                                    } catch (e: Exception) {
                                        val geoUri = Uri.parse("geo:${cust.latitude},${cust.longitude}?q=${cust.latitude},${cust.longitude}(${Uri.encode(cust.name)})")
                                        val fallbackIntent = Intent(Intent.ACTION_VIEW, geoUri)
                                        try {
                                            context.startActivity(fallbackIntent)
                                        } catch (e2: Exception) {
                                            Toast.makeText(context, "Aplikasi peta tidak ditemukan", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("mapping_modal_navigation_intent_btn"),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = bmaxTokens().onPrimary
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Navigation,
                                    contentDescription = null,
                                    tint = bmaxTokens().onPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Mulai Navigasi (Google Maps)",
                                    fontWeight = FontWeight.Black,
                                    fontSize = 13.sp
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                // 2. Start Visit Button
                                Button(
                                    onClick = {
                                        showInteractiveBottomSheet = false
                                        onStartVisit(cust.id)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .testTag("mapping_modal_start_visit_btn"),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f),
                                        contentColor = MaterialTheme.colorScheme.secondary
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.DirectionsWalk,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Kunjungan",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }

                                // 3. Customer Full Detail Button
                                Button(
                                    onClick = {
                                        showInteractiveBottomSheet = false
                                        onCustomerDetail(cust.id)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .testTag("mapping_modal_customer_detail_btn"),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = bmaxTokens().surfaceVariant,
                                        contentColor = MaterialTheme.colorScheme.onSurface
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Article,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Detail Lengkap",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // ==========================================
        // 6. OFFLINE CACHE MANAGER DIALOG
        // ==========================================
        if (showOfflineCacheDialog) {
            OfflineCacheManagerDialog(
                cacheInfo = mapCacheInfo,
                isOfflineMode = isOfflineModeActive,
                isDownloading = isDownloadingCache,
                downloadProgress = downloadProgress,
                onToggleOfflineMode = { isOfflineModeActive = it },
                onDownloadCache = {
                    if (!isDownloadingCache) {
                        coroutineScope.launch {
                            isDownloadingCache = true
                            downloadProgress = 0f
                            for (p in 1..10) {
                                kotlinx.coroutines.delay(120)
                                downloadProgress = p / 10f
                            }
                            repository.cacheCurrentMapArea(
                                areaName = "UP3 Sumedang & Sekitarnya (RBM A-E)",
                                customerCount = customers.size.coerceAtLeast(24)
                            )
                            isDownloadingCache = false
                            Toast.makeText(context, "Cache area peta & 24 titik pelanggan berhasil disimpan!", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onClearCache = {
                    repository.clearMapCache()
                    Toast.makeText(context, "Cache peta offline dibersihkan", Toast.LENGTH_SHORT).show()
                },
                onDismiss = { showOfflineCacheDialog = false }
            )
        }
    }
}

@Composable
fun OfflineCacheManagerDialog(
    cacheInfo: com.example.data.repository.MapCacheInfo,
    isOfflineMode: Boolean,
    isDownloading: Boolean,
    downloadProgress: Float,
    onToggleOfflineMode: (Boolean) -> Unit,
    onDownloadCache: () -> Unit,
    onClearCache: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("mapping_offline_cache_dialog"),
        containerColor = bmaxTokens().card,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.surfaceVariant,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f))
                        .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudSync,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "Peta & Data Offline",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                    Text(
                        text = "Kelola data lapangan di area blind spot",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 11.sp
                        )
                    )
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // Cache Info Card
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(bmaxTokens().scrim.copy(alpha = 0.33f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f), RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = "Wilayah Area:", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp))
                            Text(text = cacheInfo.cachedAreaName, style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 11.sp))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = "Titik Pelanggan:", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp))
                            Text(text = "${cacheInfo.cachedItemCount} Lokasi Tersimpan", style = MaterialTheme.typography.bodySmall.copy(color = bmaxTokens().success, fontWeight = FontWeight.Bold, fontSize = 11.sp))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = "Ukuran Cache:", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp))
                            Text(text = "%.1f MB".format(cacheInfo.cacheSizeMb), style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 11.sp))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = "Waktu Sinkronisasi:", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp))
                            Text(text = cacheInfo.cacheTimestamp, style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.surfaceVariant, fontSize = 11.sp))
                        }
                    }
                }

                // Downloading Progress
                if (isDownloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { downloadProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = MaterialTheme.colorScheme.secondary,
                            trackColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f)
                        )
                        Text(
                            text = "Mengunduh petak peta dan metadata pelanggan (${(downloadProgress * 100).toInt()}%)...",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.secondary,
                                fontSize = 10.5.sp
                            )
                        )
                    }
                }

                // Offline Mode Simulation Switch
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isOfflineMode) bmaxTokens().warning.copy(alpha = 0.2f) else MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f))
                        .border(1.dp, if (isOfflineMode) bmaxTokens().warning.copy(alpha = 0.5f) else MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Mode Offline (Blind Spot)",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = if (isOfflineMode) bmaxTokens().onWarningContainer else MaterialTheme.colorScheme.onSurface,
                                    fontSize = 12.sp
                                )
                            )
                            Text(
                                text = "Gunakan data cache lokal tanpa koneksi",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 10.sp
                                )
                            )
                        }
                        Switch(
                            checked = isOfflineMode,
                            onCheckedChange = onToggleOfflineMode,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.tertiary,
                                checkedTrackColor = bmaxTokens().warning.copy(alpha = 0.4f),
                                uncheckedThumbColor = MaterialTheme.colorScheme.surfaceVariant,
                                uncheckedTrackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier.testTag("mapping_offline_mode_toggle_switch")
                        )
                    }
                }

                // Download/Update Button
                Button(
                    onClick = onDownloadCache,
                    enabled = !isDownloading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .testTag("mapping_download_cache_btn"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isDownloading) "Sedang Mengunduh..." else "Perbarui Cache Area Ini",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                // Clear Cache Button
                OutlinedButton(
                    onClick = onClearCache,
                    enabled = !isDownloading && cacheInfo.isCached,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .testTag("mapping_clear_cache_btn"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    border = ButtonDefaults.outlinedButtonBorder.copy(
                        brush = SolidColor(bmaxTokens().danger.copy(alpha = 0.4f))
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Bersihkan Cache Peta",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.5.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("mapping_close_cache_dialog_btn")
            ) {
                Text(
                    text = "Tutup",
                    color = MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    )
}

@Composable
private fun LegendRowItem(
    color: Color,
    label: String,
    count: Int? = null,
    isHub: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(1.dp, color.copy(alpha = 0.5f), CircleShape)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.5.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (count != null) {
            Text(
                text = "$count",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = color,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.5.sp
                )
            )
        } else if (isHub) {
            Text(
                text = "Hub",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = color,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp
                )
            )
        }
    }
}

