package com.example.data.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Request body sent to the ddtn-pln-sync Edge Function. */
@Serializable
data class DdtnPlnCheckRequest(
    @SerialName("customer_nos") val customerNos: List<String>,
)

/** UI verification state derived from the DDTN is_paid field (nullable). */
enum class DdtnVerificationState {
    LUNAS,
    BELUM_LUNAS,
    BELUM_TERVERIFIKASI,
}

/**
 * Maps a single DDTN result to the UI verification state.
 *
 * is_paid is the single source of truth for payment status:
 * - true  -> LUNAS
 * - false -> BELUM_LUNAS
 * - null  -> BELUM_TERVERIFIKASI (never forces a billing status change)
 */
fun DdtnPlnResult.verificationState(): DdtnVerificationState = when (is_paid) {
    true -> DdtnVerificationState.LUNAS
    false -> DdtnVerificationState.BELUM_LUNAS
    null -> DdtnVerificationState.BELUM_TERVERIFIKASI
}

@Serializable
data class DdtnPlnSyncResponse(
    val success: Boolean = false,
    @SerialName("request_id") val requestId: String? = null,
    val meta: DdtnPlnMeta? = null,
    val data: List<DdtnPlnResult> = emptyList(),
)

@Serializable
data class DdtnPlnMeta(
    val total: Int = 0,
    val lunas: Int = 0,
    @SerialName("belum_lunas") val belumLunas: Int = 0,
    @SerialName("belum_terverifikasi") val belumTerverifikasi: Int = 0,
)

@Serializable
data class DdtnPlnResult(
    @SerialName("customer_name") val customerName: String? = null,
    @SerialName("provider_http_status") val providerHttpStatus: Int? = null,
    @SerialName("customer_no") val customerNo: String = "",
    val payment_status: String? = null,
    val is_paid: Boolean? = null,
    val reason: String? = null,
    val provider_rc: String? = null,
    val period: String? = null,
    val total_due: Long? = null,
    val currency: String? = null,
    val checked_at: String? = null,
    val scope: String? = null,
)
