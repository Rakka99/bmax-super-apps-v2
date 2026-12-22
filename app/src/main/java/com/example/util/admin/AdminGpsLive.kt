package com.example.util.admin

import java.util.Locale

/**
 * POSISI LIVE BILLER UNTUK MONITORING GPS PANEL ADMIN (§12–§15).
 *
 * Sumber posisi yang benar-benar dihasilkan aplikasi Biller adalah koordinat pada baris
 * kunjungan/tugas lapangan yang dikirim ke tabel `field_visits` server. Modul ini mengubah
 * baris mentah itu menjadi SATU posisi terbaru per biller dengan:
 *   - nama biller dari daftar akun server (bukan UUID),
 *   - status kesegaran (LIVE ≤2 menit, RECENT ≤15 menit, STALE ≤1 jam, sisanya OFFLINE)
 *     berdasarkan AdminGpsUser yang sudah ada (aturan aturan tidak diubah),
 *   - label sumber yang jujur ("Realtime (server)" vs "cache perangkat") karena pemantau
 *     tidak boleh mengira cache saat offline adalah posisi server terkini.
 *
 * Tanpa penulisan data, tanpa antrean inquiry tambahan: hanya membaca baris yang sudah
 * tersimpan (kunjungan lapangan = aktivitas kerja biller), jadi tidak ada inquiry Pitucode
 * yang dipicu monitoring.
 */
object AdminGpsLive {

    /** Baris kunjungan peta server/cache dalam bentuk netral (tanpa tipe DTO spesifik). */
    data class Row(
        val billerId: String,
        val latitude: Double,
        val longitude: Double,
        /** Stempel waktu kunjungan; null → baris diabaikan (tidak boleh jadi posisi). */
        val timestampMs: Long?,
        val accuracyM: Float? = null
    )

    /**
     * Memilih baris TERBARU per biller (satu posisi per pelaksana), mengurutkan hasil
     * dari yang terbaru. Baris koordinat 0,0 dianggap tanpa lokasi dan dibuang — bukan
     * ditampilkan sebagai posisi (0,0 bisa menyesatkan peta ke laut).
     */
    fun latestPerBiller(
        rows: List<Row>,
        /** billerId (huruf kecil) → label tampilan dari daftar akun server. */
        nameByBiller: Map<String, String> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        sourceLabel: String = "Realtime (server)"
    ): List<AdminGpsUser> {
        val latest = LinkedHashMap<String, AdminGpsLive.Row>()
        for (row in rows) {
            val ts = row.timestampMs ?: continue
            val id = row.billerId.trim()
            if (id.isBlank()) continue
            if (row.latitude == 0.0 && row.longitude == 0.0) continue
            val current = latest[id]
            if (current == null || (current.timestampMs ?: 0L) < ts) latest[id] = row
        }
        return latest.entries
            .map { (id, row) ->
                val label = nameByBiller[id.lowercase(Locale.ROOT)]?.trim().orEmpty().ifBlank { id }
                AdminGpsUser(
                    username = label,
                    name = label,
                    role = "Biller",
                    region = "-",
                    lat = row.latitude,
                    lng = row.longitude,
                    accuracyM = row.accuracyM,
                    gpsTimestampMs = row.timestampMs,
                    onlineHint = AdminGpsUser.isLive(row.timestampMs ?: 0L, nowMs),
                    sourceLabel = sourceLabel
                )
            }
            .sortedByDescending { it.gpsTimestampMs ?: 0L }
    }

    /** Teks singkat status pembaruan untuk header halaman (jujur saat fallback). */
    fun refreshLabel(lastLoadedAtMs: Long, error: String?, nowMs: Long = System.currentTimeMillis()): String =
        when {
            error != null && lastLoadedAtMs == 0L -> "server tidak terbaca: $error"
            error != null -> "server gagal dipertahankan: $error"
            lastLoadedAtMs == 0L -> "belum pernah dimuat"
            else -> "pembaruan terakhir " + ((nowMs - lastLoadedAtMs) / 1000).coerceAtLeast(0) + " detik lalu"
        }
}
