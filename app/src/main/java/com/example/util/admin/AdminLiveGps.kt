package com.example.util.admin

import com.example.data.repository.LiveBillerLocationDto
import java.util.Locale

/**
 * POSISI LIVE BILLER REAL-TIME (Monitoring GPS panel Admin/Supervisor).
 *
 * Berbeda dari modul [AdminGpsLive] yang memakai kunjungan lapangan, modul ini mengonsumsi
 * heartbeat posisi (`public.biller_live_locations` → RPC `admin_live_biller_locations`):
 * satu posisi TERKINI per biller, identitas & wilayah dinamai server.
 *
 * Aturan:
 *  - Nama biller diambil `full_name` (fallback `username`, lalu `biller_id`) — label daftar
 *    dan marker peta memakai nama yang sama supaya Admin tidak salah orang.
 *  - Kesegaran memakai `age_seconds` dari server bila ada (jam perangkat bisa meleset);
 *    bila tidak ada, jatuh ke selisih waktu perangkat dengan `recorded_at`.
 *  - Koordinat 0,0 / di luar rentang dibuang (tidak pernah ditampilkan sebagai posisi).
 *  - Tidak ada penulisan data dan tidak memicu inquiry apa pun.
 */
object AdminLiveGps {

    /** Umur posisi dianggap LIVE (detik). */
    const val LIVE_SECONDS = 120.0

    /** Umur posisi dianggap RECENT (detik). */
    const val RECENT_SECONDS = 900.0

    /** Umur posisi masih dianggap STALE (detik); selebihnya OFFLINE. */
    const val STALE_SECONDS = 3600.0

    /** Label sumber yang jujur untuk halaman. */
    const val SOURCE_LIVE = "Heartbeat aplikasi Biller"

    fun isValid(lat: Double, lng: Double): Boolean =
        lat.isFinite() && lng.isFinite() &&
            lat in -90.0..90.0 && lng in -180.0..180.0 &&
            !(lat == 0.0 && lng == 0.0)

    /** Nama tampilan biller: nama lengkap dulu, lalu username, lalu kode biller. */
    fun displayName(row: LiveBillerLocationDto): String {
        val candidates = listOf(row.full_name, row.username, row.biller_id, row.profile_id)
        return candidates.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
    }

    /** Wilayah tampilan: region bila ada, lalu ULP, lalu "-" (tidak ditebak). */
    fun regionLabel(row: LiveBillerLocationDto): String {
        val region = row.region_name?.trim().orEmpty()
        if (region.isNotBlank()) return region
        val ulp = row.ulp_name?.trim().orEmpty()
        return if (ulp.isNotBlank()) ulp else "-"
    }

    /**
     * Umur posisi dalam milidetik. Sumber utama `age_seconds` server (lebih dipercaya);
     * cadangan: waktu perangkat sekarang dikurangi `recorded_at` yang di-parse.
     */
    fun ageMillis(
        row: LiveBillerLocationDto,
        nowMs: Long = System.currentTimeMillis()
    ): Long? {
        row.age_seconds?.let { if (it.isFinite()) return (it.coerceAtLeast(0.0) * 1000).toLong() }
        val recorded = parseTimestamp(row.recorded_at) ?: return null
        return (nowMs - recorded).coerceAtLeast(0L)
    }

    /** Parse stempel waktu ISO-8601 dari server (offset, Z, atau tanpa zona). */
    fun parseTimestamp(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isBlank()) return null
        runCatching { return java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli() }
        runCatching { return java.time.Instant.parse(text).toEpochMilli() }
        runCatching {
            return java.time.LocalDateTime.parse(text)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
        return null
    }

    /**
     * Mengubah baris server menjadi [AdminGpsUser] siap tampil: satu baris per profil,
     * baris ganda diambil yang paling baru, lalu diurutkan dari yang paling baru.
     */
    fun toUsers(
        rows: List<LiveBillerLocationDto>,
        nowMs: Long = System.currentTimeMillis()
    ): List<AdminGpsUser> {
        val latest = LinkedHashMap<String, Pair<LiveBillerLocationDto, Long>>()
        rows.forEach { row ->
            if (!isValid(row.latitude, row.longitude)) return@forEach
            val key = row.profile_id.trim().ifBlank { displayName(row) }.lowercase(Locale.ROOT)
            if (key.isBlank()) return@forEach
            val age = ageMillis(row, nowMs) ?: return@forEach
            val previous = latest[key]
            if (previous == null || previous.second > age) latest[key] = row to age
        }
        return latest.values
            .map { (row, age) ->
                val recordedMs = (nowMs - age).coerceAtLeast(0L)
                AdminGpsUser(
                    username = displayName(row),
                    name = displayName(row),
                    role = row.role.ifBlank { "BILLER" }.uppercase(Locale.ROOT),
                    region = regionLabel(row),
                    billerUsername = row.username?.trim().orEmpty(),
                    billerId = row.biller_id?.trim().orEmpty(),
                    photoUrl = row.photo_url?.trim()?.takeIf { it.isNotBlank() },
                    lat = row.latitude,
                    lng = row.longitude,
                    accuracyM = row.accuracy_m?.toFloat(),
                    gpsTimestampMs = recordedMs,
                    onlineHint = age <= LIVE_SECONDS * 1000,
                    sourceLabel = SOURCE_LIVE
                )
            }
            .sortedByDescending { it.gpsTimestampMs ?: 0L }
    }

    /** Jumlah posisi per status kesegaran untuk chip ringkasan. */
    data class Counts(
        val live: Int = 0,
        val recent: Int = 0,
        val stale: Int = 0,
        val offline: Int = 0
    ) {
        val total: Int get() = live + recent + stale + offline
    }

    fun counts(users: List<AdminGpsUser>): Counts = Counts(
        live = users.count { it.gpsStatus == AdminGpsUser.GpsStatus.LIVE },
        recent = users.count { it.gpsStatus == AdminGpsUser.GpsStatus.RECENT },
        stale = users.count { it.gpsStatus == AdminGpsUser.GpsStatus.STALE },
        offline = users.count { it.gpsStatus == AdminGpsUser.GpsStatus.OFFLINE }
    )

    /** Angka umur yang ramah dibaca untuk label "diperbarui …". */
    fun ageText(ageMs: Long): String {
        val s = (ageMs / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> "$s dtk lalu"
            s < 3600 -> "${s / 60} mnt lalu"
            s < 86_400 -> "${s / 3600} jam lalu"
            else -> "${s / 86_400} hari lalu"
        }
    }
}
