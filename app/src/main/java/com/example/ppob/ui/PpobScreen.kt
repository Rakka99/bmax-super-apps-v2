package com.example.ppob.ui

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.ppob.data.PpobRepository
import com.example.ppob.data.PpobTransactionDetailDto
import com.example.ppob.domain.PpobAdminMember
import com.example.ppob.domain.PpobBillerTopupPolicy
import com.example.ppob.domain.PpobFeePolicy
import com.example.ppob.domain.PpobInquiry
import com.example.ppob.domain.PpobMoney
import com.example.ppob.domain.PpobPayResult
import com.example.ppob.domain.PpobReceiptFormatter
import com.example.ppob.domain.PpobRole
import com.example.ppob.domain.PpobTransaction
import com.example.ppob.domain.PpobTransactionStatus
import com.example.ppob.domain.toDomain
import com.example.ui.screens.printer.BluetoothPrinterManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ref_id pembayaran dari klien; dipakai ulang saat retry agar idempoten. */
private fun newPayRef(): String =
    "PPOB" + java.util.UUID.randomUUID().toString().replace("-", "").take(24).uppercase()

private enum class PpobRoute { HUB, PAY, FEE, HISTORY, ADMIN }

@Composable
fun PpobScreen(
    onBackClick: () -> Unit,
    initialIdpel: String = ""
) {
    val repository = PpobRepository
    val startPay = initialIdpel.trim().length in 11..12
    var route by remember { mutableStateOf(if (startPay) PpobRoute.PAY else PpobRoute.HUB) }
    var initialIdpel by remember { mutableStateOf(initialIdpel.trim()) }

    val (title, subtitle) = when (route) {
        PpobRoute.HUB -> "BMAX PPOB" to "Listrik pascabayar • Digiflazz"
        PpobRoute.PAY -> "Bayar Listrik" to "PLN pascabayar • Digiflazz"
        PpobRoute.FEE -> "Biaya Admin" to "Margin Anda per transaksi"
        PpobRoute.HISTORY -> "Riwayat PPOB" to "Semua transaksi Anda"
        PpobRoute.ADMIN -> "Admin PPOB" to "Saldo Digiflazz & biller"
    }

    fun goBack() {
        when (route) {
            PpobRoute.HUB -> onBackClick()
            else -> route = PpobRoute.HUB
        }
    }

    BackHandler { goBack() }

    Scaffold(
        topBar = {
            PpobTopBar(title = title, subtitle = subtitle, onBack = { goBack() })
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (route) {
                PpobRoute.HUB -> PpobHub(
                    onPay = { idpel ->
                        initialIdpel = idpel
                        route = PpobRoute.PAY
                    },
                    onFee = { route = PpobRoute.FEE },
                    onHistory = { route = PpobRoute.HISTORY },
                    onAdmin = { route = PpobRoute.ADMIN }
                )
                PpobRoute.PAY -> PpobPayScreen(
                    initialIdpel = initialIdpel,
                    onDone = {
                        initialIdpel = ""
                        route = PpobRoute.HUB
                    },
                    onHistory = { route = PpobRoute.HISTORY }
                )
                PpobRoute.FEE -> PpobFeeScreen()
                PpobRoute.HISTORY -> PpobHistoryScreen()
                PpobRoute.ADMIN -> PpobAdminScreen()
            }
        }
    }
}

// ---------------------------------------------------------------------------
// HUB
// ---------------------------------------------------------------------------

@Composable
private fun PpobHub(
    onPay: (String) -> Unit,
    onFee: () -> Unit,
    onHistory: () -> Unit,
    onAdmin: () -> Unit
) {
    val repository = PpobRepository
    val home by repository.home.collectAsState()
    val loading by repository.homeLoading.collectAsState()
    val error by repository.homeError.collectAsState()
    var idpel by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        repository.loadHome(force = true)
    }

    if (home == null && loading) {
        PpobLoading(modifier = Modifier.fillMaxSize())
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            PpobBalanceHero(
                home = home
            )
        }

        if (error != null) {
            item {
                PpobNotice(
                    text = error.orEmpty(),
                    tone = PpobTone.DANGER,
                    actionLabel = "Coba lagi",
                    onAction = { scope.launch { repository.loadHome(force = true) } }
                )
            }
        }
        if (home != null && !home!!.enabled) {
            item {
                PpobNotice(
                    text = "Fitur PPOB belum diaktifkan admin. Saldo dan transaksi tetap aman.",
                    tone = PpobTone.WARNING
                )
            }
        }

        item {
            PpobCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PpobIconBadge(Icons.Outlined.Lightbulb, PpobGold, size = 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Bayar Listrik Pascabayar",
                            style = ppobHeading(15.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                        )
                        Text(
                            "Cek tagihan PLN lalu bayar dari saldo.",
                            style = ppobBody(11.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = idpel,
                    onValueChange = { value -> idpel = value.filter(Char::isDigit).take(12) },
                    label = { Text("IDPEL / nomor meter") },
                    placeholder = { Text("Contoh: 535113700055") },
                    leadingIcon = {
                        Icon(Icons.Outlined.ReceiptLong, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                PpobGradientButton(
                    text = "Cek Tagihan",
                    onClick = { onPay(idpel.trim()) },
                    enabled = idpel.length in 11..12,
                    modifier = Modifier.testTag("ppob_cek_tagihan")
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PpobQuickTile(
                    title = "Biaya Admin",
                    subtitle = "Atur margin",
                    icon = Icons.Outlined.Tune,
                    tint = PpobBlue,
                    modifier = Modifier.weight(1f),
                    onClick = onFee
                )
                PpobQuickTile(
                    title = "Riwayat",
                    subtitle = "Transaksi",
                    icon = Icons.Outlined.History,
                    tint = PpobViolet,
                    modifier = Modifier.weight(1f),
                    onClick = onHistory
                )
            }
        }

        if (home?.member?.role?.isAdmin == true) {
            item {
                PpobCard(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onAdmin,
                    borderColor = PpobGold.copy(alpha = 0.45f)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PpobIconBadge(Icons.Outlined.QrCode2, PpobGold, size = 46.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Deposit Digiflazz & Admin",
                                style = ppobHeading(14.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                            )
                            Text(
                                "Cek saldo Digiflazz resmi dan kelola saldo biller.",
                                style = ppobBody(11.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                        }
                        Icon(
                            Icons.Outlined.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PpobSectionLabel("Transaksi terakhir", modifier = Modifier.weight(1f))
                TextButton(onClick = onHistory) {
                    Text(
                        "Lihat semua",
                        style = ppobBody(11.sp, FontWeight.SemiBold, PpobBlue)
                    )
                }
            }
        }

        val recent = home?.recent.orEmpty()
        if (recent.isEmpty()) {
            item {
                PpobEmptyState(
                    icon = Icons.Outlined.ReceiptLong,
                    title = "Belum ada transaksi",
                    subtitle = "Transaksi pembayaran listrik Anda akan tampil di sini."
                )
            }
        } else {
            items(recent, key = { it.id }) { tx ->
                PpobTransactionItem(tx = tx, onClick = null)
            }
        }
    }
}

@Composable
private fun PpobBalanceHero(
    home: com.example.ppob.domain.PpobHome?
) {
    val balance = home?.balance ?: 0L
    val role = home?.member?.role
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        PpobNavy,
                        Color(0xFF12308A),
                        Color(0xFF1A56DB)
                    )
                )
            )
    ) {
        // Ornamen lembut agar kartu saldo terasa premium tanpa mengganggu teks.
        Box(
            modifier = Modifier
                .size(170.dp)
                .align(Alignment.TopEnd)
                .offset(x = 56.dp, y = (-64).dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.07f))
        )
        Box(
            modifier = Modifier
                .size(120.dp)
                .align(Alignment.BottomStart)
                .offset(x = (-42).dp, y = 46.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.05f))
        )

        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.AccountBalanceWallet,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    "SALDO PPOB",
                    style = ppobHeading(10.sp, FontWeight.Bold, Color.White.copy(alpha = 0.82f), letterSpacing = 1.2.sp)
                )
                if (role != null) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color.White.copy(alpha = 0.18f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(role.label, style = ppobBody(9.sp, FontWeight.Bold, Color.White))
                    }
                }
                Spacer(Modifier.weight(1f))
                Image(
                    painter = painterResource(R.drawable.ic_digiflazz_logo),
                    contentDescription = "Digiflazz",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .height(26.dp)
                        .clip(RoundedCornerShape(5.dp))
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                PpobMoney.rupiah(balance),
                style = ppobMoney(30.sp, FontWeight.Black, Color.White)
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HeroStat("Hari ini", "${home?.todayCount ?: 0} trx", Modifier.weight(1f))
                HeroStat("Volume", PpobMoney.rupiahShort(home?.todayVolume ?: 0), Modifier.weight(1f))
                HeroStat("Margin", PpobMoney.rupiahShort(home?.todayMargin ?: 0), Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Text(
                if (home?.payEnabled == true) "Pembayaran aktif" else "Pembayaran belum aktif",
                style = ppobBody(10.sp, FontWeight.Medium, Color.White.copy(alpha = 0.78f))
            )
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(label, style = ppobBody(9.sp, FontWeight.Medium, Color.White.copy(alpha = 0.7f)))
        Text(value, style = ppobBody(11.5.sp, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PpobQuickTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = modifier
            .heightIn(min = 86.dp)
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        shadowElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PpobIconBadge(icon = icon, tint = tint, size = 38.dp, iconSize = 19.dp)
            Spacer(Modifier.height(7.dp))
            Text(
                title,
                style = ppobHeading(11.sp, FontWeight.SemiBold, MaterialTheme.colorScheme.onSurface),
                maxLines = 1
            )
            Text(
                subtitle,
                style = ppobBody(9.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant),
                maxLines = 1
            )
        }
    }
}

// ---------------------------------------------------------------------------
// BAYAR LISTRIK
// ---------------------------------------------------------------------------

@Composable
private fun PpobPayScreen(
    initialIdpel: String,
    onDone: () -> Unit,
    onHistory: () -> Unit
) {
    val repository = PpobRepository
    val home by repository.home.collectAsState()
    val scope = rememberCoroutineScope()
    var idpel by remember { mutableStateOf(initialIdpel) }
    var inquiry by remember { mutableStateOf<PpobInquiry?>(null) }
    var feeText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var payResult by remember { mutableStateOf<PpobPayResult?>(null) }
    var payRef by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf<PpobTransactionDetailDto?>(null) }
    var detailLoading by remember { mutableStateOf(false) }

    val member = home?.member
    val fee = feeText.toLongOrNull() ?: member?.adminFeeDefault ?: 0L
    val inquiryValue = inquiry

    LaunchedEffect(Unit) {
        if (home == null) repository.loadHome(force = true)
        if (idpel.length in 11..12 && inquiry == null) {
            busy = true
            repository.inquiry(idpel).onSuccess {
                inquiry = it
                payRef = newPayRef()
            }.onFailure { error = it.message }
            busy = false
        }
    }
    LaunchedEffect(member?.adminFeeDefault) {
        if (feeText.isBlank() && member != null) feeText = member.adminFeeDefault.toString()
    }

    fun inquiryNow() {
        if (idpel.length !in 11..12) {
            error = "IDPEL harus 11 atau 12 digit."
            return
        }
        scope.launch {
            busy = true
            error = null
            payResult = null
            inquiry = null
            repository.inquiry(idpel).onSuccess {
                inquiry = it
                feeText = (member?.adminFeeDefault ?: 0L).toString()
                payRef = newPayRef()
            }.onFailure { error = it.message }
            busy = false
        }
    }

    fun payNow() {
        val current = inquiry ?: return
        val feeValue = feeText.toLongOrNull() ?: 0L
        if (member != null) {
            val validation = PpobFeePolicy.validate(feeValue, member.adminFeeMin, member.adminFeeMax)
            if (validation != null) {
                error = validation
                return
            }
        }
        scope.launch {
            busy = true
            error = null
            if (payRef.isBlank()) payRef = newPayRef()
            repository.pay(current.idpel, feeValue, payRef).onSuccess {
                payResult = it
                if (it.status == PpobTransactionStatus.SUCCESS || it.status == PpobTransactionStatus.FAILED) {
                    inquiry = null
                }
                if (it.refId != null) {
                    detailLoading = true
                    repository.loadTransactionDetail(it.refId).onSuccess { d -> detail = d }
                    detailLoading = false
                }
            }.onFailure { error = it.message }
            busy = false
        }
    }

    fun checkStatus() {
        val ref = payResult?.refId ?: return
        scope.launch {
            busy = true
            repository.checkStatus(ref).onSuccess { result ->
                payResult = result
                if (result.status.isFinal) {
                    detailLoading = true
                    repository.loadTransactionDetail(ref).onSuccess { d -> detail = d }
                    detailLoading = false
                }
            }.onFailure { error = it.message }
            busy = false
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (payResult == null) {
            item {
                PpobCard(modifier = Modifier.fillMaxWidth()) {
                    PpobSectionLabel("Nomor Meter / IDPEL")
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = idpel,
                        onValueChange = {
                            idpel = it.filter(Char::isDigit).take(12)
                            inquiry = null
                            error = null
                        },
                        label = { Text("Masukkan IDPEL") },
                        leadingIcon = {
                            Icon(Icons.Outlined.ReceiptLong, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    PpobGradientButton(
                        text = if (busy && inquiry == null) "Mengecek tagihan..." else "Cek Tagihan",
                        onClick = { inquiryNow() },
                        enabled = !busy && idpel.length in 11..12,
                        modifier = Modifier.testTag("ppob_inquiry")
                    )
                }
            }
        }

        if (busy) item { PpobLoading() }
        if (error != null) item { PpobNotice(error.orEmpty(), PpobTone.DANGER) }

        if (inquiryValue != null && payResult == null) {
            item {
                InquiryCard(
                    inquiry = inquiryValue,
                    member = member,
                    feeText = feeText,
                    onFeeChange = { feeText = it.filter(Char::isDigit).take(8) },
                    balance = home?.balance ?: 0L,
                    payEnabled = home?.payEnabled == true,
                    busy = busy,
                    onPay = { payNow() },
                    onCancel = {
                        inquiry = null
                        error = null
                    }
                )
            }
            item {
                PpobCard(
                    modifier = Modifier.fillMaxWidth(),
                    backgroundColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    borderColor = Color.Transparent
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.Info, contentDescription = null, tint = PpobBlue, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Saldo dipotong sebesar tagihan + admin PLN + biaya layanan Digiflazz. " +
                                "Biaya admin Anda ditambahkan ke total pelanggan dan menjadi margin Anda.",
                            style = ppobBody(10.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 15.sp)
                        )
                    }
                }
            }
        }

        if (payResult != null) {
            item {
                PaymentResultCard(
                    result = payResult!!,
                    busy = busy,
                    onDone = onDone,
                    onCheckStatus = { checkStatus() },
                    onHistory = onHistory
                )
            }
        }

        if (detailLoading) item { PpobLoading() }
        detail?.let { d ->
            item {
                PpobCard(modifier = Modifier.fillMaxWidth()) {
                    PpobSectionLabel("Riwayat status")
                    Spacer(Modifier.height(8.dp))
                    d.events.forEachIndexed { index, event ->
                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 4.dp)) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (index == d.events.lastIndex) PpobBlue else MaterialTheme.colorScheme.outline)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    event.status,
                                    style = ppobBody(11.sp, FontWeight.SemiBold, MaterialTheme.colorScheme.onSurface)
                                )
                                event.message?.takeIf { it.isNotBlank() }?.let {
                                    Text(
                                        it,
                                        style = ppobBody(10.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                                    )
                                }
                                Text(
                                    event.createdAt?.take(16)?.replace('T', ' ') ?: "-",
                                    style = ppobBody(9.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InquiryCard(
    inquiry: PpobInquiry,
    member: com.example.ppob.domain.PpobMember?,
    feeText: String,
    onFeeChange: (String) -> Unit,
    balance: Long,
    payEnabled: Boolean,
    busy: Boolean,
    onPay: () -> Unit,
    onCancel: () -> Unit
) {
    val fee = feeText.toLongOrNull() ?: 0L
    val totalCustomer = inquiry.totalCustomer(fee)
    val enough = balance >= inquiry.providerCost
    PpobCard(modifier = Modifier.fillMaxWidth(), borderColor = PpobBlue.copy(alpha = 0.28f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PpobIconBadge(Icons.Outlined.CheckCircle, PpobTeal, size = 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "TAGIHAN DITEMUKAN",
                    style = ppobHeading(9.5.sp, FontWeight.Bold, PpobTeal, letterSpacing = 0.8.sp)
                )
                Text(
                    inquiry.customerName ?: "Nama pelanggan tidak tersedia",
                    style = ppobHeading(16.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        PpobInfoRow("IDPEL", inquiry.idpel)
        PpobInfoRow("Periode", inquiry.period ?: "-")
        PpobInfoRow(
            "Tarif / daya",
            listOfNotNull(inquiry.tariff, inquiry.power).joinToString(" / ").ifBlank { "-" }
        )
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
        )
        PpobInfoRow("Rupiah tagihan", PpobMoney.rupiah(inquiry.billAmount))
        if (inquiry.penalty > 0) PpobInfoRow("Denda", PpobMoney.rupiah(inquiry.penalty))
        if (inquiry.providerAdmin > 0) PpobInfoRow("Admin PLN", PpobMoney.rupiah(inquiry.providerAdmin))

        Spacer(Modifier.height(8.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = PpobBlue.copy(alpha = 0.06f),
            border = BorderStroke(0.8.dp, PpobBlue.copy(alpha = 0.16f))
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    "Potongan saldo",
                    style = ppobBody(10.5.sp, FontWeight.Medium, MaterialTheme.colorScheme.onSurfaceVariant)
                )
                Text(
                    PpobMoney.rupiah(inquiry.providerCost),
                    style = ppobMoney(21.sp, FontWeight.Black, PpobBlue)
                )
                Text(
                    "Tagihan + admin PLN + biaya layanan Digiflazz",
                    style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        PpobSectionLabel("Biaya admin Anda")
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = feeText,
            onValueChange = onFeeChange,
            prefix = { Text("Rp ") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
            enabled = member?.canEditFee == true && !busy
        )
        Text(
            member?.let { "Batas: ${PpobMoney.rupiah(it.adminFeeMin)} – ${PpobMoney.rupiah(it.adminFeeMax)}" }
                ?: "Batas biaya admin belum tersedia",
            style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.padding(top = 4.dp)
        )

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
        Spacer(Modifier.height(6.dp))
        PpobInfoRow(
            "Total dibayar pelanggan",
            PpobMoney.rupiah(totalCustomer),
            bold = true
        )
        PpobInfoRow(
            "Saldo setelah bayar",
            PpobMoney.rupiah((balance - inquiry.providerCost).coerceAtLeast(0L))
        )

        if (!enough) {
            Spacer(Modifier.height(8.dp))
            PpobNotice("Saldo tidak cukup. Isi saldo terlebih dahulu.", PpobTone.DANGER)
        }
        if (!payEnabled) {
            Spacer(Modifier.height(8.dp))
            PpobNotice("Pembayaran belum diaktifkan admin. Inquiry tetap bisa dilakukan.", PpobTone.INFO)
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text("Batal", style = ppobBody(12.sp, FontWeight.SemiBold, MaterialTheme.colorScheme.onSurfaceVariant))
            }
            PpobGradientButton(
                text = if (busy) "Memproses..." else "Bayar Sekarang",
                onClick = onPay,
                enabled = payEnabled && !busy && enough && member != null &&
                    PpobFeePolicy.validate(fee, member.adminFeeMin, member.adminFeeMax) == null,
                icon = Icons.Outlined.Lock,
                modifier = Modifier.weight(1.5f)
            )
        }
    }
}

@Composable
private fun PaymentResultCard(
    result: PpobPayResult,
    busy: Boolean,
    onDone: () -> Unit,
    onCheckStatus: () -> Unit,
    onHistory: () -> Unit
) {
    val success = result.status == PpobTransactionStatus.SUCCESS
    val unknown = result.status == PpobTransactionStatus.UNKNOWN
    val pending = result.status == PpobTransactionStatus.PENDING ||
        result.status == PpobTransactionStatus.PROCESSING
    val color = when {
        success -> PpobTeal
        unknown || pending -> Color(0xFFB45309)
        else -> PpobDanger
    }
    PpobCard(modifier = Modifier.fillMaxWidth(), borderColor = color.copy(alpha = 0.35f)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PpobIconBadge(
                icon = when {
                    success -> Icons.Outlined.CheckCircle
                    unknown || pending -> Icons.Outlined.WarningAmber
                    else -> Icons.Outlined.ErrorOutline
                },
                tint = color,
                size = 58.dp,
                iconSize = 30.dp,
                containerAlpha = 0.14f
            )
            Spacer(Modifier.height(10.dp))
            Text(
                when {
                    success -> "Pembayaran Berhasil"
                    unknown -> "Status Belum Pasti"
                    pending -> "Pembayaran Diproses"
                    else -> "Pembayaran Gagal"
                },
                style = ppobHeading(18.sp, FontWeight.Bold, color),
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    success -> "Tagihan pelanggan sudah dibayar."
                    unknown -> "Jangan ulangi pembayaran. Cek status terlebih dahulu."
                    pending -> "Transaksi masih diproses. Cek status secara berkala."
                    else -> result.message ?: "Saldo dikembalikan otomatis."
                },
                style = ppobBody(11.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant),
                textAlign = TextAlign.Center
            )
        }

        result.transaction?.let { tx ->
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
            Spacer(Modifier.height(8.dp))
            PpobInfoRow("IDPEL", tx.idpel)
            PpobInfoRow("Nama", tx.customerName ?: "-")
            PpobInfoRow("Periode", tx.period ?: "-")
            PpobInfoRow("Total pelanggan", PpobMoney.rupiah(tx.totalCustomer), bold = true)
            PpobInfoRow("Potongan saldo", PpobMoney.rupiah(tx.providerCost))
            PpobInfoRow("Biaya admin", PpobMoney.rupiah(tx.adminFee))
            tx.serial?.takeIf { it.isNotBlank() }?.let { PpobInfoRow("Serial", it) }
        }
        result.refId?.let {
            Text(
                "Ref: $it",
                style = ppobBody(9.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        if (result.balance != null) {
            Text(
                "Saldo sekarang ${PpobMoney.rupiah(result.balance)}",
                style = ppobBody(10.5.sp, FontWeight.Medium, MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        Spacer(Modifier.height(14.dp))
        if (unknown || pending) {
            PpobGradientButton(
                text = "Cek Status",
                onClick = onCheckStatus,
                enabled = !busy,
                icon = Icons.Outlined.Refresh
            )
            Spacer(Modifier.height(8.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onHistory,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Riwayat", style = ppobBody(12.sp, FontWeight.SemiBold))
            }
            Button(
                onClick = onDone,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PpobBlue, contentColor = Color.White)
            ) {
                Text("Selesai", style = ppobHeading(12.sp, FontWeight.SemiBold, Color.White))
            }
        }
    }
}

@Composable
private fun PpobFeeScreen() {
    val repository = PpobRepository
    val home by repository.home.collectAsState()
    val actionLoading by repository.actionLoading.collectAsState()
    val scope = rememberCoroutineScope()
    val member = home?.member
    var feeText by remember(member?.adminFeeDefault) { mutableStateOf(member?.adminFeeDefault?.toString() ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (home == null) repository.loadHome(force = true)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            PpobCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PpobIconBadge(Icons.Outlined.Tune, PpobBlue, size = 46.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Biaya Admin Saya",
                            style = ppobHeading(16.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                        )
                        Text(
                            "Ditambahkan ke total pelanggan dan menjadi margin Anda.",
                            style = ppobBody(11.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = feeText,
                    onValueChange = { feeText = it.filter(Char::isDigit).take(8); error = null },
                    label = { Text("Biaya admin per transaksi") },
                    prefix = { Text("Rp ") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    enabled = member?.canEditFee == true && !actionLoading,
                    modifier = Modifier.fillMaxWidth()
                )
                member?.let {
                    Text(
                        "Batas yang diizinkan: ${PpobMoney.rupiah(it.adminFeeMin)} – ${PpobMoney.rupiah(it.adminFeeMax)}",
                        style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant),
                        modifier = Modifier.padding(top = 5.dp)
                    )
                    if (!it.canEditFee) {
                        PpobNotice(
                            "Admin menonaktifkan perubahan biaya untuk akun ini.",
                            PpobTone.WARNING,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    PpobNotice(error.orEmpty(), PpobTone.DANGER)
                }
                if (notice != null) {
                    Spacer(Modifier.height(8.dp))
                    PpobNotice(notice.orEmpty(), PpobTone.SUCCESS)
                }
                Spacer(Modifier.height(12.dp))
                PpobGradientButton(
                    text = if (actionLoading) "Menyimpan..." else "Simpan Perubahan",
                    onClick = {
                        val fee = feeText.toLongOrNull() ?: 0L
                        val validation = if (member == null) {
                            "Data biaya admin belum tersedia."
                        } else {
                            PpobFeePolicy.validate(fee, member.adminFeeMin, member.adminFeeMax)
                        }
                        if (validation != null) {
                            error = validation
                        } else {
                            scope.launch {
                                repository.setAdminFee(fee).onSuccess {
                                    notice = "Biaya admin tersimpan. Berlaku untuk transaksi berikutnya."
                                    error = null
                                }.onFailure { error = it.message }
                            }
                        }
                    },
                    enabled = member?.canEditFee == true && !actionLoading,
                    icon = Icons.Outlined.Save,
                    modifier = Modifier.testTag("ppob_fee_save")
                )
            }
        }
        item {
            PpobCard(
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                borderColor = Color.Transparent
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Outlined.Info, contentDescription = null, tint = PpobBlue, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Perubahan hanya berlaku untuk transaksi baru. Transaksi lama tetap memakai biaya yang tersimpan saat itu. " +
                            "Saldo Anda hanya dipotong sebesar tagihan + biaya layanan Digiflazz.",
                        style = ppobBody(10.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 15.sp)
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// RIWAYAT
// ---------------------------------------------------------------------------

@Composable
private fun PpobHistoryScreen() {
    val repository = PpobRepository
    val context = LocalContext.current
    val transactions by repository.transactions.collectAsState()
    val loading by repository.transactionsLoading.collectAsState()
    val error by repository.transactionsError.collectAsState()
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<PpobTransaction?>(null) }
    var detail by remember { mutableStateOf<PpobTransactionDetailDto?>(null) }
    var detailLoading by remember { mutableStateOf(false) }

    var showBluetoothDialog by remember { mutableStateOf(false) }
    var showPrinterPicker by remember { mutableStateOf(false) }
    var isPrinting by remember { mutableStateOf(false) }
    var isConnectingPrinter by remember { mutableStateOf(false) }
    var pendingPrintTx by remember { mutableStateOf<PpobTransaction?>(null) }

    fun startPrintNow() {
        val tx = pendingPrintTx ?: return
        if (isPrinting) return
        isPrinting = true
        scope.launch {
            try {
                Toast.makeText(context, "Mencetak...", Toast.LENGTH_SHORT).show()
                val result = withContext(Dispatchers.IO) {
                    val paperWidth = BluetoothPrinterManager.getPaperWidth(context)
                    val columns = if (paperWidth == 80) 48 else 32
                    val receipt = PpobReceiptFormatter.format(tx, columns)
                    BluetoothPrinterManager.printText(context, receipt)
                }
                result.fold(
                    { Toast.makeText(context, "Cetak berhasil", Toast.LENGTH_SHORT).show() },
                    { err ->
                        Toast.makeText(
                            context,
                            err.message?.takeIf { it.isNotBlank() } ?: "Printer tidak merespons",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            } finally {
                isPrinting = false
            }
        }
    }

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

    val openPrintSetup: (PpobTransaction) -> Unit = { tx ->
        pendingPrintTx = tx
        when {
            !btPermissionGranted -> btPermissionLauncher.launch(btPermissions)
            !BluetoothPrinterManager.isBluetoothEnabled(context) -> showBluetoothDialog = true
            BluetoothPrinterManager.isConnected() -> startPrintNow()
            else -> showPrinterPicker = true
        }
    }

    LaunchedEffect(filter) {
        repository.loadTransactions(status = filter)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf(
                    null to "Semua",
                    "SUCCESS" to "Lunas",
                    "PROCESSING" to "Proses",
                    "FAILED" to "Gagal"
                ).forEach { (value, label) ->
                    PpobFilterChip(label = label, selected = filter == value, onClick = { filter = value })
                }
            }
        }
        if (loading) item { PpobLoading() }
        if (error != null) item { PpobNotice(error.orEmpty(), PpobTone.DANGER) }
        if (transactions.isEmpty() && !loading) {
            item {
                PpobEmptyState(
                    icon = Icons.Outlined.ReceiptLong,
                    title = "Belum ada transaksi",
                    subtitle = "Transaksi pembayaran listrik Anda akan muncul di sini."
                )
            }
        } else {
            items(transactions, key = { it.id }) { tx ->
                PpobTransactionItem(
                    tx = tx,
                    onClick = {
                        selected = tx
                        detail = null
                        scope.launch {
                            detailLoading = true
                            repository.loadTransactionDetail(tx.refId).onSuccess { detail = it }
                            detailLoading = false
                        }
                    }
                )
            }
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                TextButton(onClick = { scope.launch { repository.loadTransactions(filter) } }) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Muat ulang", style = ppobBody(11.sp, FontWeight.SemiBold, PpobBlue))
                }
            }
        }
    }

    val selectedTransaction = selected
    if (selectedTransaction != null) {
        val tx = detail?.transaction
            ?.takeIf { it.refId.isNotBlank() && it.refId == selectedTransaction.refId }
            ?.toDomain()
            ?: selectedTransaction
        val providerRef = tx.providerReference
        AlertDialog(
            onDismissRequest = { selected = null; detail = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text("Detail Transaksi", style = ppobHeading(17.sp, FontWeight.Bold))
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    PpobInfoRow("IDPEL", tx.idpel)
                    PpobInfoRow("Nama", tx.customerName ?: "-")
                    PpobInfoRow("Tarif / daya", tx.tariffPower)
                    PpobInfoRow("Periode", tx.periodDisplay ?: "-")
                    PpobInfoRow("Stand meter awal", tx.standMeterAwal ?: "-")
                    PpobInfoRow("Stand meter akhir", tx.standMeterAkhir ?: "-")
                    if (tx.standMeterAwal == null && tx.standMeterAkhir == null) {
                        tx.standMeterRaw?.let { PpobInfoRow("Stand meter", it) }
                    }
                    PpobInfoRow("Status", tx.status.label)
                    PpobInfoRow("Tagihan", PpobMoney.rupiah(tx.billAmount))
                    if (tx.penalty > 0L) PpobInfoRow("Denda", PpobMoney.rupiah(tx.penalty))
                    if (tx.providerAdmin > 0L) PpobInfoRow("Admin PLN", PpobMoney.rupiah(tx.providerAdmin))
                    PpobInfoRow("Biaya admin", PpobMoney.rupiah(tx.adminFee))
                    PpobInfoRow("Total pelanggan", PpobMoney.rupiah(tx.totalCustomer), bold = true)
                    PpobInfoRow("Potongan saldo", PpobMoney.rupiah(tx.providerCost))
                    if (!providerRef.isNullOrBlank()) PpobInfoRow("Ref provider", providerRef)
                    tx.serial?.takeIf { it.isNotBlank() }?.let { PpobInfoRow("Serial", it) }
                    tx.errorMessage?.takeIf { it.isNotBlank() }?.let { PpobInfoRow("Keterangan", it) }
                    Text(
                        "Ref: ${tx.refId}",
                        style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant),
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    if (detailLoading) PpobLoading()
                    detail?.events?.takeIf { it.isNotEmpty() }?.let { events ->
                        Spacer(Modifier.height(6.dp))
                        PpobSectionLabel("Riwayat status")
                        events.forEach { event ->
                            Text(
                                "• ${event.status}: ${event.message ?: "-"}",
                                style = ppobBody(10.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { openPrintSetup(tx) },
                        enabled = !isPrinting && !isConnectingPrinter,
                        modifier = Modifier.testTag("ppob_history_print")
                    ) {
                        Icon(
                            Icons.Outlined.Print,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (isPrinting) "Mencetak..." else "Cetak",
                            style = ppobBody(12.sp, FontWeight.SemiBold, PpobBlue)
                        )
                    }
                    TextButton(onClick = { selected = null; detail = null }) {
                        Text("Tutup", style = ppobBody(12.sp, FontWeight.SemiBold, PpobBlue))
                    }
                }
            }
        )
    }

    if (showBluetoothDialog) {
        AlertDialog(
            onDismissRequest = { showBluetoothDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Bluetooth belum aktif", style = ppobHeading(17.sp, FontWeight.Bold)) },
            text = {
                Text(
                    "Bluetooth diperlukan untuk menghubungkan printer thermal. " +
                        "Aktifkan Bluetooth agar struk bisa dicetak.",
                    style = ppobBody(11.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showBluetoothDialog = false
                    val enableBluetooth = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                    try {
                        btEnableLauncher.launch(enableBluetooth)
                    } catch (_: SecurityException) {
                        btPermissionLauncher.launch(btPermissions)
                    }
                }) {
                    Text("Aktifkan Bluetooth", style = ppobBody(12.sp, FontWeight.SemiBold, PpobBlue))
                }
            },
            dismissButton = {
                TextButton(onClick = { showBluetoothDialog = false }) {
                    Text("Batal", style = ppobBody(12.sp, FontWeight.SemiBold))
                }
            }
        )
    }

    if (showPrinterPicker) {
        var availableDevices by remember(showPrinterPicker) {
            mutableStateOf(BluetoothPrinterManager.pairedDevices(context))
        }
        // Printer terakhir yang dipilih: sambung otomatis lalu cetak tanpa ketuk ulang.
        LaunchedEffect(showPrinterPicker) {
            if (showPrinterPicker && BluetoothPrinterManager.savedPrinterAddress(context) != null) {
                isConnectingPrinter = true
                val connected = BluetoothPrinterManager.ensureConnected(context).isSuccess
                isConnectingPrinter = false
                if (connected) {
                    showPrinterPicker = false
                    startPrintNow()
                }
            }
        }
        AlertDialog(
            onDismissRequest = { showPrinterPicker = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Pilih printer", style = ppobHeading(17.sp, FontWeight.Bold)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    if (isConnectingPrinter) {
                        Text(
                            "Menyambungkan ke printer terakhir...",
                            style = ppobBody(11.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    } else if (availableDevices.isEmpty()) {
                        Text(
                            "Belum ada printer Bluetooth yang dipasangkan. " +
                                "Pasangkan printer lewat Pengaturan Bluetooth Android, " +
                                "lalu buka kembali dialog ini.",
                            style = ppobBody(11.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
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
                                                    startPrintNow()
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
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = if (alreadyConnected) Icons.Outlined.CheckCircle else Icons.Outlined.Print,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "${device.name ?: "Bluetooth Printer"} — ${device.address}",
                                    style = ppobBody(11.sp)
                                )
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
                    Text(
                        if (availableDevices.isEmpty()) "Buka Pengaturan" else "Muat Ulang",
                        style = ppobBody(12.sp, FontWeight.SemiBold, PpobBlue)
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showPrinterPicker = false }) {
                    Text("Batal", style = ppobBody(12.sp, FontWeight.SemiBold))
                }
            }
        )
    }
}

@Composable
private fun PpobFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(if (selected) PpobBlue.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surface)
            .border(
                1.dp,
                if (selected) PpobBlue else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                RoundedCornerShape(99.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        Text(
            label,
            style = ppobBody(11.sp, FontWeight.SemiBold, if (selected) PpobBlue else MaterialTheme.colorScheme.onSurfaceVariant)
        )
    }
}

@Composable
private fun PpobTransactionItem(tx: PpobTransaction, onClick: (() -> Unit)?) {
    val statusColor = when (tx.status) {
        PpobTransactionStatus.SUCCESS -> PpobTeal
        PpobTransactionStatus.FAILED -> PpobDanger
        PpobTransactionStatus.PROCESSING, PpobTransactionStatus.PENDING -> Color(0xFFB45309)
        PpobTransactionStatus.UNKNOWN -> PpobViolet
    }
    val shape = RoundedCornerShape(16.dp)
    val modifier = Modifier
        .fillMaxWidth()
        .clip(shape)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    Surface(
        modifier = modifier,
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        shadowElevation = 0.5.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PpobIconBadge(Icons.Outlined.Lightbulb, PpobBlue, size = 40.dp, iconSize = 19.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    tx.customerName?.takeIf { it.isNotBlank() } ?: tx.idpel,
                    style = ppobHeading(12.5.sp, FontWeight.SemiBold, MaterialTheme.colorScheme.onSurface),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${tx.idpel} • ${tx.period ?: "-"}",
                    style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    tx.createdAt?.take(16)?.replace('T', ' ') ?: "-",
                    style = ppobBody(9.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    PpobMoney.rupiah(tx.totalCustomer),
                    style = ppobMoney(12.5.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                )
                Spacer(Modifier.height(3.dp))
                PpobPill(tx.status.label, statusColor)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// ADMIN PPOB
// ---------------------------------------------------------------------------

@Composable
private fun PpobAdminScreen() {
    val repository = PpobRepository
    val home by repository.home.collectAsState()
    val adminHome by repository.adminHome.collectAsState()
    val members by repository.adminMembers.collectAsState()
    val providerBalance by repository.providerBalance.collectAsState()
    val providerBalanceLoading by repository.providerBalanceLoading.collectAsState()
    val providerBalanceError by repository.providerBalanceError.collectAsState()
    val actionLoading by repository.actionLoading.collectAsState()
    val adminError by repository.adminError.collectAsState()
    val scope = rememberCoroutineScope()
    var editMember by remember { mutableStateOf<PpobAdminMember?>(null) }
    var editRole by remember { mutableStateOf("MITRA") }
    var editActive by remember { mutableStateOf(true) }
    var editFeeMin by remember { mutableStateOf("0") }
    var editFeeMax by remember { mutableStateOf("10000") }
    var editFeeDefault by remember { mutableStateOf("3000") }
    var editCanEdit by remember { mutableStateOf(true) }
    var notice by remember { mutableStateOf<String?>(null) }
    var topupMember by remember { mutableStateOf<PpobAdminMember?>(null) }
    var topupAmount by remember { mutableStateOf("") }
    var topupNote by remember { mutableStateOf("") }
    var topupError by remember { mutableStateOf<String?>(null) }
    var topupRequestId by remember { mutableStateOf(PpobBillerTopupPolicy.newRequestId()) }

    val isAdmin = home?.member?.role?.isAdmin == true

    LaunchedEffect(home?.member?.role) {
        if (home == null) repository.loadHome(force = true)
        if (home?.member?.role?.isAdmin == true) {
            repository.loadAdminHome()
            repository.loadAdminMembers()
            repository.loadProviderBalance()
        }
    }

    if (!isAdmin) {
        Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            PpobNotice("Akun ini tidak memiliki akses admin PPOB.", PpobTone.DANGER)
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val topError = adminError
        if (topError != null) {
            item { PpobNotice(topError, PpobTone.DANGER) }
        }
        notice?.let { message ->
            item { PpobNotice(message, PpobTone.SUCCESS) }
        }

        item {
            PpobCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.ic_digiflazz_logo),
                        contentDescription = "Logo Digiflazz",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .height(28.dp)
                            .clip(RoundedCornerShape(6.dp))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Saldo Deposit Digiflazz",
                            style = ppobHeading(14.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                        )
                        when {
                            providerBalanceLoading && providerBalance == null ->
                                Text("Memuat saldo...", style = ppobBody(18.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurfaceVariant))
                            providerBalance != null ->
                                Text(
                                    PpobMoney.rupiah(providerBalance!!),
                                    style = ppobMoney(22.sp, FontWeight.Black, MaterialTheme.colorScheme.onSurface),
                                    modifier = Modifier.testTag("ppob_admin_digiflazz_balance")
                                )
                            else ->
                                Text("Belum tersedia", style = ppobBody(18.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurfaceVariant))
                        }
                        Text(
                            "Saldo resmi akun Digiflazz (cek-saldo). Referensi sebelum menambah saldo biller.",
                            style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    }
                    IconButton(
                        onClick = { scope.launch { repository.loadProviderBalance() } },
                        enabled = !providerBalanceLoading
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Muat ulang saldo Digiflazz")
                    }
                }
                providerBalanceError?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    PpobNotice(message, PpobTone.DANGER, actionLabel = "Coba lagi", onAction = {
                        scope.launch { repository.loadProviderBalance() }
                    })
                }
            }
        }

        item {
            PpobCard(modifier = Modifier.fillMaxWidth()) {
                PpobSectionLabel("Ringkasan")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdminStatTile(
                        "Biller aktif",
                        "${members.count { it.active && it.role.isBiller }}",
                        Icons.Outlined.AdminPanelSettings,
                        PpobBlue,
                        Modifier.weight(1f)
                    )
                    AdminStatTile(
                        "Total saldo biller",
                        PpobMoney.rupiahShort(adminHome?.totalBalance ?: 0L),
                        Icons.Outlined.AccountBalanceWallet,
                        PpobTeal,
                        Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdminStatTile(
                        "Transaksi menggantung",
                        "${adminHome?.unresolved ?: 0}",
                        Icons.Outlined.WarningAmber,
                        PpobDanger,
                        Modifier.weight(1f)
                    )
                    AdminStatTile(
                        "Volume hari ini",
                        PpobMoney.rupiahShort(adminHome?.todayVolume ?: 0L),
                        Icons.Outlined.AccountBalanceWallet,
                        PpobViolet,
                        Modifier.weight(1f)
                    )
                }
            }
        }

        item {
            PpobCard(modifier = Modifier.fillMaxWidth()) {
                PpobSectionLabel("Status fitur")
                Spacer(Modifier.height(4.dp))
                Text(
                    "Aktifkan bertahap. Pembayaran hanya bisa jalan jika fitur dan pembayaran sama-sama aktif.",
                    style = ppobBody(10.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 14.sp)
                )
                Spacer(Modifier.height(8.dp))
                val isOwner = home?.member?.role == PpobRole.OWNER
                PpobSwitchRow(
                    label = "Fitur PPOB",
                    checked = adminHome?.enabled == true,
                    enabled = isOwner && !actionLoading,
                    onChange = { checked ->
                        scope.launch {
                            repository.setAdminFlags(checked, if (checked) adminHome?.payEnabled == true else false)
                                .onSuccess { notice = "Pengaturan fitur disimpan." }
                        }
                    }
                )
                PpobSwitchRow(
                    label = "Pembayaran",
                    checked = adminHome?.payEnabled == true,
                    enabled = isOwner && !actionLoading && adminHome?.enabled == true,
                    onChange = { checked ->
                        scope.launch {
                            repository.setAdminFlags(adminHome?.enabled == true, checked)
                                .onSuccess { notice = "Pengaturan pembayaran disimpan." }
                        }
                    }
                )
                if (!isOwner) {
                    Text(
                        "Hanya Owner yang dapat mengubah status fitur.",
                        style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                    )
                }
            }
        }

        item { PpobSectionLabel("Biller & Saldo") }
        val billers = members.filter { it.role.isBiller }
        if (billers.isEmpty()) {
            item {
                PpobEmptyState(
                    icon = Icons.Outlined.AdminPanelSettings,
                    title = "Belum ada biller",
                    subtitle = "Biller (MITRA/KASIR) akan tampil di sini."
                )
            }
        } else {
            items(billers, key = { it.userId }) { member ->
                PpobCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PpobIconBadge(Icons.Outlined.AdminPanelSettings, roleColor(member.role), size = 40.dp, iconSize = 19.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                member.fullName ?: member.username ?: member.userId,
                                style = ppobHeading(12.5.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${member.role.label}${if (member.active) "" else " • nonaktif"} • saldo ${PpobMoney.rupiah(member.balance)}",
                                style = ppobBody(10.sp, FontWeight.Medium, MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                            Text(
                                "Fee ${PpobMoney.rupiah(member.adminFeeDefault)} " +
                                    "(${PpobMoney.rupiahShort(member.adminFeeMin)}-${PpobMoney.rupiahShort(member.adminFeeMax)})",
                                style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                        }
                        Row {
                            TextButton(
                                onClick = {
                                    topupMember = member
                                    topupAmount = ""
                                    topupNote = ""
                                    topupError = null
                                    topupRequestId = PpobBillerTopupPolicy.newRequestId()
                                },
                                enabled = member.active && !actionLoading
                            ) { Text("Tambah Saldo", style = ppobBody(11.sp, FontWeight.Bold, PpobBlue)) }
                            TextButton(onClick = {
                                editMember = member
                                editRole = member.role.name
                                editActive = member.active
                                editFeeMin = member.adminFeeMin.toString()
                                editFeeMax = member.adminFeeMax.toString()
                                editFeeDefault = member.adminFeeDefault.toString()
                                editCanEdit = member.canEditFee
                            }) { Text("Atur", style = ppobBody(11.sp, FontWeight.Bold, PpobBlue)) }
                        }
                    }
                }
            }
        }

        item {
            Text(
                "Tambah saldo hanya untuk biller (Biller/Kasir) aktif. Saldo biller bertambah lewat ledger Admin PPOB; saldo deposit Digiflazz ditampilkan sebagai referensi.",
                style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
            )
        }
    }

    if (topupMember != null) {
        val member = topupMember!!
        val amountValue = topupAmount.filter(Char::isDigit).toLongOrNull()
        AlertDialog(
            onDismissRequest = { topupMember = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Tambah Saldo Biller", style = ppobHeading(17.sp, FontWeight.Bold)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(member.fullName ?: member.username ?: member.userId, style = ppobHeading(13.sp, FontWeight.Bold))
                    PpobInfoRow("Saldo biller saat ini", PpobMoney.rupiah(member.balance))
                    PpobInfoRow("Saldo deposit Digiflazz", if (providerBalance != null) PpobMoney.rupiah(providerBalance!!) else "Belum tersedia")
                    OutlinedTextField(
                        value = topupAmount,
                        onValueChange = { topupAmount = it.filter(Char::isDigit).take(12); topupError = null },
                        label = { Text("Nominal tambah saldo") },
                        prefix = { Text("Rp ") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = topupNote,
                        onValueChange = { topupNote = it.take(200); topupError = null },
                        label = { Text("Catatan wajib") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (providerBalance != null && amountValue != null && amountValue > providerBalance!!) {
                        Spacer(Modifier.height(4.dp))
                        PpobNotice("Nominal melebihi saldo deposit Digiflazz saat ini.", PpobTone.WARNING)
                    }
                    if (topupError != null) {
                        Spacer(Modifier.height(4.dp))
                        PpobNotice(topupError.orEmpty(), PpobTone.DANGER)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val amount = topupAmount.filter(Char::isDigit).toLongOrNull()
                    val amountError = PpobBillerTopupPolicy.validateAmount(amount)
                    val noteError = PpobBillerTopupPolicy.validateNote(topupNote)
                    if (amountError != null || noteError != null) {
                        topupError = amountError ?: noteError
                        return@TextButton
                    }
                    if (actionLoading) return@TextButton
                    scope.launch {
                        repository.adminTopupBiller(member.userId, amount!!, topupNote.trim(), topupRequestId)
                            .onSuccess { result ->
                                topupMember = null
                                notice = if (result.replayed) {
                                    "Top up sudah tercatat sebelumnya."
                                } else {
                                    "Saldo ${member.fullName ?: member.username ?: "biller"} ditambah ${PpobMoney.rupiah(amount)}."
                                }
                            }
                            .onFailure { topupError = it.message }
                    }
                }) {
                    Text(
                        if (actionLoading) "Memproses..." else "Tambah Saldo",
                        style = ppobBody(12.sp, FontWeight.Bold, PpobBlue)
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { topupMember = null }) {
                    Text("Batal", style = ppobBody(12.sp, FontWeight.SemiBold))
                }
            }
        )
    }

    if (editMember != null) {
        val member = editMember!!
        AlertDialog(
            onDismissRequest = { editMember = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Atur Biller", style = ppobHeading(17.sp, FontWeight.Bold)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(member.fullName ?: member.username ?: member.userId, style = ppobHeading(13.sp, FontWeight.Bold))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "MITRA" to "BILLER",
                            "KASIR" to "KASIR",
                            "ADMIN" to "ADMIN",
                            "OWNER" to "OWNER"
                        ).forEach { (roleValue, roleLabel) ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(
                                        if (editRole == roleValue) PpobBlue.copy(alpha = 0.12f) else Color.Transparent
                                    )
                                    .border(
                                        1.dp,
                                        if (editRole == roleValue) PpobBlue else MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(99.dp)
                                    )
                                    .clickable { editRole = roleValue }
                                    .padding(horizontal = 8.dp, vertical = 5.dp)
                            ) {
                                Text(roleLabel, style = ppobBody(9.sp, FontWeight.SemiBold, if (editRole == roleValue) PpobBlue else MaterialTheme.colorScheme.onSurfaceVariant))
                            }
                        }
                    }
                    PpobSwitchRow(label = "Aktif", checked = editActive, enabled = true, onChange = { editActive = it })
                    PpobSwitchRow(label = "Biller boleh ubah fee", checked = editCanEdit, enabled = true, onChange = { editCanEdit = it })
                    OutlinedTextField(
                        value = editFeeMin,
                        onValueChange = { editFeeMin = it.filter(Char::isDigit).take(8) },
                        label = { Text("Fee minimum") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editFeeDefault,
                        onValueChange = { editFeeDefault = it.filter(Char::isDigit).take(8) },
                        label = { Text("Fee default") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editFeeMax,
                        onValueChange = { editFeeMax = it.filter(Char::isDigit).take(8) },
                        label = { Text("Fee maksimum") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val min = editFeeMin.toLongOrNull() ?: 0L
                    val max = editFeeMax.toLongOrNull() ?: 0L
                    val default = editFeeDefault.toLongOrNull() ?: 0L
                    if (max >= min && default in min..max) {
                        scope.launch {
                            repository.updateAdminMember(
                                userId = member.userId,
                                role = editRole,
                                active = editActive,
                                feeMin = min,
                                feeMax = max,
                                feeDefault = default,
                                canEdit = editCanEdit
                            ).onSuccess { notice = "Pengaturan biller disimpan." }
                            editMember = null
                        }
                    } else {
                        notice = "Batas fee tidak valid."
                    }
                }) { Text("Simpan", style = ppobBody(12.sp, FontWeight.Bold, PpobBlue)) }
            },
            dismissButton = {
                TextButton(onClick = { editMember = null }) {
                    Text("Batal", style = ppobBody(12.sp, FontWeight.SemiBold))
                }
            }
        )
    }
}


@Composable
private fun AdminStatTile(
    label: String,
    value: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = tint.copy(alpha = 0.06f),
        border = BorderStroke(0.8.dp, tint.copy(alpha = 0.15f))
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    label,
                    style = ppobBody(9.sp, FontWeight.Medium, MaterialTheme.colorScheme.onSurfaceVariant),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(5.dp))
            Text(
                value,
                style = ppobMoney(15.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PpobSwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = ppobBody(12.sp, FontWeight.SemiBold, MaterialTheme.colorScheme.onSurface),
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled
        )
    }
}

private fun roleColor(role: PpobRole): Color = when (role) {
    PpobRole.OWNER -> PpobGold
    PpobRole.ADMIN -> PpobViolet
    PpobRole.KASIR -> PpobSky
    else -> PpobBlue
}
