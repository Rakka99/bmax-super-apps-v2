package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.BmaxRepository
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pengujian kebijakan anti-macet listener Realtime ([BmaxRepository.kickRealtimeIfStalled]).
 *
 * Latar belakang: subscribe Realtime bisa menggantung TANPA exception (socket setengah mati /
 * sesi belum siap) sehingga job reconnect tampak "aktif" tapi diam selamanya — di layar
 * Sinkronisasi tampil "Kanal Realtime status tagihan: Belum tersambung" walau ping backend OK.
 *
 * Yang dibuktikan:
 * 1) Tanpa job aktif → tidak ada yang bisa dikick (false).
 * 2) Job muda (belum melewati ambang) → TIDAK dikick (menjaga job yang sedang connect normal).
 * 3) Job tua yang belum pernah tersambung → DIKICK dan job baru di-start.
 * 4) Setelah status tersambung → kick tidak melakukan apa-apa (job yang sehat dilindungi).
 *
 * Kontras ambang sengaja dipaksa kecil (1 ms) supaya test deterministik tanpa tidur nyata.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RealtimeStallKickTest {

    private fun newRepo(): BmaxRepository {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return BmaxRepository(context)
    }

    @Test
    fun `kick tanpa job aktif tidak melakukan apa-apa`() {
        val repo = newRepo()
        assertFalse(repo.kickRealtimeIfStalled(stallThresholdMs = 1L))
    }

    @Test
    fun `kick job muda tidak me-restart`() = runBlockingTest {
        val repo = newRepo()
        repo.startRealtimeBillingStatus()
        // Job baru saja di-start: usia jauh di bawah ambang produksi (15 dtk) sehingga
        // panggilan dengan ambang default TIDAK boleh mengganggunya.
        assertFalse(repo.kickRealtimeIfStalled())
        // Job tetap hidup (tidak dibatalkan oleh kick yang no-op).
        assertTrue(realtimeJobActive(repo))
    }

    @Test
    fun `kick job tua yang belum tersambung me-restart job`() = runBlockingTest {
        val repo = newRepo()
        repo.startRealtimeBillingStatus()
        assertTrue(realtimeJobActive(repo))
        // Ambang 0 ms: usia berapa pun dianggap stall (deterministik — clock JVM Windows
        // bisa kasar hingga belasan ms, jadi ambang 1 ms rawan flaky saat kick dipanggil
        // di tick jam yang sama dengan start). Di environment JVM tanpa socket Supabase
        // terkonfigurasi penuh, job tidak akan pernah mencapai status tersambung, sehingga
        // kick HARUS menganggapnya menggantung.
        assertTrue(repo.kickRealtimeIfStalled(stallThresholdMs = 0L))
        // Job baru harus aktif kembali setelah restart.
        assertTrue(realtimeJobActive(repo))
    }

    @Test
    fun `kick ditolak saat status sudah tersambung`() = runBlockingTest {
        val repo = newRepo()
        repo.startRealtimeBillingStatus()
        // Simulasikan kanal tersambung (state yang sama di-set callback onConnected).
        repo.simulateRealtimeConnectedForTest()
        // Job tua sekalipun tidak boleh dikick ketika status menyatakan tersambung.
        assertFalse(repo.kickRealtimeIfStalled(stallThresholdMs = 1L))
        assertTrue(realtimeJobActive(repo))
    }

    private fun realtimeJobActive(repo: BmaxRepository): Boolean =
        repo.realtimeListenerJobActiveForTest()

    private fun runBlockingTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
}
