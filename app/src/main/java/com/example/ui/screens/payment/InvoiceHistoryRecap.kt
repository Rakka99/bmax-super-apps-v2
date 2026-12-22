package com.example.ui.screens.payment

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Satu invoice yang sudah benar-benar dicetak, sebelum dikelompokkan per hari. */
data class RawInvoiceRecap(
    val customerId: String,
    val customerName: String,
    val totalAmount: Long,
    val printedAtMillis: Long
)

/** Satu baris rekap harian: idpel + total rupiah + waktu cetak. */
data class InvoiceRecapEntry(
    val customerId: String,
    val customerName: String,
    val totalAmount: Long,
    val printedAtMillis: Long,
    val timeLabel: String
)

/** Rekap semua invoice tercetak pada satu hari (zona waktu perangkat). */
data class InvoiceRecapDay(
    val dayKey: String,
    val dayLabel: String,
    val entries: List<InvoiceRecapEntry>,
    val totalAmount: Long
)

/**
 * Pengelompokan riwayat cetak per hari. Dipisahkan dari Composable supaya kontraknya bisa
 * diuji tanpa Android: hari dihitung dari WAKTU CETAK asli (InvoicePrintHistoryStore),
 * bukan dari tanggal jatuh tempo/tagihan.
 */
object InvoiceHistoryRecap {

    fun groupByDay(rows: List<RawInvoiceRecap>): List<InvoiceRecapDay> {
        if (rows.isEmpty()) return emptyList()

        val dayKeyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val dayLabelFormat = SimpleDateFormat("EEEE, dd MMM yyyy", Locale("in", "ID"))
        val timeFormat = SimpleDateFormat("HH:mm", Locale("in", "ID"))

        return rows
            .groupBy { row -> dayKeyFormat.format(Date(row.printedAtMillis)) }
            .map { (dayKey, dayRows) ->
                val sorted = dayRows.sortedByDescending { it.printedAtMillis }
                val sampleMillis = sorted.first().printedAtMillis
                InvoiceRecapDay(
                    dayKey = dayKey,
                    dayLabel = dayLabelFormat.format(Date(sampleMillis)),
                    entries = sorted.map { row ->
                        InvoiceRecapEntry(
                            customerId = row.customerId,
                            customerName = row.customerName,
                            totalAmount = row.totalAmount,
                            printedAtMillis = row.printedAtMillis,
                            timeLabel = timeFormat.format(Date(row.printedAtMillis))
                        )
                    },
                    totalAmount = sorted.sumOf { it.totalAmount }
                )
            }
            .sortedByDescending { it.dayKey }
    }
}
