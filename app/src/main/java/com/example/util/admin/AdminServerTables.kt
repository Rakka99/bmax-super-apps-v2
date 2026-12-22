package com.example.util.admin

import com.example.data.local.entity.CustomerEntity
import com.example.data.repository.AdminBillingDto
import com.example.data.repository.AdminCustomerDto
import kotlin.math.roundToLong
import java.util.Locale

/**
 * TABEL SERVER PANEL ADMIN (§17) — Pelanggan, Transaksi, dan per-Biller dibaca dari RPC
 * paginasi yang sudah ada (`admin_list_customers`, `admin_list_billings`,
 * `app_get_biller_ranking`), bukan dari cache Room yang jumlah barisnya terbatas.
 *
 * Modul ini sengaja MURNI (tanpa Android/Compose) supaya aturan paginasi — offset, ukuran
 * halaman, deteksi akhir, dan dedup baris — dapat diuji otomatis tanpa server.
 *
 * Prinsip:
 *  - Ukuran halaman mengikuti batas kontrak RPC (1..100). Meminta lebih besar akan dipotong
 *    server, sehingga offset berikutnya bisa melompat dan baris hilang.
 *  - Baris tidak pernah dihitung ganda ketika halaman tumpang tindih (server mengubah urutan
 *    di tengah penarikan) — lihat [AdminTablePager.append].
 *  - Ada batas aman jumlah baris yang ditahan di memori agar perangkat 4 GB tidak kehabisan
 *    memori; saat batas tercapai UI menyatakannya, bukan diam-diam berhenti.
 */
object AdminTablePager {

    /** Batas halaman kontrak RPC (server memotong nilai di luar 1..100). */
    const val PAGE_SIZE = 100

    /** Batas aman baris yang ditahan di memori per tabel (bukan batas tampilan data server). */
    const val MAX_ROWS = 2_000

    /** Ukuran halaman yang benar-benar dikirim: selalu di dalam batas kontrak RPC. */
    fun fetchLimit(requested: Int = PAGE_SIZE): Int = requested.coerceIn(1, PAGE_SIZE)

    /** Offset halaman berikutnya = jumlah baris yang sudah dimuat (server memakai OFFSET). */
    fun nextOffset(loadedCount: Int): Int = loadedCount.coerceAtLeast(0)

    /** Server mengirim lebih sedikit dari ukuran halaman = tidak ada halaman berikutnya. */
    fun isEndReached(incomingSize: Int, pageSize: Int = PAGE_SIZE): Boolean =
        incomingSize < fetchLimit(pageSize)

    fun isAtCap(loadedCount: Int, maxRows: Int = MAX_ROWS): Boolean =
        loadedCount >= maxRows

    /**
     * Menggabungkan halaman baru ke daftar yang sudah ada tanpa duplikat.
     * Baris lama dipertahankan lebih dulu; baris baru yang kuncinya sudah ada dilewati.
     */
    fun <T> append(existing: List<T>, incoming: List<T>, keyOf: (T) -> String): List<T> {
        if (incoming.isEmpty()) return existing
        val seen = LinkedHashSet<String>(existing.size + incoming.size)
        val merged = ArrayList<T>(existing.size + incoming.size)
        for (row in existing + incoming) {
            if (seen.add(keyOf(row))) merged.add(row)
        }
        return merged
    }

}

/** Status satu tabel server (Pelanggan/Transaksi) untuk UI. */
data class AdminTableState<T>(
    val items: List<T> = emptyList(),
    /** Muat awal/reset (menampilkan skeleton), bukan pemuatan halaman tambahan. */
    val loading: Boolean = false,
    /** Memuat halaman berikutnya (footer), daftar lama tetap tampil. */
    val loadingMore: Boolean = false,
    val error: String? = null,
    val endReached: Boolean = false,
    val loadedPages: Int = 0,
    val lastQuery: String = ""
) {
    val hasMore: Boolean get() = !endReached && error == null && !AdminTablePager.isAtCap(items.size)
    val atCap: Boolean get() = AdminTablePager.isAtCap(items.size)
    val showEmpty: Boolean get() = items.isEmpty() && !loading && error == null

    /** Label sumber data yang jujur untuk header tabel. */
    val sourceLabel: String
        get() = buildString {
            append("server • ")
            append(items.size)
            append(" baris termuat")
            if (loadedPages > 0) {
                append(" • ")
                append(loadedPages)
                append(" halaman")
            }
            if (error != null) append(" • gagal membaca")
        }
}

/**
 * Baris transaksi/tagihan dari server (`admin_list_billings`) — semua kolom finansial di
 * sini dikirim server apa adanya: RPTAG = `amount`, Admin PLN = `admin_bank`,
 * Total Invoice = `total_amount`. Tidak ada nilai yang dihitung ulang di klien, dan tidak
 * ada komponen yang ditambahkan (denda tidak diturunkan di sini).
 */
data class AdminTransactionRow(
    val key: String,
    val idpel: String,
    val name: String,
    val period: String,
    val rptag: Long,
    val adminPln: Long,
    val totalAmount: Long,
    val status: String,
    val category: String,
    val dueDate: String,
    val biller: String,
    val ulp: String,
    val rbm: String
) {
    val isPaid: Boolean get() = status.uppercase(Locale.ROOT) in setOf("PAID", "LUNAS")
}

/**
 * Pemetaan baris server ke model UI panel.
 *
 * phase_74: RPC `admin_list_customers` SUDAH mengirim kolom tagihan (`bill_*`): periode
 * (bisa gabungan "prev,cur" untuk IRISAN aktif), kategori, status bayar, RPTAG, admin PLN,
 * denda, dan total invoice — semuanya dihitung SERVER mengikuti rumus kanonik phase_63.
 * Nilai server = sumber utama; cache lokal admin hanya fallback bila server belum
 * mengirim kolom (RPC versi lama), dan baris tanpa keduanya menampilkan "—" bukan 0.
 */
fun AdminCustomerDto.toServerRow(cache: CustomerEntity?): AdminCustomerRow {
    val serverPeriod = bill_period?.trim()?.ifBlank { null }
    val serverCategory = bill_category?.trim()?.uppercase(Locale.ROOT)?.ifBlank { null }
    // Status bayar server dinormalisasi ke label UI: PAID → LUNAS, UNPAID → UNPAID.
    val serverPay = bill_pay_status?.trim()?.uppercase(Locale.ROOT)?.ifBlank { null }
    val serverStatus = when (serverPay) {
        "PAID", "LUNAS" -> "LUNAS"
        "UNPAID", null, "" -> null
        else -> serverPay
    }
    // Bila SERVER sudah mengirim data tagihan, cache TIDAK dipakai untuk kolom tagihan
    // (cache admin bisa usang lintas periode). Cache hanya mengisi saat server kosong.
    val cacheFallback = if (serverCategory != null && serverStatus != null) null else cache
    return AdminCustomerRow(
        idpel = id_pelanggan.ifBlank { cache?.id.orEmpty().ifBlank { id } },
        name = nama.ifBlank { cache?.name.orEmpty() },
        tariff = tarif.ifBlank { cache?.tariff ?: "-" },
        power = if (daya > 0) "$daya VA" else cache?.power ?: "-",
        period = serverPeriod ?: cacheFallback?.billPeriod ?: "-",
        category = serverCategory ?: cacheFallback?.category?.uppercase(Locale.ROOT) ?: "-",
        status = serverStatus
            ?: cacheFallback?.let { if (it.isPaid) "LUNAS" else "UNPAID" }
            ?: "-",
        rptag = bill_rptag?.roundToLong() ?: cacheFallback?.billAmount ?: 0L,
        adminPln = bill_admin_bank?.roundToLong() ?: cacheFallback?.adminBankAmount ?: 0L,
        penalty = bill_penalty?.roundToLong() ?: cacheFallback?.penaltyAmount ?: 0L,
        invoiceTotal = bill_invoice_total?.roundToLong() ?: cacheFallback?.totalTagihan ?: 0L,
        username = biller_id.orEmpty().ifBlank { cache?.billerName.orEmpty() },
        biller = biller_id.orEmpty().ifBlank { cache?.billerName.orEmpty() },
        region = "-",
        lastSyncLabel = "-",
        cacheEnriched = serverStatus != null || cache != null
    )
}

/** Kunci baris pelanggan untuk dedup antar-halaman (identitas pelanggan = IDPEL). */
fun AdminCustomerRow.serverKey(): String = idpel.ifBlank { "$name|$biller" }

/** Pemetaan baris tagihan server ke baris transaksi tabel (tanpa perhitungan ulang). */
fun AdminBillingDto.toTransactionRow(): AdminTransactionRow = AdminTransactionRow(
    key = id.ifBlank { "$id_pelanggan|$period|$status|$total_amount" },
    idpel = id_pelanggan,
    name = nama,
    period = period,
    rptag = amount.roundToLong(),
    adminPln = admin_bank.roundToLong(),
    totalAmount = total_amount.roundToLong(),
    status = status.uppercase(Locale.ROOT),
    category = category.uppercase(Locale.ROOT),
    dueDate = due_date.orEmpty(),
    biller = biller_id.orEmpty(),
    ulp = ulp_id.orEmpty(),
    rbm = rbm_code.orEmpty()
)

/**
 * Ringkasan transaksi yang dimuat, dihitung HANYA dari baris yang sudah diterima server.
 * Dipakai sebagai keterangan cakupan ("dari N baris termuat") — bukan KPI penuh, sehingga
 * tidak boleh diberi label sebagai total sistem (§17).
 */
data class AdminLoadedSummary(
    val loaded: Int = 0,
    val paid: Int = 0,
    val unpaid: Int = 0,
    val rptag: Long = 0L,
    val invoiceTotal: Long = 0L
) {
    companion object {
        fun of(rows: List<AdminTransactionRow>): AdminLoadedSummary = AdminLoadedSummary(
            loaded = rows.size,
            paid = rows.count { it.isPaid },
            unpaid = rows.count { !it.isPaid },
            rptag = rows.sumOf { it.rptag },
            invoiceTotal = rows.sumOf { it.totalAmount }
        )
    }
}
