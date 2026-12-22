package com.example.ui.screens.fieldvisit

import com.example.util.TagihanCalculator
import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.BmaxRepository
import com.example.location.OperationalLocationProvider
import com.example.ui.components.*
import com.example.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun FieldVisitScreen(
    customerId: String,
    repository: BmaxRepository,
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    val customer by repository.getCustomerById(customerId).collectAsState(initial = null)
    val coroutineScope = rememberCoroutineScope()

    var selectedStatus by remember { mutableStateOf("DIKUNJUNGI") }
    var notes by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var currentLatitude by remember { mutableStateOf<Double?>(null) }
    var currentLongitude by remember { mutableStateOf<Double?>(null) }
    var currentAccuracy by remember { mutableStateOf<Float?>(null) }
    var gpsMessage by remember { mutableStateOf("Memeriksa lokasi perangkat…") }
    val locationProvider = remember { OperationalLocationProvider(context) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            coroutineScope.launch {
                val location = withTimeoutOrNull(12_000L) { locationProvider.getFreshLocation() }
                if (location != null) {
                    currentLatitude = location.latitude
                    currentLongitude = location.longitude
                    currentAccuracy = location.accuracy
                    gpsMessage = "GPS perangkat terverifikasi"
                } else {
                    gpsMessage = "Lokasi GPS tidak tersedia"
                }
            }
        } else {
            gpsMessage = "Izin lokasi belum diberikan"
        }
    }

    LaunchedEffect(customerId) {
        val fine = androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine || coarse) {
            val location = withTimeoutOrNull(12_000L) { locationProvider.getFreshLocation() }
            if (location != null) {
                currentLatitude = location.latitude
                currentLongitude = location.longitude
                currentAccuracy = location.accuracy
                gpsMessage = "GPS perangkat terverifikasi"
            } else {
                gpsMessage = "Lokasi GPS tidak tersedia"
            }
        } else {
            permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    val statusOptions = listOf(
        "DIKUNJUNGI",
        "PELANGGAN BAYAR",
        "TIDAK DITEMUI",
        "PERLU TINDAK LANJUT",
        "ALAMAT TIDAK SESUAI",
        "DATA TIDAK SESUAI"
    )

    Scaffold(
        topBar = {
            BmaxTopBar(
                title = "Kunjungan Lapangan / Field Visit",
                onBackClick = onBackClick
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        val c = customer
        if (c == null) {
            Box(modifier = Modifier.fillMaxSize().padding(paddingValues), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Customer Info Card
                BmaxGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    backgroundColor = MaterialTheme.colorScheme.surface
                ) {
                    Text(
                        text = "PELANGGAN TUJUAN",
                        style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = c.name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface))
                    Text(text = "ID: ${c.id} • ${c.address}", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant))
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BmaxBadge(
                            text = c.category,
                            // Warna kategori tagihan memakai palette terpusat yang sama dengan
                            // dashboard (hijau muda / kuning / merah), bukan warna status lain.
                            badgeColor = bmaxCategoryColor(c.category),
                            containerColor = bmaxCategoryColor(c.category).copy(alpha = 0.18f)
                        )
                        BmaxBadge(
                            text = "Tagihan: " + TagihanCalculator.formatRupiahTagihan(c.totalTagihan),
                            badgeColor = MaterialTheme.colorScheme.primary,
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    }
                }

                // GPS Location & Check-In Status
                BmaxGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    backgroundColor = MaterialTheme.colorScheme.surface
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(imageVector = Icons.Default.LocationOn, contentDescription = null, tint = bmaxTokens().success, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(text = gpsMessage, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface))
                                Text(text = if (currentLatitude != null && currentLongitude != null) "Lat: ${"%.6f".format(currentLatitude)}, Long: ${"%.6f".format(currentLongitude)}" else "Lokasi perangkat belum diperoleh", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp))
                            }
                        }
                        BmaxBadge(text = currentAccuracy?.let { "Akurasi ${it.toInt()}m" } ?: "GPS belum siap", badgeColor = if (currentAccuracy != null) bmaxTokens().success else MaterialTheme.colorScheme.onSurfaceVariant, containerColor = if (currentAccuracy != null) bmaxTokens().successContainer else MaterialTheme.colorScheme.surfaceVariant)
                    }
                }

                // Visit Status Selector
                BmaxGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    backgroundColor = MaterialTheme.colorScheme.surface
                ) {
                    Text(
                        text = "HASIL KUNJUNGAN",
                        style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    statusOptions.forEach { status ->
                        val isSelected = selectedStatus == status
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                                .border(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                                .clickable { selectedStatus = status }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = { selectedStatus = status },
                                colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary, unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = status,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            )
                        }
                    }
                }

                // Notes Field
                BmaxGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    backgroundColor = MaterialTheme.colorScheme.surface
                ) {
                    Text(
                        text = "CATATAN PETUGAS LAPANGAN",
                        style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        placeholder = { Text("Tuliskan hasil pembicaraan, kondisi fisik kWh meter, atau keterangan lanjutan...", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(100.dp)
                    )
                }

                // Submit Button
                BmaxPrimaryButton(
                    text = if (isSubmitting) "MENYIMPAN KUNJUNGAN..." else "SIMPAN HASIL KUNJUNGAN",
                    enabled = !isSubmitting,
                    onClick = {
                        isSubmitting = true
                        coroutineScope.launch {
                            val lat = currentLatitude
                            val lon = currentLongitude
                            val accuracy = currentAccuracy
                            if (lat == null || lon == null || accuracy == null || accuracy > 100f) {
                                gpsMessage = "GPS belum memenuhi akurasi operasional (≤100m)"
                                Toast.makeText(context, gpsMessage, Toast.LENGTH_SHORT).show()
                                isSubmitting = false
                                return@launch
                            }
                            try {
                                repository.recordVisit(
                                    customer = c,
                                    status = selectedStatus,
                                    notes = if (notes.isBlank()) "Kunjungan rutin petugas biller" else notes,
                                    latitude = lat,
                                    longitude = lon
                                )
                                Toast.makeText(context, "Kunjungan berhasil dicatat!", Toast.LENGTH_SHORT).show()
                                onBackClick()
                            } catch (e: Exception) {
                                Toast.makeText(context, e.message ?: "Kunjungan gagal dicatat", Toast.LENGTH_LONG).show()
                                isSubmitting = false
                            }
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.primary,
                    leadingIcon = Icons.Default.CheckCircle
                )
            }
        }
    }
}
