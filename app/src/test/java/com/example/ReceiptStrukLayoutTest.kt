package com.example

import com.example.data.local.entity.PaymentEntity
import com.example.ui.screens.payment.InvoiceRenderer
import com.example.ui.screens.payment.InvoiceRenderer.buildReceiptHeaderText
import com.example.ui.screens.payment.InvoiceRenderer.buildReceiptText
import com.example.ui.screens.printer.BluetoothPrinterManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak TAMPILAN struk pembayaran tagihan listrik sesuai permintaan biller:
 *
 * 1) Judul dokumen = "STRUK PEMBAYARAN TAGIHAN LISTRIK" (bukan lagi "REKENING TAGIHAN LISTRIK").
 * 2) Ada satu baris kosong antara judul dan baris data pelanggan pertama (IDPEL), sehingga judul
 *    tidak menempel pada data pelanggan.
 * 3) ADMIN BANK dan TOTAL BAYAR dicetak dengan UKURAN HURUF NORMAL — tidak ada lagi marker
 *    double-height (maupun QR/barcode) di bagian bawah struk.
 * 4) Struk ditutup ekor struk: baris jejak pembayaran bergaya mesin EDC
 *    (setelah baris penutup "Download PLN Mobile"), tanpa baris brand.
 *
 * Semua nilai di file ini DATA UJI, bukan data produksi. Tidak ada panggilan jaringan.
 */
class ReceiptStrukLayoutTest {

    private fun samplePayment() = PaymentEntity(
        transactionId = "INV/PLN/202610/183402",
        customerId = "535110183402",
        customerName = "JUNAEDI",
        address = "KP CIBATU",
        billPeriod = "202610",
        billAmount = 24_460L,
        penaltyAmount = 0L,
        adminFee = 0L,
        totalAmount = 24_460L,
        paymentMethod = "Tunai",
        paymentDate = "2026-10-11T09:00:00",
        billerId = "53511.wildan",
        billerName = "PVSI - KBSyariah",
        status = "SUCCESS"
    )

    private fun receiptLines(columns: Int = 32): List<String> =
        (buildReceiptHeaderText("PVSI - KBSyariah", columns) +
            buildReceiptText(samplePayment(), "R1/450", "", columns)).lines()

    // ---------------------------------------------------------------------------------
    // 1) JUDUL DOKUMEN
    // ---------------------------------------------------------------------------------
    @Test
    fun `judul struk memakai kalimat struk pembayaran tagihan listrik`() {
        val lines = receiptLines()
        assertTrue(
            "judul struk tidak ditemukan",
            lines.any { it.trim() == InvoiceRenderer.RECEIPT_TITLE }
        )
        assertEquals("STRUK PEMBAYARAN TAGIHAN LISTRIK", InvoiceRenderer.RECEIPT_TITLE)
        assertFalse(
            "judul lama masih tercetak",
            lines.any { it.contains("REKENING TAGIHAN LISTRIK") }
        )
    }

    // ---------------------------------------------------------------------------------
    // 2) SPASI JUDUL ↔ DATA PELANGGAN
    // ---------------------------------------------------------------------------------
    @Test
    fun `ada satu baris kosong antara judul dan baris IDPEL`() {
        val lines = receiptLines()
        val titleIndex = lines.indexOfFirst { it.trim() == InvoiceRenderer.RECEIPT_TITLE }
        assertTrue("baris judul harus ada", titleIndex >= 0)
        assertTrue("baris setelah judul harus KOSONG (spasi judul ↔ data)", lines[titleIndex + 1].isBlank())
        val firstData = lines.drop(titleIndex + 1).firstOrNull { it.isNotBlank() }.orEmpty()
        assertTrue("baris data pertama harus IDPEL, bukan menempel di judul: '$firstData'", firstData.startsWith("IDPEL"))
    }

    // ---------------------------------------------------------------------------------
    // 3) ADMIN BANK & TOTAL BAYAR UKURAN NORMAL
    // ---------------------------------------------------------------------------------
    @Test
    fun `admin bank dan total bayar memakai lebar kolom yang sama dengan baris lain`() {
        val lines = receiptLines()
        val admin = lines.first { it.startsWith("ADMIN BANK") }
        val total = lines.first { it.startsWith("TOTAL BAYAR") }
        // Label + titik dua + spasi harus sama panjang: tidak ada baris yang diperbesar.
        assertEquals(admin.substringBefore(":").length, total.substringBefore(":").length)
        assertTrue(admin.contains("Rp. 0"))
        assertTrue(total.contains("Rp. 24.460"))
    }

    @Test
    fun `tidak ada marker double-height atau barcode di struk`() {
        val lines = receiptLines(32) + receiptLines(48)
        lines.forEach { line ->
            assertFalse("marker double-height tidak boleh ada: '$line'", line.contains('\u0001'))
            assertFalse("marker double-height tidak boleh ada: '$line'", line.contains('\u0002'))
            assertFalse("marker barcode/QR tidak boleh ada: '$line'", line.contains('\u0003'))
            assertFalse("marker barcode/QR tidak boleh ada: '$line'", line.contains('\u0004'))
        }
    }

    @Test
    fun `opsi cetak total bayar huruf besar sudah tidak ada`() {
        val methods = BluetoothPrinterManager::class.java.declaredMethods.map { it.name }
        assertFalse("getBigTotal masih ada di printer manager", methods.contains("getBigTotal"))
        assertFalse("setBigTotal masih ada di printer manager", methods.contains("setBigTotal"))
    }

    // ---------------------------------------------------------------------------------
    // 4) PENUTUP STRUK
    // ---------------------------------------------------------------------------------
    @Test
    fun `struk berakhir dengan ekor struk setelah baris penutup`() {
        val lines = receiptLines(32).filter { it.isNotBlank() }.map { it.trim() }
        val last = lines.last()
        assertTrue("baris terakhir harus potongan terakhir jejak pembayaran: '$last'", last.endsWith("/OL"))
        assertFalse(
            "baris brand BMAX tidak boleh tercetak lagi",
            lines.any { it.contains("Powered By BMAX", ignoreCase = true) }
        )
        // Jejak pembayaran adalah penutup struk, sesudah baris penutup.
        val traceIndex = lines.lastIndex
        assertTrue(
            "ekor struk harus setelah penutup Download PLN Mobile",
            lines.indexOfFirst { it.contains("Download PLN Mobile") } < traceIndex
        )
        // Isi jejak memakai data pembayaran, bukan nomor contoh.
        val joined = lines.subList((traceIndex - 5).coerceAtLeast(0), traceIndex + 1).joinToString("")
        assertTrue("jejak harus memuat IDPEL transaksi: '$joined'", joined.contains("535110183402"))
        assertTrue("jejak harus memuat NO REF transaksi: '$joined'", joined.contains("INV/PLN/202610/183402"))
    }

    @Test
    fun `semua baris tetap muat pada kolom printer 58 dan 80 mm`() {
        listOf(32, 48).forEach { cols ->
            receiptLines(cols).forEach { line ->
                assertTrue("lebar ${line.length} > $cols: '$line'", line.length <= cols)
            }
        }
    }
}
