package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.realtime.RealtimeManager
import com.example.data.repository.SupabaseRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowNetwork

/**
 * V16 LANJUTAN — transisi offline realtime harus SELALU tercatat.
 *
 * Latar: pada outage E2E #3 (5 Okt, device `ed2ec207`) baris
 * `REALTIME_DISCONNECTED jaringan perangkat hilang; kanal ditutup` tidak muncul karena
 * `onLost` mengecek `isNetworkOnline()` sekali-jalan; saat teardown radio membuat
 * `activeNetwork` masih terisi, event hilang diam-diam (transisi offline tidak tercatat).
 *
 * Perbaikan di [RealtimeManager.createNetworkCallback]:
 *  - Fast path: probe langsung offline → `markOffline()` seketika (perilaku lama).
 *  - Race: probe masih "online" padahal `onLost` datang → konfirmasi ulang +500 ms di
 *    main handler; bila jaringan benar-benar mati, transisi TETAP tercatat.
 *  - `onAvailable` dan `stop()` membatalkan konfirmasi tertunda; `onLost` ganda tidak
 *    menduplikasi log.
 *
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RealtimeNetworkLostRaceTest {

    private lateinit var manager: RealtimeManager
    private lateinit var callback: ConnectivityManager.NetworkCallback
    private val lostNetwork: Network = ShadowNetwork.newInstance(101)
    private val availNetwork: Network = ShadowNetwork.newInstance(102)

    /** Pesan log BMAX-REALTIME yang tercatat Robolectric (tanpa prefiks token ganda). */
    private fun logs(): List<String> =
        ShadowLog.getLogs().filter { it.tag == "BMAX-REALTIME" }.map { it.msg }

    private fun offlineLogCount(): Int =
        logs().count { it.startsWith("REALTIME_DISCONNECTED jaringan perangkat hilang") }

    @Before
    fun setUp() {
        ShadowLog.reset()
        manager = RealtimeManager(
            ApplicationProvider.getApplicationContext<Context>(),
            SupabaseRepository()
        )
        // Probe dikendalikan tes: Robolectric tidak punya jaringan aktif bawaan, sehingga
        // tanpa probe ini start() akan menganggap perangkat offline sejak awal.
        manager.setNetworkOnlineProbeForTest { true }
        manager.start()
        callback = manager.networkCallbackForTest()
    }

    // ----------------------------------------------------------------------------------
    // 1) FAST PATH: probe langsung offline → markOffline seketika (perilaku lama).
    // ----------------------------------------------------------------------------------
    @Test
    fun `onLost dengan probe offline langsung mencatat transisi`() {
        manager.setNetworkOnlineProbeForTest { false }

        callback.onLost(lostNetwork)

        assertFalse("networkUp harus false", manager.networkUpForTest())
        assertEquals(
            "state harus DISCONNECTED",
            RealtimeManager.State.DISCONNECTED,
            manager.state.value
        )
        assertFalse("tidak boleh ada konfirmasi tertunda", manager.offlineConfirmPendingForTest())
        assertEquals("log offline harus tercatat tepat 1x", 1, offlineLogCount())
        assertTrue(
            "sinyal reconnect 'network lost' harus dikirim",
            logs().any { it.startsWith("REALTIME_RECONNECT sinyal reconnect: network lost") }
        )
    }

    // ----------------------------------------------------------------------------------
    // 2) RACE: probe masih "online" saat onLost → konfirmasi ulang +500 ms tetap
    //    mencatat transisi offline (bug lama: event hilang diam-diam).
    // ----------------------------------------------------------------------------------
    @Test
    fun `onLost saat probe masih online tetap tercatat lewat konfirmasi ulang`() {
        callback.onLost(lostNetwork) // probe masih true (race teardown radio)

        assertTrue(
            "konfirmasi ulang harus dijadwalkan",
            manager.offlineConfirmPendingForTest()
        )
        assertFalse(
            "belum boleh ditandai offline sebelum konfirmasi",
            logs().any { it.startsWith("REALTIME_DISCONNECTED jaringan perangkat hilang") }
        )

        // Teardown selesai selama jeda 500 ms: probe kini melapor offline.
        manager.setNetworkOnlineProbeForTest { false }
        // Maju melewati jeda konfirmasi (idle() tanpa maju waktu tidak menjalankan
        // tugas postDelayed yang belum jatuh tempo).
        shadowOf(Looper.getMainLooper()).runToEndOfTasks()

        assertFalse("konfirmasi tertunda harus selesai", manager.offlineConfirmPendingForTest())
        assertFalse("networkUp harus false setelah konfirmasi", manager.networkUpForTest())
        assertEquals(
            "state harus DISCONNECTED setelah konfirmasi",
            RealtimeManager.State.DISCONNECTED,
            manager.state.value
        )
        assertEquals(
            "transisi offline HARUS tercatat walau probe telat",
            1,
            offlineLogCount()
        )
    }

    // ----------------------------------------------------------------------------------
    // 3) DEDUP: onLost ganda tidak menduplikasi log offline.
    // ----------------------------------------------------------------------------------
    @Test
    fun `onLost ganda tidak menduplikasi log offline`() {
        manager.setNetworkOnlineProbeForTest { false }

        callback.onLost(lostNetwork)
        callback.onLost(lostNetwork)

        assertEquals("log offline harus tepat 1x", 1, offlineLogCount())
        assertFalse(manager.offlineConfirmPendingForTest())
    }

    // ----------------------------------------------------------------------------------
    // 4) PEMBATALAN: jaringan kembali membatalkan konfirmasi tertunda — tidak boleh
    //    menyala offline sesudah pemulihan (penanda basi).
    // ----------------------------------------------------------------------------------
    @Test
    fun `onAvailable membatalkan konfirmasi offline yang tertunda`() {
        callback.onLost(lostNetwork) // probe masih online → konfirmasi tertunda
        assertTrue(manager.offlineConfirmPendingForTest())

        callback.onAvailable(availNetwork)
        assertFalse(
            "konfirmasi harus dibatalkan saat jaringan kembali",
            manager.offlineConfirmPendingForTest()
        )

        shadowOf(Looper.getMainLooper()).runToEndOfTasks()

        assertEquals(
            "tidak boleh ada log offline setelah jaringan kembali",
            0,
            offlineLogCount()
        )
        assertTrue("networkUp harus true", manager.networkUpForTest())
    }

    // ----------------------------------------------------------------------------------
    // 5) PEMBATALAN: stop() (logout/tutup sesi) membatalkan konfirmasi tertunda.
    // ----------------------------------------------------------------------------------
    @Test
    fun `stop membatalkan konfirmasi offline yang tertunda`() {
        callback.onLost(lostNetwork)
        assertTrue(manager.offlineConfirmPendingForTest())

        manager.stop()
        shadowOf(Looper.getMainLooper()).runToEndOfTasks()

        assertEquals(
            "stop() tidak boleh memicu log 'jaringan perangkat hilang' (beda pesan dari log stop)",
            0,
            offlineLogCount()
        )
        assertFalse(manager.offlineConfirmPendingForTest())
    }
}
