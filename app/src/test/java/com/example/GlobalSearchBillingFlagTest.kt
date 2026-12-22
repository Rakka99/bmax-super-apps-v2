package com.example

import com.example.data.network.OperationalCustomerDto
import com.example.data.repository.SupabaseRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pencarian global membaca `customer_search_mv`, yang membawa `bill_period` tagihan terakhir.
 * Hanya baris dengan periode AKTIF yang boleh dianggap punya tagihan. Periode kosong/lama
 * berarti belum ditagih dan TIDAK boleh dihitung sebagai "Belum Bayar".
 */
class GlobalSearchBillingFlagTest {

    private val repo = SupabaseRepository()

    private fun row(period: String?, meter: String? = "1453761000") = OperationalCustomerDto(
        server_id = "s",
        id_pelanggan = "535110966089",
        nama = "A RUKMANA",
        bill_period = period,
        no_meter = meter
    )

    @Test
    fun `periode aktif menandai punya tagihan`() {
        val result = repo.normalizeGlobalSearchBilling(listOf(row("202611")), "202611")
        assertTrue(result.single().has_billing)
    }

    @Test
    fun `periode kosong atau lama adalah belum ditagih bukan tunggakan`() {
        val result = repo.normalizeGlobalSearchBilling(
            listOf(row(null), row(""), row("202609"), row("202610")),
            "202611"
        )
        result.forEach { assertFalse(it.has_billing) }
    }

    @Test
    fun `periode aktif kosong tidak pernah menciptakan tagihan`() {
        val result = repo.normalizeGlobalSearchBilling(listOf(row("202611")), "")
        assertFalse(result.single().has_billing)
    }

    @Test
    fun `normalisasi tidak mengubah field lain`() {
        val result = repo.normalizeGlobalSearchBilling(listOf(row(null)), "202611").single()
        assertEquals("535110966089", result.id_pelanggan)
        assertEquals("A RUKMANA", result.nama)
        assertEquals("1453761000", result.no_meter)
    }

    @Test
    fun `DTO tanpa penanda tidak dianggap punya tagihan`() {
        assertFalse(row(null).has_billing)
    }
}
