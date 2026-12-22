package com.example

import com.example.util.DailyCollectionCalculator
import com.example.util.SaldoTargetMilestone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class DailyCollectionCalculatorTest {

    private fun calendar(day: Int, month: Int = Calendar.DECEMBER, year: Int = 2026) =
        Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

    @Test
    fun `sisa hari inklusif menuju tanggal 20`() {
        val days = DailyCollectionCalculator.remainingDaysInclusive(
            SaldoTargetMilestone.TGL_20,
            calendar(14)
        )
        assertEquals(7, days)
    }

    @Test
    fun `sisa hari inklusif menuju tanggal 25`() {
        val days = DailyCollectionCalculator.remainingDaysInclusive(
            SaldoTargetMilestone.TGL_25,
            calendar(25)
        )
        assertEquals(1, days)
    }

    @Test
    fun `sisa hari akhir bulan mengikuti jumlah hari bulan berjalan`() {
        val days = DailyCollectionCalculator.remainingDaysInclusive(
            SaldoTargetMilestone.AKHIR_BULAN,
            calendar(14)
        )
        assertEquals(18, days)
    }

    @Test
    fun `target harian memakai sisa awal hari dan pembulatan ke atas`() {
        val target = DailyCollectionCalculator.targetForToday(
            sisaKeTarget = 100_000L,
            collectedCurrentPeriod = 5_000L,
            remainingDays = 5
        )
        assertEquals(21_000L, target)
    }

    @Test
    fun `target nol bila saldo sudah tercapai dan tidak ada pelunasan`() {
        val target = DailyCollectionCalculator.targetForToday(
            sisaKeTarget = -1L,
            collectedCurrentPeriod = 0L,
            remainingDays = 7
        )
        assertEquals(0L, target)
    }

    @Test
    fun `progres bisa melebihi seratus persen dan target nol menghasilkan null`() {
        assertEquals(
            125.0,
            DailyCollectionCalculator.progressPercent(
                collectedTotal = 12_500L,
                targetAmount = 10_000L
            )!!,
            0.001
        )
        assertNull(DailyCollectionCalculator.progressPercent(12_500L, 0L))
        assertEquals(
            1f,
            DailyCollectionCalculator.progressFraction(12_500L, 10_000L)!!,
            0.0001f
        )
    }
}
