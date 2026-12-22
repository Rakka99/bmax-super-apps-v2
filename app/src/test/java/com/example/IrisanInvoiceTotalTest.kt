package com.example

import com.example.data.network.OperationalCustomerDto
import com.example.data.repository.BmaxRepository
import com.example.data.repository.SupabaseRepository
import com.example.util.TagihanCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Kontrak FINAL kategori IRISAN — "satu sumber, satu rumus, satu nominal".
 *
 * Rumus (spec FINAL TAGIHAN IRISAN §1/§5):
 *   TOTAL BAYAR = billings.amount + billings.admin_bank + billings.penalty
 * dipetakan oleh [SupabaseRepository.buildOperationalDto] lalu disalin ke Room (`toLocalEntity`)
 * sehingga SELURUH layar (Status Operasional, Daftar Tagihan, Detail pelanggan, Cetak Invoice,
 * Preview, Gambar, PDF, WhatsApp) menampilkan angka yang sama.
 *
 * Kolom `billings.total_amount` TIDAK dipakai untuk IRISAN: pada data produksi kolom itu hanya
 * amount + admin_bank (denda terpisah), sehingga memakainya menghasilkan selisih mis.
 * EMAN SULAEMAN 535110183619 → 521.655 padahal tagihan PLN 527.655.
 */
class IrisanInvoiceTotalTest {

    private fun customer(idpel: String) = SupabaseRepository.ScopeCustomerRowDto(
        id = "uuid-$idpel", id_pelanggan = idpel, nama = "PELANGGAN", alamat = "",
        tarif = "R1", daya = 900, status = "ACTIVE",
        biller_id = "53511.wildan", rbm_code = "SAAKKGC"
    )

    private fun billing(
        amount: Long,
        penalty: Long,
        total: Long,
        adminBank: Long = 0L,
        category: String = "IRISAN",
        status: String = "UNPAID",
        period: String = "202610"
    ) = SupabaseRepository.ScopeBillingRowDto(
        id = "bill", customer_id = "uuid", category = category, status = status,
        amount = amount, total_amount = total, penalty = penalty, admin_bank = adminBank,
        period = period, due_date = "2026-10-20", rbm_code = "SAAKKGC", biller_id = "53511.wildan"
    )

    private fun dtoFor(
        idpel: String,
        amount: Long,
        penalty: Long,
        total: Long,
        adminBank: Long = 0L,
        category: String = "IRISAN",
        period: String = "202610"
    ) = SupabaseRepository().buildOperationalDto(
        customer = customer(idpel),
        billing = billing(amount, penalty, total, adminBank, category, "UNPAID", period),
        fallbackId = idpel,
        viewPeriod = period
    )

    // -------------------------------------------------------------------------
    // 1) Vektor PRODUKSI wajib (spec §1/§14): EMAN SULAEMAN 527.655
    // -------------------------------------------------------------------------
    @Test
    fun `EMAN SULAEMAN 535110183619 = 521655 + 0 + 6000 = 527655`() {
        val dto = dtoFor(
            idpel = "535110183619", amount = 521_655L, penalty = 6_000L,
            total = 521_655L, adminBank = 0L // total_amount produksi (tanpa denda)
        )
        assertEquals(527_655L, dto.totalTagihan)
        assertEquals(527_655L, dto.invoice_total)
        assertEquals(521_655L, dto.bill_amount)   // RP TAG PLN
        assertEquals(0L, dto.admin_bank_amount)   // ADMIN BANK
        assertEquals(6_000L, dto.penalty_amount)  // DENDA dari backend
        assertEquals("202610", dto.bill_period)
        assertEquals("IRISAN", dto.category)
        assertEquals(false, dto.is_paid)
        assertNotEquals("nominal lama 521.655 tidak boleh muncul", 521_655L, dto.totalTagihan)
    }

    @Test
    fun `seluruh rincian IRISAN selalu rekonsiliasi RPTAG + ADMIN + DENDA = TOTAL`() {
        val kasus = listOf(
            Triple(521_655L, 0L, 6_000L),    // EMAN SULAEMAN (produksi)
            Triple(25_956L, 0L, 6_000L),     // baris IRISAN kecil (produksi)
            Triple(173_835L, 8_692L, 15_000L), // baris IRISAN dengan admin_bank (produksi 202609)
            Triple(100_000L, 5_000L, 6_000L) // sintetis (spec test 2)
        )
        for ((amount, admin, penalty) in kasus) {
            val dto = dtoFor(
                idpel = "535110183619", amount = amount, penalty = penalty,
                total = amount + admin // total_amount produksi = amount + admin_bank
                , adminBank = admin
            )
            assertEquals(
                "rekonsiliasi gagal untuk amount=$amount admin=$admin penalty=$penalty",
                dto.totalTagihan,
                dto.bill_amount + dto.admin_bank_amount + (dto.penalty_amount ?: 0L)
            )
        }
    }

    // -------------------------------------------------------------------------
    // 2) REGRESI: kategori lain tetap memakai total kanonik; admin_bank dibaca dari backend
    // -------------------------------------------------------------------------
    @Test
    fun `kategori lain tetap memakai total kanonik dan membawa admin_bank backend`() {
        val preventif = dtoFor(
            idpel = "535110000001", amount = 10_000L, penalty = 0L, total = 10_000L,
            category = "PREVENTIF"
        )
        assertEquals(10_000L, preventif.totalTagihan)
        assertEquals("PREVENTIF", preventif.category)
        assertEquals(0L, preventif.admin_bank_amount)

        // KOREKTIF produksi: total_amount 269.534 (= amount + admin_bank), denda 0.
        val korektif = dtoFor(
            idpel = "535110000002", amount = 255_095L, penalty = 0L, total = 269_534L,
            adminBank = 14_439L, category = "KOREKTIF"
        )
        assertEquals(269_534L, korektif.totalTagihan)
        // Admin BANK adalah komponen resmi (spec §3) dan dibaca apa adanya dari backend,
        // bukan dikarang Android; nilainya sudah termuat di total kanonik sehingga tidak
        // menambah total dua kali.
        assertEquals(14_439L, korektif.admin_bank_amount)
        assertEquals(269_534L, korektif.billingAmount.invoiceTotal)
    }

    // -------------------------------------------------------------------------
    // 3) Denda hanya dihitung SEKALI dan selalu berasal dari backend
    // -------------------------------------------------------------------------
    @Test
    fun `denda dibaca dari billings penalty dan tidak digandakan`() {
        val dto = dtoFor(idpel = "535110183619", amount = 521_655L, penalty = 6_000L, total = 521_655L)
        assertEquals(6_000L, dto.penalty_amount)
        assertEquals(527_655L, dto.totalTagihan)
        assertNotEquals("denda tidak boleh dihitung dua kali", 533_655L, dto.totalTagihan)
    }

    @Test
    fun `tanpa denda di backend total IRISAN = amount + admin saja`() {
        val dto = dtoFor(idpel = "535110000003", amount = 25_956L, penalty = 0L, total = 25_956L)
        assertEquals(25_956L, dto.totalTagihan)
        assertEquals(0L, dto.penalty_amount)
    }

    @Test
    fun `tanpa hardcode 5000 di kalkulator terpusat`() {
        assertEquals(10_000L, TagihanCalculator.calculateTotalTagihan(rptag = 10_000L, penalty = 0L))
        // IRISAN: admin hanya sebesar yang dikirim backend (0 → tetap 521.655 + denda).
        assertEquals(
            527_655L,
            TagihanCalculator.resolveBillingAmount("IRISAN", 521_655L, 0L, 6_000L, 521_655L).invoiceTotal
        )
    }

    // -------------------------------------------------------------------------
    // 4) Model customer-facing (DTO + Room) memakai rumus yang sama
    // -------------------------------------------------------------------------
    @Test
    fun `model kanonik memakai rumus tiga komponen untuk IRISAN`() {
        // Bahkan bila invoice_total (nilai kanonik lama) = 521.655, IRISAN tetap 527.655.
        val m = OperationalCustomerDto(
            server_id = "s", id_pelanggan = "535110183619", nama = "EMAN SULAEMAN",
            category = "IRISAN", bill_amount = 521_655L, admin_bank_amount = 0L,
            penalty_amount = 6_000L, invoice_total = 521_655L,
            bill_period = "202610", is_paid = false
        )
        assertEquals(527_655L, m.totalTagihan)
        assertEquals(521_655L, m.billingAmount.rptagPln)
        assertEquals(6_000L, m.billingAmount.penalty)
    }

    @Test
    fun `entity room memakai rumus yang sama dan tidak menyimpan nilai lama`() {
        val irisan = com.example.data.local.entity.CustomerEntity(
            id = "535110183619", name = "EMAN SULAEMAN", address = "", meterNumber = "",
            tariff = "R1", power = "900 VA", customerGroup = "", type = "Pasca Bayar",
            status = "Aktif", billerId = "53511.wildan", billerName = "",
            category = "Irisan", billAmount = 521_655L, penaltyAmount = 6_000L,
            invoiceTotal = 521_655L, adminBankAmount = 0L,
            billPeriod = "202610", dueDate = ""
        )
        assertEquals(527_655L, irisan.totalTagihan)

        // Kategori lain: total_amount kanonik dipertahankan apa adanya.
        val korektif = com.example.data.local.entity.CustomerEntity(
            id = "x", name = "K", address = "", meterNumber = "",
            tariff = "R1", power = "900 VA", customerGroup = "", type = "Pasca Bayar",
            status = "Aktif", billerId = "53511.wildan", billerName = "",
            category = "Korektif", billAmount = 8_499L, penaltyAmount = 3_000L,
            invoiceTotal = 11_499L, billPeriod = "202609", dueDate = ""
        )
        assertEquals(11_499L, korektif.totalTagihan)
    }

    // -------------------------------------------------------------------------
    // 5) SALDO dashboard tetap RPTAG (tidak tersentuh perbaikan IRISAN)
    // -------------------------------------------------------------------------
    @Test
    fun `saldo dashboard tetap memakai RPTAG bukan total tagihan`() {
        val saldoAwal = 1_000_000L
        val totalUnpaidRptag = 500_000L
        assertEquals(
            totalUnpaidRptag,
            BmaxRepository.runningOperationalBalance(saldoAwal, totalUnpaidRptag)
        )
    }

    @Test
    fun `KPI saldo tetap memakai kolom amount langsung`() {
        val row = SupabaseRepository.BillingKpiRowDto(
            category = "IRISAN", status = "UNPAID",
            amount = 521_655L, total_amount = 527_655L, penalty = 6_000L
        )
        // netAmount = kolom amount (RPTAG) — denda tidak pernah masuk saldo dashboard.
        assertEquals(521_655L, row.netAmount)
    }
}
