package com.example

import com.example.data.local.entity.SyncQueueEntity
import com.example.data.repository.BillerBillingRanking
import com.example.data.repository.SupabaseRepository
import com.example.util.admin.AdminActivityEvent
import com.example.util.admin.AdminMonitoringTabs
import com.example.util.admin.toSyncItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak TAB MONITORING (§6): tujuh tab, agregat server, langganan Realtime sempit, dan
 * pelaporan status koneksi yang jujur.
 *
 * Yang diuji adalah aturan yang menentukan kebenaran angka dan kejujuran tampilan:
 *  - pengelompokan tren harian server menjadi per bulan (kolom RPTAG yang belum dikirim server
 *    TIDAK boleh diganti 0 dan tidak boleh dicampur dengan kolom lain),
 *  - pengelompokan ranking biller per wilayah (baris tanpa wilayah tidak boleh hilang),
 *  - rincian status tagihan (PAID tidak pernah menjadi tugas aktif) + peringatan konsistensi,
 *  - kebijakan penyegaran sempit saat event Realtime masuk,
 *  - status koneksi tidak pernah menyatakan tersambung saat langganan belum SUBSCRIBED/offline.
 *
 * Semua nilai di sini DATA UJI. Tidak ada panggilan jaringan, tidak ada akses Room.
 */
class AdminMonitoringTabsTest {

    // ---------------------------------------------------------------------------------
    // 1) TUJUH TAB (§6)
    // ---------------------------------------------------------------------------------
    @Test
    fun `monitoring tepat tujuh tab dengan id unik`() {
        assertEquals(7, AdminMonitoringTabs.TABS.size)
        assertEquals(
            AdminMonitoringTabs.TABS.size,
            AdminMonitoringTabs.TABS.map { it.id }.distinct().size
        )
        assertTrue(AdminMonitoringTabs.isKnown(AdminMonitoringTabs.REALTIME))
        assertTrue(AdminMonitoringTabs.isKnown(AdminMonitoringTabs.STATUS_SINKRONISASI))
        assertFalse(AdminMonitoringTabs.isKnown("transaksi"))
    }

    @Test
    fun `setiap tab menyebut sumber datanya`() {
        AdminMonitoringTabs.TABS.forEach { tab ->
            assertTrue("tab ${tab.id} harus punya judul", tab.title.isNotBlank())
            assertTrue("tab ${tab.id} harus menyebut sumber data", tab.source.isNotBlank())
        }
    }

    @Test
    fun `indeks tab mengikuti urutan spesifikasi`() {
        assertEquals(0, AdminMonitoringTabs.indexOf(AdminMonitoringTabs.REALTIME))
        assertEquals(1, AdminMonitoringTabs.indexOf(AdminMonitoringTabs.PER_BILLER))
        assertEquals(2, AdminMonitoringTabs.indexOf(AdminMonitoringTabs.PER_BULAN))
        assertEquals(3, AdminMonitoringTabs.indexOf(AdminMonitoringTabs.PER_WILAYAH))
        assertEquals(4, AdminMonitoringTabs.indexOf(AdminMonitoringTabs.STATUS_TAGIHAN))
        assertEquals(5, AdminMonitoringTabs.indexOf(AdminMonitoringTabs.AKTIVITAS_BILLER))
        assertEquals(6, AdminMonitoringTabs.indexOf(AdminMonitoringTabs.STATUS_SINKRONISASI))
    }

    // ---------------------------------------------------------------------------------
    // 2) PENYEGARAN SEMPIT SAAT EVENT REALTIME MASUK
    // ---------------------------------------------------------------------------------
    @Test
    fun `hanya tab yang memakai data billings yang disegarkan event`() {
        AdminMonitoringTabs.TABS.forEach { tab ->
            val expected = tab.id in AdminMonitoringTabs.BILLING_FED_TABS
            assertEquals(tab.id, expected, AdminMonitoringTabs.shouldRefreshOnBillingEvent(tab.id, 1L))
        }
    }

    @Test
    fun `tanpa event tidak ada penyegaran`() {
        AdminMonitoringTabs.TABS.forEach { tab ->
            assertFalse(AdminMonitoringTabs.shouldRefreshOnBillingEvent(tab.id, 0L))
        }
    }

    @Test
    fun `tab realtime dan sinkronisasi tidak ikut disegarkan event tagihan`() {
        assertFalse(AdminMonitoringTabs.shouldRefreshOnBillingEvent(AdminMonitoringTabs.REALTIME, 5L))
        assertFalse(AdminMonitoringTabs.shouldRefreshOnBillingEvent(AdminMonitoringTabs.STATUS_SINKRONISASI, 5L))
        assertNull(AdminMonitoringTabs.refreshReason(AdminMonitoringTabs.REALTIME))
        assertNull(AdminMonitoringTabs.refreshReason(AdminMonitoringTabs.STATUS_SINKRONISASI))
    }

    @Test
    fun `setiap tab yang disegarkan punya alasan sumber data yang jelas`() {
        AdminMonitoringTabs.BILLING_FED_TABS.forEach { id ->
            assertNotNull(id, AdminMonitoringTabs.refreshReason(id))
        }
    }

    // ---------------------------------------------------------------------------------
    // 3) PER BULAN — agregat tren harian server
    // ---------------------------------------------------------------------------------
    private fun point(
        date: String,
        count: Long,
        total: Long? = 1_000L,
        paid: Long? = 400L,
        unpaid: Long? = 600L
    ) = AdminMonitoringTabs.TrendPoint(date, count, total, paid, unpaid)

    @Test
    fun `tren harian dijumlahkan per bulan dan diurut terbaru dulu`() {
        val stats = AdminMonitoringTabs.monthlyStats(
            listOf(
                point("2026-07-31", 10, 1_000L, 400L, 600L),
                point("2026-08-01", 5, 500L, 200L, 300L),
                point("2026-08-02", 7, 700L, 300L, 400L)
            )
        )
        assertEquals(listOf("2026-08", "2026-07"), stats.map { it.month })
        val agustus = stats[0]
        assertEquals(12L, agustus.billingCount)
        assertEquals(1_200L, agustus.totalRptag)
        assertEquals(500L, agustus.paidRptag)
        assertEquals(700L, agustus.unpaidRptag)
        assertEquals(2, agustus.days)
        assertTrue(agustus.rptagComplete)
        assertEquals("Agu 2026", agustus.label)
    }

    @Test
    fun `bulan tanpa kolom rptag ditandai dan nominalnya tidak dikarang`() {
        val stats = AdminMonitoringTabs.monthlyStats(
            listOf(
                point("2026-08-01", 5, 500L, 200L, 300L),
                point("2026-08-02", 7, null, null, null)
            )
        )
        val agustus = stats.single()
        assertEquals(12L, agustus.billingCount)
        assertNull(agustus.totalRptag)
        assertNull(agustus.paidRptag)
        assertNull(agustus.unpaidRptag)
        assertNull(agustus.collectionPct)
        assertFalse(agustus.rptagComplete)
        assertEquals(1, agustus.rptagMissingDays)
    }

    @Test
    fun `rasio koleksi hanya dihitung bila kedua kolom rptag tersedia`() {
        val lengkap = AdminMonitoringTabs.monthlyStats(listOf(point("2026-08-01", 1, 1_000L, 250L, 750L))).single()
        assertEquals(25.0, lengkap.collectionPct!!, 0.0001)
        val setengah = AdminMonitoringTabs.monthlyStats(listOf(point("2026-08-01", 1, 1_000L, null, null))).single()
        assertNull(setengah.collectionPct)
    }

    @Test
    fun `tanggal tak dikenali tidak dibuang`() {
        val stats = AdminMonitoringTabs.monthlyStats(listOf(point("bukan-tanggal", 3)))
        assertEquals(AdminMonitoringTabs.UNKNOWN_MONTH, stats.single().month)
        assertEquals(AdminMonitoringTabs.UNKNOWN_MONTH, stats.single().label)
    }

    @Test
    fun `tanpa baris tren tidak ada statistik`() {
        assertTrue(AdminMonitoringTabs.monthlyStats(emptyList()).isEmpty())
    }

    @Test
    fun `rentang tren selalu berakhir di bulan berjalan dan tidak lebih dari 24 bulan`() {
        val now = java.time.ZonedDateTime.of(2026, 8, 10, 12, 0, 0, 0, java.time.ZoneId.of("Asia/Jakarta"))
            .toInstant().toEpochMilli()
        val range = AdminMonitoringTabs.trendRange(6, now)
        assertEquals(6, range.months)
        assertTrue(range.startIso.startsWith("2026-03"))
        assertTrue(range.endIso.startsWith("2026-08"))
        assertTrue(range.label.contains("2026-03"))
        // Batas atas 24 bulan (permintaan besar tidak membanjiri RPC), batas bawah 1 bulan.
        assertEquals(24, AdminMonitoringTabs.trendRange(24, now).months)
        assertEquals(24, AdminMonitoringTabs.trendRange(99, now).months)
        assertEquals(1, AdminMonitoringTabs.trendRange(0, now).months)
    }

    // ---------------------------------------------------------------------------------
    // 4) PER WILAYAH — ranking server dikelompokkan
    // ---------------------------------------------------------------------------------
    private fun ranking(
        username: String,
        name: String = username,
        billing: Long = 10L,
        paid: Long = 6L,
        unpaid: Long = 4L,
        total: Long = 1_000L,
        unpaidAmount: Long = 400L
    ) = BillerBillingRanking(
        rank = 0, name = name, username = username, billingCount = billing, paidCount = paid,
        unpaidCount = unpaid, paymentRatePct = 0.0, totalAmount = total, paidAmount = 0L,
        unpaidAmount = unpaidAmount, period = "202608"
    )

    @Test
    fun `ranking dikelompokkan per wilayah dengan total yang utuh`() {
        val rankings = listOf(
            ranking("budi", billing = 10L, paid = 6L, unpaid = 4L),
            ranking("sari", billing = 5L, paid = 1L, unpaid = 4L),
            ranking("tono", billing = 2L)
        )
        val wilayah = mapOf("budi" to "ULP CILEDUG", "sari" to "ULP CILEDUG", "tono" to "ULP BINTARO")
        val stats = AdminMonitoringTabs.wilayahStats(rankings, wilayah)
        assertEquals(listOf("ULP CILEDUG", "ULP BINTARO"), stats.map { it.wilayah })
        val ciledug = stats[0]
        assertEquals(2, ciledug.billerCount)
        assertEquals(15L, ciledug.billingCount)
        assertEquals(7L, ciledug.paidCount)
        assertEquals(8L, ciledug.unpaidCount)
        assertEquals(7L * 100.0 / 15L, ciledug.paymentRatePct, 0.0001)
        // Tidak ada baris hilang: total semua wilayah = total ranking server.
        assertEquals(17L, stats.sumOf { it.billingCount })
    }

    @Test
    fun `biller tanpa wilayah masuk ember eksplisit dan diletakkan terakhir`() {
        val rankings = listOf(ranking("budi"), ranking("takdikenal"), ranking("lain"))
        val stats = AdminMonitoringTabs.wilayahStats(rankings, mapOf("budi" to "ULP CILEDUG"))
        assertEquals(2, stats.size)
        val terakhir = stats.last()
        assertEquals(AdminMonitoringTabs.UNMAPPED_WILAYAH, terakhir.wilayah)
        assertTrue(terakhir.unmapped)
        assertEquals(2, terakhir.billerCount)
        assertEquals(20L, terakhir.billingCount)
        assertEquals(
            AdminMonitoringTabs.UNMAPPED_WILAYAH,
            AdminMonitoringTabs.wilayahOf("baru", "Nama Baru", emptyMap())
        )
    }

    @Test
    fun `wilayah dicocokkan tanpa membedakan huruf besar kecil dan lewat nama lengkap`() {
        val peta = mapOf("budi.santoso" to "ULP CILEDUG", "sari dewi" to "ULP BINTARO")
        assertEquals("ULP CILEDUG", AdminMonitoringTabs.wilayahOf("BUDI.SANTOSO", "Budi", peta))
        assertEquals("ULP BINTARO", AdminMonitoringTabs.wilayahOf("", "Sari Dewi", peta))
        assertEquals(AdminMonitoringTabs.UNMAPPED_WILAYAH, AdminMonitoringTabs.wilayahOf("", "", peta))
    }

    @Test
    fun `ranking kosong tidak menghasilkan wilayah karangan`() {
        assertTrue(AdminMonitoringTabs.wilayahStats(emptyList(), emptyMap()).isEmpty())
    }

    // ---------------------------------------------------------------------------------
    // 5) STATUS TAGIHAN — dari KPI periode server
    // ---------------------------------------------------------------------------------
    private fun statusInput(
        billing: Long = 100L,
        paid: Long = 40L,
        unpaid: Long = 60L,
        totalAmount: Long = 10_000L,
        paidAmount: Long = 4_000L,
        unpaidAmount: Long = 6_000L,
        activePreventive: Long = 30L,
        activeCorrective: Long = 20L,
        activeIntersection: Long = 10L,
        paidPreventive: Long = 15L
    ) = AdminMonitoringTabs.StatusInput(
        period = "202608",
        customerCount = 90L,
        billingCount = billing,
        paidCount = paid,
        unpaidCount = unpaid,
        totalAmount = totalAmount,
        paidAmount = paidAmount,
        unpaidAmount = unpaidAmount,
        activePreventive = activePreventive,
        activeCorrective = activeCorrective,
        activeIntersection = activeIntersection,
        activePreventiveAmount = 3_000L,
        activeCorrectiveAmount = 2_000L,
        activeIntersectionAmount = 1_000L,
        paidPreventive = paidPreventive,
        paidPreventiveAmount = 1_500L
    )

    @Test
    fun `rincian status memisahkan tugas aktif dari histori lunas`() {
        val rows = AdminMonitoringTabs.statusTagihanRows(statusInput())
        val belumLunas = rows.first { it.label.startsWith("BELUM LUNAS") }
        assertEquals(60L, belumLunas.activeCount)
        assertEquals(6_000L, belumLunas.activeAmount)
        assertEquals(0L, belumLunas.paidCount)

        val lunas = rows.first { it.label.startsWith("LUNAS") }
        assertEquals(0L, lunas.activeCount)
        assertEquals(0L, lunas.activeAmount)
        assertEquals(40L, lunas.paidCount)
        assertEquals(4_000L, lunas.paidAmount)

        val preventif = rows.first { it.label == "PREVENTIF" }
        assertEquals(30L, preventif.activeCount)
        assertEquals(3_000L, preventif.activeAmount)
        assertEquals(15L, preventif.paidCount)
    }

    @Test
    fun `paid tidak pernah muncul sebagai tugas aktif kategori`() {
        // KPI dengan 5 baris PAID kategori IRISAN: 5 itu masuk histori, bukan tugas aktif.
        val rows = AdminMonitoringTabs.statusTagihanRows(
            statusInput(activeIntersection = 0L).copy(paidIntersection = 5L, paidIntersectionAmount = 500L)
        )
        val irisan = rows.first { it.label == "IRISAN" }
        assertEquals(0L, irisan.activeCount)
        assertEquals(5L, irisan.paidCount)
        assertEquals(500L, irisan.paidAmount)
    }

    @Test
    fun `angka konsisten tidak memunculkan peringatan`() {
        assertTrue(AdminMonitoringTabs.statusTagihanWarnings(statusInput()).isEmpty())
    }

    @Test
    fun `ketidakkonsistenan server ditampilkan sebagai peringatan`() {
        // unpaid dibuat tidak lengkap (40+50 ≠ 100) sementara jumlah per kategori tetap
        // konsisten (30+10+10 = 50), supaya hanya satu peringatan yang diuji: angka server
        // tidak diremukkan di klien, melainkan diberi tanda.
        val warnings = AdminMonitoringTabs.statusTagihanWarnings(
            statusInput(
                billing = 100L, paid = 40L, unpaid = 50L,
                activePreventive = 30L, activeCorrective = 10L, activeIntersection = 10L
            )
        )
        assertEquals(1, warnings.size)
        assertTrue(warnings.first().contains("≠"))
    }

    @Test
    fun `paid tanpa nominal ditandai anomali bukan nol`() {
        val warnings = AdminMonitoringTabs.statusTagihanWarnings(
            statusInput(paid = 40L, paidAmount = 0L)
        )
        assertTrue(warnings.any { it.contains("tanpa nominal") })
    }

    @Test
    fun `tugas aktif kategori melebihi total unpaid ditandai`() {
        val warnings = AdminMonitoringTabs.statusTagihanWarnings(
            statusInput(activePreventive = 80L, activeCorrective = 30L, activeIntersection = 20L)
        )
        assertTrue(warnings.any { it.contains("melebihi total UNPAID") })
    }

    @Test
    fun `pemetaan kpi server tidak mengubah nilai apa pun`() {
        val kpi = SupabaseRepository.ScopedPeriodKpi(
            period = "202608",
            customerCount = 90L,
            billingCount = 100L,
            paidCount = 40L,
            unpaidCount = 60L,
            totalAmount = 10_000L,
            paidAmount = 4_000L,
            unpaidAmount = 6_000L,
            preventiveCount = 30L,
            correctiveCount = 20L,
            intersectionCount = 10L,
            preventiveAmount = 3_000L,
            correctiveAmount = 2_000L,
            intersectionAmount = 1_000L,
            preventivePaidCount = 15L,
            correctivePaidCount = 4L,
            intersectionPaidCount = 1L,
            preventivePaidAmount = 1_500L,
            correctivePaidAmount = 400L,
            intersectionPaidAmount = 100L
        )
        val input = AdminMonitoringTabs.statusInput(kpi)
        assertEquals(kpi.period, input.period)
        assertEquals(kpi.billingCount, input.billingCount)
        assertEquals(kpi.unpaidAmount, input.unpaidAmount)
        assertEquals(kpi.preventiveCount, input.activePreventive)
        assertEquals(kpi.preventivePaidCount, input.paidPreventive)
        assertEquals(kpi.preventivePaidAmount, input.paidPreventiveAmount)
        // Rincian per RBM bukan bagian dari input status; modul tidak mengarangnya.
        assertTrue(kpi.rbmBreakdown.isEmpty())
    }

    // ---------------------------------------------------------------------------------
    // 6) STATUS SINKRONISASI
    // ---------------------------------------------------------------------------------
    private fun syncItem(status: String, ms: Long, retry: Int = 0, error: String? = null) =
        SyncQueueEntity(
            id = 0L, entityType = "PAYMENT", entityId = "x", action = "INSERT",
            timestamp = ms, payload = "{}", retryCount = retry, lastError = error, status = status
        ).toSyncItem()

    @Test
    fun `antrean dihitung per status tanpa menyembunyikan kegagalan`() {
        val now = 1_000_000L
        val monitor = AdminMonitoringTabs.syncMonitor(
            listOf(
                syncItem("PENDING", now - 60_000L, retry = 2),
                syncItem("PENDING", now - 30_000L),
                syncItem("FAILED", now - 120_000L, retry = 5, error = "timeout"),
                syncItem("SYNCED", now - 10_000L)
            ),
            serverPending = 7L,
            nowMs = now
        )
        assertEquals(2, monitor.pending)
        assertEquals(1, monitor.failed)
        assertEquals(1, monitor.synced)
        assertEquals(7, monitor.retries)
        assertEquals(60_000L, monitor.oldestPendingMs)
        assertEquals(120_000L, monitor.oldestFailedMs)
        assertEquals(7L, monitor.serverPending)
        assertTrue(monitor.hasWork)
    }

    @Test
    fun `pending_sync server yang tidak terbaca tidak diklaim nol`() {
        val monitor = AdminMonitoringTabs.syncMonitor(listOf(syncItem("SYNCED", 5L)), null, 10L)
        assertNull(monitor.serverPending)
        assertTrue(monitor.serverNote.contains("belum terbaca"))
        assertFalse(monitor.hasWork)
    }

    // ---------------------------------------------------------------------------------
    // 7) STATUS KONEKSI NYATA
    // ---------------------------------------------------------------------------------
    private val now = 1_800_000_000_000L

    @Test
    fun `tersambung hanya bila langganan subscribed dan jaringan ada`() {
        val report = AdminMonitoringTabs.connectionReport(
            AdminMonitoringTabs.ConnectionFact(
                state = "CONNECTED", period = "202608", channel = "bmax-monitoring-period-202608",
                filter = "period=202608", subscribed = true, networkUp = true,
                appliedEvents = 3L, lastEventAtMs = now - 5_000L, lastEventSummary = "billings id=1 status=PAID"
            ),
            now
        )
        assertTrue(report.live)
        assertEquals(AdminActivityEvent.Severity.INFO, report.severity)
        assertEquals(5L, report.quietSeconds)
        assertTrue(report.label.contains("TERSAMBUNG"))
        assertTrue(report.detail.contains("3 event"))
    }

    @Test
    fun `state connected tanpa subscribed tidak diklaim live`() {
        val report = AdminMonitoringTabs.connectionReport(
            AdminMonitoringTabs.ConnectionFact(state = "CONNECTED", subscribed = false, networkUp = true),
            now
        )
        assertFalse(report.live)
        assertFalse(report.label.contains("TERSAMBUNG"))
    }

    @Test
    fun `perangkat offline tidak pernah dilaporkan tersambung`() {
        val report = AdminMonitoringTabs.connectionReport(
            AdminMonitoringTabs.ConnectionFact(
                state = "CONNECTED", subscribed = true, networkUp = false, appliedEvents = 9L
            ),
            now
        )
        assertFalse(report.live)
        assertEquals(AdminActivityEvent.Severity.ERROR, report.severity)
        assertTrue(report.label.contains("OFFLINE"))
    }

    @Test
    fun `belum ada event dilaporkan apa adanya bukan nol detik`() {
        val report = AdminMonitoringTabs.connectionReport(
            AdminMonitoringTabs.ConnectionFact(state = "CONNECTED", subscribed = true, networkUp = true),
            now
        )
        assertNull(report.quietSeconds)
        assertTrue(report.detail.contains("belum ada event"))
        assertEquals("belum ada event", AdminMonitoringTabs.ageLabel(null))
    }

    @Test
    fun `langganan sepi diberi peringatan tanpa mengklaim putus`() {
        val report = AdminMonitoringTabs.connectionReport(
            AdminMonitoringTabs.ConnectionFact(
                state = "CONNECTED", subscribed = true, networkUp = true,
                appliedEvents = 1L, lastEventAtMs = now - (AdminMonitoringTabs.QUIET_WARN_SECONDS + 10L) * 1000L
            ),
            now
        )
        assertTrue(report.live)
        assertEquals(AdminActivityEvent.Severity.WARNING, report.severity)
        assertTrue(report.detail.contains("langganan tetap tersambung"))
    }

    @Test
    fun `menyambung ulang menyebut percobaan dan kesalahan`() {
        val report = AdminMonitoringTabs.connectionReport(
            AdminMonitoringTabs.ConnectionFact(
                state = "RECONNECTING", subscribed = false, networkUp = true,
                reconnectCount = 3, lastError = "RealtimeChannelLostException"
            ),
            now
        )
        assertFalse(report.live)
        assertTrue(report.label.contains("MENYAMBUNG"))
        assertTrue(report.detail.contains("ke-3"))
        assertTrue(report.detail.contains("RealtimeChannelLostException"))
        assertEquals(AdminActivityEvent.Severity.WARNING, report.severity)
    }

    @Test
    fun `idle menyatakan alasannya`() {
        val idle = AdminMonitoringTabs.connectionReport(AdminMonitoringTabs.ConnectionFact(), now)
        assertEquals("BELUM DIBUKA", idle.label)
        assertFalse(idle.live)
        val berAlasan = AdminMonitoringTabs.connectionReport(
            AdminMonitoringTabs.ConnectionFact(
                state = "IDLE",
                lastError = "periode aktif belum diketahui; langganan sempit tidak dibuka"
            ),
            now
        )
        assertTrue(berAlasan.detail.contains("periode aktif belum diketahui"))
    }

    @Test
    fun `gagal tersambung masuk kategori error`() {
        val report = AdminMonitoringTabs.connectionReport(
            AdminMonitoringTabs.ConnectionFact(
                state = "ERROR", subscribed = false, networkUp = true,
                reconnectCount = 2, lastError = "IllegalStateException"
            ),
            now
        )
        assertEquals(AdminActivityEvent.Severity.ERROR, report.severity)
        assertTrue(report.label.contains("GAGAL"))
        assertFalse(report.live)
    }

    @Test
    fun `label usia masuk akal untuk semua satuan`() {
        assertEquals("45 dtk lalu", AdminMonitoringTabs.ageLabel(45L))
        assertEquals("2 mnt lalu", AdminMonitoringTabs.ageLabel(120L))
        assertEquals("3 jam lalu", AdminMonitoringTabs.ageLabel(3L * 3_600L))
        assertEquals("2 hari lalu", AdminMonitoringTabs.ageLabel(2L * 86_400L))
    }

    // ---------------------------------------------------------------------------------
    // 8) UTILITAS TAMPILAN
    // ---------------------------------------------------------------------------------
    @Test
    fun `nilai yang tidak tersedia ditampilkan sebagai tanda hubung`() {
        assertEquals("—", AdminMonitoringTabs.rupiahOrDash(null))
        assertEquals("—", AdminMonitoringTabs.pctOrDash(null))
        assertTrue(AdminMonitoringTabs.rupiahOrDash(0L).isNotBlank())
        assertTrue(AdminMonitoringTabs.pctOrDash(12.34).startsWith("12.3"))
    }

    @Test
    fun `pembulatan nominal tidak mengubah nilai besar`() {
        assertEquals(1_234L, AdminMonitoringTabs.roundAmount(1234.4))
        assertNull(AdminMonitoringTabs.roundAmount(null))
    }

    @Test
    fun `filter aktivitas memakai username lalu nama`() {
        assertEquals("budi", AdminMonitoringTabs.aktivitasFilterFor(" budi ", "Budi Santoso"))
        assertEquals("Budi Santoso", AdminMonitoringTabs.aktivitasFilterFor("", "Budi Santoso"))
    }

    @Test
    fun `label cakupan membedakan akhir data dari masih ada halaman`() {
        assertTrue(AdminMonitoringTabs.loadedLabel(100, true).contains("halaman berikutnya"))
        assertTrue(AdminMonitoringTabs.loadedLabel(100, false).contains("akhir data"))
    }
}
