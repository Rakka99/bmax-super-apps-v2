package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.BmaxRepository
import com.example.data.repository.PaidInquiryEvent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Kontrak nama pada status LUNAS (role BILLER):
 *
 * 1) `displayName` SELALU memakai nama asli pelanggan; bila nama belum terpetakan,
 *    memakai IDPEL — UUID `billings.customer_id` TIDAK PERNAH tampil sebagai nama.
 * 2) Event yang masuk lewat feed tanpa nama (cache belum hangat, sesi tanpa backend)
 *    TIDAK diisi UUID sebagai nama; `customerName` tetap kosong dan `displayName`
 *    jatuh ke IDPEL/"Pelanggan".
 *
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PaidInquiryNameDisplayTest {

    private val uuid = "674eaed1-e700-433c-b31b-3b9efad54acd"

    @Test
    fun `display name memakai nama pelanggan bila tersedia`() {
        val event = PaidInquiryEvent(
            customerId = uuid,
            displayId = "535110734900",
            customerName = "EMAN SULAEMAN"
        )
        assertEquals("EMAN SULAEMAN", event.displayName)
    }

    @Test
    fun `display name jatuh ke idpel bukan uuid`() {
        val event = PaidInquiryEvent(customerId = uuid, displayId = "535110734900", customerName = "")
        assertEquals("IDPEL dipakai saat nama belum ada", "535110734900", event.displayName)
        assertFalse("UUID tidak boleh menjadi nama tampilan", event.displayName.contains('-'))
    }

    @Test
    fun `display name tanpa nama dan tanpa idpel tetap aman`() {
        val event = PaidInquiryEvent(customerId = uuid, displayId = "", customerName = "")
        assertEquals("Pelanggan", event.displayName)
        assertFalse(event.displayName.contains(uuid))
    }

    @Test
    fun `feed tanpa nama tidak pernah mengisi nama dengan uuid`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = BmaxRepository(context)

        repo.mergePaidInquiryEvents(
            listOf(
                PaidInquiryEvent(
                    customerId = uuid,
                    displayId = "",
                    customerName = "",
                    amount = 1000L,
                    dateLabel = "01 Okt 2026",
                    timeLabel = "10:00",
                    timestampMs = 10_000_000L
                )
            )
        )

        val event = repo.recentPaidInquiries.value.single()
        assertTrue("nama harus tetap kosong saat tidak bisa dipetakan (bukan UUID)",
            event.customerName.isBlank())
        assertFalse("nama tampilan tidak boleh berupa UUID",
            event.displayName.contains('-') && event.displayName.contains(uuid))
        assertEquals("tanpa nama & tanpa IDPEL → label aman", "Pelanggan", event.displayName)
    }
}
