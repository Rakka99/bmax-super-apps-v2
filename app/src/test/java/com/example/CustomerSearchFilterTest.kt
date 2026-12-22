package com.example

import com.example.data.local.entity.CustomerEntity
import com.example.util.CustomerSearchFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak PENCARIAN PELANGGAN MULTI-FILTER (menu Info Pelanggan & Tagihan):
 * satu kotak pencarian menerima ID pelanggan, nama, alamat, no meter, kode RBM, gardu, tiang,
 * tarif/daya, dan wilker/biller. Token dipisah spasi/garis miring/koma dan digabung AND.
 *
 * Daftar medan di bawah juga yang dipakai query server (SupabaseRepository), sehingga apa yang
 * bisa ditemukan di klien tidak pernah berbeda dari yang dicari di database.
 *
 * Semua nilai di file ini DATA UJI, bukan data produksi. Tidak ada panggilan jaringan.
 */
class CustomerSearchFilterTest {

    private fun customer(
        id: String = "535110183402",
        name: String = "JUNAEDI",
        address: String = "KP CIBATU",
        meter: String = "00001433",
        rbm: String? = "RBM012",
        gardu: String? = "GDN-01",
        tiang: String? = "T04",
        tariff: String = "R1",
        power: String = "450 VA",
        biller: String = "PVSI - KBSyariah",
        category: String = "Preventif",
        status: String = "Aktif"
    ) = CustomerEntity(
        id = id,
        name = name,
        address = address,
        meterNumber = meter,
        tariff = tariff,
        power = power,
        customerGroup = "Rumah Tangga",
        type = "Pasca Bayar",
        status = status,
        billerId = "53511.wildan",
        billerName = biller,
        category = category,
        billAmount = 24_460L,
        billPeriod = "SEP26",
        dueDate = "20-09-2026",
        gardu = gardu,
        tiang = tiang,
        rbm = rbm
    )

    private fun matches(query: String, c: CustomerEntity = customer()) =
        CustomerSearchFilter.matches(c, query)

    // ---------------------------------------------------------------------------------
    // MEDAN YANG DIMINTA BILLER
    // ---------------------------------------------------------------------------------
    @Test
    fun `id pelanggan`() {
        assertTrue(matches("5351101834"))
        assertTrue(matches("535110183402"))
        assertFalse(matches("535110999999"))
    }

    @Test
    fun `nama pelanggan`() {
        assertTrue(matches("junaedi"))
        assertTrue(matches("JUNA"))
        assertFalse(matches("sutrisno"))
    }

    @Test
    fun `kode rbm`() {
        assertTrue(matches("RBM012"))
        assertTrue(matches("rbm012"))
        assertFalse(matches("RBM999"))
    }

    @Test
    fun `gardu dan tiang`() {
        assertTrue(matches("GDN-01"))
        assertTrue(matches("gdn"))
        assertTrue(matches("T04"))
        assertFalse(matches("T99"))
    }

    @Test
    fun `tarif daya diketik dengan atau tanpa pemisah`() {
        assertTrue("R1/450", matches("R1/450"))
        assertTrue("r1 450", matches("r1 450"))
        assertTrue("450", matches("450"))
        assertTrue("r1", matches("r1"))
        assertTrue("istilah daya lengkap", matches("450 VA"))
        assertFalse("900", matches("900"))
    }

    @Test
    fun `wilker biller`() {
        assertTrue(matches("KBSyariah"))
        assertTrue(matches("pvsi"))
        assertFalse(matches("KBSyariah2"))
    }

    @Test
    fun `alamat dan no meter`() {
        assertTrue(matches("cibatu"))
        assertTrue(matches("00001433"))
    }

    // ---------------------------------------------------------------------------------
    // GABUNGAN TOKEN & KATA KUNCI KOSONG
    // ---------------------------------------------------------------------------------
    @Test
    fun `beberapa token harus cocok semuanya`() {
        assertTrue(matches("junaedi rbm012"))
        assertTrue(matches("535110183402, r1/450"))
        assertFalse("token kedua tidak cocok", matches("junaedi rbm999"))
    }

    @Test
    fun `kata kunci kosong tidak menyaring`() {
        assertTrue(matches(""))
        assertTrue(matches("   "))
    }

    @Test
    fun `pelanggan tanpa gardu tiang rbm tetap aman`() {
        val tanpaTopologi = customer(rbm = null, gardu = null, tiang = null)
        assertFalse(CustomerSearchFilter.matches(tanpaTopologi, "GDN-01"))
        assertTrue(CustomerSearchFilter.matches(tanpaTopologi, "junaedi"))
    }

    // ---------------------------------------------------------------------------------
    // KONTRAK MEDAN SERVER (dipakai SupabaseRepository)
    // ---------------------------------------------------------------------------------
    @Test
    fun `kolom teks server memuat medan yang diminta`() {
        assertEquals(
            listOf("id_pelanggan", "nama", "alamat", "rbm_code", "tarif"),
            CustomerSearchFilter.SERVER_TEXT_COLUMNS
        )
        assertEquals("daya", CustomerSearchFilter.SERVER_NUMERIC_COLUMN)
        // Gardu/tiang tidak ada di tabel customers: dicari lewat kolom tabel topologi.
        assertEquals(listOf("gardu", "tiang"), CustomerSearchFilter.TOPOLOGY_TEXT_COLUMNS)
    }

    @Test
    fun `token dipisah spasi garis miring dan koma`() {
        assertEquals(listOf("r1", "450"), CustomerSearchFilter.tokens("R1/450"))
        assertEquals(listOf("nama", "rbm"), CustomerSearchFilter.tokens("Nama, RBM"))
        assertEquals(listOf("a", "b"), CustomerSearchFilter.tokens(" a   b "))
        assertTrue(CustomerSearchFilter.tokens("  ").isEmpty())
        // Duplikat dibuang supaya kondisi AND tidak diulang tanpa guna.
        assertEquals(listOf("rbm012"), CustomerSearchFilter.tokens("rbm012 RBM012"))
    }

    @Test
    fun `token numerik murni dikenali untuk kolom daya`() {
        assertEquals(450, CustomerSearchFilter.numericToken("450"))
        assertNull(CustomerSearchFilter.numericToken("R1"))
        assertNull(CustomerSearchFilter.numericToken("r1/450"))
    }
}
