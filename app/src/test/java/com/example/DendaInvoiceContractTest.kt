package com.example

import com.example.data.local.entity.CustomerEntity
import com.example.data.local.entity.PaymentEntity
import com.example.data.network.OperationalCustomerDto
import com.example.data.repository.SupabaseRepository
import com.example.ui.screens.payment.InvoiceRenderer
import com.example.util.InvoiceIntegrity
import com.example.util.TagihanCalculator
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * KONTRAK PERMANEN DENDA & TOTAL INVOICE (spec denda §6).
 *
 * Akar masalah yang dikunci di sini: untuk kategori non-IRISAN, denda tampilan dulu
 * dihitung dari `total_amount - amount` sehingga `billings.penalty` yang TERSIMPAN
 * (mis. EMUS Rp3.000) dibuang ketika `total_amount` belum memuat denda
 * (produksi: amount 27.578, penalty 3.000, total_amount 27.578).
 *
 * Rumus tunggal yang berlaku di layar, cetak, gambar, PDF, dan WhatsApp:
 *   TOTAL BAYAR = RPTAG PLN + ADMIN BANK + DENDA — setiap komponen tepat SEKALI,
 *   dengan nilai kanonik dipakai bila sudah mencakup seluruh komponen.
 */
class DendaInvoiceContractTest {

    // ---------------------------------------------------------------------------------
    // 1. Kasus audit EMUS: 27.578 + 0 + 3.000 = 30.578
    // ---------------------------------------------------------------------------------
    @Test
    fun `EMUS KOREKTIF 450VA - denda tersimpan 3000 tampil dan total 30578`() {
        val amount = TagihanCalculator.resolveBillingAmount(
            category = "KOREKTIF",
            rptagPln = 27_578L,
            adminPln = 0L,
            penalty = 3_000L,
            // Produksi: total_amount hanya RPTAG, BELUM memuat denda.
            canonicalTotal = 27_578L
        )
        assertEquals(27_578L, amount.rptagPln)   // RP TAG PLN
        assertEquals(0L, amount.adminPln)        // ADMIN BANK
        assertEquals(3_000L, amount.penalty)     // DENDA (dari billings.penalty)
        assertEquals(30_578L, amount.invoiceTotal)
    }

    // ---------------------------------------------------------------------------------
    // 2. Admin nonnol dijumlahkan hanya sekali
    // ---------------------------------------------------------------------------------
    @Test
    fun `KOREKTIF admin nonnol dijumlahkan satu kali`() {
        // Produksi 202608: total_amount 547.452 = amount 516.464 + admin 30.988;
        // denda 9.000 tersimpan terpisah → total = 556.452, bukan 547.452 + 9.000 dua kali.
        val amount = TagihanCalculator.resolveBillingAmount(
            category = "KOREKTIF",
            rptagPln = 516_464L,
            adminPln = 30_988L,
            penalty = 9_000L,
            canonicalTotal = 547_452L
        )
        assertEquals(556_452L, amount.invoiceTotal)
        assertEquals(9_000L, amount.penalty)
        assertEquals(30_988L, amount.adminPln)

        // Bila total kanonik SUDAH memuat admin+denda, tidak ada penambahan kedua.
        val kanonik = TagihanCalculator.resolveBillingAmount(
            category = "KOREKTIF",
            rptagPln = 516_464L,
            adminPln = 30_988L,
            penalty = 9_000L,
            canonicalTotal = 556_452L
        )
        assertEquals(556_452L, kanonik.invoiceTotal)
    }

    // ---------------------------------------------------------------------------------
    // 3. PREVENTIF tanpa denda tidak mendapat denda otomatis
    // ---------------------------------------------------------------------------------
    @Test
    fun `PREVENTIF tanpa denda tidak mendapat denda otomatis`() {
        val amount = TagihanCalculator.resolveBillingAmount(
            category = "PREVENTIF",
            rptagPln = 100_000L,
            adminPln = 0L,
            penalty = 0L,
            canonicalTotal = 100_000L
        )
        assertEquals(0L, amount.penalty)
        assertEquals(100_000L, amount.invoiceTotal)
    }

    // ---------------------------------------------------------------------------------
    // 4. PAID/LUNAS tidak memperoleh denda baru
    // ---------------------------------------------------------------------------------
    @Test
    fun `PAID LUNAS tidak memperoleh denda baru dari kolom penalty`() {
        // Baris lunas: total_amount yang dibayar 547.452 (amount+admin), kolom penalty 9.000
        // adalah data historis — TIDAK boleh menaikkan total invoice lunas.
        val paid = TagihanCalculator.resolveBillingAmount(
            category = "KOREKTIF",
            rptagPln = 516_464L,
            adminPln = 30_988L,
            penalty = 9_000L,
            canonicalTotal = 547_452L,
            isPaid = true
        )
        assertEquals(547_452L, paid.invoiceTotal)
        assertEquals(0L, paid.penalty) // denda yang tampil = yang benar-benar termuat di total
    }

    @Test
    fun `PAID LUNAS denda yang sudah termuat tetap tampil sekali`() {
        val paid = TagihanCalculator.resolveBillingAmount(
            category = "KOREKTIF",
            rptagPln = 736_450L,
            adminPln = 0L,
            penalty = 5_000L,
            canonicalTotal = 741_450L,
            isPaid = true
        )
        assertEquals(741_450L, paid.invoiceTotal)
        assertEquals(5_000L, paid.penalty)
    }

    // ---------------------------------------------------------------------------------
    // 5. IRISAN: tidak menggandakan denda / total
    // ---------------------------------------------------------------------------------
    @Test
    fun `IRISAN menghitung denda tunggakan satu kali`() {
        val irisan = TagihanCalculator.resolveBillingAmount(
            category = "IRISAN",
            rptagPln = 521_655L,
            adminPln = 0L,
            penalty = 6_000L,
            canonicalTotal = 521_655L // total_amount tidak memuat denda → diabaikan
        )
        assertEquals(527_655L, irisan.invoiceTotal)
        assertEquals(6_000L, irisan.penalty)
    }

    // ---------------------------------------------------------------------------------
    // 6. Nominal tidak tersedia ≠ nol yang sah
    // ---------------------------------------------------------------------------------
    @Test
    fun `denda tidak tersedia ditandai dan tidak menghasilkan total palsu`() {
        val amount = TagihanCalculator.resolveBillingAmount(
            category = "KOREKTIF",
            rptagPln = 27_578L,
            adminPln = 0L,
            penalty = null,
            canonicalTotal = null
        )
        assertFalse("null harus berarti TIDAK TERSEDIA", amount.penaltyKnown)
        assertEquals(0L, amount.penalty)
        assertEquals(27_578L, amount.invoiceTotal) // tanpa denda karangan

        // Indikator UI muncul untuk KOREKTIF belum dibayar.
        val note = InvoiceIntegrity.dendaNote(
            category = "KOREKTIF", isPaid = false, penalty = 0L, penaltyKnown = false
        )
        assertTrue(note!!.contains("belum tersedia"))
        assertNull(InvoiceIntegrity.dendaNote("KOREKTIF", isPaid = true, penalty = 0L))
        assertNull(InvoiceIntegrity.dendaNote("PREVENTIF", isPaid = false, penalty = 0L))
    }

    // ---------------------------------------------------------------------------------
    // 7. Total sumber yang sudah memuat denda tidak ditambah lagi
    // ---------------------------------------------------------------------------------
    @Test
    fun `total source yang sudah memuat denda tidak ditambah lagi`() {
        val amount = TagihanCalculator.resolveBillingAmount(
            category = "KOREKTIF",
            rptagPln = 27_578L,
            adminPln = 0L,
            penalty = 3_000L,
            canonicalTotal = 30_578L
        )
        assertEquals(30_578L, amount.invoiceTotal)
        assertEquals(3_000L, amount.penalty)
    }

    // ---------------------------------------------------------------------------------
    // 8. Layar == cetak == gambar/PDF/WhatsApp (satu model dokumen)
    // ---------------------------------------------------------------------------------
    @Test
    fun `nilai layar sama dengan struk teks dan total dokumen`() {
        val customer = customer(
            category = "KOREKTIF", rptag = 27_578L, admin = 0L, penalty = 3_000L,
            invoiceTotal = 27_578L, isPaid = false
        )
        // Model dokumen yang dipakai preview: persis nilai totalTagihan customer.
        val payment = PaymentEntity(
            transactionId = "INV/PLN/202610/196540",
            customerId = customer.id,
            customerName = customer.name,
            address = customer.address,
            billPeriod = "202610",
            billAmount = customer.billAmount,
            penaltyAmount = customer.penaltyAmount,
            adminFee = customer.adminBankAmount,
            totalAmount = customer.totalTagihan,
            paymentMethod = "MONITORING",
            paymentDate = "2026-10-21T12:00:00",
            billerId = customer.billerId,
            billerName = customer.billerName,
            status = "BELUM DIBAYAR"
        )
        assertEquals(30_578L, customer.totalTagihan)          // LAYAR
        assertEquals(30_578L, payment.totalAmount)            // model bersama
        assertEquals(30_578L, InvoiceRenderer.documentTotalWithAdminFee(payment)) // GAMBAR/PDF/WA

        val text = InvoiceRenderer.buildReceiptText(payment, "R1/450", "", 32, category = "KOREKTIF")
        val lines = text.lines()
        fun row(label: String) = lines.first { it.trim('\u0001', '\u0002').startsWith(label) }
        assertTrue(row("RP TAG PLN").contains("Rp. 27.578"))
        assertTrue("DENDA WAJIB tampil di struk", row("DENDA").contains("Rp. 3.000"))
        assertTrue(row("TOTAL BAYAR").contains("Rp. 30.578"))
    }

    // ---------------------------------------------------------------------------------
    // 9. Mapping DTO tidak mengembalikan penalty menjadi nol
    // ---------------------------------------------------------------------------------
    @Test
    fun `DTO server mempertahankan penalty 3000`() {
        val json = """
            {"server_id":"srv-1","id_pelanggan":"535111196540","nama":"EMUS",
             "tarif":"R1","daya":450,"status":"ACTIVE","biller_id":"53511.wildan",
             "category":"KOREKTIF","bill_amount":27578,"penalty_amount":3000,
             "admin_bank_amount":0,"invoice_total":27578,"bill_period":"202610",
             "is_paid":false}
        """.trimIndent()
        val dto = Json { ignoreUnknownKeys = true }.decodeFromString<OperationalCustomerDto>(json)
        assertEquals(3_000L, dto.penalty_amount)
        assertEquals(30_578L, dto.totalTagihan)
        assertTrue(dto.penaltyKnown)
    }

    @Test
    fun `mapping billing mentah ke DTO operasional tidak membuang denda`() {
        val customer = SupabaseRepository.ScopeCustomerRowDto(
            id = "uuid-1", id_pelanggan = "535111196540", nama = "EMUS", alamat = "Jl. Test",
            tarif = "R1", daya = 450, status = "ACTIVE",
            biller_id = "53511.wildan", rbm_code = "SAAKKGA"
        )
        val billing = SupabaseRepository.ScopeBillingRowDto(
            id = "b1", customer_id = "uuid-1", category = "KOREKTIF", status = "UNPAID",
            amount = 27_578L, total_amount = 27_578L, penalty = 3_000L, admin_bank = 0L,
            period = "202610", due_date = "2026-10-20", rbm_code = "SAAKKGA",
            biller_id = "53511.wildan"
        )
        val dto = SupabaseRepository().buildOperationalDto(
            customer = customer, billing = billing, fallbackId = "uuid-1", viewPeriod = "202610"
        )
        assertEquals(3_000L, dto.penalty_amount)
        assertEquals(30_578L, dto.totalTagihan)
        assertTrue(dto.penaltyKnown)
    }

    // ---------------------------------------------------------------------------------
    // 10. Entity cache (Room) memakai kontrak yang sama dengan DTO
    // ---------------------------------------------------------------------------------
    @Test
    fun `entity cache dan DTO menghasilkan total identik`() {
        val entity = customer(
            category = "KOREKTIF", rptag = 27_578L, admin = 0L, penalty = 3_000L,
            invoiceTotal = 27_578L, isPaid = false
        )
        val dto = OperationalCustomerDto(
            server_id = "srv", id_pelanggan = entity.id, nama = entity.name,
            category = "KOREKTIF", bill_amount = 27_578L, penalty_amount = 3_000L,
            admin_bank_amount = 0L, invoice_total = 27_578L, is_paid = false
        )
        assertEquals(30_578L, entity.totalTagihan)
        assertEquals(entity.totalTagihan, dto.totalTagihan)
        assertEquals(27_578L, entity.billAmount) // RPTAG (saldo dashboard) tidak berubah
    }

    /** Header "Total Rp" layar Tagihan harus sama dengan kartu/struk (bukan total_amount polos). */
    @Test
    fun `ringkasan header memakai nominal invoice yang sama`() {
        val row = SupabaseRepository.BillingKpiRowDto.from(
            SupabaseRepository.ScopeBillingRowDto(
                id = "b1", customer_id = "c1", category = "KOREKTIF", status = "UNPAID",
                amount = 27_578L, total_amount = 27_578L, penalty = 3_000L, admin_bank = 0L,
                period = "202610", due_date = "2026-10-20", rbm_code = "SAAKKGA",
                biller_id = "53511.wildan"
            )
        )
        assertEquals(30_578L, row.invoiceAmount) // header "Total Rp"
        assertEquals(27_578L, row.netAmount)     // saldo dashboard (RPTAG) tidak berubah
    }

    private fun customer(
        category: String,
        rptag: Long,
        admin: Long,
        penalty: Long,
        invoiceTotal: Long,
        isPaid: Boolean
    ) = CustomerEntity(
        id = "535111196540", serverId = "srv-1", name = "EMUS", address = "Jl. Test",
        meterNumber = "", tariff = "R1", power = "450 VA", customerGroup = "",
        type = "Pasca Bayar", status = "Aktif", billerId = "53511.wildan",
        billerName = "RAHMAT KARDIAT", category = category, billAmount = rptag,
        penaltyAmount = penalty, adminBankAmount = admin, invoiceTotal = invoiceTotal,
        billPeriod = "202610", dueDate = "2026-10-20", isPaid = isPaid
    )
}
