package com.example

import com.example.data.local.entity.CustomerEntity
import com.example.data.network.OperationalCustomerDto
import com.example.data.repository.SupabaseRepository
import com.example.util.BillingAmount
import com.example.util.TagihanCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * VALIDASI OTOMATIS SPEK FINAL TAGIHAN IRISAN §13 — lima vektor wajib.
 *
 *   RPTAG PLN  = billings.amount
 *   ADMIN BANK = billings.admin_bank
 *   DENDA      = billings.penalty        (dibaca dari BACKEND — Android tidak mengarang denda)
 *   TOTAL      = amount + admin_bank + penalty
 *
 * Vektor produksi (diverifikasi langsung dari REST Supabase, 1 Okt 2026):
 *   EMAN SULAEMAN 535110183619 periode 202610 kategori IRISAN
 *   amount 521.655 + admin_bank 0 + penalty 6.000 = 527.655
 *   sedangkan `billings.total_amount` baris itu = 521.655 (TIDAK memuat denda) → tidak dipakai.
 */
class IrisanBillingAmountTest {

    // ------------------------------------------------------------------
    // TEST 1 — IRISAN tanpa admin (vektor produksi EMAN SULAEMAN)
    // ------------------------------------------------------------------
    @Test
    fun `test 1 IRISAN 521655 + 0 + 6000 = 527655`() {
        val amount = TagihanCalculator.resolveBillingAmount(
            category = "IRISAN",
            rptagPln = 521_655L,
            adminPln = 0L,
            penalty = 6_000L,
            // total_amount backend = 521.655 (belum memuat denda) — WAJIB diabaikan untuk IRISAN.
            canonicalTotal = 521_655L
        )

        assertEquals(521_655L, amount.rptagPln)
        assertEquals(0L, amount.adminPln)
        assertEquals(6_000L, amount.penalty)
        assertEquals(527_655L, amount.invoiceTotal)
        assertNotEquals("TIDAK boleh kembali ke 521.655", 521_655L, amount.invoiceTotal)
    }

    // ------------------------------------------------------------------
    // TEST 2 — IRISAN dengan admin bank
    // ------------------------------------------------------------------
    @Test
    fun `test 2 IRISAN 100000 + 5000 + 6000 = 111000`() {
        val amount = TagihanCalculator.resolveBillingAmount(
            category = "IRISAN",
            rptagPln = 100_000L,
            adminPln = 5_000L,
            penalty = 6_000L,
            canonicalTotal = 105_000L // total_amount = amount + admin (tanpa denda)
        )

        assertEquals(100_000L, amount.rptagPln)
        assertEquals(5_000L, amount.adminPln)
        assertEquals(6_000L, amount.penalty)
        assertEquals(111_000L, amount.invoiceTotal)
    }

    // ------------------------------------------------------------------
    // TEST 3 — kategori non-IRISAN: komponen tersimpan tidak pernah dibuang
    // ------------------------------------------------------------------
    @Test
    fun `test 3 kategori non-IRISAN memakai komponen billing yang tersimpan`() {
        // Baris produksi 202609 KOREKTIF: 255.095 + admin 14.439 = 269.534 (denda 0).
        val korektif = TagihanCalculator.resolveBillingAmount(
            category = "KOREKTIF", rptagPln = 255_095L, adminPln = 14_439L,
            penalty = 0L, canonicalTotal = 269_534L
        )
        assertEquals(269_534L, korektif.invoiceTotal)
        assertEquals("admin dari kolom billing (bukan karangan Android)", 14_439L, korektif.adminPln)

        // Baris produksi 202608 KOREKTIF: total_amount 547.452 = amount 516.464 + admin 30.988,
        // sedangkan denda 9.000 TERSIMPAN TERPISAH dan belum masuk total_amount.
        // Kontrak denda: total = RPTAG + ADMIN + DENDA = 556.452 (denda dihitung SEKALI).
        val korektifDenda = TagihanCalculator.resolveBillingAmount(
            category = "KOREKTIF", rptagPln = 516_464L, adminPln = 30_988L,
            penalty = 9_000L, canonicalTotal = 547_452L
        )
        assertEquals(556_452L, korektifDenda.invoiceTotal)
        assertEquals(9_000L, korektifDenda.penalty)

        // PREVENTIF tanpa baris kanonik: RPTAG + DENDA apa adanya.
        val preventif = TagihanCalculator.resolveBillingAmount(
            category = "PREVENTIF", rptagPln = 675_972L, adminPln = 0L,
            penalty = 50_000L, canonicalTotal = null
        )
        assertEquals(725_972L, preventif.invoiceTotal)
    }

    // ------------------------------------------------------------------
    // TEST 4 — null safety: seluruh komponen null → 0
    // ------------------------------------------------------------------
    @Test
    fun `test 4 semua komponen null menghasilkan nol`() {
        val kosong = TagihanCalculator.resolveBillingAmount(
            category = "IRISAN", rptagPln = null, adminPln = null, penalty = null, canonicalTotal = null
        )
        assertEquals(0L, kosong.invoiceTotal)
        assertEquals(0L, kosong.rptagPln + kosong.adminPln + kosong.penalty)
        // Nominal denda null = TIDAK TERSEDIA, bukan nol yang sah (spec §6).
        org.junit.Assert.assertFalse(kosong.penaltyKnown)

        // Tanpa kategori / kategori null juga aman.
        assertEquals(0L, TagihanCalculator.billingAmountOf(null, null, null).invoiceTotal)

        // Nilai negatif dari backend tidak pernah menghasilkan total negatif.
        assertEquals(
            0L,
            TagihanCalculator.resolveBillingAmount("IRISAN", -5L, -5L, -5L, null).invoiceTotal
        )

        // DTO & entity kosong tetap 0 (tanpa crash).
        val dto = OperationalCustomerDto(server_id = "s", id_pelanggan = "0", nama = "-", category = "IRISAN")
        assertEquals(0L, dto.totalTagihan)
    }

    // ------------------------------------------------------------------
    // TEST 5 — cache refresh: nilai lama (521.655) TIDAK boleh bertahan
    // ------------------------------------------------------------------
    @Test
    fun `test 5 setelah data denda terbaru masuk UI memakai 527655`() {
        // Cache Room sebelum denda terbaca: penalty 0, invoiceTotal lama 521.655.
        val lama = entity(penalty = 0L, invoiceTotal = 521_655L)
        assertEquals("sebelum refresh", 521_655L, lama.totalTagihan)

        // Refresh dari backend menulis kolom denda (billings.penalty = 6.000).
        val baru = lama.copy(penaltyAmount = 6_000L, invoiceTotal = 521_655L)
        assertEquals("setelah refresh", 527_655L, baru.totalTagihan)
        assertNotEquals("nominal lama tidak boleh dipertahankan", lama.totalTagihan, baru.totalTagihan)

        // Nilai kanonik lama (521.655) TIDAK boleh menahan total IRISAN.
        assertEquals(527_655L, baru.billingAmount.invoiceTotal)
    }

    // ------------------------------------------------------------------
    // Vektor produksi end-to-end (baris nyata → DTO → entity)
    // ------------------------------------------------------------------
    @Test
    fun `EMAN SULAEMAN lewat mapper produksi menghasilkan 527655`() {
        val repo = SupabaseRepository()
        val dto = repo.buildOperationalDto(
            customer = SupabaseRepository.ScopeCustomerRowDto(
                id = "674eaed1-e700-433c-b31b-3b9efad54acd", id_pelanggan = "535110183619",
                nama = "EMAN SULAEMAN", alamat = "", tarif = "R1", daya = 900,
                status = "ACTIVE", biller_id = "53511.wildan", rbm_code = "SAAKKGC"
            ),
            billing = SupabaseRepository.ScopeBillingRowDto(
                id = "d9ab5564", customer_id = "674eaed1", category = "IRISAN", status = "UNPAID",
                amount = 521_655L, total_amount = 521_655L, penalty = 6_000L, admin_bank = 0L,
                period = "202610", due_date = null, rbm_code = "SAAKKGC", biller_id = "53511.wildan"
            ),
            fallbackId = "535110183619",
            viewPeriod = "202610"
        )

        assertEquals(521_655L, dto.bill_amount)      // RP TAG PLN
        assertEquals(0L, dto.admin_bank_amount)      // ADMIN BANK
        assertEquals(6_000L, dto.penalty_amount)     // DENDA (dari billings.penalty)
        assertEquals(527_655L, dto.totalTagihan)     // TOTAL BAYAR
        assertEquals(527_655L, dto.invoice_total)
        assertEquals("202610", dto.bill_period)      // periode dari backend
        assertEquals("IRISAN", dto.category)
        assertEquals(false, dto.is_paid)
    }

    @Test
    fun `denda nol tetap valid dan total kategori IRISAN terverifikasi`() {
        // Denda 0 untuk IRISAN valid (tidak ada tunggakan) → total = amount + admin, bukan 0.
        val tanpaDenda = TagihanCalculator.resolveBillingAmount("IRISAN", 25_956L, 0L, 0L, 25_956L)
        assertEquals(25_956L, tanpaDenda.invoiceTotal)

        // Seluruh baris IRISAN periode 202610 di produksi ber-denda 6.000:
        // RPTAG 1.989.306 + 12 x 6.000 = 2.061.306 (nominal kategori = jumlah TOTAL BAYAR).
        val rptag = listOf(
            429_936L, 25_956L, 30_114L, 521_655L, 39_942L, 27_468L,
            192_496L, 26_712L, 23_511L, 17_848L, 60_356L, 593_312L
        ).sumOf {
            TagihanCalculator.resolveBillingAmount("IRISAN", it, 0L, 6_000L, it).invoiceTotal
        }
        assertEquals(2_061_306L, rptag)
    }

    private fun entity(penalty: Long, invoiceTotal: Long) = CustomerEntity(
        id = "535110183619", serverId = "srv", name = "EMAN SULAEMAN", address = "Jl. Test",
        meterNumber = "01234567890", tariff = "R1", power = "900 VA", customerGroup = "",
        type = "Pasca Bayar", status = "Aktif", billerId = "53511.wildan", billerName = "Wildan",
        category = "Irisan", billAmount = 521_655L, penaltyAmount = penalty,
        invoiceTotal = invoiceTotal, adminBankAmount = 0L,
        billPeriod = "202610", dueDate = "-", isPaid = false
    )
}
