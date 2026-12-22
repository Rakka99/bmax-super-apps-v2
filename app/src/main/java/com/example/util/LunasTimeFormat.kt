package com.example.util

import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * Format tanggal & jam untuk hasil inquiry status pembayaran (LUNAS).
 *
 * Sumber stempel waktu datang dalam beberapa bentuk: `billings.updated_at` dari server
 * (ISO 8601, biasanya UTC dengan akhiran `Z` atau offset `+00:00`), `paymentDate` cache
 * lokal (`yyyy-MM-dd HH:mm`), dan waktu perangkat saat event Realtime diterima. Semua
 * dinormalkan di sini supaya widget "Aktivitas Terbaru" dan notifikasi menampilkan
 * TANGGAL + JAM yang sama, dalam zona waktu perangkat.
 *
 * Objek ini murni (tanpa Android API) sehingga perilakunya bisa diuji unit test.
 */
object LunasTimeFormat {

    /** Pola cadangan untuk stempel tanpa informasi zona. */
    private val PATTERNS = listOf(
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "yyyy/MM/dd HH:mm:ss",
        "dd/MM/yyyy HH:mm:ss",
        "dd/MM/yyyy HH:mm",
        "yyyy-MM-dd"
    )

    // Dibuat per pemanggilan (bukan disimpan bersama): SimpleDateFormat tidak thread-safe dan
    // fungsi ini dipakai dari coroutine repository sekaligus dari Compose.
    private fun dateFormatter() = SimpleDateFormat("dd MMM yyyy", Locale("id", "ID"))

    private fun timeFormatter() = SimpleDateFormat("HH:mm", Locale.getDefault())

    /**
     * Mengubah stempel waktu apa pun menjadi milidetik epoch (instant sebenarnya), atau null
     * bila tidak dikenali.
     *
     * Penting: nilai dengan informasi zona (`2026-09-24T05:00:00Z` / `+00:00` / `+07:00`)
     * diterjemahkan sebagai INSTANT, lalu ditampilkan pada zona perangkat. Tanpa ini, waktu
     * UTC server akan tampil sebagai jam lokal yang salah (mis. 05:00 alih-alih 12:00 WIB).
     */
    fun parseMillis(raw: String?, nowMillis: Long = System.currentTimeMillis()): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "-") return null

        // Nomor epoch langsung (detik atau milidetik) — dipakai test & beberapa respons server.
        text.toLongOrNull()?.let { epoch ->
            return if (epoch < 10_000_000_000L) epoch * 1000L else epoch
        }

        // 1) ISO 8601 dengan zona offset/Z (bentuk normal dari kolom timestamptz).
        runCatching { return OffsetDateTime.parse(text).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(text).toEpochMilli() }

        // 2) ISO 8601 tanpa zona → dianggap waktu lokal perangkat.
        runCatching {
            return LocalDateTime.parse(text)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }

        // 3) Bentuk lain tanpa zona (mis. "24/09/2026 10:42").
        PATTERNS.forEach { pattern ->
            val parser = SimpleDateFormat(pattern, Locale.US).apply { isLenient = true }
            val parsed = runCatching { parser.parse(text) }.getOrNull()
            if (parsed != null) return parsed.time
        }
        return null
    }

    /** Label tanggal "24 Sep 2026"; memakai waktu perangkat bila stempel tidak dikenali. */
    fun dateLabel(raw: String?, nowMillis: Long = System.currentTimeMillis()): String {
        val millis = parseMillis(raw, nowMillis) ?: nowMillis
        return dateFormatter().format(Date(millis))
    }

    /** Label jam "10:42"; memakai waktu perangkat bila stempel tidak dikenali. */
    fun timeLabel(raw: String?, nowMillis: Long = System.currentTimeMillis()): String {
        val millis = parseMillis(raw, nowMillis) ?: nowMillis
        return timeFormatter().format(Date(millis))
    }

    /** "24 Sep 2026 • 10:42" — satu baris untuk notifikasi dan feed. */
    fun dateTimeLabel(raw: String?, nowMillis: Long = System.currentTimeMillis()): String =
        dateLabel(raw, nowMillis) + " • " + timeLabel(raw, nowMillis)
}
