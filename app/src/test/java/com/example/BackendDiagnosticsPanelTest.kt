package com.example

import com.example.util.BackendDiagnosticSummary
import com.example.util.BackendProbeResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/**
 * Pengujian ringkasan panel diagnostik backend (halaman Sync).
 *
 * Yang dibuktikan:
 * 1) Sebelum dijalankan, panel tidak mengklaim apa pun ("Belum dijalankan", status null).
 * 2) Jumlah pemeriksaan OK dihitung benar dan daftar jalur gagal mempertahankan urutannya.
 * 3) Waktu cek terakhir diambil dari hasil TERBARU dan ditampilkan sebagai jam:menit:detik.
 *
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
class BackendDiagnosticsPanelTest {

    private fun result(
        key: String,
        label: String,
        ok: Boolean,
        checkedAt: Long = 0L,
        detail: String = "",
        durationMs: Long = 1L,
        critical: Boolean = true
    ) = BackendProbeResult(
        key = key,
        label = label,
        detail = detail,
        ok = ok,
        checkedAtMillis = checkedAt,
        durationMs = durationMs,
        critical = critical
    )

    private fun at(hour: Int, minute: Int, second: Int): Long =
        Calendar.getInstance().apply {
            set(2026, Calendar.SEPTEMBER, 24, hour, minute, second)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun `belum dijalankan tidak mengklaim status apa pun`() {
        assertEquals("Belum dijalankan", BackendDiagnosticSummary.headline(emptyList()))
        assertNull("tanpa hasil, status keseluruhan harus null", BackendDiagnosticSummary.allOk(emptyList()))
        assertEquals("Belum dijalankan", BackendDiagnosticSummary.summaryLine(emptyList()))
        assertNull(BackendDiagnosticSummary.lastCheckedMillis(emptyList()))
        assertEquals("-", BackendDiagnosticSummary.timeLabel(null))
        assertEquals("-", BackendDiagnosticSummary.timeLabel(0L))
    }

    @Test
    fun `hitungan OK dan daftar gagal sesuai urutan pemeriksaan`() {
        val first = at(13, 20, 5)
        val last = at(13, 24, 41)
        val results = listOf(
            result("kpi_periode", "KPI periode aktif", ok = true, checkedAt = first),
            result("ranking_biller", "Ranking biller (RPC)", ok = false, checkedAt = first),
            result("peringkat_saya", "Peringkat saya", ok = false, checkedAt = last),
            result("ping_backend", "Ping backend", ok = true, checkedAt = last)
        )

        assertEquals("2/4 pemeriksaan OK", BackendDiagnosticSummary.headline(results))
        assertFalse(BackendDiagnosticSummary.allOk(results)!!)
        assertEquals(
            listOf("Ranking biller (RPC)", "Peringkat saya"),
            BackendDiagnosticSummary.failedLabels(results)
        )
        assertEquals("waktu cek terakhir = hasil paling baru", last, BackendDiagnosticSummary.lastCheckedMillis(results))
        assertEquals("13:24:41", BackendDiagnosticSummary.timeLabel(BackendDiagnosticSummary.lastCheckedMillis(results)))
        assertTrue(BackendDiagnosticSummary.summaryLine(results).startsWith("2/4 pemeriksaan OK • cek "))
    }

    @Test
    fun `jalur opsional yang gagal tidak memunculkan banner dashboard`() {
        val stamp = at(14, 2, 11)
        val results = listOf(
            result("kpi_periode", "KPI periode aktif", ok = true, checkedAt = stamp),
            result("riwayat_status", "Riwayat status terbaru", ok = true, checkedAt = stamp),
            result("ping_backend", "Ping backend", ok = true, checkedAt = stamp),
            // Dua jalur opsional yang memang bisa gagal di server tanpa mengganggu sinkronisasi.
            result("ranking_biller", "Ranking biller (RPC)", ok = false, checkedAt = stamp, critical = false),
            result("peringkat_saya", "Peringkat saya", ok = false, checkedAt = stamp, critical = false)
        )

        assertNull("banner tidak boleh muncul karena hanya jalur opsional yang gagal",
            BackendDiagnosticSummary.issueFrom(results, offline = false, checkedAtMillis = stamp))
        assertEquals(
            listOf("Ranking biller (RPC)", "Peringkat saya"),
            BackendDiagnosticSummary.optionalFailures(results).map { it.label }
        )
        assertTrue(BackendDiagnosticSummary.criticalFailures(results).isEmpty())
        assertEquals("3/5 pemeriksaan OK", BackendDiagnosticSummary.headline(results))
    }

    @Test
    fun `ping backend gagal memunculkan banner backend tidak merespons`() {
        val stamp = at(14, 3, 0)
        val results = listOf(
            result("kpi_periode", "KPI periode aktif", ok = false, checkedAt = stamp),
            result("ping_backend", "Ping backend", ok = false, checkedAt = stamp),
            result("ranking_biller", "Ranking biller (RPC)", ok = false, checkedAt = stamp, critical = false)
        )

        val issue = BackendDiagnosticSummary.issueFrom(results, offline = false, checkedAtMillis = stamp)
        assertEquals("Backend tidak merespons", issue!!.title)
        // Ping backend termasuk jalur WAJIB, jadi keduanya tampil sebagai penyebab.
        assertEquals(listOf("KPI periode aktif", "Ping backend"), issue.fieldsFailed)
        assertEquals(listOf("Ranking biller (RPC)"), issue.optionalFailed)
        assertFalse(issue.offline)
        assertEquals(stamp, issue.checkedAtMillis)
    }

    @Test
    fun `jaringan perangkat hilang memunculkan banner offline`() {
        val stamp = at(14, 4, 30)
        val issue = BackendDiagnosticSummary.issueFrom(emptyList(), offline = true, checkedAtMillis = stamp)
        assertEquals("Jaringan perangkat terputus", issue!!.title)
        assertTrue("penyebabnya jaringan, bukan jalur data", issue.offline)
        assertTrue(issue.fieldsFailed.isEmpty())
        assertTrue("saat offline, ringkasan jalur lama tidak dicampur ke banner", issue.optionalFailed.isEmpty())
        // Walaupun ada hasil pemeriksaan lama yang memuat jalur opsional gagal, banner offline
        // tetap hanya berbicara soal jaringan.
        val stale = listOf(
            result("ranking_biller", "Ranking biller (RPC)", ok = false, critical = false),
            result("peringkat_saya", "Peringkat saya", ok = false, critical = false)
        )
        val offlineIssue = BackendDiagnosticSummary.issueFrom(stale, offline = true, checkedAtMillis = stamp)
        assertTrue(offlineIssue!!.optionalFailed.isEmpty())
        // Saat online kembali tanpa hasil pemeriksaan apa pun: tidak ada banner.
        assertNull(BackendDiagnosticSummary.issueFrom(emptyList(), offline = false, checkedAtMillis = stamp))
    }

    @Test
    fun `kegagalan yang hanya karena sesi belum aktif bukan gangguan backend`() {
        val stamp = at(14, 6, 0)
        val sesi = BackendDiagnosticSummary.SESSION_MISSING_DETAIL
        val results = listOf(
            result("kpi_periode", "KPI periode aktif", ok = false, checkedAt = stamp, detail = sesi),
            result("ping_backend", "Ping backend", ok = false, checkedAt = stamp, detail = sesi),
            result("riwayat_status", "Riwayat status terbaru", ok = false, checkedAt = stamp, detail = sesi),
            result(
                "ranking_biller", "Ranking biller (RPC)", ok = false, checkedAt = stamp,
                detail = sesi, critical = false
            )
        )

        val issue = BackendDiagnosticSummary.issueFrom(results, offline = false, checkedAtMillis = stamp)
        assertEquals("sesi yang belum pulih bukan gangguan backend", "Sesi belum aktif", issue!!.title)
        // Tidak ada jalur data yang benar-benar gagal → notifikasi "backend terputus" ditahan.
        assertTrue(issue.fieldsFailed.isEmpty())
        assertFalse(issue.offline)
        assertEquals(stamp, issue.checkedAtMillis)

        // Bila ada jalur yang gagal karena ALASAN LAIN, gangguan backend tetap dilaporkan.
        val mixed = results.mapIndexed { index, item ->
            if (index == 1) item.copy(detail = "Tidak ada respons") else item
        }
        val realIssue = BackendDiagnosticSummary.issueFrom(mixed, offline = false, checkedAtMillis = stamp)
        assertEquals("Backend tidak merespons", realIssue!!.title)
        assertTrue(realIssue.fieldsFailed.isNotEmpty())
    }

    @Test
    fun `semua OK menghasilkan status berhasil`() {
        val stamp = at(9, 5, 7)
        val results = listOf(
            result("kpi_periode", "KPI periode aktif", ok = true, checkedAt = stamp),
            result("ranking_biller", "Ranking biller (RPC)", ok = true, checkedAt = stamp)
        )
        assertEquals(true, BackendDiagnosticSummary.allOk(results))
        assertTrue(BackendDiagnosticSummary.failedLabels(results).isEmpty())
        assertEquals("09:05:07", BackendDiagnosticSummary.timeLabel(stamp))
    }
}
