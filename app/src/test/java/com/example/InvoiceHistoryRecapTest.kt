package com.example

import com.example.ui.screens.payment.InvoiceHistoryRecap
import com.example.ui.screens.payment.RawInvoiceRecap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * Kontrak rekap riwayat tagihan per hari:
 * - dikelompokkan menurut WAKTU CETAK asli (bukan tanggal tagihan),
 * - setiap hari memuat idpel + total rupiah + total hari itu,
 * - hari dan invoice terbaru tampil lebih dulu.
 */
class InvoiceHistoryRecapTest {

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long {
        val calendar = Calendar.getInstance(TimeZone.getDefault())
        calendar.clear()
        calendar.set(year, month - 1, day, hour, minute, 0)
        return calendar.timeInMillis
    }

    @Test
    fun `mengelompokkan per hari cetak dan menjumlahkan total`() {
        val rows = listOf(
            RawInvoiceRecap("111", "A", 80_000, at(2026, 11, 18, 9, 15)),
            RawInvoiceRecap("222", "B", 120_000, at(2026, 11, 18, 8, 5)),
            RawInvoiceRecap("333", "C", 50_000, at(2026, 11, 17, 20, 30))
        )

        val days = InvoiceHistoryRecap.groupByDay(rows)

        assertEquals(2, days.size)
        assertEquals("2026-11-18", days[0].dayKey)
        assertEquals(2, days[0].entries.size)
        assertEquals(200_000L, days[0].totalAmount)
        assertEquals("111", days[0].entries[0].customerId) // 09:15 lebih baru dari 08:05
        assertEquals("2026-11-17", days[1].dayKey)
        assertEquals(50_000L, days[1].totalAmount)
        assertEquals("333", days[1].entries.single().customerId)
    }

    @Test
    fun `tanggal dan jam memakai format Indonesia`() {
        val days = InvoiceHistoryRecap.groupByDay(
            listOf(RawInvoiceRecap("111", "A", 1_000, at(2026, 11, 18, 9, 5)))
        )

        val day = days.single()
        assertEquals("09:05", day.entries.single().timeLabel)
        assertTrue(day.dayLabel.contains("18"))
        assertTrue(day.dayLabel.contains("2026"))
    }

    @Test
    fun `input kosong menghasilkan rekap kosong`() {
        assertTrue(InvoiceHistoryRecap.groupByDay(emptyList()).isEmpty())
    }
}
