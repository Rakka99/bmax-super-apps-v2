package com.example.util

/**
 * CAKUPAN PENCARIAN PELANGGAN GLOBAL (lintas biller) — satu tempat untuk aturan yang dipakai
 * UI dan repository, sehingga apa yang ditulis di layar selalu sama dengan apa yang benar-benar
 * dikembalikan server.
 *
 * Pencarian lintas-biller berjalan lewat RPC `search_global_customers` (phase_68,
 * SECURITY DEFINER). Fungsi ini dapat dimatikan lewat [GLOBAL_SEARCH_ENABLED]; selama mati
 * semua pencarian memakai select biasa yang DIBATASI ke biller yang login, dan UI wajib
 * menyebut cakupan yang sebenarnya — tidak pernah mengklaim "semua biller". Saat aktif,
 * jalur global dibatasi [GLOBAL_SEARCH_ROW_LIMIT] baris dan UI wajib menyebut batas itu.
 */
object GlobalSearchScope {

    /**
     * PENCARIAN GLOBAL (lintas biller) — AKTIF KEMBALI (cutover bmax.web.id, 2026-10-23).
     *
     * Dirilis `true` sejak migrasi ke VPS self-hosted: RPC `search_global_customers` sudah
     * terpasang di database VPS (SECURITY DEFINER, p_query/p_limit/p_offset) dan query scan
     * lintas-biller 145k+ baris berjalan <1 s dengan Postgres 17 lokal. Semua jalur pencarian
     * (Info Pelanggan, Tagihan) mengikutikan flag ini.
     */
    const val GLOBAL_SEARCH_ENABLED = true

    /**
     * Batas baris yang diminta dari RPC `search_global_customers` untuk satu pencarian global.
     * RPC tidak mengembalikan total seluruh database, jadi UI wajib menyebut batas ini.
     */
    const val GLOBAL_SEARCH_ROW_LIMIT = 200

    /**
     * True bila pencarian sedang memakai RPC global yang dibatasi [GLOBAL_SEARCH_ROW_LIMIT]
     * dan tidak ada filter billing yang membuat jalur scoped (count penuh) dipakai.
     * [rpcAvailable] = false berarti RPC tidak terpasang dan hasil jatuh ke jalur scoped,
     * sehingga batas 200 tidak berlaku.
     */
    fun isLimitedGlobalSearch(
        searchActive: Boolean,
        hasBillingFilter: Boolean,
        rpcAvailable: Boolean? = null
    ): Boolean = searchActive && GLOBAL_SEARCH_ENABLED && !hasBillingFilter && rpcAvailable != false

    /** Peringatan yang ditampilkan saat hasil pencarian global dibatasi 200 baris. */
    fun limitedSearchNotice(): String =
        "Pencarian lintas biller di ULP Anda dibatasi $GLOBAL_SEARCH_ROW_LIMIT baris pertama. " +
            "Angka total dan ringkasan di layar hanya untuk $GLOBAL_SEARCH_ROW_LIMIT baris itu, " +
            "bukan seluruh ULP. Tambahkan filter kategori/status untuk menghitung seluruh baris."

    /** True bila cakupan pencarian boleh melintasi biller (kata kunci tidak menyusutkan scope). */
    fun allowsGlobalScope(): Boolean = GLOBAL_SEARCH_ENABLED

    /**
     * Label cakupan pada kotak pencarian halaman Info Pelanggan. Nilai ketersediaan tri-state:
     * true = RPC terbukti ada; false = fungsi memang belum dipasang; null = belum diketahui
     * (mis. backend sedang tidak merespons). Dengan [enabled] = false label selalu menyatakan
     * cakupan milik sendiri — tidak pernah mengklaim "semua biller". Parameter [enabled] bisa
     * ditentukan eksplisit oleh test agar kedua keadaan (mati/nyala) tetap teruji.
     */
    fun customersHint(rpcAvailable: Boolean?, enabled: Boolean = GLOBAL_SEARCH_ENABLED): String =
        when {
            !enabled ->
                "Pencarian mencakup pelanggan biller Anda • daftar tanpa kata kunci = pelanggan Anda"
            rpcAvailable == false ->
                "Pencarian global belum aktif di server — hasil hanya mencakup pelanggan Anda"
            else ->
                "Pencarian mencakup semua biller di ULP Anda (maks. $GLOBAL_SEARCH_ROW_LIMIT hasil) • daftar tanpa kata kunci = pelanggan Anda"
        }

    /** Label cakupan pada halaman Tagihan; null = tidak perlu ditampilkan. */
    fun invoicesHint(rpcAvailable: Boolean?, enabled: Boolean = GLOBAL_SEARCH_ENABLED): String? =
        when {
            // Global mati: cakupan selalu milik sendiri dan konsisten — tidak ada peringatan.
            !enabled -> null
            rpcAvailable == false ->
                "Pencarian global belum aktif di server — hasil hanya mencakup tagihan Anda"
            else -> null
        }

    /**
     * Sumber hasil pencarian: baris dari RPC lintas-biller bila ada; kalau RPC gagal/belum
     * terpasang (null) atau mengembalikan daftar kosong, pakai hasil jalur cadangan yang
     * ter-scope. Tidak pernah menggabungkan dua sumber sehingga baris ganda tak mungkin muncul.
     */
    fun <T> choose(rpcRows: List<T>?, fallback: List<T>): List<T> =
        rpcRows?.takeIf { it.isNotEmpty() } ?: fallback

    /**
     * Apakah kegagalan RPC berarti FUNGSI BELUM DIPASANG di database (bukan gangguan sementara)?
     *
     * PostgREST menjawab 404 + PGRST202 ("Could not find the function...") bila
     * `search_global_customers` belum ada; PGRST205 = schema cache miss. Timeout, 5xx, dan
     * error jaringan TIDAK dihitung — server sedang sibuk bukan bukti fungsi hilang. Tanpa
     * pemisahan ini outage backend menampilkan "Pencarian global belum aktif di server"
     * padahal fungsi sudah terpasang.
     */
    fun isMissingRpcError(statusCode: Int?, detail: String?): Boolean {
        val text = detail.orEmpty()
        if (statusCode == 404) return true
        return text.contains("PGRST202") || text.contains("PGRST205") ||
            text.contains("Could not find the function")
    }
}
