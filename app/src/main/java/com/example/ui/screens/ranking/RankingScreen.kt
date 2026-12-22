package com.example.ui.screens.ranking

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalIsDarkTheme
import com.example.data.repository.BillerBillingRanking
import com.example.data.repository.BmaxRepository
import com.example.data.repository.MyBillerRank
import com.example.data.repository.UserRole
import kotlinx.coroutines.launch
import com.example.ui.components.*
import com.example.ui.theme.*

@Composable
fun RankingScreen(
    repository: BmaxRepository,
    onBackClick: () -> Unit
) {
    // Tab per-ULP dihapus; variabel tab dipertahankan agar diff minimal.
    val selectedCategoryTab = 0
    var searchQuery by remember { mutableStateOf("") }
    // Tombol "muat ulang" memanggil fungsi suspend repository → dijalankan di scope layar.
    val coroutineScope = rememberCoroutineScope()

    // Peringkat berbasis TAGIHAN (RPC app_get_biller_ranking) — satu-satunya sumber yang
    // memuat peringkat lintas biller, dihitung DI DALAM ULP masing-masing.
    val billingRankings by repository.billerBillingRankings.collectAsState()
    val billingRankingsLoading by repository.billerBillingRankingLoading.collectAsState()
    val billingRankingsError by repository.billerBillingRankingError.collectAsState()
    val billingRankingPeriod by repository.billerBillingRankingPeriod.collectAsState()
    val currentUser by repository.currentUser.collectAsState()
    val isBiller = currentUser.role == UserRole.BILLER
    // Peringkat akun sendiri dari server (read-only): satu-satunya angka peringkat yang sah
    // untuk biller, karena daftar lintas biller tidak boleh dibaca dari perangkat.
    val myServerRank by repository.myBillerRank.collectAsState()

    // Muat peringkat saat layar dibuka (tanpa mengubah jalur data yang sudah ada).
    LaunchedEffect(Unit) { repository.fetchBillerRanking() }

    // Baris milik akun login: dicocokkan case-insensitive terhadap username/nama/id sesi.
    fun isMineRow(name: String, username: String): Boolean {
        val targets = listOf(currentUser.name.trim(), currentUser.id.trim()).filter { it.isNotBlank() }
        return targets.any { target ->
            name.trim().equals(target, ignoreCase = true) || username.trim().equals(target, ignoreCase = true)
        }
    }
    val myRankingRow = billingRankings.firstOrNull { isMineRow(it.name, it.username) }

    val activeRankings = billingRankings
    val filteredRankings = remember(activeRankings, searchQuery) {
        if (searchQuery.isBlank()) {
            activeRankings
        } else {
            val q = searchQuery.trim().lowercase()
            activeRankings.filter {
                it.name.lowercase().contains(q) ||
                it.ulpName.lowercase().contains(q) ||
                it.username.lowercase().contains(q)
            }
        }
    }

    Scaffold(
        topBar = {
            BmaxTopBar(
                title = "Ranking & Kinerja Biller",
                onBackClick = onBackClick
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .testTag("ranking_screen_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header Hero Podium Banner
            item {
                ElectricGlassCard(
                    modifier = Modifier.fillMaxWidth().testTag("ranking_hero_card"),
                    borderColor = MaterialTheme.colorScheme.outline,
                    brush = if (LocalIsDarkTheme.current) Brush.linearGradient(listOf(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surfaceVariant))
                    else Brush.linearGradient(listOf(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.surface))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(bmaxTokens().medalGold)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "LEADERBOARD OPERASIONAL",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = bmaxTokens().medalGold,
                                        fontWeight = FontWeight.Black,
                                        letterSpacing = 0.8.sp
                                    )
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Ranking Biller per ULP",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Black,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    fontSize = 16.sp
                                )
                            )
                            Text(
                                text = "Evaluasi pencapaian target tagihan & efektivitas penagihan",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp
                                )
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(bmaxTokens().medalGold, bmaxTokens().medalGold.copy(alpha = 0.8f))
                                    )
                                )
                                .border(1.5.dp, bmaxTokens().medalGold.copy(alpha = 0.5f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.EmojiEvents,
                                contentDescription = null,
                                tint = bmaxTokens().onMedal,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                }
            }

            // Dual Category Switcher dihapus — peringkat cukup per Wilayah (UP3).

            // ==========================================
            // PERINGKAT SAYA — posisi akun login pada peringkat berbasis tagihan.
            // Biller selalu melihat barisnya sendiri tanpa perlu mencari di daftar panjang.
            // ==========================================
            item {
                PeringkatSayaCard(
                    isBiller = isBiller,
                    isLoading = billingRankingsLoading,
                    hasError = billingRankingsError,
                    period = billingRankingPeriod,
                    myRow = myRankingRow,
                    // Peringkat hanya bermakna bila daftar memuat lebih dari satu biller;
                    // saat cadangan RLS hanya mengembalikan baris sendiri, angka rank tidak
                    // ditampilkan supaya tidak menyesatkan (capaian tetap ditampilkan).
                    rankReliable = billingRankings.size > 1,
                    rankRowCount = billingRankings.size,
                    serverRank = myServerRank,
                    onRefresh = { coroutineScope.launch { repository.fetchBillerRanking() } }
                )
            }

            // Search Bar
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(bmaxTokens().surfaceVariant.copy(alpha = 0.75f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Cari",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))

                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Cari nama biller atau ULP...",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.secondary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ranking_search_input")
                            )
                        }

                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Hapus Pencarian",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Summary Stats Strip
            item {
                val totalCollectedInCat = filteredRankings.sumOf { it.paidAmount }
                val avgCr = if (filteredRankings.isNotEmpty()) filteredRankings.map { it.paymentRatePct }.average() else 0.0

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ElectricGlassCard(
                        modifier = Modifier.weight(1f),
                        borderColor = MaterialTheme.colorScheme.outline,
                        brush = Brush.verticalGradient(
                            listOf(bmaxTokens().card.copy(alpha = 0.9f), bmaxTokens().surfaceVariant.copy(alpha = 0.9f))
                        )
                    ) {
                        Text(text = "Total Terkumpul", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp))
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Rp %,d".format(totalCollectedInCat).replace(',', '.'),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, color = bmaxTokens().success, fontSize = 13.sp)
                        )
                    }

                    ElectricGlassCard(
                        modifier = Modifier.weight(1f),
                        borderColor = MaterialTheme.colorScheme.outline,
                        brush = Brush.verticalGradient(
                            listOf(bmaxTokens().card.copy(alpha = 0.9f), bmaxTokens().surfaceVariant.copy(alpha = 0.9f))
                        )
                    ) {
                        Text(text = "Rata-rata CR", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp))
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "%.1f%%".format(avgCr),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary, fontSize = 13.sp)
                        )
                    }
                }
            }

            // List of Ranking Cards
            items(filteredRankings) { item ->
                // Sorot baris milik akun login (per ULP) supaya biller langsung menemukan
                // posisinya di daftar leaderboard.
                val mine = isBiller && isMineRow(item.name, item.username)
                DetailedRankingCard(item = item, isMine = mine)
            }
        }
    }
}

@Composable
private fun DetailedRankingCard(item: BillerBillingRanking, isMine: Boolean = false) {
    val (rankBorder, rankBg, rankText, badgeIcon) = when (item.rank) {
        1 -> Quad(bmaxTokens().medalGold, bmaxTokens().medalGold.copy(alpha = 0.2f), bmaxTokens().medalGold, "🥇")
        2 -> Quad(bmaxTokens().medalSilver, bmaxTokens().medalSilver.copy(alpha = 0.2f), MaterialTheme.colorScheme.onSurfaceVariant, "🥈")
        3 -> Quad(bmaxTokens().medalBronze, bmaxTokens().medalBronze.copy(alpha = 0.2f), bmaxTokens().medalBronze, "🥉")
        else -> Quad(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f), MaterialTheme.colorScheme.outline.copy(alpha = 0.12f), MaterialTheme.colorScheme.secondary, "#${item.rank}")
    }

    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ranking_card_item_${item.rank}"),
        borderColor = if (isMine) MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f) else rankBorder,
        brush = Brush.verticalGradient(
            listOf(
                bmaxTokens().card,
                bmaxTokens().surfaceVariant
            )
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(rankBg)
                    .border(1.5.dp, rankBorder.copy(alpha = 0.8f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeIcon,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Black,
                        color = rankText,
                        fontSize = if (item.rank <= 3) 18.sp else 13.sp
                    )
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 14.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isMine) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f))
                                .border(
                                    0.8.dp,
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f),
                                    RoundedCornerShape(6.dp)
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "SAYA",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 9.sp
                                )
                            )
                        }
                    }
                }

                Text(
                    text = "${item.ulpName.ifBlank { "-" }} • @${item.username}",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.sp
                    )
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "%.1f%%".format(item.paymentRatePct),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Black,
                        color = if (item.rank == 1) bmaxTokens().medalGold else MaterialTheme.colorScheme.secondary,
                        fontSize = 14.sp
                    )
                )
                Text(
                    text = "Payment Rate",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = bmaxTokens().success,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), thickness = 0.8.dp)
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(text = "Total RPTAG:", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp))
                Text(
                    text = "Rp %,d".format(item.totalAmount).replace(',', '.'),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.sp
                    )
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text = "Lunas / Tagihan:", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp))
                Text(
                    text = "${"%,d".format(item.paidCount).replace(',', '.')} / ${"%,d".format(item.billingCount).replace(',', '.')}",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.sp
                    )
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(text = "Belum Bayar:", style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp))
                Text(
                    text = "%,d".format(item.unpaidCount).replace(',', '.'),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = bmaxTokens().danger,
                        fontSize = 11.sp
                    )
                )
            }
        }
    }
}

/**
 * Kartu "PERINGKAT SAYA": posisi akun login pada peringkat berbasis tagihan (RPC yang sama
 * dengan daftar leaderboard). Semua angka dari database; tidak ada perhitungan tandingan.
 * Bila cadangan RLS hanya memuat baris sendiri, nomor peringkat disembunyikan agar tidak
 * menyesatkan, sementara capaian (tagihan lunas, rasio pembayaran, nominal) tetap tampil.
 */
@Composable
private fun PeringkatSayaCard(
    isBiller: Boolean,
    isLoading: Boolean,
    hasError: Boolean,
    period: String,
    myRow: BillerBillingRanking?,
    rankReliable: Boolean,
    rankRowCount: Int,
    serverRank: MyBillerRank?,
    onRefresh: () -> Unit
) {
    // Prioritas angka peringkat:
    // 1) serverRank  = posisi akun terhadap SELURUH biller (RPC read-only phase_61) — paling sah;
    // 2) rankReliable= daftar ranking memuat lebih dari satu biller (nomor peringkat sah);
    // 3) selain itu nomor peringkat TIDAK ditampilkan (menghindari "#1" palsu), capaian tetap tampil.
    val displayRank: Int? = when {
        serverRank != null && serverRank.rank > 0 -> serverRank.rank
        rankReliable && myRow != null && myRow.rank > 0 -> myRow.rank
        else -> null
    }
    val displayTotalBillers: Int = serverRank?.totalBillers ?: rankRowCount
    val achievements = serverRank ?: myRow?.let {
        MyBillerRank(
            rank = it.rank,
            totalBillers = rankRowCount,
            billingCount = it.billingCount,
            paidCount = it.paidCount,
            unpaidCount = it.unpaidCount,
            paymentRatePct = it.paymentRatePct,
            totalRptag = it.totalAmount,
            paidRptag = it.paidAmount,
            unpaidRptag = it.unpaidAmount
        )
    }
    val accent = MaterialTheme.colorScheme.secondary
    ElectricGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ranking_saya_card"),
        borderColor = accent.copy(alpha = 0.45f),
        brush = Brush.verticalGradient(
            listOf(
                accent.copy(alpha = 0.12f),
                bmaxTokens().surfaceVariant.copy(alpha = 0.9f)
            )
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Person,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "PERINGKAT SAYA",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Black,
                        color = accent,
                        letterSpacing = 0.8.sp
                    ),
                    maxLines = 1
                )
                Text(
                    text = "Peringkat berbasis tagihan • periode ${period.ifBlank { "-" }}",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    ),
                    maxLines = 1
                )
            }
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.size(30.dp).testTag("btn_refresh_peringkat_saya")
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Muat ulang peringkat",
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        when {
            isLoading && achievements == null -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = accent
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Memuat peringkat dari server…",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    )
                }
            }
            achievements == null -> {
                Text(
                    text = if (hasError) {
                        "Peringkat belum bisa dimuat dari server. Periksa koneksi lalu ketuk muat ulang."
                    } else if (isBiller) {
                        "Baris peringkat akun ini belum tersedia pada periode berjalan."
                    } else {
                        "Peringkat per akun biller belum tersedia pada periode berjalan."
                    },
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                )
            }
            else -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.18f))
                            .border(1.4.dp, accent.copy(alpha = 0.6f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = displayRank?.let { "#$it" } ?: "—",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Black,
                                color = accent,
                                fontSize = 16.sp
                            )
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = myRow?.name.orEmpty().ifBlank { myRow?.username.orEmpty() },
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 14.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (displayRank == null) {
                                "Nomor peringkat belum tersedia dari server"
                            } else {
                                "Peringkat $displayRank dari $displayTotalBillers biller periode ini"
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            ),
                            maxLines = 1
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "%.1f%%".format(achievements.paymentRatePct),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Black,
                                color = bmaxTokens().success,
                                fontSize = 15.sp
                            )
                        )
                        Text(
                            text = "rasio bayar",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 9.sp
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                    thickness = 0.8.dp
                )
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Tagihan Lunas",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                        )
                        Text(
                            text = "${achievements.paidCount} / ${achievements.billingCount}",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp
                            )
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "Belum Bayar",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                        )
                        Text(
                            text = "${achievements.unpaidCount}",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = bmaxTokens().danger,
                                fontSize = 12.sp
                            )
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "Nominal RPTAG",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                        )
                        Text(
                            text = "Rp %,d".format(achievements.totalRptag).replace(',', '.'),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = accent,
                                fontSize = 12.sp
                            )
                        )
                    }
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)


