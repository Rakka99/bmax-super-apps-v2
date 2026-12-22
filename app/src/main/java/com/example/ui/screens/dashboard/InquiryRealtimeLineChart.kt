package com.example.ui.screens.dashboard

import android.graphics.Paint as AndroidPaint
import android.graphics.Typeface
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.repository.PaidInquiryEvent
import com.example.ui.components.withCirrelTabularFigures
import com.example.ui.theme.bmaxTokens
import androidx.compose.foundation.gestures.detectTapGestures
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * GRAFIK INQUIRY REALTIME — LINE CHART EMPAT SERI
 * ===============================================
 *
 * Menggantikan grafik batang lama. Empat garis, satu plot, satu sumbu waktu:
 *
 *  - TOTAL INQUIRY (BIRU)       : LUNAS + BELUM BAYAR pada titik itu — turunan dari dua seri
 *                                 status yang sama (tidak ada kolom/tabel baru), menjadi garis
 *                                 utama sekaligus rujukan pembagi persentase keterangan detail.
 *  - EVENT LIVE  (CYAN)         : jumlah event Realtime `public.billings` yang benar-benar
 *                                 diterapkan pada sesi ini — dibaca pada sumbu KANAN supaya
 *                                 satuannya (jumlah event) tidak menenggelamkan dua seri lain.
 *  - LUNAS       (HIJAU TERANG) : jumlah tagihan periode berstatus PAID — sumbu KIRI.
 *  - BELUM BAYAR (MERAH TERANG) : jumlah tagihan periode berstatus UNPAID — sumbu KIRI.
 *
 * SUMBER DATA (tidak ada tabel/kolom/formula baru, tidak ada penulisan database):
 *  1. KPI periode aktif dari server yang sudah dipakai kartu dashboard
 *     (`stats.paidCustomers`, `stats.unpaidCustomers`) — nilai LUNAS/BELUM BAYAR "sekarang".
 *  2. `repository.recentPaidInquiries` (feed LUNAS terbaru, sudah berisi stempel waktu & penanda
 *     `fromRealtime`) — dipakai sebagai ANCHOR waktu: nilai tiap titik direkonstruksi MUNDUR dari
 *     snapshot KPI (setiap event LUNAS yang terjadi setelah titik tersebut menurunkan LUNAS dan
 *     menaikkan BELUM BAYAR sebanyak satu). Jadi garis yang tampil benar-benar berasal dari data
 *     nyata, bukan angka karangan.
 *  3. Sampling berkala selagi layar terbuka: setiap kali KPI/penghitung event berubah (dan minimal
 *     sekali per `CHART_SAMPLE_TICK_MS`) satu titik baru ditambahkan sehingga grafik bergerak live.
 *
 * Seluruh riwayat hidup di memori UI (bounded `INQUIRY_CHART_RAW_MAX_POINTS` ≈ 3 jam @20 detik) —
 * tidak disimpan ke Room/tabel mana pun, sehingga tidak menyentuh struktur aplikasi maupun
 * database yang sudah terimplementasi. Perhitungan deret waktu ada di `InquiryRealtimeSeries.kt`
 * (murni, bisa diuji). Yang digambar selalu hasil penyaringan rentang + dekimasi LTTB
 * (`inquiryPointsForChart`) supaya render tetap ringan tanpa kehilangan lonjakan.
 *
 * PEMILIH RENTANG WAKTU (15 MENIT / 1 JAM / SEMUA): filter titik relatif terhadap titik terbaru,
 * logika murninya ada di `inquiryFilterByRange` (InquiryRealtimeSeries.kt), dan label sumbu waktu
 * menyesuaikan rentang lewat `inquiryRangeTimeLabel`. State pilihan hidup di memori UI saja.
 */

/**
 * Palet identitas seri grafik (ditetapkan permintaan produk):
 * EVENT LIVE = cyan, LUNAS = hijau muda terang, BELUM BAYAR = merah terang.
 *
 * Varian terang dipakai pada kanvas navy gelap (tema default). Untuk tema LIGHT / OUTDOOR LIGHT
 * nada yang sama diturunkan (lebih pekat) supaya tetap terbaca di latar terang — identitas warna
 * tiap seri tidak berubah.
 */
internal data class InquiryChartPalette(
    val eventLive: Color,
    val lunas: Color,
    val belumBayar: Color,
    /**
     * TOTAL inquiry (LUNAS + BELUM BAYAR) — garis biru utama, seri pertama di kartu KPI
     * sebagaimana panel "Trend Hasil Inquiry" pada acuan tampilan (Total / Paid / Unpaid).
     */
    val total: Color = TotalBright
)

// Tema gelap (kanvas navy) — versi paling terang sesuai permintaan.
private val EventLiveBright = Color(0xFF22E1FF)
private val LunasBright = Color(0xFF7CF7A0)
private val BelumBayarBright = Color(0xFFFF5252)
// Total sengaja biru pekat (bukan cyan) supaya tetap terpisah jelas dari garis EVENT LIVE.
private val TotalBright = Color(0xFF4D8DFF)
// Tema terang.
private val EventLiveLight = Color(0xFF0E7490)
private val LunasLight = Color(0xFF1B9E4B)
private val BelumBayarLight = Color(0xFFE11D2E)
private val TotalLight = Color(0xFF1D4ED8)
// Tema luar ruangan (kontras tinggi, sinar matahari).
private val EventLiveOutdoor = Color(0xFF00A7C4)
private val LunasOutdoor = Color(0xFF0B7A33)
private val BelumBayarOutdoor = Color(0xFFC81E1E)
private val TotalOutdoor = Color(0xFF0B57D0)

private const val CHART_SAMPLE_TICK_MS = 20_000L

/** Periode satu siklus gelombang gradien area TOTAL (nanodetik) — ±5 detik, halus & tenang. */
private const val WAVE_PERIOD_NANOS = 5_000_000_000L

/**
 * Geometri plot untuk pemetaan TAP → indeks titik (dipakai `inquiryNearestIndexForTap`).
 * Diisi ulang setiap frame penggambaran; padding kiri berada di dalam Canvas sehingga fraksi
 * posisi sentuh dihitung terhadap sumbu yang sama dengan titik yang tergambar.
 */
internal var PLOT_PAD_LEFT_PX = 0f
internal var PLOT_WIDTH_PX = 1f

@Composable
internal fun rememberInquiryChartPalette(): InquiryChartPalette {
    val tokens = bmaxTokens()
    return remember(tokens.isDark, tokens.isOutdoor) {
        when {
            tokens.isOutdoor ->
                InquiryChartPalette(EventLiveOutdoor, LunasOutdoor, BelumBayarOutdoor, TotalOutdoor)
            tokens.isDark ->
                InquiryChartPalette(EventLiveBright, LunasBright, BelumBayarBright, TotalBright)
            else -> InquiryChartPalette(EventLiveLight, LunasLight, BelumBayarLight, TotalLight)
        }
    }
}

/**
 * Menyusun deret waktu tiga seri dari KPI periode + feed inquiry LUNAS, lalu menambah sampel baru
 * selama layar terbuka. Semua perhitungan terjadi di memori UI — read-only terhadap repository.
 */
@Composable
internal fun rememberInquirySeriesPoints(
    paidFeed: List<PaidInquiryEvent>,
    lunasCount: Int,
    belumBayarCount: Int,
    eventLiveCount: Int
): List<InquirySeriesPoint> {
    val buffer = remember { mutableStateListOf<InquirySeriesPoint>() }
    var seededFromFeed by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }

    // Denyut waktu: grafik tetap bergerak walau KPI kebetulan tidak berubah (mis. malam sepi).
    LaunchedEffect(Unit) {
        while (true) {
            delay(CHART_SAMPLE_TICK_MS)
            tick += 1
        }
    }

    // KPI periode harus sudah terisi sebelum titik pertama dibuat (lihat `inquirySeriesReady`).
    val kpiReady = inquirySeriesReady(lunasCount, belumBayarCount)

    // Pembaruan buffer dilakukan SINKRON dalam kalkulator remember (bukan di LaunchedEffect):
    // bila ditunda ke efek, recomposition yang dipicu denyut waktu/KPI akan membaca buffer LAMA
    // — titik baru baru masuk satu denyut kemudian dan grafik terlihat "membeku". Salinan
    // stabil dikembalikan per perubahan kunci sehingga LTTB, KPI, dan batch ikut menghitung ulang.
    val seriesSnapshot = remember(tick, kpiReady, paidFeed, lunasCount, belumBayarCount, eventLiveCount) {
        if (kpiReady) {
            val now = System.currentTimeMillis()
            val nowPoint = InquirySeriesPoint(
                timeMs = now,
                timeLabel = inquiryClockLabel(now),
                lunas = lunasCount.coerceAtLeast(0),
                belumBayar = belumBayarCount.coerceAtLeast(0),
                eventLive = eventLiveCount.coerceAtLeast(0)
            )

            // Sekali saja: bangun riwayat dari anchor feed (rekonstruksi mundur dari KPI saat ini).
            if (!seededFromFeed && paidFeed.isNotEmpty()) {
                seededFromFeed = true
                buffer.clear()
                buffer.addAll(
                    rebuildInquirySeriesFromFeed(
                        paidFeed = paidFeed,
                        lunasCount = lunasCount,
                        belumBayarCount = belumBayarCount,
                        eventLiveCount = eventLiveCount,
                        nowMillis = now
                    )
                )
            } else {
                // Sampling berjalan: tambah titik saat nilai berubah, kalau tidak cukup perbarui
                // titik terakhir (label jam tetap mengikuti "sekarang" tanpa membuat ekor datar
                // memanjang).
                val last = buffer.lastOrNull()
                val changed = last == null ||
                    last.lunas != nowPoint.lunas ||
                    last.belumBayar != nowPoint.belumBayar ||
                    last.eventLive != nowPoint.eventLive
                if (changed || buffer.isEmpty()) {
                    buffer.add(nowPoint)
                } else {
                    buffer[buffer.lastIndex] = nowPoint
                }
                while (buffer.size > INQUIRY_CHART_RAW_MAX_POINTS) buffer.removeAt(0)
            }
        }
        buffer.toList()
    }

    return seriesSnapshot
}

// --------------------------------- PEMILIH RENTANG WAKTU

/**
 * Baris chip pemilih rentang waktu grafik: 15 MENIT / 1 JAM / SEMUA.
 * Murni state UI (`selected` dikelola pemanggil dengan `remember`) — tidak menyentuh
 * repository/database. Pola visual mengikuti chip rentang pada layar laporan.
 */
@Composable
internal fun InquiryTimeRangeSelector(
    selected: InquiryTimeRange,
    onSelect: (InquiryTimeRange) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("inquiry_time_range_selector"),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        InquiryTimeRange.visible.forEach { range ->
            val isSelected = range == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .testTag("inquiry_range_${range.name.lowercase()}")
                    .clip(RoundedCornerShape(9.dp))
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    )
                    .border(
                        1.dp,
                        if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        RoundedCornerShape(9.dp)
                    )
                    .height(48.dp)
                    .clickable { onSelect(range) },

                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = range.chipLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (isSelected) FontWeight.Black else FontWeight.Medium,
                        color = if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        letterSpacing = 0.3.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ---------------------------------------------------------------- KPI CARDS

/**
 * Empat kartu KPI mini di atas plot (acuan tampilan): Total Inquiry, Lunas, Belum Bayar, dan
 * Event Live — nilai terbaru + delta dalam jendela terpilih, dengan ikon dan latar tinted warna
 * seri. Disusun SATU BARIS agar kartu grafik ringkas. Murni tampilan dari deret yang sama dengan
 * grafik (memori UI).
 */
/**
 * Durasi denyut titik terbaru di grafik — SATU rumus dipakai grafik DAN riak kartu KPI agar
 * keduanya selalu sinkron (memicu & selesai pada momen yang sama).
 */
internal fun inquiryPulseDurationMs(baseMs: Long): Int =
    (baseMs * 2.2f).toInt().coerceIn(120, 1_500)

/** Besar sentakan jarum saat event Realtime masuk (derajat) — kecil & halus, aksen bukan gangguan. */
private const val EVENT_JERK_DEG = 8f

/**
 * Kurva SENTAKAN JARUM saat event Realtime masuk — offset derajat (0f..[EVENT_JERK_DEG]) dari
 * progres 0f..1f:
 *  - 0.0–0.3 : MENYENTAK — jarum terdorong ke depan (searah jarum jam) secara cepat,
 *  - 0.3–1.0 : KEMBALI — mudur ke sudut sebenarnya dengan pelanan (pemanggil memakai easing
 *              FastOutSlowIn sehingga fase ini terasa karat/mengendap).
 *
 * f(0)=0, puncak f(0.3)=[EVENT_JERK_DEG], f(1)=0 — SELALU KEMBALI KE NOL sehingga jarum berakhir
 * tepat di sudut nilai sebenarnya (settle — aman test Roborazzi, bukan animasi infinite).
 * Murni fungsi: satu rumus dipakai render & unit test. Progres di luar 0..1 dijepit ke netral.
 */
internal fun inquiryEventJerkOffsetDeg(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    return when {
        p >= 1f -> 0f
        p < 0.3f -> (p / 0.3f) * EVENT_JERK_DEG
        else -> (1f - (p - 0.3f) / 0.7f) * EVENT_JERK_DEG
    }
}

/**
 * Durasi satu siklus sentak+kembali jarum (dan kilat bingkai kartu) dari BASIS animasi
 * Pengaturan — satu rumus dipakai gauge & kartu agar bergerak sebagai satu kesatuan.
 * Mode Mati (baseMs 0) tidak pernah memakai durasi ini (langsung netral).
 */
internal fun inquiryEventJerkDurationMs(baseMs: Long): Int =
    (baseMs * 1.8f).toInt().coerceIn(160, 1_400)

private data class InquiryKpiSpec(
    val label: String,
    val value: Int?,
    val delta: Int?,
    val color: Color,
    val icon: ImageVector,
    val changed: Boolean
)

@Composable
internal fun InquiryKpiCards(
    palette: InquiryChartPalette,
    points: List<InquirySeriesPoint>,
    modifier: Modifier = Modifier,
    /**
     * Durasi BASIS animasi dari Pengaturan (0 = animasi mati). Riak kartu dipicu oleh pembaruan
     * deret yang SAMA dengan denyut titik terbaru grafik dan berdurasi persis sama — kartu yang
     * nilainya berubah terlihat "membesar-besar" bersama denyut pada plot.
     */
    pulseBaseMs: Long = 420L,
    /** 4 = satu baris ringkas; 2 = grid 2x2 untuk dialog Detail Inquiry. */
    columns: Int = 4
) {
    val first = points.firstOrNull()
    val last = points.lastOrNull()
    val previous = points.getOrNull(points.size - 2)

    // Riak sinkron: pemicu = identitas pembaruan deret (dataId) — sama persis dengan denyut
    // titik terbaru pada grafik; durasi = rumus bersama [inquiryPulseDurationMs]. Mode Mati
    // (pulseBaseMs 0) tidak pernah menganimasikan apa pun.
    val dataId = points.lastOrNull()?.timeMs ?: 0L
    val ripple = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(dataId, pulseBaseMs) {
        if (dataId != 0L && pulseBaseMs > 0L) {
            ripple.snapTo(0f)
            ripple.animateTo(
                1f,
                androidx.compose.animation.core.tween(
                    durationMillis = inquiryPulseDurationMs(pulseBaseMs),
                    easing = androidx.compose.animation.core.FastOutSlowInEasing
                )
            )
        } else {
            ripple.snapTo(1f)
        }
    }
    val rippleActive = pulseBaseMs > 0L && ripple.value < 1f
    val rippleProgress = ripple.value

    // Hanya kartu yang nilainya BARUS berubah (dibanding titik sebelumnya) yang beriak.
    val totalChanged = previous == null || last == null ||
        (previous.lunas + previous.belumBayar) != (last.lunas + last.belumBayar)
    val lunasChanged = previous == null || last == null || previous.lunas != last.lunas
    val belumChanged = previous == null || last == null || previous.belumBayar != last.belumBayar
    val eventChanged = previous == null || last == null || previous.eventLive != last.eventLive

    val cards = listOf(
        InquiryKpiSpec(
            label = "Total Inquiry",
            value = last?.total,
            delta = inquirySeriesDelta(last?.total, first?.total),
            color = palette.total,
            icon = Icons.Default.Storage,
            changed = totalChanged
        ),
        InquiryKpiSpec(
            label = "Lunas",
            value = last?.lunas,
            delta = inquirySeriesDelta(last?.lunas, first?.lunas),
            color = palette.lunas,
            icon = Icons.Default.CheckCircle,
            changed = lunasChanged
        ),
        InquiryKpiSpec(
            label = "Belum Bayar",
            value = last?.belumBayar,
            delta = inquirySeriesDelta(last?.belumBayar, first?.belumBayar),
            color = palette.belumBayar,
            icon = Icons.Default.Error,
            changed = belumChanged
        ),
        InquiryKpiSpec(
            label = "Event Live",
            value = last?.eventLive,
            delta = inquirySeriesDelta(last?.eventLive, first?.eventLive),
            color = palette.eventLive,
            icon = Icons.Default.WifiTethering,
            changed = eventChanged
        )
    )
    val columnCount = columns.coerceIn(2, 4)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        cards.chunked(columnCount).forEach { rowCards ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                rowCards.forEach { card ->
                    InquiryKpiCard(
                        label = card.label,
                        value = card.value,
                        delta = card.delta,
                        color = card.color,
                        icon = card.icon,
                        modifier = Modifier.weight(1f),
                        rippled = rippleActive && card.changed,
                        rippleProgress = rippleProgress
                    )
                }
                repeat(columnCount - rowCards.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun InquiryKpiCard(
    label: String,
    value: Int?,
    delta: Int?,
    color: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    /** true saat kartu ini beriak (nilainya baru berubah bersama denyut plot). */
    rippled: Boolean = false,
    /** Progres riak 0f (mulai) → 1f (selesai); dipakai saat [rippled]. */
    rippleProgress: Float = 1f
) {
    // Riak: BINGKAI mengembang (ketebalan menipis) + latar menyala sesaat lalu memudar —
    // tergambar DI ATAS isi kartu (drawWithContent) supaya seluruh permukaan ikut "bernafas".
    val rippleModifier = if (rippled) {
        val glowAlpha = (1f - rippleProgress) * 0.35f
        val frameWidth = (1f + 2.2f * (1f - rippleProgress)).dp
        modifier
            .drawWithContent {
                drawContent()
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            color.copy(alpha = glowAlpha * 0.55f),
                            color.copy(alpha = glowAlpha * 0.10f)
                        ),
                        startY = 0f,
                        endY = size.height
                    ),
                    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
                )
                drawRoundRect(
                    color = color.copy(alpha = 0.30f + glowAlpha),
                    topLeft = Offset.Zero,
                    size = Size(size.width, size.height),
                    style = Stroke(width = frameWidth.toPx()),
                    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
                )
            }
    } else {
        modifier
    }
    Column(
        modifier = rippleModifier
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.32f), RoundedCornerShape(10.dp))
            .padding(horizontal = 5.dp, vertical = 5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(imageVector = icon, contentDescription = label, tint = color, modifier = Modifier.size(11.dp))
            Spacer(modifier = Modifier.width(3.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = color,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.5.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value?.let { "%,d".format(it).replace(',', '.') } ?: "--",
                style = MaterialTheme.typography.titleMedium.copy(
                    color = color,
                    fontWeight = FontWeight.Black,
                    fontSize = 16.sp,
                    lineHeight = 17.sp
                ).withCirrelTabularFigures(),
                maxLines = 1
            )
            if (delta != null && delta != 0) {
                Spacer(modifier = Modifier.width(2.dp))
                Text(
                    text = (if (delta > 0) "↑" else "↓") + kotlin.math.abs(delta),
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = color.copy(alpha = 0.9f),
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.5.sp
                    ).withCirrelTabularFigures(),
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Metrik pendukung kartu utama setelah P1.3: hanya LUNAS dan BELUM BAYAR. Nilainya berasal dari
 * titik terakhir jendela rentang yang sama dengan gauge, bukan endpoint baru.
 */
@Composable
internal fun InquirySupportMetric(
    label: String,
    value: Int?,
    color: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.32f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(12.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = color,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.5.sp,
                    letterSpacing = 0.3.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value?.let { "%,d".format(it).replace(',', '.') } ?: "--",
            style = MaterialTheme.typography.titleLarge.copy(
                color = color,
                fontWeight = FontWeight.Black,
                fontSize = 20.sp,
                lineHeight = 22.sp
            ).withCirrelTabularFigures(),
            maxLines = 1
        )
    }
}

/**
 * Dialog Detail Inquiry: semua isi analitis yang dulu memenuhi kartu utama dipindahkan ke sini
 * (grid KPI 2x2, laju, batch, dan LUNAS terakhir). Kartu dashboard tetap satu fokus: gauge
 * kolektibilitas + dua metrik pendukung.
 */
@Composable
internal fun InquiryDetailDialog(
    palette: InquiryChartPalette,
    points: List<InquirySeriesPoint>,
    seriesPointCount: Int,
    timeRange: InquiryTimeRange,
    lastRealtimeUpdate: String,
    lastPaid: PaidInquiryEvent?,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.92f)
                .testTag("inquiry_detail_dialog"),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Storage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "DETAIL INQUIRY",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                letterSpacing = 0.6.sp
                            ),
                            maxLines = 1
                        )
                        Text(
                            text = "KPI, laju, batch, dan LUNAS terakhir",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            ),
                            maxLines = 1
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("inquiry_detail_close")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Tutup detail inquiry",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    thickness = 0.8.dp
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = "RINGKASAN INQUIRY",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            letterSpacing = 0.6.sp
                        )
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    InquiryKpiCards(
                        palette = palette,
                        points = points,
                        pulseBaseMs = 0L,
                        columns = 2
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    InquiryMiniStatTiles(
                        points = points,
                        palette = palette
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    InquiryBatchBreakdownCard(
                        points = points,
                        palette = palette,
                        timeRange = timeRange,
                        maxRows = 8,
                        modifier = Modifier.testTag("inquiry_batch_breakdown")
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            .border(
                                0.8.dp,
                                bmaxTokens().success.copy(alpha = 0.3f),
                                RoundedCornerShape(10.dp)
                            )
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (lastPaid != null &&
                                (points.size < 2 ||
                                    lastPaid.timestampMs >= (points.firstOrNull()?.timeMs ?: Long.MIN_VALUE))
                            ) {
                                "LUNAS terakhir: ${lastPaid.displayName} • Rp %,d"
                                    .format(lastPaid.amount).replace(',', '.') +
                                    (if (lastPaid.displayId.isNotBlank() && lastPaid.customerName.isNotBlank())
                                        " • IDPEL ${lastPaid.displayId}" else "") +
                                    " • ${lastPaid.dateLabel} ${lastPaid.timeLabel}"
                            } else {
                                "LUNAS terakhir ada di luar rentang ${timeRange.chipLabel}."
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            ).withCirrelTabularFigures(),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Jarum: kolektibilitas Lunas dari total inquiry periode  •  zona hijau ≥ 80%  •  " +
                            "${points.size} titik (dari $seriesPointCount)  •  rentang ${timeRange.chipLabel}  •  " +
                            inquiryRealtimeActivityLabel(lastRealtimeUpdate, points.lastOrNull()?.eventLive ?: 0),
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        ),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- CHART

/**
 * Line chart tiga garis + batang EVENT LIVE di dasar plot (acuan tampilan). Digambar penuh
 * dengan Canvas (tanpa library eksternal): kisi horizontal + label sumbu TUNGGAL, kurva halus
 * (Catmull-Rom → cubic Bezier), efek glow, titik penanda, garis putus-putus "sekarang",
 * serta keterangan detail titik terpilih (waktu + tiap seri + persentase). Tinggi grafik diisi
 * oleh pemanggil supaya tampilan bisa dimaksimalkan.
 */
@Composable
internal fun InquiryRealtimeLineChart(
    points: List<InquirySeriesPoint>,
    palette: InquiryChartPalette,
    modifier: Modifier = Modifier,
    height: Dp = 224.dp,
    /** Rentang waktu terpilih — label sumbu X menyesuaikan rentang ini. */
    timeRange: InquiryTimeRange = InquiryTimeRange.H4,
    /** Acuan "sekarang" untuk format label ALL (disuntik agar bisa diuji). */
    nowMillis: Long = System.currentTimeMillis(),
    /** Sumbu X sentuhan (px) → indeks titik (null = pakai pemetaan terdekat bawaan). */
    onTapX: ((Float) -> Int?)? = null,
    /** Titik terpilih (hasil tap) yang disorot crosshair + tooltip; null = tidak ada seleksi. */
    selectedIndex: Int? = null,
    /**
     * Durasi BASIS animasi (ms) dari Pengaturan → Animasi Grafik; 0 = animasi MATI
     * (perubahan data langsung tergambar tanpa transisi — hemat baterai). Seluruh durasi
     * turunan (reveal, slide, denyut, kilat) diskalakan dari nilai ini.
     */
    animationDurationMs: Long = 420L,
    /**
     * Gelombang gradien pada area TOTAL BERGERAK (fase kontinu). Default FALSE supaya render
     * test/unit deterministik (fase beku 0f); dashboard menyalakannya, dan hanya bila mode
     * animasi Pengaturan bukan "Mati". Frame berjalan hanya saat gelombang memang intensitas
     * > 0 — hemat baterai di malam sepi.
     */
    waveAnimated: Boolean = false
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f)
    val baselineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val nowLineColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.50f)
    val hasData = points.size >= 2

    // --- ANIMASI "HIDUP" (semua SETTLE, tanpa infinite transition agar test tidak menggantung)
    // Identitas data: berubah setiap kali deret diperbarui (titik baru/KPI berubah) → memicu
    // denyut titik terakhir & denyut kartu KPI, memberi kesan grafik bernafas mengikuti proses
    // inquiry Realtime.
    val dataId = points.lastOrNull()?.timeMs ?: 0L
    val pulse = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(dataId, animationDurationMs) {
        if (dataId != 0L && animationDurationMs > 0L) {
            pulse.snapTo(0f)
            pulse.animateTo(
                1f,
                androidx.compose.animation.core.tween(
                    // Rumus bersama dengan riak kartu KPI (InquiryKpiCards) — keduanya
                    // memicu & berakhir pada momen yang sama.
                    durationMillis = inquiryPulseDurationMs(animationDurationMs),
                    easing = androidx.compose.animation.core.FastOutSlowInEasing
                )
            )
        } else {
            pulse.snapTo(1f)
        }
    }
    // Reveal saat deret PERTAMA terisi: kurva & area tergambar menyapu dari kiri ke kanan
    // (0f → 1f, settle ±0,8 detik). Bila deret sudah ada sejak komposisi pertama, progress
    // mulai dari 1f (tanpa gerakan); denyut tetap memberi kesan hidup tiap pembaruan data.
    var revealStarted by remember { mutableStateOf(false) }
    val reveal = remember { androidx.compose.animation.core.Animatable(if (hasData) 1f else 0f) }
    LaunchedEffect(hasData, animationDurationMs) {
        if (hasData && !revealStarted) {
            revealStarted = true
            when {
                animationDurationMs <= 0L -> reveal.snapTo(1f)
                reveal.value < 1f -> reveal.animateTo(
                    1f,
                    androidx.compose.animation.core.tween(
                        durationMillis = (animationDurationMs * 1.9f).toInt().coerceIn(150, 1_600),
                        easing = androidx.compose.animation.core.FastOutSlowInEasing
                    )
                )
            }
        }
    }
    val revealProgress = reveal.value

    // Yang digambar selalu deret ramping hasil dekimasi LTTB (≤ patokan per rentang): buffer
    // mentah boleh panjang (≈3 jam), tetapi kurva/marker/label dibatasi agar render tetap ringan
    // dan grafik tetap terbaca. Bila jumlah titik sudah di bawah patokan, deret utuh kembali.
    val renderPoints = remember(points, timeRange) { inquiryPointsForChart(points, timeRange) }

    // --- SAPUAN "TITIK BARU MELUNCUR MASUK" (settle ±420 ms, tanpa infinite transition) ---
    // Saat satu titik BARU ditambahkan (deret memanjang), seluruh kurva mulai digambar
    // tergeser satu spasi ke kanan lalu meluncur halus ke posisi final — ilusi data Realtime
    // "masuk dari tepi kanan" tanpa lompatan. Ganti rentang/trim buffer TIDAK ikut meluncur.
    var slideStartMs by remember { mutableStateOf(0L) }
    val slideTick = remember { mutableStateOf(1f) }
    var lastSlideCount by remember { mutableStateOf(-1) }
    if (renderPoints.size != lastSlideCount) {
        // Hanya pertumbuhan TEPAT satu titik (titik baru masuk) yang meluncur; perpindahan
        // rentang (M15→H1→H4) atau seed ulang melompat banyak titik sekaligus — tanpa slide.
        // Mode MATI (durasi 0) juga langsung tanpa transisi.
        val appended = lastSlideCount != -1 && renderPoints.size == lastSlideCount + 1 &&
            animationDurationMs > 0L
        lastSlideCount = renderPoints.size
        slideStartMs = if (appended) System.currentTimeMillis() else 0L
        slideTick.value = if (appended) 0f else 1f
    }
    LaunchedEffect(slideStartMs) {
        if (slideStartMs == 0L) return@LaunchedEffect
        val durationNanos = animationDurationMs.coerceIn(150L, 1_500L) * 1_000_000L
        var firstFrameNanos = -1L
        var elapsedNanos = 0L
        while (elapsedNanos < durationNanos) {
            withFrameNanos { frameNanos ->
                if (firstFrameNanos == -1L) firstFrameNanos = frameNanos
                elapsedNanos = frameNanos - firstFrameNanos
            }
            slideTick.value = (elapsedNanos.toFloat() / durationNanos).coerceIn(0f, 1f)
        }
        slideTick.value = 1f
    }
    val slideEased = if (animationDurationMs <= 0L) 1f
    else androidx.compose.animation.core.FastOutSlowInEasing
        .transform(slideTick.value.coerceIn(0f, 1f))

    // --- KILAT BATANG EVENT LIVE (settle ±650 ms) ---
    // Saat nilai event pada titik TERBARU NAIK (event Realtime `public.billings` benar-benar
    // diterapkan), batang terakhir diberi kilat putih + halo mengembang yang memudar — mata
    // langsung menangkap momen event masuk. Penurunan nilai/ganti sesi tidak memicu kilat.
    var flashStartMs by remember { mutableStateOf(0L) }
    val flashTick = remember { mutableStateOf(1f) }
    var lastEventLiveCount by remember { mutableStateOf(-1) }
    val latestEventLive = points.lastOrNull()?.eventLive ?: 0
    if (latestEventLive != lastEventLiveCount) {
        if (lastEventLiveCount != -1 && latestEventLive > lastEventLiveCount && animationDurationMs > 0L) {
            flashStartMs = System.currentTimeMillis()
            flashTick.value = 0f
        }
        lastEventLiveCount = latestEventLive
    }
    LaunchedEffect(flashStartMs) {
        if (flashStartMs == 0L) return@LaunchedEffect
        val durationNanos = (animationDurationMs * 1.55f).toInt().coerceIn(150, 1_200) * 1_000_000L
        var firstFrameNanos = -1L
        var elapsedNanos = 0L
        while (elapsedNanos < durationNanos) {
            withFrameNanos { frameNanos ->
                if (firstFrameNanos == -1L) firstFrameNanos = frameNanos
                elapsedNanos = frameNanos - firstFrameNanos
            }
            flashTick.value = (elapsedNanos.toFloat() / durationNanos).coerceIn(0f, 1f)
        }
        flashTick.value = 1f
    }

    // --- GELOMBANG GRADIEN AREA TOTAL (intensitas mengikuti event Realtime jendela) ---
    // Intensitas 0f..1f dari PEAK event Live dalam jendela terpilih (murni, teruji) — peak
    // dipakai agar gelombang tetap hidup selama ada aktivitas dalam rentang. Fase berjalan
    // kontinu (periode ±5 dtk) HANYA bila [waveAnimated]; fase beku 0f untuk test deterministik.
    val waveIntensity = remember(renderPoints, timeRange) {
        val peak = renderPoints.maxOfOrNull { it.eventLive } ?: 0
        inquiryWaveIntensity(peak)
    }
    val wavePhase = remember { mutableStateOf(0f) }
    if (waveAnimated && waveIntensity > 0f) {
        LaunchedEffect(waveAnimated, waveIntensity) {
            var lastNanos = 0L
            var phase = wavePhase.value
            while (true) {
                withFrameNanos { frameNanos ->
                    if (lastNanos != 0L) {
                        phase = (phase + (frameNanos - lastNanos) / WAVE_PERIOD_NANOS).mod(1f)
                    }
                    lastNanos = frameNanos
                }
                wavePhase.value = phase
            }
        }
    }

    // --- Interaksi tap: titik terdekat posisi sentuh menjadi titik terpilih ---
    // Pemetaan posisi → indeks ada di `inquiryNearestIndexForTap` (murni, teruji). Seleksi dihapus
    // otomatis saat deret berganti (buffer live menambah titik / rentang dipindah).
    var selectionState by remember { mutableStateOf<Int?>(null) }
    // Seleksi dipertahankan walau titik baru mengalir (crosshair menetap pada stempel waktu
    // yang dipilih — deret hidup memperbarui snapshot tiap denyut 20 dtk, bukan alasan reset).
    // Direset hanya saat rentang diganti; indeks yang keluar jangkauan di-clamp saat dibaca.
    LaunchedEffect(timeRange) { selectionState = null }
    if ((selectionState ?: -1) >= points.size) selectionState = null
    // Keterangan detail SELALU ada: tanpa sentuhan kotak menempel pada titik TERAKHIR (data
    // terbaru, seperti acuan tampilan), dan berpindah ke titik lain begitu grafik disentuh.
    val activeSelection = selectedIndex ?: selectionState
        ?: if (renderPoints.size >= 2) renderPoints.lastIndex else null
    val handleTapX: (Float) -> Unit = onThreshold@{ tapX ->
        val mapped = onTapX?.invoke(tapX)
        selectionState = mapped ?: inquiryNearestIndexForTap(tapX, PLOT_PAD_LEFT_PX, PLOT_WIDTH_PX, renderPoints.size)
    }

    val axisPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .testTag("inquiry_line_chart")
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .testTag("inquiry_live_chart")
                .pointerInput(renderPoints.size, onTapX) {
                    detectTapGestures { offset -> handleTapX(offset.x) }
                }
        ) {
            val padLeft = 40.dp.toPx()
            val padRight = 12.dp.toPx()
            val padTop = 14.dp.toPx()
            val padBottom = 20.dp.toPx()
            val plotLeft = padLeft
            val plotTop = padTop
            val plotRight = (size.width - padRight).coerceAtLeast(padLeft + 8f)
            val plotBottom = (size.height - padBottom).coerceAtLeast(padTop + 8f)
            val plotWidth = plotRight - plotLeft
            val plotHeight = plotBottom - plotTop

            // Geometri plot dipublikasikan lewat konstanta agar pemetaan tap → indeks (murni,
            // teruji) selalu cocok dengan titik yang tergambar.
            PLOT_PAD_LEFT_PX = padLeft
            PLOT_WIDTH_PX = plotWidth

            axisPaint.textSize = 8.5.sp.toPx()

            // Domain TUNGGAL (sumbu kiri): jumlah tagihan. TOTAL ikut masuk domain karena ia
            // nilai terbesar (LUNAS + BELUM BAYAR). EVENT LIVE tidak lagi memakai sumbu kedua —
            // digambar sebagai batang di dasar plot.
            val countValues = if (hasData) {
                renderPoints.flatMap {
                    listOf(it.total.toDouble(), it.lunas.toDouble(), it.belumBayar.toDouble())
                }
            } else {
                listOf(0.0, 1.0)
            }
            val (countMin, countMax) = inquiryChartDomain(countValues)
            val countSpan = (countMax - countMin).coerceAtLeast(1e-6)

            val lastIndex = renderPoints.size - 1
            fun xAt(index: Int): Float =
                if (renderPoints.size <= 1) plotLeft + plotWidth / 2f
                else plotLeft + plotWidth * index / lastIndex.coerceAtLeast(1).toFloat()

            fun yCount(value: Double): Float =
                (plotBottom - ((value - countMin) / countSpan).toFloat().coerceIn(0f, 1f) * plotHeight)
                    .coerceIn(plotTop, plotBottom)

            // --- Latar plot: gradien biru khas chart (acuan tampilan) ---
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        palette.total.copy(alpha = 0.20f),
                        palette.total.copy(alpha = 0.02f)
                    ),
                    startY = plotTop,
                    endY = plotBottom
                ),
                topLeft = Offset(plotLeft, plotTop),
                size = Size(plotWidth, plotHeight),
                cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
            )

            // --- Kisi horizontal + label sumbu ganda ---
            val gridSteps = 4
            val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 5f))
            for (step in 0..gridSteps) {
                val fraction = step / gridSteps.toFloat()
                val y = plotBottom - fraction * plotHeight
                val isBaseline = step == 0
                drawLine(
                    color = if (isBaseline) baselineColor else gridColor,
                    start = Offset(plotLeft, y),
                    end = Offset(plotRight, y),
                    strokeWidth = if (isBaseline) 1.2.dp.toPx() else 1f,
                    pathEffect = if (isBaseline) null else dash
                )
                axisPaint.color = labelColor.toArgb()
                drawCanvasText(
                    paint = axisPaint,
                    text = inquiryCompactCount(countMin + countSpan * fraction),
                    x = plotLeft - 5.dp.toPx(),
                    y = y + 3.dp.toPx(),
                    align = AndroidPaint.Align.RIGHT
                )
            }

            if (hasData) {
                val totalYs = renderPoints.map { yCount(it.total.toDouble()) }
                val lunasYs = renderPoints.map { yCount(it.lunas.toDouble()) }
                val belumYs = renderPoints.map { yCount(it.belumBayar.toDouble()) }
                // Sapuan "titik baru meluncur masuk": seluruh kurva digeser satu spasi ke kanan
                // lalu meluncur ke posisi final (slideEased 0→1). Saat meluncur, segalanya
                // digambar di dalam plot (tepi kanan murni) supaya kurva terlihat masuk dari
                // tepi, bukan menimpa margin.
                val slideShiftPx = if (slideEased >= 1f) 0f
                else plotWidth / (renderPoints.size - 1).coerceAtLeast(1) * (1f - slideEased)
                val xs = renderPoints.indices.map { xAt(it) + slideShiftPx }
                // Tepi kanan sapuan reveal (0f → 1f): elemen digambar hanya bila berada di
                // kirinya — kurva "tumbuh" dari kiri ke kanan saat deret pertama terisi.
                val revealRight = plotLeft + plotWidth * revealProgress.coerceIn(0f, 1f)
                val clipRight = if (slideShiftPx > 0f) plotRight else (revealRight + 24f).coerceAtMost(plotRight)

                clipRect(
                    left = plotLeft - 24f,
                    top = plotTop - 8f,
                    right = clipRight,
                    bottom = plotBottom + 2.dp.toPx()
                ) {
                    // --- Area gradien (di bawah garis TOTAL, LUNAS & BELUM BAYAR) ---
                    drawSeriesArea(xs, totalYs, palette.total, plotTop, plotBottom, reveal = revealProgress)
                    drawSeriesArea(xs, lunasYs, palette.lunas, plotTop, plotBottom, reveal = revealProgress)
                    drawSeriesArea(xs, belumYs, palette.belumBayar, plotTop, plotBottom, reveal = revealProgress)

                    // --- Gelombang gradien BERGERAK di area TOTAL ---
                    // Intensitas = jumlah event Realtime jendela (peak). Dua pita sinus
                    // bergerak berlawanan arah memberi kesan permukaan air yang hidup; selalu
                    // digambar DI BAWAH kurva (intensitas < 1f) dan mengikuti clip reveal/slide.
                    if (waveIntensity > 0f) {
                        drawTotalWave(
                            xs = xs,
                            ys = totalYs,
                            color = palette.total,
                            top = plotTop,
                            bottom = plotBottom,
                            intensity = waveIntensity,
                            phase = wavePhase.value
                        )
                    }

                    // --- Batang EVENT LIVE di dasar plot (acuan tampilan) ---
                    // Tinggi batang proporsional nilai terbesar event dalam jendela (baris dasar
                    // terpisah supaya tidak menimpa kurva saat event banyak); 0 tetap menggambar
                    // tick kecil (marker batang nol), bukan menghilang. Batang terakhir yang
                    // nilainya BARUS NAIK diberi kilat putih + halo mengembang (memudar).
                    val liveMax = max(1, renderPoints.maxOf { it.eventLive }).toDouble()
                    val barBaseY = plotBottom - 2.dp.toPx()
                    val maxBarHeight = plotHeight * 0.12f
                    val barWidth = ((plotWidth / renderPoints.size) * 0.30f)
                        .coerceIn(1.4.dp.toPx(), 6.dp.toPx())
                    renderPoints.forEachIndexed { index, point ->
                        if (xs[index] > clipRight) return@forEachIndexed
                        val h = (point.eventLive / liveMax * maxBarHeight)
                            .coerceAtLeast(1.2.dp.toPx().toDouble())
                            .toFloat()
                        val isFlashing = index == renderPoints.lastIndex && flashTick.value < 1f
                        if (isFlashing) {
                            val f = flashTick.value
                            drawRoundRect(
                                color = lerp(palette.eventLive, Color.White, (1f - f) * 0.85f),
                                topLeft = Offset(xs[index] - barWidth / 2f, barBaseY - h),
                                size = Size(barWidth, h),
                                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                            )
                            drawCircle(
                                color = palette.eventLive.copy(alpha = (1f - f) * 0.50f),
                                radius = 4.dp.toPx() + 8.dp.toPx() * f,
                                center = Offset(xs[index], barBaseY - h / 2f)
                            )
                        } else {
                            drawRoundRect(
                                color = palette.eventLive,
                                topLeft = Offset(xs[index] - barWidth / 2f, barBaseY - h),
                                size = Size(barWidth, h),
                                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                            )
                        }
                    }

                    // --- Garis: BELUM BAYAR → LUNAS → TOTAL (garis utama) ---
                    drawGlowLine(xs, belumYs, palette.belumBayar, widthDp = 1.9f, top = plotTop, bottom = plotBottom, reveal = revealProgress)
                    drawGlowLine(xs, lunasYs, palette.lunas, widthDp = 2.1f, top = plotTop, bottom = plotBottom, reveal = revealProgress)
                    drawGlowLine(xs, totalYs, palette.total, widthDp = 2.3f, top = plotTop, bottom = plotBottom, reveal = revealProgress)

                    // --- Garis "SEKARANG" putus-putus (tampil setelah sapuan reveal selesai) ---
                    val nowX = xs.last()
                    if (revealProgress >= 1f) drawLine(
                        color = nowLineColor,
                        start = Offset(nowX, plotTop),
                        end = Offset(nowX, plotBottom),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 4f))
                    )

                    // --- Crosshair + sorot titik terpilih (titik terbaru atau hasil sentuhan) ---
                    val selIdx = activeSelection
                    if (revealProgress >= 1f && selIdx != null && selIdx in renderPoints.indices) {
                        val selX = xs[selIdx]
                        drawLine(
                            color = labelColor.copy(alpha = 0.55f),
                            start = Offset(selX, plotTop),
                            end = Offset(selX, plotBottom),
                            strokeWidth = 1.2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                        )
                        drawFocusMarker(Offset(selX, totalYs[selIdx]), palette.total)
                        drawFocusMarker(Offset(selX, lunasYs[selIdx]), palette.lunas)
                        drawFocusMarker(Offset(selX, belumYs[selIdx]), palette.belumBayar)
                    }

                    // --- Titik penanda ---
                    val dotRadius = 1.9.dp.toPx()
                    xs.indices.forEach { index ->
                        if (xs[index] > clipRight) return@forEach
                        drawMarker(Offset(xs[index], belumYs[index]), palette.belumBayar, dotRadius)
                        drawMarker(Offset(xs[index], lunasYs[index]), palette.lunas, dotRadius)
                        drawMarker(Offset(xs[index], totalYs[index]), palette.total, dotRadius * 1.05f)
                    }
                    // Titik terakhir tiap seri diberi sorotan cincin (EVENT LIVE berupa batang).
                    if (revealProgress >= 1f) {
                        drawFocusMarker(Offset(nowX, totalYs.last()), palette.total)
                        drawFocusMarker(Offset(nowX, lunasYs.last()), palette.lunas)
                        drawFocusMarker(Offset(nowX, belumYs.last()), palette.belumBayar)
                        // Denyut "hidup" pada titik terbaru: cincin mengembang & memudar setiap kali
                        // data inquiry diperbarui — menandai aliran Realtime tanpa animasi tanpa akhir.
                        drawCircle(
                            color = palette.total.copy(alpha = (1f - pulse.value) * 0.45f),
                            radius = 3.dp.toPx() + 9.dp.toPx() * pulse.value,
                            center = Offset(nowX, totalYs.last())
                        )
                    }
                }

                // Catatan: label angka di dalam plot sengaja tidak lagi digambar. Angka terbaru
                // kini dibaca dari keterangan detail di atas plot (waktu + TOTAL/LUNAS/BELUM
                // BAYAR + persentase) dan dari kartu KPI, sehingga tidak ada teks yang saling
                // menimpa kurva/garis "SEKARANG".
            }

            // --- Label waktu pada sumbu X: acuan tampilan memakai label PER JAM utuh ---
            // (14:00, 15:00, …). Bila jendela ≤ 1 jam, mundur ke pembagian proporsional
            // (pertama/sepertiga/duapertiga/terakhir) memakai `inquiryRangeTimeLabel`.
            if (renderPoints.size >= 1) {
                axisPaint.color = labelColor.toArgb()
                axisPaint.textSize = 8.sp.toPx()
                if (timeRange == InquiryTimeRange.H4 || timeRange == InquiryTimeRange.ALL) {
                    val windowStart = renderPoints.first().timeMs
                    val windowEnd = max(renderPoints.last().timeMs, nowMillis)
                    val firstHour = windowStart - windowStart.mod(3_600_000L) + 3_600_000L
                    var hourMark = firstHour
                    while (hourMark < windowEnd) {
                        val fraction = (hourMark - windowStart).toDouble() / (windowEnd - windowStart).coerceAtLeast(1)
                        val x = plotLeft + plotWidth * fraction.toFloat()
                        axisPaint.textAlign = AndroidPaint.Align.CENTER
                        drawCanvasText(
                            paint = axisPaint,
                            text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(hourMark)),
                            x = x.coerceIn(plotLeft + 14.dp.toPx(), plotRight - 14.dp.toPx()),
                            y = plotBottom + 13.dp.toPx()
                        )
                        hourMark += 3_600_000L
                    }
                } else {
                    val indices = if (renderPoints.size <= 4) renderPoints.indices.toList()
                    else listOf(0, renderPoints.size / 3, renderPoints.size * 2 / 3, lastIndex).distinct()
                    indices.forEach { index ->
                        val align = when (index) {
                            0 -> AndroidPaint.Align.LEFT
                            lastIndex -> AndroidPaint.Align.RIGHT
                            else -> AndroidPaint.Align.CENTER
                        }
                        axisPaint.textAlign = align
                        drawCanvasText(
                            paint = axisPaint,
                            text = inquiryRangeTimeLabel(renderPoints[index].timeMs, timeRange, nowMillis),
                            x = xAt(index),
                            y = plotBottom + 13.dp.toPx(),
                            align = align
                        )
                    }
                }
            }
        }

        if (!hasData) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Menunggu data inquiry LUNAS dari server…",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    ),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
            }
        }

        // --- Keterangan detail nilai titik terpilih ---
        // Menetap pada titik terbaru, lalu menempel ke titik lain begitu grafik disentuh
        // (pola yang sama dengan acuan tampilan: waktu + TOTAL/PAID/UNPAID + persentase).
        val selectedIdx = activeSelection
        val tipPoint = if (selectedIdx != null) {
            renderPoints.getOrNull(selectedIdx)?.let { InquiryTooltipPoint.of(it) }
        } else {
            null
        }
        if (tipPoint != null && selectedIdx != null) {
            InquiryChartTooltip(
                point = tipPoint,
                timeLabel = inquiryRangeTimeLabel(renderPoints[selectedIdx].timeMs, timeRange, nowMillis),
                palette = palette,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 8.dp, end = 36.dp)
                    .testTag("inquiry_chart_tooltip")
            )
        }
    }
}

// ---------------------------------------------------------------- TOOLTIP

/** Nilai ringkas seri untuk satu titik waktu (isi keterangan detail grafik). */
internal data class InquiryTooltipPoint(
    val lunas: Int,
    val belumBayar: Int,
    val eventLive: Int
) {
    /** TOTAL = LUNAS + BELUM BAYAR (turunan dari dua angka yang sudah ada). */
    val total: Int get() = lunas + belumBayar

    companion object {
        fun of(point: InquirySeriesPoint) =
            InquiryTooltipPoint(point.lunas, point.belumBayar, point.eventLive)
    }
}

/**
 * Kartu keterangan detail: waktu + nilai tiap seri pada titik yang ditunjuk, lengkap dengan
 * porsi LUNAS/BELUM BAYAR terhadap TOTAL (mis. "LUNAS 336 (81,6%)").
 *
 * Tampil menetap di dalam plot dan mengikuti palet seri, sehingga komposisi hasil inquiry dapat
 * dibaca tanpa membuka layar lain.
 */
@Composable
internal fun InquiryChartTooltip(
    point: InquiryTooltipPoint,
    timeLabel: String,
    palette: InquiryChartPalette,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
            .border(0.9.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f), RoundedCornerShape(9.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = timeLabel,
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
                fontSize = 8.5.sp
            ),
            maxLines = 1
        )
        InquiryTooltipValue("Total", inquiryThousandFormat(point.total), palette.total)
        InquiryTooltipValue(
            "Lunas",
            inquiryThousandFormat(point.lunas) +
                " (${inquirySharePercentLabel(point.lunas, point.total)})",
            palette.lunas
        )
        InquiryTooltipValue(
            "Belum Bayar",
            inquiryThousandFormat(point.belumBayar) +
                " (${inquirySharePercentLabel(point.belumBayar, point.total)})",
            palette.belumBayar
        )
        InquiryTooltipValue("Event Live", point.eventLive.toString(), palette.eventLive)
    }
}

@Composable
private fun InquiryTooltipValue(label: String, value: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .width(7.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = "$label $value",
            style = MaterialTheme.typography.labelSmall.copy(
                color = color,
                fontWeight = FontWeight.Black,
                fontSize = 8.5.sp
            ),
            maxLines = 1
        )
    }
}

// ---------------------------------------------------------------- DRAW HELPERS

/** Kurva halus Catmull-Rom → cubic Bezier, titik kontrol diklem di dalam area plot. */
private fun smoothPath(xs: List<Float>, ys: List<Float>, top: Float, bottom: Float): Path {
    val path = Path()
    if (xs.isEmpty()) return path
    path.moveTo(xs[0], ys[0])
    if (xs.size == 1) return path
    val tension = 0.22f
    for (i in 0 until xs.size - 1) {
        val x0 = if (i == 0) xs[0] else xs[i - 1]
        val y0 = if (i == 0) ys[0] else ys[i - 1]
        val x1 = xs[i]; val y1 = ys[i]
        val x2 = xs[i + 1]; val y2 = ys[i + 1]
        val x3 = if (i + 2 < xs.size) xs[i + 2] else x2
        val y3 = if (i + 2 < ys.size) ys[i + 2] else y2
        val c1x = x1 + (x2 - x0) * tension
        val c1y = (y1 + (y2 - y0) * tension).coerceIn(top, bottom)
        val c2x = x2 - (x3 - x1) * tension
        val c2y = (y2 - (y3 - y1) * tension).coerceIn(top, bottom)
        path.cubicTo(c1x, c1y, c2x, c2y, x2, y2)
    }
    return path
}

/**
 * Garis dengan tiga lapis: halo lebar → glow → garis tajam (efek "electric"). [reveal] 0f–1f
 * memotong gambar pada sapuan kiri→kanan (animasi masuk deret); 1f berarti utuh tanpa pemotongan.
 */
private fun DrawScope.drawGlowLine(
    xs: List<Float>,
    ys: List<Float>,
    color: Color,
    widthDp: Float,
    dashes: FloatArray? = null,
    top: Float = 0f,
    bottom: Float = size.height,
    reveal: Float = 1f
) {
    if (xs.size < 2) return
    if (reveal < 1f) {
        val rightEdge = xs.first() + (xs.last() - xs.first()) * reveal.coerceIn(0f, 1f) + 24f
        return clipRect(left = xs.first() - 24f, top = top, right = rightEdge, bottom = bottom) {
            drawGlowLine(xs, ys, color, widthDp, dashes, top, bottom)
        }
    }
    val path = smoothPath(xs, ys, top, bottom)
    val effect = dashes?.let { PathEffect.dashPathEffect(it) }
    val strokeWidth = widthDp.dp.toPx()
    drawPath(
        path = path,
        color = color.copy(alpha = 0.14f),
        style = Stroke(width = strokeWidth * 3.4f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect)
    )
    drawPath(
        path = path,
        color = color.copy(alpha = 0.28f),
        style = Stroke(width = strokeWidth * 2.0f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect)
    )
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect)
    )
}

/**
 * Area gradien di bawah sebuah garis. [reveal] 0f–1f memotong gambar pada sapuan kiri→kanan
 * (animasi masuk deret); 1f berarti utuh tanpa pemotongan.
 */
private fun DrawScope.drawSeriesArea(
    xs: List<Float>,
    ys: List<Float>,
    color: Color,
    top: Float,
    bottom: Float,
    reveal: Float = 1f
) {
    if (xs.size < 2) return
    if (reveal < 1f) {
        val rightEdge = xs.first() + (xs.last() - xs.first()) * reveal.coerceIn(0f, 1f) + 24f
        return clipRect(left = xs.first() - 24f, top = top, right = rightEdge, bottom = bottom) {
            drawSeriesArea(xs, ys, color, top, bottom)
        }
    }
    val path = smoothPath(xs, ys, top, bottom)
    path.lineTo(xs.last(), bottom)
    path.lineTo(xs.first(), bottom)
    path.close()
    drawPath(
        path = path,
        brush = Brush.verticalGradient(
            colors = listOf(color.copy(alpha = 0.26f), color.copy(alpha = 0.0f)),
            startY = top,
            endY = bottom
        )
    )
}

private fun DrawScope.drawMarker(center: Offset, color: Color, radius: Float) {
    drawCircle(color = color.copy(alpha = 0.18f), radius = radius * 2.6f, center = center)
    drawCircle(color = color, radius = radius, center = center)
}

/**
 * GELOMBANG GRADIEN BERGERAK pada area di bawah kurva TOTAL — intensitas mengikuti jumlah
 * event Realtime dalam jendela terpilih ([intensity] 0f..1f dari `inquiryWaveIntensity`).
 *
 * Dua pita sinus transparan bergerak berlawanan arah (fase [phase] 0f..1f, periode ±5 dtk):
 * pita utama dari tepi kanan, pita sekunder dari kiri — silangannya memberi kesan permukaan
 * air yang hidup di bawah kurva. Intensitas selalu < 1f sehingga gelombang berada DI BAWAH
 * kurva TOTAL, tidak menenggelamkannya. Untuk posisi X non-uniform (LTTB) gelombang dihitung
 * dari progress horizontal, bukan indeks, agar panjang gelombang tetap seragam.
 */
private fun DrawScope.drawTotalWave(
    xs: List<Float>,
    ys: List<Float>,
    color: Color,
    top: Float,
    bottom: Float,
    intensity: Float,
    phase: Float
) {
    if (xs.size < 2 || intensity <= 0f) return
    val left = xs.first()
    val span = (xs.last() - left).coerceAtLeast(1f)
    val amplitude = (bottom - top) * 0.028f * intensity
    val baseAlpha = 0.20f * intensity

    fun wavePath(offsetFrac: Float, ampScale: Float, waves: Float): Path {
        val path = Path()
        path.moveTo(xs.first(), ys.first())
        for (i in 1 until xs.size) {
            val progress = (xs[i] - left) / span
            val x = xs[i]
            val y = ys[i] +
                amplitude * ampScale * kotlin.math.sin((progress * waves + phase + offsetFrac) * 2f * kotlin.math.PI.toFloat())
            path.lineTo(x, y)
        }
        path.lineTo(xs.last(), bottom)
        path.lineTo(xs.first(), bottom)
        path.close()
        return path
    }

    // Pita utama: 3 gelombang, bergerak ke kiri; pita sekunder: 2 gelombang, bergerak ke kanan
    // (offset fase setengah siklus). Warna seri TOTAL — identitas tetap pada pemilik area.
    drawPath(
        path = wavePath(offsetFrac = 0f, ampScale = 1f, waves = 3f),
        brush = Brush.verticalGradient(
            colors = listOf(
                color.copy(alpha = baseAlpha),
                color.copy(alpha = baseAlpha * 0.25f),
                Color.Transparent
            ),
            startY = top,
            endY = bottom
        )
    )
    drawPath(
        path = wavePath(offsetFrac = 0.5f, ampScale = 0.7f, waves = 2f),
        brush = Brush.verticalGradient(
            colors = listOf(
                color.copy(alpha = baseAlpha * 0.8f),
                Color.Transparent
            ),
            startY = top,
            endY = bottom
        )
    )
}

/** Penanda titik terakhir: cincin halo + inti terang. */
private fun DrawScope.drawFocusMarker(center: Offset, color: Color) {
    drawCircle(color = color.copy(alpha = 0.16f), radius = 8.dp.toPx(), center = center)
    drawCircle(color = color.copy(alpha = 0.45f), radius = 4.6.dp.toPx(), center = center)
    drawCircle(color = color, radius = 3.0.dp.toPx(), center = center)
    drawCircle(color = Color.White.copy(alpha = 0.85f), radius = 1.1.dp.toPx(), center = center)
}

private fun DrawScope.drawCanvasText(
    paint: AndroidPaint,
    text: String,
    x: Float,
    y: Float,
    align: AndroidPaint.Align = AndroidPaint.Align.LEFT
) {
    paint.textAlign = align
    paint.setShadowLayer(3.5f, 0f, 0f, 0xB0000000.toInt())
    drawContext.canvas.nativeCanvas.drawText(text, x, y, paint)
    paint.clearShadowLayer()
}

/**
 * PERFORMA PER BATCH (20 MENIT) — di bawah grafik, memakai RENTANG yang sama.
 * ===========================================================================
 *
 * Mengagregasi titik deret yang SAMA dengan grafik menjadi baris per batch 20 menit (selisih
 * snapshot antar ujung bucket — jumlah inquiry pada batch itu, bukan angka kumulatif): kolom
 * Batch ("11:00 - 11:20"), Total, bar mini LUNAS (hijau) vs BELUM BAYAR (merah) dengan persentase
 * LUNAS, dan status (BERJALAN untuk batch terbaru, SELESAI untuk yang lewat). Baris batch baru
 * ditonjolkan halus supaya mata langsung menangkap batch yang sedang berjalan.
 *
 * Murni tampilan dari `inquiryBatchBreakdown` (teruji): tidak ada polling baru, tabel/kolom baru,
 * maupun penulisan database — seluruh state hidup di memori UI mengikuti rentang terpilih.
 */
@Composable
internal fun InquiryBatchBreakdownCard(
    points: List<InquirySeriesPoint>,
    palette: InquiryChartPalette,
    timeRange: InquiryTimeRange,
    modifier: Modifier = Modifier,
    /** Acuan "sekarang" — disuntik agar bisa diuji render tanpa flakiness zona waktu. */
    nowMillis: Long = System.currentTimeMillis(),
    /** Batas baris yang ditampilkan (terbaru dulu); null = tampilkan semua. */
    maxRows: Int? = 6
) {
    val batches = remember(points, timeRange, nowMillis) {
        inquiryBatchBreakdown(points, timeRange, nowMillis)
    }
    if (batches.isEmpty()) return

    val visibleBatches = remember(batches, maxRows) {
        if (maxRows == null || batches.size <= maxRows) batches else batches.takeLast(maxRows)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "PERFORMA PER BATCH (20 MENIT)",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 0.6.sp
                ),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "rentang ${timeRange.chipLabel}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            )
        }
        Spacer(modifier = Modifier.height(6.dp))

        visibleBatches.asReversed().forEachIndexed { reverseIndex, batch ->
            val isNewest = reverseIndex == 0
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (batch.isCurrent) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                        } else {
                            Color.Transparent
                        }
                    )
                    .padding(horizontal = 8.dp, vertical = 7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = batch.timeLabel,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isNewest) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (batch.isCurrent) "BERJALAN" else "SELESAI",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Black,
                            color = if (batch.isCurrent) {
                                palette.total
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        ),
                        maxLines = 1
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Total ${inquiryThousandFormat(batch.total)}",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 11.sp
                        ).withCirrelTabularFigures(),
                        modifier = Modifier.weight(0.9f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Lunas ${inquiryThousandFormat(batch.lunas)} (${batch.persenLunas})",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = palette.lunas,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp
                        ).withCirrelTabularFigures(),
                        modifier = Modifier.weight(1.4f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Belum ${inquiryThousandFormat(batch.belumBayar)}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = palette.belumBayar,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp
                        ).withCirrelTabularFigures(),
                        modifier = Modifier.weight(1.1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------- SPEEDOMETER KOLEKTIBILITAS

/**
 * SPEEDOMETER KOLEKTIBILITAS — pengganti grafik pada kartu INQUIRY REALTIME.
 * =========================================================================
 *
 * Gauge setengah-ke-atas terbuka di bawah (busur 270° mulai -135° hingga +135°, 0° = atas) dengan
 * zona kinerja merah/kuning/hijau, jarum berpijar, dan nilai % besar di tengah. Sumber angka
 * sama dengan kartu KPI: snapshot deret (LUNAS vs total inquiry) lewat [inquiryCollectionRatePercent].
 *
 * ANIMASI (settle, bukan infinite): sudut jarum memakai `animateFloatAsState` spring — selalu
 * berhenti setelah nilai berubah, sehingga aman untuk test Roborazzi `waitForIdle()`. Mode
 * animasi "Mati" dari Pengaturan (baseMs 0) memakai `snap` → jarum langsung menunjuk tanpa
 * transisi, hemat baterai.
 *
 * Murni tampilan dari deret yang sama dengan kartu KPI — tidak ada polling baru, tabel/kolom
 * baru, maupun penulisan database.
 */
@Composable
internal fun InquirySpeedometerGauge(
    points: List<InquirySeriesPoint>,
    modifier: Modifier = Modifier,
    /** Durasi BASIS animasi dari Pengaturan; 0 = jarum snap tanpa transisi. */
    animationDurationMs: Long = 420L,
    /** Nilai uji 0..100 — null = hitung dari [points] (jalur produksi). */
    overridePercent: Float? = null,
    /**
     * Penghitung event Realtime — PEMICU sentakan jarum + kilat bingkai kartu. Di produksi diisi
     * nilai seri EVENT LIVE terakhir; penghitung berubah = satu sentakan baru (settle).
     * Default -1L = tanpa pemicu (jadi pengujian angka tidak pernah tersentak).
     */
    eventTrigger: Long = -1L
) {
    val tokens = bmaxTokens()
    val last = points.lastOrNull()
    val totalNow = last?.total ?: 0
    val rate = overridePercent ?: inquiryCollectionRatePercent(
        lunas = last?.lunas ?: 0,
        total = totalNow
    )

    // ---- SENTAKAN EVENT REALTIME (settle) ----
    // Pemicu = [eventTrigger] berubah (event baru diterapkan). Satu siklus Animatable:
    // 0f -> 1f dengan easing FastOutSlowIn; offset jarum membaca kurva [inquiryEventJerkOffsetDeg]
    // (naik cepat ke puncak 30% durasi, lalu meluruh ke 0) dan bingkai kartu ikut menyala sekejap
    // (kilat paling terang di awal). Mode Mati (0L) dan pemicu awal -1/0 tidak pernah menyentak.
    val jerkAnim = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(eventTrigger, animationDurationMs) {
        if (eventTrigger > 0L && animationDurationMs > 0L) {
            jerkAnim.snapTo(0f)
            jerkAnim.animateTo(
                1f,
                androidx.compose.animation.core.tween(
                    durationMillis = inquiryEventJerkDurationMs(animationDurationMs),
                    easing = androidx.compose.animation.core.FastOutSlowInEasing
                )
            )
        } else {
            jerkAnim.snapTo(1f)
        }
    }
    val jerkActive = eventTrigger > 0L && animationDurationMs > 0L && jerkAnim.value < 1f
    val jerkOffsetDeg = if (jerkActive) inquiryEventJerkOffsetDeg(jerkAnim.value) else 0f
    val jerkGlowAlpha = if (jerkActive) (1f - jerkAnim.value) * 0.40f else 0f

    // Warna aksen mengikuti zona kinerja (merah < 60, kuning 60..79, hijau >= 80).
    val accent = inquiryRateZoneColor(
        percent = rate ?: 0f,
        danger = tokens.danger,
        warning = tokens.warning,
        success = tokens.success
    )

    // Zona busur diproyeksikan ke 0..1 — geometri sama dengan [inquiryGaugeAngle].
    val dangerColor = tokens.danger
    val warningColor = tokens.warning
    val successColor = tokens.success

    // Target sudut dari nilai rate + offset sentak event (0 saat netral — f(1)=0 menjamin
    // jarum selalu berakhir tepat di sudut nilai sebenarnya), lalu dianimasikan spring (settle)
    // — atau snap bila animasi dimatikan dari Pengaturan.
    val targetAngle = inquiryGaugeAngle(percent = rate ?: 0f) + jerkOffsetDeg
    val needleSpec = if (animationDurationMs > 0L) {
        spring<Float>(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        )
    } else {
        snap()
    }
    val needleAngle by animateFloatAsState(
        targetValue = targetAngle,
        animationSpec = needleSpec,
        label = "inquiry_gauge_needle"
    )

    // Bungkus: bingkai kartu ikut MENYALA SEKEJAP saat event Realtime masuk (drawWithContent DI
    // ATAS isi) — kilat paling terang di awal lalu meluruh; selesai = tidak ada sisa gambar.
    val gaugeModifier = if (jerkActive) {
        modifier.drawWithContent {
            drawContent()
            drawRoundRect(
                color = accent.copy(alpha = jerkGlowAlpha),
                topLeft = Offset.Zero,
                size = Size(size.width, size.height),
                style = Stroke(width = (1.5f + 2.5f * (1f - jerkAnim.value)).dp.toPx()),
                cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx())
            )
        }
    } else {
        modifier
    }

    BoxWithConstraints(modifier = gaugeModifier, contentAlignment = Alignment.Center) {
        // Tinggi gauge dalam dp — acuan skala elemen tengah (nilai % & label) agar proporsional
        // pada tinggi berapa pun (dashboard 200dp, render test 240dp).
        val gaugeHeightDp = maxHeight.value.coerceAtLeast(1f)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .testTag("inquiry_speedometer_gauge")
        ) {
            val stroke = 12.dp.toPx()
            val strokeHalf = stroke / 2f
            val gapDeg = 2.5f
            val arcRadius = min(size.width, size.height) / 2f - strokeHalf - 2.dp.toPx()
            val center = Offset(size.width / 2f, size.height / 2f)

            // Elemen NETRAL adaptif tema: putih transparan di tema gelap; abu teks-sekunder di
            // tema terang/outdoor (kartu putih — tanpa ini jarum & trek tak terlihat).
            val isDarkTheme = tokens.isDark
            val needleColor = if (isDarkTheme) Color.White else Color(0xFF0B1526)
            val tickColor = if (isDarkTheme) Color.White.copy(alpha = 0.30f)
            else tokens.textSecondary.copy(alpha = 0.50f)
            val trackColor = if (isDarkTheme) Color.White.copy(alpha = 0.07f)
            else tokens.textSecondary.copy(alpha = 0.14f)

            // ---- Trek dasar (navigasi visual) ----
            drawArcTransient(
                startDeg = -135f,
                sweepDeg = 270f,
                radius = arcRadius,
                center = center,
                stroke = stroke,
                color = trackColor
            )

            // ---- Zona kinerja 0..60 merah, 60..80 kuning, 80..100 hijau ----
            drawArcTransient(
                startDeg = inquiryGaugeAngle(0f) + gapDeg,
                sweepDeg = inquiryGaugeAngle(60f) - inquiryGaugeAngle(0f) - gapDeg * 2f,
                radius = arcRadius,
                center = center,
                stroke = stroke * 0.55f,
                color = dangerColor.copy(alpha = 0.85f)
            )
            drawArcTransient(
                startDeg = inquiryGaugeAngle(60f) + gapDeg,
                sweepDeg = inquiryGaugeAngle(80f) - inquiryGaugeAngle(60f) - gapDeg * 2f,
                radius = arcRadius,
                center = center,
                stroke = stroke * 0.55f,
                color = warningColor.copy(alpha = 0.85f)
            )
            drawArcTransient(
                startDeg = inquiryGaugeAngle(80f) + gapDeg,
                sweepDeg = inquiryGaugeAngle(100f) - inquiryGaugeAngle(80f) - gapDeg * 2f,
                radius = arcRadius,
                center = center,
                stroke = stroke * 0.55f,
                color = successColor.copy(alpha = 0.85f)
            )

            // ---- Ticks utama tiap 25% + angka 0/50/100 ----
            val tickInner = arcRadius - stroke * 0.9f
            val tickOuter = arcRadius + stroke * 0.55f
            val textPaint = AndroidPaint().apply {
                isAntiAlias = true
                color = 0xFF8B94A6.toInt()
                textSize = 10.sp.toPx()
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            listOf(0, 25, 50, 75, 100).forEach { pct ->
                val angRad = Math.toRadians(inquiryGaugeAngle(pct.toFloat()).toDouble())
                val cosV = cos(angRad).toFloat()
                val sinV = sin(angRad).toFloat()
                drawLine(
                    color = tickColor,
                    start = Offset(center.x + tickInner * sinV, center.y - tickInner * cosV),
                    end = Offset(center.x + tickOuter * sinV, center.y - tickOuter * cosV),
                    strokeWidth = 1.6.dp.toPx(),
                    cap = StrokeCap.Round
                )
                if (pct % 50 == 0) {
                    val labelRadius = tickOuter + 11.sp.toPx()
                    val lx = center.x + labelRadius * sinV
                    val ly = center.y - labelRadius * cosV
                    drawCanvasText(
                        paint = textPaint,
                        text = pct.toString(),
                        x = lx,
                        y = ly + textPaint.textSize / 3f,
                        align = AndroidPaint.Align.CENTER
                    )
                }
            }

            // ---- Jarum berpijar + hub pusat ----
            val needleAngleRad = Math.toRadians(needleAngle.toDouble())
            val needleCos = cos(needleAngleRad).toFloat()
            val needleSin = sin(needleAngleRad).toFloat()
            val needleLen = arcRadius - stroke * 1.15f
            val tailLen = 12.dp.toPx()
            val glow = accent.copy(alpha = 0.20f)
            drawLine(
                color = glow,
                start = Offset(center.x - tailLen * needleSin, center.y + tailLen * needleCos),
                end = Offset(center.x + needleLen * needleSin, center.y - needleLen * needleCos),
                strokeWidth = 5.5.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawLine(
                color = needleColor,
                start = Offset(center.x - tailLen * needleSin, center.y + tailLen * needleCos),
                end = Offset(center.x + needleLen * needleSin, center.y - needleLen * needleCos),
                strokeWidth = 2.6.dp.toPx(),
                cap = StrokeCap.Round
            )
            // Hub: cincin aksen + inti gelap + titik terang kecil (kesan pesawat).
            drawCircle(color = accent.copy(alpha = 0.35f), radius = 11.dp.toPx(), center = center)
            drawCircle(color = accent, radius = 7.dp.toPx(), center = center)
            drawCircle(color = Color(0xFF0B0F16), radius = 5.dp.toPx(), center = center)
            drawCircle(color = Color.White.copy(alpha = 0.85f), radius = 1.6.dp.toPx(), center = center)
        }

        // ---- Nilai % besar + label di tengah BAWAH gauge (area kosong busur 270°) —
        // tidak menimpa jarum/hub di pusat. ----
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = if (rate != null) "%.0f%%".format(rate) else "--%",
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.Black,
                    color = accent,
                    // Skala dengan tinggi gauge (nilai desain pada 240dp) — proporsional di
                    // tinggi berapa pun tanpa menimpa busur.
                    fontSize = (34f * gaugeHeightDp / 240f).sp
                ),
                modifier = Modifier.testTag("inquiry_gauge_value"),
                maxLines = 1
            )
            Text(
                text = "KOLEKTIBILITAS",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp,
                    letterSpacing = 2.4.sp
                ),
                maxLines = 1
            )
        }
    }
}

/**
 * Dua tile mini-stat di bawah speedometer: INQUIRY/JAM TERAKHIR dan RATA-RATA EVENT/MENIT —
 * pola visual persis kartu KPI (latar tinted + ikon + label + angka) dalam satu baris.
 * Nilai dihitung `inquiryMiniStats` dari deret yang SAMA dengan kartu KPI (memori UI — tanpa
 * endpoint/polling/tabel baru). Ikon = aksen biru TOTAL (konsisten kedua metrik = laju TOTAL).
 */
@Composable
internal fun InquiryMiniStatTiles(
    points: List<InquirySeriesPoint>,
    palette: InquiryChartPalette,
    modifier: Modifier = Modifier,
    /** Acuan "sekarang" — disuntik agar bisa diuji render tanpa flakiness zona waktu. */
    nowMillis: Long = System.currentTimeMillis()
) {
    val stats = remember(points, nowMillis) { inquiryMiniStats(points, nowMillis) }
    if (stats.isEmpty()) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("inquiry_mini_stat_tiles"),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        stats.forEach { stat ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.total.copy(alpha = 0.10f))
                    .border(1.dp, palette.total.copy(alpha = 0.32f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 6.dp, vertical = 5.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Storage,
                        contentDescription = stat.label,
                        tint = palette.total,
                        modifier = Modifier.size(10.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = stat.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = palette.total,
                            fontWeight = FontWeight.Bold,
                            fontSize = 8.5.sp,
                            letterSpacing = 0.2.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stat.valueLabel,
                    style = MaterialTheme.typography.titleMedium.copy(
                        color = palette.total,
                        fontWeight = FontWeight.Black,
                        fontSize = 15.sp,
                        lineHeight = 16.sp
                    ).withCirrelTabularFigures(),
                    maxLines = 1
                )
                Text(
                    text = stat.periodLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Segmen busur satu warna: sudut 0° = atas, searah jarum jam. Dipakai trek & zona speedometer
 * agar pemanggilan drawArc ringkas dan sudutnya dihitung dari fungsi murni yang sama dengan
 * jarum ([inquiryGaugeAngle]).
 */
private fun DrawScope.drawArcTransient(
    startDeg: Float,
    sweepDeg: Float,
    radius: Float,
    center: Offset,
    stroke: Float,
    color: Color
) {
    if (sweepDeg <= 0f) return
    drawArc(
        color = color,
        startAngle = startDeg - 90f,
        sweepAngle = sweepDeg,
        useCenter = false,
        topLeft = Offset(center.x - radius, center.y - radius),
        size = Size(radius * 2f, radius * 2f),
        style = Stroke(width = stroke, cap = StrokeCap.Round)
    )
}

