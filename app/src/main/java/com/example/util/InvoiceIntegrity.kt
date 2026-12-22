package com.example.util

/**
 * INDIKATOR INTEGRITAS INVOICE (spec denda §4).
 *
 * Fungsi murni supaya bisa diuji: menentukan kapan invoice perlu menampilkan peringatan
 * bahwa DENDA belum tersedia/tercatat. Peringatan TIDAK pernah mengubah nominal — denda
 * tidak dikarang dan total tidak dinaikkan.
 */
object InvoiceIntegrity {

    /**
     * Catatan anomali untuk invoice KOREKTIF yang belum dibayar tetapi dendanya nol/tidak
     * tersedia. null = tidak ada anomali yang perlu ditampilkan.
     *
     * @param category     `billings.category`
     * @param isPaid       status pembayaran (PAID tidak pernah dianggap anomali)
     * @param penalty      nilai denda yang tersedia (0 bila tidak ada)
     * @param penaltyKnown false = kolom denda tidak tersedia di sumber
     */
    fun dendaNote(
        category: String?,
        isPaid: Boolean,
        penalty: Long,
        penaltyKnown: Boolean = true
    ): String? {
        if (isPaid) return null
        if (!TagihanCalculator.isKorektifCategory(category)) return null
        if (penaltyKnown && penalty > 0L) return null
        return if (!penaltyKnown) {
            "Denda KOREKTIF: nominal belum tersedia dari billing — periksa data sebelum mencetak."
        } else {
            "Denda KOREKTIF Rp 0 pada billing ini — periksa data tagihan sebelum mencetak."
        }
    }
}
