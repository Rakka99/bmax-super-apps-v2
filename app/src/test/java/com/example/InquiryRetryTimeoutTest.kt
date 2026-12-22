package com.example

import android.app.Notification
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.BmaxRepository
import com.example.data.repository.InquiryRunPhase
import com.example.data.repository.PaidInquiryEvent
import com.example.service.InquiryForegroundService
import com.example.service.buildInquirySummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * Siklus inquiry harus SELALU keluar dari PROCESSING saat timeout/offline, lalu siklus
 * berikutnya mencoba lagi. Notifikasi foreground juga harus memakai teks fase akhir,
 * bukan tertahan di "Memproses hasil inquiry…".
 *
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InquiryRetryTimeoutTest {

    private fun repository(): BmaxRepository =
        BmaxRepository(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun `timeout menutup siklus TIMEOUT dan siklus berikutnya mencoba lagi`() = runBlocking {
        val repo = repository()
        val startedAt = System.currentTimeMillis()

        repo.runInquiryCycle(timeoutMs = 80L) { delay(60_000L) }

        val elapsed = System.currentTimeMillis() - startedAt
        assertEquals("timeout harus menjadi fase akhir", InquiryRunPhase.TIMEOUT, repo.inquiryRunPhase.value)
        assertNotEquals(
            "siklus tidak boleh tertahan di PROCESSING",
            InquiryRunPhase.PROCESSING,
            repo.inquiryRunPhase.value
        )
        assertTrue("timeout harus berhenti cepat, bukan menunggu operasi selesai", elapsed < 5_000L)

        val timedOut = repo.inquiryCycleDiagnostics.value
        assertEquals(InquiryRunPhase.TIMEOUT, timedOut.lastPhase)
        assertTrue("siklus timeout tetap harus tercatat selesai", timedOut.lastCompletedAtMs > 0L)
        assertEquals("satu siklus harus masuk riwayat", 1, timedOut.recentCycles.size)
        assertEquals(InquiryRunPhase.TIMEOUT, timedOut.recentCycles.first().phase)

        val timeoutSummary = buildInquirySummary(
            phase = InquiryRunPhase.TIMEOUT,
            lastPaid = null,
            lastUpdate = "-",
            period = "202610"
        )
        assertTrue("notifikasi harus menyebut timeout", timeoutSummary.text.contains("Timeout hasil inquiry"))
        assertTrue(
            "notifikasi harus menyebut percobaan ulang otomatis",
            timeoutSummary.text.contains("percobaan ulang otomatis")
        )
        assertFalse("teks PROCESSING tidak boleh tertinggal", timeoutSummary.text.contains("Memproses"))

        // Siklus berikutnya = retry. Fase akhir harus kembali normal, bukan TIMEOUT selamanya.
        repo.runInquiryCycle(timeoutMs = 1_000L) { /* berhasil tanpa hasil baru */ }
        assertEquals("retry harus berjalan dan kembali WAITING", InquiryRunPhase.WAITING, repo.inquiryRunPhase.value)
        val retried = repo.inquiryCycleDiagnostics.value
        assertEquals(InquiryRunPhase.WAITING, retried.lastPhase)
        assertTrue(
            "retry harus memperbarui waktu selesai",
            retried.lastCompletedAtMs >= timedOut.lastCompletedAtMs
        )
        assertEquals("riwayat harus memuat siklus timeout + retry", 2, retried.recentCycles.size)
        assertEquals("siklus terbaru harus di urutan pertama", InquiryRunPhase.WAITING, retried.recentCycles.first().phase)
        assertEquals("siklus sebelumnya tetap tersimpan", InquiryRunPhase.TIMEOUT, retried.recentCycles[1].phase)

        val recoveredSummary = buildInquirySummary(
            phase = InquiryRunPhase.WAITING,
            lastPaid = null,
            lastUpdate = "-",
            period = "202610"
        )
        assertFalse("teks TIMEOUT tidak boleh tersisa setelah retry", recoveredSummary.text.contains("Timeout"))
        assertFalse("notifikasi tidak boleh kembali ke PROCESSING", recoveredSummary.text.contains("Memproses"))

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `kegagalan jaringan atau offline menjadi ERROR lalu retry kembali WAITING`() = runBlocking {
        val repo = repository()

        repo.runInquiryCycle(timeoutMs = 1_000L) { throw IOException("offline") }

        assertEquals(InquiryRunPhase.ERROR, repo.inquiryRunPhase.value)
        val failed = repo.inquiryCycleDiagnostics.value
        assertEquals("kegagalan jaringan harus tercatat ERROR", InquiryRunPhase.ERROR, failed.lastPhase)
        assertTrue("siklus gagal tetap harus tercatat selesai", failed.lastCompletedAtMs > 0L)

        val failedSummary = buildInquirySummary(
            phase = InquiryRunPhase.ERROR,
            lastPaid = null,
            lastUpdate = "-",
            period = "202610"
        )
        assertTrue("notifikasi harus menyebut kegagalan", failedSummary.text.contains("Gagal mengambil hasil inquiry"))
        assertTrue("notifikasi harus menyebut retry", failedSummary.text.contains("akan dicoba lagi"))
        assertFalse("notifikasi tidak boleh tertahan memproses", failedSummary.text.contains("Memproses"))

        repo.runInquiryCycle(timeoutMs = 1_000L) { /* retry berhasil */ }
        assertEquals(InquiryRunPhase.WAITING, repo.inquiryRunPhase.value)
        assertEquals(InquiryRunPhase.WAITING, repo.inquiryCycleDiagnostics.value.lastPhase)

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `riwayat menyimpan maksimal lima siklus terbaru`() = runBlocking {
        val repo = repository()

        repeat(7) { repo.runInquiryCycle(timeoutMs = 1_000L) { /* siklus sukses */ } }

        val history = repo.inquiryCycleDiagnostics.value.recentCycles
        assertEquals("riwayat dibatasi lima siklus", 5, history.size)
        assertTrue(
            "riwayat harus berurutan dari yang terbaru",
            history.first().completedAtMs >= history.last().completedAtMs
        )
        assertTrue("semua siklus sukses berakhir WAITING", history.all { it.phase == InquiryRunPhase.WAITING })

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `notifikasi foreground memakai teks timeout yang sudah final`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val summary = buildInquirySummary(
            phase = InquiryRunPhase.TIMEOUT,
            lastPaid = null,
            lastUpdate = "09:15:00",
            period = "202610"
        )

        val notification = InquiryForegroundService.buildNotification(
            context = context,
            text = summary.text,
            title = summary.title
        )

        assertEquals(
            summary.title,
            notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        )
        assertEquals(
            summary.text,
            notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )
        assertFalse(
            "notifikasi yang dipasang tidak boleh berisi teks PROCESSING",
            notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
                .contains("Memproses")
        )
    }

    @Test
    fun `notifikasi LUNAS memakai waktu provider bukan waktu sinkronisasi`() {
        val paid = PaidInquiryEvent(
            displayId = "535110407383",
            customerName = "JUDIN HAERUDIN",
            amount = 27_578L,
            dateLabel = "11 Nov 2026",
            timeLabel = "12:26"
        )

        val waiting = buildInquirySummary(
            phase = InquiryRunPhase.WAITING,
            lastPaid = paid,
            lastUpdate = "18:50:34",
            period = "202611"
        )
        assertTrue("waktu provider harus tampil", waiting.text.contains("11 Nov 2026 12:26"))
        assertFalse("jam sinkronisasi tidak boleh dipakai", waiting.text.contains("18:50:34"))

        val justPaid = buildInquirySummary(
            phase = InquiryRunPhase.PAID,
            lastPaid = paid,
            lastUpdate = "18:50:34",
            period = "202611"
        )
        assertTrue("notifikasi PAID harus memakai waktu provider", justPaid.text.contains("11 Nov 2026 12:26"))
        assertFalse("notifikasi PAID tidak boleh memakai jam sinkronisasi", justPaid.text.contains("18:50:34"))
    }
}
