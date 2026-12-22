package com.example.util

import java.util.Locale

/**
 * Helper periode billing (format `YYYYMM`) untuk navigasi bulan sebelumnya dan label UI.
 * Murni perhitungan tanggal — tidak membaca database dan tidak mengarang periode.
 */
object BillingPeriod {

    private val PERIOD_REGEX = Regex("^\\d{6}$")

    /** True bila [period] berbentuk YYYYMM dengan bulan 1..12. */
    fun isValid(period: String?): Boolean {
        val clean = period?.trim().orEmpty()
        if (!PERIOD_REGEX.matches(clean)) return false
        val month = clean.substring(4, 6).toIntOrNull() ?: return false
        return month in 1..12
    }

    /** Periode tepat sebelumnya (`202601` → `202512`); null bila format tidak sah. */
    fun previous(period: String?): String? {
        val clean = period?.trim().orEmpty()
        if (!isValid(clean)) return null
        val year = clean.substring(0, 4).toInt()
        val month = clean.substring(4, 6).toInt()
        val previousYear = if (month == 1) year - 1 else year
        val previousMonth = if (month == 1) 12 else month - 1
        return "%04d%02d".format(Locale.ROOT, previousYear, previousMonth)
    }

    /** `202612` → `Desember 2026`. Periode tidak sah dikembalikan apa adanya. */
    fun label(period: String?): String {
        val clean = period?.trim().orEmpty()
        if (!isValid(clean)) return clean
        val month = clean.substring(4, 6).toInt()
        val year = clean.substring(0, 4)
        return "${monthName(month)} $year"
    }

    /** `202612` → `Des 2026` (label ringkas untuk chip/kartu). */
    fun shortLabel(period: String?): String {
        val clean = period?.trim().orEmpty()
        if (!isValid(clean)) return clean
        val month = clean.substring(4, 6).toInt()
        val year = clean.substring(0, 4)
        return "${shortMonthName(month)} $year"
    }

    /** `202612` → `Des 26` (label sangat ringkas). */
    fun tinyLabel(period: String?): String {
        val clean = period?.trim().orEmpty()
        if (!isValid(clean)) return clean
        val month = clean.substring(4, 6).toInt()
        val year = clean.substring(2, 4)
        return "${shortMonthName(month)} $year"
    }

    private fun monthName(month: Int): String = when (month) {
        1 -> "Januari"
        2 -> "Februari"
        3 -> "Maret"
        4 -> "April"
        5 -> "Mei"
        6 -> "Juni"
        7 -> "Juli"
        8 -> "Agustus"
        9 -> "September"
        10 -> "Oktober"
        11 -> "November"
        12 -> "Desember"
        else -> ""
    }

    private fun shortMonthName(month: Int): String = when (month) {
        1 -> "Jan"
        2 -> "Feb"
        3 -> "Mar"
        4 -> "Apr"
        5 -> "Mei"
        6 -> "Jun"
        7 -> "Jul"
        8 -> "Agu"
        9 -> "Sep"
        10 -> "Okt"
        11 -> "Nov"
        12 -> "Des"
        else -> ""
    }
}
