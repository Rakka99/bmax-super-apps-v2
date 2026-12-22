package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.BmaxRepository
import com.example.data.repository.BroadcastNotice
import kotlinx.coroutines.delay

/** Lama kartu broadcast bertahan sebelum menutup sendiri (pesan tetap tersimpan di inbox). */
private const val BROADCAST_OVERLAY_AUTO_DISMISS_MS = 12_000L

/**
 * Host overlay broadcast di root navigasi aplikasi. Hanya menampilkan pesan yang datang saat
 * aplikasi terbuka; bila aplikasi di latar belakang, jalur repository menerbitkan notifikasi
 * Android (lihat BroadcastNotifier) dan pesan tetap masuk inbox.
 */
@Composable
fun BroadcastOverlayHost(
    repository: BmaxRepository,
    enabled: Boolean,
    onOpenInbox: (notificationId: String) -> Unit
) {
    val notices by repository.broadcastNotices.collectAsState()
    val notice = notices.firstOrNull()
    var displayed by remember { mutableStateOf<BroadcastNotice?>(null) }

    LaunchedEffect(notice?.notificationId) {
        val active = notice ?: return@LaunchedEffect
        displayed = active
        delay(BROADCAST_OVERLAY_AUTO_DISMISS_MS)
        // Auto-dismiss hanya menutup kartu; status baca belum berubah sampai inbox dibuka.
        repository.dismissBroadcastNotice(active.notificationId)
    }

    AnimatedVisibility(
        visible = enabled && notice != null,
        enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        displayed?.let { active ->
            BroadcastOverlayCard(
                notice = active,
                onDismiss = { repository.dismissBroadcastNotice(active.notificationId) },
                onRead = {
                    repository.dismissBroadcastNotice(active.notificationId)
                    onOpenInbox(active.notificationId)
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BroadcastOverlayCard(
    notice: BroadcastNotice,
    onDismiss: () -> Unit,
    onRead: () -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    val accent = Brush.linearGradient(
        listOf(
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.primary
        )
    )

    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        shape = shape,
        tonalElevation = 8.dp,
        shadowElevation = 18.dp,
        border = androidx.compose.foundation.BorderStroke(1.5.dp, accent),
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 18.dp,
                shape = shape,
                spotColor = MaterialTheme.colorScheme.secondary
            )
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Campaign,
                        contentDescription = "Broadcast",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(21.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "BROADCAST",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Black,
                                fontSize = 9.sp,
                                letterSpacing = 1.4.sp
                            )
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Pesan resmi",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 9.sp
                            )
                        )
                    }
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = notice.title,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Tutup broadcast",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(9.dp))

            // Pesan berjalan (marquee) satu baris: pesan panjang tetap terbaca tanpa
            // memperbesar kartu mengambang.
            Text(
                text = notice.message,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = Modifier
                    .fillMaxWidth()
                    .basicMarquee(iterations = Int.MAX_VALUE)
            )

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Tutup", fontSize = 11.sp)
                }
                TextButton(onClick = onRead) {
                    Text(
                        text = "Baca",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Icon(
                        imageVector = Icons.Outlined.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}
