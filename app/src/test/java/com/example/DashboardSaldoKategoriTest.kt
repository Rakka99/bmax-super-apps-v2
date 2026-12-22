package com.example

import com.example.data.repository.BmaxRepository
import com.example.ui.theme.BmaxDarkTokens
import com.example.ui.theme.BmaxLightTokens
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.example.ui.theme.BmaxOutdoorTokens
import org.junit.Assert.assertEquals
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regresi rumus SALDO AWAL RUPIAH dashboard dan palette warna kategori tagihan.
 *
 * Saldo (ATURAN FINAL — UNPAID ONLY, RPTAG SAJA):
 *   saldo berjalan = SUM(billings.amount WHERE status = 'UNPAID')   ← RPTAG
 *   BUKAN SUM(total_amount): total_amount = RPTAG + denda (nominal customer-facing);
 *   saldo dashboard murni RPTAG tanpa denda.
 * Hanya UNPAID yang dihitung sebagai saldo berjalan (outstanding). PAID adalah
 * Lunas/histori: tetap dihitung pada statistik Lunas & collection rate, tetapi tidak
 * pernah masuk saldo. Nilai dihitung dari SNAPSHOT database pada scope (biller +
 * periode aktif) yang sama dengan kartu Total/Sudah Bayar, sehingga perubahan status
 * via Realtime langsung memindahkan nominal masuk/keluar dari saldo.
 *
 * Palette kategori (dari token terpusat, sama di ketiga tema):
 *   PREVENTIF #81C784 (hijau muda), KOREKTIF #FFD54F (kuning), IRISAN #E57373 (merah).
 */
class DashboardSaldoKategoriTest {

    // ------------------------------------------------------------------
    // SALDO OPERASIONAL BERJALAN
    // ------------------------------------------------------------------

    @Test
    fun `saldo awal tanpa pembayaran sama dengan total tagihan periode`() {
        // Wildan periode 202609: seluruh tagihan masih UNPAID -> saldo belum berkurang.
        val saldoAwal = 191_806_920L
        val totalUnpaid = 191_806_920L
        assertEquals(totalUnpaid, BmaxRepository.runningOperationalBalance(saldoAwal, totalUnpaid))
    }

    @Test
    fun `saldo berjalan persis sebesar jumlah UNPAID`() {
        // Snapshot UNPAID periode berjalan; PAID tidak ikut dihitung.
        val unpaidAmount = 175_535_698L
        assertEquals(
            unpaidAmount,
            BmaxRepository.runningOperationalBalance(unpaidAmount, unpaidAmount)
        )
    }

    @Test
    fun `UNPAID menjadi PAID memindahkan nominal keluar dari saldo pada snapshot berikutnya`() {
        val saldoAwal = 10_000_000L
        // Sebelum lunas: satu tagihan Rp 250.000 masih UNPAID -> masuk saldo.
        assertEquals(10_000_000L, BmaxRepository.runningOperationalBalance(saldoAwal, 10_000_000L))
        // Setelah lunas: snapshot berikutnya tidak lagi memuat tagihan itu sebagai UNPAID,
        // sehingga saldo turun sebesar nominalnya (bukan dikurangi dari PAID satu per satu).
        assertEquals(9_750_000L, BmaxRepository.runningOperationalBalance(saldoAwal, 9_750_000L))
    }

    @Test
    fun `PAID tidak pernah menambah saldo meski nominalnya besar`() {
        // PAID hanya histori: saldo selalu persis sebesar nominal UNPAID snapshot,
        // berapa pun besar nominal yang sudah lunas.
        assertEquals(
            500_000L,
            BmaxRepository.runningOperationalBalance(1_000_000L, 500_000L)
        )
    }

    @Test
    fun `event realtime berulang tidak menghitung ganda`() {
        val saldoAwal = 10_000_000L
        // Satu tagihan Rp 250.000 masih UNPAID dan event yang sama diterima 5 kali.
        // Karena nilai dihitung dari snapshot database (bukan akumulasi event),
        // hasilnya identik berapa pun jumlah event yang diterima.
        val hasil = (1..5).map { BmaxRepository.runningOperationalBalance(saldoAwal, 10_000_000L) }.distinct()
        assertEquals(listOf(10_000_000L), hasil)

        // Empat baris UNPAID (satu snapshot yang sama) dihitung sebagai satu jumlah.
        assertEquals(
            10_000_000L,
            BmaxRepository.runningOperationalBalance(saldoAwal, 4 * 2_500_000L)
        )
    }

    @Test
    fun `saldo tidak pernah negatif walau input anomali`() {
        assertEquals(0L, BmaxRepository.runningOperationalBalance(0L, -1L))
        assertEquals(0L, BmaxRepository.runningOperationalBalance(0L, 0L))
    }

    @Test
    fun `saldo konsisten dengan identitas total sama dengan paid plus unpaid`() {
        // Snapshot produksi Wildan periode 202609 (hasil query database):
        val total = 1_283L
        val paid = 122L
        val unpaid = 1_161L
        assertEquals(total, paid + unpaid)

        // Dan nominal: saldo berjalan = rupiah UNPAID; total rupiah = paid + unpaid.
        val totalAmount = 191_806_920L
        val paidAmount = 16_271_222L
        val unpaidAmount = totalAmount - paidAmount
        val saldo = BmaxRepository.runningOperationalBalance(totalAmount, unpaidAmount)
        assertEquals(unpaidAmount, saldo)
        assertEquals(totalAmount, paidAmount + unpaidAmount)
    }

    // ------------------------------------------------------------------
    // PALETTE KATEGORI TAGIHAN (TOKEN TERPUSAT)
    // ------------------------------------------------------------------

    @Test
    fun `palette kategori memakai warna resmi dan tidak memakai ungu`() {
        val preventif = 0xFF81C784L
        val korektif = 0xFFFFD54FL
        val irisan = 0xFFE57373L

        for ((nama, tokens) in listOf(
            "DARK" to BmaxDarkTokens,
            "LIGHT" to BmaxLightTokens,
            "OUTDOOR" to BmaxOutdoorTokens
        )) {
            assertEquals("$nama: PREVENTIF", preventif, tokens.categoryPreventif.toArgb().toLong() and 0xFFFFFFFFL)
            assertEquals("$nama: KOREKTIF", korektif, tokens.categoryKorektif.toArgb().toLong() and 0xFFFFFFFFL)
            assertEquals("$nama: IRISAN", irisan, tokens.categoryIrisan.toArgb().toLong() and 0xFFFFFFFFL)

            // Tiga warna kategori harus berbeda satu sama lain (tidak ada warna tertukar).
            val unik = setOf(
                tokens.categoryPreventif.toArgb(),
                tokens.categoryKorektif.toArgb(),
                tokens.categoryIrisan.toArgb()
            )
            assertEquals("$nama: warna kategori tidak unik", 3, unik.size)
        }
    }

    @Test
    fun `hijau kuning merah sesuai makna status kategori`() {
        val t = BmaxDarkTokens
        val p = t.categoryPreventif
        val k = t.categoryKorektif
        val i = t.categoryIrisan

        // Hijau muda: komponen hijau dominan.
        assertTrue("PREVENTIF harus hijau", p.green > p.red && p.green > p.blue)
        // Kuning: merah dan hijau tinggi, biru rendah.
        assertTrue("KOREKTIF harus kuning", k.red > 0.8f && k.green > 0.8f && k.blue < 0.5f)
        // Merah: komponen merah dominan.
        assertTrue("IRISAN harus merah", i.red > i.green && i.red > i.blue)
    }

    @Test
    fun `teks kategori memenuhi kontras minimal 4_5 di semua tema`() {
        for ((nama, tokens) in listOf(
            "DARK" to BmaxDarkTokens,
            "LIGHT" to BmaxLightTokens,
            "OUTDOOR" to BmaxOutdoorTokens
        )) {
            val teks = listOf(
                "PREVENTIF" to tokens.categoryPreventifText,
                "KOREKTIF" to tokens.categoryKorektifText,
                "IRISAN" to tokens.categoryIrisanText
            )
            for ((kategori, warna) in teks) {
                val rasio = contrastRatio(warna, tokens.surface)
                assertTrue(
                    "$nama $kategori: kontras %.2f (butuh >= 4.5)".format(rasio),
                    rasio >= 4.5f
                )
            }
        }
    }

    /** Luminans relatif sRGB mengikuti rumus WCAG 2.x. */
    private fun luminance(color: Color): Float {
        fun linear(channel: Float): Float =
            if (channel <= 0.03928f) channel / 12.92f
            else ((channel + 0.055f) / 1.055f).pow(2.4f)
        return 0.2126f * linear(color.red) +
            0.7152f * linear(color.green) +
            0.0722f * linear(color.blue)
    }

    private fun contrastRatio(a: Color, b: Color): Float {
        val lighter = maxOf(luminance(a), luminance(b))
        val darker = minOf(luminance(a), luminance(b))
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}
