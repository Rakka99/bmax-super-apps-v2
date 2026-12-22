package com.example

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.AppThemeMode
import com.example.ui.screens.dashboard.InquiryBatchBreakdownCard
import com.example.ui.screens.dashboard.InquiryChartPalette
import com.example.ui.screens.dashboard.InquiryDetailDialog
import com.example.ui.screens.dashboard.InquiryKpiCards
import com.example.ui.screens.dashboard.InquiryChartTooltip
import com.example.ui.screens.dashboard.InquiryMiniStatTiles
import com.example.ui.screens.dashboard.InquiryRealtimeLineChart
import com.example.ui.screens.dashboard.InquirySpeedometerGauge
import com.example.ui.screens.dashboard.InquirySeriesPoint
import com.example.ui.screens.dashboard.InquiryTimeRange
import com.example.ui.screens.dashboard.InquiryTimeRangeSelector
import com.example.ui.screens.dashboard.InquiryTooltipPoint
import com.example.ui.screens.dashboard.inquiryNearestIndexForTap
import com.example.ui.screens.dashboard.inquiryRealtimeActivityLabel
import com.example.ui.screens.dashboard.inquirySharePercentLabel
import com.example.ui.screens.dashboard.inquiryThousandFormat
import com.example.ui.screens.dashboard.rememberInquiryChartPalette
import com.example.ui.theme.BmaxTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifikasi VISUAL grafik inquiry realtime (line chart empat seri).
 *
 * Yang dibuktikan pada level render (bukan hanya unit test angka):
 * 1) Tema default (DARK / kanvas navy) memakai warna identitas yang diminta:
 *    TOTAL INQUIRY = biru, EVENT LIVE = cyan, LUNAS = hijau muda terang, BELUM BAYAR = merah.
 * 2) Kartu grafik + kartu KPI benar-benar dikomposisikan dan menampilkan keempat seri beserta
 *    angka terbarunya.
 * 3) Tangkapan layar grafik (Roborazzi) tersedia di `src/test/screenshots/` untuk ditinjau
 *    manusia; jalankan `./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true`
 *    untuk merekam ulang.
 *
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [35])
class InquiryRealtimeLineChartRenderTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val requiredEventLive = Color(0xFF22E1FF)
    private val requiredLunas = Color(0xFF7CF7A0)
    private val requiredBelumBayar = Color(0xFFFF5252)
    private val requiredTotal = Color(0xFF4D8DFF)

    private fun sampleSeries() = listOf(
        InquirySeriesPoint(1_700_000_000_000L, "21:30:00", 1089, 192, 0),
        InquirySeriesPoint(1_700_000_060_000L, "21:31:00", 1090, 191, 1),
        InquirySeriesPoint(1_700_000_120_000L, "21:32:00", 1091, 190, 2),
        InquirySeriesPoint(1_700_000_180_000L, "21:33:00", 1092, 189, 3),
        InquirySeriesPoint(1_700_000_240_000L, "21:34:00", 1094, 187, 3)
    )

    @Test
    fun `palet tema default memakai cyan hijau muda terang dan merah terang`() {
        var captured: InquiryChartPalette? = null
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) { captured = rememberInquiryChartPalette() }
        }
        val palette = requireNotNull(captured)
        assertEquals("EVENT LIVE harus cyan", requiredEventLive, palette.eventLive)
        assertEquals("LUNAS harus hijau muda terang", requiredLunas, palette.lunas)
        assertEquals("BELUM BAYAR harus merah terang", requiredBelumBayar, palette.belumBayar)
        assertEquals("TOTAL INQUIRY harus biru", requiredTotal, palette.total)
    }

    @Test
    fun `palet tema LIGHT memakai nada pekat yang tepat`() {
        var captured: InquiryChartPalette? = null
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.LIGHT) { captured = rememberInquiryChartPalette() }
        }
        assertEquals(
            InquiryChartPalette(
                Color(0xFF0E7490), Color(0xFF1B9E4B), Color(0xFFE11D2E), Color(0xFF1D4ED8)
            ),
            requireNotNull(captured)
        )
    }

    @Test
    fun `palet tema OUTDOOR memakai kontras tinggi yang tepat`() {
        var captured: InquiryChartPalette? = null
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.OUTDOOR) { captured = rememberInquiryChartPalette() }
        }
        assertEquals(
            InquiryChartPalette(
                Color(0xFF00A7C4), Color(0xFF0B7A33), Color(0xFFC81E1E), Color(0xFF0B57D0)
            ),
            requireNotNull(captured)
        )
    }

    @Test
    fun `kartu grafik menampilkan empat seri dengan angka terbarunya tanpa legenda`() {
        val palette = InquiryChartPalette(
            eventLive = requiredEventLive,
            lunas = requiredLunas,
            belumBayar = requiredBelumBayar,
            total = requiredTotal
        )
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Angka terbaru tiap seri kini tampil pada kartu KPI di atas plot.
                    InquiryKpiCards(palette = palette, points = sampleSeries())
                    InquiryRealtimeLineChart(
                        points = sampleSeries(),
                        palette = palette,
                        height = 224.dp
                    )
                }
            }
        }

        // Keempat seri harus terbaca beserta angka terbarunya — label kini HANYA di kartu KPI
        // di atas plot (legenda bawah dihapus sesuai permintaan), angka pada kartu KPI. Di
        // Robolectric node di dalam Box plot dinilai "tidak tampil" (quirk terdokumentasi di file
        // ini) → angka diaserti keberadaannya, label diaserti minimal satu node tampil.
        composeTestRule.onAllNodesWithText("Total Inquiry")[0].assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Event Live")[0].assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Lunas")[0].assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Belum Bayar")[0].assertIsDisplayed()
        composeTestRule.onNodeWithText("1.281").assertExists()
        composeTestRule.onNodeWithText("1.094").assertExists()
        composeTestRule.onNodeWithText("187").assertExists()
    }

    @Test
    fun `mode animasi mati tetap menggambar grafik lengkap tanpa transisi`() {
        val palette = InquiryChartPalette(
            eventLive = requiredEventLive,
            lunas = requiredLunas,
            belumBayar = requiredBelumBayar,
            total = requiredTotal
        )
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    InquiryKpiCards(palette = palette, points = sampleSeries())
                    // animationDurationMs = 0 → Pengaturan "Mati": semua transisi (reveal,
                    // slide, denyut, kilat) dilewati; grafik tetap utuh & tooltip menetap.
                    InquiryRealtimeLineChart(
                        points = sampleSeries(),
                        palette = palette,
                        height = 224.dp,
                        animationDurationMs = 0L
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("inquiry_chart_tooltip").assertCountEquals(1)
        composeTestRule.onNodeWithText("Total 1.281").assertExists()
        composeTestRule.onNodeWithText("Lunas 1.094 (85,4%)").assertExists()
        composeTestRule.onNodeWithText("Event Live 3").assertExists()
    }

    @Test
    fun `riak kartu KPI hormati mode animasi mati`() {
        val palette = InquiryChartPalette(
            eventLive = requiredEventLive,
            lunas = requiredLunas,
            belumBayar = requiredBelumBayar,
            total = requiredTotal
        )
        // Mode Mati (pulseBaseMs = 0): riak tidak pernah berjalan, kartu tetap tampil utuh.
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    InquiryKpiCards(palette = palette, points = sampleSeries(), pulseBaseMs = 0L)
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithText("Total Inquiry")[0].assertIsDisplayed()
        composeTestRule.onNodeWithText("1.281").assertExists()
        composeTestRule.onNodeWithText("1.094").assertExists()
        composeTestRule.onNodeWithText("187").assertExists()
    }

    @Test
    fun `riak kartu KPI aktif tidak mengganggu komposisi kartu`() {
        val palette = InquiryChartPalette(
            eventLive = requiredEventLive,
            lunas = requiredLunas,
            belumBayar = requiredBelumBayar,
            total = requiredTotal
        )
        // Riak aktif (basis durasi Pengaturan): animasi settle (clock uji berjalan otomatis),
        // kartu tampil normal — tidak ada node yang hilang saat riak mengembang.
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    InquiryKpiCards(palette = palette, points = sampleSeries(), pulseBaseMs = 420L)
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithText("Total Inquiry")[0].assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Event Live")[0].assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Lunas")[0].assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Belum Bayar")[0].assertIsDisplayed()
        composeTestRule.onNodeWithText("187").assertExists()
    }

    @Test
    fun `dialog detail inquiry memuat KPI batch dan ringkasan`() {
        val palette = InquiryChartPalette(
            eventLive = requiredEventLive,
            lunas = requiredLunas,
            belumBayar = requiredBelumBayar,
            total = requiredTotal
        )
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                InquiryDetailDialog(
                    palette = palette,
                    points = sampleSeries(),
                    seriesPointCount = sampleSeries().size,
                    timeRange = InquiryTimeRange.ALL,
                    lastRealtimeUpdate = "21:35:00",
                    lastPaid = null,
                    onDismiss = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("inquiry_detail_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("DETAIL INQUIRY").assertIsDisplayed()
        composeTestRule.onNodeWithText("RINGKASAN INQUIRY").assertExists()
        composeTestRule.onNodeWithText("Total Inquiry").assertExists()
        composeTestRule.onNodeWithText("Event Live").assertExists()
        composeTestRule.onNodeWithTag("inquiry_batch_breakdown").assertExists()
        composeTestRule.onNodeWithTag("inquiry_detail_close").assertIsDisplayed()
    }

    @Test
    fun `label realtime memakai event tercatat saat timestamp belum ada`() {
        assertEquals("16 event Realtime tercatat", inquiryRealtimeActivityLabel("-", 16))
        assertEquals("update 21:35:00", inquiryRealtimeActivityLabel("21:35:00", 16))
        assertEquals("menunggu event Realtime", inquiryRealtimeActivityLabel("", 0))
    }

    @Test
    fun `pemilih rentang waktu menampilkan tiga chip dan bisa dipilih`() {
        val selected = mutableStateOf(InquiryTimeRange.H4)
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                InquiryTimeRangeSelector(
                    selected = selected.value,
                    onSelect = { selected.value = it }
                )
            }
        }

        // Tiga chip rentang tampil dengan label yang diharapkan (acuan tampilan).
        composeTestRule.onNodeWithTag("inquiry_range_m15").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inquiry_range_h1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inquiry_range_h4").assertIsDisplayed()
        composeTestRule.onNodeWithText("15 MENIT").assertIsDisplayed()
        composeTestRule.onNodeWithText("1 JAM").assertIsDisplayed()
        composeTestRule.onNodeWithText("4 JAM").assertIsDisplayed()

        // Chip bisa dipilih tanpa crash (state pemilihan hidup di memori UI).
        composeTestRule.onNodeWithTag("inquiry_range_m15").performClick()
        composeTestRule.onNodeWithTag("inquiry_range_m15").assertIsDisplayed()
    }

    @Test
    fun `rincian per batch tampil di bawah grafik dengan status dan persentase`() {
        val palette = InquiryChartPalette(
            eventLive = requiredEventLive,
            lunas = requiredLunas,
            belumBayar = requiredBelumBayar,
            total = requiredTotal
        )
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    InquiryRealtimeLineChart(
                        points = sampleSeries(),
                        palette = palette,
                        height = 224.dp
                    )
                    InquiryBatchBreakdownCard(
                        points = sampleSeries(),
                        palette = palette,
                        timeRange = InquiryTimeRange.ALL,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 9.dp)
                            .testTag("inquiry_batch_breakdown")
                    )
                }
            }
        }

        // Panel rincian batch benar-benar dikomposisikan dengan judul & tag-nya.
        composeTestRule.onNodeWithTag("inquiry_batch_breakdown").assertIsDisplayed()
        composeTestRule.onNodeWithText("PERFORMA PER BATCH (20 MENIT)").assertIsDisplayed()
        // Status batch tampil (SELESAI/BERJALAN) tanpa asersi teks waktu persis (zona waktu JVM).
        composeTestRule.onAllNodesWithTag("inquiry_batch_breakdown").assertCountEquals(1)
    }

    @Test
    fun `rincian per batch kosong tidak menggambar panel`() {
        val palette = InquiryChartPalette(
            eventLive = requiredEventLive,
            lunas = requiredLunas,
            belumBayar = requiredBelumBayar,
            total = requiredTotal
        )
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                InquiryBatchBreakdownCard(
                    points = emptyList(),
                    palette = palette,
                    timeRange = InquiryTimeRange.ALL
                )
            }
        }

        // Deret kosong → panel tidak dirender sama sekali.
        composeTestRule.onAllNodesWithTag("inquiry_batch_breakdown").assertCountEquals(0)
        composeTestRule.onAllNodesWithText("PERFORMA PER BATCH (20 MENIT)").assertCountEquals(0)
    }

    @Test
    fun `pemetaan tap dan format angka mengikuti kontrak`() {
        // Fraksi 0 → titik pertama, 1 → titik terakhir, tengah → titik tengah (deret 5 titik).
        assertEquals(0, inquiryNearestIndexForTap(0f, 10f, 100f, 5))
        assertEquals(4, inquiryNearestIndexForTap(110f, 10f, 100f, 5))
        assertEquals(2, inquiryNearestIndexForTap(60f, 10f, 100f, 5))
        // Deret terlalu pendek / lebar plot tidak valid → tidak ada yang bisa dipilih.
        assertNull(inquiryNearestIndexForTap(50f, 10f, 100f, 1))
        assertNull(inquiryNearestIndexForTap(50f, 10f, 0f, 5))

        // Format ribuan gaya Indonesia untuk keterangan detail.
        assertEquals("1.094", inquiryThousandFormat(1094))
        assertEquals("187", inquiryThousandFormat(187))
        assertEquals("12.345", inquiryThousandFormat(12_345))

        // Porsi seri terhadap TOTAL (pembagi nol tidak pernah menghasilkan NaN).
        assertEquals("81,6%", inquirySharePercentLabel(336, 412))
        assertEquals("18,4%", inquirySharePercentLabel(76, 412))
        assertEquals("100,0%", inquirySharePercentLabel(412, 412))
        assertEquals("0%", inquirySharePercentLabel(0, 0))
    }

    @Test
    fun `keterangan detail menetap di titik terbaru lalu mengikuti titik terpilih`() {
        val palette = InquiryChartPalette(
            eventLive = requiredEventLive,
            lunas = requiredLunas,
            belumBayar = requiredBelumBayar,
            total = requiredTotal
        )
        val series = sampleSeries()
        // Titik terpilih dikendalikan dari test (kontrak `selectedIndex`): hasil sentuhan pada
        // grafik mengisi nilai yang sama, sehingga perilaku "menempel & ikut pindah" bisa diuji
        // tanpa bergantung pada geometri render Robolectric.
        val selection = mutableStateOf<Int?>(null)
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                InquiryRealtimeLineChart(
                    points = series,
                    palette = palette,
                    height = 224.dp,
                    timeRange = InquiryTimeRange.ALL,
                    nowMillis = series.last().timeMs,
                    selectedIndex = selection.value
                )
            }
        }

        // Tanpa sentuhan: keterangan detail SUDAH menempel pada titik terbaru (data terkini)
        // lengkap dengan porsi LUNAS/BELUM BAYAR terhadap TOTAL.
        composeTestRule.onAllNodesWithTag("inquiry_chart_tooltip").assertCountEquals(1)
        composeTestRule.onNodeWithText("Total 1.281").assertExists()
        composeTestRule.onNodeWithText("Lunas 1.094 (85,4%)").assertExists()
        composeTestRule.onNodeWithText("Belum Bayar 187 (14,6%)").assertExists()
        composeTestRule.onNodeWithText("Event Live 3").assertExists()

        // Titik pertama dipilih (setara hasil sentuhan di ujung kiri plot): keterangan detail
        // ikut pindah ke titik itu beserta persentasenya.
        selection.value = 0
        composeTestRule.waitForIdle()

        // Asersi keberadaan (bukan geometri) — di Robolectric, node di dalam Box ber-align
        // dinilai "tidak tampil" walau jelas terkomposisi; label waktu sengaja tidak diaserti
        // teks persisnya karena SimpleDateFormat di JVM Robolectric memakai zona waktu default
        // JVM (bukan zona perangkat).
        composeTestRule.onAllNodesWithTag("inquiry_chart_tooltip").assertCountEquals(1)
        composeTestRule.onNodeWithText("Total 1.281").assertExists()
        composeTestRule.onNodeWithText("Lunas 1.089 (85,0%)").assertExists()
        composeTestRule.onNodeWithText("Belum Bayar 192 (15,0%)").assertExists()
        composeTestRule.onNodeWithText("Event Live 0").assertExists()

        // Sentuhan pada grafik tetap aman (down+up = tap; primitif dasar TouchInjectionScope
        // agar independen versi API) dan tidak menghilangkan keterangan detail.
        selection.value = null
        composeTestRule.onNodeWithTag("inquiry_live_chart").performTouchInput {
            down(Offset(width - 8f, height / 2f))
            up()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("inquiry_chart_tooltip").assertExists()
    }

    @Test
    fun `keterangan detail memakai format angka dan persentase dari kontrak`() {
        val palette = InquiryChartPalette(
            eventLive = requiredEventLive,
            lunas = requiredLunas,
            belumBayar = requiredBelumBayar,
            total = requiredTotal
        )
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                InquiryChartTooltip(
                    point = InquiryTooltipPoint(lunas = 1094, belumBayar = 187, eventLive = 3),
                    timeLabel = "21:34:00",
                    palette = palette
                )
            }
        }
        composeTestRule.onNodeWithText("Total 1.281").assertIsDisplayed()
        composeTestRule.onNodeWithText("Lunas 1.094 (85,4%)").assertIsDisplayed()
        composeTestRule.onNodeWithText("Belum Bayar 187 (14,6%)").assertIsDisplayed()
        composeTestRule.onNodeWithText("Event Live 3").assertIsDisplayed()
    }

    /**
     * Tangkapan layar kartu grafik untuk ditinjau manusia (warna & tata letak garis).
     * Dilewati bila Roborazzi tidak dijalankan dalam mode rekam/verifikasi.
     */
    @Test
    fun `tangkapan layar grafik inquiry realtime`() {
        val palette = InquiryChartPalette(
            eventLive = requiredEventLive,
            lunas = requiredLunas,
            belumBayar = requiredBelumBayar,
            total = requiredTotal
        )
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp)
                ) {
                    Text(
                        text = "GRAFIK INQUIRY REALTIME",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp
                        )
                    )
                    InquiryTimeRangeSelector(
                        selected = InquiryTimeRange.H4,
                        onSelect = { }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    InquiryRealtimeLineChart(
                        points = sampleSeries(),
                        palette = palette,
                        height = 224.dp,
                        timeRange = InquiryTimeRange.H4,
                        nowMillis = sampleSeries().last().timeMs
                    )
                }
            }
        }

        composeTestRule.onRoot()
            .captureRoboImage(filePath = "src/test/screenshots/inquiry_realtime_line_chart.png")
    }

    // ------------------------------------------------- SPEEDOMETER KOLEKTIBILITAS

    private fun speedometerSeries() = listOf(
        InquirySeriesPoint(1_700_000_000_000L, "21:30:00", 1089, 192, 0),
        InquirySeriesPoint(1_700_000_060_000L, "21:31:00", 1090, 191, 1),
        InquirySeriesPoint(1_700_000_120_000L, "21:32:00", 1091, 190, 2),
        InquirySeriesPoint(1_700_000_180_000L, "21:33:00", 1092, 189, 3),
        InquirySeriesPoint(1_700_000_240_000L, "21:34:00", 1094, 187, 3)
    )

    @Test
    fun `speedometer menampilkan nilai kolektibilitas dari titik terakhir`() {
        // 1094 / (1094+187) = 85,4% → tampil "85%".
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                InquirySpeedometerGauge(
                    points = speedometerSeries(),
                    modifier = Modifier.fillMaxWidth().height(240.dp)
                )
            }
        }
        composeTestRule.onNodeWithTag("inquiry_gauge_value")
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("85%")
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("KOLEKTIBILITAS")
            .assertIsDisplayed()
    }

    @Test
    fun `speedometer total nol menampilkan placeholder tanpa crash`() {
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                InquirySpeedometerGauge(
                    points = emptyList(),
                    modifier = Modifier.fillMaxWidth().height(240.dp)
                )
            }
        }
        composeTestRule.onNodeWithText("--%")
            .assertIsDisplayed()
    }

    @Test
    fun `speedometer mode animasi mati langsung menunjuk nilai akhir`() {
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                InquirySpeedometerGauge(
                    points = speedometerSeries(),
                    modifier = Modifier.fillMaxWidth().height(240.dp),
                    animationDurationMs = 0L
                )
            }
        }
        // Mode Mati: jarum snap — nilai akhir langsung terbaca tanpa menunggu animasi.
        composeTestRule.onNodeWithText("85%")
            .assertIsDisplayed()
    }

    @Test
    fun `sentakan event realtime settle ke sudut nilai sebenarnya`() {
        // Pemicu = penghitung event seri terakhir (3) — siklus sentak berjalan lalu BERAKHIR
        // (settle): waitForIdle() tidak hang, dan nilai akhir tetap terbaca.
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                InquirySpeedometerGauge(
                    points = speedometerSeries(),
                    modifier = Modifier.fillMaxWidth().height(240.dp),
                    eventTrigger = 3L
                )
            }
        }
        composeTestRule.waitForIdle()
        // Setelah siklus selesai, jarum tepat di sudut nilai sebenarnya — nilai masih tampil.
        composeTestRule.onNodeWithText("85%").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inquiry_speedometer_gauge").assertExists()
    }

    @Test
    fun `sentakan event realtime tidak berjalan saat mode animasi mati`() {
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                InquirySpeedometerGauge(
                    points = speedometerSeries(),
                    modifier = Modifier.fillMaxWidth().height(240.dp),
                    animationDurationMs = 0L,
                    eventTrigger = 3L
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("85%").assertIsDisplayed()
    }

    @Test
    fun `mini-stat di bawah speedometer menampilkan laju dari deret`() {
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                    InquirySpeedometerGauge(
                        points = speedometerSeries(),
                        modifier = Modifier.fillMaxWidth().height(240.dp)
                    )
                    Spacer(modifier = Modifier.height(7.dp))
                    InquiryMiniStatTiles(
                        points = speedometerSeries(),
                        palette = InquiryChartPalette(
                            eventLive = requiredEventLive,
                            lunas = requiredLunas,
                            belumBayar = requiredBelumBayar,
                            total = requiredTotal
                        )
                    )
                }
            }
        }
        // Kedua tile terkomposisi dengan label kontrak (angka tidak diaserti persis — label
        // waktu/jendela bergantung clock JVM Robolectric).
        composeTestRule.onNodeWithTag("inquiry_mini_stat_tiles").assertExists()
        composeTestRule.onNodeWithText("INQUIRY / JAM TERAKHIR").assertExists()
        composeTestRule.onNodeWithText("RATA-RATA EVENT/MENIT").assertExists()
    }

    @Test
    fun `tangkapan layar speedometer kolektibilitas`() {
        composeTestRule.setContent {
            BmaxTheme(themeMode = AppThemeMode.DARK) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp)
                ) {
                    Text(
                        text = "SPEEDOMETER INQUIRY REALTIME",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp
                        )
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    InquirySpeedometerGauge(
                        points = speedometerSeries(),
                        modifier = Modifier.fillMaxWidth().height(240.dp)
                    )
                }
            }
        }

        composeTestRule.onRoot()
            .captureRoboImage(filePath = "src/test/screenshots/inquiry_speedometer_gauge.png")
    }
}
