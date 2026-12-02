package com.cryptarabia.dashboard.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cryptarabia.dashboard.core.analytics.Fmt
import com.cryptarabia.dashboard.core.analytics.Kpi
import com.cryptarabia.dashboard.core.analytics.KpiUnit
import com.cryptarabia.dashboard.core.analytics.Priority
import com.cryptarabia.dashboard.ui.charts.Sparkline
import com.cryptarabia.dashboard.ui.theme.LocalViz
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SectionCard(title: String, modifier: Modifier = Modifier, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

fun formatKpi(v: Double?, unit: KpiUnit): String = when (unit) {
    KpiUnit.COUNT -> Fmt.compact(v)
    KpiUnit.HOURS -> if (v == null) "—" else Fmt.compact(v) + " h"
    KpiUnit.PERCENT -> Fmt.pct(v)
}

/** Change badge: icon + signed text, colored by whether the change is good. */
@Composable
fun DeltaBadge(change: Double?, higherIsBetter: Boolean = true, suffix: String = "vs 7 j préc.") {
    if (change == null) return
    val viz = LocalViz.current
    val good = (change >= 0) == higherIsBetter
    val color = if (kotlin.math.abs(change) < 0.02) MaterialTheme.colorScheme.onSurfaceVariant else if (good) viz.good else viz.critical
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (change >= 0) Icons.AutoMirrored.Filled.TrendingUp else Icons.AutoMirrored.Filled.TrendingDown,
            contentDescription = if (good) "en amélioration" else "en dégradation",
            tint = color, modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(3.dp))
        Text("${Fmt.signedPct(change)} $suffix", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun KpiTile(kpi: Kpi, modifier: Modifier = Modifier, spark: List<Double>? = null) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp)) {
            Text(kpi.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            Spacer(Modifier.height(4.dp))
            Text(formatKpi(kpi.value, kpi.unit), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            DeltaBadge(kpi.change, kpi.higherIsBetter, if (kpi.key.startsWith("vid_")) "vs 5 préc." else "vs 7 j préc.")
            spark?.let { Sparkline(it, LocalViz.current.series1, Modifier.fillMaxWidth().height(28.dp).padding(top = 6.dp)) }
        }
    }
}

/** Tile grid: 2 columns on a phone, 4 on a wide window. */
@Composable
fun <T> TwoColumnGrid(items: List<T>, tile: @Composable (T, Modifier) -> Unit) {
    BoxWithConstraints {
        val cols = if (maxWidth >= 640.dp) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items.chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { tile(it, Modifier.weight(1f)) }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

data class PriorityStyle(val icon: ImageVector, val color: Color)

@Composable
fun priorityStyle(p: Priority): PriorityStyle {
    val viz = LocalViz.current
    return when (p) {
        Priority.CRITICAL -> PriorityStyle(Icons.Filled.Error, viz.critical)
        Priority.HIGH -> PriorityStyle(Icons.Filled.PriorityHigh, viz.serious)
        Priority.OPPORTUNITY -> PriorityStyle(Icons.Filled.Lightbulb, viz.good)
        Priority.INFO -> PriorityStyle(Icons.Filled.Info, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val dayFmt = SimpleDateFormat("d MMM", Locale.FRANCE)
private val dateTimeFmt = SimpleDateFormat("d MMM HH:mm", Locale.FRANCE)
private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.FRANCE)

fun fmtDay(millis: Long): String = dayFmt.format(Date(millis))
fun fmtDateTime(millis: Long): String = dateTimeFmt.format(Date(millis))
fun fmtClock(millis: Long): String = timeFmt.format(Date(millis))

fun fmtAgo(millis: Long, now: Long = System.currentTimeMillis()): String {
    val m = (now - millis) / 60_000
    return when {
        m < 1 -> "à l'instant"
        m < 60 -> "il y a $m min"
        m < 24 * 60 -> "il y a ${m / 60} h"
        else -> "il y a ${m / 1440} j"
    }
}
