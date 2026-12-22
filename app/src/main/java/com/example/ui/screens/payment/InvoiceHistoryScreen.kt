package com.example.ui.screens.payment

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.entity.PaymentEntity
import com.example.data.repository.BmaxRepository
import com.example.ui.components.ElectricGlassCard
import com.example.ui.theme.bmaxPageBackgroundBrush
import com.example.ui.theme.bmaxTokens
import java.text.NumberFormat
import java.util.Locale

@Composable
fun InvoiceHistoryScreen(
    repository: BmaxRepository,
    onBackClick: () -> Unit,
    onInvoiceClick: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scopedCustomers by repository.scopedCustomers.collectAsState(initial = emptyList())
    val allPaymentsDb by repository.allPayments.collectAsState(initial = emptyList())
    val currentUser by repository.currentUser.collectAsState(initial = null)
    val billerName = currentUser?.name ?: "Biller"

    val allPayments = remember(scopedCustomers, allPaymentsDb, billerName) {
        val dbPaymentsMap = allPaymentsDb.associateBy { it.transactionId }
        scopedCustomers.map { c ->
            // Nomor invoice memakai periode BERJALAN (konsisten dengan Daftar Tagihan & Preview);
            // periode rangkap IRISAN ("202608,202609") tetap utuh pada baris Periode dokumen.
            val rawPeriod = c.billPeriod.split(',').last().trim().replace(" ", "").replace("/", "")
            val invoiceNumber = "INV/PLN/$rawPeriod/${c.id.takeLast(6)}"
            dbPaymentsMap[invoiceNumber] ?: run {
                // admin_bank hanya metadata — total canonical (phase_63): nilai backend menang.
                val adminFromDb = 0L
                val total = c.totalTagihan
                PaymentEntity(
                    transactionId = invoiceNumber,
                customerId = c.id,
                customerName = c.name,
                address = c.address,
                billPeriod = rawPeriod,
                periodMonths = c.periodMonths,
                billAmount = c.billAmount,
                penaltyAmount = c.penaltyAmount,
                adminFee = adminFromDb,
                totalAmount = total,
                paymentMethod = "Tunai",
                paymentDate = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date()),
                billerId = c.billerId,
                billerName = c.billerName.ifBlank { billerName },
                status = if (c.isPaid) "LUNAS" else "BELUM DIBAYAR",
                // Stand Meter ikut dokumen invoice/struk dari cache pelanggan (info meter).
                standMeter = c.standMeter
                )
            }
        }
    }
    var searchQuery by remember { mutableStateOf("") }
    var showRecap by remember { mutableStateOf(true) }

    // IDPEL pada riwayat bisa disalin: ketuk ikon salin atau tekan lama baris IDPEL.
    fun copyIdpel(idpel: String) {
        clipboard.setText(AnnotatedString(idpel))
        Toast.makeText(context, "IDPEL $idpel disalin", Toast.LENGTH_SHORT).show()
    }

    // History is strictly for invoices that were successfully printed (print fact only,
    // regardless of payment status — monitoring mode keeps BELUM DIBAYAR invoices visible).
    val filteredPayments = remember(allPayments, searchQuery) {
        allPayments.filter { payment ->
            InvoicePrintHistoryStore.isPrinted(context, payment.transactionId) && (
                payment.customerId.contains(searchQuery, ignoreCase = true) ||
                    payment.customerName.contains(searchQuery, ignoreCase = true) ||
                    payment.transactionId.contains(searchQuery, ignoreCase = true)
                )
        }.sortedByDescending { it.paymentDate }
    }

    // Rekap harian memakai WAKTU CETAK asli (bukan tanggal tagihan), sehingga angka per hari
    // benar-benar mencerminkan invoice yang dicetak pada hari itu.
    val recapRows = remember(filteredPayments) {
        filteredPayments.mapNotNull { payment ->
            val printedAt = InvoicePrintHistoryStore.printedAtMillis(context, payment.transactionId)
                ?: return@mapNotNull null
            RawInvoiceRecap(
                customerId = payment.customerId,
                customerName = payment.customerName,
                totalAmount = InvoiceRenderer.documentTotalWithAdminFee(payment),
                printedAtMillis = printedAt
            )
        }
    }
    val dailyRecaps = remember(recapRows) { InvoiceHistoryRecap.groupByDay(recapRows) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bmaxPageBackgroundBrush())
            .statusBarsPadding()
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackClick) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Kembali",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Riwayat Tagihan",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            )
        }

        // Search Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = "Search",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.width(8.dp))
            BasicTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                textStyle = LocalTextStyle.current.copy(color = MaterialTheme.colorScheme.onSurface),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { innerTextField ->
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Cari IDPEL, Nama, atau No Ref",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    innerTextField()
                }
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = showRecap,
                onClick = { showRecap = true },
                label = { Text("REKAP HARIAN") }
            )
            FilterChip(
                selected = !showRecap,
                onClick = { showRecap = false },
                label = { Text("DAFTAR INVOICE") }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (filteredPayments.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "BELUM ADA RIWAYAT INVOICE",
                    style = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        } else if (showRecap) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(dailyRecaps, key = { it.dayKey }) { day ->
                    InvoiceDailyRecapCard(
                        day = day,
                        onInvoiceClick = onInvoiceClick,
                        onCopyIdpel = ::copyIdpel
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(filteredPayments) { payment ->
                    InvoiceHistoryCard(
                        payment = payment,
                        onClick = { onInvoiceClick(payment.customerId) },
                        onCopyIdpel = { copyIdpel(payment.customerId) }
                    )
                }
            }
        }
    }
}

/**
 * Kartu rekap satu hari: header tanggal + total hari itu, lalu baris idpel + total rupiah
 * per invoice. Baris bisa ditekan untuk membuka invoice seperti pada daftar biasa.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InvoiceDailyRecapCard(
    day: InvoiceRecapDay,
    onInvoiceClick: (String) -> Unit,
    onCopyIdpel: (String) -> Unit
) {
    val localeID = Locale("in", "ID")
    val currency = remember { NumberFormat.getCurrencyInstance(localeID) }
    fun rupiah(amount: Long): String = currency.format(amount).replace("Rp", "Rp ")

    ElectricGlassCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 12.dp,
        borderColor = MaterialTheme.colorScheme.outlineVariant
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = day.dayLabel,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                    Text(
                        text = "${day.entries.size} invoice tercetak",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "TOTAL HARI INI",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                    Text(
                        text = rupiah(day.totalAmount),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Divider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            Spacer(modifier = Modifier.height(4.dp))

            day.entries.forEachIndexed { index, entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { onInvoiceClick(entry.customerId) },
                            onLongClick = { onCopyIdpel(entry.customerId) }
                        )
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "IDPEL ${entry.customerId}",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "Salin IDPEL ${entry.customerId}",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { onCopyIdpel(entry.customerId) }
                                    .testTag("recap_idpel_copy_${entry.customerId}")
                            )
                        }
                        if (entry.customerName.isNotBlank()) {
                            Text(
                                text = entry.customerName,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                maxLines = 1
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = rupiah(entry.totalAmount),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        Text(
                            text = entry.timeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }
                if (index != day.entries.lastIndex) {
                    Divider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun InvoiceHistoryCard(
    payment: PaymentEntity,
    onClick: () -> Unit,
    onCopyIdpel: () -> Unit = {}
) {
    val localeID = Locale("in", "ID")
    // Kartu riwayat menampilkan TOTAL DOKUMEN yang sama dengan struk yang dicetak
    // (nominal + denda + admin dokumen) — data pembayaran di database tidak diubah.
    val totalFormatted = NumberFormat.getCurrencyInstance(localeID)
        .format(InvoiceRenderer.documentTotalWithAdminFee(payment)).replace("Rp", "Rp ")

    ElectricGlassCard(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        cornerRadius = 12.dp,
        borderColor = MaterialTheme.colorScheme.outlineVariant
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = payment.paymentDate,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(bmaxTokens().success.copy(alpha = 0.2f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "LUNAS",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = bmaxTokens().success,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "IDPEL : ${payment.customerId}",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier.combinedClickable(
                        onClick = onClick,
                        onLongClick = onCopyIdpel
                    )
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "Salin IDPEL ${payment.customerId}",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { onCopyIdpel() }
                        .testTag("history_idpel_copy_${payment.customerId}")
                )
            }
            Text(
                text = payment.customerName,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface
                )
            )
            Text(
                text = payment.billPeriod.ifEmpty { "-" },
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
            Spacer(modifier = Modifier.height(12.dp))
            Divider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "TOTAL",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                    Text(
                        text = totalFormatted,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "NO REF ID",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                    Text(
                        text = payment.transactionId,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = onClick,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("LIHAT INVOICE")
            }
        }
    }
}
