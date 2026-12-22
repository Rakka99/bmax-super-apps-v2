package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.BmaxRepository
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pengujian RE-JOIN PARSIAL pasca rotasi JWT: cukup kanal `billings` yang di-re-join,
 * kanal `user_notifications` dan `pitu_inquiry_audit` TIDAK ikut diputus.
 *
 * Desain yang diuji:
 * 1) Sinyal re-join hanya dikirim bila ada loop kanal yang hidup ([RealtimeManager]
 *    `observingChannels`); tanpa langganan, tidak ada yang perlu di-re-join.
 * 2) Sinyal diteruskan ke langganan billing lewat flow; kanal lain tidak menerima sinyal
 *    apa pun (mekanisme re-join hidup DI DALAM langganan billing — lihat
 *    [SupabaseRepository.observeBillingChanges] `rejoinSignal`).
 * 3) Di level repository: rotasi JWT mengirim sinyal re-join TANPA membatalkan job listener
 *    (identitas job tetap) dan tanpa mengaktifkan kembali polling fallback.
 *
 * Urutan leave → tunggu konfirmasi → join ulang diuji lewat E2E perangkat (evidence logcat),
 * karena membutuhkan server Realtime sungguhan.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RealtimeBillingPartialRejoinTest {

    private fun newRepo(): BmaxRepository {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return BmaxRepository(context)
    }

    @Test
    fun `sinyal ditolak saat tidak ada loop kanal yang hidup`() {
        val repo = newRepo()
        assertFalse(repo.realtimeManager.requestBillingChannelRejoin("tanpa loop observeChannels"))
        assertEquals(0L, repo.realtimeManager.billingRejoinSignalForTest())
    }

    @Test
    fun `sinyal re-join menaikkan penanda dan terbaca oleh langganan billing`() = runBlocking {
        val repo = newRepo()
        repo.realtimeManager.setObservingChannelsForTest(true)
        // Langganan billing mendengarkan sinyal lewat flow (seperti observeBillingChanges).
        val seen = launch {
            withTimeout(5_000) { repo.realtimeManager.billingRejoinSignalFlowForTest().first { it > 0L } }
        }
        assertTrue(repo.realtimeManager.requestBillingChannelRejoin("rotasi JWT uji"))
        assertEquals(1L, repo.realtimeManager.billingRejoinSignalForTest())
        seen.join() // tidak time-out = sinyal benar-benar sampai ke kolektor kanal billing
    }

    @Test
    fun `rotasi JWT mengirim sinyal re-join tanpa membatalkan job listener`() {
        val repo = newRepo()
        val job = SupervisorJob()
        val joinedAt = System.currentTimeMillis() - 5_000L
        repo.injectRealtimeJobForTest(job, joinedAt)
        repo.simulateRealtimeConnectedForTest()
        // Simulasikan loop observeChannels hidup (di produksi: kanal billing tersambung).
        repo.realtimeManager.setObservingChannelsForTest(true)

        repo.simulateSessionRefreshForTest(joinedAt + 1_000L)
        repo.rejoinRealtimeIfTokenRotated()

        assertEquals("satu sinyal re-join billing", 1L, repo.realtimeManager.billingRejoinSignalForTest())
        assertSame("job listener tidak diganti", job, repo.realtimeListenerJobForTest())
        assertTrue("job listener tetap aktif", repo.realtimeListenerJobActiveForTest())
        assertTrue("usia kanal billing di-reset", repo.realtimeStartedAtForTest() > joinedAt)
        assertTrue("fallback polling tidak diaktifkan", repo.realtimeStatusConnected.value)
    }
}
