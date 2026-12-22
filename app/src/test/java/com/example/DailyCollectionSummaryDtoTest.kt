package com.example

import com.example.data.network.DailyCollectionSummaryDto
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyCollectionSummaryDtoTest {

    @Test
    fun `decode kolom rpc phase 117`() {
        val json = """
            {
              "paid_amount": 597178015,
              "paid_count": 5287,
              "paid_customers": 5287,
              "current_period_amount": 0,
              "current_period_count": 0,
              "old_period_amount": 597178015,
              "old_period_count": 5287,
              "two_month_amount": 599007,
              "two_month_count": 2,
              "three_month_amount": 0,
              "three_month_count": 0,
              "four_month_amount": 0,
              "four_month_count": 0,
              "irisan_amount": 599007,
              "irisan_count": 2
            }
        """.trimIndent()

        val dto = Json { ignoreUnknownKeys = true }
            .decodeFromString<DailyCollectionSummaryDto>(json)

        assertEquals(597_178_015.0, dto.paidAmount, 0.0)
        assertEquals(5_287L, dto.paidCount)
        assertEquals(5_287L, dto.paidCustomers)
        assertEquals(599_007.0, dto.twoMonthAmount, 0.0)
        assertEquals(2L, dto.twoMonthCount)
        assertEquals(599_007.0, dto.irisanAmount, 0.0)
    }
}
