package com.example.data.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class BillingMonitoringSummaryDto(
    @SerialName("current_total") val currentTotal: Double = 0.0,
    @SerialName("previous_total") val previousTotal: Double = 0.0,
    @SerialName("difference") val difference: Double = 0.0,
    @SerialName("percentage") val percentage: Double = 0.0,
    
    @SerialName("current_customers") val currentCustomers: Long = 0,
    @SerialName("previous_customers") val previousCustomers: Long = 0,
    @SerialName("customer_difference") val customerDifference: Long = 0,
    @SerialName("customer_percentage") val customerPercentage: Double = 0.0,
    
    @SerialName("current_paid") val currentPaid: Double = 0.0,
    @SerialName("current_unpaid") val currentUnpaid: Double = 0.0,
    @SerialName("current_paid_customers") val currentPaidCustomers: Long = 0,
    @SerialName("current_unpaid_customers") val currentUnpaidCustomers: Long = 0,
    
    @SerialName("current_preventive") val currentPreventive: Double = 0.0,
    @SerialName("previous_preventive") val previousPreventive: Double = 0.0,
    @SerialName("preventive_difference") val preventiveDifference: Double = 0.0,
    @SerialName("preventive_percentage") val preventivePercentage: Double = 0.0,
    @SerialName("current_preventive_customers") val currentPreventiveCustomers: Long = 0,
    @SerialName("previous_preventive_customers") val previousPreventiveCustomers: Long = 0,
    @SerialName("preventive_customer_difference") val preventiveCustomerDifference: Long = 0,
    
    @SerialName("current_corrective") val currentCorrective: Double = 0.0,
    @SerialName("previous_corrective") val previousCorrective: Double = 0.0,
    @SerialName("corrective_difference") val correctiveDifference: Double = 0.0,
    @SerialName("corrective_percentage") val correctivePercentage: Double = 0.0,
    @SerialName("current_corrective_customers") val currentCorrectiveCustomers: Long = 0,
    @SerialName("previous_corrective_customers") val previousCorrectiveCustomers: Long = 0,
    @SerialName("corrective_customer_difference") val correctiveCustomerDifference: Long = 0,
    
    @SerialName("current_intersection") val currentIntersection: Double = 0.0,
    @SerialName("previous_intersection") val previousIntersection: Double = 0.0,
    @SerialName("intersection_difference") val intersectionDifference: Double = 0.0,
    @SerialName("intersection_percentage") val intersectionPercentage: Double = 0.0,
    @SerialName("current_intersection_customers") val currentIntersectionCustomers: Long = 0,
    @SerialName("previous_intersection_customers") val previousIntersectionCustomers: Long = 0,
    @SerialName("intersection_customer_difference") val intersectionCustomerDifference: Long = 0
)

@Serializable
data class BillingDailyTrendDto(
    @SerialName("date_val") val dateVal: String,
    @SerialName("total_amount") val totalAmount: Double = 0.0,
    @SerialName("customer_count") val customerCount: Long = 0,
    @SerialName("paid_amount") val paidAmount: Double = 0.0,
    @SerialName("unpaid_amount") val unpaidAmount: Double = 0.0,
    @SerialName("preventive_amount") val preventiveAmount: Double = 0.0,
    @SerialName("corrective_amount") val correctiveAmount: Double = 0.0,
    @SerialName("intersection_amount") val intersectionAmount: Double = 0.0,
    // === RPTAG (SUM(amount)) — dasar SALDO DASHBOARD (tanpa denda/admin). ===
    // Kolom ini diirim phase_60; null = server belum menjalankan phase_60 →
    // konsumen (BmaxRepository) WAJIB melewati sumber ini, bukan memakai *_amount.
    @SerialName("total_rptag") val totalRptag: Double? = null,
    @SerialName("paid_rptag") val paidRptag: Double? = null,
    @SerialName("unpaid_rptag") val unpaidRptag: Double? = null,
    @SerialName("preventive_rptag") val preventiveRptag: Double? = null,
    @SerialName("corrective_rptag") val correctiveRptag: Double? = null,
    @SerialName("intersection_rptag") val intersectionRptag: Double? = null
)

@Serializable
data class RpcDateParams(
    @SerialName("p_start_date") val startDate: String,
    @SerialName("p_end_date") val endDate: String,
    @SerialName("p_previous_start_date") val prevStartDate: String? = null,
    @SerialName("p_previous_end_date") val prevEndDate: String? = null
)
