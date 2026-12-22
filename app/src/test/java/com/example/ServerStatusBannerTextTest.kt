package com.example

import com.example.ui.screens.login.ServerConnectionStatus
import com.example.ui.screens.login.matrixSecureLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak badge MATRIX SECURE di halaman login: badge yang semula statis kini
 * menjadi indikator status server real-time (ready/off/checking).
 */
class ServerStatusBannerTextTest {

    @Test
    fun `online label announces server ready`() {
        val label = matrixSecureLabel(ServerConnectionStatus.ONLINE)
        assertTrue(label.startsWith("MATRIX SECURE"))
        assertTrue(label.contains("SERVER READY"))
    }

    @Test
    fun `offline label warns server unreachable`() {
        val label = matrixSecureLabel(ServerConnectionStatus.OFFLINE)
        assertTrue(label.startsWith("MATRIX SECURE"))
        assertTrue(label.contains("SERVER OFF"))
    }

    @Test
    fun `checking label shows progress`() {
        assertEquals("MATRIX SECURE • ...", matrixSecureLabel(ServerConnectionStatus.CHECKING))
    }
}
