package com.example

import com.example.data.repository.CustomerListSummary
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Ringkasan Info Pelanggan WAJIB memakai kontrak yang sama dengan dashboard:
 * Total tagihan = Lunas + Belum, sedangkan pelanggan tanpa tagihan dihitung terpisah
 * (belum ditagih) dan TIDAK boleh menambah angka Belum Lunas.
 */
class CustomerListSummaryTest {

    @Test
    fun `unpaid adalah selisih billing dan paid`() {
        val summary = CustomerListSummary(customerTotal = 1_291, billingTotal = 1_277, paid = 1_074)

        assertEquals(203, summary.unpaid)
        assertEquals(14, summary.unbilled)
    }

    @Test
    fun `pelanggan tanpa tagihan tidak masuk unpaid`() {
        // Kasus biller baru: 1.661 pelanggan master, 0 tagihan periode aktif.
        val summary = CustomerListSummary(customerTotal = 1_661, billingTotal = 0, paid = 0)

        assertEquals(0, summary.unpaid)
        assertEquals(1_661, summary.unbilled)
    }

    @Test
    fun `nilai negatif tidak pernah tampil`() {
        val summary = CustomerListSummary(customerTotal = 10, billingTotal = 5, paid = 9)

        assertEquals(0, summary.unpaid)
        assertEquals(5, summary.unbilled)
    }
}
