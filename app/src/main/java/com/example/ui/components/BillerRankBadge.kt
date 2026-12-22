package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.BillerBillingRanking
import com.example.data.repository.MyBillerRank
import com.example.data.repository.UserRole
import com.example.data.repository.UserSession
import com.example.ui.theme.bmaxTokens

/**
 * Peringkat biller yang login dari SUMBER SERVER YANG SAMA untuk dashboard dan Pengaturan:
 *   1. RPC `app_get_my_biller_rank` (paling otoritatif untuk akun sendiri), lalu
 *   2. baris ranking periode aktif — hanya bila daftar benar-benar memuat lebih dari satu
 *      biller (fallback RLS satu baris selalu berperingkat 1 dan tidak boleh dipakai).
 * Nilai 0 = peringkat belum tersedia; UI menampilkan "—" dan tidak mengarang #1.
 */
fun resolveBillerRank(
    user: UserSession,
    rankings: List<BillerBillingRanking>,
    serverRank: MyBillerRank?
): Int {
    if (user.role != UserRole.BILLER) return 0
    val ownRow = rankings.firstOrNull { row ->
        row.name.trim().equals(user.name.trim(), ignoreCase = true) ||
            row.username.trim().equals(user.id.trim(), ignoreCase = true)
    }
    val listRank = ownRow?.rank?.takeIf { it > 0 && rankings.size > 1 }
    return serverRank?.rank?.takeIf { it > 0 } ?: listRank ?: 0
}

/**
 * Badge medali peringkat biller: emas/perak/perunggu untuk posisi 1–3, nomor peringkat untuk
 * posisi lain, dan "—" bila server belum menyediakan peringkat.
 */
@Composable
fun BillerRankBadge(
    rank: Int,
    modifier: Modifier = Modifier,
    testTag: String = "biller_rank_badge"
) {
    val tokens = bmaxTokens()
    val badgeColor = when (rank) {
        1 -> tokens.medalGold
        2 -> tokens.medalSilver
        3 -> tokens.medalBronze
        else -> MaterialTheme.colorScheme.secondary
    }
    val medal = when (rank) {
        1 -> "🥇"
        2 -> "🥈"
        3 -> "🥉"
        else -> null
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.testTag(testTag)
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(badgeColor.copy(alpha = 0.16f))
                .border(1.4.dp, badgeColor.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (medal != null) {
                Text(
                    text = medal,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 19.sp)
                )
            } else {
                Text(
                    text = if (rank > 0) "#$rank" else "—",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Black,
                        color = badgeColor,
                        fontSize = 12.sp
                    ),
                    maxLines = 1
                )
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = if (rank > 0) "RANK" else "RANK —",
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
                fontSize = 8.sp,
                letterSpacing = 0.4.sp
            ),
            maxLines = 1
        )
    }
}