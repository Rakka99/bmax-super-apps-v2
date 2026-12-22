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
import com.example.data.repository.AdminCustomerDto
import com.example.data.repository.BmaxRepository
import kotlinx.coroutines.launch
import com.example.ui.theme.bmaxPageBackgroundBrush

@Composable
fun CustomerManagementScreen(repository: BmaxRepository, onBack: () -> Unit) {
    val scope=rememberCoroutineScope(); var search by remember{mutableStateOf("")}; var rows by remember{mutableStateOf<List<AdminCustomerDto>>(emptyList())}; var loading by remember{mutableStateOf(false)}; var error by remember{mutableStateOf<String?>(null)}
    fun load(){scope.launch{loading=true;error=null;repository.fetchAdminCustomers(search).fold({rows=it},{error="Gagal memuat pelanggan."});loading=false}}
    LaunchedEffect(Unit){load()}
    Column(Modifier.fillMaxSize().background(bmaxPageBackgroundBrush()).padding(16.dp)){ Text("Customer Management",fontSize=24.sp);Spacer(Modifier.height(12.dp));OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("Cari IDPEL / nama / biller / ULP / RBM")});Spacer(Modifier.height(8.dp));AdminRefreshRow(loading){load()};error?.let{AdminError(it)};Spacer(Modifier.height(8.dp));LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){items(rows){c->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){Text(c.nama,style=MaterialTheme.typography.titleMedium);Text("IDPEL: ${c.id_pelanggan}");Text(c.alamat.ifBlank{"Alamat belum tersedia"});Text("Tarif: ${c.tarif.ifBlank{"-"}} • Daya: ${c.daya} VA");Text("Biller: ${c.biller_id ?: "-"} • ULP: ${c.ulp_id ?: "-"} • RBM: ${c.rbm_code ?: "-"}");Text("Status: ${c.status}")}}}};OutlinedButton(onClick=onBack,Modifier.fillMaxWidth()){Text("Kembali")}}
}
