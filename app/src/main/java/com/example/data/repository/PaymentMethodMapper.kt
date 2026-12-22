package com.example.data.repository

/**
 * Maps UI payment labels to the payment method enum accepted by the existing
 * `create_billing_payment` RPC contract (CASH, TRANSFER, QRIS, VA, OTHER).
 *
 * The backend rejects anything outside that set ("Metode pembayaran tidak valid"),
 * so UI labels such as "Titip Bayar (Tunai)" or "Tunai" must never be sent raw.
 *
 * Returns null when the value cannot be recognized; callers must NOT call the
 * RPC in that case.
 */
fun normalizePaymentMethod(uiValue: String?): String? {
    val key = uiValue?.trim()?.uppercase().orEmpty()
    return when {
        key.isEmpty() -> null
        key in setOf(
            "CASH",
            "TUNAI",
            "TITIP BAYAR (TUNAI)",
            "TITIP BAYAR",
            "TITIK BAYAR (TUNAI)",
            "TITIK BAYAR"
        ) -> "CASH"
        key == "TRANSFER" -> "TRANSFER"
        key == "QRIS" -> "QRIS"
        key in setOf("VA", "VIRTUAL ACCOUNT") -> "VA"
        key in setOf("OTHER", "LAINNYA") -> "OTHER"
        else -> null
    }
}
