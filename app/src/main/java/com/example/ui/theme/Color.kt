package com.example.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// ============================================================================
// BMAX SUPERAPPS — ELECTRIC BLUE GLASS BRAND PALETTE
//
// These are the RAW brand values. They are NOT meant to be used directly in
// screens/components. Screens must read semantic tokens from
// `bmaxTokens()` / MaterialTheme.colorScheme so that DARK, LIGHT and
// OUTDOOR themes can all be served by the same UI code.
//
// This file exists so the token layer (BmaxTokens.kt / Theme.kt) has a single
// source of truth for brand hues.
// ============================================================================

// --- Dark canvas (default theme) -------------------------------------------
val BrandNavy = Color(0xFF0E162A)              // background
val BrandNavySurface = Color(0xFF142033)       // surface / card
val BrandNavyElevated = Color(0xFF1E2A3D)      // elevated surface
val BrandNavyVariant = Color(0xFF1A2740)       // surface variant

// --- Electric blue identity -------------------------------------------------
val BrandPrimary = Color(0xFF1E77FF)           // primary action
val BrandPrimaryDark = Color(0xFF0B5AD9)       // primary pressed / variant
val BrandElectric = Color(0xFF00C6FF)          // electric accent
val BrandAccent = Color(0xFF7C4DFF)            // violet accent
val BrandSky = Color(0xFF38BDF8)               // glow / sky
val BrandTeal = Color(0xFF06B6D4)

// --- Semantic ---------------------------------------------------------------
val BrandSuccess = Color(0xFF22C55E)
val BrandWarning = Color(0xFFFBBF24)
val BrandDanger = Color(0xFFEF4444)
val BrandInfo = Color(0xFF38BDF8)

// --- Dark text --------------------------------------------------------------
val BrandTextPrimary = Color(0xFFFFFFFF)
val BrandTextSecondary = Color(0xFF9AA8BC)
val BrandTextMuted = Color(0xFF6B7A90)

// ============================================================================
// LEGACY ALIASES — retained for source compatibility.
// Prefer `bmaxTokens()` in new code. These are resolved here so the whole app
// keeps compiling while screens migrate to semantic tokens.
// ============================================================================

// Vibrant palette names (legacy) now resolve to the Electric Blue identity.
val VibrantPrimary = BrandPrimary
val VibrantOnPrimary = Color(0xFFFFFFFF)
val VibrantPrimaryContainer = Color(0xFF0B3A78)
val VibrantOnPrimaryContainer = Color(0xFFD6E8FF)
val VibrantDeepPurple = BrandAccent

val VibrantSecondary = BrandElectric
val VibrantOnSecondary = Color(0xFF04283A)
val VibrantSecondaryContainer = Color(0xFF0E3550)
val VibrantOnSecondaryContainer = Color(0xFFCDEBFF)

val VibrantBackground = BrandNavy
val VibrantSurface = BrandNavySurface
val VibrantSurfaceContainer = BrandNavyElevated
val VibrantSurfaceVariant = BrandNavyVariant
val VibrantInputBackground = BrandNavyVariant

val VibrantTextPrimary = BrandTextPrimary
val VibrantTextSecondary = BrandTextSecondary
val VibrantTextMuted = BrandTextMuted
val VibrantTextDisabled = Color(0xFF4A5668)

val VibrantBorder = Color(0x3338BDF8)
val VibrantBorderSubtle = Color(0x1A38BDF8)
val VibrantBorderHighlight = Color(0x8000C6FF)

// Semantic badge tones
val VibrantGreenText = Color(0xFF0F4A2C)
val VibrantGreenContainer = Color(0xFFB9F0CE)

val VibrantRedText = Color(0xFF5C1212)
val VibrantRedContainer = Color(0xFFFFC9C4)

val VibrantPinkText = Color(0xFF4A0E22)
val VibrantPinkContainer = Color(0xFFFFD3E0)

val VibrantSkyText = Color(0xFF00263D)
val VibrantSkyContainer = Color(0xFFBFE6FF)

val VibrantBlueText = Color(0xFF001B3D)
val VibrantBlueContainer = Color(0xFFC9DEFF)

val VibrantAmberText = Color(0xFF4A3200)
val VibrantAmberContainer = Color(0xFFFFE3A3)

val VibrantOrangeText = Color(0xFF4A1E00)
val VibrantOrangeContainer = Color(0xFFFFD6BC)

// Category colors for PLN BMAX (Preventif / Korektif / Irisan)
val PreventiveColor = BrandPrimary
val PreventiveContainer = Color(0xFF0B3A78)
val PreventiveTextColor = Color(0xFFD6E8FF)

val CorrectiveColor = BrandDanger
val CorrectiveContainer = Color(0xFF4A1113)
val CorrectiveTextColor = Color(0xFFFFD5D2)

val IrisanColor = BrandElectric
val IrisanContainer = Color(0xFF07384A)
val IrisanTextColor = Color(0xFFCDEFFF)

// Compatibility alias tokens
val ElectricBluePrimary = BrandPrimary
val ElectricCyan = BrandElectric
val ElectricAccent = BrandAccent
val ElectricSuccess = BrandSuccess
val ElectricWarning = BrandWarning
val ElectricDanger = BrandDanger

val NavyBackground = BrandNavy
val NavyCard = BrandNavySurface
val NavySurface = BrandNavyElevated
val NavySurfaceVariant = BrandNavyVariant
val NavyInput = BrandNavyVariant

val TextWhite = BrandTextPrimary
val TextMuted = BrandTextSecondary
val TextDisabled = Color(0xFF4A5668)

val GlassBorder = Color(0x3338BDF8)
val GlassBorderGlow = Color(0x8000C6FF)
val GlassBorderSubtle = Color(0x1A38BDF8)
val GlassCardBackground = BrandNavySurface
val GlassCardOverlay = BrandNavyElevated
val GlassHeaderBackground = BrandNavy

val VibrantHeroGradient = Brush.verticalGradient(
    colors = listOf(Color(0xFF0B3A78), Color(0xFF0E162A))
)

// --- Dedicated Electric Blue Glass (dark) tokens ---------------------------
val ElectricGlassCanvas = BrandNavy
val ElectricGlassSurface = Color(0xCC142033)
val ElectricGlassSurfaceElevated = Color(0xE61E2A3D)
val ElectricGlassBorder = Color(0x4038BDF8)
val ElectricGlassBorderHighlight = Color(0x8000C6FF)
val ElectricGlassBorderSubtle = Color(0x2038BDF8)

// --- Dedicated Outdoor Sunlight Light tokens (high contrast) ---------------
val OutdoorLightCanvas = Color(0xFFFFFFFF)
val OutdoorLightSurface = Color(0xFFFFFFFF)
val OutdoorLightSurfaceElevated = Color(0xFFFFFFFF)
val OutdoorLightBorder = Color(0xFF94A3B8)
val OutdoorLightBorderHighlight = Color(0xFF0047B3)
val OutdoorLightBorderSubtle = Color(0xFFCBD5E1)
val OutdoorLightPrimary = Color(0xFF0047B3)
val OutdoorLightPrimaryContainer = Color(0xFFDCEBFF)
val OutdoorLightTextPrimary = Color(0xFF000000)
val OutdoorLightTextSecondary = Color(0xFF1F2937)
val OutdoorLightTextMuted = Color(0xFF334155)

// --- Electric accent ramp ---------------------------------------------------
val ElectricNeonCyan = BrandElectric
val ElectricBrightBlue = BrandPrimary
val ElectricSkyGlow = BrandSky
val ElectricDeepGlow = Color(0xFF0284C7)
val ElectricTeal = BrandTeal
val ElectricEmerald = BrandSuccess
val ElectricAmber = BrandWarning
val ElectricRose = BrandDanger

val ElectricTextHigh = BrandTextPrimary
val ElectricTextMedium = BrandTextSecondary
val ElectricTextMuted = BrandTextMuted

// --- Gradients --------------------------------------------------------------
val ElectricGlassCardGradient = Brush.verticalGradient(
    colors = listOf(Color(0xCC16254D), Color(0xF20E162A))
)

val ElectricHeroGradient = Brush.linearGradient(
    colors = listOf(Color(0xFF0052D4), Color(0xFF1E77FF), Color(0xFF00C6FF))
)

val ElectricCyanGradient = Brush.horizontalGradient(
    colors = listOf(Color(0xFF1E77FF), Color(0xFF00C6FF))
)

val ElectricAccentGradient = Brush.linearGradient(
    colors = listOf(Color(0xFF0284C7), Color(0xFF00C6FF))
)

val VibrantPrimaryGradient = Brush.horizontalGradient(
    colors = listOf(Color(0xFF1E77FF), Color(0xFF00C6FF))
)

val VibrantButtonGradient = Brush.horizontalGradient(
    colors = listOf(Color(0xFF0B5AD9), Color(0xFF1E77FF))
)

val ElectricGradient = VibrantPrimaryGradient
val ElectricButtonGradient = VibrantButtonGradient
val CardGlowGradient = VibrantHeroGradient
val SplashGradient = Brush.verticalGradient(
    colors = listOf(Color(0xFF0E162A), Color(0xFF142033), Color(0xFF0E162A))
)
