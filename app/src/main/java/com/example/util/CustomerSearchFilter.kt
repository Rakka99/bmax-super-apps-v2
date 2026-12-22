package com.example.util

import com.example.data.local.entity.CustomerEntity
import java.util.Locale

/**
 * ATURAN PENCARIAN PELANGGAN MULTI-FILTER — satu tempat untuk halaman INFO PELANGGAN dan
 * halaman TAGIHAN.
 *
 * Satu kotak pencarian menerima salah satu (atau gabungan) dari: ID pelanggan, nama
 * pelanggan, alamat, no meter, kode RBM, gardu, tiang, tarif/daya, dan wilker/biller.
 * Ketikan dipecah menjadi token (spasi, "/", dan "," sebagai pemisah) dan SEMUA token harus
 * cocok (AND) pada salah satu kolom — jadi "R1/450" dan "r1 450" sama-sama menemukan pelanggan
 * tarif R1 dengan daya 450.
 *
 * Daftar kolom di bawah juga dipakai oleh [com.example.data.repository.SupabaseRepository]
 * untuk menyusun filter server, sehingga medan yang bisa dicari di klien dan di server tidak
 * pernah menyimpang (dijaga unit test).
 */
object CustomerSearchFilter {

    /** Kolom teks `customers` yang dicari di server (ilike). */
    val SERVER_TEXT_COLUMNS = listOf("id_pelanggan", "nama", "alamat", "rbm_code", "tarif")

    /** Kolom numerik `customers` yang dicari dengan kesamaan nilai. */
    const val SERVER_NUMERIC_COLUMN = "daya"

    /**
     * Kolom gardu/tiang TIDAK ada di tabel `customers` (sumbernya tabel topologi, kunci IDPEL),
     * sehingga dicari terbalik: token -> daftar IDPEL -> dipakai sebagai syarat `id_pelanggan`.
     */
    val TOPOLOGY_TEXT_COLUMNS = listOf("gardu", "tiang")

    /** Pemisah token: spasi, garis miring (tarif/daya), dan koma. */
    private val SEPARATORS = Regex("[\\s/,]+")

    /** Token pencarian; kosong bila kata kunci hanya berisi pemisah. */
    fun tokens(query: String): List<String> =
        query.trim()
            .lowercase(Locale.ROOT)
            .split(SEPARATORS)
            .filter { it.isNotBlank() }
            .distinct()

    /** Nilai numerik murni (dipakai untuk kolom `daya`); null bila token bukan angka. */
    fun numericToken(token: String): Int? = token.toIntOrNull()

    /**
     * Bentuk pembanding: huruf kecil, tanpa spasi/garis miring.
     *
     * Sengaja TANPA Regex: pencarian lokal mengevaluasi ribuan pelanggan per ketikan, dan
     * `Regex.replace` per medan per pelanggan membuat main thread lambat hingga ANR.
     */
    private fun fold(value: String?): String {
        val raw = value.orEmpty().trim().lowercase(Locale.ROOT)
        var hasSeparator = false
        for (ch in raw) {
            if (ch == ' ' || ch == '/') {
                hasSeparator = true
                break
            }
        }
        if (!hasSeparator) return raw
        val out = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch != ' ' && ch != '/') out.append(ch)
        }
        return out.toString()
    }

    /** Semua medan yang boleh dicocokkan untuk satu pelanggan. */
    fun haystack(customer: CustomerEntity): List<String> = listOf(
        customer.id,
        customer.name,
        customer.address,
        customer.meterNumber,
        customer.rbm.orEmpty(),
        customer.gardu.orEmpty(),
        customer.tiang.orEmpty(),
        customer.tariff,
        customer.power,
        "${customer.tariff}/${customer.power}",
        customer.billerName,
        customer.category,
        customer.status,
        customer.phone.orEmpty()
    )

    /**
     * Kata kunci yang sudah dipecah SEKALI, aman dipakai untuk ribuan baris.
     *
     * Sebelumnya [matches] memecah kata kunci dan meng-compile Regex untuk setiap pelanggan;
     * dengan 10 ribu baris itu memblokir main thread >5 detik saat pengguna mengetik.
     */
    class Query internal constructor(private val tokenList: List<String>) {

        /**
         * true bila SELURUH token kata kunci cocok dengan salah satu medan pelanggan.
         * Kata kunci kosong = tanpa penyaringan (true). Berhenti di medan pertama yang cocok
         * agar IDPEL/nama tidak perlu memeriksa seluruh 14 medan.
         */
        fun matches(customer: CustomerEntity): Boolean {
            if (tokenList.isEmpty()) return true
            val fields = haystack(customer)
            for (token in tokenList) {
                var found = false
                for (field in fields) {
                    if (fold(field).contains(token)) {
                        found = true
                        break
                    }
                }
                if (!found) return false
            }
            return true
        }
    }

    /** Kompilasi kata kunci sekali; pakai hasilnya untuk semua baris. */
    fun compile(query: String): Query = Query(tokens(query))

    /** Jalur lama (dipakai unit test); untuk daftar besar gunakan [compile] sekali. */
    fun matches(customer: CustomerEntity, query: String): Boolean =
        compile(query).matches(customer)
}
