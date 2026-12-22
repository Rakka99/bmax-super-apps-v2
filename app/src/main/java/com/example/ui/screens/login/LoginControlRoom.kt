package com.example.ui.screens.login

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.BuildConfig
import com.example.data.network.SupabaseClientProvider
import com.example.data.repository.BiometricEnabledStore
import com.example.data.repository.BmaxRepository
import com.example.ui.theme.BmaxTokens
import com.example.ui.theme.bmaxTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ControlRoomEase = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private data class LoginRole(
    val label: String,
    val description: String
)

/**
 * LOGIN — "CONTROL ROOM"
 *
 * Visual: PLN lockup, hero operasional, role segmented, floating-label fields,
 * dan status server yang tetap live. Alur autentikasi tidak berubah:
 * repository.loginWithEmail -> simpan username/biometrik -> onLoginSuccess.
 */
@Composable
fun LoginScreen(
    repository: BmaxRepository,
    onLoginSuccess: () -> Unit,
    onNavigateToBiometric: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val tokens = bmaxTokens()

    val rememberedUsername = remember { RememberedUsernameStore.load(context) }
    var username by remember { mutableStateOf(rememberedUsername) }
    var password by remember { mutableStateOf("") }
    var isPasswordVisible by remember { mutableStateOf(false) }
    var rememberMe by remember { mutableStateOf(rememberedUsername.isNotBlank()) }
    var selectedRoleIndex by remember { mutableStateOf(0) }
    var showForgotDialog by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }

    val roles = remember {
        listOf(
            LoginRole("Biller", "Akses penagihan lapangan, cetak invoice, dan setoran."),
            LoginRole("Admin", "Akses rekap wilayah, verifikasi, dan monitoring biller."),
            LoginRole("Supervisor", "Monitoring tim, approval billing, dan dashboard.")
        )
    }
    val period = remember {
        SimpleDateFormat("MMMyy", Locale.forLanguageTag("id-ID"))
            .format(Date())
            .uppercase(Locale.US)
    }

    // Status server real-time. Probe dan interval tetap sama seperti layar lama.
    var serverStatus by remember { mutableStateOf(ServerConnectionStatus.CHECKING) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                val ok = probeSupabaseHealth(
                    if (SupabaseClientProvider.isConfigured) SupabaseClientProvider.client else null
                )
                serverStatus = if (ok) ServerConnectionStatus.ONLINE else ServerConnectionStatus.OFFLINE
                delay(30_000L)
            }
        }
    }

    // Alur submit identik dengan sebelumnya; hanya state visual loading yang ditambahkan.
    val submitLogin: () -> Unit = {
        if (!isLoading) {
            keyboardController?.hide()
            scope.launch {
                isLoading = true
                val result = repository.loginWithEmail(username, password)
                isLoading = false
                if (result.isSuccess) {
                    if (rememberMe) RememberedUsernameStore.save(context, username)
                    else RememberedUsernameStore.clear(context)
                    if (BiometricEnabledStore.isEnabled(context)) {
                        BiometricCredentialsStore.save(context, username, password)
                    }
                    Toast.makeText(context, "Login berhasil.", Toast.LENGTH_SHORT).show()
                    onLoginSuccess()
                } else {
                    Toast.makeText(
                        context,
                        loginErrorMessage(result.exceptionOrNull()),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        tokens.background,
                        tokens.surface.copy(alpha = 0.55f),
                        tokens.background
                    )
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val step = 32.dp.toPx()
            val gridColor = tokens.border.copy(alpha = 0.32f)
            var x = 0f
            while (x <= size.width) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                x += step
            }
            var y = 0f
            while (y <= size.height) {
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                y += step
            }
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        tokens.primary.copy(alpha = if (tokens.isDark) 0.11f else 0.06f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.82f, size.height * 0.04f),
                    radius = size.width * 1.1f
                )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 10.dp)
        ) {
            ControlRoomHeader(serverStatus = serverStatus, tokens = tokens)

            Spacer(modifier = Modifier.height(17.dp))

            ControlRoomHero(
                period = period,
                roleLabel = roles[selectedRoleIndex].label,
                tokens = tokens
            )

            Spacer(modifier = Modifier.height(15.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(
                        elevation = 18.dp,
                        shape = RoundedCornerShape(18.dp),
                        clip = false,
                        ambientColor = tokens.glassShadowAmbient,
                        spotColor = tokens.glassShadowGlow
                    )
                    .clip(RoundedCornerShape(18.dp))
                    .background(tokens.surface)
                    .border(1.dp, tokens.border, RoundedCornerShape(18.dp))
                    .padding(13.dp)
            ) {
                RoleSegmentedControl(
                    roles = roles,
                    selectedIndex = selectedRoleIndex,
                    onSelected = { selectedRoleIndex = it },
                    tokens = tokens
                )

                Spacer(modifier = Modifier.height(7.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 14.dp)
                ) {
                    Crossfade(
                        targetState = selectedRoleIndex,
                        animationSpec = tween(160, easing = ControlRoomEase),
                        label = "roleHelp"
                    ) { index ->
                        Text(
                            text = roles[index].description,
                            color = tokens.textSecondary,
                            fontSize = 9.sp,
                            lineHeight = 12.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                ControlRoomField(
                    value = username,
                    onValueChange = { username = it },
                    label = "Username / ID Biller",
                    leadingIcon = Icons.Outlined.Person,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Next
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { focusManager.moveFocus(FocusDirection.Down) }
                    ),
                    testTag = "input_username",
                    tokens = tokens
                )

                Spacer(modifier = Modifier.height(9.dp))

                ControlRoomField(
                    value = password,
                    onValueChange = { password = it },
                    label = "Password",
                    leadingIcon = Icons.Outlined.Lock,
                    isPassword = true,
                    passwordVisible = isPasswordVisible,
                    onTogglePassword = { isPasswordVisible = !isPasswordVisible },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { keyboardController?.hide() }
                    ),
                    testTag = "input_password",
                    tokens = tokens
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { rememberMe = !rememberMe }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (rememberMe) tokens.primary else tokens.surfaceVariant)
                                .border(
                                    1.dp,
                                    if (rememberMe) tokens.primary else tokens.border,
                                    RoundedCornerShape(5.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (rememberMe) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = tokens.onPrimary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = "Ingat saya",
                            color = tokens.textSecondary,
                            fontSize = 11.5.sp
                        )
                    }

                    Text(
                        text = "Lupa password?",
                        color = tokens.primary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showForgotDialog = true }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("button_forgot_password")
                    )
                }

                Spacer(modifier = Modifier.height(11.dp))

                LoginSubmitButton(
                    isLoading = isLoading,
                    onClick = submitLogin,
                    tokens = tokens
                )

                Spacer(modifier = Modifier.height(10.dp))

                ServerStatusLine(
                    status = serverStatus,
                    tokens = tokens
                )

                Spacer(modifier = Modifier.height(9.dp))

                HorizontalDivider(
                    color = tokens.divider,
                    thickness = 1.dp
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            if (BiometricCredentialsStore.load(context) == null) {
                                Toast.makeText(
                                    context,
                                    "Belum ada kredensial tersimpan. Login normal sekali dengan biometrik aktif, setelah itu Login Biometrik siap dipakai.",
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                onNavigateToBiometric()
                            }
                        }
                        .padding(vertical = 9.dp)
                        .testTag("biometric_login_button"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Fingerprint,
                        contentDescription = null,
                        tint = tokens.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = "Masuk dengan biometrik",
                        color = tokens.textSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 2.dp, end = 2.dp, top = 14.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "v${BuildConfig.VERSION_NAME} • BMAX SUPERAPPS",
                    color = tokens.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 6.8.sp,
                    letterSpacing = 0.08.sp
                )
                Text(
                    text = "Hubungi Admin",
                    color = tokens.primary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            val intent = Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://wa.me/6289665998007")
                            )
                            context.startActivity(intent)
                        }
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .testTag("button_contact_admin")
                )
            }
        }
    }

    if (showForgotDialog) {
        AlertDialog(
            onDismissRequest = { showForgotDialog = false },
            containerColor = tokens.surface,
            titleContentColor = tokens.textPrimary,
            textContentColor = tokens.textSecondary,
            shape = RoundedCornerShape(20.dp),
            title = {
                Text("Reset Password Bmax", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "Untuk mereset password akun Bmax Anda, silakan hubungi Koordinator Lapangan atau Admin UP3 Sumedang dengan menyertakan Nomor Induk Pegawai / ID Biller.",
                    fontSize = 13.sp,
                    color = tokens.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = { showForgotDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.primary)
                ) {
                    Text("Mengerti", color = tokens.onPrimary)
                }
            }
        )
    }
}

@Composable
private fun ControlRoomHeader(
    serverStatus: ServerConnectionStatus,
    tokens: BmaxTokens
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlnEmblem(33.dp, tokens)

        Spacer(modifier = Modifier.width(9.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "PT PLN (PERSERO)",
                color = tokens.textPrimary,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Text(
                text = "UP3 Sumedang • Jawa Barat",
                color = tokens.primary,
                fontSize = 8.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .border(1.dp, tokens.border, RoundedCornerShape(5.dp))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(statusColor(serverStatus, tokens))
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "SECURE",
                color = tokens.textSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 6.5.sp,
                letterSpacing = 0.1.sp
            )
        }
    }
}

@Composable
private fun ControlRoomHero(
    period: String,
    roleLabel: String,
    tokens: BmaxTokens
) {
    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(25.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(tokens.surfaceVariant)
                    .border(1.dp, tokens.border, RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Bolt,
                    contentDescription = null,
                    tint = tokens.primary,
                    modifier = Modifier.size(14.dp)
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 4.dp, bottom = 4.dp)
                        .size(3.dp)
                        .clip(CircleShape)
                        .background(tokens.brandPlnYellow)
                )
            }
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = "BMAX SuperApps",
                color = tokens.textPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = BuildConfig.VERSION_NAME.substringBeforeLast('.').ifBlank {
                    BuildConfig.VERSION_NAME
                },
                color = tokens.textSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 6.5.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .border(1.dp, tokens.border, RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }

        Spacer(modifier = Modifier.height(9.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            HeroBadge(
                label = "USER LOGIN GATEWAY",
                icon = Icons.Outlined.Lock,
                blue = true,
                tokens = tokens
            )
            HeroBadge(
                label = "MATRIX SECURE",
                signalBars = true,
                blue = false,
                tokens = tokens
            )
        }

        Spacer(modifier = Modifier.height(15.dp))

        Text(
            text = buildAnnotatedString {
                append("Masuk untuk\n")
                withStyle(SpanStyle(color = tokens.primary)) {
                    append("melanjutkan penagihan.")
                }
            },
            color = tokens.textPrimary,
            fontSize = 25.sp,
            lineHeight = 27.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.6).sp
        )

        Spacer(modifier = Modifier.height(7.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ContextText("PERIODE $period", tokens)
            ContextDot(tokens)
            ContextText(roleLabel.uppercase(Locale.US), tokens)
            ContextDot(tokens)
            ContextText("UP3 SUMEDANG", tokens)
        }
    }
}

@Composable
private fun PlnEmblem(size: Dp, tokens: BmaxTokens) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.27f))
            .background(tokens.brandPlnYellow),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Bolt,
            contentDescription = null,
            tint = tokens.brandPlnRed,
            modifier = Modifier.size(size * 0.56f)
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = size * 0.14f)
                .fillMaxWidth(0.52f)
                .height(1.5.dp)
                .background(tokens.primary)
        )
    }
}

@Composable
private fun HeroBadge(
    label: String,
    tokens: BmaxTokens,
    icon: ImageVector? = null,
    signalBars: Boolean = false,
    blue: Boolean
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(
                if (blue) tokens.primary.copy(alpha = 0.08f)
                else tokens.surface.copy(alpha = 0.6f)
            )
            .border(
                1.dp,
                if (blue) tokens.primary.copy(alpha = 0.38f) else tokens.border,
                RoundedCornerShape(4.dp)
            )
            .padding(horizontal = 5.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (blue) tokens.primary else tokens.textSecondary,
                modifier = Modifier.size(10.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        if (signalBars) {
            SignalBars(color = tokens.primary, tokens = tokens)
            Spacer(modifier = Modifier.width(4.dp))
        }
        Text(
            text = label,
            color = if (blue) tokens.primary else tokens.textSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 6.5.sp,
            letterSpacing = 0.09.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun ContextText(text: String, tokens: BmaxTokens) {
    Text(
        text = text,
        color = tokens.textSecondary,
        fontFamily = FontFamily.Monospace,
        fontSize = 7.sp,
        letterSpacing = 0.05.sp,
        maxLines = 1
    )
}

@Composable
private fun ContextDot(tokens: BmaxTokens) {
    Box(
        modifier = Modifier
            .size(3.dp)
            .clip(CircleShape)
            .background(tokens.borderStrong)
    )
}

@Composable
private fun SignalBars(
    color: Color,
    tokens: BmaxTokens,
    active: Boolean = true
) {
    val barColor = if (active) color else tokens.textSecondary.copy(alpha = 0.35f)
    Row(
        modifier = Modifier.height(8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(1.5.dp)
    ) {
        listOf(3.dp, 5.dp, 7.dp).forEach { height ->
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(height)
                    .clip(RoundedCornerShape(1.dp))
                    .background(barColor)
            )
        }
    }
}

@Composable
private fun RoleSegmentedControl(
    roles: List<LoginRole>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    tokens: BmaxTokens
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(tokens.surfaceVariant)
            .border(1.dp, tokens.border, RoundedCornerShape(10.dp))
    ) {
        val innerPadding = 3.dp
        val segmentWidth = (maxWidth - innerPadding * 2) / 3f
        val targetOffset = segmentWidth * selectedIndex.toFloat()
        val animatedOffset by animateDpAsState(
            targetValue = targetOffset,
            animationSpec = tween(220, easing = ControlRoomEase),
            label = "rolePill"
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Box(
                modifier = Modifier
                    .offset(x = animatedOffset)
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .shadow(
                        elevation = 4.dp,
                        shape = RoundedCornerShape(7.dp),
                        spotColor = tokens.primary.copy(alpha = 0.35f)
                    )
                    .clip(RoundedCornerShape(7.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(tokens.primary, tokens.primaryVariant)
                        )
                    )
            )
            Row(modifier = Modifier.fillMaxSize()) {
                roles.forEachIndexed { index, role ->
                    RoleSegment(
                        label = role.label,
                        selected = selectedIndex == index,
                        onClick = { onSelected(index) },
                        tokens = tokens,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun RoleSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tokens: BmaxTokens,
    modifier: Modifier = Modifier
) {
    val textColor by animateColorAsState(
        targetValue = if (selected) tokens.onPrimary else tokens.textSecondary,
        animationSpec = tween(180, easing = ControlRoomEase),
        label = "roleText"
    )
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun ControlRoomField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    leadingIcon: ImageVector,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    tokens: BmaxTokens,
    modifier: Modifier = Modifier,
    isPassword: Boolean = false,
    passwordVisible: Boolean = false,
    onTogglePassword: (() -> Unit)? = null,
    testTag: String? = null
) {
    var focused by remember { mutableStateOf(false) }
    val floating = focused || value.isNotEmpty()
    val shape = RoundedCornerShape(11.dp)

    val labelAlpha by animateFloatAsState(
        targetValue = if (floating) 1f else 0f,
        animationSpec = tween(160, easing = ControlRoomEase),
        label = "fieldLabel"
    )
    val placeholderAlpha by animateFloatAsState(
        targetValue = if (floating) 0f else 1f,
        animationSpec = tween(160, easing = ControlRoomEase),
        label = "fieldPlaceholder"
    )
    val borderColor by animateColorAsState(
        targetValue = if (focused) tokens.primary else tokens.border,
        animationSpec = tween(160, easing = ControlRoomEase),
        label = "fieldBorder"
    )
    val iconColor by animateColorAsState(
        targetValue = if (focused) tokens.primary else tokens.textSecondary,
        animationSpec = tween(160, easing = ControlRoomEase),
        label = "fieldIcon"
    )
    val containerColor by animateColorAsState(
        targetValue = if (focused) tokens.surface else tokens.surfaceVariant.copy(alpha = 0.55f),
        animationSpec = tween(160, easing = ControlRoomEase),
        label = "fieldContainer"
    )
    val glowElevation by animateDpAsState(
        targetValue = if (focused) 8.dp else 0.dp,
        animationSpec = tween(160, easing = ControlRoomEase),
        label = "fieldGlow"
    )

    val fieldTagModifier = if (testTag != null) {
        Modifier.testTag(testTag)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .shadow(
                elevation = glowElevation,
                shape = shape,
                clip = false,
                ambientColor = tokens.primary.copy(alpha = 0.10f),
                spotColor = tokens.primary.copy(alpha = 0.22f)
            )
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
    ) {
        Icon(
            imageVector = leadingIcon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 13.dp)
                .size(18.dp)
        )

        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = 40.dp,
                    end = if (isPassword) 44.dp else 14.dp
                )
                .onFocusChanged { focused = it.isFocused }
                .then(fieldTagModifier),
            textStyle = TextStyle(
                color = tokens.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            ),
            cursorBrush = SolidColor(tokens.primary),
            visualTransformation = if (isPassword && !passwordVisible) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            singleLine = true,
            decorationBox = { innerTextField ->
                Box(modifier = Modifier.fillMaxSize()) {
                    Text(
                        text = label,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(top = 7.dp)
                            .alpha(labelAlpha),
                        color = if (focused) tokens.primary else tokens.textSecondary,
                        fontSize = 7.sp,
                        letterSpacing = 0.05.sp,
                        maxLines = 1
                    )
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (value.isEmpty()) {
                            Text(
                                text = label,
                                modifier = Modifier.alpha(placeholderAlpha),
                                color = tokens.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                        Box(modifier = Modifier.fillMaxWidth()) {
                            innerTextField()
                        }
                    }
                }
            }
        )

        if (isPassword && onTogglePassword != null) {
            IconButton(
                onClick = onTogglePassword,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(40.dp)
                    .testTag("button_toggle_password")
            ) {
                Icon(
                    imageVector = if (passwordVisible) {
                        Icons.Default.Visibility
                    } else {
                        Icons.Default.VisibilityOff
                    },
                    contentDescription = if (passwordVisible) {
                        "Sembunyikan password"
                    } else {
                        "Tampilkan password"
                    },
                    tint = tokens.textSecondary,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

@Composable
private fun LoginSubmitButton(
    isLoading: Boolean,
    onClick: () -> Unit,
    tokens: BmaxTokens
) {
    Button(
        onClick = onClick,
        enabled = !isLoading,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .shadow(
                elevation = 8.dp,
                shape = RoundedCornerShape(10.dp),
                spotColor = tokens.primary.copy(alpha = 0.28f)
            )
            .testTag("login_submit_button"),
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = tokens.onPrimary,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = tokens.onPrimary
        ),
        contentPadding = PaddingValues(0.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(10.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(tokens.primary, tokens.primaryVariant)
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Crossfade(
                targetState = isLoading,
                animationSpec = tween(180, easing = ControlRoomEase),
                label = "loginButton"
            ) { loading ->
                if (loading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            color = tokens.onPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Memverifikasi…",
                            color = tokens.onPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "Masuk",
                            color = tokens.onPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.5.sp
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = tokens.onPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
            if (isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(2.dp),
                    color = tokens.onPrimary.copy(alpha = 0.7f),
                    trackColor = Color.Transparent
                )
            }
        }
    }
}

@Composable
private fun ServerStatusLine(
    status: ServerConnectionStatus,
    tokens: BmaxTokens
) {
    val color = statusColor(status, tokens)
    val label = when (status) {
        ServerConnectionStatus.ONLINE -> "TERHUBUNG KE SERVER"
        ServerConnectionStatus.OFFLINE -> "SERVER TIDAK TERJANGKAU"
        ServerConnectionStatus.CHECKING -> "MEMERIKSA SERVER…"
    }
    val rightLabel = when (status) {
        ServerConnectionStatus.ONLINE -> "LIVE"
        ServerConnectionStatus.OFFLINE -> "OFF"
        ServerConnectionStatus.CHECKING -> "..."
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
            .testTag("server_status_banner"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(4.5.dp)
                    .clip(CircleShape)
                    .background(color)
            )
        }
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 6.8.sp,
            letterSpacing = 0.05.sp,
            maxLines = 1
        )
        Spacer(modifier = Modifier.weight(1f))
        SignalBars(
            color = color,
            tokens = tokens,
            active = status == ServerConnectionStatus.ONLINE
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = rightLabel,
            color = tokens.textSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 6.2.sp,
            letterSpacing = 0.08.sp
        )
    }
}

private fun statusColor(status: ServerConnectionStatus, tokens: BmaxTokens): Color =
    when (status) {
        ServerConnectionStatus.ONLINE -> tokens.success
        ServerConnectionStatus.OFFLINE -> tokens.danger
        ServerConnectionStatus.CHECKING -> tokens.textSecondary
    }
