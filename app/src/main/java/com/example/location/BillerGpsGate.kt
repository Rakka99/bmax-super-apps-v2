package com.example.location

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.service.BillerLocationService
import com.example.ui.theme.bmaxPageBackgroundBrush
import kotlinx.coroutines.delay

/**
 * Gate GPS untuk role BILLER.
 *
 * Dipasang di root navigasi sebagai overlay, sehingga seluruh layar biller
 * (termasuk detail pelanggan dan preview invoice) terkunci saat syarat GPS tidak
 * terpenuhi. ADMIN/SUPERVISOR tidak terkena gate.
 *
 * Syarat (keputusan produk):
 *   1. Izin lokasi presisi diberikan.
 *   2. Izin lokasi latar belakang "Allow all the time" diberikan.
 *   3. GPS/lokasi sistem perangkat aktif.
 *
 * Gate tidak menunggu GPS fix — biller di dalam gedung tetap bisa masuk selama
 * GPS sistem aktif. Service latar belakang yang mengirim posisi.
 */
@Composable
fun BillerGpsGate(enabled: Boolean) {
    val context = LocalContext.current

    if (!enabled) return

    var block by remember { mutableStateOf(BillerGpsState.blockReason(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                block = BillerGpsState.blockReason(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(block) {
        if (block == null) {
            runCatching { BillerLocationService.start(context) }
        } else {
            runCatching { BillerLocationService.stop(context) }
            while (true) {
                delay(2_000L)
                block = BillerGpsState.blockReason(context)
            }
        }
    }

    if (block == null) return

    BackHandler(enabled = true) { /* back tidak boleh menembus gate */ }

    GpsBlockedScreen(
        block = block!!,
        onRetry = { block = BillerGpsState.blockReason(context) }
    )
}

@Composable
private fun GpsBlockedScreen(block: BillerGpsBlock, onRetry: () -> Unit) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { onRetry() }
    val backgroundLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { onRetry() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bmaxPageBackgroundBrush())
            .zIndex(10f)
            .systemBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                tonalElevation = 2.dp,
                shadowElevation = 6.dp
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Filled.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "GPS wajib aktif",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = descriptionFor(block),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(20.dp))

                    Button(
                        onClick = {
                            when (block) {
                                BillerGpsBlock.PERMISSION -> permissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                                BillerGpsBlock.BACKGROUND -> {
                                    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
                                        backgroundLauncher.launch(
                                            Manifest.permission.ACCESS_BACKGROUND_LOCATION
                                        )
                                    } else {
                                        openAppSettings(context)
                                    }
                                }
                                BillerGpsBlock.LOCATION_OFF -> openLocationSettings(context)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(primaryLabelFor(block))
                    }

                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onRetry,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Coba lagi")
                    }
                    TextButton(onClick = { openAppSettings(context) }) {
                        Text("Buka pengaturan aplikasi")
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                text = "Aplikasi tidak dapat digunakan sampai GPS aktif.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

private fun descriptionFor(block: BillerGpsBlock): String = when (block) {
    BillerGpsBlock.PERMISSION ->
        "Aplikasi Biller hanya dapat dibuka setelah izin lokasi diberikan. Pilih " +
            "“Saat digunakan” atau “Izinkan sepanjang waktu”, lalu aktifkan lokasi presisi."
    BillerGpsBlock.BACKGROUND ->
        "Pilih “Izinkan sepanjang waktu” pada izin Lokasi aplikasi ini. Tanpa izin " +
            "tersebut, posisi biller tidak dapat dipantau saat aplikasi di latar belakang."
    BillerGpsBlock.LOCATION_OFF ->
        "Lokasi perangkat sedang mati. Aktifkan GPS/Lokasi pada pengaturan perangkat " +
            "untuk melanjutkan."
}

private fun primaryLabelFor(block: BillerGpsBlock): String = when (block) {
    BillerGpsBlock.PERMISSION -> "Beri izin lokasi"
    BillerGpsBlock.BACKGROUND -> "Buka pengaturan izin"
    BillerGpsBlock.LOCATION_OFF -> "Aktifkan lokasi"
}

private fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

private fun openLocationSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
