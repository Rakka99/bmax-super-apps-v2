package com.example

import com.example.data.repository.PaidInquiryEvent
import com.example.ui.screens.dashboard.INQUIRY_BATCH_WINDOW_MS
import com.example.ui.screens.dashboard.INQUIRY_CHART_RAW_MAX_POINTS
import com.example.ui.screens.dashboard.InquiryChartPoint
import com.example.ui.screens.dashboard.InquirySeriesPoint
import com.example.ui.screens.dashboard.InquiryTimeRange
import com.example.ui.screens.dashboard.inquiryBatchBreakdown
import com.example.ui.screens.dashboard.inquiryChartCapFor
import com.example.ui.screens.dashboard.inquiryChartDomain
import com.example.ui.screens.dashboard.inquiryClockLabel
import com.example.ui.screens.dashboard.inquiryCollectionRatePercent
import com.example.ui.screens.dashboard.inquiryCompactCount
import com.example.ui.screens.dashboard.inquiryEventJerkDurationMs
import com.example.ui.screens.dashboard.inquiryEventJerkOffsetDeg
import com.example.ui.screens.dashboard.inquiryMiniStats
import com.example.ui.screens.dashboard.inquiryFilterByRange
import com.example.ui.screens.dashboard.inquiryGaugeAngle
import com.example.ui.screens.dashboard.inquiryLttbDecimate
import com.example.ui.screens.dashboard.inquiryPointsForChart
import com.example.ui.screens.dashboard.inquiryRangeTimeLabel
import com.example.ui.screens.dashboard.inquiryRangeWindowMs
import com.example.ui.screens.dashboard.inquiryRateZoneColor
import com.example.ui.screens.dashboard.inquirySeriesDelta
import com.example.ui.screens.dashboard.inquirySharePercentLabel
import com.example.ui.screens.dashboard.inquirySeriesReady
import com.example.ui.screens.dashboard.inquiryWaveIntensity
import com.example.ui.screens.dashboard.rebuildInquirySeriesFromFeed
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak deret waktu GRAFIK INQUIRY REALTIME (line chart empat seri).
 *
 * Yang dibuktikan:
 * 1) Rekonstruksi mundur dari feed LUNAS benar arahnya: makin ke belakang, LUNAS lebih sedikit
 *    dan BELUM BAYAR lebih banyak — jadi garis yang digambar berasal dari data nyata, bukan angka
 *    karangan. Tiap titik mewakili keadaan TEPAT SETELAH pembayaran pada titik itu terdeteksi
 *    (event-nya sendiri sudah termasuk), sama seperti pembacaan angka pada dashboard.
 * 2) Titik terakhir selalu sama dengan KPI periode saat ini (sumber tunggal angka dashboard).
 * 3) Seri EVENT LIVE hanya mengikuti event Realtime; baris seed/riwayat tidak menaikkannya.
 * 4) Nilai tidak pernah negatif, deret dibatasi jumlah titik, dan feed kosong menghasilkan deret
 *    kosong (UI menampilkan status menunggu data).
 * 5) Domain sumbu & label angka tetap terbaca (tidak ada domain nol/negatif, rentang kecil tetap
 *    menghasilkan bantalan supaya garis tidak tampak datar).
 *
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
class InquiryRealtimeSeriesTest {

    private fun event(
        id: String,
        timeMs: Long,
        fromRealtime: Boolean = true
    ) = PaidInquiryEvent(
        customerId = id,
        displayId = id,
        customerName = "P-$id",
        amount = 26_797L,
        dateLabel = "24 Sep 2026",
        timeLabel = "10:0${(timeMs / 1000) % 10}",
        timestampMs = timeMs,
        fromRealtime = fromRealtime
    )

    @Test
    fun `intensitas gelombang mengikuti jumlah event realtime dalam jendela`() {
        // 0 event → tanpa gelombang sama sekali.
        assertEquals(0f, inquiryWaveIntensity(0), 1e-6f)
        assertEquals(0f, inquiryWaveIntensity(-3), 1e-6f)
        // Proporsional: 2 event = 25% dari penuh (penuh pada 8 event).
        assertEquals(0.25f, inquiryWaveIntensity(2), 1e-6f)
        assertEquals(0.5f, inquiryWaveIntensity(4), 1e-6f)
        // Penuh pada 8 event, dan tetap penuh (ter-klem) untuk lonjakan lebih besar.
        assertEquals(1f, inquiryWaveIntensity(8), 1e-6f)
        assertEquals(1f, inquiryWaveIntensity(23), 1e-6f)
    }

    @Test
    fun `rekonstruksi mundur menurunkan LUNAS dan menaikkan BELUM BAYAR`() {
        val series = rebuildInquirySeriesFromFeed(
            paidFeed = listOf(
                event("C1", 1_000L),
                event("C2", 2_000L),
                event("C3", 3_000L)
            ),
            lunasCount = 160,
            belumBayarCount = 25,
            eventLiveCount = 3,
            nowMillis = 4_000L
        )

        // 3 anchor + titik "sekarang".
        assertEquals(4, series.size)

        // Urut waktu menaik, titik terakhir = sekarang.
        assertEquals(listOf(1_000L, 2_000L, 3_000L, 4_000L), series.map { it.timeMs })

        // Titik tertua = keadaan setelah pembayaran pertama: 160 - 2 = 158 lunas, 25 + 2 = 27 belum.
        assertEquals(158, series.first().lunas)
        assertEquals(27, series.first().belumBayar)

        // Naik/turun bertahap satu per event (tidak ada lompatan), lalu rata di titik "sekarang".
        assertEquals(listOf(158, 159, 160, 160), series.map { it.lunas })
        assertEquals(listOf(27, 26, 25, 25), series.map { it.belumBayar })

        // Seri EVENT LIVE mengikuti penghitung event Realtime sesi ini (3 event terakhir).
        assertEquals(listOf(1, 2, 3, 3), series.map { it.eventLive })
    }

    @Test
    fun `titik terakhir selalu memakai KPI periode saat ini`() {
        val series = rebuildInquirySeriesFromFeed(
            paidFeed = listOf(event("C1", 1_000L)),
            lunasCount = 204,
            belumBayarCount = 11,
            eventLiveCount = 7,
            nowMillis = 99_000L
        )
        val last = series.last()
        assertEquals(99_000L, last.timeMs)
        assertEquals(204, last.lunas)
        assertEquals(11, last.belumBayar)
        assertEquals(7, last.eventLive)
    }

    @Test
    fun `event riwayat non-realtime tidak menaikkan seri EVENT LIVE`() {
        val series = rebuildInquirySeriesFromFeed(
            paidFeed = listOf(
                event("C1", 1_000L, fromRealtime = false),
                event("C2", 2_000L, fromRealtime = false)
            ),
            lunasCount = 50,
            belumBayarCount = 5,
            eventLiveCount = 4,
            nowMillis = 3_000L
        )
        // Dua baris riwayat tetap menurunkan LUNAS …
        assertEquals(listOf(49, 50, 50), series.map { it.lunas })
        // … tetapi jumlah event Realtime tidak ikut naik (tidak ada event Realtime di feed).
        assertTrue(series.all { it.eventLive == 4 })
    }

    @Test
    fun `nilai negatif dijepit ke nol`() {
        val series = rebuildInquirySeriesFromFeed(
            paidFeed = listOf(event("C1", 1_000L), event("C2", 2_000L), event("C3", 3_000L)),
            lunasCount = 1,
            belumBayarCount = 0,
            eventLiveCount = 0,
            nowMillis = 4_000L
        )
        assertTrue("LUNAS tidak boleh negatif", series.all { it.lunas >= 0 })
        assertTrue("BELUM BAYAR tidak boleh negatif", series.all { it.belumBayar >= 0 })
        assertTrue("EVENT LIVE tidak boleh negatif", series.all { it.eventLive >= 0 })
        assertEquals(0, series.first().lunas)
    }

    @Test
    fun `deret belum dimulai sebelum KPI periode terisi`() {
        // Feed (cache perangkat) bisa tiba lebih dulu daripada KPI server: grafik TIDAK boleh
        // dimulai dari nol, kalau tidak garisnya melonjak 0 → angka nyata.
        assertFalse(inquirySeriesReady(0, 0))
        assertTrue(inquirySeriesReady(1, 0))
        assertTrue(inquirySeriesReady(0, 1))
        assertTrue(inquirySeriesReady(1094, 187))
    }

    @Test
    fun `feed kosong menghasilkan deret kosong`() {
        val series = rebuildInquirySeriesFromFeed(
            paidFeed = emptyList(),
            lunasCount = 10,
            belumBayarCount = 2,
            eventLiveCount = 0
        )
        assertTrue("UI harus menampilkan status menunggu data", series.isEmpty())
    }

    @Test
    fun `deret mentah dibatasi kapasitas buffer`() {
        // 800 event @1 detik: melebihi kapasitas buffer mentah (≈4 jam @20 detik).
        val many = (1..800).map { event("C$it", it * 1_000L) }
        val series = rebuildInquirySeriesFromFeed(
            paidFeed = many,
            lunasCount = 900,
            belumBayarCount = 90,
            eventLiveCount = 600,
            nowMillis = 700_000L
        )
        assertEquals(INQUIRY_CHART_RAW_MAX_POINTS, series.size)
        // Titik "sekarang" tetap yang terakhir; 801 titik − 720 = 81 titik tertua terpotong,
        // jadi titik tersisa tertua adalah event ke-82 (82.000 ms).
        assertEquals(700_000L, series.last().timeMs)
        assertEquals(82_000L, series.first().timeMs)
    }

    @Test
    fun `patokan titik gambar per rentang sesuai desain`() {
        assertEquals(45, inquiryChartCapFor(InquiryTimeRange.M15))
        assertEquals(90, inquiryChartCapFor(InquiryTimeRange.H1))
        assertEquals(360, inquiryChartCapFor(InquiryTimeRange.H4))
        assertEquals(360, inquiryChartCapFor(InquiryTimeRange.ALL))
    }

    @Test
    fun `dekimasi LTTB mempertahankan ujung dan titik tertinggi`() {
        // Deret 100 titik dengan SATU lonjakan tajam di tengah: dekimasi ke 20 titik harus
        // mempertahankan titik pertama, terakhir, dan puncak lonjakan (garis tidak merata).
        val raw = (0..99).map { i ->
            val lunas = if (i == 50) 500 else 10
            InquiryChartPoint(i * 60_000L, lunas, 0, 0)
        }
        val decimated = inquiryLttbDecimate(
            raw,
            20,
            timeMs = { it.timeMs },
            value = { it.lunas.toDouble() }
        )
        assertEquals(20, decimated.size)
        assertEquals(raw.first(), decimated.first())
        assertEquals(raw.last(), decimated.last())
        assertTrue("puncak lonjakan tidak boleh hilang", decimated.any { it.lunas == 500 })
        // Semua titik hasil adalah titik ASLI (bukan rata-rata karangan).
        assertTrue(decimated.all { raw.contains(it) })
    }

    @Test
    fun `dekimasi tidak merampingkan deret yang sudah pendek`() {
        val short = (0..9).map { InquiryChartPoint(it * 1_000L, 100 + it, 20 - it, it) }
        val out = inquiryLttbDecimate(
            short,
            45,
            timeMs = { it.timeMs },
            value = { it.lunas.toDouble() }
        )
        assertEquals(short, out)

        // Deret dua titik selalu utuh berapa pun targetnya.
        val two = short.take(2)
        assertEquals(
            two,
            inquiryLttbDecimate(two, 1, timeMs = { it.timeMs }, value = { it.lunas.toDouble() })
        )
    }

    @Test
    fun `titik siap gambar menggabungkan filter rentang dan dekimasi`() {
        // 4 jam riwayat @20 detik = 721 titik termasuk "sekarang" (DATA UJI).
        val points = (0..720).map { i ->
            InquirySeriesPoint(i * 20_000L, "t$i", 100 + (i / 60), 50 - (i / 60), 0)
        }
        val now = points.last().timeMs

        // 1 JAM: jendela memuat 181 titik → didkimasi ke patokan 90.
        val h1 = inquiryPointsForChart(points, InquiryTimeRange.H1, nowMillis = now)
        assertEquals(90, h1.size)
        assertEquals(now, h1.last().timeMs)
        assertTrue("titik pertama jendela tetap dipertahankan LTTB", points.contains(h1.first()))

        // 4 JAM: seluruh 721 titik → patokan 360.
        val h4 = inquiryPointsForChart(points, InquiryTimeRange.H4, nowMillis = now)
        assertEquals(360, h4.size)
        assertEquals(now, h4.last().timeMs)

        // 15 MENIT: jendela memuat 46 titik (cutoff inklusif) → ramping ke patokan 45.
        val m15 = inquiryPointsForChart(points, InquiryTimeRange.M15, nowMillis = now)
        assertEquals(45, m15.size)
        assertEquals(now, m15.last().timeMs)
    }

    @Test
    fun `delta dan domain sumbu terbaca`() {
        assertEquals(2, inquirySeriesDelta(160, 158))
        assertEquals(-3, inquirySeriesDelta(25, 28))
        assertNull(inquirySeriesDelta(null, 10))
        assertNull(inquirySeriesDelta(10, null))

        // Rentang nyata diberi bantalan 18% (garis tidak menempel di tepi plot).
        val (minValue, maxValue) = inquiryChartDomain(listOf(10.0, 20.0))
        assertEquals(8.2, minValue, 1e-9)
        assertEquals(21.8, maxValue, 1e-9)

        // Semua nilai sama → tetap ada bantalan minimal 1 satuan.
        val (flatMin, flatMax) = inquiryChartDomain(listOf(5.0, 5.0))
        assertEquals(4.0, flatMin, 1e-9)
        assertEquals(6.0, flatMax, 1e-9)

        // Domain tidak pernah negatif (jumlah tagihan tidak mungkin di bawah nol).
        val (zeroMin, _) = inquiryChartDomain(listOf(0.0, 1.0))
        assertEquals(0.0, zeroMin, 1e-9)

        // Daftar kosong tetap menghasilkan domain yang valid untuk menggambar kisi.
        assertEquals(0.0 to 1.0, inquiryChartDomain(emptyList()))
    }

    @Test
    fun `filter rentang mempertahankan titik sekarang dan titik dalam jendela`() {
        // 21 menit riwayat @1 menit sebagai DATA UJI.
        val points = (0..21).map { minute ->
            InquirySeriesPoint(minute * 60_000L, "21:%02d:00".format(minute), 100 + minute, 21 - minute, 0)
        }
        val now = points.last().timeMs

        // 15 MENIT: hanya titik dalam 15 menit terakhir (tepat pada cutoff tetap ikut).
        val m15 = inquiryFilterByRange(points, InquiryTimeRange.M15, nowMillis = now)
        assertEquals((6..21).map { it * 60_000L }, m15.map { it.timeMs })
        // Titik "sekarang" (sumber angka KPI terbaru) tidak pernah hilang.
        assertEquals(now, m15.last().timeMs)

        // 1 JAM: seluruh riwayat 21 menit masuk jendela → semua titik tampil.
        val h1 = inquiryFilterByRange(points, InquiryTimeRange.H1, nowMillis = now)
        assertEquals(points.map { it.timeMs }, h1.map { it.timeMs })
    }

    @Test
    fun `filter rentang mundur tampilkan semua bila titik kurang dari dua`() {
        // Riwayat 2 menit dengan rentang 15 menit → keduanya tetap tampil (grafik tak bisa
        // digambar dari satu titik).
        val short = listOf(
            InquirySeriesPoint(0L, "21:00:00", 100, 20, 0),
            InquirySeriesPoint(120_000L, "21:02:00", 101, 19, 0)
        )
        assertEquals(short, inquiryFilterByRange(short, InquiryTimeRange.M15, nowMillis = 120_000L))

        // Satu-satunya titik berada di luar jendela: tetap dipertahankan karena titik terakhir
        // ("sekarang") tidak boleh pernah hilang dari grafik.
        val single = listOf(InquirySeriesPoint(0L, "20:00:00", 100, 20, 0))
        assertEquals(single, inquiryFilterByRange(single, InquiryTimeRange.M15, nowMillis = 120_000L))
    }

    @Test
    fun `filter rentang H4 seluruh riwayat empat jam dan jendela sesuai pilihan`() {
        val points = (0..30).map { InquirySeriesPoint(it * 60_000L, "", 1, 1, 0) }
        val semua = inquiryFilterByRange(points, InquiryTimeRange.ALL, nowMillis = points.last().timeMs)
        assertEquals(points.size, semua.size)

        // H4 memuat riwayat ≤ 4 jam; alias ALL (tanpa jendela) menyaring apa adanya.
        assertEquals(4 * 60 * 60_000L, inquiryRangeWindowMs(InquiryTimeRange.H4)!!)
        assertNull(inquiryRangeWindowMs(InquiryTimeRange.ALL))
    }

    @Test
    fun `label sumbu waktu menyesuaikan rentang terpilih`() {
        val cal = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.SEPTEMBER, 25, 21, 30, 5)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val millis = cal.timeInMillis
        val hhmm = "%02d:%02d".format(
            cal.get(java.util.Calendar.HOUR_OF_DAY),
            cal.get(java.util.Calendar.MINUTE)
        )

        // 15 MENIT → jam lengkap dengan detik.
        assertEquals("21:30:05", inquiryRangeTimeLabel(millis, InquiryTimeRange.M15, millis))
        // 1 JAM & 4 JAM → jam:menit saja (detik hanya menambah kebisingan pada rentang panjang).
        assertEquals(hhmm, inquiryRangeTimeLabel(millis, InquiryTimeRange.H1, millis))
        assertEquals(hhmm, inquiryRangeTimeLabel(millis, InquiryTimeRange.H4, millis))
    }

    @Test
    fun `label angka dan label jam ringkas`() {
        assertEquals("285", inquiryCompactCount(285.0))
        assertEquals("12.4K", inquiryCompactCount(12_400.0))
        assertEquals("150K", inquiryCompactCount(150_000.0))

        val label = inquiryClockLabel(1_000L)
        assertEquals("panjang label jam harus HH:mm:ss", 8, label.length)
        assertEquals(":", label.substring(2, 3))
    }

    @Test
    fun `TOTAL adalah jumlah LUNAS dan BELUM BAYAR pada titik yang sama`() {
        val point = InquirySeriesPoint(0L, "11:20", lunas = 336, belumBayar = 76, eventLive = 3)
        assertEquals("TOTAL = LUNAS + BELUM BAYAR", 412, point.total)
        // Turunan murni: titik tanpa angka pun tidak pernah negatif.
        assertEquals(0, InquirySeriesPoint(0L, "", 0, 0, 0).total)

        // Deret hasil rekonstruksi tetap memegang hubungan tersebut (tidak ada angka karangan).
        val rebuilt = rebuildInquirySeriesFromFeed(
            paidFeed = listOf(
                event("C1", 100_000L),
                event("C2", 160_000L)
            ),
            lunasCount = 1_094,
            belumBayarCount = 187,
            eventLiveCount = 3,
            nowMillis = 200_000L
        )
        rebuilt.forEach { assertEquals(it.lunas + it.belumBayar, it.total) }
    }

    @Test
    fun `persentase keterangan detail memakai format Indonesia dan aman dari nol`() {
        assertEquals("81,6%", inquirySharePercentLabel(336, 412))
        assertEquals("18,4%", inquirySharePercentLabel(76, 412))
        assertEquals("100,0%", inquirySharePercentLabel(412, 412))
        assertEquals("0,0%", inquirySharePercentLabel(0, 412))
        // Pembagi nol / angka negatif tidak pernah menghasilkan NaN atau persen negatif.
        assertEquals("0%", inquirySharePercentLabel(0, 0))
        assertEquals("0,0%", inquirySharePercentLabel(-5, 100))
    }

    // ------------------------------------------------------------------
    // RINCIAN PER BATCH (20 MENIT) — agregasi selisih snapshot antar ujung bucket.
    // ------------------------------------------------------------------

    /** Titik snapshot di menit `minute` pada hari nol (zona-waktu-agnostik untuk perbandingan). */
    private fun pointAtMinute(minute: Long, lunas: Int, belumBayar: Int) =
        InquirySeriesPoint(
            timeMs = minute * 60_000L,
            timeLabel = inquiryClockLabel(minute * 60_000L),
            lunas = lunas,
            belumBayar = belumBayar,
            eventLive = 0
        )

    @Test
    fun `rincian batch menghitung delta antar bucket dan fallback titik pertama bucket`() {
        // Bucket A (10:00-10:20): snapshot 100/20 → 110/23 → 120/25 (delta 20 lunas, 5 belum).
        // Bucket B (10:20-10:40): snapshot 130/30 → 140/33 (delta dari ujung bucket A).
        // Bucket C (10:40-11:00): snapshot 150/40 (delta dari ujung bucket B).
        val points = listOf(
            pointAtMinute(600, lunas = 100, belumBayar = 20),
            pointAtMinute(605, lunas = 110, belumBayar = 23),
            pointAtMinute(610, lunas = 120, belumBayar = 25),
            pointAtMinute(620, lunas = 130, belumBayar = 30),
            pointAtMinute(625, lunas = 140, belumBayar = 33),
            pointAtMinute(640, lunas = 150, belumBayar = 40)
        )

        val rows = inquiryBatchBreakdown(points, InquiryTimeRange.ALL)

        assertEquals(3, rows.size)
        // Delta tanpa titik sebelum buffer → pakai titik pertama bucket sendiri.
        assertEquals(20, rows[0].lunas)
        assertEquals(5, rows[0].belumBayar)
        assertEquals(25, rows[0].total)
        // Titik pertama bucket B MELANJUTKAN rantai: delta dari titik terakhir bucket A (120/25).
        assertEquals(20, rows[1].lunas)
        assertEquals(8, rows[1].belumBayar)
        assertEquals(28, rows[1].total)
        assertEquals(10, rows[2].lunas)
        assertEquals(7, rows[2].belumBayar)
        assertEquals(17, rows[2].total)

        // Label waktu batch "HH:mm - HH:mm" (13 karakter) & status (batch terakhir = berjalan).
        assertEquals(13, rows[0].timeLabel.length)
        assertTrue(rows[0].timeLabel.contains(" - "))
        assertEquals(rows[0].startMs, rows[0].endMs - INQUIRY_BATCH_WINDOW_MS)
        assertFalse(rows[0].isCurrent)
        assertFalse(rows[1].isCurrent)
        assertTrue(rows[2].isCurrent)

        // Persentase LUNAS per batch memakai format Indonesia satu desimal.
        assertEquals("80,0%", rows[0].persenLunas)
        assertEquals("71,4%", rows[1].persenLunas)
    }

    @Test
    fun `rincian batch mengikuti rentang waktu yang dipilih`() {
        // Bucket 10:00-10:20, 10:20-10:40, 10:40-11:00; titik terakhir 10:55 & "sekarang" = 10:55.
        val points = listOf(
            pointAtMinute(600, lunas = 100, belumBayar = 20),
            pointAtMinute(620, lunas = 130, belumBayar = 30),
            pointAtMinute(640, lunas = 150, belumBayar = 40),
            pointAtMinute(655, lunas = 180, belumBayar = 45)
        )
        val now = 655 * 60_000L

        // Rentang penuh → tiga bucket.
        val rowsAll = inquiryBatchBreakdown(points, InquiryTimeRange.ALL, nowMillis = now)
        assertEquals(3, rowsAll.size)
        // Bucket pertama jendela memakai delta dalam bucket sendiri (tanpa angka karangan);
        // bucket lanjutan melanjutkan rantai dari titik terakhir bucket sebelumnya.
        assertEquals(0, rowsAll[0].total)
        assertEquals(40, rowsAll[1].total)
        assertEquals(65, rowsAll[2].total)

        // 1 JAM terakhir (cutoff 09:55) → semua titik masuk jendela → tetap tiga bucket.
        assertEquals(3, inquiryBatchBreakdown(points, InquiryTimeRange.H1, nowMillis = now).size)

        // 15 MENIT terakhir (cutoff 10:40) → hanya bucket 10:40-11:00 yang menyentuh jendela,
        // dan batch tampil UTUH (bukan potongan): seluruh isi bucket (p640 + p655) = 50/15.
        val m15 = inquiryBatchBreakdown(points, InquiryTimeRange.M15, nowMillis = now)
        assertEquals(1, m15.size)
        assertEquals(50, m15[0].lunas)
        assertEquals(15, m15[0].belumBayar)
        assertEquals(65, m15[0].total)
        // Nilai M15 = nilai bucket yang sama pada rentang SEMUA (konsisten antar rentang).
        assertEquals(rowsAll[2].total, m15[0].total)

        // Jendela < 2 titik → fallback seluruh deret (kontrak inquiryFilterByRange),
        // jadi rincian batch tetap berguna di awal sesi.
        assertEquals(
            1,
            inquiryBatchBreakdown(
                listOf(pointAtMinute(655, lunas = 180, belumBayar = 45)),
                InquiryTimeRange.M15,
                nowMillis = now
            ).size
        )
    }

    @Test
    fun `rincian batch kosong aman dan label jam tiga digit tetap benar`() {
        // Deret kosong → tidak ada baris (UI menyembunyikan panel bila kosong).
        assertTrue(inquiryBatchBreakdown(emptyList(), InquiryTimeRange.ALL).isEmpty())

        // Satu titik → satu batch, delta fallback titik pertama = 0 inquiry (tidak pernah negatif).
        val single = listOf(pointAtMinute(603, lunas = 42, belumBayar = 7))
        val rows = inquiryBatchBreakdown(single, InquiryTimeRange.ALL, nowMillis = 603 * 60_000L)
        assertEquals(1, rows.size)
        assertEquals(0, rows[0].total)
        assertEquals(0, rows[0].lunas)
        assertEquals(0, rows[0].belumBayar)
        assertEquals(true, rows[0].isCurrent)

        // Fraksi bar mini aman dari pembagi nol.
        assertEquals(0f, rows[0].lunasFraction)
        assertEquals(0f, rows[0].belumFraction)

        // Label jam memakai zona waktu JVM — asersi pola, bukan teks persis (uji keandalan):
        // "HH:mm - HH:mm" selalu 13 karakter dengan pemisah " - ".
        val labeled = inquiryBatchBreakdown(
            listOf(pointAtMinute(603, 42, 7)),
            InquiryTimeRange.ALL,
            nowMillis = 603 * 60_000L
        )
        assertEquals(13, labeled[0].timeLabel.length)
        assertTrue(labeled[0].timeLabel.contains(" - "))
    }

    @Test
    fun `pembayaran yang terlihat setelah celah sampel tetap terhitung pada batchnya`() {
        // Bucket A (10:00-10:20) punya sampel; 10:20-10:40 TANPA sampel sama sekali; pembayaran
        // baru terlihat lagi pada titik 10:55. Delta tetap dihitung terhadap titik terakhir
        // yang teramati — pembayaran tidak boleh hilang hanya karena bucket di antaranya kosong.
        val points = listOf(
            pointAtMinute(600, lunas = 100, belumBayar = 20),
            pointAtMinute(612, lunas = 120, belumBayar = 25),
            pointAtMinute(655, lunas = 150, belumBayar = 40)
        )

        val rows = inquiryBatchBreakdown(points, InquiryTimeRange.ALL, nowMillis = 655 * 60_000L)

        assertEquals(2, rows.size)
        assertEquals(20, rows[0].lunas)
        assertEquals(5, rows[0].belumBayar)
        assertEquals(25, rows[0].total)
        // 150-120 lunas / 40-25 belum — melanjutkan rantai LINTAS bucket kosong.
        assertEquals(30, rows[1].lunas)
        assertEquals(15, rows[1].belumBayar)
        assertEquals(45, rows[1].total)
    }

    // ------------------------------------------------- SPEEDOMETER KOLEKTIBILITAS

    @Test
    fun `kolektibilitas dihitung dari lunas terhadap total dan tidak pernah di luar 0-100`() {
        assertEquals(80f, inquiryCollectionRatePercent(lunas = 80, total = 100))
        assertEquals(0f, inquiryCollectionRatePercent(lunas = 0, total = 100))
        assertEquals(100f, inquiryCollectionRatePercent(lunas = 100, total = 100))
        // lunas > total (data tak konsisten) tetap dijepit ke 100.
        assertEquals(100f, inquiryCollectionRatePercent(lunas = 120, total = 100))
    }

    @Test
    fun `kolektibilitas null ketika total nol`() {
        assertNull(inquiryCollectionRatePercent(lunas = 0, total = 0))
        assertNull(inquiryCollectionRatePercent(lunas = 50, total = -1))
    }

    @Test
    fun `sudut jarum mengikuti busur minus 135 sampai 135 derajat`() {
        assertEquals(-135f, inquiryGaugeAngle(0f))
        assertEquals(0f, inquiryGaugeAngle(50f))
        assertEquals(135f, inquiryGaugeAngle(100f))
        // Nilai di luar rentang dijepit — jarum tidak pernah lolos dari busur.
        assertEquals(-135f, inquiryGaugeAngle(-10f))
        assertEquals(135f, inquiryGaugeAngle(150f))
    }

    @Test
    fun `warna zona kinerja mengikuti ambang 60 dan 80 persen`() {
        val danger = Color(0xFFFF0000)
        val warning = Color(0xFFFFC24D)
        val success = Color(0xFF00C853)
        assertEquals(danger, inquiryRateZoneColor(0f, danger, warning, success))
        assertEquals(danger, inquiryRateZoneColor(59.9f, danger, warning, success))
        assertEquals(warning, inquiryRateZoneColor(60f, danger, warning, success))
        assertEquals(warning, inquiryRateZoneColor(79.9f, danger, warning, success))
        assertEquals(success, inquiryRateZoneColor(80f, danger, warning, success))
        assertEquals(success, inquiryRateZoneColor(100f, danger, warning, success))
    }

    // ------------------------------------------------- SENTAKAN JARUM EVENT REALTIME

    @Test
    fun `kurva sentak naik cepat ke puncak lalu kembali ke nol`() {
        assertEquals(0f, inquiryEventJerkOffsetDeg(0f))
        // Fase sentak (0..0.3): menuju puncak 8°.
        assertEquals(4f, inquiryEventJerkOffsetDeg(0.15f))
        assertEquals(8f, inquiryEventJerkOffsetDeg(0.3f))
        // Fase kembali (0.3..1): meluruh ke 0.
        assertEquals(4f, inquiryEventJerkOffsetDeg(0.65f))
        assertEquals(0f, inquiryEventJerkOffsetDeg(1f))
    }

    @Test
    fun `kurva sentak dijepit di luar rentang progres`() {
        assertEquals(0f, inquiryEventJerkOffsetDeg(-0.5f))
        assertEquals(0f, inquiryEventJerkOffsetDeg(1.5f))
    }

    @Test
    fun `durasi sentak dari basis animasi dan nol untuk mode mati`() {
        assertEquals(756L, inquiryEventJerkDurationMs(420L).toLong())
        assertTrue(inquiryEventJerkDurationMs(420L) in 160..1_400)
        // Nilai basis ekstrem dijepit agar sentak tidak pernah terlalu cepat/lama.
        assertEquals(160, inquiryEventJerkDurationMs(50L))
        assertEquals(1_400, inquiryEventJerkDurationMs(5_000L))
    }

    // ------------------------------------------------- MINI-STAT SPEEDOMETER

    private fun pointAt(minuteOfDay: Long, lunas: Int, belumBayar: Int, eventLive: Int) =
        InquirySeriesPoint(
            timeMs = minuteOfDay * 60_000L,
            timeLabel = "10:${minuteOfDay % 60}",
            lunas = lunas,
            belumBayar = belumBayar,
            eventLive = eventLive
        )

    @Test
    fun `mini-stat inquiry per jam menghitung selisih snapshot melintasi batas jendela`() {
        val now = 11_000 * 60_000L // 11:00
        val points = listOf(
            // Sebelum batas (10:00): snapshot kumulatif total 100 — acuan jendela.
            pointAt(600, lunas = 90, belumBayar = 10, eventLive = 0),
            // Dalam jendela: 10:30 dan 11:00 (sekarang) — total naik 100 → 130.
            pointAt(630, lunas = 115, belumBayar = 10, eventLive = 2),
            pointAt(660, lunas = 120, belumBayar = 10, eventLive = 5)
        )

        val stats = inquiryMiniStats(points, nowMillis = now)

        assertEquals(2, stats.size)
        // Inquiry/jam terakhir = 130 - 100 = 30 (bukan hanya 120-115 antar sampel).
        assertEquals("30", stats[0].valueLabel)
        assertEquals("total 130 periode", stats[0].periodLabel)
    }

    @Test
    fun `mini-stat rata-rata event per menit memakai durasi efektif jendela`() {
        val now = 11_000 * 60_000L
        val points = listOf(
            pointAt(600, lunas = 90, belumBayar = 10, eventLive = 0),
            // Sampel pertama DALAM jendela di 10:30 → durasi efektif (60-30)/1 +1 = 31 menit.
            pointAt(630, lunas = 115, belumBayar = 10, eventLive = 2),
            pointAt(660, lunas = 120, belumBayar = 10, eventLive = 5)
        )

        val stats = inquiryMiniStats(points, nowMillis = now)

        // Total event dalam jendela = 2 + 5 = 7 → 7/31 = 0,2 (pembulat Indonesia satu desimal).
        assertEquals("0,2", stats[1].valueLabel)
    }

    @Test
    fun `mini-stat deret kosong menghasilkan daftar kosong dan nilai tidak pernah negatif`() {
        assertTrue(inquiryMiniStats(emptyList()).isEmpty())

        val now = 11_000 * 60_000L
        val points = listOf(
            // Tepat di batas jendela (≤ cutoff) → menjadi acuan snapshot, TIDAK dihitung event-nya.
            pointAt(600, lunas = 150, belumBayar = 10, eventLive = 9),
            pointAt(660, lunas = 90, belumBayar = 10, eventLive = 2)
        )
        val stats = inquiryMiniStats(points, nowMillis = now)
        // Snapshot mundur (data tak konsisten) dijepit ke 0 — tidak ada angka karangan negatif.
        assertEquals("0", stats[0].valueLabel)
        // Event dalam jendela = 2 (titik batas tidak ikut), durasi efektif = 1 menit (hanya titik
        // terbaru di dalam jendela) → 2/1 = 2,0.
        assertEquals("2,0", stats[1].valueLabel)
    }
}
