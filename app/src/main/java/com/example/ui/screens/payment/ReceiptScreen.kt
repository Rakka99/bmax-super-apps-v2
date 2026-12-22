package com.example.ui.screens.payment

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.BmaxRepository
import com.example.util.StandMeterDisplay
import com.example.util.UlpIdentity
import com.example.ui.components.ElectricGlassCard
import com.example.ui.theme.*
import com.example.ui.screens.printer.BluetoothPrinterManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ReceiptScreen(
    transactionId: String,
    repository: BmaxRepository,
    onDoneClick: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    
    val payments by repository.allPayments.collectAsState(initial = emptyList())
    val storedPayment = payments.find { it.transactionId == transactionId } ?: payments.firstOrNull()

    val customers by repository.scopedCustomers.collectAsState(initial = emptyList())
    val customer = customers.find { it.id == storedPayment?.customerId }

    // Stand Meter dokumen: nilai yang tersimpan pada pembayaran dulu (dokumen dibuat dari
    // pelanggan), lalu cache pelanggan untuk baris lama yang belum menyimpannya.
    // Murni informasi meter — tidak mengubah nominal yang tercetak.
    val payment = storedPayment?.let { stored ->
        if (StandMeterDisplay.isAvailable(stored.standMeter)) stored
        else stored.copy(standMeter = customer?.standMeter)
    }

    val displayCustId = payment?.customerId ?: "-"
    val displayName = payment?.customerName ?: "-"
    val displayTariff = customer?.let { "${it.tariff} / ${it.power}" } ?: "-"
    val displayPeriod = payment?.billPeriod ?: "-"
    // Kategori menentukan tampilan periode struk: IRISAN = 2 bulan (sebelumnya + berjalan).
    val displayCategory = customer?.category.orEmpty()
    val displayBill = payment?.billAmount?.let { "Rp %,d".format(it).replace(',', '.') } ?: "Rp 0"
    val displayPenalty = "Rp %,d".format(payment?.penaltyAmount ?: 0L).replace(',', '.')
    // Total dokumen = nominal + denda + admin dokumen (sama dengan yang dicetak).
    val displayTotal = payment?.let {
        "Rp %,d".format(InvoiceRenderer.documentTotalWithAdminFee(it)).replace(',', '.')
    } ?: "Rp 0"
    val displayMethod = payment?.paymentMethod ?: "-"
    val displayTrxId = payment?.transactionId ?: "-"
    val displayDate = payment?.paymentDate ?: "-"
    
    val isSuccess = payment?.status.equals("SUCCESS", true) || payment?.status.equals("PAID", true)
    val displayStatus = if (isSuccess) "LUNAS" else payment?.status?.uppercase() ?: "PENDING"
    val displayBiller = payment?.billerName?.ifBlank { "BMAX-AGENT" } ?: "BMAX-AGENT"
    val currentUser by repository.currentUser.collectAsState(initial = null)
    val officerUlpName by repository.officerUlpName.collectAsState()
    val receiptUlpName = remember(currentUser?.id, payment?.billerId, officerUlpName) {
        UlpIdentity.displayName(
            currentUser?.id ?: payment?.billerId.orEmpty(),
            officerUlpName
        )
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
            .testTag("receipt_screen")
    ) {
        // ==========================================
        // 1. TOP BAR (Back Arrow & Bukti Pembayaran)
        // ==========================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onDoneClick,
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
                text = "CETAK INVOICE",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 20.sp
                )
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // ==========================================
        // 2. MAIN RECEIPT GLASS CARD
        // ==========================================
        ElectricGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            borderColor = MaterialTheme.colorScheme.outlineVariant,
            brush = bmaxGlassCardBrush(),
            cornerRadius = 20.dp
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(16.dp))

                // Glowing Outer Ring with Success Checkmark
                val statusColor = if (isSuccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    statusColor.copy(alpha = 0.3f),
                                    statusColor.copy(alpha = 0.1f),
                                    statusColor.copy(alpha = 0f)
                                )
                            )
                        )
                        .border(3.dp, statusColor, CircleShape)
                        .padding(4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    listOf(
                                        statusColor,
                                        statusColor.copy(alpha = 0.7f)
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isSuccess) Icons.Default.Check else Icons.Default.Close,
                            contentDescription = "Status",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = displayStatus,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.Black,
                        color = statusColor,
                        fontSize = 18.sp,
                        letterSpacing = 0.5.sp
                    )
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = displayDate,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp
                    )
                )

                Spacer(modifier = Modifier.height(24.dp))

                // Key-Value Rows
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ReceiptItemRow(label = "Biller", value = displayBiller)
                    ReceiptItemRow(label = "ID Pelanggan", value = displayCustId)
                    ReceiptItemRow(label = "Nama", value = displayName)
                    ReceiptItemRow(label = "Tarif / Daya", value = displayTariff)
                    ReceiptItemRow(label = "Bulan / Tahun", value = displayPeriod)
                    ReceiptItemRow(label = "Tagihan PLN", value = displayBill)
                    ReceiptItemRow(label = "Denda", value = displayPenalty)
                    ReceiptItemRow(label = "Admin", value = "Rp %,d".format(payment?.adminFee ?: 0L).replace(',', '.'))
                    ReceiptItemRow(label = "Total Tagihan", value = displayTotal, isBoldTotal = true)
                    ReceiptItemRow(label = "No. Ref ID", value = displayTrxId)
                }

                Spacer(modifier = Modifier.height(32.dp))

                // Action Buttons (2x2 Grid)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // CETAK THERMAL
                        Button(
                            onClick = {
                                scope.launch {
                                    val p = payment
                                    if (p == null) {
                                        Toast.makeText(context, "Data pembayaran tidak tersedia.", Toast.LENGTH_SHORT).show()
                                    } else {
                                        // Cetak TEKS ESC/POS (bukan foto) dengan struktur
                                        // struk pembayaran tagihan listrik standar.
                                        val columns = if (BluetoothPrinterManager.getPaperWidth(context) == 80) 48 else 32
                                        val receiptText = InvoiceRenderer.buildReceiptHeaderText(
                                            p.billerName, columns, receiptUlpName
                                        ) +
                                            InvoiceRenderer.buildReceiptText(p, displayTariff, customer?.meterNumber.orEmpty(), columns, category = displayCategory)
                                        val result = BluetoothPrinterManager.printText(context, receiptText)
                                        result.fold(
                                            { Toast.makeText(context, "Struk berhasil dicetak.", Toast.LENGTH_SHORT).show() },
                                            { Toast.makeText(context, "Printer belum terhubung.", Toast.LENGTH_SHORT).show() }
                                        )
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary
                            )
                        ) {
                            Text(
                                text = "CETAK THERMAL",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontSize = 12.sp
                                )
                            )
                        }

                        // BAGIKAN TEKS — kalimat SAMA PERSIS dengan Detail Penugasan STATUS OPERASIONAL.
                        // Tidak membuat PDF/gambar; hanya membuka kolom ketik aplikasi tujuan.
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val p = payment
                                    if (p == null) {
                                        Toast.makeText(context, "Data pembayaran tidak tersedia.", Toast.LENGTH_SHORT).show()
                                    } else {
                                        val periodLabel = InvoiceRenderer.displayPeriodForReceipt(
                                            p.billPeriod,
                                            displayCategory,
                                            p.periodMonths
                                        )
                                        // Total kanonik pelanggan (sumber yang sama dengan Detail
                                        // Penugasan); fallback ke total dokumen bila cache kosong.
                                        val totalTagihan = customer?.totalTagihan
                                            ?: InvoiceRenderer.documentTotalWithAdminFee(p)
                                        InvoiceRenderer.shareText(
                                            context,
                                            InvoiceShareText.billingNotice(
                                                customerName = p.customerName,
                                                idpel = p.customerId,
                                                periodLabel = periodLabel,
                                                totalTagihan = totalTagihan
                                            )
                                        )
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            border = ButtonDefaults.outlinedButtonBorder
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "BAGIKAN TEKS",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp
                                    )
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // BAGIKAN GAMBAR
                        OutlinedButton(
                            onClick = {
                                scope.launch(Dispatchers.IO) {
                                    val p = payment
                                    if (p != null) {
                                        val bmp = InvoiceRenderer.generateInvoiceBitmap(
                                            context, p, displayTariff, 800,
                                            customer?.meterNumber.orEmpty(),
                                            category = displayCategory, ulpName = receiptUlpName
                                        )
                                        val file = InvoiceRenderer.saveBitmapToImageFile(context, bmp, p)
                                        withContext(Dispatchers.Main) {
                                            if (file != null) {
                                                InvoiceRenderer.shareFile(context, file, "image/png")
                                            } else {
                                                Toast.makeText(context, "Gagal membuat gambar", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            border = ButtonDefaults.outlinedButtonBorder
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "BAGIKAN IMG",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp
                                    )
                                )
                            }
                        }
                        
                        // BAGIKAN WA
                        OutlinedButton(
                            onClick = {
                                scope.launch(Dispatchers.IO) {
                                    val p = payment
                                    if (p != null) {
                                        val bmp = InvoiceRenderer.generateInvoiceBitmap(
                                            context, p, displayTariff, 800,
                                            customer?.meterNumber.orEmpty(),
                                            category = displayCategory, ulpName = receiptUlpName
                                        )
                                        val file = InvoiceRenderer.saveBitmapToImageFile(context, bmp, p)
                                        withContext(Dispatchers.Main) {
                                            if (file != null) {
                                                InvoiceRenderer.shareFile(context, file, "image/png", "com.whatsapp")
                                            } else {
                                                Toast.makeText(context, "Gagal membuat gambar", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            border = ButtonDefaults.outlinedButtonBorder
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "BAGIKAN WA",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp
                                    )
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                // SELESAI Full Width Button
                Button(
                    onClick = onDoneClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("receipt_done_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    )
                ) {
                    Text(
                        text = "SELESAI",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 15.sp,
                            letterSpacing = 0.5.sp
                        )
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

/**
 * Receipt key-value row component
 */
@Composable
private fun ReceiptItemRow(
    label: String,
    value: String,
    isBoldTotal: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp,
                fontWeight = FontWeight.Normal
            )
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = if (isBoldTotal) 15.sp else 14.sp,
                fontWeight = if (isBoldTotal) FontWeight.Black else FontWeight.Bold
            )
        )
    }
}
