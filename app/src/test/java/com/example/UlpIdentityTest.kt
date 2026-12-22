package com.example

import com.example.util.UlpIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UlpIdentityTest {

    @Test
    fun `kode ULP pada username menentukan judul struk`() {
        assertEquals("TANJUNGSARI", UlpIdentity.displayName("53517.wildan"))
        assertEquals("SUMEDANG KOTA", UlpIdentity.displayName("53511.wildan"))
    }

    @Test
    fun `nama master Tanjung Sari dinormalisasi ke TANJUNGSARI`() {
        assertEquals("TANJUNGSARI", UlpIdentity.displayName("supervisor", "Tanjung Sari"))
        assertEquals("TANJUNGSARI", UlpIdentity.displayName("supervisor", "ULP TANJUNG-SARI"))
        assertEquals("SUMEDANG KOTA", UlpIdentity.displayName("supervisor", "Sumedang Kota"))
    }

    @Test
    fun `kode ULP tidak diambil dari IDPEL panjang`() {
        assertNull(UlpIdentity.code("535110734900"))
        assertEquals("53517", UlpIdentity.code("53517.wildan"))
    }
}
