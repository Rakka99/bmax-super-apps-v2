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
import com.example.data.repository.AdminSystemConfigDto
import com.example.data.repository.BmaxRepository
import kotlinx.coroutines.launch
import com.example.ui.theme.bmaxPageBackgroundBrush

@Composable
fun SystemConfigurationScreen(repository: BmaxRepository, onBack: () -> Unit) {
    val scope=rememberCoroutineScope(); var rows by remember{mutableStateOf<List<AdminSystemConfigDto>>(emptyList())}; var loading by remember{mutableStateOf(false)}; var error by remember{mutableStateOf<String?>(null)}
    fun load(){scope.launch{loading=true;error=null;repository.fetchAdminSystemConfiguration().fold({rows=it},{error="Gagal memuat konfigurasi sistem."});loading=false}}
    LaunchedEffect(Unit){load()}
    Column(Modifier.fillMaxSize().background(bmaxPageBackgroundBrush()).padding(16.dp)){Text("System Configuration",fontSize=24.sp);Spacer(Modifier.height(12.dp));AdminRefreshRow(loading){load()};error?.let{AdminError(it)};Spacer(Modifier.height(8.dp));LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){items(rows){c->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){Text(c.config_key,style=MaterialTheme.typography.titleMedium);Text(c.description ?: "");Text(c.config_value.toString());Text(if(c.is_active)"Aktif" else "Nonaktif",color=if(c.is_active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)}}};if(rows.isEmpty()&&!loading){item{Text("Belum ada konfigurasi sistem aktif.")}}};OutlinedButton(onClick=onBack,Modifier.fillMaxWidth()){Text("Kembali")}}
}
