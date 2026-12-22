package com.example

import com.example.util.CustomerSearchFilter
import com.example.util.GlobalSearchScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Kontrak PENCARIAN PELANGGAN GLOBAL (lintas biller):
 *
 * 0) Pencarian global AKTIF (GlobalSearchScope.GLOBAL_SEARCH_ENABLED = true, cutover VPS
 *    2026-10-23): semua pencarian (Info Pelanggan, Tagihan) memakai RPC lintas-biller sehingga
 *    tiap biller dapat menemukan pelanggan biller lain termasuk data master SAKOTAG/SAKOTAB.
 *    Bila flag dimatikan kembali, cakupan menyusut otomatis ke biller yang login.
 * 1) Sumber hasil: baris RPC lintas-biller dipakai bila ada; kalau RPC gagal/belum dipasang
 *    (null) atau kosong, jalur cadangan ter-scope yang dipakai — tidak pernah digabung.
 * 2) Label cakupan di UI tidak pernah mengklaim "semua biller" saat RPC belum tersedia.
 * 3) Kegagalan RPC diklasifikasi: 404/PGRST202 = fungsi belum dipasang; timeout/5xx = gangguan
 *    sementara (status ketersediaan tidak boleh jadi false karena outage).
 * 4) SQL `phase_68_global_customer_search.sql` benar-benar mencari seluruh medan yang diminta
 *    biller (IDPEL, nama, alamat, tarif, daya, RBM, gardu, tiang, nama biller), bertoken AND,
 *    SECURITY DEFINER, hanya untuk sesi terautentikasi, dan TIDAK membatasi ke biller pemanggil
 *    (itulah alasan fungsi ini ada).
 *
 * Nilai di file ini DATA UJI. Tidak ada panggilan jaringan maupun database.
 */
class GlobalCustomerSearchTest {

    // ---------------------------------------------------------------------------------
    // 1) PEMILIHAN SUMBER HASIL
    // ---------------------------------------------------------------------------------
    @Test
    fun `hasil rpc dipakai bila ada baris`() {
        val rpc = listOf("a", "b")
        assertEquals(rpc, GlobalSearchScope.choose(rpc, listOf("c")))
    }

    @Test
    fun `rpc gagal atau kosong jatuh ke jalur cadangan ter-scope`() {
        val fallback = listOf("milik-sendiri")
        assertEquals(fallback, GlobalSearchScope.choose(null, fallback))
        assertEquals(fallback, GlobalSearchScope.choose(emptyList(), fallback))
    }

    // ---------------------------------------------------------------------------------
    // 2) LABEL CAKUPAN DI UI
    // ---------------------------------------------------------------------------------
    @Test
    fun `pencarian global aktif lintas biller pada cutover vps`() {
        // Saklar utama (2026-10-23): PENCARIAN GLOBAL menyala — tiap biller boleh mencari dan
        // menemukan pelanggan dari biller lain termasuk data master SAKOTAG/SAKOTAB.
        assertTrue(GlobalSearchScope.GLOBAL_SEARCH_ENABLED)
        assertTrue(GlobalSearchScope.allowsGlobalScope())
    }

    @Test
    fun `label cakupan mengikuti keadaan rpc tersedia`() {
        // RPC terbukti ada: label boleh mengklaim lintas biller.
        assertTrue(GlobalSearchScope.customersHint(true).contains("semua biller"))
        // RPC belum dipasang: label TIDAK boleh mengklaim lintas biller meski flag aktif.
        val notReady = GlobalSearchScope.customersHint(false)
        assertFalse("state=false tidak boleh mengklaim lintas biller", notReady.contains("semua biller"))
        assertTrue("state=false wajib menyebut cakupan milik sendiri", notReady.contains("pelanggan Anda"))
        // null = belum diketahui (gangguan sementara): klaim bola-bersifat netral, tanpa janji.
        val unknown = GlobalSearchScope.customersHint(null)
        assertTrue(unknown.contains("pelanggan Anda"))
    }
    // ---------------------------------------------------------------------------------
    // 3) KLASIFIKASI KEGAGALAN RPC: fungsi belum dipasang vs gangguan sementara
    // ---------------------------------------------------------------------------------
    @Test
    fun `404 dan PGRST202 dianggap fungsi belum dipasang`() {
        assertTrue(GlobalSearchScope.isMissingRpcError(404, "null"))
        assertTrue(GlobalSearchScope.isMissingRpcError(400, """{"code":"PGRST202","message":"Could not find the function public.search_global_customers in the schema cache"}"""))
        assertTrue(GlobalSearchScope.isMissingRpcError(400, """{"code":"PGRST205","message":"Schema cache is not available"}"""))
        assertTrue(GlobalSearchScope.isMissingRpcError(null, "Could not find the function search_global_customers"))
    }

    @Test
    fun `timeout dan kegagalan sementara bukan bukti fungsi hilang`() {
        assertFalse(GlobalSearchScope.isMissingRpcError(null, "Request timeout has expired"))
        assertFalse(GlobalSearchScope.isMissingRpcError(503, "Service Unavailable"))
        assertFalse(GlobalSearchScope.isMissingRpcError(500, "Internal Server Error"))
        assertFalse(GlobalSearchScope.isMissingRpcError(null, null))
        assertFalse(GlobalSearchScope.isMissingRpcError(0, "Unable to resolve host: rest.supabase.co"))
    }

    // ---------------------------------------------------------------------------------
    // 4) KONTRAK SQL PHASE 68 (geometri + pencarian) & PHASE 70 (kolom finansial)
    // ---------------------------------------------------------------------------------
    private fun migrationFile(vararg names: String): File {
        val bases = listOf("", "../", "../../")
        val candidates = names.flatMap { name -> bases.map { File("$it$name") } }
        return candidates.firstOrNull { it.exists() }
            ?: throw AssertionError("migrasi ${names.joinToString("|")} tidak ditemukan; diperiksa: ${candidates.map { it.absolutePath }}")
    }

    private fun migrationFile(): File = migrationFile("supabase/migrations/phase_68_global_customer_search.sql")

    private fun sql(): String = migrationFile().readText().lowercase()

    @Test
    fun `rpc global mencari seluruh medan yang diminta biller`() {
        val sql = sql()
        // Medan teks klien (CustomerSearchFilter) harus benar-benar dipakai di SQL.
        val columnChecks = mapOf(
            "id_pelanggan" to "id_pelanggan ilike",
            "nama" to "nama ilike",
            "alamat" to "alamat ilike",
            "tarif" to "coalesce(c.tarif",
            "rbm_code" to "coalesce(a.rbm"
        )
        CustomerSearchFilter.SERVER_TEXT_COLUMNS.forEach { column ->
            val expected = columnChecks[column] ?: column
            assertTrue("SQL phase_68 tidak mencari kolom '$column' (dicari: '$expected')", sql.contains(expected))
        }
        assertTrue("daya tidak dicari", sql.contains("c.daya::text = tok"))
        assertTrue("gardu tidak dicari", sql.contains("coalesce(a.gardu"))
        assertTrue("tiang tidak dicari", sql.contains("coalesce(a.tiang"))
        assertTrue("nama biller tidak dicari", sql.contains("pm.full_name"))
    }

    @Test
    fun `token digabung AND pada rpc global`() {
        val sql = sql()
        assertTrue("pemecahan token hilang", sql.contains("regexp_split_to_table"))
        assertTrue("gabungan antar token bukan AND", sql.contains("where not exists"))
    }

    @Test
    fun `rpc global tidak dibatasi ke biller pemanggil tetapi tetap hanya untuk sesi login`() {
        val sql = sql()
        assertTrue("harus security definer", sql.contains("security definer"))
        assertTrue("harus menolak sesi tanpa login", sql.contains("auth.uid() is null"))
        assertFalse(
            "pencarian global tidak boleh menyaring biller pemanggil",
            sql.contains("v_profile_biller")
        )
        assertTrue("anon harus dicabut", sql.contains("revoke execute") && sql.contains("from anon"))
        assertTrue("authenticated harus diberi izin", sql.contains("grant execute") && sql.contains("to authenticated"))
        assertTrue("kata kunci wajib diisi", sql.contains("search keyword required"))
    }

    // ---------------------------------------------------------------------------------
    // 5) REGRESI PHASE 70 — kolom finansial hasil pencarian global
    //    Bug perangkat 2026-10-30: bill_amount dikirim = total_amount - penalty
    //    (denda disubtraksi dobel) sehingga ANIP 451.558 tampil 441.558.
    //    Kontrak: kirim kolom MENTAH amount/admin_bank/penalty/total_amount apa adanya;
    //    total customer-facing dihitung kalkulator terpusat di aplikasi.
    // ---------------------------------------------------------------------------------
    private fun sql70(): String = migrationFile("supabase/migrations/phase_70_global_search_financial_fix.sql").readText().lowercase()

    @Test
    fun `phase_70 tidak pernah mengurangkan denda dari bill_amount`() {
        val sql = sql70()
        assertFalse(
            "bill_amount wajib kirim kolom mentah — pola 'total_amount - penalty' dilarang",
            sql.contains("total_amount - coalesce(lb.penalty") ||
                sql.contains("total_amount, 0) - coalesce(lb.penalty")
        )
    }

    @Test
    fun `phase_70 mengirim amount mentah juga admin_bank dan total kanonik`() {
        val sql = sql70()
        assertTrue("kolom admin_bank_amount wajib di return table", sql.contains("admin_bank_amount bigint"))
        assertTrue("kolom invoice_total (kanonik) wajib di return table", sql.contains("invoice_total bigint"))
        assertTrue("kolom amount mentah harus dibaca", sql.contains("b.amount, b.admin_bank"))
        // fallback bila amount nol: total - admin - penalty (TETAP dikirim ke kalkulator).
        assertTrue("fallback bill_amount harus ada", sql.contains("coalesce(lb.total_amount, 0)::bigint"))
    }

    @Test
    fun `phase_70 mempertahankan keamanan dan autentikasi phase_68 dan phase_69`() {
        val sql = sql70()
        assertTrue("harus security definer", sql.contains("security definer"))
        assertTrue("harus menolak sesi tanpa login", sql.contains("auth.uid() is null"))
        assertTrue("anon harus dicabut", sql.contains("revoke execute") && sql.contains("from anon"))
        assertTrue("authenticated harus diberi izin", sql.contains("grant execute") && sql.contains("to authenticated"))
    }
}
