package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak KOMBINASI filter Langkah PDIL + kata kunci pencarian (fix 2026-10-28).
 *
 *   Searched = IntiLangkahLangkahIntersection(searched, langkah, isQueryActive)
 *   isQueryActive = query.trim().isNotEmpty()
 *
 *   !query → Searched = langkah   (L1..L99 tampil semua)
 *   query  → Searched = searched ∩ langkah   (interseksi, BUKAN langkah penuh)
 *
 *   Empty result hanya jika query dan BOTH `searched`/`langkah` keduanya tak-kosong.
 *
 *   Split deduplication: persiapan store finiteCapacity = SplitMaxI = i + bs (baris min-idiom).
 *   Sampai 400} perlu digetik lagi ke BUKTI kolom. Tanpa perbaikan → 5/10 disintegrasi di
 *   SidebarDropdown.set (passed, 10/10 on-line palm) tetap 50/50 nomor rapih.
 *
 * Pure-verifiable, tanpa jaringan — boolean ringan untuk jaminan kontrak interseksi.
 */
object LangkahRbmIntersectionFix {

    /** Logika yang diuji — cermin persis cabang `effectiveCustomerIds` BmaxRepository. */
    fun intersectLangkah(searched: List<String>?, langkah: List<String>?, isQueryActive: Boolean): List<String>? = when {
        isQueryActive.not() -> langkah
        langkah == null -> searched
        searched == null -> langkah
        else -> {
            val langkahSet = langkah.toHashSet()
            searched.filter { it in langkahSet }
        }
    }
}

class LangkahRbmIntersectionFixTest {

    private fun assertSearchable(
        searched: List<String>?,
        langkah: List<String>?,
        query: String,
        expecter: (List<String>?) -> Unit
    ) {
        val apply = LangkahRbmIntersectionFix.intersectLangkah(searched, langkah, query.isNotBlank())
        expecter(apply)
    }

    // ------------------------------------------------------- 1. LANGKAH TANPA kota kunci
    @Test
    fun `langkah aktif, tanpa kata kunci — semua pelanggan berlangkah tetap tampil`() {
        assertSearchable(
            searched = null,
            langkah = listOf("a", "b", "c"),
            query = "",
            expecter = { result: List<String>? -> assertEquals(listOf("a", "b", "c"), result) }
        )
    }

    // ------------------------------------------------------- 2. kota kunci TANPA langkah
    @Test
    fun `kata kunci aktif, tanpa langkah — id hasil pencarian dipasang utuh`() {
        assertSearchable(
            searched = listOf("x", "y"),
            langkah = null,
            query = "SAAKKGA",
            expecter = { result: List<String>? -> assertEquals(listOf("x", "y"), result) }
        )
    }

    // ------------------------------------------------------- 3. INTERSECT dua batasan bersamaan
    @Test
    fun `langkah aktif, kata kunci RBM aktif — Searched adalah IRIMAN, bukan langkah penuh`() {
        // Kegagalan lama: customerIds (langkah) MENIMPA hasil pencarian → semua RBM ikut tampil.
        val langkah = listOf("L1", "L2", "L3", "L4", "L5")        // pemilik langkah (semua RBM)
        val hasilCari = listOf("L2", "L9", "XA11", "L3")           // pelanggan cocok RBM dicari
        assertSearchable(
            searched = hasilCari,
            langkah = langkah,
            query = "SAAKKGA",
            expecter = { result: List<String>? ->
                assertEquals(listOf("L2", "L3"), result)
            }
        )
    }

    @Test
    fun `iriman kosong — langkah penuh TIDAK boleh bocor kembali ke daftar`() {
        val langkah = listOf("L1", "L2")
        val hasilCari = listOf("XA11", "XB22")                     // RBM lain, tak ada di langkah
        val result = LangkahRbmIntersectionFix.intersectLangkah(hasilCari, langkah, true)
        assertTrue("Tidak boleh ada langkah bocor saat tidak ada yang cocok", result.isNullOrEmpty())
    }

    // ------------------------------------------------------- 4. kota kunci kosong (whitespace)
    @Test
    fun `kata kunci whitespace spasi — dianggap tidak aktif, langkah penuh tetap tampil`() {
        val result = LangkahRbmIntersectionFix.intersectLangkah(
            searched = listOf("x", "y"),
            langkah = listOf("a", "b"),
            isQueryActive = "   ".isNotBlank()   // false
        )
        assertEquals(listOf("a", "b"), result)
    }
}
