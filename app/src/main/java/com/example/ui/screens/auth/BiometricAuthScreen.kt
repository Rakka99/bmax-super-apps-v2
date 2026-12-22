package com.example.ui.screens.auth

import io.github.jan.supabase.auth.auth
import com.example.data.network.SupabaseClient

import android.content.Context
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.ElectricGlassCard
import com.example.ui.theme.*
import kotlinx.coroutines.launch

enum class BiometricAuthStatus {
    IDLE,
    SCANNING,
    SUCCESS,
    FAILED,
    PIN_FALLBACK
}

/**
 * Full-screen Biometric Authentication Screen using Android Credential Manager
 * to secure access to sensitive electricity bill data and confidential reports.
 */
@Composable
fun BiometricAuthScreen(
    title: String = "Verifikasi Biometrik",
    subtitle: String = "Otentikasi Sidik Jari / Wajah untuk Akses Data Tagihan Sensitif",
    reason: String = "Akses Dokumen & Rekap Finansial Pelanggan PLN UP3",
    onAuthSuccess: () -> Unit,
    onBackClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var authStatus by remember { mutableStateOf(BiometricAuthStatus.IDLE) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var enteredPin by remember { mutableStateOf("") }

    // Start Biometric Scanner logic
    fun executeBiometricAuth() {
        val activity = context as? FragmentActivity
        if (activity == null) {
            authStatus = BiometricAuthStatus.FAILED
            errorMessage = "Aktivitas biometrik tidak tersedia."
            return
        }
        // CATATAN DESAIN: pemeriksaan sesi Supabase SENGAJA dihapus. Alur baru
        // "Login Biometrik" adalah verifikasi biometrik dulu -> login senyap dengan
        // kredensial tersimpan (terenkripsi Android Keystore) -> sesi dibuat.
        // Setelah logout sesi memang selalu null, sehingga cek lama selalu membatalkan
        // prompt (akar masalah "biometrik sudah diaktifkan tapi tidak berfungsi").
        val canAuthenticate = BiometricManager.from(activity).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )
        if (canAuthenticate != BiometricManager.BIOMETRIC_SUCCESS) {
            authStatus = BiometricAuthStatus.FAILED
            errorMessage = when (canAuthenticate) {
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "Belum ada biometrik/PIN perangkat yang terdaftar."
                BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "Perangkat tidak memiliki sensor biometrik yang kompatibel."
                else -> "Biometrik perangkat tidak tersedia."
            }
            return
        }

        authStatus = BiometricAuthStatus.SCANNING
        errorMessage = null
        val prompt = BiometricPrompt(
            activity,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    authStatus = BiometricAuthStatus.SUCCESS
                    onAuthSuccess()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    authStatus = BiometricAuthStatus.FAILED
                    errorMessage = errString.toString()
                }
                override fun onAuthenticationFailed() {
                    authStatus = BiometricAuthStatus.FAILED
                    errorMessage = "Biometrik tidak cocok. Coba lagi."
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setDescription(reason)
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        prompt.authenticate(info)
    }

    LaunchedEffect(Unit) {
        // Automatically trigger scanner when screen opens
        executeBiometricAuth()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                bmaxPageBackgroundBrush()
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("biometric_auth_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Navigation & Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onBackClick != null) {
                    IconButton(
                        onClick = onBackClick,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(42.dp))
                }

                // Security Shield Badge
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(100.dp))
                        .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f))
                        .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.33f), RoundedCornerShape(100.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "PLN E2EE SECURE",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            letterSpacing = 0.8.sp
                        )
                    )
                }

                Spacer(modifier = Modifier.size(42.dp))
            }

            // Central Interactive Biometric Visualizer
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f, fill = false)
            ) {
                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 22.sp,
                        letterSpacing = (-0.3).sp
                    ),
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    ),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )

                Spacer(modifier = Modifier.height(28.dp))

                // Animated Holographic Biometric Scanner Ring
                if (authStatus != BiometricAuthStatus.PIN_FALLBACK) {
                    Box(
                        modifier = Modifier
                            .size(200.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (authStatus != BiometricAuthStatus.SCANNING) {
                                    executeBiometricAuth()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        BiometricScannerAnimation(status = authStatus)
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    // Status Message Indicator
                    when (authStatus) {
                        BiometricAuthStatus.IDLE -> {
                            Text(
                                text = "Sentuh sensor untuk memindai",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 14.sp
                                )
                            )
                        }
                        BiometricAuthStatus.SCANNING -> {
                            Text(
                                text = "Memindai Biometrik...",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp
                                )
                            )
                        }
                        BiometricAuthStatus.SUCCESS -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Otentikasi Berhasil!",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.secondary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    )
                                )
                            }
                        }
                        BiometricAuthStatus.FAILED -> {
                            Text(
                                text = errorMessage ?: "Verifikasi gagal, coba lagi",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 14.sp
                                )
                            )
                        }
                        else -> Unit
                    }
                } else {
                    // PIN Fallback Pad
                    PinEntryPad(
                        enteredPin = enteredPin,
                        onPinChange = { newPin ->
                            enteredPin = newPin
                            if (newPin.length == 6) {
                                errorMessage = "PIN fallback belum dikonfigurasi. Gunakan biometrik/perangkat credential."
                                authStatus = BiometricAuthStatus.FAILED
                            }
                        }
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Confidential Data Context Box
                ElectricGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    cornerRadius = 16.dp,
                    brush = Brush.verticalGradient(
                        listOf(bmaxTokens().card.copy(alpha = 0.6f), bmaxTokens().surfaceVariant.copy(alpha = 0.8f))
                    )
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Proteksi Kredensial:",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp
                                )
                            )
                            Text(
                                text = reason,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp
                                )
                            )
                        }
                    }
                }
            }

            // Bottom Actions: Switch to PIN or Biometric
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (authStatus == BiometricAuthStatus.PIN_FALLBACK) {
                    TextButton(
                        onClick = {
                            authStatus = BiometricAuthStatus.IDLE
                            enteredPin = ""
                            executeBiometricAuth()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Fingerprint,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Gunakan Sidik Jari / Biometrik",
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    TextButton(
                        onClick = {
                            authStatus = BiometricAuthStatus.PIN_FALLBACK
                            enteredPin = ""
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Pin,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Gunakan PIN Biller (6 Digit)",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

/**
 * Animated Glowing Hologram Biometric Fingerprint Visualizer
 */
@Composable
fun BiometricScannerAnimation(status: BiometricAuthStatus) {
    val infiniteTransition = rememberInfiniteTransition(label = "scanner")

    // Pulse animation
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    // Laser sweep scan vertical line
    val laserY by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "laser"
    )

    // Outer glow rotation
    val rotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(6000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rotation"
    )

    val primaryGlowColor = when (status) {
        BiometricAuthStatus.SUCCESS -> MaterialTheme.colorScheme.secondary
        BiometricAuthStatus.FAILED -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.secondary
    }
    val laserCoreColor = MaterialTheme.colorScheme.onPrimary
    val ringTrackColor = MaterialTheme.colorScheme.outlineVariant

    Box(
        modifier = Modifier.size(180.dp),
        contentAlignment = Alignment.Center
    ) {
        // Canvas for scanning rings and laser beam
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .scale(if (status == BiometricAuthStatus.SCANNING) pulseScale else 1f)
        ) {
            val center = Offset(size.width / 2, size.height / 2)
            val radius = size.minDimension / 2 - 12.dp.toPx()

            // 1. Radial ambient background glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryGlowColor.copy(alpha = if (status == BiometricAuthStatus.SCANNING) 0.35f else 0.15f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = radius + 20.dp.toPx()
                ),
                radius = radius + 20.dp.toPx(),
                center = center
            )

            // 2. Outer Dashed/Segmented Orbit Ring
            drawCircle(
                color = primaryGlowColor.copy(alpha = 0.4f),
                radius = radius,
                center = center,
                style = Stroke(
                    width = 2.dp.toPx(),
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                        floatArrayOf(15.dp.toPx(), 8.dp.toPx()),
                        phase = if (status == BiometricAuthStatus.SCANNING) rotation else 0f
                    )
                )
            )

            // 3. Inner Solid Glow Ring
            drawCircle(
                color = primaryGlowColor.copy(alpha = 0.8f),
                radius = radius - 14.dp.toPx(),
                center = center,
                style = Stroke(width = 1.5.dp.toPx())
            )

            // 4. Laser sweep line when scanning
            if (status == BiometricAuthStatus.SCANNING) {
                val scanLineY = (center.y - radius + 20.dp.toPx()) + ((radius * 2 - 40.dp.toPx()) * laserY)
                val halfWidth = radius * 0.7f
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            primaryGlowColor,
                            laserCoreColor,
                            primaryGlowColor,
                            Color.Transparent
                        ),
                        startX = center.x - halfWidth,
                        endX = center.x + halfWidth
                    ),
                    start = Offset(center.x - halfWidth, scanLineY),
                    end = Offset(center.x + halfWidth, scanLineY),
                    strokeWidth = 2.5.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        // Central Fingerprint Icon with smooth glow
        Box(
            modifier = Modifier
                .size(90.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(bmaxTokens().primaryContainer, MaterialTheme.colorScheme.surfaceVariant)
                    )
                )
                .border(1.5.dp, primaryGlowColor.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = when (status) {
                    BiometricAuthStatus.SUCCESS -> Icons.Default.Check
                    BiometricAuthStatus.FAILED -> Icons.Default.Close
                    else -> Icons.Default.Fingerprint
                },
                contentDescription = "Biometric Sensor",
                tint = if (status == BiometricAuthStatus.SUCCESS) MaterialTheme.colorScheme.secondary
                else if (status == BiometricAuthStatus.FAILED) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(54.dp)
            )
        }
    }
}

/**
 * 6-Digit PIN Entry Pad for Fallback Authentication
 */
@Composable
fun PinEntryPad(
    enteredPin: String,
    onPinChange: (String) -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "Masukkan 6-Digit PIN Biller",
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp
            )
        )

        Spacer(modifier = Modifier.height(16.dp))

        // 6 PIN Dots
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(6) { index ->
                val isFilled = index < enteredPin.length
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(if (isFilled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f))
                        .border(
                            1.dp,
                            if (isFilled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f),
                            CircleShape
                        )
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Keypad Grid (1-9, 0, backspace)
        val keys = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("", "0", "DEL")
        )

        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            keys.forEach { row ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    row.forEach { key ->
                        if (key.isEmpty()) {
                            Spacer(modifier = Modifier.size(60.dp))
                        } else if (key == "DEL") {
                            Box(
                                modifier = Modifier
                                    .size(60.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        if (enteredPin.isNotEmpty()) {
                                            onPinChange(enteredPin.dropLast(1))
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Backspace,
                                    contentDescription = "Delete",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(60.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f))
                                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f), CircleShape)
                                    .clickable {
                                        if (enteredPin.length < 6) {
                                            onPinChange(enteredPin + key)
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = key,
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 20.sp
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reusable Bottom Sheet / Modal Dialog for in-context Biometric Authentication
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BiometricAuthModal(
    title: String = "Autentikasi Biometrik",
    description: String = "Sentuh sensor sidik jari atau gunakan biometrik perangkat untuk melanjutkan.",
    onDismiss: () -> Unit,
    onSuccess: () -> Unit
) {
    val context = LocalContext.current
    var status by remember { mutableStateOf(BiometricAuthStatus.IDLE) }

    LaunchedEffect(Unit) {
        val activity = context as? FragmentActivity
        if (activity == null || SupabaseClient.client.auth.currentSessionOrNull() == null) {
            status = BiometricAuthStatus.FAILED
            return@LaunchedEffect
        }
        val canAuthenticate = BiometricManager.from(activity).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )
        if (canAuthenticate != BiometricManager.BIOMETRIC_SUCCESS) {
            status = BiometricAuthStatus.FAILED
            return@LaunchedEffect
        }
        status = BiometricAuthStatus.SCANNING
        val prompt = BiometricPrompt(
            activity,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    status = BiometricAuthStatus.SUCCESS
                    onSuccess()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    status = BiometricAuthStatus.FAILED
                }
                override fun onAuthenticationFailed() {
                    status = BiometricAuthStatus.FAILED
                }
            }
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setDescription(description)
                .setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
                .build()
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        scrimColor = bmaxTokens().scrim,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 19.sp
                ),
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp
                ),
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(24.dp))

            Box(
                modifier = Modifier.size(150.dp),
                contentAlignment = Alignment.Center
            ) {
                BiometricScannerAnimation(status = status)
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = when (status) {
                    BiometricAuthStatus.SCANNING -> "Memverifikasi Sidik Jari via Android Credential Manager..."
                    BiometricAuthStatus.SUCCESS -> "Verifikasi Berhasil!"
                    else -> "Sentuh sensor sidik jari"
                },
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = if (status == BiometricAuthStatus.SUCCESS) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
            )

            Spacer(modifier = Modifier.height(24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                TextButton(onClick = onDismiss) {
                    Text(
                        text = "Batal",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

