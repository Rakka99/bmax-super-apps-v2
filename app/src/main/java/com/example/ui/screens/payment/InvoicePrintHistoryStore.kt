package com.example.ui.screens.payment

import android.content.Context

/**
 * Persists the local fact that a specific invoice was successfully sent to
 * the connected thermal printer. This deliberately uses SharedPreferences so
 * Room entities/database schema remain unchanged.
 */
object InvoicePrintHistoryStore {
    private const val PREFS = "bmax_invoice_print_history"
    private const val PREFIX = "printed_"

    fun isPrinted(context: Context, transactionId: String): Boolean =
        transactionId.isNotBlank() &&
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .contains(PREFIX + transactionId)

    fun markPrinted(context: Context, transactionId: String) {
        if (transactionId.isBlank()) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(PREFIX + transactionId, System.currentTimeMillis())
            .apply()
    }

    /** Waktu cetak asli (epoch millis), atau null bila invoice belum pernah dicetak. */
    fun printedAtMillis(context: Context, transactionId: String): Long? {
        if (transactionId.isBlank()) return null
        val millis = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(PREFIX + transactionId, -1L)
        return millis.takeIf { it > 0L }
    }

    /** Real print time (formatted), or null when this invoice was never printed. */
    fun printedAtText(context: Context, transactionId: String): String? =
        printedAtMillis(context, transactionId)?.let { millis ->
            java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(millis))
        }
}
