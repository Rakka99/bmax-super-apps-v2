package com.example.util

/**
 * PEMULIHAN POSISI DAFTAR setelah layar ditinggalkan (mis. membuka detail pelanggan lalu
 * kembali). Layar daftar menyimpan pelanggan jangkar — baris teratas yang terlihat — beserta
 * indeks/offset-nya. Saat daftar kembali aktif, urutan atau isi daftar bisa sudah berubah
 * (sweep cache, filter, penambahan pelanggan baru), sehingga indeks lama belum tentu menunjuk
 * pelanggan yang sama. Karena itu ID jangkar dicari lebih dulu, baru indeks lama.
 *
 * Murni (tanpa I/O dan tanpa state) supaya mudah diuji unit test.
 */
object ListScrollAnchor {

    /**
     * Indeks baris pertama yang harus ditampilkan saat daftar kembali aktif.
     *
     * Prioritas:
     *  1. Pelanggan jangkar (baris teratas saat layar ditinggalkan) bila masih ada.
     *  2. Pelanggan yang terakhir dibuka, bila jangkar sudah tidak ada.
     *  3. Indeks lama, dijepit ke rentang daftar saat ini.
     *
     * @param itemCount jumlah baris daftar saat ini; 0 berarti daftar belum siap.
     * @return indeks valid (0..itemCount-1), atau 0 bila daftar kosong.
     */
    fun restoreIndex(
        anchorId: String?,
        openedId: String?,
        savedIndex: Int,
        itemCount: Int,
        indexOfId: (String) -> Int
    ): Int {
        if (itemCount <= 0) return 0
        val anchor = anchorId?.takeIf { it.isNotBlank() }?.let(indexOfId) ?: -1
        if (anchor in 0 until itemCount) return anchor
        val opened = openedId?.takeIf { it.isNotBlank() }?.let(indexOfId) ?: -1
        if (opened in 0 until itemCount) return opened
        return savedIndex.coerceIn(0, itemCount - 1)
    }
}
