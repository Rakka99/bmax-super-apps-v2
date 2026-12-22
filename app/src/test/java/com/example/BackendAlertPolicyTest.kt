package com.example

import com.example.util.BackendAlertDecision
import com.example.util.BackendAlertPolicy
import com.example.util.BackendIssue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Perilaku notifikasi gangguan backend: hanya transisi jalur WAJIB/backend yang menotifikasi,
 * banner offline/Mode Offline senyap, kegagalan harus BERURUTAN (blip jaringan sesaat senyap),
 * kondisi perangkat yang belum pasti (Doze/latar belakang) menahan notifikasi, pulih selalu
 * mencabut, dan cooldown menahan spam.
 */
class BackendAlertPolicyTest {

    private val failure = BackendIssue(
        title = "Backend tidak merespons",
        detail = "Tidak ada respons dari server.",
        fieldsFailed = listOf("KPI periode aktif"),
        optionalFailed = emptyList(),
        offline = false,
        checkedAtMillis = 1_000L
    )

    @Before
    fun reset() = BackendAlertPolicy.resetForTest()

    @Test
    fun `kegagalan berurutan menotifikasi setelah tiga kali lalu senyap selama masih berjalan`() {
        // Dua percobaan pertama belum cukup bukti gangguan → senyap (bukan spam tiap menit).
        assertTrue(BackendAlertPolicy.decide(failure, nowMillis = 10_000L) is BackendAlertDecision.Silent)
        assertTrue(BackendAlertPolicy.decide(failure, nowMillis = 40_000L) is BackendAlertDecision.Silent)
        val third = BackendAlertPolicy.decide(failure, nowMillis = 70_000L)
        assertTrue(third is BackendAlertDecision.Notify)
        assertEquals("Backend tidak merespons", (third as BackendAlertDecision.Notify).title)
        assertEquals(3, BackendAlertPolicy.failureStreak())
        // Gangguan yang sama masih berjalan: tidak diulang.
        assertTrue(BackendAlertPolicy.decide(failure, nowMillis = 100_000L) is BackendAlertDecision.Silent)
        assertTrue(BackendAlertPolicy.decide(failure, nowMillis = 130_000L) is BackendAlertDecision.Silent)
    }

    @Test
    fun `kegagalan sesaat yang langsung pulih tidak pernah menotifikasi`() {
        // Pola nyata saat aplikasi di latar belakang: gagal–berhasil–gagal dalam hitungan detik.
        repeat(8) { index ->
            val base = 1_000L + index * 2_000L
            assertTrue(BackendAlertPolicy.decide(failure, nowMillis = base) is BackendAlertDecision.Silent)
            assertTrue(BackendAlertPolicy.decide(null, nowMillis = base + 1_000L) is BackendAlertDecision.Silent)
        }
        assertEquals("hitungan direset setiap kali pulih", 0, BackendAlertPolicy.failureStreak())
        assertFalse(BackendAlertPolicy.isAlerting())
    }

    @Test
    fun `kondisi perangkat belum pasti menahan notifikasi sampai bisa dipastikan`() {
        // Perangkat tertidur / aplikasi di latar belakang tanpa pengecualian baterai.
        assertTrue(
            BackendAlertPolicy.decide(failure, nowMillis = 1_000L, suppressNotify = true)
                is BackendAlertDecision.Silent
        )
        assertTrue(
            BackendAlertPolicy.decide(failure, nowMillis = 2_000L, suppressNotify = true)
                is BackendAlertDecision.Silent
        )
        assertTrue(
            BackendAlertPolicy.decide(failure, nowMillis = 3_000L, suppressNotify = true)
                is BackendAlertDecision.Silent
        )
        // Perangkat kembali aktif dan backend tetap tidak menjawab → barulah diberi tahu.
        assertTrue(
            BackendAlertPolicy.decide(failure, nowMillis = 4_000L, suppressNotify = false)
                is BackendAlertDecision.Notify
        )
    }

    @Test
    fun `banner perangkat offline dan mode offline tidak menotifikasi`() {
        val offline = failure.copy(offline = true, fieldsFailed = emptyList())
        assertTrue(BackendAlertPolicy.decide(offline, nowMillis = 1_000L) is BackendAlertDecision.Silent)
        assertTrue(BackendAlertPolicy.decide(null, nowMillis = 2_000L) is BackendAlertDecision.Silent)
    }

    @Test
    fun `jalur opsional gagal saja tidak menotifikasi`() {
        val optionalOnly = failure.copy(
            fieldsFailed = emptyList(),
            optionalFailed = listOf("Ranking biller (RPC)", "Peringkat saya")
        )
        assertTrue(BackendAlertPolicy.decide(optionalOnly, nowMillis = 1_000L) is BackendAlertDecision.Silent)
    }

    @Test
    fun `pulih mencabut lalu cooldown menahan notifikasi ulang`() {
        assertTrue(BackendAlertPolicy.decide(failure, nowMillis = 10_000L) is BackendAlertDecision.Silent)
        assertTrue(BackendAlertPolicy.decide(failure, nowMillis = 20_000L) is BackendAlertDecision.Silent)
        assertTrue(BackendAlertPolicy.decide(failure, nowMillis = 30_000L) is BackendAlertDecision.Notify)
        assertTrue(BackendAlertPolicy.decide(null, nowMillis = 40_000L) is BackendAlertDecision.Resolve)
        assertEquals("pulih mereset hitungan kegagalan", 0, BackendAlertPolicy.failureStreak())
        // Gagal lagi dalam jendela cooldown (5 menit): dianggap gangguan yang sama → senyap,
        // walaupun sudah tiga kali berurutan.
        assertTrue(BackendAlertPolicy.decide(failure, nowMillis = 60_000L) is BackendAlertDecision.Silent)
        assertTrue(BackendAlertPolicy.decide(failure, nowMillis = 70_000L) is BackendAlertDecision.Silent)
        assertTrue(BackendAlertPolicy.decide(failure, nowMillis = 80_000L) is BackendAlertDecision.Silent)
        // Setelah cooldown lewat: petugas diberi tahu lagi.
        assertTrue(
            BackendAlertPolicy.decide(failure, nowMillis = 40_000L + BackendAlertPolicy.DEFAULT_COOLDOWN_MS)
                is BackendAlertDecision.Notify
        )
    }

    @Test
    fun `pulih tanpa notifikasi aktif adalah silent`() {
        assertTrue(BackendAlertPolicy.decide(null, nowMillis = 5_000L) is BackendAlertDecision.Silent)
    }
}
