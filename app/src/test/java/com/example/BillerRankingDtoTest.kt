package com.example

import com.example.data.repository.BillerRankingDto
import com.example.data.repository.BillerRankingItem
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * Tolerant decoding tests for the Ranking Biller RPC (`app_get_biller_ranking`).
 *
 * The SQL definition of that RPC is not part of this repo, so its JSON shape is not
 * guaranteed: `payment_rate_pct`, `total_amount` and the count columns may arrive as
 * JSON numbers or as JSON strings, may be null, and the payload may carry extra
 * columns. None of that may break decoding — a decode failure is exactly what surfaces
 * as the "Ranking Biller belum dapat dimuat" error state on the dashboard.
 */
class BillerRankingDtoTest {

    // Deliberately the strictest client configuration: unknown columns must still be
    // ignored because of @JsonIgnoreUnknownKeys on the DTO itself.
    private val strictJson = Json { ignoreUnknownKeys = false }

    @Test
    fun `numeric payload decodes`() {
        val payload = """
            [{
              "rank": 1,
              "name": "BILLER A",
              "username": "biller.a",
              "billing_count": 12,
              "paid_count": 7,
              "unpaid_count": 5,
              "payment_rate_pct": 58.33,
              "total_amount": 1653000
            }]
        """.trimIndent()

        val rows = strictJson.decodeFromString<List<BillerRankingDto>>(payload)

        assertEquals(1, rows.size)
        assertEquals(1L, rows[0].rank)
        assertEquals("BILLER A", rows[0].name)
        assertEquals("biller.a", rows[0].username)
        assertEquals(12L, rows[0].billing_count)
        assertEquals(7L, rows[0].paid_count)
        assertEquals(5L, rows[0].unpaid_count)
        assertEquals("58.33", rows[0].payment_rate_pct)
        assertEquals("1653000", rows[0].total_amount)
    }

    @Test
    fun `string payload decodes`() {
        val payload = """
            [{
              "rank": "2",
              "name": "BILLER B",
              "username": "biller.b",
              "billing_count": "8",
              "paid_count": "3",
              "unpaid_count": "5",
              "payment_rate_pct": "37.5",
              "total_amount": "825000"
            }]
        """.trimIndent()

        val rows = strictJson.decodeFromString<List<BillerRankingDto>>(payload)

        assertEquals(2L, rows[0].rank)
        assertEquals(8L, rows[0].billing_count)
        assertEquals("37.5", rows[0].payment_rate_pct)
        assertEquals("825000", rows[0].total_amount)
    }

    @Test
    fun `decimal formatted strings keep their value`() {
        val payload = """
            [{"payment_rate_pct": "51.42", "total_amount": "1653000.00"}]
        """.trimIndent()

        val rows = strictJson.decodeFromString<List<BillerRankingDto>>(payload)

        // Nilai mentah dipertahankan; konversi angka dilakukan di mapper repository.
        assertEquals(51.42, rows[0].payment_rate_pct.toDouble(), 0.0001)
        assertEquals(1653000L, rows[0].total_amount.toDouble().toLong())
    }

    @Test
    fun `null and missing fields fall back to defaults`() {
        val payload = """
            [{"rank": null, "name": null, "username": null, "billing_count": null,
              "paid_count": null, "unpaid_count": null,
              "payment_rate_pct": null, "total_amount": null}]
        """.trimIndent()

        val rows = strictJson.decodeFromString<List<BillerRankingDto>>(payload)

        assertEquals(0L, rows[0].rank)
        assertEquals("", rows[0].name)
        assertEquals("", rows[0].username)
        assertEquals(0L, rows[0].billing_count)
        assertEquals(0L, rows[0].paid_count)
        assertEquals(0L, rows[0].unpaid_count)
        assertEquals("", rows[0].payment_rate_pct)
        assertEquals("", rows[0].total_amount)
    }

    @Test
    fun `extra unknown columns are ignored`() {
        val payload = """
            [{
              "rank": 3,
              "name": "BILLER C",
              "username": "biller.c",
              "billing_count": 4,
              "paid_count": 1,
              "unpaid_count": 3,
              "payment_rate_pct": 25,
              "total_amount": 100000,
              "biller_id": "uuid-yang-tidak-dikenal",
              "unit_or_wilayah": "UP3 SUMEDANG",
              "period": "202609"
            }]
        """.trimIndent()

        val rows = strictJson.decodeFromString<List<BillerRankingDto>>(payload)

        assertEquals(3L, rows[0].rank)
        assertEquals(25L, rows[0].payment_rate_pct.toDouble().toLong())
    }

    @Test
    fun `ulp columns decode and null falls back to empty`() {
        val payload = """
            [{"rank": 1, "username": "53511.haryadi", "ulp_id": "c7c2bd75-43e7-418b-b999-2ef873883def", "ulp_name": "Sumedang Kota"},
             {"rank": 2, "username": "53511.aap", "ulp_id": null, "ulp_name": null}]
        """.trimIndent()

        val rows = strictJson.decodeFromString<List<BillerRankingDto>>(payload)

        assertEquals("c7c2bd75-43e7-418b-b999-2ef873883def", rows[0].ulp_id)
        assertEquals("Sumedang Kota", rows[0].ulp_name)
        assertEquals("", rows[1].ulp_id)
        assertEquals("", rows[1].ulp_name)
    }

    /**
     * Kartu podium & kartu ranking merender `score` dengan "%.1f Pts". Kalau tipe field
     * ini bukan Float/Double lagi, baris di bawah tidak akan ter-compile — jauh lebih
     * baik daripada `IllegalFormatConversionException` saat dashboard dibuka.
     */
    @Test
    fun `score renders with the one-decimal float format used by the dashboard`() {
        val item = BillerRankingItem(
            rank = 1,
            name = "RAHMAT KARDIAT",
            unitOrWilayah = "UP3 Sumedang",
            billerId = "rahmat.kardiat",
            score = 58.33f,
            collectionRate = 58.33f,
            totalCollected = 1653000L,
            transactions = 12,
            visitCount = 0
        )

        assertEquals("58.3 Pts", String.format(Locale.ROOT, "%.1f Pts", item.score))
        assertEquals(
            "CR: 58.3% • 58.3 Pts",
            String.format(Locale.ROOT, "CR: %.1f%% • %.1f Pts", item.collectionRate, item.score)
        )
    }
}
