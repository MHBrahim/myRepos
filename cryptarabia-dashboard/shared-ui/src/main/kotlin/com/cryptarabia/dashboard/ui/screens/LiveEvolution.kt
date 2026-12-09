package com.cryptarabia.dashboard.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cryptarabia.dashboard.core.analytics.Fmt
import com.cryptarabia.dashboard.core.analytics.LiveTracker
import com.cryptarabia.dashboard.core.model.ItemCounts
import com.cryptarabia.dashboard.core.model.Snapshot
import com.cryptarabia.dashboard.core.model.VideoStats
import com.cryptarabia.dashboard.ui.charts.ChartSeries
import com.cryptarabia.dashboard.ui.charts.LineChart
import com.cryptarabia.dashboard.ui.charts.Sparkline
import com.cryptarabia.dashboard.ui.theme.LocalViz
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The counters a live chart can show. */
enum class LiveMetric(val label: String, val pick: (ItemCounts) -> Double?) {
    VIEWS("Vues", { it.views }),
    INTERACTIONS("Interactions", { it.interactions }),
    REACTIONS("Réactions", { it.reactions }),
    COMMENTS("Commentaires", { it.comments }),
    SHARES("Partages", { it.shares }),
}

/** Exact integers on live axes, where values move by a few units. */
fun fmtExact(v: Double): String = String.format(Locale.FRANCE, "%,.0f", v)

private val hourFmt = SimpleDateFormat("HH:mm", Locale.FRANCE)

/** Axis labels: time only for short spans, date + time beyond 20 h. */
fun liveXFormatter(points: List<Long>): (Long) -> String {
    val span = (points.maxOrNull() ?: 0L) - (points.minOrNull() ?: 0L)
    return if (span > 20 * 3_600_000L) { t -> fmtDateTime(t) } else { t -> hourFmt.format(Date(t)) }
}

/**
 * Live evolution of one post or video: one small chart per counter (each with its own scale),
 * built from the readings taken at every refresh.
 */
@Composable
fun LiveEvolutionCard(history: List<Snapshot>, itemId: String, refreshSeconds: Int) {
    val series = LiveTracker.itemSeries(history, itemId)
    val gain = LiveTracker.itemGain(history, itemId)
    SectionCard(
        "Évolution en direct",
        subtitle = if (series.size < 2) "Les courbes apparaissent après 2 relevés (un toutes les ${refreshSeconds} s environ)."
        else "${series.size} relevés depuis ${fmtDateTime(series.first().first)} · glissez pour lire",
    ) {
        if (series.size < 2) return@SectionCard
        val fx = liveXFormatter(series.map { it.first })
        val viz = LocalViz.current
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            listOf(LiveMetric.VIEWS, LiveMetric.REACTIONS, LiveMetric.COMMENTS, LiveMetric.SHARES).forEach { m ->
                val pts = series.mapNotNull { (t, c) -> m.pick(c)?.let { t to it } }
                if (pts.size < 2) return@forEach
                val g = gain?.let(m.pick)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(m.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${Fmt.compact(pts.last().second)}" + (g?.let { "  ·  +${Fmt.compact(it)} sur 1 h" } ?: ""),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LineChart(
                    listOf(ChartSeries(m.label, viz.series1, pts)),
                    height = 110, zeroBased = false, formatValue = ::fmtExact, formatX = fx,
                )
            }
        }
    }
}

/** One-line live gain + sparkline for list rows. */
@Composable
fun LiveGainLine(history: List<Snapshot>, itemId: String, modifier: Modifier = Modifier) {
    val series = LiveTracker.itemSeries(history, itemId)
    if (series.size < 2) return
    val gain = LiveTracker.itemGain(history, itemId) ?: return
    val viz = LocalViz.current
    Row(modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val txt = buildList {
            gain.views?.takeIf { it > 0 }?.let { add("+${Fmt.compact(it)} vues") }
            if (gain.interactions > 0) add("+${Fmt.compact(gain.interactions)} interactions")
        }.joinToString(" · ").ifEmpty { "stable" } + " (1 h)"
        Text(txt, style = MaterialTheme.typography.labelSmall, color = if (txt.startsWith("+")) viz.good else MaterialTheme.colorScheme.onSurfaceVariant)
        val values = series.map { it.second.views ?: it.second.interactions }
        Sparkline(values, viz.series1, Modifier.height(14.dp).fillMaxWidth(0.5f))
    }
}

/**
 * Compare the latest publications live: one line per item (max 3, fixed colors), chosen counter.
 */
@Composable
fun LiveCompareCard(history: List<Snapshot>, items: List<Pair<String, String>>) {
    var metric by rememberSaveable { mutableStateOf(LiveMetric.VIEWS) }
    val viz = LocalViz.current
    val colors = listOf(viz.series1, viz.series2, viz.series3)
    val series = items.take(3).mapIndexedNotNull { i, (id, title) ->
        val pts = LiveTracker.itemSeries(history, id).mapNotNull { (t, c) -> metric.pick(c)?.let { t to it } }
        if (pts.size < 2) null else ChartSeries(title.take(22), colors[i], pts)
    }
    SectionCard("Évolution en direct des dernières publications", subtitle = "Valeur cumulée à chaque relevé · glissez pour comparer") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LiveMetric.entries.forEach { m -> FilterChip(metric == m, { metric = m }, label = { Text(m.label) }) }
        }
        Spacer(Modifier.height(8.dp))
        if (series.isEmpty()) {
            Text("Les courbes apparaissent après 2 relevés.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            LineChart(series, zeroBased = false, formatValue = ::fmtExact, formatX = liveXFormatter(series.flatMap { s -> s.points.map { it.first } }))
        }
    }
}

/** Time windows offered on live charts. */
private enum class LiveWindow(val label: String, val millis: Long) {
    H1("1 h", 3_600_000L), H6("6 h", 6 * 3_600_000L), H24("24 h", 24 * 3_600_000L), H48("48 h", 48 * 3_600_000L), ALL("Tout", Long.MAX_VALUE),
}

/**
 * One live views curve per reel (each with its own scale), newest reel first.
 * Tap a reel to open its detail page.
 */
@Composable
fun ReelsLiveCard(history: List<Snapshot>, reels: List<VideoStats>, refreshSeconds: Int, onOpen: (String) -> Unit) {
    var window by rememberSaveable { mutableStateOf(LiveWindow.H6) }
    val viz = LocalViz.current
    val latest = history.maxOfOrNull { it.timeMillis } ?: 0L
    SectionCard(
        "Vues en direct par reel",
        subtitle = "Lectures cumulées à chaque relevé (environ toutes les $refreshSeconds s) · touchez un reel pour le détail",
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LiveWindow.entries.forEach { w -> FilterChip(window == w, { window = w }, label = { Text(w.label) }) }
        }
        Spacer(Modifier.height(4.dp))
        if (reels.isEmpty()) {
            Text("Aucun reel trouvé pour l'instant.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        reels.forEachIndexed { i, reel ->
            if (i > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
            val all = LiveTracker.itemSeries(history, reel.id).mapNotNull { (t, c) -> c.views?.let { t to it } }
            val from = if (window == LiveWindow.ALL) Long.MIN_VALUE else latest - window.millis
            val pts = all.filter { it.first >= from }
            val gained = if (pts.size >= 2) (pts.last().second - pts.first().second).coerceAtLeast(0.0) else null
            val hours = if (pts.size >= 2) (pts.last().first - pts.first().first) / 3_600_000.0 else 0.0
            Column(Modifier.fillMaxWidth().clickable { onOpen(reel.id) }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        reel.title.ifBlank { reel.description }.ifBlank { "Reel du ${fmtDateTime(reel.createdTimeMillis)}" }.take(48),
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    Text(
                        fmtExact(all.lastOrNull()?.second ?: reel.views) + " vues",
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    "Publié ${fmtAgo(reel.createdTimeMillis)}" + (gained?.let { g ->
                        "  ·  +${fmtExact(g)} sur ${window.label.takeIf { window != LiveWindow.ALL } ?: "la période"}" +
                            (if (hours >= 0.25) "  ·  ${Fmt.compact(g / hours)}/h" else "")
                    } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = if ((gained ?: 0.0) > 0) viz.good else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                if (pts.size >= 2) {
                    LineChart(
                        listOf(ChartSeries("Vues", viz.series1, pts)),
                        height = 90, zeroBased = false, formatValue = ::fmtExact, formatX = liveXFormatter(pts.map { it.first }),
                    )
                } else {
                    Text(
                        "La courbe apparaît après 2 relevés sur cette période.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
