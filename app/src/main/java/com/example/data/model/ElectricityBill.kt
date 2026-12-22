package com.example.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ElectricityBill(
    @SerialName("id")
    val id: String = "",
    
    @SerialName("customer_id")
    val customerId: String? = null,
    
    @SerialName("customer_name")
    val customerName: String? = null,
    
    @SerialName("meter_number")
    val meterNumber: String? = null,
    
    @SerialName("bill_period")
    val billPeriod: String? = null,
    
    @SerialName("amount")
    val amount: Long? = 0L,
    
    @SerialName("penalty_amount")
    val penaltyAmount: Long? = 0L,
    
    @SerialName("tariff")
    val tariff: String? = null,
    
    @SerialName("power_watt")
    val powerWatt: String? = null,
    
    @SerialName("kwh_usage")
    val kwhUsage: Double? = 0.0,
    
    @SerialName("status")
    val status: String? = null,
    
    @SerialName("due_date")
    val dueDate: String? = null,
    
    @SerialName("address")
    val address: String? = null,
    
    @SerialName("biller_id")
    val billerId: String? = null,
    
    @SerialName("created_at")
    val createdAt: String? = null
)
