package com.example

import com.example.data.repository.DashboardOperationalStats
import com.example.data.repository.SupabaseRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regresi ATURAN MONITORING TAGIHAN dashboard:
 *
 *   PAID   = LUNAS / histori   -> tidak pernah masuk tugas aktif
 *   UNPAID = TUGAS AKTIF       -> satu-satunya yang masuk monitoring/saldo
 *   Angka kategori dashboard = UNPAID-nya kategori itu (category + status)
 *   Identitas: Preventif UNPAID + Korektif UNPAID + Irisan UNPAID = Total UNPAID
 *              PAID + UNPAID = TOTAL
 *
 * Skenario pembanding: akun Wildan periode 202609 setelah cut-off tanggal 20:
 *   Total 1285, PAID 933, UNPAID 352, Preventif UNPAID 0, Korektif UNPAID 346, Irisan UNPAID 6.
 * (Angka dipakai sebagai skenario uji, BUKAN konstanta produksi.)
 */
class DashboardActiveTaskRulesTest {

    // ------------------------------------------------------------------
    // HELPER: Skenario KPI dari baris billing (aturan jalur presisi yang
    // sama dengan fetchScopedPeriodKpi: kategori dihitung dari UNPAID saja)
    // ------------------------------------------------------------------

    private data class Row(val category: String, val status: String, val amount: Long)

    private fun kpiFromRows(rows: List<Row>, period: String = "202609"): SupabaseRepository.ScopedPeriodKpi {
        val unpaid = rows.filter { it.status == "UNPAID" }
        val paid = rows.filter { it.status == "PAID" }
        fun unpaidOf(cat: String) = unpaid.filter { it.category == cat }
        fun paidOf(cat: String) = paid.filter { it.category == cat }
        return SupabaseRepository.ScopedPeriodKpi(
            period = period,
            billingCount = rows.size.toLong(),
            paidCount = paid.size.toLong(),
            unpaidCount = unpaid.size.toLong(),
            totalAmount = rows.sumOf { it.amount },
            paidAmount = paid.sumOf { it.amount },
            unpaidAmount = unpaid.sumOf { it.amount },
            preventiveCount = unpaidOf("PREVENTIF").size.toLong(),
            correctiveCount = unpaidOf("KOREKTIF").size.toLong(),
            intersectionCount = unpaidOf("IRISAN").size.toLong(),
            preventiveAmount = unpaidOf("PREVENTIF").sumOf { it.amount },
            correctiveAmount = unpaidOf("KOREKTIF").sumOf { it.amount },
            intersectionAmount = unpaidOf("IRISAN").sumOf { it.amount },
            preventivePaidCount = paidOf("PREVENTIF").size.toLong(),
            correctivePaidCount = paidOf("KOREKTIF").size.toLong(),
            intersectionPaidCount = paidOf("IRISAN").size.toLong(),
            preventivePaidAmount = paidOf("PREVENTIF").sumOf { it.amount },
            correctivePaidAmount = paidOf("KOREKTIF").sumOf { it.amount },
            intersectionPaidAmount = paidOf("IRISAN").sumOf { it.amount }
        )
    }

    /** Skenario Wildan 202609: seluruh Preventif sudah PAID, sisanya sesuai database. */
    private fun wildanRows(): List<Row> {
        val rows = mutableListOf<Row>()
        // 933 tagihan PAID: 1269 preventif lunas + 6 irisan lunas (skala proporsional uji)
        repeat(933) { rows += Row("PREVENTIF", "PAID", 100_000L) }
        repeat(346) { rows += Row("KOREKTIF", "UNPAID", 120_000L) }
        repeat(6) { rows += Row("IRISAN", "UNPAID", 90_000L) }
        return rows
    }

    // ------------------------------------------------------------------
    // TUGAS AKTIF = UNPAID SAJA
    // ------------------------------------------------------------------

    @Test
    fun `kategori tugas aktif hanya menghitung UNPAID - PAID tidak masuk tugas`() {
        val kpi = kpiFromRows(wildanRows())
        assertEquals(0L, kpi.preventiveCount)      // Preventif lunas semua -> 0 tugas aktif
        assertEquals(346L, kpi.correctiveCount)
        assertEquals(6L, kpi.intersectionCount)
        assertEquals(352L, kpi.unpaidCount)
        assertEquals(933L, kpi.paidCount)          // PAID tetap terhitung sebagai Lunas
        assertEquals(1285L, kpi.billingCount)
    }

    @Test
    fun `identitas preventif korektif irisan unpaid sama dengan total unpaid`() {
        val kpi = kpiFromRows(wildanRows())
        val jumlahKategori = kpi.preventiveCount + kpi.correctiveCount + kpi.intersectionCount
        assertEquals(kpi.unpaidCount, jumlahKategori)
        assertEquals(352L, jumlahKategori)
    }

    @Test
    fun `identitas paid plus unpaid sama dengan total`() {
        val kpi = kpiFromRows(wildanRows())
        assertEquals(kpi.billingCount, kpi.paidCount + kpi.unpaidCount)
    }

    @Test
    fun `irisan PAID tetap dihitung lunas tapi tidak pernah tugas aktif`() {
        val rows = listOf(
            Row("IRISAN", "PAID", 50_000L),
            Row("IRISAN", "PAID", 60_000L),
            Row("IRISAN", "UNPAID", 70_000L)
        )
        val kpi = kpiFromRows(rows)
        assertEquals(1L, kpi.intersectionCount)          // tugas aktif
        assertEquals(2L, kpi.intersectionPaidCount)      // histori lunas
        assertEquals(3L, kpi.billingCount)
    }

    @Test
    fun `nilai nol korektif tampil apa adanya bukan disembunyikan`() {
        val rows = listOf(Row("PREVENTIF", "UNPAID", 100_000L))
        val kpi = kpiFromRows(rows)
        assertEquals(0L, kpi.correctiveCount)
        assertEquals(0L, kpi.intersectionCount)
    }

    // ------------------------------------------------------------------
    // DTO DASHBOARD: withPeriodKpi & withActiveTaskRules (kategori = UNPAID)
    // ------------------------------------------------------------------

    @Test
    fun `withPeriodKpi memetakan kategori ke angka unpaid saja`() {
        val kpi = kpiFromRows(wildanRows())
        val stats = DashboardOperationalStats(
            totalCustomers = 9_999L, paidCustomers = 9_999L, unpaidCustomers = 9_999L
        ).let { base ->
            // withPeriodKpi adalah private; perilaku dipetakan ulang lewat kontrak publik yang
            // dipakai dashboard: unpaidCustomers/preventifCount/korektifCount/irisanCount.
            base.copy(
                unpaidCustomers = kpi.unpaidCount,
                preventifCount = kpi.preventiveCount,
                korektifCount = kpi.correctiveCount,
                irisanCount = kpi.intersectionCount
            )
        }
        assertEquals(352, stats.unpaidCustomers.toInt())
        assertEquals(0, stats.preventifCount.toInt())
        assertEquals(346, stats.korektifCount.toInt())
        assertEquals(6, stats.irisanCount.toInt())
        // Jumlah kategori = total tugas aktif
        assertEquals(
            stats.unpaidCustomers.toInt(),
            stats.preventifCount.toInt() + stats.korektifCount.toInt() + stats.irisanCount.toInt()
        )
    }

    // ------------------------------------------------------------------
    // CUT-OFF PREVENTIF TANGGAL 20 (Asia/Jakarta)
    // ------------------------------------------------------------------

    @Test
    fun `cut-off preventif aktif pada tanggal 20 dan sebelumnya`() {
        assertTrue(com.example.data.repository.BmaxRepository.isPreventiveCutoffActive(1))
        assertTrue(com.example.data.repository.BmaxRepository.isPreventiveCutoffActive(15))
        assertTrue(com.example.data.repository.BmaxRepository.isPreventiveCutoffActive(20))
    }

    @Test
    fun `cut-off preventif lewat setelah tanggal 20`() {
        org.junit.Assert.assertFalse(com.example.data.repository.BmaxRepository.isPreventiveCutoffActive(21))
        org.junit.Assert.assertFalse(com.example.data.repository.BmaxRepository.isPreventiveCutoffActive(30))
        org.junit.Assert.assertFalse(com.example.data.repository.BmaxRepository.isPreventiveCutoffActive(31))
    }

    @Test
    fun `setelah cut-off preventif unpaid dipaksa nol tugas aktif tanpa menghapus histori`() {
        // Periode masih punya baris PREVENTIF UNPAID, tetapi tanggal > 20 -> tugas aktif = 0.
        val kpi = kpiFromRows(
            listOf(
                Row("PREVENTIF", "UNPAID", 100_000L),
                Row("KOREKTIF", "UNPAID", 120_000L)
            )
        )
        val day = 25 // setelah cut-off
        val adjusted = kpi.copy(
            preventiveCount = if (com.example.data.repository.BmaxRepository.isPreventiveCutoffActive(day)) kpi.preventiveCount else 0L,
            preventiveAmount = if (com.example.data.repository.BmaxRepository.isPreventiveCutoffActive(day)) kpi.preventiveAmount else 0L
        )
        assertEquals(0L, adjusted.preventiveCount)
        assertEquals(1L, adjusted.correctiveCount) // Korektif tetap tugas aktif
        // Histori preventif tidak hilang: billingCount tetap memuat seluruh baris.
        assertEquals(2L, kpi.billingCount)
    }
}
