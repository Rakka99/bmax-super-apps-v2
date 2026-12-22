package com.example.ui.screens.customer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.example.data.repository.BmaxRepository
import com.example.util.UlpIdentity
import com.example.util.BillingPeriod
import com.example.ui.components.ElectricGlassCard
import com.example.ui.screens.printer.BluetoothPrinterManager
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CustomerDetailScreen(
    customerId: String,
    repository: BmaxRepository,
    onBackClick: () -> Unit,
    onInvoiceClick: (String) -> Unit,
    onPayClick: (String) -> Unit = {},
    onStartVisitClick: (String) -> Unit,
    onPdilClick: (String) -> Unit,
    onMappingClick: (String) -> Unit
) {
    val cachedCustomer by repository.getCustomerById(customerId).collectAsState(initial = null)
    val selectedView by repository.selectedCustomerView.collectAsState()
    val customer = selectedView?.takeIf { it.id == customerId } ?: cachedCustomer
    val currentUser by repository.currentUser.collectAsState()
    val activePeriod by repository.activeBillingPeriod.collectAsState(initial = "")
    // Snapshot daftar periode sebelumnya hanya dipakai selama layar detail ini terbuka.
    DisposableEffect(customerId) {
        onDispose { repository.clearSelectedCustomerView() }
    }
    val officerUlpName by repository.officerUlpName.collectAsState()
    val receiptUlpName = remember(currentUser.id, officerUlpName) {
        UlpIdentity.displayName(currentUser.id, officerUlpName)
    }
    // Perbandingan tagihan bulan lalu vs bulan berjalan untuk pelanggan ini.
    val comparisonMap by repository.customerComparisons.collectAsState()
    val customerComparison = comparisonMap[customerId]
        ?: customer?.serverId?.let { comparisonMap[it] }
    LaunchedEffect(customerId, customer) {
        val current = customer ?: return@LaunchedEffect
        if (customerComparison == null) repository.loadCustomerComparison(current)
    }

    // Stand Meter (info meter PituCode): hanya diresolusi bila cache belum punya nilainya.
    // Prioritas: billings.stand_meter → audit VALID IDPEL+periode sama (server) → Belum tersedia.
    // Hasil resolusi ditulis ke cache supaya preview & cetak memakai angka yang sama.
    LaunchedEffect(customer?.id, customer?.standMeter) {
        val current = customer ?: return@LaunchedEffect
        if (!com.example.util.StandMeterDisplay.isAvailable(current.standMeter)) {
            repository.resolveStandMeterForCustomer(current)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                bmaxPageBackgroundBrush()
            )
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp)
            .testTag("customer_detail_screen")
    ) {
        // Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBackClick,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Detail Pelanggan",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 20.sp
                    )
                )
            }

            // Tombol Salin Semua — seluruh info pelanggan tersalin ke clipboard sekaligus.
            val clipboard = LocalClipboardManager.current
            val copyContext = LocalContext.current
            IconButton(
                onClick = {
                    val c = customer
                    if (c != null) {
                        val full = buildString {
                            append("IDPEL: ${c.id}")
                            append("\nNAMA: ${c.name}")
                            append("\nALAMAT: ${c.address.ifEmpty { "-" }}")
                            append("\nNO METER: ${c.meterNumber.ifEmpty { "-" }}")
                            append("\nGARDU: ${c.gardu?.takeIf { it.isNotBlank() } ?: "-"}")
                            append("\nTIANG: ${c.tiang?.takeIf { it.isNotBlank() } ?: "-"}")
                            append("\nTARIF/DAYA: ${c.tariff.ifEmpty { "-" }} / ${c.power.ifEmpty { "-" }}")
                            append("\nRBM: ${c.rbm?.takeIf { it.isNotBlank() } ?: "-"}")
                            append("\nWILKER/BILLER: ${c.billerName.ifEmpty { "-" }}")
                            append("\nPERIODE: ${c.billPeriod.ifEmpty { "-" }}")
                            append("\nSTATUS: ${c.statusLabel}")
                        }
                        clipboard.setText(AnnotatedString(full))
                        Toast.makeText(copyContext, "Semua info pelanggan disalin", Toast.LENGTH_SHORT).show()
                    }
                },
                enabled = customer != null
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "Salin Semua Info Pelanggan",
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        val c = customer
        if (c == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header ID & Type Card
                ElectricGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    brush = bmaxGlassCardBrush(),
                    cornerRadius = 18.dp
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "ID Pelanggan",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp
                                )
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = c.id,
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 20.sp,
                                    letterSpacing = 0.5.sp
                                )
                            )
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.primary)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = c.type,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                            )
                        }
                    }
                }

                // Customer Data Table Card
                ElectricGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    brush = bmaxGlassCardBrush(),
                    cornerRadius = 18.dp
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        DetailRow(label = "Nama Pelanggan", value = c.name, isBold = true)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(label = "Alamat", value = c.address)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(label = "Nomor Meter", value = c.meterNumber)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(label = "Gardu", value = c.gardu?.takeIf { it.isNotBlank() } ?: "-")
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(label = "Tiang", value = c.tiang?.takeIf { it.isNotBlank() } ?: "-")
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(label = "RBM", value = c.rbm?.takeIf { it.isNotBlank() } ?: "-")
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(label = "Wilker / Biller", value = c.billerName.ifEmpty { "-" })
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        // Periode dari backend/provider; IRISAN tampil utuh (202610 -> SEP26/OKT26).
                        DetailRow(
                            label = "Periode Tagihan",
                            value = if (!c.hasBilling) "-" else com.example.ui.screens.payment.InvoiceRenderer
                                .displayPeriodForReceipt(c.billPeriod, c.category, c.periodMonths)
                                .ifEmpty { "-" }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(label = "Tarif / Daya", value = "${c.tariff} / ${c.power}")
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(label = "Golongan", value = c.customerGroup)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(
                            label = "Status Pembayaran",
                            value = if (c.hasBilling) {
                                "${c.statusLabel} · ${formatBillPeriod(c.billPeriod)}"
                            } else {
                                c.statusLabel
                            },
                            valueColor = when {
                                !c.hasBilling -> MaterialTheme.colorScheme.onSurfaceVariant
                                c.isPaid -> MaterialTheme.colorScheme.secondary
                                else -> MaterialTheme.colorScheme.error
                            },
                            isBold = true
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(
                            label = "Kategori Billing",
                            value = c.categoryLabel,
                            valueColor = if (!c.hasBilling) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                when {
                                    c.category.equals("Irisan", ignoreCase = true) -> bmaxCategoryColor("Irisan")
                                    c.category.equals("Korektif", ignoreCase = true) -> bmaxCategoryColor("Korektif")
                                    else -> bmaxCategoryColor("Preventif")
                                }
                            },
                            isBold = true
                        )
                        // STAND METER (spec Stand Meter §6): informasi meter, bukan komponen
                        // finansial — ditampilkan tepat sebelum RINCIAN TAGIHAN.
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(
                            label = "Stand Meter",
                            value = com.example.util.StandMeterDisplay.value(c.standMeter),
                            monospace = true
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        // RINCIAN TAGIHAN (spec §5): RPTAG PLN + ADMIN BANK + DENDA = TOTAL BAYAR.
                        DetailRow(
                            label = "RP TAG PLN",
                            value = com.example.util.TagihanCalculator.formatRupiahTagihan(c.billAmount)
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(
                            label = "ADMIN BANK",
                            value = com.example.util.TagihanCalculator.formatRupiahTagihan(c.adminBankAmount)
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(
                            label = "DENDA",
                            value = com.example.util.TagihanCalculator.formatRupiahTagihan(c.penaltyAmount)
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        DetailRow(
                            label = "TOTAL BAYAR",
                            // Total customer-facing = kalkulator terpusat (RPTAG + ADMIN BANK + DENDA).
                            value = com.example.util.TagihanCalculator.formatRupiahTagihan(c.totalTagihan),
                            valueColor = MaterialTheme.colorScheme.onSurface,
                            isBold = true
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                        // Jatuh tempo ditormalkan ke dd-MM-yyyy (konsisten dengan struk).
                        DetailRow(
                            label = "Jatuh Tempo",
                            value = com.example.ui.screens.customer.BillNoticeRenderer.formatDueDate(c.dueDate)
                        )
                    }
                }

                // PERBANDINGAN TAGIHAN BULAN LALU vs BULAN BERJALAN (RPC phase_111).
                // Ditampilkan di halaman detail agar status/nominal dua periode terlihat
                // tanpa berpindah layar. Null = data belum dimuat / belum tersedia.
                CustomerComparisonCard(
                    comparison = customerComparison,
                    activePeriod = activePeriod,
                    previousPeriod = BillingPeriod.previous(activePeriod)
                )

                // INFORMASI TAGIHAN LISTRIK (pengganti kartu "Data Tagihan Sensitif"):
                // PRATUL untuk kategori PREVENTIF, TUL untuk KOREKTIF dan IRISAN.
                // Template mengikuti halaman CETAK INVOICE; bisa dicetak (ESC/POS)
                // serta dibagikan sebagai TEKS dan GAMBAR PNG.
                val context = LocalContext.current
                val scope = rememberCoroutineScope()

                // --- EDIT DOKUMEN (pola halaman CETAK INVOICE) ---
                // ADMIN BANK dan TAMBAH DENDA hanya mengubah DOKUMEN pemberitahuan,
                // TIDAK menulis ke billings (data tagihan tetap tak tersentuh).
                var noticeAdminInput by remember(c.id, c.billPeriod) {
                    mutableStateOf(c.adminBankAmount.toString())
                }
                var noticeAdminEdited by remember(c.id, c.billPeriod) { mutableStateOf(false) }
                var noticeDendaInput by remember(c.id, c.billPeriod) { mutableStateOf("") }
                var noticeDendaEdited by remember(c.id, c.billPeriod) { mutableStateOf(false) }
                LaunchedEffect(c.id, c.billPeriod, c.adminBankAmount) {
                    if (!noticeAdminEdited) noticeAdminInput = c.adminBankAmount.toString()
                }

                val baseNotice = remember(
                    c.id, c.billPeriod, c.category, c.totalTagihan,
                    c.penaltyAmount, c.penaltyKnown, c.adminBankAmount
                ) {
                    BillNoticeRenderer.fromCustomer(c)
                }
                // ADMIN BANK dokumen = nilai input (default = ADMIN BANK billing).
                val noticeAdminDoc = (
                    com.example.util.CurrencyParser.parseToLong(noticeAdminInput)
                        ?: c.adminBankAmount
                    ).coerceAtLeast(0L)
                // DENDA dokumen = denda billing (bila tersedia) + tambahan input biller.
                val noticeDendaDoc = (if (c.penaltyKnown) c.penaltyAmount else 0L) +
                    (if (noticeDendaEdited) {
                        (com.example.util.CurrencyParser.parseToLong(noticeDendaInput) ?: 0L).coerceAtLeast(0L)
                    } else 0L)
                val notice = BillNoticeRenderer.withDocumentOverloads(baseNotice, noticeAdminDoc, noticeDendaDoc)

                var noticeBitmap by remember(notice.adminBank, notice.denda, notice.refNumber, receiptUlpName) {
                    mutableStateOf<android.graphics.Bitmap?>(null)
                }
                LaunchedEffect(notice.adminBank, notice.denda, notice.refNumber, receiptUlpName) {
                    noticeBitmap = withContext(Dispatchers.Default) {
                        BillNoticeRenderer.generateNoticeBitmap(
                            context, notice, 384, ulpName = receiptUlpName
                        )
                    }
                }
                var isPrinting by remember { mutableStateOf(false) }
                var isSharing by remember { mutableStateOf(false) }
                var showBluetoothDialog by remember { mutableStateOf(false) }
                var showPrinterPicker by remember { mutableStateOf(false) }
                var isConnectingPrinter by remember { mutableStateOf(false) }

                // --- Bagikan TEKS (versi rapi untuk font proporsional WhatsApp) ---
                val shareNoticeText: () -> Unit = {
                    val text = BillNoticeRenderer.buildShareText(notice)
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    try {
                        context.startActivity(Intent.createChooser(share, "Bagikan ${notice.type.code}"))
                    } catch (e: ActivityNotFoundException) {
                        Toast.makeText(context, "Tidak ada aplikasi untuk berbagi teks.", Toast.LENGTH_SHORT).show()
                    }
                }

                // --- Bagikan GAMBAR (PNG via FileProvider, pola struk invoice) ---
                val shareNoticeImage: () -> Unit = {
                    val bmp = noticeBitmap
                    if (bmp == null) {
                        Toast.makeText(context, "Menyiapkan gambar...", Toast.LENGTH_SHORT).show()
                    } else if (!isSharing) {
                        isSharing = true
                        scope.launch {
                            try {
                                val file = withContext(Dispatchers.IO) {
                                    BillNoticeRenderer.saveNoticeToImageFile(context, bmp, notice)
                                }
                                if (file != null && file.exists() && file.length() > 0) {
                                    com.example.ui.screens.payment.InvoiceRenderer.shareFile(context, file, "image/png")
                                } else {
                                    Toast.makeText(context, "Gagal menyiapkan gambar ${notice.type.code}.", Toast.LENGTH_SHORT).show()
                                }
                            } finally {
                                isSharing = false
                            }
                        }
                    }
                }

                // --- CETAK ESC/POS (teks, pola halaman Cetak Invoice) ---
                val startPrint: () -> Unit = {
                    if (!isPrinting) {
                        isPrinting = true
                        scope.launch {
                            try {
                                val paperWidth = BluetoothPrinterManager.getPaperWidth(context)
                                val columns = if (paperWidth == 80) 48 else 32
                                Toast.makeText(context, "Mencetak...", Toast.LENGTH_SHORT).show()
                                val result = withContext(Dispatchers.IO) {
                                    val headerText = BillNoticeRenderer.buildPrintHeaderText(
                                        columns, notice, receiptUlpName
                                    )
                                    val bodyText = BillNoticeRenderer.buildNoticeText(notice, columns)
                                    BluetoothPrinterManager.printText(context, headerText + bodyText)
                                }
                                result.fold(
                                    { Toast.makeText(context, "Cetak berhasil", Toast.LENGTH_SHORT).show() },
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

                val btPermissions = remember {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
                    } else emptyArray()
                }
                var btPermissionGranted by remember {
                    mutableStateOf(
                        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S ||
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
                    if (result.resultCode == android.app.Activity.RESULT_OK) {
                        showPrinterPicker = true
                    } else {
                        Toast.makeText(context, "Bluetooth tidak diaktifkan — cetak dibatalkan.", Toast.LENGTH_SHORT).show()
                    }
                }
                val openPrintSetup: () -> Unit = {
                    when {
                        !btPermissionGranted -> btPermissionLauncher.launch(btPermissions)
                        !BluetoothPrinterManager.isBluetoothEnabled(context) -> showBluetoothDialog = true
                        BluetoothPrinterManager.isConnected() -> startPrint()
                        else -> showPrinterPicker = true
                    }
                }

                ElectricGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.outline,
                    brush = bmaxGlassCardBrush(),
                    cornerRadius = 18.dp
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Description,
                                        contentDescription = "Informasi Tagihan Listrik",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Informasi Tagihan Listrik",
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontSize = 14.sp
                                        )
                                    )
                                    Text(
                                        text = notice.type.subtitle,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 11.sp
                                        )
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.primary)
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = notice.type.code,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp
                                    )
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)

                        // Pratinjau template (monospace, seperti struk di Cetak Invoice)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f))
                                .heightIn(max = 320.dp)
                        ) {
                            Text(
                                text = BillNoticeRenderer.buildNoticeText(notice, 38),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 10.sp
                                ),
                                modifier = Modifier
                                    .padding(12.dp)
                                    .verticalScroll(rememberScrollState())
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)

                        // EDIT DOKUMEN (pola Cetak Invoice): biller bisa menaikkan ADMIN BANK
                        // atau menambah DENDA untuk kebutuhan pemberitahuan; data tagihan
                        // tetap dari billings, tidak ada perubahan database.
                        Text(
                            text = "Edit Dokumen (dokumen saja — tidak mengubah data tagihan)",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            ),
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                        )
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            NoticeInputRow(
                                label = "ADMIN BANK",
                                value = noticeAdminInput,
                                onValueChange = {
                                    noticeAdminEdited = true
                                    noticeAdminInput = it
                                }
                            )
                            NoticeInputRow(
                                label = "TAMBAH DENDA",
                                value = noticeDendaInput,
                                onValueChange = {
                                    noticeDendaEdited = true
                                    noticeDendaInput = it
                                }
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ActionButtonTile(
                                icon = Icons.Default.Print,
                                label = "Cetak",
                                modifier = Modifier.weight(1f),
                                onClick = { openPrintSetup() }
                            )
                            ActionButtonTile(
                                icon = Icons.Default.Share,
                                label = "Teks",
                                modifier = Modifier.weight(1f),
                                onClick = { shareNoticeText() }
                            )
                            ActionButtonTile(
                                icon = Icons.Default.Image,
                                label = "Gambar",
                                modifier = Modifier.weight(1f),
                                onClick = { shareNoticeImage() }
                            )
                        }
                    }
                }

                // Dialog aktifkan Bluetooth (polz Cetak Invoice).
                if (showBluetoothDialog) {
                    AlertDialog(
                        onDismissRequest = { showBluetoothDialog = false },
                        title = { Text("Bluetooth belum aktif") },
                        text = {
                            Text(
                                "Bluetooth diperlukan untuk menghubungkan printer thermal. " +
                                    "Aktifkan Bluetooth agar ${notice.type.code} bisa dicetak."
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

                // Pemilih printer: sambung otomatis printer terakhir lalu cetak.
                if (showPrinterPicker) {
                    var availableDevices by remember(showPrinterPicker) {
                        mutableStateOf(BluetoothPrinterManager.pairedDevices(context))
                    }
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

                // Tombol BAYAR membuka modul PPOB dengan IDPEL terisi otomatis.
                // BUKA INVOICE tetap tersedia sebagai aksi sekunder (mode monitoring).
                val historicalBillView = c.hasBilling &&
                    c.billPeriod.split(',').lastOrNull()?.trim()
                        ?.takeIf { it.matches(Regex("\\d{6}")) }
                        ?.let { activePeriod.isNotBlank() && it != activePeriod } == true
                if (!c.isPaid && c.hasBilling) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { onPayClick(c.id) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("pay_now_button"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Payment,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "BAYAR",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    letterSpacing = 0.5.sp
                                )
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                if (historicalBillView) {
                                    Toast.makeText(
                                        context,
                                        "Tagihan ini berasal dari periode lalu. Pilih periode berjalan untuk membuat invoice.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    onInvoiceClick(c.id)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("invoice_now_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ReceiptLong,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "BUKA INVOICE",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }

                // Secondary Row Actions (Field Visit, PDIL, Mapping)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ActionButtonTile(
                        icon = Icons.Default.DirectionsWalk,
                        label = "Field Visit",
                        modifier = Modifier.weight(1f),
                        onClick = { onStartVisitClick(c.id) }
                    )
                    ActionButtonTile(
                        icon = Icons.Default.EditNote,
                        label = "PDIL",
                        modifier = Modifier.weight(1f),
                        onClick = { onPdilClick(c.id) }
                    )
                    ActionButtonTile(
                        icon = Icons.Default.Map,
                        label = "Mapping",
                        modifier = Modifier.weight(1f),
                        onClick = { onMappingClick(c.id) }
                    )
                }
            }
        }
    }


}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    isBold: Boolean = false,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    /** Stand Meter memakai font monospaced agar digit meter mudah dibaca (spec §6). */
    monospace: Boolean = false
) {
    // Text Selection: tekan lama pada baris, lalu geser handle untuk memilih
    // bagian teks yang ingin disalin (mis. hanya nilai IDPEL).
    SelectionContainer {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp
                )
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = valueColor,
                    fontFamily = if (monospace) androidx.compose.ui.text.font.FontFamily.Monospace else null,
                    fontWeight = if (isBold) FontWeight.Bold else FontWeight.Normal,
                    fontSize = 14.sp
                )
            )
        }
    }
}

@Composable
private fun ActionButtonTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f), RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp
                )
            )
        }
    }
}

/**
 * Baris input angka untuk edit dokumen PRATUL/TUL (pola PaymentEditableRow di
 * halaman CETAK INVOICE): hanya digit dan pemisah ribuan, default "Rp" prefix.
 */
@Composable
private fun NoticeInputRow(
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
            fontSize = 13.sp,
            modifier = Modifier.weight(1f)
        )
        androidx.compose.material3.OutlinedTextField(
            value = value,
            onValueChange = { newValue -> onValueChange(newValue.filter { it.isDigit() || it == '.' || it == ',' }) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = LocalTextStyle.current.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                textAlign = TextAlign.End
            ),
            modifier = Modifier.weight(1.4f).height(52.dp),
            singleLine = true,
            prefix = { Text("Rp ", fontSize = 13.sp, fontWeight = FontWeight.Bold) },
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
            )
        )
    }
}

/**
 * Kartu perbandingan tagihan bulan lalu vs bulan berjalan pada detail pelanggan.
 * Sumber: RPC `app_billing_period_comparison` (RPTAG = billings.amount). Nominal NULL
 * ditampilkan sebagai "Belum tersedia" — tidak pernah dianggap nol.
 */
@Composable
private fun CustomerComparisonCard(
    comparison: BmaxRepository.BillingComparisonItem?,
    activePeriod: String,
    previousPeriod: String?
) {
    val currentLabel = BillingPeriod.shortLabel(activePeriod).ifBlank { "Bulan Ini" }
    val previousLabel = previousPeriod?.let { BillingPeriod.shortLabel(it) }.orEmpty()
        .ifBlank { "Bulan Lalu" }
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("customer_comparison_card"),
        borderColor = MaterialTheme.colorScheme.outline,
        brush = bmaxGlassCardBrush(),
        cornerRadius = 18.dp
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "PERBANDINGAN TAGIHAN",
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    letterSpacing = 0.8.sp
                )
            )
            if (comparison == null) {
                Text(
                    text = "Perbandingan bulan lalu vs bulan ini belum tersedia.",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                )
                return@Column
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ComparisonAmountColumn(
                    label = previousLabel,
                    amount = comparison.previousAmount,
                    status = comparison.previousStatus,
                    modifier = Modifier.weight(1f)
                )
                ComparisonAmountColumn(
                    label = currentLabel,
                    amount = comparison.currentAmount,
                    status = comparison.currentStatus,
                    modifier = Modifier.weight(1f)
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
            val delta = comparison.deltaAmount
            val pct = comparison.deltaPercent
            val deltaColor = when {
                delta == null -> MaterialTheme.colorScheme.onSurfaceVariant
                delta > 0 -> bmaxTokens().warning
                delta < 0 -> bmaxTokens().success
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Selisih",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                )
                Text(
                    text = when {
                        delta == null -> "Belum tersedia"
                        delta == 0L -> "Tidak berubah"
                        else -> {
                            val sign = if (delta > 0) "+" else "-"
                            val pctText = pct?.let {
                                " (${String.format(java.util.Locale("id", "ID"), "%+.2f", it)}%)"
                            }.orEmpty()
                            "$sign${com.example.util.TagihanCalculator.formatRupiahTagihan(kotlin.math.abs(delta))}$pctText"
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = deltaColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    ),
                    modifier = Modifier.testTag("customer_comparison_delta")
                )
            }
            Text(
                text = when (comparison.changeType) {
                    "NEW" -> "Pelanggan baru muncul di periode berjalan."
                    "MISSING" -> "Tidak ada tagihan pada periode berjalan."
                    "UNAVAILABLE" -> "Nominal salah satu periode belum tersedia; selisih tidak dihitung."
                    else -> "RPTAG bulan lalu vs bulan berjalan."
                },
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
            )
        }
    }
}

@Composable
private fun ComparisonAmountColumn(
    label: String,
    amount: Long?,
    status: String?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp
            )
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = amount?.let { com.example.util.TagihanCalculator.formatRupiahTagihan(it) }
                ?: "Belum tersedia",
            style = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        )
        Text(
            text = when (status?.trim()?.uppercase()) {
                "PAID" -> "LUNAS"
                "UNPAID" -> "BELUM LUNAS"
                else -> "-"
            },
            style = MaterialTheme.typography.labelSmall.copy(
                color = when (status?.trim()?.uppercase()) {
                    "PAID" -> bmaxTokens().success
                    "UNPAID" -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                fontWeight = FontWeight.SemiBold,
                fontSize = 9.sp
            )
        )
    }
}

