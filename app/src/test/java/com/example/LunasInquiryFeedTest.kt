package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.CustomerEntity
import com.example.data.repository.BmaxRepository
import com.example.data.repository.SupabaseRepository
import com.example.util.LunasStatusNotifier
import com.example.util.LunasTimeFormat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/**
 * Pengujian widget "Aktivitas Terbaru" (hasil inquiry status LUNAS) dan format waktunya.
 *
 * Yang dibuktikan:
 * 1) Stempel waktu dari server, cache, maupun epoch dinormalkan menjadi tanggal + jam yang sama.
 * 2) Event Realtime `billings.status = PAID` menambah satu baris feed dengan identitas pelanggan
 *    serta nominal RPTAG dari cache — dan hanya untuk pelanggan milik scope sesi.
 * 3) Event UNPAID atau pelanggan di luar cache TIDAK menambah baris (tidak ada kebocoran data).
 * 4) Id notifikasi stabil per pelanggan (status terbaru menimpa yang lama).
 *
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LunasInquiryFeedTest {

    private fun entity(
        idpel: String,
        serverId: String,
        isPaid: Boolean = false,
        billAmount: Long = 26_797L
    ) = CustomerEntity(
        id = idpel,
        serverId = serverId,
        name = "N-$idpel",
        address = "A-$idpel",
        meterNumber = "",
        tariff = "R1",
        power = "900 VA",
        customerGroup = "",
        type = "Pasca Bayar",
        status = "ACTIVE",
        billerId = "53511.wildan",
        billerName = "RAHMAT KARDIAT",
        category = "Preventif",
        billAmount = billAmount,
        penaltyAmount = 0L,
        billPeriod = "202609",
        dueDate = "-",
        isPaid = isPaid
    )

    private fun seed(context: Context, billAmount: Long = 26_797L): BmaxRepository {
        val db = AppDatabase.getInstance(context)
        runBlocking {
            db.customerDao().insertAll(
                listOf(entity("535110966391", "uuid-a", billAmount = billAmount))
            )
        }
        return BmaxRepository(context)
    }

    private fun localMillis(year: Int, month0: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance().apply {
            timeZone = TimeZone.getDefault()
            set(year, month0, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun `stempel waktu server cache dan epoch menghasilkan label sama`() {
        val millis = localMillis(2026, Calendar.SEPTEMBER, 24, 10, 42)
        val expectedDate = "24 Sep 2026"
        val expectedTime = "10:42"

        assertEquals(expectedDate, LunasTimeFormat.dateLabel(null, millis))
        assertEquals(expectedTime, LunasTimeFormat.timeLabel(null, millis))

        // ISO dari server (dengan akhiran Z / offset) dan bentuk cache lokal harus dikenali.
        assertNotNull(LunasTimeFormat.parseMillis("2026-09-24T10:42:00Z"))
        assertNotNull(LunasTimeFormat.parseMillis("2026-09-24T10:42:00+07:00"))
        assertNotNull(LunasTimeFormat.parseMillis("2026-09-24 10:42:00"))
        assertNotNull(LunasTimeFormat.parseMillis("2026-09-24 10:42"))

        // Stempel berzona harus diterjemahkan sebagai INSTANT (UTC server tidak boleh tampil
        // sebagai jam lokal yang salah), sedangkan waktu tanpa zona dianggap waktu perangkat.
        val utcMillis = LunasTimeFormat.parseMillis("2026-09-24T05:00:00+00:00")!!
        assertEquals("zona +00:00 harus setara Z",
            java.time.Instant.parse("2026-09-24T05:00:00Z").toEpochMilli(), utcMillis)
        assertEquals("waktu tanpa zona dibaca pada zona perangkat", millis,
            LunasTimeFormat.parseMillis("2026-09-24 10:42:00"))
        assertEquals("+07:00 pada jam 10:42 sama dengan 03:42 UTC",
            java.time.Instant.parse("2026-09-24T03:42:00Z").toEpochMilli(),
            LunasTimeFormat.parseMillis("2026-09-24T10:42:00+07:00"))
        // Label akhir selalu dirender pada zona perangkat — instant 05:00 UTC harus menjadi
        // jam lokal yang setara, bukan 05:00 apa adanya.
        assertEquals(
            java.time.Instant.ofEpochMilli(utcMillis)
                .atZone(java.time.ZoneId.systemDefault())
                .toLocalDate()
                .let { java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy", java.util.Locale("id", "ID")).format(it) },
            LunasTimeFormat.dateLabel(null, utcMillis)
        )
        // Epoch detik & milidetik juga diterima.
        assertEquals(millis / 1000L * 1000L, LunasTimeFormat.parseMillis((millis / 1000L).toString()))
        assertEquals(millis, LunasTimeFormat.parseMillis(millis.toString()))

        // Nilai kosong/tak dikenal tidak pernah menjadi tanggal palsu: pemanggil memakai waktu kini.
        assertNull(LunasTimeFormat.parseMillis(null))
        assertNull(LunasTimeFormat.parseMillis(""))
        assertNull(LunasTimeFormat.parseMillis("-"))
        assertNull(LunasTimeFormat.parseMillis("bukan-tanggal"))
        assertEquals(
            "24 Sep 2026 • 10:42",
            LunasTimeFormat.dateTimeLabel(null, millis)
        )
    }

    @Test
    fun `id notifikasi stabil per pelanggan dan berbeda antar pelanggan`() {
        val a1 = LunasStatusNotifier.notificationIdFor("535111191722")
        val a2 = LunasStatusNotifier.notificationIdFor(" 535111191722 ")
        val b = LunasStatusNotifier.notificationIdFor("535110966391")
        assertEquals("pelanggan sama harus memakai id yang sama", a1, a2)
        assertNotEquals("pelanggan berbeda harus punya id berbeda", a1, b)
        assertTrue("id harus bernilai non-negatif", a1 >= 0)
    }

    @Test
    fun `status PAID menambah baris aktivitas terbaru dengan tanggal dan jam`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(600)

        assertTrue("feed harus kosong sebelum ada event", repo.recentPaidInquiries.value.isEmpty())

        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(
                billingId = "bill-lunas",
                customerId = "uuid-a",
                period = "",
                status = "PAID"
            )
        )
        Thread.sleep(200)

        val feed = repo.recentPaidInquiries.value
        assertEquals("harus ada tepat satu hasil inquiry LUNAS", 1, feed.size)
        val event = feed.first()
        assertEquals("uuid-a", event.customerId)
        assertEquals("ID pelanggan yang ditampilkan berasal dari cache", "535110966391", event.displayId)
        assertEquals("nama dari cache perangkat", "N-535110966391", event.customerName)
        assertEquals("nominal memakai RPTAG (amount), bukan total denda", 26_797L, event.amount)
        assertTrue("label tanggal harus terisi", event.dateLabel.isNotBlank())
        assertTrue("label jam harus terisi", event.timeLabel.isNotBlank())
        assertTrue("baris berasal dari event Realtime", event.fromRealtime)

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `audit inquiry PAID mengisi aktivitas terbaru tanpa mengubah status tagihan`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(600)

        assertTrue("feed harus kosong sebelum ada audit", repo.recentPaidInquiries.value.isEmpty())

        repo.applyInquiryAuditEvent(
            SupabaseRepository.InquiryAuditRecord(
                id = "audit-paid",
                idpel = "535110966391",
                period = "202610",
                providerStatus = "PAID",
                validationStatus = "PAID",
                providerAmount = 26_797.0,
                lastQueriedAt = "2026-10-04T09:05:00Z"
            )
        )
        Thread.sleep(200)

        val feed = repo.recentPaidInquiries.value
        assertEquals("audit PAID harus mengisi tepat satu baris", 1, feed.size)
        val event = feed.first()
        assertEquals("uuid-a", event.customerId)
        assertEquals("535110966391", event.displayId)
        assertEquals("N-535110966391", event.customerName)
        assertEquals("nominal audit dipakai apa adanya", 26_797L, event.amount)
        assertTrue("tanggal audit harus terisi", event.dateLabel.isNotBlank())
        assertTrue("jam audit harus terisi", event.timeLabel.isNotBlank())
        assertTrue("baris berasal dari kanal Realtime", event.fromRealtime)

        val customer = repo.allCustomers.first().first { it.serverId == "uuid-a" }
        assertTrue(
            "kanal audit tidak boleh mengubah status tagihan",
            !customer.isPaid
        )

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `UNPAID dan pelanggan di luar cache tidak menambah aktivitas`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(600)

        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(customerId = "uuid-a", period = "", status = "UNPAID")
        )
        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(customerId = "uuid-asing", period = "", status = "PAID")
        )
        Thread.sleep(200)

        assertTrue(
            "hanya pelanggan lunas milik scope sesi yang boleh muncul",
            repo.recentPaidInquiries.value.isEmpty()
        )

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `audit PAID tanpa provider amount memakai nominal billing cache`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(400)

        repo.applyInquiryAuditEvent(
            SupabaseRepository.InquiryAuditRecord(
                id = "audit-no-amount",
                idpel = "535110966391",
                period = "202609",
                providerStatus = "PAID",
                validationStatus = "PAID_NO_AMOUNT",
                providerAmount = null,
                lastQueriedAt = "2026-10-04T09:05:00Z"
            )
        )
        Thread.sleep(200)

        val feed = repo.recentPaidInquiries.value
        assertEquals("satu hasil LUNAS", 1, feed.size)
        assertEquals(
            "nominal fallback diambil dari billing/cache, bukan Rp 0",
            26_797L,
            feed.first().amount
        )

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `audit dan billing untuk pelanggan periode sama hanya satu baris`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(400)

        // Audit lebih dulu: nominal provider kosong.
        repo.applyInquiryAuditEvent(
            SupabaseRepository.InquiryAuditRecord(
                id = "audit-first",
                idpel = "535110966391",
                period = "202609",
                providerStatus = "PAID",
                validationStatus = "PAID_NO_AMOUNT",
                providerAmount = null,
                lastQueriedAt = "2026-10-04T09:05:00Z"
            )
        )
        // Billing menyusul untuk pembayaran yang sama.
        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(
                billingId = "bill-same",
                customerId = "uuid-a",
                period = "202609",
                status = "PAID",
                amount = 26_797.0
            )
        )
        Thread.sleep(200)

        val feed = repo.recentPaidInquiries.value
        assertEquals("tidak boleh ada baris ganda", 1, feed.size)
        assertEquals("nominal billing tidak boleh kalah dari audit 0", 26_797L, feed.first().amount)

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `billing event memakai nominal payload saat cache belum bernominal`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context, billAmount = 0L)
        Thread.sleep(400)

        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(
                billingId = "bill-payload",
                customerId = "uuid-a",
                period = "202609",
                status = "PAID",
                amount = 45_000.0
            )
        )
        Thread.sleep(200)

        val feed = repo.recentPaidInquiries.value
        assertEquals(1, feed.size)
        assertEquals("payload amount dipakai sebelum cache kosong", 45_000L, feed.first().amount)

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `audit ulang tidak membuat baris kedua dan tidak menurunkan nominal`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(400)

        repo.applyInquiryAuditEvent(
            SupabaseRepository.InquiryAuditRecord(
                id = "audit-awal", idpel = "535110966391", period = "202609",
                providerStatus = "PAID", validationStatus = "PAID",
                providerAmount = 26_797.0, lastQueriedAt = "2026-10-04T09:05:00Z"
            )
        )
        repo.applyInquiryAuditEvent(
            SupabaseRepository.InquiryAuditRecord(
                id = "audit-ulang", idpel = "535110966391", period = "202609",
                providerStatus = "PAID", validationStatus = "PAID_NO_AMOUNT",
                providerAmount = null, lastQueriedAt = "2026-10-04T10:05:00Z"
            )
        )
        Thread.sleep(200)

        val feed = repo.recentPaidInquiries.value
        assertEquals("inquiry ulang bukan pembayaran baru", 1, feed.size)
        assertEquals("nominal awal tidak boleh diturunkan menjadi 0", 26_797L, feed.first().amount)

        repo.stopRealtimeBillingStatus()
    }
}
