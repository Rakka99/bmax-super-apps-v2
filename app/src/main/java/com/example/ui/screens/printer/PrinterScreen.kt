package com.example.ui.screens.printer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.ui.components.*
import com.example.ui.theme.*

@Composable
fun PrinterScreen(onBackClick: () -> Unit) {
    val context = LocalContext.current
    var devices by remember { mutableStateOf(BluetoothPrinterManager.pairedDevices(context)) }
    var connectedName by remember { mutableStateOf(BluetoothPrinterManager.connectedName()) }
    var isLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val permissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyArray()
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) {
            devices = BluetoothPrinterManager.pairedDevices(context)
            error = null
        } else {
            error = "Izin Bluetooth diperlukan untuk membaca dan menghubungkan printer."
        }
    }

    fun ensureBluetoothPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            permissions.any { androidx.core.content.ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }) {
            permissionLauncher.launch(permissions)
        } else {
            devices = BluetoothPrinterManager.pairedDevices(context)
        }
    }

    Scaffold(topBar = { BmaxTopBar(title = "Pengaturan Printer Bluetooth", onBackClick = onBackClick) }, containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BmaxGlassCard(Modifier.fillMaxWidth(), borderColor = MaterialTheme.colorScheme.outline, backgroundColor = if (connectedName != null) bmaxTokens().successContainer.copy(alpha=.35f) else MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth()) {
                    Text(connectedName?.let { "Printer terhubung: $it" } ?: "Belum ada printer terhubung", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BmaxOutlinedButton(text = "MUAT PRINTER", onClick = { ensureBluetoothPermission() }, leadingIcon = Icons.Default.Bluetooth)
                        if (connectedName != null) {
                            BmaxOutlinedButton(text = "PUTUSKAN", onClick = {
                                scope.launch {
                                    BluetoothPrinterManager.disconnect(context)
                                    connectedName = null
                                }
                            }, leadingIcon = Icons.Default.LinkOff)
                        }
                    }
                    if (connectedName != null) {
                        Spacer(Modifier.height(8.dp))
                        BmaxOutlinedButton(text = "TEST CETAK STRUK", onClick = {
                            scope.launch {
                                isLoading = true
                                val result = BluetoothPrinterManager.printText(context, "BMAX SUPER APPS\nTEST CETAK STRUK\n${connectedName ?: "Printer"}")
                                isLoading = false
                                result.fold({ Toast.makeText(context, "Test print berhasil.", Toast.LENGTH_SHORT).show() }, { error = "Test print gagal. Pastikan printer terhubung." })
                            }
                        }, leadingIcon = Icons.Default.Print)
                    }
                }
            }

            var paperWidth by remember { mutableStateOf(BluetoothPrinterManager.getPaperWidth(context)) }

            Text("UKURAN KERTAS", style = MaterialTheme.typography.labelMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = paperWidth == 58, onClick = { paperWidth = 58; BluetoothPrinterManager.setPaperWidth(context, 58) })
                    Text("58mm")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = paperWidth == 80, onClick = { paperWidth = 80; BluetoothPrinterManager.setPaperWidth(context, 80) })
                    Text("80mm")
                }
            }
            Spacer(Modifier.height(8.dp))

            Text("PERANGKAT BLUETOOTH TERPASANG", style = MaterialTheme.typography.labelMedium)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(devices) { device ->
                    BmaxGlassCard(Modifier.fillMaxWidth(), borderColor = MaterialTheme.colorScheme.outline, backgroundColor = MaterialTheme.colorScheme.surface, onClick = {
                        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                        if (needsPermission) {
                            permissionLauncher.launch(permissions)
                        } else {
                                scope.launch {
                                    isLoading = true
                                    error = null
                                    val result = BluetoothPrinterManager.connect(context, device)
                                    isLoading = false
                                    result.fold({ connectedName = BluetoothPrinterManager.connectedName() }, { error = "Gagal menghubungkan printer." })
                                }
                        }
                    }) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column { Text(device.name ?: "Bluetooth Printer"); Text(device.address, style = MaterialTheme.typography.bodySmall) }
                            Icon(if (connectedName == device.name) Icons.Default.CheckCircle else Icons.Default.Bluetooth, contentDescription = null)
                        }
                    }
                }
                if (devices.isEmpty()) { item { Text("Belum ada printer Bluetooth yang dipasangkan di Pengaturan Bluetooth Android.") } }
            }
            BmaxPrimaryButton(text = if (isLoading) "MEMPROSES..." else "PINDAI / MUAT PERANGKAT", onClick = { ensureBluetoothPermission() }, containerColor = MaterialTheme.colorScheme.primary, leadingIcon = Icons.Default.BluetoothSearching)
            OutlinedButton(onClick = onBackClick, Modifier.fillMaxWidth()) { Text("Kembali") }
        }
    }
}
