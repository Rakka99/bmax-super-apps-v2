package com.example.ui.screens.admin

import androidx.compose.foundation.background

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.AdminBillerDto
import com.example.data.repository.BmaxRepository
import kotlinx.coroutines.launch
import com.example.ui.theme.bmaxPageBackgroundBrush

@Composable
fun BillerManagementScreen(repository: BmaxRepository, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<AdminBillerDto>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun load() {
        scope.launch {
            loading = true; error = null
            repository.fetchAdminBillers(search).fold(
                onSuccess = { rows = it },
                onFailure = { error = "Gagal memuat biller." }
            )
            loading = false
        }
    }
    LaunchedEffect(Unit) { load() }
    Column(Modifier.fillMaxSize().background(bmaxPageBackgroundBrush()).padding(16.dp)) {
        Text("Biller Management", fontSize = 24.sp, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(search, { search = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Cari biller") })
        Spacer(Modifier.height(8.dp)); AdminRefreshRow(loading) { load() }
        error?.let { AdminError(it) }; message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(rows) { b ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(b.full_name ?: b.username ?: b.biller_code.orEmpty(), style = MaterialTheme.typography.titleMedium)
                        // Tampilan bersih: identitas operasional (kode + username) — tanpa UUID profil.
                        Text("Kode: ${b.biller_code ?: "-"}  •  Username: ${b.username ?: "-"}")
                        Text("ULP: ${b.ulp_id ?: "-"}  •  Role: ${b.role}")
                        Text("Status Profile: ${if (b.profile_active) "Aktif" else "Nonaktif"}  •  Status Biller: ${if (b.biller_active) "Aktif" else "Nonaktif"}")
                    }
                }
            }
        }
        OutlinedButton(onClick = onBack, Modifier.fillMaxWidth()) { Text("Kembali") }
    }
}
