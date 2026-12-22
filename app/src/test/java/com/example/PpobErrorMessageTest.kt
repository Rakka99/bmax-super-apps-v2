package com.example

import com.example.ppob.domain.PpobErrorMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PpobErrorMessageTest {

    @Test
    fun `json edge response memakai pesan server yang ramah`() {
        val raw = """
            io.github.jan.supabase.exceptions.RestException: {"success":false,"action":"pay","status":"FAILED","ref_id":"PPOB123","code":"INSUFFICIENT_BALANCE","message":"Saldo tidak cukup. Silakan isi saldo terlebih dahulu."}
        """.trimIndent()
        val parsed = PpobErrorMessage.parse(raw)
        assertNotNull(parsed)
        assertEquals("INSUFFICIENT_BALANCE", parsed?.code)
        assertEquals("Saldo tidak cukup. Silakan isi saldo terlebih dahulu.", parsed?.message)
        assertEquals(
            "Saldo tidak cukup. Silakan isi saldo terlebih dahulu.",
            PpobErrorMessage.friendly(raw)
        )
    }

    @Test
    fun `json tanpa message memakai fallback kode terdaftar`() {
        val raw = """{"success":false,"code":"PPOB_DEPOSIT_MAX"}"""
        assertEquals("Maksimal deposit IAK Rp 1.000.000 (kecuali akun diberi izin nominal bebas).", PpobErrorMessage.friendly(raw))
    }

    @Test
    fun `json dengan kode asing tanpa message tidak membocorkan json mentah`() {
        val raw = """{"success":false,"code":"SOMETHING_NEW"}"""
        assertEquals("Terjadi kesalahan. Coba lagi.", PpobErrorMessage.friendly(raw))
    }

    @Test
    fun `raw json valid diekstrak dari pesan exception`() {
        val raw = "RestException: {\"code\":\"PPOB_DISABLED\",\"message\":\"Fitur PPOB belum diaktifkan admin.\"} trailing"
        assertEquals(
            "{\"code\":\"PPOB_DISABLED\",\"message\":\"Fitur PPOB belum diaktifkan admin.\"}",
            PpobErrorMessage.embeddedJson(raw)
        )
    }

    @Test
    fun `pesan json dengan escape diteruskan dengan benar`() {
        val raw = "RestException: {\"code\":\"IAK_REJECTED\",\"message\":\"Tagihan \\\"tidak ditemukan\\\"\\nCek IDPEL.\"}"
        assertEquals("Tagihan \"tidak ditemukan\"\nCek IDPEL.", PpobErrorMessage.friendly(raw))
    }

    @Test
    fun `kompatibilitas error lama berbasis substring tetap berjalan`() {
        assertEquals(
            "Kode deposit tidak valid (4–40 karakter huruf/angka).",
            PpobErrorMessage.friendly("PostgrestException: PPOB_DEPOSIT_CODE_INVALID")
        )
        assertEquals(
            "Terjadi kesalahan. Coba lagi.",
            PpobErrorMessage.friendly("")
        )
        assertNull(PpobErrorMessage.parse("bukan json"))
    }
}
