package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.CustomerEntity
import com.example.data.repository.BmaxRepository
import com.example.data.repository.SupabaseRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pengujian jalur PRODUKSI penerapan perubahan status tagihan dari Supabase Realtime
 * ([BmaxRepository.applyBillingStatusUpdate]) pada cache lokal.
 *
 * Yang dibuktikan:
 * 1) UPDATE `billings.status = PAID` hanya mengubah baris pelanggan yang cocok (via customer_id),
 *    bukan seluruh daftar.
 * 2) `PAID -> UNPAID` juga diterapkan tanpa refresh manual.
 * 3) Status di luar PAID/UNPAID atau customer_id asing tidak menyentuh data yang ada.
 *
 * Nilai pada file ini adalah DATA UJI, bukan data produksi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BillingStatusRealtimeTest {

    private fun entity(idpel: String, serverId: String, isPaid: Boolean) = CustomerEntity(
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
        billPeriod = "202609",
        dueDate = "-",
        isPaid = isPaid
    )

    private fun seed(context: Context): BmaxRepository {
        val db = AppDatabase.getInstance(context)
        runBlocking {
            db.customerDao().insertAll(
                listOf(
                    entity("535110966391", "uuid-a", false),
                    entity("535110967120", "uuid-b", false)
                )
            )
        }
        return BmaxRepository(context)
    }

    @Test
    fun `update PAID lalu UNPAID hanya mengubah baris yang cocok`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(600)

        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(
                billingId = "bill-1",
                customerId = "uuid-a",
                period = "",
                status = "PAID"
            )
        )
        val afterPaid = repo.allCustomers.first().associateBy { it.serverId }
        assertTrue("baris yang cocok harus menjadi lunas", afterPaid["uuid-a"]!!.isPaid)
        assertFalse("baris lain tidak boleh ikut berubah", afterPaid["uuid-b"]!!.isPaid)

        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(
                billingId = "bill-1",
                customerId = "uuid-a",
                period = "",
                status = "UNPAID"
            )
        )
        val afterUnpaid = repo.allCustomers.first().associateBy { it.serverId }
        assertFalse("status harus kembali belum lunas tanpa refresh manual", afterUnpaid["uuid-a"]!!.isPaid)
        assertFalse("baris lain tetap tidak tersentuh", afterUnpaid["uuid-b"]!!.isPaid)

        repo.stopRealtimeBillingStatus()
    }

    @Test
    fun `status tidak dikenal dan customer asing tidak mengubah data`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = seed(context)
        Thread.sleep(600)

        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(customerId = "uuid-a", period = "", status = "OVERDUE")
        )
        repo.applyBillingStatusUpdate(
            SupabaseRepository.BillingStatusUpdate(customerId = "uuid-asing", period = "", status = "PAID")
        )

        val rows = repo.allCustomers.first().associateBy { it.serverId }
        assertFalse("status non-kanonik tidak boleh dianggap lunas", rows["uuid-a"]!!.isPaid)
        assertFalse("customer asing tidak boleh muncul/berubah", rows["uuid-b"]!!.isPaid)

        repo.stopRealtimeBillingStatus()
    }
}
