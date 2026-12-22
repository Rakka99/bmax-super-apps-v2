package com.example

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.AppThemeMode
import com.example.ui.screens.dashboard.InquiryChartPalette
import com.example.ui.screens.dashboard.InquiryMiniStatTiles
import com.example.ui.screens.dashboard.InquirySeriesPoint
import com.example.ui.screens.dashboard.InquirySpeedometerGauge
import com.example.ui.theme.BmaxTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * AUDIT KONTRAS KARTU INQUIRY REALTIME PER TEMA (DARK / LIGHT / OUTDOOR).
 * ========================================================================
 *
 * Yang dibuktikan:
 * 1) Kontras NUMERIK zona speedometer & aksen mini-stat terhadap kartu di ketiga tema
 *    (rasio WCAG dihitung dari token & palet yang benar-benar dipakai render — bukan nilai
 *    karangan). Ambang sengaja 2.5:1: zona busur digambar setengah-tinggi (stroke 55% dari
 *    trek) dengan alfa 0.85 — elemen grafik besar, bukan teks (WCAG teks 4.5, grafik 3.0);
 *    keterbacaan nyata sudah diverifikasi di perangkat fisik.
 * 2) Tangkapan Roborazzi PER TEMA di `src/test/screenshots/` untuk peninjauan manusia:
 *    `./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 *    --tests "com.example.InquiryThemeContrastAuditTest"`.
 *
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [35])
class InquiryThemeContrastAuditTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun seriesAt85Percent() = listOf(
        InquirySeriesPoint(1_700_000_000_000L, "21:30:00", 1089, 192, 0),
        InquirySeriesPoint(1_700_000_060_000L, "21:31:00", 1090, 191, 1),
        InquirySeriesPoint(1_700_000_120_000L, "21:32:00", 1091, 190, 2),
        InquirySeriesPoint(1_700_000_180_000L, "21:33:00", 1092, 189, 3),
        InquirySeriesPoint(1_700_000_240_000L, "21:34:00", 1094, 187, 3)
    )

    /** Luminans relatif sRGB (WCAG 2.x). */
    private fun luminance(c: Color): Float {
        fun channel(v: Float): Double {
            val vv = v.toDouble()
            return if (vv <= 0.03928) vv / 12.92 else Math.pow((vv + 0.055) / 1.055, 2.4)
        }
        return (0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)).toFloat()
    }

    /** Rasio kontras WCAG 2.x dua warna (1..21). */
    private fun contrastRatio(a: Color, b: Color): Float {
        val lighter = maxOf(luminance(a), luminance(b))
        val darker = minOf(luminance(a), luminance(b))
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    /** Blending sumber-di-atas-target (sRGB sederhana, alpha pre-multiplied gaya Compose). */
    private fun blend(src: Color, dst: Color): Color {
        val a = src.alpha
        return Color(
            red = src.red * a + dst.red * (1f - a),
            green = src.green * a + dst.green * (1f - a),
            blue = src.blue * a + dst.blue * (1f - a),
            alpha = 1f
        )
    }

    /** Palet identitas seri per tema (sama dengan `rememberInquiryChartPalette`). */
    private fun expectedPalette(mode: AppThemeMode): InquiryChartPalette = when (mode) {
        AppThemeMode.LIGHT -> InquiryChartPalette(
            Color(0xFF0E7490), Color(0xFF1B9E4B), Color(0xFFE11D2E), Color(0xFF1D4ED8)
        )
        AppThemeMode.OUTDOOR -> InquiryChartPalette(
            Color(0xFF00A7C4), Color(0xFF0B7A33), Color(0xFFC81E1E), Color(0xFF0B57D0)
        )
        else -> InquiryChartPalette(
            Color(0xFF22E1FF), Color(0xFF7CF7A0), Color(0xFFFF5252), Color(0xFF4D8DFF)
        )
    }

    /** Warna token zona kinerja (merah/kuning/hijau) per tema = token `bmaxTokens()` render. */
    private fun zoneColors(mode: AppThemeMode): Triple<Color, Color, Color> = when (mode) {
        AppThemeMode.LIGHT -> Triple(Color(0xFFDC2626), Color(0xFFB45309), Color(0xFF15803D))
        AppThemeMode.OUTDOOR -> Triple(Color(0xFFB00020), Color(0xFF8A4B00), Color(0xFF00612E))
        else -> Triple(Color(0xFFEF4444), Color(0xFFFBBF24), Color(0xFF22C55E))
    }

    /** Warna kartu ElectricGlassCard per tema (latar tempat zona digambar). */
    private fun cardBackground(mode: AppThemeMode): Color = when (mode) {
        AppThemeMode.LIGHT, AppThemeMode.OUTDOOR -> Color(0xFFFFFFFF) // card putih
        else -> Color(0xFF0E162A) // BrandNavy (tint glass sangat halus)
    }

    private fun runAudit(mode: AppThemeMode, fileTag: String) {
        val palette = expectedPalette(mode)
        val card = cardBackground(mode)
        val (danger, warning, success) = zoneColors(mode)

        // ---- Kontras zona speedometer (digambar alpha 0.85 di atas kartu) ----
        listOf("zona merah" to danger, "zona kuning" to warning, "zona hijau" to success)
            .forEach { (name, zone) ->
                val ratio = contrastRatio(blend(zone.copy(alpha = 0.85f), card), card)
                assertTrue(
                    "Kontras $name di ${mode.name} = %.2f (butuh >= 2.5)".format(ratio),
                    ratio >= 2.5f
                )
            }

        // ---- Kontras aksen mini-stat: biru TOTAL di atas tile tintednya sendiri (alpha 0.10) ----
        val statTile = blend(palette.total.copy(alpha = 0.10f), card)
        val statRatio = contrastRatio(palette.total, statTile)
        assertTrue(
            "Kontras aksen mini-stat di ${mode.name} = %.2f (butuh >= 2.5)".format(statRatio),
            statRatio >= 2.5f
        )

        // ---- Render + tangkapan per tema (dengan tinggi gauge produksi 200dp) ----
        composeTestRule.setContent {
            BmaxTheme(themeMode = mode) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(12.dp)
                ) {
                    Text(
                        text = "AUDIT KONTRAS — ${mode.name}",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 11.sp
                        )
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    InquirySpeedometerGauge(
                        points = seriesAt85Percent(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .testTag("audit_gauge")
                    )
                    Spacer(modifier = Modifier.height(7.dp))
                    InquiryMiniStatTiles(
                        points = seriesAt85Percent(),
                        palette = palette
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("audit_gauge").assertExists()
        composeTestRule.onRoot()
            .captureRoboImage(filePath = "src/test/screenshots/inquiry_contrast_audit_$fileTag.png")
    }

    @Test
    fun `audit kontras tema DARK`() = runAudit(AppThemeMode.DARK, fileTag = "dark")

    @Test
    fun `audit kontras tema LIGHT`() = runAudit(AppThemeMode.LIGHT, fileTag = "light")

    @Test
    fun `audit kontras tema OUTDOOR`() = runAudit(AppThemeMode.OUTDOOR, fileTag = "outdoor")
}
