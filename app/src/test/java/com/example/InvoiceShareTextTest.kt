package com.example

import com.example.ui.screens.payment.InvoiceShareText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Kontrak kata-kata share teks: HARUS sama dengan pesan WhatsApp pada Detail Penugasan
 * menu STATUS OPERASIONAL (`RbmTaskDistributionWidget`).
 */
class InvoiceShareTextTest {

    @Test
    fun `kalimat sama dengan detail penugasan`() {
        assertEquals(
            "Halo Bpk/Ibu BUDI, kami menginformasikan tagihan listrik PLN " +
                "IDPEL 535111196246 periode NOV 2026 sebesar Rp 15.435.",
            InvoiceShareText.billingNotice(
                customerName = "BUDI",
                idpel = "535111196246",
                periodLabel = "NOV 2026",
                totalTagihan = 15_435L
            )
        )
    }

    @Test
    fun `tidak memakai frasa admin bank lama`() {
        val text = InvoiceShareText.billingNotice(
            customerName = "BUDI",
            idpel = "535111196246",
            periodLabel = "NOV 2026",
            totalTagihan = 15_435L
        )
        assertFalse(text.contains("Belum termasuk Admin Bank"))
    }
}
