package com.example.data.repository

/**
 * Ringkasan pelunasan HARI INI untuk dashboard Android.
 *
 * Kontrak:
 * - [paidAmount] / [paidCount] adalah TOTAL semua periode, termasuk periode lama
 *   dan IRISAN 2/3/4 bulan.
 * - [currentPeriodAmount] / [currentPeriodCount] hanya rincian periode aktif,
 *   bukan filter total.
 * - [oldPeriodAmount] / [oldPeriodCount] adalah bagian periode lama.
 * - Rincian bulan (2/3/4) memakai `billings.period_months`.
 */
data class DailyCollectionSummary(
    val activePeriod: String = "",
    val paidAmount: Long = 0,
    val paidCount: Long = 0,
    val paidCustomers: Long = 0,
    val currentPeriodAmount: Long = 0,
    val currentPeriodCount: Long = 0,
    val oldPeriodAmount: Long = 0,
    val oldPeriodCount: Long = 0,
    val twoMonthAmount: Long = 0,
    val twoMonthCount: Long = 0,
    val threeMonthAmount: Long = 0,
    val threeMonthCount: Long = 0,
    val fourMonthAmount: Long = 0,
    val fourMonthCount: Long = 0,
    val irisanAmount: Long = 0,
    val irisanCount: Long = 0
) {
    val hasPayments: Boolean
        get() = paidCount > 0 || paidAmount > 0

    val hasOldPeriod: Boolean
        get() = oldPeriodCount > 0 || oldPeriodAmount > 0

    val hasTwoMonth: Boolean
        get() = twoMonthCount > 0 || twoMonthAmount > 0

    val hasThreeMonth: Boolean
        get() = threeMonthCount > 0 || threeMonthAmount > 0

    val hasFourMonth: Boolean
        get() = fourMonthCount > 0 || fourMonthAmount > 0

    val hasMonthBreakdown: Boolean
        get() = hasTwoMonth || hasThreeMonth || hasFourMonth
}
