package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.data.repository.AppThemeMode

/**
 * BMAX SUPERAPPS — GLOBAL THEME SYSTEM
 * ====================================
 * Three adaptive themes driven by [AppThemeMode]:
 *
 *  - DARK            → dark navy + Electric Blue Glass (default)
 *  - LIGHT           → clean bright glass, indoor
 *  - OUTDOOR         → maximum-contrast light for direct sunlight
 *
 * Every colour a screen paints must come from [MaterialTheme.colorScheme] or
 * from [bmaxTokens]. No screen should branch on `isDark`; semantic tokens make
 * all three themes work from the same UI code.
 */

/** True for the DARK theme. Prefer [bmaxTokens] semantic tokens over this flag. */
val LocalIsDarkTheme = staticCompositionLocalOf { true }

/** The active semantic token set. */
val LocalActiveThemeMode = staticCompositionLocalOf { AppThemeMode.DARK }

/** True for the high-contrast OUTDOOR theme. */
val LocalIsOutdoorTheme = staticCompositionLocalOf { false }

private fun colorSchemeFrom(t: BmaxTokens): ColorScheme {
    val builder = if (t.isDark) {
        darkColorScheme(
            primary = t.primary, onPrimary = t.onPrimary,
            primaryContainer = t.primaryContainer, onPrimaryContainer = t.onPrimaryContainer,
            secondary = t.secondary, onSecondary = t.onSecondary,
            secondaryContainer = t.selectedContainer, onSecondaryContainer = t.onSelectedContainer,
            tertiary = t.accent, onTertiary = t.onAccent,
            background = t.background, onBackground = t.textPrimary,
            surface = t.surface, onSurface = t.textPrimary,
            surfaceVariant = t.surfaceVariant, onSurfaceVariant = t.textSecondary,
            outline = t.border, outlineVariant = t.divider,
            error = t.danger, onError = t.onDanger
        )
    } else {
        lightColorScheme(
            primary = t.primary, onPrimary = t.onPrimary,
            primaryContainer = t.primaryContainer, onPrimaryContainer = t.onPrimaryContainer,
            secondary = t.secondary, onSecondary = t.onSecondary,
            secondaryContainer = t.selectedContainer, onSecondaryContainer = t.onSelectedContainer,
            tertiary = t.accent, onTertiary = t.onAccent,
            background = t.background, onBackground = t.textPrimary,
            surface = t.surface, onSurface = t.textPrimary,
            surfaceVariant = t.surfaceVariant, onSurfaceVariant = t.textSecondary,
            outline = t.border, outlineVariant = t.divider,
            error = t.danger, onError = t.onDanger
        )
    }
    return builder.copy(
        surfaceContainerLowest = t.background,
        surfaceContainerLow = t.surface,
        surfaceContainer = t.card,
        surfaceContainerHigh = t.surfaceVariant,
        surfaceContainerHighest = t.surfaceVariant,
        inverseSurface = t.textPrimary,
        inverseOnSurface = t.background,
        inversePrimary = t.accent,
        onSurfaceVariant = t.textSecondary
    )
}

/** Resolves the token set for a given theme mode (SYSTEM follows the OS). */
@Composable
fun bmaxTokensFor(mode: AppThemeMode): BmaxTokens = when (mode) {
    AppThemeMode.DARK -> BmaxDarkTokens
    AppThemeMode.LIGHT -> BmaxLightTokens
    AppThemeMode.OUTDOOR -> BmaxOutdoorTokens
    AppThemeMode.SYSTEM -> if (isSystemInDarkTheme()) BmaxDarkTokens else BmaxLightTokens
}

/** Page background gradient. Theme-aware (dark navy / bright / solid). */
@Composable
fun bmaxPageBackgroundBrush(): Brush = bmaxTokens().pageGradient

/** Electric Blue Glass card brush — adaptively opaque per theme. */
@Composable
fun bmaxGlassCardBrush(): Brush {
    val t = bmaxTokens()
    return Brush.verticalGradient(
        listOf(
            t.card.copy(alpha = t.glassAlpha),
            t.cardElevated.copy(alpha = t.glassAlpha)
        )
    )
}

@Composable
fun bmaxGlassContainerColor(): Color = bmaxTokens().card

@Composable
fun bmaxGlassBorderColor(): Color = bmaxTokens().glassBorder

@Composable
fun BmaxTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    darkTheme: Boolean = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.OUTDOOR -> false
    },
    content: @Composable () -> Unit
) {
    val tokens = if (themeMode == AppThemeMode.DARK && darkTheme) {
        BmaxDarkTokens
    } else {
        bmaxTokensFor(themeMode)
    }
    val colorScheme = colorSchemeFrom(tokens)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = tokens.statusBar.toArgb()
            window.navigationBarColor = tokens.navigationBar.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !tokens.isDark
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !tokens.isDark
        }
    }

    CompositionLocalProvider(
        LocalIsDarkTheme provides tokens.isDark,
        LocalIsOutdoorTheme provides tokens.isOutdoor,
        LocalActiveThemeMode provides themeMode,
        LocalBmaxTokens provides tokens
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}
