package com.example

import com.example.ppob.data.PpobTransactionDetailDto
import com.example.ppob.data.PpobTransactionDto
import com.example.ppob.domain.PpobReceiptFormatter
import com.example.ppob.domain.PpobStandMeterParser
import com.example.ppob.domain.PpobTransactionStatus
import com.example.ppob.domain.toDomain
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PpobReceiptFormatterTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }

    private fun sampleDetail(): PpobTransactionDetailDto = json.decodeFromString(
        PpobTransactionDetailDto.serializer(),
        """
        {
          "transaction": {
            "id": "11111111-1111-1111-1111-111111111111",
            "ref_id": "PPOBABC123",
            "idpel": "535113700055",
            "customer_name": "WINDA SEPTIANI",
            "period": "NOV 2026 - DES 2026 (2 Bulan)",
            "tariff": "R1",
            "power": "900 VA",
            "bill_amount": 179904,
            "penalty": 10000,
            "provider_admin": 4000,
            "provider_cost": 195000,
            "admin_fee": 3000,
            "total_customer": 198000,
            "status": "SUCCESS",
            "provider": "DIGIFLAZZ",
            "provider_ref": "DGF-REF-001",
            "provider_ref_id": "DGF-INQ-001",
            "inquiry_ref": "DGF-INQ-001",
            "serial": "SN123456",
            "inquiry": {
              "provider": "DIGIFLAZZ",
              "code": "00",
              "message": "INQUIRY SUCCESS",
              "provider_ref_id": "DGF-INQ-001",
              "digiflazz_ref_id": "DGF-INQ-001",
              "period_codes": ["202611", "202612"],
              "digiflazz_period_months": ["202611", "202612"],
              "period_label": "NOV 2026 - DES 2026 (2 Bulan)",
              "bill_amount": 179904,
              "penalty": 10000,
              "provider_admin": 4000,
              "provider_cost": 195000,
              "stand_meter": "00013400 - 00013499",
              "tariff": "R1",
              "power": "900 VA"
            },
            "created_at": "2026-12-28T06:45:02.261625+00:00",
            "paid_at": "2026-12-28T06:45:05+00:00"
          },
          "events": [
            {"status": "PENDING", "message": "Dibuat", "created_at": "2026-12-28T06:45:02+00:00"},
            {"status": "SUCCESS", "message": "Selesai", "created_at": "2026-12-28T06:45:05+00:00"}
          ]
        }
        """.trimIndent()
    )

    @Test
    fun `decode inquiry snapshot and expose receipt fields`() {
        val tx = sampleDetail().transaction.toDomain()
        val inquiry = tx.inquiry

        assertTrue(inquiry != null)
        assertEquals("DIGIFLAZZ", tx.providerName)
        assertEquals("DGF-INQ-001", inquiry!!.providerRefId)
        assertEquals("DGF-INQ-001", inquiry.digiflazzRefId)
        assertEquals(listOf("202611", "202612"), inquiry.periodCodes)
        assertEquals("00013400 - 00013499", inquiry.standMeter)
        assertEquals("00013400", tx.standMeterAwal)
        assertEquals("00013499", tx.standMeterAkhir)
        assertEquals("DGF-REF-001", tx.providerReference)
        assertEquals("R1 / 900 VA", tx.tariffPower)
        assertEquals("NOV 2026 - DES 2026 (2 Bulan)", tx.periodDisplay)
    }

    @Test
    fun `receipt 32 columns contains Digiflazz fields and stand meter awal akhir`() {
        val tx = sampleDetail().transaction.toDomain()
        val text = PpobReceiptFormatter.format(tx, 32)
        val lines = text.lines()

        lines.forEach { line ->
            assertTrue("lebar ${line.length} > 32: '$line'", line.length <= 32)
        }
        assertTrue(text.contains("BMAX PPOB"))
        assertTrue(text.contains("BUKTI PEMBAYARAN LISTRIK"))
        assertTrue(lines.any { it.startsWith("STATUS:") && it.contains("LUNAS") })
        assertTrue(lines.any { it.startsWith("WAKTU:") && it.contains("28-12-2026 13:45:05") })
        assertTrue(lines.any { it.startsWith("PROVIDER:") && it.contains("DIGIFLAZZ") })
        assertTrue(lines.any { it.startsWith("IDPEL:") && it.contains("535113700055") })
        assertTrue(lines.any { it.startsWith("NAMA:") && it.contains("WINDA SEPTIANI") })
        assertTrue(lines.any { it.startsWith("TARIF/DAYA:") && it.contains("R1 / 900 VA") })
        assertTrue(lines.any { it.startsWith("STAND METER AWAL:") && it.contains("00013400") })
        assertTrue(lines.any { it.startsWith("STAND METER AKHIR:") && it.contains("00013499") })
        assertTrue(lines.any { it.startsWith("TAGIHAN:") && it.contains("179.904") })
        assertTrue(lines.any { it.startsWith("DENDA:") && it.contains("10.000") })
        assertTrue(lines.any { it.startsWith("ADMIN PLN:") && it.contains("4.000") })
        assertTrue(lines.any { it.startsWith("BIAYA ADMIN:") && it.contains("3.000") })
        assertTrue(lines.any { it.startsWith("TOTAL BAYAR:") && it.contains("198.000") })
        assertTrue(lines.any { it.startsWith("REF LOKAL:") && it.contains("PPOBABC123") })
        assertTrue(lines.any { it.startsWith("REF PROVIDER:") && it.contains("DGF-REF-001") })
        assertTrue(lines.any { it.startsWith("NO SERIAL:") && it.contains("SN123456") })
        assertFalse(text.contains("null"))
    }

    @Test
    fun `receipt 48 columns fits printer width`() {
        val tx = sampleDetail().transaction.toDomain()
        val text = PpobReceiptFormatter.format(tx, 48)
        val lines = text.lines()
        lines.forEach { line ->
            assertTrue("lebar ${line.length} > 48: '$line'", line.length <= 48)
        }
        assertTrue(lines.any { it.startsWith("STAND METER AWAL:") && it.contains("00013400") })
        assertTrue(lines.any { it.startsWith("STAND METER AKHIR:") && it.contains("00013499") })
    }

    @Test
    fun `missing provider fields use graceful fallback`() {
        val tx = json.decodeFromString(
            PpobTransactionDto.serializer(),
            """
            {
              "id": "22222222-2222-2222-2222-222222222222",
              "ref_id": "PPOBLEGACY",
              "idpel": "535110734900",
              "status": "FAILED",
              "bill_amount": 0,
              "provider_cost": 50000,
              "admin_fee": 3000,
              "total_customer": 53000,
              "error_message": "Nomor meter tidak ditemukan",
              "created_at": "2026-12-28T01:02:03+00:00"
            }
            """.trimIndent()
        ).toDomain()

        val text = PpobReceiptFormatter.format(tx, 32)
        val lines = text.lines()
        lines.forEach { line ->
            assertTrue("lebar ${line.length} > 32: '$line'", line.length <= 32)
        }
        assertTrue(text.contains("RIWAYAT TRANSAKSI PPOB"))
        assertTrue(lines.any { it.startsWith("STATUS:") && it.contains("GAGAL") })
        assertTrue(lines.any { it.startsWith("STAND METER AWAL:") && it.trim().endsWith("-") })
        assertTrue(lines.any { it.startsWith("STAND METER AKHIR:") && it.trim().endsWith("-") })
        assertTrue(lines.any { it.startsWith("REF PROVIDER:") && it.trim().endsWith("-") })
        assertTrue(lines.any { it.startsWith("NO SERIAL:") && it.trim().endsWith("-") })
        val flat = text.lines().joinToString(" ") { it.trim() }.replace(Regex("\\s+"), " ")
        assertTrue(flat.contains("KETERANGAN: Nomor meter tidak ditemukan"))
        assertFalse(text.contains("null"))
        assertEquals(PpobTransactionStatus.FAILED, tx.status)
    }

    @Test
    fun `legacy inquiry jsonb with other shape does not break decoding`() {
        val tx = json.decodeFromString(
            PpobTransactionDto.serializer(),
            """
            {
              "id": "33333333-3333-3333-3333-333333333333",
              "ref_id": "PPOBOLD",
              "idpel": "535110734900",
              "status": "SUCCESS",
              "bill_amount": 10000,
              "provider_cost": 12000,
              "total_customer": 15000,
              "inquiry": {
                "selling_price": "12000",
                "iak_ref_id": "IAK-OLD",
                "nested": {"stand_meter": "999"}
              }
            }
            """.trimIndent()
        ).toDomain()

        assertEquals("IAK-OLD", tx.inquiry?.providerRefId)
        assertNull(tx.standMeterAwal)
        assertNull(tx.standMeterAkhir)
        val text = PpobReceiptFormatter.format(tx, 32)
        assertTrue(text.lines().all { it.length <= 32 })
        assertTrue(text.contains("STAND METER AWAL:"))
        assertTrue(text.contains("STAND METER AKHIR:"))
    }

    @Test
    fun `stand meter parser splits common separators without guessing`() {
        assertEquals("00013400" to "00013499", PpobStandMeterParser.split("00013400 - 00013499"))
        assertEquals("00013400" to "00013499", PpobStandMeterParser.split("00013400-00013499"))
        assertEquals("00013400" to "00013499", PpobStandMeterParser.split("00013400 / 00013499"))
        assertEquals("00013400" to "00013499", PpobStandMeterParser.split("00013400 s/d 00013499"))
        assertEquals("00013400" to "00013499", PpobStandMeterParser.split(null, "00013400", "00013499"))
        assertEquals(null to null, PpobStandMeterParser.split("00013400"))
        assertEquals(null to null, PpobStandMeterParser.split(null))
        // Nilai eksplisit menang bila tersedia.
        assertEquals("111" to "222", PpobStandMeterParser.split("00013400 - 00013499", "111", "222"))
    }
}
