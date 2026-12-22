package com.example

import com.example.ui.screens.login.loginErrorMessage
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.url
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException

/**
 * Membuktikan pemetaan error login: pesan teknis mentah Ktor/Supabase tidak boleh
 * ditampilkan apa adanya, terutama "Request timeout has expired [url=...]" yang
 * muncul pada screenshot laporan (token?grant_type=password).
 */
class LoginErrorMessageTest {

    private val rawTimeoutMessage =
        "Request timeout has expired [url=https://pcvzfthpbytrydsvrhtg.supabase.co/auth/v1/token?grant_type=password, request_timeout=30000 ms]"

    @Test
    fun `HttpRequestTimeoutException maps to friendly network guidance without raw url`() {
        val builder = HttpRequestBuilder().apply {
            url("https://pcvzfthpbytrydsvrhtg.supabase.co/auth/v1/token?grant_type=password")
        }
        val msg = loginErrorMessage(HttpRequestTimeoutException(builder))
        assertTrue(msg.contains("timeout"))
        assertTrue(msg.contains("internet"))
        assertFalse(msg.contains("url="))
        assertFalse(msg.contains("supabase.co"))
        assertFalse(msg.contains("grant_type"))
    }

    @Test
    fun `socket and connect timeouts map to friendly guidance`() {
        assertTrue(
            loginErrorMessage(SocketTimeoutException("connect timed out")).contains("internet")
        )
        assertTrue(
            loginErrorMessage(ConnectTimeoutException("connect timed out")).contains("internet")
        )
    }

    @Test
    fun `unknown host maps to no-connection guidance`() {
        val msg = loginErrorMessage(UnknownHostException("Unable to resolve host"))
        assertTrue(msg.contains("Tidak ada koneksi internet"))
    }

    @Test
    fun `invalid credentials maps to wrong id or password`() {
        val msg = loginErrorMessage(RuntimeException("invalid_credentials: Invalid login credentials"))
        assertEquals("ID Biller atau password salah. Periksa kembali data Anda.", msg)
    }

    @Test
    fun `timeout message wrapped inside generic exception is still mapped`() {
        val msg = loginErrorMessage(RuntimeException(rawTimeoutMessage))
        assertTrue(msg.contains("timeout"))
        assertFalse(msg.contains("supabase.co"))
    }

    @Test
    fun `unknown error never leaks jwt or long technical text`() {
        val leaky = "Authorization: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.payload.sig failed"
        val msg = loginErrorMessage(RuntimeException(leaky))
        assertFalse(msg.contains("eyJ"))
        assertTrue(msg.length <= 200)
    }

    @Test
    fun `null error yields default guidance`() {
        assertEquals("Login gagal. Periksa ID dan password Anda.", loginErrorMessage(null))
    }
}
