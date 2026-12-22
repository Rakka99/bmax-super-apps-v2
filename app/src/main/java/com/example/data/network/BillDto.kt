package com.example.data.network

import com.example.util.TagihanCalculator
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Data Transfer Object for electricity bills fetched from Supabase 'bills' table via Postgrest.
 *
 * LEGACY: tabel `public.bills` tidak ada lagi di backend (PGRST205 saat diaudit 1 Okt 2026),
 * jadi widget ini praktis tidak menghasilkan nominal. Jangan dipakai untuk tagihan IRISAN.
 */
@Serializable
data class BillDto(
    @SerialName("id")
    val id: String = "",
    
    @SerialName("customer_id")
    val customerId: String? = null,
    
    @SerialName("customer_name")
    val customerName: String? = null,
    
    @SerialName("meter_number")
    val meterNumber: String? = null,
    
    @SerialName("bill_period")
    val billPeriod: String? = null,
    
    @SerialName("amount")
    val amount: Long? = 0L,
    
    @SerialName("penalty_amount")
    val penaltyAmount: Long? = 0L,
    
    @SerialName("tariff")
    val tariff: String? = "R1",
    
    @SerialName("power_watt")
    val powerWatt: String? = "900 VA",
    
    @SerialName("kwh_usage")
    val kwhUsage: Double? = 0.0,
    
    @SerialName("status")
    val status: String? = "UNPAID", // "UNPAID", "PAID", "OVERDUE"

    /**
     * TOTAL KANONIK dari sumbernya bila ada. Kolom ini opsional (tabel legacy `bills` tidak
     * memilikinya → null). CATATAN AUDIT 1 Okt 2026: DTO ini tidak memetakan `admin_bank`
     * maupun `category`, sehingga TIDAK dipakai untuk kategori IRISAN — nominal IRISAN selalu
     * lewat [com.example.util.TagihanCalculator.resolveBillingAmount] pada jalur `billings`.
     */
    @SerialName("invoice_total")
    val invoiceTotal: Long? = null,
    
    @SerialName("due_date")
    val dueDate: String? = null,
    
    @SerialName("address")
    val address: String? = null,
    
    @SerialName("biller_id")
    val billerId: String? = null,
    
    @SerialName("created_at")
    val createdAt: String? = null
) {
    /**
     * TOTAL TAGIHAN customer-facing — kontrak yang sama dengan seluruh aplikasi (phase_63):
     * nilai kanonik backend MENANG bila tersedia (>0); fallback = RPTAG + denda, tanpa admin.
     */
    val totalTagihan: Long
        get() = TagihanCalculator.calculateTotalTagihan(
            rptag = amount ?: 0L,
            penalty = penaltyAmount ?: 0L,
            providerTotal = invoiceTotal
        )
}
