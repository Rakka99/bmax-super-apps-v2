package com.example.ui.screens.splash

import android.animation.ValueAnimator
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.ui.theme.bmaxTokens
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val SplashEase = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** Durasi splash statis (reduce motion) — sama dengan perilaku splash sebelumnya. */
private const val SPLASH_STATIC_MS = 650L

/** Jeda setelah beat terakhir sebelum startup melanjutkan ke pemeriksaan sesi. */
private const val SPLASH_END_HOLD_MS = 120L

/**
 * SPLASH — "METER PULSE"
 *
 * Satu ide gerak: garis meter tergambar, berubah menjadi monogram bolt, lalu wordmark
 * terungkap. Tidak ada loop/glow. Visual memakai token tema (DARK/LIGHT/OUTDOOR).
 *
 * Alur startup TIDAK berubah: fungsi ini tetap memanggil [onSplashComplete] satu kali,
 * lalu MainActivity yang menentukan login/main berdasarkan sesi. Saat "reduce motion"
 * aktif, splash langsung menampilkan frame akhir dan memanggil callback pada durasi
 * yang sama dengan splash lama (650 ms).
 */
@Composable
fun SplashScreen(
    onSplashComplete: () -> Unit
) {
    val context = LocalContext.current
    val tokens = bmaxTokens()
    val reduceMotion = remember(context) { shouldReduceMotion(context) }

    val chromeAlpha = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val lineProgress = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val boltProgress = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val wordmarkReveal = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val submarkReveal = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val detailAlpha = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val statusProgress = remember { Animatable(if (reduceMotion) 1f else 0f) }

    LaunchedEffect(Unit) {
        if (reduceMotion) {
            delay(SPLASH_STATIC_MS)
            onSplashComplete()
            return@LaunchedEffect
        }

        // Timeline ±1,34 detik. coroutineScope menunggu beat terpanjang selesai,
        // lalu beri jeda singkat sebelum startup melanjutkan.
        coroutineScope {
            launch {
                chromeAlpha.animateTo(1f, tween(320, easing = SplashEase))
            }
            launch {
                lineProgress.animateTo(1f, tween(440, easing = SplashEase))
            }
            launch {
                delay(280)
                boltProgress.animateTo(1f, tween(420, easing = SplashEase))
            }
            launch {
                delay(520)
                wordmarkReveal.animateTo(1f, tween(460, easing = SplashEase))
            }
            launch {
                delay(660)
                submarkReveal.animateTo(1f, tween(380, easing = SplashEase))
            }
            launch {
                delay(780)
                detailAlpha.animateTo(1f, tween(320, easing = SplashEase))
            }
            launch {
                delay(880)
                statusProgress.animateTo(1f, tween(460, easing = SplashEase))
            }
        }
        delay(SPLASH_END_HOLD_MS)
        onSplashComplete()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.background)
            .drawBehind {
                // Grid teknis 32dp + vignette tipis; warnanya mengikuti tema.
                val step = 32.dp.toPx()
                val gridColor = tokens.border.copy(alpha = 0.38f)
                var x = 0f
                while (x <= size.width) {
                    drawLine(
                        color = gridColor,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1.dp.toPx()
                    )
                    x += step
                }
                var y = 0f
                while (y <= size.height) {
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx()
                    )
                    y += step
                }
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.Transparent,
                            tokens.background.copy(alpha = 0.92f)
                        ),
                        center = Offset(size.width / 2f, size.height * 0.42f),
                        radius = size.maxDimension * 0.72f
                    )
                )
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 10.dp)
                    .alpha(chromeAlpha.value),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                SplashMono("BMAX / BOOT", tokens.textSecondary)
                SplashMono("SEQ 01", tokens.textSecondary)
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 288.dp)
                        .fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(lineProgress.value),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        SplashMono("PULSE", tokens.textSecondary)
                        SplashMono("kWh / 2026.11", tokens.textSecondary)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    MeterPulse(
                        lineProgress = lineProgress.value,
                        boltProgress = boltProgress.value,
                        lineColor = tokens.brandPlnYellow,
                        mutedColor = tokens.textSecondary,
                        gridColor = tokens.border
                    )
                }

                Text(
                    text = "BMAX",
                    modifier = Modifier.drawWithContent {
                        clipRect(
                            right = size.width * wordmarkReveal.value
                        ) {
                            this@drawWithContent.drawContent()
                        }
                    },
                    color = tokens.textPrimary,
                    fontSize = 48.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 4.sp
                )

                Text(
                    text = "SUPER APPS",
                    modifier = Modifier.drawWithContent {
                        clipRect(
                            right = size.width * submarkReveal.value
                        ) {
                            this@drawWithContent.drawContent()
                        }
                    },
                    color = tokens.primary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 4.sp
                )

                Text(
                    text = "Biller Monitoring & Analytics Xperience",
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .alpha(detailAlpha.value),
                    color = tokens.textSecondary,
                    fontSize = 10.sp
                )

                Spacer(modifier = Modifier.height(30.dp))

                Column(
                    modifier = Modifier
                        .width(172.dp)
                        .alpha(detailAlpha.value)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        SplashMono("Menyiapkan data tagihan", tokens.textSecondary)
                        SplashMono(
                            text = "${(statusProgress.value * 100).roundToInt()}%",
                            // Kuning murni terlalu kontras-rendah sebagai teks di tema terang;
                            // di dark tetap memakai aksen PLN.
                            color = if (tokens.isDark) tokens.brandPlnYellow else tokens.warning
                        )
                    }
                    Spacer(modifier = Modifier.height(7.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(tokens.border)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(statusProgress.value.coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .background(tokens.brandPlnYellow)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp)
                    .alpha(detailAlpha.value),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                SplashMono("Kerja sama dengan", tokens.textSecondary)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(tokens.surface)
                        .border(1.dp, tokens.border, RoundedCornerShape(9.dp))
                        .padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(21.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(tokens.brandPlnYellow),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.FlashOn,
                            contentDescription = null,
                            tint = tokens.brandPlnRed,
                            modifier = Modifier.size(14.dp)
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 3.dp)
                                .width(12.dp)
                                .height(1.5.dp)
                                .background(tokens.primary)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "PLN Electricity Services",
                        color = tokens.textPrimary,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(7.dp))
                SplashMono("v${BuildConfig.VERSION_NAME}", tokens.textSecondary)
            }
        }
    }
}

/**
 * Garis meter + monogram bolt. Koordinat memakai proporsi kanvas agar tetap proporsional
 * di layar kecil; tidak ada aset gambar sehingga tema apa pun memakai warna token.
 */
@Composable
private fun MeterPulse(
    lineProgress: Float,
    boltProgress: Float,
    lineColor: Color,
    mutedColor: Color,
    gridColor: Color
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(138.dp)
    ) {
        val w = size.width
        val h = size.height
        val baselineY = h * 0.64f
        val dash = PathEffect.dashPathEffect(
            floatArrayOf(2.dp.toPx(), 5.dp.toPx()),
            0f
        )

        // Baseline putus-putus.
        drawLine(
            color = gridColor,
            start = Offset(w * 0.02f, baselineY),
            end = Offset(w * 0.98f, baselineY),
            strokeWidth = 1.dp.toPx(),
            pathEffect = dash
        )

        // Tick meter.
        listOf(0.15f to 0.09f, 0.25f to 0.14f, 0.35f to 0.09f).forEach { (fraction, half) ->
            drawLine(
                color = mutedColor.copy(alpha = 0.6f * lineProgress),
                start = Offset(w * fraction, baselineY - h * half),
                end = Offset(w * fraction, baselineY + h * half),
                strokeWidth = 1.dp.toPx()
            )
        }

        // Garis pulse: digambar bertahap dengan PathMeasure.
        val pulse = Path().apply {
            moveTo(w * 0.02f, baselineY)
            lineTo(w * 0.27f, baselineY)
            lineTo(w * 0.315f, h * 0.44f)
            lineTo(w * 0.36f, h * 0.82f)
            lineTo(w * 0.405f, baselineY)
            lineTo(w * 0.62f, baselineY)
        }
        if (lineProgress > 0f) {
            val measure = PathMeasure()
            measure.setPath(pulse, false)
            val segment = Path()
            measure.getSegment(
                startDistance = 0f,
                stopDistance = measure.length * lineProgress,
                destination = segment,
                startWithMoveTo = true
            )
            drawPath(
                path = segment,
                color = lineColor,
                style = Stroke(
                    width = 2.4.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }

        // Penghubung ke monogram.
        drawLine(
            color = lineColor.copy(alpha = 0.8f * lineProgress),
            start = Offset(w * 0.62f, baselineY),
            end = Offset(w * 0.70f, baselineY),
            strokeWidth = 1.dp.toPx(),
            pathEffect = dash
        )

        // Monogram bolt + glow tipis. Scale/rotasi halus, tanpa bounce.
        if (boltProgress > 0f) {
            val bolt = Path().apply {
                moveTo(w * 0.815f, h * 0.28f)
                lineTo(w * 0.705f, h * 0.58f)
                lineTo(w * 0.785f, h * 0.58f)
                lineTo(w * 0.745f, h * 0.84f)
                lineTo(w * 0.875f, h * 0.50f)
                lineTo(w * 0.795f, h * 0.50f)
                close()
            }
            val scale = 0.72f + 0.28f * boltProgress
            val pivot = Offset(w * 0.79f, h * 0.56f)
            withTransform({
                scale(scale, scale, pivot)
                rotate(-7f + 7f * boltProgress, pivot)
            }) {
                drawPath(
                    path = bolt,
                    color = lineColor.copy(alpha = 0.18f * boltProgress),
                    style = Stroke(width = 7.dp.toPx(), join = StrokeJoin.Round)
                )
                drawPath(
                    path = bolt,
                    color = lineColor.copy(alpha = boltProgress),
                    style = Fill
                )
            }
        }
    }
}

@Composable
private fun SplashMono(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        fontFamily = FontFamily.Monospace,
        fontSize = 6.5.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 1.sp
    )
}

/**
 * Reduce motion = animator duration scale 0 / animator dimatikan.
 * Splash tetap tampil 650 ms seperti perilaku lama, tetapi langsung pada frame akhir.
 */
private fun shouldReduceMotion(context: android.content.Context): Boolean {
    val animatorsEnabled = ValueAnimator.areAnimatorsEnabled()
    val durationScale = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
    }.getOrDefault(1f)
    return !animatorsEnabled || durationScale <= 0f
}
