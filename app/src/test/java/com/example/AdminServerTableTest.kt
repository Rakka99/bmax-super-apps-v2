package com.example

import com.example.data.local.entity.CustomerEntity
import com.example.data.repository.AdminBillingDto
import com.example.data.repository.AdminCustomerDto
import com.example.util.admin.AdminLoadedSummary
import com.example.util.admin.AdminTablePager
import com.example.util.admin.AdminTableState
import com.example.util.admin.AdminTransactionRow
import com.example.util.admin.serverKey
import com.example.util.admin.toServerRow
import com.example.util.admin.toTransactionRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak TABEL SERVER panel admin (§17): halaman dibaca dari RPC paginasi, tanpa batas
 * tampilan dari cache lokal.
 *
 * Yang diuji adalah aturan yang menentukan kebenaran data — ukuran halaman di dalam batas
 * kontrak RPC, offset halaman berikutnya, dedup baris antar-halaman, deteksi akhir data,
 * batas aman memori, serta pemetaan baris server (termasuk kolom yang TIDAK dikirim RPC).
 * Semua nilai di sini DATA UJI, bukan data produksi. Tidak ada panggilan jaringan.
 */
class AdminServerTableTest {

    // ---------------------------------------------------------------------------------
    // 1) UKURAN HALAMAN & OFFSET
    // ---------------------------------------------------------------------------------
    @Test
    fun `ukuran halaman selalu di dalam batas kontrak rpc`() {
        assertEquals(AdminTablePager.PAGE_SIZE, AdminTablePager.fetchLimit())
        assertEquals(AdminTablePager.PAGE_SIZE, AdminTablePager.fetchLimit(10_000))
        assertEquals(1, AdminTablePager.fetchLimit(0))
        assertEquals(50, AdminTablePager.fetchLimit(50))
    }

    @Test
    fun `offset halaman berikutnya sama dengan jumlah baris yang sudah dimuat`() {
        assertEquals(0, AdminTablePager.nextOffset(0))
        assertEquals(100, AdminTablePager.nextOffset(100))
        assertEquals(300, AdminTablePager.nextOffset(300))
        // Nilai negatif tidak pernah dikirim ke server.
        assertEquals(0, AdminTablePager.nextOffset(-5))
    }

    @Test
    fun `akhir data terdeteksi saat server mengirim kurang dari ukuran halaman`() {
        assertFalse(AdminTablePager.isEndReached(100))
        assertFalse(AdminTablePager.isEndReached(101))
        assertTrue(AdminTablePager.isEndReached(99))
        assertTrue(AdminTablePager.isEndReached(0))
    }

    // ---------------------------------------------------------------------------------
    // 2) DEDUP: halaman yang tumpang tindih tidak boleh menggandakan baris
    // ---------------------------------------------------------------------------------
    @Test
    fun `halaman tumpang tindih tidak menghasilkan baris ganda`() {
        val page1 = listOf("A", "B", "C")
        val page2 = listOf("C", "D")
        val merged = AdminTablePager.append(page1, page2) { it }
        assertEquals(listOf("A", "B", "C", "D"), merged)
    }

    @Test
    fun `halaman kosong tidak mengubah daftar`() {
        val existing = listOf("A", "B")
        assertEquals(existing, AdminTablePager.append(existing, emptyList()) { it })
    }

    @Test
    fun `urutan baris yang sudah tampil dipertahankan`() {
        val merged = AdminTablePager.append(
            listOf("535110000001", "535110000002"),
            listOf("535110000002", "535110000003")
        ) { it }
        assertEquals(listOf("535110000001", "535110000002", "535110000003"), merged)
    }

    // ---------------------------------------------------------------------------------
    // 3) BATAS AMAN MEMORI (bukan batas data server)
    // ---------------------------------------------------------------------------------
    @Test
    fun `batas aman baris diumumkan dan menutup pemuatan berikutnya`() {
        assertFalse(AdminTablePager.isAtCap(AdminTablePager.MAX_ROWS - 1))
        assertTrue(AdminTablePager.isAtCap(AdminTablePager.MAX_ROWS))
        assertTrue(AdminTablePager.isAtCap(AdminTablePager.MAX_ROWS + 50))

        val capped = AdminTableState(
            items = List(AdminTablePager.MAX_ROWS) { "row$it" },
            loadedPages = 20
        )
        assertTrue(capped.atCap)
        assertFalse("tidak boleh menawarkan halaman lagi saat batas aman tercapai", capped.hasMore)
    }

    @Test
    fun `keadaan tabel menyatakan sumber dan cakupan secara terbuka`() {
        val empty = AdminTableState<String>()
        assertTrue(empty.showEmpty)
        assertTrue(empty.hasMore)

        val loaded = AdminTableState(items = listOf("a", "b"), loadedPages = 1)
        assertEquals("server • 2 baris termuat • 1 halaman", loaded.sourceLabel)
        assertFalse(loaded.showEmpty)

        val failed = AdminTableState<String>(error = "gagal")
        assertFalse("gagal membaca bukan daftar kosong", failed.showEmpty)
        assertTrue(failed.sourceLabel.contains("gagal membaca"))
    }

    @Test
    fun `gagal memuat menutup pemuatan halaman berikutnya`() {
        val failed = AdminTableState(items = listOf("a"), error = "gagal")
        assertFalse(failed.hasMore)
    }

    // ---------------------------------------------------------------------------------
    // 4) PEMETAAN BARIS PELANGGAN (kolom tagihan tidak dikirim RPC pelanggan)
    // ---------------------------------------------------------------------------------
    private fun dto(
        id: String = "uuid-1",
        idpel: String = "535110000001",
        nama: String = "PELANGGAN UJI",
        tarif: String = "R1",
        daya: Int = 900,
        billerId: String? = "Biller_Uji01"
    ) = AdminCustomerDto(
        id = id, id_pelanggan = idpel, nama = nama, alamat = "Alamat uji",
        tarif = tarif, daya = daya, status = "Aktif", biller_id = billerId,
        ulp_id = "ULP1", rbm_code = "SAAKKGA"
    )

    @Test
    fun `baris pelanggan tanpa cache tidak mengaku punya nominal tagihan`() {
        val row = dto().toServerRow(cache = null)
        assertEquals("535110000001", row.idpel)
        assertEquals("PELANGGAN UJI", row.name)
        assertEquals("R1", row.tariff)
        assertEquals("900 VA", row.power)
        assertEquals("Biller_Uji01", row.biller)
        assertFalse("tanpa cache lokal, kolom tagihan belum tersedia", row.cacheEnriched)
        // Nominal tetap 0 di model, TETAPI UI menampilkannya sebagai "—" (lihat cacheEnriched).
        assertEquals(0L, row.rptag)
        assertEquals("-", row.status)
        assertEquals("-", row.period)
    }

    @Test
    fun `baris pelanggan diperkaya dari cache lokal bila tersedia`() {
        val cache = CustomerEntity(
            id = "535110000001", name = "NAMA CACHE", address = "Alamat", meterNumber = "M1",
            tariff = "R1", power = "900 VA", customerGroup = "Rumah Tangga", type = "Pasca Bayar",
            status = "Aktif", billerId = "Biller_Uji01", billerName = "Biller_Uji01",
            category = "Irisan", billAmount = 225_000L, penaltyAmount = 5_000L,
            adminBankAmount = 2_500L, billPeriod = "Sep / 2026", dueDate = "20 Sep 2026",
            isPaid = true
        )
        val row = dto().toServerRow(cache = cache)
        assertTrue(row.cacheEnriched)
        assertEquals("IRISAN", row.category)
        assertEquals("LUNAS", row.status)
        assertEquals("Sep / 2026", row.period)
        assertEquals(225_000L, row.rptag)
        assertEquals(2_500L, row.adminPln)
        assertEquals(5_000L, row.penalty)
        // Total invoice tetap dari kalkulator kanonik (IRISAN = RPTAG + admin + denda).
        assertEquals(232_500L, row.invoiceTotal)
    }

    // ---------------------------------------------------------------------------------
    // phase_74: RPC pelanggan mengirim kolom tagihan (bill_*) — nilai SERVER menang atas
    // cache lokal; status bayar PAID dinormalisasi menjadi label UI "LUNAS".
    // ---------------------------------------------------------------------------------
    @Test
    fun `kolom tagihan server menang atas cache lokal`() {
        val cache = CustomerEntity(
            id = "535110000001", name = "NAMA CACHE", address = "Alamat", meterNumber = "M1",
            tariff = "R1", power = "900 VA", customerGroup = "Rumah Tangga", type = "Pasca Bayar",
            status = "Aktif", billerId = "Biller_Uji01", billerName = "Biller_Uji01",
            category = "Preventif", billAmount = 999_000L, penaltyAmount = 99_000L,
            adminBankAmount = 9_900L, billPeriod = "Okt / 2026", dueDate = "20 Okt 2026",
            isPaid = false
        )
        val dto = dto().copy(
            bill_period = "202610,202611",
            bill_category = "IRISAN",
            bill_pay_status = "UNPAID",
            bill_rptag = 521_655.0,
            bill_admin_bank = 2_500.0,
            bill_penalty = 3_000.0,
            bill_invoice_total = 524_655.0
        )
        val row = dto.toServerRow(cache = cache)
        assertTrue(row.cacheEnriched)
        assertEquals("IRISAN", row.category)
        assertEquals("UNPAID", row.status)
        assertEquals("202610,202611", row.period)
        assertEquals(521_655L, row.rptag)
        assertEquals(2_500L, row.adminPln)
        assertEquals(3_000L, row.penalty)
        assertEquals(524_655L, row.invoiceTotal)
    }

    @Test
    fun `status bayar PAID server dinormalisasi menjadi LUNAS`() {
        val row = dto().copy(
            bill_period = "202611",
            bill_category = "IRISAN",
            bill_pay_status = "PAID",
            bill_rptag = 100_000.0,
            bill_invoice_total = 100_000.0
        ).toServerRow(cache = null)
        assertEquals("LUNAS", row.status)
        assertEquals("IRISAN", row.category)
        assertEquals("202611", row.period)
        assertTrue(row.cacheEnriched)
    }

    @Test
    fun `kunci baris pelanggan memakai idpel dan jatuh ke id server saat idpel kosong`() {
        assertEquals("535110000001", dto().toServerRow(null).serverKey())
        // IDPEL kosong: identitas server (uuid) dipakai supaya kunci tetap unik dan stabil.
        val tanpaIdpel = dto(idpel = "").toServerRow(null)
        assertEquals("uuid-1", tanpaIdpel.serverKey())
        // IDPEL dan id server sama-sama kosong: kunci memakai nama + biller agar tidak menimpa.
        val tanpaIdentitas = dto(id = "", idpel = "").toServerRow(null)
        assertEquals("PELANGGAN UJI|Biller_Uji01", tanpaIdentitas.serverKey())
    }

    // ---------------------------------------------------------------------------------
    // 5) PEMETAAN BARIS TRANSAKSI (nominal apa adanya dari server)
    // ---------------------------------------------------------------------------------
    private fun billing(
        id: String = "b-1",
        idpel: String = "535110000001",
        status: String = "UNPAID",
        category: String = "IRISAN",
        amount: Double = 225_000.0,
        adminBank: Double = 2_500.0,
        total: Double = 232_500.0
    ) = AdminBillingDto(
        id = id, customer_id = "uuid-1", id_pelanggan = idpel, nama = "PELANGGAN UJI",
        period = "202609", amount = amount, admin_bank = adminBank, total_amount = total,
        status = status, category = category, due_date = "2026-09-20",
        biller_id = "Biller_Uji01", ulp_id = "ULP1", rbm_code = "SAAKKGA"
    )

    @Test
    fun `baris transaksi memakai nominal server tanpa perhitungan ulang`() {
        val row = billing().toTransactionRow()
        assertEquals("b-1", row.key)
        assertEquals(225_000L, row.rptag)
        assertEquals(2_500L, row.adminPln)
        assertEquals(232_500L, row.totalAmount)
        assertEquals("UNPAID", row.status)
        assertEquals("IRISAN", row.category)
        assertEquals("202609", row.period)
        assertFalse(row.isPaid)
    }

    @Test
    fun `status transaksi paid dan lunas sama-sama dianggap lunas`() {
        assertTrue(billing(status = "PAID").toTransactionRow().isPaid)
        assertTrue(billing(status = "lunas").toTransactionRow().isPaid)
        assertFalse(billing(status = "unpaid").toTransactionRow().isPaid)
    }

    @Test
    fun `kunci transaksi tahan saat id server kosong`() {
        val row = billing(id = "").toTransactionRow()
        assertEquals("535110000001|202609|UNPAID|232500.0", row.key)
    }

    // ---------------------------------------------------------------------------------
    // 6) RINGKASAN HANYA DARI BARIS YANG SUDAH DIMUAT (bukan KPI sistem)
    // ---------------------------------------------------------------------------------
    @Test
    fun `ringkasan menghitung cakupan baris termuat saja`() {
        val rows: List<AdminTransactionRow> = listOf(
            billing(id = "a", status = "PAID", amount = 100_000.0, adminBank = 0.0, total = 100_000.0).toTransactionRow(),
            billing(id = "b", status = "UNPAID", amount = 200_000.0, adminBank = 0.0, total = 200_000.0).toTransactionRow(),
            billing(id = "c", status = "UNPAID", amount = 300_000.0, adminBank = 5_000.0, total = 305_000.0).toTransactionRow()
        )
        val summary = AdminLoadedSummary.of(rows)
        assertEquals(3, summary.loaded)
        assertEquals(1, summary.paid)
        assertEquals(2, summary.unpaid)
        assertEquals(600_000L, summary.rptag)
        assertEquals(605_000L, summary.invoiceTotal)
    }

    @Test
    fun `ringkasan kosong bukan angka palsu`() {
        val summary = AdminLoadedSummary.of(emptyList())
        assertEquals(0, summary.loaded)
        assertEquals(0L, summary.rptag)
        assertEquals(0L, summary.invoiceTotal)
    }
}
