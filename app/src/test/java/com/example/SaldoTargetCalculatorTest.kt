package com.example

import com.example.util.SaldoTargetCalculator
import com.example.util.SaldoTargetInput
import com.example.util.SaldoTargetMilestone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regresi formula TARGET SALDO dari contoh laporan:
 *
 *   APEP EMAT saldo awal Rp 152.723.797
 *   tgl 20  saldo berjalan Rp 34.926.727 -> target Rp 30.150.688, sisa Rp 4.776.039, 96,10%
 *   tgl 25  saldo berjalan Rp 23.731.721 -> target Rp 22.971.953, sisa Rp   759.768, 99,41%
 *   akhir   saldo berjalan Rp 10.361.203 -> target Rp    775.303, sisa Rp 9.585.900, 93,69%
 */
class SaldoTargetCalculatorTest {

    private fun apep() = SaldoTargetInput(
        id = "apep",
        name = "APEP EMAT",
        rank = 1,
        billingCount = 1_481,
        saldoAwal = 152_723_797L,
        saldoBerjalan = 34_926_727L
    )

    @Test
    fun `target tanggal 20 sesuai contoh APEP`() {
        val result = SaldoTargetCalculator.calculate(apep(), SaldoTargetMilestone.TGL_20)

        assertEquals(30_150_688L, result.targetSaldo)
        assertEquals(4_776_039L, result.sisaKeTarget)
        assertEquals(96.10, result.progressPct, 0.01)
    }

    @Test
    fun `target tanggal 25 dan akhir bulan memakai saldo berjalan masing masing`() {
        val tgl25 = SaldoTargetCalculator.calculate(
            apep().copy(saldoBerjalan = 23_731_721L),
            SaldoTargetMilestone.TGL_25
        )
        assertEquals(22_971_953L, tgl25.targetSaldo)
        assertEquals(759_768L, tgl25.sisaKeTarget)
        assertEquals(99.41, tgl25.progressPct, 0.01)

        val akhirBulan = SaldoTargetCalculator.calculate(
            apep().copy(saldoBerjalan = 10_361_203L),
            SaldoTargetMilestone.AKHIR_BULAN
        )
        assertEquals(775_303L, akhirBulan.targetSaldo)
        assertEquals(9_585_900L, akhirBulan.sisaKeTarget)
        assertEquals(93.69, akhirBulan.progressPct, 0.01)
    }

    @Test
    fun `progres di atas seratus persen dipertahankan`() {
        val input = apep().copy(saldoBerjalan = 20_000_000L)
        val result = SaldoTargetCalculator.calculate(input, SaldoTargetMilestone.TGL_20)

        assertTrue("capaian melebihi target harus tetap terlihat", result.progressPct > 100.0)
        assertTrue("sisa ke target menjadi negatif", result.sisaKeTarget < 0L)
    }

    @Test
    fun `total memakai penjumlahan target per petugas`() {
        val rows = SaldoTargetCalculator.calculateRows(
            listOf(
                apep(),
                apep().copy(
                    id = "risna",
                    name = "RISNA PEBRIAN",
                    rank = 2,
                    saldoAwal = 125_281_054L,
                    saldoBerjalan = 25_162_850L
                )
            ),
            SaldoTargetMilestone.TGL_20
        )
        val summary = SaldoTargetCalculator.summarize(rows)

        requireNotNull(summary)
        assertEquals(278_004_851L, summary.saldoAwal)
        assertEquals(60_089_577L, summary.saldoBerjalan)
        assertEquals(54_883_638L, summary.targetSaldo)
        assertEquals(5_205_939L, summary.sisaKeTarget)
        assertTrue(summary.progressPct > 95.0)
    }

    @Test
    fun `saldo kosong tidak menghasilkan target palsu`() {
        val result = SaldoTargetCalculator.calculate(
            SaldoTargetInput(id = "0", name = "-", saldoAwal = 0L, saldoBerjalan = 0L),
            SaldoTargetMilestone.TGL_20
        )
        assertEquals(0L, result.targetSaldo)
        assertEquals(0L, result.sisaKeTarget)
        assertEquals(0.0, result.progressPct, 0.0)
        assertNull(SaldoTargetCalculator.summarize(emptyList()))
    }

    @Test
    fun `default milestone mengikuti tanggal berjalan`() {
        assertEquals(SaldoTargetMilestone.TGL_20, SaldoTargetMilestone.defaultFor(1))
        assertEquals(SaldoTargetMilestone.TGL_20, SaldoTargetMilestone.defaultFor(20))
        assertEquals(SaldoTargetMilestone.TGL_25, SaldoTargetMilestone.defaultFor(21))
        assertEquals(SaldoTargetMilestone.TGL_25, SaldoTargetMilestone.defaultFor(25))
        assertEquals(SaldoTargetMilestone.AKHIR_BULAN, SaldoTargetMilestone.defaultFor(26))
        assertEquals(SaldoTargetMilestone.AKHIR_BULAN, SaldoTargetMilestone.defaultFor(31))
    }

    @Test
    fun `label tanggal target mengikuti periode`() {
        assertEquals("20 Okt 2026", SaldoTargetMilestone.TGL_20.targetDateLabel("202610"))
        assertEquals("25 Okt 2026", SaldoTargetMilestone.TGL_25.targetDateLabel("202610"))
        assertEquals("31 Okt 2026", SaldoTargetMilestone.AKHIR_BULAN.targetDateLabel("202610"))
    }
}
