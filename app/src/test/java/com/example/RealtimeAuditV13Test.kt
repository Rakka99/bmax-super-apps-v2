package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.CustomerEntity
import com.example.data.realtime.RealtimeManager
import com.example.data.repository.BmaxRepository
import com.example.data.repository.InquiryCycleDiagnostics
import com.example.data.repository.InquiryRunPhase
import com.example.data.repository.PaidInquiryEvent
import com.example.data.repository.SupabaseRepository
import com.example.util.LunasStatusNotifier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * AUDIT REALTIME v13 — pengujian kebijakan inti yang diminta:
 *
 * 1) PRIORITAS STATUS: LUNAS yang sudah TERVALIDASI (bukti audit inquiry/pembayaran)
 *    tidak boleh ditimpa UNPAID transien; event ditolak + konflik dicatat.
 * 2) KANAL AUDIT INQUIRY (`pitu_inquiry_audit`) TIDAK PERNAH menulis status tagihan —
 *    termasuk untuk ERROR provider / HTTP 400/408/429/5xx; ia hanya menandai bukti LUNAS
 *    saat validation_status = PAID / PAID_NO_AMOUNT.
 * 3) DEDUPLIKASI event (record ID + updated_at/last_queried + tipe + status) supaya event
 *    kembar tidak menggandakan efek (update Room / notifikasi / hitungan).
 * 4) STATE MACHINE notifikasi inquiry: fase PAID/WAITING/… tidak pernah menggantung di
 *    \"Menunggu hasil inquiry LUNAS…\".
 * 5) Id notifikasi backend DETERMINISTIK dari entity_id + type.
 *
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RealtimeAuditV13Test {

    private fun entity(idpel: String, serverId: String, isPaid: Boolean = false) = CustomerEntity(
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
        billAmount = 26_797L,
        penaltyAmount = 0L,
        billPeriod = "202610",
        dueDate = "-",
        isPaid = isPaid
    )

    private fun seed(context: Context): BmaxRepository {
        val db = AppDatabase.getInstance(context)
        runBlocking { db.customerDao().insertAll(listOf(entity("535110966391", "uuid-a"))) }
        return BmaxRepository(context)
    }

    // ----------------------------------------------------------------------------------
    // 1) PRIORITAS STATUS (LUNAS tervalidasi tidak ditimpa UNPAID transien)
    // ----------------------------------------------------------------------------------

    @Test
    fun `UNPAID ditolak bila ada bukti LUNAS tervalidasi`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(300)

        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(
                billingId = "bill-1", customerId = "uuid-a", period = "202610", status = "PAID"
            )
        )
        // Bukti kuat dari pipeline inquiry (audit provider menyatakan LUNAS tervalidasi).
        repo.markPaidValidated("uuid-a", "202610", source = "audit_inquiry_test")
        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(
                billingId = "bill-1", customerId = "uuid-a", period = "202610", status = "UNPAID"
            )
        )
        val rows = repo.allCustomers.first().associateBy { it.serverId }
        assertTrue("LUNAS tervalidasi tidak boleh ditimpa UNPAID", rows["uuid-a"]!!.isPaid)
        assertEquals("konflik harus tercatat", 1L, repo.realtimeConflicts.value)

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `UNPAID diterapkan bila tidak ada bukti validasi`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(300)

        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(customerId = "uuid-a", period = "202610", status = "PAID")
        )
        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(customerId = "uuid-a", period = "202610", status = "UNPAID")
        )
        val rows = repo.allCustomers.first().associateBy { it.serverId }
        assertFalse("tanpa bukti validasi, status kanonik server tetap berlaku", rows["uuid-a"]!!.isPaid)
        assertEquals("tidak boleh ada konflik palsu", 0L, repo.realtimeConflicts.value)

        repo.stopRealtimeBillingStatus()
    }

    // ----------------------------------------------------------------------------------
    // 2) KANAL AUDIT INQUIRY: tampilan saja, tidak pernah menulis status tagihan
    // ----------------------------------------------------------------------------------

    @Test
    fun `audit ERROR HTTP 400 tidak mengubah status tagihan`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(300)

        repo.applyInquiryAuditEvent(
            SupabaseRepository.InquiryAuditRecord(
                id = "audit-1", idpel = "535110966391", period = "202610",
                providerStatus = "ERROR", providerHttpStatus = 400,
                validationStatus = "ERROR", lastQueriedAt = "2026-10-04T09:00:00Z"
            )
        )
        val rows = repo.allCustomers.first().associateBy { it.serverId }
        assertFalse("ERROR provider tidak boleh melunasi tagihan", rows["uuid-a"]!!.isPaid)
        assertFalse("tidak ada bukti validasi dari ERROR", repo.isRecentlyValidatedPaid("535110966391", "202610"))
        assertEquals("feed audit menampilkan error", 1, repo.inquiryAuditFeed.value.size)
        assertEquals(
            SupabaseRepository.InquiryDisplayState.ERROR,
            repo.inquiryAuditFeed.value.first().display
        )
        assertTrue(
            "audit ERROR tidak boleh mengisi Aktivitas Terbaru",
            repo.recentPaidInquiries.value.isEmpty()
        )

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `audit PAID menandai validasi tetapi tidak menulis status tagihan`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(300)

        repo.applyInquiryAuditEvent(
            SupabaseRepository.InquiryAuditRecord(
                id = "audit-2", idpel = "535110966391", period = "202610",
                providerStatus = "PAID", validationStatus = "PAID",
                providerAmount = 26_000.0, lastQueriedAt = "2026-10-04T09:05:00Z"
            )
        )
        val rows = repo.allCustomers.first().associateBy { it.serverId }
        assertFalse("kanal audit TIDAK menulis status tagihan sendiri", rows["uuid-a"]!!.isPaid)
        assertTrue("bukti LUNAS tervalidasi tercatat", repo.isRecentlyValidatedPaid("535110966391", "202610"))
        assertTrue(
            "audit PAID harus mengisi Aktivitas Terbaru tanpa event billings",
            repo.recentPaidInquiries.value.isNotEmpty()
        )
        assertEquals(26_000L, repo.recentPaidInquiries.value.first().amount)

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `pemetaan status audit mengikuti kontrak`() {
        fun map(validation: String?, provider: String?, http: Int?) =
            SupabaseRepository.InquiryDisplayState.from(validation, provider, http)

        assertEquals(SupabaseRepository.InquiryDisplayState.VALID, map("VALID", null, 200))
        assertEquals(SupabaseRepository.InquiryDisplayState.PAID, map("PAID", null, 200))
        assertEquals(SupabaseRepository.InquiryDisplayState.PAID_NO_AMOUNT, map("PAID_NO_AMOUNT", null, 200))
        assertEquals(SupabaseRepository.InquiryDisplayState.ERROR, map("ERROR", null, 500))
        assertEquals(SupabaseRepository.InquiryDisplayState.REJECTED, map("REJECTED", null, 200))
        assertEquals(SupabaseRepository.InquiryDisplayState.UNPAID, map("UNPAID", null, 200))
        // HTTP transien tanpa status validasi yang jelas tetap dipetakan ERROR (bukan perubahan status).
        assertEquals(SupabaseRepository.InquiryDisplayState.ERROR, map(null, "ERROR", 408))
        assertEquals(SupabaseRepository.InquiryDisplayState.ERROR, map(null, "ERROR", 429))
        assertEquals(SupabaseRepository.InquiryDisplayState.ERROR, map(null, "ERROR", 503))
    }

    // ----------------------------------------------------------------------------------
    // 3) DEDUPLIKASI EVENT
    // ----------------------------------------------------------------------------------

    @Test
    fun `dedup event menolak kiriman ulang identik dan meloloskan perubahan baru`() {
        val dedup = RealtimeManager.EventDedup(maxEntries = 64, windowMs = 60_000L)
        val key = "billings|id-1|PAID|2026-10-04T01:00:00Z"
        assertTrue("event pertama lolos", dedup.firstSeen(key, nowMs = 1_000L))
        assertFalse("event identik kedua ditolak", dedup.firstSeen(key, nowMs = 2_000L))
        assertTrue("perubahan baru (updated_at beda) lolos",
            dedup.firstSeen("billings|id-1|PAID|2026-10-04T02:00:00Z", nowMs = 2_000L))
        assertTrue("status berbeda = kunci berbeda (bukan duplikat)",
            dedup.firstSeen("billings|id-1|UNPAID|2026-10-04T02:00:00Z", nowMs = 2_000L))
        assertTrue("setelah jendela lewat, event lama boleh diproses lagi",
            dedup.firstSeen(key, nowMs = 70_000L))
    }

    // ----------------------------------------------------------------------------------
    // 4) STATE MACHINE NOTIFIKASI INQUIRY
    // ----------------------------------------------------------------------------------

    @Test
    fun `fase awal menunggu lalu berubah PAID saat hasil LUNAS baru diterima`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = BmaxRepository(context)
        assertEquals(InquiryRunPhase.WAITING, repo.inquiryRunPhase.value)

        repo.mergePaidInquiryEvents(
            listOf(
                PaidInquiryEvent(
                    customerId = "535110966391",
                    displayId = "535110966391",
                    customerName = "A ARIPIN",
                    amount = 26_797L,
                    dateLabel = "04 Okt 2026",
                    timeLabel = "10:00",
                    timestampMs = System.currentTimeMillis(),
                    fromRealtime = true
                )
            )
        )
        assertEquals(
            "hasil LUNAS baru harus memindahkan fase dari WAITING ke PAID",
            InquiryRunPhase.PAID,
            repo.inquiryRunPhase.value
        )

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `siklus inquiry tanpa hasil baru kembali ke WAITING`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = BmaxRepository(context)
        // Tanpa sesi Supabase, siklus tidak menemukan apa pun — fase finalnya WAITING,
        // bukan menggantung di PROCESSING.
        repo.runBackgroundInquiryWithState()
        assertEquals(InquiryRunPhase.WAITING, repo.inquiryRunPhase.value)
        val diagnostics = repo.inquiryCycleDiagnostics.value
        assertTrue("siklus selesai harus punya waktu selesai", diagnostics.lastCompletedAtMs > 0L)
        assertTrue("durasi siklus tidak boleh negatif", diagnostics.lastDurationMs >= 0L)
        assertEquals("tanpa event Realtime, hitungan siklus harus nol", 0L, diagnostics.lastEventCount)
        assertEquals("tanpa audit, hitungan audit harus nol", 0L, diagnostics.lastAuditEventCount)
        assertEquals(InquiryRunPhase.WAITING, diagnostics.lastPhase)
    }

    // ----------------------------------------------------------------------------------
    // 4b) LOGOUT: semua channel ditutup, tidak ada state akun lama yang tersisa (Test 6)
    // ----------------------------------------------------------------------------------

    @Test
    fun `logout menutup semua channel dan mengosongkan state realtime`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(300)

        // Kondisi "sesi aktif": feed terisi, audit terisi, fase PAID, bukti validasi ada,
        // kanal tersambung (state yang sama dengan callback onConnected).
        repo.mergePaidInquiryEvents(
            listOf(
                PaidInquiryEvent(
                    customerId = "535110966391", displayId = "535110966391", customerName = "A ARIPIN",
                    amount = 26_797L, dateLabel = "04 Okt 2026", timeLabel = "10:00",
                    timestampMs = System.currentTimeMillis(), fromRealtime = true
                )
            )
        )
        repo.applyInquiryAuditEvent(
            SupabaseRepository.InquiryAuditRecord(
                id = "audit-out", idpel = "535110966391", period = "202610",
                providerStatus = "PAID", validationStatus = "PAID", lastQueriedAt = "2026-10-04T09:00:00Z"
            )
        )
        repo.simulateRealtimeConnectedForTest()
        assertTrue(repo.realtimeStatusConnected.value)
        assertFalse(repo.recentPaidInquiries.value.isEmpty())

        // LOGOUT / ganti akun: seluruh kanal + state ditutup dari satu titik.
        repo.stopRealtimeBillingStatus()

        assertFalse("kanal tidak boleh tersambung setelah logout", repo.realtimeStatusConnected.value)
        assertTrue("feed akun lama harus kosong", repo.recentPaidInquiries.value.isEmpty())
        assertTrue("audit akun lama harus kosong", repo.inquiryAuditFeed.value.isEmpty())
        assertEquals("fase kembali awal", InquiryRunPhase.WAITING, repo.inquiryRunPhase.value)
        assertEquals(
            "metrik siklus akun lama harus dibersihkan",
            InquiryCycleDiagnostics(),
            repo.inquiryCycleDiagnostics.value
        )
        assertFalse(
            "bukti validasi akun lama tidak boleh terbawa",
            repo.isRecentlyValidatedPaid("535110966391", "202610")
        )
        assertEquals(
            "state manager harus DISCONNECTED setelah logout",
            RealtimeManager.State.DISCONNECTED,
            repo.realtimeDebug.value.state
        )
        assertTrue(
            "tidak boleh ada channel yang masih tersambung",
            repo.realtimeDebug.value.channels.all { !it.connected }
        )
    }

    // ----------------------------------------------------------------------------------
    // 5) ID NOTIFIKASI DETERMINISTIK
    // ----------------------------------------------------------------------------------

    @Test
    fun `kunci dedup lintas jalur identik untuk billing id yang sama`() {
        // Jalur billings mengirim customerId + period; jalur user_notifications mengirim
        // entity_id (= id billing). Selama id billing ada, KEDUANYA harus menghasilkan kunci
        // dedup yang sama supaya notifikasi ganda tidak pernah terkirim.
        val dariBillings = LunasStatusNotifier.paidBillingKey(
            billingId = "bill-1", customerId = "535110966923", period = "202610"
        )
        val dariNotifikasi = LunasStatusNotifier.paidBillingKey(
            billingId = "bill-1", customerId = "", period = ""
        )
        assertEquals("kunci harus identik lintas jalur", dariBillings, dariNotifikasi)

        val fallbackA = LunasStatusNotifier.paidBillingKey(null, "535110966923", "202610")
        val fallbackB = LunasStatusNotifier.paidBillingKey("", "535110966923", "202610")
        assertEquals("tanpa billing id, kunci cadangan tetap sama", fallbackA, fallbackB)
        assertNotEquals("billing id berbeda = pembayaran berbeda", dariBillings, fallbackA)
    }

    @Test
    fun `dedup notifikasi menolak kiriman kedua untuk billing yang sama`() {
        LunasStatusNotifier.resetDedupForTest()
        val key = LunasStatusNotifier.paidBillingKey("bill-9", "", "")
        assertTrue("kiriman pertama lolos", LunasStatusNotifier.firstSendForTest(key))
        assertFalse("kiriman kedua dibuang (bukan notifikasi ganda)", LunasStatusNotifier.firstSendForTest(key))
    }

    @Test
    fun `channel notifikasi realtime memakai importance HIGH`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LunasStatusNotifier.ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val channel = nm.getNotificationChannel(LunasStatusNotifier.CHANNEL_ID)
        org.junit.Assert.assertNotNull("channel harus dibuat", channel)
        assertTrue(
            "channel LUNAS harus IMPORTANCE_HIGH (suara+getar+badge)",
            channel!!.importance >= android.app.NotificationManager.IMPORTANCE_HIGH
        )
    }

    @Test
    fun `id notifikasi backend deterministik dari entity dan tipe`() {
        val a = LunasStatusNotifier.notificationIdForEntity("bill-uuid-1", "BILLING_PAID")
        val b = LunasStatusNotifier.notificationIdForEntity("bill-uuid-1", "BILLING_PAID")
        val c = LunasStatusNotifier.notificationIdForEntity("bill-uuid-2", "BILLING_PAID")
        val d = LunasStatusNotifier.notificationIdForEntity("bill-uuid-1", "OTHER")
        assertEquals("entity+tipe sama harus memakai id sama", a, b)
        assertNotEquals("entity berbeda harus punya id berbeda", a, c)
        assertNotEquals("tipe berbeda harus punya id berbeda", a, d)
        assertTrue("id harus non-negatif", a >= 0)
    }
}
