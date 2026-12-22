package com.example.ui.screens.pdil

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.entity.CustomerEntity
import com.example.data.repository.BmaxRepository
import com.example.ui.components.BmaxGlassCard
import com.example.ui.components.BmaxTopBar
import com.example.ui.components.FilterChip
import com.example.ui.components.FilterDropdownField
import com.example.ui.navigation.BmaxScreen
import com.example.ui.theme.bmaxTokens
import kotlinx.coroutines.launch

/**
 * Menu PDIL tingkat scope: memilih RBM (SAAKKGA–SAAKKGE, sesuai izin sesi) lalu pelanggan
 * di dalamnya untuk membuka form pemutakhiran data per pelanggan. Semua data diambil dari
 * cache scope yang sudah ada ([BmaxRepository.scopedCustomers]) — tanpa query/permission
 * baru; RBM di luar izin sesi tidak akan pernah muncul di daftar (RLS tetap berlaku).
 */
@Composable
fun PdilMenuScreen(
    repository: BmaxRepository,
    onBackClick: () -> Unit,
    onOpenPdil: (String) -> Unit
) {
    val tokens = bmaxTokens()
    val customers by repository.scopedCustomers.collectAsState(initial = emptyList())
    val scopeRbms by repository.scopeRbmCodes.collectAsState(initial = emptyList())

    // RBM tersedia = irisan kode izin sesi (backend) dengan RBM yang benar-benar ada di cache.
    // Cache kosong/izin belum terbaca: tampilkan apa adanya, jangan pernah menebak RBM.
    val rbmOptions = remember(scopeRbms, customers) {
        val inCache = customers.mapNotNull { it.rbm?.trim()?.uppercase() }.toSet()
        val ordered = scopeRbms.filter { it.isBlank() || inCache.isEmpty() || it.uppercase() in inCache }
        val fromCache = inCache.sorted()
        (ordered.ifEmpty { fromCache }).distinct()
    }

    var selectedRbm by remember { mutableStateOf("Semua RBM") }
    var query by remember { mutableStateOf("") }

    val filtered = remember(customers, selectedRbm, query) {
        val q = query.trim()
        customers.asSequence()
            .filter { c -> selectedRbm == "Semua RBM" || c.rbm?.trim()?.uppercase() == selectedRbm }
            .filter { c -> q.isEmpty() || c.id.contains(q, true) || c.name.contains(q, true) || c.address.contains(q, true) }
            .sortedBy { it.name }
            .toList()
    }
    val perRbmCount = remember(customers, rbmOptions) {
        rbmOptions.associateWith { code -> customers.count { it.rbm?.trim()?.uppercase() == code } }
    }

    Scaffold(
        topBar = { BmaxTopBar(title = "Inspeksi PDIL", onBackClick = onBackClick) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Spacer(modifier = Modifier.height(4.dp))

            // ---- Filter utama: RBM (SAAKKGA - SAAKKGE sesuai izin) ----
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterDropdownField(
                    label = "Semua RBM",
                    options = listOf("Semua RBM") + rbmOptions,
                    selected = selectedRbm,
                    onSelect = { selectedRbm = it },
                    modifier = Modifier.weight(1f),
                    testTag = "pdil_menu_rbm"
                )
                Text(
                    text = "${filtered.size} pelanggan",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }

            // ---- Chips ringkas jumlah pelanggan per RBM ----
            if (rbmOptions.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rbmOptions.forEach { code ->
                        FilterChip(
                            label = "$code (${perRbmCount[code] ?: 0})",
                            selected = selectedRbm == code,
                            onClick = { selectedRbm = code },
                            testTag = "pdil_rbm_$code"
                        )
                    }
                }
            }

            // ---- Pencarian pelanggan di dalam RBM terpilih ----
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Cari ID / Nama / Alamat…") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Bersihkan pencarian")
                        }
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                    focusedContainerColor = tokens.surfaceVariant,
                    unfocusedContainerColor = tokens.surfaceVariant,
                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                ),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            )

            // ---- Daftar pelanggan -> buka form PDIL per pelanggan ----
            if (filtered.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Tidak ada pelanggan pada RBM ini.",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)
                ) {
                    items(filtered, key = { it.id }) { c ->
                        PdilCustomerRow(customer = c, onClick = { onOpenPdil(c.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun PdilCustomerRow(customer: CustomerEntity, onClick: () -> Unit) {
    BmaxGlassCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = customer.name,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                )
                Text(
                    text = "ID: ${customer.id}" + (customer.rbm?.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "Buka PDIL ${customer.name}",
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}
