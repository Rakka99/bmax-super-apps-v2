package com.example.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Milestone pencapaian saldo yang dipakai pada laporan operasional.
 *
 * Rasio diambil dari tiga contoh laporan:
 *   target saldo / saldo awal = 19,7419713%  (tanggal 20)
 *                               15,0415020%  (tanggal 25)
 *                                0,5076507%  (akhir bulan)
 *
 * Ketiga rasio konsisten untuk seluruh petugas pada contoh (selisih hanya pembulatan
 * rupiah). Nilai ini adalah kebijakan target, bukan hasil pembagian tanggal biasa.
 */
enum class SaldoTargetMilestone(
    val title: String,
    val shortLabel: String,
    val dayOfMonth: Int?,
    val residualRate: Double
) {
    TGL_20("Pencapaian tanggal 20", "TGL 20", 20, 0.197419713),
    TGL_25("Pencapaian tanggal 25", "TGL 25", 25, 0.150415020),
    AKHIR_BULAN("Pencapaian akhir bulan", "AKHIR BLN", null, 0.005076507);

    /**
     * Tanggal target dalam format "20 Okt 2026" mengikuti periode [period] (yyyyMM).
     * Menggunakan Calendar/SimpleDateFormat agar tidak membutuhkan desugaring java.time.
     */
    fun targetDateLabel(period: String): String {
        val parser = SimpleDateFormat("yyyyMM", Locale.US).apply { isLenient = false }
        val parsed = runCatching { parser.parse(period) }.getOrNull() ?: return shortLabel
        val calendar = Calendar.getInstance().apply { time = parsed }
        val day = dayOfMonth ?: calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
        calendar.set(Calendar.DAY_OF_MONTH, day)
        val formatter = SimpleDateFormat("d MMM yyyy", Locale("id", "ID"))
        return formatter.format(calendar.time)
    }

    companion object {
        /** Milestone yang paling relevan untuk hari ini; tanggal 20/25 tetap menjadi batas. */
        fun defaultFor(dayOfMonth: Int): SaldoTargetMilestone = when {
            dayOfMonth <= 20 -> TGL_20
            dayOfMonth <= 25 -> TGL_25
            else -> AKHIR_BULAN
        }

        fun defaultToday(): SaldoTargetMilestone =
            defaultFor(Calendar.getInstance().get(Calendar.DAY_OF_MONTH))
    }
}

/** Satu baris petugas yang akan dihitung target dan progresnya. */
data class SaldoTargetInput(
    val id: String,
    val name: String,
    val rank: Int = 0,
    val billingCount: Long = 0,
    /** Total RPTAG awal periode = saldo awal. */
    val saldoAwal: Long,
    /** RPTAG yang masih belum dibayar = saldo berjalan. */
    val saldoBerjalan: Long
)

/** Hasil hitung satu petugas pada satu milestone. */
data class SaldoTargetResult(
    val input: SaldoTargetInput,
    val targetSaldo: Long,
    val sisaKeTarget: Long,
    val progressPct: Double
)

/** Ringkasan total seluruh petugas pada milestone terpilih. */
data class SaldoTargetSummary(
    val saldoAwal: Long,
    val saldoBerjalan: Long,
    val targetSaldo: Long,
    val sisaKeTarget: Long,
    val progressPct: Double
)

/**
 * Kalkulator target saldo yang murni dan deterministik agar dapat diuji tanpa Android.
 *
 * Rumus:
 *   target saldo  = round(saldo awal × rasio sisa target)
 *   sisa ke target = saldo berjalan − target saldo
 *   progres        = (saldo awal − saldo berjalan) / (saldo awal − target saldo) × 100%
 *
 * Progres sengaja TIDAK dibatasi 100%; contoh laporan memperbolehkan capaian di atas
 * target (mis. 103,85%) dan di bawah 0% ditampilkan sebagai 0%.
 */
object SaldoTargetCalculator {

    fun targetSaldo(saldoAwal: Long, milestone: SaldoTargetMilestone): Long {
        if (saldoAwal <= 0L) return 0L
        return (saldoAwal * milestone.residualRate)
            .roundToLong()
            .coerceIn(0L, saldoAwal)
    }

    fun calculate(input: SaldoTargetInput, milestone: SaldoTargetMilestone): SaldoTargetResult {
        val target = targetSaldo(input.saldoAwal, milestone)
        val reductionTarget = (input.saldoAwal - target).coerceAtLeast(0L)
        val achieved = (input.saldoAwal - input.saldoBerjalan).coerceAtLeast(0L)
        val progress = if (reductionTarget > 0L) {
            achieved.toDouble() / reductionTarget.toDouble() * 100.0
        } else {
            0.0
        }
        return SaldoTargetResult(
            input = input,
            targetSaldo = target,
            sisaKeTarget = input.saldoBerjalan - target,
            progressPct = progress
        )
    }

    fun calculateRows(
        inputs: List<SaldoTargetInput>,
        milestone: SaldoTargetMilestone
    ): List<SaldoTargetResult> = inputs.map { calculate(it, milestone) }

    /**
     * Total dihitung dari jumlah baris, bukan dari satu saldo awal gabungan, supaya
     * pembulatan target per petugas tetap sama dengan tabel contoh.
     */
    fun summarize(rows: List<SaldoTargetResult>): SaldoTargetSummary? {
        if (rows.isEmpty()) return null
        val saldoAwal = rows.sumOf { it.input.saldoAwal }
        val saldoBerjalan = rows.sumOf { it.input.saldoBerjalan }
        val targetSaldo = rows.sumOf { it.targetSaldo }
        val reductionTarget = (saldoAwal - targetSaldo).coerceAtLeast(0L)
        val achieved = (saldoAwal - saldoBerjalan).coerceAtLeast(0L)
        val progress = if (reductionTarget > 0L) {
            achieved.toDouble() / reductionTarget.toDouble() * 100.0
        } else {
            0.0
        }
        return SaldoTargetSummary(
            saldoAwal = saldoAwal,
            saldoBerjalan = saldoBerjalan,
            targetSaldo = targetSaldo,
            sisaKeTarget = saldoBerjalan - targetSaldo,
            progressPct = progress
        )
    }
}
