package com.example.ui.screens.payment

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.core.content.FileProvider
import com.example.data.local.entity.PaymentEntity
import com.example.util.StandMeterDisplay
import com.example.util.UlpIdentity
import java.io.File
import java.io.FileOutputStream
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Locale
import android.content.ActivityNotFoundException
import com.example.R

object InvoiceRenderer {

    /**
     * Header logo geometry. The official PLN mark shipped in res/drawable is a
     * square, rendered as a compact square mark centred on its own column above
     * the text header - the text never overlaps the mark.
     */

    /** Loads the PLN mark at native pixel size (inScaled=false). Null when missing. */
    private fun loadLogoBitmap(context: Context): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inScaled = false }
            BitmapFactory.decodeResource(context.resources, R.drawable.ic_pln_logo, opts)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Format rupiah gaya struk PLN: "Rp. 408.439" (dengan titik setelah Rp).
     */
    private fun formatRupiahStruk(amount: Long): String {
        return "Rp. " + NumberFormat.getNumberInstance(Locale("id", "ID")).format(amount)
    }

    /**
     * BL/TH gaya struk: 202609 -> SEP26. Nilai non-standar diteruskan apa adanya.
     */
    private fun formatPeriodBulanTahun(period: String): String {
        val trimmed = period.trim()
        if (!trimmed.matches(Regex("\\d{6}"))) return trimmed
        return try {
            val parsed = SimpleDateFormat("yyyyMM", Locale.getDefault()).parse(trimmed)
            if (parsed != null) SimpleDateFormat("MMMyy", Locale.getDefault())
                .format(parsed).uppercase(Locale.getDefault()) else trimmed
        } catch (e: Exception) {
            trimmed
        }
    }

    /**
     * Periode tampilan struk/dokumen. Tagihan IRISAN mencakup 2–4 bulan
     * (bulan sebelumnya + bulan tagihan). Jumlah bulan diambil dari
     * `billings.period_months`; fallback 2 untuk data lama.
     * Contoh: 202612 + 3 bulan -> "OKT26/NOV26/DES26" (locale perangkat).
     * Kategori lain tetap satu bulan seperti sebelumnya.
     */
    fun displayPeriodForReceipt(period: String, category: String?, months: Int? = null): String {
        val p = period.trim()
        if (category?.equals("IRISAN", ignoreCase = true) != true || !p.matches(Regex("\\d{6}"))) {
            return formatPeriodBulanTahun(p)
        }
        val count = if (months != null && months in 2..4) months else 2
        return try {
            val cal = java.util.Calendar.getInstance()
            cal.time = SimpleDateFormat("yyyyMM", Locale.US).parse(p)!!
            val labels = (count - 1 downTo 0).map { back ->
                val c = cal.clone() as java.util.Calendar
                c.add(java.util.Calendar.MONTH, -back)
                SimpleDateFormat("MMMyy", Locale.getDefault())
                    .format(c.time)
                    .uppercase(Locale.getDefault())
            }
            labels.joinToString("/")
        } catch (e: Exception) {
            formatPeriodBulanTahun(p)
        }
    }

    private fun adminFeeOrZero(payment: PaymentEntity): Long {
        val derived = payment.totalAmount - (payment.billAmount + payment.penaltyAmount)
        return if (payment.adminFee > 0L) payment.adminFee else derived.coerceAtLeast(0L)
    }

    /**
     * TOTAL DOKUMEN yang tampil pada pratinjau/struk/PNG/PDF/WhatsApp =
     * RP TAG PLN + DENDA + BIAYA ADMIN dokumen (input manual biller).
     *
     * Idempoten: baris yang totalAmount-nya sudah memperhitungkan admin (mis. model
     * pratinjau) tidak dihitung dua kali, dan baris lama yang belum memperhitungkannya
     * tetap benar. Ini murni perhitungan DOKUMEN — tidak pernah menulis ke
     * `billings`/database, sehingga tagihan dan saldo di aplikasi tidak berubah.
     */
    fun documentTotalWithAdminFee(payment: PaymentEntity): Long {
        val nominal = payment.billAmount + payment.penaltyAmount
        val withAdmin = nominal + payment.adminFee.coerceAtLeast(0L)
        return maxOf(payment.totalAmount, withAdmin)
    }

    /**
     * Renders the Invoice Data into a Bitmap matching a traditional POS receipt.
     */
    fun generateInvoiceBitmap(
        context: Context,
        payment: PaymentEntity,
        tarifDaya: String,
        width: Int,
        meterNo: String = "",
        category: String = "",
        ulpName: String = UlpIdentity.DEFAULT_DISPLAY_NAME
    ): Bitmap {
        // Prepare paints
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = (width * 0.035f).coerceAtLeast(16f) // Scale text size based on width
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val boldPaint = Paint(textPaint).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val titlePaint = Paint(boldPaint).apply {
            textSize = (width * 0.045f).coerceAtLeast(20f)
            textAlign = Paint.Align.CENTER
        }
        val centerTextPaint = Paint(textPaint).apply {
            textAlign = Paint.Align.CENTER
        }
        val centerBoldPaint = Paint(boldPaint).apply {
            textAlign = Paint.Align.CENTER
        }

        val padding = (width * 0.05f).toInt()
        val lineHeight = textPaint.descent() - textPaint.ascent()
        val dashedPaint = Paint(textPaint).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f)
        }

        // Estimate height
        val estimatedHeight = (width * 3f).toInt()
        val bitmap = Bitmap.createBitmap(width, estimatedHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val dp = width / 384f
        val logoDestRect = RectF()

        // Header: compact centred PLN logo, then the centred text header strictly
        // below it. y only ever moves DOWN, so the two can never overlap.
        var y = 14 * dp

        val logoSize = (width * 0.135f).toInt()
        val sourceLogo = loadLogoBitmap(context)
        if (sourceLogo != null) {
            val scaledLogo = if (sourceLogo.width == logoSize && sourceLogo.height == logoSize) {
                sourceLogo
            } else {
                Bitmap.createScaledBitmap(sourceLogo, logoSize, logoSize, true)
            }
            // Draw into an EXPLICIT destination rectangle so the printed size is
            // always logoSize bitmap pixels, on any device density.
            val drawX = (width - logoSize) / 2f
            logoDestRect.set(drawX, y, drawX + logoSize, y + logoSize)
            canvas.drawBitmap(scaledLogo, null, logoDestRect, null)
            if (scaledLogo !== sourceLogo) scaledLogo.recycle()
            sourceLogo.recycle()
            // Push the cursor to the bottom edge of the mark, then add the gap.
            y += logoSize + 10 * dp
        } else {
            // No asset: fall back to a plain text-only header without a logo.
            y += 8 * dp
        }

        val headerUlp = UlpIdentity.displayName("", ulpName)
        canvas.drawText("BILLING MANAGEMENT PLN", width / 2f, y - titlePaint.ascent(), titlePaint)
        y += titlePaint.descent() - titlePaint.ascent()
        y += 4 * dp

        canvas.drawText(headerUlp, width / 2f, y - titlePaint.ascent(), titlePaint)
        y += titlePaint.descent() - titlePaint.ascent()
        y += 16 * dp

        canvas.drawText("STRUK PEMBAYARAN TAGIHAN LISTRIK", width / 2f, y - titlePaint.ascent(), titlePaint)
        y += titlePaint.descent() - titlePaint.ascent()
        // Satu baris kosong sebagai spasi judul ↔ data pelanggan: judul struk tidak lagi
        // menempel pada baris IDPEL pertama.
        y += lineHeight
        y += 10 * dp

        // Helper to draw dashed line
        fun drawSeparator() {
            y += lineHeight / 2
            val path = Path()
            path.moveTo(padding.toFloat(), y)
            path.lineTo((width - padding).toFloat(), y)
            canvas.drawPath(path, dashedPaint)
            y += lineHeight / 2
        }

        drawSeparator()

        // Struktur body mengikuti struk pembayaran tagihan listrik standar:
        // kolom label rata kiri, titik dua sejajar, nilai mulai SETELAH titik dua
        // (tidak menimpa); nilai panjang (NO REF) melipat ke baris berikut di kolom nilai.
        val labelCol = padding + (width * 0.30f)

        fun drawKeyValue(key: String, value: String, isBold: Boolean = false) {
            val p = if (isBold) boldPaint else textPaint
            val lineH = p.descent() - p.ascent() + 4f
            canvas.drawText(key, padding.toFloat(), y - p.ascent(), p)
            // Titik dua tetap di kolom label; nilai mulai SETELAH titik dua + jarak
            // sehingga karakter pertama nilai tidak pernah menimpa titik dua.
            val valueCol = labelCol + p.measureText(":") + 6 * dp
            canvas.drawText(":", labelCol, y - p.ascent(), p)
            val maxValueWidth = width - padding - valueCol
            val charsPerLine = (maxValueWidth / p.measureText("M")).toInt().coerceAtLeast(4)
            val chunks = value.chunked(charsPerLine)
            chunks.forEachIndexed { index, chunkText ->
                val lineY = y + index * lineH
                canvas.drawText(chunkText, valueCol, lineY - p.ascent(), p)
            }
            y += lineH * chunks.size
        }

        // Values
        val idPel = payment.customerId.ifBlank { "-" }
        val nama = payment.customerName.ifBlank { "-" }
        val bulanTahun = displayPeriodForReceipt(payment.billPeriod, category, payment.periodMonths)
        val noRefId = payment.transactionId.ifBlank { "-" }

        drawKeyValue("IDPEL", idPel)
        drawKeyValue("NAMA", nama)
        drawKeyValue("TARIF/DAYA", tarifDaya.ifBlank { "-" })
        drawKeyValue("BL/TH", bulanTahun)
        // STAND METER (spec Stand Meter §7) — informasi meter, WAJIB tercetak dan berada
        // sebelum RINCIAN TAGIHAN. Nilai provider ditampilkan apa adanya; bila belum ada,
        // "Belum tersedia" (tidak pernah null/kosong). Bukan komponen finansial.
        drawKeyValue("STAND METER", StandMeterDisplay.value(payment.standMeter))
        drawKeyValue("RP TAG PLN", formatRupiahStruk(payment.billAmount))
        if (payment.penaltyAmount > 0L) drawKeyValue("DENDA", formatRupiahStruk(payment.penaltyAmount))
        drawKeyValue("NO REF", noRefId)

        drawSeparator()

        canvas.drawText("PLN Menyatakan Struk Ini Sebagai", width / 2f, y - centerTextPaint.ascent(), centerTextPaint)
        y += centerTextPaint.descent() - centerTextPaint.ascent()
        canvas.drawText("Bukti Pembayaran Yang Sah", width / 2f, y - centerTextPaint.ascent(), centerTextPaint)
        y += centerTextPaint.descent() - centerTextPaint.ascent()
        y += lineHeight * 0.8f

        drawKeyValue("ADMIN BANK", formatRupiahStruk(adminFeeOrZero(payment)))
        // TOTAL BAYAR dokumen = nominal + denda + admin dokumen (lihat documentTotalWithAdminFee).
        drawKeyValue("TOTAL BAYAR", formatRupiahStruk(documentTotalWithAdminFee(payment)), isBold = true)

        y += lineHeight * 0.6f
        canvas.drawText("Terima Kasih.", width / 2f, y - centerBoldPaint.ascent(), centerBoldPaint)
        y += centerBoldPaint.descent() - centerBoldPaint.ascent()
        y += lineHeight * 0.8f

        canvas.drawText("PT PLN PERSERO", width / 2f, y - centerBoldPaint.ascent(), centerBoldPaint)
        y += centerBoldPaint.descent() - centerBoldPaint.ascent()
        canvas.drawText("\"Informasi Hubungi Call Center", width / 2f, y - centerTextPaint.ascent(), centerTextPaint)
        y += centerTextPaint.descent() - centerTextPaint.ascent()
        canvas.drawText("123 Atau Hub PLN Terdekat :\"", width / 2f, y - centerTextPaint.ascent(), centerTextPaint)
        y += centerTextPaint.descent() - centerTextPaint.ascent()
        canvas.drawText("Download PLN Mobile", width / 2f, y - centerTextPaint.ascent(), centerTextPaint)
        y += centerTextPaint.descent() - centerTextPaint.ascent()
        y += lineHeight * 0.6f

        // Closing divider, mirroring the reference thermal document.
        drawSeparator()

        // EKOR STRUK: jejak pembayaran, sama seperti struk contoh.
        val footerCharsPerLine = ((width - 2 * padding) / textPaint.measureText("M"))
            .toInt().coerceAtLeast(8)
        receiptFooterTrace(payment).chunked(footerCharsPerLine).forEach { line ->
            canvas.drawText(line, padding.toFloat(), y - textPaint.ascent(), textPaint)
            y += lineHeight
        }
        y += padding

        // Crop bitmap to actual height
        val finalBitmap = Bitmap.createBitmap(bitmap, 0, 0, width, y.toInt())
        bitmap.recycle()

        return finalBitmap
    }

    /**
     * Header teks struk - baris judul yang sama dengan template bitmap existing
     * sehingga tampilan tidak berubah dari aplikasi.
     */
    fun buildReceiptHeaderText(
        billerName: String,
        columns: Int,
        ulpName: String = UlpIdentity.DEFAULT_DISPLAY_NAME
    ): String {
        val w = columns.coerceIn(20, 96)
        fun center(text: String): String {
            val pad = ((w - text.length) / 2).coerceAtLeast(0)
            return " ".repeat(pad) + text
        }
        val headerUlp = UlpIdentity.displayName("", ulpName)
        return buildString {
            appendLine(center("BILLING MANAGEMENT PLN"))
            appendLine(center(headerUlp))
            appendLine(center(RECEIPT_TITLE))
            // Satu baris kosong = spasi antara judul struk dan data pelanggan pada hasil cetak.
            appendLine()
        }
    }

    /** Judul dokumen struk pembayaran (dipakai pratinjau gambar maupun cetak ESC/POS). */
    const val RECEIPT_TITLE = "STRUK PEMBAYARAN TAGIHAN LISTRIK"

    /**
     * EKOR STRUK: jejak pembayaran bergaya mesin EDC, mengikuti bentuk pada struk contoh:
     * `IDPEL/NO REF/CH-0/20260917-13:20:18/15-09-2026-12:55:54/OL`
     *
     * Semua bagian diisi dari data pembayaran yang benar-benar tersimpan (IDPEL, NO REF,
     * tanggal bayar) — tidak ada nomor contoh yang di-hardcode. Waktu memakai `paymentDate`;
     * bila tanggal tidak terbaca, dipakai waktu sekarang agar baris tidak pernah kosong.
     */
    fun receiptFooterTrace(payment: PaymentEntity): String {
        val stamp = runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(payment.paymentDate.trim())
        }.getOrNull() ?: java.util.Date()
        val compact = SimpleDateFormat("yyyyMMdd-HH:mm:ss", Locale.US).format(stamp)
        val human = SimpleDateFormat("dd-MM-yyyy-HH:mm:ss", Locale.US).format(stamp)
        val idpel = payment.customerId.trim().ifBlank { "-" }
        val noRef = payment.transactionId.trim().ifBlank { "-" }
        return "$idpel/$noRef/CH-0/$compact/$human/OL"
    }

    /**
     * Membangun isi struk sebagai TEKS murni (ESC/POS font monospace) mengikuti
     * struktur struk pembayaran tagihan listrik standar - dicetak sebagai teks,
     * bukan gambar, sehingga hasil cetakan tajam di semua ukuran kertas (58/80 mm).
     * [columns] = jumlah kolom karakter printer (32 untuk 58 mm, 48 untuk 80 mm).
     *
     * ADMIN BANK dan TOTAL BAYAR dicetak dengan UKURAN HURUF NORMAL — sama dengan baris
     * lain (tidak ada lagi double-height ESC/POS).
     */
    fun buildReceiptText(
        payment: PaymentEntity,
        tarifDaya: String,
        meterNo: String,
        columns: Int,
        category: String = ""
    ): String {
        val w = columns.coerceIn(20, 96)
        val labelWidth = if (w >= 40) 13 else 12

        fun center(text: String): String {
            val pad = ((w - text.length) / 2).coerceAtLeast(0)
            return " ".repeat(pad) + text
        }

        fun centerWrapped(text: String): List<String> =
            text.chunked(w).map { center(it) }

        fun kvRows(label: String, value: String): List<String> {
            val prefix = label.padEnd(labelWidth) + ": "
            val available = (w - prefix.length).coerceAtLeast(4)
            val chunks = value.chunked(available)
            return listOf(prefix + chunks.first()) +
                chunks.drop(1).map { " ".repeat(prefix.length) + it }
        }

        val rows = mutableListOf<String>()
        rows += kvRows("IDPEL", payment.customerId.ifBlank { "-" })
        rows += kvRows("NAMA", payment.customerName.ifBlank { "-" })
        rows += kvRows("TARIF/DAYA", tarifDaya.ifBlank { "-" })
        rows += kvRows("BL/TH", displayPeriodForReceipt(payment.billPeriod, category, payment.periodMonths))
        // STAND METER (spec Stand Meter §7) — tercetak sebelum RINCIAN TAGIHAN, nilai
        // provider apa adanya, "Belum tersedia" bila belum ada. Bukan komponen tagihan.
        rows += kvRows("STAND METER", StandMeterDisplay.value(payment.standMeter))
        rows += kvRows("RP TAG PLN", formatRupiahStruk(payment.billAmount))
        if (payment.penaltyAmount > 0L) rows += kvRows("DENDA", formatRupiahStruk(payment.penaltyAmount))
        rows += kvRows("NO REF", payment.transactionId.ifBlank { "-" })

        return buildString {
            rows.forEach { appendLine(it) }
            appendLine()
            centerWrapped("PLN Menyatakan Struk Ini Sebagai Bukti Pembayaran Yang Sah").forEach { appendLine(it) }
            appendLine()
            kvRows("ADMIN BANK", formatRupiahStruk(adminFeeOrZero(payment))).forEach { appendLine(it) }
            // TOTAL BAYAR dicetak seperti baris lain (ukuran normal) — tidak ada marker
            // double-height lagi, sehingga TOTAL BAYAR dan ADMIN BANK seragam di struk.
            kvRows("TOTAL BAYAR", formatRupiahStruk(documentTotalWithAdminFee(payment))).forEach { appendLine(it) }
            appendLine()
            appendLine(center("Terima Kasih."))
            appendLine()
            appendLine(center("PT PLN PERSERO"))
            centerWrapped("\"Informasi Hubungi Call Center 123 Atau Hub PLN Terdekat :\"").forEach { appendLine(it) }
            appendLine(center("Download PLN Mobile"))
            // Struk ditutup EKOR STRUK: jejak pembayaran (dipotong per baris kolom printer).
            // Barcode/QR di bagian paling bawah struk tetap tidak ada.
            appendLine()
            receiptFooterTrace(payment).chunked(w).forEach { appendLine(it) }
        }
    }

    // -----------------------------------------------------
    // EXPORT & SHARE LOGIC
    // -----------------------------------------------------

    /**
     * Nama file struk yang deskriptif: STRUK_<IDPEL>_<BLTH>.<ext> -
     * IDPEL dan BL/TH diambil dari data payment (tanpa hardcode), sehingga
     * lampiran mudah dikenali di WhatsApp. Karakter tidak aman untuk nama file
     * dilucuti; ext "png"/"pdf".
     */
    private fun receiptFileName(payment: PaymentEntity, ext: String): String {
        val idpel = payment.customerId.trim().replace(Regex("[^A-Za-z0-9]"), "")
        val blth = formatPeriodBulanTahun(payment.billPeriod)
            .trim()
            .replace(Regex("[^A-Za-z0-9]"), "")
        val safeTrx = payment.transactionId.trim().replace(Regex("[^A-Za-z0-9]"), "").take(12)
        val base = when {
            idpel.isNotEmpty() && blth.isNotEmpty() -> "STRUK_" + idpel + "_" + blth
            idpel.isNotEmpty() -> "STRUK_" + idpel
            else -> "STRUK_" + safeTrx.ifEmpty { "INVOICE" }
        }
        return base + "." + ext
    }

    /**
     * Membersihkan file ekspor struk lama di cache agar tidak menumpuk.
     * Dipanggil sekali setiap aplikasi dibuka (MainActivity.onCreate).
     * Fire-and-forget di dispatcher IO — tidak menyentuh jalur first-frame.
     */
    fun cleanupOldReceiptExports(context: Context) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val deleted = cleanupOldReceiptExportsNow(context)
                if (deleted > 0) Log.i("BMAX-INVOICE", "cache struk dibersihkan: $deleted file")
            } catch (e: Exception) {
                Log.w("BMAX-INVOICE", "cleanup cache struk: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * Versi sinkron dari [cleanupOldReceiptExports]; mengembalikan jumlah file terhapus.
     * Menghapus seluruh isi cache/invoices (PNG/PDF hasil ekspor renderer) serta jejak
     * file ekspor versi lama yang pernah ditulis langsung di root cache (prefiks INV_ atau STRUK_).
     * File lain di cache (mis. lock database) tidak tersentuh.
     */
    fun cleanupOldReceiptExportsNow(context: Context): Int {
        var deleted = 0
        val dir = File(context.cacheDir, "invoices")
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.delete()) deleted++
        }
        context.cacheDir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.startsWith("INV_") || file.name.startsWith("STRUK_"))) {
                if (file.delete()) deleted++
            }
        }
        return deleted
    }

    private fun saveBitmapToFile(context: Context, bitmap: Bitmap, payment: PaymentEntity, ext: String): File? {
        return try {
            val dir = File(context.cacheDir, "invoices")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, receiptFileName(payment, ext))
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            file
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun saveBitmapToImageFile(context: Context, bitmap: Bitmap, payment: PaymentEntity): File? {
        return saveBitmapToFile(context, bitmap, payment, "png")
    }

    fun saveBitmapToPdfFile(context: Context, bitmap: Bitmap, payment: PaymentEntity): File? {
        return try {
            val dir = File(context.cacheDir, "invoices")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, receiptFileName(payment, "pdf"))

            val document = PdfDocument()
            val pageInfo = PdfDocument.PageInfo.Builder(bitmap.width, bitmap.height, 1).create()
            val page = document.startPage(pageInfo)

            val canvas = page.canvas
            val paint = Paint()
            paint.color = Color.WHITE
            canvas.drawPaint(paint)

            canvas.drawBitmap(bitmap, 0f, 0f, null)
            document.finishPage(page)

            FileOutputStream(file).use { out ->
                document.writeTo(out)
            }
            document.close()

            file
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /**
     * Bagikan teks biasa (bukan PDF/gambar) — dipakai tombol TEKS di CETAK INVOICE.
     *
     * ACTION_SEND membuka aplikasi tujuan (WhatsApp, SMS, dll.) dengan teks yang sudah
     * terisi di kolom ketik. Pengguna masih bisa mengedit lalu menekan kirim sendiri;
     * helper ini TIDAK pernah mengirim pesan secara otomatis.
     */
    fun shareText(context: Context, text: String) {
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(intent, "Bagikan Teks"))
        } catch (e: Exception) {
            Toast.makeText(context, "Gagal membagikan teks.", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareFile(context: Context, file: File, mimeType: String, targetPackage: String? = null) {
        try {
            val uri: Uri = FileProvider.getUriForFile(
                context,
                context.packageName + ".fileprovider",
                file
            )

            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = android.content.ClipData.newRawUri("", uri)
                if (targetPackage != null) {
                    setPackage(targetPackage)
                }
            }
            try {
                // If targetPackage is specified, we try to start the intent directly
                if (targetPackage != null) {
                    context.startActivity(intent)
                } else {
                    context.startActivity(Intent.createChooser(intent, "Bagikan Invoice"))
                }
            } catch (e: ActivityNotFoundException) {
                if (targetPackage == "com.whatsapp") {
                    // Fallback to chooser if whatsapp is not found, or show toast
                    Toast.makeText(context, "WhatsApp tidak terpasang di perangkat.", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Tidak ada aplikasi yang mendukung berbagi file.", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: Exception) {
            val errMsg = when (mimeType) {
                "image/png" -> "Ringkasan gambar rekening gagal dibuat."
                "application/pdf" -> "PDF rekening gagal dibuat."
                else -> "Gagal membagikan rekening."
            }
            Toast.makeText(context, errMsg, Toast.LENGTH_SHORT).show()
        }
    }
}
