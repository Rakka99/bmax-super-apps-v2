package com.example

import com.example.ppob.data.PpobHomeDto
import com.example.ppob.data.PpobInquiryResponseDto
import com.example.ppob.data.PpobPayResponseDto
import com.example.ppob.domain.PpobRole
import com.example.ppob.domain.PpobTransactionStatus
import com.example.ppob.domain.toDomain
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PpobDtoDecodeTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }

    @Test
    fun `decode home rpc ppob`() {
        val raw = """
            {
              "enabled": true,
              "pay_enabled": false,
              "member": {
                "role": "MITRA", "active": true,
                "admin_fee_default": 3000, "admin_fee_min": 0,
                "admin_fee_max": 10000, "can_edit_fee": true
              },
              "wallet": { "balance": 1250000 },
              "today": { "count": 3, "volume": 450000, "margin": 9000 },
              "recent": [
                {
                  "id": "4cdcbdda-51a6-4c3d-ab07-80ecfd989875",
                  "ref_id": "PPOB1",
                  "idpel": "535110966006",
                  "customer_name": "UJI E2E",
                  "period": "DES 2026",
                  "tariff": "R1",
                  "power": "1300 VA",
                  "bill_amount": 46500,
                  "penalty": 0,
                  "provider_admin": 4000,
                  "provider_cost": 50000,
                  "admin_fee": 3000,
                  "total_customer": 53000,
                  "status": "SUCCESS",
                  "serial": "SN001",
                  "created_at": "2026-12-15T01:00:00Z",
                  "paid_at": "2026-12-15T01:00:02Z"
                }
              ]
            }
        """.trimIndent()

        val dto = json.decodeFromString(PpobHomeDto.serializer(), raw)
        val home = dto.toDomain()

        assertTrue(home.enabled)
        assertFalse(home.payEnabled)
        assertEquals(PpobRole.MITRA, home.member.role)
        assertEquals(3_000L, home.member.adminFeeDefault)
        assertEquals(1_250_000L, home.balance)
        assertEquals(3L, home.todayCount)
        assertEquals(450_000L, home.todayVolume)
        assertEquals(1, home.recent.size)
        assertEquals(PpobTransactionStatus.SUCCESS, home.recent[0].status)
        assertEquals(53_000L, home.recent[0].totalCustomer)
        assertEquals("SN001", home.recent[0].serial)
    }

    @Test
    fun `decode inquiry edge function`() {
        val raw = """
            {
              "success": true,
              "action": "inquiry",
              "pay_enabled": true,
              "inquiry": {
                "idpel": "535113700055",
                "customer_name": "WINDA SEPTIANI",
                "period": "DES 2026",
                "tariff": "R1",
                "power": "900",
                "bill_amount": 89952,
                "penalty": 0,
                "provider_admin": 4000,
                "provider_cost": 93952,
                "code": "00",
                "message": "INQUIRY SUCCESS",
                "provider_ref": "TR-1",
                "serial": null
              }
            }
        """.trimIndent()

        val dto = json.decodeFromString(PpobInquiryResponseDto.serializer(), raw)
        val inquiry = dto.inquiry!!.toDomain()

        assertTrue(dto.success)
        assertTrue(dto.payEnabled)
        assertEquals("535113700055", inquiry.idpel)
        assertEquals(89_952L, inquiry.billAmount)
        assertEquals(4_000L, inquiry.providerAdmin)
        assertEquals(93_952L, inquiry.providerCost)
        assertEquals(96_952L, inquiry.totalCustomer(3_000))
        assertEquals("INQUIRY SUCCESS", inquiry.message)
    }

    @Test
    fun `decode pay unknown tidak dianggap sukses`() {
        val raw = """
            {
              "success": false,
              "action": "pay",
              "status": "UNKNOWN",
              "ref_id": "PPOB202612150001",
              "code": "IAK_TIMEOUT",
              "message": "Status pembayaran belum pasti."
            }
        """.trimIndent()

        val dto = json.decodeFromString(PpobPayResponseDto.serializer(), raw)
        val result = com.example.ppob.domain.PpobPayResult(
            success = dto.success,
            status = PpobTransactionStatus.from(dto.status),
            refId = dto.refId,
            transaction = dto.transaction?.toDomain(),
            balance = dto.balance,
            code = dto.code,
            message = dto.message
        )

        assertFalse(result.success)
        assertEquals(PpobTransactionStatus.UNKNOWN, result.status)
        assertFalse(result.status.isFinal)
        assertEquals("PPOB202612150001", result.refId)
    }
}
