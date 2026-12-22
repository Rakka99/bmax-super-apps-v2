package com.example.ppob.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * DTO PPOB — semua nama kolom mengikuti respons PostgREST/edge function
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
    @SerialName("error_code") val errorCode: String? = null,
    @SerialName("error_message") val errorMessage: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("paid_at") val paidAt: String? = null
)

@Serializable
data class PpobTopupDto(
    val id: String = "",
    @SerialName("user_id") val userId: String = "",
    val amount: Long = 0,
    val method: String = "",
    @SerialName("proof_path") val proofPath: String? = null,
    val status: String = "",
    val note: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("reviewed_at") val reviewedAt: String? = null,
    @SerialName("deposit_code") val depositCode: String? = null,
    val fee: Long = 0,
    @SerialName("total_transfer") val totalTransfer: Long? = null,
    @SerialName("iak_balance_after") val iakBalanceAfter: Long? = null,
    @SerialName("auto_verified") val autoVerified: Boolean = false
)

@Serializable
data class PpobTopupClaimResponseDto(
    val success: Boolean = false,
    val verified: Boolean = false,
    val already: Boolean = false,
    @SerialName("wallet_balance") val walletBalance: Long? = null,
    @SerialName("iak_balance") val iakBalance: Long? = null,
    val topup: PpobTopupDto? = null,
    val code: String? = null,
    val message: String? = null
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
// Edge function ppob-iak
// ---------------------------------------------------------------------------

@Serializable
data class PpobActionRequest(
    val action: String,
    val idpel: String? = null,
    @SerialName("admin_fee") val adminFee: Long? = null,
    @SerialName("ref_id") val refId: String? = null,
    @SerialName("deposit_code") val depositCode: String? = null,
    val nominal: Long? = null,
    val fee: Long? = null,
    val method: String? = null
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

// ---------------------------------------------------------------------------
// Admin
// ---------------------------------------------------------------------------

@Serializable
data class PpobAdminHomeDto(
    val enabled: Boolean = false,
    @SerialName("pay_enabled") val payEnabled: Boolean = false,
    val members: Long = 0,
    @SerialName("total_balance") val totalBalance: Long = 0,
    @SerialName("pending_topups") val pendingTopups: Long = 0,
    @SerialName("pending_topup_amount") val pendingTopupAmount: Long = 0,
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
data class PpobAdminTopupDto(
    val id: String = "",
    @SerialName("user_id") val userId: String = "",
    @SerialName("full_name") val fullName: String? = null,
    val username: String? = null,
    val amount: Long = 0,
    val method: String = "",
    @SerialName("proof_path") val proofPath: String? = null,
    val status: String = "",
    val note: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("reviewed_at") val reviewedAt: String? = null,
    val balance: Long = 0
)

@Serializable
data class PpobIakDepositDto(
    val id: String = "",
    @SerialName("deposit_code") val depositCode: String = "",
    val method: String = "QRIS",
    val nominal: Long = 0,
    val fee: Long = 0,
    @SerialName("total_transfer") val totalTransfer: Long = 0,
    val status: String = "PENDING",
    @SerialName("iak_balance_before") val iakBalanceBefore: Long? = null,
    @SerialName("iak_balance_after") val iakBalanceAfter: Long? = null,
    val note: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("verified_at") val verifiedAt: String? = null
)

@Serializable
data class PpobIakBalanceDto(
    val success: Boolean = false,
    val balance: Long? = null,
    val code: String? = null,
    val message: String? = null,
    @SerialName("fetched_at") val fetchedAt: String? = null
)

// ---------------------------------------------------------------------------
// Edge function ppob-midtrans (top up per user via Midtrans Snap)
// ---------------------------------------------------------------------------

@Serializable
data class PpobMidtransRequest(
    val action: String,
    val amount: Long? = null,
    val method: String? = null,
    @SerialName("order_id") val orderId: String? = null
)

@Serializable
data class PpobTopupInvoiceDto(
    val id: String = "",
    @SerialName("order_id") val orderId: String = "",
    val amount: Long = 0,
    val fee: Long = 0,
    @SerialName("payment_type") val paymentType: String = "",
    val bank: String? = null,
    val status: String = "",
    @SerialName("va_number") val vaNumber: String? = null,
    @SerialName("qr_string") val qrString: String? = null,
    @SerialName("qr_url") val qrUrl: String? = null,
    @SerialName("redirect_url") val redirectUrl: String? = null,
    @SerialName("midtrans_transaction_id") val midtransTransactionId: String? = null,
    @SerialName("midtrans_status") val midtransStatus: String? = null,
    @SerialName("fraud_status") val fraudStatus: String? = null,
    @SerialName("paid_at") val paidAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null
)

@Serializable
data class PpobMidtransResponseDto(
    val success: Boolean = false,
    val action: String? = null,
    val invoice: PpobTopupInvoiceDto? = null,
    @SerialName("wallet_balance") val walletBalance: Long? = null,
    val code: String? = null,
    val message: String? = null
)
