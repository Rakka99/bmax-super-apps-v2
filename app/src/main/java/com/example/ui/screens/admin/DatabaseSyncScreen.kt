package com.example.ui.screens.admin

import androidx.compose.foundation.background

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.BmaxRepository
import kotlinx.coroutines.launch
import com.example.ui.theme.bmaxPageBackgroundBrush
import com.example.ui.theme.bmaxTokens

@Composable
fun DatabaseSyncScreen(
    repository: BmaxRepository,
    onBack: () -> Unit
) {
    var isSyncing by remember { mutableStateOf(false) }
    var syncResult by remember { mutableStateOf<String?>(null) }
    val coroutineScope = rememberCoroutineScope()

    Column(modifier = Modifier.fillMaxSize().background(bmaxPageBackgroundBrush()).padding(16.dp)) {
        Text("Database Sync", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(16.dp))
        
        Text("Gunakan fitur ini untuk sinkronisasi data dari sumber eksternal ke Supabase secara aman.")
        Spacer(modifier = Modifier.height(24.dp))
        
        Button(
            onClick = {
                isSyncing = true
                coroutineScope.launch {
                    try {
                        val result = repository.adminRefreshMasterCustomers()
                        syncResult = if (result.isSuccess) {
                            val r = result.getOrNull()
                            if (r != null) {
                                "Sync Berhasil: total=${r.total}, inserted=${r.inserted}, updated=${r.updated}, failed=${r.failed}"
                            } else {
                                "Sync Berhasil: tidak ada ringkasan dari server."
                            }
                        } else {
                            val ex = result.exceptionOrNull()
                            if (ex is kotlinx.serialization.SerializationException) {
                                "Format data sinkronisasi tidak valid."
                            } else {
                                "Sinkronisasi gagal. Silakan periksa data sumber dan koneksi server."
                            }
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (e is kotlinx.serialization.SerializationException) {
                            syncResult = "Format data sinkronisasi tidak valid."
                        } else {
                            syncResult = "Sinkronisasi gagal. Silakan periksa data sumber dan koneksi server."
                        }
                    } finally {
                        isSyncing = false
                    }
                }
            },
            enabled = !isSyncing,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(8.dp)
        ) {
            Icon(Icons.Default.Sync, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Sync Customer")
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (isSyncing) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
        }

        syncResult?.let {
            Spacer(modifier = Modifier.height(16.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = if (it.contains("Berhasil")) bmaxTokens().successContainer else bmaxTokens().dangerContainer,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = it,
                    modifier = Modifier.padding(16.dp),
                    color = if (it.contains("Berhasil")) bmaxTokens().onSuccessContainer else bmaxTokens().onDangerContainer
                )
            }
        }
        
        Spacer(modifier = Modifier.weight(1f))
        
        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Kembali")
        }
    }
}

private fun Throwable.userSafeMessage(): String =
    message?.takeIf { it.isNotBlank() } ?: this::class.simpleName.orEmpty().ifBlank { "Terjadi kesalahan" }
