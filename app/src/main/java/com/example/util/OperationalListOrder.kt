package com.example.util

import com.example.data.local.entity.CustomerEntity

/**
 * URUTAN DAFTAR OPERASIONAL (Info Pelanggan & Tagihan).
 *
 * Tiga aturan tampilan, satu tempat agar kedua layar selalu konsisten:
 *  1. Daftar diurutkan BERKELOMPOK menurut kode RBM pelanggan (A→E), diikuti nama.
 *  2. Filter Langkah PDIL menampilkan baris urut dari langkah pertama sampai akhir
 *     (1 → 99); baris tanpa langkah ditutup di belakang langkah terakhir.
 *  3. Saat pencarian mengaktifkan cakupan global (lintas biller), data milik
 *     biller yang login dirangkai lebih dulu; data biller lain tampil setelahnya.
 *
 * Semuanya murni (tanpa I/O, tanpa state) supaya mudah diuji unit test.
 */
object OperationalListOrder {

    /** Kode RBM penyortir: kode uppercase sebenarnya; RBM kosong urut PALING belakang. */
    fun rbmKey(customer: CustomerEntity): String =
        customer.rbm?.trim()?.takeIf { it.isNotBlank() }?.normalizeRbmToken() ?: "~"

    /**
     * Normalisasi RBM agar "Tanjung Kerta"/"Tanjungkerta"/"TANJUNG KERTA" jadi urutan sama.
     *
     * Sengaja TANPA Regex: fungsi ini dipanggil puluhan ribu kali saat mengurutkan daftar besar.
     * Kompilasi `Pattern` di dalam comparator pernah memicu ANR >5 detik di main thread
     * (terlihat di trace: PatternNative.compileImpl → Comparator.compare → TimSort).
     */
    private fun String.normalizeRbmToken(): String {
        val out = StringBuilder(length)
        for (ch in this) {
            val c = ch.lowercaseChar()
            if (c in 'a'..'z' || c in '0'..'9') out.append(c)
        }
        return out.toString()
    }

    /** Pemilik baris = biller yang sedang login (bandingkan ID yang sama dengan scope DB). */
    fun isOwnRow(customer: CustomerEntity, ownBillerId: String?): Boolean {
        val own = ownBillerId?.trim()?.takeIf { it.isNotBlank() } ?: return false
        val row = customer.billerId.trim()
        return row.isNotBlank() && row.equals(own, ignoreCase = true)
    }

    /** Urutan dasar "rapih": kelompok RBM, lalu nama, lalu IDPEL sebagai seri pemecah. */
    fun byRbmThenName(): Comparator<CustomerEntity> =
        compareBy<CustomerEntity> { rbmKey(it) }
            .thenBy { it.name.trim().lowercase() }
            .thenBy { it.id }

    /**
     * Versi daftar dari [byRbmThenName] yang menghitung kunci SEKALI per baris
     * (dekorasi–sortir–buka), bukan sekali per perbandingan. Dipakai layar dengan ribuan baris.
     */
    fun sortedByRbmThenName(rows: List<CustomerEntity>): List<CustomerEntity> {
        if (rows.size < 2) return rows
        return rows.map { SortRow(it, rbmKey(it), it.name.trim().lowercase(), it.id) }
            .sortedWith(compareBy({ it.rbm }, { it.name }, { it.id }))
            .map { it.customer }
    }

    /**
     * Urutan saat PENCARIAN aktif: data milik biller yang login lebih dulu, lalu masing-masing
     * kelompok tetap diurutkan [byRbmThenName].
     */
    fun bySearchOrder(ownBillerId: String?): Comparator<CustomerEntity> =
        compareBy<CustomerEntity> { if (isOwnRow(it, ownBillerId)) 0 else 1 }
            .then(byRbmThenName())

    /** Versi daftar dari [bySearchOrder] dengan kunci yang dihitung sekali per baris. */
    fun sortedBySearchOrder(
        rows: List<CustomerEntity>,
        ownBillerId: String?
    ): List<CustomerEntity> {
        if (rows.size < 2) return rows
        return rows.map { SortRow(it, rbmKey(it), it.name.trim().lowercase(), it.id) }
            .sortedWith(
                compareBy(
                    { if (isOwnRow(it.customer, ownBillerId)) 0 else 1 },
                    { it.rbm },
                    { it.name },
                    { it.id }
                )
            )
            .map { it.customer }
    }

    /**
     * Urutan saat FILTER LANGKAH PDIL aktif: langkah terkecil lebih dulu (1, 2, 3, ... sampai
     * akhir), pemecah seri nama lalu IDPEL. Baris TANPA langkah tetap boleh tampil di layar
     * lain, dan di sini diletakkan setelah langkah terakhir (bukan dicampur di tengah).
     */
    fun byLangkahThenName(steps: Map<String, Int>): Comparator<CustomerEntity> {
        fun langkahOf(c: CustomerEntity): Int =
            c.serverId?.trim()?.takeIf { it.isNotBlank() }?.let { steps[it] } ?: Int.MAX_VALUE
        return compareBy<CustomerEntity> { langkahOf(it) }
            .thenBy { it.name.trim().lowercase() }
            .thenBy { it.id }
    }

    /** Versi daftar dari [byLangkahThenName] dengan kunci yang dihitung sekali per baris. */
    fun sortedByLangkahThenName(
        rows: List<CustomerEntity>,
        steps: Map<String, Int>
    ): List<CustomerEntity> {
        if (rows.size < 2) return rows
        fun langkahOf(c: CustomerEntity): Int =
            c.serverId?.trim()?.takeIf { it.isNotBlank() }?.let { steps[it] } ?: Int.MAX_VALUE
        return rows.map { LangkahSortRow(langkahOf(it), it, it.name.trim().lowercase(), it.id) }
            .sortedWith(compareBy({ it.langkah }, { it.name }, { it.id }))
            .map { it.customer }
    }

    /**
     * Daftar serverId pelanggan berlangkah, yang BENAR-BENAR BERURUT menurut nilai langkah
     * (bukan urutan UUID). Dipakai filter Langkah PDIL di layar Tagihan sebelum dikirim ke
     * database — urutan nilai langkah dipertahankan sebagai niat tampilan.
     */
    fun orderedLangkahCustomerIds(steps: Map<String, Int>): List<String> =
        steps.entries
            .sortedWith(compareBy({ it.value }, { it.key }))
            .map { it.key }

    /** Penanda kecil "kelompok RBM" untuk pengujian/label; tanpa kode = tulisan jujur "-". */
    fun rbmLabel(customer: CustomerEntity): String =
        customer.rbm?.trim()?.takeIf { it.isNotBlank() } ?: "-"

    private data class SortRow(
        val customer: CustomerEntity,
        val rbm: String,
        val name: String,
        val id: String
    )

    private data class LangkahSortRow(
        val langkah: Int,
        val customer: CustomerEntity,
        val name: String,
        val id: String
    )
}
