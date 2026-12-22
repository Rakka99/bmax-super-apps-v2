package com.example

import com.example.data.network.OperationalCustomerDto
import com.example.data.network.supabaseSerializerJson
import io.github.jan.supabase.serializer.KotlinXSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.reflect.typeOf

/**
 * Kontrak decode respons RPC `search_global_customers` (phase_68):
 *
 * Fungsi database mengembalikan kolom MENTAH dari `customers` — beberapa bisa NULL
 * (alamat, tarif, status, daya, koordinat). Aplikasi memakai [KotlinXSerializer] dengan
 * [supabaseSerializerJson] (lihat SupabaseClient.kt), sehingga pemeriksaan ini mengunci
 * konfigurasi itu: baris NULL harus ter-decode (null → default DTO), bukan exception yang
 * membuat pencarian dilabeli "global belum aktif di server" padahal fungsi ada.
 *
 * Bug yang dicegah: tanpa `coerceInputValues`, decode gagal di `$[0].alamat` (JsonDecodingException)
 *
 * Tidak ada panggilan jaringan; JSON disusun persis seperti yang dipostgREST kirim
 * (return table phase_68: server_id, id_pelanggan, nama, alamat, tarif, daya, no_hp,
 * status, biller_id, biller_name, category, bill_amount, penalty_amount, bill_period,
 * due_date, is_paid, latitude, longitude, rbm_code, gardu, tiang).
 */
class GlobalSearchRpcDecodeTest {

    /** Serializer dengan konfigurasi yang SAMA dengan klien aplikasi ([supabaseSerializerJson]). */
    private val serializer = KotlinXSerializer(supabaseSerializerJson)

    @OptIn(io.github.jan.supabase.annotations.SupabaseInternal::class)
    private fun decode(json: String): List<OperationalCustomerDto> =
        serializer.decode(typeOf<List<OperationalCustomerDto>>(), json)

    @Test
    fun `baris dengan kolom null ter-decode memakai default DTO`() {
        // Data UJI: potret realistis pelanggan dengan kolom sumber yang belum terisi.
        val json = """
            [
              {
                "server_id": "11111111-2222-3333-4444-555555555555",
                "id_pelanggan": "535110966391",
                "nama": "A ARIPIN",
                "alamat": null,
                "tarif": null,
                "daya": null,
                "no_hp": null,
                "status": null,
                "biller_id": "53511.rahmat",
                "biller_name": "RAHMAT KARDIAT",
                "category": null,
                "bill_amount": 26797,
                "penalty_amount": 0,
                "bill_period": "202610",
                "due_date": null,
                "is_paid": false,
                "latitude": null,
                "longitude": null,
                "rbm_code": "SAAKKGB",
                "gardu": "JLSC",
                "tiang": "402L04"
              }
            ]
        """.trimIndent()

        val rows = decode(json)
        assertEquals(1, rows.size)
        val row = rows.single()
        assertEquals("535110966391", row.id_pelanggan)
        assertEquals("A ARIPIN", row.nama)
        // null pada kolom non-null DTO harus jatuh ke default — TIDAK melempar exception.
        assertEquals("", row.alamat)
        assertEquals("", row.tarif)
        assertEquals("ACTIVE", row.status)
        assertEquals(26797L, row.bill_amount)
        assertEquals("SAAKKGB", row.rbm_code)
        assertEquals("JLSC", row.gardu)
        assertEquals("402L04", row.tiang)
        assertNull(row.daya)
        assertNull(row.due_date)
    }

    // -------------------------------------------------------------------------
    // REGRESI PHASE_70 (bug perangkat 2026-10-30): kolom finansial hasil pencarian
    // global dulu dikirim sebagai bill_amount = total_amount - penalty sehingga
    // ANIP 535110965962 tampil 431.558 + 10.000 = 441.558 padahal PLN Mobile
    // bill 451.558. Phase_70 mengirim kolom MENTAH (amount/admin_bank/penalty/
    // total_amount) + dua kolom baru admin_bank_amount & invoice_total; total
    // dihitung kalkulator terpusat Detail: max(canonical, amount+admin+penalty).
    // -------------------------------------------------------------------------
    @Test
    fun `kolom finansial mentah phase_70 menghasilkan total sama PLN Mobile kasus ANIP`() {
        // Baris ANIP riil (billings 202610): amount 441.558, admin 0, penalty 10.000,
        // total_amount 441.558 (belum memuat denda). bill_amount TIDAK boleh lagi
        // 431.558 (= total_amount - penalty); hasil total harus 451.558.
        val json = """
            [
              {
                "server_id": "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                "id_pelanggan": "535110965962",
                "nama": "ANIP",
                "alamat": "",
                "tarif": "R1/2200",
                "daya": 2200,
                "no_hp": null,
                "status": "ACTIVE",
                "biller_id": "53511.wildan",
                "biller_name": "RAHMAT KARDIAT",
                "category": "KOREKTIF",
                "bill_amount": 441558,
                "admin_bank_amount": 0,
                "penalty_amount": 10000,
                "invoice_total": 441558,
                "bill_period": "202610",
                "due_date": "2026-10-20",
                "is_paid": false,
                "latitude": null,
                "longitude": null,
                "rbm_code": "SAAKKGB",
                "gardu": "JLSC",
                "tiang": "402"
              }
            ]
        """.trimIndent()

        val row = decode(json).single()
        assertEquals("bill_amount wajib RPTAG mentah (bukan total-penalty)", 441558L, row.bill_amount)
        assertEquals(0L, row.admin_bank_amount)
        assertEquals(10000L, row.penalty_amount)
        assertTrue("denda harus diketahui (bukan nominal undefined)", row.penaltyKnown)
        assertEquals("TOTAL BAYAR = max(canonical, rptag+admin+denda) sesuai PLN Mobile", 451558L, row.totalTagihan)
    }

    @Test
    fun `kolom admin_bank_amount dan invoice_total hilang jatuh ke default tanpa gagal decode`() {
        // Kompatibilitas: respons lama (sebelum phase_70) tanpa dua kolom baru tetap
        // ter-decode — default 0 tidak pernah mengubah jumlah rincian yang tersedia.
        val json = """
            [
              {
                "server_id": "11111111-2222-3333-4444-555555555555",
                "id_pelanggan": "535110966391",
                "nama": "A ARIPIN",
                "alamat": "KP CIBATU",
                "tarif": "R1/450",
                "daya": 450,
                "no_hp": null,
                "status": "ACTIVE",
                "biller_id": "53511.rahmat",
                "biller_name": "RAHMAT KARDIAT",
                "category": "PREVENTIF",
                "bill_amount": 26797,
                "penalty_amount": 0,
                "bill_period": "202610",
                "due_date": "2026-10-20",
                "is_paid": false,
                "latitude": null,
                "longitude": null,
                "rbm_code": "SAAKKGB",
                "gardu": "JLSC",
                "tiang": "402L04"
              }
            ]
        """.trimIndent()

        val row = decode(json).single()
        assertEquals(0L, row.admin_bank_amount)
        assertEquals(0L, row.invoice_total)
        // PREVENTIF tanpa kolom kanonik: total = amount + admin + penalty = 26.797.
        assertEquals(26797L, row.totalTagihan)
    }

    @Test
    fun `baris lengkap ter-decode tanpa kehilangan medan`() {
        val json = """
            [
              {
                "server_id": "99999999-8888-7777-6666-555555555555",
                "id_pelanggan": "535110183402",
                "nama": "JUNAEDI",
                "alamat": "KP CIBATU",
                "tarif": "R1/450",
                "daya": 450,
                "no_hp": "08123456789",
                "status": "ACTIVE",
                "biller_id": "53511.wildan",
                "biller_name": "PVSI - KBSyariah",
                "category": "PREVENTIF",
                "bill_amount": 24460,
                "penalty_amount": 0,
                "bill_period": "202610",
                "due_date": "2026-10-20",
                "is_paid": true,
                "latitude": -6.9,
                "longitude": 107.7,
                "rbm_code": "SAAKKGB",
                "gardu": "JLSC",
                "tiang": "402L04"
              }
            ]
        """.trimIndent()

        val row = decode(json).single()
        assertEquals("99999999-8888-7777-6666-555555555555", row.server_id)
        assertEquals(450, row.daya)
        assertEquals("2026-10-20", row.due_date)
        assertEquals(true, row.is_paid)
        assertEquals(-6.9, row.latitude ?: 0.0, 0.0001)
        assertEquals(107.7, row.longitude ?: 0.0, 0.0001)
        assertEquals("PVSI - KBSyariah", row.biller_name)
        assertEquals("PREVENTIF", row.category)
    }
}
