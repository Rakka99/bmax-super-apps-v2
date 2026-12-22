package com.example

import com.example.data.local.entity.CustomerEntity
import com.example.util.OperationalListOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * Kontrak urutan daftar operasional (fix 2026-10-27):
 *  1. Daftar Indeks pelanggan di grup/RBM lalu nama; RBM kosong selalu paling belakang.
 *  2. Filter langkah PDIL menampilkan baris urut dari langkah pertama sampai akhir.
 *  3. Pencarian memprioritaskan data milik biller yang login sebelum data biller lain.
 *  4. ID pelanggan berlangkah dikirim ke database menurut NILAI langkah, bukan UUID.
 */
class OperationalListOrderTest {

    private fun mk(
        id: String,
        name: String,
        rbm: String? = null,
        billerId: String = "",
        serverId: String? = id
    ): CustomerEntity = CustomerEntity(
        id = id,
        serverId = serverId,
        name = name,
        address = "Jl. Percobaan",
        meterNumber = "000$id",
        tariff = "R1",
        power = "900 VA",
        customerGroup = "",
        type = "Pasca Bayar",
        status = "Aktif",
        billerId = billerId,
        billerName = "",
        category = "Preventif",
        billAmount = 100_000L,
        billPeriod = "",
        dueDate = "",
        rbm = rbm
    )

    // ---------------------------------------------------------------- 1. GRUP RBM

    @Test
    fun `urutan default mengelompokkan pelanggan per kode RBM lalu nama`() {
        val rows = listOf(
            mk("001", "Wawan", rbm = "C"),
            mk("002", "Ade", rbm = "E"),
            mk("003", "Berta", rbm = "C"),
            mk("004", "Zaki", rbm = null),
            mk("005", "Nia", rbm = "A")
        )
        val result = rows.sortedWith(OperationalListOrder.byRbmThenName())
        assertEquals(
            listOf("Nia", "Berta", "Wawan", "Ade", "Zaki"),
            result.map { it.name }
        )
    }

    @Test
    fun `rbm dengan tanda baca dan huruf besar urutannya sama`() {
        val rows = listOf(mk("1", "X", rbm = "SAAKKGA"), mk("2", "Y", rbm = "saakkga "))
        assertEquals(
            listOf("X", "Y"),
            rows.sortedWith(OperationalListOrder.byRbmThenName()).map { it.name }
        )
    }

    // ---------------------------------------------------------------- 2. LANGKAH PDIL

    @Test
    fun `filter langkah mengurutkan dari langkah pertama sampai akhir (bukan urutan UUID)`() {
        val steps = mapOf(
            "srv-c" to 3,   // UUID "srv-c" urut alfabet sebelum srv-a → HARUS tetap setelah langkah 2
            "srv-a" to 2,
            "srv-b" to 1,
            "srv-d" to 9
        )
        val rows = listOf(
            mk("c", "Candra", serverId = "srv-c"),
            mk("a", "Ade", serverId = "srv-a"),
            mk("b", "Banon", serverId = "srv-b"),
            mk("d", "Dewi", serverId = "srv-d"),
            mk("e", "Eka", serverId = null) // tanpa langkah: paling belakang
        )
        val result = rows.sortedWith(OperationalListOrder.byLangkahThenName(steps))
        assertEquals(
            listOf("Banon", "Ade", "Candra", "Dewi", "Eka"),
            result.map { it.name }
        )
    }

    @Test
    fun `id pelanggan berlangkah terurut menurut nilai langkah untuk dikirim ke database`() {
        val steps = mapOf("zzz" to 2, "aaa" to 1, "mmm" to 10)
        assertEquals(listOf("aaa", "zzz", "mmm"), OperationalListOrder.orderedLangkahCustomerIds(steps))
    }

    // ---------------------------------------------------------------- 3. PRIORITAS MILIK SENDIRI

    @Test
    fun `hasil pencarian global menampilkan biller sendiri lebih dulu`() {
        val rows = listOf(
            mk("1", "Ana", billerId = "53511.wildan"),
            mk("2", "Bram", billerId = "SAKOTAG"),
            mk("3", "Cek", billerId = "53511.wildan")
        )
        val result = rows.sortedWith(OperationalListOrder.bySearchOrder("53511.wildan"))
        assertEquals("Bram", result[2].name)
        assertTrue(
            "Dua baris milik sendiri harus di atas data biller lain",
            result.take(2).all { OperationalListOrder.isOwnRow(it, "53511.wildan") }
        )
    }

    @Test
    fun `tanpa id biller sendiri tidak ada prioritas khusus - semua grup rbm`() {
        val rows = listOf(mk("1", "Ana", "A"), mk("2", "Bex", "B"))
        assertEquals(
            listOf("Ana", "Bex"),
            rows.sortedWith(OperationalListOrder.byRbmThenName()).map { it.name }
        )
        assertFalse(OperationalListOrder.isOwnRow(rows[0], null))
    }

    // ------------------------------------------------ 4. HELPER DAFTAR (ANTI-ANR)

    @Test
    fun `helper daftar menghasilkan urutan yang sama dengan comparator`() {
        val rows = listOf(
            mk("001", "Wawan", rbm = "C", billerId = "own"),
            mk("002", "Ade", rbm = "E", billerId = "other"),
            mk("003", "Berta", rbm = "C", billerId = "own"),
            mk("004", "Zaki", rbm = null, billerId = "other"),
            mk("005", "Nia", rbm = "A", billerId = "own")
        )
        val steps = mapOf("001" to 3, "002" to 1, "003" to 2)

        assertEquals(
            rows.sortedWith(OperationalListOrder.byRbmThenName()).map { it.id },
            OperationalListOrder.sortedByRbmThenName(rows).map { it.id }
        )
        assertEquals(
            rows.sortedWith(OperationalListOrder.bySearchOrder("own")).map { it.id },
            OperationalListOrder.sortedBySearchOrder(rows, "own").map { it.id }
        )
        assertEquals(
            rows.sortedWith(OperationalListOrder.byLangkahThenName(steps)).map { it.id },
            OperationalListOrder.sortedByLangkahThenName(rows, steps).map { it.id }
        )
    }
}
