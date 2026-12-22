package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

// ---------------------------------------------------------------------------
// BRAND TYPEFACES — bundled locally in res/font (no remote font provider).
//
//   Plus Jakarta Sans -> display* / headline* / title* : modern, hangat, sangat
//                        jelas untuk aplikasi keuangan Indonesia
//   Inter             -> body* / label*                : netral, legible di layar kecil
//
// Kedua file adalah SIL OFL VARIABLE fonts: satu .ttf membawa semua weight pada
// the `wght` axis. Compose selects the FontFamily entry whose `weight` matches
// the requested TextStyle and then applies `variationSettings` through
// Paint.setFontVariationSettings (API 26+, our minSdk) so the requested
// instance is actually rendered — declaring `weight` alone would keep drawing
// the font's default instance (Regular) for every style.
// ---------------------------------------------------------------------------
@OptIn(ExperimentalTextApi::class) // Font(...) `variationSettings` for variable-weight axes
private fun variableFont(resId: Int, weight: FontWeight) = Font(
    resId,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight))
)

val BmaxHeadingFontFamily = FontFamily(
    variableFont(R.font.plus_jakarta_sans, FontWeight.Normal),
    variableFont(R.font.plus_jakarta_sans, FontWeight.Medium),
    variableFont(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    variableFont(R.font.plus_jakarta_sans, FontWeight.Bold),
    variableFont(R.font.plus_jakarta_sans, FontWeight.ExtraBold)
)

val BmaxBodyFontFamily = FontFamily(
    variableFont(R.font.inter, FontWeight.Normal),
    variableFont(R.font.inter, FontWeight.Medium),
    variableFont(R.font.inter, FontWeight.SemiBold),
    variableFont(R.font.inter, FontWeight.Bold)
)

// Font display khusus judul aplikasi "Bmax Super Apps" di header Dashboard.
// "Transformers Movie" by Alphabet & Type (c) 2009 — freeware untuk penggunaan
// personal & profesional. Hanya dipakai pada judul aplikasi; heading, tombol,
// angka, dan teks lain tetap memakai Plus Jakarta Sans / Inter.
val BmaxAppTitleFontFamily = FontFamily(
    Font(R.font.transformers_movie, FontWeight.Normal)
)

// Typography deliberately leaves `color` unspecified (Color.Unspecified) so every
// text style inherits the active MaterialTheme color scheme's content color
// (onBackground / onSurface). This keeps text legible in BOTH the light theme
// (OutdoorLightColorScheme) and the dark theme (ElectricDarkColorScheme), instead
// of forcing a single hardcoded color that turns invisible on dark surfaces.
val Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = BmaxHeadingFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.5).sp
    ),
    displayMedium = TextStyle(
        fontFamily = BmaxHeadingFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.25).sp
    ),
    headlineLarge = TextStyle(
        fontFamily = BmaxHeadingFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = BmaxHeadingFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp
    ),
    titleLarge = TextStyle(
        fontFamily = BmaxHeadingFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontFamily = BmaxHeadingFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp
    ),
    titleSmall = TextStyle(
        fontFamily = BmaxHeadingFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.5.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = BmaxBodyFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.5.sp,
        lineHeight = 23.sp,
        letterSpacing = 0.15.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = BmaxBodyFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    bodySmall = TextStyle(
        fontFamily = BmaxBodyFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.05.sp
    ),
    labelLarge = TextStyle(
        fontFamily = BmaxBodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = BmaxBodyFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.5.sp,
        lineHeight = 17.sp,
        letterSpacing = 0.3.sp
    ),
    labelSmall = TextStyle(
        fontFamily = BmaxBodyFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.25.sp
    )
)
