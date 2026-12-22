package com.example

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.BroadcastNotice
import com.example.data.repository.appendBroadcastNotice
import com.example.util.BroadcastNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Pengujian jalur BROADCAST Android:
 * 1) id notifikasi stabil per baris `user_notifications` (event kembar tidak menggandakan).
 * 2) antrean overlay menolak duplikat dan dibatasi agar tidak menumpuk.
 * 3) channel broadcast memakai IMPORTANCE_HIGH (heads-up + suara + getar).
 * 4) dedup pengiriman notifikasi bekerja.
 * 5) intent ketukan membawa id broadcast + id notifikasi untuk deep link inbox.
 *
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BroadcastDeliveryTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `id notifikasi broadcast deterministik per notification id`() {
        val a = BroadcastNotifier.notificationIdFor("notif-1")
        val b = BroadcastNotifier.notificationIdFor(" notif-1 ")
        val c = BroadcastNotifier.notificationIdFor("notif-2")

        assertEquals("id sama untuk notifikasi yang sama", a, b)
        assertNotEquals("notifikasi berbeda tidak boleh saling menimpa", a, c)
    }

    @Test
    fun `antrean overlay menolak duplikat dan membatasi ukuran`() {
        var queue = emptyList<BroadcastNotice>()
        queue = appendBroadcastNotice(queue, notice("1"))
        queue = appendBroadcastNotice(queue, notice("1"))
        assertEquals("event kembar tidak boleh tampil dua kali", 1, queue.size)

        repeat(10) { index ->
            queue = appendBroadcastNotice(queue, notice("n$index"))
        }
        assertTrue("antrean overlay tidak boleh tumbuh tanpa batas", queue.size <= 5)
        assertEquals("n9", queue.last().notificationId)
    }

    @Test
    fun `channel broadcast dibuat high importance`() {
        BroadcastNotifier.ensureChannel(context)
        val manager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = manager.getNotificationChannel(BroadcastNotifier.CHANNEL_ID)

        assertNotNull("channel broadcast harus dibuat", channel)
        assertEquals(
            "broadcast harus heads-up + suara + getar",
            NotificationManager.IMPORTANCE_HIGH,
            channel.importance
        )
    }

    @Test
    fun `dedup notifikasi mencegah pengiriman ganda`() {
        BroadcastNotifier.resetDedupForTest()

        assertTrue(BroadcastNotifier.firstSendForTest("broadcast-1"))
        assertFalse(BroadcastNotifier.firstSendForTest("broadcast-1"))
        assertTrue(BroadcastNotifier.firstSendForTest("broadcast-2"))
    }

    @Test
    fun `intent notifikasi membawa id broadcast dan notifikasi`() {
        val pending = BroadcastNotifier.contentIntent(context, "b-1", "n-1")
        assertNotNull("intent ketukan harus tersedia", pending)

        val saved = Shadows.shadowOf(pending).savedIntent
        assertTrue(
            saved.getBooleanExtra(BroadcastNotifier.EXTRA_OPEN_BROADCAST, false)
        )
        assertEquals("b-1", saved.getStringExtra(BroadcastNotifier.EXTRA_BROADCAST_ID))
        assertEquals("n-1", saved.getStringExtra(BroadcastNotifier.EXTRA_NOTIFICATION_ID))
    }

    private fun notice(id: String) = BroadcastNotice(
        notificationId = id,
        broadcastId = "b-$id",
        title = "T-$id",
        message = "M-$id",
        createdAt = "2026-12-09T00:00:00Z"
    )
}
