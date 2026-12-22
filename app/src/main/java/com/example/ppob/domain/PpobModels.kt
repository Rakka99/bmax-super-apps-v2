package com.example.ppob.domain

import com.example.ppob.data.PpobAdminHomeDto
import com.example.ppob.data.PpobAdminMemberDto
import com.example.ppob.data.PpobAdminTopupDto
import com.example.ppob.data.PpobHomeDto
import com.example.ppob.data.PpobIakDepositDto
import com.example.ppob.data.PpobInquiryDto
import com.example.ppob.data.PpobMemberDto
import com.example.ppob.data.PpobTopupDto
import com.example.ppob.data.PpobTopupInvoiceDto
import com.example.ppob.data.PpobTransactionDto
import java.text.NumberFormat
import java.util.Locale

enum class PpobRole {
    OWNER, ADMIN, MITRA, KASIR, UNKNOWN;

    val label: String
        get() = when (this) {
            OWNER -> "Owner"
            ADMIN -> "Admin"
            MITRA -> "Biller"
            KASIR -> "Kasir"
            UNKNOWN -> "-"
        }

    val isAdmin: Boolean
        get() = this == OWNER || this == ADMIN

    companion object {
        fun from(raw: String?): PpobRole = when (raw?.trim()?.uppercase()) {
            "OWNER" -> OWNER
            "ADMIN" -> ADMIN
            "MITRA" -> MITRA
            "KASIR" -> KASIR
            else -> UNKNOWN
        }
    }
}

enum class PpobTransactionStatus {
    PENDING, PROCESSING, SUCCESS, FAILED, UNKNOWN;

    val label: String
        get() = when (this) {
            PENDING -> "Menunggu"
            PROCESSING -> "Diproses"
            SUCCESS -> "Lunas"
            FAILED -> "Gagal"
            UNKNOWN -> "Cek Status"
        }

    val isFinal: Boolean
        get() = this == SUCCESS || this == FAILED

    companion object {
        fun from(raw: String?): PpobTransactionStatus = when (raw?.trim()?.uppercase()) {
            "PENDING" -> PENDING
            "PROCESSING" -> PROCESSING
            "SUCCESS" -> SUCCESS
            "FAILED" -> FAILED
            else -> UNKNOWN
        }
    }
}

data class PpobMember(
    val role: PpobRole,
    val active: Boolean,
    val adminFeeDefault: Long,
    val adminFeeMin: Long,
    val adminFeeMax: Long,
    val canEditFee: Boolean
)

data class PpobHome(
    val enabled: Boolean,
    val payEnabled: Boolean,
    val member: PpobMember,
    val balance: Long,
    val todayCount: Long,
    val todayVolume: Long,
    val todayMargin: Long,
    val recent: List<PpobTransaction>
)

data class PpobTransaction(
    val id: String,
    val refId: String,
    val idpel: String,
    val customerName: String?,
    val period: String?,
    val tariff: String?,
    val power: String?,
    val billAmount: Long,
    val penalty: Long,
    val providerAdmin: Long,
    val providerCost: Long,
    val adminFee: Long,
    val totalCustomer: Long,
    val status: PpobTransactionStatus,
    val providerRef: String?,
    val serial: String?,
    val errorCode: String?,
    val errorMessage: String?,
    val createdAt: String?,
    val paidAt: String?
) {
    val isFinal: Boolean get() = status.isFinal
}

data class PpobInquiry(
    val idpel: String,
    val customerName: String?,
    val period: String?,
    val tariff: String?,
    val power: String?,
    val billAmount: Long,
    val penalty: Long,
    val providerAdmin: Long,
    val providerCost: Long,
    val code: String,
    val message: String?
) {
    fun totalCustomer(adminFee: Long): Long = providerCost + adminFee.coerceAtLeast(0L)
}

data class PpobPayResult(
    val success: Boolean,
    val status: PpobTransactionStatus,
    val refId: String?,
    val transaction: PpobTransaction?,
    val balance: Long?,
    val code: String?,
    val message: String?
)

data class PpobTopup(
    val id: String,
    val amount: Long,
    val method: String,
    val proofPath: String?,
    val status: String,
    val note: String?,
    val createdAt: String?,
    val reviewedAt: String?,
    val depositCode: String?,
    val fee: Long,
    val totalTransfer: Long,
    val iakBalanceAfter: Long?,
    val autoVerified: Boolean
)

data class PpobTopupClaimResult(
    val verified: Boolean,
    val already: Boolean,
    val walletBalance: Long?,
    val iakBalance: Long?,
    val topup: PpobTopup?,
    val code: String?,
    val message: String?
)

data class PpobTopupInvoice(
    val id: String,
    val orderId: String,
    val amount: Long,
    val fee: Long,
    val paymentType: String,
    val bank: String?,
    val status: String,
    val vaNumber: String?,
    val qrString: String?,
    val qrUrl: String?,
    val redirectUrl: String?,
    val midtransTransactionId: String?,
    val midtransStatus: String?,
    val fraudStatus: String?,
    val paidAt: String?,
    val expiresAt: String?,
    val createdAt: String?
) {
    val isPaid: Boolean get() = status.equals("PAID", ignoreCase = true)
    val isPending: Boolean get() = status.equals("PENDING", ignoreCase = true)
    val isFinal: Boolean
        get() = status.uppercase() in setOf("PAID", "EXPIRED", "FAILED", "CANCELLED")
}

data class PpobAdminHome(
    val enabled: Boolean,
    val payEnabled: Boolean,
    val members: Long,
    val totalBalance: Long,
    val pendingTopups: Long,
    val pendingTopupAmount: Long,
    val unresolved: Long,
    val todayCount: Long,
    val todayVolume: Long,
    val todayMargin: Long
)

data class PpobAdminMember(
    val userId: String,
    val fullName: String?,
    val username: String?,
    val email: String?,
    val role: PpobRole,
    val active: Boolean,
    val balance: Long,
    val adminFeeDefault: Long,
    val adminFeeMin: Long,
    val adminFeeMax: Long,
    val canEditFee: Boolean
)

data class PpobAdminTopup(
    val id: String,
    val userId: String,
    val fullName: String?,
    val username: String?,
    val amount: Long,
    val method: String,
    val proofPath: String?,
    val status: String,
    val note: String?,
    val createdAt: String?,
    val balance: Long
)

/** Validasi murni agar aturan fee sama di UI, unit test, dan server. */
object PpobFeePolicy {
    fun validate(fee: Long, min: Long, max: Long): String? = when {
        fee < 0 -> "Biaya admin tidak boleh negatif."
        min < 0 || max < 0 || max < min -> "Batas biaya admin tidak valid."
        fee < min -> "Minimal ${PpobMoney.rupiah(min)}."
        fee > max -> "Maksimal ${PpobMoney.rupiah(max)}."
        else -> null
    }
}

/** Aturan resmi top up deposit IAK (default tanpa izin free nominal). */
object IakDepositRules {
    const val MIN = 100_000L
    const val MAX = 1_000_000L
    const val STEP = 100_000L
    const val OFFICIAL_URL = "https://iak.id/webapp/deposit/topup"

    fun validateNominal(nominal: Long, freeNominal: Boolean = false): String? = when {
        nominal < MIN -> "Minimal deposit IAK ${PpobMoney.rupiah(MIN)}."
        !freeNominal && nominal > MAX -> "Maksimal deposit IAK ${PpobMoney.rupiah(MAX)}."
        !freeNominal && nominal % STEP != 0L -> "Nominal harus kelipatan ${PpobMoney.rupiah(STEP)}."
        else -> null
    }

    fun validateFee(fee: Long): String? =
        if (fee < 0) "Biaya layanan tidak boleh negatif." else null
}

/** Batas nominal top up saldo via Midtrans (sama dengan constraint DB). */
object PpobTopupRules {
    const val MIN = 10_000L
    const val MAX = 50_000_000L

    fun validateNominal(amount: Long): String? = when {
        amount < MIN -> "Minimal top up ${PpobMoney.rupiah(MIN)}."
        amount > MAX -> "Maksimal top up ${PpobMoney.rupiah(MAX)}."
        else -> null
    }

    fun statusLabel(status: String): String = when (status.uppercase()) {
        "PAID" -> "Lunas"
        "EXPIRED" -> "Kedaluwarsa"
        "FAILED" -> "Gagal"
        "CANCELLED" -> "Dibatalkan"
        else -> "Menunggu Pembayaran"
    }
}

data class PpobIakDeposit(
    val id: String,
    val depositCode: String,
    val method: String,
    val nominal: Long,
    val fee: Long,
    val totalTransfer: Long,
    val status: String,
    val iakBalanceBefore: Long?,
    val iakBalanceAfter: Long?,
    val note: String?,
    val createdAt: String?,
    val verifiedAt: String?
)

object PpobMoney {
    fun rupiah(amount: Long): String =
        "Rp " + NumberFormat.getNumberInstance(Locale("id", "ID")).format(amount)

    fun rupiahShort(amount: Long): String {
        val abs = kotlin.math.abs(amount)
        return when {
            abs >= 1_000_000_000L -> String.format(Locale("id", "ID"), "Rp %.1f M", amount / 1_000_000_000.0)
            abs >= 1_000_000L -> String.format(Locale("id", "ID"), "Rp %.1f jt", amount / 1_000_000.0)
            abs >= 1_000L -> String.format(Locale("id", "ID"), "Rp %.0f rb", amount / 1_000.0)
            else -> rupiah(amount)
        }
    }
}

fun PpobHomeDto.toDomain(): PpobHome = PpobHome(
    enabled = enabled,
    payEnabled = payEnabled,
    member = member.toDomain(),
    balance = wallet.balance,
    todayCount = today.count,
    todayVolume = today.volume,
    todayMargin = today.margin,
    recent = recent.map { it.toDomain() }
)

fun PpobMemberDto.toDomain(): PpobMember = PpobMember(
    role = PpobRole.from(role),
    active = active,
    adminFeeDefault = adminFeeDefault,
    adminFeeMin = adminFeeMin,
    adminFeeMax = adminFeeMax,
    canEditFee = canEditFee
)

fun PpobTransactionDto.toDomain(): PpobTransaction = PpobTransaction(
    id = id,
    refId = refId,
    idpel = idpel,
    customerName = customerName,
    period = period,
    tariff = tariff,
    power = power,
    billAmount = billAmount,
    penalty = penalty,
    providerAdmin = providerAdmin,
    providerCost = providerCost,
    adminFee = adminFee,
    totalCustomer = totalCustomer,
    status = PpobTransactionStatus.from(status),
    providerRef = providerRef,
    serial = serial,
    errorCode = errorCode,
    errorMessage = errorMessage,
    createdAt = createdAt,
    paidAt = paidAt
)

fun PpobInquiryDto.toDomain(): PpobInquiry = PpobInquiry(
    idpel = idpel,
    customerName = customerName,
    period = period,
    tariff = tariff,
    power = power,
    billAmount = billAmount,
    penalty = penalty,
    providerAdmin = providerAdmin,
    providerCost = providerCost,
    code = code,
    message = message
)

fun PpobTopupDto.toDomain(): PpobTopup = PpobTopup(
    id = id,
    amount = amount,
    method = method,
    proofPath = proofPath,
    status = status,
    note = note,
    createdAt = createdAt,
    reviewedAt = reviewedAt,
    depositCode = depositCode,
    fee = fee,
    totalTransfer = totalTransfer ?: (amount + fee),
    iakBalanceAfter = iakBalanceAfter,
    autoVerified = autoVerified
)

fun PpobTopupInvoiceDto.toDomain(): PpobTopupInvoice = PpobTopupInvoice(
    id = id,
    orderId = orderId,
    amount = amount,
    fee = fee,
    paymentType = paymentType,
    bank = bank,
    status = status,
    vaNumber = vaNumber,
    qrString = qrString,
    qrUrl = qrUrl,
    redirectUrl = redirectUrl,
    midtransTransactionId = midtransTransactionId,
    midtransStatus = midtransStatus,
    fraudStatus = fraudStatus,
    paidAt = paidAt,
    expiresAt = expiresAt,
    createdAt = createdAt
)

fun PpobAdminHomeDto.toDomain(): PpobAdminHome = PpobAdminHome(
    enabled = enabled,
    payEnabled = payEnabled,
    members = members,
    totalBalance = totalBalance,
    pendingTopups = pendingTopups,
    pendingTopupAmount = pendingTopupAmount,
    unresolved = unresolved,
    todayCount = today.count,
    todayVolume = today.volume,
    todayMargin = today.margin
)

fun PpobAdminMemberDto.toDomain(): PpobAdminMember = PpobAdminMember(
    userId = userId,
    fullName = fullName,
    username = username,
    email = email,
    role = PpobRole.from(role),
    active = active,
    balance = balance,
    adminFeeDefault = adminFeeDefault,
    adminFeeMin = adminFeeMin,
    adminFeeMax = adminFeeMax,
    canEditFee = canEditFee
)

fun PpobIakDepositDto.toDomain(): PpobIakDeposit = PpobIakDeposit(
    id = id,
    depositCode = depositCode,
    method = method,
    nominal = nominal,
    fee = fee,
    totalTransfer = totalTransfer,
    status = status,
    iakBalanceBefore = iakBalanceBefore,
    iakBalanceAfter = iakBalanceAfter,
    note = note,
    createdAt = createdAt,
    verifiedAt = verifiedAt
)

fun PpobAdminTopupDto.toDomain(): PpobAdminTopup = PpobAdminTopup(
    id = id,
    userId = userId,
    fullName = fullName,
    username = username,
    amount = amount,
    method = method,
    proofPath = proofPath,
    status = status,
    note = note,
    createdAt = createdAt,
    balance = balance
)
