package com.example.ppob.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.BmaxBodyFontFamily
import com.example.ui.theme.BmaxHeadingFontFamily

// ---------------------------------------------------------------------------
// Palet & tipografi PPOB
// ---------------------------------------------------------------------------

internal val PpobNavy = Color(0xFF0A1A3A)
internal val PpobBlue = Color(0xFF1A56DB)
internal val PpobSky = Color(0xFF0EA5E9)
internal val PpobGold = Color(0xFFF5B301)
internal val PpobTeal = Color(0xFF0E9F6E)
internal val PpobViolet = Color(0xFF6D4AFF)
internal val PpobDanger = Color(0xFFDC2626)

internal fun ppobHeading(
    size: TextUnit,
    weight: FontWeight = FontWeight.Bold,
    color: Color = Color.Unspecified,
    letterSpacing: TextUnit = 0.sp,
    lineHeight: TextUnit = TextUnit.Unspecified
): TextStyle = TextStyle(
    fontFamily = BmaxHeadingFontFamily,
    fontSize = size,
    fontWeight = weight,
    color = color,
    letterSpacing = letterSpacing,
    lineHeight = lineHeight
)

internal fun ppobBody(
    size: TextUnit,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Color.Unspecified,
    letterSpacing: TextUnit = 0.sp,
    lineHeight: TextUnit = TextUnit.Unspecified
): TextStyle = TextStyle(
    fontFamily = BmaxBodyFontFamily,
    fontSize = size,
    fontWeight = weight,
    color = color,
    letterSpacing = letterSpacing,
    lineHeight = lineHeight
)

/** Angka rupiah memakai Manrope + tabular figures agar rapi sejajar. */
internal fun ppobMoney(
    size: TextUnit,
    weight: FontWeight = FontWeight.Bold,
    color: Color = Color.Unspecified
): TextStyle = TextStyle(
    fontFamily = BmaxHeadingFontFamily,
    fontSize = size,
    fontWeight = weight,
    color = color,
    fontFeatureSettings = "tnum"
)

// ---------------------------------------------------------------------------
// Komponen bersama
// ---------------------------------------------------------------------------

@Composable
internal fun PpobTopBar(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "Kembali",
                tint = MaterialTheme.colorScheme.onBackground
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = ppobHeading(18.sp, FontWeight.Bold, MaterialTheme.colorScheme.onBackground, letterSpacing = (-0.2).sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = ppobBody(10.5.sp, FontWeight.Medium, MaterialTheme.colorScheme.onSurfaceVariant),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        trailing()
    }
}

@Composable
internal fun PpobCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    backgroundColor: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    val base = if (onClick != null) modifier.clip(shape).clickable(onClick = onClick) else modifier
    Surface(
        modifier = base,
        shape = shape,
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 1.dp
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

@Composable
internal fun PpobIconBadge(
    icon: ImageVector,
    tint: Color,
    size: Dp = 44.dp,
    iconSize: Dp = 22.dp,
    containerAlpha: Float = 0.12f
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(tint.copy(alpha = containerAlpha))
            .border(0.8.dp, tint.copy(alpha = 0.22f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
internal fun PpobSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    Text(
        text = text.uppercase(),
        style = ppobHeading(10.5.sp, FontWeight.Bold, color, letterSpacing = 1.1.sp),
        modifier = modifier
    )
}

@Composable
internal fun PpobGradientButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    colors: List<Color> = listOf(PpobBlue, PpobSky)
) {
    val shape = RoundedCornerShape(16.dp)
    val contentColor = if (enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(
                if (enabled) Brush.horizontalGradient(colors)
                else SolidColor(MaterialTheme.colorScheme.surfaceVariant)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text = text, style = ppobHeading(14.sp, FontWeight.SemiBold, contentColor))
        }
    }
}

@Composable
internal fun PpobPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(99.dp))
            .background(if (filled) color else color.copy(alpha = 0.12f))
            .border(0.7.dp, color.copy(alpha = if (filled) 0f else 0.25f), RoundedCornerShape(99.dp))
            .padding(horizontal = 9.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = ppobBody(9.5.sp, FontWeight.Bold, if (filled) Color.White else color),
            maxLines = 1
        )
    }
}

@Composable
internal fun PpobInfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    bold: Boolean = false,
    valueStyle: TextStyle? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = ppobBody(11.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = valueStyle ?: if (bold) {
                ppobMoney(15.sp, FontWeight.Bold, valueColor)
            } else {
                ppobBody(12.sp, FontWeight.SemiBold, valueColor)
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal enum class PpobTone { INFO, SUCCESS, WARNING, DANGER }

@Composable
internal fun PpobNotice(
    text: String,
    tone: PpobTone,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val color = when (tone) {
        PpobTone.INFO -> PpobBlue
        PpobTone.SUCCESS -> PpobTeal
        PpobTone.WARNING -> Color(0xFFB45309)
        PpobTone.DANGER -> PpobDanger
    }
    val icon = when (tone) {
        PpobTone.INFO -> Icons.Outlined.Info
        PpobTone.SUCCESS -> Icons.Outlined.CheckCircle
        PpobTone.WARNING -> Icons.Outlined.WarningAmber
        PpobTone.DANGER -> Icons.Outlined.ErrorOutline
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = color.copy(alpha = 0.07f),
        border = BorderStroke(0.8.dp, color.copy(alpha = 0.28f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                style = ppobBody(11.sp, FontWeight.Medium, MaterialTheme.colorScheme.onSurface, lineHeight = 15.sp),
                modifier = Modifier.weight(1f)
            )
            if (onAction != null && actionLabel != null) {
                TextButton(onClick = onAction) {
                    Text(actionLabel, style = ppobBody(11.sp, FontWeight.Bold, color))
                }
            }
        }
    }
}

@Composable
internal fun PpobLoading(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.2.dp, color = PpobBlue)
    }
}

@Composable
internal fun PpobEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        PpobIconBadge(icon = icon, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 52.dp, iconSize = 24.dp, containerAlpha = 0.08f)
        Spacer(Modifier.heightIn(min = 8.dp))
        Text(title, style = ppobHeading(13.sp, FontWeight.SemiBold, MaterialTheme.colorScheme.onSurface))
        Text(
            subtitle,
            style = ppobBody(11.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(top = 2.dp, start = 12.dp, end = 12.dp)
        )
    }
}
