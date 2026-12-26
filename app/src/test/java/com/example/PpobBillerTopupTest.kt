package com.example

import com.example.ppob.domain.PpobBillerTopupPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PpobBillerTopupTest {

    @Test
    fun `nominal positif valid`() {
        assertNull(PpobBillerTopupPolicy.validateAmount(10_000))
    }

    @Test
    fun `nominal nol atau negatif ditolak`() {
        assertNotNull(PpobBillerTopupPolicy.validateAmount(0))
        assertNotNull(PpobBillerTopupPolicy.validateAmount(-1))
        assertNotNull(PpobBillerTopupPolicy.validateAmount(null))
    }

    @Test
    fun `catatan wajib`() {
        assertNotNull(PpobBillerTopupPolicy.validateNote(null))
        assertNotNull(PpobBillerTopupPolicy.validateNote("   "))
        assertNull(PpobBillerTopupPolicy.validateNote("top up April"))
    }

    @Test
    fun `request id baru tidak kosong`() {
        val id = PpobBillerTopupPolicy.newRequestId()
        assertNotNull(id)
        assertEquals(36, id.length)
    }
}
