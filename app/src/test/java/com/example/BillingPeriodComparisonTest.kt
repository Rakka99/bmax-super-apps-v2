package com.example

import com.example.data.repository.BillingPeriodComparisonDto
import com.example.data.repository.SyncResponseParser
import com.example.util.BillingPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BillingPeriodComparisonTest {

    @Test
    fun `previous period melintasi tahun dan menolak format salah`() {
        assertEquals("202512", BillingPeriod.previous("202601"))
        assertEquals("202611", BillingPeriod.previous("202612"))
        assertEquals("202602", BillingPeriod.previous("202603"))
        assertNull(BillingPeriod.previous("2026-12"))
        assertNull(BillingPeriod.previous("202613"))
        assertNull(BillingPeriod.previous(""))
        assertTrue(BillingPeriod.isValid("202612"))
        assertFalse(BillingPeriod.isValid("20261"))
    }

    @Test
    fun `label periode mengikuti nama bulan Indonesia`() {
        assertEquals("Desember 2026", BillingPeriod.label("202612"))
        assertEquals("Nov 2026", BillingPeriod.shortLabel("202611"))
        assertEquals("Des 26", BillingPeriod.tinyLabel("202612"))
        assertEquals("", BillingPeriod.label(""))
    }

    @Test
    fun `respons RPC perbandingan membaca numeric desimal dan NULL`() {
        val raw = """
            {
              "period": "202612",
              "previous_period": "202611",
              "summary": {
                "compared_customers": 87685,
                "matched_customers": 49337,
                "previous_customers": 87676,
                "current_customers": 87044,
                "previous_total": 5245019481.00,
                "current_total": 5270802787.00,
                "delta_amount": 25783306.00,
                "delta_pct": 0.49,
                "up_customers": 18328,
                "down_customers": 26451,
                "same_customers": 4558,
                "unavailable_customers": 37698,
                "new_customers": 9,
                "missing_customers": 641,
                "up_amount": 377512689.00,
                "down_amount": -351729383.00
              },
              "items": [
                {
                  "customer_id": "uuid-1",
                  "id_pelanggan": "535110061722",
                  "nama": "PRIATIN SUARSIH",
                  "rbm_code": "SAAKKAC",
                  "biller_id": "53511.elirohyana",
                  "prev_amount": 620809.00,
                  "prev_status": "PAID",
                  "prev_category": "IRISAN",
                  "cur_amount": 273726.00,
                  "cur_status": "UNPAID",
                  "cur_category": "PREVENTIF",
                  "delta_amount": -347083.00,
                  "delta_pct": -55.91,
                  "change_type": "DOWN",
                  "matched": true
                },
                {
                  "customer_id": "uuid-2",
                  "id_pelanggan": "535110000128",
                  "nama": "ENDUT",
                  "prev_amount": null,
                  "prev_status": "PAID",
                  "cur_amount": null,
                  "cur_status": "PAID",
                  "delta_amount": null,
                  "delta_pct": null,
                  "change_type": "UNAVAILABLE",
                  "matched": false
                }
              ]
            }
        """.trimIndent()

        val parsed = SyncResponseParser.parse(
            raw,
            BillingPeriodComparisonDto.serializer()
        ) { BillingPeriodComparisonDto() }

        assertEquals("202612", parsed.period)
        assertEquals("202611", parsed.previous_period)
        assertEquals(49_337L, parsed.summary.matched_customers)
        assertEquals(5_245_019_481.0, parsed.summary.previous_total, 0.001)
        assertEquals(0.49, parsed.summary.delta_pct!!, 0.0001)
        assertEquals(2, parsed.items.size)

        val down = parsed.items[0]
        assertEquals("IRISAN", down.prev_category)
        assertEquals("PAID", down.prev_status)
        assertEquals(620_809.0, down.prev_amount!!, 0.001)
        assertEquals(-55.91, down.delta_pct!!, 0.0001)
        assertTrue(down.matched)

        val unavailable = parsed.items[1]
        assertNull(unavailable.prev_amount)
        assertNull(unavailable.delta_amount)
        assertFalse(unavailable.matched)
        assertEquals("UNAVAILABLE", unavailable.change_type)
    }
}
