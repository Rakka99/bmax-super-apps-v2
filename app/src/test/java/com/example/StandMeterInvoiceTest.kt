package com.example

import com.example.data.local.entity.CustomerEntity
import com.example.data.local.entity.PaymentEntity
import com.example.ui.screens.payment.InvoiceRenderer.buildReceiptText
import com.example.util.StandMeterDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak STAND METER pada invoice & cetak (spec Stand Meter §6–§14):
 *
 *  * sumber prioritas: `billings.stand_meter` → audit VALID (IDPEL + periode sama) → "Belum tersedia"
 *  * format provider ditampilkan APA ADANYA (tidak memecah/ubah digit)
 *  * ikut tercetak pada struk/PDF SEBELUM rincian tagihan
 *  * TIDAK PERNAH mengubah RPTAG, admin, denda, status, atau kategori
 *  * tidak crash saat `stand_meter` null/kosong (AC-14)
 */
class StandMeterInvoiceTest {

    private fun customer(
        standMeter: String? = null,
        category: String = "IRISAN",
        billAmount: Long = 521_655L,
        adminBankAmount: Long = 0L,
        penaltyAmount: Long = 6_000L,
        invoiceTotal: Long = 0L,
        isPaid: Boolean = false
    ) = CustomerEntity(
        id = "535110562204",
        serverId = "0f0b1c1e-0000-4000-8000-000000000001",
        name = "ENI",
        address = "KP. SUMEDANG",
        meterNumber = "MTR-1",
        tariff = "R1",
        power = "450 VA",
        customerGroup = "Rumah Tangga",
        type = "Pasca Bayar",
        status = "Aktif",
        billerId = "biller-1",
        billerName = "PVSI",
        category = category,
        billAmount = billAmount,
        penaltyAmount = penaltyAmount,
        invoiceTotal = invoiceTotal,
        adminBankAmount = adminBankAmount,
        billPeriod = "202609",
        dueDate = "2026-10-20",
        isPaid = isPaid,
        standMeter = standMeter
    )

    private fun payment(standMeter: String? = null) = PaymentEntity(
        transactionId = "REF-STAND-1",
        customerId = "535110562204",
        customerName = "ENI",
        address = "KP. SUMEDANG",
        billPeriod = "202609",
        billAmount = 521_655L,
        penaltyAmount = 6_000L,
        adminFee = 0L,
        totalAmount = 527_655L,
        paymentMethod = "Tunai",
        paymentDate = "2026-10-08T10:00:00",
        billerId = "biller-1",
        billerName = "PVSI",
        status = "SUCCESS",
        standMeter = standMeter
    )

    // ---------------------------------------------------------------------------------
    // Prioritas sumber (§11) + format provider apa adanya
    // ---------------------------------------------------------------------------------

    @Test
    fun `stand meter dari billing menang atas audit`() {
        assertEquals(
            "00001000-00001050",
            StandMeterDisplay.resolve("00001000-00001050", "00004055-00004097")
        )
        assertEquals("BILLING", StandMeterDisplay.sourceOf("00001000-00001050", "00004055-00004097"))
    }

    @Test
    fun `audit valid dipakai bila billing kosong`() {
        assertEquals("00004055-00004097", StandMeterDisplay.resolve("", "00004055-00004097"))
        assertEquals("00004055-00004097", StandMeterDisplay.resolve(null, "00004055-00004097"))
        assertEquals("AUDIT", StandMeterDisplay.sourceOf("   ", "00004055-00004097"))
    }

    @Test
    fun `tanpa sumber apa pun hasilnya belum tersedia, bukan tebakan`() {
        assertEquals(StandMeterDisplay.NOT_AVAILABLE, StandMeterDisplay.resolve(null, null))
        assertEquals(StandMeterDisplay.NOT_AVAILABLE, StandMeterDisplay.resolve("", "   "))
        assertEquals("NONE", StandMeterDisplay.sourceOf(null, null))
        assertFalse(StandMeterDisplay.isAvailable(""))
        assertFalse(StandMeterDisplay.isAvailable("   "))
        assertFalse(StandMeterDisplay.isAvailable(null))
    }

    @Test
    fun `format provider tidak diubah - digit dipertahankan apa adanya`() {
        val providerValue = "00004055-00004097"
        assertEquals(providerValue, StandMeterDisplay.value(providerValue))
        assertEquals(providerValue, StandMeterDisplay.resolve(providerValue, null))
        assertTrue(StandMeterDisplay.value(" 00004055-00004097 ").startsWith("00004055"))
    }

    // ---------------------------------------------------------------------------------
    // Cetak invoice (§7) — Stand Meter sebelum rincian tagihan
    // ---------------------------------------------------------------------------------

    @Test
    fun `struk mencetak Stand Meter sebelum RP TAG PLN`() {
        val text = buildReceiptText(payment("00004055-00004097"), "R1/450 VA", "", 32)
        val lines = text.lines()
        val meterLine = lines.indexOfFirst { it.startsWith("STAND METER") }
        val rptagLine = lines.indexOfFirst { it.startsWith("RP TAG PLN") }

        assertTrue("baris STAND METER harus ada", meterLine >= 0)
        assertTrue("baris RP TAG PLN harus ada", rptagLine >= 0)
        assertTrue("Stand Meter harus SEBELUM rincian tagihan", meterLine < rptagLine)
        assertTrue(lines[meterLine].contains("00004055-00004097"))
    }

    @Test
    fun `struk menampilkan Belum tersedia bila Stand Meter kosong`() {
        listOf(null, "", "   ").forEach { missing ->
            val lines = buildReceiptText(payment(missing), "R1/450 VA", "", 32).lines()
            val meterLine = lines.firstOrNull { it.startsWith("STAND METER") }
            assertTrue("baris Stand Meter tetap dicetak", meterLine != null)
            assertTrue(meterLine!!.contains(StandMeterDisplay.NOT_AVAILABLE))
            assertFalse("tidak boleh mencetak null", meterLine.contains("null"))
        }
    }

    @Test
    fun `stand meter ikut tercetak pada lebar 58mm dan 80mm`() {
        listOf(32, 48).forEach { cols ->
            val lines = buildReceiptText(payment("00004055-00004097"), "R1/450 VA", "", cols).lines()
            assertTrue("lebar $cols kolom", lines.any { it.startsWith("STAND METER") && it.contains("00004055-00004097") })
        }
    }

    // ---------------------------------------------------------------------------------
    // Perlindungan perhitungan (§8, AC-07..AC-11, AC-15)
    // ---------------------------------------------------------------------------------

    @Test
    fun `stand meter tidak mengubah total invoice pelanggan`() {
        val tanpaMeter = customer(standMeter = null)
        val denganMeter = customer(standMeter = "00004055-00004097")
        assertEquals(tanpaMeter.billAmount, denganMeter.billAmount)
        assertEquals(tanpaMeter.adminBankAmount, denganMeter.adminBankAmount)
        assertEquals(tanpaMeter.penaltyAmount, denganMeter.penaltyAmount)
        assertEquals(tanpaMeter.totalTagihan, denganMeter.totalTagihan)
        assertEquals(527_655L, denganMeter.totalTagihan)
    }

    @Test
    fun `stand meter tidak mengubah status dan kategori`() {
        listOf("PREVENTIF", "KOREKTIF", "IRISAN").forEach { kategori ->
            val tanpa = customer(standMeter = null, category = kategori)
            val dengan = customer(standMeter = "00004055-00004097", category = kategori)
            assertEquals(tanpa.category, dengan.category)
            assertEquals(tanpa.isPaid, dengan.isPaid)
            assertEquals(tanpa.totalTagihan, dengan.totalTagihan)
        }
        val lunas = customer(standMeter = "00004055-00004097", isPaid = true)
        assertTrue("stand meter tidak mengubah status lunas", lunas.isPaid)
    }

    @Test
    fun `struk dengan dan tanpa Stand Meter punya nominal identik`() {
        val tanpa = buildReceiptText(payment(null), "R1/450 VA", "", 32)
        val dengan = buildReceiptText(payment("00004055-00004097"), "R1/450 VA", "", 32)

        fun NominalDokumen(text: String): Map<String, String> = text.lines()
            .map { it.trim('\u0001', '\u0002', '\u0003', '\u0004') }
            .filter { it.startsWith("RP TAG PLN") || it.startsWith("DENDA") || it.startsWith("TOTAL BAYAR") }
            .associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }

        assertEquals(NominalDokumen(tanpa), NominalDokumen(dengan))
        assertTrue(NominalDokumen(dengan)["TOTAL BAYAR"]!!.contains("527.655"))
    }
}
