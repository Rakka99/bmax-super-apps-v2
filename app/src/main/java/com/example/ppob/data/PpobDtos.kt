package com.example.ppob.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * DTO PPOB - semua nama kolom mengikuti respons PostgREST/edge function
 * (snake_case) agar tidak ada transformasi diam-diam di jalur uang.
 */

@Serializable
data class PpobHomeDto(
    val enabled: Boolean = false,
    @SerialName("pay_enabled") val payEnabled: Boolean = false,
    val member: PpobMemberDto = PpobMemberDto(),
    val wallet: PpobWalletDto = PpobWalletDto(),
    val today: PpobTodayDto = PpobTodayDto(),
    val recent: List<PpobTransactionDto> = emptyList()
)

@Serializable
data class PpobMemberDto(
    val role: String = "",
    val active: Boolean = false,
    @SerialName("admin_fee_default") val adminFeeDefault: Long = 0,
    @SerialName("admin_fee_min") val adminFeeMin: Long = 0,
    @SerialName("admin_fee_max") val adminFeeMax: Long = 0,
    @SerialName("can_edit_fee") val canEditFee: Boolean = false
)

@Serializable
data class PpobWalletDto(
    val balance: Long = 0
)

@Serializable
data class PpobTodayDto(
    val count: Long = 0,
    val volume: Long = 0,
    val margin: Long = 0
)

@Serializable
data class PpobTransactionDto(
    val id: String = "",
    @SerialName("ref_id") val refId: String = "",
    val idpel: String = "",
    @SerialName("customer_name") val customerName: String? = null,
    val period: String? = null,
    val tariff: String? = null,
    val power: String? = null,
    @SerialName("bill_amount") val billAmount: Long = 0,
    val penalty: Long = 0,
    @SerialName("provider_admin") val providerAdmin: Long = 0,
    @SerialName("provider_cost") val providerCost: Long = 0,
    @SerialName("admin_fee") val adminFee: Long = 0,
    @SerialName("total_customer") val totalCustomer: Long = 0,
    val status: String = "",
    @SerialName("provider_ref") val providerRef: String? = null,
    val serial: String? = null,
    val provider: String? = null,
    @SerialName("provider_ref_id") val providerRefId: String? = null,
    @SerialName("inquiry_ref") val inquiryRef: String? = null,
    val inquiry: JsonElement? = null,
    @SerialName("error_code") val errorCode: String? = null,
    @SerialName("error_message") val errorMessage: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("paid_at") val paidAt: String? = null
)

@Serializable
data class PpobTransactionDetailDto(
    val transaction: PpobTransactionDto = PpobTransactionDto(),
    val events: List<PpobTransactionEventDto> = emptyList()
)

@Serializable
data class PpobTransactionEventDto(
    val status: String = "",
    val message: String? = null,
    @SerialName("created_at") val createdAt: String? = null
)

// ---------------------------------------------------------------------------
// Edge function ppob-digiflazz
// ---------------------------------------------------------------------------

@Serializable
data class PpobActionRequest(
    val action: String,
    val idpel: String? = null,
    @SerialName("admin_fee") val adminFee: Long? = null,
    @SerialName("ref_id") val refId: String? = null
)

@Serializable
data class PpobInquiryDto(
    val idpel: String = "",
    @SerialName("customer_name") val customerName: String? = null,
    val period: String? = null,
    val tariff: String? = null,
    val power: String? = null,
    @SerialName("bill_amount") val billAmount: Long = 0,
    val penalty: Long = 0,
    @SerialName("provider_admin") val providerAdmin: Long = 0,
    @SerialName("provider_cost") val providerCost: Long = 0,
    val code: String = "",
    val message: String? = null,
    @SerialName("provider_ref") val providerRef: String? = null,
    val serial: String? = null
)

@Serializable
data class PpobInquiryResponseDto(
    val success: Boolean = false,
    val action: String? = null,
    @SerialName("pay_enabled") val payEnabled: Boolean = false,
    val inquiry: PpobInquiryDto? = null,
    val code: String? = null,
    val message: String? = null
)

@Serializable
data class PpobPayResponseDto(
    val success: Boolean = false,
    val action: String? = null,
    val status: String? = null,
    @SerialName("ref_id") val refId: String? = null,
    val transaction: PpobTransactionDto? = null,
    val balance: Long? = null,
    val code: String? = null,
    val message: String? = null
)

@Serializable
data class PpobBalanceResponseDto(
    val success: Boolean = false,
    val action: String? = null,
    val provider: String? = null,
    val balance: Long? = null,
    val code: String? = null,
    val message: String? = null
)

// ---------------------------------------------------------------------------
// Admin
// ---------------------------------------------------------------------------

@Serializable
data class PpobAdminHomeDto(
    val enabled: Boolean = false,
    @SerialName("pay_enabled") val payEnabled: Boolean = false,
    val members: Long = 0,
    @SerialName("total_balance") val totalBalance: Long = 0,
    val unresolved: Long = 0,
    val today: PpobTodayDto = PpobTodayDto()
)

@Serializable
data class PpobAdminMemberDto(
    @SerialName("user_id") val userId: String = "",
    @SerialName("full_name") val fullName: String? = null,
    val email: String? = null,
    val username: String? = null,
    val role: String = "",
    val active: Boolean = false,
    val balance: Long = 0,
    @SerialName("admin_fee_default") val adminFeeDefault: Long = 0,
    @SerialName("admin_fee_min") val adminFeeMin: Long = 0,
    @SerialName("admin_fee_max") val adminFeeMax: Long = 0,
    @SerialName("can_edit_fee") val canEditFee: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null
)

@Serializable
data class PpobAdminTopupResultDto(
    val success: Boolean = false,
    val balance: Long = 0,
    val delta: Long = 0,
    @SerialName("request_id") val requestId: String? = null,
    @SerialName("user_id") val userId: String? = null,
    val replayed: Boolean = false
)
