package com.example.data.network

import com.example.BuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.functions.Functions

import io.github.jan.supabase.serializer.KotlinXSerializer
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpRequestRetry
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.seconds

/**
 * Konfigurasi JSON klien Supabase — DIPAKAI [SupabaseClientProvider] dan DIKUNCI unit test
 * (GlobalSearchRpcDecodeTest).
 *
 * `coerceInputValues = true` WAJIB: RPC pencarian global (phase_68) mengembalikan kolom MENTAH
 * dari `customers` yang bisa NULL (alamat/tarif/status/daya). Tanpa opsi itu, satu baris null
 * membuat seluruh decode gagal (JsonDecodingException pada `$[0].alamat`) sehingga pencarian
 * dilabeli "global belum aktif di server" padahal fungsi sudah terpasang — bug yang terdeteksi
 * pada perangkat uji 2026-10-11 dan dikunci unit test agar tidak kambuh.
 */
internal val supabaseSerializerJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

/**
 * Central Supabase configuration. Configuration is validated without throwing during
 * application class/screen startup, so a missing .env cannot force-close the app.
 */
@OptIn(io.github.jan.supabase.annotations.SupabaseInternal::class)
object SupabaseClientProvider {
    private val supabaseUrl: String = BuildConfig.SUPABASE_URL.trim()
    private val supabaseKey: String = BuildConfig.SUPABASE_ANON_KEY.trim()

    val isConfigured: Boolean =
        supabaseUrl.startsWith("https://") &&
            supabaseKey.isNotBlank() &&
            supabaseKey != "YOUR_SUPABASE_ANON_KEY"

    val configurationError: String? = if (isConfigured) null else
        "Konfigurasi koneksi BMAX belum lengkap. Periksa SUPABASE_URL dan SUPABASE_ANON_KEY pada .env."

    /**
     * Created only when first needed. Callers must check [isConfigured] before use.
     */
    val client: SupabaseClient by lazy {
        check(isConfigured) { configurationError ?: "Supabase belum dikonfigurasi." }
        createSupabaseClient(
            supabaseUrl = supabaseUrl,
            supabaseKey = supabaseKey
        ) {
            // Null pada kolom RPC (lihat supabaseSerializerJson) harus jatuh ke default DTO,
            // bukan menggagalkan decode seluruh halaman.
            defaultSerializer = KotlinXSerializer(supabaseSerializerJson)
            install(Postgrest)
            // Realtime is an optional accelerator. REST/RPC + Room/WorkManager remain the fallback.
            // Heartbeat lebih rapat dari default: socket mati senyap harus terdeteksi cepat,
            // bukan setelah menit-menit tanpa aktivitas.
            install(Realtime) {
                heartbeatInterval = 15.seconds
                reconnectDelay = 5.seconds
            }
            install(Auth)
            install(Functions)
            
            httpConfig {
                install(HttpTimeout) {
                    requestTimeoutMillis = 30000
                    connectTimeoutMillis = 30000
                    socketTimeoutMillis = 30000
                }
                install(HttpRequestRetry) {
                    retryOnExceptionOrServerErrors(maxRetries = 2)
                    exponentialDelay()
                }
            }
        }
    }
}

/** Backward-compatible alias for existing references. */
typealias SupabaseClient = SupabaseClientProvider
