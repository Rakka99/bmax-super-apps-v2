package com.example.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Hasil satu pemeriksaan backend (read-only) untuk panel diagnostik halaman Sync.
 *
 * [detail] hanya memuat RINGKASAN aman (jumlah baris / status) — pesan mentah dari server
 * tidak pernah disimpan di sini, karena pesan error REST bisa memuat header otorisasi.
 */
data class BackendProbeResult(
    /** Kunci stabil untuk pengujian & penyimpanan, mis. "ranking_biller". */
    val key: String,
    /** Label yang ditampilkan ke petugas. */
    val label: String,
    /** Ringkasan hasil singkat (mis. "42 biller" / "Tidak ada respons"). */
    val detail: String = "",
    /** True bila pemeriksaan berhasil. */
    val ok: Boolean = false,
    /** Waktu pemeriksaan (epoch millis) — ditampilkan sebagai jam cek terakhir. */
    val checkedAtMillis: Long = 0L,
    /** Lama pemeriksaan (ms) supaya lambatnya server ikut terlihat. */
    val durationMs: Long = 0L,
    /**
     * True bila jalur ini dibutuhkan sinkronisasi dashboard. Jalur opsional (mis. ranking)
     * yang gagal tetap tampil di panel diagnostik, tetapi TIDAK memunculkan banner gangguan
     * di dashboard — supaya gangguan nyata tidak tertutup oleh fitur pelengkap.
     */
    val critical: Boolean = true
)

/**
 * Ringkasan gangguan yang layak ditampilkan sebagai banner di dashboard.
 * Dibuat oleh [BackendDiagnosticSummary.issueFrom] sehingga bisa diuji tanpa Android.
 */
data class BackendIssue(
    val title: String,
    val detail: String,
    /** Jalur WAJIB yang gagal (kosong = gangguan koneksi, bukan jalur data). */
    val fieldsFailed: List<String> = emptyList(),
    /** Jalur opsional yang ikut gagal (informasi tambahan, bukan penyebab banner). */
    val optionalFailed: List<String> = emptyList(),
    val offline: Boolean = false,
    val checkedAtMillis: Long = 0L
)

/**
 * Ringkasan panel diagnostik + penentuan banner gangguan dashboard. Fungsi-fungsi di sini
 * murni (tanpa Android) sehingga perilakunya bisa diuji unit test.
 */
object BackendDiagnosticSummary {

    /** Kunci probe ping backend: penanda backend benar-benar tidak terjangkau. */
    const val PING_KEY = "ping_backend"

    /**
     * Ringkasan probe saat jalur data tidak dijalankan karena sesi login belum aktif.
     * Dipakai untuk membedakan MASALAH SESI (di perangkat) dari BACKEND MATI — perbedaannya
     * penting supaya kegagalan sesi sesaat tidak dilaporkan sebagai "backend terputus".
     */
    const val SESSION_MISSING_DETAIL = "Sesi belum aktif"

    /** "5/5 pemeriksaan OK" atau "4/5 OK • 1 gagal". Kosong = belum dijalankan. */
    fun headline(results: List<BackendProbeResult>): String {
        if (results.isEmpty()) return "Belum dijalankan"
        val ok = results.count { it.ok }
        return "$ok/${results.size} pemeriksaan OK"
    }

    /** True bila semua berhasil; null bila belum ada hasil sama sekali. */
    fun allOk(results: List<BackendProbeResult>): Boolean? =
        if (results.isEmpty()) null else results.all { it.ok }

    /** Nama pemeriksaan yang gagal (urut sesuai daftar) untuk pesan ringkas. */
    fun failedLabels(results: List<BackendProbeResult>): List<String> =
        results.filter { !it.ok }.map { it.label }

    /** Jalur WAJIB (critical) yang gagal — inilah penyebab gangguan dashboard. */
    fun criticalFailures(results: List<BackendProbeResult>): List<BackendProbeResult> =
        results.filter { !it.ok && it.critical }

    /** Jalur opsional yang gagal (tidak memicu banner, hanya info). */
    fun optionalFailures(results: List<BackendProbeResult>): List<BackendProbeResult> =
        results.filter { !it.ok && !it.critical }

    /** Waktu cek terakhir dari hasil yang paling baru; null bila belum ada. */
    fun lastCheckedMillis(results: List<BackendProbeResult>): Long? =
        results.map { it.checkedAtMillis }.filter { it > 0L }.maxOrNull()

    /** Jam:menit:detik waktu cek. */
    fun timeLabel(millis: Long?): String {
        if (millis == null || millis <= 0L) return "-"
        return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))
    }

    /** Satu baris ringkas untuk kartu: "Belum dijalankan" / "3/4 OK • cek 13:24:05". */
    fun summaryLine(results: List<BackendProbeResult>): String {
        val base = headline(results)
        val time = timeLabel(lastCheckedMillis(results))
        return if (time == "-") base else "$base • cek $time"
    }

    /**
     * Menyusun banner gangguan dashboard dari hasil pemeriksaan terakhir.
     *
     * Mengembalikan null (tidak ada banner) bila perangkat online DAN seluruh jalur WAJIB
     * berhasil. Jalur opsional yang gagal tidak pernah memunculkan banner.
     *
     * @param offline true bila jaringan perangkat (bukan server) yang hilang.
     */
    fun issueFrom(
        results: List<BackendProbeResult>,
        offline: Boolean,
        checkedAtMillis: Long
    ): BackendIssue? {
        if (offline) {
            // Saat jaringan perangkat hilang, penyebabnya sudah pasti dan TIDAK dilakukan
            // pemeriksaan baru — jadi ringkasan jalur dari pemeriksaan lama tidak dicampurkan
            // ke stempel waktu banner ini (detail per jalur tetap ada di halaman Sync).
            return BackendIssue(
                title = "Jaringan perangkat terputus",
                detail = "Dashboard menampilkan data tersimpan. Sinkronisasi dilanjutkan otomatis " +
                    "begitu perangkat kembali online.",
                fieldsFailed = emptyList(),
                optionalFailed = emptyList(),
                offline = true,
                checkedAtMillis = checkedAtMillis
            )
        }
        if (results.isEmpty()) return null

        val pingFailed = results.firstOrNull { it.key == PING_KEY }?.ok == false
        val critical = criticalFailures(results)
        if (!pingFailed && critical.isEmpty()) return null

        // Seluruh kegagalan WAJIB terjadi karena sesi belum aktif: penyebabnya ada di perangkat
        // (sesi belum pulih), bukan backend yang tidak menjawab. Banner menjelaskan keadaan yang
        // sebenarnya, dan karena tidak ada jalur data yang benar-benar gagal, notifikasi gangguan
        // backend tidak diterbitkan.
        if (critical.isNotEmpty() && critical.all { it.detail == SESSION_MISSING_DETAIL }) {
            return BackendIssue(
                title = "Sesi belum aktif",
                detail = "Sesi login belum aktif di perangkat ini. Dashboard memakai data tersimpan " +
                    "dan sinkronisasi lanjut otomatis setelah sesi pulih.",
                fieldsFailed = emptyList(),
                optionalFailed = optionalFailures(results).map { it.label },
                offline = false,
                checkedAtMillis = checkedAtMillis
            )
        }

        val fields = if (critical.isNotEmpty()) critical.map { it.label }
        else listOf(results.first { it.key == PING_KEY }.label)

        return BackendIssue(
            title = if (pingFailed) "Backend tidak merespons" else "Jalur data utama gagal",
            detail = if (pingFailed) {
                "Ping backend gagal. Buka Sinkronisasi Data untuk memeriksa ulang seluruh jalur."
            } else {
                "Sebagian jalur data wajib tidak dapat dibaca. Buka Sinkronisasi Data untuk detail."
            },
            fieldsFailed = fields,
            optionalFailed = optionalFailures(results).map { it.label },
            offline = false,
            checkedAtMillis = checkedAtMillis
        )
    }
}
