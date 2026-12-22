package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Bukti aritmetika jendela periode yang dipakai fallback nominal Dashboard (kartu SALDO AWAL
 * RUPIAH). Fungsi produksi scopedTrendAmounts() memakai pola waktu yang sama: batas awal/akhir
 * bulan periode aktif dalam Asia/Jakarta, dengan offset +07:00 yang eksplisit.
 *
 * Kasus nyata: periode 202609 harus menghasilkan jendela 2026-09-01T00:00+07:00 s.d.
 * 2026-09-30T23:59:59+07:00 — bukan batas UTC yang menggeser hari pertama/terakhir.
 */
class PeriodAmountsWindowTest {

    private val zone: ZoneId = ZoneId.of("Asia/Jakarta")
    private val fmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")

    private fun window(period: String): Pair<String, String> {
        val year = period.substring(0, 4).toInt()
        val month = period.substring(4, 6).toInt()
        val start = LocalDate.of(year, month, 1).atStartOfDay(zone).format(fmt)
        val end = YearMonth.of(year, month).atEndOfMonth().atTime(23, 59, 59).atZone(zone).format(fmt)
        return start to end
    }

    @Test
    fun `jendela periode 202609 benar di zona Asia Jakarta`() {
        val (start, end) = window("202609")

        assertEquals("2026-09-01T00:00:00+07:00", start)
        assertEquals("2026-09-30T23:59:59+07:00", end)
    }

    @Test
    fun `periode dengan jumlah hari berbeda tetap menutup bulan penuh`() {
        val (startFeb, endFeb) = window("202602")
        assertEquals("2026-02-01T00:00:00+07:00", startFeb)
        assertEquals("2026-02-28T23:59:59+07:00", endFeb)

        val (startDec, endDec) = window("202612")
        assertEquals("2026-12-31T23:59:59+07:00", endDec)
    }

    @Test
    fun `jendela mencakup tagihan hari terakhir jam 23 Asia Jakarta`() {
        val (start, end) = window("202609")
        val lastBill = "2026-09-30T23:59:00+07:00"

        assertTrue(lastBill >= start && lastBill <= end)
    }

    @Test
    fun `tagihan dini hari hari pertama tidak jatuh ke bulan sebelumnya`() {
        val (start, end) = window("202609")
        val firstBill = "2026-09-01T00:00:30+07:00"

        assertTrue(firstBill >= start && firstBill <= end)
    }
}
