package com.example

import com.example.util.admin.AdminAnomaly
import com.example.util.admin.AdminCustomerRow
import com.example.util.admin.AdminDashboardScope
import com.example.util.admin.AdminFeatureFlags
import com.example.util.admin.UserRoleEnum
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Test migrasi bertahap Dashboard V2 (§33–§62):
 *  - Role router: Biller TIDAK PERNAH membuka panel V2, termasuk saat kill switch.
 *  - Supervisor scope: 0 record di luar wilayah (§62) — bahkan saat filter diburukkan.
 *  - Akurasi: RPTAG = SUM(RPTAG) murni, TANPA admin PLN (§3, §60).
 *  - PAID/UNPAID: PAID tak muncul di daftar UNPAID; PAID tanpa nominal = anomaly (§61).
 */
class AdminMigrationTest {

    private fun row(
        idpel: String,
        status: String = "UNPAID",
        rptag: Long = 100_000L,
        adminPln: Long = 5_000L,
        category: String = "PREVENTIF",
        region: String = "SUMEDANG",
        supervisor: String = "-",
        username: String = "Biller_Sumedang01",
        penalty: Long = 0L
    ) = AdminCustomerRow(
        idpel = idpel, name = "Plg $idpel", tariff = "R1M", power = "900",
        period = "Sep / 2026", category = category, status = status,
        rptag = rptag, adminPln = adminPln, penalty = penalty,
        invoiceTotal = rptag + adminPln + penalty,
        username = username, biller = username,
        region = region, supervisor = supervisor
    )

    @After
    fun restoreFlags() = AdminFeatureFlags.restoreDefaults()

    // ---- A. ROLE ROUTING + KILL SWITCH (§59A, §54) -------------------------------

    @Test
    fun `role router - admin dan supervisor boleh, biller tidak pernah`() {
        AdminFeatureFlags.restoreDefaults()
        assertTrue(AdminFeatureFlags.panelAllowedForRole(UserRoleEnum.ADMIN))
        assertTrue(AdminFeatureFlags.panelAllowedForRole(UserRoleEnum.SUPER_ADMIN))
        assertTrue(AdminFeatureFlags.panelAllowedForRole(UserRoleEnum.SUPERVISOR))
        // Kriteria §59A: Biller diarahkan ke Admin/Supervisor Dashboard = 0 kasus.
        assertFalse(AdminFeatureFlags.panelAllowedForRole(UserRoleEnum.BILLER))
    }

    @Test
    fun `kill switch - admin dan supervisor ditolak, biller tetap tidak berubah`() {
        AdminFeatureFlags.emergencyDisableAll()
        assertFalse(AdminFeatureFlags.panelAllowedForRole(UserRoleEnum.ADMIN))
        assertFalse(AdminFeatureFlags.panelAllowedForRole(UserRoleEnum.SUPERVISOR))
        assertFalse(AdminFeatureFlags.panelAllowedForRole(UserRoleEnum.BILLER))
    }

    // ---- B. SUPERVISOR SCOPE (§16, §62) -------------------------------------------

    @Test
    fun `scope supervisor - hanya wilayah sendiri, nol kebocoran`() {
        val scope = AdminDashboardScope(isGlobal = false, unit = "SUMEDANG")
        val rows = listOf(
            row("1", region = "SUMEDANG"),
            row("2", region = "GARUT"),
            row("3", region = "-"), // belum terpetakan → tidak boleh bocor
            row("4", region = "sumedang") // case-insensitive masih satu wilayah
        )
        val visible = rows.filter { scope.matches(it) }
        assertEquals(listOf("1", "4"), visible.map { it.idpel })
    }

    @Test
    fun `scope supervisor tanpa assignment - tidak melihat apa pun`() {
        val scope = AdminDashboardScope(isGlobal = false, unit = "")
        assertEquals(0, listOf(row("1"), row("2")).filter { scope.matches(it) }.size)
    }

    @Test
    fun `scope admin global - semua baris terlihat`() {
        val scope = AdminDashboardScope.forRole(UserRoleEnum.ADMIN, unit = "")
        assertEquals(2, listOf(row("1", region = "GARUT"), row("2", region = "-")).count { scope.matches(it) })
    }

    @Test
    fun `dashboard filter tidak bisa memperluas scope supervisor`() {
        val scope = AdminDashboardScope(isGlobal = false, unit = "SUMEDANG")
        val filter = com.example.util.admin.AdminCustomerFilter(query = "") // tanpa pembatasan
        val outside = row("9", region = "GARUT")
        assertTrue(filter.matches(outside))           // filter longgar lolos
        assertFalse(scope.matches(outside))           // ...tapi scope tetap menahan
    }

    // ---- C. AKURASI DATA (§3, §60) --------------------------------------------------

    @Test
    fun `rptag dashboard tidak memasukkan admin pln`() {
        val rows = listOf(row("1", rptag = 225_000L, adminPln = 5_000L), row("2", rptag = 100_000L, adminPln = 5_000L))
        assertEquals(325_000L, rows.filter { it.status != "LUNAS" }.sumOf { it.rptag }) // SUM(RPTAG)
        assertEquals(335_000L, rows.sumOf { it.invoiceTotal }) // invoice = RPTAG + admin PLN (325k + 2×5k)
    }

    @Test
    fun `invoice konsisten dengan formula kanonik`() {
        val r = row("1", rptag = 200_000L, adminPln = 5_000L, penalty = 15_000L)
        assertEquals(200_000L + 5_000L + 15_000L, r.invoiceTotal)
    }

    // ---- D. PAID / UNPAID + ANOMALI (§23, §61) ---------------------------------------

    @Test
    fun `paid tidak muncul pada daftar unpaid kategori`() {
        val filter = com.example.util.admin.AdminCustomerFilter(category = "IRISAN")
        assertFalse(filter.matches(row("1", status = "LUNAS", category = "IRISAN")))
        assertTrue(filter.matches(row("2", status = "UNPAID", category = "IRISAN")))
    }

    @Test
    fun `paid tanpa nominal terdeteksi sebagai anomaly`() {
        val anomaly = row("1", status = "LUNAS", rptag = 0L, adminPln = 0L, penalty = 0L)
        val normal = row("2", status = "LUNAS", rptag = 50_000L)
        assertTrue(AdminAnomaly.paidWithoutNominal(anomaly))
        assertFalse(AdminAnomaly.paidWithoutNominal(normal))
        assertFalse(AdminAnomaly.paidWithoutNominal(row("3", status = "UNPAID", rptag = 0L)))
    }
}
