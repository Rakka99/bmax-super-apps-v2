package com.example.ui.screens.payment

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.data.local.entity.PaymentEntity
import com.example.data.repository.BmaxRepository
import com.example.ui.components.ElectricGlassCard
import com.example.ui.screens.printer.BluetoothPrinterManager
import com.example.ui.theme.bmaxPageBackgroundBrush
import com.example.ui.theme.bmaxGlassCardBrush
import com.example.ui.theme.bmaxTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import com.example.util.CurrencyParser
import com.example.util.TagihanCalculator
import com.example.util.UlpIdentity

/**
 * BIAYA ADMIN pada dokumen (input manual biller). Nilainya HANYA dipakai untuk dokumen yang
 * dicetak/dibagikan sebagai bukti total tagihan listrik — tidak pernah ditulis ke `billings`
 * atau tabel pembayaran, sehingga tagihan dan saldo di aplikasi tidak berubah.
 */
private const val DEFAULT_ADMIN_FEE = 0L

/** Preview/share render width in pixels (preview != print width). */
private const val PREVIEW_WIDTH = 1080

@Composable
fun InvoicePreviewScreen(
    customerId: String,
    repository: BmaxRepository,
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isPrinting by remember { mutableStateOf(false) }
    var isSharing by remember { mutableStateOf(false) }
    // BIAYA ADMIN is editable on the document. Edits stay local to the rendered
    // document and are never written back to the billing master in the database.
    var adminFeeInput by remember(customerId) { mutableStateOf("0") }
    var adminFeeEdited by remember(customerId) { mutableStateOf(false) }
    // DENDA bisa ditambah pada dokumen cetak (mis. denda keterlambatan saat penagihan).
    // Sama seperti BIAYA ADMIN: pengeditan hanya berlaku pada struk yang dicetak/dibagikan —
    // TIDAK pernah menulis ke `billings.penalty` sehingga saldo dashboard tidak berubah.
    var penaltyInput by remember(customerId) { mutableStateOf("0") }
    var penaltyEdited by remember(customerId) { mutableStateOf(false) }

    // ALUR CETAK: tombol CETAK tidak langsung mengirim data ke printer. Bila Bluetooth belum
    // aktif ATAU printer belum dipilih, layar menampilkan dialog aktifkan Bluetooth / pilih
    // printer lebih dulu — biller tidak perlu keluar ke halaman Pengaturan.
    var showBluetoothDialog by remember { mutableStateOf(false) }
    var showPrinterPicker by remember { mutableStateOf(false) }
    var isConnectingPrinter by remember { mutableStateOf(false) }

    // MONITORING MODE: preview works directly from customer billing data.
    // It no longer depends on payment transactions or create_billing_payment().
    val customers by repository.scopedCustomers.collectAsState(initial = emptyList())
    val invoiceDrafts by repository.allPayments.collectAsState(initial = emptyList())
    val customer = customers.find { it.id == customerId }

    // Stand Meter (informasi meter PituCode): diresolusi bila cache belum punya nilainya,
    // lalu ditulis ke cache supaya baris preview SAMA PERSIS dengan yang dicetak.
    // Nilai hasil resolusi juga disimpan lokal: layar ini langsung memakainya walau
    // invalidasi cache Room belum sempat mengirim ulang daftar pelanggan.
    var resolvedStandMeter by remember(customerId) { mutableStateOf<String?>(null) }
    LaunchedEffect(customer?.id, customer?.standMeter) {
        val current = customer ?: return@LaunchedEffect
        if (!com.example.util.StandMeterDisplay.isAvailable(current.standMeter)) {
            val resolved = repository.resolveStandMeterForCustomer(current)
            if (resolved != com.example.util.StandMeterDisplay.NOT_AVAILABLE &&
                com.example.util.StandMeterDisplay.isAvailable(resolved)
            ) {
                resolvedStandMeter = resolved
            }
        }
    }
    val tarifDaya = customer?.let { "${it.tariff}/${it.power}" } ?: "R1/450"
    val meterNo = customer?.meterNumber.orEmpty()
    // Kategori tagihan menentukan tampilan periode: IRISAN = 2 bulan (sebelumnya + berjalan).
    val category = customer?.category.orEmpty()

    val currentUser by repository.currentUser.collectAsState(initial = null)
    val officerUlpName by repository.officerUlpName.collectAsState()
    val receiptUlpName = remember(currentUser?.id, officerUlpName) {
        UlpIdentity.displayName(currentUser?.id.orEmpty(), officerUlpName)
    }
    val billerName = currentUser?.name ?: "Biller"

    val invoiceNumber = customer?.let { c ->
        // Nomor invoice memakai periode BERJALAN; periode rangkap IRISAN ("202608,202609")
        // tetap tampil utuh pada baris Periode dokumen — hanya dipisah untuk penomoran.
        val rawPeriod = c.billPeriod.split(',').last().trim().replace(" ", "").replace("/", "")
        "INV/PLN/$rawPeriod/${c.id.takeLast(6)}"
    } ?: ""

    // Adopt the admin fee already stored for this invoice (if any) once, then
    // leave the field fully under the biller's control. Bila belum ada dokumen tersimpan,
    // ADMIN BANK diisi dari kolom billing (`billings.admin_bank`) — bukan dikarang 0.
    LaunchedEffect(invoiceNumber, invoiceDrafts, customer?.adminBankAmount) {
        if (adminFeeEdited || invoiceNumber.isBlank()) return@LaunchedEffect
        val draft = invoiceDrafts.find { it.transactionId == invoiceNumber }
        if (draft != null) {
            adminFeeInput = draft.adminFee.toString()
        } else if (adminFeeInput.isBlank() || adminFeeInput == "0") {
            adminFeeInput = (customer?.adminBankAmount ?: 0L).toString()
        }
    }

    // Document timestamp is captured once so recomposition cannot churn the model.
    val documentDate = remember(customerId) {
        java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())
    }

    // Build the document model from existing billing data only. Opening a preview
    // must never create a transaction or write to the database.
    val payment: PaymentEntity? = customer?.let { c ->
        val adminFeeLong = (CurrencyParser.parseToLong(adminFeeInput) ?: 0L).coerceAtLeast(0L)
        // ADMIN BANK dokumen = kolom billing + tambahan manual biller. Nilai kolom billing
        // sudah termasuk di c.totalTagihan, jadi hanya SELISIH tambahan yang boleh menambah total
        // (mencegah admin dihitung dua kali — spec §3).
        val billingAdmin = c.adminBankAmount.coerceAtLeast(0L)
        val adminExtra = (adminFeeLong - billingAdmin).coerceAtLeast(0L)
        val penaltyExtra = (CurrencyParser.parseToLong(penaltyInput) ?: 0L).coerceAtLeast(0L)
        val penaltyAdded = if (penaltyEdited) penaltyExtra else 0L
        // Denda dokumen = denda database + tambahan input biller (dokumen saja).
        val penaltyTotal = (if (c.penaltyKnown) c.penaltyAmount else 0L) + penaltyAdded
        // TOTAL DOKUMEN = total terpusat (TagihanCalculator) + tambahan dokumen biller.
        // Data `billings` tidak dihitung ulang dan tidak diubah.
        val total = c.totalTagihan + penaltyAdded + adminExtra
        val effectiveStandMeter = c.standMeter
            ?.takeIf { com.example.util.StandMeterDisplay.isAvailable(it) }
            ?: resolvedStandMeter
        PaymentEntity(
            transactionId = invoiceNumber,
            customerId = c.id,
            customerName = c.name,
            address = c.address,
            billPeriod = c.billPeriod.replace(" ", "").replace("/", ""),
            periodMonths = c.periodMonths,
            billAmount = c.billAmount,
            penaltyAmount = penaltyTotal,
            adminFee = adminFeeLong,
            totalAmount = total,
            paymentMethod = "MONITORING",
            paymentDate = documentDate,
            billerId = c.billerId,
            billerName = c.billerName.ifBlank { billerName },
            status = if (c.isPaid) "LUNAS" else "BELUM DIBAYAR",
            // Stand Meter dokumen = nilai pelanggan apa adanya (bukan komponen tagihan).
            standMeter = effectiveStandMeter
        )
    }

    // The slip is rendered off the main thread whenever the editable document
    // values change — never inside the composable body and never per recomposition.
    // Preview / print / image / PDF / WhatsApp all share this one model.
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(payment, tarifDaya, receiptUlpName) {
        val document = payment
        previewBitmap = if (document == null) null else withContext(Dispatchers.Default) {
            InvoiceRenderer.generateInvoiceBitmap(
                context, document, tarifDaya, PREVIEW_WIDTH,
                category = category, ulpName = receiptUlpName
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bmaxPageBackgroundBrush())
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // TOP BAR
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBackClick,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Column {
                Text(
                    text = "CETAK INVOICE",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 20.sp
                    )
                )
                Text(
                    text = InvoiceRenderer.RECEIPT_TITLE,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                )
            }
        }

        if (payment == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Data invoice tidak tersedia.",
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            return
        }
        val safePayment = payment
        val safeBitmap = previewBitmap
        if (safeBitmap == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
            return
        }

        // =====================================================================================
        // 1. CETAK NYATA — hanya dipanggil setelah Bluetooth aktif & printer tersambung.
        // =====================================================================================
        val startPrint: () -> Unit = {
            if (!isPrinting) {
                isPrinting = true
                scope.launch {
                    try {
                        val paperWidth = BluetoothPrinterManager.getPaperWidth(context)
                        val columns = if (paperWidth == 80) 48 else 32
                        Toast.makeText(context, "Mencetak...", Toast.LENGTH_SHORT).show()
                        val result = withContext(Dispatchers.IO) {
                            // Cetak TEKS ESC/POS (bukan foto) supaya hasil cetakan tajam.
                            val headerText = InvoiceRenderer.buildReceiptHeaderText(
                                safePayment.billerName, columns, receiptUlpName
                            )
                            val bodyText = InvoiceRenderer.buildReceiptText(safePayment, tarifDaya, meterNo, columns, category = category)
                            BluetoothPrinterManager.printText(context, headerText + bodyText)
                        }
                        result.fold(
                            {
                                InvoicePrintHistoryStore.markPrinted(context, safePayment.transactionId)
                                // Log cetak ke backoffice lewat outbox offline (best-effort:
                                // kegagalan antrean tidak boleh mengubah hasil cetak).
                                runCatching {
                                    repository.recordInvoicePrint(
                                        transactionId = safePayment.transactionId,
                                        customerId = safePayment.customerId,
                                        customerName = safePayment.customerName,
                                        period = safePayment.billPeriod,
                                        category = category,
                                        amount = safePayment.billAmount,
                                        adminBank = safePayment.adminFee,
                                        penalty = safePayment.penaltyAmount,
                                        totalAmount = safePayment.totalAmount,
                                        paymentMethod = safePayment.paymentMethod,
                                        paymentStatus = safePayment.status,
                                        standMeter = safePayment.standMeter,
                                        tarifDaya = tarifDaya,
                                        meterNo = meterNo,
                                        paperWidth = paperWidth
                                    )
                                }
                                Toast.makeText(context, "Cetak berhasil", Toast.LENGTH_SHORT).show()
                            },
                            { error ->
                                Toast.makeText(
                                    context,
                                    error.message?.takeIf { it.isNotBlank() } ?: "Printer tidak merespons",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        )
                    } finally {
                        isPrinting = false
                    }
                }
            }
        }

        // =====================================================================================
        // 2. PERSIAPAN CETAK — izin, aktifkan Bluetooth, pilih/sambung printer, lalu cetak.
        // =====================================================================================
        val btPermissions = remember {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                emptyArray()
            }
        }
        var btPermissionGranted by remember {
            mutableStateOf(
                Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    btPermissions.all {
                        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                    }
            )
        }

        val btPermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { result ->
            if (result.values.all { it }) {
                btPermissionGranted = true
                if (!BluetoothPrinterManager.isBluetoothEnabled(context)) {
                    showBluetoothDialog = true
                } else {
                    showPrinterPicker = true
                }
            } else {
                Toast.makeText(context, "Izin Bluetooth diperlukan untuk menghubungkan printer.", Toast.LENGTH_SHORT).show()
            }
        }

        val btEnableLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                showPrinterPicker = true
            } else {
                Toast.makeText(context, "Bluetooth tidak diaktifkan — cetak dibatalkan.", Toast.LENGTH_SHORT).show()
            }
        }

        // Keputusan alur cetak: izin -> Bluetooth aktif -> tersambung? cetak : pilih printer.
        val openPrintSetup: () -> Unit = {
            when {
                !btPermissionGranted -> btPermissionLauncher.launch(btPermissions)
                !BluetoothPrinterManager.isBluetoothEnabled(context) -> showBluetoothDialog = true
                BluetoothPrinterManager.isConnected() -> startPrint()
                // Belum tersambung: dialog pemilih printer (menyambungkan printer terakhir otomatis).
                else -> showPrinterPicker = true
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // PREVIEW — a white thermal paper slip, not a rounded UI card.
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                shape = RoundedCornerShape(4.dp),
                color = bmaxTokens().documentPaper,
                shadowElevation = 6.dp
            ) {
                Image(
                    bitmap = safeBitmap.asImageBitmap(),
                    contentDescription = "Rekening Tagihan Listrik",
                    modifier = Modifier.fillMaxWidth(),
                    contentScale = ContentScale.FillWidth
                )
            }

            // INFORMASI TRANSAKSI & RINGKASAN TAGIHAN
            val localeID = Locale("in", "ID")
            val formatRupiah = { amount: Long -> NumberFormat.getCurrencyInstance(localeID).format(amount).replace("Rp", "Rp ") }

            Text(
                text = "INFORMASI PELANGGAN",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 1.sp
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            )
            
            ElectricGlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = MaterialTheme.colorScheme.outline,
                brush = bmaxGlassCardBrush(),
                cornerRadius = 18.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    InvoiceDetailRow(label = "ID Pelanggan", value = safePayment.customerId)
                    InvoiceDetailRow(label = "Nama", value = safePayment.customerName)
                    InvoiceDetailRow(label = "Bulan / Tahun", value = InvoiceRenderer.displayPeriodForReceipt(safePayment.billPeriod, category, safePayment.periodMonths))
                    InvoiceDetailRow(label = "No Invoice", value = safePayment.transactionId)
                    InvoiceDetailRow(
                        label = "Riwayat Cetak",
                        value = InvoicePrintHistoryStore.printedAtText(context, safePayment.transactionId)
                            ?: "Belum pernah dicetak"
                    )
                    // STAND METER (spec Stand Meter §6/§12): nilai yang sama persis dengan
                    // yang tercetak pada dokumen (bersumber dari PaymentEntity dokumen).
                    InvoiceDetailRow(
                        label = "Stand Meter",
                        value = com.example.util.StandMeterDisplay.value(safePayment.standMeter),
                        monospace = true
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "RINGKASAN TAGIHAN",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 1.sp
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            )

            ElectricGlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = MaterialTheme.colorScheme.outline,
                brush = bmaxGlassCardBrush(),
                cornerRadius = 18.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // RINCIAN (spec §3/§5): RP TAG PLN + ADMIN BANK + DENDA = TOTAL BAYAR,
                    // setiap komponen tepat satu kali.
                    InvoiceDetailRow(label = "RP TAG PLN", value = formatRupiah(safePayment.billAmount))
                    val penaltyKnown = customer?.penaltyKnown ?: true
                    InvoiceDetailRow(
                        label = "DENDA",
                        value = if (penaltyKnown) formatRupiah(safePayment.penaltyAmount)
                        else "Belum tersedia"
                    )
                    // Indikator anomali §4: KOREKTIF belum dibayar tetapi denda nol/tidak ada.
                    com.example.util.InvoiceIntegrity.dendaNote(
                        category = customer?.category,
                        isPaid = customer?.isPaid == true,
                        penalty = customer?.penaltyAmount ?: 0L,
                        penaltyKnown = penaltyKnown
                    )?.let { note ->
                        Text(
                            text = note,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 11.sp
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        LaunchedEffect(note) {
                            android.util.Log.w("BMAX-INVOICE", "anomali denda idpel=${customer?.id}: $note")
                        }
                    }

                    // Tambah denda untuk kebutuhan cetak/bukti pelunasan (lokal, tidak ke DB).
                    PaymentEditableRow(
                        label = "TAMBAH DENDA",
                        value = penaltyInput,
                        onValueChange = {
                            penaltyEdited = true
                            penaltyInput = it
                        }
                    )

                    PaymentEditableRow(
                        label = "ADMIN BANK",
                        value = adminFeeInput,
                        onValueChange = {
                            adminFeeEdited = true
                            adminFeeInput = it
                        }
                    )
                    
                    Divider(color = MaterialTheme.colorScheme.outlineVariant)
                    InvoiceDetailRow(label = "TOTAL BAYAR", value = formatRupiah(safePayment.totalAmount), isTotal = true)
                    
                    // Status row removed as per requirements for pre-payment receipt
                }
            }
            
            Spacer(modifier = Modifier.height(32.dp))
        }

        // ACTIONS
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = {
                            if (isPrinting) return@Button
                            // CETAK = siapkan dulu (izin/Bluetooth/printer) baru cetak.
                            openPrintSetup()
                        },
                        enabled = !isPrinting && !isConnectingPrinter,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("CETAK", fontSize = 12.sp)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            if (isSharing) return@OutlinedButton
                            isSharing = true
                            scope.launch {
                                try {
                                    Toast.makeText(context, "Menyiapkan rekening...", Toast.LENGTH_SHORT).show()
                                    val file = withContext(Dispatchers.IO) { InvoiceRenderer.saveBitmapToImageFile(context, safeBitmap, safePayment) }
                                    if (file != null && file.exists() && file.length() > 0) {
                                        InvoiceRenderer.shareFile(context, file, "image/png")
                                    } else {
                                        Toast.makeText(context, "Rekening gagal dibuat untuk dibagikan.", Toast.LENGTH_SHORT).show()
                                    }
                                } finally {
                                    isSharing = false
                                }
                            }
                        },
                        enabled = !isSharing && !isPrinting,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("GAMBAR", fontSize = 12.sp)
                    }

                    OutlinedButton(
                        onClick = {
                            if (isSharing) return@OutlinedButton
                            isSharing = true
                            try {
                                // BAGIKAN TEKS: kalimat informasi tagihan untuk pelanggan.
                                // ACTION_SEND hanya membuka aplikasi tujuan (mis. WhatsApp) dengan
                                // teks di kolom ketik — pesan TIDAK terkirim otomatis sehingga
                                // biller masih bisa mengedit sebelum menekan tombol kirim.
                                val text = buildInvoiceShareText(
                                    safePayment,
                                    category,
                                    customer?.totalTagihan ?: safePayment.totalAmount
                                )
                                InvoiceRenderer.shareText(context, text)
                            } finally {
                                isSharing = false
                            }
                        },
                        enabled = !isSharing && !isPrinting,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("TEKS", fontSize = 12.sp)
                    }
                }

                Button(
                    onClick = {
                        if (isSharing) return@Button
                        isSharing = true
                        scope.launch {
                            try {
                                Toast.makeText(context, "Menyiapkan rekening...", Toast.LENGTH_SHORT).show()
                                // WhatsApp: kirim PNG (gambar langsung terbuka di chat);
                                // PDF hanya fallback jika render PNG gagal.
                                val file = withContext(Dispatchers.IO) { InvoiceRenderer.saveBitmapToImageFile(context, safeBitmap, safePayment) }
                                if (file != null && file.exists() && file.length() > 0) {
                                    InvoiceRenderer.shareFile(context, file, "image/png", "com.whatsapp")
                                } else {
                                    val fallbackFile = withContext(Dispatchers.IO) { InvoiceRenderer.saveBitmapToPdfFile(context, safeBitmap, safePayment) }
                                    if (fallbackFile != null && fallbackFile.exists() && fallbackFile.length() > 0) {
                                        InvoiceRenderer.shareFile(context, fallbackFile, "application/pdf", "com.whatsapp")
                                    } else {
                                        Toast.makeText(context, "Gagal membagikan rekening ke WhatsApp.", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            } finally {
                                isSharing = false
                            }
                        }
                    },
                    enabled = !isSharing && !isPrinting,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = bmaxTokens().success,
                        contentColor = bmaxTokens().onSuccess
                    )
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("BAGIKAN KE WHATSAPP")
                }
            }
        }

        // =====================================================================================
        // 3. DIALOG PERSIAPAN CETAK — aktifkan Bluetooth & pilih printer tanpa ke halaman setting.
        // =====================================================================================
        if (showBluetoothDialog) {
            AlertDialog(
                onDismissRequest = { showBluetoothDialog = false },
                title = { Text("Bluetooth belum aktif") },
                text = {
                    Text(
                        "Bluetooth diperlukan untuk menghubungkan printer thermal. " +
                            "Aktifkan Bluetooth agar struk bisa dicetak."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showBluetoothDialog = false
                        val enableBluetooth = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                        try {
                            btEnableLauncher.launch(enableBluetooth)
                        } catch (e: SecurityException) {
                            btPermissionLauncher.launch(btPermissions)
                        }
                    }) {
                        Text("AKTIFKAN BLUETOOTH")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showBluetoothDialog = false }) {
                        Text("BATAL")
                    }
                }
            )
        }

        if (showPrinterPicker) {
            var availableDevices by remember(showPrinterPicker) {
                mutableStateOf(BluetoothPrinterManager.pairedDevices(context))
            }
            // Printer terakhir dipilih: sambung otomatis, langsung cetak — tanpa ketuk apa pun.
            LaunchedEffect(showPrinterPicker) {
                if (showPrinterPicker && BluetoothPrinterManager.savedPrinterAddress(context) != null) {
                    isConnectingPrinter = true
                    val connected = BluetoothPrinterManager.ensureConnected(context).isSuccess
                    isConnectingPrinter = false
                    if (connected) {
                        showPrinterPicker = false
                        startPrint()
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { showPrinterPicker = false },
                title = { Text("Pilih printer") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        if (isConnectingPrinter) {
                            Text("Menyambungkan ke printer terakhir...")
                        } else if (availableDevices.isEmpty()) {
                            Text(
                                "Belum ada printer Bluetooth yang dipasangkan. " +
                                    "Pasangkan printer lewat Pengaturan Bluetooth Android, " +
                                    "lalu buka kembali dialog ini."
                            )
                        } else {
                            availableDevices.forEach { device ->
                                val alreadyConnected = BluetoothPrinterManager.connectedName() == device.name
                                OutlinedButton(
                                    onClick = {
                                        if (!isConnectingPrinter) {
                                            isConnectingPrinter = true
                                            scope.launch {
                                                val result = BluetoothPrinterManager.connect(context, device)
                                                isConnectingPrinter = false
                                                result.fold(
                                                    {
                                                        showPrinterPicker = false
                                                        startPrint()
                                                    },
                                                    {
                                                        Toast.makeText(
                                                            context,
                                                            "Gagal menghubungkan ${device.name ?: device.address}.",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                )
                                            }
                                        }
                                    },
                                    enabled = !isConnectingPrinter,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = if (alreadyConnected) Icons.Default.CheckCircle else Icons.Default.Bluetooth,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("${device.name ?: "Bluetooth Printer"} — ${device.address}")
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val refreshed = BluetoothPrinterManager.pairedDevices(context)
                        if (refreshed.isEmpty()) {
                            // Buka pengaturan Bluetooth sistem supaya biller bisa memasangkan printer.
                            runCatching {
                                context.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
                            }
                        } else {
                            availableDevices = refreshed
                        }
                    }) {
                        Text(if (availableDevices.isEmpty()) "BUKA PENGATURAN" else "MUAT ULANG")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showPrinterPicker = false }) {
                        Text("BATAL")
                    }
                }
            )
        }
    }
}

/**
 * Kalimat share teks pada CETAK INVOICE — SATU template dengan Detail Penugasan
 * STATUS OPERASIONAL (lihat [InvoiceShareText]):
 * "Halo Bpk/Ibu <nama>, kami menginformasikan tagihan listrik PLN IDPEL <idpel>
 *  periode <periode> sebesar <nominal>."
 *
 * Teks ini dikirim lewat ACTION_SEND, jadi aplikasi tujuan (WhatsApp) membuka kolom
 * ketik yang masih bisa diedit; tidak ada pengiriman otomatis.
 */
private fun buildInvoiceShareText(
    payment: PaymentEntity,
    category: String,
    totalTagihan: Long
): String {
    val period = InvoiceRenderer.displayPeriodForReceipt(payment.billPeriod, category, payment.periodMonths)
    return InvoiceShareText.billingNotice(
        customerName = payment.customerName,
        idpel = payment.customerId,
        periodLabel = period,
        totalTagihan = totalTagihan
    )
}

@Composable
fun InvoiceDetailRow(
    label: String,
    value: String,
    isTotal: Boolean = false,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    /** Stand Meter memakai font monospaced agar digit meter mudah dibaca (spec §6). */
    monospace: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = if (isTotal) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (isTotal) FontWeight.Bold else FontWeight.Normal,
                fontSize = 14.sp
            )
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = valueColor,
                fontFamily = if (monospace) androidx.compose.ui.text.font.FontFamily.Monospace else null,
                fontWeight = FontWeight.Bold,
                // Ukuran TOTAL BAYAR disamakan dengan baris lain (14sp) agar seragam
                // di halaman CETAK INVOICE — hanya bobot teks yang membedakannya.
                fontSize = 14.sp
            )
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaymentEditableRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            value = value,
            onValueChange = { newValue ->
                val filtered = newValue.filter { it.isDigit() || it == '.' || it == ',' }
                onValueChange(filtered)
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = LocalTextStyle.current.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                textAlign = TextAlign.End
            ),
            modifier = Modifier.weight(1.5f).height(52.dp),
            singleLine = true,
            prefix = { Text("Rp ", fontSize = 14.sp, fontWeight = FontWeight.Bold) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
            ),
            shape = RoundedCornerShape(8.dp)
        )
    }
}
