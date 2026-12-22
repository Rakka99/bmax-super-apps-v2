package com.example

import com.example.ppob.data.PpobIakBalanceDto
import com.example.ppob.data.PpobIakDepositDto
import com.example.ppob.domain.IakDepositRules
import com.example.ppob.domain.toDomain
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PpobIakDepositRulesTest {

    @Test
    fun `nominal resmi IAK valid`() {
        assertNull(IakDepositRules.validateNominal(100_000))
        assertNull(IakDepositRules.validateNominal(500_000))
        assertNull(IakDepositRules.validateNominal(1_000_000))
    }

    @Test
    fun `nominal di bawah minimum ditolak`() {
        assertNotNull(IakDepositRules.validateNominal(50_000))
    }

    @Test
    fun `nominal bukan kelipatan ditolak`() {
        assertTrue(IakDepositRules.validateNominal(150_000)!!.contains("kelipatan"))
    }

    @Test
    fun `nominal di atas maksimum ditolak kecuali izin nominal bebas`() {
        assertNotNull(IakDepositRules.validateNominal(1_500_000))
        assertNull(IakDepositRules.validateNominal(1_500_000, freeNominal = true))
        assertNull(IakDepositRules.validateNominal(150_000, freeNominal = true))
    }

    @Test
    fun `biaya layanan negatif ditolak`() {
        assertNotNull(IakDepositRules.validateFee(-1))
        assertNull(IakDepositRules.validateFee(705))
    }

    @Test
    fun `decode deposit dan saldo IAK`() {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }
        val deposit = json.decodeFromString(
            PpobIakDepositDto.serializer(),
            """{"id":"d1","deposit_code":"DEP517971984","method":"QRIS","nominal":100000,"fee":705,
               "total_transfer":100705,"status":"PENDING","created_at":"2026-12-15T11:00:00Z"}"""
        ).toDomain()
        assertEquals("DEP517971984", deposit.depositCode)
        assertEquals(100_705L, deposit.totalTransfer)
        assertEquals("PENDING", deposit.status)

        val balance = json.decodeFromString(
            PpobIakBalanceDto.serializer(),
            """{"success":true,"balance":250000,"message":"SUCCESS","fetched_at":"2026-12-15T11:00:00Z"}"""
        )
        assertEquals(250_000L, balance.balance)
    }
}
