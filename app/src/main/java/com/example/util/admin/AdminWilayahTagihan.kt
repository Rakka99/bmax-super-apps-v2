package com.example.util.admin

import com.example.data.repository.BillerBillingRanking
import com.example.data.repository.WilayahBillerTagihanDto
import com.example.data.repository.WilayahTagihanDto
import java.util.Locale

/**
 * MENU TAGIHAN PER WILAYAH PANEL ADMIN (menu "Tagihan").
 *
 * Sumber data: RPC ranking server (`app_get_biller_ranking`, angka per biller dihitung
 * SERVER) dikelompokkan memakai wilayah biller dari `admin_list_billers` yang dinamaikan
 * lewat tabel master `regions` + `ulps` (id → nama). Modul murni, tanpa Compose supaya
 * pengelompokan dan angka dapat diuji otomatis.
 *
 * Aturan: nominal TIDAK pernah dihitung ulang di sini — penjumlahan hanya dilakukan atas
 * angka baris ranking server yang memang sudah per baris. Biller tanpa wilayah masih masuk
 * ember eksplisit [UNMAPPED] dan TIDAK PERNAH ditebak dari nama/prefix biller.
 */
object AdminWilayahTagihan {

    /** Wilayah operasional yang diminta Admin (halaman menyajikannya lebih dulu). */
    val PINNED = listOf("Utara", "Selatan", "Situraja", "Cimalaka", "Sekarwangi", "Tanjungkerta", "Tomo", "Jatigede")

    /** Ember eksplisit untuk biller yang wilayahnya tidak tersedia di server. */
    const val UNMAPPED = "TANPA WILAYAH"

    /** Nama region (mis. "Utara") dari id region; id lama dipertahankan apa adanya. */
    fun regionLabel(regionId: String?, names: Map<String, String>): String {
        val key = regionId?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return if (key.isBlank()) "" else names["region:$key"] ?: regionId?.trim().orEmpty()
    }

    /** Nama ULP dari id ULP; dipakai ketika region tidak terisi. */
    fun ulpLabel(ulpId: String?, names: Map<String, String>): String {
        val key = ulpId?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return if (key.isBlank()) "" else names["ulp:$key"] ?: ulpId?.trim().orEmpty()
    }

    /**
     * Label wilayah AKHIR satu biller: nama region dipilih lebih dulu, lalu nama ULP;
     * bila keduanya kosong → [UNMAPPED]. TIDAK ada tebakan dari nama biller.
     */
    fun labelOf(regionId: String?, ulpId: String?, names: Map<String, String> = emptyMap()): String {
        val a = regionLabel(regionId, names)
        if (a.isNotBlank()) return a
        val b = ulpLabel(ulpId, names)
        return if (b.isNotBlank()) b else UNMAPPED
    }

    /** Satu wilayah = satu kartu di menu Tagihan. */
    data class WilayahCard(
        val wilayah: String,
        val pinned: Boolean,
        val billerCount: Int,
        val billingCount: Long,
        val paidCount: Long,
        val unpaidCount: Long,
        val totalAmount: Long,
        val unpaidAmount: Long
    ) {
        val paymentRatePct: Double
            get() = if (billingCount <= 0L) 0.0 else paidCount * 100.0 / billingCount
    }

    /**
     * Kartu-rangkuman wilayah dan PERANGKAT berelasi: Satu biller hanya dihitung SATU kali
     * (kanal wilayahStat sudah kelompok per biller), jadi jumlah antar-kartu = total.
     */
    fun buildCards(stats: List<AdminMonitoringTabs.WilayahStat>): List<WilayahCard> = stats.map { s ->
        WilayahCard(
            wilayah = s.wilayah,
            pinned = isPinned(s.wilayah),
            billerCount = s.billerCount,
            billingCount = s.billingCount,
            paidCount = s.paidCount,
            unpaidCount = s.unpaidCount,
            totalAmount = s.totalAmount,
            unpaidAmount = s.unpaidAmount
        )
    }.sortedWith(
        compareBy<WilayahCard> { rankingKey(it.wilayah) }.thenByDescending { it.billingCount }.thenBy { it.wilayah }
    )

    /**
     * Baris ranking biller yang masuk wilayah tertentu (dialog rincian). Angka per baris
     * dihitung server, jadi fungsi ini hanya MEMFILTER dan TIDAK PERNAH menghitung ulang.
     */
    fun membersOf(
        rankings: List<BillerBillingRanking>,
        wilayahOfBiller: (BillerBillingRanking) -> String,
        label: String
    ): List<BillerBillingRanking> =
        rankings.filter { wilayahOfBiller(it) == label }
            .sortedWith(compareByDescending<BillerBillingRanking> { it.paidCount }.thenByDescending { it.billingCount })

    /**
     * Bentuk normal nama wilayah: huruf kecil tanpa spasi/tanda hubung. Dipakai supaya
     * "Tanjungkerta" (permintaan Admin) dan "Tanjung Kerta" (nama di `regions`) dianggap
     * wilayah yang SAMA tanpa mengubah data server.
     */
    fun normalized(label: String): String =
        label.trim().lowercase(Locale.ROOT).replace(" ", "").replace("-", "").replace("_", "")

    /** Posisi wilayah pada daftar PINNED (8 wilayah operasional), atau null bila bukan. */
    fun pinnedIndex(label: String): Int? {
        val n = normalized(label)
        if (n.isEmpty()) return null
        return PINNED.indexOfFirst { normalized(it) == n }.takeIf { it >= 0 }
    }

    /** Kartu menu Tagihan dari satu baris RPC server (angka apa adanya, tanpa hitung ulang). */
    fun cardOf(dto: WilayahTagihanDto): WilayahCard = WilayahCard(
        wilayah = dto.wilayah.ifBlank { UNMAPPED },
        pinned = pinnedIndex(dto.wilayah) != null,
        billerCount = dto.biller_count.toInt(),
        billingCount = dto.billing_count,
        paidCount = dto.paid_count,
        unpaidCount = dto.unpaid_count,
        totalAmount = dto.total_amount.toLong(),
        unpaidAmount = dto.unpaid_amount.toLong()
    )

    /** Urutan kartu: 8 wilayah PINNED sesuai Urutan permintaan Admin, lalu wilayah lain. */
    fun order(cards: List<WilayahCard>): List<WilayahCard> = cards.sortedWith(
        compareBy<WilayahCard> { pinnedIndex(it.wilayah) ?: PINNED.size }
            .thenByDescending { it.billingCount }
            .thenBy { it.wilayah }
    )

    /** Rincian per biller yang dikirim server (tidak difilter ulang di klien). */
    fun billerRows(rows: List<WilayahBillerTagihanDto>): List<WilayahBillerTagihanDto> =
        rows.sortedWith(
            compareByDescending<WilayahBillerTagihanDto> { it.billing_count }
                .thenBy { it.biller_name ?: it.biller_id ?: "" }
        )

    /** True bila label kelompok memuat salah satu wilayah PINNED (case-insensitive). */
    fun isPinned(label: String): Boolean {
        val l = label.trim().lowercase(Locale.ROOT)
        return PINNED.any { pin -> l.contains(pin.lowercase(Locale.ROOT)) }
    }

    /** Urutan kartu: PINNED sesuai urutan daftar, lalu sisa alfabetis, ember [UNMAPPED] paling akhir. */
    fun rankingKey(label: String): Int {
        val l = label.trim().lowercase(Locale.ROOT)
        if (l == UNMAPPED.lowercase(Locale.ROOT)) return Int.MAX_VALUE
        val idx = PINNED.indexOfFirst { pin -> l.contains(pin.lowercase(Locale.ROOT)) }
        return if (idx >= 0) idx else PINNED.size
    }
}
