package com.example.ui.screens.dashboard

import com.example.data.repository.PaidInquiryEvent
import androidx.compose.ui.graphics.Color
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * LOGIKA DERET WAKTU GRAFIK INQUIRY REALTIME (bagian murni, tanpa Compose).
 * =======================================================================
 *
 * Dipisahkan dari file penggambar grafik supaya bisa diuji unit test JVM biasa. Tidak ada
 * ketergantungan Android, Room, maupun Supabase di sini — seluruh input datang dari state yang
 * sudah ada di repository (`recentPaidInquiries` + KPI periode), dan hasilnya hanya deret titik
 * untuk digambar. Tidak ada tabel/kolom baru dan tidak ada penulisan database.
 */

/**
 * Kapasitas buffer mentah riwayat grafik (hidup di memori UI saja — tidak pernah ditulis ke
 * repository/database). Pada interval sampling 20 detik, 720 titik ≈ 4 jam riwayat — memenuhi
 * jendela "4 JAM" penuh, dan tetap hemat memori (720 × ~48 byte ≈ 35 KB).
 */
internal const val INQUIRY_CHART_RAW_MAX_POINTS = 720

/**
 * Batas jumlah titik yang DIGAMBAR per rentang — buffer mentah boleh panjang, tetapi render
 * (kurva Bezier + marker + label) dibatasi supaya tetap ringan dan mudah dibaca:
 *  - M15 → 45 titik (jendela pendek, lebih rapat),
 *  - H1  → 90 titik,
 *  - H4/ALL → 360 titik (jendela 4 jam penuh).
 */
internal fun inquiryChartCapFor(range: InquiryTimeRange): Int = when (range) {
    InquiryTimeRange.M15 -> 45
    InquiryTimeRange.H1 -> 90
    InquiryTimeRange.H4, InquiryTimeRange.ALL -> 360
}

/** Nama lama dipertahankan sebagai alias kapasitas buffer mentah (dipakai test & kode lama). */
@Suppress("unused")
internal const val INQUIRY_CHART_MAX_POINTS = INQUIRY_CHART_RAW_MAX_POINTS

/** Satu titik sampel: nilai seri pada satu waktu. */
internal data class InquirySeriesPoint(
    val timeMs: Long,
    /** Label jam untuk sumbu waktu, mis. "21:30:12". */
    val timeLabel: String,
    val lunas: Int,
    val belumBayar: Int,
    val eventLive: Int
) {
    /**
     * TOTAL inquiry = LUNAS + BELUM BAYAR (turunan, bukan field baru).
     *
     * Nilainya selalu dihitung dari dua angka yang sudah ada — tidak ada kolom/tabel baru di
     * database, dan tidak ada angka sintetis: TOTAL hanya menjumlahkan apa yang sudah dibaca
     * dashboard (KPI periode aktif).
     */
    val total: Int get() = lunas + belumBayar
}

/**
 * Label persentase gaya Indonesia satu desimal: (336, 412) → "81,6%".
 *
 * Dipakai keterangan detail grafik (mis. "LUNAS 336 (81,6%)"). Pembagi nol dikembalikan
 * sebagai "0%" supaya tampilan tidak pernah memunculkan NaN.
 */
internal fun inquirySharePercentLabel(part: Int, whole: Int): String {
    if (whole <= 0) return "0%"
    val percent = part.coerceAtLeast(0).toDouble() * 100.0 / whole.toDouble()
    return "%.1f%%".format(Locale.US, percent).replace('.', ',')
}

/** Label jam (dengan detik) untuk sumbu waktu grafik. */
internal fun inquiryClockLabel(millis: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))

/**
 * Teks status aktivitas Realtime untuk kartu dan dialog inquiry.
 *
 * Timestamp status hanya terisi oleh event status tagihan. Event audit inquiry juga menambah
 * `Event Live`, jadi menghitung event > 0 tetapi menampilkan "menunggu event" akan kontradiktif.
 * Saat timestamp belum ada, gunakan penghitung event sebagai bukti channel sudah menerima data.
 */
internal fun inquiryRealtimeActivityLabel(lastRealtimeUpdate: String, liveEventCount: Int): String {
    val update = lastRealtimeUpdate.trim()
    return when {
        update.isNotEmpty() && update != "-" -> "update $update"
        liveEventCount > 0 -> "$liveEventCount event Realtime tercatat"
        else -> "menunggu event Realtime"
    }
}

/**
 * Pilihan rentang waktu grafik — state murni di memori UI, tidak menyentuh repository/database.
 *
 *  - M15 : 15 menit terakhir (jendela rapat, label jam pakai detik).
 *  - H1  : 1 jam terakhir (label jam menit).
 *  - H4  : 4 jam terakhir (acuan mockup; label per jam).
 *  - ALL : alias H4 (nama lama dipertahankan untuk kode & test yang sudah ada).
 *
 * Catatan kapasitas: buffer mentah grafik terbatas [INQUIRY_CHART_RAW_MAX_POINTS] titik @20 detik
 * (≈ 4 jam), sehingga rentang 4 JAM tampil penuh; bila titik dalam jendela kurang dari 2, UI
 * mundur menampilkan semua titik yang ada (lihat [inquiryFilterByRange]).
 */
internal enum class InquiryTimeRange(val windowMs: Long?, val chipLabel: String) {
    M15(windowMs = 15 * 60_000L, chipLabel = "15 MENIT"),
    H1(windowMs = 60 * 60_000L, chipLabel = "1 JAM"),
    H4(windowMs = 4 * 60 * 60_000L, chipLabel = "4 JAM"),
    ALL(windowMs = null, chipLabel = "SEMUA");

    companion object {
        /** Semua pilihan yang tampil sebagai chip (SEMUA disembunyikan — digantikan 4 JAM). */
        val visible: List<InquiryTimeRange> get() = listOf(M15, H1, H4)
    }
}

/** Jendela waktu rentang dalam milidetik (null = semua riwayat). */
internal fun inquiryRangeWindowMs(range: InquiryTimeRange): Long? = range.windowMs

/**
 * Menyaring titik deret sesuai rentang waktu yang dipilih, RELATIF terhadap titik terbaru.
 *
 * Titik terakhir ("sekarang", sumber KPI) SELALU dipertahankan supaya angka terbaru tidak pernah
 * hilang. Bila hasil saringan tinggal kurang dari 2 titik (grafik tidak bisa menggambar garis),
 * fungsi mundur menampilkan seluruh titik yang ada — grafik tetap bermanfaat di awal sesi.
 */
internal fun inquiryFilterByRange(
    points: List<InquirySeriesPoint>,
    range: InquiryTimeRange,
    nowMillis: Long = System.currentTimeMillis()
): List<InquirySeriesPoint> {
    val window = range.windowMs ?: return points
    if (points.isEmpty()) return points
    val anchor = points.last().timeMs.coerceAtMost(nowMillis)
    val cutoff = anchor - window
    val filtered = points.filter { it.timeMs >= cutoff }
    return if (filtered.size < 2) points else filtered
}

/**
 * Label sumbu waktu yang MENYESUAIKAN rentang yang dipilih:
 *  - M15 → "HH:mm:ss" (jendela rapat, detik penting).
 *  - H1  → "HH:mm" (rentang panjang, detik hanya menambah kebisingan).
 *  - ALL → mengikuti lebar riwayat: pakai detik bila riwayat ≤ 15 menit, selain itu "HH:mm".
 */
internal fun inquiryRangeTimeLabel(millis: Long, range: InquiryTimeRange, nowMillis: Long): String =
    when (range) {
        InquiryTimeRange.M15 -> inquiryClockLabel(millis)
        InquiryTimeRange.H1, InquiryTimeRange.H4, InquiryTimeRange.ALL ->
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))
    }

/**
 * Membangun deret awal dari feed inquiry LUNAS terbaru dengan REKONSTRUKSI MUNDUR.
 *
 * KPI periode saat ini (`lunasCount` / `belumBayarCount`) adalah keadaan "sekarang". Setiap event
 * LUNAS pada [paidFeed] terjadi pada waktunya sendiri; pada titik waktu itu jumlah LUNAS lebih
 * sedikit (dan BELUM BAYAR lebih banyak) sebanyak jumlah event yang terjadi SETELAH titik tersebut
 * — jadi tiap titik adalah keadaan tepat SETELAH pembayaran pada titik itu terdeteksi (event-nya
 * sendiri sudah termasuk), persis seperti pembacaan angka di dashboard.
 * Seri EVENT LIVE memakai penghitung event Realtime sesi ([eventLiveCount]) dengan cara yang sama,
 * hanya menghitung event bertanda `fromRealtime`.
 *
 * Hasilnya: tiga garis yang benar-benar diturunkan dari data nyata (feed + KPI), bukan angka
 * sintetis. Titik terakhir selalu titik "sekarang" memakai nilai KPI apa adanya.
 */
internal fun rebuildInquirySeriesFromFeed(
    paidFeed: List<PaidInquiryEvent>,
    lunasCount: Int,
    belumBayarCount: Int,
    eventLiveCount: Int,
    nowMillis: Long = System.currentTimeMillis()
): List<InquirySeriesPoint> {
    if (paidFeed.isEmpty()) return emptyList()

    val anchors = paidFeed.sortedBy { it.timestampMs }
    val points = ArrayList<InquirySeriesPoint>(anchors.size + 1)
    anchors.forEachIndexed { index, event ->
        // Jumlah event LUNAS setelah titik ini → selisih naik/turunnya saat itu.
        val after = anchors.size - 1 - index
        val afterRealtime = anchors.drop(index + 1).count { it.fromRealtime }
        points += InquirySeriesPoint(
            timeMs = event.timestampMs,
            timeLabel = event.timeLabel.ifBlank { inquiryClockLabel(event.timestampMs) },
            lunas = (lunasCount - after).coerceAtLeast(0),
            belumBayar = (belumBayarCount + after).coerceAtLeast(0),
            eventLive = (eventLiveCount - afterRealtime).coerceAtLeast(0)
        )
    }
    points += InquirySeriesPoint(
        timeMs = nowMillis,
        timeLabel = inquiryClockLabel(nowMillis),
        lunas = lunasCount.coerceAtLeast(0),
        belumBayar = belumBayarCount.coerceAtLeast(0),
        eventLive = eventLiveCount.coerceAtLeast(0)
    )
    return points.takeLast(INQUIRY_CHART_RAW_MAX_POINTS)
}

/** Wadah ringkas tiga seri pada satu waktu — dipakai untuk menggambar & efisiensi test. */
internal data class InquiryChartPoint(
    val timeMs: Long,
    val lunas: Int,
    val belumBayar: Int,
    val eventLive: Int
)

/**
 * Dekimasi Largest-Triangle-Three-Buckets (LTTB) — merampingkan deret tanpa menghilangkan
 * lonjakan: setiap bucket dipertahankan titik yang membentuk segitiga terbesar dengan titik
 * terpilih sebelumnya. Titik TERAKHIR selalu dipertahankan (sumber angka "sekarang").
 *
 * Murni fungsi: input deret mentah, output deret ramping ≤ [targetPoints] — nilainya tetap
 * persis titik asli (bukan rata-rata), jadi angka yang digambar tetap data nyata.
 */
internal fun <T> inquiryLttbDecimate(
    points: List<T>,
    targetPoints: Int,
    timeMs: (T) -> Long,
    value: (T) -> Double
): List<T> {
    val total = points.size
    if (total <= 2 || targetPoints >= total) return points
    if (targetPoints < 3) return listOf(points.first(), points.last())

    val sampled = ArrayList<T>(targetPoints)
    sampled += points.first()
    val bucketCount = targetPoints - 2
    val bucketSize = (total - 2).toDouble() / bucketCount
    var previousIndex = 0

    for (bucket in 0 until bucketCount) {
        val bucketStart = (1 + bucket * bucketSize).toInt()
        val bucketEndExclusive = if (bucket == bucketCount - 1) total - 1
        else (1 + (bucket + 1) * bucketSize).toInt().coerceAtMost(total - 1)

        // Rata-rata bucket BERIKUTNYA menjadi sisi kanan segitiga (sesuai algoritma LTTB).
        val nextStart = bucketEndExclusive
        val nextEndExclusive = if (bucket == bucketCount - 1) total
        else (1 + (bucket + 2) * bucketSize).toInt().coerceAtMost(total)
        var nextAverageX = 0.0
        var nextAverageY = 0.0
        for (i in nextStart until nextEndExclusive) {
            nextAverageX += timeMs(points[i])
            nextAverageY += value(points[i])
        }
        val nextCount = (nextEndExclusive - nextStart).coerceAtLeast(1)
        nextAverageX /= nextCount
        nextAverageY /= nextCount

        val baseX = timeMs(points[previousIndex])
        val baseY = value(points[previousIndex])
        var bestIndex = bucketStart
        var bestArea = -1.0
        for (i in bucketStart until bucketEndExclusive) {
            val area = ((baseX - nextAverageX) * (value(points[i]) - baseY) -
                (baseX - timeMs(points[i])) * (baseY - nextAverageY)).let { if (it < 0) -it else it }
            if (area > bestArea) {
                bestArea = area
                bestIndex = i
            }
        }
        sampled += points[bestIndex]
        previousIndex = bestIndex
    }

    sampled += points.last()
    return sampled
}

/**
 * Menyiapkan titik siap-gambar untuk satu rentang: saring jendela waktu ([inquiryFilterByRange]),
 * lalu rampingkan lewat LTTB hingga patokan [inquiryChartCapFor] bila masih lebih panjang.
 * Titik "sekarang" tidak pernah hilang (dijamin filter maupun dekimasi).
 */
internal fun inquiryPointsForChart(
    points: List<InquirySeriesPoint>,
    range: InquiryTimeRange,
    nowMillis: Long = System.currentTimeMillis()
): List<InquirySeriesPoint> {
    val filtered = inquiryFilterByRange(points, range, nowMillis)
    return inquiryLttbDecimate(
        filtered,
        inquiryChartCapFor(range),
        timeMs = { it.timeMs },
        value = { it.lunas.toDouble() }
    )
}

/**
 * Angka berpemisah ribuan gaya Indonesia: 1094 → "1.094" (dipakai tooltip & pembacaan titik).
 */
internal fun inquiryThousandFormat(value: Int): String =
    "%,d".format(value).replace(',', '.')

/**
 * Indeks titik terdekat dari posisi SENTUH pada sumbu X.
 *
 * Menerima koordinat sentuh mentah (px), padding plot kiri (px), dan lebar plot (px) — persis
 * nilai yang dipakai penggambar — sehingga hasilnya selalu cocok dengan titik yang terlihat.
 * Bila kurang dari 2 titik (tidak ada yang bisa dipilih) atau lebar plot tidak valid,
 * mengembalikan null.
 */
internal fun inquiryNearestIndexForTap(
    tapX: Float,
    padLeftPx: Float,
    plotWidthPx: Float,
    pointCount: Int
): Int? {
    if (pointCount < 2 || plotWidthPx <= 0f) return null
    val fraction = ((tapX - padLeftPx) / plotWidthPx).coerceIn(0f, 1f)
    return (fraction * (pointCount - 1)).roundToInt().coerceIn(0, pointCount - 1)
}

/**
 * Apakah KPI periode sudah terisi sehingga deret boleh dimulai?
 *
 * Feed inquiry berasal dari cache perangkat dan sering tiba LEBIH DULU daripada KPI server.
 * Bila grafik dimulai sebelum KPI terisi, garis akan berawal dari nol lalu melonjak ke angka
 * sebenarnya — pembacaan yang menyesatkan. Karena itu titik pertama hanya dibuat setelah KPI ada.
 */
internal fun inquirySeriesReady(lunasCount: Int, belumBayarCount: Int): Boolean =
    lunasCount > 0 || belumBayarCount > 0

/** Perubahan nilai antar titik (untuk badge delta pada legenda). */
internal fun inquirySeriesDelta(last: Int?, first: Int?): Int? =
    if (last == null || first == null) null else last - first

/**
 * Intensitas gelombang gradien pada area di bawah kurva TOTAL (0f..1f), dari jumlah event
 * Realtime dalam jendela terpilih. Murni fungsi agar mudah diuji.
 *
 * Kontrak: 0 event → 0f (tidak ada gelombang); naik hingga penuh pada 8 event per jendela.
 * Peak dalam jendela (bukan terakhir) dipakai supaya gelombang tetap hidup selama ada
 * aktivitas di rentang, walau event terbaru sudah lama. Selalu < 1f di render supaya gelombang
 * berada DI BAWAH kurva dan tidak menenggelamkannya.
 */
internal fun inquiryWaveIntensity(events: Int): Float {
    if (events <= 0) return 0f
    return (events.toFloat() / 8f).coerceIn(0f, 1f)
}

/**
 * Domain "cantik" berpadding: rentang nyata diberi bantalan 18% supaya variasi kecil antar titik
 * tetap terlihat (grafik monitoring tidak dimulai dari nol agar garis tidak tampak datar).
 */
internal fun inquiryChartDomain(values: List<Double>): Pair<Double, Double> {
    if (values.isEmpty()) return 0.0 to 1.0
    val minValue = values.min()
    val maxValue = values.max()
    val span = maxValue - minValue
    return if (span < 0.5) {
        val pad = max(1.0, maxValue * 0.05)
        (minValue - pad).coerceAtLeast(0.0) to (maxValue + pad)
    } else {
        val pad = span * 0.18
        (minValue - pad).coerceAtLeast(0.0) to (maxValue + pad)
    }
}

/** Label angka ringkas untuk sumbu/label nilai: 285 → "285", 12.400 → "12,4K". */
internal fun inquiryCompactCount(value: Double): String {
    val rounded = value.roundToInt()
    return when {
        rounded >= 100_000 -> "%.0fK".format(Locale.US, rounded / 1_000.0)
        rounded >= 10_000 -> "%.1fK".format(Locale.US, rounded / 1_000.0)
        else -> "%,d".format(rounded).replace(',', '.')
    }
}

/**
 * RINCIAN INQUIRY PER BATCH (20 MENIT) — agregasi murni di memori UI.
 * ====================================================================
 *
 * Titik deret grafik adalah SNAPSHOT KUMULATIF KPI (LUNAS/BELUM BAYAR periode aktif) per interval
 * sampling, sehingga angka "per batch" dihitung sebagai SELISIH nilai antar ujung bucket 20 menit:
 * inquiry dalam satu batch = snapshot akhir bucket − snapshot sebelum batch dimulai. Cara ini
 * menjaga semantik "jumlah inquiry pada batch itu" (bukan angka kumulatif) tanpa menambah tabel,
 * kolom, maupun penulisan database apa pun.
 *
 * Bucket diselaraskan ke menit genap 20 (11:00–11:20 dst.) mengikuti zona waktu perangkat, dan
 * hanya batch yang BENAR-BENAR punya titik sampel di dalamnya yang ditampilkan — tidak ada batch
 * kosong karangan di luar cakupan data.
 */

/** Panjang satu batch dalam milidetik (20 menit). */
internal const val INQUIRY_BATCH_WINDOW_MS = 20 * 60_000L

/** Satu baris rincian batch: jumlah inquiry pada batch itu (bukan kumulatif). */
internal data class InquiryBatchRow(
    /** Awal bucket (menit genap 20) dalam milidetik — kunci urutan. */
    val startMs: Long,
    /** Akhir bucket (startMs + 20 menit). */
    val endMs: Long,
    /** Inquiry pada batch ini: lunas + belum bayar. */
    val total: Int,
    val lunas: Int,
    val belumBayar: Int,
    /** Batch terakhir yang masih berjalan (memuat titik "sekarang"). */
    val isCurrent: Boolean
) {
    /** Label "11:00 - 11:20" (akhir batch berjalan tetap ditulis batas teoritis bucket). */
    val timeLabel: String
        get() = "${inquiryBatchClockLabel(startMs)} - ${inquiryBatchClockLabel(endMs)}"

    /** Persentase LUNAS dari TOTAL batch ini, gaya Indonesia satu desimal ("81,6%"). */
    val persenLunas: String get() = inquirySharePercentLabel(lunas, total)

    /** Fraksi bar mini LUNAS (0f..1f); total 0 → 0f (tidak pernah NaN). */
    val lunasFraction: Float get() = if (total <= 0) 0f else lunas.toFloat() / total.toFloat()

    /** Fraksi bar mini BELUM BAYAR (0f..1f); total 0 → 0f. */
    val belumFraction: Float get() = if (total <= 0) 0f else belumBayar.toFloat() / total.toFloat()
}

/** Label jam "HH:mm" untuk batas batch (zona waktu perangkat). */
internal fun inquiryBatchClockLabel(millis: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

/**
 * Mengagregasi titik deret menjadi rincian per batch 20 menit, memakai RENTANG yang sama dengan
 * grafik. Rentang berperan memilih batch MANA yang ditampilkan: batch yang menyentuh jendela
 * waktu rentang ([inquiryFilterByRange] — jendela relatif titik terbaru) ditampilkan UTUH
 * (selalu 20 menit penuh, seperti acuan tampilan), bukan potongan parsial.
 *
 * Per batch: selisih snapshot (LUNAS & BELUM BAYAR masing-masing, tidak pernah negatif) yang
 * dihitung pada rantai SELURUH deret — acuan sebuah bucket adalah titik terakhir yang TERAMATI
 * sebelum bucket itu, apa pun jaraknya (pembayaran yang terjadi saat tidak ada sampling tetap
 * terhitung di bucket tempat ia pertama terlihat — konsisten dengan lompatan garis pada grafik).
 * Karena rantai tidak dipotong di tepi jendela, pembayaran tepat pada titik pertama rentang
 * sempit (M15/H1) tetap terhitung pada batch-nya, konsisten dengan tampilan rentang SEMUA.
 * Hanya titik pertama SELURUH buffer yang tidak punya acuan → delta dalam bucket sendiri
 * (tanpa angka karangan). Urutan hasil TUA → BARU.
 */
internal fun inquiryBatchBreakdown(
    points: List<InquirySeriesPoint>,
    range: InquiryTimeRange,
    nowMillis: Long = System.currentTimeMillis()
): List<InquiryBatchRow> {
    if (points.isEmpty()) return emptyList()

    data class Acc(var prevLunas: Int, var prevBelum: Int, var lunas: Int = 0, var belum: Int = 0)
    val accs = LinkedHashMap<Long, Acc>()
    var lastKey = Long.MIN_VALUE
    var lastRowLunas = 0
    var lastRowBelum = 0

    // Rantai delta atas SELURUH deret (bukan hanya jendela) supaya batch pertama yang menyentuh
    // jendela tetap punya acuan sebelum jendela — angka batch tidak bergantung di mana rentang
    // dipotong.
    points.forEach { p ->
        val key = p.timeMs - p.timeMs.mod(INQUIRY_BATCH_WINDOW_MS)
        val acc = accs.getOrPut(key) {
            // Titik pertama pada bucket baru: melanjutkan dari titik terakhir yang teramati
            // (bucket sebelumnya apa pun jaraknya); hanya titik pertama SELURUH buffer yang
            // tidak punya acuan → pakai nilai titik itu sendiri (delta dalam bucket).
            Acc(
                prevLunas = if (lastKey == Long.MIN_VALUE) p.lunas else lastRowLunas,
                prevBelum = if (lastKey == Long.MIN_VALUE) p.belumBayar else lastRowBelum
            )
        }
        acc.lunas += (p.lunas - acc.prevLunas).coerceAtLeast(0)
        acc.belum += (p.belumBayar - acc.prevBelum).coerceAtLeast(0)
        acc.prevLunas = p.lunas
        acc.prevBelum = p.belumBayar
        lastKey = key
        lastRowLunas = p.lunas
        lastRowBelum = p.belumBayar
    }

    // Batch tampil bila bucket-nya MENYENTUH jendela rentang (bucket utuh 20 menit). Bucket
    // terakhir selalu menyentuh (memuat titik terbaru), jadi penanda BERJALAN tidak pernah hilang.
    val anchor = points.last().timeMs.coerceAtMost(nowMillis)
    val cutoff = range.windowMs?.let { anchor - it } ?: Long.MIN_VALUE

    return accs.entries.mapIndexed { index, (startMs, acc) ->
        InquiryBatchRow(
            startMs = startMs,
            endMs = startMs + INQUIRY_BATCH_WINDOW_MS,
            total = acc.lunas + acc.belum,
            lunas = acc.lunas,
            belumBayar = acc.belum,
            isCurrent = index == accs.size - 1
        )
    }.filter { it.endMs > cutoff }
}

// ------------------------------------------------------- SPEEDOMETER KOLEKTIBILITAS

/**
 * KOLEKTIBILITAS (COLLECTION RATE) — metrik jarum speedometer inquiry realtime.
 * =============================================================================
 *
 * Murni fungsi tanpa Compose/Android agar bisa diuji unit test JVM. Sumber angka sama persis
 * dengan kartu KPI: titik terakhir deret (snapshot KPI periode aktif). Kolektibilitas di sini
 * adalah rasio JUMLAH tagihan Lunas terhadap total inquiry (Lunas + Belum Bayar) — bukan rasio
 * rupiah — sehingga jarum bergerak konsisten dengan komposisi dua kartu KPI di atasnya.
 *
 * Kontrak: pembagi nol mengembalikan null (jarum diparkir di 0 + tampil "--%"), hasil selalu
 * 0..100 dan tidak pernah NaN.
 */
internal fun inquiryCollectionRatePercent(lunas: Int, total: Int): Float? {
    if (total <= 0) return null
    val pct = lunas.coerceAtLeast(0).toFloat() * 100f / total.toFloat()
    return pct.coerceIn(0f, 100f)
}

/**
 * Sudut jarum speedometer (derajat, penuh lingkaran: 0° = atas/searah jarum jam) untuk nilai
 * 0..[percentMax]. Busur gauge menghadap ATAS dan TERBUKA DI BAWAH — berputar [arcSweepDeg]
 * dari [arcStartDeg]. Murni fungsi agar dapat diuji tanpa perangkat.
 *
 * Contoh default (mulai -135°, sweep 270°): 0 → -135°, separuh skala → 0° (atas),
 * maksimum → +135°. Nilai di luar rentang dijepit, sehingga jarum tidak pernah "lolos" dari
 * busur walau angka kolektibilitas menyentuh tepi 0/100.
 */
internal fun inquiryGaugeAngle(
    percent: Float,
    percentMax: Float = 100f,
    arcStartDeg: Float = -135f,
    arcSweepDeg: Float = 270f
): Float {
    val max = percentMax.coerceAtLeast(0.001f)
    val fraction = (percent / max).coerceIn(0f, 1f)
    return arcStartDeg + arcSweepDeg * fraction
}

/**
 * Zona kinerja kolektibilitas untuk pewarnaan busur & warna aksen nilai:
 *  - MERAH  (< 60%) : belum sehat — sebagian besar inquiry belum lunas,
 *  - KUNING (60..79): mendekati target,
 *  - HIJAU  (>= 80%): target kinerja tercapai.
 */
internal fun inquiryRateZoneColor(percent: Float, danger: Color, warning: Color, success: Color): Color =
    when {
        percent < 60f -> danger
        percent < 80f -> warning
        else -> success
    }

// ------------------------------------------------------- MINI-STAT SPEEDOMETER

/** Satu baris mini-stat di bawah speedometer: label, nilai terformat, dan sub-judul periode. */
internal data class InquiryMiniStat(
    val label: String,
    val valueLabel: String,
    val periodLabel: String
)

/**
 * Dua angka laju di bawah speedometer — murni dari deret yang SAMA dengan kartu KPI:
 *
 *  1. INQUIRY/JAM TERAKHIR : SELISIH snapshot kumulatif pada dua titik yang dibatasi jendela
 *     ±1 jam (bukan rata-rata turunan). Titik awal = terakhir SEBELUM batas (pembayaran yang
 *     terjadi saat tidak ada sampling tetap terhitung), titik akhir = titik terbaru.
 *  2. RATA-RATA EVENT REALTIME/MENIT : total event live pada jendela ±1 jam dibagi durasi efektif
 *     jendela (menit, ≥1). Sengaja tidak memakai titik terakhir saja — rata-rata harus stabil
 *     saat layar dibiarkan terbuka.
 *
 * Semua berasal dari `points` (memori UI) — tanpa endpoint/polling/tabel baru.
 */
internal fun inquiryMiniStats(
    points: List<InquirySeriesPoint>,
    nowMillis: Long = System.currentTimeMillis(),
    windowMs: Long = 60 * 60_000L
): List<InquiryMiniStat> {
    if (points.isEmpty()) return emptyList()
    val anchor = points.last().timeMs.coerceAtMost(nowMillis)
    val cutoff = anchor - windowMs

    // Snapshot pada batas jendela: titik TERAKHIR sebelum cutoff (tidak pernah lebih baru dari
    // cutoff — pembayaran antara dua sampel dihitung pada periode yang melihatnya).
    var boundary: InquirySeriesPoint? = null
    var eventsInWindow = 0
    var firstInWindowMs: Long? = null
    for (p in points) {
        if (p.timeMs <= cutoff) {
            boundary = p
        } else {
            if (firstInWindowMs == null) firstInWindowMs = p.timeMs
            eventsInWindow += p.eventLive.coerceAtLeast(0)
        }
    }

    val newest = points.last()
    val perHour = (newest.total - (boundary?.total ?: 0)).coerceAtLeast(0)

    // Durasi efektif jendela (menit): dari sampel pertama DALAM jendela (bukan batas teoretis)
    // hingga titik terbaru — jendela menutupi sisa waktu yang belum tersampel.
    val effectiveMinutes = if (firstInWindowMs != null) {
        (((anchor - firstInWindowMs) / 60_000L) + 1L).coerceAtLeast(1L)
    } else {
        1L
    }
    val avgEventsPerMinute = eventsInWindow.toFloat() / effectiveMinutes.toFloat()

    return listOf(
        InquiryMiniStat(
            label = "INQUIRY / JAM TERAKHIR",
            valueLabel = inquiryThousandFormat(perHour),
            periodLabel = "total ${inquiryThousandFormat(newest.total)} periode"
        ),
        InquiryMiniStat(
            label = "RATA-RATA EVENT/MENIT",
            valueLabel = "%.1f".format(Locale.US, avgEventsPerMinute).replace('.', ','),
            periodLabel = "jendela 60 menit"
        )
    )
}
