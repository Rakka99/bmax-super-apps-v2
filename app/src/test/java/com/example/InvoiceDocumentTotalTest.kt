package com.example

import com.example.data.local.entity.PaymentEntity
import com.example.ui.screens.payment.InvoiceRenderer
import com.example.ui.screens.payment.InvoiceRenderer.buildReceiptText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak TOTAL DOKUMEN (cetak/bagikan):
 * biller boleh mengisi BIAYA ADMIN secara manual dan nilai itu HARUS menambah
 * TOTAL yang tampil dicetak — tanpa mengubah data billing/tagihan di database.
 *
 * Kasus acuan (screenshot CETAK INVOICE, IDPEL 535111191722, SEP26):
 *   Tagihan PLN 186.306 + Denda 3.000 + BIAYA ADMIN 5.000 = TOTAL 194.306
 */
class InvoiceDocumentTotalTest {

    private fun documentPayment(
        totalAmount: Long,
        adminFee: Long,
        billAmount: Long = 186_306L,
        penaltyAmount: Long = 3_000L
    ) = PaymentEntity(
        transactionId = "INV/PLN/202609/191722",
        customerId = "535111191722",
        customerName = "WIRA",
        address = "",
        billPeriod = "202609",
        billAmount = billAmount,
        penaltyAmount = penaltyAmount,
        adminFee = adminFee,
        totalAmount = totalAmount,
        paymentMethod = "MONITORING",
        paymentDate = "2026-09-24T10:07:00",
        billerId = "53511.biller",
        billerName = "PVSI - KBSyariah",
        status = "BELUM DIBAYAR"
    )

    @Test
    fun `admin manual biller menambah total dokumen`() {
        // Baris tersimpan/draft: totalAmount belum memperhitungkan admin dokumen.
        val payment = documentPayment(totalAmount = 189_306L, adminFee = 5_000L)
        assertEquals(194_306L, InvoiceRenderer.documentTotalWithAdminFee(payment))
    }

    @Test
    fun `total dokumen idempoten bila total sudah termasuk admin`() {
        // Model pratinjau sudah menghitung admin ke dalam totalAmount.
        val payment = documentPayment(totalAmount = 194_306L, adminFee = 5_000L)
        assertEquals(194_306L, InvoiceRenderer.documentTotalWithAdminFee(payment))
    }

    @Test
    fun `tanpa admin dokumen total tidak berubah`() {
        val payment = documentPayment(totalAmount = 189_306L, adminFee = 0L)
        assertEquals(189_306L, InvoiceRenderer.documentTotalWithAdminFee(payment))
    }

    @Test
    fun `admin negatif diabaikan`() {
        val payment = documentPayment(totalAmount = 189_306L, adminFee = -5_000L)
        assertEquals(189_306L, InvoiceRenderer.documentTotalWithAdminFee(payment))
    }

    @Test
    fun `struk mencetak total bayar termasuk biaya admin`() {
        val payment = documentPayment(totalAmount = 189_306L, adminFee = 5_000L)
        val text = buildReceiptText(payment, "R1/450", "", 32)
        val lines = text.lines()
        fun rowOf(label: String) = lines.first { it.trim('\u0001', '\u0002').startsWith(label) }

        assertTrue(rowOf("RP TAG PLN").contains("Rp. 186.306"))
        assertTrue(rowOf("DENDA").contains("Rp. 3.000"))
        assertTrue(rowOf("ADMIN BANK").contains("Rp. 5.000"))
        assertTrue(rowOf("TOTAL BAYAR").contains("Rp. 194.306"))
    }

    @Test
    fun `baris struk tetap muat pada 32 dan 48 kolom`() {
        val payment = documentPayment(totalAmount = 189_306L, adminFee = 5_000L)
        listOf(32, 48).forEach { cols ->
            buildReceiptText(payment, "R1/450", "", cols).lines().forEach { line ->
                val printable = line.trim('\u0001', '\u0002', '\u0003', '\u0004')
                assertTrue("lebar ${printable.length} > $cols: '$line'", printable.length <= cols)
            }
        }
    }
}
