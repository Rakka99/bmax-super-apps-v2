package com.example.ui.screens.login

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.ui.theme.bmaxTokens
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import java.io.IOException
import java.net.UnknownHostException

/**
 * Biometric quick-unlock for an already-authenticated session. Must be called
 * from a FragmentActivity context (MainActivity extends FragmentActivity).
 * No credential material is involved: biometrics only gate the restored session.
 */
fun Context.runBiometricQuickUnlock(
    onUnlocked: () -> Unit,
    onFailed: (String) -> Unit
) {
    val activity = this as? FragmentActivity
    if (activity == null) {
        onFailed("Aktivitas tidak mendukung biometrik.")
        return
    }
    val canAuth = BiometricManager.from(activity).canAuthenticate(
        BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
    )
    if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
        onFailed("Biometrik perangkat tidak tersedia atau belum terdaftar.")
        return
    }
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onUnlocked()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onFailed(errString.toString())
            }
        }
    )
    prompt.authenticate(
        BiometricPrompt.PromptInfo.Builder()
            .setTitle("Buka Cepat BMAX")
            .setSubtitle("Konfirmasi identitas untuk melanjutkan sesi")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
    )
}

/**
 * Status koneksi server Supabase untuk badge MATRIX SECURE di halaman login.
 * Badge yang semula statis kini berfungsi sebagai indikator server real-time.
 */
enum class ServerConnectionStatus { CHECKING, ONLINE, OFFLINE }

/** Label badge MATRIX SECURE sesuai status koneksi server (real-time). */
fun matrixSecureLabel(status: ServerConnectionStatus): String = when (status) {
    ServerConnectionStatus.ONLINE -> "MATRIX SECURE • SERVER READY"
    ServerConnectionStatus.OFFLINE -> "MATRIX SECURE • SERVER OFF"
    ServerConnectionStatus.CHECKING -> "MATRIX SECURE • ..."
}

/** Warna titik indikator badge sesuai status (hijau = siap, merah = mati, abu = cek). */
@Composable
fun matrixSecureDotColor(status: ServerConnectionStatus): Color = when (status) {
    ServerConnectionStatus.ONLINE -> bmaxTokens().success
    ServerConnectionStatus.OFFLINE -> bmaxTokens().danger
    ServerConnectionStatus.CHECKING -> MaterialTheme.colorScheme.onSurfaceVariant
}

/**
 * Probe kesehatan server Supabase untuk badge MATRIX SECURE. Memakai
 * HttpURLConnection platform (BUKAN Ktor client Supabase: DefaultRequest pada
 * client Supabase menimpa host request apa pun menjadi http://localhost) dengan
 * URL dari BuildConfig.SUPABASE_URL — properti supabaseUrl milik library tidak
 * berskema sehingga java.net.URL gagal (MalformedURLException). Tanpa logging:
 * hanya membaca jangkauan server (GET /auth/v1/health, timeout 4 dtk).
 */
suspend fun probeSupabaseHealth(client: io.github.jan.supabase.SupabaseClient?): Boolean {
    if (client == null) return false
    return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        var connection: java.net.HttpURLConnection? = null
        try {
            connection = (java.net.URL(com.example.BuildConfig.SUPABASE_URL.trim().trimEnd('/') + "/auth/v1/health").openConnection()
                    as java.net.HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 4_000
                requestMethod = "GET"
                setRequestProperty("apikey", client.supabaseKey)
                setRequestProperty("Authorization", "Bearer ${client.supabaseKey}")
            }
            val code = connection.responseCode
            code in 200..299
        } catch (e: Exception) {
            false
        } finally {
            connection?.disconnect()
        }
    }
}

/**
 * Penyimpanan kecil untuk fitur "Ingat saya" di halaman login: hanya username
 * biller terakhir (TIDAK PERNAH password) agar pengguna tidak mengetik ulang.
 * Pola sama dengan BiometricEnabledStore (SharedPreferences existing).
 */
/**
 * Penyimpanan kredensial untuk Login Biometrik. Password TIDAK pernah disimpan
 * plaintext: dienkripsi AES/GCM dengan kunci di Android Keystore (tidak dapat
 * diekspor). Dipakai ulang oleh alur quick-unlock di atas; dihapus otomatis
 * saat logout (lihat ProfileScreen/logout) atau saat kredensial tak lagi valid.
 */
object BiometricCredentialsStore {
    private const val PREFS = "bmax_biometric_creds"
    private const val KEY_USER = "biometric_user"
    private const val KEY_PASS = "biometric_pass_iv"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "bmax_biometric_aes"

    private fun secretKey(): javax.crypto.SecretKey {
        val ks = java.security.KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? javax.crypto.SecretKey)?.let { return it }
        val generator = javax.crypto.KeyGenerator.getInstance("AES", ANDROID_KEYSTORE)
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Simpan username + password terenkripsi. Panggil hanya saat biometrik aktif. */
    fun save(context: Context, username: String, password: String) {
        try {
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secretKey())
            val enc = cipher.doFinal(password.toByteArray(Charsets.UTF_8))
            val iv = cipher.iv
            prefs(context).edit()
                .putString(KEY_USER, username.trim())
                .putString(KEY_PASS, android.util.Base64.encodeToString(iv, android.util.Base64.NO_WRAP) +
                    ":" + android.util.Base64.encodeToString(enc, android.util.Base64.NO_WRAP))
                .apply()
        } catch (e: Exception) {
            // Keystore gagal (jarang): biometrik tidak menyimpan apa pun, fallback login normal.
            clear(context)
        }
    }

    /** Muat kredensial terenkripsi, null jika tidak ada / rusak / keystore bermasalah. */
    fun load(context: Context): Pair<String, String>? {
        return try {
            val user = prefs(context).getString(KEY_USER, null) ?: return null
            val blob = prefs(context).getString(KEY_PASS, null) ?: return null
            val parts = blob.split(":")
            if (parts.size != 2) return null
            val iv = android.util.Base64.decode(parts[0], android.util.Base64.NO_WRAP)
            val enc = android.util.Base64.decode(parts[1], android.util.Base64.NO_WRAP)
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secretKey(), javax.crypto.spec.GCMParameterSpec(128, iv))
            val pass = String(cipher.doFinal(enc), Charsets.UTF_8)
            user to pass
        } catch (e: Exception) {
            null
        }
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_USER).remove(KEY_PASS).apply()
    }
}

object RememberedUsernameStore {
    private const val PREFS = "bmax_login_prefs"
    private const val KEY_USERNAME = "remembered_username"

    fun load(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_USERNAME, "").orEmpty().trim()

    fun save(context: Context, username: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_USERNAME, username.trim()).apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_USERNAME).apply()
    }
}

/**
 * Memetakan exception teknis (Ktor/Supabase) menjadi pesan yang bisa dipahami
 * pengguna dan mengarahkan aksi berikutnya. Pesan teknis mentah seperti
 * "Request timeout has expired [url=...]" tidak lagi ditampilkan apa adanya.
 * HANYA pemetaan pesan — tidak mengubah alur auth/repository existing.
 */
fun loginErrorMessage(error: Throwable?): String {
    val cause = generateSequence(error as Throwable?) { it.cause as? Throwable }
        .firstOrNull { it !is kotlinx.serialization.SerializationException } ?: error
    return when (cause) {
        is HttpRequestTimeoutException, is ConnectTimeoutException, is SocketTimeoutException ->
            "Koneksi ke server timeout. Periksa sinyal internet Anda lalu coba lagi."
        is UnknownHostException ->
            "Tidak ada koneksi internet. Periksa data seluler atau Wi-Fi Anda lalu coba lagi."
        is IOException ->
            "Koneksi jaringan terputus. Periksa internet Anda lalu coba lagi."
        else -> {
            val raw = (cause?.message ?: error?.localizedMessage).orEmpty()
            when {
                raw.contains("invalid_credentials", ignoreCase = true) ||
                    raw.contains("Invalid login credentials", ignoreCase = true) ->
                    "ID Biller atau password salah. Periksa kembali data Anda."
                raw.contains("Email not confirmed", ignoreCase = true) ->
                    "Akun belum dikonfirmasi. Hubungi Admin untuk aktivasi akun."
                raw.contains("over_request_rate_limit", ignoreCase = true) ||
                    raw.contains("Too many requests", ignoreCase = true) ->
                    "Terlalu banyak percobaan login. Tunggu beberapa saat lalu coba lagi."
                raw.contains("timeout", ignoreCase = true) ->
                    "Koneksi ke server timeout. Periksa sinyal internet Anda lalu coba lagi."
                raw.isBlank() -> "Login gagal. Periksa ID dan password Anda."
                else -> raw
                    .replace(Regex("(?i)bearer\\s+[A-Za-z0-9._\\-]+"), "Bearer [disembunyikan]")
                    .replace(Regex("(?i)authorization\\s*:\\s*\\S+"), "Auth [disembunyikan]")
                    .replace(Regex("eyJ[A-Za-z0-9._\\-]{10,}"), "[token-disembunyikan]")
                    .take(160)
                    .ifBlank { "Login gagal. Periksa ID dan password Anda." }
            }
        }
    }
}

