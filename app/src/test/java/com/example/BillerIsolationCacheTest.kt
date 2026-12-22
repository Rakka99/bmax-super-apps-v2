package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.CustomerEntity
import com.example.data.repository.BmaxRepository
import com.example.data.repository.CurrentUserContextDto
import com.example.data.repository.UserRole
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pengujian otomatis ISOLASI ANTAR-BILLER pada lapisan CACHE LOKAL (Room) dengan jalur
 * pergantian akun PRODUKSI (applySessionContext — jalur yang sama dipakai
 * hydrateAuthenticatedContext saat login nyata).
 *
 * Skenario:
 * 1) Cache sengaja diisi BARA (data biller lain dengan gardu/tiang/RBM beracun).
 * 2) Predikat scope produksi tidak boleh membiarkan satu baris pun biller lain lolos.
 * 3) Pergantian akun HARUS menghapus baris biller lama secara fisik dari database —
 *    bukan sekadar menyembunyikannya — dan tidak boleh menyeret gardu/tiang/RBM
 *    milik biller lama ke baris biller baru.
 *
 * Nilai gardu/tiang/RBM di file ini adalah DATA UJI, bukan data produksi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BillerIsolationCacheTest {

    private fun entity(
        id: String,
        billerId: String,
        billerName: String,
        gardu: String?,
        tiang: String?,
        rbm: String?,
        period: String = "202609"
    ) = CustomerEntity(
        id = id, name = "N-$id", address = "A-$id", meterNumber = "",
        tariff = "R1", power = "900 VA", customerGroup = "", type = "Pasca Bayar",
        status = "ACTIVE", billerId = billerId, billerName = billerName,
        category = "Preventif", billAmount = 26_797L, penaltyAmount = 0L,
        billPeriod = period, dueDate = "-", isPaid = false,
        gardu = gardu, tiang = tiang, rbm = rbm
    )

    private val wildanCtx = CurrentUserContextDto(
        user_id = "uuid-wildan", email = "wildan@test.local", full_name = "RAHMAT KARDIAT",
        role = "BILLER", active = true, biller_id = "53511.wildan", username = "53511.wildan"
    )
    private val otherCtx = CurrentUserContextDto(
        user_id = "uuid-other", email = "other@test.local", full_name = "BILLER LAIN",
        role = "BILLER", active = true, biller_id = "53511.other", username = "53511.other"
    )

    private suspend fun seed(repo: BmaxRepository) {
        val wildanRows = listOf(
            entity("535110966391", "53511.wildan", "RAHMAT KARDIAT", "JLSC", "402L04", "SAAKKGB"),
            entity("535110967120", "53511.wildan", "RAHMAT KARDIAT", "JLSA", "202R02", "SAAKKGB"),
            entity("535111361683", "53511.wildan", "RAHMAT KARDIAT", "KTYB", "206", "SAAKKGC")
        )
        val poisonedOtherRows = listOf(
            entity("535199900001", "53511.other", "BILLER LAIN", "POISON-G1", "POISON-T1", "SAOTHERA", period = "202608"),
            entity("535199900002", "53511.other", "BILLER LAIN", "POISON-G2", "POISON-T2", "SAOTHERB", period = "202609")
        )
        // NB: seed langsung memakai DAO milik repository yang sama (jalur cache produksi),
        // lalu scope & pembersihan diuji pada jalur yang sama pula.
        val db = AppDatabase.getInstance(ApplicationProvider.getApplicationContext())
        db.customerDao().insertAll(wildanRows + poisonedOtherRows)
    }

    @Test
    fun `cache biller lain tidak pernah lolos ke daftar operasional`() = runBlocking {
        val repo = BmaxRepository(ApplicationProvider.getApplicationContext())
        // Tunggu coroutine init (restoreSession gagal cepat tanpa sesi — dibiarkan, bukan bagian test).
        Thread.sleep(600)

        seed(repo)
        repo.applySessionContext(wildanCtx, UserRole.BILLER)

        val scoped = repo.scopedCustomers.first()
        assertEquals("hanya baris milik biller login yang boleh tampil", 3, scoped.size)
        assertTrue(
            "semua baris harus milik 53511.wildan",
            scoped.all { it.billerId.equals("53511.wildan", ignoreCase = true) }
        )
        assertTrue(
            "nilai gardu/tiang biller lain tidak boleh bocor ke daftar",
            scoped.none { it.gardu?.startsWith("POISON") == true || it.tiang?.startsWith("POISON") == true }
        )
        // Fidelity per baris: IDPEL → gardu/tiang/RBM pasangannya benar, tidak ada pertukaran.
        val byId = scoped.associateBy { it.id }
        assertEquals("JLSC", byId["535110966391"]?.gardu)
        assertEquals("402L04", byId["535110966391"]?.tiang)
        assertEquals("SAAKKGB", byId["535110966391"]?.rbm)
        assertEquals("KTYB", byId["535111361683"]?.gardu)
        assertEquals("206", byId["535111361683"]?.tiang)
        assertEquals("SAAKKGC", byId["535111361683"]?.rbm)
    }

    @Test
    fun `ganti akun menghapus baris biller lama secara fisik dan tidak menyeret nilai lama`() = runBlocking {
        val repo = BmaxRepository(ApplicationProvider.getApplicationContext())
        Thread.sleep(600)

        seed(repo)
        repo.applySessionContext(wildanCtx, UserRole.BILLER)
        repo.applySessionContext(otherCtx, UserRole.BILLER)

        assertEquals("identitas operasional harus pindah ke biller baru", "53511.other", repo.currentUser.value.id)

        val db = AppDatabase.getInstance(ApplicationProvider.getApplicationContext())
        val physicallyLeft = db.customerDao().getAllCustomersList()
        assertTrue(
            "baris biller lama HARUS terhapus dari database lokal, bukan disembunyikan",
            physicallyLeft.none { it.billerId.equals("53511.wildan", ignoreCase = true) }
        )

        val scoped = repo.scopedCustomers.first()
        assertTrue("daftar biller baru hanya berisi barisnya sendiri", scoped.isNotEmpty())
        assertTrue(
            scoped.all { it.billerId.equals("53511.other", ignoreCase = true) }
        )
        assertTrue(
            "gardu/tiang/RBM milik biller lama tidak boleh muncul pada baris biller baru",
            scoped.none {
                it.gardu in setOf("JLSC", "JLSA", "KTYB") ||
                    it.tiang in setOf("402L04", "202R02", "206") ||
                    it.rbm in setOf("SAAKKGB", "SAAKKGC")
            }
        )
        assertTrue(
            "identitas biller lama tidak boleh tertinggal pada baris mana pun",
            physicallyLeft.none { it.billerName == "RAHMAT KARDIAT" }
        )
    }

    @Test
    fun `state invoice dan total direset saat pergantian akun`() = runBlocking {
        val repo = BmaxRepository(ApplicationProvider.getApplicationContext())
        Thread.sleep(600)

        seed(repo)
        repo.applySessionContext(wildanCtx, UserRole.BILLER)
        val totalSebelum = repo.operationalCustomerTotal.value
        repo.applySessionContext(otherCtx, UserRole.BILLER)

        assertEquals("total pelanggan scope wajib kembali ke 0 saat pindah akun", 0L, repo.operationalCustomerTotal.value)
        assertFalse("flag error operasional tidak boleh tertinggal dari akun lama", repo.operationalCustomerError.value)
        assertEquals("periode aktif wajib direset", "", repo.activeBillingPeriod.value)
        assertTrue(
            "state total harus terbaca sebelum switch (bukan crash/stub)",
            totalSebelum >= 0L
        )
    }
}
