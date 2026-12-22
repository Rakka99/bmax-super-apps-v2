package com.example.data.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Satu baris RPC `app_daily_collection_summary` (phase 117).
 *
 * Semua nominal memakai RPTAG (`billings.amount`) dan sudah mencakup seluruh
 * periode, termasuk periode lama serta IRISAN 2/3/4 bulan. `current_period_*`
 * hanya dipakai untuk memisahkan rincian, bukan untuk mengeluarkan baris dari
 * total.
 */
@Serializable
data class DailyCollectionSummaryDto(
    @SerialName("paid_amount") val paidAmount: Double = 0.0,
    @SerialName("paid_count") val paidCount: Long = 0,
    @SerialName("paid_customers") val paidCustomers: Long = 0,
    @SerialName("current_period_amount") val currentPeriodAmount: Double = 0.0,
    @SerialName("current_period_count") val currentPeriodCount: Long = 0,
    @SerialName("old_period_amount") val oldPeriodAmount: Double = 0.0,
    @SerialName("old_period_count") val oldPeriodCount: Long = 0,
    @SerialName("two_month_amount") val twoMonthAmount: Double = 0.0,
    @SerialName("two_month_count") val twoMonthCount: Long = 0,
    @SerialName("three_month_amount") val threeMonthAmount: Double = 0.0,
    @SerialName("three_month_count") val threeMonthCount: Long = 0,
    @SerialName("four_month_amount") val fourMonthAmount: Double = 0.0,
    @SerialName("four_month_count") val fourMonthCount: Long = 0,
    @SerialName("irisan_amount") val irisanAmount: Double = 0.0,
    @SerialName("irisan_count") val irisanCount: Long = 0
)
