package com.example.ui.screens.payment

import com.example.util.CurrencyParser
import com.example.data.repository.normalizePaymentMethod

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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import com.example.data.repository.BmaxRepository
import com.example.ui.components.ElectricGlassCard
import com.example.ui.theme.*
import kotlinx.coroutines.launch

/**
 * MONITORING MODE invoice entry screen.
 *
 * BMAX is an operational monitoring app, not a PPOB app: this screen prepares the
 * invoice document (Tagihan PLN / Denda / Admin) for printing and sharing. It never
 * calls create_billing_payment() and never creates a payment transaction — the
 * invoice is stored locally via BmaxRepository.createInvoiceFromCustomer().
 */
@Composable
fun InvoiceEntryScreen(
    customerId: String,
    repository: BmaxRepository,
    onBackClick: () -> Unit,
    onInvoiceReady: (String) -> Unit
) {
    // Monitoring mode: prepares an invoice document locally (no payment RPC).
    val context = LocalContext.current
    val customer by repository.getCustomerById(customerId).collectAsState(initial = null)
    val coroutineScope = rememberCoroutineScope()
    var selectedMethod by remember { mutableStateOf("Tunai") }
    var isProcessing by remember { mutableStateOf(false) }

    var editedBillText by remember { mutableStateOf("") }
    var editedPenaltyText by remember { mutableStateOf("") }
    var editedAdminText by remember { mutableStateOf("") }

    val c = customer
    LaunchedEffect(c) {
        if (c != null && editedBillText.isEmpty()) {
            editedBillText = c.billAmount.toString()
            editedPenaltyText = c.penaltyAmount.toString()
            // ADMIN BANK = komponen resmi total (IRISAN: RPTAG + ADMIN + DENDA).
            editedAdminText = (c.adminBankAmount).toString()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bmaxPageBackgroundBrush())
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp)
            .testTag("invoice_entry_screen")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackClick, modifier = Modifier.size(40.dp)) {
                Icon(
                    Icons.Default.ArrowBack,
                    contentDescription = "Kembali",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "DETAIL TAGIHAN",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 20.sp
                    )
                )
                Text(
                    text = "Siap untuk cetak dan bagikan invoice",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.sp
                    )
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    text = "RBM",
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        val c = customer
        if (c == null) {
            Box(
                Modifier.fillMaxWidth().height(300.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
            return@Column
        }

        val editedBill = CurrencyParser.parseToLong(editedBillText) ?: 0L
        val editedPenalty = CurrencyParser.parseToLong(editedPenaltyText) ?: 0L
        val editedAdmin = CurrencyParser.parseToLong(editedAdminText) ?: 0L
        // Total DOKUMEN (pratinjau/struk): RPTAG + denda + admin input biller.
        // Baris `billings` di database tidak dihitung ulang dan tidak diubah.
        val totalTagihan = editedBill + editedPenalty + editedAdmin
        val totalFormatted = CurrencyParser.formatRupiah(totalTagihan)
        // Nomor invoice pakai periode BERJALAN (konsisten semua layar; IRISAN tetap tampil utuh di baris Periode).
        val invoiceNumber = "INV/PLN/${c.billPeriod.split(',').last().trim().replace(" ", "").replace("/", "")}/${c.id.takeLast(6)}"
        val rbmCode = c.rbm?.trim()?.takeUnless { it.isEmpty() } ?: "RBM -"

        Spacer(Modifier.height(6.dp))

        ElectricGlassCard(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
            brush = bmaxGlassCardBrush(),
            cornerRadius = 18.dp
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "BUKTI / NO. INVOICE",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp,
                            letterSpacing = 0.5.sp
                        )
                        Text(
                            invoiceNumber,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .55f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            rbmCode,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(52.dp).clip(CircleShape).background(
                            Brush.radialGradient(
                                listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.primary.copy(alpha = .65f))
                            )
                        ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Person, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(27.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("ID Pelanggan: ${c.id}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        Text("Tarif / Daya: ${c.tariff} / ${c.power}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        Text(
            "PREVIEW DETAIL INVOICE",
            modifier = Modifier.padding(horizontal = 18.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            fontSize = 12.sp
        )
        Spacer(Modifier.height(8.dp))

        ElectricGlassCard(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
            brush = bmaxGlassCardBrush(),
            cornerRadius = 18.dp
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PaymentDetailRow("ID Pelanggan", c.id)
                PaymentDetailRow("Nama", c.name)
                PaymentDetailRow("Tarif / Daya", "${c.tariff} / ${c.power}")
                PaymentDetailRow("Bulan / Tahun", c.billPeriod.ifEmpty { "-" })

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                // RINCIAN (spec §5): RP TAG PLN + ADMIN BANK + DENDA = TOTAL BAYAR.
                PaymentEditableRow("RP TAG PLN", editedBillText) { editedBillText = it }
                PaymentEditableRow("DENDA", editedPenaltyText) { editedPenaltyText = it }
                PaymentEditableRow("ADMIN BANK", editedAdminText) { editedAdminText = it }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                PaymentDetailRow("TOTAL BAYAR", totalFormatted, isTotal = true)
                PaymentDetailRow("STATUS TAGIHAN", if (c.isPaid) "LUNAS" else "BELUM DIBAYAR")

                TextButton(
                    onClick = {
                        editedBillText = c.billAmount.toString()
                        editedPenaltyText = c.penaltyAmount.toString()
                        // ADMIN BANK = komponen resmi total (IRISAN: RPTAG + ADMIN + DENDA).
                        editedAdminText = (c.adminBankAmount).toString()
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Gunakan Nilai Database", fontSize = 12.sp)
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        Text(
            "METODE PENCATATAN",
            modifier = Modifier.padding(horizontal = 18.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            fontSize = 12.sp
        )
        Spacer(Modifier.height(8.dp))

        ElectricGlassCard(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
            brush = bmaxGlassCardBrush(),
            cornerRadius = 18.dp
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                PaymentRadioOption("Titik Bayar (Tunai)", selectedMethod == "Tunai") { selectedMethod = "Tunai" }
            }
        }

        Spacer(Modifier.height(20.dp))

        Button(
            onClick = {
                if (isProcessing) return@Button
                // Defense-in-depth: an unrecognized label never proceeds. No RPC exists
                // in this flow, but the guard keeps the recorded method consistent.
                if (normalizePaymentMethod(selectedMethod) == null) {
                    Toast.makeText(context, "Metode pencatatan belum didukung.", Toast.LENGTH_SHORT).show()
                    return@Button
                }
                isProcessing = true
                coroutineScope.launch {
                    try {
                        val payment = repository.createInvoiceFromCustomer(
                            customer = c,
                            billAmount = editedBill,
                            penaltyAmount = editedPenalty,
                            adminAmount = editedAdmin
                        )
                        isProcessing = false
                        onInvoiceReady(payment.transactionId)
                    } catch (e: Exception) {
                        isProcessing = false
                        Toast.makeText(context, e.message ?: "Gagal menyiapkan invoice", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(54.dp).testTag("submit_invoice_button"),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            enabled = !isProcessing
        ) {
            if (isProcessing) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
            } else {
                Text("PROSES → CETAK INVOICE", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            "Invoice akan dibuat untuk dicetak atau dibagikan. Tanpa proses pembayaran.",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun PaymentDetailRow(label: String, value: String, isTotal: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            color = if (isTotal) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (isTotal) FontWeight.Bold else FontWeight.Normal,
            fontSize = 13.sp
        )
        Text(
            value,
            modifier = Modifier.padding(start = 12.dp),
            color = if (isTotal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            fontSize = if (isTotal) 15.sp else 13.sp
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
            fontSize = 13.sp,
            modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            value = value,
            onValueChange = { newValue ->
                // Accept digits, dots, commas, Rp prefix, and spaces for pasted formatted values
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

@Composable
private fun PaymentRadioOption(title: String, isSelected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(22.dp).clip(CircleShape)
                .background(if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent)
                .border(2.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (isSelected) Box(Modifier.size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onPrimary))
        }
        Spacer(Modifier.width(14.dp))
        Text(title, color = MaterialTheme.colorScheme.onSurface, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal, fontSize = 14.sp)
    }
}
