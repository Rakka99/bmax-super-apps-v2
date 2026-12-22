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
import com.example.data.repository.AdminUserDto
import com.example.data.repository.BmaxRepository
import com.example.data.repository.UserRole
import com.example.util.admin.AdminUserActionPolicy
import com.example.util.admin.AdminUserAudit
import com.example.util.admin.UserRoleEnum
import kotlinx.coroutines.launch
import com.example.ui.theme.bmaxPageBackgroundBrush

@Composable
fun UserManagementScreen(repository: BmaxRepository, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val session by repository.currentUser.collectAsState()
    val actorRole = session.role.toAdminRole()
    val actorName = session.name.ifBlank { session.id.ifBlank { "admin" } }
    val canManage = AdminUserActionPolicy.canManageUsers(actorRole)

    var search by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<AdminUserDto>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingActiveChange by remember { mutableStateOf<Pair<AdminUserDto, Boolean>?>(null) }
    var actionInProgressId by remember { mutableStateOf<String?>(null) }

    fun load() {
        scope.launch {
            loading = true
            error = null
            repository.fetchAdminUsers(search).fold(
                onSuccess = { rows = it },
                onFailure = { error = "Gagal memuat pengguna." }
            )
            loading = false
        }
    }

    fun requestActiveChange(target: AdminUserDto, active: Boolean) {
        if (actionInProgressId != null) return
        val allowed = AdminUserActionPolicy.maySetActive(
            actorRole, session.id, target.id, target.role
        )
        if (!allowed) {
            val reason = AdminUserActionPolicy.denialReason(actorRole, session.id, target.id, target.role)
            AdminUserAudit.activeChange(
                actor = actorName,
                role = actorRole,
                targetLabel = AdminUserAudit.targetLabel(target.username, target.id),
                active = active,
                success = false,
                reason = reason
            )
            message = null
            error = reason
            return
        }
        error = null
        message = null
        pendingActiveChange = target to active
    }

    LaunchedEffect(Unit) { load() }

    Column(Modifier.fillMaxSize().background(bmaxPageBackgroundBrush()).padding(16.dp)) {
        Text("User Management", fontSize = 24.sp, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Cari user") }
        )
        Spacer(Modifier.height(8.dp))
        AdminRefreshRow(loading) { load() }
        error?.let { AdminError(it) }
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (!canManage) {
            Text(
                "Role Anda tidak berwenang mengelola akun (hanya lihat). Tombol aksi disembunyikan " +
                    "dan backend tetap menolak permintaan tanpa izin.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(rows) { u ->
                Card(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(u.full_name ?: "-", style = MaterialTheme.typography.titleMedium)
                            Text(u.email ?: "-")
                            // Tampilan bersih: identitas operasional (username) — tanpa UUID profil.
                            Text("Role: ${u.role} • Biller: ${u.biller_id ?: "-"}")
                            Text("ULP: ${u.ulp_id ?: "-"} • Status: ${if (u.active) "Aktif" else "Nonaktif"}")
                        }
                        if (canManage) {
                            Switch(
                                checked = u.active,
                                enabled = actionInProgressId == null,
                                onCheckedChange = { newValue -> requestActiveChange(u, newValue) }
                            )
                        }
                    }
                }
            }
            if (rows.isEmpty() && !loading) {
                item { Text("Tidak ada pengguna yang ditemukan.") }
            }
        }
        OutlinedButton(onClick = onBack, Modifier.fillMaxWidth()) { Text("Kembali") }
    }

    pendingActiveChange?.let { (target, activate) ->
        AlertDialog(
            onDismissRequest = {
                if (actionInProgressId == null) pendingActiveChange = null
            },
            title = {
                Text(
                    if (activate) "Aktifkan akun" else "Nonaktifkan akun",
                    fontSize = 15.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                )
            },
            text = {
                Column {
                    Text(
                        "${target.username ?: target.email ?: target.id} " +
                            "(${target.full_name ?: "-"} • ${target.role})",
                        fontSize = 12.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (activate) "Akun akan dapat login kembali setelah diaktifkan."
                        else "Akun tidak akan bisa login sampai diaktifkan kembali. Data pelanggan dan tagihan TIDAK diubah.",
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = actionInProgressId == null,
                    onClick = {
                        actionInProgressId = target.id
                        scope.launch {
                            val label = AdminUserAudit.targetLabel(target.username, target.id)
                            val result = runCatching {
                                repository.setAdminUserActive(target.id, activate)
                            }.getOrElse { Result.failure(it) }

                            actionInProgressId = null
                            pendingActiveChange = null

                            result.fold(
                                onSuccess = {
                                    message = if (activate) "Akun $label diaktifkan."
                                    else "Akun $label dinonaktifkan."
                                    error = null
                                    AdminUserAudit.activeChange(
                                        actor = actorName,
                                        role = actorRole,
                                        targetLabel = label,
                                        active = activate,
                                        success = true
                                    )
                                    load()
                                },
                                onFailure = { failure ->
                                    val reason = failure.message?.takeIf { it.isNotBlank() }
                                        ?: "Perubahan status akun gagal di server."
                                    message = null
                                    error = reason
                                    AdminUserAudit.activeChange(
                                        actor = actorName,
                                        role = actorRole,
                                        targetLabel = label,
                                        active = activate,
                                        success = false,
                                        reason = reason
                                    )
                                }
                            )
                        }
                    }
                ) { Text("Lanjutkan", fontSize = 12.sp) }
            },
            dismissButton = {
                TextButton(
                    enabled = actionInProgressId == null,
                    onClick = { pendingActiveChange = null }
                ) { Text("Batal", fontSize = 12.sp) }
            }
        )
    }
}

private fun UserRole.toAdminRole(): UserRoleEnum = when (this) {
    UserRole.ADMIN -> UserRoleEnum.ADMIN
    UserRole.SUPERVISOR -> UserRoleEnum.SUPERVISOR
    UserRole.BILLER -> UserRoleEnum.BILLER
}
