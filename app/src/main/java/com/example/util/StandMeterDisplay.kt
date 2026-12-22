package com.example.util

/**
 * ATURAN TAMPILAN STAND METER (informasi meter hasil inquiry PituCode).
 *
 * Prinsip (spec Stand Meter):
 *   * Stand Meter adalah INFORMASI METER, bukan komponen finansial — tidak pernah masuk
 *     rumus RPTAG/ADMIN/DENDA/TOTAL dan tidak pernah mengubah status/kategori.
 *   * Format angka provider dipertahankan APA ADANYA (tidak diubah, tidak dipecah).
 *   * Prioritas sumber: `billings.stand_meter` → audit VALID terbaru dengan IDPEL + periode
 *     sama (diselesaikan server) → "Belum tersedia".
 *   * Tidak pernah menebak dari IDPEL, periode, daya, nominal, atau riwayat billing lain.
 */
object StandMeterDisplay {

    /** Label tampilan saat Stand Meter belum tersedia (bukan null, bukan string kosong). */
    const val NOT_AVAILABLE = "Belum tersedia"

    /** True bila nilai Stand Meter benar-benar ada (bukan null/kosong/whitespace). */
    fun isAvailable(raw: String?): Boolean = !raw.isNullOrBlank()

    /** Nilai siap tampil/cetak: nilai provider apa adanya, atau [NOT_AVAILABLE]. */
    fun value(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        return if (trimmed.isEmpty()) NOT_AVAILABLE else trimmed
    }

    /**
     * Prioritas sumber Stand Meter:
     *   1. nilai tersimpan pada billing/pelanggan (periode target),
     *   2. nilai audit VALID terbaru untuk IDPEL + periode yang sama,
     *   3. [NOT_AVAILABLE] — jangan menebak.
     */
    fun resolve(billingStandMeter: String?, validatedAuditStandMeter: String?): String =
        if (isAvailable(billingStandMeter)) value(billingStandMeter) else value(validatedAuditStandMeter)

    /** Sumber yang dipakai: "BILLING", "AUDIT", atau "NONE" — untuk bukti/uji tampilan. */
    fun sourceOf(billingStandMeter: String?, validatedAuditStandMeter: String?): String = when {
        isAvailable(billingStandMeter) -> "BILLING"
        isAvailable(validatedAuditStandMeter) -> "AUDIT"
        else -> "NONE"
    }
}
