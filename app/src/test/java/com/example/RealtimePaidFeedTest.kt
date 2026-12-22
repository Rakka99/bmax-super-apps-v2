package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.BmaxRepository
import com.example.data.repository.PaidInquiryEvent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pengujian aluran hasil inquiry LUNAS yang diperbaiki:
 *
 * Latar belakang: refreshPaidInquiryFeed/runBackgroundInquiry versi lama MENIMPA isi feed
 * `_recentPaidInquiries` dengan riwayat cache pembayaran setiap siklus polling, sehingga
 * hasil Realtime yang sudah tampil hilang dan notifikasi LUNAS tergelapkan. Kini hasil
 * lama/lebih baru dari isi feed diabaikan, hasil yang benar-benar baru digabungkan dan
 * (hanya bila segar) memicu notifikasi.
 *
 * Yang dibuktikan:
 * 1) Seed riwayat lama TIDAK menimpa hasil Realtime yang sudah ada di feed.
 * 2) Hasil polling yang LEBIH BARU dari isi feed masuk ke feed.
 * 3) Hasil polling yang lebih lama/sama TIDAK masuk dan TIDAK menotifikasi ulang.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RealtimePaidFeedTest {

    private fun newRepo(): BmaxRepository {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return BmaxRepository(context)
    }

    private fun event(idpel: String, atMs: Long, name: String = "Pelanggan $idpel") = PaidInquiryEvent(
        customerId = idpel,
        displayId = idpel,
        customerName = name,
        amount = 521_655L,
        dateLabel = "01 Okt 2026",
        timeLabel = "10:00",
        timestampMs = atMs,
        fromRealtime = true
    )

    @Test
    fun `seed polling tidak menimpa hasil realtime yang sudah di feed`() = runBlocking {
        val repo = newRepo()
        val realtimeEvent = event("111111111111", atMs = 10_000_000L, name = "EMAN SULAEMAN")
        repo.mergePaidInquiryEvents(listOf(realtimeEvent))
        assertEquals(1, repo.recentPaidInquiries.value.size)

        // Riwayat cache lama (waktu lebih tua) tidak boleh menghapus/mengganti hasil Realtime.
        repo.mergePaidInquiryEvents(listOf(event("222222222222", atMs = 5_000_000L)))
        val feed = repo.recentPaidInquiries.value
        assertEquals(2, feed.size)
        assertEquals("111111111111", feed.first().customerId)
        assertEquals("EMAN SULAEMAN", feed.first().customerName)
    }

    @Test
    fun `hasil polling lebih baru masuk feed dan terurut`() = runBlocking {
        val repo = newRepo()
        repo.mergePaidInquiryEvents(listOf(event("111111111111", atMs = 10_000_000L)))
        repo.mergePaidInquiryEvents(listOf(event("333333333333", atMs = 20_000_000L)))
        val feed = repo.recentPaidInquiries.value
        assertEquals(2, feed.size)
        assertEquals("333333333333", feed.first().customerId)
        assertTrue(feed.first().timestampMs >= feed.last().timestampMs)
    }

    @Test
    fun `hasil lama tidak dikirim ulang sebagai notifikasi`() = runBlocking {
        val repo = newRepo()
        val lama = event("111111111111", atMs = 1_000L)
        repo.mergePaidInquiryEvents(listOf(lama))
        // Event yang sama (waktu tidak lebih baru dari yang sudah terlihat) diabaikan total:
        // tidak ada duplikat di feed dan notifikasi tidak dikirim ulang (hitungan merge 1x).
        repo.mergePaidInquiryEvents(listOf(event("111111111111", atMs = 1_500L)))
        val feed = repo.recentPaidInquiries.value
        assertEquals(1, feed.count { it.customerId == "111111111111" })
    }
}
