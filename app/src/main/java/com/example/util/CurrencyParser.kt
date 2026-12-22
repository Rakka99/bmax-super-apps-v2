package com.example.util

import java.text.NumberFormat
import java.util.Locale

/**
 * Utility for parsing Indonesian Rupiah formatted currency strings into Long values
 * and formatting Long values back into display strings.
 *
 * Handles all common formats:
 * - Plain digits: "32752"
 * - Dot thousand separator (ID locale): "32.752"
 * - Comma thousand separator (US locale): "32,752"
 * - With Rp prefix: "Rp 32.752", "Rp32.752"
 *
 * Returns null for invalid input (empty, non-numeric, negative).
 */
object CurrencyParser {

    /**
     * Parses a currency string into a Long value.
     *
     * Strips "Rp" prefix, whitespace, and thousand separators ('.' and ','),
     * then parses as Long. Returns null for empty, non-numeric, or negative values.
     */
    fun parseToLong(input: String?): Long? {
        if (input.isNullOrBlank()) return null

        val cleaned = input.trim()
            .removePrefix("Rp")
            .removePrefix("rp")
            .removePrefix("RP")
            .trim()
            .replace(".", "")  // Remove dot thousand separator (ID locale)
            .replace(",", "")  // Remove comma thousand separator (US locale)
            .trim()

        if (cleaned.isEmpty()) return null

        val value = cleaned.toLongOrNull() ?: return null

        // Reject negative values for monetary amounts
        if (value < 0L) return null

        return value
    }

    /**
     * Formats a Long amount into Indonesian Rupiah display string.
     * Example: 32752 -> "Rp 32.752"
     */
    fun formatRupiah(amount: Long): String {
        return "Rp " + NumberFormat.getNumberInstance(Locale("id", "ID")).format(amount)
    }
}
