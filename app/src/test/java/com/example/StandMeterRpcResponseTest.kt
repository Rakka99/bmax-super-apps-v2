package com.example

import com.example.data.repository.SupabaseRepository
import com.example.data.repository.SyncResponseParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Kontrak decode respons RPC `bmax_resolve_stand_meter`.
 *
 * Regresi yang dikunci: PostgREST mengembalikan SATU objek jsonb, bukan array.
 * Jalur lama (`decodeSingleOrNull`) menghasilkan null untuk bentuk objek sehingga
 * meter yang sudah diterima server tidak pernah ditulis ke cache/UI. Parser robust
 * [SyncResponseParser] harus membaca objek (dan array legacy) dengan benar.
 */
class StandMeterRpcResponseTest {

    private fun parse(json: String): SupabaseRepository.StandMeterResolutionDto =
        SyncResponseParser.parse(
            json,
            SupabaseRepository.StandMeterResolutionDto.serializer()
        ) { SupabaseRepository.StandMeterResolutionDto() }

    @Test
    fun `objek jsonb billing dibaca apa adanya`() {
        val dto = parse("""{"source": "BILLING", "stand_meter": "00012736 - 00012872"}""")
        assertEquals("BILLING", dto.source)
        assertEquals("00012736 - 00012872", dto.stand_meter)
    }

    @Test
    fun `objek jsonb audit dibaca apa adanya`() {
        val dto = parse("""{"source": "AUDIT", "stand_meter": "00004055-00004097"}""")
        assertEquals("AUDIT", dto.source)
        assertEquals("00004055-00004097", dto.stand_meter)
    }

    @Test
    fun `array legacy satu elemen tetap terbaca`() {
        val dto = parse("""[{"source": "BILLING", "stand_meter": "00001111 - 00001134"}]""")
        assertEquals("BILLING", dto.source)
        assertEquals("00001111 - 00001134", dto.stand_meter)
    }

    @Test
    fun `none dan null tidak menghasilkan meter palsu`() {
        val none = parse("""{"source": "NONE", "stand_meter": null}""")
        assertEquals("NONE", none.source)
        assertNull(none.stand_meter)

        val nullBody = parse("null")
        assertNull(nullBody.stand_meter)
        assertNull(nullBody.source)
    }
}
