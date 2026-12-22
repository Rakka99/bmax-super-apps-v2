package com.example

import com.example.util.ListScrollAnchor
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Posisi daftar Info Pelanggan harus kembali ke pelanggan yang sedang dibuka setelah
 * pengguna masuk ke detail lalu kembali — bukan ke baris pertama.
 */
class ListScrollAnchorTest {

    private val ids = listOf("a", "b", "c", "d", "e")
    private fun indexOf(id: String): Int = ids.indexOf(id)

    @Test
    fun `jangkar yang masih ada dipakai lebih dulu`() {
        assertEquals(
            3,
            ListScrollAnchor.restoreIndex(
                anchorId = "d",
                openedId = "a",
                savedIndex = 0,
                itemCount = ids.size,
                indexOfId = ::indexOf
            )
        )
    }

    @Test
    fun `pelanggan yang dibuka dipakai bila jangkar sudah hilang`() {
        assertEquals(
            4,
            ListScrollAnchor.restoreIndex(
                anchorId = "zz",
                openedId = "e",
                savedIndex = 0,
                itemCount = ids.size,
                indexOfId = ::indexOf
            )
        )
    }

    @Test
    fun `indeks lama dijepit bila kedua id tidak ditemukan`() {
        assertEquals(
            4,
            ListScrollAnchor.restoreIndex(
                anchorId = "zz",
                openedId = "yy",
                savedIndex = 99,
                itemCount = ids.size,
                indexOfId = ::indexOf
            )
        )
        assertEquals(
            0,
            ListScrollAnchor.restoreIndex(
                anchorId = null,
                openedId = null,
                savedIndex = -3,
                itemCount = ids.size,
                indexOfId = ::indexOf
            )
        )
    }

    @Test
    fun `daftar kosong selalu kembali ke nol`() {
        assertEquals(
            0,
            ListScrollAnchor.restoreIndex(
                anchorId = "a",
                openedId = "b",
                savedIndex = 7,
                itemCount = 0,
                indexOfId = ::indexOf
            )
        )
    }
}
