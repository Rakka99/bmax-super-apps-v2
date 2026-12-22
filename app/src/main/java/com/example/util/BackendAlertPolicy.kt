package com.example.util

/**
 * Keputusan notifikasi gangguan backend.
 */
sealed class BackendAlertDecision {
    /** Tidak ada notifikasi (kondisi tetap, bukan transisi). */
    object Silent : BackendAlertDecision()

    /** Terbitkan notifikasi gangguan dengan judul & isi ini. */
    data class Notify(val title: String, val body: String) : BackendAlertDecision()

    /** Kegagalan sudah pulih: cabut notifikasi gangguan yang masih tergantung. */
    object Resolve : BackendAlertDecision()
}

/**
 * Mempolankan keputusan notifikasi lokal saat diagnostik mendeteksi gangguan, supaya
 * perilakunya dapat diuji unit test tanpa Android:
 *
 *  - Hanya kegagalan jalur WAJIB (critical) atau ping backend yang ditifikasi — jalur
 *    opsional (mis. ranking) cukup tampil di panel Sync, tidak mengganggu petugas.
 *  - Banner perangkat offline ([BackendIssue.offline] = true) TIDAK ditifikasi: penyebabnya
 *    jaringan perangkat (bukan backend), dan statusnya sudah terlihat dari chip dashboard.
 *    Banner "Mode Offline aktif" juga berkategori offline sehingga otomatis senyap.
 *  - Perlu [DEFAULT_REQUIRED_FAILURES] kegagalan BERURUTAN sebelum notifikasi diterbitkan:
 *    satu permintaan yang kebetulan meleset (jaringan seluler berkedip, aplikasi baru keluar
 *    dari latar belakang) tidak lagi memunculkan "backend terputus" tiap beberapa menit.
 *  - Hanya TRANSISI yang ditifikasi: gangguan yang sama tidak diulang (dedupe), dan
 *    setelah pulih lalu gagal lagi dalam jendela [cooldownMillis], notifikasi tidak
 *    dikembalikan supaya petugas tidak diterpa spam saat server berkedip.
 *  - [suppressNotify] dipakai saat kegagalan TIDAK dapat disimpulkan sebagai gangguan backend
 *    (perangkat tertidur/Doze membekukan jaringan, atau aplikasi di latar belakang tanpa
 *    pengecualian optimasi baterai): kegagalan tetap dihitung, tetapi notifikasi ditahan
 *    sampai kondisi perangkat benar-benar bisa memastikan backend tidak terjangkau.
 *  - Pulih ([alert] = null) selalu menghasilkan [BackendAlertDecision.Resolve] bila
 *    sebelumnya ada notifikasi aktif.
 */
object BackendAlertPolicy {

    /** Jendela anti-spam: gagal→pulih→gagal lagi dalam jendela ini tidak menotifikasi ulang. */
    const val DEFAULT_COOLDOWN_MS: Long = 5 * 60_000L

    /**
     * Jumlah kegagalan berurutan sebelum dianggap gangguan nyata. Tiga siklus ping (≈3 menit)
     * cukup untuk membedakan blip jaringan sesaat dari backend yang benar-benar mati.
     */
    const val DEFAULT_REQUIRED_FAILURES: Int = 3

    @Volatile private var activeTitle: String? = null
    @Volatile private var lastResolvedAtMs: Long = 0L
    @Volatile private var consecutiveFailures: Int = 0

    /** Keadaan untuk pengujian & log. */
    fun isAlerting(): Boolean = activeTitle != null

    /** Jumlah kegagalan berurutan yang sudah tercatat (0 setelah pulih). */
    fun failureStreak(): Int = consecutiveFailures

    fun resetForTest() {
        activeTitle = null
        lastResolvedAtMs = 0L
        consecutiveFailures = 0
    }

    /**
     * Keputusan untuk kondisi terbaru. [nowMillis] disuntikkan agar deterministik di test.
     */
    fun decide(
        alert: BackendIssue?,
        nowMillis: Long = System.currentTimeMillis(),
        cooldownMillis: Long = DEFAULT_COOLDOWN_MS,
        requiredFailures: Int = DEFAULT_REQUIRED_FAILURES,
        suppressNotify: Boolean = false
    ): BackendAlertDecision {
        // Pulih: hitungan kegagalan berurutan direset dan notifikasi yang tergantung dicabut.
        if (alert == null) {
            consecutiveFailures = 0
            return if (activeTitle != null) {
                activeTitle = null
                lastResolvedAtMs = nowMillis
                BackendAlertDecision.Resolve
            } else {
                BackendAlertDecision.Silent
            }
        }
        // Banner perangkat offline / Mode Offline: bukan gangguan backend — tidak dinotifikasi.
        if (alert.offline) return BackendAlertDecision.Silent
        // Jalur opsional gagal saja tidak layak mengganggu petugas.
        if (alert.fieldsFailed.isEmpty()) return BackendAlertDecision.Silent

        consecutiveFailures += 1
        // Gangguan yang sama masih berjalan: jangan ulang.
        if (activeTitle != null) return BackendAlertDecision.Silent
        // Kegagalan sesaat (belum berurutan): tahan dulu, jangan bunyikan notifikasi.
        if (consecutiveFailures < requiredFailures) return BackendAlertDecision.Silent
        // Kondisi perangkat belum bisa memastikan backend mati (Doze/latar belakang): tahan.
        if (suppressNotify) return BackendAlertDecision.Silent
        // Baru pulih lalu gagal lagi dalam jendela cooldown: anggap masih gangguan yang sama.
        // (lastResolvedAtMs == 0 berarti belum pernah pulih — alert pertama tidak kena cooldown.)
        if (lastResolvedAtMs != 0L && nowMillis - lastResolvedAtMs < cooldownMillis) {
            return BackendAlertDecision.Silent
        }

        activeTitle = alert.title
        return BackendAlertDecision.Notify(
            title = alert.title,
            body = alert.detail.ifBlank { "Jalur data utama gagal dibaca dari server." }
        )
    }
}
