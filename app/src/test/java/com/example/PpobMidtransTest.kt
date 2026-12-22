package com.example

import com.example.ppob.data.PpobMidtransResponseDto
import com.example.ppob.domain.PpobTopupRules
import com.example.ppob.domain.toDomain
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PpobMidtransTest {

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Test
    fun `nominal top up valid di batas`() {
        assertNull(PpobTopupRules.validateNominal(10_000))
        assertNull(PpobTopupRules.validateNominal(50_000_000))
    }

    @Test
    fun `nominal di luar batas ditolak`() {
        assertNotNull(PpobTopupRules.validateNominal(9_999))
        assertNotNull(PpobTopupRules.validateNominal(50_000_001))
    }

    @Test
    fun `decode respons create midtrans`() {
        val body = """
            {"success":true,"action":"create","invoice":{"id":"inv-1","order_id":"PPOBTP1",
            "amount":100000,"fee":0,"payment_type":"QRIS","status":"PENDING",
            "redirect_url":"https://app.sandbox.midtrans.com/snap/v4/redirection/abc",
            "midtrans_status":null,"extra_field":"diabaikan"}}
        """.trimIndent()
        val parsed = json.decodeFromString<PpobMidtransResponseDto>(body)
        assert(parsed.success)
        val invoice = parsed.invoice?.toDomain()
        assertEquals("PPOBTP1", invoice?.orderId)
        assertEquals(true, invoice?.isPending)
        assertEquals(false, invoice?.isPaid)
        assertEquals("Menunggu Pembayaran", PpobTopupRules.statusLabel(invoice?.status.orEmpty()))
    }

    @Test
    fun `invoice PAID final dan label lunas`() {
        val dto = json.decodeFromString<com.example.ppob.data.PpobTopupInvoiceDto>(
            """{"status":"PAID","amount":200000,"order_id":"X"}"""
        )
        val invoice = dto.toDomain()
        assertEquals(true, invoice.isPaid)
        assertEquals(true, invoice.isFinal)
        assertEquals("Lunas", PpobTopupRules.statusLabel(invoice.status))
    }
}
