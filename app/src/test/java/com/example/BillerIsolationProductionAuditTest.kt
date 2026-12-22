package com.example

import com.example.data.repository.SupabaseRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * AUDIT ISOLASI ANTAR-BILLER TERHADAP DATABASE SUPABASE PRODUKSI (READ-ONLY).
 *
 * Token sesi nyata disuntik runner lewat system property Gradle `bmax.test.bearer`
 * (fallback: env BMAX_TEST_BEARER_TOKEN). Token TIDAK PERNAH dicetak ke log/laporan.
 * Tanpa token, audit produksi di-SKIP (assume*) — bukan gagal palsu, bukan lulus tanpa bukti.
 *
 * Semantik proyeksi cross-biller (penting):
 *  - Jika query `biller_id=eq.<biller lain>` dikembalikan 200 dengan baris → baris-baris itu
 *    wajib 100% milik biller lain (nol overlap dengan biller login).
 *  - Jika query ditolak/dikosongkan oleh RLS (4xx atau 0 baris untuk biller lain yang
 *    terbukti punya pelanggan) → itu ISOLASI PALING KUAT: sesi biller A sama sekali tidak
 *    dapat membaca baris biller B. Bukan kegagalan probe.
 *  - Probe hanya bermakna bila terbukti ada biller lain dengan pelanggan > 0 (dari ranking).
 */
class BillerIsolationProductionAuditTest {

    private val token: String? = (
        System.getProperty("bmax.test.bearer")?.takeIf { it.isNotBlank() }
            ?: System.getenv("BMAX_TEST_BEARER_TOKEN")?.takeIf { it.isNotBlank() }
        )

    private fun audit(): SupabaseRepository.BillerIsolationAudit = runBlocking {
        SupabaseRepository().runBillerIsolationAudit(token)
    }

    @Test
    fun `seluruh halaman pelanggan milik satu biller saja`() {
        assumeTrue("token sesi tidak tersedia — audit produksi dilewati", token != null)
        val a = audit()
        assertTrue("audit gagal: ${a.error}", a.success)
        assertTrue("harus mengaudit lebih dari satu halaman", a.pagesFetched > 1)
        assertTrue(
            "ada baris biller lain dalam hasil tarikan penuh: ${a.foreignBillerIds}",
            a.foreignBillerIds.isEmpty()
        )
        assertTrue("baris biller login harus ada", a.rowsFromLoggedInBiller > 0)
        assertEquals(
            "total database harus sama dengan jumlah baris hasil tarikan penuh",
            a.totalFromDatabase, a.rowsFromLoggedInBiller
        )
    }

    @Test
    fun `gardu tiang rbm terisi per baris dari topologi berbasis idpel`() {
        assumeTrue("token sesi tidak tersedia — audit produksi dilewati", token != null)
        val a = audit()
        assertTrue("audit gagal: ${a.error}", a.success)
        val total = a.totalFromDatabase.coerceAtLeast(1)
        assertTrue(
            "gardu terisi hanya ${a.rowsWithGardu}/$total — mapping topologi gagal massal",
            a.rowsWithGardu.toDouble() / total > 0.9
        )
        assertTrue(
            "tiang terisi hanya ${a.rowsWithTiang}/$total — mapping topologi gagal massal",
            a.rowsWithTiang.toDouble() / total > 0.9
        )
        assertTrue("gardu harus punya lebih dari satu nilai unik", a.distinctGarduCount > 1)
        assertTrue("tiang harus punya lebih dari satu nilai unik", a.distinctTiangCount > 1)
        assertTrue("RBM harus punya lebih dari satu nilai unik", a.distinctRbmCount > 1)
    }

    @Test
    fun `nama biller berasal dari master billers dan konsisten`() {
        assumeTrue("token sesi tidak tersedia — audit produksi dilewati", token != null)
        val a = audit()
        assertTrue("audit gagal: ${a.error}", a.success)
        assertEquals(
            "seluruh baris harus membawa satu nama master biller: ${a.distinctBillerNames}",
            1, a.distinctBillerNames.size
        )
        assertTrue(
            "nama master biller tidak boleh kosong",
            a.distinctBillerNames.firstOrNull()?.isBlank() == false
        )
    }

    @Test
    fun `query dengan biller lain tidak pernah mengembalikan baris biller login`() {
        assumeTrue("token sesi tidak tersedia — audit produksi dilewati", token != null)
        val a = audit()
        assertTrue("audit gagal: ${a.error}", a.success)
        // Nol overlap adalah syarat mutlak pada SEMUA skenario:
        assertEquals(
            "baris milik biller login TIDAK BOLEH muncul pada query milik biller lain",
            0L, a.crossBillerOverlap
        )
        if (!a.crossBillerProbeRun) {
            // Mode bukti 1 — isolasi struktural: sesi biller sama sekali tidak dapat menyebut
            // username biller lain (master billers & ranking hanya memuat baris milik sesi).
            assertTrue(
                "sesi biller tidak boleh dapat menyebut username biller lain dari permukaan mana pun",
                a.sessionCannotNameOtherBiller
            )
            return
        }
        // Mode bukti 2 — probe dijalankan; hasilnya wajib salah satu dari:
        //  (a) baris biller lain terbaca dan 100% milik biller lain, atau
        //  (b) RLS menolak/mengosongkan pembacaan lintas biller (isolasi paling kuat).
        val proven =
            (a.crossBillerForeignRows > 0 && a.crossBillerAllForeignOwned) ||
                a.crossBillerForeignRows == 0L
        assertTrue(
            "proyeksi cross-biller tidak membuktikan isolasi (foreignRows=${a.crossBillerForeignRows}, " +
                "allForeignOwned=${a.crossBillerAllForeignOwned})",
            proven
        )
    }

    @Test
    fun `kunci anon tidak bisa membaca data pelanggan sama sekali`() {
        // Kontrol negatif tanpa token: RLS wajib menolak akses anon apa pun kondisi sesi.
        val blocked = runBlocking { SupabaseRepository().probeAnonAccessBlocked() }
        assertTrue("anon key TIDAK boleh bisa membaca tabel customers (RLS wajib aktif)", blocked)
    }
}
