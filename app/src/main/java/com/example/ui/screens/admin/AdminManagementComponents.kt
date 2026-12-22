package com.example.ui.screens.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun AdminError(text: String) {
    Text(text = text, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp))
}

@Composable
fun AdminRefreshRow(loading: Boolean, onRefresh: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        OutlinedButton(onClick = onRefresh, enabled = !loading) { Text(if (loading) "Memuat..." else "Muat Ulang") }
    }
}
