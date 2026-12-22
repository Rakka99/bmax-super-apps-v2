package com.example

import com.example.util.CurrencyParser
import org.junit.Assert.*
import org.junit.Test

/**
 * Unit tests for CurrencyParser — verifies that all common Indonesian Rupiah
 * formatted strings are correctly normalized to Long values.
 */
class CurrencyParserTest {

    // --- Valid inputs ---

    @Test
    fun `plain digits 32752 parses to 32752`() {
        assertEquals(32752L, CurrencyParser.parseToLong("32752"))
    }

    @Test
    fun `dot separator 32_752 parses to 32752`() {
        assertEquals(32752L, CurrencyParser.parseToLong("32.752"))
    }

    @Test
    fun `Rp space prefix 32_752 parses to 32752`() {
        assertEquals(32752L, CurrencyParser.parseToLong("Rp 32.752"))
    }

    @Test
    fun `Rp prefix no space 32_752 parses to 32752`() {
        assertEquals(32752L, CurrencyParser.parseToLong("Rp32.752"))
    }

    @Test
    fun `zero parses to 0`() {
        assertEquals(0L, CurrencyParser.parseToLong("0"))
    }

    @Test
    fun `dot separator 2_500 parses to 2500`() {
        assertEquals(2500L, CurrencyParser.parseToLong("2.500"))
    }

    @Test
    fun `comma separator 32_752 parses to 32752`() {
        assertEquals(32752L, CurrencyParser.parseToLong("32,752"))
    }

    // --- Invalid inputs ---

    @Test
    fun `empty string returns null`() {
        assertNull(CurrencyParser.parseToLong(""))
    }

    @Test
    fun `alphabetic string returns null`() {
        assertNull(CurrencyParser.parseToLong("abc"))
    }

    @Test
    fun `negative value returns null`() {
        assertNull(CurrencyParser.parseToLong("-500"))
    }

    @Test
    fun `null input returns null`() {
        assertNull(CurrencyParser.parseToLong(null))
    }

    @Test
    fun `whitespace only returns null`() {
        assertNull(CurrencyParser.parseToLong("   "))
    }

    // --- formatRupiah ---

    @Test
    fun `formatRupiah 32752 returns Rp 32_752`() {
        val result = CurrencyParser.formatRupiah(32752L)
        assertEquals("Rp 32.752", result)
    }

    @Test
    fun `formatRupiah 0 returns Rp 0`() {
        val result = CurrencyParser.formatRupiah(0L)
        assertEquals("Rp 0", result)
    }

    @Test
    fun `formatRupiah 2500 returns Rp 2_500`() {
        val result = CurrencyParser.formatRupiah(2500L)
        assertEquals("Rp 2.500", result)
    }

    // --- Round-trip: parse then format ---

    @Test
    fun `round trip 32752 through format and parse`() {
        val formatted = CurrencyParser.formatRupiah(32752L)
        val parsed = CurrencyParser.parseToLong(formatted)
        assertEquals(32752L, parsed)
    }

    @Test
    fun `total calculation 32752 + 0 + 2500 = 35252`() {
        val tagihan = CurrencyParser.parseToLong("32.752")!!
        val denda = CurrencyParser.parseToLong("0")!!
        val admin = CurrencyParser.parseToLong("2.500")!!
        assertEquals(35252L, tagihan + denda + admin)
    }
}
