package com.example

import com.example.data.local.entity.CustomerEntity
import com.example.ui.screens.customer.BillNoticeRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Uji template PRATUL/TUL (Informasi Tagihan Listrik):
 * pemilihan jenis by kategori, isi pesan sesuai jenis, rincian jumlah, dan
 * pembungkusan kolom printer — semuanya dari sumber data pelanggan, tanpa
 * hardcode nominal.
 */
class BillNoticeTemplateTest {

    private fun customer(
        category: String,
        bill: Long = 408_439L,
        admin: Long = 2_550L,
        denda: Long = 0L,
        period: String = "202610",
        due: String = "20 Okt 2026"
    ) = CustomerEntity(
        id = "12345678901",
        serverId = null,
        name = "AMAY",
        address = "Jl. Raya Sumedang No. 8",
        meterNumber = "0225556677",
        tariff = "R1M",
        power = "900 VA",
        customerGroup = "Rumah Tangga",
        type = "Pasca Bayar",
        status = "Aktif",
        billerId = "53511.wildan",
        billerName = "53511.wildan",
        category = category,
        billAmount = bill,
        penaltyAmount = denda,
        invoiceTotal = bill + admin + denda,
        adminBankAmount = admin,
        billPeriod = period,
        dueDate = due,
        isPaid = false
    )

    @Test
    fun `preventif memilih PRATUL tanpa ancaman pemutusan tanpa petugas alamat`() {
        val data = BillNoticeRenderer.fromCustomer(customer("Preventif", due = "2026-10-20"))
        assertEquals(BillNoticeRenderer.NoticeType.PRATUL, data.type)
        val text = BillNoticeRenderer.buildNoticeText(data, 32)
        val flat = text.replace(Regex("\\s+"), " ")
        // Label (PRA-TUL)/(TUL) dihapus dari judul struk sesuai instruksi user.
        assertFalse(text.contains("(PRA-TUL)"))
        assertFalse(text.contains("(TUL)"))
        assertTrue(flat.contains("PEMBERITAHUAN TAGIHAN REKENING LISTRIK"))
        // Baris penutup yang dilingkari user diganti peringatan sanksi pemutusan.
        assertTrue(flat.contains("KETERLAMBATAN PEMBAYARAN AKAN DIKENAKAN SANKSI PEMUTUSAN"))
        assertFalse(flat.contains("belum jatuh tempo"))
        assertTrue(text.contains("Rp. "))
        assertFalse(text.contains("pemutusan sementara"))
        // PETUGAS dan ALAMAT dihapus dari struk.
        assertFalse(text.contains("PETUGAS"))
        assertFalse(text.contains("ALAMAT"))
        // Tanggal jatuh tempo dinormalisasi ke dd-MM-yyyy.
        assertTrue(flat.contains("20-10-2026"))
        assertFalse(flat.contains("2026-10-20"))
    }

    @Test
    fun `korektif memilih TUL dengan peringatan pemutusan sementara dan tanggal dinormalisasi`() {
        val data = BillNoticeRenderer.fromCustomer(customer("Korektif", denda = 7_500L, due = "2026-10-20"))
        assertEquals(BillNoticeRenderer.NoticeType.TUL, data.type)
        val text = BillNoticeRenderer.buildNoticeText(data, 32)
        val flat = text.replace(Regex("\\s+"), " ")
        assertFalse(text.contains("(TUL)"))
        assertTrue(flat.contains("PEMBERITAHUAN PEMUTUSAN SEMENTARA TENAGA LISTRIK"))
        assertTrue(flat.contains("belum tercatat lunas"))
        assertTrue(flat.contains("pemutusan sementara"))
        assertTrue(text.contains("DENDA"))
        // PETUGAS/ALAMAT dihapus; tanggal jatuh tempo 20-10-2026 (bukan ISO).
        assertFalse(text.contains("PETUGAS"))
        assertFalse(text.contains("ALAMAT"))
        assertTrue(flat.contains("20-10-2026"))
        assertFalse(flat.contains("2026-10-20"))
    }

    @Test
    fun `tul selalu menampilkan baris denda meski nol dan pratul hanya bila ada`() {
        val tul = BillNoticeRenderer.fromCustomer(customer("Korektif", denda = 0L))
        assertTrue(BillNoticeRenderer.buildNoticeHeaderText(tul, 38).contains("DENDA"))
        val pratul = BillNoticeRenderer.fromCustomer(customer("Preventif", denda = 0L))
        assertFalse(BillNoticeRenderer.buildNoticeHeaderText(pratul, 38).contains("DENDA"))
    }

    @Test
    fun `share text telanjang tanpa padding tengah dan tanpa tanda baca berlebih`() {
        val data = BillNoticeRenderer.fromCustomer(customer("Korektif", denda = 7_500L))
        val share = BillNoticeRenderer.buildShareText(data)
        // Judul bold WA, tidak ada (TUL), tidak ada baris center-padded (spasi > 2 berurut).
        assertTrue(share.contains("*PEMBERITAHUAN PEMUTUSAN SEMENTARA TENAGA LISTRIK*"))
        assertFalse(share.contains("(TUL)"))
        assertTrue(share.lines().none { Regex("\\S {3,}").containsMatchIn(it) })
        assertTrue(share.contains("Denda"))
        // PETUGAS dan ALAMAT tidak ikut dibagikan.
        assertFalse(share.contains("Petugas"))
        assertFalse(share.contains("Alamat"))
        // Gaya rupiah WA konsisten "Rp " di seluruh teks share.
        assertFalse(share.contains("Rp. "))
        assertTrue(share.contains("Rp "))
    }

    @Test
    fun `irisan memilih TUL dan periode dua bulan`() {
        val data = BillNoticeRenderer.fromCustomer(customer("Irisan", period = "202610"))
        assertEquals(BillNoticeRenderer.NoticeType.TUL, data.type)
        assertTrue(data.periodDisplay.contains("/"))
    }

    @Test
    fun `total mengikuti kalkulator terpusat bukan hardcode`() {
        val data = BillNoticeRenderer.fromCustomer(customer("Preventif", bill = 60_000, admin = 2_550, denda = 3_000))
        assertEquals(65_550L, data.total)
        val text = BillNoticeRenderer.buildNoticeText(data, 32)
        assertTrue(text.contains("65.550"))
    }

    @Test
    fun `kolom dibungkus pada batas printer`() {
        val data = BillNoticeRenderer.fromCustomer(
            customer("Korektif", denda = 1_000).copy(address = "Alamat pelanggan yang sangat panjang sekali untuk uji pembungkusan baris dokumen TUL")
        )
        val text = BillNoticeRenderer.buildNoticeText(data, 32)
        text.lines().forEach { line ->
            assertTrue("Baris lebih lebar dari kolom: '$line'", line.length <= 34)
        }
    }

    @Test
    fun `nomor referensi mengikuti periode dan IDPEL`() {
        val data = BillNoticeRenderer.fromCustomer(customer("Preventif"))
        // takeLast(6) dari IDPEL 12345678901 = "678901"
        assertEquals("INV/PLN/202610/678901", data.refNumber)
    }

    @Test
    fun `overload dokumen mengikuti pola cetak invoice tanpa menyentuh data billing`() {
        val base = BillNoticeRenderer.fromCustomer(
            customer("Korektif", bill = 60_000, admin = 2_550, denda = 3_000)
        )
        assertEquals(65_550L, base.total)  // 60.000 + 2.550 + 3.000
        val doc = BillNoticeRenderer.withDocumentOverloads(base, adminDoc = 5_000, dendaDoc = 8_000)
        assertEquals(5_000L, doc.adminBank)
        assertEquals(8_000L, doc.denda)
        // TOTAL dokumen = RP TAG PLN + ADMIN BANK dokumen + DENDA dokumen.
        assertEquals(73_000L, doc.total)
        // Data billing di objek dasar tidak berubah.
        assertEquals(2_550L, base.adminBank)
        assertEquals(3_000L, base.denda)
        assertEquals(65_550L, base.total)
    }

    @Test
    fun `formatDueDate menormalkan tanggal ke dd-MM-yyyy atau mengembalikan apa adanya`() {
        assertEquals("20-10-2026", BillNoticeRenderer.formatDueDate("2026-10-20"))
        assertEquals("20-10-2026", BillNoticeRenderer.formatDueDate("2026/10/20"))
        assertEquals("20-10-2026", BillNoticeRenderer.formatDueDate("20/10/2026"))
        assertEquals("20-10-2026", BillNoticeRenderer.formatDueDate("20-10-2026"))
        assertEquals("20-10-2026", BillNoticeRenderer.formatDueDate("20 Okt 2026"))
        assertEquals("-", BillNoticeRenderer.formatDueDate(null))
        assertEquals("-", BillNoticeRenderer.formatDueDate(""))
        assertEquals("-", BillNoticeRenderer.formatDueDate("-"))
    }
}
