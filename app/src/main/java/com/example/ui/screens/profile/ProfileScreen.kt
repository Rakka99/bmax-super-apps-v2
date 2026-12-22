package com.example.ui.screens.profile

import android.graphics.BitmapFactory
import android.widget.Toast
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.data.repository.AppThemeMode
import com.example.data.repository.BiometricEnabledStore
import com.example.data.repository.BmaxRepository
import com.example.data.repository.ChartAnimationMode
import com.example.data.repository.ProfilePhotoStore
import com.example.data.repository.UserRole
import com.example.ui.components.BillerRankBadge
import com.example.ui.components.ElectricGlassCard
import com.example.ui.components.resolveBillerRank
import com.example.ui.theme.*

@Composable
fun ProfileScreen(
    repository: BmaxRepository,
    onNavigateToPrinter: () -> Unit,
    onNavigateToSync: () -> Unit,
    onNavigateToAdminPanel: () -> Unit = {},
    onNavigateToFieldTask: () -> Unit = {},
    onNavigateToCategory: (String) -> Unit = {},
    onNavigateToPdilMenu: () -> Unit = {},
    onLogout: () -> Unit,
    onBackClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val currentUser by repository.currentUser.collectAsState()
    val tokens = bmaxTokens()
    val isDark = tokens.isDark

    // Mode Offline (blank spot sinyal): status disimpan permanen dan diteruskan ke repository.
    // Saat aktif, pembaruan jaringan dihentikan dan seluruh data pelanggan/tagihan dibaca dari
    // cache lokal sehingga operasional tetap jalan tanpa sinyal.
    val prefs = remember { context.getSharedPreferences("bmax_settings", Context.MODE_PRIVATE) }
    var isOfflineMode by remember {
        mutableStateOf(prefs.getBoolean("offline_mode", false))
    }
    var showRoleDialog by remember { mutableStateOf(false) }
    // Fitur "Ubah Password" dihapus dari UI (autentikasi SSO terpusat).
    var showAboutDialog by remember { mutableStateOf(false) }
    var biometricEnabled by remember {
        mutableStateOf(BiometricEnabledStore.isEnabled(context))
    }
    var showProfileDialog by remember { mutableStateOf(false) }
    // Kode RBM milik biller yang sedang login — dari scope database existing (bukan hardcode).
    val profileRbmCodes by repository.scopeRbmCodes.collectAsState()
    // Nama ULP/wilayah dari tabel master + jumlah pelanggan milik petugas.
    val officerUlpName by repository.officerUlpName.collectAsState()
    val officerRegionName by repository.officerRegionName.collectAsState()
    val officerCustomerCount by repository.officerCustomerCount.collectAsState()
    val ulpDisplay = remember(currentUser.id, officerUlpName) {
        com.example.util.UlpIdentity.displayName(currentUser.id, officerUlpName)
    }
    val regionDisplay = com.example.util.UlpIdentity.regionDisplay(officerRegionName)
    // Peringkat biller memakai sumber server yang SAMA dengan kartu dashboard
    // (RPC app_get_my_biller_rank → baris ranking periode aktif), via komponen bersama.
    val profileRankings by repository.billerBillingRankings.collectAsState()
    val myBillerRank by repository.myBillerRank.collectAsState()
    val profileBillerRank = remember(profileRankings, myBillerRank, currentUser) {
        resolveBillerRank(currentUser, profileRankings, myBillerRank)
    }

    // Dynamic color tokens based on active theme
    val screenBg = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(
                MaterialTheme.colorScheme.background,
                MaterialTheme.colorScheme.surface,
                MaterialTheme.colorScheme.surfaceVariant,
                MaterialTheme.colorScheme.background
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                MaterialTheme.colorScheme.background,
                MaterialTheme.colorScheme.surface,
                MaterialTheme.colorScheme.surfaceVariant
            )
        )
    }

    val cardBrush = bmaxGlassCardBrush()

    val cardBorder = MaterialTheme.colorScheme.outline
    val textPrimary = MaterialTheme.colorScheme.onBackground
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val textMuted = MaterialTheme.colorScheme.outline
    val dividerColor = MaterialTheme.colorScheme.outlineVariant

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(screenBg)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 96.dp)
            .testTag("profile_screen")
    ) {
        // ==========================================
        // 1. TOP BAR (Profile Header)
        // ==========================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { onBackClick?.invoke() },
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ArrowBack,
                    contentDescription = "Back",
                    tint = textPrimary,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "Pengaturan",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Bold,
                    color = textPrimary,
                    fontSize = 20.sp
                )
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        // ==========================================
        // 2. PROFILE HERO AVATAR CARD
        // ==========================================
        ElectricGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            borderColor = cardBorder,
            brush = cardBrush,
            cornerRadius = 20.dp
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Officer PLN Avatar — foto dari galeri/kamera (ProfilePhotoStore) + aksi ganti/hapus
                var photoVersion by remember { mutableStateOf(ProfilePhotoStore.currentVersion(context)) }
                var showAvatarMenu by remember { mutableStateOf(false) }
                val photoBitmap = remember(photoVersion) { ProfilePhotoStore.load(context) }

                val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    if (uri != null) {
                        val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                        if (bmp != null) {
                            ProfilePhotoStore.save(context, bmp)
                            photoVersion = ProfilePhotoStore.currentVersion(context)
                            Toast.makeText(context, "Foto profil diperbarui", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "Gagal membaca foto dari galeri", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp ->
                    if (bmp != null) {
                        ProfilePhotoStore.save(context, bmp)
                        photoVersion = ProfilePhotoStore.currentVersion(context)
                        Toast.makeText(context, "Foto profil diperbarui", Toast.LENGTH_SHORT).show()
                    }
                }

                Box {
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    colors = if (isDark) {
                                        listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.surfaceVariant)
                                    } else {
                                        listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                                    }
                                )
                            )
                            .border(2.5.dp, bmaxTokens().glassBorderStrong, CircleShape)
                            .clickable { showAvatarMenu = true },
                        contentAlignment = Alignment.Center
                    ) {
                        if (photoBitmap != null) {
                            Image(
                                bitmap = photoBitmap.asImageBitmap(),
                                contentDescription = "Foto Profil",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.AccountCircle,
                                contentDescription = "Avatar",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(64.dp)
                            )
                        }
                    }

                    DropdownMenu(expanded = showAvatarMenu, onDismissRequest = { showAvatarMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Pilih dari Galeri") },
                            leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, contentDescription = null) },
                            onClick = {
                                showAvatarMenu = false
                                galleryLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Ambil dari Kamera") },
                            leadingIcon = { Icon(Icons.Outlined.PhotoCamera, contentDescription = null) },
                            onClick = {
                                showAvatarMenu = false
                                cameraLauncher.launch(null)
                            }
                        )
                        if (photoBitmap != null) {
                            DropdownMenuItem(
                                text = { Text("Hapus Foto") },
                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
                                onClick = {
                                    showAvatarMenu = false
                                    ProfilePhotoStore.clear(context)
                                    photoVersion = ProfilePhotoStore.currentVersion(context)
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = currentUser.name.ifEmpty { "-" },
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = textPrimary,
                            fontSize = 19.sp
                        )
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = currentUser.role.displayName,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = textSecondary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                    // Nama ULP & wilayah dari master — dipisah dua baris berlabel agar
                    // terbaca jelas di semua tema (bukan satu baris kecil yang mudah terpotong).
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "ULP $ulpDisplay",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = "Wilayah $regionDisplay",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Badge peringkat identik dengan kartu profil dashboard.
                if (currentUser.role == UserRole.BILLER) {
                    Spacer(modifier = Modifier.width(10.dp))
                    BillerRankBadge(
                        rank = profileBillerRank,
                        testTag = "profile_rank_badge"
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // ==========================================
        // 3. MODE TAMPILAN — GLOBAL THEME SELECTOR
        // ==========================================
        val activeTheme by repository.appTheme.collectAsState()

        ElectricGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .testTag("theme_selector_card"),
            borderColor = cardBorder,
            brush = cardBrush,
            cornerRadius = 20.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(tokens.selectedContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Palette,
                        contentDescription = null,
                        tint = tokens.onSelectedContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "MODE TAMPILAN",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = textPrimary,
                            fontSize = 15.sp
                        )
                    )
                    Text(
                        text = "Aktif: ${activeTheme.title}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = textSecondary,
                            fontSize = 11.5.sp
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            SettingsSwitchBar(
                options = AppThemeMode.values().toList(),
                selected = activeTheme,
                label = { if (it == AppThemeMode.SYSTEM) "Sistem" else it.title.removePrefix("Mode ") },
                testTag = { "theme_option_${it.name.lowercase()}" },
                onSelect = { repository.setThemeMode(it) }
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // ==========================================
        // 3.5. ANIMASI GRAFIK — MODE ANIMASI (HEMAT BATERAI)
        //      Mengatur kecepatan transisi grafik inquiry realtime (slide titik baru, denyut
        //      titik terbaru, kilat batang Event Live). OFF mematikan seluruh animasi untuk
        //      perangkat kentang / hemat baterai — grafik tetap hidup, perubahan langsung
        //      tergambar tanpa transisi. Pilihan tersimpan permanen (prefs).
        // ==========================================
        val activeChartAnimation by repository.chartAnimationMode.collectAsState()

        ElectricGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .testTag("animation_selector_card"),
            borderColor = cardBorder,
            brush = cardBrush,
            cornerRadius = 20.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(tokens.selectedContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Animation,
                        contentDescription = null,
                        tint = tokens.onSelectedContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "ANIMASI GRAFIK",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = textPrimary,
                            fontSize = 15.sp
                        )
                    )
                    Text(
                        text = "Aktif: ${activeChartAnimation.title}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = textSecondary,
                            fontSize = 11.5.sp
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            SettingsSwitchBar(
                options = ChartAnimationMode.values().toList(),
                selected = activeChartAnimation,
                label = { it.title },
                testTag = { "animation_option_${it.title.lowercase()}" },
                onSelect = { repository.setChartAnimationMode(it) }
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // ==========================================
        // 4. BIOMETRIC QUICK UNLOCK
        // ==========================================
        ElectricGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .testTag("biometric_toggle_card"),
            borderColor = cardBorder,
            brush = cardBrush,
            cornerRadius = 20.dp
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(bmaxTokens().selectedContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Fingerprint,
                            contentDescription = null,
                            tint = bmaxTokens().onSelectedContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Login Biometrik",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = textPrimary,
                                fontSize = 15.sp
                            )
                        )
                        Text(
                            text = "Buka cepat pakai sidik jari/wajah saat sesi masih aktif",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = textSecondary,
                                fontSize = 11.5.sp
                            )
                        )
                    }
                }
                Switch(
                    checked = biometricEnabled,
                    onCheckedChange = { enabled ->
                        biometricEnabled = enabled
                        BiometricEnabledStore.setEnabled(context, enabled)
                        // Matikan biometrik = hapus kredensial tersimpan (privasi).
                        if (!enabled) {
                            com.example.ui.screens.login.BiometricCredentialsStore.clear(context)
                        }
                        Toast.makeText(
                            context,
                            if (enabled) "Login biometrik diaktifkan" else "Login biometrik dimatikan",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // ==========================================
        // 3.5. MENU OPERASIONAL
        // ==========================================
        ElectricGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .testTag("operational_menu_card"),
            borderColor = cardBorder,
            brush = cardBrush,
            cornerRadius = 20.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                ProfileMenuItem(
                    icon = Icons.Outlined.Map,
                    title = "Tugas Lapangan",
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    testTag = "menu_field_task",
                    onClick = onNavigateToFieldTask
                )

                HorizontalDivider(color = dividerColor, thickness = 0.8.dp)

                ProfileMenuItem(
                    icon = Icons.Outlined.CheckCircle,
                    title = "Pelanggan Preventif",
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    testTag = "menu_preventif",
                    onClick = { onNavigateToCategory("Preventif") }
                )

                HorizontalDivider(color = dividerColor, thickness = 0.8.dp)

                ProfileMenuItem(
                    icon = Icons.Outlined.Build,
                    title = "Pelanggan Korektif",
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    testTag = "menu_korektif",
                    onClick = { onNavigateToCategory("Korektif") }
                )

                HorizontalDivider(color = dividerColor, thickness = 0.8.dp)

                ProfileMenuItem(
                    icon = Icons.Outlined.AltRoute,
                    title = "Pelanggan Irisan",
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    testTag = "menu_irisan",
                    onClick = { onNavigateToCategory("Irisan") }
                )

                HorizontalDivider(color = dividerColor, thickness = 0.8.dp)

                ProfileMenuItem(
                    icon = Icons.Outlined.Badge,
                    title = "Inspeksi PDIL",
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    testTag = "menu_pdil",
                    onClick = onNavigateToPdilMenu
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // ==========================================
        // 4. SETTINGS & PREFERENCES MENU CARD
        // ==========================================
        ElectricGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            borderColor = cardBorder,
            brush = cardBrush,
            cornerRadius = 20.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 1. Profil Saya — detail petugas (identitas diambil dari sesi/biller yang login)
                ProfileMenuItem(
                    icon = Icons.Outlined.Person,
                    title = "Profil Saya",
                    subtitle = "ULP $ulpDisplay • Wilayah $regionDisplay",
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onClick = { showProfileDialog = true }
                )

                HorizontalDivider(color = dividerColor, thickness = 0.8.dp)

                // 3. Pengaturan Preferensi (Bluetooth)
                ProfileMenuItem(
                    icon = Icons.Outlined.Tune,
                    title = "Pengaturan Preferensi",
                    trailingText = "Bluetooth",
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onClick = onNavigateToPrinter
                )

                HorizontalDivider(color = dividerColor, thickness = 0.8.dp)

                // 4. Sinkronisasi Data (Terakhir : 20/05/2024 10:30)
                ProfileMenuItem(
                    icon = Icons.Outlined.Sync,
                    title = "Sinkronisasi Data",
                    subtitle = "Terakhir : ${currentUser.lastSync}",
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onClick = onNavigateToSync
                )

                HorizontalDivider(color = dividerColor, thickness = 0.8.dp)

                // 5. Mode Offline (Toggle Switch)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WifiOff,
                            contentDescription = null,
                            tint = textPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Text(
                            text = "Mode Offline",
                            style = MaterialTheme.typography.bodyLarge.copy(
                                color = textPrimary,
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp
                            )
                        )
                    }

                    Switch(
                        checked = isOfflineMode,
                        onCheckedChange = {
                            isOfflineMode = it
                            prefs.edit().putBoolean("offline_mode", it).apply()
                            repository.setOfflineMode(it)
                            Toast.makeText(
                                context,
                                if (it) "Mode Offline diaktifkan • data dari cache perangkat" else "Mode Online aktif",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            uncheckedThumbColor = textSecondary,
                            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                            uncheckedBorderColor = MaterialTheme.colorScheme.outline
                        )
                    )
                }

                HorizontalDivider(color = dividerColor, thickness = 0.8.dp)

                // 6. Ubah Password DIHAPUS: autentikasi dikelola SSO terpusat.

                if (currentUser.role == UserRole.ADMIN || currentUser.role == UserRole.SUPERVISOR) {
                    HorizontalDivider(color = dividerColor, thickness = 0.8.dp)
                    ProfileMenuItem(
                        icon = Icons.Outlined.AdminPanelSettings,
                        title = if (currentUser.role == UserRole.ADMIN) "Panel Admin" else "Panel Supervisor",
                        subtitle = if (currentUser.role == UserRole.ADMIN) "Admin Control Center" else "Supervisor Control Center",
                        textPrimary = textPrimary,
                        textSecondary = textSecondary,
                        testTag = "admin_panel_menu_item",
                        onClick = onNavigateToAdminPanel
                    )
                }

                // 7. Tentang Aplikasi
                ProfileMenuItem(
                    icon = Icons.Outlined.Info,
                    title = "Tentang Aplikasi",
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onClick = { showAboutDialog = true }
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // ==========================================
        // 5. LOGOUT ACTION CARD
        // ==========================================
        ElectricGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .testTag("logout_card"),
            onClick = onLogout,
            borderColor = tokens.danger.copy(alpha = 0.5f),
            brush = Brush.verticalGradient(
                listOf(
                    tokens.dangerContainer.copy(alpha = 0.85f),
                    tokens.dangerContainer.copy(alpha = 0.65f)
                )
            ),
            cornerRadius = 18.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.PowerSettingsNew,
                    contentDescription = "Keluar",
                    tint = if (tokens.isDark) tokens.danger else tokens.onDangerContainer,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Text(
                    text = "Keluar",
                    style = MaterialTheme.typography.titleMedium.copy(
                        color = if (tokens.isDark) tokens.danger else tokens.onDangerContainer,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                )
            }
        }
    }

    // ==========================================
    // DIALOGS
    // ==========================================

    // Profil Saya — detail petugas biller dari data sesi yang ada (bukan hardcode)
    if (showProfileDialog) {
        AlertDialog(
            onDismissRequest = { showProfileDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Profil Saya", color = textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ProfileInfoLine("Nama Petugas", currentUser.name.ifEmpty { "-" }, textPrimary, textSecondary)
                    ProfileInfoLine("Role", currentUser.role.displayName, textPrimary, textSecondary)
                    // Identitas wilayah dan ULP dipisah agar detailnya terbaca jelas.
                    ProfileInfoLine("Wilayah", regionDisplay, textPrimary, textSecondary)
                    ProfileInfoLine("ULP", ulpDisplay, textPrimary, textSecondary)
                    // Jumlah pelanggan milik petugas (scope database); -1 = masih dimuat.
                    ProfileInfoLine(
                        "Jumlah Pelanggan",
                        when {
                            officerCustomerCount < 0 -> "..."
                            else -> String.format(java.util.Locale("id", "ID"), "%,d", officerCustomerCount)
                        },
                        textPrimary,
                        textSecondary
                    )
                    ProfileInfoLine("Kode RBM", profileRbmCodes.joinToString(", ").ifEmpty { "-" }, textPrimary, textSecondary)
                    // ADMIN/SUPERVISOR: email akun menggantikan ID operasional (bila tersedia);
                    // tampilan BILLER dipertahankan persis (ID Operasional = id).
                    if (currentUser.role != UserRole.BILLER && currentUser.email.isNotBlank()) {
                        ProfileInfoLine("Email Akun", currentUser.email, textPrimary, textSecondary)
                    } else {
                        ProfileInfoLine("ID Operasional", currentUser.id.ifEmpty { "-" }, textPrimary, textSecondary)
                    }
                    ProfileInfoLine("Sinkronisasi Terakhir", currentUser.lastSync, textPrimary, textSecondary)
                }
            },
            confirmButton = {
                TextButton(onClick = { showProfileDialog = false }) {
                    Text("Tutup", color = MaterialTheme.colorScheme.primary)
                }
            }
        )
    }

    // Role Switch Dialog
    if (showRoleDialog) {
        AlertDialog(
            onDismissRequest = { showRoleDialog = false },
            title = { Text("Ganti Role Biller", color = textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    UserRole.values().forEach { role ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (currentUser.role == role) tokens.primary else tokens.surfaceVariant)
                                .clickable {
                                    showRoleDialog = false
                                    Toast.makeText(context, "Role ditetapkan oleh server dan tidak dapat diubah dari aplikasi.", Toast.LENGTH_SHORT).show()
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = role.displayName,
                                color = if (currentUser.role == role) MaterialTheme.colorScheme.onPrimary else textPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRoleDialog = false }) {
                    Text("Tutup", color = MaterialTheme.colorScheme.primary)
                }
            },
            containerColor = MaterialTheme.colorScheme.surface
        )
    }

    // About Dialog
    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            title = { Text("BMAX PLN Super Apps", color = textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        // Versi dibaca dari manifest yang sedang berjalan (BuildConfig), bukan
                        // string hardcode: sebelumnya dialog ini menulis "2.4.0" sementara APK
                        // yang dipasang adalah 1.1 — tidak boleh terulang.
                        "Versi ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})\n" +
                            "Aplikasi Penagihan & Manajemen Pelanggan Resmi PLN UP3 Sumedang.",
                        color = textSecondary
                    )
                    Text(
                        "Mendukung Mode Terang (Outdoor Sunlight) untuk operasional lapangan optimal.",
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text("Tutup", color = MaterialTheme.colorScheme.primary)
                }
            },
            containerColor = MaterialTheme.colorScheme.surface
        )
    }
}

/**
 * Bilah switch horizontal untuk pilihan tunggal (tema & animasi grafik). Satu baris
 * menggantikan daftar radio vertikal agar Pengaturan lebih ringkas; tetap memakai token
 * tema sehingga Terang/Gelap/Outdoor terbaca tanpa warna hardcode.
 */
@Composable
private fun <T> SettingsSwitchBar(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    testTag: (T) -> String,
    onSelect: (T) -> Unit
) {
    val tokens = bmaxTokens()
    val barShape = RoundedCornerShape(14.dp)
    val segmentShape = RoundedCornerShape(11.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(barShape)
            .background(tokens.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, tokens.border, barShape)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            val segmentColor by animateColorAsState(
                targetValue = if (isSelected) tokens.primary else Color.Transparent,
                label = "switchBarSegment"
            )
            val contentColor by animateColorAsState(
                targetValue = if (isSelected) tokens.onPrimary else tokens.textSecondary,
                label = "switchBarContent"
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(segmentShape)
                    .background(segmentColor)
                    .selectable(
                        selected = isSelected,
                        onClick = { onSelect(option) }
                    )
                    .testTag(testTag(option))
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label(option),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = contentColor,
                        fontSize = 12.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Menu Item in Profile Screen
 */
@Composable
private fun ProfileMenuItem(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    trailingText: String? = null,
    textPrimary: Color = MaterialTheme.colorScheme.onBackground,
    textSecondary: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    testTag: String = "profile_menu_item",
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp)
            .testTag(testTag),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = textPrimary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        color = textPrimary,
                        fontWeight = FontWeight.Medium,
                        fontSize = 15.sp
                    )
                )
                if (subtitle != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = textSecondary,
                            fontSize = 12.sp
                        )
                    )
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (trailingText != null) {
                Text(
                    text = trailingText,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = textSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** Baris info petugas pada dialog Profil Saya. */
@Composable
private fun ProfileInfoLine(label: String, value: String, textPrimary: Color, textSecondary: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(color = textSecondary, fontSize = 13.sp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(color = textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            modifier = Modifier.padding(start = 12.dp)
        )
    }
}

