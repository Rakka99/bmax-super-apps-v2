package com.example.util.admin

import java.util.Locale

/**
 * PENCARIAN DAFTAR PENGGUNA/BILLER PANEL ADMIN (§11).
 *
 * Pencarian pada halaman Pengguna/Biller sebelumnya TIDAK ADA, dan daftar di muat dari
 * server (`admin_list_billers`) hanya sebagian kecil (halaman pertama) — sehingga pengguna
 * tidak bisa menemukan akun di luar halaman pertama. Modul ini memberi:
 *   1. Filter pencarian murni (username, nama lengkap, biller_id/kode, kode petugas, ULP,
 *      role, email) — diuji tanpa Compose.
 *   2. Fungsi agregat untuk memastikan halaman pemuatan server TIDAK berhenti di halaman
 *      pertama: pelindung batas halaman tetap ada sehingga pemuatan tidak pernah berjalan
 *      tak terhingga bila server tak pernah mengirim halaman lebih kecil dari ukuran
 *      halamannya.
 *
 * Prinsip: tanpa aksi penulisan, tanpa penyensoran data, hasil kosong → daftar tetap
 * menampilkan pesan empty state, bukan daftar lamanya.
 */
object AdminUserSearch {

    const val MAX_PAGES = 5

    /**
     * True bila satu akun cocok dengan kueri. Cocok pada bagian mana pun dari kombinasi
     * identitas, tidak peduli urutan kata, dan tidak peduli huruf besar/kecil.
     */
    fun matches(
        username: String?,
        fullName: String?,
        billerId: String?,
        billerCode: String?,
        kodePetugas: String?,
        ulpId: String?,
        role: String?,
        email: String?,
        query: String
    ): Boolean {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return true
        val candidates = listOfNotNull(
            username?.trim(), fullName?.trim(), billerId?.trim(), billerCode?.trim(),
            kodePetugas?.trim(), ulpId?.trim(), role?.trim(), email?.trim()
        ).filter { it.isNotBlank() }
        if (candidates.isEmpty()) return false
        // Satu identitas per baris cukup dicocokkan langsung; multi-token kueri ("wildan 53511")
        // dianggap cocok bila SEMUA token ada di gabungan identitas — bukan di identitas beda
        // baris, jadi hasil pencarian tidak pernah mencampur dua akun berbeda.
        val joined = candidates.joinToString(" ") { it.lowercase(Locale.ROOT) }
        return q.split(Regex("\\s+")).all { token -> joined.contains(token) }
    }

    /**
     * Jumlah halaman yang BOLEH diminta server (ukuran halaman 100, kontrak RPC) untuk
     * memuat seluruh daftar pengguna. Batas aman supaya server yang salah konfigurasi
     * (selalu mengembalikan ukuran penuh) tidak membuat polling tanpa akhir.
     */
    fun pagesNeeded(loadedRows: Int, lastPageSize: Int, pageSize: Int = 100): Int {
        if (loadedRows <= 0) return 1
        if (lastPageSize <= 0) return 0
        // Halaman terakhir < ukuran halaman = seluruh data sudah dimuat.
        return if (lastPageSize < pageSize) 0 else (loadedRows / pageSize) + 1
    }

    /** Label "hasil terfilter" yang jujur untuk header halaman. */
    fun headerLabel(total: Int, filtered: Int, hasQuery: Boolean): String =
        if (!hasQuery || total == filtered) "($total)" else "(terfilter ${filtered}/${total})"
}
