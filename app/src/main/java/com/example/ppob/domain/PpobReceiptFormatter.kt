package com.example.ppob.domain

import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Formatter struk PPOB murni (tanpa dependensi Android) untuk printer thermal
 * ESC/POS. Field mengikuti data transaksi + snapshot `inquiry` Digiflazz:
 * IDPEL, nama, tarif/daya, periode, stand meter awal/akhir, rincian tagihan,
 * referensi lokal/provider, dan serial.
 *
 * Semua baris dijamin <= [columns] (32 untuk kertas 58 mm, 48 untuk 80 mm).
 * Field yang tidak tersedia ditulis "-" dan tidak pernah dikarang.
 */
object PpobReceiptFormatter {

    private val WIB: ZoneId = ZoneId.of("Asia/Jakarta")
    private val stampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss", Locale.US)

    fun format(tx: PpobTransaction, columns: Int): String {
        val w = columns.coerceIn(20, 96)
        val divider = "-".repeat(w)
        val out = mutableListOf<String>()

        fun wrap(text: String, width: Int): List<String> {
            val safeWidth = width.coerceAtLeast(1)
            val result = mutableListOf<String>()
            val current = StringBuilder()
            text.trim().split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
                .forEach { word ->
                    if (word.length > safeWidth) {
                        if (current.isNotEmpty()) {
                            result += current.toString()
                            current.clear()
                        }
                        val chunks = word.chunked(safeWidth)
                        chunks.dropLast(1).forEach { result += it }
                        current.append(chunks.last())
                    } else if (current.isEmpty()) {
                        current.append(word)
                    } else if (current.length + 1 + word.length <= safeWidth) {
                        current.append(' ').append(word)
                    } else {
                        result += current.toString()
                        current.clear()
                        current.append(word)
                    }
                }
            if (current.isNotEmpty()) result += current.toString()
            return if (result.isEmpty()) listOf("-") else result
        }

        fun center(text: String) {
            wrap(text, w).forEach { part ->
                val pad = ((w - part.length) / 2).coerceAtLeast(0)
                out += " ".repeat(pad) + part
            }
        }

        fun kv(label: String, value: String?) {
            val cleanLabel = label.trim().uppercase(Locale.US)
            val cleanValue = value?.trim()?.takeIf { it.isNotEmpty() } ?: "-"
            val prefix = "$cleanLabel: "
            if (prefix.length >= w) {
                wrap(cleanLabel, w).forEach { out += it }
                wrap(cleanValue, (w - 2).coerceAtLeast(1)).forEach { out += "  $it" }
            } else {
                val available = (w - prefix.length).coerceAtLeast(1)
                val chunks = wrap(cleanValue, available)
                out += prefix + chunks.first()
                chunks.drop(1).forEach { out += " ".repeat(prefix.length) + it }
            }
        }

        val inquiry = tx.inquiry
        val billAmount = tx.billAmount.takeIf { it > 0L } ?: inquiry?.billAmount ?: tx.billAmount
        val penalty = tx.penalty.takeIf { it > 0L } ?: inquiry?.penalty ?: tx.penalty
        val providerAdmin = tx.providerAdmin.takeIf { it > 0L } ?: inquiry?.providerAdmin ?: tx.providerAdmin
        val providerCost = tx.providerCost.takeIf { it > 0L } ?: inquiry?.providerCost ?: tx.providerCost
        val periodCodes = inquiry?.periodCodes.orEmpty().filter { it.isNotBlank() }

        center("BMAX PPOB")
        center(
            if (tx.status == PpobTransactionStatus.SUCCESS) {
                "BUKTI PEMBAYARAN LISTRIK"
            } else {
                "RIWAYAT TRANSAKSI PPOB"
            }
        )
        out += divider
        kv("STATUS", tx.status.label.uppercase(Locale.US))
        kv("WAKTU", formatTimestamp(tx.paidAt ?: tx.createdAt))
        kv("PROVIDER", tx.providerName)
        out += divider
        kv("IDPEL", tx.idpel)
        kv("NAMA", tx.customerName)
        kv("TARIF/DAYA", tx.tariffPower)
        kv("PERIODE", tx.periodDisplay)
        if (periodCodes.isNotEmpty()) kv("KODE PERIODE", periodCodes.joinToString(", "))
        kv("STAND METER AWAL", tx.standMeterAwal)
        kv("STAND METER AKHIR", tx.standMeterAkhir)
        val rawMeter = tx.standMeterRaw
        if (!rawMeter.isNullOrBlank() && tx.standMeterAwal == null && tx.standMeterAkhir == null) {
            kv("STAND METER", rawMeter)
        }
        out += divider
        kv("TAGIHAN", PpobMoney.rupiah(billAmount))
        kv("DENDA", PpobMoney.rupiah(penalty))
        kv("ADMIN PLN", PpobMoney.rupiah(providerAdmin))
        kv("BIAYA ADMIN", PpobMoney.rupiah(tx.adminFee))
        kv("TOTAL BAYAR", PpobMoney.rupiah(tx.totalCustomer))
        kv("POTONGAN SALDO", PpobMoney.rupiah(providerCost))
        out += divider
        kv("REF LOKAL", tx.refId)
        kv("REF PROVIDER", tx.providerReference)
        kv("NO SERIAL", tx.serial)
        val note = tx.errorMessage ?: inquiry?.message
        if (!note.isNullOrBlank() && tx.status != PpobTransactionStatus.SUCCESS) {
            kv("KETERANGAN", note)
        }
        out += divider
        center("Simpan struk ini sebagai bukti transaksi")
        center("Terima kasih")
        return out.joinToString("\n")
    }

    private fun formatTimestamp(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return "-"
        val normalized = text.replace(' ', 'T')
        val parsedOffset = runCatching { OffsetDateTime.parse(normalized) }.getOrNull()
        if (parsedOffset != null) {
            return parsedOffset.atZoneSameInstant(WIB).format(stampFormatter)
        }
        val parsedLocal = runCatching { LocalDateTime.parse(normalized) }.getOrNull()
        if (parsedLocal != null) {
            return parsedLocal.format(stampFormatter)
        }
        val simple = runCatching {
            LocalDateTime.parse(
                text.take(19).replace('T', ' '),
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
            ).format(stampFormatter)
        }.getOrNull()
        return simple ?: text.replace('T', ' ').take(19)
    }
}
