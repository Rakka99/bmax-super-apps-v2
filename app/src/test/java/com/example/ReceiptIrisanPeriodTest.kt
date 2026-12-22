package com.example

import com.example.data.local.entity.PaymentEntity
import com.example.ui.screens.payment.InvoiceRenderer
import com.example.ui.screens.payment.InvoiceRenderer.buildReceiptText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak periode tampilan struk/list: tagihan kategori IRISAN mencakup
 * 2–4 bulan (bulan-bulan sebelumnya + bulan tagihan) — mis. 202609 -> "AUG26/SEP26",
 * 202612 dengan 3 bulan -> "OCT26/NOV26/DEC26" (locale perangkat).
 * Kategori lain tetap satu bulan (SEP26).
 */
class ReceiptIrisanPeriodTest {

    private fun samplePayment(period: String) = PaymentEntity(
        transactionId = "INV/PLN/$period/073490",
        customerId = "535110734900",
        customerName = "ENCRI",
        address = "JL. TEST",
        billPeriod = period,
        billAmount = 408439L,
        penaltyAmount = 0L,
        adminFee = 2500L,
        totalAmount = 410939L,
        paymentMethod = "MONITORING",
        paymentDate = "2026-09-20T10:00:00",
        billerId = "53511.wildan",
        billerName = "PT PLN PERSERO",
        status = "SUCCESS"
    )

    @Test
    fun `irisan period shows previous and current month`() {
        assertEquals("AUG26/SEP26", InvoiceRenderer.displayPeriodForReceipt("202609", "IRISAN"))
        assertEquals("AUG26/SEP26", InvoiceRenderer.displayPeriodForReceipt("202609", "Irisan"))
    }

    @Test
    fun `non irisan period stays single month`() {
        assertEquals("SEP26", InvoiceRenderer.displayPeriodForReceipt("202609", "PREVENTIF"))
        assertEquals("SEP26", InvoiceRenderer.displayPeriodForReceipt("202609", "KOREKTIF"))
        assertEquals("SEP26", InvoiceRenderer.displayPeriodForReceipt("202609", null))
    }

    @Test
    fun `irisan period rolls over year correctly`() {
        assertEquals("DEC25/JAN26", InvoiceRenderer.displayPeriodForReceipt("202601", "IRISAN"))
    }

    @Test
    fun `irisan three month shows full range`() {
        assertEquals(
            "OCT26/NOV26/DEC26",
            InvoiceRenderer.displayPeriodForReceipt("202612", "IRISAN", 3)
        )
    }

    @Test
    fun `irisan four month shows full range`() {
        assertEquals(
            "SEP26/OCT26/NOV26/DEC26",
            InvoiceRenderer.displayPeriodForReceipt("202612", "IRISAN", 4)
        )
    }

    @Test
    fun `receipt BL TH uses periodMonths from payment`() {
        val payment = samplePayment("202612").copy(periodMonths = 3)
        val text = buildReceiptText(payment, "R1M/900 VA", "", 32, category = "IRISAN")
        val blth = text.lines().first { it.startsWith("BL/TH") }
        assertTrue(blth.contains("OCT26/NOV26/DEC26"))
    }

    @Test
    fun `invalid period passes through unchanged`() {
        assertEquals("abc", InvoiceRenderer.displayPeriodForReceipt("abc", "IRISAN"))
    }

    @Test
    fun `receipt BL TH line uses two month range for irisan`() {
        val text = buildReceiptText(samplePayment("202609"), "R1M/900 VA", "", 32, category = "IRISAN")
        val blth = text.lines().first { it.startsWith("BL/TH") }
        assertTrue(blth.contains("AUG26/SEP26"))
        assertFalse(blth.contains("SEP26/SEP26"))
    }

    @Test
    fun `receipt BL TH line stays single month for preventif`() {
        val text = buildReceiptText(samplePayment("202609"), "R1M/900 VA", "", 32, category = "PREVENTIF")
        val blth = text.lines().first { it.startsWith("BL/TH") }
        assertTrue(blth.contains("SEP26"))
        assertFalse(blth.contains("AUG26"))
    }
}
