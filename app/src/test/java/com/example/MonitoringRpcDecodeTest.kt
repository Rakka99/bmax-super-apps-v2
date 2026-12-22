package com.example

import com.example.data.network.BillingDailyTrendDto
import com.example.data.network.BillingMonitoringSummaryDto
import com.example.data.repository.DashboardStats
import com.example.ui.screens.report.deriveSummaryFromTrend
import com.example.ui.screens.report.withCategoryCustomerCounts
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bukti dua root cause halaman Monitoring "Data Kosong / OFFLINE":
 *
 * 1. RPC get_operational_dashboard_stats mengembalikan kolom numeric sebagai desimal
 *    (15129443838.00). Sebelum perbaikan, DashboardStats memakai Long biasa sehingga decoding
 *    GAGAL dan seluruh fallback KPI dibuang tanpa pesan.
 * 2. Ringkasan KPI harus bisa diturunkan dari tren harian (agregat server-side yang tersedia),
 *    dengan angka yang benar dan tanpa memperbudak fungsi yang sedang rusak di server.
 *
 * Payload JSON di bawah adalah bentuk respons produksi yang sebenarnya.
 */
class MonitoringRpcDecodeTest {

    // Json konservatif: ignoreUnknownKeys aktif, isLenient TIDAK aktif -> skenario terburuk,
    // persis seperti decoder yang gagal sebelumnya.
    private val json = Json { ignoreUnknownKeys = true }

    private val operationalPayload = """
        [{"total_customers":145758,"paid_customers":8307,"unpaid_customers":137326,
          "total_amount":15129443838.00,"paid_amount":817223223.00,"unpaid_amount":14312220615.00,
          "collection_rate":5.40,"preventif_count":144677,"preventif_amount":15001827444.00,
          "preventif_paid":812126020.00,"korektif_count":0,"korektif_amount":0,"korektif_paid":0,
          "irisan_count":956,"irisan_amount":127616394.00,"irisan_paid":5097203.00,
          "visit_count":0,"pdil_count":0,"pending_pdil_count":0}]
    """.trimIndent()

    @Test
    fun `operational stats dengan nilai desimal tetap terdecode`() {
        val stats = json.decodeFromString<List<DashboardStats>>(operationalPayload).first()

        assertEquals(15129443838L, stats.total_amount)
        assertEquals(817223223L, stats.paid_amount)
        assertEquals(14312220615L, stats.unpaid_amount)
        assertEquals(15001827444L, stats.preventif_amount)
        assertEquals(127616394L, stats.irisan_amount)
        assertEquals(144677L, stats.preventif_count)
        assertEquals(0L, stats.korektif_count)
        assertEquals(956L, stats.irisan_count)
    }

    @Test
    fun `nilai bilangan bulat dan string juga diterima`() {
        val mixed = """[{"total_amount":145633,"preventif_count":"144677","irisan_count":956}]"""
        val stats = json.decodeFromString<List<DashboardStats>>(mixed).first()

        assertEquals(145633L, stats.total_amount)
        assertEquals(144677L, stats.preventif_count)
        assertEquals(956L, stats.irisan_count)
    }

    @Test
    fun `field tambahan dari server tidak menggagalkan decoding`() {
        val extra = """[{"total_amount":100,"kolom_baru_masa_depan":12345}]"""
        assertEquals(100L, json.decodeFromString<List<DashboardStats>>(extra).first().total_amount)
    }
}

/**
 * Ringkasan KPI diturunkan dari tren harian: 6 baris tanggal yang merupakan data produksi
 * periode 202609 (biller Wildan). Penjumlahan per tanggal tidak menghitung ganda karena
 * setiap baris billing hanya memiliki satu tanggal.
 */
class MonitoringDerivedSummaryTest {

    private fun row(
        date: String,
        customers: Long,
        total: Double,
        paid: Double,
        unpaid: Double,
        preventive: Double,
        corrective: Double,
        intersection: Double
    ) = BillingDailyTrendDto(
        dateVal = date,
        totalAmount = total,
        customerCount = customers,
        paidAmount = paid,
        unpaidAmount = unpaid,
        preventiveAmount = preventive,
        correctiveAmount = corrective,
        intersectionAmount = intersection
    )

    private val monthRows = listOf(
        row("2026-09-07", 123198, 12747452888.0, 0.0, 12747452888.0, 12631713173.0, 0.0, 115739715.0),
        row("2026-09-10", 3, 144742.0, 0.0, 144742.0, 144742.0, 0.0, 0.0),
        row("2026-09-11", 4217, 447747998.0, 0.0, 447747998.0, 445788740.0, 0.0, 1959258.0),
        row("2026-09-12", 1268, 135052636.0, 0.0, 135052636.0, 134520897.0, 0.0, 531739.0),
        row("2026-09-16", 6403, 637815470.0, 277285499.0, 360529971.0, 635352767.0, 0.0, 2462703.0),
        row("2026-09-17", 10544, 1161257660.0, 540408424.0, 620849236.0, 1154334681.0, 0.0, 6922979.0)
    )

    private val retained = BillingMonitoringSummaryDto(
        currentPreventiveCustomers = 144677,
        currentCorrectiveCustomers = 0,
        currentIntersectionCustomers = 956
    )

    @Test
    fun `total dan jumlah pelanggan sesuai database`() {
        val s = deriveSummaryFromTrend(monthRows, emptyList(), retained)

        assertEquals(145633L, s.currentCustomers)
        assertEquals(15129471394.0, s.currentTotal, 0.001)
        assertEquals(817693923.0, s.currentPaid, 0.001)
        assertEquals(14311777471.0, s.currentUnpaid, 0.001)
    }

    @Test
    fun `nominal per kategori konsisten dengan total`() {
        val s = deriveSummaryFromTrend(monthRows, emptyList(), retained)

        assertEquals(15001855000.0, s.currentPreventive, 0.001)
        assertEquals(0.0, s.currentCorrective, 0.001)
        assertEquals(127616394.0, s.currentIntersection, 0.001)
        assertEquals(
            s.currentTotal,
            s.currentPreventive + s.currentCorrective + s.currentIntersection,
            0.001
        )
    }

    @Test
    fun `paid plus unpaid sama dengan total`() {
        val s = deriveSummaryFromTrend(monthRows, emptyList(), retained)
        assertEquals(s.currentTotal, s.currentPaid + s.currentUnpaid, 0.001)
    }

    @Test
    fun `jumlah pelanggan per kategori tidak di-nol-kan saat tidak tersedia di tren`() {
        val s = deriveSummaryFromTrend(monthRows, emptyList(), retained)

        assertEquals(144677L, s.currentPreventiveCustomers)
        assertEquals(956L, s.currentIntersectionCustomers)
    }

    @Test
    fun `periode sebelumnya yang kosong menghasilkan nol nyata bukan error`() {
        val s = deriveSummaryFromTrend(monthRows, emptyList(), retained)

        assertEquals(0.0, s.previousTotal, 0.001)
        assertEquals(0.0, s.percentage, 0.001)
    }

    @Test
    fun `perbandingan periode sebelumnya dihitung saat data tersedia`() {
        val previous = listOf(
            row("2026-08-07", 100000, 10000000000.0, 0.0, 10000000000.0, 9900000000.0, 0.0, 100000000.0)
        )
        val s = deriveSummaryFromTrend(monthRows, previous, retained)

        assertEquals(10000000000.0, s.previousTotal, 0.001)
        assertEquals(5129471394.0, s.difference, 0.001)
        assertEquals(51.29, s.percentage, 0.01)
        assertTrue(s.customerPercentage > 0)
    }

    @Test
    fun `rentang kosong menghasilkan nol nyata`() {
        val s = deriveSummaryFromTrend(emptyList(), emptyList(), retained)

        assertEquals(0L, s.currentCustomers)
        assertEquals(0.0, s.currentTotal, 0.001)
    }

    @Test
    fun `rentang kosong tidak meminjam jumlah pelanggan periode lain`() {
        val empty = deriveSummaryFromTrend(emptyList(), emptyList(), retained)
        val completed = empty.withCategoryCustomerCounts(
            DashboardStats(preventif_count = 144677, korektif_count = 0, irisan_count = 956)
        )

        assertEquals(0L, completed.currentPreventiveCustomers)
        assertEquals(0L, completed.currentIntersectionCustomers)
        assertEquals(0.0, completed.currentPreventive, 0.001)
    }

    @Test
    fun `jumlah pelanggan kategori dilengkapi dari agregat operasional`() {
        val derived = deriveSummaryFromTrend(monthRows, emptyList(), retained)
        val completed = derived.withCategoryCustomerCounts(
            DashboardStats(preventif_count = 144677, korektif_count = 0, irisan_count = 956)
        )

        assertEquals(144677L, completed.currentPreventiveCustomers)
        assertEquals(956L, completed.currentIntersectionCustomers)
        // Kategori boleh bernilai nol di database dan tetap ditampilkan nol.
        assertEquals(0L, completed.currentCorrectiveCustomers)
        assertEquals(
            completed.currentCustomers,
            completed.currentPreventiveCustomers +
                completed.currentCorrectiveCustomers +
                completed.currentIntersectionCustomers
        )
    }

    @Test
    fun `agregat operasional gagal mempertahankan nilai valid terakhir`() {
        val derived = deriveSummaryFromTrend(monthRows, emptyList(), retained)
        val completed = derived.withCategoryCustomerCounts(opStats = null)

        assertEquals(144677L, completed.currentPreventiveCustomers)
        assertEquals(956L, completed.currentIntersectionCustomers)
    }
}
