package com.example

import com.example.data.repository.SupabaseRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * VALIDASI CAKUPAN GARDU/TIANG (database produksi, READ-ONLY).
 *
 * Pertanyaan yang dijawab laporan audit ini:
 *   "Berapa IDPEL yang MEMANG KOSONG datanya di sumber topologi, versus yang GAGAL TERBACA
 *    (idpel tidak ditemukan di tabel topologi mana pun)?"
 *
 * Klasifikasi per kolom (gardu / tiang), mengikuti prioritas sumber aplikasi
 * (staging_v2 → staging → pdil_customer_master), join ber-kunci idpel:
 *  - MAPPED   : nilai ditemukan → aplikasi wajib menampilkannya.
 *  - EMPTY    : idpel ADA di tabel topologi tetapi kolomnya kosong → data memang tidak ada;
 *               tampilan "-" adalah perilaku yang BENAR.
 *  - NO_ROW   : idpel TIDAK ADA di satu pun sumber → indikasi mapping/join gagal;
 *               tampilan "-" pada kasus ini adalah gejala bug, bukan data kosong.
 *
 * Populasi audit ditentukan RLS dari sesi yang dipakai:
 *  - sesi biller  → seluruh pelanggan milik biller tersebut (±1.285 baris);
 *  - sesi luas    → seluruh pelanggan aktif database (±145 ribu baris).
 * Ambang paritas terhadap statistik database referensi hanya diterapkan pada populasi penuh;
 * pada scope biller cukup sanity-check yang longgar karena karakter kosong bisa berbeda
 * per wilayah.
 */
class GarduTiangCoverageAuditTest {

    private val token: String? = (
        System.getProperty("bmax.test.bearer")?.takeIf { it.isNotBlank() }
            ?: System.getenv("BMAX_TEST_BEARER_TOKEN")?.takeIf { it.isNotBlank() }
        )

    private fun coverage(): SupabaseRepository.GarduTiangCoverageAudit = runBlocking {
        SupabaseRepository().runGarduTiangCoverageAudit(token)
    }

    @Test
    fun `cakupan gardu tiang seluruh pelanggan terbaca dan terklasifikasi`() {
        assumeTrue("token sesi tidak tersedia — audit cakupan dilewati", token != null)
        val c = coverage()
        assertTrue("audit gagal: ${c.error}", c.success)
        val total = c.totalActiveCustomers
        assertTrue("populasi audit tidak masuk akal: $total", total > 0)
        val fullBase = total > 100_000L
        if (fullBase) {
            assertTrue("populasi penuh harus menarik lebih dari satu halaman", c.pagesFetched > 100)
        }

        // Klasifikasi harus saling melengkapi: mapped + empty + no_row == total (populasi apa pun).
        assertEquals(
            "klasifikasi gardu tidak melengkapi total",
            total, c.garduMapped + c.garduEmptyInSource + c.garduNoRowAnywhere
        )
        assertEquals(
            "klasifikasi tiang tidak melengkapi total",
            total, c.tiangMapped + c.tiangEmptyInSource + c.tiangNoRowAnywhere
        )

        // Nilai yang ter-mapping harus benar-benar beragam (bukan satu nilai global tertumpuk).
        val distinctFloor = if (fullBase) 100L else 10L
        assertTrue("gardu ter-mapping harus bervariasi (${c.distinctGardu})", c.distinctGardu > distinctFloor)
        assertTrue("tiang ter-mapping harus bervariasi (${c.distinctTiang})", c.distinctTiang > distinctFloor)

        // "no row anywhere" = idpel tanpa baris topologi di sumber mana pun = indikasi join gagal.
        // Dalam database sehat ini sangat kecil; ambang 2% berlaku untuk populasi apa pun.
        assertTrue(
            "IDPEL tanpa baris topologi sama sekali terlalu banyak: gardu=${c.garduNoRowAnywhere}/$total (mapping gagal massal?)",
            c.garduNoRowAnywhere.toDouble() / total < 0.02
        )
        assertTrue(
            "IDPEL tanpa baris topologi sama sekali terlalu banyak: tiang=${c.tiangNoRowAnywhere}/$total (mapping gagal massal?)",
            c.tiangNoRowAnywhere.toDouble() / total < 0.02
        )
    }

    @Test
    fun `rasio kosong sesuai karakter database (paritas referensi pada populasi penuh)`() {
        assumeTrue("token sesi tidak tersedia — audit cakupan dilewati", token != null)
        val c = coverage()
        assertTrue("audit gagal: ${c.error}", c.success)
        val total = c.totalActiveCustomers.coerceAtLeast(1)
        val fullBase = c.totalActiveCustomers > 100_000L
        if (fullBase) {
            // Referensi database: gardu kosong ≈ 280/145.758 ≈ 0,19%, tiang kosong ≈ 958/145.758 ≈ 0,66%.
            // Ambang paritas lunak 3x: di atas itu kemungkinan besar mapping yang salah, bukan data.
            assertTrue(
                "rasio gardu kosong (${c.garduEmptyInSource}/$total) jauh di atas karakter database (~0,2%)",
                c.garduEmptyInSource.toDouble() / total < 0.006
            )
            assertTrue(
                "rasio tiang kosong (${c.tiangEmptyInSource}/$total) jauh di atas karakter database (~0,7%)",
                c.tiangEmptyInSource.toDouble() / total < 0.02
            )
            // Sebaliknya: coverage tidak boleh terlalu sempurna dibanding database
            // (gardu 100% terisi padahal database menyimpan ±280 kosong = penyaringan bohong).
            assertTrue(
                "gardu ter-mapping ${c.garduMapped}/$total melebihi isi database yang sebenarnya",
                c.garduMapped.toDouble() / total <= 0.999
            )
        } else {
            // Scope biller: hanya sanity upper-bound yang longgar (wilayah bisa berbeda karakter).
            assertTrue(
                "rasio gardu kosong wajar (${c.garduEmptyInSource}/$total)",
                c.garduEmptyInSource.toDouble() / total < 0.05
            )
            assertTrue(
                "rasio tiang kosong wajar (${c.tiangEmptyInSource}/$total)",
                c.tiangEmptyInSource.toDouble() / total < 0.10
            )
            assertTrue("populasi scope biller harus ribuan baris", c.totalActiveCustomers > 1_000L)
        }
    }

    @Test
    fun `sampel idpel gagal-mapping tercatat untuk investigasi`() {
        assumeTrue("token sesi tidak tersedia — audit cakupan dilewati", token != null)
        val c = coverage()
        assertTrue("audit gagal: ${c.error}", c.success)
        // Jika ada IDPEL tanpa baris topologi, sampelnya wajib tersedia untuk investigasi.
        if (c.garduNoRowAnywhere > 0 || c.tiangNoRowAnywhere > 0) {
            assertTrue(
                "audit harus menyertakan sampel IDPEL bermasalah",
                c.unmappedSampleIdpels.isNotEmpty()
            )
        }
    }
}
