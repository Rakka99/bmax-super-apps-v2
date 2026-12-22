package com.example.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.bmaxGlassCardBrush
import com.example.ui.theme.bmaxTokens
import com.example.ui.theme.BmaxTokens

/**
 * BMAX SUPERAPPS — THEME-AWARE COMPONENT SYSTEM
 * =============================================
 * Every component here reads semantic tokens only, so DARK / LIGHT / OUTDOOR
 * all render correctly without any per-screen colour branching.
 */

// ---------------------------------------------------------------------------
// Containers
// ---------------------------------------------------------------------------

/** Electric Blue Glass card. Adaptive opacity/blur/elevation per theme. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    borderColor: Color? = null,
    backgroundColor: Color? = null,
    brush: Brush? = null,
    elevation: Dp? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val t = bmaxTokens()
    val shape = RoundedCornerShape(cornerRadius)
    val resolvedBrush = brush ?: bmaxGlassCardBrush()
    val resolvedBorder = borderColor ?: t.glassBorder
    val resolvedElevation = elevation ?: if (t.isOutdoor) 2.dp else 6.dp
    val glow = if (t.isOutdoor) t.glassShadowAmbient else t.glassShadowGlow

    var m = modifier
        .shadow(elevation = resolvedElevation, shape = shape, spotColor = glow, ambientColor = t.glassShadowAmbient)
        .clip(shape)
        .border(1.dp, resolvedBorder, shape)
    m = if (backgroundColor != null) m.background(backgroundColor, shape) else m.background(resolvedBrush, shape)
    if (onClick != null) m = m.clickable { onClick() }

    Column(modifier = m.padding(16.dp), content = content)
}

/**
 * Statistic tile — the primary Dashboard/Monitoring building block.
 */
@Composable
fun StatCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Color? = null,
    trend: String? = null,
    trendPositive: Boolean = true,
    onClick: (() -> Unit)? = null
) {
    val t = bmaxTokens()
    val tone = accent ?: t.primary
    GlassCard(
        modifier = modifier.testTag("stat_card"),
        cornerRadius = 18.dp,
        onClick = onClick
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(tone.copy(alpha = if (t.isOutdoor) 0.14f else 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = tone, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    color = t.textSecondary,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium.copy(
                color = t.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (trend != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = trend,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = if (trendPositive) t.success else t.danger,
                    fontWeight = FontWeight.SemiBold
                ),
                maxLines = 1
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Status
// ---------------------------------------------------------------------------

/** Semantic status of a badge — mapped to tokens, never to literals. */
enum class BmaxStatusTone { SUCCESS, WARNING, DANGER, INFO, NEUTRAL, PRIMARY }

@Composable
fun statusToneColor(tone: BmaxStatusTone): Pair<Color, Color> {
    val t = bmaxTokens()
    return when (tone) {
        BmaxStatusTone.SUCCESS -> t.success to t.successContainer
        BmaxStatusTone.WARNING -> t.warning to t.warningContainer
        BmaxStatusTone.DANGER -> t.danger to t.dangerContainer
        BmaxStatusTone.INFO -> t.info to t.infoContainer
        BmaxStatusTone.PRIMARY -> t.primary to t.primaryContainer
        BmaxStatusTone.NEUTRAL -> t.textSecondary to t.surfaceVariant
    }
}

/**
 * Maps a business status string (Indonesian billing vocabulary) onto a
 * semantic tone. Single place where status→meaning lives, so every screen
 * stays consistent and theme-agnostic.
 */
fun statusToneOf(raw: String?): BmaxStatusTone = when (raw?.trim()?.uppercase()) {
    "PAID", "LUNAS", "SUDAH BAYAR", "SELESAI", "AKTIF", "SUCCESS", "BERHASIL" -> BmaxStatusTone.SUCCESS
    "UNPAID", "BELUM BAYAR", "TUNGGAKAN", "GAGAL", "DITOLAK", "TIDAK_DITEMUI" -> BmaxStatusTone.DANGER
    "JATUH TEMPO", "PENDING", "MENUNGGU", "BELUM_DIKUNJUNGI", "PROSES" -> BmaxStatusTone.WARNING
    "DIKUNJUNGI", "ONLINE", "API" -> BmaxStatusTone.INFO
    else -> BmaxStatusTone.NEUTRAL
}

/** Theme-aware status badge. Reads a tone; never a raw colour. */
@Composable
fun StatusBadge(
    text: String,
    modifier: Modifier = Modifier,
    tone: BmaxStatusTone = statusToneOf(text),
    leadingIcon: ImageVector? = null
) {
    val tokens = bmaxTokens()
    val (fg, bg) = statusToneColor(tone)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(100.dp))
            .background(if (tokens.isOutdoor) bg else fg.copy(alpha = 0.16f))
            .border(1.dp, fg.copy(alpha = if (tokens.isOutdoor) 0.55f else 0.35f), RoundedCornerShape(100.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, tint = fg, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                color = fg,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp
            ),
            maxLines = 1
        )
    }
}

/** Convenience overload for callers holding a raw status string. */
@Composable
fun StatusBadgeFor(text: String, modifier: Modifier = Modifier) =
    StatusBadge(text = text, modifier = modifier, tone = statusToneOf(text))

// ---------------------------------------------------------------------------
// Buttons
// ---------------------------------------------------------------------------

@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
    tone: BmaxStatusTone = BmaxStatusTone.PRIMARY,
    testTag: String = "glass_button"
) {
    val t = bmaxTokens()
    val (fg, _) = statusToneColor(tone)
    val container = if (tone == BmaxStatusTone.PRIMARY) t.primary else fg
    val content = when (tone) {
        BmaxStatusTone.PRIMARY, BmaxStatusTone.DANGER, BmaxStatusTone.SUCCESS -> t.onPrimary
        else -> fg
    }
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(shape)
            .background(if (enabled) container else t.disabledContainer)
            .border(1.dp, if (enabled) container else t.disabled, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (leadingIcon != null) {
            Icon(
                leadingIcon,
                contentDescription = null,
                tint = if (enabled) content else t.disabledContent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(
                color = if (enabled) content else t.disabledContent,
                fontWeight = FontWeight.Bold
            ),
            maxLines = 1
        )
    }
}

// ---------------------------------------------------------------------------
// States
// ---------------------------------------------------------------------------

@Composable
fun LoadingState(message: String = "Memuat data...", modifier: Modifier = Modifier) {
    val t = bmaxTokens()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp)
            .testTag("loading_state"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(color = t.primary, strokeWidth = 3.dp)
        Spacer(Modifier.height(14.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium.copy(color = t.textSecondary),
            textAlign = TextAlign.Center
        )
    }
}

/** Shimmering skeleton block used by list placeholders. */
@Composable
fun LoadingShimmer(modifier: Modifier = Modifier, height: Dp = 16.dp) {
    val t = bmaxTokens()
    val transition = rememberInfiniteTransition(label = "shimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "shimmerAlpha"
    )
    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(8.dp))
            .alpha(alpha)
            .background(t.surfaceVariant)
    )
}

@Composable
fun EmptyState(
    title: String = "Belum ada data",
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Filled.Inbox
) {
    val t = bmaxTokens()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp)
            .testTag("empty_state"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(t.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = t.textSecondary, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(color = t.textPrimary, fontWeight = FontWeight.SemiBold),
            textAlign = TextAlign.Center
        )
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(color = t.textSecondary),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun ErrorState(
    message: String = "Terjadi kesalahan saat memuat data.",
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null
) {
    val t = bmaxTokens()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp)
            .testTag("error_state"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(t.dangerContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = t.danger, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium.copy(color = t.textPrimary),
            textAlign = TextAlign.Center
        )
        if (onRetry != null) {
            Spacer(Modifier.height(14.dp))
            GlassButton(text = "COBA LAGI", onClick = onRetry, tone = BmaxStatusTone.DANGER, testTag = "retry_button")
        }
    }
}

@Composable
fun OfflineState(message: String = "Mode offline — menampilkan data tersimpan.", modifier: Modifier = Modifier) {
    val t = bmaxTokens()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.warningContainer)
            .border(1.dp, t.warning.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.CloudOff, contentDescription = null, tint = t.onWarningContainer, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall.copy(color = t.onWarningContainer),
            modifier = Modifier.weight(1f)
        )
    }
}

// ---------------------------------------------------------------------------
// Headers
// ---------------------------------------------------------------------------

@Composable
fun PageHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val t = bmaxTokens()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall.copy(
                    color = t.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 22.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(color = t.textSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        actions()
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null
) {
    val t = bmaxTokens()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(
                    color = t.primary,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    fontSize = 12.sp
                )
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(color = t.textSecondary, fontSize = 11.sp)
                )
            }
        }
        trailing?.invoke()
    }
}
