package com.example

import com.example.data.repository.DailyCollectionSummary
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyCollectionSummaryTest {

    @Test
    fun `ringkasan menandai periode lama dan rincian bulan`() {
        val summary = DailyCollectionSummary(
            paidAmount = 2_000_000L,
            paidCount = 10L,
            currentPeriodAmount = 1_500_000L,
            currentPeriodCount = 7L,
            oldPeriodAmount = 500_000L,
            oldPeriodCount = 3L,
            twoMonthAmount = 300_000L,
            twoMonthCount = 2L,
            threeMonthAmount = 200_000L,
            threeMonthCount = 1L
        )

        assertTrue(summary.hasPayments)
        assertTrue(summary.hasOldPeriod)
        assertTrue(summary.hasTwoMonth)
        assertTrue(summary.hasThreeMonth)
        assertFalse(summary.hasFourMonth)
        assertTrue(summary.hasMonthBreakdown)
    }

    @Test
    fun `ringkasan kosong tidak menampilkan rincian lama`() {
        val summary = DailyCollectionSummary()

        assertFalse(summary.hasPayments)
        assertFalse(summary.hasOldPeriod)
        assertFalse(summary.hasMonthBreakdown)
    }
}
