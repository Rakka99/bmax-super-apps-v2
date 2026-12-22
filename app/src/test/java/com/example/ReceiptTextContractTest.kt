package com.example

import com.example.data.local.entity.PaymentEntity
import com.example.ui.screens.payment.InvoiceRenderer
import com.example.ui.screens.payment.InvoiceRenderer.buildReceiptHeaderText
import com.example.ui.screens.payment.InvoiceRenderer.buildReceiptText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak struk pembayaran tagihan listrik: dicetak sebagai TEKS ESC/POS
 * (bukan foto) dengan struktur baris mengikuti struk standar PLN, sehingga
 * hasil cetakan identik pada semua ukuran kertas (58 mm = 32 kolom,
 * 80 mm = 48 kolom).
 */
class ReceiptTextContractTest {

    private fun samplePayment() = PaymentEntity(
        transactionId = "2MUC25VS137D1A8484FEE42026120918",
        customerId = "535110734900",
        customerName = "ENCRI",
        address = "",
        billPeriod = "202609",
        billAmount = 408439L,
        penaltyAmount = 0L,
        adminFee = 6000L,
        totalAmount = 414439L,
        paymentMethod = "Tunai",
        paymentDate = "2026-09-18T21:45:45",
        billerId = "53511.wildan",
        billerName = "PVSI - KBSyariah",
        status = "SUCCESS"
    )

    @Test
    fun `body contains standard rows in order`() {
        val text = buildReceiptText(samplePayment(), "R1M/900 VA", "71602-71887", 32)
        val lines = text.lines()
        // Seluruh baris dicetak dengan ukuran normal (tidak ada marker double-height lagi).
        fun rowOf(label: String) = lines.first { it.startsWith(label) }

        assertTrue(rowOf("IDPEL").contains("535110734900"))
        assertTrue(rowOf("NAMA").contains("ENCRI"))
        assertTrue(rowOf("TARIF/DAYA").contains("R1M/900 VA"))
        assertTrue(rowOf("BL/TH").contains("SEP26"))
        // STAND METER kembali ke struk (spec Stand Meter §7) — DARI SUMBER TERVALIDASI:
        // `billings.stand_meter` → audit inquiry VALID (IDPEL + periode sama) → "Belum tersedia".
        // Larangan lama tetap berlaku: nilai meter TIDAK PERNAH dikarang, jadi baris ini selalu
        // berisi angka provider atau "Belum tersedia" — tidak pernah null/kosong.
        val meterLine = lines.first { it.startsWith("STAND METER") }
        assertTrue(
            "baris Stand Meter harus berisi nilai provider atau label Belum tersedia: '$meterLine'",
            meterLine.contains("00004055-00004097") || meterLine.contains("Belum tersedia")
        )
        assertFalse(meterLine.contains("null"))
        // Posisi kontrak: setelah BL/TH, sebelum rincian tagihan.
        assertTrue(lines.indexOf(meterLine) > lines.indexOfFirst { it.startsWith("BL/TH") })
        assertTrue(lines.indexOf(meterLine) < lines.indexOfFirst { it.startsWith("RP TAG PLN") })
        assertTrue(rowOf("RP TAG PLN").contains("Rp. 408.439"))
        // NO REF panjang (32 karakter) wajib melipat ke baris lanjutan di kolom
        // nilai — digabung antar baris harus tetap utuh.
        val idxRef = lines.indexOfFirst { it.startsWith("NO REF") }
        val refJoined = buildString {
            for (i in idxRef until lines.size) {
                val line = lines[i]
                if (i == idxRef) append(line.substringAfter(": "))
                else if (line.startsWith(" ")) append(line.trim()) else break
            }
        }
        assertTrue(refJoined.contains("2MUC25VS137D1A8484FEE42026120918"))
        assertTrue(rowOf("ADMIN BANK").contains("Rp. 6.000"))
        assertTrue(rowOf("TOTAL BAYAR").contains("Rp. 414.439"))
    }

    @Test
    fun `all text lines fit within printer columns for both paper sizes`() {
        // Kolom NO REF panjang harus melipat, tidak pernah melebihi lebar kolom.
        listOf(32, 48).forEach { cols ->
            val text = buildReceiptText(samplePayment(), "R1M/900 VA", "71602-71887", cols)
            text.lines().forEach { line ->
                assertTrue("lebar ${line.length} > $cols: '$line'", line.length <= cols)
            }
        }
    }

    @Test
    fun `mandatory closing messages present`() {
        val text = buildReceiptText(samplePayment(), "R1M/900 VA", "", 32)
        assertTrue(text.contains("PLN Menyatakan Struk Ini Sebagai"))
        assertTrue(text.contains("Bukti Pembayaran Yang Sah"))
        assertTrue(text.contains("Terima Kasih."))
        // Nama di bawah Terima Kasih kini PT PLN PERSERO (bukan nama biller).
        assertTrue(text.contains("PT PLN PERSERO"))
        assertFalse(text.contains("PVSI - KBSyariah"))
        assertTrue(text.contains("Informasi Hubungi Call Center"))
        assertTrue(text.contains("Hub PLN Terdekat"))
        assertTrue(text.contains("Download PLN Mobile"))
    }

    @Test
    fun `ekor struk memuat jejak pembayaran dari data transaksi`() {
        val payment = samplePayment()
        val trace = InvoiceRenderer.receiptFooterTrace(payment)
        assertEquals(
            "535110734900/2MUC25VS137D1A8484FEE42026120918/CH-0/20260918-21:45:45/18-09-2026-21:45:45/OL",
            trace
        )
        val text = buildReceiptText(payment, "R1M/900 VA", "71602-71887", 32)
        // Jejak dipotong per kolom printer; digabung kembali harus utuh.
        val joined = text.replace("\n", "")
        assertTrue("ekor struk harus tercetak", joined.contains(trace))
        assertTrue("struk harus ditutup jejak pembayaran", joined.endsWith(trace))
        assertFalse(
            "baris brand BMAX tidak boleh tercetak lagi",
            text.contains("Powered By BMAX", ignoreCase = true)
        )
        assertTrue(text.contains("Download PLN Mobile"))
        assertTrue(text.indexOf("Download PLN Mobile") < text.indexOf("CH-0/"))
    }

    @Test
    fun `header text matches existing template title`() {
        val header = buildReceiptHeaderText("PVSI - KBSyariah", 32)
        val lines = header.lines().filter { it.isNotBlank() }
        assertEquals(3, lines.size)
        assertTrue(lines[0].contains("BILLING MANAGEMENT PLN"))
        assertTrue(lines[1].contains("SUMEDANG KOTA"))
        // Judul dokumen = STRUK PEMBAYARAN TAGIHAN LISTRIK (lihat ReceiptStrukLayoutTest).
        assertTrue(lines[2].contains(InvoiceRenderer.RECEIPT_TITLE))
        // Satu baris kosong setelah judul = spasi judul ↔ data pelanggan.
        assertTrue(header.lines().last().isBlank())
    }

    @Test
    fun `header text mengikuti ULP petugas yang login`() {
        val header = buildReceiptHeaderText("PVSI - KBSyariah", 32, "TANJUNGSARI")
        val lines = header.lines().filter { it.isNotBlank() }
        assertEquals(3, lines.size)
        assertTrue(lines[1].contains("TANJUNGSARI"))
        assertFalse(lines[1].contains("SUMEDANG KOTA"))
    }

    @Test
    fun `period formatting falls back for non standard values`() {
        val payment = samplePayment().copy(billPeriod = "SEP26")
        val text = buildReceiptText(payment, "R1/450", "", 32)
        assertTrue(text.lines().first { it.startsWith("BL/TH") }.contains("SEP26"))
    }
}
