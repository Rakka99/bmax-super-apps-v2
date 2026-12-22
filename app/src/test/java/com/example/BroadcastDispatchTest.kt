package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.BmaxRepository
import com.example.data.repository.NotificationDto
import com.example.util.BackgroundReliability
import com.example.util.BroadcastNotifier
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Pengujian jalur repository untuk pesan BROADCAST:
 * 1) aplikasi foreground  overlay in-app diisi tepat satu kali walau event kembar;
 * 2) aplikasi background  notifikasi Android diterbitkan (bukan overlay);
 * 3) isi pesan/entity mengikuti baris `user_notifications` asli.
 *
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BroadcastDispatchTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        BackgroundReliability.setAppInForeground(false)
    }

    @Test
    fun `foreground mengisi overlay sekali dan menolak event kembar`() = runBlocking {
        BroadcastNotifier.resetDedupForTest()
        BackgroundReliability.setAppInForeground(true)
        val repository = BmaxRepository(context)
        repository.clearBroadcastNotices()

        val dto = notification(id = "test-overlay-1")
        repository.handleRealtimeNotification(dto)
        repository.handleRealtimeNotification(dto)

        val notices = repository.broadcastNotices.value
        assertEquals("event kembar tidak boleh tampil dua kali", 1, notices.size)
        assertEquals("b-test-overlay-1", notices[0].broadcastId)
        assertEquals("Judul broadcast uji", notices[0].title)
        assertEquals("Pesan broadcast uji", notices[0].message)
    }

    @Test
    fun `background menerbitkan notifikasi android broadcast`() = runBlocking {
        BroadcastNotifier.resetDedupForTest()
        Shadows.shadowOf(context as Application)
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        BackgroundReliability.setAppInForeground(false)
        val repository = BmaxRepository(context)
        repository.clearBroadcastNotices()

        val dto = notification(
            id = "test-notif-1",
            title = "Notifikasi uji background",
            message = "Isi notifikasi background"
        )
        repository.handleRealtimeNotification(dto)

        assertTrue(
            "overlay tidak boleh diisi saat aplikasi di latar belakang",
            repository.broadcastNotices.value.isEmpty()
        )

        val manager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notifications = Shadows.shadowOf(manager).allNotifications
        assertTrue(
            "notifikasi broadcast harus terbit di shade",
            notifications.any {
                it.extras.getCharSequence("android.title")?.toString() == "Notifikasi uji background"
            }
        )
    }

    private fun notification(
        id: String,
        title: String = "Judul broadcast uji",
        message: String = "Pesan broadcast uji"
    ) = NotificationDto(
        id = id,
        user_id = "user-test",
        type = "BROADCAST",
        title = title,
        message = message,
        entity_type = "broadcast",
        entity_id = "b-$id",
        read_at = null,
        created_at = "2026-12-09T00:00:00Z"
    )
}
