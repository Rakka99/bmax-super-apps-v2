package com.example

import com.example.util.admin.AdminActivityEvent
import com.example.util.admin.AdminAuditLog
import com.example.util.admin.AdminCsv
import com.example.util.admin.AdminCustomerFilter
import com.example.util.admin.AdminCustomerRow
import com.example.util.admin.AdminGpsUser
import com.example.util.admin.AdminPeriodUtil
import com.example.util.admin.AdminPermissions
import com.example.util.admin.AdminSystemHealth
import com.example.util.admin.UserRoleEnum
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak logika Admin Panel: aturan nilai tagihan (RPTAG tanpa admin PLN), filter,
 * denda irisan per bulan tunggakan, RBAC GPS, ambang status GPS (lokasi lama ≠ LIVE),
 * system health severity, dan audit akses lokasi.
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
class AdminPanelLogicTest {

    private fun row(
        idpel: String = "535110000001",
        name: String = "PELANGGAN UJI",
        period: String = "Sep / 2026",
        category: String = "KOREKTIF",
        paid: Boolean = false,
        rptag: Long = 225_000L,
        adminPln: Long = 2_500L,
        penalty: Long = 0L,
        invoice: Long = 0L,
        biller: String = "Biller_Uji01",
        region: String = "Sumedang"
    ) = AdminCustomerRow(
        idpel = idpel, name = name, tariff = "R1", power = "900 VA",
        period = period, category = category, status = if (paid) "LUNAS" else "UNPAID",
        rptag = rptag, adminPln = adminPln, penalty = penalty,
        invoiceTotal = invoice, username = biller, biller = biller,
        region = region
    )

    // ---------------------------------------------------------------------------------
    // 1) FILTER
    // ---------------------------------------------------------------------------------
    @Test
    fun `filter query cocok idpel nama dan biller`() {
        val f = AdminCustomerFilter(query = "535110000001")
        assertTrue(f.matches(row()))
        assertTrue(AdminCustomerFilter(query = "uji01").matches(row()))
        assertTrue(AdminCustomerFilter(query = "PELANGGAN").matches(row()))
        assertFalse(AdminCustomerFilter(query = "tidakada").matches(row()))
    }

    @Test
    fun `filter kategori lunas dan paidOnly saling konsisten`() {
        val lunas = row(paid = true, category = "KOREKTIF")
        val unpaidKorektif = row(paid = false, category = "KOREKTIF")
        val unpaidIrisan = row(paid = false, category = "IRISAN")
        assertTrue(AdminCustomerFilter(category = "LUNAS").matches(lunas))
        assertFalse(AdminCustomerFilter(category = "LUNAS").matches(unpaidKorektif))
        assertTrue(AdminCustomerFilter(paidOnly = true).matches(lunas))
        assertFalse(AdminCustomerFilter(paidOnly = true).matches(unpaidKorektif))
        assertTrue(AdminCustomerFilter(category = "IRISAN").matches(unpaidIrisan))
        assertFalse(AdminCustomerFilter(category = "IRISAN").matches(unpaidKorektif))
        // Data PAID tidak lagi tampil pada daftar kategori korektif/irisan (rule §4):
        assertFalse(AdminCustomerFilter(category = "IRISAN").matches(lunas))
        assertFalse(AdminCustomerFilter(category = "KOREKTIF").matches(lunas))
    }

    @Test
    fun `filter biller wilayah dan periode`() {
        val r = row(biller = "Biller_Uji01", region = "Sumedang", period = "Sep / 2026")
        assertTrue(AdminCustomerFilter(biller = "Biller_Uji01").matches(r))
        assertFalse(AdminCustomerFilter(biller = "Biller_Lain").matches(r))
        assertTrue(AdminCustomerFilter(region = "Sumedang").matches(r))
        assertFalse(AdminCustomerFilter(region = "Bandung").matches(r))
        assertTrue(AdminCustomerFilter(period = "Sep / 2026").matches(r))
        assertFalse(AdminCustomerFilter(period = "Ags / 2026").matches(r))
    }

    // ---------------------------------------------------------------------------------
    // 2) DENDA IRISAN: 1 bulan = 1x, 2 bulan = 2x, 3 bulan = 3x (§4)
    // ---------------------------------------------------------------------------------
    @Test
    fun `denda irisan proporsional bulan tunggakan lintas tahun`() {
        val perMonth = 25_000L
        assertEquals(25_000L, AdminPeriodUtil.irisPenaltyPreview(0, "Sep / 2026", perMonth, 2026, 10))
        assertEquals(50_000L, AdminPeriodUtil.irisPenaltyPreview(0, "Ags / 2026", perMonth, 2026, 10))
        assertEquals(75_000L, AdminPeriodUtil.irisPenaltyPreview(0, "Jul / 2026", perMonth, 2026, 10))
        // Lintas tahun: Sep 2025 → 13 bulan sebelum Okt 2026
        assertEquals(13 * perMonth, AdminPeriodUtil.irisPenaltyPreview(0, "Sep / 2025", perMonth, 2026, 10))
        // Periode masa depan → 0 bulan
        assertEquals(0L, AdminPeriodUtil.irisPenaltyPreview(0, "Nov / 2026", perMonth, 2026, 10))
    }

    @Test
    fun `denda irisan tidak mengubah nilai bila parameter nol`() {
        assertEquals(12_500L, AdminPeriodUtil.irisPenaltyPreview(12_500L, "Jul / 2026", 0L, 2026, 10))
    }

    @Test
    fun `parse periode toleran format id dan en`() {
        assertEquals(2026 to 9, AdminPeriodUtil.parsePeriod("Sep / 2026"))
        assertEquals(2026 to 10, AdminPeriodUtil.parsePeriod("Okt 2026"))
        assertEquals(2026 to 8, AdminPeriodUtil.parsePeriod("Aug / 2026"))
        assertEquals(2026 to 12, AdminPeriodUtil.parsePeriod("DEC 2026"))
        assertEquals(null, AdminPeriodUtil.parsePeriod("abcdef"))
        assertEquals(null, AdminPeriodUtil.parsePeriod(""))
    }

    // ---------------------------------------------------------------------------------
    // 3) RBAC GPS (§34)
    // ---------------------------------------------------------------------------------
    @Test
    fun `permission gps sesuai role`() {
        assertTrue(AdminPermissions.gpsPermissions(UserRoleEnum.SUPER_ADMIN)
            .containsAll(AdminPermissions.gpsPermissions(UserRoleEnum.ADMIN)))
        assertFalse(
            AdminPermissions.gpsPermissions(UserRoleEnum.ADMIN)
                .contains(AdminPermissions.GPS_CONFIGURATION_MANAGE)
        )
        assertTrue(
            AdminPermissions.gpsPermissions(UserRoleEnum.SUPERVISOR)
                .contains(AdminPermissions.GPS_MONITORING_VIEW)
        )
        assertFalse(
            AdminPermissions.gpsPermissions(UserRoleEnum.SUPERVISOR)
                .contains(AdminPermissions.GPS_LOCATION_HISTORY_VIEW)
        )
        assertTrue(AdminPermissions.gpsPermissions(UserRoleEnum.BILLER).isEmpty())
        assertTrue(AdminPermissions.canManageUsers(UserRoleEnum.ADMIN))
        assertFalse(AdminPermissions.canManageSettings(UserRoleEnum.SUPERVISOR))
    }

    // ---------------------------------------------------------------------------------
    // 4) STATUS GPS: lokasi lama TIDAK PERNAH LIVE (§12, §44)
    // ---------------------------------------------------------------------------------
    @Test
    fun `status gps mengikuti usia lokasi`() {
        val now = 1_000_000_000_000L
        val user = AdminGpsUser(
            username = "u", name = "u", role = "Biller", region = "r",
            lat = -6.9, lng = 107.6, gpsTimestampMs = null, sourceLabel = "uji"
        )
        assertEquals(AdminGpsUser.GpsStatus.NO_LOCATION, user.gpsStatus)

        fun statusAt(ageMs: Long): AdminGpsUser.GpsStatus {
            val u = AdminGpsUser(
                username = "u", name = "u", role = "Biller", region = "r",
                lat = -6.9, lng = 107.6, gpsTimestampMs = now - ageMs, sourceLabel = "uji"
            )
            // Bandingkan lewat threshold langsung (status dihitung dengan now sebenarnya).
            return when {
                AdminGpsUser.isLive(now - ageMs, now) -> AdminGpsUser.GpsStatus.LIVE
                AdminGpsUser.isRecent(now - ageMs, now) -> AdminGpsUser.GpsStatus.RECENT
                AdminGpsUser.isStale(now - ageMs, now) -> AdminGpsUser.GpsStatus.STALE
                else -> AdminGpsUser.GpsStatus.OFFLINE
            }
        }
        assertEquals(AdminGpsUser.GpsStatus.LIVE, statusAt(60_000L))          // 1 menit
        assertEquals(AdminGpsUser.GpsStatus.RECENT, statusAt(10 * 60_000L))   // 10 menit
        assertEquals(AdminGpsUser.GpsStatus.STALE, statusAt(30 * 60_000L))    // 30 menit
        assertEquals(AdminGpsUser.GpsStatus.OFFLINE, statusAt(3 * 60 * 60_000L)) // 3 jam
    }

    // ---------------------------------------------------------------------------------
    // 5) SYSTEM HEALTH severity
    // ---------------------------------------------------------------------------------
    @Test
    fun `severity health mengikuti status komponen`() {
        val ok = AdminSystemHealth.Component("DB", "ONLINE")
        val warn = AdminSystemHealth.Component("DB", "WARNING: PENDING >50")
        val err = AdminSystemHealth.Component("DB", "ERROR: DISCONNECTED")
        assertEquals(AdminActivityEvent.Severity.INFO, ok.severity)
        assertEquals(AdminActivityEvent.Severity.WARNING, warn.severity)
        assertEquals(AdminActivityEvent.Severity.ERROR, err.severity)
    }

    // ---------------------------------------------------------------------------------
    // 6) AUDIT akses GPS (§25): setiap pembukaan detail lokasi tercatat
    // ---------------------------------------------------------------------------------
    @Test
    fun `akses detail gps tercatat di audit log`() {
        AdminAuditLog.clearForTest()
        AdminAuditLog.recordGpsAccess("Admin A", "ADMIN", "Biller_Uji01")
        val snapshot = AdminAuditLog.snapshot()
        assertEquals(1, AdminAuditLog.sizeForTest())
        assertEquals("Melihat detail lokasi GPS", snapshot.first().activity)
        assertEquals("Biller_Uji01", snapshot.first().objectAffected)
        assertEquals("GPS", snapshot.first().module)
    }

    // ---------------------------------------------------------------------------------
    // 7) CSV export
    // ---------------------------------------------------------------------------------
    @Test
    fun `csv escape koma kutip dan baris baru`() {
        assertEquals("abc", AdminCsv.escape("abc"))
        assertEquals("\"a,b\"", AdminCsv.escape("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", AdminCsv.escape("say \"hi\""))
        val csv = AdminCsv.build(listOf("a", "b"), listOf(listOf("1", "2")))
        assertEquals("a,b\r\n1,2\r\n", csv)
    }
}
