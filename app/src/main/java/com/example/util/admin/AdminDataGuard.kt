package com.example.util.admin

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Penjaga data sintetis uji CRUD agar tidak pernah tampil di dashboard produksi.
 *
 * Penanda yang diabaikan:
 *  - IDPEL berawalan `UJI`
 *  - periode `209912`
 *  - periode setelah bulan berjalan (termasuk periode masa depan lain)
 */
object AdminDataGuard {
    const val TEST_PERIOD = "209912"

    private val PERIOD = Regex("^\\d{6}$")

    fun isTestIdpel(value: String): Boolean =
        value.trim().startsWith("UJI", ignoreCase = true)

    fun isTestPeriod(value: String?): Boolean =
        value?.trim() == TEST_PERIOD

    fun currentPeriod(): String =
        SimpleDateFormat("yyyyMM", Locale.US).format(Date())

    fun isDisplayablePeriod(value: String?): Boolean {
        val period = value?.trim().orEmpty()
        if (!PERIOD.matches(period) || isTestPeriod(period)) return false
        return period <= currentPeriod()
    }

    /** Baris tanpa periode tetap ditampilkan; penanda uji/periode masa depan dibuang. */
    fun isDisplayableRow(idpel: String, period: String?): Boolean {
        if (isTestIdpel(idpel) || isTestPeriod(period)) return false
        val clean = period?.trim().orEmpty()
        return clean.isBlank() || isDisplayablePeriod(clean)
    }
}
