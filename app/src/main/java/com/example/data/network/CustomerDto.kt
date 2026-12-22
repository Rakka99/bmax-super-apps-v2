package com.example.data.network

import kotlinx.serialization.Serializable

@Serializable
data class CustomerDto(
    val id: String,
    val name: String,
    val address: String,
    val meter_number: String,
    val power_watt: String,
    val tariff: String,
    val arrears_amount: String,
    val total_bill: String,
    val bill_months: String,
    val status: String,
    val latitude: Double? = null,
    val longitude: Double? = null
)
