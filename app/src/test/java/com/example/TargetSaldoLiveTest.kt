package com.example

import com.example.data.repository.DashboardOperationalStats
import com.example.data.repository.UserRole
import com.example.data.repository.UserSession
import com.example.data.repository.withBillingStatusDelta
import com.example.ui.screens.dashboard.buildTargetSaldoInputs
import com.example.util.SaldoTargetCalculator
import com.example.util.SaldoTargetMilestone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Target saldo BILLER harus mengikuti KPI scope yang sama dengan kartu performa. Saat satu
 * tagihan berubah menjadi PAID, saldo berjalan turun dan progres target naik tanpa menunggu
 * pembacaan ulang baris ranking.
 */
class TargetSaldoLiveTest {

    private val biller = UserSession(
        id = "53511.wildan",
        role = UserRole.BILLER,
        name = "RAHMAT KARDIAT"
    )

    @Test
    fun `progres target bergerak saat saldo unpaid turun setelah lunas`() {
        val before = DashboardOperationalStats(
            totalCustomers = 1_278,
            paidCustomers = 328,
            unpaidCustomers = 950,
            totalAmount = 177_000_000,
            paidAmount = 31_673_136,
            unpaidAmount = 145_326_864,
            periodBillingCount = 1_278
        )
        val after = before.copy(
            paidCustomers = before.paidCustomers + 1,
            unpaidCustomers = before.unpaidCustomers - 1,
            paidAmount = before.paidAmount + 2_821_152,
            unpaidAmount = before.unpaidAmount - 2_821_152
        )

        val beforeInput = buildTargetSaldoInputs(
            rankings = emptyList(),
            stats = before,
            currentUser = biller,
            activePeriod = "202611"
        ).single()
        val afterInput = buildTargetSaldoInputs(
            rankings = emptyList(),
            stats = after,
            currentUser = biller,
            activePeriod = "202611"
        ).single()

        assertEquals(before.totalAmount, beforeInput.saldoAwal)
        assertEquals(before.unpaidAmount, beforeInput.saldoBerjalan)
        assertEquals(after.totalAmount, afterInput.saldoAwal)
        assertEquals(after.unpaidAmount, afterInput.saldoBerjalan)

        val milestone = SaldoTargetMilestone.TGL_20
        val beforeProgress = SaldoTargetCalculator.calculate(beforeInput, milestone).progressPct
        val afterProgress = SaldoTargetCalculator.calculate(afterInput, milestone).progressPct
        assertTrue(
            "progres harus naik setelah tagihan LUNAS",
            afterProgress > beforeProgress
        )
    }

    @Test
    fun `event PAID langsung menggeser saldo dan progres target`() {
        val before = DashboardOperationalStats(
            totalAmount = 177_000_000,
            paidAmount = 31_673_136,
            unpaidAmount = 145_326_864
        )
        val amount = 2_821_152L
        val after = before.withBillingStatusDelta(isPaid = true, amount = amount)

        assertEquals(before.totalAmount, after.totalAmount)
        assertEquals(before.paidAmount + amount, after.paidAmount)
        assertEquals(before.unpaidAmount - amount, after.unpaidAmount)
        assertEquals(
            before.paidAmount + before.unpaidAmount,
            after.paidAmount + after.unpaidAmount
        )

        val milestone = SaldoTargetMilestone.TGL_20
        val beforeInput = buildTargetSaldoInputs(emptyList(), before, biller, "202611").single()
        val afterInput = buildTargetSaldoInputs(emptyList(), after, biller, "202611").single()
        assertTrue(
            "pergeseran optimistis event PAID harus menaikkan progres",
            SaldoTargetCalculator.calculate(afterInput, milestone).progressPct >
                SaldoTargetCalculator.calculate(beforeInput, milestone).progressPct
        )
    }
}
