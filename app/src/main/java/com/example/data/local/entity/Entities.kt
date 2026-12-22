package com.example.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.util.BillingAmount
import com.example.util.TagihanCalculator

@Entity(tableName = "customers")
data class CustomerEntity(
    @PrimaryKey val id: String, // local key = IDPEL for UI/navigation compatibility
    val serverId: String? = null, // Supabase customers.id (UUID)
    val name: String,
    val address: String,
    val meterNumber: String,
    val tariff: String, // "R1"
    val power: String, // "900 VA"
    val customerGroup: String, // "Rumah Tangga"
    val type: String, // "Pasca Bayar"
    val status: String, // "Aktif"
    val billerId: String,
    val billerName: String,
    val category: String, // "Preventif", "Korektif", "Irisan"
    val billAmount: Long,
    val penaltyAmount: Long = 0L,
    /**
     * Status nominal DENDA: false = kolom `billings.penalty` tidak tersedia saat sinkronisasi.
     * Nilainya BUKAN nol yang sah — UI menampilkan "Belum tersedia" dan tidak menambah denda.
     */
    @ColumnInfo(defaultValue = "1")
    val penaltyKnown: Boolean = true,
    /** TOTAL KANONIK backend (`billings.total_amount`) untuk kategori NON-IRISAN; 0 = tak ada. */
    val invoiceTotal: Long = 0L,
    /** ADMIN BANK (= `billings.admin_bank`) — komponen resmi total tagihan kategori IRISAN. */
    val adminBankAmount: Long = 0L,
    val billPeriod: String, // format: "MMM / YYYY"
    /**
     * Jumlah bulan cakupan billing IRISAN (2/3/4). Non-IRISAN = 1.
     * Dipakai label BL/TH: 3 bulan -> OKT26/NOV26/DES26.
     */
    @ColumnInfo(defaultValue = "1")
    val periodMonths: Int = 1,
    val dueDate: String, // localized due-date text
    val isPaid: Boolean = false,
    /**
     * true = pelanggan punya baris tagihan pada periode aktif (termasuk IRISAN carry-over).
     * false = belum ditagih. Pelanggan seperti ini TIDAK dihitung sebagai "Belum Bayar" dan
     * tidak boleh membuka/mencetak invoice sampai tagihannya tersedia.
     */
    @ColumnInfo(defaultValue = "1")
    val hasBilling: Boolean = true,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val phone: String? = null,
    val gardu: String? = null,
    val tiang: String? = null,
    val rbm: String? = null,

    /** Jalur lokal foto rumah pelanggan (diambil via menu Perbarui Foto). Null = belum ada. */
    val housePhotoPath: String? = null,

    /**
     * STAND METER dari inquiry PituCode (`billings.stand_meter`, fallback audit VALID).
     * INFORMASI METER saja — bukan komponen finansial: tidak pernah masuk rumus tagihan,
     * tidak mengubah amount/admin_bank/penalty/status/category (spec Stand Meter §2/§8).
     */
    val standMeter: String? = null
) {
    /**
     * TOTAL TAGIHAN customer-facing — satu-satunya sumber "Nominal Tagihan" di seluruh UI.
     * IRISAN: [billAmount] + [adminBankAmount] + [penaltyAmount] — [invoiceTotal] diabaikan
     * karena pada data produksi kolom itu belum memuat denda (spec FINAL TAGIHAN IRISAN).
     * Kategori lain: nilai kanonik dipakai bila sudah mencakup komponen; DENDA tersimpan
     * ([penaltyAmount]) tidak pernah dibuang (lihat TagihanCalculator).
     * SALDO dashboard memakai [billAmount] (RPTAG) saja dan TIDAK PERNAH memakai nilai ini.
     */
    val billingAmount: BillingAmount
        get() = TagihanCalculator.resolveBillingAmount(
            category = category,
            rptagPln = billAmount,
            adminPln = adminBankAmount,
            penalty = if (penaltyKnown) penaltyAmount else null,
            canonicalTotal = invoiceTotal.takeIf { it > 0L },
            isPaid = isPaid
        )

    /**
     * TOTAL TAGIHAN customer-facing (lihat [billingAmount]).
     */
    val totalTagihan: Long
        get() = billingAmount.invoiceTotal

    /**
     * Label status pembayaran. Pelanggan tanpa tagihan periode aktif ditampilkan
     * "Belum Ditagih" — bukan Belum Bayar.
     */
    val statusLabel: String
        get() = when {
            !hasBilling -> "Belum Ditagih"
            isPaid -> "Lunas"
            else -> "Belum Bayar"
        }

    /**
     * Label kategori kartu pelanggan. Tanpa tagihan, kartu menampilkan "Belum Ditagih"
     * — tidak mengklaim kategori Preventif palsu.
     */
    val categoryLabel: String
        get() = when {
            !hasBilling -> "Belum Ditagih"
            category.isBlank() -> "Preventif"
            else -> category
        }
}

@Entity(tableName = "payments")
data class PaymentEntity(
    @PrimaryKey val transactionId: String,
    val customerId: String,
    val customerName: String,
    val address: String,
    val billPeriod: String,
    /** Jumlah bulan cakupan IRISAN (2/3/4) saat dokumen dibuat; non-IRISAN = 1. */
    @ColumnInfo(defaultValue = "1")
    val periodMonths: Int = 1,
    val billAmount: Long,
    val penaltyAmount: Long,
    val adminFee: Long = 0L,
    val totalAmount: Long,
    val paymentMethod: String, // "Saldo Biller", "Tunai", "Virtual Account"
    val paymentDate: String,
    val billerId: String,
    val billerName: String,
    val status: String, // "SUCCESS", "PENDING", "FAILED"

    /**
     * STAND METER dokumen invoice/struk (informasi meter, bukan komponen tagihan).
     * Disalin apa adanya dari pelanggan saat dokumen dibuat agar yang tampil di preview
     * SAMA PERSIS dengan yang tercetak (spec Stand Meter §7/§12).
     */
    val standMeter: String? = null
)

@Entity(tableName = "field_visits")
data class FieldVisitEntity(
    @PrimaryKey val visitId: String,
    val customerId: String,
    val customerName: String,
    val address: String,
    val billerId: String,
    val billerName: String,
    val timestamp: String,
    val status: String, // "DIKUNJUNGI", "PELANGGAN BAYAR", "TIDAK DITEMUI", "PERLU TINDAK LANJUT", "DATA TIDAK SESUAI"
    val notes: String,
    val latitude: Double,
    val longitude: Double
)

@Entity(tableName = "pdil_records")
data class PdilEntity(
    @PrimaryKey val pdilId: String,
    val customerId: String,
    val customerName: String,
    val address: String,
    val meterNumber: String,
    val tariff: String,
    val power: String,
    val billerId: String,
    val billerName: String,
    val status: String, // "SUBMITTED", "APPROVED", "REJECTED"
    val updatedAt: String,
    val notes: String,
    val latitude: Double? = null,
    val longitude: Double? = null
)

@Entity(tableName = "sync_queue")
data class SyncQueueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val entityType: String, // "PAYMENT", "VISIT", "PDIL"
    val entityId: String,
    val action: String, // "INSERT", "UPDATE"
    val timestamp: Long = System.currentTimeMillis(),
    val payload: String = "{}",
    val retryCount: Int = 0,
    val lastError: String? = null,
    val status: String = "PENDING" // "PENDING", "SYNCED", "FAILED"
)

@Entity(tableName = "user_notifications")
data class NotificationEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val type: String,
    val title: String,
    val message: String,
    val entityType: String? = null,
    val entityId: String? = null,
    val readAt: String? = null,
    val createdAt: String
)
