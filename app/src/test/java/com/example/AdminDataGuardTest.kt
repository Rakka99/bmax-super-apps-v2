package com.example

import com.example.util.admin.AdminDataGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminDataGuardTest {
    @Test
    fun `IDPEL UJI dan periode 209912 tidak pernah tampil`() {
        assertFalse(AdminDataGuard.isDisplayableRow("UJI45858465", "202611"))
        assertFalse(AdminDataGuard.isDisplayableRow("535110000001", "209912"))
        assertFalse(AdminDataGuard.isDisplayablePeriod("209912"))
    }

    @Test
    fun `periode masa depan tidak dipakai dashboard`() {
        assertFalse(AdminDataGuard.isDisplayablePeriod("999912"))
        assertTrue(AdminDataGuard.isDisplayablePeriod(AdminDataGuard.currentPeriod()))
    }

    @Test
    fun `baris produksi tanpa periode tetap dihitung`() {
        assertTrue(AdminDataGuard.isDisplayableRow("535110000001", ""))
    }
}
