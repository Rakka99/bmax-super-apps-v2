package com.example.ui.screens.payment

import com.example.util.TagihanCalculator

/**
 * SATU sumber kata-kata share teks tagihan listrik.
 *
 * Template ini SAMA PERSIS dengan pesan WhatsApp pada Detail Penugasan menu STATUS OPERASIONAL
 * (`RbmTaskDistributionWidget`), sehingga biller mengirim kalimat yang konsisten dari mana pun:
 *
 *   "Halo Bpk/Ibu <nama>, kami menginformasikan tagihan listrik PLN IDPEL <idpel>
 *    periode <periode> sebesar <total>."
 *
 * Teks hanya informasi tagihan; tidak mengubah nominal/status/kategori di database.
 * `totalTagihan` yang dipakai adalah total kanonik pelanggan (RPTAG + ADMIN + DENDA sesuai
 * kategori), bukan hasil edit dokumen lokal.
 */
object InvoiceShareText {

    fun billingNotice(
        customerName: String,
        idpel: String,
        periodLabel: String,
        totalTagihan: Long
    ): String = "Halo Bpk/Ibu $customerName, kami menginformasikan tagihan listrik PLN " +
        "IDPEL $idpel periode $periodLabel sebesar " +
        TagihanCalculator.formatRupiahTagihan(totalTagihan) + "."
}
