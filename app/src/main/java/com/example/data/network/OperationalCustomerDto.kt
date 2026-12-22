package com.example.data.network

import kotlinx.serialization.Serializable
import com.example.util.BillingAmount
import com.example.util.TagihanCalculator

@Serializable
data class OperationalCustomerDto(
    val server_id: String,
    val id_pelanggan: String,
    val nama: String,
    val alamat: String = "",
    val tarif: String = "",
    val daya: Int? = null,
    val no_hp: String? = null,
    val status: String = "ACTIVE",
    val biller_id: String? = null,
    val biller_name: String? = null,
    val category: String? = null,
    val bill_amount: Long = 0,
    /**
     * DENDA (`billings.penalty`). null = kolom TIDAK tersedia pada respons server
     * (status nominal tidak diketahui) — JANGAN diperlakukan sebagai nol yang sah.
     */
    val penalty_amount: Long? = null,
    /**
     * ADMIN BANK (= `billings.admin_bank`) — komponen RESMI total tagihan. Ikut dijumlahkan
     * pada kategori IRISAN (spec §1: TOTAL INVOICE = amount + admin_bank + penalty).
     */
    val admin_bank_amount: Long = 0,
    val bill_period: String? = null,
    /**
     * Jumlah bulan yang dicakup billing IRISAN (2/3/4). Non-IRISAN = 1.
     * Sumber: `billings.period_months`; dipakai label BL/TH agar 3 bulan
     * tampil OKT26/NOV26/DES26 (bukan hanya NOV26/DES26).
     */
    val period_months: Int? = null,
    val due_date: String? = null,
    val is_paid: Boolean = false,
    /**
     * TOTAL KANONIK dari backend (`billings.total_amount` / `invoice_total`) untuk kategori
     * NON-IRISAN. Untuk IRISAN kolom ini TIDAK dipakai sebagai total bayar karena pada data
     * produksi tidak memuat denda → IRISAN memakai [billingAmount] (RPTAG + ADMIN + DENDA).
     */
    val invoice_total: Long = 0,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val rbm_code: String? = null,
    val gardu: String? = null,
    val tiang: String? = null,
    /** Jalur foto rumah (opsional, kompatibilitas backend bila kelak tersedia). */
    val house_photo_path: String? = null,
    val no_meter: String? = null,

    /**
     * STAND METER hasil inquiry PituCode (`billings.stand_meter`, fallback audit VALID).
     * INFORMASI METER saja: tidak dipakai [billingAmount] / rumus tagihan mana pun.
     */
    val stand_meter: String? = null,

    /**
     * true = pelanggan memiliki baris `billings` pada periode aktif (termasuk IRISAN
     * carry-over dari periode sebelumnya). false = belum ditagih: status pembayaran
     * TIDAK boleh dianggap "Belum Bayar" dan pelanggan tidak masuk hitungan Lunas/Belum.
     * Default false (fail-closed) karena respons yang tidak membawa penanda ini tidak
     * boleh menciptakan tunggakan palsu.
     */
    val has_billing: Boolean = false
) {
    /**
     * Rincian tagihan customer-facing TERPUSAT — satu-satunya rumus nominal di UI.
     * IRISAN: TOTAL BAYAR = [bill_amount] + [admin_bank_amount] + [penalty_amount]
     * (spec §1/§5, mis. EMAN SULAEMAN 521.655 + 0 + 6.000 = 527.655).
     */
    val billingAmount: BillingAmount
        get() = TagihanCalculator.resolveBillingAmount(
            category = category,
            rptagPln = bill_amount,
            adminPln = admin_bank_amount,
            penalty = penalty_amount,
            canonicalTotal = invoice_total.takeIf { it > 0L },
            isPaid = is_paid
        )

    /** true = DENDA benar-benar tersedia dari server (0 = denda nol, bukan tidak diketahui). */
    val penaltyKnown: Boolean
        get() = penalty_amount != null

    /**
     * TOTAL TAGIHAN customer-facing — satu-satunya sumber "Nominal Tagihan" di seluruh UI.
     * SALDO dashboard memakai [bill_amount] (RPTAG) saja dan tidak pernah memakai nilai ini.
     */
    val totalTagihan: Long
        get() = billingAmount.invoiceTotal
}

@Serializable
data class ProductionHealthDto(
    val customers_total: Int = 0,
    val customers_with_biller: Int = 0,
    val customers_without_biller: Int = 0,
    val customers_with_coordinates: Int = 0,
    val customers_without_coordinates: Int = 0,
    val billings_total: Int = 0,
    val payments_total: Int = 0,
    val active_billers: Int = 0,
    val inactive_billers: Int = 0,
    val active_admins: Int = 0,
    val active_supervisors: Int = 0,
    val timestamp: String = ""
)
