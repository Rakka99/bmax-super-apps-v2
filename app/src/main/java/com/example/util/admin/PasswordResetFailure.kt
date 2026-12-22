package com.example.util.admin

/**
 * KLASIFIKASI KEGAGALAN RESET PASSWORD BILLER (§9 master prompt).
 *
 * Sebelumnya seluruh kegagalan dipetakan hanya dari teks pesan HTTP, sehingga **timeout**
 * diperlakukan sama dengan "koneksi bermasalah" — padahal permintaan mungkin SUDAH sampai ke
 * server dan password sudah berubah. Aturan yang dipegang sekarang:
 *
 *  - `UNKNOWN_RESULT` = hasil BELUM PASTI (timeout / server tidak mengonfirmasi). Pesan wajib
 *    menyuruh Admin memeriksa daftar pengguna & Log Aktivitas SEBELUM mengulang, karena
 *    pengulangan buta dapat melakukan reset kedua.
 *  - `NETWORK` = permintaan tidak pernah terkirim (host tidak ditemukan / koneksi ditolak),
 *    aman untuk dicoba lagi setelah koneksi pulih.
 *  - `PROVIDER` = backend menjawab, tetapi provider autentikasi menolak/tidak mengonfirmasi.
 *  - Kode terstruktur dari backend (`{"code":"..."}`) dipakai lebih dulu bila ada; status HTTP
 *    menjadi cadangan; jenis exception menjadi cadangan terakhir.
 *
 * Modul ini murni (tanpa Android/Compose) sehingga dapat diuji unit di JVM.
 */
enum class PasswordResetFailureKind {
    /** Session Admin tidak valid/kedaluwarsa. */
    SESSION,

    /** Role/kewenangan tidak mencukupi (termasuk akun sendiri & penolakan server). */
    FORBIDDEN,

    /** Akun target tidak ada. */
    NOT_FOUND,

    /** Input tidak sah (password, target id, mapping akun, jenis konten). */
    INVALID_INPUT,

    /** Provider autentikasi menolak atau tidak mengonfirmasi operasi. */
    PROVIDER,

    /** Permintaan tidak terkirim (koneksi host/kredensial jaringan). Aman diulang. */
    NETWORK,

    /** Hasil belum pasti — JANGAN mengulang tanpa memeriksa. */
    UNKNOWN_RESULT,

    /** Kegagalan lain yang tidak terklasifikasi. */
    OTHER
}

/** Kegagalan reset password siap ditampilkan (tanpa detail internal/rahasia). */
data class PasswordResetFailure(
    val kind: PasswordResetFailureKind,
    val message: String
)

/**
 * Exception bertipe agar lapisan UI dapat membedakan `UNKNOWN_RESULT` dari kegagalan biasa
 * (`UserActionState.unknownResult`), tanpa perlu mencocokkan teks pesan.
 */
class PasswordResetException(
    val kind: PasswordResetFailureKind,
    override val message: String
) : Exception(message)

object PasswordResetFailureMapper {

    private val codeRegex = Regex("\"code\"\\s*:\\s*\"([A-Z_]+)\"")

    /** Pesan untuk hasil yang belum pasti — dipakai juga oleh pengujian. */
    const val UNKNOWN_RESULT_MESSAGE: String =
        "Hasil reset belum dapat dipastikan (timeout/tidak ada konfirmasi). Permintaan pertama " +
            "mungkin SUDAH berhasil — periksa daftar pengguna dan Log Aktivitas sebelum mengulang."

    fun of(error: Throwable): PasswordResetFailure {
        val raw = error.message.orEmpty()

        when (codeRegex.find(raw)?.groupValues?.get(1)) {
            "SESSION_INVALID" -> return failure(
                PasswordResetFailureKind.SESSION,
                "Session Admin tidak valid. Login ulang, lalu ulangi reset."
            )
            "FORBIDDEN" -> return failure(
                PasswordResetFailureKind.FORBIDDEN,
                "Anda tidak memiliki izin untuk mereset password akun ini."
            )
            "SELF_RESET_FORBIDDEN" -> return failure(
                PasswordResetFailureKind.FORBIDDEN,
                "Akun Anda sendiri tidak dapat direset dari panel ini — gunakan menu Profil."
            )
            "TARGET_NOT_FOUND" -> return failure(
                PasswordResetFailureKind.NOT_FOUND,
                "Akun target tidak ditemukan. Muat ulang daftar pengguna lalu pilih ulang."
            )
            "TARGET_NOT_BILLER" -> return failure(
                PasswordResetFailureKind.INVALID_INPUT,
                "Endpoint reset ini hanya untuk akun BILLER."
            )
            "TARGET_MAPPING_INVALID" -> return failure(
                PasswordResetFailureKind.INVALID_INPUT,
                "Mapping akun tidak cocok dengan akun autentikasi; reset dibatalkan agar tidak salah akun."
            )
            "INVALID_TARGET" -> return failure(
                PasswordResetFailureKind.INVALID_INPUT,
                "Identitas akun target tidak valid."
            )
            "INVALID_PASSWORD" -> return failure(
                PasswordResetFailureKind.INVALID_INPUT,
                "Password ditolak server (minimal 8 karakter, bukan username/nama/email)."
            )
            "CONTENT_TYPE" -> return failure(
                PasswordResetFailureKind.INVALID_INPUT,
                "Format permintaan tidak didukung server. Perbarui aplikasi lalu coba lagi."
            )
            "PROVIDER_REJECTED" -> return failure(
                PasswordResetFailureKind.PROVIDER,
                "Provider autentikasi menolak atau tidak mengonfirmasi reset. Password belum pasti berubah."
            )
            "SERVER_ERROR" -> return failure(
                PasswordResetFailureKind.OTHER,
                "Reset password gagal di server. Coba lagi atau hubungi admin sistem."
            )
        }

        // Cadangan 1: status HTTP pada pesan exception.
        val status = Regex("\\b(401|403|404|409|415|422|500|502|503)\\b").find(raw)?.value
        when (status) {
            "401" -> return failure(PasswordResetFailureKind.SESSION, "Session Admin tidak valid. Login ulang, lalu ulangi reset.")
            "403" -> return failure(PasswordResetFailureKind.FORBIDDEN, "Anda tidak memiliki izin untuk mereset password akun ini.")
            "404" -> return failure(PasswordResetFailureKind.NOT_FOUND, "Akun target tidak ditemukan. Muat ulang daftar pengguna lalu pilih ulang.")
            "409" -> return failure(PasswordResetFailureKind.INVALID_INPUT, "Server menolak: akun target bukan Biller atau mappingnya tidak konsisten.")
            "415" -> return failure(PasswordResetFailureKind.INVALID_INPUT, "Format permintaan tidak didukung server. Perbarui aplikasi lalu coba lagi.")
            "422" -> return failure(PasswordResetFailureKind.INVALID_INPUT, "Password ditolak server (minimal 8 karakter, bukan username/nama/email).")
            "500", "502", "503" -> return failure(PasswordResetFailureKind.PROVIDER, "Server/provider gagal memproses reset. Password belum pasti berubah.")
        }

        // Cadangan 2: jenis exception (nama kelas dipakai agar tetap benar walau tipe Ktor
        // di-alias ke tipe JDK pada JVM).
        val name = error.javaClass.simpleName
        val looked = generateSequence(error) { it.cause }.take(4).toList()
        val timedOut = looked.any {
            it is java.net.SocketTimeoutException || it.javaClass.simpleName.contains("Timeout", ignoreCase = true)
        }
        if (timedOut) return failure(PasswordResetFailureKind.UNKNOWN_RESULT, UNKNOWN_RESULT_MESSAGE)

        val unreachable = error is java.net.ConnectException ||
            error is java.net.UnknownHostException ||
            looked.any { it is java.net.UnknownHostException || it is java.net.ConnectException }
        if (unreachable) {
            return failure(
                PasswordResetFailureKind.NETWORK,
                "Tidak dapat terhubung ke server. Periksa koneksi internet lalu coba lagi."
            )
        }

        return failure(
            PasswordResetFailureKind.OTHER,
            "Reset password gagal: ${raw.ifBlank { name }}"
        )
    }

    private fun failure(kind: PasswordResetFailureKind, message: String) =
        PasswordResetFailure(kind, message)
}
