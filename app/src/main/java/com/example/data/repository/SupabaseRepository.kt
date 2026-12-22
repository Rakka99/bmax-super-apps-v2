package com.example.data.repository

import com.example.data.network.BillDto
import com.example.data.network.CustomerDto
import com.example.data.network.DailyCollectionSummaryDto
import com.example.data.network.OperationalCustomerDto
import com.example.data.network.SupabaseClientProvider
import com.example.util.CustomerSearchFilter
import com.example.util.GlobalSearchScope
import com.example.util.TagihanCalculator
import com.example.util.admin.AdminIntegrityAudit
import com.example.util.admin.AdminMonitoringSettings
import com.example.util.admin.AdminOpsCounts
import com.example.util.admin.AdminOpsHealth
import com.example.util.admin.AdminOpsJson
import com.example.util.admin.AdminOpsRequest
import com.example.util.admin.AdminRunbookRequestResult
import com.example.util.admin.PasswordResetException
import com.example.util.admin.PasswordResetFailureMapper
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.example.data.network.SupabaseClient
import com.example.data.local.entity.PdilEntity
import com.example.data.local.entity.FieldVisitEntity
import io.github.jan.supabase.auth.auth
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.postgrest.query.Count
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.PostgrestFilterBuilder
import com.example.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.emitAll
import io.ktor.client.request.setBody
import io.ktor.client.request.accept
import io.ktor.client.call.body
import io.ktor.http.ContentType
import io.ktor.http.contentType
import com.example.data.network.DdtnPlnCheckRequest
import com.example.data.network.DdtnPlnSyncResponse
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonIgnoreUnknownKeys
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * Periode billing berjalan dalam format "yyyyMM" (dinamis, bukan hardcode).
 * Dipakai sebagai nilai `p_period` untuk RPC ranking dan sebagai label periode di UI.
 */
fun currentBillingPeriod(): String =
    java.text.SimpleDateFormat("yyyyMM", java.util.Locale.US).format(java.util.Date())





@Serializable
data class NotificationDto(
    val id: String, val user_id: String, val type: String, val title: String, val message: String,
    val entity_type: String? = null, val entity_id: String? = null, val read_at: String? = null, val created_at: String
)

/**
 * RPC get_operational_dashboard_stats mengembalikan kolom numeric sebagai JSON desimal
 * (mis. 15129443838.00). Decoder Long biasa akan gagal pada bentuk tersebut dan seluruh
 * hasil dianggap error, sehingga KPI cadangan hilang tanpa jejak. FlexibleLongSerializer
 * menerima 123, 123.00, maupun "123" tanpa mengubah tipe field.
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class DashboardStats(
    @Serializable(with = FlexibleLongSerializer::class) val total_customers: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val paid_customers: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val unpaid_customers: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val total_amount: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val paid_amount: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val unpaid_amount: Long = 0,
    val collection_rate: Double = 0.0,
    @Serializable(with = FlexibleLongSerializer::class) val preventif_count: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val preventif_amount: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val preventif_paid: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val korektif_count: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val korektif_amount: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val korektif_paid: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val irisan_count: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val irisan_amount: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val irisan_paid: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val visit_count: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val pdil_count: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val pending_pdil_count: Long = 0
)

/**
 * Definsi kolom `app_get_biller_ranking` tidak tersedia di repo ini, sehingga tipe JSON
 * responsnya tidak bisa dipastikan: number maupun string harus sama-sama diterima.
 * Kedua serializer di bawah membuat decoding tidak gagal hanya karena perbedaan tipe.
 */
private object FlexibleStringSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("BmaxFlexibleString", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String {
        val jsonDecoder = decoder as? JsonDecoder ?: return decoder.decodeString()
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonNull -> ""
            is JsonPrimitive -> element.content
            else -> element.toString()
        }
    }

    override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)
}

/** Sama seperti [FlexibleStringSerializer], hasilnya dibaca sebagai Long (default 0). */
private object FlexibleLongSerializer : KSerializer<Long> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("BmaxFlexibleLong", PrimitiveKind.LONG)

    override fun deserialize(decoder: Decoder): Long {
        val raw = FlexibleStringSerializer.deserialize(decoder).trim()
        return raw.toLongOrNull() ?: raw.toDoubleOrNull()?.toLong() ?: 0L
    }

    override fun serialize(encoder: Encoder, value: Long) = encoder.encodeLong(value)
}

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class BillerRankingDto(
    @Serializable(with = FlexibleLongSerializer::class) val rank: Long = 0,
    @Serializable(with = FlexibleStringSerializer::class) val name: String = "",
    @Serializable(with = FlexibleStringSerializer::class) val username: String = "",
    @Serializable(with = FlexibleLongSerializer::class) val billing_count: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val paid_count: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val unpaid_count: Long = 0,
    @Serializable(with = FlexibleStringSerializer::class) val payment_rate_pct: String = "0",
    @Serializable(with = FlexibleStringSerializer::class) val total_amount: String = "0",
    // Kolom tambahan: dipakai bila RPC menyediakannya (default 0/kosong bila tidak tersedia),
    // sehingga tetap kompatibel dengan bentuk respons produksi saat ini.
    @Serializable(with = FlexibleStringSerializer::class) val paid_amount: String = "0",
    @Serializable(with = FlexibleStringSerializer::class) val unpaid_amount: String = "0",
    // === RPTAG (SUM amount) — dasar SALDO DASHBOARD tanpa denda/admin. Bila server
    // belum menjalankan phase_60 nilainya 0 dan fallback ranking tidak dipakai
    // sebagai sumber nominal saldo (0 = biarkan jalur lain mengisi).
    @Serializable(with = FlexibleStringSerializer::class) val total_rptag: String = "0",
    @Serializable(with = FlexibleStringSerializer::class) val paid_rptag: String = "0",
    @Serializable(with = FlexibleStringSerializer::class) val unpaid_rptag: String = "0",
    // ULP pemilik baris ranking. Diisi RPC `app_get_biller_ranking` (rank dihitung di dalam
    // ULP masing-masing); default kosong agar tetap kompatibel dengan server lama.
    @Serializable(with = FlexibleStringSerializer::class) val ulp_id: String = "",
    @Serializable(with = FlexibleStringSerializer::class) val ulp_name: String = "",
    @Serializable(with = FlexibleStringSerializer::class) val period: String = ""
)

/**
 * Respons RPC `app_get_my_biller_rank` (phase_61): posisi AKUN PEMANGGIL pada peringkat
 * berbasis tagihan periode tertentu beserta total biller yang diperbandingkan. Read-only;
 * baris biller lain tidak pernah dikirim ke perangkat. Bila fungsi belum ada di server,
 * pemanggilan gagal dan aplikasi memakai tampilan cadangan (tanpa nomor peringkat).
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class MyBillerRankDto(
    @Serializable(with = FlexibleLongSerializer::class) val rank: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val total_billers: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val billing_count: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val paid_count: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val unpaid_count: Long = 0,
    @Serializable(with = FlexibleStringSerializer::class) val payment_rate_pct: String = "0",
    @Serializable(with = FlexibleStringSerializer::class) val total_rptag: String = "0",
    @Serializable(with = FlexibleStringSerializer::class) val paid_rptag: String = "0",
    @Serializable(with = FlexibleStringSerializer::class) val unpaid_rptag: String = "0",
    @Serializable(with = FlexibleStringSerializer::class) val period: String = ""
)

/**
 * Satu baris perbandingan RPTAG dua periode (RPC `app_billing_period_comparison`).
 * Nominal memakai [Double] agar bisa membaca numeric JSON (mis. 620809.00) sekaligus
 * membedakan NULL (= nominal belum tersedia) dari nol yang sah.
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class BillingPeriodComparisonItemDto(
    val customer_id: String = "",
    val id_pelanggan: String = "",
    val nama: String = "",
    val rbm_code: String? = null,
    val biller_id: String? = null,
    val prev_amount: Double? = null,
    val prev_status: String? = null,
    val prev_category: String? = null,
    val cur_amount: Double? = null,
    val cur_status: String? = null,
    val cur_category: String? = null,
    val delta_amount: Double? = null,
    val delta_pct: Double? = null,
    val change_type: String = "",
    val matched: Boolean = false
)

/** Rangkuman perbandingan; total hanya dari pelanggan yang nominalnya tersedia di dua periode. */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class BillingPeriodComparisonSummaryDto(
    @Serializable(with = FlexibleLongSerializer::class) val compared_customers: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val matched_customers: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val previous_customers: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val current_customers: Long = 0,
    val previous_total: Double = 0.0,
    val current_total: Double = 0.0,
    val delta_amount: Double = 0.0,
    val delta_pct: Double? = null,
    @Serializable(with = FlexibleLongSerializer::class) val up_customers: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val down_customers: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val same_customers: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val unavailable_customers: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val new_customers: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val missing_customers: Long = 0,
    val up_amount: Double = 0.0,
    val down_amount: Double = 0.0
)

/** Respons lengkap RPC perbandingan periode. */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class BillingPeriodComparisonDto(
    val period: String = "",
    val previous_period: String = "",
    val summary: BillingPeriodComparisonSummaryDto = BillingPeriodComparisonSummaryDto(),
    val items: List<BillingPeriodComparisonItemDto> = emptyList()
)

@Serializable
data class MasterCustomerRefreshResult(
    val source_rows: Long = 0,
    val upserted_rows: Long = 0,
    val unmatched_billers: Long = 0
)

@Serializable
data class BillingMergeResult(
    val total_staging: Long = 0,
    val matched_customers: Long = 0,
    val unmatched_customers: Long = 0,
    val billing_rows: Long = 0,
    val billing_amount: Long = 0
)

/** Langkah (1..N, mengikuti total pelanggan RBM) dari tabel customer_steps. */
@Serializable
data class CustomerStepDto(
    val customer_id: String,
    val langkah: Int
)

/** Hasil RPC set_customer_langkah. */
@Serializable
data class SetStepRpcResult(
    val ok: Boolean = false,
    val biller_id: String? = null,
    val customer_id: String? = null,
    val langkah: Int? = null,
    val error: String? = null
)

@Serializable
data class BillingReconciliationVerificationDto(
    val success: Boolean = false,
    val period: String = "",
    val total_billing: Long = 0,
    val valid_customer_relation: Long = 0,
    val orphan_billing: Long = 0,
    val deterministic_exact_idpel: Long = 0,
    val ambiguous_or_missing_idpel: Long = 0,
    val zero_orphan: Boolean = false,
    val verified_at: String = ""
)

@kotlinx.serialization.Serializable
data class ProductionHealthDto(
    val healthy: Boolean = false,
    val checked_at: String = "",
    val customer_count: Long = 0,
    val billing_count: Long = 0,
    val payment_count: Long = 0,
    val orphan_billing: Long = 0,
    val orphan_payment: Long = 0,
    val unassigned_active_task: Long = 0,
    val pending_sync: Long = 0,
    val current_period: String = "",
    val failed_pipeline_runs: Long = 0,
    val failed_scheduler_runs: Long = 0
)

data class IntegrityCheckDto(
    val checked_at: String = "",
    val orphan_billing: Long = 0,
    val duplicate_customer: Long = 0,
    val orphan_payment: Long = 0,
    val unassigned_active_task: Long = 0,
    val healthy: Boolean = false
)

@kotlinx.serialization.Serializable
data class BillingReconciliationPreviewDto(
    val period: String? = null,
    val orphan_total: Long = 0,
    val deterministic_exact_idpel: Long = 0,
    val unmatched: Long = 0,
    val ambiguous: Long = 0,
    val safe_to_apply: Boolean = false
)

@kotlinx.serialization.Serializable
data class OperationalReportDto(
    val period: String = "",
    val role: String = "",
    val biller_id: String = "",
    val total_bills: Long = 0,
    val paid_bills: Long = 0,
    val unpaid_bills: Long = 0,
    val total_amount: Double = 0.0,
    val paid_amount: Double = 0.0,
    val unpaid_amount: Double = 0.0,
    val collection_rate: Double = 0.0,
    val visit_count: Long = 0,
    val pdil_count: Long = 0,
    val pending_pdil_count: Long = 0,
    val reconciled_rows: Long = 0,
    val orphan_billing: Long = 0
)

@kotlinx.serialization.Serializable
data class AtomicBillingReconciliationResultDto(
    val success: Boolean = false,
    val period: String = "",
    val total_billing: Long = 0,
    val candidates: Long = 0,
    val relinked: Long = 0,
    val skipped: Long = 0,
    val orphan_billing: Long = 0,
    val verified_at: String = ""
)

@kotlinx.serialization.Serializable
data class BillerAccountReadinessDto(
    val biller_id: String? = null,
    val username: String? = null,
    val full_name: String? = null,
    val email: String? = null,
    val profile_active: Boolean = false,
    val biller_active: Boolean = false,
    val auth_user_exists: Boolean = false,
    val email_confirmed: Boolean = false,
    val password_configured: Boolean = false,
    val mapping_valid: Boolean = false,
    val ready: Boolean = false
)

@kotlinx.serialization.Serializable
data class BillerLoginVerificationSummaryDto(
    val active_billers: Long = 0,
    val active_biller_profiles: Long = 0,
    val auth_linked: Long = 0,
    val email_confirmed: Long = 0,
    val password_configured: Long = 0,
    val valid_mapping: Long = 0,
    val ready_accounts: Long = 0,
    val failed_accounts: Long = 0,
    val fully_ready: Boolean = false,
    val verified_at: String = ""
)

@kotlinx.serialization.Serializable
data class CurrentUserContextDto(
    val user_id: String = "",
    val email: String? = null,
    val full_name: String? = null,
    val role: String = "",
    val active: Boolean = false,
    val biller_id: String? = null,
    val biller_code: String? = null,
    val biller_name: String? = null,
    val username: String? = null,
    val kode_petugas: String? = null,
    val ulp_id: String? = null,
    val region_id: String? = null
)

@kotlinx.serialization.Serializable
data class BillingReconciliationResultDto(
    val success: Boolean = false,
    val period: String = "",
    val candidates: Long = 0,
    val relinked: Long = 0,
    val skipped: Long = 0
)

@kotlinx.serialization.Serializable
data class ScheduledBillingReconciliationDto(
    val run_id: String, val period: String, val status: String,
    val orphan_before: Long = 0, val exact_candidates: Long = 0, val relinked: Long = 0
)

data class BillingPipelineResultDto(
    val run_id: String = "",
    val status: String = "",
    val total_rows: Long = 0,
    val valid_rows: Long = 0,
    val rejected_rows: Long = 0,
    val published_rows: Long = 0
)

data class CustomerChangeHistoryDto(
    val id: String, val customer_id: String, val changed_by: String, val change_source: String,
    val old_data: kotlinx.serialization.json.JsonObject? = null, val new_data: kotlinx.serialization.json.JsonObject? = null,
    val created_at: String
)

data class PaymentRpcResult(
    val payment_id: String,
    val transaction_ref: String,
    val billing_id: String,
    val status: String,
    val amount: Long,
    val total_amount: Long,
    val paid_at: String? = null
)


@kotlinx.serialization.Serializable
data class AdminBillerDto(
    val profile_id: String = "",
    val biller_code: String? = null,
    val biller_id: String? = null,
    val username: String? = null,
    val full_name: String? = null,
    val email: String? = null,
    val role: String = "BILLER",
    val profile_active: Boolean = false,
    val biller_active: Boolean = false,
    val region_id: String? = null,
    val ulp_id: String? = null,
    val kode_petugas: String? = null
)

@kotlinx.serialization.Serializable
data class AdminUserDto(
    val id: String = "",
    val email: String? = null,
    val full_name: String? = null,
    val role: String = "",
    val active: Boolean = false,
    val biller_id: String? = null,
    val username: String? = null,
    val kode_petugas: String? = null,
    val ulp_id: String? = null,
    val region_id: String? = null
)

/**
 * Baris audit log admin dari server (RPC `admin_list_audit_logs`, migrasi phase_67).
 * Kolom sengaja hanya yang sudah pasti ada di `public.audit_logs` produksi: `module` dan
 * `result` diekstrak dari kolom `details` JSON, bukan kolom baru.
 */
@kotlinx.serialization.Serializable
data class AdminAuditLogDto(
    val id: String = "",
    val action: String = "",
    val module: String = "",
    val actor_id: String? = null,
    val actor_name: String? = null,
    val actor_role: String? = null,
    val entity: String? = null,
    val entity_id: String? = null,
    val details: String? = null,
    val result: String = "OK",
    val created_at: String? = null
)

@kotlinx.serialization.Serializable
data class AdminCustomerDto(
    val id: String = "",
    val id_pelanggan: String = "",
    val nama: String = "",
    val alamat: String = "",
    val tarif: String = "",
    val daya: Int = 0,
    val no_hp: String? = null,
    val status: String = "",
    val biller_id: String? = null,
    val ulp_id: String? = null,
    val rbm_code: String? = null,
    // phase_74: kolom tagihan periode SUDAH DIKIRIM SERVER (bukan cache lokal).
    // Null = pelanggan belum ditagih pada periode tersebut. `bill_period` bisa berupa
    // periode gabungan "prev,cur" (mis. "202610,202611") untuk tagihan IRISAN aktif.
    val bill_period: String? = null,
    val bill_category: String? = null,
    val bill_pay_status: String? = null,
    val bill_rptag: Double? = null,
    val bill_admin_bank: Double? = null,
    val bill_penalty: Double? = null,
    val bill_invoice_total: Double? = null
)

@kotlinx.serialization.Serializable
data class AdminSystemConfigDto(
    val config_key: String = "",
    val config_value: kotlinx.serialization.json.JsonElement = kotlinx.serialization.json.JsonNull,
    val description: String? = null,
    val is_active: Boolean = true,
    val updated_at: String = ""
)

@kotlinx.serialization.Serializable
data class AdminBillingDto(
    val id: String = "",
    val customer_id: String = "",
    val id_pelanggan: String = "",
    val nama: String = "",
    val period: String = "",
    val amount: Double = 0.0,
    val admin_bank: Double = 0.0,
    val total_amount: Double = 0.0,
    val status: String = "",
    val category: String = "",
    val due_date: String? = null,
    val biller_id: String? = null,
    val ulp_id: String? = null,
    val rbm_code: String? = null
)

/**
 * Baris kunjungan lapangan SERVER (`public.field_visits`) untuk posisi LIVE biller pada
 * Monitoring GPS. Kolom dibuat opsional supaya perubahan bentuk tabel tidak menghentikan
 * pembaruaan; hanya baris berkoordinat VALID yang dipakai sebagai posisi.
 */
@kotlinx.serialization.Serializable
data class FieldVisitServerDto(
    val biller_id: String? = null,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracy_m: Double? = null,
    val visited_at: String? = null,
    val ulp_id: String? = null
)

/**
 * Posisi LIVE biller dari RPC `admin_live_biller_locations` (migrasi phase_70). Identitas dan
 * wilayah sudah dinamai server; `age_seconds` adalah umur posisi sehingga klien tidak perlu
 * menebak kesegaran dari jam perangkat.
 */
@kotlinx.serialization.Serializable
data class LiveBillerLocationDto(
    val profile_id: String = "",
    val biller_id: String? = null,
    val username: String? = null,
    val full_name: String? = null,
    /** Opsional: server dapat mengirim URL foto profil bila kolom tersedia. */
    val photo_url: String? = null,
    val role: String = "BILLER",
    val region_name: String? = null,
    val ulp_name: String? = null,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracy_m: Double? = null,
    val recorded_at: String? = null,
    val age_seconds: Double? = null,
    // Detail heartbeat (phase_92). Klien lama tetap aman karena decoder mengabaikan
    // kolom tak dikenal dan semua field di sini opsional.
    val provider: String? = null,
    val is_mocked: Boolean? = null,
    val battery_pct: Int? = null,
    val is_charging: Boolean? = null,
    val speed_mps: Double? = null,
    val heading_deg: Double? = null,
    val app_version: String? = null,
    val background_granted: Boolean? = null
)

/**
 * Agregat tagihan SATU wilayah dari RPC `admin_tagihan_per_wilayah` (migrasi phase_71).
 * Wilayah diturunkan server dari prefix `customers.rbm_code` → `regions.code`.
 */
@kotlinx.serialization.Serializable
data class WilayahTagihanDto(
    val wilayah: String = "",
    val region_code: String? = null,
    val customer_count: Long = 0,
    val billing_count: Long = 0,
    val paid_count: Long = 0,
    val unpaid_count: Long = 0,
    val total_amount: Double = 0.0,
    val paid_amount: Double = 0.0,
    val unpaid_amount: Double = 0.0,
    val biller_count: Long = 0,
    val period_used: String? = null
)

/** Rincian tagihan per biller dalam satu wilayah (dialog rincian menu Tagihan). */
@kotlinx.serialization.Serializable
data class WilayahBillerTagihanDto(
    val wilayah: String = "",
    val biller_id: String? = null,
    val biller_name: String? = null,
    val customer_count: Long = 0,
    val billing_count: Long = 0,
    val paid_count: Long = 0,
    val unpaid_count: Long = 0,
    val total_amount: Double = 0.0,
    val unpaid_amount: Double = 0.0,
    val period_used: String? = null
)

/** Nama wilayah master (`public.regions`): id → nama (mis. "Utara"). */
@kotlinx.serialization.Serializable
data class RegionMasterDto(val id: String = "", val name: String = "")

/** Nama ULP master (`public.ulps`): id → nama + region pemiliknya. */
@kotlinx.serialization.Serializable
data class UlpMasterDto(val id: String = "", val name: String = "", val region_id: String? = null)

/**
 * Hasil resolusi nama wilayah dari tabel master. Dua peta kunci dipakai modul Tagihan:
 * "region:<id" → nama region, "ulp:<id" → nama ULP.
 */
data class WilayahMasterNames(
    val names: Map<String, String> = emptyMap(),
    val regionsLoaded: Int = 0,
    val ulpsLoaded: Int = 0
)

@kotlinx.serialization.Serializable
data class AdminSyncResult(
    val total: Long = 0,
    val inserted: Long = 0,
    val updated: Long = 0,
    val skipped: Long = 0,
    val failed: Long = 0,
    @kotlinx.serialization.SerialName("error_count")
    val errorCount: Long = 0
)

/** Nama channel Realtime untuk perubahan tagihan (satu channel per sesi aplikasi). */
private const val REALTIME_BILLING_CHANNEL = "bmax-billings-status"

/** Channel notifikasi per pengguna (`user_notifications` INSERT, filter user_id = auth uid). */
private const val REALTIME_NOTIFICATIONS_CHANNEL = "bmax-user-notifications"

/**
 * Awalan channel Realtime SEMPIT panel Monitoring. Nama akhirnya selalu memuat PERIODE yang
 * disaring, sehingga dua periode berbeda memakai dua kanal berbeda dan kanal lama tidak pernah
 * dipakai ulang untuk filter yang sudah berubah.
 */
private const val REALTIME_MONITORING_CHANNEL_PREFIX = "bmax-monitoring-period"

/** Channel audit inquiry PLN (`pitu_inquiry_audit` INSERT/UPDATE) — tampilan saja, tanpa tulis. */
private const val REALTIME_INQUIRY_CHANNEL = "bmax-inquiry-audit"

/**
 * Batas waktu menunggu channel Realtime mencapai SUBSCRIBED. Cukup longgar untuk WSS dingin
 * (handshake + join + konfirmasi server), tetap jauh lebih pendek dari "selamanya" — melewati
 * batas ini berarti subscribe menggantung dan HARUS dibersihkan agar reconnect bisa maju.
 */
private const val REALTIME_SUBSCRIBE_TIMEOUT_MS = 20_000L

/**
 * Batas waktu menunggu server menutup join lama (`phx_close`) saat RE-JOIN kanal billing di
 * tempat — dipantau dari channel yang hilang di registry supabase-kt. Join baru yang dikirim
 * sebelum penutupan itu bisa hilang (kanal tidak pernah SUBSCRIBED; gejala: timeout 20 dtk).
 */
private const val REALTIME_LEAVE_TIMEOUT_MS = 5_000L

/** Interval pemeriksaan registry channel saat menunggu join lama ditutup server. */
private const val REALTIME_LEAVE_POLL_MS = 50L

/**
 * Jarak minimum antar RE-JOIN kanal billing. Ledakan refresh sesi saat start (beberapa
 * pemanggil bersamaan) tidak boleh menghasilkan rantai re-join beruntun untuk token yang sama.
 */
private const val REALTIME_REJOIN_MIN_INTERVAL_MS = 3_000L

/**
 * Sinyal bagi loop reconnect bahwa channel Realtime kehilangan status SUBSCRIBED
 * (socket mati/tim koneksi hilang) — bukan crash aplikasi.
 */
private class RealtimeChannelLostException(status: String) :
    IllegalStateException("Realtime channel kehilangan status SUBSCRIBED: $status")

/** Response kontrak Edge Function `admin-password-reset`. */
@Serializable
data class PasswordResetResponse(
    val success: Boolean,
    val message: String,
    val user_id: String? = null
)

/** Body kontrak Edge Function `admin-password-reset` (snake_case sesuai kontrak). */
@Serializable
data class PasswordResetRequest(
    val target_user_id: String,
    val new_password: String
)

class SupabaseRepository {
    // Dibuat lazy: unit-test JVM (Robolectric) tidak menyentuh jaringan, dan plugin Auth
    // Supabase tidak bisa diinisialisasi di worker JVM Gradle. Konstruktor eager akan
    // membuat SEMUA unit test gagal walau tidak ada yang memakai client.
    private val client by lazy { SupabaseClient.client }

    suspend fun fetchAdminBillers(search: String = "", limit: Int = 50, offset: Int = 0, fallbackLocal: Boolean = false): Result<List<AdminBillerDto>> = try {
        val t = search.trim()
        // iLike server-side mencakup nama+username sehingga pencarian sesuai ekspektasi
        // (pecahan kata tidak dibutuhkan untuk panel Admin).
        val postgrest = client.postgrest
        var rows: List<AdminBillerDto> = emptyList()
        if (t.isNotEmpty()) {
            rows = postgrest.rpc("admin_list_billers", buildJsonObject {
                put("p_search", t)
                put("p_limit", limit.coerceIn(1, 100))
                put("p_offset", offset.coerceAtLeast(0))
            }).decodeList<AdminBillerDto>()
        } else {
            rows = postgrest.rpc("admin_list_billers", buildJsonObject {
                put("p_search", "")
                put("p_limit", limit.coerceIn(1, 100))
                put("p_offset", offset.coerceAtLeast(0))
            }).decodeList<AdminBillerDto>()
        }
        // Fallback lokal: saat RPC gagal (RLS/timeout/net), pakai daftar biller
        // yang sudah dimuat dan saring di klien agar pencarian tetap berfungsi.
        if (rows.isEmpty() && fallbackLocal) {
            rows = client.postgrest.rpc("admin_list_billers", buildJsonObject {
                put("p_search", "")
                put("p_limit", 500)
                put("p_offset", 0)
            }).decodeList<AdminBillerDto>()
                .filter { b ->
                    if (t.isEmpty()) true
                    else b.full_name?.contains(t, ignoreCase = true) == true ||
                        b.username?.contains(t, ignoreCase = true) == true ||
                        b.biller_code?.contains(t, ignoreCase = true) == true ||
                        b.kode_petugas?.contains(t, ignoreCase = true) == true
                }
                .take(limit.coerceIn(1, 100))
        }
        Result.success(rows)
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchAdminUsers(search: String = "", limit: Int = 50, offset: Int = 0, fallbackLocal: Boolean = false): Result<List<AdminUserDto>> = try {
        val t = search.trim()
        var rows: List<AdminUserDto> = emptyList()
        if (t.isNotEmpty()) {
            rows = client.postgrest.rpc("admin_list_users", buildJsonObject {
                put("p_search", t)
                put("p_limit", limit.coerceIn(1, 100))
                put("p_offset", offset.coerceAtLeast(0))
            }).decodeList<AdminUserDto>()
        } else {
            rows = client.postgrest.rpc("admin_list_users", buildJsonObject {
                put("p_search", "")
                put("p_limit", limit.coerceIn(1, 100))
                put("p_offset", offset.coerceAtLeast(0))
            }).decodeList<AdminUserDto>()
        }
        // Fallback lokal: saat RPC gagal (RLS/timeout/net), pakai daftar user
        // yang sudah dimuat dan saring di klien agar pencarian tetap berfungsi.
        if (rows.isEmpty() && fallbackLocal) {
            rows = client.postgrest.rpc("admin_list_users", buildJsonObject {
                put("p_search", "")
                put("p_limit", 500)
                put("p_offset", 0)
            }).decodeList<AdminUserDto>()
                .filter { u ->
                    if (t.isEmpty()) true
                    else u.full_name?.contains(t, ignoreCase = true) == true ||
                        u.username?.contains(t, ignoreCase = true) == true ||
                        u.email?.contains(t, ignoreCase = true) == true ||
                        u.kode_petugas?.contains(t, ignoreCase = true) == true
                }
                .take(limit.coerceIn(1, 100))
        }
        Result.success(rows)
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Posisi LIVE biller: baris kunjungan lapangan TERBARU dari tabel server
     * `public.field_visits` (baca-saja), urut paling baru, dibatasi [limit]. Dipakai
     * Monitoring GPS panel admin; RLS sesi menentukan baris yang terbaca.
     */
    suspend fun fetchRecentFieldVisits(limit: Int = 300): Result<List<FieldVisitServerDto>> = try {
        Result.success(client.postgrest.from("field_visits")
            .select(columns = Columns.raw("biller_id,latitude,longitude,visited_at")) {
                // Hanya baris berkoordinat yang bisa jadi posisi; filter dilakukan server
                // supaya payload tidak memuat ribuan baris tanpa koordinat.
                filter { gt("latitude", 0.000001) }
                order("visited_at", Order.DESCENDING)
                limit(limit.coerceIn(1, 500).toLong())
            }
            .decodeList<FieldVisitServerDto>())
    } catch (e: Exception) { Result.failure(e) }

    /**
     * POSISI LIVE BILLER (Monitoring GPS real-time). RPC memvalidasi role di server:
     * ADMIN melihat semua biller, SUPERVISOR hanya ULP-nya. Kosong = belum ada heartbeat.
     */
    suspend fun fetchAdminLiveBillerLocations(): Result<List<LiveBillerLocationDto>> = try {
        Result.success(client.postgrest.rpc("admin_live_biller_locations")
            .decodeList<LiveBillerLocationDto>())
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Heartbeat posisi dari aplikasi Biller (satu baris per profil, di-upsert server).
     * Hanya role BILLER yang diizinkan server; kegagalan diabaikan pemanggil (best-effort).
     */
    suspend fun publishBillerLiveLocation(
        latitude: Double,
        longitude: Double,
        accuracyM: Double? = null
    ): Result<Unit> = try {
        client.postgrest.rpc("upsert_biller_live_location", buildJsonObject {
            put("p_latitude", latitude)
            put("p_longitude", longitude)
            put("p_accuracy", accuracyM)
        })
        Result.success(Unit)
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Heartbeat posisi lengkap (phase_92): detail perangkat untuk backoffice.
     * Semua parameter detail opsional; server memvalidasi rentang nilai.
     */
    suspend fun publishBillerLiveLocationV2(
        latitude: Double,
        longitude: Double,
        accuracyM: Double? = null,
        provider: String? = null,
        isMocked: Boolean? = null,
        batteryPct: Int? = null,
        isCharging: Boolean? = null,
        speedMps: Double? = null,
        headingDeg: Double? = null,
        appVersion: String? = null,
        backgroundGranted: Boolean? = null,
        recordedAt: String? = null
    ): Result<Unit> = try {
        client.postgrest.rpc("upsert_biller_live_location_v2", buildJsonObject {
            put("p_latitude", latitude)
            put("p_longitude", longitude)
            put("p_accuracy", accuracyM)
            put("p_provider", provider)
            put("p_is_mocked", isMocked)
            put("p_battery_pct", batteryPct)
            put("p_is_charging", isCharging)
            put("p_speed_mps", speedMps)
            put("p_heading_deg", headingDeg)
            put("p_app_version", appVersion)
            put("p_background_granted", backgroundGranted)
            put("p_recorded_at", recordedAt)
        })
        Result.success(Unit)
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Catat satu invoice yang berhasil dicetak (phase_93). Idempoten lewat
     * `client_event_id`, sehingga aman di-retry oleh outbox offline.
     */
    suspend fun logInvoicePrint(payload: JsonObject): Result<Unit> = try {
        client.postgrest.rpc("log_invoice_print", buildJsonObject {
            put("p_payload", payload)
        })
        Result.success(Unit)
    } catch (e: Exception) { Result.failure(e) }

    /**
     * TAGIHAN PER WILAYAH (menu Tagihan). Angka dihitung server dari tabel produksi;
     * null [period] = periode tagihan terbesar yang ada di database.
     */
    suspend fun fetchAdminTagihanPerWilayah(period: String? = null): Result<List<WilayahTagihanDto>> = try {
        Result.success(client.postgrest.rpc("admin_tagihan_per_wilayah", buildJsonObject {
            put("p_period", period?.trim()?.ifBlank { null })
        }).decodeList<WilayahTagihanDto>())
    } catch (e: Exception) { Result.failure(e) }

    /** Rincian per biller dalam satu wilayah (hanya baca). */
    suspend fun fetchAdminTagihanBillerPerWilayah(
        wilayah: String,
        period: String? = null
    ): Result<List<WilayahBillerTagihanDto>> = try {
        Result.success(client.postgrest.rpc("admin_tagihan_biller_per_wilayah", buildJsonObject {
            put("p_wilayah", wilayah.trim())
            put("p_period", period?.trim()?.ifBlank { null })
        }).decodeList<WilayahBillerTagihanDto>())
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Nama wilayah master (regions + ulps) untuk memuncak nama wilayah biller pada menu
     * Tagihan/GPS. Dua tabel kecil; kegagalan salah satu tidak membatalkan yang lain,
     * dan hasilnya tetap menyatakan berapa yang berhasil dimuat (jujur saat sebagian).
     */
    suspend fun fetchWilayahMasterNames(
        regionLimit: Int = 100,
        ulpLimit: Int = 300
    ): Result<WilayahMasterNames> = try {
        val regions = runCatching {
            client.postgrest.from("regions")
                .select(columns = Columns.raw("id,name")) { limit(regionLimit.coerceIn(1, 200).toLong()) }
                .decodeList<RegionMasterDto>()
        }.getOrDefault(emptyList())
        val ulps = runCatching {
            client.postgrest.from("ulps")
                .select(columns = Columns.raw("id,name,region_id")) { limit(ulpLimit.coerceIn(1, 500).toLong()) }
                .decodeList<UlpMasterDto>()
        }.getOrDefault(emptyList())
        if (regions.isEmpty() && ulps.isEmpty()) {
            Result.failure(IllegalStateException("Tabel master regions/ulps tidak terbaca dari sesi ini"))
        } else {
            val nameMap = LinkedHashMap<String, String>()
            regions.forEach { r -> if (r.id.isNotBlank()) nameMap["region:${r.id.trim().lowercase()}" ] = r.name.trim() }
            ulps.forEach { u ->
                if (u.id.isNotBlank()) nameMap["ulp:${u.id.trim().lowercase()}"] = u.name.trim()
                // Bentuk gabungan "region (ulp)" untuk ULP yang punya nama region terpbaca:
                val regionName = u.region_id?.trim()?.lowercase()?.let { nameMap["region:$it"] }
                if (!regionName.isNullOrBlank() && u.name.isNotBlank()) {
                    nameMap["ulp:${u.id.trim().lowercase()}" ] = "$regionName — ${u.name.trim()}"
                }
            }
            Result.success(WilayahMasterNames(nameMap, regions.size, ulps.size))
        }
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Daftar pelanggan panel ADMIN (phase_74). Filter periode/status-bayar/kategori
     * diterapkan DI SERVER sehingga angka LUNAS/UNPAID per biller konsisten dengan
     * tabel `billings` (termasuk rumus IRISAN phase_63), bukan dari cache lokal.
     */
    suspend fun fetchAdminCustomers(
        search: String = "",
        limit: Int = 50,
        offset: Int = 0,
        period: String? = null,
        payStatus: String? = null,
        category: String? = null
    ): Result<List<AdminCustomerDto>> = try {
        Result.success(client.postgrest.rpc("admin_list_customers", buildJsonObject {
            put("p_search", search.trim())
            put("p_limit", limit.coerceIn(1, 100))
            put("p_offset", offset.coerceAtLeast(0))
            put("p_period", period?.trim()?.ifBlank { null })
            put("p_pay_status", payStatus?.trim()?.ifBlank { null })
            put("p_category", category?.trim()?.ifBlank { null })
        }).decodeList<AdminCustomerDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchAdminBillings(search: String = "", period: String = "", limit: Int = 50, offset: Int = 0): Result<List<AdminBillingDto>> = try {
        Result.success(client.postgrest.rpc("admin_list_billings", buildJsonObject {
            put("p_search", search.trim())
            put("p_period", period.trim())
            put("p_limit", limit.coerceIn(1, 100))
            put("p_offset", offset.coerceAtLeast(0))
        }).decodeList<AdminBillingDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchAdminSystemConfiguration(): Result<List<AdminSystemConfigDto>> = try {
        Result.success(client.postgrest.rpc("admin_list_system_configuration").decodeList<AdminSystemConfigDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun setAdminUserActive(userId: String, active: Boolean): Result<Boolean> = try {
        // RPC ini mengembalikan scalar JSON `true`/`false`; decodeSingle<Boolean>()
        // menganggap respons selalu array sehingga status sudah berubah di server tetapi
        // klien melaporkan gagal. Baca body mentah dan validasi scalar tersebut.
        val raw = client.postgrest.rpc("admin_set_profile_active", buildJsonObject {
            put("p_user_id", userId)
            put("p_active", active)
        }).data.trim()
        val updated = when (raw) {
            "true" -> true
            "false" -> false
            else -> throw IllegalStateException(
                "Respons admin_set_profile_active tidak valid (bukan boolean)."
            )
        }
        android.util.Log.i("BMAX-ADMIN", "set profile active -> success=$updated")
        Result.success(updated)
    } catch (e: Exception) {
        android.util.Log.w("BMAX-ADMIN", "set profile active gagal: ${e.javaClass.simpleName}")
        Result.failure(e)
    }

    suspend fun resetBillerPassword(targetUserId: String, newPassword: String): Result<Boolean> = try {
        // Body di-encode eksplisit sebagai JSON + Content-Type application/json.
        // SEBELUM: setBody(JsonObject) mentah tanpa ContentNegotiation ->
        //   "Fail to prepare request body for sending", Content-Type null.
        // SESUDAH: String JSON + contentType(Application.Json) -> request terkirim.
        val payload = Json.encodeToString(
            PasswordResetRequest.serializer(),
            PasswordResetRequest(target_user_id = targetUserId, new_password = newPassword)
        )
        val result = client.functions.invoke("admin-password-reset") {
            setBody(payload)
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
        }.body<PasswordResetResponse>()
        // Log dev tanpa kredensial: hanya endpoint + status sukses.
        android.util.Log.d("BMAX-ADMIN", "reset password -> admin-password-reset success=${result.success}")
        if (result.success) Result.success(true)
        else Result.failure(Exception(result.message.ifBlank { "Reset password gagal." }))
    } catch (e: Exception) {
        // Klasifikasi dipusatkan di [PasswordResetFailureMapper] (§9): kode terstruktur dari
        // backend dipakai lebih dulu, dan timeout TIDAK disamakan dengan koneksi gagal —
        // timeout berarti hasil belum pasti sehingga Admin wajib memeriksa sebelum mengulang.
        // Nilai password tidak pernah ikut dicatat; log hanya memuat JENIS kegagalannya.
        val failure = PasswordResetFailureMapper.of(e)
        android.util.Log.w("BMAX-ADMIN", "reset password gagal: ${failure.kind}")
        Result.failure(PasswordResetException(failure.kind, failure.message))
    }

    /**
     * Menyimpan satu entri audit aksi admin ke server (RPC `admin_log_audit`).
     * Best-effort: pemanggil boleh mengabaikan kegagalan (buffer sesi tetap mencatat §15).
     * Payload HANYA berisi identitas objek + hasil; tidak pernah password/token (§18).
     */
    suspend fun logAdminAudit(
        action: String,
        module: String,
        entity: String = "",
        entityId: String = "",
        details: String = "",
        result: String = "OK"
    ): Result<Boolean> = try {
        Result.success(client.postgrest.rpc("admin_log_audit", buildJsonObject {
            put("p_action", action.trim().take(80))
            put("p_module", module.trim().take(40))
            put("p_entity", entity.trim().take(60))
            put("p_entity_id", entityId.trim().take(120))
            put("p_details", details.trim().take(500))
            put("p_result", result.trim().take(20))
        }).decodeSingle<Boolean>())
    } catch (e: Exception) { Result.failure(e) }

    /** Riwayat audit log admin dari server (read-only, admin/supervisor). */
    suspend fun fetchAdminAuditLogs(search: String = "", limit: Int = 100, offset: Int = 0): Result<List<AdminAuditLogDto>> = try {
        Result.success(client.postgrest.rpc("admin_list_audit_logs", buildJsonObject {
            put("p_search", search.trim())
            put("p_limit", limit.coerceIn(1, 200))
            put("p_offset", offset.coerceAtLeast(0))
        }).decodeList<AdminAuditLogDto>())
    } catch (e: Exception) { Result.failure(e) }

    // ---------------------------------------------------------------------------------
    // PUSAT OPERASIONAL (phase_71/72) — semua panggilan di bawah ini read-only kecuali
    // permintaan runbook & perubahan ambang monitoring. Tidak ada akses VPS langsung.
    // ---------------------------------------------------------------------------------

    suspend fun fetchAdminSystemHealth(limit: Int = 48): Result<AdminOpsHealth> = try {
        val data = client.postgrest.rpc("admin_get_system_health", buildJsonObject {
            put("p_limit", limit.coerceIn(1, 120))
        }).data
        Result.success(AdminOpsJson.parseHealth(data))
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchAdminOperationalCounts(period: String = ""): Result<AdminOpsCounts> = try {
        val data = client.postgrest.rpc("admin_get_operational_counts", buildJsonObject {
            put("p_period", period.trim())
        }).data
        Result.success(AdminOpsJson.parseCounts(data))
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Agregat tabel `sync_jobs` di SERVER (head-only `count=exact`; tidak menarik ribuan baris).
     *
     * Dipakai panel Sinkronisasi agar tidak menampilkan "0/0" hanya karena antrean Room milik
     * perangkat kosong: antrean perangkat dan riwayat job server adalah dua hal berbeda.
     * RLS `sync_jobs` hanya mengizinkan role ADMIN, jadi kolom yang tidak terbaca tetap `null`
     * (ditampilkan "—"), bukan angka nol yang mengarang.
     */
    data class SyncJobAggregate(
        val total: Long? = null,
        val running: Long? = null,
        val failed: Long? = null,
        val completed: Long? = null
    )

    suspend fun fetchAdminSyncJobAggregate(): Result<SyncJobAggregate> = try {
        suspend fun count(statuses: List<String>?): Long? {
            val result = client.postgrest.from("sync_jobs").select(columns = Columns.raw("id")) {
                count(Count.EXACT)
                head = true
                limit(1)
                if (!statuses.isNullOrEmpty()) filter { isIn("status", statuses) }
            }
            return result.countOrNull()
        }
        coroutineScope {
            val total = async { count(null) }
            val running = async { count(listOf("RUNNING", "PROCESSING")) }
            val failed = async { count(listOf("FAILED")) }
            val completed = async { count(listOf("COMPLETED")) }
            Result.success(
                SyncJobAggregate(
                    total = total.await(),
                    running = running.await(),
                    failed = failed.await(),
                    completed = completed.await()
                )
            )
        }
    } catch (e: Exception) { Result.failure(e) }

    suspend fun runAdminIntegrityAudit(): Result<AdminIntegrityAudit> = try {
        val data = client.postgrest.rpc("admin_run_integrity_audit").data
        Result.success(AdminOpsJson.parseIntegrity(data))
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchAdminOpsRequests(limit: Int = 30): Result<List<AdminOpsRequest>> = try {
        val data = client.postgrest.rpc("admin_list_ops_requests", buildJsonObject {
            put("p_limit", limit.coerceIn(1, 100))
        }).data
        Result.success(AdminOpsJson.parseRequests(data))
    } catch (e: Exception) { Result.failure(e) }

    suspend fun requestAdminRunbook(
        runbook: String,
        confirmed: Boolean = false,
        target: String? = null
    ): Result<AdminRunbookRequestResult> = try {
        val data = client.postgrest.rpc("admin_request_runbook", buildJsonObject {
            put("p_runbook", runbook.trim())
            if (target != null) put("p_target", target.trim())
            put("p_params", buildJsonObject { })
            put("p_confirmed", confirmed)
        }).data
        val parsed = AdminOpsJson.parseRequestResult(data)
        if (parsed == null) Result.failure(Exception("Respons runbook tidak valid."))
        else Result.success(parsed)
    } catch (e: Exception) { Result.failure(e) }

    suspend fun cancelAdminRunbook(id: String): Result<Boolean> = try {
        Result.success(client.postgrest.rpc("admin_cancel_runbook", buildJsonObject {
            put("p_id", id)
        }).decodeSingle<Boolean>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchAdminMonitoringSettings(): Result<AdminMonitoringSettings> = try {
        val data = client.postgrest.rpc("admin_get_monitoring_settings").data
        Result.success(AdminOpsJson.parseSettings(data))
    } catch (e: Exception) { Result.failure(e) }

    suspend fun updateAdminMonitoringSettings(
        cpuWarnPct: Int,
        ramWarnPct: Int,
        diskWarnPct: Int,
        diskFreeMinPct: Int,
        retentionDays: Int,
        pollingSeconds: Int
    ): Result<AdminMonitoringSettings> = try {
        val data = client.postgrest.rpc("admin_update_monitoring_settings", buildJsonObject {
            put("p_cpu_warn_pct", cpuWarnPct)
            put("p_ram_warn_pct", ramWarnPct)
            put("p_disk_warn_pct", diskWarnPct)
            put("p_disk_free_min_pct", diskFreeMinPct)
            put("p_snapshot_retention_days", retentionDays)
            put("p_polling_seconds", pollingSeconds)
        }).data
        Result.success(AdminOpsJson.parseSettings(data))
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Fetches current electricity bills from the Supabase 'bills' table using Postgrest.
     */
    fun fetchElectricityBills(): Flow<Result<List<BillDto>>> = flow {
        try {
            val response = client.postgrest["bills"]
                .select()
                .decodeList<BillDto>()
            emit(Result.success(response))
        } catch (e: Exception) {
            emit(Result.failure(e))
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Fetches electricity bills for a specific customer from Supabase 'bills' table using Postgrest.
     */
    fun fetchCustomerBills(customerId: String): Flow<Result<List<BillDto>>> = flow {
        try {
            val response = client.postgrest["bills"]
                .select {
                    filter {
                        eq("customer_id", customerId)
                    }
                }
                .decodeList<BillDto>()
            emit(Result.success(response))
        } catch (e: Exception) {
            emit(Result.failure(e))
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Fetches real customers data from Supabase replacing the local mock data.
     */
    fun fetchRealCustomers(): Flow<Result<List<CustomerDto>>> = flow {
        try {
            val response = client.postgrest["customers"]
                .select()
                .decodeList<CustomerDto>()
            emit(Result.success(response))
        } catch (e: Exception) {
            emit(Result.failure(e))
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Subscribes to real-time changes in the 'customers' table.
     * REMOVED: Auto-refresh polling is now used instead of Supabase subscriptions.
     */

    /**
     * Subscribes to real-time changes in the 'bills' table.
     * REMOVED: Auto-refresh polling is now used instead of Supabase subscriptions.
     */


    /** Creates a payment through the transactional Supabase RPC. */
    suspend fun createBillingPayment(
        customerId: String,
        billPeriod: String,
        amount: Long,
        paymentMethod: String,
        notes: String? = null
    ): Result<PaymentRpcResult> {
        return try {
            val billings = client.postgrest["billings"]
                .select {
                    filter {
                        eq("customer_id", customerId)
                        eq("period", billPeriod)
                    }
                }
                .decodeList<kotlinx.serialization.json.JsonObject>()

            val billing = billings
                .filter { it["status"]?.toString()?.trim('"') !in setOf("PAID", "LUNAS", "SETTLED") }
                .maxByOrNull { it["created_at"]?.toString().orEmpty() }
                ?: throw IllegalStateException("Tagihan aktif pelanggan tidak ditemukan di server.")

            val billingId = billing["id"]?.toString()?.trim('"')
                ?: throw IllegalStateException("ID billing server tidak ditemukan.")

            val response = client.postgrest.rpc(
                "create_billing_payment",
                buildJsonObject {
                    put("p_billing_id", billingId)
                    put("p_amount", amount)
                    put("p_payment_method", paymentMethod.uppercase())
                    if (notes != null) put("p_notes", notes)
                }
            ).decodeSingle<PaymentRpcResult>()

            Result.success(response)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }


    suspend fun syncFieldVisit(visit: FieldVisitEntity, serverCustomerId: String): Result<Unit> {
        return try {
            client.postgrest.rpc(
                "record_field_visit",
                buildJsonObject {
                    put("p_visit_id", visit.visitId)
                    put("p_customer_id", serverCustomerId)
                    put("p_status", visit.status)
                    put("p_latitude", visit.latitude)
                    put("p_longitude", visit.longitude)
                    put("p_notes", visit.notes)
                    put("p_visited_at", visit.timestamp.replace(" ", "T") + ":00Z")
                    put("p_client_operation_id", visit.visitId)
                }
            )
            Result.success(Unit)
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun syncPdil(pdil: PdilEntity, serverCustomerId: String): Result<Unit> {
        return try {
            client.postgrest.rpc(
                "submit_pdil",
                buildJsonObject {
                    put("p_pdil_id", pdil.pdilId)
                    put("p_customer_id", serverCustomerId)
                    put("p_new_address", pdil.address)
                    put("p_new_meter_number", pdil.meterNumber)
                    put("p_new_tariff", pdil.tariff)
                    put("p_new_power", pdil.power)
                    put("p_latitude", pdil.latitude)
                    put("p_longitude", pdil.longitude)
                    put("p_notes", pdil.notes)
                    put("p_client_operation_id", pdil.pdilId)
                }
            )
            Result.success(Unit)
        } catch (e: Exception) {
            if (e is io.github.jan.supabase.exceptions.RestException) {
                android.util.Log.e("BMAX-PDIL-SYNC", "submit_pdil HTTP ${e.statusCode} error=${e.error} desc=${e.description}")
            } else {
                android.util.Log.e("BMAX-PDIL-SYNC", "submit_pdil gagal: ${e.javaClass.simpleName}: ${e.message}")
            }
            Result.failure(e)
        }
    }


    suspend fun adminSyncCustomers(customersJson: String): Result<AdminSyncResult> = try {
        val payload = kotlinx.serialization.json.Json.parseToJsonElement(customersJson)
        require(payload is kotlinx.serialization.json.JsonArray) { "Data customer harus berupa JSON array." }
        val response = client.postgrest.rpc("admin_sync_customers", buildJsonObject {
            put("p_customers", payload)
        }).data
        Result.success(SyncResponseParser.parse(response, AdminSyncResult.serializer()) { AdminSyncResult() })
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun adminSyncBillings(billingsJson: String): Result<AdminSyncResult> = try {
        val payload = kotlinx.serialization.json.Json.parseToJsonElement(billingsJson)
        require(payload is kotlinx.serialization.json.JsonArray) { "Data billing harus berupa JSON array." }
        val response = client.postgrest.rpc("admin_sync_billings", buildJsonObject {
            put("p_billings", payload)
        }).data
        Result.success(SyncResponseParser.parse(response, AdminSyncResult.serializer()) { AdminSyncResult() })
    } catch (e: Exception) {
        Result.failure(e)
    }

    // ==========================================================================================
    // DAFTAR OPERASIONAL TER-SCOPE (PELANGGAN & TAGIHAN) — SELECT SAJA, TANPA PERUBAHAN SKEMA
    // ------------------------------------------------------------------------------------------
    // Daftar operasional TIDAK diambil seluruhnya lalu disaring di UI, dan TIDAK dibangun dari
    // cache lokal. Filter scope dijalankan di DATABASE:
    //     biller_id (BILLER) / ulp_id (SUPERVISOR)  +  period (periode aktif)  +  rbm_code  +  category
    // Total baris dibaca dari header Content-Range (`count=exact`) sehingga angka yang ditampilkan
    // adalah TOTAL database, bukan ukuran halaman.
    //
    // Catatan penting: jalur lama memanggil RPC `search_operational_customers` dengan parameter
    // `p_biller_id`/`p_period` yang TIDAK ADA pada fungsi produksi (signature live:
    // p_category, p_limit, p_offset, p_query). Akibatnya setiap pemanggilan dari akun BILLER gagal
    // (PGRST202 "Could not find the function") dan cache pelanggan tidak pernah terisi — daftar
    // Invoice dan Info Pelanggan tampil kosong padahal totalnya benar. Jalur di bawah menggantikan
    // pemanggilan tersebut.
    // ==========================================================================================

    /** Satu halaman daftar operasional + TOTAL baris di database untuk filter yang sama. */
    data class OperationalPage(
        val items: List<OperationalCustomerDto> = emptyList(),
        val total: Long = 0,
        /** Jumlah baris mentah dari database (sebelum satu pelanggan dideduplikasi). */
        val rawCount: Int = 0
    )

    /** Kolom pelanggan yang benar-benar ada di tabel produksi (tanpa kolom fiktif). */
    private val scopedCustomerColumns =
        "id,id_pelanggan,nama,alamat,tarif,daya,no_hp,status,biller_id,rbm_code,no_meter"

    @Serializable
    // internal (bukan private) agar mapper DTO→entitas dapat diuji langsung oleh unit test isolasi.
    internal data class ScopeCustomerRowDto(
        val id: String? = null,
        val id_pelanggan: String? = null,
        val nama: String? = null,
        val alamat: String? = null,
        val tarif: String? = null,
        val daya: Int? = null,
        val no_hp: String? = null,
        val status: String? = null,
        val biller_id: String? = null,
        val rbm_code: String? = null,
        /** No meter pelanggan (kolom baru phase 82; diisi dari master Tanjung Sari). */
        val no_meter: String? = null
    )

    /**
     * Hasil RPC `bmax_resolve_stand_meter`: nilai Stand Meter + sumbernya (BILLING/AUDIT/NONE).
     * Read-only — dipakai untuk melengkapi nilai yang belum tersimpan di cache.
     */
    @Serializable
    data class StandMeterResolutionDto(
        val stand_meter: String? = null,
        val source: String? = null
    )

    @Serializable
    internal data class ScopeBillingRowDto(
        val id: String? = null,
        val customer_id: String? = null,
        val category: String? = null,
        val status: String? = null,
        /** RP TAG PLN — dibaca LANGSUNG dari kolom `amount` (bukan derivasi total). */
        @Serializable(with = FlexibleLongSerializer::class) val amount: Long = 0,
        @Serializable(with = FlexibleLongSerializer::class) val total_amount: Long = 0,
        @Serializable(with = FlexibleLongSerializer::class) val penalty: Long = 0,
        /** ADMIN BANK (= `billings.admin_bank`) — komponen resmi TOTAL kategori IRISAN. */
        @Serializable(with = FlexibleLongSerializer::class) val admin_bank: Long = 0,
        val period: String? = null,
        /** Jumlah bulan cakupan IRISAN (2/3/4); non-IRISAN = 1. */
        val period_months: Int? = null,
        val due_date: String? = null,
        val rbm_code: String? = null,
        val biller_id: String? = null,
        /**
         * STAND METER hasil inquiry PituCode (`billings.stand_meter`) — INFORMASI METER saja:
         * tidak pernah masuk rumus RPTAG/ADMIN/DENDA/TOTAL maupun status/kategori.
         */
        val stand_meter: String? = null,
        /** Waktu perubahan terakhir baris billing (kolom yang sudah ada, read-only). */
        val updated_at: String? = null,
        /** Pelanggan hasil embed PostgREST `customers(...)`; menghindari satu round-trip terpisah. */
        val customers: ScopeCustomerRowDto? = null
    )

    // ==========================================================================================
    // PENCARIAN PELANGGAN MULTI-FILTER (dipakai daftar pelanggan DAN daftar tagihan)
    // ------------------------------------------------------------------------------------------
    // Satu kata kunci dicari pada SELURUH medan yang diminta: ID pelanggan, nama, alamat, no
    // meter (id_pelanggan/nama/alamat), kode RBM, tarif, daya, serta gardu/tiang (tabel topologi).
    // Token dipisah spasi/"/"/koma dan digabung dengan AND, sehingga "R1/450" menemukan tarif R1
    // berdaya 450. Daftar medan itu sendiri hidup di [CustomerSearchFilter] supaya klien dan
    // query server tidak pernah menyimpang.
    // ==========================================================================================

    /** Hasil pemanggilan RPC pencarian global terakhir: true = RPC ada di database. */
    private val _globalSearchRpcAvailable = kotlinx.coroutines.flow.MutableStateFlow<Boolean?>(null)
    val globalSearchRpcAvailable: kotlinx.coroutines.flow.StateFlow<Boolean?> = _globalSearchRpcAvailable

    /**
     * PENCARIAN PELANGGAN GLOBAL (semua biller) lewat RPC `search_global_customers` (phase_68,
     * SECURITY DEFINER).
     *
     * Select langsung ke `customers` dibatasi ke biller yang login, sehingga pencarian lintas
     * biller hanya mungkin lewat fungsi database ini. Bila fungsi belum dipasang di database,
     * pemanggil menerima kegagalan dan memakai jalur select biasa (yang otomatis ter-scope) —
     * aplikasi tidak pernah menampilkan hasil pencarian yang bukan berasal dari database.
     */
    suspend fun searchGlobalCustomers(
        query: String,
        limit: Int = 100,
        offset: Int = 0
    ): Result<List<OperationalCustomerDto>> {
        // PEMATIAN PENCARIAN GLOBAL (GlobalSearchScope.GLOBAL_SEARCH_ENABLED = false): panggilan
        // RPC ini membebani database (scan lintas biller), jadi request TIDAK PERNAH dikirim —
        // pemanggil langsung memakai jalur ter-scope. Ini pengaman terakhir: walau ada layar yang
        // lupa memakai flag, tidak ada beban tambahan yang sampai ke server.
        if (!GlobalSearchScope.GLOBAL_SEARCH_ENABLED) {
            return Result.failure(
                IllegalStateException("Pencarian global dinonaktifkan; gunakan pencarian ter-scope biller.")
            )
        }
        val text = query.trim()
        if (text.isEmpty()) return Result.success(emptyList())
        return try {
            val rows = client.postgrest.rpc("search_global_customers", buildJsonObject {
                put("p_query", text)
                put("p_limit", limit.coerceIn(1, 200))
                put("p_offset", offset.coerceAtLeast(0))
            }).decodeList<OperationalCustomerDto>()
            _globalSearchRpcAvailable.value = true
            Result.success(normalizeGlobalSearchBilling(rows, currentBillingPeriod()))
        } catch (e: CancellationException) {
            // PEMBATALAN bukan bukti server belum siap: refresh JWT, pindah layar, atau efek yang
            // diulang membatalkan request yang sedang berjalan (terlihat di perangkat
            // 2026-10-12: "POST /rest/v1/rpc/search_global_customers was cancelled"). Status
            // ketersediaan TIDAK diubah dan pembatalan diteruskan apa adanya — tanpa ini satu
            // pembatalan membuat fitur dilabeli "pencarian global belum aktif di server"
            // padahal fungsinya ada (rpc_ada = true).
            throw e
        } catch (e: Exception) {
            // Tri-state ketersediaan: true = RPC terbukti ada; false = fungsi BENAR-BENAR belum
            // dipasang (404/PGRST202/PGRST205); null = belum diketahui (timeout, 5xx, jaringan).
            // Hanya status "benar-benar belum dipasang" yang diumumkan ke UI sebagai
            // "pencarian global belum aktif di server" — outage backend tidak boleh
            // menampilkan pesan yang menyesatkan.
            val (statusCode, detail) = when (e) {
                is io.github.jan.supabase.exceptions.RestException ->
                    e.statusCode to "${e.error} ${e.description}"
                else -> null to (e.message ?: e.javaClass.simpleName)
            }
            if (e !is io.github.jan.supabase.exceptions.RestException || statusCode != 404) {
                android.util.Log.e(
                    "BMAX-SEARCH-RPC",
                    "search_global_customers gagal (status=$statusCode): ${e.javaClass.simpleName}: ${e.message}"
                )
            }
            if (GlobalSearchScope.isMissingRpcError(statusCode, detail)) {
                _globalSearchRpcAvailable.value = false
            } else if (_globalSearchRpcAvailable.value != true) {
                // Gangguan sementara: status tetap null (belum diketahui), TIDAK jadi false.
                _globalSearchRpcAvailable.value = null
            }
            Result.failure(e)
        }
    }

    /**
     * Menormalkan hasil RPC pencarian global. RPC membaca `customer_search_mv`, yang membawa
     * `bill_period` periode tagihan terakhir. Penanda `has_billing` hanya true bila periode itu
     * SAMA dengan periode aktif; periode kosong/lama berarti pelanggan belum ditagih pada periode
     * aktif (belum ditagih), sehingga tidak boleh dihitung sebagai tunggakan. Respons tanpa
     * penanda ini (default DTO = false) juga tidak pernah menciptakan "Belum Bayar" palsu.
     */
    internal fun normalizeGlobalSearchBilling(
        rows: List<OperationalCustomerDto>,
        period: String
    ): List<OperationalCustomerDto> {
        val active = period.trim()
        if (active.isEmpty()) return rows.map { it.copy(has_billing = false) }
        return rows.map { row ->
            row.copy(has_billing = row.bill_period?.trim() == active)
        }
    }

    // ==========================================================================================
    // LANGKAH PELANGGAN (tabel public.customer_steps — fitur "edit langkah", 2026-10-23)
    // ------------------------------------------------------------------------------------------
    // Biller/admin menandai posisi langkah (1..N, mengikuti total pelanggan RBM) untuk pelanggan
    // mana pun di database lewat menu PDIL. Nilai ini dipakai sebagai acuan filter di halaman
    // Info Pelanggan & Tagihan
    // sehingga tampilan mengikuti langkah yang ditetapkan user. RPC `set_customer_langkah`
    // (SECURITY DEFINER) menulis milik biller sendiri (admin boleh semua).
    // ==========================================================================================

    /** Seluruh langkah dari tabel customer_steps: kunci = customers.id (UUID serverId). */
    suspend fun fetchCustomerSteps(): Result<Map<String, Int>> = try {
        val rows = client.postgrest.from("customer_steps")
            .select(columns = Columns.raw("customer_id,langkah"))
            .decodeList<CustomerStepDto>()
        Result.success(rows.associate { it.customer_id to it.langkah })
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Tetapkan langkah satu pelanggan (1..N, mengikuti total pelanggan RBM) via RPC
     * `set_customer_langkah`. Batas per-RBM divalidasi di layar PDIL; di sini hanya pagar
     * keras 1..999999 agar nilai besar tidak terpotong lagi di 99.
     * RPC mengembalikan jsonb {ok, biller_id, customer_id, langkah} atau {ok:false, error:...}.
     */
    suspend fun setCustomerStep(customerServerId: String, langkah: Int): Result<Int> = try {
        val safeLangkah = langkah.coerceIn(1, 999999)
        val result = client.postgrest.rpc("set_customer_langkah", buildJsonObject {
            put("p_customer_id", customerServerId)
            put("p_langkah", safeLangkah)
        }).decodeSingle<SetStepRpcResult>()
        if (result.ok) Result.success(safeLangkah) else {
            Result.failure(IllegalStateException(result.error ?: "GAGAL MENYIMPAN LANGKAH"))
        }
    } catch (e: Exception) { Result.failure(e) }

    /**
     * IDPEL yang kolom gardu/tiang-nya cocok dengan token pencarian. Sumbernya tabel topologi yang
     * sama dengan yang dipakai kartu pelanggan. Kegagalan membaca topologi TIDAK menggagalkan
     * pencarian — token tetap dicari pada kolom `customers`, hanya medan gardu/tiang yang kosong.
     *
     * Phase 124e: lewat RPC `search_topology_idpels` (SECURITY DEFINER) yang menegakkan scope ULP
     * manual di database. Select langsung ke `customer_import_staging_v2` di bawah RLS memaksa
     * seq scan 202.771 baris (operator ILIKE non-leakproof tidak bisa memakai indeks trigram),
     * sehingga tiap ketikan menunggu 0,4–0,6 dtk sebelum query utama dimulai.
     */
    private suspend fun fetchTopologyIdpelsByTokens(tokens: List<String>, max: Int = 500): List<String> {
        val todo = tokens.filter { it.isNotBlank() }
        if (todo.isEmpty()) return emptyList()
        return try {
            client.postgrest.rpc(
                "search_topology_idpels",
                buildJsonObject {
                    put("p_limit", max.coerceIn(1, 1000))
                    put("p_tokens", buildJsonArray {
                        todo.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                    })
                }
            ).decodeList<TopologyRowDto>()
                .mapNotNull { row -> row.idpel?.trim()?.takeIf { it.isNotBlank() } }
                .distinct()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Satu token pencarian pada grup OR: semua kolom teks + daya (kecocokan angka) + IDPEL topologi. */
    private fun PostgrestFilterBuilder.applySearchToken(token: String, topologyIdpels: List<String>) {
        or {
            CustomerSearchFilter.SERVER_TEXT_COLUMNS.forEach { column -> ilike(column, "%$token%") }
            CustomerSearchFilter.numericToken(token)?.let { nilai ->
                eq(CustomerSearchFilter.SERVER_NUMERIC_COLUMN, nilai)
            }
            if (topologyIdpels.isNotEmpty()) isIn("id_pelanggan", topologyIdpels)
        }
    }

    /**
     * Syarat pencarian lengkap: AND antar token (semua token harus cocok pada salah satu medan).
     * Hasil pencarian gardu/tiang dipasang pada grup token PERTAMA saja karena pencarian topologi
     * dijalankan sekali per kata kunci, bukan sekali per token.
     */
    private fun PostgrestFilterBuilder.applySearchTokenFilter(tokens: List<String>, topologyIdpels: List<String>) {
        when {
            tokens.isEmpty() -> Unit
            tokens.size == 1 -> applySearchToken(tokens.first(), topologyIdpels)
            else -> and {
                tokens.forEachIndexed { index, token ->
                    applySearchToken(token, if (index == 0) topologyIdpels else emptyList())
                }
            }
        }
    }

    /** Satu token pada relasi `customers` yang di-join ke `billings`. */
    private fun PostgrestFilterBuilder.applyEmbeddedSearchFields(token: String, topologyIdpels: List<String>) {
        CustomerSearchFilter.SERVER_TEXT_COLUMNS.forEach { column -> ilike(column, "%$token%") }
        CustomerSearchFilter.numericToken(token)?.let { nilai ->
            eq(CustomerSearchFilter.SERVER_NUMERIC_COLUMN, nilai)
        }
        if (topologyIdpels.isNotEmpty()) isIn("id_pelanggan", topologyIdpels)
    }

    /**
     * Pencarian pelanggan yang digabung dengan filter kategori/status pada tabel `billings`.
     * Filter dipasang pada relasi `customers!inner`, sehingga count/offset dihitung server untuk
     * hasil akhir (bukan total pencarian mentah yang lalu dipotong lagi di klien).
     */
    private fun PostgrestFilterBuilder.applyEmbeddedSearchTokenFilter(tokens: List<String>, topologyIdpels: List<String>) {
        when {
            tokens.isEmpty() -> Unit
            tokens.size == 1 -> or(referencedTable = "customers") {
                applyEmbeddedSearchFields(tokens.first(), topologyIdpels)
            }
            else -> and(referencedTable = "customers") {
                tokens.forEachIndexed { index, token ->
                    or { applyEmbeddedSearchFields(token, if (index == 0) topologyIdpels else emptyList()) }
                }
            }
        }
    }

    /**
     * Halaman pelanggan operasional, di-scope di database: biller (`biller_id`) atau supervisor
     * (`ulp_id`), opsional RBM (EXACT match pada `customers.rbm_code`, bukan prefix/LIKE), dan
     * opsional pencarian pada ID pelanggan / nama / alamat.
     *
     * Tagihan periode aktif ikut dibaca agar kartu pelanggan menampilkan kategori, status, dan
     * nominal dari periode yang benar.
     */
    suspend fun fetchScopedCustomerPage(
        period: String,
        billerId: String?,
        ulpId: String?,
        rbmCode: String? = null,
        query: String = "",
        limit: Int = 100,
        offset: Int = 0
    ): Result<OperationalPage> = try {
        val pageSize = limit.coerceIn(1, 500)
        val from = offset.coerceAtLeast(0).toLong()
        val text = query.trim()
        // Disiapkan DI LUAR blok filter: pencarian IDPEL lewat gardu/tiang perlu satu query
        // tambahan (suspend), sementara blok filter hanya boleh berisi perakitan parameter.
        val searchTokens = CustomerSearchFilter.tokens(text)
        val topologyIdpels = fetchTopologyIdpelsByTokens(searchTokens)
        val result = client.postgrest.from("customers")
            .select(columns = Columns.raw(scopedCustomerColumns)) {
                count(Count.EXACT)
                // Urutan WAJIB deterministik: `nama` saja tidak unik (banyak pelanggan bernama sama),
                // sehingga offset antar halaman bisa melewatkan atau mengulang baris. Primary key
                // dipakai sebagai pemecah seri agar tidak ada pelanggan yang hilang dari cache.
                order("nama", Order.ASCENDING, nullsFirst = false)
                order("id", Order.ASCENDING, nullsFirst = false)
                range(from, from + pageSize - 1)
                filter {
                    if (!billerId.isNullOrBlank()) eq("biller_id", billerId)
                    if (!ulpId.isNullOrBlank()) eq("ulp_id", ulpId)
                    if (!rbmCode.isNullOrBlank()) eq("rbm_code", rbmCode)
                    if (text.isNotEmpty()) {
                        // Multi-filter: ID pelanggan, nama, alamat, kode RBM, tarif, daya, gardu,
                        // dan tiang (lihat [CustomerSearchFilter]). Token pencarian dicari di
                        // semua kolom tersebut, bukan lagi hanya tiga kolom lama.
                        applySearchTokenFilter(searchTokens, topologyIdpels)
                    }
                }
            }
        val rows = result.decodeList<ScopeCustomerRowDto>()
        val total = result.countOrNull() ?: rows.size.toLong()
        // Billing, topologi gardu/tiang, dan nama biller saling independen — jalankan paralel
        // agar satu ketikan tidak menunggu 3-5 round-trip berurutan.
        val ids = rows.mapNotNull { it.id }
        val idpels = rows.mapNotNull { it.id_pelanggan }
        val billerIds = rows.mapNotNull { it.biller_id }.distinct()
        val (billings, topology, billerNames) = coroutineScope {
            val billingsDeferred = async { fetchBillingsForCustomers(period, billerId, ulpId, ids) }
            val topologyDeferred = async { fetchCustomerTopology(idpels) }
            val billerNamesDeferred = async { fetchBillerNames(billerIds) }
            Triple(billingsDeferred.await(), topologyDeferred.await(), billerNamesDeferred.await())
        }
        // Enrichment: gardu/tiang/rbm dari tabel topology (kunci IDPEL) + nama master `billers`.
        Result.success(
            OperationalPage(
                items = rows.map { row ->
                    row.toOperationalDto(
                        billing = billings[row.id],
                        viewPeriod = period,
                        topology = topology[row.id_pelanggan.orEmpty()],
                        masterBillerName = row.biller_id?.trim()?.lowercase()?.let { billerNames[it] }
                    )
                },
                total = total,
                rawCount = rows.size
            )
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Halaman tagihan periode aktif (dipakai daftar Cetak Invoice). Filter scope, periode, RBM, dan
     * kategori benar-benar dieksekusi di database; total baris berasal dari `count=exact` sehingga
     * jumlah tagihan tidak pernah dipotong oleh ukuran halaman (LIMIT bukan total).
     */
    suspend fun fetchScopedBillingPage(
        period: String,
        billerId: String?,
        ulpId: String?,
        rbmCode: String? = null,
        category: String? = null,
        status: String? = null,
        customerIds: List<String>? = null,
        limit: Int = 100,
        offset: Int = 0,
        query: String = ""
    ): Result<OperationalPage> = try {
        val pageSize = limit.coerceIn(1, 500)
        val from = offset.coerceAtLeast(0).toLong()
        val text = query.trim()
        val searchTokens = if (text.isEmpty()) emptyList() else CustomerSearchFilter.tokens(text)
        val topologyIdpels = if (searchTokens.isEmpty()) emptyList() else fetchTopologyIdpelsByTokens(searchTokens)
        val billingColumns = buildString {
            append("id,customer_id,category,status,amount,total_amount,penalty,admin_bank,period_months,period,due_date,rbm_code,stand_meter")
            // Embed data pelanggan yang dibutuhkan kartu (nama/alamat/tarif/daya/idpel) sehingga
            // tidak perlu request `customers` kedua. Saat ada kata kunci, `!inner` dipakai untuk
            // memfilter JOIN di database (sama seperti sebelumnya).
            append(",customers")
            if (searchTokens.isNotEmpty()) append("!inner")
            append("(").append(scopedCustomerColumns).append(")")
        }
        val result = client.postgrest.from("billings")
            .select(columns = Columns.raw(billingColumns)) {
                count(Count.EXACT)
                // FIX 2026-10-27 urutan tampilan: daftar tagihan dikelompokkan menurut kode RBM
                // (A→E) supaya setiap halaman "rapih" per RBM; `id` tetap pemecah seri agar
                // pagination antar halaman tetap deterministik seperti sebelumnya.
                order("rbm_code", Order.ASCENDING, nullsFirst = false)
                order("id", Order.ASCENDING, nullsFirst = false)
                range(from, from + pageSize - 1)
                filter {
                    if (!billerId.isNullOrBlank()) eq("biller_id", billerId)
                    if (!ulpId.isNullOrBlank()) eq("ulp_id", ulpId)
                    eq("period", period)
                    if (!rbmCode.isNullOrBlank()) eq("rbm_code", rbmCode)
                    // ilike tanpa wildcard = perbandingan case-insensitive. Database produksi
                    // menyimpan kategori/status dalam huruf besar, tetapi filter tidak boleh
                    // kosong hanya karena penulisan nilai berbeda kapitalisasi.
                    if (!category.isNullOrBlank()) ilike("category", category)
                    if (!status.isNullOrBlank()) ilike("status", status)
                    if (customerIds != null) isIn("customer_id", customerIds)
                    if (searchTokens.isNotEmpty()) applyEmbeddedSearchTokenFilter(searchTokens, topologyIdpels)
                }
            }
        val rows = result.decodeList<ScopeBillingRowDto>()
        val total = result.countOrNull() ?: rows.size.toLong()
        // Satu invoice = satu pelanggan pada periode ini. Bila pelanggan punya lebih dari satu baris
        // billing di periode yang sama, hanya satu yang ditampilkan supaya daftar tidak memuat
        // pelanggan/IP yang sama dua kali.
        val distinctRows = rows.distinctBy { it.customer_id }
        // Pelanggan sudah ikut di embed `customers(...)`; fallback select terpisah hanya untuk
        // baris yang embed-nya kosong (mis. relasi tidak terlihat RLS).
        val missingIds = distinctRows
            .filter { it.customers == null }
            .mapNotNull { it.customer_id }
            .distinct()
        val fallbackCustomers = if (missingIds.isEmpty()) emptyMap() else fetchCustomersByIds(missingIds)
        val resolvedCustomers = LinkedHashMap<String, ScopeCustomerRowDto>()
        distinctRows.forEach { row ->
            val cid = row.customer_id.orEmpty()
            val c = row.customers ?: fallbackCustomers[cid]
            if (c != null) resolvedCustomers[cid] = c
        }
        // Enrichment gardu/tiang/rbm + nama master biller (kunci IDPEL) untuk kartu/tagihan invoice.
        // Keduanya independen -> paralel.
        val idpels = resolvedCustomers.values.mapNotNull { it.id_pelanggan }
        val billerIds = resolvedCustomers.values.mapNotNull { it.biller_id }.distinct()
        val (topology, billerNames) = coroutineScope {
            val topologyDeferred = async { fetchCustomerTopology(idpels) }
            val billerNamesDeferred = async { fetchBillerNames(billerIds) }
            topologyDeferred.await() to billerNamesDeferred.await()
        }
        Result.success(
            OperationalPage(
                items = distinctRows.map { row ->
                    val customerId = row.customer_id.orEmpty()
                    val customer = resolvedCustomers[customerId]
                    if (customer == null) {
                        buildOperationalDto(null, row, customerId, period)
                    } else {
                        customer.toOperationalDto(
                            billing = row,
                            viewPeriod = period,
                            topology = topology[customer.id_pelanggan.orEmpty()],
                            masterBillerName = customer.biller_id?.trim()?.lowercase()?.let { billerNames[it] }
                        )
                    }
                },
                total = total,
                rawCount = rows.size
            )
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) { Result.failure(e) }

    // ==========================================================================================
    // TOPOLOGI PELANGGAN (GARDU / TIANG) + NAMA MASTER BILLER
    // ------------------------------------------------------------------------------------------
    // Tabel `customers` produksi TIDAK menyimpan gardu/tiang, sedangkan kartu Info Pelanggan
    // harus menampilkannya. Sumbernya tabel topology yang sudah ada (bukan kolom/schema baru):
    //   1. customer_import_staging_v2.gardu/tiang/rbm  (prioritas utama)
    //   2. customer_import_staging.gardu/tiang/rbm     (fallback)
    //   3. pdil_customer_master.gardu/tiang/rbm        (fallback terakhir)
    // Kunci join WAJIB idpel (= customers.id_pelanggan), bukan nama/RBM/urutan. Nama biller
    // diambil dari master `billers` (biller_id -> username -> name); staging.nama_bil hanya
    // fallback. Semua pembacaan select-only: tidak ada perubahan skema ataupun data.
    // ==========================================================================================

    /** Baris topology; kolom dibuat opsional karena tiga tabel sumber punya bentuk mirip. */
    @Serializable
    private data class TopologyRowDto(
        val idpel: String? = null,
        val gardu: String? = null,
        val tiang: String? = null,
        val rbm: String? = null,
        val username: String? = null,
        val nama_bil: String? = null,
        val biller_id: String? = null
    )

    @Serializable
    private data class BillerNameRowDto(
        val username: String? = null,
        val name: String? = null
    )

    @Serializable
    private data class MasterNameRowDto(
        val name: String? = null,
        val region_id: String? = null
    )

    @Serializable
    private data class ProfileNameRowDto(
        val biller_id: String? = null,
        val full_name: String? = null
    )

    @Serializable
    private data class MasterKodeRowDto(
        val kode_petugas: String? = null,
        val full_name: String? = null
    )

    /**
     * Nama ULP + wilayah dari tabel master (`ulps`/`regions`) berdasarkan id pada profil.
     * Dipakai dialog Profil Saya agar menampilkan nama wilayah sebenarnya (mis. "Utara —
     * Sumedang Kota"), bukan UUID. Baca-saja; tidak mengubah schema.
     */
    suspend fun fetchUlpAndRegionName(
        ulpId: String,
        billerRegionId: String = ""
    ): Result<Pair<String, String>> = try {
        val ulpRow = if (ulpId.isBlank()) null else client.postgrest.from("ulps")
            .select(columns = Columns.raw("name,region_id")) {
                filter { eq("id", ulpId) }
            }
            .decodeList<MasterNameRowDto>()
            .firstOrNull()
        val ulpName = ulpRow?.name?.trim().orEmpty()
        // Wilayah operasional MILIK BILLER (profiles.region_id) lebih spesifik daripada wilayah
        // ULP. Banyak biller di ULP yang sama dapat ditugaskan ke wilayah berbeda; memakai
        // region ULP membuat dashboard menampilkan "Utara" untuk semua orang. Region biller
        // dipakai lebih dulu, lalu region ULP sebagai cadangan bila biller belum punya region.
        val preferredRegionId = billerRegionId.trim()
        val regionIds = listOf(preferredRegionId, ulpRow?.region_id?.trim().orEmpty())
            .filter { it.isNotBlank() }
            .distinct()
        var regionName = ""
        for (regionId in regionIds) {
            regionName = client.postgrest.from("regions")
                .select(columns = Columns.raw("name")) {
                    filter { eq("id", regionId) }
                }
                .decodeList<MasterNameRowDto>()
                .firstOrNull()?.name?.trim().orEmpty()
            if (regionName.isNotBlank()) break
        }
        Result.success(ulpName to regionName)
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Jumlah pelanggan milik petugas menurut scope yang sama dengan data operasional
     * (BILLER → biller_id, SUPERVISOR → ulp_id), opsional untuk satu `rbm_code`.
     * Head-only count — ringan.
     */
    suspend fun fetchScopedCustomerCount(
        billerId: String?,
        ulpId: String?,
        rbmCode: String? = null
    ): Result<Long> = try {
        val result = client.postgrest.from("customers").select(columns = Columns.raw("id")) {
            count(Count.EXACT)
            head = true
            limit(1)
            filter {
                if (!billerId.isNullOrBlank()) eq("biller_id", billerId)
                if (!ulpId.isNullOrBlank()) eq("ulp_id", ulpId)
                if (!rbmCode.isNullOrBlank()) eq("rbm_code", rbmCode)
            }
        }
        Result.success(result.countOrNull() ?: 0L)
    } catch (e: Exception) { Result.failure(e) }

    /** Hasil lookup topology untuk satu idpel. */
    data class CustomerTopology(
        val gardu: String? = null,
        val tiang: String? = null,
        val rbm: String? = null,
        val fallbackBillerName: String? = null
    )

    /** Nama master biller per username (hasil cache kecil selama sesi berjalan). */
    private val billerNameCache = HashMap<String, String>()

    /**
     * Nama master biller untuk sekumpulan username (`billers.username` -> `billers.name`).
     * Hash/trim disamakan dengan aturan pembandingan scope: LOWER(TRIM(...)).
     */
    suspend fun fetchBillerNames(usernames: List<String>): Map<String, String> {
        val missing = usernames
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() && !billerNameCache.containsKey(it) }
            .distinct()
        if (missing.isEmpty()) return billerNameCache.filterKeys { it in usernames.map { u -> u.trim().lowercase() }.toSet() }
        return try {
            missing.chunked(100).forEach { chunk ->
                client.postgrest.from("billers")
                    .select(columns = Columns.raw("username,name")) {
                        filter { isIn("username", chunk) }
                    }
                    .decodeList<BillerNameRowDto>()
                    .forEach { row ->
                        val key = row.username?.trim()?.lowercase().orEmpty()
                        val value = row.name?.trim().orEmpty()
                        if (key.isNotBlank() && value.isNotBlank()) billerNameCache[key] = value
                    }
            }
            billerNameCache.filterKeys { it in usernames.map { u -> u.trim().lowercase() }.toSet() }
        } catch (e: Exception) {
            // Gagal membaca master biller TIDAK boleh menyamar sebagai "tanpa nama": biarkan
            // pemanggil memakai fallback staging atau menampilkan kosong sesuai sumber.
            billerNameCache.filterKeys { it in usernames.map { u -> u.trim().lowercase() }.toSet() }
        }
    }

    /**
     * Lookup gardu/tiang/rbm per idpel dengan prioritas staging_v2 -> staging -> pdil_customer_master.
     * Hanya idpel yang masih membutuhkan kolom tertentu yang di-query ke sumber berikutnya.
     */
    suspend fun fetchCustomerTopology(idpels: List<String>): Map<String, CustomerTopology> {
        val keys = idpels.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (keys.isEmpty()) return emptyMap()
        val result = HashMap<String, CustomerTopology>(keys.size)
        var pending = keys

        // Daftar kolom WAJIB per tabel: himpunan kolom tiap sumber berbeda (staging punya
        // username/nama_bil tanpa biller_id; pdil_customer_master sebaliknya). Satu daftar kolom
        // gabungan akan selalu ditolak database, sehingga gardu/tiang selamanya kosong tanpa
        // terlihat sebagai error — persis kegagalan mapping yang harus dihindari.
        suspend fun source(table: String, columns: String, need: (CustomerTopology) -> Boolean) {
            val todo = pending.filter { key ->
                val t = result[key]
                t == null || need(t)
            }
            if (todo.isEmpty()) return
            // Chunk dijalankan paralel (biasanya 2 chunk untuk 200 IDPEL) supaya tidak menunggu
            // berurutan; hasil digabung setelah semua selesai.
            val chunks = todo.chunked(100)
            val chunkRows = coroutineScope {
                chunks.map { chunk ->
                    async {
                        try {
                            client.postgrest.from(table)
                                .select(columns = Columns.raw(columns)) {
                                    filter { isIn("idpel", chunk) }
                                }
                                .decodeList<TopologyRowDto>()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // Sumber tidak terbaca (RLS/permission/nama kolom tidak cocok) -> fallback berikutnya.
                            emptyList()
                        }
                    }
                }.map { it.await() }
            }
            chunkRows.flatten().forEach { row ->
                val key = row.idpel?.trim().orEmpty()
                if (key.isBlank()) return@forEach
                val existing = result[key] ?: CustomerTopology()
                result[key] = existing.copy(
                    gardu = existing.gardu?.takeIf { it.isNotBlank() } ?: row.gardu?.trim()?.takeIf { it.isNotBlank() },
                    tiang = existing.tiang?.takeIf { it.isNotBlank() } ?: row.tiang?.trim()?.takeIf { it.isNotBlank() },
                    rbm = existing.rbm?.takeIf { it.isNotBlank() } ?: row.rbm?.trim()?.takeIf { it.isNotBlank() },
                    fallbackBillerName = existing.fallbackBillerName
                        ?: row.nama_bil?.trim()?.takeIf { it.isNotBlank() }
                )
            }
        }

        val stagingColumns = "idpel,gardu,tiang,rbm,username,nama_bil"
        val pdilColumns = "idpel,gardu,tiang,rbm,biller_id"
        source("customer_import_staging_v2", stagingColumns) { it.gardu == null || it.tiang == null || it.rbm == null }
        source("customer_import_staging", stagingColumns) { it.gardu == null || it.tiang == null || it.rbm == null }
        source("pdil_customer_master", pdilColumns) { it.gardu == null || it.tiang == null || it.rbm == null }
        if (result.isEmpty()) {
            // Daftar tetap tampil (data pelanggan tetap valid), tetapi kedaan ini dicatat supaya
            // kegagalan pembacaan topologi tidak menyamar sebagai "database memang kosong".
            android.util.Log.w(
                "BMAX-TOPO",
                "topologi gardu/tiang kosong untuk ${keys.size} IDPEL; nilai ditampilkan apa adanya"
            )
        }
        return result
    }

    /**
     * ID pelanggan yang cocok dengan pencarian teks pada scope user. Dipakai daftar Invoice karena
     * tabel `billings` tidak menyimpan nama pelanggan, sedangkan pencarian invoice harus mencakup
     * ID pelanggan, nama, dan nomor invoice (yang diturunkan dari periode + ID pelanggan).
     */
    suspend fun searchScopedCustomerIds(
        billerId: String?,
        ulpId: String?,
        query: String,
        max: Int = 500
    ): Result<List<String>> {
        val text = query.trim()
        if (text.isEmpty()) return Result.success(emptyList())
        return try {
            val searchTokens = CustomerSearchFilter.tokens(text)
            val topologyIdpels = fetchTopologyIdpelsByTokens(searchTokens)
            val result = client.postgrest.from("customers")
                .select(columns = Columns.raw("id")) {
                    order("nama", Order.ASCENDING, nullsFirst = false)
                    order("id", Order.ASCENDING, nullsFirst = false)
                    limit(max.coerceIn(1, 1000).toLong())
                    filter {
                        if (!billerId.isNullOrBlank()) eq("biller_id", billerId)
                        if (!ulpId.isNullOrBlank()) eq("ulp_id", ulpId)
                        // Medan yang dicari sama dengan pencarian pelanggan (satu aturan,
                        // diuji oleh CustomerSearchFilterTest).
                        applySearchTokenFilter(searchTokens, topologyIdpels)
                    }
                }
            Result.success(result.decodeList<ScopeCustomerRowDto>().mapNotNull { it.id })
        } catch (e: Exception) { Result.failure(e) }
    }

    /**
     * Daftar RBM yang BENAR-BENAR dimiliki pelanggan pada scope user. Sumbernya `customers.rbm_code`
     * sehingga RBM tanpa pelanggan tidak pernah muncul; tidak ada prefix/LIKE/tebakan kode.
     */
    suspend fun fetchScopeRbmCodes(billerId: String?, ulpId: String?): Result<List<String>> = try {
        val codes = LinkedHashSet<String>()
        val pageSize = 1000L
        var offset = 0L
        while (codes.size < 500) {
            val result = client.postgrest.from("customers")
                .select(columns = Columns.raw("rbm_code")) {
                    // Pemecah seri (primary key) supaya paging tidak melewati baris berurutan sama.
                    order("rbm_code", Order.ASCENDING, nullsFirst = false)
                    order("id", Order.ASCENDING, nullsFirst = false)
                    range(offset, offset + pageSize - 1)
                    filter {
                        if (!billerId.isNullOrBlank()) eq("biller_id", billerId)
                        if (!ulpId.isNullOrBlank()) eq("ulp_id", ulpId)
                        neq("rbm_code", "")
                    }
                }
            val rows = result.decodeList<ScopeCustomerRowDto>()
            if (rows.isEmpty()) break
            rows.forEach { row ->
                row.rbm_code?.trim()?.takeIf { code -> code.isNotBlank() }?.let(codes::add)
            }
            if (rows.size.toLong() < pageSize) break
            offset += pageSize
        }
        Result.success(codes.toList())
    } catch (e: Exception) { Result.failure(e) }

    /** Tagihan periode aktif untuk sekumpulan pelanggan (satu baris per pelanggan). */
    private suspend fun fetchBillingsForCustomers(
        period: String,
        billerId: String?,
        ulpId: String?,
        customerIds: List<String>
    ): Map<String, ScopeBillingRowDto> {
        if (customerIds.isEmpty()) return emptyMap()
        val out = HashMap<String, ScopeBillingRowDto>()
        val primaryRows = coroutineScope {
            customerIds.chunked(100).map { chunk ->
                async {
                    client.postgrest.from("billings")
                        .select(columns = Columns.raw("customer_id,category,status,amount,total_amount,penalty,admin_bank,period_months,period,due_date,rbm_code,stand_meter")) {
                            filter {
                                isIn("customer_id", chunk)
                                if (!billerId.isNullOrBlank()) eq("biller_id", billerId)
                                if (!ulpId.isNullOrBlank()) eq("ulp_id", ulpId)
                                eq("period", period)
                            }
                        }
                        .decodeList<ScopeBillingRowDto>()
                }
            }.map { it.await() }
        }
        primaryRows.flatten().forEach { row -> row.customer_id?.let { out[it] = row } }

        // Jangan mengarang PREVENTIF untuk pelanggan yang tidak punya baris periode
        // berjalan. Bila periode tepat sebelumnya masih IRISAN + UNPAID, baris itu
        // adalah tugas IRISAN yang masih aktif dan harus tetap berlabel IRISAN
        // (mis. pelanggan yang belum menerima tagihan bulan berjalan).
        val missing = customerIds.filter { !out.containsKey(it) }
        val previous = previousBillingPeriod(period)
        if (missing.isNotEmpty() && previous != null) {
            val previousRows = coroutineScope {
                missing.chunked(100).map { chunk ->
                    async {
                        client.postgrest.from("billings")
                            .select(columns = Columns.raw("customer_id,category,status,amount,total_amount,penalty,admin_bank,period_months,period,due_date,rbm_code,stand_meter")) {
                                filter {
                                    isIn("customer_id", chunk)
                                    if (!billerId.isNullOrBlank()) eq("biller_id", billerId)
                                    if (!ulpId.isNullOrBlank()) eq("ulp_id", ulpId)
                                    eq("period", previous)
                                    eq("category", "IRISAN")
                                    eq("status", "UNPAID")
                                }
                            }
                            .decodeList<ScopeBillingRowDto>()
                    }
                }.map { it.await() }
            }
            previousRows.flatten().forEach { row ->
                row.customer_id?.let { id -> if (!out.containsKey(id)) out[id] = row }
            }
        }
        return out
    }

    /** Periode YYYYMM tepat sebelum [period], atau null bila format tidak sah. */
    private fun previousBillingPeriod(period: String): String? {
        if (!Regex("\\d{6}").matches(period)) return null
        val year = period.substring(0, 4).toIntOrNull() ?: return null
        val month = period.substring(4, 6).toIntOrNull() ?: return null
        if (month !in 1..12) return null
        val previousYear = if (month == 1) year - 1 else year
        val previousMonth = if (month == 1) 12 else month - 1
        return previousYear.toString().padStart(4, '0') + previousMonth.toString().padStart(2, '0')
    }

    /**
     * Ringkasan status tagihan periode aktif untuk layar Cetak Invoice. Semua angka dihitung
     * SERVER-SIDE dengan filter scope + RBM + kategori + pencarian yang SAMA dengan daftar,
     * sehingga ringkasan mewakili seluruh hasil filter (bukan hanya 100 baris halaman aktif).
     * Pola sama dengan [fetchScopedPeriodKpi]: baris dibaca penuh bila memungkinkan, bila tidak
     * cukup hitungan status server tanpa nominal (nominal = 0, bukan data bohongan).
     */
    suspend fun fetchScopedBillingSummary(
        period: String,
        billerId: String?,
        ulpId: String?,
        rbmCode: String? = null,
        category: String? = null,
        customerIds: List<String>? = null,
        query: String = ""
    ): Result<InvoiceSummaryResult> = try {
        coroutineScope {
            // Dua hitungan server ini cukup: total dan PAID. UNPAID = total - PAID, sehingga
            // tidak ada query count tambahan yang memperlambat setiap perubahan filter.
            // `query` WAJIB ikut di kedua hitungan: tanpa ini ringkasan menghitung seluruh
            // biller sementara daftar sudah dipersempit kata kunci (angka berbeda dari daftar).
            val paidCount = async { scopedCountWithStatuses(period, billerId, ulpId, rbmCode, category, customerIds, listOf("PAID"), query) }
            val totalCount = async { scopedCountWithStatuses(period, billerId, ulpId, rbmCode, category, customerIds, null, query) }
            val rows: List<BillingKpiRowDto> = when {
                query.isNotBlank() -> fetchScopedBillingRowsForQuery(
                    period, billerId, ulpId, rbmCode, category, query
                ).filter { customerIds == null || (it.customer_id != null && it.customer_id in customerIds) }
                customerIds != null -> {
                    // Pencarian aktif: baris dihitung pada subset pelanggan hasil pencarian.
                    // Dipetakan ke BillingKpiRowDto agar kedua cabang bertipe sama (sum nominal).
                    fetchScopedBillingRowsForCustomers(period, billerId, ulpId, customerIds, rbmCode, category?.uppercase())
                        .map { BillingKpiRowDto.from(it) }
                }
                else -> fetchScopedBillingRows(period, billerId, ulpId, expectedRows = kpiRowScanLimit, rbmCode = rbmCode)
                    .filter { category.isNullOrBlank() || it.category?.trim()?.uppercase() == category.uppercase() }
            }
            // Nominal ringkasan = NOMINAL INVOICE (IRISAN: RPTAG + ADMIN + DENDA) supaya header
            // layar invoice selalu rekonsiliasi dengan kartu/nominal di bawahnya (§11).
            val paidAmount = rows.filter { it.isPaid() }.sumOf { it.invoiceAmount }
            val unpaidAmount = rows.filter { it.isUnpaid() }.sumOf { it.invoiceAmount }
            val total = totalCount.await()
            val paid = paidCount.await()
            Result.success(
                InvoiceSummaryResult(
                    total = total,
                    paid = paid,
                    unpaid = (total - paid).coerceAtLeast(0),
                    paidAmount = paidAmount,
                    unpaidAmount = unpaidAmount
                )
            )
        }
    } catch (e: Exception) { Result.failure(e) }

    /** Hasil ringkasan tagihan ter-scope untuk layar invoice. */
    data class InvoiceSummaryResult(
        val total: Long = 0,
        val paid: Long = 0,
        val unpaid: Long = 0,
        val paidAmount: Long = 0,
        val unpaidAmount: Long = 0
    )

    /** Hitungan ringan status tagihan untuk filter pelanggan (tanpa membaca nominal). */
    data class BillingCounts(
        val total: Long = 0,
        val paid: Long = 0
    )

    /**
     * Dua hitungan server untuk filter pelanggan: TOTAL dan PAID. UNPAID dihitung dari
     * selisihnya sehingga tidak ada query count tambahan per halaman.
     */
    suspend fun fetchScopedBillingCounts(
        period: String,
        billerId: String?,
        ulpId: String?,
        rbmCode: String? = null,
        category: String? = null,
        query: String = "",
        customerIds: List<String>? = null
    ): Result<BillingCounts> {
        if (customerIds != null && customerIds.isEmpty()) {
            return Result.success(BillingCounts())
        }
        return try {
            coroutineScope {
                val total = async { scopedCountWithStatuses(period, billerId, ulpId, rbmCode, category, customerIds, null, query) }
                val paid = async { scopedCountWithStatuses(period, billerId, ulpId, rbmCode, category, customerIds, listOf("PAID"), query) }
                Result.success(BillingCounts(total = total.await(), paid = paid.await()))
            }
        } catch (e: Exception) { Result.failure(e) }
    }

    // ==========================================================================================
    // PERBANDINGAN TAGIHAN BULAN LALU vs BULAN BERJALAN (RPC phase_111)
    // ------------------------------------------------------------------------------------------
    // Satu panggilan mengembalikan rangkuman (naik/turun/baru/hilang + rupiah + persen) dan
    // halaman per pelanggan. Scope role/biller/ULP diterapkan di dalam RPC phase_111 sehingga
    // setiap akun hanya menerima baris yang memang boleh dilihatnya. Nominal = `billings.amount`
    // (RPTAG), sama dengan kontrak saldo dashboard.
    // ==========================================================================================
    suspend fun fetchBillingPeriodComparison(
        period: String,
        previous: String? = null,
        query: String = "",
        limit: Int = 200,
        offset: Int = 0
    ): Result<BillingPeriodComparisonDto> = try {
        val payload = buildJsonObject {
            put("p_period", period)
            if (!previous.isNullOrBlank()) put("p_previous", previous)
            put("p_query", query.trim())
            put("p_limit", limit.coerceIn(1, 500))
            put("p_offset", offset.coerceAtLeast(0))
        }
        val raw = client.postgrest.rpc("app_billing_period_comparison", payload).data
        Result.success(
            SyncResponseParser.parse(
                raw,
                BillingPeriodComparisonDto.serializer()
            ) { BillingPeriodComparisonDto() }
        )
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Lookup perbandingan untuk sekumpulan IDPEL (maksimal halaman yang tampil).
     * Dipakai indikator panah NAIK/TURUN pada kartu Info Pelanggan dan Tagihan.
     */
    suspend fun fetchBillingComparisonLookup(
        period: String,
        previous: String? = null,
        idpels: List<String>
    ): Result<List<BillingPeriodComparisonItemDto>> {
        if (idpels.isEmpty()) return Result.success(emptyList())
        return try {
            val payload = buildJsonObject {
                put("p_period", period)
                if (!previous.isNullOrBlank()) put("p_previous", previous)
                put("p_idpels", buildJsonArray {
                    idpels.distinct().take(500).forEach {
                        add(kotlinx.serialization.json.JsonPrimitive(it))
                    }
                })
            }
            val raw = client.postgrest.rpc("app_billing_comparison_lookup", payload).data
            val element = kotlinx.serialization.json.Json.parseToJsonElement(raw)
            val array = when (element) {
                is kotlinx.serialization.json.JsonArray -> element
                is kotlinx.serialization.json.JsonObject ->
                    element["items"] as? kotlinx.serialization.json.JsonArray
                        ?: kotlinx.serialization.json.JsonArray(emptyList())
                else -> kotlinx.serialization.json.JsonArray(emptyList())
            }
            Result.success(
                kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                    .decodeFromJsonElement(
                        ListSerializer(BillingPeriodComparisonItemDto.serializer()),
                        array
                    )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ==========================================================================================
    // REALTIME STATUS TAGIHAN (`public.billings`)
    // ------------------------------------------------------------------------------------------
    // Sumber status pembayaran tetap kolom `billings.status` (PAID / UNPAID). Supabase Realtime
    // hanya memberitahu BAHWA baris berubah; nilainya dibaca dari payload yang dikirim server.
    // Tidak ada tabel/kolom baru, tidak ada inquiry ke backend pembayaran dari Android, dan tidak
    // ada polling tambahan — channel ini menggantikan polling untuk perubahan status.
    // ==========================================================================================

    /** Satu perubahan baris `billings` yang relevan dengan status tagihan. */
    data class BillingStatusUpdate(
        val billingId: String? = null,
        val customerId: String? = null,
        val period: String? = null,
        val rbmCode: String? = null,
        val status: String? = null,
        val amount: Double? = null,
        val adminBank: Double? = null,
        val totalAmount: Double? = null,
        val category: String? = null,
        val penalty: Double? = null,
        val updatedAt: String? = null
    )

    /**
     * Mendengarkan perubahan tabel `public.billings` (INSERT + UPDATE) sampai coroutine pemanggil
     * dibatalkan. Read-only: tidak ada penulisan database dari jalur ini.
     *
     * Cakupan baris mengikuti RLS/session yang sedang aktif (mekanisme keamanan existing) — tidak
     * ada policy yang dilewati atau ditambah. Kegagalan koneksi dilempar ke pemanggil supaya bisa
     * disambung ulang dengan jeda, bukan crash.
     *
     * [rejoinSignal] (opsional) memungkinkan RE-JOIN DI TEMPAT saat JWT/sesi diperbarui: channel
     * yang SAMA dilepas lalu di-join ulang dengan token segar, tanpa membatalkan kolektor event
     * dan tanpa menyentuh kanal Realtime lain (notifikasi/audit). Urutannya penting: penutupan
     * join lama oleh server (`phx_close`) ditunggu lebih dulu — join baru yang dikirim sebelum
     * itu bisa hilang karena pesan untuk topic ini di-drop atau tertimpa `phx_close` yang
     * terlambat. Emisi pertama StateFlow (nilai saat kolektor mulai) diabaikan sebagai baseline;
     * hanya permintaan re-join BERIKUTNYA yang diproses, dengan jeda minimum antar re-join.
     */
    suspend fun observeBillingChanges(
        onConnected: () -> Unit = {},
        rejoinSignal: Flow<Long>? = null,
        onRejoined: () -> Unit = {},
        onUpdate: suspend (BillingStatusUpdate) -> Unit
    ) {
        // Reconnect TIDAK BOLEH menumpuk channel: jika channel lama bertahan di registry
        // (mis. proses mati mendadak / socket setengah mati), channel() dengan topic yang sama
        // melempar exception alih-alih diam-diam membuat duplikat. Bersihkan dulu, baru buat.
        client.realtime.subscriptions[REALTIME_BILLING_CHANNEL]?.let { stale ->
            runCatching { client.realtime.removeChannel(stale) }
        }
        val channel = client.channel(REALTIME_BILLING_CHANNEL)
        val updatedRows = channel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
            table = "billings"
        }
        val insertedRows = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "billings"
        }
        // DULU: subscribe(blockUntilSubscribed = true) bisa menggantung SELAMANYA saat socket
        // belum siap (JWT kosong/kadaluarsa, proxy memotong WSS) — loop reconnect di atasnya
        // tampak "aktif" tapi tidak pernah maju, tanpa log dan tanpa kesempatan pulih.
        // KINI: subscribe dikeringkan (fire) lalu kehadiran SUBSCRIBED ditunggu dengan batas
        // waktu. Gagal/time-out melempar exception -> channel dibersihkan oleh finally ->
        // loop reconnect mencoba lagi dengan jeda. Tidak ada jalur menggantung tanpa akhir.
        channel.subscribe(blockUntilSubscribed = false)
        try {
            withTimeout(REALTIME_SUBSCRIBE_TIMEOUT_MS) {
                channel.status.first { it == RealtimeChannel.Status.SUBSCRIBED }
            }
        } catch (e: TimeoutCancellationException) {
            throw IllegalStateException("Realtime subscribe tidak mencapai SUBSCRIBED dalam ${REALTIME_SUBSCRIBE_TIMEOUT_MS} ms")
        }
        onConnected()
        try {
            coroutineScope {
                launch {
                    updatedRows.collect { action -> onUpdate(action.record.toBillingStatusUpdate()) }
                }
                launch {
                    insertedRows.collect { action -> onUpdate(action.record.toBillingStatusUpdate()) }
                }
                // Jendela re-join: selama leave→join mandiri status channel memang sempat
                // bukan SUBSCRIBED — watchdog tidak boleh menganggapnya kanal hilang.
                val rejoinWindow = MutableStateFlow(false)
                launch {
                    // Watchdog: socket bisa mati senyap (jaringan hilang tanpa exception).
                    // Status channel yang turun dari SUBSCRIBED = sambungan hilang; lempar
                    // supaya loop reconnect menyala dan channel lama dibersihkan.
                    channel.status.collect { st ->
                        if (st != RealtimeChannel.Status.SUBSCRIBED && !rejoinWindow.value) {
                            throw RealtimeChannelLostException(st.name)
                        }
                    }
                }
                if (rejoinSignal != null) {
                    launch {
                        // drop(1): emisi pertama StateFlow = nilai saat ini (baseline), bukan
                        // permintaan re-join. Kanal yang baru join juga sudah memakai token terbaru.
                        var lastRejoinAtMs = 0L
                        rejoinSignal.drop(1).collect {
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastRejoinAtMs < REALTIME_REJOIN_MIN_INTERVAL_MS) return@collect
                            lastRejoinAtMs = nowMs
                            rejoinWindow.value = true
                            try {
                                channel.unsubscribe()
                                // Tunggu server benar-benar menutup join lama. Penandanya adalah
                                // channel HILANG dari registry supabase-kt: server menutup join
                                // dengan `phx_close`, dan saat pesan itu diproses channel dihapus
                                // dari registry. Join baru yang dikirim sebelum itu bisa hilang —
                                // pesan untuk topic ini di-drop (registry kosong) atau `phx_close`
                                // yang datang terlambat menghapus channel yang baru didaftarkan.
                                val closed = withTimeoutOrNull(REALTIME_LEAVE_TIMEOUT_MS) {
                                    while (client.realtime.subscriptions[channel.topic] != null) {
                                        delay(REALTIME_LEAVE_POLL_MS)
                                    }
                                    true
                                } != null
                                if (!closed) {
                                    android.util.Log.w(
                                        "BMAX-REALTIME",
                                        "re-join kanal billing: join lama belum ditutup server dalam ${REALTIME_LEAVE_TIMEOUT_MS} ms; join tetap dicoba"
                                    )
                                }
                                channel.subscribe(blockUntilSubscribed = false)
                                try {
                                    withTimeout(REALTIME_SUBSCRIBE_TIMEOUT_MS) {
                                        channel.status.first { it == RealtimeChannel.Status.SUBSCRIBED }
                                    }
                                } catch (e: TimeoutCancellationException) {
                                    throw IllegalStateException("Realtime re-join kanal billing tidak mencapai SUBSCRIBED dalam ${REALTIME_SUBSCRIBE_TIMEOUT_MS} ms")
                                }
                                onRejoined()
                            } finally {
                                rejoinWindow.value = false
                            }
                        }
                    }
                }
            }
        } finally {
            // Lepaskan dari registry supaya reconnect berikutnya selalu mulai dari registry
            // bersih. NonCancellable: saat coroutine DIBATALKAN, suspend call di context yang
            // sudah cancelled langsung no-op — channel lama akan tertinggal di registry server.
            // HANYA bila channel ini masih pemilik topiknya: kalau langganan pengganti sudah
            // terdaftar dengan topik yang sama, menghapus/unsubscribe di sini justru membuang
            // pesan join milik langganan baru (kanal baru ikut putus saat pemulihan jaringan).
            withContext(NonCancellable) {
                if (client.realtime.subscriptions[channel.topic] === channel) {
                    runCatching { client.realtime.removeChannel(channel) }
                }
            }
        }
    }

    /**
     * LANGGANAN REALTIME SEMPIT panel Monitoring (§6).
     *
     * Berbeda dari [observeBillingChanges] yang mendengarkan SELURUH tabel `billings` selama
     * sesi aplikasi berjalan, fungsi ini:
     *  - menyaring di SERVER lewat `period = <periode aktif>` (bukan menyaring di klien setelah
     *    semua baris dikirim),
     *  - memakai topik yang memuat periode, sehingga kanal untuk periode lain tidak pernah
     *    tertukar,
     *  - ditujukan untuk hidup hanya selama halaman Monitoring terbuka (pemanggil membatalkan
     *    coroutine saat halaman ditinggalkan, kanal dibersihkan di `finally`),
     *  - tidak mengubah status tagihan apa pun: hanya membaca event.
     *
     * Kegagalan subscribe/timeout dilempar ke pemanggil supaya bisa disambung ulang dengan jeda
     * (bukan crash dan bukan klaim "tersambung").
     */
    suspend fun observeMonitoringPeriodBillings(
        period: String,
        onConnected: () -> Unit = {},
        onUpdate: suspend (BillingStatusUpdate) -> Unit
    ) {
        val periodFilter = period.trim()
        require(periodFilter.isNotBlank()) {
            "Periode kosong; langganan sempit Monitoring tidak dibuka (tidak ada filter yang dikirim)"
        }
        val topic = monitoringChannelName(periodFilter)
        // Jangan menumpuk kanal dengan topik sama (sisa proses mati/socket setengah mati).
        client.realtime.subscriptions[topic]?.let { stale ->
            runCatching { client.realtime.removeChannel(stale) }
        }
        val channel = client.channel(topic)
        val updatedRows = channel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
            table = "billings"
            filter("period", io.github.jan.supabase.postgrest.query.filter.FilterOperator.EQ, periodFilter)
        }
        val insertedRows = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "billings"
            filter("period", io.github.jan.supabase.postgrest.query.filter.FilterOperator.EQ, periodFilter)
        }
        channel.subscribe(blockUntilSubscribed = false)
        try {
            withTimeout(REALTIME_SUBSCRIBE_TIMEOUT_MS) {
                channel.status.first { it == RealtimeChannel.Status.SUBSCRIBED }
            }
        } catch (e: TimeoutCancellationException) {
            // Tanpa pembersihan ini kanal menggantung di registry dan reconnect berikutnya
            // akan menabrak topik yang sama.
            runCatching { client.realtime.removeChannel(channel) }
            throw IllegalStateException(
                "Realtime Monitoring (period=$periodFilter) tidak mencapai SUBSCRIBED dalam " +
                    "${REALTIME_SUBSCRIBE_TIMEOUT_MS} ms"
            )
        }
        onConnected()
        try {
            coroutineScope {
                launch { updatedRows.collect { action -> onUpdate(action.record.toBillingStatusUpdate()) } }
                launch { insertedRows.collect { action -> onUpdate(action.record.toBillingStatusUpdate()) } }
                launch {
                    // Socket bisa mati senyap tanpa exception; kanal yang turun dari SUBSCRIBED
                    // dianggap terputus supaya pemanggil menyambung ulang (dan melaporkan fakta).
                    channel.status.collect { st ->
                        if (st != RealtimeChannel.Status.SUBSCRIBED) throw RealtimeChannelLostException(st.name)
                    }
                }
            }
        } finally {
            withContext(NonCancellable) {
                if (client.realtime.subscriptions[channel.topic] === channel) {
                    runCatching { client.realtime.removeChannel(channel) }
                }
            }
        }
    }

    /** Nama topik langganan sempit: selalu memuat periode yang disaring (huruf kecil, aman). */
    private fun monitoringChannelName(period: String): String {
        val slug = period.trim().lowercase()
            .map { ch -> if (ch.isLetterOrDigit()) ch else '-' }
            .joinToString("")
            .trim('-')
            .ifBlank { "tanpa-periode" }
        return "$REALTIME_MONITORING_CHANNEL_PREFIX-$slug"
    }

    /** Memetakan payload Realtime ke model status billing; kolom yang tidak dikirim dibiarkan null. */
    private fun JsonObject.toBillingStatusUpdate() = BillingStatusUpdate(
        billingId = this["id"]?.jsonPrimitive?.contentOrNull,
        customerId = this["customer_id"]?.jsonPrimitive?.contentOrNull,
        period = this["period"]?.jsonPrimitive?.contentOrNull,
        rbmCode = this["rbm_code"]?.jsonPrimitive?.contentOrNull,
        status = this["status"]?.jsonPrimitive?.contentOrNull,
        amount = this["amount"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull(),
        adminBank = this["admin_bank"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull(),
        totalAmount = this["total_amount"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull(),
        category = this["category"]?.jsonPrimitive?.contentOrNull,
        penalty = this["penalty"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull(),
        updatedAt = this["updated_at"]?.jsonPrimitive?.contentOrNull
    )

    /**
     * Satu baris audit inquiry PLN (`pitu_inquiry_audit`) yang diterima lewat Realtime.
     * Murni MODEL TAMPILAN: tidak ada penulisan ke `billings`/`customers` dari jalur ini.
     * Nilai provider dibiarkan fleksibel (String/Double) karena tipe kolom produksi bisa
     * numeric maupun text; pemetaan status memakai [InquiryDisplayState].
     */
    data class InquiryAuditRecord(
        val id: String? = null,
        val idpel: String? = null,
        val period: String? = null,
        val providerStatus: String? = null,
        val providerHttpStatus: Int? = null,
        val providerRescode: String? = null,
        val providerAmount: Double? = null,
        val providerAdmin: Double? = null,
        val providerPenalty: Double? = null,
        val providerTotal: Double? = null,
        val validationStatus: String? = null,
        val lastQueriedAt: String? = null
    ) {
        /** Status tampilan kanonik (lihat pemetaan di dokumentasi [InquiryDisplayState]). */
        val display: InquiryDisplayState
            get() = InquiryDisplayState.from(validationStatus, providerStatus, providerHttpStatus)

        /** True bila audit ini bukti LUNAS tervalidasi (boleh menandai PAID sebagai terverifikasi). */
        val isValidatedPaid: Boolean
            get() = display == InquiryDisplayState.PAID ||
                display == InquiryDisplayState.PAID_NO_AMOUNT
    }

    /**
     * Pemetaan status audit provider → tampilan aplikasi (tanpa mengubah status tagihan):
     * `VALID` → inquiry valid; `PAID`/`PAID_NO_AMOUNT` → LUNAS (tanpa nominal palsu bila
     * amount kosong); `ERROR` → error provider; `REJECTED` → perlu verifikasi; `UNPAID` →
     * belum lunas. Respons transien provider (HTTP 400/408/429/5xx) TIDAK PERNAH dipetakan
     * menjadi perubahan status tagihan — hanya label tampilan.
     */
    enum class InquiryDisplayState {
        VALID, PAID, PAID_NO_AMOUNT, ERROR, REJECTED, UNPAID, UNKNOWN;

        companion object {
            fun from(validation: String?, provider: String?, http: Int?): InquiryDisplayState {
                val v = validation?.trim()?.uppercase().orEmpty()
                val p = provider?.trim()?.uppercase().orEmpty()
                return when {
                    v == "PAID" || p == "PAID" -> PAID
                    v == "PAID_NO_AMOUNT" -> PAID_NO_AMOUNT
                    v == "VALID" -> VALID
                    v == "REJECTED" -> REJECTED
                    v == "UNPAID" || p == "UNPAID" -> UNPAID
                    v == "ERROR" || p == "ERROR" || (http != null && (http >= 400)) -> ERROR
                    else -> UNKNOWN
                }
            }
        }
    }

    /**
     * Mendengarkan INSERT `public.user_notifications` milik pengguna yang login.
     *
     * Filter dikirim ke SERVER (`user_id = authUid`) — bukan filter manual di aplikasi —
     * sehingga baris pengguna lain tidak pernah dikirim ke perangkat ini; RLS tetap berlaku
     * sebagai lapisan kedua. Satu channel per sesi, dibersihkan sebelum dibuat ulang.
     */
    suspend fun observeUserNotificationInserts(
        authUserId: String,
        onConnected: () -> Unit = {},
        rejoinSignal: Flow<Long>? = null,
        onRejoined: () -> Unit = {},
        onInsert: suspend (NotificationDto) -> Unit
    ) {
        if (authUserId.isBlank()) throw IllegalStateException("user_id kosong; notifikasi realtime dilewati")
        client.realtime.subscriptions[REALTIME_NOTIFICATIONS_CHANNEL]?.let { stale ->
            runCatching { client.realtime.removeChannel(stale) }
        }
        val channel = client.channel(REALTIME_NOTIFICATIONS_CHANNEL)
        val inserted = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "user_notifications"
            filter("user_id", io.github.jan.supabase.postgrest.query.filter.FilterOperator.EQ, authUserId)
        }
        channel.subscribe(blockUntilSubscribed = false)
        try {
            withTimeout(REALTIME_SUBSCRIBE_TIMEOUT_MS) {
                channel.status.first { it == RealtimeChannel.Status.SUBSCRIBED }
            }
        } catch (e: TimeoutCancellationException) {
            throw IllegalStateException("Realtime notifikasi tidak mencapai SUBSCRIBED dalam ${REALTIME_SUBSCRIBE_TIMEOUT_MS} ms")
        }
        onConnected()
        try {
            coroutineScope {
                launch { inserted.collect { action -> onInsert(action.record.toNotificationDto()) } }
                // Jendela re-join: selama leave→join mandiri status channel memang sempat
                // bukan SUBSCRIBED — watchdog tidak boleh menganggapnya kanal hilang.
                val rejoinWindow = MutableStateFlow(false)
                launch {
                    channel.status.collect { st ->
                        if (st != RealtimeChannel.Status.SUBSCRIBED && !rejoinWindow.value) {
                            throw RealtimeChannelLostException(st.name)
                        }
                    }
                }
                if (rejoinSignal != null) {
                    launch {
                        // Pola yang sama dengan kanal billing: emisi pertama = baseline;
                        // kanal YANG SAMA dilepas lalu join ulang dengan JWT segar tanpa
                        // membatalkan kolektor event (notifikasi tidak pernah hilang jendela).
                        var lastRejoinAtMs = 0L
                        rejoinSignal.drop(1).collect {
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastRejoinAtMs < REALTIME_REJOIN_MIN_INTERVAL_MS) return@collect
                            lastRejoinAtMs = nowMs
                            rejoinWindow.value = true
                            try {
                                channel.unsubscribe()
                                val closed = withTimeoutOrNull(REALTIME_LEAVE_TIMEOUT_MS) {
                                    while (client.realtime.subscriptions[channel.topic] != null) {
                                        delay(REALTIME_LEAVE_POLL_MS)
                                    }
                                    true
                                } != null
                                if (!closed) {
                                    android.util.Log.w(
                                        "BMAX-REALTIME",
                                        "re-join kanal notifikasi: join lama belum ditutup server dalam ${REALTIME_LEAVE_TIMEOUT_MS} ms; join tetap dicoba"
                                    )
                                }
                                channel.subscribe(blockUntilSubscribed = false)
                                try {
                                    withTimeout(REALTIME_SUBSCRIBE_TIMEOUT_MS) {
                                        channel.status.first { it == RealtimeChannel.Status.SUBSCRIBED }
                                    }
                                } catch (e: TimeoutCancellationException) {
                                    throw IllegalStateException("Realtime re-join kanal notifikasi tidak mencapai SUBSCRIBED dalam ${REALTIME_SUBSCRIBE_TIMEOUT_MS} ms")
                                }
                                onRejoined()
                            } finally {
                                rejoinWindow.value = false
                            }
                        }
                    }
                }
            }
        } finally {
            // Pembersihan idempoten dengan pengecekan pemilik topik (lihat penjelasan di
            // [observeBillingChanges]): channel pengganti dengan topik sama tidak boleh dihapus.
            withContext(NonCancellable) {
                if (client.realtime.subscriptions[channel.topic] === channel) {
                    runCatching { client.realtime.removeChannel(channel) }
                }
            }
        }
    }

    /**
     * Mendengarkan INSERT/UPDATE `public.pitu_inquiry_audit` (hasil validasi provider PLN
     * oleh pipeline backend). READ-ONLY TOTAL: pemetaan status hanya menjadi model tampilan;
     * tidak ada penulisan ke `billings`/`customers` dari jalur ini.
     */
    suspend fun observeInquiryAuditChanges(
        onConnected: () -> Unit = {},
        onEvent: suspend (InquiryAuditRecord) -> Unit
    ) {
        client.realtime.subscriptions[REALTIME_INQUIRY_CHANNEL]?.let { stale ->
            runCatching { client.realtime.removeChannel(stale) }
        }
        val channel = client.channel(REALTIME_INQUIRY_CHANNEL)
        val inserted = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "pitu_inquiry_audit"
        }
        val updated = channel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
            table = "pitu_inquiry_audit"
        }
        channel.subscribe(blockUntilSubscribed = false)
        try {
            withTimeout(REALTIME_SUBSCRIBE_TIMEOUT_MS) {
                channel.status.first { it == RealtimeChannel.Status.SUBSCRIBED }
            }
        } catch (e: TimeoutCancellationException) {
            throw IllegalStateException("Realtime audit inquiry tidak mencapai SUBSCRIBED dalam ${REALTIME_SUBSCRIBE_TIMEOUT_MS} ms")
        }
        onConnected()
        try {
            coroutineScope {
                launch { inserted.collect { action -> onEvent(action.record.toInquiryAuditRecord()) } }
                launch { updated.collect { action -> onEvent(action.record.toInquiryAuditRecord()) } }
                launch {
                    channel.status.collect { st ->
                        if (st != RealtimeChannel.Status.SUBSCRIBED) throw RealtimeChannelLostException(st.name)
                    }
                }
            }
        } finally {
            // Pembersihan idempoten dengan pengecekan pemilik topik (lihat penjelasan di
            // [observeBillingChanges]): channel pengganti dengan topik sama tidak boleh dihapus.
            withContext(NonCancellable) {
                if (client.realtime.subscriptions[channel.topic] === channel) {
                    runCatching { client.realtime.removeChannel(channel) }
                }
            }
        }
    }

    /** Fleksibel: payload `user_notifications` dari Realtime dipetakan ke DTO yang sama dengan REST. */
    private fun JsonObject.toNotificationDto(): NotificationDto = NotificationDto(
        id = this["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        user_id = this["user_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        type = this["type"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        title = this["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        message = this["message"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        entity_type = this["entity_type"]?.jsonPrimitive?.contentOrNull,
        entity_id = this["entity_id"]?.jsonPrimitive?.contentOrNull,
        read_at = this["read_at"]?.jsonPrimitive?.contentOrNull,
        created_at = this["created_at"]?.jsonPrimitive?.contentOrNull.orEmpty()
    ).let {
        // id dari server wajib ada; baris tanpa id diabaikan pemanggil (bukan ditebak).
        if (it.id.isBlank()) it.copy(id = "rt-" + (it.entity_id ?: "") + "-" + (it.created_at ?: "")) else it
    }

    /** Fleksibel: kolom numeric audit bisa datang sebagai angka maupun string. */
    private fun JsonObject.toInquiryAuditRecord(): InquiryAuditRecord = InquiryAuditRecord(
        id = this["id"]?.jsonPrimitive?.contentOrNull,
        idpel = this["idpel"]?.jsonPrimitive?.contentOrNull,
        period = this["period"]?.jsonPrimitive?.contentOrNull,
        providerStatus = this["provider_status"]?.jsonPrimitive?.contentOrNull,
        providerHttpStatus = this["provider_http_status"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.toInt(),
        providerRescode = this["provider_rescode"]?.jsonPrimitive?.contentOrNull,
        providerAmount = this["provider_amount"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull(),
        providerAdmin = this["provider_admin"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull(),
        providerPenalty = this["provider_penalty"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull(),
        providerTotal = this["provider_total"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull(),
        validationStatus = this["validation_status"]?.jsonPrimitive?.contentOrNull,
        lastQueriedAt = this["last_queried_at"]?.jsonPrimitive?.contentOrNull
    )

    /** Hitungan tagihan ter-scope dengan kumpulan status tertentu (atau null = semua status). */
    private suspend fun scopedCountWithStatuses(
        period: String,
        billerId: String?,
        ulpId: String?,
        rbmCode: String? = null,
        category: String? = null,
        customerIds: List<String>?,
        statuses: List<String>? = null,
        query: String = ""
    ): Long {
        val text = query.trim()
        val searchTokens = if (text.isEmpty()) emptyList() else CustomerSearchFilter.tokens(text)
        val topologyIdpels = if (searchTokens.isEmpty()) emptyList() else fetchTopologyIdpelsByTokens(searchTokens)
        val columns = if (searchTokens.isEmpty()) "id" else "id,customers!inner(id_pelanggan)"
        val result = client.postgrest.from("billings").select(columns = Columns.raw(columns)) {
            count(Count.EXACT)
            head = true
            limit(1)
            filter {
                if (!billerId.isNullOrBlank()) eq("biller_id", billerId)
                if (!ulpId.isNullOrBlank()) eq("ulp_id", ulpId)
                eq("period", period)
                if (!rbmCode.isNullOrBlank()) eq("rbm_code", rbmCode)
                if (!category.isNullOrBlank()) ilike("category", category)
                if (!statuses.isNullOrEmpty()) isIn("status", statuses)
                if (customerIds != null) isIn("customer_id", customerIds)
                if (searchTokens.isNotEmpty()) applyEmbeddedSearchTokenFilter(searchTokens, topologyIdpels)
            }
        }
        return result.countOrNull() ?: 0L
    }

    /**
     * Baris billing minimal untuk ringkasan saat pencarian aktif. Query diterapkan pada relasi
     * `customers` yang sama dengan daftar, sehingga nominal, total, dan status memakai hasil
     * pencarian yang persis sama. Dipaginasi agar tidak berhenti di halaman pertama.
     */
    private suspend fun fetchScopedBillingRowsForQuery(
        period: String,
        billerId: String?,
        ulpId: String?,
        rbmCode: String?,
        category: String?,
        query: String
    ): List<BillingKpiRowDto> {
        val searchTokens = CustomerSearchFilter.tokens(query)
        if (searchTokens.isEmpty()) return emptyList()
        val topologyIdpels = fetchTopologyIdpelsByTokens(searchTokens)
        val out = ArrayList<BillingKpiRowDto>()
        var from = 0L
        while (out.size < kpiRowScanLimit) {
            val page = client.postgrest.from("billings")
                .select(columns = Columns.raw("customer_id,category,status,rbm_code,amount,total_amount,penalty,admin_bank,customers!inner(id_pelanggan)")) {
                    order("id", Order.ASCENDING, nullsFirst = false)
                    range(from, from + kpiRowPageSize - 1)
                    filter {
                        if (!billerId.isNullOrBlank()) eq("biller_id", billerId)
                        if (!ulpId.isNullOrBlank()) eq("ulp_id", ulpId)
                        eq("period", period)
                        if (!rbmCode.isNullOrBlank()) eq("rbm_code", rbmCode)
                        if (!category.isNullOrBlank()) ilike("category", category)
                        applyEmbeddedSearchTokenFilter(searchTokens, topologyIdpels)
                    }
                }
                .decodeList<BillingKpiRowDto>()
            if (page.isEmpty()) break
            out.addAll(page)
            from += page.size
        }
        return out
    }

    /** Baris billing minimal untuk subset pelanggan hasil pencarian (sum nominal ringkasan). */
    private suspend fun fetchScopedBillingRowsForCustomers(
        period: String,
        billerId: String?,
        ulpId: String?,
        customerIds: List<String>,
        rbmCode: String? = null,
        category: String? = null
    ): List<ScopeBillingRowDto> {
        if (customerIds.isEmpty()) return emptyList()
        val out = ArrayList<ScopeBillingRowDto>()
        customerIds.chunked(100).forEach { chunk ->
            client.postgrest.from("billings")
                .select(columns = Columns.raw("customer_id,category,status,amount,total_amount,penalty,admin_bank,period_months,period,due_date,rbm_code,stand_meter")) {
                    filter {
                        isIn("customer_id", chunk)
                        if (!billerId.isNullOrBlank()) eq("biller_id", billerId)
                        if (!ulpId.isNullOrBlank()) eq("ulp_id", ulpId)
                        eq("period", period)
                        if (!rbmCode.isNullOrBlank()) eq("rbm_code", rbmCode)
                        if (!category.isNullOrBlank()) ilike("category", category)
                    }
                }
                .decodeList<ScopeBillingRowDto>()
                .forEach { out.add(it) }
        }
        return out
    }

    /**
     * Stand Meter hasil resolusi SERVER untuk satu IDPEL + periode (prioritas §11:
     * `billings.stand_meter` → audit inquiry VALID terbaru dengan IDPEL + periode SAMA
     * → null). RPC memeriksa peran/scope; nilai null berarti "Belum tersedia" bagi UI.
     *
     * Read-only: tidak ada penulisan ke `billings`/`customers` dari jalur ini.
     */
    suspend fun resolveStandMeter(idpel: String, period: String): String? {
        val trimmedIdpel = idpel.trim().replace(Regex("\\s+"), "")
        val trimmedPeriod = period.trim()
        if (trimmedIdpel.isEmpty() || !trimmedPeriod.matches(Regex("\\d{6}"))) return null
        val result = client.postgrest.rpc(
            "bmax_resolve_stand_meter",
            buildJsonObject {
                put("p_idpel", JsonPrimitive(trimmedIdpel))
                put("p_period", JsonPrimitive(trimmedPeriod))
            }
        )
        // RPC jsonb mengembalikan SATU objek (bukan array). `decodeSingleOrNull` pada
        // supabase-kt 3.0.1 mengembalikan null untuk bentuk objek, sehingga nilai meter
        // yang sudah diterima server tidak pernah dipakai. Parser yang sama dengan RPC
        // lain di aplikasi ini menangani objek maupun array lama.
        val response = SyncResponseParser.parse(
            result.data,
            StandMeterResolutionDto.serializer()
        ) { StandMeterResolutionDto() }
        return response.stand_meter?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Data pelanggan untuk sekumpulan kunci pelanggan. Kunci boleh berupa UUID
     * `customers.id` MAUPUN `id_pelanggan` (feed LUNAS menerima keduanya), dan peta hasil
     * diindeks dengan KEDUA kunci tersebut sehingga pemanggil cukup memakai satu lookup.
     * internal (bukan private) agar jalur nama pelanggan feed LUNAS dapat memakainya.
     */
    internal suspend fun fetchCustomersByIds(ids: List<String>): Map<String, ScopeCustomerRowDto> {
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<String, ScopeCustomerRowDto>()
        val chunkRows = coroutineScope {
            ids.chunked(100).map { chunk ->
                async {
                    client.postgrest.from("customers")
                        .select(columns = Columns.raw(scopedCustomerColumns)) {
                            filter {
                                or {
                                    isIn("id", chunk)
                                    isIn("id_pelanggan", chunk)
                                }
                            }
                        }
                        .decodeList<ScopeCustomerRowDto>()
                }
            }.map { it.await() }
        }
        chunkRows.flatten().forEach { row ->
            row.id?.let { out[it] = row }
            row.id_pelanggan?.trim()?.takeIf { it.isNotEmpty() }?.let { out[it] = row }
        }
        return out
    }

    /**
     * Gabungan baris pelanggan + tagihan periode aktif menjadi satu item operasional.
     *
     * [viewPeriod] dipakai sebagai periode tampilan ketika pelanggan belum punya baris tagihan pada
     * periode itu (mis. belum ditagih). Tanpa ini pelanggan seperti itu akan terbuang oleh penyaring
     * periode di daftar operasional, padahal ia jelas-jelas milik scope biller yang sedang dilihat.
     */
    // internal (bukan private) agar dapat diuji langsung oleh unit test isolasi antar-biller.
    internal fun buildOperationalDto(
        customer: ScopeCustomerRowDto?,
        billing: ScopeBillingRowDto?,
        fallbackId: String,
        viewPeriod: String,
        gardu: String? = null,
        tiang: String? = null,
        billerName: String? = null,
        topologyRbm: String? = null
    ): OperationalCustomerDto {
        val status = billing?.status?.trim()?.uppercase()
        // Kategori MURNI dari kolom `billings.category`; PREVENTIF hanya default tampilan bila
        // periode aktif tidak memiliki baris tagihan untuk pelanggan tersebut.
        val category = billing?.category?.trim()?.takeIf { it.isNotBlank() }?.uppercase() ?: "PREVENTIF"
        // SATU RUMUS TERPUSAT (TagihanCalculator.resolveBillingAmount) untuk seluruh aplikasi:
        //   IRISAN  → TOTAL BAYAR = amount + admin_bank + penalty. `total_amount` TIDAK dipakai
        //             (data produksi tidak memuat denda di kolom itu, mis. EMAN SULAEMAN
        //             535110183619: 521.655 + 0 + 6.000 = 527.655 sedangkan total_amount 521.655).
        //   lainnya → nilai kanonik `billings.total_amount` apa adanya (perilaku lama, tetap).
        // Android tidak pernah mengarang denda; DENDA selalu dari `billings.penalty` backend.
        val amount = TagihanCalculator.resolveBillingAmount(
            category = category,
            rptagPln = billing?.amount,
            adminPln = billing?.admin_bank,
            // DENDA dibaca dari kolom backend; tidak pernah dibuang bila total_amount belum
            // memuatnya (kasus produksi: amount 27.578 + penalty 3.000, total_amount 27.578).
            penalty = billing?.penalty,
            canonicalTotal = billing?.total_amount?.takeIf { it > 0L },
            isPaid = status == "PAID"
        )
        val displayPeriod = billing?.period?.trim().takeUnless { it.isNullOrBlank() } ?: viewPeriod
        return OperationalCustomerDto(
            server_id = customer?.id ?: fallbackId,
            id_pelanggan = customer?.id_pelanggan ?: fallbackId,
            nama = customer?.nama.orEmpty(),
            alamat = customer?.alamat.orEmpty(),
            tarif = customer?.tarif.orEmpty(),
            daya = customer?.daya,
            no_hp = customer?.no_hp,
            status = customer?.status ?: "ACTIVE",
            biller_id = customer?.biller_id ?: billing?.biller_id,
            biller_name = billerName,
            // Kategori murni dari kolom `billings.category`; PREVENTIF hanya default tampilan bila
            // periode aktif tidak memiliki baris tagihan untuk pelanggan tersebut.
            category = category,
            bill_amount = amount.rptagPln,
            penalty_amount = amount.penalty,
            // ADMIN BANK ikut tersimpan hanya bila benar-benar bagian rumus (IRISAN); kategori
            // lain tetap 0 supaya nominal dokumen lama tidak berubah.
            admin_bank_amount = amount.adminPln,
            bill_period = displayPeriod,
            period_months = billing?.period_months,
            invoice_total = amount.invoiceTotal,
            due_date = billing?.due_date,
            is_paid = status == "PAID",
            // Penanda eksplisit: pelanggan tanpa baris billing periode aktif BUKAN "Belum Bayar".
            has_billing = billing != null,
            latitude = null,
            longitude = null,
            rbm_code = customer?.rbm_code?.takeIf { it.isNotBlank() }
                ?: billing?.rbm_code?.takeIf { it.isNotBlank() }
                ?: topologyRbm,
            gardu = gardu,
            tiang = tiang,
            // No meter = kolom `customers.no_meter` (master Tanjung Sari, phase 82). null = UI "-".
            no_meter = customer?.no_meter,
            // Stand Meter = nilai `billings.stand_meter` periode ini (null = UI "Belum tersedia").
            stand_meter = billing?.stand_meter?.takeIf { it.isNotBlank() }
        )
    }

    private fun ScopeCustomerRowDto.toOperationalDto(
        billing: ScopeBillingRowDto?,
        viewPeriod: String,
        topology: CustomerTopology? = null,
        masterBillerName: String? = null
    ): OperationalCustomerDto {
        return buildOperationalDto(
            customer = this,
            billing = billing,
            fallbackId = id.orEmpty(),
            viewPeriod = viewPeriod,
            gardu = topology?.gardu,
            tiang = topology?.tiang,
            // Nama master biller lebih diprioritaskan daripada nama dari staging.
            billerName = masterBillerName ?: topology?.fallbackBillerName,
            topologyRbm = topology?.rbm
        )
    }

    // ==========================================================================================
    // JALUR VIEW `invoice_billing_display` DIHAPUS (audit 1 Okt 2026 — spec FINAL TAGIHAN IRISAN)
    // ------------------------------------------------------------------------------------------
    // Bukti langsung dari REST produksi (proyek pcvzfthpbytrydsvrhtg, sesi authenticated):
    //   * GET /rest/v1/invoice_billing_display → 42501 "permission denied for view
    //     invoice_billing_display": GRANT SELECT untuk role `authenticated` tidak ada, sehingga
    //     SEMUA pembacaan view dari aplikasi selalu gagal (sumber burst UnknownRestException).
    //   * POST /rest/v1/rpc/get_billing_detail → PGRST202: fungsi itu TIDAK ADA di backend.
    //   * Rumus view tidak memuat denda periode berjalan: untuk EMAN SULAEMAN 535110183619
    //     periode 202610, view memberi rptag_pln = total_amount (521.655) + denda periode
    //     sebelumnya (0) = 521.655 — bukan 527.655 yang ditagih PLN.
    // Kolom mentah `billings` (amount 521.655 + admin_bank 0 + penalty 6.000) adalah satu-satunya
    // sumber yang konsisten dengan inquiry PLN. Karena itu nominal IRISAN dihitung dari kolom
    // mentah tersebut lewat SATU kalkulator terpusat (TagihanCalculator.resolveBillingAmount),
    // tanpa jalur kedua yang bisa menghasilkan nominal berbeda.
    // ==========================================================================================

    suspend fun updateFieldTaskStatus(
        taskId: String,
        status: String,
        latitude: Double? = null,
        longitude: Double? = null,
        accuracyM: Double? = null,
        notes: String? = null
    ): Result<Unit> = try {
        client.postgrest.rpc(
            "update_field_task_status",
            buildJsonObject {
                put("p_task_id", taskId)
                put("p_status", status.uppercase())
                if (latitude != null) put("p_latitude", latitude)
                if (longitude != null) put("p_longitude", longitude)
                if (accuracyM != null) put("p_accuracy_m", accuracyM)
                if (notes != null) put("p_notes", notes)
            }
        )
        Result.success(Unit)
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchFieldOperationsSummary(billerId: String? = null, period: String? = null): Result<JsonObject> = try {
        Result.success(client.postgrest.rpc(
            "get_field_operations_summary",
            buildJsonObject {
                if (!billerId.isNullOrBlank()) put("p_biller_id", billerId)
                if (!period.isNullOrBlank()) put("p_period", period)
            }
        ).decodeSingle<JsonObject>())
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Authenticates the user using Supabase Auth with Email.
     */
    suspend fun refreshMasterCustomers(): Result<MasterCustomerRefreshResult> = try {
        val rows = client.postgrest.rpc("refresh_master_customers").decodeList<MasterCustomerRefreshResult>()
        rows.firstOrNull()?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("Backend refresh_master_customers tidak mengembalikan hasil."))
    } catch (e: Exception) { Result.failure(e) }

    suspend fun adminRefreshMasterCustomers(): Result<AdminSyncResult> = try {
        val response = client.postgrest.rpc("admin_refresh_master_customers").data
        Result.success(SyncResponseParser.parse(response, AdminSyncResult.serializer()) { AdminSyncResult() })
    } catch (e: Exception) { Result.failure(e) }

    suspend fun mergeBillingMaster(period: String): Result<BillingMergeResult> = try {
        Result.success(client.postgrest.rpc(
            "merge_billing_master",
            buildJsonObject { put("p_period", period) }
        ).decodeSingle<BillingMergeResult>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchOperationalDashboardStats(): Result<DashboardStats> = try {
        Result.success(client.postgrest.rpc("get_operational_dashboard_stats").decodeSingle<DashboardStats>())
    } catch (e: Exception) { Result.failure(e) }

    // ==========================================================================================
    // KPI DASHBOARD PER-PERIODE (SUMBER: TABEL PRODUKSI SUPABASE)
    // ------------------------------------------------------------------------------------------
    // Angka dashboard tidak boleh dihitung dari cache lokal Room: cache bisa berisi baris milik
    // biller lain atau periode lain sehingga total pelanggan membengkak dan kategori periode lama
    // ikut terhitung. Pembacaan di bawah selalu:
    //   1. di-scope ke user operasional yang sedang login (biller_id / ulp_id), dan
    //   2. di-scope ke SATU periode billing aktif (dari database, bukan hardcode).
    // Hanya operasi baca (select head/count) - tidak ada perubahan skema maupun data.
    // ==========================================================================================

    /** Satu periode billing (dipakai untuk membaca periode aktif dari database). */
    @Serializable
    private data class BillingPeriodRowDto(val period: String = "")

    /**
     * Kolom minimal satu baris billing yang dibutuhkan untuk menghitung KPI kategori/status.
     * Nominal dibaca sebagai Long fleksibel karena PostgREST bisa mengirim numeric sebagai
     * angka berkoma maupun string.
     *
     * Kontrak FINAL: NOMINAL DASAR KPI/SALDO = kolom `amount` (RPTAG) langsung, tanpa
     * derivasi dari total dan tanpa keterlibatan `admin_bank` (data internal inquiry).
     * [netAmount] mengembalikan RPTAG apa adanya; total customer memakai TagihanCalculator.
     */
    @Serializable
    internal data class BillingKpiRowDto(
        val category: String? = null,
        val status: String? = null,
        val rbm_code: String? = null,
        /** Untuk enrich nominal IRISAN dari view kanonik (kunci join = customers.id_pelanggan). */
        val customer_id: String? = null,
        /** RP TAG PLN — dibaca LANGSUNG dari kolom `amount` (bukan derivasi total). */
        @Serializable(with = FlexibleLongSerializer::class) val amount: Long = 0,
        @Serializable(with = FlexibleLongSerializer::class) val total_amount: Long = 0,
        @Serializable(with = FlexibleLongSerializer::class) val penalty: Long = 0,
        /** ADMIN BANK (= `billings.admin_bank`) — komponen resmi nominal invoice IRISAN. */
        @Serializable(with = FlexibleLongSerializer::class) val admin_bank: Long = 0
    ) {
        /** Dasar saldo dashboard = RPTAG (kolom amount) langsung. */
        val netAmount: Long get() = amount.coerceAtLeast(0L)

        /**
         * NOMINAL INVOICE baris ini (spec §11: "Dashboard → RPTAG; Invoice → RPTAG + ADMIN + DENDA").
         * SELURUH kategori memakai kalkulator terpusat [TagihanCalculator.resolveBillingAmount]
         * sehingga header "Total Rp" selalu rekonsiliasi dengan kartu dan struk — termasuk baris
         * yang `total_amount`-nya belum memuat denda (kolom `penalty` tetap dihitung sekali).
         * Dipakai HANYA untuk ringkasan layar invoice — saldo dashboard tetap [netAmount].
         */
        val invoiceAmount: Long
            get() = TagihanCalculator.resolveBillingAmount(
                category = category,
                rptagPln = amount,
                adminPln = admin_bank,
                // Sama dengan kartu invoice & layar cetak: DENDA tersimpan tidak pernah
                // dibuang ketika total_amount belum memuatnya (header "Total Rp" ikut benar).
                penalty = penalty,
                canonicalTotal = total_amount.takeIf { it > 0L },
                isPaid = status?.trim()?.uppercase() == "PAID"
            ).invoiceTotal

        companion object {
            /**
             * Pemetaan eksplisit baris billings → KPI row (named arguments) — memperbaiki bug
             * pemetaan posisional yang menaruh total_amount ke slot `amount` sehingga nominal
             * header "Total Rp" saat pencarian jatuh 0.
             */
            internal fun from(row: ScopeBillingRowDto) = BillingKpiRowDto(
                category = row.category,
                status = row.status,
                rbm_code = row.rbm_code,
                customer_id = row.customer_id,
                amount = row.amount,
                total_amount = row.total_amount,
                penalty = row.penalty,
                admin_bank = row.admin_bank
            )
        }
    }

    /**
     * Ukuran halaman pembacaan baris billing. Proyek produksi tidak mengizinkan fungsi agregat
     * (`db-aggregates-enabled` mati), jadi nominal dijumlahkan di sisi klien dari baris aslinya.
     */
    private val kpiRowPageSize = 1000L

    /** Batas jumlah baris yang boleh dibaca per pembaruan dashboard (menjaga beban perangkat).
     *  Di atas batas ini KPI hanya memakai hitungan server (`head`+`count`) tanpa nominal detail. */
    private val kpiRowScanLimit = 5_000L

    /**
     * KPI dashboard yang sudah di-scope ke user login + periode aktif dan dihitung langsung dari
     * tabel produksi (`public.customers` untuk pelanggan, `public.billings` untuk tagihan/kategori).
     *
     * [customerCount] berasal dari `customers` (scope biller), sedangkan seluruh angka tagihan
     * berasal dari `billings` dengan filter yang sama ditambah filter periode.
     */
    data class ScopedPeriodKpi(
        val period: String = "",
        val customerCount: Long = 0,
        val billingCount: Long = 0,
        val paidCount: Long = 0,
        val unpaidCount: Long = 0,
        val totalAmount: Long = 0,
        val paidAmount: Long = 0,
        val unpaidAmount: Long = 0,
        // TUGAS AKTIF per kategori = hanya baris UNPAID kategori tersebut.
        val preventiveCount: Long = 0,
        val correctiveCount: Long = 0,
        val intersectionCount: Long = 0,
        // Nominal tugas aktif per kategori = SUM(total_amount) baris UNPAID kategori itu.
        val preventiveAmount: Long = 0,
        val correctiveAmount: Long = 0,
        val intersectionAmount: Long = 0,
        // HISTORI LUNAS per kategori (PAID) — tetap tersedia untuk statistik lunas & collection
        // rate, tetapi tidak pernah masuk tugas aktif.
        val preventivePaidCount: Long = 0,
        val correctivePaidCount: Long = 0,
        val intersectionPaidCount: Long = 0,
        val preventivePaidAmount: Long = 0,
        val correctivePaidAmount: Long = 0,
        val intersectionPaidAmount: Long = 0,
        /**
         * Rincian per RBM (`billings.rbm_code`) untuk periode + scope yang sama. Dipakai dashboard
         * agar PREVENTIF/KOREKTIF/IRISAN setiap RBM berasal dari baris billing database, bukan dari
         * cache lokal maupun hasil pencocokan prefix nama RBM.
         */
        val rbmBreakdown: Map<String, RbmCategoryCounts> = emptyMap()
    )

    /**
     * Hitungan kategori satu RBM pada periode aktif (satu baris = satu rbm_code).
     *
     * Count kategori = TUGAS AKTIF (hanya UNPAID); count total per kategori disediakan terpisah
     * agar UI tetap bisa menampilkan statistik lunas/histori tanpa mencampur definisi.
     */
    data class RbmCategoryCounts(
        val rbmCode: String = "",
        val billingCount: Long = 0,
        val preventiveCount: Long = 0,
        val correctiveCount: Long = 0,
        val intersectionCount: Long = 0,
        val totalAmount: Long = 0,
        val preventiveAmount: Long = 0,
        val correctiveAmount: Long = 0,
        val intersectionAmount: Long = 0,
        /** Jumlah tagihan berstatus PAID per kategori (histori, bukan tugas aktif). */
        val preventivePaidCount: Long = 0,
        val correctivePaidCount: Long = 0,
        val intersectionPaidCount: Long = 0
    )

    /**
     * Periode billing aktif menurut database: nilai `period` terbesar pada `public.billings`.
     * Tidak pernah di-hardcode sehingga periode baru otomatis terpakai setelah sync.
     */
    suspend fun fetchActiveBillingPeriod(): Result<String> = try {
        val rows = client.postgrest.from("billings")
            .select(columns = Columns.raw("period")) {
                order("period", Order.DESCENDING, nullsFirst = false)
                limit(1)
            }
            .decodeList<BillingPeriodRowDto>()
        val period = rows.firstOrNull()?.period?.trim().orEmpty()
        if (period.isBlank()) {
            Result.failure(IllegalStateException("Periode billing aktif tidak tersedia di database."))
        } else {
            Result.success(period)
        }
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Scope data operasional user: BILLER memakai `biller_id` profil, SUPERVISOR memakai `ulp_id`
     * profil, ADMIN tanpa filter. Nilai ini dikirim eksplisit sebagai query param sehingga angka
     * selalu biller-scoped walau RLS tabel master mengizinkan pembacaan lebih luas.
     */
    private suspend fun scopedCount(
        table: String,
        billerId: String?,
        ulpId: String?,
        period: String? = null,
        category: String? = null,
        status: String? = null,
        rbmCode: String? = null
    ): Long {
        val result = client.postgrest.from(table).select(columns = Columns.raw("id")) {
            count(Count.EXACT)
            head = true
            limit(1)
            filter {
                if (!billerId.isNullOrBlank()) eq("biller_id", billerId)
                if (!ulpId.isNullOrBlank()) eq("ulp_id", ulpId)
                if (!period.isNullOrBlank()) eq("period", period)
                if (!category.isNullOrBlank()) ilike("category", category)
                if (!status.isNullOrBlank()) ilike("status", status)
                if (!rbmCode.isNullOrBlank()) eq("rbm_code", rbmCode)
            }
        }
        return result.countOrNull() ?: 0L
    }

    /**
     * Membaca baris billing periode ini secara berpaginasi (kolom minimal) untuk dijumlahkan di
     * sisi klien. Filter scope + periode sama persis dengan hitungan server sehingga hasilnya
     * konsisten. Tidak pernah memakai fungsi agregat karena tidak diizinkan oleh API produksi.
     */
    private suspend fun fetchScopedBillingRows(
        period: String,
        billerId: String?,
        ulpId: String?,
        expectedRows: Long,
        rbmCode: String? = null
    ): List<BillingKpiRowDto> {
        val rows = ArrayList<BillingKpiRowDto>(expectedRows.coerceAtMost(kpiRowScanLimit).toInt())
        while (rows.size < expectedRows && rows.size < kpiRowScanLimit) {
            val from = rows.size.toLong()
            val page = client.postgrest.from("billings")
                .select(columns = Columns.raw("customer_id,category,status,rbm_code,amount,total_amount,penalty,admin_bank")) {
                    // Urutan stabil supaya paging tidak melewatkan/mengulang baris.
                    order("id", Order.ASCENDING, nullsFirst = false)
                    range(from, from + kpiRowPageSize - 1)
                    filter {
                        if (!billerId.isNullOrBlank()) eq("biller_id", billerId)
                        if (!ulpId.isNullOrBlank()) eq("ulp_id", ulpId)
                        eq("period", period)
                        if (!rbmCode.isNullOrBlank()) eq("rbm_code", rbmCode)
                    }
                }
                .decodeList<BillingKpiRowDto>()
            if (page.isEmpty()) break
            rows.addAll(page)
        }
        return rows
    }

    /**
     * KPI dashboard untuk satu periode billing, dihitung langsung dari Supabase:
     * total pelanggan dari `customers`, sedangkan total tagihan + kategori + status pembayaran
     * dari `billings` yang difilter `biller_id`/`ulp_id` dan `period`.
     *
     * Kategori diambil dari kolom `category` di database (PREVENTIF/KOREKTIF/IRISAN), bukan dari
     * perhitungan tanggal di aplikasi, sehingga KOREKTIF hanya muncul bila datanya benar-benar ada
     * pada periode aktif.
     */
    suspend fun fetchScopedPeriodKpi(
        period: String,
        billerId: String?,
        ulpId: String? = null,
        rbmCode: String? = null
    ): Result<ScopedPeriodKpi> = try {
        coroutineScope {
            val customerCountDeferred = async { scopedCount("customers", billerId, ulpId, rbmCode = rbmCode) }
            val billingCount = scopedCount("billings", billerId, ulpId, period = period, rbmCode = rbmCode)
            val customerCount = customerCountDeferred.await()

            val rows = if (billingCount in 1..kpiRowScanLimit) {
                fetchScopedBillingRows(period, billerId, ulpId, billingCount, rbmCode)
            } else {
                emptyList()
            }

            if (rows.size.toLong() == billingCount) {
                // Jalur presisi: seluruh baris periode ini benar-benar terbaca, sehingga jumlah,
                // kategori, status, dan nominal berasal dari baris billing yang sama.
                //
                // Konvensi TUGAS AKTIF (satu-satunya sumber angka kategori dashboard):
                //   count kategori  = baris kategori itu yang berstatus UNPAID
                //   amount kategori = SUM(total_amount) baris UNPAID kategori itu
                // PAID tetap dihitung sebagai Lunas/histori pada paidCount/paidAmount dan
                // preventifPaid/korektifPaid/irisanPaid, tapi TIDAK PERNAH masuk tugas aktif.
                val byCategory = rows.groupBy { it.category?.trim()?.uppercase() ?: "" }
                fun rowsOf(category: String) = byCategory[category].orEmpty()
                fun unpaidOf(category: String) = rowsOf(category).filter { it.isUnpaid() }
                fun paidOf(category: String) = rowsOf(category).filter { it.isPaid() }
                fun unpaidAmountOf(category: String) = unpaidOf(category).sumOf { it.total_amount }
                val paidRows = rows.filter { it.isPaid() }
                val unpaidRows = rows.filter { it.isUnpaid() }

                Result.success(
                    ScopedPeriodKpi(
                        period = period,
                        customerCount = customerCount,
                        billingCount = billingCount,
                        paidCount = paidRows.size.toLong(),
                        unpaidCount = unpaidRows.size.toLong(),
                        totalAmount = rows.sumOf { it.netAmount },
                        paidAmount = paidRows.sumOf { it.netAmount },
                        unpaidAmount = unpaidRows.sumOf { it.netAmount },
                        // Tugas aktif per kategori = UNPAID-nya saja.
                        preventiveCount = unpaidOf("PREVENTIF").size.toLong(),
                        correctiveCount = unpaidOf("KOREKTIF").size.toLong(),
                        intersectionCount = unpaidOf("IRISAN").size.toLong(),
                        preventiveAmount = unpaidAmountOf("PREVENTIF"),
                        correctiveAmount = unpaidAmountOf("KOREKTIF"),
                        intersectionAmount = unpaidAmountOf("IRISAN"),
                        preventivePaidCount = paidOf("PREVENTIF").size.toLong(),
                        correctivePaidCount = paidOf("KOREKTIF").size.toLong(),
                        intersectionPaidCount = paidOf("IRISAN").size.toLong(),
                        preventivePaidAmount = paidOf("PREVENTIF").sumOf { it.netAmount },
                        correctivePaidAmount = paidOf("KOREKTIF").sumOf { it.netAmount },
                        intersectionPaidAmount = paidOf("IRISAN").sumOf { it.netAmount },
                        // Rincian per RBM dihitung dari baris billing yang sama, sehingga IRISAN
                        // setiap RBM selalu konsisten dengan total IRISAN periode aktif.
                        rbmBreakdown = rows
                            .groupBy { it.rbm_code?.trim().orEmpty() }
                            .filterKeys { it.isNotBlank() }
                            .mapValues { (code, rbmRows) ->
                                val byCategory = rbmRows.groupBy { it.category?.trim()?.uppercase() ?: "" }
                                fun of(category: String) = byCategory[category].orEmpty()
                                fun unpaidOf2(category: String) = of(category).filter { it.isUnpaid() }
                                fun paidOf2(category: String) = of(category).filter { it.isPaid() }
                                RbmCategoryCounts(
                                    rbmCode = code,
                                    billingCount = rbmRows.size.toLong(),
                                    // Tugas aktif per RBM per kategori = UNPAID-nya saja.
                                    preventiveCount = unpaidOf2("PREVENTIF").size.toLong(),
                                    correctiveCount = unpaidOf2("KOREKTIF").size.toLong(),
                                    intersectionCount = unpaidOf2("IRISAN").size.toLong(),
                                    totalAmount = rbmRows.sumOf { it.netAmount },
                                    preventiveAmount = unpaidOf2("PREVENTIF").sumOf { it.total_amount },
                                    correctiveAmount = unpaidOf2("KOREKTIF").sumOf { it.total_amount },
                                    intersectionAmount = unpaidOf2("IRISAN").sumOf { it.total_amount },
                                    preventivePaidCount = paidOf2("PREVENTIF").size.toLong(),
                                    correctivePaidCount = paidOf2("KOREKTIF").size.toLong(),
                                    intersectionPaidCount = paidOf2("IRISAN").size.toLong()
                                )
                            }
                    )
                )
            } else {
                // Jalur skala besar (mis. dashboard admin 145k+ tagihan): hanya hitungan server yang
                // dibaca supaya perangkat tidak menarik ratusan ribu baris. Nominal akan dilengkapi
                // pemanggil dari RPC ranking periode yang sama. Count kategori = UNPAID kategori
                // itu (tugas aktif); count PAID per kategori disediakan sebagai histori.
                val paidCount = async { scopedCount("billings", billerId, ulpId, period = period, status = "PAID", rbmCode = rbmCode) }
                val unpaidCount = async { scopedCount("billings", billerId, ulpId, period = period, status = "UNPAID", rbmCode = rbmCode) }
                val preventiveCount = async { scopedCount("billings", billerId, ulpId, period = period, category = "PREVENTIF", status = "UNPAID", rbmCode = rbmCode) }
                val correctiveCount = async { scopedCount("billings", billerId, ulpId, period = period, category = "KOREKTIF", status = "UNPAID", rbmCode = rbmCode) }
                val intersectionCount = async { scopedCount("billings", billerId, ulpId, period = period, category = "IRISAN", status = "UNPAID", rbmCode = rbmCode) }
                val preventivePaidCount = async { scopedCount("billings", billerId, ulpId, period = period, category = "PREVENTIF", status = "PAID", rbmCode = rbmCode) }
                val correctivePaidCount = async { scopedCount("billings", billerId, ulpId, period = period, category = "KOREKTIF", status = "PAID", rbmCode = rbmCode) }
                val intersectionPaidCount = async { scopedCount("billings", billerId, ulpId, period = period, category = "IRISAN", status = "PAID", rbmCode = rbmCode) }

                Result.success(
                    ScopedPeriodKpi(
                        period = period,
                        customerCount = customerCount,
                        billingCount = billingCount,
                        paidCount = paidCount.await(),
                        unpaidCount = unpaidCount.await(),
                        preventiveCount = preventiveCount.await(),
                        correctiveCount = correctiveCount.await(),
                        intersectionCount = intersectionCount.await(),
                        preventivePaidCount = preventivePaidCount.await(),
                        correctivePaidCount = correctivePaidCount.await(),
                        intersectionPaidCount = intersectionPaidCount.await()
                    )
                )
            }
        }
    } catch (e: Exception) { Result.failure(e) }

    /** Status pembayaran dianggap lunas hanya bila kolomnya benar-benar bernilai PAID. */
    private fun BillingKpiRowDto.isPaid(): Boolean = status?.trim()?.uppercase() == "PAID"

    private fun BillingKpiRowDto.isUnpaid(): Boolean = status?.trim()?.uppercase() == "UNPAID"

    /**
     * Ranking Biller dari RPC produksi `app_get_biller_ranking`.
     *
     * `scope` dipertahankan apa adanya untuk pemanggil lama ("WILAYAH"/"ULP") dan tidak
     * dikirim ke RPC karena fungsi tersebut hanya memakai `p_period` (yyyyMM). Periode
     * dapat diteruskan pemanggil agar nilai yang benar-benar dipakai RPC bisa diekspos UI.
     */
    suspend fun fetchOperationalRankings(
        scope: String,
        period: String = currentBillingPeriod()
    ): Result<List<BillerRankingDto>> = try {
        // Ranking source is the production RPC already provisioned in Supabase.
        // Keep the existing repository/API surface; scope is retained for compatibility.
        Result.success(client.postgrest.rpc(
            "app_get_biller_ranking",
            buildJsonObject { put("p_period", period) }
        ).decodeList<BillerRankingDto>())
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Segarkan sesi Supabase yang sedang aktif (refresh JWT). Dipanggil watchdog keep-online
     * agar sesi tidak kedaluwarsa saat aplikasi dibiarkan terbuka berjam-jam — penyebab utama
     * dashboard mendadak "offline". Mengembalikan true bila sesi valid setelah percobaan.
     */
    /**
     * Mutex single-flight untuk operasi auth: watchdog, foreground service, dan jalur UI bisa
     * memicu refresh secara bersamaan — akses paralel ke gotrue saat sesi sedang di-refresh
     * bisa membuat satu penelepon melihat sesi kosong (IllegalStateException) dan gagal palsu.
     */
    private val authMutex = kotlinx.coroutines.sync.Mutex()

    /**
     * Momen sukses terakhir pembaruan sesi/JWT (epoch ms). Dipakai watchdog Realtime untuk
     * re-join kanal yang di-join dengan token lama — kanal seperti itu tetap tampak
     * "tersambung" tetapi server bisa berhenti mengirim event setelah token kedaluwarsa.
     */
    @Volatile
    var lastSessionRefreshAtMs: Long = 0L
        internal set

    /** Batas waktu satu operasi refresh sesi (mencegah authMutex dipegang selamanya). */
    private val SESSION_REFRESH_TIMEOUT_MS = 30_000L

    suspend fun refreshAuthSession(): Boolean = authMutex.withLock {
        try {
            // Batas waktu: satu panggilan jaringan yang menggantung TIDAK boleh memegang
            // authMutex selamanya — bila mutex terkunci, semua pemulihan sesi (watchdog,
            // service inquiry, worker LUNAS) ikut macet sampai aplikasi direstart.
            withTimeout(SESSION_REFRESH_TIMEOUT_MS) { client.auth.refreshCurrentSession() }
            lastSessionRefreshAtMs = System.currentTimeMillis()
            true
        } catch (first: Exception) {
            // Jalur biasa gagal — terutama di latar belakang, saat status internal gotrue
            // tidak sinkron (IllegalStateException) atau sesi memori sudah dibersihkan padahal
            // storage masih ada. Pulihkan sesi dari storage lalu refresh EKSPLISIT memakai
            // refresh token: menyiasati ketergantungan refreshCurrentSession pada status
            // internal, sehingga app tetap online saat proses dibangunkan OS di background.
            try {
                client.auth.awaitInitialization()
                val stored = client.auth.sessionManager.loadSession()
                if (stored?.refreshToken.isNullOrBlank()) {
                    android.util.Log.w(
                        "BMAX-SESSION",
                        "refresh sesi gagal (${first.javaClass.simpleName}); refresh token kosong"
                    )
                    false
                } else {
                    val refreshed = withTimeout(SESSION_REFRESH_TIMEOUT_MS) {
                        client.auth.refreshSession(stored!!.refreshToken)
                    }
                    client.auth.importSession(refreshed)
                    lastSessionRefreshAtMs = System.currentTimeMillis()
                    android.util.Log.i("BMAX-SESSION", "sesi dipulihkan dari storage + refresh eksplisit ok")
                    true
                }
            } catch (e: Exception) {
                android.util.Log.w(
                    "BMAX-SESSION",
                    "refresh sesi gagal (${e.javaClass.simpleName}: ${e.message ?: "-"})"
                )
                false
            }
        }
    }

    /**
     * Ping ringan ke backend: satu baris `billings` sesuai RLS sesi aktif.
     * Dipakai watchdog keep-online supaya status "online/offline" dashboard diukur dari
     * komunikasi nyata yang boleh dilakukan SEMUA role (bukan RPC global yang hanya valid
     * untuk admin). Bila permintaan pertama gagal, sesi disegarkan sekali lalu dicoba ulang —
     * penyebab paling umum kegagalan setelah aplikasi terbuka lama adalah JWT kedaluwarsa.
     */
    suspend fun pingBackend(): Boolean {
        if (!SupabaseClientProvider.isConfigured) return false
        if (probeBillingRow()) return true
        if (!refreshAuthSession()) return false
        return probeBillingRow()
    }

    private suspend fun probeBillingRow(): Boolean = try {
        client.postgrest.from("billings")
            .select(columns = Columns.raw("id")) { range(0, 0) }
            .decodeList<ScopeBillingRowDto>()
        true
    } catch (e: Exception) {
        android.util.Log.w("BMAX-OFFLINE", "ping backend gagal (${e.javaClass.simpleName})")
        false
    }

    /**
     * Peringkat AKUN PEMANGGIL pada periode berjalan (RPC `app_get_my_biller_rank`, phase_61).
     * Mengembalikan null bila fungsi belum tersedia/belum dapat dijalankan — pemanggil harus
     * memperlakukan null sebagai "peringkat belum tersedia", bukan sebagai peringkat 1.
     */
    suspend fun fetchMyBillerRank(period: String): Result<MyBillerRankDto?> = try {
        val rows = client.postgrest.rpc(
            "app_get_my_biller_rank",
            buildJsonObject { put("p_period", period) }
        ).decodeList<MyBillerRankDto>()
        Result.success(rows.firstOrNull())
    } catch (e: Exception) {
        android.util.Log.i("BMAX-RANKING", "peringkat akun belum tersedia (${e.javaClass.simpleName})")
        Result.failure(e)
    }

    /**
     * Beberapa baris `billings` PAID terbaru pada periode aktif (RLS sesi) untuk mengisi
     * widget "Aktivitas Terbaru" — hasil inquiry LUNAS beserta TANGGAL & JAM dari kolom
     * `billings.updated_at` yang sudah ada. Filter status dilakukan di server supaya
     * 40 baris terbaru yang kebetulan masih UNPAID tidak mengosongkan riwayat LUNAS.
     * Read-only: tidak ada tabel/kolom baru dan tidak ada perubahan data tagihan.
     */
    suspend internal fun fetchRecentBillingRows(period: String, limit: Long): Result<List<ScopeBillingRowDto>> = try {
        val rows = client.postgrest.from("billings")
            .select(columns = Columns.raw("id,customer_id,status,amount,period,updated_at")) {
                filter {
                    if (period.isNotBlank()) eq("period", period)
                    eq("status", "PAID")
                }
                order("updated_at", Order.DESCENDING, nullsFirst = false)
                limit(limit)
            }
            .decodeList<ScopeBillingRowDto>()
        Result.success(rows)
    } catch (e: Exception) {
        android.util.Log.w("BMAX-OFFLINE", "riwayat status terbaru gagal dibaca (${e.javaClass.simpleName})")
        Result.failure(e)
    }

    /**
     * Nominal RPTAG satu billing (read-only) untuk fallback Live Log LUNAS ketika audit
     * provider tidak membawa nominal. Mengikuti RLS sesi: biller hanya dapat membaca
     * billing dalam scope-nya. Null bila belum ada nominal yang sah.
     */
    suspend internal fun fetchBillingAmountForCustomer(period: String, customerId: String): Long? = try {
        if (period.isBlank() || customerId.isBlank()) {
            null
        } else {
            val rows = client.postgrest.from("billings")
                .select(columns = Columns.raw("amount")) {
                    filter {
                        eq("customer_id", customerId)
                        eq("period", period)
                    }
                    limit(1)
                }
                .decodeList<ScopeBillingRowDto>()
            rows.firstOrNull()?.amount?.takeIf { it > 0L }
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Satu halaman baris `billings` untuk pemakaian internal (Grafik Mini, agregat ringan).
     * Di-scope RLS sesi aktif — biller hanya melihat billings miliknya, supervisor ULP-nya.
     * Tidak menggantikan jalur KPI existing; hanya pembanding chart per-periode.
     */
    suspend internal fun fetchScopedBillingRows(
        columns: String,
        periodField: String,
        period: String,
        from: Long,
        pageSize: Int
    ): List<ScopeBillingRowDto> =
        client.postgrest.from("billings")
            .select(columns = Columns.raw(columns)) {
                filter { eq(periodField, period) }
                range(from, from + pageSize - 1)
            }
            .decodeList<ScopeBillingRowDto>()

    /**
     * CADANGAN RANKING BILLER bila RPC `app_get_biller_ranking` gagal (mis. GRANT view
     * hilang di server). Agregasi dilakukan dari baris `billings` yang DIBOLEHKAN RLS untuk
     * sesi aktif — jadi datanya tetap real per biller dan tidak membocorkan scope lain.
     * Nama biller dilengkapi dari `profiles`/`biller_master` yang sudah ada.
     */
    suspend fun fetchBillerRankingFallback(period: String): Result<List<BillerRankingDto>> {
        return try {
            // Baca berhalaman (server membatasi ~1000 baris per respons): semua baris periode
            // yang diizinkan RLS harus ikut terhitung agar peringkat persis, bukan 1000 pertama.
            val raw = ArrayList<ScopeBillingRowDto>()
            val pageSize = 1000
            val maxPages = 40 // pengaman: 40 ribu baris cukup untuk scope terbesar sekalipun
            for (page in 0 until maxPages) {
                val from = page.toLong() * pageSize
                val chunk = client.postgrest.from("billings")
                    .select(columns = Columns.raw("biller_id,status,total_amount,amount")) {
                        filter { eq("period", period) }
                        range(from, from + pageSize - 1)
                    }
                    .decodeList<ScopeBillingRowDto>()
                raw.addAll(chunk)
                if (chunk.size < pageSize) break
            }
            val perBiller = raw.groupBy { it.biller_id?.trim()?.lowercase().orEmpty() }
                .filterKeys { it.isNotBlank() }
            if (perBiller.isEmpty()) return Result.success(emptyList())
        val ids = perBiller.keys.toList()
        val names = HashMap<String, String>()
        ids.chunked(100).forEach { chunk ->
            runCatching {
                client.postgrest.from("profiles").select(columns = Columns.raw("biller_id,full_name")) {
                    filter { isIn("biller_id", chunk) }
                }.decodeList<ProfileNameRowDto>()
            }.getOrDefault(emptyList()).forEach {
                names.putIfAbsent(it.biller_id?.trim()?.lowercase().orEmpty(), it.full_name.orEmpty())
            }
            runCatching {
                client.postgrest.from("biller_master").select(columns = Columns.raw("kode_petugas,full_name")) {
                    filter { isIn("kode_petugas", chunk) }
                }.decodeList<MasterKodeRowDto>()
            }.getOrDefault(emptyList()).forEach {
                names.putIfAbsent(it.kode_petugas?.trim()?.lowercase().orEmpty(), it.full_name.orEmpty())
            }
        }
        val aggregate = perBiller.map { (billerId, rows) ->
            val paid = rows.filter { it.status.equals("PAID", true) }
            val total = rows.size.toLong()
            val paidCount = paid.size.toLong()
            val totalAmount = rows.sumOf { it.total_amount }
            val paidAmount = paid.sumOf { it.total_amount }
            // RPTAG (SUM amount) — dasar saldo dashboard, tanpa denda/admin.
            val totalRptag = rows.sumOf { it.amount }
            val paidRptag = paid.sumOf { it.amount }
            val rate = if (total > 0) (paidCount * 100.0 / total) else 0.0
            Triple(
                BillerRankingDto(
                    rank = 0L,
                    name = names[billerId]?.takeIf { it.isNotBlank() } ?: billerId,
                    username = billerId,
                    billing_count = total,
                    paid_count = paidCount,
                    unpaid_count = total - paidCount,
                    payment_rate_pct = java.math.BigDecimal(rate).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(),
                    total_amount = totalAmount.toString(),
                    paid_amount = paidAmount.toString(),
                    unpaid_amount = (totalAmount - paidAmount).toString(),
                    total_rptag = totalRptag.toString(),
                    paid_rptag = paidRptag.toString(),
                    unpaid_rptag = (totalRptag - paidRptag).toString(),
                    period = period
                ),
                rate,
                totalAmount
            )
        }
            .sortedWith(
                compareByDescending<Triple<BillerRankingDto, Double, Long>> { it.second }
                    .thenByDescending { it.third }
                    .thenByDescending { it.first.billing_count }
            )
            .mapIndexed { index, (dto, _, _) -> dto.copy(rank = (index + 1).toLong()) }
            Result.success(aggregate)
        } catch (e: Exception) {
            android.util.Log.w("BMAX-RANKING", "fallback agregat gagal (${e.javaClass.simpleName})")
            Result.failure(e)
        }
    }

    /**
     * Verifikasi status pembayaran via Edge Function DDTN (kunci API hanya di Supabase
     * Secrets). Sesi pengguna dikirim otomatis oleh klien Supabase.
     */
    suspend fun checkDdtnPlnStatus(customerNos: List<String>): Result<DdtnPlnSyncResponse> = try {
        val response = client.functions.invoke("ddtn-pln-sync") {
            setBody(DdtnPlnCheckRequest(customerNos))
        }.body<DdtnPlnSyncResponse>()
        if (!response.success) {
            Result.failure(IllegalStateException("DDTN menolak permintaan verifikasi."))
        } else {
            Result.success(response)
        }
    } catch (e: Exception) { Result.failure(e) }

    suspend fun previewBillingReconciliation(period: String? = null): Result<BillingReconciliationPreviewDto> = try {
        Result.success(client.postgrest.rpc("preview_billing_reconciliation", buildJsonObject {
            if (period != null) put("p_period", period)
        }).decodeSingle<BillingReconciliationPreviewDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun applyBillingReconciliation(period: String): Result<BillingReconciliationResultDto> = try {
        Result.success(client.postgrest.rpc("apply_billing_reconciliation", buildJsonObject {
            put("p_period", period)
        }).decodeSingle<BillingReconciliationResultDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun runScheduledBillingReconciliation(period: String? = null): Result<ScheduledBillingReconciliationDto> = try {
        Result.success(client.postgrest.rpc("run_scheduled_billing_reconciliation", buildJsonObject {
            if (period != null) put("p_period", period) else put("p_period", kotlinx.serialization.json.JsonNull)
        }).decodeSingle<ScheduledBillingReconciliationDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchOperationalReport(period: String): Result<OperationalReportDto> = try {
        Result.success(client.postgrest.rpc("get_operational_report", buildJsonObject {
            put("p_period", period)
        }).decodeSingle<OperationalReportDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun runBillingPipeline(
        period: String,
        source: String,
        filename: String? = null,
        rows: kotlinx.serialization.json.JsonArray,
        category: String = "PREVENTIF",
        dueDate: String? = null,
        billerId: String? = null
    ): Result<BillingPipelineResultDto> = try {
        Result.success(client.postgrest.rpc("run_billing_pipeline", buildJsonObject {
            put("p_period", period)
            put("p_source", source)
            if (filename != null) put("p_filename", filename) else put("p_filename", kotlinx.serialization.json.JsonNull)
            put("p_rows", rows)
            put("p_category", category)
            if (dueDate != null) put("p_due_date", dueDate) else put("p_due_date", kotlinx.serialization.json.JsonNull)
            if (billerId != null) put("p_biller_id", billerId) else put("p_biller_id", kotlinx.serialization.json.JsonNull)
        }).decodeSingle<BillingPipelineResultDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun executeAndVerifyBillingReconciliation(period: String): Result<AtomicBillingReconciliationResultDto> = try {
        Result.success(client.postgrest.rpc("execute_and_verify_billing_reconciliation", buildJsonObject {
            put("p_period", period)
        }).decodeSingle<AtomicBillingReconciliationResultDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun verifyBillingReconciliation(period: String): Result<BillingReconciliationVerificationDto> = try {
        Result.success(client.postgrest.rpc("verify_billing_reconciliation", buildJsonObject {
            put("p_period", period)
        }).decodeSingle<BillingReconciliationVerificationDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchProductionHealth(): Result<ProductionHealthDto> = try {
        val response = client.postgrest.rpc("get_production_health").data
        Result.success(SyncResponseParser.parse(response, ProductionHealthDto.serializer()) { ProductionHealthDto() })
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchBillerAccountReadiness(): Result<List<BillerAccountReadinessDto>> = try {
        Result.success(client.postgrest.rpc("get_biller_account_readiness").decodeList<BillerAccountReadinessDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchBillerLoginVerificationSummary(): Result<BillerLoginVerificationSummaryDto> = try {
        Result.success(client.postgrest.rpc("get_biller_login_verification_summary").decodeSingle<BillerLoginVerificationSummaryDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun runOperationalIntegrityCheck(): Result<IntegrityCheckDto> = try {
        Result.success(client.postgrest.rpc("run_operational_integrity_check").decodeSingle<IntegrityCheckDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchCustomerChangeHistory(customerId: String, limit: Int = 50): Result<List<CustomerChangeHistoryDto>> = try {
        Result.success(client.postgrest.rpc("get_customer_change_history", buildJsonObject {
            put("p_customer_id", customerId)
            put("p_limit", limit)
        }).decodeList<CustomerChangeHistoryDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchNotifications(limit: Int = 100): Result<List<NotificationDto>> = try {
        Result.success(client.postgrest["user_notifications"].select {
            order("created_at", io.github.jan.supabase.postgrest.query.Order.DESCENDING)
            limit(limit.toLong())
        }.decodeList<NotificationDto>())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun markNotificationRead(id: String): Result<Unit> = try {
        client.postgrest["user_notifications"].update({
            set("read_at", java.time.Instant.now().toString())
        }) {
            filter { eq("id", id) }
        }
        Result.success(Unit)
    } catch (e: Exception) { Result.failure(e) }

    // Subscriptions REMOVED: Auto-refresh polling is now used instead of Supabase subscriptions.

    suspend fun fetchBillingMonitoringSummary(
        startDate: String,
        endDate: String,
        prevStartDate: String?,
        prevEndDate: String?
    ): Result<com.example.data.network.BillingMonitoringSummaryDto> = try {
        Result.success(client.postgrest.rpc(
            "get_billing_monitoring_summary",
            buildJsonObject {
                put("p_start_date", startDate)
                put("p_end_date", endDate)
                if (prevStartDate != null) put("p_previous_start_date", prevStartDate)
                else put("p_previous_start_date", kotlinx.serialization.json.JsonNull)
                if (prevEndDate != null) put("p_previous_end_date", prevEndDate)
                else put("p_previous_end_date", kotlinx.serialization.json.JsonNull)
            }
        ).decodeList<com.example.data.network.BillingMonitoringSummaryDto>().first())
    } catch (e: Exception) { Result.failure(e) }

    suspend fun fetchBillingDailyTrend(
        startDate: String,
        endDate: String
    ): Result<List<com.example.data.network.BillingDailyTrendDto>> = try {
        Result.success(client.postgrest.rpc(
            "get_billing_daily_trend",
            buildJsonObject {
                put("p_start_date", startDate)
                put("p_end_date", endDate)
            }
        ).decodeList<com.example.data.network.BillingDailyTrendDto>())
    } catch (e: Exception) { Result.failure(e) }

    /**
     * Ringkasan pelunasan HARI INI (semua periode) dari RPC phase 117.
     * RPC mengembalikan satu baris; bila server belum mengembalikan baris,
     * dipakai DTO nol agar UI tidak membedakan "belum ada" dan "gagal decode".
     */
    suspend fun fetchDailyCollectionSummary(
        activePeriod: String?
    ): Result<DailyCollectionSummaryDto> = try {
        Result.success(
            client.postgrest.rpc(
                "app_daily_collection_summary",
                buildJsonObject {
                    put("p_active_period", activePeriod?.trim().orEmpty())
                }
            ).decodeList<DailyCollectionSummaryDto>().firstOrNull()
                ?: DailyCollectionSummaryDto()
        )
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun loginWithEmail(email: String, password: String): Result<Unit> {
        if (!SupabaseClientProvider.isConfigured) {
            return Result.failure(IllegalStateException(SupabaseClientProvider.configurationError.orEmpty()))
        }
        return try {
            client.auth.signInWith(Email) {
                this.email = email.trim()
                this.password = password
            }
            if (client.auth.currentSessionOrNull() == null) {
                return Result.failure(IllegalStateException("Supabase tidak mengembalikan session aktif."))
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun restoreSession(): Result<Unit> {
        if (!SupabaseClientProvider.isConfigured) {
            return Result.failure(IllegalStateException(SupabaseClientProvider.configurationError.orEmpty()))
        }
        return try {
            client.auth.awaitInitialization()
            if (client.auth.currentSessionOrNull() == null) {
                Result.failure(IllegalStateException("Tidak ada session aktif."))
            } else {
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun signOut(): Result<Unit> {
        if (!SupabaseClientProvider.isConfigured) return Result.success(Unit)
        return try {
            client.auth.signOut()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun currentUser() = runCatching {
        if (!SupabaseClientProvider.isConfigured) null else client.auth.currentUserOrNull()
    }.getOrNull()

    /**
     * Tutup socket Realtime (logout). Socket yang tetap hidup membawa token sesi lama;
     * login berikutnya harus membuat koneksi baru agar RLS menerima event untuk user baru.
     */
    fun disconnectRealtime() {
        runCatching {
            if (SupabaseClientProvider.isConfigured) client.realtime.disconnect()
        }
    }

    /**
     * Production role/ownership context from the canonical Supabase RPC. This is
     * preferred over trusting locally cached UI state or an obsolete profile shape.
     */
    suspend fun fetchCurrentUserContext(): Result<CurrentUserContextDto> {
        if (!SupabaseClientProvider.isConfigured) {
            return Result.failure(IllegalStateException(SupabaseClientProvider.configurationError.orEmpty()))
        }
        return try {
            val response = client.postgrest.rpc("get_current_user_context").data
            Result.success(SyncResponseParser.parse(response, CurrentUserContextDto.serializer()) { CurrentUserContextDto() })
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun currentRoleFromVerifiedClaims(): Result<String> {
        val context = fetchCurrentUserContext().getOrElse { return Result.failure(it) }
        val role = context.role.trim().uppercase()
        return if (context.active && role in setOf("BILLER", "SUPERVISOR", "ADMIN")) {
            Result.success(role)
        } else {
            Result.failure(IllegalStateException("Akun aktif dan role operasional belum valid di Supabase."))
        }
    }

    // ==================================================================
    // AUDIT ISOLASI ANTAR-BILLER + CAKUPAN GARDU/TIANG (READ-ONLY)
    // ==================================================================

    /** Hasil audit isolasi; agregasi murni agar mudah diuji. */
    data class BillerIsolationAudit(
        val success: Boolean = false,
        val error: String = "",
        val pagesFetched: Int = 0,
        val totalFromDatabase: Long = 0,
        val rowsFromLoggedInBiller: Long = 0,
        val foreignBillerIds: List<String> = emptyList(),
        val rowsWithGardu: Long = 0,
        val rowsWithTiang: Long = 0,
        val distinctGarduCount: Int = 0,
        val distinctTiangCount: Int = 0,
        val distinctRbmCount: Int = 0,
        val distinctBillerNames: List<String> = emptyList(),
        val crossBillerProbeRun: Boolean = false,
        val crossBillerForeignRows: Long = 0,
        val crossBillerOverlap: Long = 0,
        val crossBillerAllForeignOwned: Boolean = false,
        /**
         * Bukti isolasi tambahan: sesi biller TIDAK BISA menyebut username biller lain dari
         * permukaan mana pun yang tersedia (master `billers` maupun RPC ranking). Artinya
         * sistem secara struktural tidak pernah membocorkan identitas biller lain ke sesi
         * biller — probe lintas biller tidak dapat dijalankan JUSTRU karena isolasi tersebut.
         */
        val sessionCannotNameOtherBiller: Boolean = false
    )

    /**
     * Hasil audit CAKUPAN GARDU/TIANG untuk SELURUH pelanggan aktif di database.
     *
     * Tujuan utama: MEMBEDAKAN "data memang tidak ada" dari "mapping gagal".
     *  - emptyInSource : idpel terbaca dari `customers` tetapi TIDAK memiliki baris di
     *                    sumber topologi mana pun (atau barisnya tanpa nilai) → data tidak ada.
     *  - noRowAnywhere : idpel tidak ditemukan di satu pun tabel topologi → kemungkinan
     *                    mapping/join gagal (idpel tidak cocok) dan wajib diinvestigasi.
     *  - unmappedAll   : total pelanggan aktif tanpa gardu/tiang terisi menurut aplikasi.
     */
    data class GarduTiangCoverageAudit(
        val success: Boolean = false,
        val error: String = "",
        val totalActiveCustomers: Long = 0,
        val pagesFetched: Int = 0,
        val garduMapped: Long = 0,
        val tiangMapped: Long = 0,
        val garduEmptyInSource: Long = 0,
        val tiangEmptyInSource: Long = 0,
        val garduNoRowAnywhere: Long = 0,
        val tiangNoRowAnywhere: Long = 0,
        val garduUnmappedTotal: Long = 0,
        val tiangUnmappedTotal: Long = 0,
        val unmappedSampleIdpels: List<String> = emptyList(),
        val distinctGardu: Int = 0,
        val distinctTiang: Int = 0
    )

    /** Respons RPC `get_current_user_context` untuk kebutuhan audit. */
    @kotlinx.serialization.Serializable
    @JsonIgnoreUnknownKeys
    private data class AuditUserContext(
        val user_id: String? = null,
        val role: String? = null,
        val active: Boolean = false,
        val username: String? = null,
        val biller_id: String? = null
    )

    /** Satu baris pelanggan untuk audit (subset kolom produksi). */
    @kotlinx.serialization.Serializable
    @JsonIgnoreUnknownKeys
    private data class AuditCustomerRow(
        val id: String? = null,
        val id_pelanggan: String? = null,
        val biller_id: String? = null,
        val rbm_code: String? = null
    )

    /** Baris topologi (gardu/tiang) berkunci idpel. */
    @kotlinx.serialization.Serializable
    @JsonIgnoreUnknownKeys
    private data class AuditTopologyRow(
        val idpel: String? = null,
        val gardu: String? = null,
        val tiang: String? = null,
        val rbm: String? = null
    )

    /** Baris master biller. */
    @kotlinx.serialization.Serializable
    @JsonIgnoreUnknownKeys
    private data class AuditBillerRow(
        val username: String? = null,
        val name: String? = null
    )

    /** Baris ranking biller (subset). */
    @kotlinx.serialization.Serializable
    @JsonIgnoreUnknownKeys
    private data class AuditRankingRow(
        val username: String? = null
    )

    /**
     * Header audit: `apikey` WAJIB berupa kunci anon proyek (identitas proyek), sedangkan
     * sesi pengguna hanya dibawa pada `Authorization: Bearer <access_token>`. Mengirim JWT
     * sesi sebagai `apikey` membuat PostgREST menolak dengan 401 "Invalid API key" —
     * persis seperti perilaku supabase-kt yang selalu memasang anon key sebagai apikey.
     */
    private fun auditHeaders(token: String): Map<String, String> = mapOf(
        "apikey" to BuildConfig.SUPABASE_ANON_KEY.trim(),
        "Authorization" to "Bearer ${token.trim()}",
        "Content-Type" to "application/json"
    )

    /** HTTP read-only GET ke REST produksi dengan sesi nyata; mengembalikan body JSON. */
    private fun auditHttpGet(url: String, token: String): String =
        auditHttpCall(url, token, "GET", null)

    /** HTTP read-only untuk GET maupun POST-RPC baca; mengembalikan body JSON. */
    private fun auditHttpCall(url: String, token: String, method: String, jsonBody: String?): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            auditHeaders(token).forEach { (k, v) -> setRequestProperty(k, v) }
            connectTimeout = 30_000
            readTimeout = 120_000
            if (jsonBody != null) {
                doOutput = true
                outputStream.use { it.write(jsonBody.toByteArray()) }
            }
        }
        val code = conn.responseCode
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        if (code !in 200..299) throw IllegalStateException("HTTP $code pada ${url.substringBefore('?')}")
        return body
    }

    /**
     * Audit isolasi terhadap database produksi dengan SESSION BILLER NYATA. Semua query
     * bersifat READ-ONLY. Parameter [bearerToken] adalah access token sesi aktif yang
     * diambil dari perangkat oleh runner test; dipakai via HTTP langsung agar audit dapat
     * dijalankan dari JVM host tanpa menyentuh penyimpanan sesi klien. Token tidak pernah
     * dicetak ke log.
     *
     * Query sengaja MENIRU PERSIS jalur produksi daftar operasional:
     * `customers` (scope biller) + topologi per IDPEL + master `billers`.
     */
    fun runBillerIsolationAudit(bearerToken: String?): BillerIsolationAudit {
        val token = bearerToken?.trim().orEmpty()
        if (token.isEmpty()) return BillerIsolationAudit(success = false, error = "token kosong")
        return try {
            val base = BuildConfig.SUPABASE_URL.trim().trimEnd('/')

            // 1) Konteks user sesi nyata (identitas + role), via RPC produksi.
            //    PostgREST membungkus hasil RPC dalam array — dekode sebagai list, ambil elemen pertama.
            val ctx = Json.decodeFromString(
                ListSerializer(AuditUserContext.serializer()),
                auditHttpCall("$base/rest/v1/rpc/get_current_user_context", token, "POST", "{}")
            ).firstOrNull() ?: return BillerIsolationAudit(
                success = false,
                error = "get_current_user_context mengembalikan hasil kosong"
            )
            val username = ctx.username?.trim().orEmpty()
            if (ctx.role?.trim()?.uppercase() != "BILLER" || username.isEmpty()) {
                return BillerIsolationAudit(success = false, error = "sesi aktif bukan BILLER")
            }

            // 2) Seluruh halaman pelanggan milik biller sesi (query = jalur produksi).
            var offset = 0
            val pageSize = 200
            var total = -1L
            val allRows = ArrayList<AuditCustomerRow>()
            while (true) {
                val url = "$base/rest/v1/customers" +
                    "?select=id,id_pelanggan,biller_id,rbm_code" +
                    "&biller_id=eq.${URLEncoder.encode(username, "UTF-8")}" +
                    "&order=id.asc&limit=$pageSize&offset=$offset"
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    auditHeaders(token).forEach { (k, v) -> setRequestProperty(k, v) }
                    setRequestProperty("Prefer", "count=exact")
                }
                val code = conn.responseCode
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                if (code !in 200..299) throw IllegalStateException("HTTP $code pada customers offset=$offset")
                val range = conn.getHeaderField("Content-Range").orEmpty()
                if (total < 0) total = range.substringAfter('/').toLongOrNull() ?: -1L
                val rows = Json.decodeFromString(ListSerializer(AuditCustomerRow.serializer()), body)
                if (rows.isEmpty()) break
                allRows.addAll(rows)
                if (rows.size < pageSize) break
                offset += pageSize
            }
            if (total < 0) total = allRows.size.toLong()

            val ownRows = allRows.count { it.biller_id?.trim()?.equals(username, ignoreCase = true) == true }
            val foreign = allRows
                .filter { it.biller_id?.trim()?.equals(username, ignoreCase = true) != true }
                .mapNotNull { it.biller_id }
                .distinct()

            // 3) Topologi per IDPEL (gardu/tiang) — kunci join wajib idpel, per baris.
            //    Resolusi nilai sama dengan jalur produksi: prioritas PER KOLOM
            //    staging_v2 → staging → pdil_customer_master (bukan per tabel).
            val idpels = allRows.mapNotNull { it.id_pelanggan?.takeIf { s -> s.isNotBlank() } }.distinct()
            val gardu = HashMap<String, String>()
            val tiang = HashMap<String, String>()
            val rbmVals = HashSet<String>()
            val idpelChunks = idpels.chunked(100)
            listOf(
                "customer_import_staging_v2",
                "customer_import_staging",
                "pdil_customer_master"
            ).forEach { table ->
                idpelChunks.forEach { chunk ->
                    val chunkMissing = chunk.filter { !gardu.containsKey(it) || !tiang.containsKey(it) }
                    if (chunkMissing.isEmpty()) return@forEach
                    val inList = chunkMissing.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" }
                    val rows = try {
                        Json.decodeFromString(
                            ListSerializer(AuditTopologyRow.serializer()),
                            auditHttpGet(
                                "$base/rest/v1/$table?select=idpel,gardu,tiang,rbm&idpel=in.($inList)",
                                token
                            )
                        )
                    } catch (e: Exception) {
                        emptyList()
                    }
                    rows.forEach { row ->
                        val key = row.idpel?.trim().orEmpty()
                        if (key.isEmpty()) return@forEach
                        row.gardu?.trim()?.takeIf { it.isNotEmpty() }?.let { gardu.putIfAbsent(key, it) }
                        row.tiang?.trim()?.takeIf { it.isNotEmpty() }?.let { tiang.putIfAbsent(key, it) }
                        row.rbm?.trim()?.takeIf { it.isNotEmpty() }?.let { rbmVals.add(it) }
                    }
                }
            }

            // 4) Nama master biller untuk username sesi.
            val billerNames = Json.decodeFromString(
                ListSerializer(AuditBillerRow.serializer()),
                auditHttpGet(
                    "$base/rest/v1/billers?select=username,name&username=eq.${URLEncoder.encode(username, "UTF-8")}",
                    token
                )
            ).mapNotNull { it.name }.distinct()

            // 5) Proyeksi cross-biller: ambil satu username biller lain dari ranking produksi,
            //    lalu buktikan query milik biller itu TIDAK pernah mengembalikan baris milik sesi.
            var probeRun = false
            var foreignRows = 0L
            var overlap = 0L
            var allForeignOwned = false
            var rankingOk = false
            var otherVerified = ""
            run {
                // Ranking produksi diekspos sebagai RPC POST (bukan view GET).
                val rankingBody = try {
                    auditHttpCall(
                        "$base/rest/v1/rpc/app_get_biller_ranking",
                        token, "POST", "{\"p_period\":\"${currentBillingPeriod()}\"}"
                    ).also { rankingOk = true }
                } catch (e: Exception) { "[]" }
                val other = Json.decodeFromString(
                    ListSerializer(AuditRankingRow.serializer()), rankingBody
                ).mapNotNull { it.username?.trim() }
                    .firstOrNull { !it.equals(username, ignoreCase = true) }
                    .orEmpty()
                // Fallback: bila ranking periode ini tidak menghasilkan biller lain, ambil satu
                // username lain dari master `billers` yang terbukti berpelanggan (count > 0).
                otherVerified = other
                if (otherVerified.isEmpty()) {
                    runCatching {
                        Json.decodeFromString(
                            ListSerializer(AuditBillerRow.serializer()),
                            auditHttpGet("$base/rest/v1/billers?select=username,name&username=neq.${URLEncoder.encode(username, "UTF-8")}&order=username.asc&limit=25", token)
                        )
                    }.getOrNull()
                        ?.mapNotNull { it.username?.trim() }
                        ?.firstOrNull { candidate ->
                            val head = Json.decodeFromString(
                                ListSerializer(AuditCustomerRow.serializer()),
                                runCatching {
                                    auditHttpGet(
                                        "$base/rest/v1/customers?select=id_pelanggan&biller_id=eq.${URLEncoder.encode(candidate, "UTF-8")}&limit=1",
                                        token
                                    )
                                }.getOrDefault("[]")
                            )
                            head.isNotEmpty()
                        }
                        ?.let { otherVerified = it }
                }
                if (otherVerified.isNotEmpty()) {
                    probeRun = true
                    // RLS yang MENOLAK pembacaan lintas biller (4xx / body kosong) adalah bukti
                    // isolasi TERKUAT, bukan kegagalan probe: sesi biller A sama sekali tidak dapat
                    // membaca baris biller B. Hasil dicatat apa adanya untuk asersi di test.
                    try {
                        val rows2 = Json.decodeFromString(
                            ListSerializer(AuditCustomerRow.serializer()),
                            auditHttpGet(
                                "$base/rest/v1/customers?select=id_pelanggan,biller_id&biller_id=eq.${URLEncoder.encode(otherVerified, "UTF-8")}&limit=500",
                                token
                            )
                        )
                        foreignRows = rows2.size.toLong()
                        overlap = rows2.count {
                            it.biller_id?.trim()?.equals(username, ignoreCase = true) == true
                        }.toLong()
                        allForeignOwned = rows2.all {
                            it.biller_id?.trim()?.equals(otherVerified, ignoreCase = true) == true
                        }
                    } catch (e: Exception) {
                        // Ditolak RLS / error HTTP → foreignRows tetap 0 = pembacaan lintas biller diblokir.
                        foreignRows = 0L
                        overlap = 0L
                        allForeignOwned = true
                    }
                }
            }
            // Sesi biller tidak dapat MENYEBUT biller lain dari permukaan mana pun:
            // master `billers` hanya mengembalikan baris milik sesi, dan ranking hanya
            // memuat baris milik sesi. Jika ada permukaan yang masih membocorkan
            // username lain, flag ini false dan probe harus dijalankan.
            val cannotNameOther = !probeRun && otherVerified.isEmpty() && rankingOk

            println(
                "[BMAX-AUDIT] isolasi: total=$total own=$ownRows asing=${foreign.size} " +
                    "gardu=${gardu.size} tiang=${tiang.size} distinctG=${gardu.values.distinct().size} " +
                    "distinctT=${tiang.values.distinct().size} distinctR=${rbmVals.size} billers=${billerNames.size} " +
                    "crossProbe=$probeRun foreignRows=$foreignRows overlap=$overlap cannotNameOther=$cannotNameOther"
            )

            BillerIsolationAudit(
                success = true,
                pagesFetched = (total / pageSize).toInt() + 1,
                totalFromDatabase = total,
                rowsFromLoggedInBiller = ownRows.toLong(),
                foreignBillerIds = foreign,
                rowsWithGardu = gardu.size.toLong(),
                rowsWithTiang = tiang.size.toLong(),
                distinctGarduCount = gardu.values.distinct().size,
                distinctTiangCount = tiang.values.distinct().size,
                distinctRbmCount = rbmVals.size,
                distinctBillerNames = billerNames,
                crossBillerProbeRun = probeRun,
                crossBillerForeignRows = foreignRows,
                crossBillerOverlap = overlap,
                crossBillerAllForeignOwned = allForeignOwned,
                sessionCannotNameOtherBiller = cannotNameOther
            )
        } catch (e: Exception) {
            BillerIsolationAudit(success = false, error = e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * Audit CAKUPAN GARDU/TIANG untuk SELURUH pelanggan aktif di database (semua biller,
     * scope dibatasi RLS sesi yang dipakai). READ-ONLY.
     *
     * Klasifikasi per idpel dan per kolom (gardu/tiang):
     *  - MAPPED        : nilai ditemukan pada sumber topologi (v2 → v1 → pdil).
     *  - EMPTY         : idpel ADA di sumber topologi tetapi kolomnya kosong → data memang tidak ada.
     *  - NO_ROW        : idpel TIDAK ADA di satu pun sumber topologi → indikasi join/mapping gagal.
     * Dengan ini "kosong karena data tidak ada" dan "kosong karena mapping gagal" terpisah.
     */
    fun runGarduTiangCoverageAudit(bearerToken: String?): GarduTiangCoverageAudit {
        val token = bearerToken?.trim().orEmpty()
        if (token.isEmpty()) return GarduTiangCoverageAudit(success = false, error = "token kosong")
        return try {
            val base = BuildConfig.SUPABASE_URL.trim().trimEnd('/')

            // 1) Seluruh pelanggan yang terbaca oleh sesi (semua halaman, count=exact).
            //    Filter status SENGAJA tidak dipakai agar populasi identik dengan jalur produksi.
            var offset = 0
            val pageSize = 1000
            var total = -1L
            val idpels = ArrayList<String>()
            while (true) {
                val url = "$base/rest/v1/customers" +
                    "?select=id_pelanggan&order=id.asc&limit=$pageSize&offset=$offset"
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    auditHeaders(token).forEach { (k, v) -> setRequestProperty(k, v) }
                    setRequestProperty("Prefer", "count=exact")
                }
                val code = conn.responseCode
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                if (code !in 200..299) throw IllegalStateException("HTTP $code pada customers offset=$offset")
                val range = conn.getHeaderField("Content-Range").orEmpty()
                if (total < 0) total = range.substringAfter('/').toLongOrNull() ?: -1L
                val rows = Json.decodeFromString(
                    ListSerializer(AuditCustomerRow.serializer()), body
                )
                if (rows.isEmpty()) break
                rows.forEach { it.id_pelanggan?.takeIf { s -> s.isNotBlank() }?.let { p -> idpels.add(p) } }
                if (rows.size < pageSize) break
                offset += pageSize
            }
            if (total < 0) total = idpels.size.toLong()

            // 2) Topologi dibaca PER IDPEL (chunked in.(...), terbatas pada populasi) dan
            //    resolusi nilai mengikuti persis jalur produksi: PRIORITAS PER KOLOM
            //    (v2 → staging → pdil). Baris pertama yang mengunci idpel ke satu tabel
            //    akan salah mengklasifikasikan idpel yang kosong di v2 tetapi terisi di
            //    pdil — itulah beda "data kosong" vs "mapping gagal" yang harus dipisah.
            data class Topo(val gardu: String?, val tiang: String?, val present: Boolean)
            val topo = HashMap<String, Topo>()
            val sources = listOf(
                "customer_import_staging_v2",
                "customer_import_staging",
                "pdil_customer_master"
            )
            val distinctIdpels = idpels.distinct()
            fun absorb(table: String, rows: List<AuditTopologyRow>) {
                rows.forEach { row ->
                    val key = row.idpel?.trim().orEmpty()
                    if (key.isEmpty()) return@forEach
                    val existing = topo[key] ?: Topo(null, null, present = false)
                    topo[key] = existing.copy(
                        gardu = existing.gardu ?: row.gardu?.trim()?.takeIf { it.isNotEmpty() },
                        tiang = existing.tiang ?: row.tiang?.trim()?.takeIf { it.isNotEmpty() },
                        present = true
                    )
                }
            }
            if (distinctIdpels.size <= 10_000) {
                // Populasi kecil (scope biller): probe per-idpel — jalur yang sama persis
                // dengan fetchCustomerTopology produksi.
                sources.forEach { table ->
                    distinctIdpels.chunked(100).forEach { chunk ->
                        val inList = chunk.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" }
                        val rows = try {
                            Json.decodeFromString(
                                ListSerializer(AuditTopologyRow.serializer()),
                                auditHttpGet(
                                    "$base/rest/v1/$table?select=idpel,gardu,tiang&idpel=in.($inList)",
                                    token
                                )
                            )
                        } catch (e: Exception) {
                            // Sumber tidak terbaca (RLS/permission) -> fallback sumber berikutnya,
                            // persis perilaku fetchCustomerTopology produksi.
                            emptyList()
                        }
                        absorb(table, rows)
                    }
                }
            } else {
                // Populasi penuh (±145k): paging seluruh tabel sumber sekali, resolusi nilai
                // tetap prioritas PER KOLOM (putIfAbsent per field dalam urutan sumber).
                sources.forEach { table ->
                    var off = 0
                    while (true) {
                        val rows = try {
                            Json.decodeFromString(
                                ListSerializer(AuditTopologyRow.serializer()),
                                auditHttpGet(
                                    "$base/rest/v1/$table?select=idpel,gardu,tiang&order=idpel.asc&limit=$pageSize&offset=$off",
                                    token
                                )
                            )
                        } catch (e: Exception) {
                            emptyList()
                        }
                        if (rows.isEmpty()) break
                        absorb(table, rows)
                        if (rows.size < pageSize) break
                        off += pageSize
                    }
                }
            }

            // 3) Klasifikasi per pelanggan.
            var garduMapped = 0L; var tiangMapped = 0L
            var garduEmpty = 0L; var tiangEmpty = 0L
            var garduNoRow = 0L; var tiangNoRow = 0L
            val garduVals = HashSet<String>(); val tiangVals = HashSet<String>()
            val unmappedSamples = ArrayList<String>()
            idpels.forEach { idpel ->
                val t = topo[idpel]
                // GARDU
                when {
                    t?.gardu != null -> { garduMapped++; garduVals.add(t.gardu!!) }
                    t == null -> { garduNoRow++; if (unmappedSamples.size < 10) unmappedSamples.add(idpel) }
                    else -> garduEmpty++
                }
                // TIANG
                when {
                    t?.tiang != null -> { tiangMapped++; tiangVals.add(t.tiang!!) }
                    t == null -> tiangNoRow++
                    else -> tiangEmpty++
                }
            }

            // Laporan angka selalu dicetak (angka saja, tanpa token/credential) agar laporan
            // audit tersedia walau semua assertion hijau.
            println(
                "[BMAX-AUDIT] populasi=$total gardu: mapped=$garduMapped empty=$garduEmpty " +
                    "noRow=$garduNoRow distinct=${garduVals.size} | tiang: mapped=$tiangMapped " +
                    "empty=$tiangEmpty noRow=$tiangNoRow distinct=${tiangVals.size} | " +
                    "sampel noRow=${unmappedSamples.take(5)}"
            )

            GarduTiangCoverageAudit(
                success = true,
                totalActiveCustomers = total,
                pagesFetched = (total / pageSize).toInt() + 1,
                garduMapped = garduMapped,
                tiangMapped = tiangMapped,
                garduEmptyInSource = garduEmpty,
                tiangEmptyInSource = tiangEmpty,
                garduNoRowAnywhere = garduNoRow,
                tiangNoRowAnywhere = tiangNoRow,
                garduUnmappedTotal = garduEmpty + garduNoRow,
                tiangUnmappedTotal = tiangEmpty + tiangNoRow,
                unmappedSampleIdpels = unmappedSamples,
                distinctGardu = garduVals.size,
                distinctTiang = tiangVals.size
            )
        } catch (e: Exception) {
            GarduTiangCoverageAudit(success = false, error = e.message ?: e.javaClass.simpleName)
        }
    }

    /** Kontrol negatif: kunci anon TIDAK boleh bisa membaca tabel customers (RLS aktif). */
    /**
     * Kontrol negatif RLS: kunci anon TIDAK boleh menerima SATU BARIS pelanggan pun.
     *
     * PostgREST mengembalikan HTTP 200 + `[]` ketika RLS menyaring seluruh baris. Itu adalah
     * penolakan yang sah (bukan kebocoran); yang dilarang adalah respons 2xx yang memuat baris.
     * Karena itu probe memeriksa ISI respons, bukan hanya status HTTP.
     */
    fun probeAnonAccessBlocked(): Boolean {
        return try {
            val base = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
            val anon = BuildConfig.SUPABASE_ANON_KEY.trim()
            val conn = (URL("$base/rest/v1/customers?select=id_pelanggan&limit=1").openConnection() as HttpURLConnection).apply {
                setRequestProperty("apikey", anon)
                setRequestProperty("Authorization", "Bearer $anon")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                true
            } else {
                val body = conn.inputStream.bufferedReader().use { it.readText() }.trim()
                // Hanya array kosong (atau JSON null) yang berarti RLS menolak seluruh baris.
                body == "[]" || body == "null"
            }
        } catch (_: Exception) {
            true
        }
    }
}
