package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.bmaxGlassCardBrush
import com.example.ui.theme.bmaxTokens
import java.util.Locale
import kotlin.math.roundToInt

/**
 * CIRREL GLASS COMPONENTS — kartu kaca dengan border gradient, ring progres, dan angka tabular.
 *
 * Semua warna dibaca dari token Bmax (DARK / LIGHT / OUTDOOR), bukan literal. Di tema Outdoor
 * bayangan/glow dimatikan dan latar menjadi solid karena `glassAlpha = 1.0`.
 */

/** Font feature untuk angka tabular (lebar digit seragam, tidak "bergeser" saat berubah). */
const val CIRREL_TABULAR_FEATURES = "'tnum' 1"

/** Salinan TextStyle dengan angka tabular aktif. */
fun TextStyle.withCirrelTabularFigures(): TextStyle =
    copy(fontFeatureSettings = CIRREL_TABULAR_FEATURES)

/**
 * Kartu glass bergaya Cirrel: latar gradient kaca, border gradient (highlight putih di kiri-atas
 * lalu aksen biru di kanan-bawah), dan shadow glow tipis. Ketuk kartu bila [onClick] diberikan.
 *
 * @param cornerRadius 26.dp mengikuti kartu Cirrel; bisa diperkecil untuk kartu ringkas.
 * @param contentPadding padding dalam kartu (default 18.dp).
 */
@Composable
fun CirrelGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 26.dp,
    contentPadding: Dp = 18.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val tokens = bmaxTokens()
    val shape = RoundedCornerShape(cornerRadius)
    val topHighlight = if (tokens.isDark) {
        Color.White.copy(alpha = 0.38f)
    } else {
        tokens.primary.copy(alpha = 0.32f)
    }
    val borderBrush = Brush.linearGradient(
        listOf(
            topHighlight,
            tokens.glassBorderStrong.copy(alpha = 0.26f),
            Color.Transparent,
            tokens.primary.copy(alpha = 0.28f)
        )
    )
    val elevation = if (tokens.isOutdoor) 2.dp else 8.dp

    var card = modifier
        .shadow(
            elevation = elevation,
            shape = shape,
            spotColor = tokens.glassShadowGlow,
            ambientColor = tokens.glassShadowAmbient
        )
        .clip(shape)
        .background(bmaxGlassCardBrush(), shape)
        .border(width = 1.dp, brush = borderBrush, shape = shape)
    if (onClick != null) {
        card = card.clickable { onClick() }
    }

    Column(modifier = card.padding(contentPadding), content = content)
}

/**
 * Ring progres dengan busur track dan gradient sweep yang beranimasi.
 *
 * @param progress 0f..1f (dijepit otomatis).
 * @param colors warna busur; default success → secondary. Warna pertama dipakai untuk angka.
 * @param animationDurationMs 0 = tanpa animasi (langsung snap, mengikuti mode hemat baterai).
 * @param label teks kecil di bawah persentase (mis. "TERKOLEKSI"); null = hanya persentase.
 * @param percentDecimals jumlah desimal persentase di tengah ring; 0 = bilangan bulat.
 * @param content slot kustom di tengah ring; bila null dipakai persentase + label tabular.
 */
@Composable
fun CirrelProgressRing(
    progress: Float,
    modifier: Modifier = Modifier.size(96.dp),
    ringWidth: Dp = 10.dp,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    colors: List<Color>? = null,
    animationDurationMs: Long = 600L,
    label: String? = null,
    percentDecimals: Int = 0,
    content: (@Composable BoxScope.() -> Unit)? = null
) {
    val tokens = bmaxTokens()
    val palette = colors?.takeIf { it.isNotEmpty() } ?: listOf(tokens.success, tokens.secondary)
    val target = progress.coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = target,
        animationSpec = if (animationDurationMs > 0L) {
            tween(durationMillis = animationDurationMs.toInt())
        } else {
            snap()
        },
        label = "cirrel_progress_ring"
    )

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(ringWidth / 2f)
        ) {
            val stroke = Stroke(width = ringWidth.toPx(), cap = StrokeCap.Round)
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = stroke
            )
            if (animated > 0f) {
                // Ulangi warna pertama di ujung sweep agar tidak ada "jahitan" di titik 360°.
                val sweepPalette = if (palette.size > 1) palette + palette.first() else palette
                rotate(-90f) {
                    drawArc(
                        brush = Brush.sweepGradient(sweepPalette),
                        startAngle = 0f,
                        sweepAngle = 360f * animated,
                        useCenter = false,
                        style = stroke
                    )
                }
            }
        }

        if (content != null) {
            content.invoke(this)
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CirrelTabularNumber(
                    text = if (percentDecimals > 0) {
                        String.format(
                            Locale("id", "ID"),
                            "%.${percentDecimals}f%%",
                            animated * 100f
                        )
                    } else {
                        "${(animated * 100f).roundToInt()}%"
                    },
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.Black,
                        // Satu desimal menambah dua karakter ("22,4%"); ukuran tengah
                        // dikecilkan agar tetap berada di lubang ring 86–92 dp.
                        fontSize = if (percentDecimals > 0) 22.sp else 30.sp,
                        lineHeight = if (percentDecimals > 0) 24.sp else 32.sp
                    ),
                    color = palette.first()
                )
                label?.takeIf { it.isNotBlank() }?.let { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            letterSpacing = 0.4.sp
                        ),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Teks angka dengan angka tabular aktif. Dipakai untuk nominal, persentase, dan KPI agar digit
 * tidak bergeser ketika nilainya berubah (Realtime/pull-to-refresh).
 */
@Composable
fun CirrelTabularNumber(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleLarge,
    color: Color = MaterialTheme.colorScheme.onSurface,
    maxLines: Int = 1,
    textAlign: TextAlign? = null
) {
    Text(
        text = text,
        modifier = modifier,
        style = style.withCirrelTabularFigures(),
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        textAlign = textAlign
    )
}
