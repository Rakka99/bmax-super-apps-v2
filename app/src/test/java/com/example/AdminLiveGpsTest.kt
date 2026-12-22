package com.example

import com.example.data.repository.LiveBillerLocationDto
import com.example.util.admin.AdminLiveGps
import com.example.util.admin.AdminUserSearch
import com.example.util.admin.AdminWilayahTagihan
import com.example.data.repository.WilayahTagihanDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regresi fitur Role Admin yang diperbaiki:
 *  - Pencarian Pengguna/Biller harus benar-benar menyaring (bukan daftar statis).
 *  - Monitoring GPS memakai POSISI LIVE (heartbeat), bukan kunjungan lapangan terakhir.
 *  - Menu Tagihan mengelompokkan 8 wilayah operasional walau ejaan server beda spasi.
 */
class AdminLiveGpsTest {

    private fun live(
        id: String,
        name: String?,
        username: String?,
        lat: Double,
        lng: Double,
        ageSeconds: Double,
        region: String? = "Utara"
    ) = LiveBillerLocationDto(
        profile_id = id,
        username = username,
        full_name = name,
        role = "BILLER",
        region_name = region,
        latitude = lat,
        longitude = lng,
        accuracy_m = 12.0,
        age_seconds = ageSeconds
    )

    @Test
    fun liveRowsShowBillerNameAndAreSortedByFreshness() {
        val users = AdminLiveGps.toUsers(
            listOf(
                live("p1", "ADI SUTISNA", "53511.adipsh", -6.84, 107.92, 300.0),
                live("p2", "RAHMAT", "53511.rahmat", -6.85, 107.93, 30.0)
            )
        )
        assertEquals(2, users.size)
        // Nama biller (bukan UUID) tampil di daftar & marker peta.
        assertEquals("RAHMAT", users[0].name)
        assertEquals("ADI SUTISNA", users[1].name)
        assertEquals("Utara", users[0].region)
        // Urut dari posisi paling baru.
        assertTrue((users[0].gpsTimestampMs ?: 0L) > (users[1].gpsTimestampMs ?: 0L))
    }

    @Test
    fun freshnessUsesServerAge() {
        val users = AdminLiveGps.toUsers(
            listOf(
                live("p1", "A", "a", -6.84, 107.92, 30.0),
                live("p2", "B", "b", -6.84, 107.92, 600.0),
                live("p3", "C", "c", -6.84, 107.92, 1800.0)
            )
        )
        val byName = users.associateBy { it.name }
        assertEquals(com.example.util.admin.AdminGpsUser.GpsStatus.LIVE, byName["A"]!!.gpsStatus)
        assertEquals(com.example.util.admin.AdminGpsUser.GpsStatus.RECENT, byName["B"]!!.gpsStatus)
        assertEquals(com.example.util.admin.AdminGpsUser.GpsStatus.STALE, byName["C"]!!.gpsStatus)
        val counts = AdminLiveGps.counts(users)
        assertEquals(1, counts.live)
        assertEquals(1, counts.recent)
        assertEquals(1, counts.stale)
    }

    @Test
    fun invalidOrZeroCoordinatesAreDropped() {
        val users = AdminLiveGps.toUsers(
            listOf(
                live("p1", "ZERO", "z", 0.0, 0.0, 10.0),
                live("p2", "BAD", "b", 123.0, 200.0, 10.0),
                live("p3", "OK", "o", -6.84, 107.92, 10.0)
            )
        )
        assertEquals(1, users.size)
        assertEquals("OK", users[0].name)
    }

    @Test
    fun fallbackNameUsesUsernameWhenFullNameMissing() {
        val users = AdminLiveGps.toUsers(listOf(live("p1", null, "53511.adipsh", -6.84, 107.92, 5.0)))
        assertEquals("53511.adipsh", users[0].name)
    }

    @Test
    fun liveRowCarriesBillerIdentityForProfileDetail() {
        val row = live("p1", "ADI SUTISNA", "53511.adipsh", -6.84, 107.92, 5.0).copy(
            biller_id = "53511.adipsh",
            photo_url = "https://example.test/adi.png"
        )
        val user = AdminLiveGps.toUsers(listOf(row)).single()
        assertEquals("53511.adipsh", user.billerUsername)
        assertEquals("53511.adipsh", user.billerId)
        assertEquals("https://example.test/adi.png", user.photoUrl)
    }

    @Test
    fun userSearchFindsByUsernameNameAndCode() {
        assertTrue(
            AdminUserSearch.matches(
                username = "53511.adipsh", fullName = "ADI SUTISNA", billerId = "53511.adipsh",
                billerCode = "SAAKK01", kodePetugas = "KP-01", ulpId = "ulp1", role = "BILLER",
                email = "adi@bmax.local", query = "adipsh"
            )
        )
        assertTrue(
            AdminUserSearch.matches(
                username = "53511.adipsh", fullName = "ADI SUTISNA", billerId = null,
                billerCode = null, kodePetugas = null, ulpId = null, role = "BILLER",
                email = null, query = "adi sutisna"
            )
        )
        assertFalse(
            AdminUserSearch.matches(
                username = "53511.adipsh", fullName = "ADI SUTISNA", billerId = null,
                billerCode = null, kodePetugas = null, ulpId = null, role = "BILLER",
                email = null, query = "wildan"
            )
        )
    }

    @Test
    fun wilayahCardsAreOrderedForAllEightPinnedNames() {
        val cards = listOf(
            WilayahTagihanDto(wilayah = "Tomo", billing_count = 5, total_amount = 10.0),
            WilayahTagihanDto(wilayah = "Tanjung Kerta", billing_count = 3),
            WilayahTagihanDto(wilayah = "Jati Gede", billing_count = 0),
            WilayahTagihanDto(wilayah = "Utara", billing_count = 100),
            WilayahTagihanDto(wilayah = "Lain-lain", billing_count = 1)
        ).map { AdminWilayahTagihan.cardOf(it) }

        val ordered = AdminWilayahTagihan.order(cards)
        assertEquals("Utara", ordered[0].wilayah)
        // "Tanjung Kerta" (server) dikenali sebagai "Tanjungkerta" (8 wilayah Admin).
        assertEquals(5, AdminWilayahTagihan.pinnedIndex("Tanjung Kerta"))
        // "Jati Gede" dikenali sebagai "Jatigede".
        assertEquals(7, AdminWilayahTagihan.pinnedIndex("Jati Gede"))
        assertEquals(5, ordered.size)
        assertTrue(ordered.any { it.wilayah == "Lain-lain" })
    }

    @Test
    fun pinnedNamesMatchUserSpelling() {
        val pins = AdminWilayahTagihan.PINNED
        assertEquals(8, pins.size)
        assertEquals(
            listOf("Utara", "Selatan", "Situraja", "Cimalaka", "Sekarwangi", "Tanjungkerta", "Tomo", "Jatigede"),
            pins
        )
    }
}
