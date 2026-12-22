package com.example

import com.example.data.local.entity.CustomerEntity
import com.example.data.repository.BmaxRepository
import com.example.data.repository.SupabaseRepository
import com.example.data.repository.UserRole
import com.example.data.repository.UserSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pengujian otomatis ISOLASI ANTAR-BILLER pada lapisan logika (tanpa jaringan).
 *
 * Yang dibuktikan di sini:
 * 1) Predikat scope daftar operasional memakai LOGIKA PRODUKSI yang sama
 *    (BmaxRepository.isCustomerInScope — bukan salinan aturan di test).
 * 2) Mapper DTO→tampilan membawa gardu/tiang/RBM/biller PER BARIS: jika mapper pernah
 *    menumpuk nilai global (shared/global value), baris akan tertukar dan test ini jatuh.
 * 3) RBM memakai EXACT match dengan prioritas customers → billing → topologi, tanpa
 *    prefix/startsWith/contains.
 *
 * Nilai IDPEL/gardu/tiang di file ini adalah DATA UJI, bukan data produksi yang
 * dibakar ke aplikasi (aplikasi tetap membaca semuanya dari database).
 */
class BillerIsolationLogicTest {

    private fun entity(
        id: String,
        billerId: String,
        billerName: String,
        gardu: String?,
        tiang: String?,
        rbm: String?,
        period: String = "202609",
        category: String = "Preventif"
    ) = CustomerEntity(
        id = id, name = "N-$id", address = "A-$id", meterNumber = "",
        tariff = "R1", power = "900 VA", customerGroup = "", type = "Pasca Bayar",
        status = "ACTIVE", billerId = billerId, billerName = billerName,
        category = category, billAmount = 26_797L, penaltyAmount = 0L,
        billPeriod = period, dueDate = "-", isPaid = false,
        gardu = gardu, tiang = tiang, rbm = rbm
    )

    // ---------------------------------------------------------------
    // 1) Predikat scope produksi
    // ---------------------------------------------------------------

    @Test
    fun `predikat scope hanya menerima pelanggan milik biller yang sedang login`() {
        val wildan = UserSession(id = "53511.wildan", role = UserRole.BILLER, name = "RAHMAT KARDIAT")
        val own = entity("535110966391", "53511.wildan", "RAHMAT KARDIAT", "JLSC", "402L04", "SAAKKGB")
        val other = entity("535199999999", "53511.rahmat", "BILLER LAIN", "WRONG-GARDU", "WRONG-TIANG", "SAOTHERA")

        assertTrue(BmaxRepository.isCustomerInScope(own, wildan, "202609"))
        assertFalse(
            "Baris biller lain TIDAK BOLEH lolos scope daftar operasional",
            BmaxRepository.isCustomerInScope(other, wildan, "202609")
        )
    }

    @Test
    fun `predikat scope toleran kapital dan spasi tetapi tetap exact match bukan prefix`() {
        val session = UserSession(id = " 53511.Wildan ", role = UserRole.BILLER)
        val own = entity("x1", " 53511.WILDAN ", "RAHMAT KARDIAT", null, null, null)
        val nearMiss = entity("x2", "53511.wildan2", "BILLER LAIN", null, null, null)
        val prefixTrick = entity("x3", "53511.wildan-tambahan", "BILLER LAIN", null, null, null)

        assertTrue("ID biller dengan beda kapital/spasi tetap dianggap milik sendiri", BmaxRepository.isCustomerInScope(own, session, "202609"))
        assertFalse("biller_id serupa tapi tidak sama tidak boleh lolos", BmaxRepository.isCustomerInScope(nearMiss, session, "202609"))
        assertFalse("prefix/contains TIDAK boleh dianggap match", BmaxRepository.isCustomerInScope(prefixTrick, session, "202609"))
    }

    @Test
    fun `predikat scope memfilter periode aktif dan mengizinkan pelanggan belum ditagih`() {
        val session = UserSession(id = "53511.wildan", role = UserRole.BILLER)
        val sep = entity("p1", "53511.wildan", "RAHMAT KARDIAT", null, null, null, period = "202609")
        val aug = entity("p2", "53511.wildan", "RAHMAT KARDIAT", null, null, null, period = "202608")

        assertTrue(BmaxRepository.isCustomerInScope(sep, session, "202609"))
        assertFalse(
            "baris periode lama tidak boleh lolos scope periode aktif",
            BmaxRepository.isCustomerInScope(aug, session, "202609")
        )
        assertTrue(
            "pelanggan tanpa tagihan periode aktif tetap milik scope (tidak boleh hilang)",
            BmaxRepository.isCustomerInScope(sep, session, "")
        )
    }

    @Test
    fun `predikat scope membawa IRISAN unpaid periode sebelumnya ke periode aktif`() {
        val session = UserSession(id = "53511.wildan", role = UserRole.BILLER)
        val carried = entity(
            "irisan-lama", "53511.wildan", "RAHMAT KARDIAT", null, null, null,
            period = "202608", category = "Irisan"
        )
        assertTrue(
            "IRISAN UNPAID bulan lalu harus tetap masuk daftar tugas periode aktif",
            BmaxRepository.isCustomerInScope(carried, session, "202609")
        )
        assertFalse(
            "IRISAN yang sudah PAID tidak dibawa ke periode aktif (lihat lewat Bulan Lalu)",
            BmaxRepository.isCustomerInScope(carried.copy(isPaid = true), session, "202609")
        )
        assertFalse(
            "PREVENTIF dari periode lama tetap tidak boleh masuk scope",
            BmaxRepository.isCustomerInScope(carried.copy(category = "Preventif"), session, "202609")
        )
        assertFalse(
            "hanya periode tepat sebelumnya yang boleh dibawa",
            BmaxRepository.isCustomerInScope(carried.copy(billPeriod = "202607"), session, "202609")
        )
    }

    @Test
    fun `role non-biller memang melihat lintas biller sesuai desain`() {
        val admin = UserSession(id = "admin-uuid", role = UserRole.ADMIN)
        val any = entity("p1", "53511.wildan", "RAHMAT KARDIAT", null, null, null)
        assertTrue("admin/supervisor memang tidak dibatasi biller (by design)", BmaxRepository.isCustomerInScope(any, admin, "202609"))
    }

    // ---------------------------------------------------------------
    // 2) Mapper per-baris: tidak ada pertukaran gardu/tiang/RBM/biller
    // ---------------------------------------------------------------

    @Test
    fun `mapper membawa gardu tiang rbm biller per baris tanpa tertukar`() {
        val repo = SupabaseRepository()
        val customerA = SupabaseRepository.ScopeCustomerRowDto(
            id = "uuid-A", id_pelanggan = "535110966391", nama = "A ARIPIN",
            alamat = "Kp. A", tarif = "R1", daya = 900, status = "ACTIVE",
            biller_id = "53511.wildan", rbm_code = "SAAKKGB"
        )
        val customerB = SupabaseRepository.ScopeCustomerRowDto(
            id = "uuid-B", id_pelanggan = "535110967120", nama = "B LAIN",
            alamat = "Kp. B", tarif = "R1", daya = 900, status = "ACTIVE",
            biller_id = "53511.wildan", rbm_code = "SAAKKGC"
        )
        val billing = SupabaseRepository.ScopeBillingRowDto(
            id = "bill-A", customer_id = "uuid-A", category = "irisan", status = "UNPAID",
            total_amount = 29_297L, penalty = 0L, period = "202609", due_date = "2026-09-20",
            rbm_code = "SAAKKGA", biller_id = "53511.wildan"
        )
        // Topologi sengaja DIBALIK antar baris: bila mapper menumpuk nilai global,
        // kedua baris akan membawa nilai yang sama dan test ini jatuh.
        val dtoA = repo.buildOperationalDto(
            customerA, billing, "535110966391", "202609",
            gardu = "JLSC", tiang = "402L04", billerName = "RAHMAT KARDIAT", topologyRbm = "SAAKKGZ"
        )
        val dtoB = repo.buildOperationalDto(
            customerB, null, "535110967120", "202609",
            gardu = "JLSA", tiang = "202R02", billerName = "RAHMAT KARDIAT", topologyRbm = "SAAKKGZ"
        )

        assertEquals("JLSC", dtoA.gardu)
        assertEquals("402L04", dtoA.tiang)
        assertEquals("JLSA", dtoB.gardu)
        assertEquals("202R02", dtoB.tiang)
        assertNotEquals("gardu dua baris tidak boleh tertukar/tertumpuk", dtoA.gardu, dtoB.gardu)
        assertNotEquals("tiang dua baris tidak boleh tertukar/tertumpuk", dtoA.tiang, dtoB.tiang)

        // RBM: customers.rbm_code menang atas billing/topologi (exact, bukan prefix)
        assertEquals("SAAKKGB", dtoA.rbm_code)
        assertEquals("SAAKKGC", dtoB.rbm_code)

        // Biller per baris: id + nama master, bukan nilai biller lain
        assertEquals("53511.wildan", dtoA.biller_id)
        assertEquals("RAHMAT KARDIAT", dtoA.biller_name)
        assertEquals("53511.wildan", dtoB.biller_id)
        assertEquals("RAHMAT KARDIAT", dtoB.biller_name)

        // Kategori murni dari billing.category (dinormalisasi huruf besar)
        assertEquals("IRISAN", dtoA.category)
        assertEquals("A ARIPIN", dtoA.nama)
        assertEquals("B LAIN", dtoB.nama)
    }

    @Test
    fun `mapper fallback rbm ke billing lalu topologi tanpa prefix`() {
        val repo = SupabaseRepository()
        val noRbmCustomer = SupabaseRepository.ScopeCustomerRowDto(
            id = "uuid-C", id_pelanggan = "535111361683", nama = "C", biller_id = "53511.wildan", rbm_code = null
        )
        val billingRbm = SupabaseRepository.ScopeBillingRowDto(rbm_code = "SAAKKGD", period = "202609")

        val dto = repo.buildOperationalDto(noRbmCustomer, billingRbm, "535111361683", "202609", topologyRbm = "SAAKKGZ")
        assertEquals("billing.rbm_code adalah fallback pertama", "SAAKKGD", dto.rbm_code)
        assertTrue("baris billing menandai pelanggan sudah ditagih", dto.has_billing)

        val dtoTopo = repo.buildOperationalDto(noRbmCustomer, null, "535111361683", "202609", topologyRbm = "SAAKKGZ")
        assertEquals("fallback terakhir adalah topologi", "SAAKKGZ", dtoTopo.rbm_code)
        assertFalse("tanpa baris billing pelanggan ditandai belum ditagih", dtoTopo.has_billing)
    }

    @Test
    fun `kategori default hanya ketika tidak ada baris billing periode aktif`() {
        val repo = SupabaseRepository()
        val customer = SupabaseRepository.ScopeCustomerRowDto(id = "u", id_pelanggan = "p", biller_id = "53511.wildan")
        val dto = repo.buildOperationalDto(customer, null, "p", "202609")
        assertEquals("PREVENTIF", dto.category)
        assertEquals("periode tampilan mengikuti periode aktif", "202609", dto.bill_period)
        assertEquals("p", dto.id_pelanggan)
        assertEquals("53511.wildan", dto.biller_id)
        assertFalse("tanpa billing bukan pelanggan Belum Bayar", dto.has_billing)
    }
}
