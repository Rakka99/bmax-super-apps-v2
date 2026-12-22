package com.example

import com.example.data.repository.SupabaseRepository
import com.example.util.TagihanCalculator
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Kontrak nominal SEMUA kategori selaras PLN Mobile:
 *   TOTAL TAGIHAN customer-facing = nilai KANONIK database (billings.total_amount /
 *   invoice_billing_display.invoice_total) — bukan hasil hitung ulang Android.
 *
 * Regresi yang dibuktikan di sini:
 * 1) Bila kolom `penalty` belum ter-backfill (0) tetapi `total_amount` sudah memuat denda,
 *    denda TAMPIL dihitung = total − RPTAG sehingga RPTAG + DENDA = TOTAL (kasus nyata:
 *    BRI KANTOR KAS POLRES harus 725.972, ISADINATA harus 480.885 — bukan RPTAG polos).
 * 2) Kategori dengan penalty yang sudah benar TIDAK berubah (AI SUDJANA 741.450 dst.).
 * 3) Mapping baris KPI untuk header "Total Rp" memakai named arguments — total_amount
 *    tidak lagi jatuh ke slot `amount` (bug "Total Rp 0" saat pencarian).
 */
class CanonicalTotalAllCategoriesTest {

    private fun customer(idpel: String) = SupabaseRepository.ScopeCustomerRowDto(
        id = "uuid-$idpel", id_pelanggan = idpel, nama = "PELANGGAN", alamat = "",
        tarif = "R1", daya = 900, status = "ACTIVE",
        biller_id = "53511.wildan", rbm_code = "SAAKKGE"
    )

    private fun billing(
        amount: Long, penalty: Long, total: Long,
        category: String = "KOREKTIF", status: String = "PAID"
    ) = SupabaseRepository.ScopeBillingRowDto(
        id = "bill", customer_id = "uuid", category = category, status = status,
        amount = amount, total_amount = total, penalty = penalty, period = "202609",
        due_date = "2026-09-20", rbm_code = "SAAKKGE", biller_id = "53511.wildan"
    )

    private fun dtoFor(amount: Long, penalty: Long, total: Long, category: String) =
        SupabaseRepository().buildOperationalDto(
            customer = customer("x"), billing = billing(amount, penalty, total, category),
            fallbackId = "x", viewPeriod = "202609"
        )

    // --- Regresi #1: denda hilang pada baris LUNAS dengan penalty=0 tapi total_amount lengkap ---
    @Test
    fun `denda dipulihkan dari total kanonik saat penalty belum terisi - BRI`() {
        // Data server: RPTAG 675.972, penalty 0 (belum backfill), total_amount 725.972 (kanonik).
        val dto = dtoFor(amount = 675_972L, penalty = 0L, total = 725_972L, category = "KOREKTIF")
        assertEquals(725_972L, dto.totalTagihan)
        assertEquals(50_000L, dto.penalty_amount) // denda tampil = total - RPTAG
        assertEquals(675_972L, dto.bill_amount)
        assertEquals(725_972L, dto.bill_amount + (dto.penalty_amount ?: 0L)) // rekonsiliasi rincian
        assertEquals(725_972L, dto.invoice_total) // kanonik tersimpan juga di cache Room
    }

    @Test
    fun `denda dipulihkan dari total kanonik saat penalty belum terisi - ISADINATA`() {
        val dto = dtoFor(amount = 475_885L, penalty = 0L, total = 480_885L, category = "PREVENTIF")
        assertEquals(480_885L, dto.totalTagihan)
        assertEquals(5_000L, dto.penalty_amount)
    }

    // --- Regresi #2: baris yang sudah benar tidak boleh berubah ---
    @Test
    fun `baris dengan penalty terisi tetap dipakai apa adanya`() {
        val dto = dtoFor(amount = 736_450L, penalty = 5_000L, total = 741_450L, category = "PREVENTIF")
        assertEquals(741_450L, dto.totalTagihan)
        assertEquals(5_000L, dto.penalty_amount)
    }

    @Test
    fun `total kanonik lebih kecil dari rptag tidak memicu denda negatif`() {
        // Data tak lazim (total < RPTAG): fallback ke penalty asli, tidak ada denda minus.
        val dto = dtoFor(amount = 700_000L, penalty = 0L, total = 600_000L, category = "KOREKTIF")
        assertEquals(0L, dto.penalty_amount)
        assertEquals(700_000L, dto.totalTagihan)
    }

    @Test
    fun `total_amount nol memakai fallback rptag + penalty seperti semula`() {
        val dto = dtoFor(amount = 655_316L, penalty = 5_000L, total = 0L, category = "PREVENTIF")
        assertEquals(660_316L, dto.totalTagihan)
        assertEquals(5_000L, dto.penalty_amount)
    }

    // --- Regresi #3: mapping named-arguments baris KPI ---
    @Test
    fun `mapping BillingKpiRowDto menjaga amount dan total_amount di slot masing-masing`() {
        val row = SupabaseRepository.ScopeBillingRowDto(
            id = "b", customer_id = "c", category = "IRISAN", status = "UNPAID",
            amount = 19_767L, total_amount = 22_767L, penalty = 3_000L,
            period = "202609", due_date = "-", rbm_code = "SAAKKGA", biller_id = "53511.wildan"
        )
        val kpi = SupabaseRepository.BillingKpiRowDto.from(row)
        assertEquals(19_767L, kpi.amount)
        assertEquals(22_767L, kpi.total_amount)
        assertEquals(3_000L, kpi.penalty)
    }

    // --- Kalkulator tetap: provider total menang bila tersedia ---
    @Test
    fun `kalkulator memakai provider total kanonik bila tersedia`() {
        assertEquals(
            725_972L,
            TagihanCalculator.calculateTotalTagihan(rptag = 675_972L, penalty = 0L, providerTotal = 725_972L)
        )
    }
}
