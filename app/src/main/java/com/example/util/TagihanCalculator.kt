package com.example.util

import java.text.NumberFormat
import java.util.Locale

/**
 * MODEL TAGIHAN TERPUSAT — satu-satunya rumus nominal invoice di seluruh aplikasi.
 *
 * Pemetaan kolom database (source of truth, tanpa kolom fiktif):
 *   RPTAG PLN  = billings.amount
 *   ADMIN BANK = billings.admin_bank
 *   DENDA      = billings.penalty
 *   TOTAL      = RPTAG PLN + ADMIN BANK + DENDA
 *
 * ATURAN ANTI-DUPLIKASI (kontrak permanen, lihat DendaInvoiceContractTest):
 *   - DENDA selalu dibaca dari kolom backend. Android tidak pernah mengarang denda.
 *   - Bila `total_amount` SUDAH memuat seluruh komponen, nilai kanonik itu dipakai apa adanya.
 *   - Bila `total_amount` jelas BELUM memuat denda/admin yang tersimpan (mis. produksi:
 *     amount 27.578 + penalty 3.000 tetapi total_amount 27.578), komponen yang hilang
 *     ditambahkan SEKALI sehingga total = 30.578 — bukan denda yang dibuang.
 *   - `penalty` null berarti nominal TIDAK TERSEDIA (status nominal), bukan nol yang sah.
 *
 * Data produksi yang mendasari aturan ini (audit REST, 1 Okt 2026):
 *   EMAN SULAEMAN 535110183619 periode 202610 kategori IRISAN
 *   amount = 521.655   admin_bank = 0   penalty = 6.000   total_amount = 521.655
 * `total_amount` TIDAK memuat denda pada baris ini, sehingga memakainya sebagai TOTAL BAYAR
 * IRISAN menghasilkan 521.655 — selisih Rp6.000 dari tagihan PLN (527.655).
 */
data class BillingAmount(
    val rptagPln: Long = 0L,
    val adminPln: Long = 0L,
    val penalty: Long = 0L,
    /**
     * TOTAL yang sudah dinormalisasi oleh [TagihanCalculator.resolveBillingAmount].
     * null = tidak ada nilai kanonik; TOTAL dihitung dari jumlah komponen.
     */
    val total: Long? = null,
    /**
     * false = kolom DENDA tidak tersedia di sumber (null). UI wajib menampilkan status
     * "belum tersedia", bukan Rp 0, dan tidak boleh menambah denda karangan.
     */
    val penaltyKnown: Boolean = true
) {
    /** TOTAL BAYAR = RPTAG PLN + ADMIN BANK + DENDA (tanpa komponen lain). */
    val invoiceTotal: Long
        get() = total ?: (
            rptagPln.coerceAtLeast(0L) +
                adminPln.coerceAtLeast(0L) +
                penalty.coerceAtLeast(0L)
            )
}

/**
 * KALKULATOR TAGIHAN TERPUSAT — satu sumber kebenaran nominal tagihan (customer-facing).
 *
 * Aturan mutlak:
 *   - DENDA selalu dibaca dari backend (`billings.penalty`); Android tidak pernah mengarang denda.
 *   - IRISAN: TOTAL BAYAR = amount + admin_bank + penalty. `billings.total_amount` TIDAK dipakai
 *     karena pada data produksi kolom itu tidak memuat denda.
 *   - Non-IRISAN: nilai kanonik dipakai bila sudah mencakup seluruh komponen; bila tidak,
 *     komponen tersimpan (denda/admin) ditambahkan tepat satu kali.
 *   - Tagihan PAID/LUNAS: total mengikuti nilai kanonik (riwayat pembayaran), tidak pernah
 *     ditambah denda baru. Denda yang tampil adalah denda yang benar-benar termuat di total.
 *   - Saldo Dashboard selalu RPTAG (`billings.amount`) saja — tidak pernah hasil fungsi ini.
 *
 * Fungsi murni (tanpa I/O) supaya bisa diuji otomatis.
 */
object TagihanCalculator {

    /** Kategori tagihan IRISAN. */
    const val CATEGORY_IRISAN = "IRISAN"

    /** Kategori yang wajib punya denda saat UNPAID (dipakai indikator anomali §4). */
    const val CATEGORY_KOREKTIF = "KOREKTIF"

    /** Kategori IRISAN? (toleran spasi/huruf besar-kecil, nilai null = bukan IRISAN). */
    fun isIrisanCategory(category: String?): Boolean =
        category?.trim()?.equals(CATEGORY_IRISAN, ignoreCase = true) == true

    /** Kategori KOREKTIF? */
    fun isKorektifCategory(category: String?): Boolean =
        category?.trim()?.equals(CATEGORY_KOREKTIF, ignoreCase = true) == true

    /** Tiga komponen tagihan yang sudah dinormalisasi (null → 0, negatif → 0). */
    fun billingAmountOf(
        rptagPln: Long?,
        adminPln: Long?,
        penalty: Long?
    ): BillingAmount = BillingAmount(
        rptagPln = (rptagPln ?: 0L).coerceAtLeast(0L),
        adminPln = (adminPln ?: 0L).coerceAtLeast(0L),
        penalty = (penalty ?: 0L).coerceAtLeast(0L),
        penaltyKnown = penalty != null
    )

    /**
     * Rincian tagihan customer-facing untuk SATU baris billing.
     *
     * @param category       `billings.category` (IRISAN memakai rumus tiga komponen).
     * @param rptagPln       `billings.amount` (RP TAG PLN).
     * @param adminPln       `billings.admin_bank` (ADMIN BANK).
     * @param penalty        `billings.penalty` (DENDA) — null = nominal tidak tersedia.
     * @param canonicalTotal `billings.total_amount` — dipakai bila sudah mencakup komponen.
     * @param isPaid         `billings.status == PAID` (riwayat lunas tidak boleh ditambah denda).
     */
    fun resolveBillingAmount(
        category: String?,
        rptagPln: Long?,
        adminPln: Long?,
        penalty: Long?,
        canonicalTotal: Long? = null,
        isPaid: Boolean = false
    ): BillingAmount {
        val rptag = (rptagPln ?: 0L).coerceAtLeast(0L)
        val admin = (adminPln ?: 0L).coerceAtLeast(0L)
        val penaltyKnown = penalty != null
        val storedPenalty = (penalty ?: 0L).coerceAtLeast(0L)
        val canonical = canonicalTotal?.takeIf { it > 0L }

        // IRISAN: murni penjumlahan tiga kolom backend; total_amount produksi tidak memuat
        // denda. Perilaku tunggakan lintas bulan dipertahankan (denda dihitung SEKALI).
        if (isIrisanCategory(category)) {
            return BillingAmount(
                rptagPln = rptag,
                adminPln = admin,
                penalty = storedPenalty,
                total = null,
                penaltyKnown = penaltyKnown
            )
        }

        val componentBase = rptag + admin
        // Selisih kanonik di atas RPTAG+ADMIN = denda yang sudah termuat di total_amount
        // (dipakai untuk baris lama yang kolom `penalty`-nya belum ter-backfill).
        val impliedPenalty = canonical?.let { (it - componentBase).coerceAtLeast(0L) } ?: 0L

        // PAID/LUNAS: riwayat pembayaran = nilai kanonik. Denda yang tampil hanya denda yang
        // benar-benar termuat di total tersebut; tidak ada denda baru yang ditambahkan (§4).
        // Total TIDAK boleh lebih kecil dari komponen dasar (data kanonik tak lazim).
        if (isPaid && canonical != null) {
            return BillingAmount(
                rptagPln = rptag,
                adminPln = admin,
                penalty = impliedPenalty,
                total = maxOf(canonical, componentBase),
                penaltyKnown = penaltyKnown
            )
        }

        val displayPenalty = if (storedPenalty > 0L) storedPenalty else impliedPenalty
        val computed = componentBase + displayPenalty
        // Setiap komponen tepat satu kali: kanonik menang bila sudah mencakup semuanya,
        // dan hanya dinaikkan bila kanonik jelas belum memuat komponen yang tersimpan.
        val total = canonical?.let { maxOf(it, computed) } ?: componentBase + storedPenalty

        return BillingAmount(
            rptagPln = rptag,
            adminPln = admin,
            penalty = if (storedPenalty > 0L) storedPenalty else displayPenalty,
            total = total,
            penaltyKnown = penaltyKnown
        )
    }

    /**
     * Kompatibilitas: TOTAL DOKUMEN kategori non-IRISAN / baris tanpa kategori
     * (providerTotal menang bila valid, else rptag + penalty).
     * IRISAN tidak memakai fungsi ini — gunakan [resolveBillingAmount].
     */
    fun calculateTotalTagihan(
        rptag: Long,
        penalty: Long = 0L,
        providerTotal: Long? = null
    ): Long {
        val safeRptag = rptag.coerceAtLeast(0L)
        val safePenalty = penalty.coerceAtLeast(0L)
        val computed = safeRptag + safePenalty

        val provider = providerTotal?.takeIf { it > 0L } ?: return computed
        return maxOf(provider, computed)
    }

    /**
     * Format Rupiah konsisten: 741450 -> "Rp 741.450" (spasi, pemisah ribuan titik, tanpa desimal).
     */
    fun formatRupiahTagihan(amount: Long): String =
        "Rp " + NumberFormat.getIntegerInstance(Locale("in", "ID")).format(amount.coerceAtLeast(0L))
}
