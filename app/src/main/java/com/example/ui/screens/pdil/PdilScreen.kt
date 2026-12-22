package com.example.ui.screens.pdil

import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.data.repository.BmaxRepository
import com.example.location.OperationalLocationProvider
import com.example.ui.components.BmaxGlassCard
import com.example.ui.components.BmaxPrimaryButton
import com.example.ui.components.BmaxTopBar
import com.example.ui.screens.form.PdilTextField
import com.example.ui.theme.bmaxTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
fun PdilScreen(
    customerId: String,
    repository: BmaxRepository,
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    val customer by repository.getCustomerById(customerId).collectAsState(initial = null)
    val coroutineScope = rememberCoroutineScope()
    val tokens = bmaxTokens()

    // LANGKAH PELANGGAN: kartu berikutnya memakai peta steps (kunci serverId).
    val stepsByServerId by repository.customerSteps.collectAsState()
    LaunchedEffect(Unit) {
        runCatching { repository.reloadCustomerSteps() }
    }

    // Total pelanggan RBM = batas langkah. Sumber utama: head-count database per rbm_code
    // (bukan cache halaman pertama). Cache lokal dipakai sebagai tampilan sementara.
    val scopedCustomers by repository.scopedCustomers.collectAsState(initial = emptyList())
    val customerRbm = customer?.rbm?.trim().orEmpty()
    val localRbmTotal = remember(scopedCustomers, customerRbm) {
        if (customerRbm.isBlank()) 0
        else scopedCustomers.count { it.rbm?.trim().equals(customerRbm, ignoreCase = true) }
    }
    var rbmCustomerTotal by remember(customerRbm) { mutableStateOf(0L) }
    LaunchedEffect(customerRbm) {
        rbmCustomerTotal = if (customerRbm.isBlank()) 0L
        else repository.customerCountForRbm(customerRbm)
    }
    val effectiveRbmTotal = when {
        rbmCustomerTotal > 0L -> rbmCustomerTotal
        localRbmTotal > 0 -> localRbmTotal.toLong()
        else -> 0L
    }
    // 999999 hanya pagar sementara bila hitungan RBM belum/gagal termuat — bukan batas 99.
    val maxLangkah = if (effectiveRbmTotal > 0L) effectiveRbmTotal else 999999L

    var address by remember { mutableStateOf("") }
    var meterNumber by remember { mutableStateOf("") }
    var tariff by remember { mutableStateOf("") }
    var power by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }

    // Perbarui GPS: lokasi baru yang diambil di layar ini (null = pakai lokasi tersimpan).
    var capturedLat by remember { mutableStateOf<Double?>(null) }
    var capturedLng by remember { mutableStateOf<Double?>(null) }
    var locating by remember { mutableStateOf(false) }
    var locationError by remember { mutableStateOf<String?>(null) }
    val locationProvider = remember { OperationalLocationProvider(context) }

    // Perbarui Foto Rumah: uri foto baru (null = pakai foto tersimpan).
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(customer) {
        customer?.let { c ->
            if (address.isEmpty()) {
                address = c.address
                meterNumber = c.meterNumber
                tariff = c.tariff
                power = c.power
            }
        }
    }

    // --- Kamera: pola runtime yang sudah ada di aplikasi ---
    // CAMERA adalah izin install-time (sudah di manifest) sehingga TakePicture bisa langsung
    // diluncurkan tanpa dialog runtime — konsisten dengan pemakaian kamera lain di app.
    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        val uri = pendingCameraUri
        if (ok && uri != null) photoUri = uri
        pendingCameraUri = null
    }

    fun onCapturePhoto() {
        val dir = File(context.filesDir, "pdil_photos").apply { mkdirs() }
        val file = File(dir, "house_${customerId}_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        pendingCameraUri = uri
        cameraLauncher.launch(uri) // CAMERA permission sudah diberikan pemilik app (manifest)
    }

    LaunchedEffect(locating) {
        if (!locating) return@LaunchedEffect
        val location = runCatching { locationProvider.getFreshLocation() }.getOrNull()
        if (location != null) {
            capturedLat = location.latitude
            capturedLng = location.longitude
        } else {
            locationError = "Lokasi tidak terbaca — coba lagi di luar ruangan"
        }
        locating = false
    }

    Scaffold(
        topBar = {
            BmaxTopBar(
                title = "PDIL / Pemutakhiran Data",
                onBackClick = onBackClick
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        if (customer == null) {
            Box(modifier = Modifier.fillMaxSize().padding(paddingValues), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        } else {
            val c = customer ?: return@Scaffold
            val effLat = capturedLat ?: c.latitude.takeIf { it != 0.0 }
            val effLng = capturedLng ?: c.longitude.takeIf { it != 0.0 }
            val effPhoto = photoUri ?: c.housePhotoPath?.let { runCatching { Uri.parse(it) }.getOrNull() }

            // Dekode foto lokal di IO thread (tanpa library image loader baru).
            val photoBitmap by produceState<Bitmap?>(initialValue = null, key1 = effPhoto) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        effPhoto?.let { context.contentResolver.openInputStream(it)?.use { s -> BitmapFactory.decodeStream(s) } }
                    }.getOrNull()
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header Info
                BmaxGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    backgroundColor = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(text = "DATA PELANGGAN", style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold))
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = c.name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer))
                    Text(text = "ID Pelanggan: ${c.id}", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold))
                    if (!c.rbm.isNullOrBlank()) {
                        Text(text = "RBM: ${c.rbm}", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold))
                    }
                }

                // ================= LANGKAH PELANGGAN (edit langkah) =================
                // User menentukan posisi langkah tiap pelanggan di sini; nilainya dipakai
                // sebagai acuan filter di halaman Info Pelanggan dan Tagihan sehingga tampilan
                // sesuai langkah yang ditetapkan. Disimpan ke tabel customer_steps via RPC
                // set_customer_langkah (PERMANEN di database, bukan simpanan lokal).
                val savedLangkah = c.serverId?.trim()?.takeIf { it.isNotBlank() }?.let { serverId ->
                    stepsByServerId[serverId]
                }
                var langkahInput by remember(c.id) {
                    mutableStateOf(savedLangkah?.toString() ?: "")
                }
                var savingLangkah by remember { mutableStateOf(false) }
                BmaxGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    backgroundColor = MaterialTheme.colorScheme.surface
                ) {
                    Text(text = "LANGKAH PELANGGAN", style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold))
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = when {
                            customerRbm.isBlank() ->
                                "RBM pelanggan belum terisi. Ketik posisi langkah 1-$maxLangkah, lalu simpan."
                            effectiveRbmTotal > 0L ->
                                "Total pelanggan RBM $customerRbm: $effectiveRbmTotal. Ketik posisi langkah 1-$maxLangkah, lalu simpan."
                            else ->
                                "Menghitung total pelanggan RBM $customerRbm... Ketik posisi langkah 1-$maxLangkah, lalu simpan."
                        },
                        style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PdilTextField(
                            value = langkahInput,
                            // 6 digit = pagar keras server (999999); batas RBM divalidasi saat simpan.
                            onValueChange = { v -> langkahInput = v.filter { it.isDigit() }.take(6) },
                            label = "Langkah 1-$maxLangkah",
                            modifier = Modifier.width(150.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Button(
                            onClick = {
                                val value = langkahInput.toIntOrNull() ?: 0
                                if (value < 1 || value.toLong() > maxLangkah) {
                                    val rbmInfo = if (customerRbm.isNotBlank()) " (RBM $customerRbm)" else ""
                                    Toast.makeText(
                                        context,
                                        "Langkah harus 1-$maxLangkah$rbmInfo",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    return@Button
                                }
                                savingLangkah = true
                                coroutineScope.launch {
                                    val result = runCatching { repository.setCustomerStep(c, value) }
                                    savingLangkah = false
                                    result.fold(
                                        onSuccess = {
                                            Toast.makeText(context, "Langkah $value disimpan", Toast.LENGTH_SHORT).show()
                                            onBackClick()
                                        },
                                        onFailure = { e ->
                                            Toast.makeText(context, e.message ?: "Gagal menyimpan langkah", Toast.LENGTH_LONG).show()
                                        }
                                    )
                                }
                            },
                            enabled = !savingLangkah,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (savingLangkah) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(imageVector = Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = "SIMPAN LANGKAH", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (savedLangkah != null) "Tersimpan bersama pelanggan ini: Langkah $savedLangkah" else "Belum ada langkah untuk pelanggan ini",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = if (savedLangkah != null) bmaxTokens().success else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (savedLangkah != null) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 11.sp
                        )
                    )
                }

                // ================= PERBARUI GPS =================
                BmaxGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    backgroundColor = MaterialTheme.colorScheme.surface
                ) {
                    Text(text = "PERBARUI GPS", style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold))
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            val coordText = when {
                                capturedLat != null && capturedLng != null ->
                                    "Lokasi baru: " + String.format(Locale.US, "%.6f, %.6f", capturedLat, capturedLng)
                                effLat != null && effLng != null ->
                                    "Tersimpan: " + String.format(Locale.US, "%.6f, %.6f", effLat, effLng)
                                else -> "Belum ada koordinat"
                            }
                            Text(
                                text = coordText,
                                style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface)
                            )
                            if (locationError != null) {
                                Text(
                                    text = locationError ?: "",
                                    style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                locationError = null
                                locating = true
                            },
                            enabled = !locating,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (locating) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(imageVector = Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = if (capturedLat != null) "GANTI" else "PERBARUI", fontSize = 12.sp)
                        }
                    }
                }

                // ================= PERBARUI FOTO RUMAH =================
                BmaxGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    backgroundColor = MaterialTheme.colorScheme.surface
                ) {
                    Text(text = "PERBARUI FOTO RUMAH", style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold))
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (photoBitmap != null) {
                            Image(
                                bitmap = photoBitmap!!.asImageBitmap(),
                                contentDescription = "Foto rumah ${c.name}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(tokens.surfaceVariant)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(tokens.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Home,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (photoUri != null) "Foto baru siap dikirim" else "Foto membantu verifikasi alamat oleh Supervisor",
                                style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = { onCapturePhoto() },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.primary
                                )
                            ) {
                                Icon(imageVector = Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = if (effPhoto == null) "AMBIL FOTO" else "GANTI FOTO", fontSize = 12.sp)
                            }
                        }
                    }
                }

                // Form Fields
                BmaxGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    backgroundColor = MaterialTheme.colorScheme.surface
                ) {
                    Text(text = "PEMUTAKHIRAN DATA FISIK", style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold))
                    Spacer(modifier = Modifier.height(12.dp))
                    PdilTextField(value = address, onValueChange = { address = it }, label = "Alamat Terbaru", modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(10.dp))
                    PdilTextField(value = meterNumber, onValueChange = { meterNumber = it }, label = "Nomor Seri kWh Meter", modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PdilTextField(value = tariff, onValueChange = { tariff = it }, label = "Tarif", modifier = Modifier.weight(1f))
                        PdilTextField(value = power, onValueChange = { power = it }, label = "Daya", modifier = Modifier.weight(1f))
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    PdilTextField(value = notes, onValueChange = { notes = it }, label = "Keterangan Pemutakhiran", modifier = Modifier.fillMaxWidth().height(90.dp), minLines = 3)
                }

                // Workflow status info
                BmaxGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    backgroundColor = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Pengajuan PDIL (termasuk GPS & foto) dikirim ke Supervisor untuk approval.",
                            style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSecondaryContainer, fontSize = 11.sp)
                        )
                    }
                }

                // Submit Button
                BmaxPrimaryButton(
                    text = if (isSubmitting) "MENGIRIM PDIL..." else "KIRIM PENGAJUAN PDIL",
                    enabled = !isSubmitting,
                    onClick = {
                        isSubmitting = true
                        coroutineScope.launch {
                            runCatching {
                                repository.submitPdil(
                                    customer = c,
                                    newAddress = address,
                                    newMeterNumber = meterNumber,
                                    newTariff = tariff,
                                    newPower = power,
                                    notes = buildString {
                                        append(if (notes.isBlank()) "Pemutakhiran data lapangan" else notes)
                                        if (capturedLat != null && capturedLng != null) {
                                            append(" [GPS: " + String.format(Locale.US, "%.6f, %.6f", capturedLat, capturedLng) + "]")
                                        }
                                        if (photoUri != null) append(" [Foto rumah diperbarui]")
                                    },
                                    latitude = capturedLat,
                                    longitude = capturedLng
                                )
                                photoUri?.let { uri ->
                                    runCatching { repository.updateHousePhotoPath(c.id, uri.toString()) }
                                }
                            }.onFailure { e ->
                                Toast.makeText(context, e.message ?: "Gagal mengirim PDIL", Toast.LENGTH_LONG).show()
                                isSubmitting = false
                                return@launch
                            }
                            Toast.makeText(context, "PDIL berhasil diajukan ke Supervisor!", Toast.LENGTH_SHORT).show()
                            onBackClick()
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.primary,
                    leadingIcon = Icons.Default.Send
                )
            }
        }
    }
}
