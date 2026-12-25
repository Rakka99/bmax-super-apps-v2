package com.example.ppob.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Ekstraksi error terstruktur dari body respons edge function.
 *
 * Supabase Functions (supabase-kt) melempar RestException untuk status non-2xx dengan
 * body JSON edge function sebagai bagian dari `message`. Tanpa parsing ini, UI
 * menampilkan JSON mentah ke pengguna dan kehilangan detail pesan yang sebenarnya.
 */
data class PpobEdgeError(
    val code: String?,
    val message: String?
)

object PpobErrorMessage {
    private val codeRegex = Regex("\"code\"\\s*:\\s*\"([A-Za-z0-9_]+)\"")
    private val messageRegex = Regex("\"message\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")

    /** Ambil objek JSON pertama yang tampak di dalam teks exception, bila ada. */
    fun embeddedJson(raw: String?): String? {
        val text = raw.orEmpty()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }

    fun parse(raw: String?): PpobEdgeError? {
        val text = raw.orEmpty()
        val embedded = embeddedJson(text)
        if (embedded != null) {
            val parsed = runCatching {
                val obj = Json.parseToJsonElement(embedded).jsonObject
                val code = (obj["code"] as? JsonPrimitive)?.contentOrNull
                    ?.trim()?.takeIf { it.isNotEmpty() }
                val message = (obj["message"] as? JsonPrimitive)?.contentOrNull
                    ?.trim()?.takeIf { it.isNotEmpty() }
                if (code != null || message != null) PpobEdgeError(code, message) else null
            }.getOrNull()
            if (parsed != null) return parsed
        }
        val code = codeRegex.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        val message = messageRegex.find(text)?.groupValues?.get(1)
            ?.let { unescapeJson(it) }?.trim()?.takeIf { it.isNotEmpty() }
        return if (code != null || message != null) PpobEdgeError(code, message) else null
    }

    /**
     * Pesan error siap tampil. Pesan dari server dipakai lebih dulu karena sudah
     * dilokalkan edge function; kode terstruktur menjadi cadangan.
     */
    fun friendly(raw: String?, fallback: String = "Terjadi kesalahan. Coba lagi."): String {
        val text = raw.orEmpty()
        val edge = parse(text)
        val code = edge?.code?.trim()?.uppercase()
        val serverMessage = edge?.message?.trim()?.takeIf { it.isNotBlank() }
        if (serverMessage != null) return serverMessage
        if (code != null) codeMessage(code)?.let { return it }
        if (edge != null) return fallback

        // Kompatibilitas pesan lama berbasis substring (PostgREST / exception lama).
        return when {
            text.contains("PPOB_DISABLED") -> "Fitur PPOB belum diaktifkan admin."
            text.contains("PPOB_MEMBER_INACTIVE") -> "Akun PPOB tidak aktif."
            text.contains("PPOB_MEMBER_REQUIRED") -> "Akun PPOB belum aktif."
            text.contains("PPOB_FEE_OUT_OF_RANGE") -> "Biaya admin di luar batas yang diizinkan."
            text.contains("PPOB_FEE_EDIT_DISABLED") -> "Perubahan biaya admin dinonaktifkan admin."
            text.contains("PPOB_INSUFFICIENT_BALANCE") || text.contains("INSUFFICIENT_BALANCE") -> "Saldo tidak cukup."
            text.contains("PPOB_PAY_DISABLED") -> "Pembayaran PPOB belum diaktifkan admin."
            text.contains("PPOB_TOPUP_ALREADY_REVIEWED") -> "Pengajuan ini sudah diproses."
            text.contains("PPOB_SELF_APPROVAL") -> "Tidak boleh menyetujui pengajuan dana sendiri."
            text.contains("PPOB_OWNER_ONLY") -> "Hanya Owner yang boleh melakukan aksi ini."
            text.contains("PPOB_DEPOSIT_MIN") -> "Minimal deposit IAK Rp 100.000."
            text.contains("PPOB_DEPOSIT_MAX") -> "Maksimal deposit IAK Rp 1.000.000 (kecuali akun diberi izin nominal bebas)."
            text.contains("PPOB_DEPOSIT_MULTIPLE") -> "Nominal deposit harus kelipatan Rp 100.000."
            text.contains("PPOB_DEPOSIT_CODE_EXISTS") -> "Kode deposit sudah tercatat."
            text.contains("PPOB_DEPOSIT_CODE_USED") -> "Kode deposit sudah dipakai akun lain."
            text.contains("PPOB_DEPOSIT_AMOUNT_MISMATCH") -> "Nominal berbeda dengan catatan deposit sebelumnya."
            text.contains("PPOB_DEPOSIT_REJECTED") -> "Catatan deposit ini ditolak."
            text.contains("PPOB_DEPOSIT_CODE_INVALID") -> "Kode deposit tidak valid (4–40 karakter huruf/angka)."
            text.contains("PPOB_DEPOSIT_FEE_INVALID") -> "Biaya layanan tidak valid."
            text.contains("PPOB_DEPOSIT_METHOD_INVALID") -> "Metode deposit tidak valid."
            text.contains("PPOB_DEPOSIT_ALREADY_REVIEWED") -> "Deposit ini sudah diverifikasi."
            text.contains("PPOB_DEPOSIT_NOT_FOUND") -> "Catatan deposit tidak ditemukan."
            text.contains("IAK_BALANCE_FAILED") -> "Saldo deposit IAK tidak dapat dibaca."
            text.contains("PPOB_PROFILE_INACTIVE") -> "Akun tidak aktif."
            text.contains("INVALID_IDPEL") -> "IDPEL harus 11 atau 12 digit."
            text.contains("PPOB_REF_FORBIDDEN") || text.contains("FORBIDDEN") -> "Transaksi bukan milik akun ini."
            text.contains("IAK_TIMEOUT") || text.contains("IAK_UNAVAILABLE") ->
                "Provider IAK tidak merespons. Coba lagi."
            text.contains("INVALID_REF_ID") -> "Referensi pembayaran tidak valid. Tutup lalu buka ulang layar bayar."
            text.contains("PAYMENT_NOT_STARTED") -> "Transaksi gagal dimulai. Saldo tidak terpotong."
            text.contains("PAYMENT_STATE_ERROR") -> "Status transaksi tidak dapat diproses."
            text.contains("TRANSACTION_NOT_FOUND") -> "Transaksi tidak ditemukan."
            text.contains("UNAUTHORIZED") -> "Sesi tidak valid. Silakan login kembali."
            text.isBlank() -> fallback
            else -> text.take(240)
        }
    }

    private fun codeMessage(code: String): String? = when (code) {
        "PPOB_DISABLED" -> "Fitur PPOB belum diaktifkan admin."
        "PPOB_MEMBER_INACTIVE" -> "Akun PPOB tidak aktif."
        "PPOB_MEMBER_REQUIRED" -> "Akun PPOB belum aktif."
        "PPOB_FEE_OUT_OF_RANGE" -> "Biaya admin di luar batas yang diizinkan."
        "PPOB_FEE_EDIT_DISABLED" -> "Perubahan biaya admin dinonaktifkan admin."
        "PPOB_INSUFFICIENT_BALANCE", "INSUFFICIENT_BALANCE" -> "Saldo tidak cukup."
        "PPOB_PAY_DISABLED" -> "Pembayaran PPOB belum diaktifkan admin."
        "PPOB_TOPUP_ALREADY_REVIEWED" -> "Pengajuan ini sudah diproses."
        "PPOB_SELF_APPROVAL" -> "Tidak boleh menyetujui pengajuan dana sendiri."
        "PPOB_OWNER_ONLY" -> "Hanya Owner yang boleh melakukan aksi ini."
        "PPOB_DEPOSIT_MIN" -> "Minimal deposit IAK Rp 100.000."
        "PPOB_DEPOSIT_MAX" -> "Maksimal deposit IAK Rp 1.000.000 (kecuali akun diberi izin nominal bebas)."
        "PPOB_DEPOSIT_MULTIPLE" -> "Nominal deposit harus kelipatan Rp 100.000."
        "PPOB_DEPOSIT_CODE_EXISTS" -> "Kode deposit sudah tercatat."
        "PPOB_DEPOSIT_CODE_USED" -> "Kode deposit sudah dipakai akun lain."
        "PPOB_DEPOSIT_AMOUNT_MISMATCH" -> "Nominal berbeda dengan catatan deposit sebelumnya."
        "PPOB_DEPOSIT_REJECTED" -> "Catatan deposit ini ditolak."
        "PPOB_DEPOSIT_CODE_INVALID" -> "Kode deposit tidak valid (4–40 karakter huruf/angka)."
        "PPOB_DEPOSIT_FEE_INVALID" -> "Biaya layanan tidak valid."
        "PPOB_DEPOSIT_METHOD_INVALID" -> "Metode deposit tidak valid."
        "PPOB_DEPOSIT_ALREADY_REVIEWED" -> "Deposit ini sudah diverifikasi."
        "PPOB_DEPOSIT_NOT_FOUND" -> "Catatan deposit tidak ditemukan."
        "IAK_BALANCE_FAILED" -> "Saldo deposit IAK tidak dapat dibaca."
        "PPOB_PROFILE_INACTIVE" -> "Akun tidak aktif."
        "INVALID_IDPEL" -> "IDPEL harus 11 atau 12 digit."
        "PPOB_REF_FORBIDDEN", "FORBIDDEN" -> "Transaksi bukan milik akun ini."
        "IAK_TIMEOUT", "IAK_UNAVAILABLE" -> "Provider IAK tidak merespons. Coba lagi."
        "DIGIPRO_TIMEOUT" -> "Provider DigiPro tidak merespons. Coba lagi."
        "DIGIPRO_NETWORK_ERROR" -> "Provider DigiPro tidak dapat dihubungi. Coba lagi."
        "DIGIPRO_NOT_CONFIGURED" -> "Konfigurasi provider DigiPro belum lengkap."
        "DIGIPRO_RC_22_BILL_NOT_AVAILABLE" -> "Tagihan belum tersedia atau sudah dibayar."
        "DIGIPRO_PAYMENT_PENDING" -> "Pembayaran masih diproses provider. Coba lagi beberapa saat."        "INVALID_REF_ID" -> "Referensi pembayaran tidak valid. Tutup lalu buka ulang layar bayar."
        "PAYMENT_NOT_STARTED" -> "Transaksi gagal dimulai. Saldo tidak terpotong."
        "PAYMENT_STATE_ERROR" -> "Status transaksi tidak dapat diproses."
        "TRANSACTION_NOT_FOUND" -> "Transaksi tidak ditemukan."
        "UNAUTHORIZED" -> "Sesi tidak valid. Silakan login kembali."
        "SERVER_ERROR" -> "Terjadi kesalahan server."
        "SERVER_NOT_CONFIGURED", "IAK_NOT_CONFIGURED" -> "Konfigurasi server belum lengkap."
        else -> null
    }

    private fun unescapeJson(value: String): String {
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                when (val n = value[i + 1]) {
                    '"', '\\', '/' -> { out.append(n); i += 2 }
                    'n' -> { out.append('\n'); i += 2 }
                    'r' -> { out.append('\r'); i += 2 }
                    't' -> { out.append('\t'); i += 2 }
                    else -> { out.append(n); i += 2 }
                }
            } else {
                out.append(c); i += 1
            }
        }
        return out.toString()
    }
}
