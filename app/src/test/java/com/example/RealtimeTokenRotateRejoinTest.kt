package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.BmaxRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pengujian re-join kanal Realtime setelah sesi/JWT diperbarui
 * ([BmaxRepository.rejoinRealtimeIfTokenRotated]).
 *
 * Latar belakang: kanal yang join dengan JWT lama tetap tampak "tersambung" (heartbeat
 * websocket hidup, status SUBSCRIBED) tetapi server bisa berhenti mengirim event setelah
 * token kedaluwarsa — notifikasi LUNAS diam tanpa indikasi gangguan. Kebijakan yang diuji:
 *
 * 1) Token TIDAK lebih baru dari kanal → tidak re-join (kanal sehat dilindungi).
 * 2) Token lebih baru SETELAH kanal join + kanal tersambung → RE-JOIN nyata dengan usia
 *    kanal billing di-reset, TANPA membatalkan job listener: rotasi JWT hanya membangun
 *    ulang kanal billing, bukan ketiga kanal sekaligus (churn dipangkas).
 * 3) Setelah re-join, token tidak lagi lebih baru dari kanal baru → tidak re-join lagi
 *    (tidak ada loop restart).
 * 4) Kanal belum tersambung (loop reconnect berjalan) → tidak re-join paksa; join
 *    berikutnya otomatis memakai JWT segar.
 *
 * Semua kasus memakai job palsu yang disuntik ([BmaxRepository.injectRealtimeJobForTest])
 * supaya deterministik: job realtime asli di lingkungan Robolectric menimpa status
 * koneksi secara asinkron sehingga jalur ini tidak bisa diuji tanpa injeksi.
 *
 * Isolasi sinyal re-join billing pada level manager (kanal notifikasi & audit tetap hidup)
 * diuji terpisah di [RealtimeBillingPartialRejoinTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RealtimeTokenRotateRejoinTest {

    private fun newRepo(): BmaxRepository {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return BmaxRepository(context)
    }

    /** Suntik job aktif dengan usia kanal [ageMs] lalu (timestamps relatif jam sistem). */
    private fun injectChannel(repo: BmaxRepository, ageMs: Long): Long {
        val startedAt = System.currentTimeMillis() - ageMs
        repo.injectRealtimeJobForTest(SupervisorJob(), startedAt)
        return startedAt
    }

    @Test
    fun `token lama (tidak lebih baru dari kanal) tidak memicu re-join`() {
        val repo = newRepo()
        val joinedAt = injectChannel(repo, ageMs = 5_000L)
        repo.simulateRealtimeConnectedForTest()
        // Refresh pada saat yang sama dengan join: bukan rotasi setelah join.
        repo.simulateSessionRefreshForTest(joinedAt)
        repo.rejoinRealtimeIfTokenRotated()
        assertEquals(joinedAt, repo.realtimeStartedAtForTest())
    }

    @Test
    fun `token lebih baru dari kanal memicu re-join dan reset usia kanal`() {
        val repo = newRepo()
        val job: Job = SupervisorJob()
        val joinedAt = System.currentTimeMillis() - 5_000L
        repo.injectRealtimeJobForTest(job, joinedAt)
        repo.simulateRealtimeConnectedForTest()
        // JWT diperbarui SETELAH kanal join → kanal billing harus re-join dengan token segar.
        repo.simulateSessionRefreshForTest(joinedAt + 1_000L)
        repo.rejoinRealtimeIfTokenRotated()
        val newJoinedAt = repo.realtimeStartedAtForTest()
        assertTrue("usia kanal billing harus reset (re-join nyata)", newJoinedAt > joinedAt)
        // CHURN DIPANGKAS: job listener TIDAK dibatalkan/diganti — kanal notifikasi & audit
        // inquiry tidak ikut putus (dulu restart penuh membatalkan job yang sama).
        assertSame("job listener tidak boleh diganti saat re-join", job, repo.realtimeListenerJobForTest())
        assertTrue(repo.realtimeListenerJobActiveForTest())
    }

    @Test
    fun `re-join tidak berulang setelah kanal baru terbentuk`() {
        val repo = newRepo()
        val joinedAt = injectChannel(repo, ageMs = 5_000L)
        repo.simulateRealtimeConnectedForTest()
        repo.simulateSessionRefreshForTest(joinedAt + 1_000L)
        repo.rejoinRealtimeIfTokenRotated()
        val afterFirstRejoin = repo.realtimeStartedAtForTest()
        assertTrue(afterFirstRejoin > joinedAt)
        // Kanal baru di-join SETELAH refresh: token tidak lebih baru dari kanal → no-op.
        repo.simulateSessionRefreshForTest(afterFirstRejoin - 1L)
        repo.rejoinRealtimeIfTokenRotated()
        assertEquals(afterFirstRejoin, repo.realtimeStartedAtForTest())
    }

    @Test
    fun `kanal belum tersambung tidak di-re-join oleh kebijakan ini`() {
        val repo = newRepo()
        val joinedAt = injectChannel(repo, ageMs = 5_000L)
        // TANPA simulateRealtimeConnectedForTest: loop reconnect yang menangani join ulang
        // dengan JWT segar; re-join paksa justru bisa memutus attempt yang sedang jalan.
        repo.simulateSessionRefreshForTest(joinedAt + 1_000L)
        repo.rejoinRealtimeIfTokenRotated()
        assertEquals(joinedAt, repo.realtimeStartedAtForTest())
        assertTrue(repo.realtimeListenerJobActiveForTest())
    }
}
