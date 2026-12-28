package com.example.ppob.data

import com.example.data.network.SupabaseClient
import com.example.ppob.data.PpobAdminTopupResultDto
import com.example.ppob.domain.PpobAdminHome
import com.example.ppob.domain.PpobAdminMember
import com.example.ppob.domain.PpobBillerTopupPolicy
import com.example.ppob.domain.PpobErrorMessage
import com.example.ppob.domain.PpobHome
import com.example.ppob.domain.PpobInquiry
import com.example.ppob.domain.PpobPayResult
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

    private val _actionLoading = MutableStateFlow(false)
    val actionLoading: StateFlow<Boolean> = _actionLoading.asStateFlow()

    private val _adminHome = MutableStateFlow<PpobAdminHome?>(null)
    val adminHome: StateFlow<PpobAdminHome?> = _adminHome.asStateFlow()

    private val _adminMembers = MutableStateFlow<List<PpobAdminMember>>(emptyList())
    val adminMembers: StateFlow<List<PpobAdminMember>> = _adminMembers.asStateFlow()

    private val _adminError = MutableStateFlow<String?>(null)
    val adminError: StateFlow<String?> = _adminError.asStateFlow()

    private val _providerBalance = MutableStateFlow<Long?>(null)
    val providerBalance: StateFlow<Long?> = _providerBalance.asStateFlow()

    private val _providerBalanceLoading = MutableStateFlow(false)
    val providerBalanceLoading: StateFlow<Boolean> = _providerBalanceLoading.asStateFlow()

    private val _providerBalanceError = MutableStateFlow<String?>(null)
    val providerBalanceError: StateFlow<String?> = _providerBalanceError.asStateFlow()

    private var homeLoadedAtMs: Long = 0L
    private val homeTtlMs: Long = 20_000L

    fun reset() {
        _home.value = null
        _homeError.value = null
        _transactions.value = emptyList()
        _transactionsError.value = null
        _adminHome.value = null
        _adminMembers.value = emptyList()
        _adminError.value = null
        _providerBalance.value = null
        _providerBalanceError.value = null
        homeLoadedAtMs = 0L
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
            val response = client.functions.invoke("ppob-digiflazz") {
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
            val response = client.functions.invoke("ppob-digiflazz") {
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
            val response = client.functions.invoke("ppob-digiflazz") {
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
    // Saldo deposit Digiflazz (resmi cek-saldo) - khusus admin PPOB
    // -----------------------------------------------------------------------

    suspend fun loadProviderBalance(): Result<Long> {
        _providerBalanceLoading.value = true
        _providerBalanceError.value = null
        return try {
            val response = client.functions.invoke("ppob-digiflazz") {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
                setBody(PpobActionRequest(action = "balance"))
            }.body<PpobBalanceResponseDto>()
            val balance = response.balance
            if (!response.success || balance == null) {
                val message = response.message?.ifBlank { null }
                    ?: PpobErrorMessage.friendly(response.code ?: "")
                throw IllegalStateException(message)
            }
            _providerBalance.value = balance
            Result.success(balance)
        } catch (e: Exception) {
            val message = friendlyError(e)
            _providerBalanceError.value = message
            Result.failure(IllegalStateException(message, e))
        } finally {
            _providerBalanceLoading.value = false
        }
    }

    // -----------------------------------------------------------------------
    // Admin -> biller wallet (idempoten, request UUID)
    // -----------------------------------------------------------------------

    suspend fun adminTopupBiller(
        userId: String,
        amount: Long,
        note: String,
        requestId: String = PpobBillerTopupPolicy.newRequestId()
    ): Result<PpobAdminTopupResultDto> {
        _actionLoading.value = true
        return try {
            val raw = client.postgrest.rpc(
                "ppob_admin_topup_biller",
                buildJsonObject {
                    put("p_user_id", userId)
                    put("p_amount", amount)
                    put("p_note", note.trim())
                    put("p_request_id", requestId)
                }
            ).data
            val result = json.decodeFromString(PpobAdminTopupResultDto.serializer(), raw)
            loadAdminMembers()
            loadAdminHome()
            Result.success(result)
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
        "102" -> "IP server belum diizinkan provider Digiflazz."
        else -> "Inquiry gagal (kode ${code ?: "-"})."
    }
}
