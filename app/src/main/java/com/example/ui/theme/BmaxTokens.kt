package com.example.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * BMAX SUPERAPPS — CENTRALIZED DESIGN TOKEN SYSTEM
 * ================================================
 *
 * Single source of truth for every colour the UI may paint. Screens and
 * components MUST read from here (or from `MaterialTheme.colorScheme`) instead
 * of declaring colour literals, so that the three supported themes
 * (DARK / LIGHT / OUTDOOR LIGHT) all work without touching screen logic.
 *
 * Token groups: background, surface, surfaceVariant, card, cardElevated,
 * primary, primaryVariant, secondary, accent, text*, icon*, border, divider,
 * success/warning/danger/info (+ containers/on*), overlay, scrim, focus,
 * selected, disabled, chart*, glass* and navigation surfaces.
 */
data class BmaxTokens(
    // --- Identity ---------------------------------------------------------
    val isDark: Boolean,
    val isOutdoor: Boolean,

    // --- Surfaces ---------------------------------------------------------
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val card: Color,
    val cardElevated: Color,

    // --- Brand ------------------------------------------------------------
    val primary: Color,
    val onPrimary: Color,
    val primaryVariant: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val accent: Color,
    val onAccent: Color,

    // --- Text -------------------------------------------------------------
    val textPrimary: Color,
    val textSecondary: Color,
    val textDisabled: Color,
    val textOnBrand: Color,

    // --- Icons ------------------------------------------------------------
    val iconPrimary: Color,
    val iconSecondary: Color,
    val iconDisabled: Color,

    // --- Lines ------------------------------------------------------------
    val border: Color,
    val borderStrong: Color,
    val divider: Color,

    // --- Semantic status --------------------------------------------------
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val danger: Color,
    val onDanger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
    val info: Color,
    val onInfo: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,

    // --- Interaction states ----------------------------------------------
    val overlay: Color,
    val scrim: Color,
    val focus: Color,
    val selected: Color,
    val onSelected: Color,
    val selectedContainer: Color,
    val onSelectedContainer: Color,
    val disabled: Color,
    val disabledContainer: Color,
    val disabledContent: Color,

    // --- Charts -----------------------------------------------------------
    val chartPrimary: Color,
    val chartSecondary: Color,
    val chartSuccess: Color,
    val chartWarning: Color,
    val chartDanger: Color,
    val chartGrid: Color,
    val chartAxis: Color,

    // --- Glass (Electric Blue Glass, adaptively tuned per theme) -----------
    val glassAlpha: Float,
    val glassBlurRadius: Int,
    val glassBorder: Color,
    val glassBorderStrong: Color,
    val glassBorderSubtle: Color,
    val glassElevated: Color,
    val glassShadowGlow: Color,
    val glassShadowAmbient: Color,
    val heroGradient: Brush,
    val pageGradient: Brush,

    // --- Navigation surfaces ----------------------------------------------
    val navBackground: Color,
    val navBorder: Color,
    val navActiveContainer: Color,
    val navActiveIcon: Color,
    val navInactiveIcon: Color,
    val navActiveBorder: Color,

    // --- Chrome -----------------------------------------------------------
    val statusBar: Color,
    val navigationBar: Color,

    // --- Achievement medals (ranking) ---------------------------------------
    val medalGold: Color,
    val medalSilver: Color,
    val medalBronze: Color,
    val onMedal: Color,

    // --- Fixed brand-asset colours (PLN logo artwork, not theme-driven) -----
    val brandPlnYellow: Color,
    val brandPlnRed: Color,
    val brandPlnBlue: Color,

    // --- Billing categories (PREVENTIF / KOREKTIF / IRISAN). Deliberately the
    //     same hue in every theme so the meaning of a category never shifts
    //     when the user switches theme. -------------------------------------
    val categoryPreventif: Color,
    val categoryKorektif: Color,
    val categoryIrisan: Color,
    // Teks kategori terpisah dari fill: fill pastel menjaga identitas warna, sedangkan
    // teks harus tetap >= 4.5:1 pada tema terang/Outdoor. Di Dark, fill pastel sudah terang.
    val categoryPreventifText: Color,
    val categoryKorektifText: Color,
    val categoryIrisanText: Color,

    // --- Document surfaces (thermal receipt). Deliberately identical in all
    //     themes: a printed slip must always render as black ink on white
    //     paper, even while the app itself is in DARK mode. --------------
    val documentPaper: Color,
    val documentInk: Color,
    val documentInkMuted: Color
)

// ============================================================================
// THEME 1 — DARK (default): dark navy + electric blue glass
// ============================================================================
val BmaxDarkTokens = BmaxTokens(
    isDark = true,
    isOutdoor = false,

    background = BrandNavy,
    surface = BrandNavySurface,
    surfaceVariant = BrandNavyVariant,
    card = BrandNavySurface,
    cardElevated = BrandNavyElevated,

    primary = BrandPrimary,
    onPrimary = Color(0xFFFFFFFF),
    primaryVariant = BrandPrimaryDark,
    primaryContainer = Color(0xFF0B3A78),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = BrandElectric,
    onSecondary = Color(0xFF04283A),
    accent = BrandAccent,
    onAccent = Color(0xFFFFFFFF),

    textPrimary = BrandTextPrimary,
    textSecondary = BrandTextSecondary,
    textDisabled = Color(0xFF4A5668),
    textOnBrand = Color(0xFFFFFFFF),

    iconPrimary = BrandTextPrimary,
    iconSecondary = BrandTextSecondary,
    iconDisabled = Color(0xFF4A5668),

    border = Color(0x3338BDF8),
    borderStrong = Color(0x8000C6FF),
    divider = Color(0x2638BDF8),

    success = BrandSuccess,
    onSuccess = Color(0xFF04250F),
    successContainer = Color(0xFF0B3A22),
    onSuccessContainer = Color(0xFFB9F0CE),
    warning = BrandWarning,
    onWarning = Color(0xFF3A2800),
    warningContainer = Color(0xFF46340A),
    onWarningContainer = Color(0xFFFFE3A3),
    danger = BrandDanger,
    onDanger = Color(0xFF3A0B0B),
    dangerContainer = Color(0xFF4A1113),
    onDangerContainer = Color(0xFFFFC9C4),
    info = BrandInfo,
    onInfo = Color(0xFF04283A),
    infoContainer = Color(0xFF0B3446),
    onInfoContainer = Color(0xFFBFE6FF),

    overlay = Color(0x99000000),
    scrim = Color(0xCC0E162A),
    focus = BrandElectric,
    selected = BrandElectric,
    onSelected = Color(0xFF04283A),
    selectedContainer = Color(0x3300C6FF),
    onSelectedContainer = BrandElectric,
    disabled = Color(0xFF3A4557),
    disabledContainer = Color(0xFF26313F),
    disabledContent = Color(0xFF5A6678),

    chartPrimary = BrandPrimary,
    chartSecondary = BrandElectric,
    chartSuccess = BrandSuccess,
    chartWarning = BrandWarning,
    chartDanger = BrandDanger,
    chartGrid = Color(0x1F38BDF8),
    chartAxis = BrandTextSecondary,

    glassAlpha = 0.90f,
    glassBlurRadius = 24,
    glassBorder = Color(0x4038BDF8),
    glassBorderStrong = Color(0x8000C6FF),
    glassBorderSubtle = Color(0x1F38BDF8),
    glassElevated = Color(0xE61E2A3D),
    glassShadowGlow = Color(0x3300C6FF),
    glassShadowAmbient = Color(0x66000000),
    heroGradient = Brush.linearGradient(
        listOf(Color(0xFF0052D4), Color(0xFF1E77FF), Color(0xFF00C6FF))
    ),
    pageGradient = Brush.verticalGradient(
        listOf(Color(0xFF0E162A), Color(0xFF101B2C), Color(0xFF0B1320), Color(0xFF0E162A))
    ),

    navBackground = Color(0xF20B152B),
    navBorder = Color(0x3338BDF8),
    navActiveContainer = Color(0x3300C6FF),
    navActiveIcon = BrandElectric,
    navInactiveIcon = BrandTextSecondary,
    navActiveBorder = Color(0x6600C6FF),

    statusBar = BrandNavy,
    navigationBar = BrandNavy,

    medalGold = Color(0xFFFFD700),
    medalSilver = Color(0xFFC0C0C0),
    medalBronze = Color(0xFFCD7F32),
    onMedal = Color(0xFF1E1100),

    brandPlnYellow = Color(0xFFFFD600),
    brandPlnRed = Color(0xFFD50000),
    brandPlnBlue = Color(0xFF003D7C),

    // PREVENTIF = hijau muda, KOREKTIF = kuning, IRISAN = merah.
    categoryPreventif = Color(0xFF81C784),
    categoryKorektif = Color(0xFFFFD54F),
    categoryIrisan = Color(0xFFE57373),
    categoryPreventifText = Color(0xFF81C784),
    categoryKorektifText = Color(0xFFFFD54F),
    categoryIrisanText = Color(0xFFE57373),

    documentPaper = Color(0xFFFFFFFF),
    documentInk = Color(0xFF000000),
    documentInkMuted = Color(0xFF444444)
)

// ============================================================================
// THEME 2 — LIGHT: clean bright glass, electric blue accent, indoor use
// ============================================================================
val BmaxLightTokens = BmaxTokens(
    isDark = false,
    isOutdoor = false,

    background = Color(0xFFF4F7FC),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE8EEF7),
    card = Color(0xFFFFFFFF),
    cardElevated = Color(0xFFFFFFFF),

    primary = BrandPrimary,
    onPrimary = Color(0xFFFFFFFF),
    primaryVariant = BrandPrimaryDark,
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF00204A),
    secondary = Color(0xFF0284C7),
    onSecondary = Color(0xFFFFFFFF),
    accent = BrandAccent,
    onAccent = Color(0xFFFFFFFF),

    textPrimary = Color(0xFF0B1526),
    textSecondary = Color(0xFF55637A),
    textDisabled = Color(0xFF9AA8BC),
    textOnBrand = Color(0xFFFFFFFF),

    iconPrimary = Color(0xFF0B1526),
    iconSecondary = Color(0xFF55637A),
    iconDisabled = Color(0xFF9AA8BC),

    border = Color(0xFFD9E2EF),
    borderStrong = Color(0xFF1E77FF),
    divider = Color(0xFFE6ECF5),

    success = Color(0xFF15803D),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFDCFCE7),
    onSuccessContainer = Color(0xFF0F4A2C),
    warning = Color(0xFFB45309),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFEF3C7),
    onWarningContainer = Color(0xFF4A3200),
    danger = Color(0xFFDC2626),
    onDanger = Color(0xFFFFFFFF),
    dangerContainer = Color(0xFFFEE2E2),
    onDangerContainer = Color(0xFF5C1212),
    info = Color(0xFF0369A1),
    onInfo = Color(0xFFFFFFFF),
    infoContainer = Color(0xFFE0F2FE),
    onInfoContainer = Color(0xFF00263D),

    overlay = Color(0x66000000),
    scrim = Color(0x99101828),
    focus = BrandPrimary,
    selected = BrandPrimary,
    onSelected = Color(0xFFFFFFFF),
    selectedContainer = Color(0xFFDCEBFF),
    onSelectedContainer = Color(0xFF0047B3),
    disabled = Color(0xFFC7D2E0),
    disabledContainer = Color(0xFFEDF2F9),
    disabledContent = Color(0xFF9AA8BC),

    chartPrimary = BrandPrimary,
    chartSecondary = Color(0xFF0284C7),
    chartSuccess = Color(0xFF16A34A),
    chartWarning = Color(0xFFD97706),
    chartDanger = Color(0xFFDC2626),
    chartGrid = Color(0xFFE6ECF5),
    chartAxis = Color(0xFF55637A),

    glassAlpha = 0.94f,
    glassBlurRadius = 16,
    glassBorder = Color(0xFFD9E2EF),
    glassBorderStrong = Color(0x661E77FF),
    glassBorderSubtle = Color(0xFFE6ECF5),
    glassElevated = Color(0xFFFFFFFF),
    glassShadowGlow = Color(0x1A1E77FF),
    glassShadowAmbient = Color(0x14000000),
    heroGradient = Brush.linearGradient(
        listOf(Color(0xFF1E77FF), Color(0xFF00A3E0), Color(0xFF00C6FF))
    ),
    pageGradient = Brush.verticalGradient(
        listOf(Color(0xFFF4F7FC), Color(0xFFFAFCFF), Color(0xFFEDF3FB))
    ),

    navBackground = Color(0xF7FFFFFF),
    navBorder = Color(0xFFD9E2EF),
    navActiveContainer = Color(0xFFDCEBFF),
    navActiveIcon = Color(0xFF0047B3),
    navInactiveIcon = Color(0xFF64748B),
    navActiveBorder = Color(0x330047B3),

    statusBar = Color(0xFFF4F7FC),
    navigationBar = Color(0xFFFFFFFF),

    medalGold = Color(0xFFD4A200),
    medalSilver = Color(0xFF8A9199),
    medalBronze = Color(0xFF9C5A1E),
    onMedal = Color(0xFFFFFFFF),

    brandPlnYellow = Color(0xFFFFD600),
    brandPlnRed = Color(0xFFD50000),
    brandPlnBlue = Color(0xFF003D7C),

    // PREVENTIF = hijau muda, KOREKTIF = kuning, IRISAN = merah.
    categoryPreventif = Color(0xFF81C784),
    categoryKorektif = Color(0xFFFFD54F),
    categoryIrisan = Color(0xFFE57373),
    categoryPreventifText = Color(0xFF1B5E20),
    categoryKorektifText = Color(0xFF6B4600),
    categoryIrisanText = Color(0xFF8C1D18),

    documentPaper = Color(0xFFFFFFFF),
    documentInk = Color(0xFF000000),
    documentInkMuted = Color(0xFF444444)
)

// ============================================================================
// THEME 3 — OUTDOOR LIGHT: maximum legibility in direct sunlight.
// Solid surfaces, strongest borders, minimal blur/glow/transparency.
// ============================================================================
val BmaxOutdoorTokens = BmaxTokens(
    isDark = false,
    isOutdoor = true,

    background = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFEAF0F8),
    card = Color(0xFFFFFFFF),
    cardElevated = Color(0xFFFFFFFF),

    primary = Color(0xFF0047B3),
    onPrimary = Color(0xFFFFFFFF),
    primaryVariant = Color(0xFF00307D),
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF001A45),
    secondary = Color(0xFF03588A),
    onSecondary = Color(0xFFFFFFFF),
    accent = Color(0xFF5B21B6),
    onAccent = Color(0xFFFFFFFF),

    textPrimary = Color(0xFF000000),
    textSecondary = Color(0xFF1F2937),
    textDisabled = Color(0xFF64748B),
    textOnBrand = Color(0xFFFFFFFF),

    iconPrimary = Color(0xFF000000),
    iconSecondary = Color(0xFF1F2937),
    iconDisabled = Color(0xFF64748B),

    border = Color(0xFF94A3B8),
    borderStrong = Color(0xFF0047B3),
    divider = Color(0xFFCBD5E1),

    success = Color(0xFF00612E),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFC8F2D8),
    onSuccessContainer = Color(0xFF00230F),
    warning = Color(0xFF8A4B00),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFE7B8),
    onWarningContainer = Color(0xFF3A2000),
    danger = Color(0xFFB00020),
    onDanger = Color(0xFFFFFFFF),
    dangerContainer = Color(0xFFFFD9DC),
    onDangerContainer = Color(0xFF41000B),
    info = Color(0xFF00458A),
    onInfo = Color(0xFFFFFFFF),
    infoContainer = Color(0xFFD5E6FB),
    onInfoContainer = Color(0xFF001B37),

    overlay = Color(0x7A000000),
    scrim = Color(0x99101828),
    focus = Color(0xFF0047B3),
    selected = Color(0xFF0047B3),
    onSelected = Color(0xFFFFFFFF),
    selectedContainer = Color(0xFFDCEBFF),
    onSelectedContainer = Color(0xFF00307D),
    disabled = Color(0xFF94A3B8),
    disabledContainer = Color(0xFFE2E8F0),
    disabledContent = Color(0xFF64748B),

    chartPrimary = Color(0xFF0047B3),
    chartSecondary = Color(0xFF03588A),
    chartSuccess = Color(0xFF00612E),
    chartWarning = Color(0xFF8A4B00),
    chartDanger = Color(0xFFB00020),
    chartGrid = Color(0xFFCBD5E1),
    chartAxis = Color(0xFF1F2937),

    // Reduced transparency / blur / glow for sunlight legibility.
    glassAlpha = 1.0f,
    glassBlurRadius = 0,
    glassBorder = Color(0xFF94A3B8),
    glassBorderStrong = Color(0xFF0047B3),
    glassBorderSubtle = Color(0xFFCBD5E1),
    glassElevated = Color(0xFFFFFFFF),
    glassShadowGlow = Color(0x00000000),
    glassShadowAmbient = Color(0x1F000000),
    heroGradient = Brush.linearGradient(
        listOf(Color(0xFF00307D), Color(0xFF0047B3), Color(0xFF03588A))
    ),
    pageGradient = Brush.verticalGradient(
        listOf(Color(0xFFFFFFFF), Color(0xFFF8FAFC), Color(0xFFFFFFFF))
    ),

    navBackground = Color(0xFFFFFFFF),
    navBorder = Color(0xFF94A3B8),
    navActiveContainer = Color(0xFFDCEBFF),
    navActiveIcon = Color(0xFF00307D),
    navInactiveIcon = Color(0xFF1F2937),
    navActiveBorder = Color(0xFF0047B3),

    statusBar = Color(0xFFFFFFFF),
    navigationBar = Color(0xFFFFFFFF),

    medalGold = Color(0xFF7A5C00),
    medalSilver = Color(0xFF4B5563),
    medalBronze = Color(0xFF7A4410),
    onMedal = Color(0xFFFFFFFF),

    brandPlnYellow = Color(0xFFE0B000),
    brandPlnRed = Color(0xFFB00000),
    brandPlnBlue = Color(0xFF00306B),

    // PREVENTIF = hijau muda, KOREKTIF = kuning, IRISAN = merah.
    categoryPreventif = Color(0xFF81C784),
    categoryKorektif = Color(0xFFFFD54F),
    categoryIrisan = Color(0xFFE57373),
    categoryPreventifText = Color(0xFF1B5E20),
    categoryKorektifText = Color(0xFF6B4600),
    categoryIrisanText = Color(0xFF8C1D18),

    documentPaper = Color(0xFFFFFFFF),
    documentInk = Color(0xFF000000),
    documentInkMuted = Color(0xFF444444)
)

/**
 * Active design tokens. Provided by [BmaxTheme]; read with `bmaxTokens()`.
 */
val LocalBmaxTokens = staticCompositionLocalOf { BmaxDarkTokens }

/** Semantic token accessor — the ONLY sanctioned way to read UI colours. */
@Composable
@ReadOnlyComposable
fun bmaxTokens(): BmaxTokens = LocalBmaxTokens.current

/**
 * Warna resmi kategori tagihan dari token terpusat. Menerima label kategori apa pun yang dipakai
 * UI ("Preventif"/"Korektif"/"Irisan", atau nilai mentah kolom `billings.category`) sehingga
 * donut, legenda, indikator, kartu, progress, badge, dan drill-down selalu memakai warna yang sama
 * dan tidak ada literal warna di layar.
 */
@Composable
@ReadOnlyComposable
fun bmaxCategoryColor(category: String): Color = when (category.trim().uppercase()) {
    "KOREKTIF" -> bmaxTokens().categoryKorektif
    "IRISAN" -> bmaxTokens().categoryIrisan
    else -> bmaxTokens().categoryPreventif
}

/** Warna teks kategori yang kontras pada tema aktif; fill tetap memakai [bmaxCategoryColor]. */
@Composable
@ReadOnlyComposable
fun bmaxCategoryTextColor(category: String): Color = when (category.trim().uppercase()) {
    "KOREKTIF" -> bmaxTokens().categoryKorektifText
    "IRISAN" -> bmaxTokens().categoryIrisanText
    else -> bmaxTokens().categoryPreventifText
}
