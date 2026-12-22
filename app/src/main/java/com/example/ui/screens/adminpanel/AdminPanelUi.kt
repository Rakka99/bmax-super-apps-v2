package com.example.ui.screens.adminpanel

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.util.admin.AdminActivityEvent
import com.example.util.admin.AdminUiFormat
import com.example.util.admin.AdminSystemHealth
import java.util.Locale

/** Warna aksen panel (Material 3 + identitas Bmax blue). */
object AdminUi {
    val Blue = Color(0xFF1E77FF)
    val BlueDark = Color(0xFF0B5AD9)
    val Green = Color(0xFF22C55E)
    val Red = Color(0xFFEF4444)
    val Orange = Color(0xFFF97316)
    val Amber = Color(0xFFEAB308)
    val Gray = Color(0xFF9CA3AF)
    val Sky = Color(0xFF38BDF8)
    val Violet = Color(0xFF7C4DFF)

    /** Format uang dipusatkan di modul murni [AdminUiFormat] (satu sumber aturan, dapat diuji). */
    fun rupiah(amount: Long): String = AdminUiFormat.rupiah(amount)

    fun compact(amount: Long): String = AdminUiFormat.compact(amount)

    private val clockFormat = java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    /** Jam HH:mm:ss untuk feed aktivitas. */
    fun clock(ms: Long): String = clockFormat.format(java.util.Date(ms))

    fun statusColor(status: String): Color = when (status.uppercase(Locale.ROOT)) {
        "LUNAS", "PAID", "SUCCESS", "SUCCESSFUL", "SYNCED", "ONLINE", "CONNECTED", "HEALTHY", "RUNNING", "NORMAL" -> Green
        "UNPAID", "FAILED", "ERROR", "DEAD", "CRITICAL" -> Red
        "KOREKTIF", "PENDING", "WARNING", "STALE", "TIMEOUT", "RETRY", "DEGRADED" -> Amber
        "IRISAN", "PROCESSING" -> Orange
        "PREVENTIF", "QUEUED", "SKIPPED" -> Sky
        else -> Gray
    }
}

/** Badge status berwarna (§8). */
@Composable
fun AdminStatusBadge(status: String, modifier: Modifier = Modifier) {
    val color = AdminUi.statusColor(status)
    Box(
        modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 3.dp)
    ) {
        Text(status, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Kartu KPI dashboard (§2). */
@Composable
fun AdminKpiCard(
    title: String,
    value: String,
    detail: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(title, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = accent)
            Spacer(Modifier.height(4.dp))
            Text(detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Ring progress (sinkronisasi §26). */
@Composable
fun AdminProgressRing(
    percent: Double,
    label: String,
    sublabel: String,
    modifier: Modifier = Modifier,
    accent: Color = AdminUi.Blue
) {
    Box(modifier.size(120.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(120.dp)) {
            val stroke = Stroke(width = 12.dp.toPx(), cap = StrokeCap.Round)
            drawArc(
                color = accent.copy(alpha = 0.15f), startAngle = -90f, sweepAngle = 360f,
                useCenter = false, style = stroke
            )
            drawArc(
                color = accent, startAngle = -90f, sweepAngle = (percent.coerceIn(0.0, 100.0) * 3.6).toFloat(),
                useCenter = false, style = stroke
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(sublabel, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/** Bar horizontal mini untuk grafik kategorikal. */
@Composable
fun AdminBarRow(label: String, valueText: String, fraction: Double, color: Color) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
            Text(valueText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(3.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .background(color.copy(alpha = 0.15f), RoundedCornerShape(999.dp))
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction.coerceIn(0.0, 1.0).toFloat())
                    .height(6.dp)
                    .background(color, RoundedCornerShape(999.dp))
            )
        }
    }
}

/** Judul seksi halaman. */
@Composable
fun AdminSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier = modifier.padding(top = 18.dp, bottom = 8.dp),
        fontSize = 15.sp, fontWeight = FontWeight.Bold
    )
}

/** Kartu ringkas berisi konten kolom. */
@Composable
fun AdminCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(14.dp)) { content() }
    }
}

/** Chip filter pilihan tunggal. */
@Composable
fun AdminFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) AdminUi.Blue else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier
            .background(bg, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        Text(label, color = fg, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

/** Item feed aktivitas real-time (§6). */
@Composable
fun AdminActivityRow(event: AdminActivityEvent) {
    val dotColor = when (event.severity) {
        AdminActivityEvent.Severity.INFO -> AdminUi.Green
        AdminActivityEvent.Severity.WARNING -> AdminUi.Amber
        AdminActivityEvent.Severity.ERROR -> AdminUi.Red
        AdminActivityEvent.Severity.CRITICAL -> AdminUi.Red
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(8.dp).background(dotColor, CircleShape)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(event.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(event.detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            AdminUi.clock(event.timestampMs),
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Kartu komponen System Health (§7). */
@Composable
fun AdminHealthCard(component: AdminSystemHealth.Component, modifier: Modifier = Modifier) {
    val color = when (component.severity) {
        AdminActivityEvent.Severity.INFO -> AdminUi.Green
        AdminActivityEvent.Severity.WARNING -> AdminUi.Amber
        else -> AdminUi.Red
    }
    AdminCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(color, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(component.label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text(component.status, fontSize = 12.sp, color = color, fontWeight = FontWeight.Bold)
        }
        if (component.detail.isNotBlank() && component.detail != "-") {
            Spacer(Modifier.height(4.dp))
            Text(component.detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Baris label-nilai untuk halaman detail. */
@Composable
fun AdminDetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(140.dp))
        Text(value, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
    }
}
