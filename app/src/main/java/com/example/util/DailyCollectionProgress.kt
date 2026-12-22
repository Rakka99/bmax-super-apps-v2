package com.example.util

import java.util.Calendar

/**
 * Kalkulator murni untuk strip "Pelunasan Hari Ini".
 *
 * Target harian diturunkan dari Target Saldo yang sudah ada, bukan target baru:
 *
 *   sisa awal hari = sisa ke target saat ini + pelunasan periode aktif hari ini
 *   target harian  = ceil(sisa awal hari / sisa hari menuju milestone)
 *
 * Pelunasan periode aktif ditambahkan kembali karena saldo berjalan sudah
 * berkurang oleh pembayaran hari ini. Dengan begitu target tidak mengecil di
 * tengah hari. Total pelunasan (semua periode) tetap boleh melebihi target.
 */
object DailyCollectionCalculator {

    /**
     * Sisa hari INKLUSIF sampai milestone. Tanggal 14 menuju tanggal 20 = 7 hari
     * (14, 15, 16, 17, 18, 19, 20). Tanggal target yang sudah lewat dijepit ke 1
     * agar tidak pernah terjadi pembagian nol.
     */
    fun remainingDaysInclusive(
        milestone: SaldoTargetMilestone,
        today: Calendar = Calendar.getInstance()
    ): Int {
        val lastDay = today.getActualMaximum(Calendar.DAY_OF_MONTH)
        val targetDay = (milestone.dayOfMonth ?: lastDay).coerceIn(1, lastDay)
        val currentDay = today.get(Calendar.DAY_OF_MONTH)
        return (targetDay - currentDay + 1).coerceAtLeast(1)
    }

    /**
     * Target harian Rupiah. Mengembalikan 0 bila saldo sudah di bawah target dan
     * tidak ada pelunasan hari ini (target dianggap tercapai).
     */
    fun targetForToday(
        sisaKeTarget: Long,
        collectedCurrentPeriod: Long,
        remainingDays: Int
    ): Long {
        val startOfDaySisa = sisaKeTarget.coerceAtLeast(0L) +
            collectedCurrentPeriod.coerceAtLeast(0L)
        if (startOfDaySisa <= 0L) return 0L
        val days = remainingDays.coerceAtLeast(1)
        // Ceiling: target tidak boleh lebih rendah dari kebutuhan sebenarnya.
        return (startOfDaySisa + days - 1L) / days
    }

    /** Persentase capaian terhadap target; null bila target belum tersedia/0. */
    fun progressPercent(collectedTotal: Long, targetAmount: Long): Double? {
        if (targetAmount <= 0L) return null
        return collectedTotal.coerceAtLeast(0L).toDouble() /
            targetAmount.toDouble() * 100.0
    }

    /** Fraksi progress bar 0..1; label persentase tetap memakai nilai asli. */
    fun progressFraction(collectedTotal: Long, targetAmount: Long): Float? {
        val percent = progressPercent(collectedTotal, targetAmount) ?: return null
        return (percent / 100.0).toFloat().coerceIn(0f, 1f)
    }
}
