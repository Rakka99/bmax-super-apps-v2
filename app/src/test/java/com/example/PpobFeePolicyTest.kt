package com.example

import com.example.ppob.domain.PpobFeePolicy
import com.example.ppob.domain.PpobMoney
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PpobFeePolicyTest {

    @Test
    fun `fee dalam batas diterima`() {
        assertNull(PpobFeePolicy.validate(3_000, 0, 10_000))
        assertNull(PpobFeePolicy.validate(0, 0, 10_000))
        assertNull(PpobFeePolicy.validate(10_000, 0, 10_000))
    }

    @Test
    fun `fee di bawah minimum ditolak`() {
        val message = PpobFeePolicy.validate(999, 1_000, 10_000)
        assertTrue(message != null && message.contains("Minimal"))
    }

    @Test
    fun `fee di atas maksimum ditolak`() {
        val message = PpobFeePolicy.validate(10_001, 0, 10_000)
        assertTrue(message != null && message.contains("Maksimal"))
    }

    @Test
    fun `fee negatif ditolak`() {
        assertTrue(PpobFeePolicy.validate(-1, 0, 10_000) != null)
    }

    @Test
    fun `batas tidak valid ditolak`() {
        assertTrue(PpobFeePolicy.validate(100, 5_000, 1_000) != null)
    }

    @Test
    fun `format rupiah memakai titik ribuan`() {
        assertEquals("Rp 1.250.000", PpobMoney.rupiah(1_250_000))
        assertEquals("Rp 0", PpobMoney.rupiah(0))
    }
}
