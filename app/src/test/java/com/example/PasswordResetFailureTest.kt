package com.example

import com.example.util.admin.PasswordResetException
import com.example.util.admin.PasswordResetFailureKind
import com.example.util.admin.PasswordResetFailureMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak klasifikasi kegagalan reset password Biller (§9 master prompt).
 *
 * Yang dikunci di sini — dua kesalahan yang mahal bila terjadi di lapangan:
 *  1. TIMEOUT jangan pernah diperlakukan sebagai "gagal jelas": permintaan pertama bisa saja
 *     sudah berhasil, sehingga Admin wajib memeriksa sebelum mengulang (mencegah reset ganda).
 *  2. Kode terstruktur dari backend (`TARGET_NOT_BILLER`, `TARGET_MAPPING_INVALID`, …) harus
 *     menghasilkan pesan yang tepat — bukan "Reset password gagal: …" tanpa alasan.
 */
class PasswordResetFailureTest {

    private fun exceptionWith(body: String) = RuntimeException(body)

    @Test
    fun `kode TARGET_NOT_BILLER menghasilkan penolakan yang jelas`() {
        val f = PasswordResetFailureMapper.of(
            exceptionWith("""{"success":false,"code":"TARGET_NOT_BILLER","message":"x"}""")
        )
        assertEquals(PasswordResetFailureKind.INVALID_INPUT, f.kind)
        assertTrue(f.message.contains("BILLER"))
    }

    @Test
    fun `kode TARGET_MAPPING_INVALID mencegah salah akun`() {
        val f = PasswordResetFailureMapper.of(
            exceptionWith("""{"code":"TARGET_MAPPING_INVALID","message":"x"}""")
        )
        assertEquals(PasswordResetFailureKind.INVALID_INPUT, f.kind)
        assertTrue(f.message.contains("salah akun"))
    }

    @Test
    fun `kode SESSION_INVALID meminta login ulang`() {
        val f = PasswordResetFailureMapper.of(exceptionWith("""{"code":"SESSION_INVALID"}"""))
        assertEquals(PasswordResetFailureKind.SESSION, f.kind)
        assertTrue(f.message.contains("Login ulang", ignoreCase = true))
    }

    @Test
    fun `kode PROVIDER_REJECTED tidak mengklaim password berubah`() {
        val f = PasswordResetFailureMapper.of(exceptionWith("""{"code":"PROVIDER_REJECTED"}"""))
        assertEquals(PasswordResetFailureKind.PROVIDER, f.kind)
        assertTrue(f.message.contains("belum pasti berubah", ignoreCase = true))
    }

    @Test
    fun `timeout socket berarti hasil belum pasti dan wajib diperiksa dulu`() {
        val f = PasswordResetFailureMapper.of(java.net.SocketTimeoutException("Read timed out"))
        assertEquals(PasswordResetFailureKind.UNKNOWN_RESULT, f.kind)
        assertTrue(f.message.contains("SUDAH berhasil"))
        assertTrue(f.message.contains("Log Aktivitas"))
    }

    @Test
    fun `timeout bergaya Ktor juga dikenali dari nama kelas`() {
        // Ktor menamai timeout-nya HttpRequestTimeoutException/ConnectTimeoutException; pada JVM
        // sebagian tipe itu adalah alias, jadi nama kelas dipakai sebagai jaring pengaman.
        class HttpRequestTimeoutException(message: String) : Exception(message)
        val f = PasswordResetFailureMapper.of(HttpRequestTimeoutException("Request timeout after 30s"))
        assertEquals(PasswordResetFailureKind.UNKNOWN_RESULT, f.kind)
    }

    @Test
    fun `host tidak ditemukan adalah kegagalan jaringan yang aman diulang`() {
        val f = PasswordResetFailureMapper.of(java.net.UnknownHostException("supabase.co"))
        assertEquals(PasswordResetFailureKind.NETWORK, f.kind)
        assertFalse(f.message.contains("belum dapat dipastikan"))
    }

    @Test
    fun `status http 409 dipetakan ke penolakan target tanpa kode terstruktur`() {
        val f = PasswordResetFailureMapper.of(exceptionWith("HTTP 409 Conflict"))
        assertEquals(PasswordResetFailureKind.INVALID_INPUT, f.kind)
        assertTrue(f.message.contains("Biller", ignoreCase = true) || f.message.contains("mapping", ignoreCase = true))
    }

    @Test
    fun `status http 401 tanpa kode dipetakan ke session tidak valid`() {
        val f = PasswordResetFailureMapper.of(exceptionWith("Server responded with 401 Unauthorized"))
        assertEquals(PasswordResetFailureKind.SESSION, f.kind)
    }

    @Test
    fun `exception bertipe membawa jenis kegagalan sampai ke UI`() {
        val e = PasswordResetException(PasswordResetFailureKind.UNKNOWN_RESULT, "x")
        assertEquals(PasswordResetFailureKind.UNKNOWN_RESULT, e.kind)
        assertEquals("x", e.message)
    }

    @Test
    fun `pesan hasil belum pasti tidak memuat kredensial`() {
        val msg = PasswordResetFailureMapper.UNKNOWN_RESULT_MESSAGE
        assertFalse(msg.contains("password=", ignoreCase = true))
        assertFalse(msg.contains("bearer", ignoreCase = true))
        assertFalse(msg.contains("token", ignoreCase = true))
    }
}
