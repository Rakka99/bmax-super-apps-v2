package com.example.ppob.data

import com.example.data.network.SupabaseClient
import com.example.ppob.domain.PpobAdminHome
import com.example.ppob.domain.PpobAdminMember
import com.example.ppob.domain.PpobAdminTopup
import com.example.ppob.domain.PpobErrorMessage
import com.example.ppob.domain.PpobHome
import com.example.ppob.domain.PpobIakDeposit
import com.example.ppob.domain.PpobInquiry
import com.example.ppob.domain.PpobPayResult
import com.example.ppob.domain.PpobTopup
import com.example.ppob.domain.PpobTopupClaimResult
import com.example.ppob.domain.PpobTopupInvoice
import com.example.ppob.domain.PpobTransaction
import com.example.ppob.domain.PpobTransactionStatus
import com.example.ppob.domain.toDomain
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.postgrest
import io.ktor.client.call.body
import io.ktor.client.request.accept
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Satu pintu data PPOB. Sengaja TIDAK ditempel ke BmaxRepository agar domain
 * penagihan/monitoring tidak ikut menanggung kompleksitas dan risiko PPOB.
 *
 * Semua keputusan uang tetap di server (RPC + edge function). Repository hanya
 * memanggil, memetakan DTO, dan menyimpan state UI.
 */
object PpobRepository {

    private val client get() = SupabaseClient.client

    /** RPC `RETURNS jsonb` dikirim PostgREST sebagai objek JSON mentah (bukan array). */
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }

    private val _home = MutableStateFlow<PpobHome?>(null)
    val home: StateFlow<PpobHome?> = _home.asStateFlow()

    private val _homeLoading = MutableStateFlow(false)
    val homeLoading: StateFlow<Boolean> = _homeLoading.asStateFlow()

    private val _homeError = MutableStateFlow<String?>(null)
    val homeError: StateFlow<String?> = _homeError.asStateFlow()

    private val _transactions = MutableStateFlow<List<PpobTransaction>>(emptyList())
    val transactions: StateFlow<List<PpobTransaction>> = _transactions.asStateFlow()

    private val _transactionsLoading = MutableStateFlow(false)
    val transactionsLoading: StateFlow<Boolean> = _transactionsLoading.asStateFlow()

    private val _transactionsError = MutableStateFlow<String?>(null)
    val transactionsError: StateFlow<String?> = _transactionsError.asStateFlow()

    private val _topups = MutableStateFlow<List<PpobTopup>>(emptyList())
    val topups: StateFlow<List<PpobTopup>> = _topups.asStateFlow()

    private val _topupsLoading = MutableStateFlow(false)
    val topupsLoading: StateFlow<Boolean> = _topupsLoading.asStateFlow()

    private val _topupsError = MutableStateFlow<String?>(null)
    val topupsError: StateFlow<String?> = _topupsError.asStateFlow()

    private val _topupInvoices = MutableStateFlow<List<PpobTopupInvoice>>(emptyList())
    val topupInvoices: StateFlow<List<PpobTopupInvoice>> = _topupInvoices.asStateFlow()

    private val _topupInvoicesLoading = MutableStateFlow(false)
    val topupInvoicesLoading: StateFlow<Boolean> = _topupInvoicesLoading.asStateFlow()

    private val _topupInvoicesError = MutableStateFlow<String?>(null)
    val topupInvoicesError: StateFlow<String?> = _topupInvoicesError.asStateFlow()

    private val _actionLoading = MutableStateFlow(false)
    val actionLoading: StateFlow<Boolean> = _actionLoading.asStateFlow()

    private val _adminHome = MutableStateFlow<PpobAdminHome?>(null)
    val adminHome: StateFlow<PpobAdminHome?> = _adminHome.asStateFlow()

    private val _adminMembers = MutableStateFlow<List<PpobAdminMember>>(emptyList())
    val adminMembers: StateFlow<List<PpobAdminMember>> = _adminMembers.asStateFlow()

    private val _adminTopups = MutableStateFlow<List<PpobAdminTopup>>(emptyList())
    val adminTopups: StateFlow<List<PpobAdminTopup>> = _adminTopups.asStateFlow()

    private val _adminError = MutableStateFlow<String?>(null)
    val adminError: StateFlow<String?> = _adminError.asStateFlow()

    private val _iakBalance = MutableStateFlow<Long?>(null)
    val iakBalance: StateFlow<Long?> = _iakBalance.asStateFlow()

    private val _iakBalanceLoading = MutableStateFlow(false)
    val iakBalanceLoading: StateFlow<Boolean> = _iakBalanceLoading.asStateFlow()

    private val _iakDeposits = MutableStateFlow<List<PpobIakDeposit>>(emptyList())
    val iakDeposits: StateFlow<List<PpobIakDeposit>> = _iakDeposits.asStateFlow()

    private val _iakError = MutableStateFlow<String?>(null)
    val iakError: StateFlow<String?> = _iakError.asStateFlow()

    private val _iakNotice = MutableStateFlow<String?>(null)
    val iakNotice: StateFlow<String?> = _iakNotice.asStateFlow()

    private var homeLoadedAtMs: Long = 0L
    private val homeTtlMs: Long = 20_000L

    fun reset() {
        _home.value = null
        _homeError.value = null
        _transactions.value = emptyList()
        _transactionsError.value = null
        _topups.value = emptyList()
        _topupsError.value = null
        _topupInvoices.value = emptyList()
        _topupInvoicesError.value = null
        _adminHome.value = null
        _adminMembers.value = emptyList()
        _adminTopups.value = emptyList()
        _adminError.value = null
        _iakBalance.value = null
        _iakDeposits.value = emptyList()
        _iakError.value = null
        _iakNotice.value = null
        homeLoadedAtMs = 0L
    }

    fun clearIakMessages() {
        _iakError.value = null
        _iakNotice.value = null
    }

    suspend fun loadHome(force: Boolean = false): Result<PpobHome> {
        if (!SupabaseClient.isConfigured) {
            return Result.failure(IllegalStateException("Koneksi BMAX belum dikonfigurasi."))
        }
        val cached = _home.value
        if (!force && cached != null && System.currentTimeMillis() - homeLoadedAtMs < homeTtlMs) {
            return Result.success(cached)
        }
        _homeLoading.value = true
        _homeError.value = null
        return try {
            val raw = client.postgrest.rpc("ppob_home").data
            val dto = json.decodeFromString(PpobHomeDto.serializer(), raw)
            val mapped = dto.toDomain()
            _home.value = mapped
            homeLoadedAtMs = System.currentTimeMillis()
            Result.success(mapped)
        } catch (e: Exception) {
            val message = friendlyError(e)
            _homeError.value = message
            Result.failure(IllegalStateException(message, e))
        } finally {
            _homeLoading.value = false
        }
    }

    suspend fun loadTransactions(
        status: String? = null,
        query: String? = null,
        limit: Int = 30
    ): Result<List<PpobTransaction>> {
        _transactionsLoading.value = true
        _transactionsError.value = null
        return try {
            val rows = client.postgrest.rpc(
                "ppob_history",
                buildJsonObject {
                    put("p_limit", limit.coerceIn(1, 100))
                    put("p_offset", 0)
                    put("p_status", status?.trim()?.ifBlank { null })
                    put("p_query", query?.trim()?.ifBlank { null })
                }
            ).decodeList<PpobTransactionDto>()
            val mapped = rows.map { it.toDomain() }
            _transactions.value = mapped
            Result.success(mapped)
        } catch (e: Exception) {
            val message = friendlyError(e)
            _transactionsError.value = message
            Result.failure(IllegalStateException(message, e))
        } finally {
            _transactionsLoading.value = false
        }
    }

    suspend fun loadTransactionDetail(refId: String): Result<PpobTransactionDetailDto> {
        return try {
            val raw = client.postgrest.rpc(
                "ppob_transaction_detail",
                buildJsonObject { put("p_ref_id", refId) }
            ).data
            val dto = json.decodeFromString(PpobTransactionDetailDto.serializer(), raw)
            Result.success(dto)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        }
    }

    suspend fun loadTopups(): Result<List<PpobTopup>> {
        _topupsLoading.value = true
        _topupsError.value = null
        return try {
            val rows = client.postgrest.rpc(
                "ppob_my_topups",
                buildJsonObject { put("p_limit", 30) }
            ).decodeList<PpobTopupDto>()
            val mapped = rows.map { it.toDomain() }
            _topups.value = mapped
            Result.success(mapped)
        } catch (e: Exception) {
            val message = friendlyError(e)
            _topupsError.value = message
            Result.failure(IllegalStateException(message, e))
        } finally {
            _topupsLoading.value = false
        }
    }

    suspend fun requestTopup(amount: Long, method: String, reference: String?): Result<Unit> {
        _actionLoading.value = true
        return try {
            client.postgrest.rpc(
                "ppob_request_topup",
                buildJsonObject {
                    put("p_amount", amount)
                    put("p_method", method)
                    put("p_proof_path", reference?.trim()?.ifBlank { null })
                }
            )
            loadTopups()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    suspend fun setAdminFee(fee: Long): Result<Unit> {
        _actionLoading.value = true
        return try {
            client.postgrest.rpc(
                "ppob_set_my_admin_fee",
                buildJsonObject { put("p_fee", fee) }
            )
            loadHome(force = true)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    suspend fun inquiry(idpel: String): Result<PpobInquiry> {
        _actionLoading.value = true
        return try {
            val response = client.functions.invoke("ppob-iak") {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
                setBody(PpobActionRequest(action = "inquiry", idpel = idpel))
            }.body<PpobInquiryResponseDto>()
            val inquiry = response.inquiry
            if (!response.success || inquiry == null) {
                Result.failure(
                    IllegalStateException(
                        response.message?.ifBlank { null }
                            ?: providerMessage(response.code)
                    )
                )
            } else {
                Result.success(inquiry.toDomain())
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    suspend fun pay(idpel: String, adminFee: Long, refId: String): Result<PpobPayResult> {
        _actionLoading.value = true
        return try {
            val response = client.functions.invoke("ppob-iak") {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
                setBody(PpobActionRequest(action = "pay", idpel = idpel, adminFee = adminFee, refId = refId))
            }.body<PpobPayResponseDto>()
            val result = PpobPayResult(
                success = response.success,
                status = PpobTransactionStatus.from(response.status ?: if (response.success) "SUCCESS" else "FAILED"),
                refId = response.refId,
                transaction = response.transaction?.toDomain(),
                balance = response.balance,
                code = response.code,
                message = response.message
            )
            if (result.status.isFinal) {
                loadHome(force = true)
            }
            Result.success(result)
        } catch (e: Exception) {
            // Edge function mengembalikan status non-2xx untuk kegagalan yang tetap
            // terstruktur (mis. FAILED setelah refund). Parse payload-nya agar UI bisa
            // menampilkan kartu hasil pembayaran, bukan JSON mentah sebagai error biasa.
            val structured = parsePayFailure(e)
            val serverResponded = PpobErrorMessage.parse(e.message) != null ||
                e.javaClass.simpleName.contains("RestException")
            if (serverResponded) {
                loadHome(force = true)
            }
            if (structured != null) {
                Result.success(
                    PpobPayResult(
                        success = structured.success,
                        status = PpobTransactionStatus.from(structured.status),
                        refId = structured.refId,
                        transaction = structured.transaction?.toDomain(),
                        balance = structured.balance,
                        code = structured.code,
                        message = structured.message?.ifBlank { null }
                            ?: PpobErrorMessage.friendly(e.message)
                    )
                )
            } else {
                Result.failure(IllegalStateException(friendlyError(e), e))
            }
        } finally {
            _actionLoading.value = false
        }
    }

    private fun parsePayFailure(e: Exception): PpobPayResponseDto? {
        val embedded = PpobErrorMessage.embeddedJson(e.message) ?: return null
        val dto = runCatching {
            json.decodeFromString(PpobPayResponseDto.serializer(), embedded)
        }.getOrNull() ?: return null
        val status = dto.status?.trim()?.uppercase()
        if (status !in setOf("PENDING", "PROCESSING", "SUCCESS", "FAILED", "UNKNOWN")) return null
        return dto
    }

    suspend fun checkStatus(refId: String): Result<PpobPayResult> {
        _actionLoading.value = true
        return try {
            val response = client.functions.invoke("ppob-iak") {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
                setBody(PpobActionRequest(action = "status", refId = refId))
            }.body<PpobPayResponseDto>()
            val result = PpobPayResult(
                success = response.success,
                status = PpobTransactionStatus.from(response.status),
                refId = response.refId ?: refId,
                transaction = response.transaction?.toDomain(),
                balance = response.balance,
                code = response.code,
                message = response.message
            )
            if (result.status.isFinal) loadHome(force = true)
            Result.success(result)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    // -----------------------------------------------------------------------
    // Top up saldo per user via Midtrans (invoice unik + webhook + ledger)
    // -----------------------------------------------------------------------

    suspend fun loadTopupInvoices(): Result<List<PpobTopupInvoice>> {
        _topupInvoicesLoading.value = true
        _topupInvoicesError.value = null
        return try {
            val rows = client.postgrest.rpc(
                "ppob_my_topup_invoices",
                buildJsonObject { put("p_limit", 20) }
            ).decodeList<PpobTopupInvoiceDto>()
            val mapped = rows.map { it.toDomain() }
            _topupInvoices.value = mapped
            Result.success(mapped)
        } catch (e: Exception) {
            val message = friendlyError(e)
            _topupInvoicesError.value = message
            Result.failure(IllegalStateException(message, e))
        } finally {
            _topupInvoicesLoading.value = false
        }
    }

    suspend fun createMidtransTopup(amount: Long, method: String): Result<PpobTopupInvoice> {
        _actionLoading.value = true
        return try {
            val response = client.functions.invoke("ppob-midtrans") {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
                setBody(PpobMidtransRequest(action = "create", amount = amount, method = method))
            }.body<PpobMidtransResponseDto>()
            val invoice = response.invoice
            if (!response.success || invoice == null) {
                Result.failure(
                    IllegalStateException(
                        response.message?.ifBlank { null } ?: "Tagihan top up gagal dibuat."
                    )
                )
            } else {
                loadTopupInvoices()
                Result.success(invoice.toDomain())
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    suspend fun checkMidtransTopup(orderId: String): Result<PpobTopupInvoice> {
        _actionLoading.value = true
        return try {
            val response = client.functions.invoke("ppob-midtrans") {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
                setBody(PpobMidtransRequest(action = "status", orderId = orderId))
            }.body<PpobMidtransResponseDto>()
            val invoice = response.invoice
            if (!response.success || invoice == null) {
                Result.failure(
                    IllegalStateException(
                        response.message?.ifBlank { null } ?: "Status pembayaran belum dapat dicek."
                    )
                )
            } else {
                val mapped = invoice.toDomain()
                if (mapped.isPaid) {
                    loadHome(force = true)
                    loadTopups()
                }
                loadTopupInvoices()
                Result.success(mapped)
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    // -----------------------------------------------------------------------
    // Admin PPOB
    // -----------------------------------------------------------------------

    suspend fun loadAdminHome(): Result<PpobAdminHome> {
        return try {
            val raw = client.postgrest.rpc("ppob_admin_home").data
            val dto = json.decodeFromString(PpobAdminHomeDto.serializer(), raw)
            val mapped = dto.toDomain()
            _adminHome.value = mapped
            Result.success(mapped)
        } catch (e: Exception) {
            val message = friendlyError(e)
            _adminError.value = message
            Result.failure(IllegalStateException(message, e))
        }
    }

    suspend fun loadAdminMembers(): Result<List<PpobAdminMember>> {
        return try {
            val rows = client.postgrest.rpc("ppob_admin_list_members").decodeList<PpobAdminMemberDto>()
            val mapped = rows.map { it.toDomain() }
            _adminMembers.value = mapped
            Result.success(mapped)
        } catch (e: Exception) {
            val message = friendlyError(e)
            _adminError.value = message
            Result.failure(IllegalStateException(message, e))
        }
    }

    suspend fun loadAdminTopups(status: String = "PENDING"): Result<List<PpobAdminTopup>> {
        return try {
            val rows = client.postgrest.rpc(
                "ppob_admin_list_topups",
                buildJsonObject { put("p_status", status) }
            ).decodeList<PpobAdminTopupDto>()
            val mapped = rows.map { it.toDomain() }
            _adminTopups.value = mapped
            Result.success(mapped)
        } catch (e: Exception) {
            val message = friendlyError(e)
            _adminError.value = message
            Result.failure(IllegalStateException(message, e))
        }
    }

    suspend fun reviewTopup(id: String, approve: Boolean, note: String?): Result<Unit> {
        _actionLoading.value = true
        return try {
            client.postgrest.rpc(
                "ppob_admin_review_topup",
                buildJsonObject {
                    put("p_topup_id", id)
                    put("p_approve", approve)
                    put("p_note", note?.trim()?.ifBlank { null })
                }
            )
            loadAdminTopups("PENDING")
            loadAdminHome()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    suspend fun updateAdminMember(
        userId: String,
        role: String,
        active: Boolean,
        feeMin: Long,
        feeMax: Long,
        feeDefault: Long,
        canEdit: Boolean
    ): Result<Unit> {
        _actionLoading.value = true
        return try {
            client.postgrest.rpc(
                "ppob_admin_set_member",
                buildJsonObject {
                    put("p_user_id", userId)
                    put("p_role", role)
                    put("p_active", active)
                    put("p_fee_min", feeMin)
                    put("p_fee_max", feeMax)
                    put("p_fee_default", feeDefault)
                    put("p_can_edit", canEdit)
                }
            )
            loadAdminMembers()
            loadAdminHome()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    suspend fun adminAdjustBalance(userId: String, delta: Long, note: String): Result<Unit> {
        _actionLoading.value = true
        return try {
            client.postgrest.rpc(
                "ppob_admin_adjust_balance",
                buildJsonObject {
                    put("p_user_id", userId)
                    put("p_delta", delta)
                    put("p_note", note)
                }
            )
            loadAdminMembers()
            loadAdminHome()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    suspend fun setAdminFlags(enabled: Boolean, payEnabled: Boolean): Result<Unit> {
        _actionLoading.value = true
        return try {
            client.postgrest.rpc(
                "ppob_admin_set_flags",
                buildJsonObject {
                    put("p_enabled", enabled)
                    put("p_pay_enabled", payEnabled)
                }
            )
            loadAdminHome()
            loadHome(force = true)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    // -----------------------------------------------------------------------
    // Top up mandiri IAK (Check Balance + auto-kredit tanpa approval admin)
    // -----------------------------------------------------------------------

    suspend fun claimIakTopup(
        depositCode: String,
        nominal: Long,
        fee: Long,
        method: String
    ): Result<PpobTopupClaimResult> {
        _actionLoading.value = true
        return try {
            val response = client.functions.invoke("ppob-iak") {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
                setBody(
                    PpobActionRequest(
                        action = "topup_claim",
                        depositCode = depositCode,
                        nominal = nominal,
                        fee = fee,
                        method = method
                    )
                )
            }.body<PpobTopupClaimResponseDto>()

            if (!response.success) {
                val message = claimErrorMessage(response.code, response.message)
                Result.failure(IllegalStateException(message))
            } else {
                val result = PpobTopupClaimResult(
                    verified = response.verified,
                    already = response.already,
                    walletBalance = response.walletBalance,
                    iakBalance = response.iakBalance,
                    topup = response.topup?.toDomain(),
                    code = response.code,
                    message = response.message
                )
                loadTopups()
                loadHome(force = true)
                Result.success(result)
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    private fun claimErrorMessage(code: String?, message: String?): String = when (code?.trim()) {
        "PPOB_DISABLED" -> "Fitur PPOB belum diaktifkan admin."
        "PPOB_MEMBER_INACTIVE" -> "Akun PPOB tidak aktif."
        "PPOB_DEPOSIT_CODE_INVALID" -> "Kode deposit tidak valid (4–40 karakter huruf/angka)."
        "PPOB_DEPOSIT_MIN" -> "Minimal deposit IAK Rp 100.000."
        "PPOB_DEPOSIT_MAX" -> "Maksimal deposit IAK Rp 1.000.000."
        "PPOB_DEPOSIT_MULTIPLE" -> "Nominal deposit harus kelipatan Rp 100.000."
        "PPOB_DEPOSIT_FEE_INVALID" -> "Biaya layanan tidak valid."
        "PPOB_DEPOSIT_METHOD_INVALID" -> "Metode deposit tidak valid."
        "PPOB_DEPOSIT_CODE_USED" -> "Kode deposit sudah dipakai akun lain."
        "PPOB_DEPOSIT_REJECTED" -> "Catatan deposit ini ditolak. Buat deposit baru di halaman resmi IAK."
        "PPOB_DEPOSIT_AMOUNT_MISMATCH" -> "Nominal berbeda dengan catatan deposit sebelumnya. Gunakan nominal yang sama."
        "IAK_UNAVAILABLE" -> "Provider IAK tidak merespons saat cek saldo. Coba lagi."
        "IAK_BALANCE_FAILED" -> "Saldo deposit IAK tidak dapat dicek. Coba lagi."
        else -> message?.ifBlank { null } ?: "Top up belum dapat diproses."
    }

    // -----------------------------------------------------------------------
    // Deposit IAK resmi (catatan + verifikasi + Check Balance)
    // -----------------------------------------------------------------------

    suspend fun loadIakBalance(): Result<Long> {
        _iakBalanceLoading.value = true
        return try {
            val response = client.functions.invoke("ppob-iak") {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
                setBody(PpobActionRequest(action = "iak_balance"))
            }.body<PpobIakBalanceDto>()
            val balance = response.balance
            if (!response.success || balance == null) {
                val message = response.message?.ifBlank { null }
                    ?: providerMessage(response.code)
                _iakError.value = message
                Result.failure(IllegalStateException(message))
            } else {
                _iakBalance.value = balance
                _iakError.value = null
                Result.success(balance)
            }
        } catch (e: Exception) {
            val message = friendlyError(e)
            _iakError.value = message
            Result.failure(IllegalStateException(message, e))
        } finally {
            _iakBalanceLoading.value = false
        }
    }

    suspend fun loadIakDeposits(): Result<List<PpobIakDeposit>> {
        return try {
            val rows = client.postgrest.rpc("ppob_admin_iak_deposits")
                .decodeList<PpobIakDepositDto>()
            val mapped = rows.map { it.toDomain() }
            _iakDeposits.value = mapped
            Result.success(mapped)
        } catch (e: Exception) {
            val message = friendlyError(e)
            _iakError.value = message
            Result.failure(IllegalStateException(message, e))
        }
    }

    suspend fun recordIakDeposit(
        depositCode: String,
        nominal: Long,
        fee: Long,
        method: String,
        note: String?
    ): Result<Unit> {
        _actionLoading.value = true
        return try {
            try {
                client.postgrest.rpc(
                    "ppob_admin_record_iak_deposit",
                    buildJsonObject {
                        put("p_deposit_code", depositCode)
                        put("p_nominal", nominal)
                        put("p_fee", fee)
                        put("p_method", method)
                        put("p_note", note?.trim()?.ifBlank { null })
                    }
                )
            } catch (duplicate: Exception) {
                val raw = duplicate.message.orEmpty()
                if (!raw.contains("PPOB_DEPOSIT_CODE_EXISTS") && !raw.contains("duplicate key")) {
                    throw duplicate
                }
                // Sudah tercatat sebelumnya: anggap idempoten, lanjut cek saldo.
            }
            loadIakDeposits()
            _iakError.value = null
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    suspend fun verifyIakDeposit(
        id: String,
        approve: Boolean,
        iakBalance: Long?,
        note: String?
    ): Result<Unit> {
        _actionLoading.value = true
        return try {
            client.postgrest.rpc(
                "ppob_admin_verify_iak_deposit",
                buildJsonObject {
                    put("p_id", id)
                    put("p_approve", approve)
                    if (iakBalance != null) put("p_iak_balance", iakBalance)
                    put("p_note", note?.trim()?.ifBlank { null })
                }
            )
            loadIakDeposits()
            loadAdminHome()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e), e))
        } finally {
            _actionLoading.value = false
        }
    }

    private fun friendlyError(e: Exception): String = PpobErrorMessage.friendly(e.message)

    private fun providerMessage(code: String?): String = when (code?.trim()) {
        "14" -> "Pelanggan tidak ditemukan."
        "20" -> "Produk PLN pascabayar belum terdaftar di provider."
        "102" -> "IP server belum diizinkan provider IAK."
        else -> "Inquiry gagal (kode ${code ?: "-"})."
    }
}
