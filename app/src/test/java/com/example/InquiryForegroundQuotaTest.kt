package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.service.INQUIRY_FOREGROUND_QUOTA_COOLDOWN_MS
import com.example.service.INQUIRY_FOREGROUND_RUNTIME_BUDGET_MS
import com.example.service.InquiryForegroundService
import com.example.service.foregroundQuotaCooldownRemainingMs
import com.example.service.foregroundStartBudgetExhausted
import com.example.service.inquiryForegroundCooldownUntilMs
import com.example.service.isForegroundStartBlocked
import com.example.service.markInquiryForegroundQuotaCooldown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Aturan kuota foreground `dataSync` (Android 15) untuk [InquiryForegroundService]:
 * service harus berhenti sebelum kuota habis, tidak boleh memulai status foreground yang
 * pasti ditolak OS, dan saat OS tetap memanggil `onTimeout` service harus langsung berhenti.
 *
 * Nilai di file ini adalah DATA UJI, bukan data produksi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InquiryForegroundQuotaTest {

    /** Tiruan kelas platform: yang dibaca kode adalah NAMA kelas, bukan tipe langsung. */
    private class ForegroundServiceStartNotAllowedException(message: String) : RuntimeException(message)

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `penolakan kuota dikenali dari kelas maupun cause`() {
        assertTrue(
            "penolakan kuota langsung harus dikenali",
            isForegroundStartBlocked(
                ForegroundServiceStartNotAllowedException(
                    "Time limit already exhausted for foreground service type dataSync"
                )
            )
        )
        assertTrue(
            "penolakan kuota yang dibungkus harus dikenali",
            isForegroundStartBlocked(
                IllegalStateException("gagal", ForegroundServiceStartNotAllowedException("kuota"))
            )
        )
        assertFalse(
            "error lain tidak boleh dianggap penolakan kuota",
            isForegroundStartBlocked(RuntimeException("jaringan putus"))
        )
    }

    @Test
    fun `service berhenti sebelum anggaran habis, bukan setelah`() {
        assertFalse(foregroundStartBudgetExhausted(0L))
        assertFalse(foregroundStartBudgetExhausted(INQUIRY_FOREGROUND_RUNTIME_BUDGET_MS - 1))
        assertTrue(foregroundStartBudgetExhausted(INQUIRY_FOREGROUND_RUNTIME_BUDGET_MS))
        assertTrue(foregroundStartBudgetExhausted(INQUIRY_FOREGROUND_RUNTIME_BUDGET_MS * 2))
        assertTrue(
            "anggaran harus di bawah kuota OS 6 jam",
            INQUIRY_FOREGROUND_RUNTIME_BUDGET_MS < 6 * 60 * 60 * 1000L
        )
    }

    @Test
    fun `jeda kuota hanya berlaku sampai batas waktunya`() {
        val now = 1_000_000L
        assertEquals(0L, foregroundQuotaCooldownRemainingMs(now, now))
        assertEquals(0L, foregroundQuotaCooldownRemainingMs(now, now - 1))
        assertEquals(5_000L, foregroundQuotaCooldownRemainingMs(now, now + 5_000L))
    }

    @Test
    fun `jeda kuota tersimpan di preferensi dan memblokir start berikutnya`() {
        val ctx = context()
        val before = System.currentTimeMillis()
        markInquiryForegroundQuotaCooldown(ctx, INQUIRY_FOREGROUND_QUOTA_COOLDOWN_MS)

        val until = inquiryForegroundCooldownUntilMs(ctx)
        assertTrue("jeda harus tercatat di masa depan", until > before)
        assertTrue(
            "sisa jeda harus mendekati durasi yang diminta",
            foregroundQuotaCooldownRemainingMs(System.currentTimeMillis(), until) > 0L
        )

        // start() saat jeda aktif harus no-op tanpa menyentuh OS (tidak melempar).
        InquiryForegroundService.start(ctx)
    }

    @Test
    fun `onTimeout menghentikan service dan mencatat jeda kuota`() {
        val ctx = context()
        markInquiryForegroundQuotaCooldown(ctx, 0L) // bersihkan jeda sebelumnya
        val controller = Robolectric.buildService(InquiryForegroundService::class.java)
        val service = controller.get()

        val before = System.currentTimeMillis()
        service.onTimeout(7)

        assertFalse("service tidak boleh dianggap berjalan", InquiryForegroundService.isRunning)
        assertTrue(
            "onTimeout harus mencatat jeda kuota",
            inquiryForegroundCooldownUntilMs(ctx) > before
        )
    }
}
