package com.example

import com.example.ui.screens.report.BillingMonitoringViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ERROR != ZERO prinsipnya juga menuntut error yang ditampilkan ke UI aman dibaca:
 * satu baris, tanpa header otorisasi/token, dan tidak lebih dari batas panjang.
 */
class MonitoringErrorSanitizeTest {

    private fun sanitize(raw: String?) = BillingMonitoringViewModel.sanitizeError(raw)

    @Test
    fun `null dan blank menghasilkan null`() {
        assertNull(sanitize(null))
        assertNull(sanitize(""))
        assertNull(sanitize("   \n  "))
    }

    @Test
    fun `authorization bearer dibuat anonim`() {
        val out = sanitize("io.ktor.client.plugins.ServerResponseException: Unauthorized. Content-Type: null. Authorization: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.secret")
        assertNotNull(out)
        assertFalse(out!!.contains("eyJhbGciOi", ignoreCase = true))
        assertTrue(out.contains("***"))
        assertFalse(out.contains("\n"))
    }

    @Test
    fun `apikey dan service role dibuat anonim`() {
        val out = sanitize("apikey=SUPER-SECRET-KEY; service_role=SERVICE-SECRET")
        assertNotNull(out)
        assertFalse(out!!.contains("SUPER-SECRET-KEY"))
        assertFalse(out.contains("SERVICE-SECRET"))
        assertEquals(2, Regex("\\*\\*\\*").findAll(out).count())
    }

    @Test
    fun `pesan error sql biasa tetap tampil utuh agar root cause terbaca`() {
        val raw = "operator does not exist: text = uuid"
        assertEquals(raw, sanitize(raw))
    }

    @Test
    fun `multiline hanya mengambil baris pertama`() {
        val out = sanitize("baris pertama penyebab\nbaris kedua stacktrace\nAuthorization: Bearer rahasia")
        assertEquals("baris pertama penyebab", out)
    }

    @Test
    fun `pesan sangat panjang dipotong`() {
        val long = "x".repeat(500)
        val out = sanitize(long)!!
        assertTrue(out.length <= 141)
        assertTrue(out.endsWith("…"))
    }
}
