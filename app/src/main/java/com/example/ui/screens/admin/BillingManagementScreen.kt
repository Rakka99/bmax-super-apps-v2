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
import com.example.data.repository.AdminBillingDto
import com.example.data.repository.BmaxRepository
import kotlinx.coroutines.launch
import com.example.ui.theme.bmaxPageBackgroundBrush

@Composable
fun BillingManagementScreen(repository: BmaxRepository, onBack: () -> Unit) {
    val scope=rememberCoroutineScope();var search by remember{mutableStateOf("")};var period by remember{mutableStateOf("")};var rows by remember{mutableStateOf<List<AdminBillingDto>>(emptyList())};var loading by remember{mutableStateOf(false)};var error by remember{mutableStateOf<String?>(null)}
    fun load(){scope.launch{loading=true;error=null;repository.fetchAdminBillings(search,period).fold({rows=it},{error="Gagal memuat tagihan."});loading=false}}
    LaunchedEffect(Unit){load()}
    Column(Modifier.fillMaxSize().background(bmaxPageBackgroundBrush()).padding(16.dp)){Text("Billing Management",fontSize=24.sp);Spacer(Modifier.height(12.dp));Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedTextField(search,{search=it},Modifier.weight(1f),singleLine=true,label={Text("Cari IDPEL / nama / status")});OutlinedTextField(period,{period=it},Modifier.weight(0.7f),singleLine=true,label={Text("Periode")})};Spacer(Modifier.height(8.dp));AdminRefreshRow(loading){load()};error?.let{AdminError(it)};Spacer(Modifier.height(8.dp));LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){items(rows){b->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){Text("${b.id_pelanggan} • ${b.nama}",style=MaterialTheme.typography.titleMedium);Text("Periode: ${b.period} • Jatuh tempo: ${b.due_date ?: "-"}");Text("Tagihan: Rp ${"%,.0f".format(java.util.Locale.US,b.total_amount)}");Text("Status: ${b.status} • Kategori: ${b.category}");Text("Biller: ${b.biller_id ?: "-"} • ULP: ${b.ulp_id ?: "-"} • RBM: ${b.rbm_code ?: "-"}")}}}};OutlinedButton(onClick=onBack,Modifier.fillMaxWidth()){Text("Kembali")}}
}
