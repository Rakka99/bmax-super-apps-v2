package com.example.ppob.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ppob.data.PpobRepository
import com.example.ppob.data.PpobTransactionDetailDto
import com.example.ppob.domain.IakDepositRules
import com.example.ppob.domain.PpobAdminMember
import com.example.ppob.domain.PpobAdminTopup
import com.example.ppob.domain.PpobFeePolicy
import com.example.ppob.domain.PpobIakDeposit
import com.example.ppob.domain.PpobInquiry
import com.example.ppob.domain.PpobMoney
import com.example.ppob.domain.PpobPayResult
import com.example.ppob.domain.PpobRole
import com.example.ppob.domain.PpobTopup
import com.example.ppob.domain.PpobTopupInvoice
import com.example.ppob.domain.PpobTopupRules
import com.example.ppob.domain.PpobTransaction
import com.example.ppob.domain.PpobTransactionStatus
import kotlinx.coroutines.launch

/** ref_id pembayaran dari klien; dipakai ulang saat retry agar idempoten. */
private fun newPayRef(): String =
    "PPOB" + java.util.UUID.randomUUID().toString().replace("-", "").take(24).uppercase()

private enum class PpobRoute { HUB, PAY, TOPUP, FEE, HISTORY, ADMIN, IAK_DEPOSIT }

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
        PpobRoute.HUB -> "BMAX PPOB" to "Listrik pascabayar • IAK"
        PpobRoute.PAY -> "Bayar Listrik" to "PLN pascabayar • IAK"
        PpobRoute.TOPUP -> "Isi Saldo" to "Top up mandiri via deposit IAK"
        PpobRoute.FEE -> "Biaya Admin" to "Margin Anda per transaksi"
        PpobRoute.HISTORY -> "Riwayat PPOB" to "Semua transaksi Anda"
        PpobRoute.ADMIN -> "Admin PPOB" to "Deposit IAK & biller"
        PpobRoute.IAK_DEPOSIT -> "Top Up Deposit" to "Top up mandiri via deposit IAK"
    }

    fun goBack() {
        when (route) {
            PpobRoute.HUB -> onBackClick()
            PpobRoute.IAK_DEPOSIT -> route = PpobRoute.ADMIN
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
                    onTopup = { route = PpobRoute.TOPUP },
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
                PpobRoute.TOPUP -> PpobSelfTopUpScreen(
                    onBack = { route = PpobRoute.HUB },
                    fromAdmin = false
                )
                PpobRoute.FEE -> PpobFeeScreen()
                PpobRoute.HISTORY -> PpobHistoryScreen()
                PpobRoute.ADMIN -> PpobAdminScreen(onOpenIakDeposit = { route = PpobRoute.IAK_DEPOSIT })
                PpobRoute.IAK_DEPOSIT -> PpobSelfTopUpScreen(
                    onBack = { route = PpobRoute.ADMIN },
                    fromAdmin = true
                )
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
    onTopup: () -> Unit,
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
                home = home,
                onTopup = onTopup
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
                                "Deposit IAK & Admin",
                                style = ppobHeading(14.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                            )
                            Text(
                                "Cek saldo IAK, top up QRIS resmi, dan kelola biller.",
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
    home: com.example.ppob.domain.PpobHome?,
    onTopup: () -> Unit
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
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(PpobGold.copy(alpha = 0.95f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("IAK", style = ppobHeading(9.sp, FontWeight.Black, PpobNavy, letterSpacing = 0.6.sp))
                }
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onTopup,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = PpobNavy
                    ),
                    shape = RoundedCornerShape(13.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Outlined.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Isi Saldo", style = ppobHeading(12.sp, FontWeight.Bold))
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    if (home?.payEnabled == true) "Pembayaran aktif" else "Pembayaran belum aktif",
                    style = ppobBody(10.sp, FontWeight.Medium, Color.White.copy(alpha = 0.78f))
                )
            }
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
                            "Saldo dipotong sebesar tagihan + admin PLN + biaya layanan IAK. " +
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
                    "Tagihan + admin PLN + biaya layanan IAK",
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

// ---------------------------------------------------------------------------
// ISI SALDO (lama - tidak dipakai; diganti top up mandiri IAK)
// ---------------------------------------------------------------------------

@Composable
private fun PpobTopUpScreen() {
    val repository = PpobRepository
    val home by repository.home.collectAsState()
    val topups by repository.topups.collectAsState()
    val loading by repository.topupsLoading.collectAsState()
    val actionLoading by repository.actionLoading.collectAsState()
    val topupError by repository.topupsError.collectAsState()
    val scope = rememberCoroutineScope()
    var amountText by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("QRIS") }
    var reference by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (home == null) repository.loadHome(force = true)
        repository.loadTopups()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            PpobCard(
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = PpobBlue.copy(alpha = 0.05f),
                borderColor = PpobBlue.copy(alpha = 0.18f)
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    PpobIconBadge(Icons.Outlined.Shield, PpobBlue, size = 42.dp, iconSize = 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Deposit resmi IAK",
                            style = ppobHeading(13.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                        )
                        Text(
                            "Dana isi saldo masuk ke deposit IAK, bukan rekening pribadi. " +
                                "Admin membuat kode/QRIS di halaman resmi IAK, lalu memverifikasi dan menambah saldo Anda.",
                            style = ppobBody(10.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 15.sp)
                        )
                    }
                }
            }
        }

        item {
            PpobCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        PpobSectionLabel("Saldo saat ini")
                        Spacer(Modifier.height(4.dp))
                        Text(
                            PpobMoney.rupiah(home?.balance ?: 0L),
                            style = ppobMoney(24.sp, FontWeight.Black, MaterialTheme.colorScheme.onSurface)
                        )
                    }
                    PpobIconBadge(Icons.Outlined.AccountBalanceWallet, PpobTeal, size = 46.dp)
                }
            }
        }

        item {
            PpobCard(modifier = Modifier.fillMaxWidth()) {
                PpobSectionLabel("Jumlah isi saldo")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(100_000L, 200_000L, 500_000L, 1_000_000L).forEach { nominal ->
                        val selected = amountText == nominal.toString()
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(11.dp))
                                .background(
                                    if (selected) PpobBlue.copy(alpha = 0.10f)
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                )
                                .border(
                                    1.dp,
                                    if (selected) PpobBlue else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                    RoundedCornerShape(11.dp)
                                )
                                .clickable { amountText = nominal.toString() }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                PpobMoney.rupiahShort(nominal),
                                style = ppobBody(10.sp, FontWeight.SemiBold, if (selected) PpobBlue else MaterialTheme.colorScheme.onSurface),
                                maxLines = 1
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter(Char::isDigit).take(9) },
                    label = { Text("Nominal (min. Rp 100.000, kelipatan Rp 100.000)") },
                    prefix = { Text("Rp ") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                PpobSectionLabel("Metode deposit IAK")
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("QRIS" to "QRIS IAK", "TRANSFER" to "Transfer Bank").forEach { (value, label) ->
                        val selected = method == value
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) PpobBlue.copy(alpha = 0.10f)
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                                )
                                .border(
                                    1.dp,
                                    if (selected) PpobBlue else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { method = value }
                                .padding(vertical = 11.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                label,
                                style = ppobBody(11.sp, FontWeight.SemiBold, if (selected) PpobBlue else MaterialTheme.colorScheme.onSurface)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = reference,
                    onValueChange = { reference = it.take(80) },
                    label = { Text("Kode Deposit / referensi IAK (opsional)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Setelah diajukan, admin memverifikasi dana di deposit IAK lalu menambah saldo Anda. " +
                        "Simpan bukti sampai saldo masuk.",
                    style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 14.sp)
                )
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
                    text = if (actionLoading) "Mengirim..." else "Ajukan Isi Saldo",
                    onClick = {
                        val amount = amountText.toLongOrNull() ?: 0L
                        error = when {
                            amount < IakDepositRules.MIN ->
                                "Minimal isi saldo ${PpobMoney.rupiah(IakDepositRules.MIN)}."
                            IakDepositRules.validateNominal(amount) != null ->
                                IakDepositRules.validateNominal(amount)
                            else -> null
                        }
                        if (error == null) {
                            scope.launch {
                                repository.requestTopup(amount, method, reference).onSuccess {
                                    notice = "Pengajuan terkirim. Menunggu verifikasi admin."
                                    amountText = ""
                                    reference = ""
                                }.onFailure { error = it.message }
                            }
                        }
                    },
                    enabled = !actionLoading,
                    icon = Icons.Outlined.Save,
                    modifier = Modifier.testTag("ppob_topup_submit")
                )
            }
        }

        item { PpobSectionLabel("Riwayat pengajuan") }
        if (topupError != null) item { PpobNotice(topupError.orEmpty(), PpobTone.DANGER) }
        if (loading) item { PpobLoading() }
        if (topups.isEmpty() && !loading) {
            item {
                PpobEmptyState(
                    icon = Icons.Outlined.History,
                    title = "Belum ada pengajuan",
                    subtitle = "Pengajuan isi saldo Anda akan tercatat di sini."
                )
            }
        } else {
            items(topups, key = { it.id }) { topup -> TopupRow(topup) }
        }
    }
}

@Composable
private fun TopupRow(topup: PpobTopup) {
    val color = when (topup.status.uppercase()) {
        "APPROVED" -> PpobTeal
        "REJECTED" -> PpobDanger
        else -> Color(0xFFB45309)
    }
    val label = when (topup.status.uppercase()) {
        "APPROVED" -> if (topup.autoVerified) "Berhasil • Otomatis" else "Disetujui"
        "REJECTED" -> "Ditolak"
        else -> "Menunggu Dana"
    }
    PpobCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PpobIconBadge(Icons.Outlined.AccountBalanceWallet, color, size = 38.dp, iconSize = 18.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    PpobMoney.rupiah(topup.amount),
                    style = ppobMoney(15.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                )
                topup.depositCode?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        "Kode $it • ${topup.method}",
                        style = ppobBody(10.sp, FontWeight.SemiBold, MaterialTheme.colorScheme.onSurfaceVariant)
                    )
                } ?: Text(
                    "${topup.method} • ${topup.createdAt?.take(16)?.replace('T', ' ') ?: "-"}",
                    style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                )
                if (topup.depositCode != null) {
                    Text(
                        "Biaya ${PpobMoney.rupiah(topup.fee)} • Transfer ${PpobMoney.rupiah(topup.totalTransfer)}",
                        style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                    )
                    Text(
                        topup.createdAt?.take(16)?.replace('T', ' ') ?: "-",
                        style = ppobBody(9.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                    )
                }
                topup.note?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant))
                }
            }
            PpobPill(label, color)
        }
    }
}

// ---------------------------------------------------------------------------
// BIAYA ADMIN
// ---------------------------------------------------------------------------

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
                            "Saldo Anda hanya dipotong sebesar tagihan + biaya layanan IAK.",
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
    val transactions by repository.transactions.collectAsState()
    val loading by repository.transactionsLoading.collectAsState()
    val error by repository.transactionsError.collectAsState()
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<PpobTransaction?>(null) }
    var detail by remember { mutableStateOf<PpobTransactionDetailDto?>(null) }
    var detailLoading by remember { mutableStateOf(false) }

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

    if (selected != null) {
        val tx = selected!!
        AlertDialog(
            onDismissRequest = { selected = null; detail = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text("Detail Transaksi", style = ppobHeading(17.sp, FontWeight.Bold))
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PpobInfoRow("IDPEL", tx.idpel)
                    PpobInfoRow("Nama", tx.customerName ?: "-")
                    PpobInfoRow("Periode", tx.period ?: "-")
                    PpobInfoRow("Status", tx.status.label)
                    PpobInfoRow("Total pelanggan", PpobMoney.rupiah(tx.totalCustomer), bold = true)
                    PpobInfoRow("Potongan saldo", PpobMoney.rupiah(tx.providerCost))
                    PpobInfoRow("Biaya admin", PpobMoney.rupiah(tx.adminFee))
                    tx.serial?.let { PpobInfoRow("Serial", it) }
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
                TextButton(onClick = { selected = null; detail = null }) {
                    Text("Tutup", style = ppobBody(12.sp, FontWeight.SemiBold, PpobBlue))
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
private fun PpobAdminScreen(onOpenIakDeposit: () -> Unit) {
    val repository = PpobRepository
    val home by repository.home.collectAsState()
    val adminHome by repository.adminHome.collectAsState()
    val members by repository.adminMembers.collectAsState()
    val topups by repository.adminTopups.collectAsState()
    val iakBalance by repository.iakBalance.collectAsState()
    val iakBalanceLoading by repository.iakBalanceLoading.collectAsState()
    val actionLoading by repository.actionLoading.collectAsState()
    val adminError by repository.adminError.collectAsState()
    val iakError by repository.iakError.collectAsState()
    val scope = rememberCoroutineScope()
    var confirmTopup by remember { mutableStateOf<PpobAdminTopup?>(null) }
    var adjustMember by remember { mutableStateOf<PpobAdminMember?>(null) }
    var adjustDelta by remember { mutableStateOf("") }
    var adjustNote by remember { mutableStateOf("") }
    var editMember by remember { mutableStateOf<PpobAdminMember?>(null) }
    var editRole by remember { mutableStateOf("MITRA") }
    var editActive by remember { mutableStateOf(true) }
    var editFeeMin by remember { mutableStateOf("0") }
    var editFeeMax by remember { mutableStateOf("10000") }
    var editFeeDefault by remember { mutableStateOf("3000") }
    var editCanEdit by remember { mutableStateOf(true) }
    var notice by remember { mutableStateOf<String?>(null) }

    val isOwner = home?.member?.role == PpobRole.OWNER
    val isAdmin = home?.member?.role?.isAdmin == true

    LaunchedEffect(home?.member?.role) {
        if (home == null) repository.loadHome(force = true)
        if (isAdmin) {
            repository.loadAdminHome()
            repository.loadAdminTopups("PENDING")
            repository.loadAdminMembers()
            repository.loadIakDeposits()
            repository.loadIakBalance()
        }
    }

    if (!isAdmin) {
        Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            PpobNotice("Akun ini tidak memiliki akses admin PPOB.", PpobTone.DANGER)
        }
        return
    }

    val liabilities = adminHome?.totalBalance ?: 0L
    val iak = iakBalance

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            // Kartu saldo deposit resmi IAK + tombol menuju formulir top up.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Brush.linearGradient(listOf(PpobNavy, Color(0xFF12308A))))
            ) {
                Box(
                    modifier = Modifier
                        .size(150.dp)
                        .align(Alignment.TopEnd)
                        .offset(x = 48.dp, y = (-54).dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.06f))
                )
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Outlined.VerifiedUser,
                                    contentDescription = null,
                                    tint = PpobGold,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "SALDO DEPOSIT IAK",
                                    style = ppobHeading(10.sp, FontWeight.Bold, Color.White.copy(alpha = 0.82f), letterSpacing = 1.1.sp)
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                when {
                                    iakBalanceLoading && iak == null -> "Memuat..."
                                    iak != null -> PpobMoney.rupiah(iak)
                                    else -> "Belum tersedia"
                                },
                                style = ppobMoney(25.sp, FontWeight.Black, Color.White)
                            )
                            Text(
                                "Check Balance API resmi IAK",
                                style = ppobBody(9.5.sp, FontWeight.Medium, Color.White.copy(alpha = 0.72f))
                            )
                        }
                        IconButton(
                            onClick = { scope.launch { repository.loadIakBalance() } },
                            enabled = !iakBalanceLoading
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Refresh saldo IAK", tint = Color.White)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Kewajiban saldo biller", style = ppobBody(9.5.sp, FontWeight.Medium, Color.White.copy(alpha = 0.72f)))
                            Text(PpobMoney.rupiah(liabilities), style = ppobBody(12.sp, FontWeight.Bold, Color.White))
                        }
                        val coverageText = when {
                            iak == null -> "Cek saldo"
                            iak == 0L -> "Deposit IAK kosong"
                            liabilities == 0L -> "Belum ada saldo biller"
                            iak >= liabilities -> "Deposit mencukupi"
                            else -> "Kurang ${PpobMoney.rupiah(liabilities - iak)}"
                        }
                        val coverageColor = when {
                            iak == null || (liabilities == 0L && iak > 0L) -> Color.White.copy(alpha = 0.85f)
                            iak == 0L -> Color(0xFFFCA5A5)
                            iak >= liabilities -> Color(0xFF6EE7B7)
                            else -> Color(0xFFFCA5A5)
                        }
                        Text(coverageText, style = ppobBody(10.sp, FontWeight.Bold, coverageColor))
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = onOpenIakDeposit,
                        colors = ButtonDefaults.buttonColors(containerColor = PpobGold, contentColor = PpobNavy),
                        shape = RoundedCornerShape(13.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("Top Up Deposit IAK", style = ppobHeading(12.5.sp, FontWeight.Bold, PpobNavy))
                    }
                }
            }
        }

        val topError = listOfNotNull(adminError, iakError).distinct().firstOrNull()
        if (topError != null) {
            item { PpobNotice(topError, PpobTone.DANGER) }
        }
        notice?.let { message ->
            item { PpobNotice(message, PpobTone.SUCCESS) }
        }

        item {
            PpobCard(modifier = Modifier.fillMaxWidth()) {
                PpobSectionLabel("Ringkasan")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdminStatTile("Biller aktif", "${adminHome?.members ?: 0}", Icons.Outlined.AdminPanelSettings, PpobBlue, Modifier.weight(1f))
                    AdminStatTile("Top up menunggu", "${adminHome?.pendingTopups ?: 0}", Icons.Outlined.AccountBalanceWallet, PpobGold, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdminStatTile("Transaksi menggantung", "${adminHome?.unresolved ?: 0}", Icons.Outlined.WarningAmber, PpobDanger, Modifier.weight(1f))
                    AdminStatTile("Volume hari ini", PpobMoney.rupiahShort(adminHome?.todayVolume ?: 0), Icons.Outlined.AccountBalanceWallet, PpobTeal, Modifier.weight(1f))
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
                        "Hanya Owner yang dapat mengubah status fitur dan memverifikasi deposit IAK.",
                        style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                    )
                }
            }
        }

        item { PpobSectionLabel("Top up menunggu persetujuan") }
        if (topups.isEmpty()) {
            item {
                Text(
                    "Tidak ada pengajuan menunggu.",
                    style = ppobBody(11.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                )
            }
        } else {
            items(topups, key = { it.id }) { topup ->
                PpobCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PpobIconBadge(Icons.Outlined.AccountBalanceWallet, PpobGold, size = 40.dp, iconSize = 19.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                topup.fullName ?: topup.username ?: topup.userId,
                                style = ppobHeading(12.5.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                            )
                            Text(
                                "${PpobMoney.rupiah(topup.amount)} • ${topup.method}",
                                style = ppobBody(11.sp, FontWeight.SemiBold, MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                            Text(
                                "Ref: ${topup.proofPath ?: "-"}",
                                style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                        }
                        TextButton(onClick = { confirmTopup = topup }) {
                            Text("Tinjau", style = ppobBody(11.5.sp, FontWeight.Bold, PpobBlue))
                        }
                    }
                }
            }
        }

        item { PpobSectionLabel("Biller & saldo") }
        items(members, key = { it.userId }) { member ->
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
                            "${member.role.label} • saldo ${PpobMoney.rupiah(member.balance)}",
                            style = ppobBody(10.sp, FontWeight.Medium, MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                        Text(
                            "Fee ${PpobMoney.rupiah(member.adminFeeDefault)} " +
                                "(${PpobMoney.rupiahShort(member.adminFeeMin)}–${PpobMoney.rupiahShort(member.adminFeeMax)})",
                            style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    }
                    Row {
                        TextButton(onClick = {
                            adjustMember = member
                            adjustDelta = ""
                            adjustNote = ""
                        }) { Text("Saldo", style = ppobBody(11.sp, FontWeight.Bold, PpobBlue)) }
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

        item {
            Text(
                "Atur peran, status, batas biaya admin, dan izin ubah fee per biller lewat tombol Atur.",
                style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
            )
        }
    }

    if (confirmTopup != null) {
        val topup = confirmTopup!!
        AlertDialog(
            onDismissRequest = { confirmTopup = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Tinjau Isi Saldo", style = ppobHeading(17.sp, FontWeight.Bold)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(topup.fullName ?: topup.username ?: topup.userId, style = ppobHeading(13.sp, FontWeight.Bold))
                    PpobInfoRow("Nominal", PpobMoney.rupiah(topup.amount), bold = true)
                    PpobInfoRow("Metode", topup.method)
                    PpobInfoRow("Referensi", topup.proofPath ?: "-")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Setujui hanya setelah dana benar-benar diterima di deposit IAK.",
                        style = ppobBody(10.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repository.reviewTopup(topup.id, true, "Disetujui dari aplikasi")
                            .onSuccess { notice = "Top up disetujui." }
                        confirmTopup = null
                    }
                }) { Text("Setujui", style = ppobBody(12.sp, FontWeight.Bold, PpobTeal)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        scope.launch {
                            repository.reviewTopup(topup.id, false, "Ditolak dari aplikasi")
                            confirmTopup = null
                        }
                    }) { Text("Tolak", style = ppobBody(12.sp, FontWeight.Bold, PpobDanger)) }
                    TextButton(onClick = { confirmTopup = null }) {
                        Text("Batal", style = ppobBody(12.sp, FontWeight.SemiBold))
                    }
                }
            }
        )
    }

    if (adjustMember != null) {
        val member = adjustMember!!
        AlertDialog(
            onDismissRequest = { adjustMember = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Penyesuaian Saldo", style = ppobHeading(17.sp, FontWeight.Bold)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(member.fullName ?: member.username ?: member.userId, style = ppobHeading(13.sp, FontWeight.Bold))
                    Text("Saldo sekarang ${PpobMoney.rupiah(member.balance)}", style = ppobBody(11.sp))
                    OutlinedTextField(
                        value = adjustDelta,
                        onValueChange = { adjustDelta = it.filter { ch -> ch.isDigit() || ch == '-' }.take(10) },
                        label = { Text("Perubahan (+/-)") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = adjustNote,
                        onValueChange = { adjustNote = it.take(120) },
                        label = { Text("Alasan wajib") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val delta = adjustDelta.toLongOrNull() ?: 0L
                    if (delta != 0L && adjustNote.isNotBlank()) {
                        scope.launch {
                            repository.adminAdjustBalance(member.userId, delta, adjustNote)
                                .onSuccess { notice = "Saldo disesuaikan." }
                            adjustMember = null
                        }
                    }
                }) { Text("Simpan", style = ppobBody(12.sp, FontWeight.Bold, PpobBlue)) }
            },
            dismissButton = {
                TextButton(onClick = { adjustMember = null }) {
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

// ---------------------------------------------------------------------------
// TOP UP DEPOSIT IAK (formulir resmi)
// ---------------------------------------------------------------------------

@Composable
private fun PpobIakDepositScreen(onBack: () -> Unit) {
    val repository = PpobRepository
    val home by repository.home.collectAsState()
    val adminHome by repository.adminHome.collectAsState()
    val iakBalance by repository.iakBalance.collectAsState()
    val iakBalanceLoading by repository.iakBalanceLoading.collectAsState()
    val deposits by repository.iakDeposits.collectAsState()
    val iakError by repository.iakError.collectAsState()
    val actionLoading by repository.actionLoading.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var depositCode by remember { mutableStateOf("") }
    var nominalText by remember { mutableStateOf("100000") }
    var feeText by remember { mutableStateOf("0") }
    var method by remember { mutableStateOf("QRIS") }
    var localError by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var verifyTarget by remember { mutableStateOf<PpobIakDeposit?>(null) }

    val isOwner = home?.member?.role == PpobRole.OWNER
    val nominal = nominalText.toLongOrNull() ?: 0L
    val fee = feeText.toLongOrNull() ?: 0L
    val total = nominal + fee
    val liabilities = adminHome?.totalBalance ?: 0L

    LaunchedEffect(Unit) {
        repository.clearIakMessages()
        repository.loadIakBalance()
        repository.loadIakDeposits()
        if (adminHome == null) repository.loadAdminHome()
        if (home == null) repository.loadHome(force = true)
    }

    fun openOfficialIak() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(IakDepositRules.OFFICIAL_URL))
        runCatching { context.startActivity(intent) }
            .onSuccess {
                localError = null
                notice = "Halaman resmi IAK dibuka di browser. Buat deposit di sana, lalu salin Kode Deposit, Nominal, dan Biaya Layanan ke formulir ini."
            }
            .onFailure { localError = "Tidak dapat membuka browser: ${it.message}" }
    }

    fun submitNotificationCheck() {
        val code = depositCode.trim().uppercase()
        val error = when {
            code.length < 4 -> "Isi Kode Deposit dari halaman resmi IAK (contoh DEP517971984)."
            else -> IakDepositRules.validateNominal(nominal) ?: IakDepositRules.validateFee(fee)
        }
        if (error != null) {
            localError = error
            return
        }
        localError = null
        notice = null
        val balanceBefore = iakBalance
        scope.launch {
            repository.recordIakDeposit(code, nominal, fee, method, "Dicatat dari formulir deposit IAK")
                .onSuccess {
                    repository.loadIakBalance().onSuccess { now ->
                        val delta = if (balanceBefore != null) now - balanceBefore else null
                        notice = when {
                            delta != null && delta > 0 ->
                                "Catatan deposit tersimpan. Saldo IAK naik ${PpobMoney.rupiah(delta)} menjadi ${PpobMoney.rupiah(now)}."
                            else ->
                                "Catatan deposit tersimpan. Saldo deposit IAK saat ini ${PpobMoney.rupiah(now)}. " +
                                    "Jika belum berubah, selesaikan pembayaran QRIS resmi lalu tekan Cek Notifikasi lagi."
                        }
                    }.onFailure { failure ->
                        notice = "Catatan deposit tersimpan, tetapi saldo IAK gagal dicek: ${failure.message}"
                    }
                }
                .onFailure { localError = it.message }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            // Saldo deposit IAK saat ini (Check Balance API resmi).
            PpobCard(
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = PpobNavy,
                borderColor = PpobNavy
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PpobIconBadge(Icons.Outlined.VerifiedUser, PpobGold, size = 44.dp, containerAlpha = 0.18f)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "SALDO DEPOSIT IAK SAAT INI",
                            style = ppobHeading(9.5.sp, FontWeight.Bold, Color.White.copy(alpha = 0.78f), letterSpacing = 1.sp)
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            when {
                                iakBalanceLoading && iakBalance == null -> "Memuat..."
                                iakBalance != null -> PpobMoney.rupiah(iakBalance!!)
                                else -> "Belum tersedia"
                            },
                            style = ppobMoney(24.sp, FontWeight.Black, Color.White)
                        )
                        Text(
                            "Kewajiban saldo biller: ${PpobMoney.rupiah(liabilities)}",
                            style = ppobBody(9.5.sp, FontWeight.Medium, Color.White.copy(alpha = 0.72f))
                        )
                    }
                    IconButton(
                        onClick = { scope.launch { repository.loadIakBalance() } },
                        enabled = !iakBalanceLoading
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh saldo IAK", tint = Color.White)
                    }
                }
            }
        }

        if (iakError != null) {
            item { PpobNotice(iakError.orEmpty(), PpobTone.DANGER) }
        } else if (iakBalance == 0L) {
            item {
                PpobNotice(
                    "Deposit IAK masih Rp 0. Buat deposit di halaman resmi IAK agar saldo biller terjamin saat transaksi.",
                    PpobTone.WARNING
                )
            }
        }

        item {
            // Formulir mengikuti halaman Top Up Deposit resmi IAK.
            PpobCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Top Up Deposit",
                    style = ppobHeading(20.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                )
                Text(
                    "Lengkapi data berikut ini dengan benar",
                    style = ppobBody(11.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                )
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                Spacer(Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (method == "QRIS") "Isi deposit via QRIS" else "Isi deposit via Transfer Bank",
                            style = ppobHeading(13.sp, FontWeight.SemiBold, MaterialTheme.colorScheme.onSurface)
                        )
                        Text(
                            "Metode resmi IAK",
                            style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    }
                    QrisBadge()
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("QRIS" to "QRIS", "TRANSFER" to "Transfer Bank").forEach { (value, label) ->
                        val selected = method == value
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) PpobBlue.copy(alpha = 0.10f) else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (selected) PpobBlue else MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { method = value }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                label,
                                style = ppobBody(10.5.sp, FontWeight.SemiBold, if (selected) PpobBlue else MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                DepositFieldRow(label = "Kode Deposit") {
                    OutlinedTextField(
                        value = depositCode,
                        onValueChange = { value ->
                            depositCode = value.uppercase().filter { it.isLetterOrDigit() || it == '-' }.take(40)
                            localError = null
                        },
                        placeholder = { Text("DEP517971984") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        textStyle = ppobBody(12.5.sp, FontWeight.SemiBold),
                        modifier = Modifier.fillMaxWidth().testTag("ppob_iak_deposit_code")
                    )
                }
                Spacer(Modifier.height(8.dp))
                DepositFieldRow(label = "Nominal") {
                    OutlinedTextField(
                        value = nominalText,
                        onValueChange = { nominalText = it.filter(Char::isDigit).take(9); localError = null },
                        prefix = { Text("Rp") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        textStyle = ppobBody(12.5.sp, FontWeight.SemiBold),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().testTag("ppob_iak_deposit_nominal")
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(100_000L, 200_000L, 500_000L, 1_000_000L).forEach { value ->
                        val selected = nominal == value
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(99.dp))
                                .background(if (selected) PpobBlue.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                .border(
                                    0.8.dp,
                                    if (selected) PpobBlue else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                    RoundedCornerShape(99.dp)
                                )
                                .clickable { nominalText = value.toString(); localError = null }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                PpobMoney.rupiahShort(value),
                                style = ppobBody(9.5.sp, FontWeight.SemiBold, if (selected) PpobBlue else MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                DepositFieldRow(label = "Biaya Layanan") {
                    OutlinedTextField(
                        value = feeText,
                        onValueChange = { feeText = it.filter(Char::isDigit).take(8); localError = null },
                        prefix = { Text("Rp") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        textStyle = ppobBody(12.5.sp, FontWeight.SemiBold),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().testTag("ppob_iak_deposit_fee")
                    )
                }
                Spacer(Modifier.height(8.dp))
                DepositFieldRow(label = "Jumlah Transfer") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    ) {
                        Text(
                            PpobMoney.rupiah(total),
                            style = ppobMoney(13.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 15.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                PpobNotice(
                    text = "Kode Deposit, QRIS, dan Biaya Layanan dibuat di halaman resmi IAK (bukan oleh aplikasi) " +
                        "agar dana pasti masuk ke deposit IAK. Setelah membuat deposit di halaman resmi, salin datanya ke formulir ini lalu tekan Cek Notifikasi. " +
                        "Deposit setelah pukul 21.00 WIB diproses IAK pada hari kerja berikutnya.",
                    tone = PpobTone.INFO
                )

                if (localError != null) {
                    Spacer(Modifier.height(8.dp))
                    PpobNotice(localError.orEmpty(), PpobTone.DANGER)
                }
                if (notice != null) {
                    Spacer(Modifier.height(8.dp))
                    PpobNotice(notice.orEmpty(), PpobTone.SUCCESS)
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { submitNotificationCheck() },
                        enabled = !actionLoading,
                        shape = RoundedCornerShape(13.dp),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Cek Notifikasi", style = ppobBody(11.sp, FontWeight.SemiBold), maxLines = 1)
                    }
                    PpobGradientButton(
                        text = "Pindai QRIS",
                        onClick = { openOfficialIak() },
                        enabled = true,
                        icon = Icons.Outlined.QrCode2,
                        modifier = Modifier.weight(1.15f).testTag("ppob_iak_open_official")
                    )
                }
                Spacer(Modifier.height(4.dp))
                TextButton(
                    onClick = onBack,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                ) {
                    Text("Kembali", style = ppobBody(11.5.sp, FontWeight.SemiBold, PpobBlue))
                }
            }
        }

        item {
            PpobSectionLabel("Riwayat Deposit IAK")
        }
        if (deposits.isEmpty()) {
            item {
                Text(
                    "Belum ada catatan deposit IAK. Deposit yang dicatat lewat formulir di atas akan muncul di sini.",
                    style = ppobBody(11.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 15.sp)
                )
            }
        } else {
            items(deposits, key = { it.id }) { deposit ->
                PpobIakDepositItem(
                    deposit = deposit,
                    canVerify = isOwner,
                    onVerify = { verifyTarget = deposit }
                )
            }
        }
    }

    if (verifyTarget != null) {
        val deposit = verifyTarget!!
        AlertDialog(
            onDismissRequest = { verifyTarget = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Verifikasi Deposit IAK", style = ppobHeading(17.sp, FontWeight.Bold)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PpobInfoRow("Kode Deposit", deposit.depositCode)
                    PpobInfoRow("Nominal", PpobMoney.rupiah(deposit.nominal), bold = true)
                    PpobInfoRow("Biaya Layanan", PpobMoney.rupiah(deposit.fee))
                    PpobInfoRow("Jumlah Transfer", PpobMoney.rupiah(deposit.totalTransfer), bold = true)
                    PpobInfoRow(
                        "Saldo IAK sekarang",
                        iakBalance?.let { PpobMoney.rupiah(it) } ?: "Belum dicek"
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Verifikasi hanya menandai deposit sudah diterima di IAK. Saldo biller ditambahkan terpisah lewat menu Saldo. " +
                            "Pastikan kode dan nominal cocok dengan riwayat di iak.id.",
                        style = ppobBody(10.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 14.sp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = deposit.id
                    verifyTarget = null
                    scope.launch {
                        repository.loadIakBalance()
                        repository.verifyIakDeposit(
                            id = id,
                            approve = true,
                            iakBalance = repository.iakBalance.value,
                            note = "Diverifikasi di aplikasi"
                        ).onSuccess { notice = "Deposit IAK diverifikasi." }
                            .onFailure { localError = it.message }
                    }
                }) { Text("Verifikasi", style = ppobBody(12.sp, FontWeight.Bold, PpobTeal)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        val id = deposit.id
                        verifyTarget = null
                        scope.launch {
                            repository.verifyIakDeposit(id, false, repository.iakBalance.value, "Ditolak di aplikasi")
                                .onSuccess { notice = "Deposit IAK ditolak." }
                                .onFailure { localError = it.message }
                        }
                    }) { Text("Tolak", style = ppobBody(12.sp, FontWeight.Bold, PpobDanger)) }
                    TextButton(onClick = { verifyTarget = null }) {
                        Text("Batal", style = ppobBody(12.sp, FontWeight.SemiBold))
                    }
                }
            }
        )
    }
}

@Composable
private fun DepositFieldRow(label: String, field: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = ppobBody(12.sp, FontWeight.Medium, MaterialTheme.colorScheme.onSurface),
            modifier = Modifier.width(106.dp)
        )
        Box(modifier = Modifier.weight(1f)) { field() }
    }
}

@Composable
private fun QrisBadge() {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("QRIS", style = ppobHeading(11.sp, FontWeight.Black, Color(0xFF1F2937), letterSpacing = 0.2.sp))
        Spacer(Modifier.width(5.dp))
        Text(
            "QR Code Standar\nPembayaran Nasional",
            style = ppobBody(5.5.sp, FontWeight.Medium, MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 7.sp)
        )
    }
}

@Composable
private fun PpobIakDepositItem(
    deposit: PpobIakDeposit,
    canVerify: Boolean,
    onVerify: (() -> Unit)?
) {
    val statusColor = when (deposit.status.uppercase()) {
        "VERIFIED" -> PpobTeal
        "REJECTED" -> PpobDanger
        else -> Color(0xFFB45309)
    }
    val statusLabel = when (deposit.status.uppercase()) {
        "VERIFIED" -> "Terverifikasi"
        "REJECTED" -> "Ditolak"
        else -> "Menunggu"
    }
    PpobCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PpobIconBadge(Icons.Outlined.QrCode2, statusColor, size = 40.dp, iconSize = 19.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    deposit.depositCode,
                    style = ppobHeading(13.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                )
                Text(
                    "${deposit.method} • ${deposit.createdAt?.take(16)?.replace('T', ' ') ?: "-"}",
                    style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                )
            }
            PpobPill(statusLabel, statusColor)
        }
        Spacer(Modifier.height(8.dp))
        PpobInfoRow("Nominal", PpobMoney.rupiah(deposit.nominal))
        PpobInfoRow("Biaya Layanan", PpobMoney.rupiah(deposit.fee))
        PpobInfoRow("Jumlah Transfer", PpobMoney.rupiah(deposit.totalTransfer), bold = true)
        deposit.iakBalanceAfter?.let {
            PpobInfoRow("Saldo IAK setelah verifikasi", PpobMoney.rupiah(it), valueColor = PpobTeal)
        }
        deposit.note?.takeIf { it.isNotBlank() }?.let {
            Text(
                it,
                style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        if (deposit.status.uppercase() == "PENDING" && canVerify && onVerify != null) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { onVerify() }) {
                    Text("Tinjau & Verifikasi", style = ppobBody(11.5.sp, FontWeight.Bold, PpobTeal))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// TOP UP SALDO PER USER VIA MIDTRANS (QRIS / VA + webhook + ledger)
// ---------------------------------------------------------------------------

@Composable
private fun PpobSelfTopUpScreen(
    onBack: () -> Unit,
    fromAdmin: Boolean = false
) {
    val repository = PpobRepository
    val home by repository.home.collectAsState()
    val topups by repository.topups.collectAsState()
    val invoices by repository.topupInvoices.collectAsState()
    val loading by repository.topupsLoading.collectAsState()
    val invoicesLoading by repository.topupInvoicesLoading.collectAsState()
    val actionLoading by repository.actionLoading.collectAsState()
    val topupError by repository.topupsError.collectAsState()
    val invoicesError by repository.topupInvoicesError.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var nominalText by remember { mutableStateOf("100000") }
    var method by remember { mutableStateOf("QRIS") }
    var localError by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeTone by remember { mutableStateOf(PpobTone.INFO) }

    val nominal = nominalText.toLongOrNull() ?: 0L
    val walletBalance = home?.balance ?: 0L

    LaunchedEffect(Unit) {
        repository.loadHome(force = true)
        repository.loadTopups()
        repository.loadTopupInvoices()
    }

    fun openPayment(url: String?) {
        if (url.isNullOrBlank()) {
            localError = "Tautan pembayaran belum tersedia. Tekan Cek Status atau buat tagihan baru."
            return
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        runCatching { context.startActivity(intent) }
            .onSuccess {
                localError = null
                noticeTone = PpobTone.INFO
                notice = "Halaman pembayaran Midtrans dibuka di browser. Setelah membayar QRIS/VA, kembali ke aplikasi lalu tekan Cek Status."
            }
            .onFailure { localError = "Tidak dapat membuka browser: ${it.message}" }
    }

    fun createInvoice() {
        val validation = PpobTopupRules.validateNominal(nominal)
        if (validation != null) {
            localError = validation
            return
        }
        localError = null
        notice = null
        scope.launch {
            repository.createMidtransTopup(nominal, method)
                .onSuccess { invoice ->
                    noticeTone = PpobTone.INFO
                    notice = "Tagihan ${invoice.orderId} dibuat. Selesaikan pembayaran di halaman Midtrans."
                    openPayment(invoice.redirectUrl)
                }
                .onFailure { localError = it.message }
        }
    }

    fun checkStatus(orderId: String) {
        localError = null
        scope.launch {
            repository.checkMidtransTopup(orderId)
                .onSuccess { invoice ->
                    when {
                        invoice.isPaid -> {
                            noticeTone = PpobTone.SUCCESS
                            notice = "Pembayaran terverifikasi. Saldo Anda bertambah ${PpobMoney.rupiah(invoice.amount)}."
                        }
                        invoice.isPending -> {
                            noticeTone = PpobTone.WARNING
                            notice = "Pembayaran belum diterima Midtrans. Jika sudah membayar, tunggu beberapa saat lalu cek lagi."
                        }
                        else -> {
                            noticeTone = PpobTone.DANGER
                            notice = "Tagihan ${invoice.orderId}: ${PpobTopupRules.statusLabel(invoice.status)}."
                        }
                    }
                }
                .onFailure { localError = it.message }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Brush.linearGradient(listOf(PpobNavy, Color(0xFF12308A), PpobBlue)))
            ) {
                Box(
                    modifier = Modifier
                        .size(150.dp)
                        .align(Alignment.TopEnd)
                        .offset(x = 48.dp, y = (-54).dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.07f))
                )
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PpobIconBadge(Icons.Outlined.AccountBalanceWallet, Color.White, size = 40.dp, iconSize = 20.dp, containerAlpha = 0.16f)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "SALDO ANDA",
                                style = ppobHeading(10.sp, FontWeight.Bold, Color.White.copy(alpha = 0.8f), letterSpacing = 1.1.sp)
                            )
                            Text(
                                PpobMoney.rupiah(walletBalance),
                                style = ppobMoney(26.sp, FontWeight.Black, Color.White)
                            )
                        }
                        if (home?.member?.role != null) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(Color.White.copy(alpha = 0.18f))
                                    .padding(horizontal = 9.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    home?.member?.role?.label.orEmpty(),
                                    style = ppobBody(9.sp, FontWeight.Bold, Color.White)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (fromAdmin) {
                            "Top up saldo biller via Midtrans (QRIS / Virtual Account)"
                        } else {
                            "Top up saldo pribadi via Midtrans (QRIS / Virtual Account)"
                        },
                        style = ppobBody(10.sp, FontWeight.Medium, Color.White.copy(alpha = 0.8f))
                    )
                }
            }
        }

        item {
            PpobNotice(
                text = "Pilih nominal dan metode, lalu buat tagihan. Anda diarahkan ke halaman resmi Midtrans untuk membayar QRIS atau Virtual Account. " +
                    "Saldo masuk otomatis ke wallet Anda setelah pembayaran terverifikasi (webhook/cek status Midtrans).",
                tone = PpobTone.INFO
            )
        }

        item {
            PpobCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Top Up Saldo",
                    style = ppobHeading(20.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                )
                Text(
                    "Tagihan unik per akun, aman lewat Midtrans",
                    style = ppobBody(11.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                )
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                Spacer(Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (method == "QRIS") "Bayar via QRIS" else "Bayar via Virtual Account",
                            style = ppobHeading(13.sp, FontWeight.SemiBold, MaterialTheme.colorScheme.onSurface)
                        )
                        Text(
                            "Metode Midtrans",
                            style = ppobBody(9.5.sp, FontWeight.Normal, MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    }
                    QrisBadge()
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("QRIS" to "QRIS", "VA" to "Virtual Account").forEach { (value, label) ->
                        val selected = method == value
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) PpobBlue.copy(alpha = 0.10f) else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (selected) PpobBlue else MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { method = value; localError = null }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                label,
                                style = ppobBody(10.5.sp, FontWeight.SemiBold, if (selected) PpobBlue else MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                DepositFieldRow(label = "Nominal Top Up") {
                    OutlinedTextField(
                        value = nominalText,
                        onValueChange = { nominalText = it.filter(Char::isDigit).take(9); localError = null },
                        prefix = { Text("Rp") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        textStyle = ppobBody(12.5.sp, FontWeight.SemiBold),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().testTag("ppob_topup_nominal")
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(100_000L, 200_000L, 500_000L, 1_000_000L).forEach { value ->
                        val selected = nominal == value
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(99.dp))
                                .background(if (selected) PpobBlue.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                .border(
                                    0.8.dp,
                                    if (selected) PpobBlue else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                    RoundedCornerShape(99.dp)
                                )
                                .clickable { nominalText = value.toString(); localError = null }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                PpobMoney.rupiahShort(value),
                                style = ppobBody(9.5.sp, FontWeight.SemiBold, if (selected) PpobBlue else MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                PpobNotice(
                    text = "Minimal top up ${PpobMoney.rupiah(PpobTopupRules.MIN)} dan maksimal ${PpobMoney.rupiah(PpobTopupRules.MAX)}. " +
                        "Biaya layanan mengikuti metode yang dipilih di halaman Midtrans. Tagihan QRIS berlaku sekitar 15 menit; Virtual Account mengikuti ketentuan Midtrans.",
                    tone = PpobTone.INFO
                )

                if (localError != null) {
                    Spacer(Modifier.height(8.dp))
                    PpobNotice(localError.orEmpty(), PpobTone.DANGER)
                }
                if (notice != null) {
                    Spacer(Modifier.height(8.dp))
                    PpobNotice(notice.orEmpty(), noticeTone)
                }

                Spacer(Modifier.height(14.dp))
                PpobGradientButton(
                    text = if (actionLoading) "Memproses..." else "Buat Tagihan & Bayar",
                    onClick = { createInvoice() },
                    enabled = !actionLoading,
                    icon = Icons.Outlined.QrCode2,
                    modifier = Modifier.fillMaxWidth().testTag("ppob_topup_create")
                )
                Spacer(Modifier.height(4.dp))
                TextButton(
                    onClick = onBack,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                ) {
                    Text("Kembali", style = ppobBody(11.5.sp, FontWeight.SemiBold, PpobBlue))
                }
            }
        }

        item { PpobSectionLabel("Tagihan Top Up") }
        if (invoicesError != null) item { PpobNotice(invoicesError.orEmpty(), PpobTone.DANGER) }
        if (invoicesLoading && invoices.isEmpty()) item { PpobLoading() }
        if (invoices.isEmpty() && !invoicesLoading) {
            item {
                PpobEmptyState(
                    icon = Icons.Outlined.ReceiptLong,
                    title = "Belum ada tagihan top up",
                    subtitle = "Tagihan Midtrans yang Anda buat akan muncul di sini sampai pembayaran selesai."
                )
            }
        } else {
            items(invoices.take(5), key = { it.id }) { invoice ->
                TopupInvoiceRow(
                    invoice = invoice,
                    actionLoading = actionLoading,
                    onOpen = { openPayment(invoice.redirectUrl) },
                    onCheck = { checkStatus(invoice.orderId) }
                )
            }
        }

        item { PpobSectionLabel("Riwayat Saldo Masuk") }
        if (topupError != null) item { PpobNotice(topupError.orEmpty(), PpobTone.DANGER) }
        if (loading) item { PpobLoading() }
        if (topups.isEmpty() && !loading) {
            item {
                PpobEmptyState(
                    icon = Icons.Outlined.History,
                    title = "Belum ada saldo masuk",
                    subtitle = "Top up yang sudah terverifikasi akan muncul di sini beserta statusnya."
                )
            }
        } else {
            items(topups, key = { it.id }) { topup -> TopupRow(topup) }
        }
    }
}

@Composable
private fun TopupInvoiceRow(
    invoice: PpobTopupInvoice,
    actionLoading: Boolean,
    onOpen: () -> Unit,
    onCheck: () -> Unit
) {
    val color = when {
        invoice.isPaid -> PpobTeal
        invoice.status.equals("EXPIRED", true) || invoice.status.equals("FAILED", true) || invoice.status.equals("CANCELLED", true) -> PpobDanger
        else -> Color(0xFFB45309)
    }
    PpobCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PpobIconBadge(Icons.Outlined.ReceiptLong, color, size = 38.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        PpobMoney.rupiah(invoice.amount),
                        style = ppobMoney(15.sp, FontWeight.Bold, MaterialTheme.colorScheme.onSurface)
                    )
                    Text(
                        "${if (invoice.paymentType == "QRIS") "QRIS" else "Virtual Account"}  ${invoice.orderId}",
                        style = ppobBody(9.5.sp, FontWeight.Medium, MaterialTheme.colorScheme.onSurfaceVariant),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                PpobPill(PpobTopupRules.statusLabel(invoice.status), color)
            }
            if (invoice.isPending) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!invoice.redirectUrl.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = onOpen,
                            shape = RoundedCornerShape(11.dp),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Text("Buka Pembayaran", style = ppobBody(10.5.sp, FontWeight.SemiBold), maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = onCheck,
                        enabled = !actionLoading,
                        shape = RoundedCornerShape(11.dp),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Cek Status", style = ppobBody(10.5.sp, FontWeight.SemiBold), maxLines = 1)
                    }
                }
            }
        }
    }
}
