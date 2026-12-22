package com.example

import com.example.util.BackgroundReliability
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Aturan kapan kegagalan ping backend TIDAK layak dijadikan notifikasi "backend terputus".
 *
 * Notifikasi "backend terputus" hanya untuk aplikasi yang sedang dibuka; di latar belakang
 * pemantauan tetap jalan (layanan foreground) tetapi tanpa notifikasi berulang, dan saat
 * perangkat tertidur (Doze membekukan jaringan) kegagalan ping tidak bisa disimpulkan.
 */
class BackgroundReliabilityTest {

    @Test
    fun `perangkat tertidur menahan notifikasi gangguan`() {
        assertTrue(
            BackgroundReliability.shouldSuppressOutageAlert(
                deviceIdle = true,
                appInForeground = true
            )
        )
    }

    @Test
    fun `aplikasi di latar belakang menahan notifikasi gangguan`() {
        assertTrue(
            BackgroundReliability.shouldSuppressOutageAlert(
                deviceIdle = false,
                appInForeground = false
            )
        )
    }

    @Test
    fun `aplikasi di layar dengan perangkat aktif boleh menotifikasi gangguan`() {
        assertFalse(
            BackgroundReliability.shouldSuppressOutageAlert(
                deviceIdle = false,
                appInForeground = true
            )
        )
    }
}
