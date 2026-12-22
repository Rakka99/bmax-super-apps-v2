package com.example.ui.screens.customer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.io.File
import java.io.FileOutputStream
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Locale
import com.example.R
import com.example.data.local.entity.CustomerEntity
import com.example.util.UlpIdentity

/**
 * PRATUL / TUL — halaman INFORMASI TAGIHAN LISTRIC di Detail Pelanggan.
 *
 * PRATUL (PRA-TUL) = Pemberitahuan Tagihan Rekening Listrik untuk kategori PREVENTIF:
 * tagihan bulan berjalan, belum jatuh tempo — nada informasi/imbauan, tanpa ancaman.
 * TUL (Tunggakan Uang Listrik) = Pemberitahuan Tunggakan untuk KOREKTIF dan IRISAN:
 * tagihan belum tercatat lunas — memuat peringatan pemutusan sementara sesuai
 * ketentuan yang berlaku (bukan ancaman P2TL).
 *
 * Struktur mengikuti template struk di halaman CETAK INVOICE (InvoiceRenderer):
 * header logo PLN, blok data pelanggan, rincian jumlah, pesan, penutup; dipakai
 * untuk pratinjau teks, cetak ESC/POS (teks), dan gambar PNG yang dibagikan.
 *
 * Sumber struktur isi: contoh Pemberitahuan/PraTUL PLN (unit) — prinsipnya
 * "PraTUL = pemberitahuan tagihan hingga SEBELUM jatuh tempo, TUL = penagihan
 * tunggakan SESUDAH jatuh tempo" (modul Billing Management PLN; ESDM).
 * Konsekuensi tunggakan di TUL ditulis netral: "pemutusan sementara sesuai
 * ketentuan yang berlaku" — sesuai panduan pierws konsumer, tunggakan rutin
 * TIDAK otomatis dipasangkan dengan P2TL (prosedur P2TL terpisah).
 */
object BillNoticeRenderer {

    enum class NoticeType(val code: String, val titleShort: String, val documentTitle: String, val subtitle: String) {
        PRATUL(
            "PRATUL",
            "PRATUL",
            "PEMBERITAHUAN TAGIHAN REKENING LISTRIK",
            "Informasi tagihan — Preventif"
        ),
        TUL(
            "TUL",
            "TUL",
            "PEMBERITAHUAN PEMUTUSAN SEMENTARA TENAGA LISTRIK",
            "Pemberitahuan tunggakan — Korektif / Irisan"
        )
    }

    /** Pilih jenis pemberitahuan: kategori Preventif → PRATUL, selain itu (Korektif/Irisan) → TUL. */
    fun noticeTypeFor(category: String): NoticeType =
        if (category.equals("Preventif", ignoreCase = true)) NoticeType.PRATUL else NoticeType.TUL

    /**
     * Model dokumen — murni data (tanpa kelas Android) supaya builder teks dapat
     * diuji unit tanpa emulator/perangkat.
     */
    data class NoticeData(
        val type: NoticeType,
        val refNumber: String,        // NO REF (format INV/PLN/<periode>/<6 digit>)
        val documentDate: String,     // dd/MM/yyyy
        val idpel: String,
        val customerName: String,
        val address: String,
        val tariffPower: String,      // "R1 / 900 VA"
        val periodDisplay: String,    // SEP26 untuk tunggal, AUG26/SEP26 untuk IRISAN
        val periodMessage: String,    // "Oktober 2026" gaya imbauan; IRISAN dipisah koma
        val billAmount: Long,         // RP TAG PLN (RPTAG)
        val adminBank: Long,          // ADMIN BANK
        val denda: Long,              // DENDA
        val total: Long,              // TOTAL = RPTAG + ADMIN BANK + DENDA
        val dueDate: String,          // tanggal jatuh tempo (teks dari billings)
        val petugasName: String       // wilker/biller
    )

    /** Bangun data pemberitahuan dari satu pelanggan (data aktual, bukan hardcode). */
    fun fromCustomer(c: CustomerEntity, nowMillis: Long = System.currentTimeMillis()): NoticeData {
        val type = noticeTypeFor(c.category)
        val rawPeriod = c.billPeriod.replace(" ", "").replace("/", "")
        val display = com.example.ui.screens.payment.InvoiceRenderer.displayPeriodForReceipt(c.billPeriod, c.category, c.periodMonths)
        return NoticeData(
            type = type,
            refNumber = noticeRefNumber(rawPeriod, c.id),
            documentDate = SimpleDateFormat("dd/MM/yyyy", Locale.US).format(java.util.Date(nowMillis)),
            idpel = c.id,
            customerName = c.name,
            address = c.address.ifBlank { "-" },
            tariffPower = "${c.tariff.ifBlank { "-" }} / ${c.power.ifBlank { "-" }}",
            periodDisplay = display,
            periodMessage = periodMessage(c.billPeriod, c.category),
            billAmount = c.billAmount,
            adminBank = c.adminBankAmount,
            denda = c.penaltyAmount,
            total = c.totalTagihan,
            dueDate = c.dueDate.ifBlank { "-" },
            petugasName = c.billerName.ifBlank { "-" }
        )
    }

    /** Nomor referensi gaya invoice daftar tagihan: INV/PLN/<yyyymm>/<6 digit IDPEL>. */
    private fun noticeRefNumber(periodCode: String, idpel: String): String {
        return "INV/PLN/${periodCode}/${idpel.takeLast(6)}"
    }

    /** Periode untuk kalimat imbauan: tunggal "Oktober 2026"; IRISAN dua bulan "September 2026, Oktober 2026". */
    private fun periodMessage(period: String, category: String): String {
        val raw = period.replace(" ", "").replace("/", "")
        val single: (String) -> String = { code ->
            try {
                SimpleDateFormat("yyyyMM", Locale.US)
                    .parse(code)?.let {
                        SimpleDateFormat("MMMM yyyy", Locale("id", "ID")).format(it)
                    } ?: code
            } catch (e: Exception) { code }
        }
        fun nextMonth(code: String): String = try {
            val cal = java.util.Calendar.getInstance()
            cal.time = SimpleDateFormat("yyyyMM", Locale.US).parse(code)!!
            cal.add(java.util.Calendar.MONTH, -1)
            SimpleDateFormat("MMMM yyyy", Locale("id", "ID")).format(cal.time)
        } catch (e: Exception) { code }
        return if (category.equals("Irisan", ignoreCase = true) && raw.matches(Regex("\\d{6}"))) {
            "${nextMonth(raw)}, ${single(raw)}"
        } else single(raw)
    }

    /** "Rp. 1.234" gaya struk (titik setelah Rp), sama seperti struk pembayaran. */
    fun formatRupiah(amount: Long): String =
        "Rp. " + NumberFormat.getNumberInstance(Locale("id", "ID")).format(amount)

    /**
     * Normalisasi tanggal jatuh tempo ke format dd-MM-yyyy (contoh: 20-10-2026).
     * Menerima 2026-10-20, 2026/10/20, 20/10/2026, 20-10-2026, "20 Oktober/Okt 2026".
     * Input yang tidak bisa diparsing dikembalikan apa adanya (tidak distorsi).
     */
    fun formatDueDate(raw: String?): String {
        val s = raw?.trim().orEmpty()
        if (s.isBlank() || s == "-") return "-"
        val out = SimpleDateFormat("dd-MM-yyyy", Locale.US)
        for (pattern in listOf("yyyy-MM-dd", "yyyy/MM/dd", "dd/MM/yyyy", "dd-MM-yyyy", "dd MMMM yyyy", "dd MMM yyyy")) {
            try {
                val parser = SimpleDateFormat(pattern, Locale("id", "ID"))
                parser.isLenient = false
                val parsed = parser.parse(s) ?: continue
                return out.format(parsed)
            } catch (e: Exception) {
                // Coba pola berikutnya.
            }
        }
        return s
    }

    /**
     * Salin dokumen dengan nilai ADMIN BANK dan DENDA versi DOKUMEN — pola sama
     * dengan halaman CETAK INVOICE (input biller hanya mengubah dokumen, bukan
     * data billings). TOTAL dokumen = RP TAG PLN + ADMIN BANK dokumen + DENDA dokumen.
     */
    fun withDocumentOverloads(data: NoticeData, adminDoc: Long, dendaDoc: Long): NoticeData {
        val admin = adminDoc.coerceAtLeast(0L)
        val denda = dendaDoc.coerceAtLeast(0L)
        return data.copy(
            adminBank = admin,
            denda = denda,
            total = data.billAmount + admin + denda
        )
    }

    /** "Rp 1.234" gaya WhatsApp (tanpa titik setelah Rp) — lebih rapi di font proporsional. */
    private fun formatRupiahWa(amount: Long): String =
        "Rp " + NumberFormat.getNumberInstance(Locale("id", "ID")).format(amount)

    /**
     * Isi dokumen sebagai TEKS murni (font monospace, lebar [columns] karakter) —
     * dipakai untuk pratinjau di kartu dan cetak ESC/POS.
     */
    fun buildNoticeText(data: NoticeData, columns: Int): String =
        buildNoticeHeaderText(data, columns) + "\n" + buildNoticeBodyText(data, columns) + footerBlock(data, columns)

    // ---- Helper pembungkusan (word-wrap di spasi, bukan potong tengah kata) ----

    private fun wrapWords(text: String, w: Int, center: Boolean): List<String> {
        val lines = mutableListOf<String>()
        text.split(" ").forEach { word ->
            val current = lines.lastOrNull()
            if (current == null) {
                lines.add(word)
            } else if (current.length + 1 + word.length <= w) {
                lines[lines.lastIndex] = "$current $word"
            } else {
                lines.add(word)
            }
        }
        if (!center) return lines
        return lines.map { l -> " ".repeat(((w - l.length) / 2).coerceAtLeast(0)) + l }
    }

    private fun kvLines(label: String, value: String, w: Int, labelWidth: Int): List<String> {
        val prefix = label.padEnd(labelWidth) + ": "
        val available = (w - prefix.length).coerceAtLeast(4)
        val chunks = value.chunked(available)
        return (listOf(prefix + chunks.first()) + chunks.drop(1).map { " ".repeat(prefix.length) + it })
    }

    /**
     * Header dokumen (monospace): unit PLN + judul + blok data + rincian jumlah.
     * Dipakai untuk pratinjau kartu, cetak ESC/POS, dan WAJIB dipisahkan dari
     * body agar gambar/teks tidak menggandakan blok ini (bug duplikasi template).
     */
    fun buildNoticeHeaderText(data: NoticeData, columns: Int): String {
        val w = columns.coerceIn(20, 96)
        val labelWidth = if (w >= 40) 13 else 12
        val line = "-".repeat(w)
        return buildString {
            wrapWords("PT PLN (PERSERO)", w, true).forEach { appendLine(it) }
            wrapWords("UP3 SUMEDANG - JAWA BARAT", w, true).forEach { appendLine(it) }
            appendLine()
            wrapWords(data.type.documentTitle, w, true).forEach { appendLine(it) }
            appendLine()
            // PETUGAS dan ALAMAT dihapus dari struk sesuai instruksi user.
            kvLines("NO REF", data.refNumber, w, labelWidth).forEach { appendLine(it) }
            kvLines("TANGGAL", data.documentDate, w, labelWidth).forEach { appendLine(it) }
            appendLine(line)
            kvLines("IDPEL", data.idpel.ifBlank { "-" }, w, labelWidth).forEach { appendLine(it) }
            kvLines("NAMA", data.customerName.ifBlank { "-" }, w, labelWidth).forEach { appendLine(it) }
            kvLines("TARIF/DAYA", data.tariffPower, w, labelWidth).forEach { appendLine(it) }
            kvLines("BL/TH", data.periodDisplay, w, labelWidth).forEach { appendLine(it) }
            appendLine(line)
            // DENDA wajib tampil pada TUL (Korektif/Irisan mengikuti aturan jatuh
            // tempo yang berlaku); pada PRATUL hanya bila > 0.
            kvLines("RP TAG PLN", formatRupiah(data.billAmount), w, labelWidth).forEach { appendLine(it) }
            kvLines("ADMIN BANK", formatRupiah(data.adminBank), w, labelWidth).forEach { appendLine(it) }
            if (data.denda > 0L || data.type == NoticeType.TUL) {
                kvLines("DENDA", formatRupiah(data.denda), w, labelWidth).forEach { appendLine(it) }
            }
            kvLines("TOTAL", formatRupiah(data.total), w, labelWidth).forEach { appendLine(it) }
            appendLine(line)
        }
    }

    /**
     * Isi pesan dokumen TANPA header/blok data — bagian yang hanya muncul satu kali
     * pada gambar PNG (blok data sudah digambar terpisah oleh bitmap).
     */
    fun buildNoticeBodyText(data: NoticeData, columns: Int, plainRupiah: Boolean = false): String {
        val w = columns.coerceIn(20, 96)
        val rp = if (plainRupiah) ::formatRupiahWa else ::formatRupiah
        return buildString {
            when (data.type) {
                NoticeType.PRATUL -> {
                    wrapWords("Pelanggan yang terhormat,", w, false).forEach { appendLine(it) }
                    wrapWords(
                        "Kami informasikan tagihan listrik periode ${data.periodMessage} " +
                            "sebesar ${rp(data.total)}.",
                        w, false
                    ).forEach { appendLine(it) }
                    wrapWords(
                        "Mohon melakukan pembayaran paling lambat tanggal ${formatDueDate(data.dueDate)}.",
                        w, false
                    ).forEach { appendLine(it) }
                    appendLine()
                }
                NoticeType.TUL -> {
                    wrapWords("Pelanggan yang terhormat,", w, false).forEach { appendLine(it) }
                    wrapWords(
                        "Berdasarkan catatan kami, tagihan listrik periode ${data.periodMessage} " +
                            "sebesar ${rp(data.total)} belum tercatat lunas.",
                        w, false
                    ).forEach { appendLine(it) }
                    wrapWords(
                        "Mohon menyelesaikan pembayaran paling lambat tanggal ${formatDueDate(data.dueDate)}.",
                        w, false
                    ).forEach { appendLine(it) }
                    appendLine()
                }
            }
            wrapWords("Pembayaran dapat dilakukan melalui kanal pembayaran listrik resmi yang tersedia.", w, false).forEach { appendLine(it) }
            appendLine()
            if (data.type == NoticeType.PRATUL) {
                wrapWords("KETERLAMBATAN PEMBAYARAN AKAN DIKENAKAN SANKSI PEMUTUSAN", w, true).forEach { appendLine(it) }
            } else {
                wrapWords("Apabila pembayaran telah dilakukan, mohon abaikan", w, true).forEach { appendLine(it) }
                wrapWords("pemberitahuan ini dan simpan bukti pembayaran.", w, true).forEach { appendLine(it) }
                wrapWords("Apabila sampai batas waktu tagihan belum dilunasi,", w, true).forEach { appendLine(it) }
                wrapWords("penyaluran tenaga listrik dapat dikenai", w, true).forEach { appendLine(it) }
                wrapWords("pemutusan sementara sesuai ketentuan yang berlaku.", w, true).forEach { appendLine(it) }
            }
        }
    }

    /** Penutup dokumen (call center + PLN Mobile). */
    private fun footerBlock(data: NoticeData, columns: Int): String {
        val w = columns.coerceIn(20, 96)
        val line = "-".repeat(w)
        return buildString {
            appendLine()
            appendLine(line)
            wrapWords("Informasi Hubungi Call Center 123 Atau Hub PLN Terdekat :", w, true).forEach { appendLine(it) }
            wrapWords("Download PLN Mobile", w, true).forEach { appendLine(it) }
        }
    }

    /**
     * Versi share ke WhatsApp: teks polos rapi dengan font proporsional WA —
     * tanpa padding tengah (terlihat berantakan di WA), tanpa garis panjang,
     * blok dipisah baris kosong, judul & total dipertegas dengan *bold* WA.
     */
    fun buildShareText(data: NoticeData): String {
        val boldTitle = "*${data.type.documentTitle}*"
        return buildString {
            appendLine("PT PLN (PERSERO) — UP3 SUMEDANG, JAWA BARAT")
            appendLine()
            appendLine(boldTitle)
            appendLine()
            appendLine("No. Ref : ${data.refNumber}")
            appendLine("Tanggal : ${data.documentDate}")
            appendLine()
            appendLine("ID Pelanggan : ${data.idpel.ifBlank { "-" }}")
            appendLine("Nama : ${data.customerName.ifBlank { "-" }}")
            appendLine("Tarif/Daya : ${data.tariffPower}")
            appendLine("Bl/Th : ${data.periodDisplay}")
            appendLine()
            appendLine("RPTAG : ${formatRupiahWa(data.billAmount)}")
            appendLine("Admin Bank : ${formatRupiahWa(data.adminBank)}")
            if (data.denda > 0L || data.type == NoticeType.TUL) {
                appendLine("Denda : ${formatRupiahWa(data.denda)}")
            }
            appendLine("*Total : ${formatRupiahWa(data.total)}*")
            appendLine()
            buildNoticeBodyText(data, 38, plainRupiah = true).lines().forEach { appendLine(it) }
            appendLine()
            appendLine("Informasi Hubungi Call Center 123 atau Hub PLN Terdekat:")
            appendLine("Download PLN Mobile")
        }.replace(Regex("\n{3,}"), "\n\n").trimEnd() + "\n"
    }

    /** Judul header ESC/POS (Billing Management PLN / nama ULP petugas yang login). */
    fun buildPrintHeaderText(
        columns: Int,
        data: NoticeData,
        ulpName: String = UlpIdentity.DEFAULT_DISPLAY_NAME
    ): String {
        val w = columns.coerceIn(20, 96)
        fun center(text: String): String {
            val pad = ((w - text.length) / 2).coerceAtLeast(0)
            return " ".repeat(pad) + text
        }
        return buildString {
            appendLine(center("BILLING MANAGEMENT PLN"))
            appendLine(center(UlpIdentity.displayName("", ulpName)))
        }
    }

    /**
     * Render dokumen sebagai PNG (B/W thermal look) — buat di dispatcher Default.
     * Struktur mengikuti generateInvoiceBitmap: logo PLN di atas, teks tengah.
     */
    fun generateNoticeBitmap(
        context: Context,
        data: NoticeData,
        width: Int,
        columns: Int = 38,
        ulpName: String = UlpIdentity.DEFAULT_DISPLAY_NAME
    ): Bitmap {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = (width * 0.032f).coerceAtLeast(15f)
            typeface = Typeface.MONOSPACE
        }
        val boldPaint = Paint(textPaint).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
        val titlePaint = Paint(boldPaint).apply {
            textSize = (width * 0.040f).coerceAtLeast(19f)
            textAlign = Paint.Align.CENTER
        }
        val centerTextPaint = Paint(textPaint).apply { textAlign = Paint.Align.CENTER }
        val centerBoldPaint = Paint(boldPaint).apply { textAlign = Paint.Align.CENTER }

        val padding = (width * 0.05f).toInt()
        val lineHeight = textPaint.descent() - textPaint.ascent()
        val dashedPaint = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f)
        }

        val estimatedHeight = (width * 4.2f).toInt()
        val bitmap = Bitmap.createBitmap(width, estimatedHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        var y = (width * 0.04f).toInt()

        // Logo PLN (bitmap res) — kecil dan tengah seperti struk.
        val logo = runCatching {
            val opts = BitmapFactory.Options().apply { inScaled = false }
            BitmapFactory.decodeResource(context.resources, R.drawable.ic_pln_logo, opts)
        }.getOrNull()
        if (logo != null) {
            val logoSize = (width * 0.12f).toInt()
            val scaled = Bitmap.createScaledBitmap(logo, logoSize, logoSize, true)
            val rect = RectF((width - logoSize) / 2f, y.toFloat(), (width + logoSize) / 2f, (y + logoSize).toFloat())
            canvas.drawBitmap(scaled, null, rect, null)
            if (scaled !== logo) scaled.recycle()
            logo.recycle()
            y += logoSize + (width * 0.02f).toInt()
        }

        canvas.drawText("BILLING MANAGEMENT PLN", width / 2f, y - titlePaint.ascent(), titlePaint)
        y += (titlePaint.descent() - titlePaint.ascent()).toInt() + 6
        canvas.drawText(UlpIdentity.displayName("", ulpName), width / 2f, y - titlePaint.ascent(), titlePaint)
        y += (titlePaint.descent() - titlePaint.ascent()).toInt() + 14
        // Judul dokumen bisa panjang ("PEMBERITAHUAN TAGIHAN REKENING LISTRIK");
        // wrap per kata berdasarkan lebar pixel supaya tidak terpotong tepi kertas.
        run {
            val maxTitleWidth = (width - 2f * padding).coerceAtLeast(40f)
            val titleLines = mutableListOf<String>()
            data.type.documentTitle.split(" ").forEach { word ->
                val current = titleLines.lastOrNull()
                val candidate = if (current == null) word else "$current $word"
                if (titlePaint.measureText(candidate) <= maxTitleWidth || current == null) {
                    if (current == null) titleLines.add(word) else titleLines[titleLines.lastIndex] = candidate
                } else {
                    titleLines.add(word)
                }
            }
            titleLines.forEachIndexed { idx, l ->
                canvas.drawText(l, width / 2f, y - titlePaint.ascent() + idx * (titlePaint.descent() - titlePaint.ascent()).toInt(), titlePaint)
            }
            y += (titlePaint.descent() - titlePaint.ascent()).toInt() * titleLines.size + 6
        }

        fun drawSeparator() {
            y += (lineHeight * 0.4f).toInt()
            val p = Path()
            p.moveTo(padding.toFloat(), y.toFloat())
            p.lineTo((width - padding).toFloat(), y.toFloat())
            canvas.drawPath(p, dashedPaint)
            y += (lineHeight * 0.4f).toInt()
        }

        drawSeparator()

        val labelCol = padding + (width * 0.28f)
        fun drawKeyValue(key: String, value: String, isBold: Boolean = false) {
            val p = if (isBold) boldPaint else textPaint
            val lineH = p.descent() - p.ascent() + 4f
            canvas.drawText(key, padding.toFloat(), y - p.ascent(), p)
            val valueCol = labelCol + p.measureText(":") + 6f
            val maxValueWidth = width - padding - valueCol
            val charsPerLine = (maxValueWidth / p.measureText("M")).toInt().coerceAtLeast(4)
            val chunks = value.chunked(charsPerLine)
            chunks.forEachIndexed { idx, chunkText ->
                canvas.drawText(chunkText, valueCol, y + idx * lineH - p.ascent(), p)
            }
            y += (lineH * chunks.size).toInt()
        }

        drawKeyValue("NO REF", data.refNumber)
        drawKeyValue("TANGGAL", data.documentDate)
        drawSeparator()
        drawKeyValue("IDPEL", data.idpel)
        drawKeyValue("NAMA", data.customerName)
        drawKeyValue("TARIF/DAYA", data.tariffPower)
        drawKeyValue("BL/TH", data.periodDisplay)
        drawSeparator()
        drawKeyValue("RP TAG PLN", formatRupiah(data.billAmount))
        drawKeyValue("ADMIN BANK", formatRupiah(data.adminBank))
        // DENDA wajib pada TUL (Korektif/Irisan); PRATUL hanya bila > 0.
        if (data.denda > 0L || data.type == NoticeType.TUL) {
            drawKeyValue("DENDA", formatRupiah(data.denda))
        }
        drawKeyValue("TOTAL", formatRupiah(data.total), isBold = true)
        drawSeparator()

        // Pesan inti SAJA — blok data sudah digambar di atas (drawKeyValue).
        // Menurunkan seluruh buildNoticeText di sini bikin blok judul+data
        // tercetak dua kali (duplikasi yang dilingkari user).
        val charsPerLineFull = ((width - 2f * padding) / centerTextPaint.measureText("M")).toInt().coerceIn(8, 80)
        val bodyLines = buildNoticeBodyText(data, charsPerLineFull).split("\n"
        )
        bodyLines.forEach { l ->
            canvas.drawText(l.trim(), width / 2f, y - centerTextPaint.ascent(), centerTextPaint)
            y += (centerTextPaint.descent() - centerTextPaint.ascent()).toInt() + 3
        }
        y += (lineHeight * 0.4f).toInt()

        drawSeparator()
        y += padding

        val finalBitmap = Bitmap.createBitmap(bitmap, 0, 0, width, y.coerceIn(64, bitmap.height))
        bitmap.recycle()
        return finalBitmap
    }

    /** Simpan bitmap pemberitahuan sebagai PNG: PRATUL_<IDPEL>_<BLTH>.png / TUL_<...>.png. */
    fun saveNoticeToImageFile(context: Context, bitmap: Bitmap, data: NoticeData): File? {
        return try {
            val dir = File(context.cacheDir, "invoices")
            if (!dir.exists()) dir.mkdirs()
            val safeIdpel = data.idpel.trim().replace(Regex("[^A-Za-z0-9]"), "")
            val safePeriod = data.periodDisplay.trim().replace("/", "").replace(Regex("[^A-Za-z0-9]"), "")
            val name = "${data.type.code}_" + buildString {
                if (safeIdpel.isNotBlank()) append(safeIdpel)
                if (safePeriod.isNotBlank()) append("_").append(safePeriod)
            }.ifEmpty { "NOTIF" } + ".png"
            val file = File(dir, name)
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            file
        } catch (e: Exception) { null }
    }

    /** Nama file teks (maks 12 karakter ref) untuk verifikasi bukti/debug. */
    fun noticeFileName(data: NoticeData): String {
        val safeIdpel = data.idpel.trim().replace(Regex("[^A-Za-z0-9]"), "")
        return "${data.type.code}_$safeIdpel"
    }
}
