package com.example

import com.example.data.local.entity.CustomerEntity
import com.example.data.network.OperationalCustomerDto
import com.example.data.repository.SupabaseRepository
import com.example.util.TagihanCalculator
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Kontrak NOMINAL CANONICAL (periode 202609 terkunci/reconciled, selaras PLN Mobile):
 *
 *   RPTAG         = billings.amount            (dibaca langsung, bukan derivasi)
 *   ADMIN BANK    = billings.admin_bank
 *   PENALTY       = billings.penalty           (denda dari BACKEND, bukan hitungan Android)
 *
 *   IRISAN        : TOTAL BAYAR = RPTAG + ADMIN BANK + DENDA  (spec FINAL TAGIHAN IRISAN §1)
 *   NON-IRISAN    : TOTAL TAGIHAN = nilai kanonik billings.total_amount apa adanya
 *                   (perilaku lama dipertahankan — tidak berubah).
 *   Tidak ada penambahan admin Rp5.000 yang dikarang Android.
 *
 *   SALDO DASHBOARD = SUM(RPTAG) UNPAID saja — tanpa admin, tanpa denda.
 *
 * Kasus acceptance wajib (semua total = PLN Mobile):
 *   535110964641 AI SUDJANA           736.450 + 5.000  = 741.450
 *   535112374866 BRI KANTOR KAS POLRES 675.972 + 50.000 = 725.972
 *   535110964570 FIRMAN SANTOSA        655.316 + 5.000  = 660.316
 *   535112179455 SUYATNO               553.899 + 5.000  = 558.899
 *   535110978067 ISADINATA             475.885 + 5.000  = 480.885
 */
class TagihanCalculatorTest {

    // ------------------------------------------------------------------
    // 5 kasus acceptance dari spesifikasi
    // ------------------------------------------------------------------
    @Test
    fun `test1 AI SUDJANA 736450 + 5000 = 741450`() {
        assertEquals(
            741_450L,
            TagihanCalculator.calculateTotalTagihan(rptag = 736_450L, penalty = 5_000L)
        )
    }

    @Test
    fun `test2 BRI KANTOR KAS POLRES 675972 + 50000 = 725972`() {
        assertEquals(
            725_972L,
            TagihanCalculator.calculateTotalTagihan(rptag = 675_972L, penalty = 50_000L)
        )
    }

    @Test
    fun `test3 FIRMAN SANTOSA 655316 + 5000 = 660316`() {
        assertEquals(
            660_316L,
            TagihanCalculator.calculateTotalTagihan(rptag = 655_316L, penalty = 5_000L)
        )
    }

    @Test
    fun `test4 SUYATNO 553899 + 5000 = 558899`() {
        assertEquals(
            558_899L,
            TagihanCalculator.calculateTotalTagihan(rptag = 553_899L, penalty = 5_000L)
        )
    }

    @Test
    fun `test5 ISADINATA 475885 + 5000 = 480885`() {
        assertEquals(
            480_885L,
            TagihanCalculator.calculateTotalTagihan(rptag = 475_885L, penalty = 5_000L)
        )
    }

    // ------------------------------------------------------------------
    // Anti double-admin: provider canonical selalu menang, tidak pernah ditambah apa pun
    // ------------------------------------------------------------------
    @Test
    fun `provider canonical 741450 dipakai apa adanya - tidak jadi 746450`() {
        val total = TagihanCalculator.calculateTotalTagihan(
            rptag = 736_450L, penalty = 5_000L, providerTotal = 741_450L
        )
        assertEquals(741_450L, total) // BUKAN 746.450 (double admin)
    }

    @Test
    fun `provider canonical null berarti rptag + penalty saja`() {
        assertEquals(
            741_450L,
            TagihanCalculator.calculateTotalTagihan(rptag = 736_450L, penalty = 5_000L, providerTotal = null)
        )
        // TANPA denda: total = RPTAG saja (tidak ada +5000 otomatis).
        assertEquals(
            736_450L,
            TagihanCalculator.calculateTotalTagihan(rptag = 736_450L, penalty = 0L)
        )
    }

    @Test
    fun `admin_bank dijumlahkan tepat sekali untuk semua kategori`() {
        // IRISAN (spec §1/§5): TOTAL BAYAR = amount + admin_bank + penalty.
        val irisan = TagihanCalculator.resolveBillingAmount(
            category = "IRISAN", rptagPln = 736_450L, adminPln = 54_552L, penalty = 5_000L,
            canonicalTotal = 736_450L // total_amount diabaikan untuk IRISAN
        )
        assertEquals(796_002L, irisan.invoiceTotal) // 736.450 + 54.552 + 5.000

        // Non-IRISAN tanpa nilai kanonik: komponen resmi yang sama ikut dihitung
        // (PaymentScreen memang sudah memakai RPTAG + ADMIN + DENDA).
        val korektif = TagihanCalculator.resolveBillingAmount(
            category = "KOREKTIF", rptagPln = 736_450L, adminPln = 54_552L, penalty = 5_000L
        )
        assertEquals(796_002L, korektif.invoiceTotal)
        assertEquals(54_552L, korektif.adminPln)

        // Bila total kanonik SUDAH memuat admin+denda, nilai itu dipakai apa adanya
        // (tidak ditambah dua kali).
        val korektifKanonik = TagihanCalculator.resolveBillingAmount(
            category = "KOREKTIF", rptagPln = 736_450L, adminPln = 54_552L, penalty = 5_000L,
            canonicalTotal = 796_002L
        )
        assertEquals(796_002L, korektifKanonik.invoiceTotal)
    }

    @Test
    fun `nilai negatif tidak pernah menghasilkan total negatif`() {
        assertEquals(0L, TagihanCalculator.calculateTotalTagihan(rptag = 0L))
        assertEquals(0L, TagihanCalculator.calculateTotalTagihan(rptag = -5L, penalty = -5L))
    }

    // ------------------------------------------------------------------
    // Format Rupiah konsisten: "Rp 741.450" (spasi, titik ribuan, tanpa desimal)
    // ------------------------------------------------------------------
    @Test
    fun `format rupiah konsisten tanpa desimal`() {
        assertEquals("Rp 741.450", TagihanCalculator.formatRupiahTagihan(741_450L))
        assertEquals("Rp 725.972", TagihanCalculator.formatRupiahTagihan(725_972L))
        assertEquals("Rp 0", TagihanCalculator.formatRupiahTagihan(0L))
        assertEquals("Rp 1.000.000", TagihanCalculator.formatRupiahTagihan(1_000_000L))
        assertEquals("Rp 52.005", TagihanCalculator.formatRupiahTagihan(52_005L))
    }

    // ------------------------------------------------------------------
    // KPI/SALDO: RPTAG dibaca langsung dari kolom amount (bukan derivasi)
    // ------------------------------------------------------------------
    @Test
    fun `KPI netAmount = kolom amount langsung tanpa derivasi`() {
        val dto = SupabaseRepository.BillingKpiRowDto(
            amount = 736_450L, total_amount = 741_450L, penalty = 5_000L
        )
        assertEquals(736_450L, dto.netAmount)
    }

    // ------------------------------------------------------------------
    // Pemetaan satu sumber: DTO server -> entity cache -> totalTagihan
    // ------------------------------------------------------------------
    private fun customer(rptag: Long, denda: Long = 0L) = CustomerEntity(
        id = "535110964641", serverId = "srv", name = "AI SUDJANA", address = "Jl. Test",
        meterNumber = "01234567890", tariff = "R1", power = "900 VA", customerGroup = "",
        type = "Pasca Bayar", status = "Aktif", billerId = "53511.wildan", billerName = "Wildan",
        category = "KOREKTIF", billAmount = rptag, penaltyAmount = denda,
        billPeriod = "202609", dueDate = "-", isPaid = false
    )

    @Test
    fun `entity cache - totalTagihan = rptag + denda canonical`() {
        val c = customer(rptag = 736_450L, denda = 5_000L)
        assertEquals(741_450L, c.totalTagihan)
        // Saldo dashboard = RPTAG saja (tidak boleh ikut naik).
        assertEquals(736_450L, c.billAmount)
    }

    @Test
    fun `entity cache denda besar - total menghitung denda sekali`() {
        val c = customer(rptag = 675_972L, denda = 50_000L)
        assertEquals(725_972L, c.totalTagihan)
    }

    @Test
    fun `dto server - totalTagihan konsisten dengan entity cache`() {
        val dto = OperationalCustomerDto(
            server_id = "srv", id_pelanggan = "535110964641", nama = "AI SUDJANA",
            bill_amount = 736_450L, penalty_amount = 5_000L
        )
        assertEquals(741_450L, dto.totalTagihan)
        assertEquals(dto.totalTagihan, customer(736_450L, 5_000L).totalTagihan)
    }
}
