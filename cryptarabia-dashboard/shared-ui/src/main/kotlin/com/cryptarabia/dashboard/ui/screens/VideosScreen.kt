package com.cryptarabia.dashboard.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import com.cryptarabia.dashboard.platform.rememberOpenUrl
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cryptarabia.dashboard.platform.RemoteImage
import com.cryptarabia.dashboard.DashboardState
import com.cryptarabia.dashboard.core.analytics.Fmt
import com.cryptarabia.dashboard.core.api.MetricCatalog
import com.cryptarabia.dashboard.core.model.VideoStats
import com.cryptarabia.dashboard.ui.charts.RankedBars
import com.cryptarabia.dashboard.ui.charts.RetentionChart
import com.cryptarabia.dashboard.ui.theme.LocalViz

private enum class VideoSort(val label: String) {
    RECENT("Récentes"), VIEWS("Vues"), VELOCITY("Vues/h"), HOOK("Accroche 3 s"), COMPLETION("Complétion"), ENGAGEMENT("Engagement"), SHARES("Partages")
}

private enum class VideoFilter(val label: String) { ALL("Tout"), REELS("Reels"), VIDEOS("Vidéos") }

@Composable
fun VideosScreen(state: DashboardState, onOpenVideo: (String) -> Unit) {
    var sort by rememberSaveable { mutableStateOf(VideoSort.RECENT) }
    var filter by rememberSaveable { mutableStateOf(VideoFilter.ALL) }
    val now = System.currentTimeMillis()
    val medianViews = state.videos.map { it.views }.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
    val list = state.videos
        .filter { when (filter) { VideoFilter.ALL -> true; VideoFilter.REELS -> it.isReel; VideoFilter.VIDEOS -> !it.isReel } }
        .sortedByDescending {
            when (sort) {
                VideoSort.RECENT -> it.createdTimeMillis.toDouble()
                VideoSort.VIEWS -> it.views
                VideoSort.VELOCITY -> state.live?.videoViewsPerHour?.get(it.id) ?: it.viewsPerHour(now)
                VideoSort.HOOK -> it.retentionAtSecond(3.0) ?: -1.0
                VideoSort.COMPLETION -> it.completionRate ?: -1.0
                VideoSort.ENGAGEMENT -> it.engagementRate ?: -1.0
                VideoSort.SHARES -> it.shares
            }
        }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VideoFilter.entries.forEach { f -> FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) }) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VideoSort.entries.forEach { s -> FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label) }) }
        }
        if (list.isEmpty()) {
            Text(
                if (state.refreshing) "Chargement des vidéos…" else "Aucune vidéo trouvée.",
                Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Spacer(Modifier.height(4.dp)) }
            items(list, key = { it.id }) { v -> VideoRow(v, medianViews, state.live?.videoViewsPerHour?.get(v.id), now, state) { onOpenVideo(v.id) } }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun VideoRow(v: VideoStats, medianViews: Double, liveVph: Double?, now: Long, state: DashboardState, onClick: () -> Unit) {
    val viz = LocalViz.current
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(10.dp)) {
            Box {
                RemoteImage(
                    url = v.thumbnailUrl,
                    modifier = Modifier.width(72.dp).height(96.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                    contentScale = ContentScale.Crop,
                )
                Text(
                    Fmt.duration(v.lengthSec), style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(MaterialTheme.colorScheme.background.copy(alpha = 0.75f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(v.displayTitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${v.format.label} · ${fmtDateTime(v.createdTimeMillis)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Metric("Vues", Fmt.compact(v.views))
                    Metric("3 s", Fmt.pct(v.retentionAtSecond(3.0), 0))
                    Metric("Complét.", Fmt.pct(v.completionRate, 0))
                    Metric("Engag.", Fmt.pct(v.engagementRate, 1))
                }
                Spacer(Modifier.height(4.dp))
                val ratio = if (medianViews > 0) v.views / medianViews else null
                val vph = liveVph ?: v.viewsPerHour(now)
                Text(
                    buildString {
                        ratio?.let { append(String.format(java.util.Locale.FRANCE, "%.1f× la médiane", it)) }
                        append(" · ${Fmt.compact(vph)} vues/h")
                        if (liveVph != null) append(" (direct)")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = when {
                        ratio != null && ratio >= 2 -> viz.good
                        ratio != null && ratio <= 0.4 -> viz.critical
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                LiveGainLine(state.history, v.id)
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Column {
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun VideoDetailScreen(state: DashboardState, videoId: String, onBack: () -> Unit) {
    val v = state.videos.firstOrNull { it.id == videoId }
    val openUrl = rememberOpenUrl()
    val viz = LocalViz.current
    val now = System.currentTimeMillis()
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") }
            Text("Détail vidéo", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            v?.permalink?.let { link ->
                IconButton(onClick = { openUrl(link) }) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, "Ouvrir dans Facebook")
                }
            }
        }
        if (v == null) {
            Text("Vidéo introuvable.", Modifier.padding(16.dp)); return@Column
        }
        val all = state.videos
        fun median(f: (VideoStats) -> Double?) = all.mapNotNull(f).sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row {
                    RemoteImage(
                        url = v.thumbnailUrl,
                        modifier = Modifier.width(96.dp).aspectRatio(0.75f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(v.displayTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("${v.format.label} · ${Fmt.duration(v.lengthSec)} · publiée le ${fmtDateTime(v.createdTimeMillis)} (${fmtAgo(v.createdTimeMillis, now)})", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                SectionCard("Performance vs vos autres vidéos", subtitle = "Valeur · médiane de vos ${all.size} dernières vidéos") {
                    CompareRow("Vues", Fmt.compact(v.views), Fmt.compact(median { it.views }))
                    CompareRow("Vues/heure (moyenne)", Fmt.compact(v.viewsPerHour(now)), Fmt.compact(median { it.viewsPerHour(now) }))
                    state.live?.videoViewsPerHour?.get(v.id)?.let { CompareRow("Vues/heure (en direct)", Fmt.compact(it), "—") }
                    CompareRow("Restent après 3 s", Fmt.pct(v.retentionAtSecond(3.0), 0), Fmt.pct(median { it.retentionAtSecond(3.0) }, 0))
                    CompareRow("Durée moyenne regardée", Fmt.duration(v.avgWatchSec), Fmt.duration(median { it.avgWatchSec }))
                    CompareRow("Part de la vidéo regardée", Fmt.pct(v.watchRatio, 0), Fmt.pct(median { it.watchRatio }, 0))
                    CompareRow("Taux de complétion", Fmt.pct(v.completionRate, 0), Fmt.pct(median { it.completionRate }, 0))
                    CompareRow("Taux d'engagement", Fmt.pct(v.engagementRate, 2), Fmt.pct(median { it.engagementRate }, 2))
                    CompareRow("Partages", Fmt.compact(v.shares), Fmt.compact(median { it.shares }))
                    CompareRow("Commentaires", Fmt.compact(v.comments), Fmt.compact(median { it.comments }))
                    CompareRow("Réactions", Fmt.compact(v.reactions), Fmt.compact(median { it.reactions }))
                    v.followersGained?.let { CompareRow("Abonnés gagnés", Fmt.compact(it), Fmt.compact(median { x -> x.followersGained })) }
                    v.totalWatchHours?.let { CompareRow("Temps total regardé", Fmt.compact(it) + " h", Fmt.compact(median { x -> x.totalWatchHours }) + " h") }
                }
            }
            item { LiveEvolutionCard(state.history, v.id, state.settings.refreshSeconds) }
            v.retention?.let { curve ->
                item {
                    SectionCard("Rétention de l'audience", subtitle = "Part des spectateurs encore là à chaque instant · glissez pour lire") {
                        RetentionChart(curve, v.lengthSec, reference = state.report?.medianRetentionCurve, dropOffPosition = biggestDrop(curve))
                        biggestDrop(curve)?.let { p ->
                            Text(
                                "Plus forte chute vers ${Fmt.duration(v.lengthSec * p)} (ligne rouge) : regardez ce passage et ajoutez une relance juste avant.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
            }
            val funnel = listOfNotNull(
                "Vues 3 s" to v.views,
                v.views10s?.let { "Vues 10 s" to it },
                v.views15s?.let { "Vues 15 s" to it },
                v.views30s?.let { "Vues 30 s" to it },
                v.completeViews?.let { "Vues complètes" to it },
            )
            if (funnel.size >= 2) item {
                SectionCard("Entonnoir de visionnage") { RankedBars(funnel, { Fmt.compact(it) + " · " + Fmt.pct(it / v.views, 0) }) }
            }
            v.distribution?.let { d ->
                item {
                    SectionCard("Origine des vues") {
                        RankedBars(d.entries.sortedByDescending { it.value }.map { (k, x) -> (if (k == "page_owned") "Depuis votre Page" else if (k == "shared") "Via des partages" else k) to x }, { Fmt.compact(it) })
                    }
                }
            }
            if (v.organicViews != null || v.paidViews != null) item {
                SectionCard("Organique vs payé") {
                    RankedBars(listOfNotNull(v.organicViews?.let { "Organique" to it }, v.paidViews?.let { "Payé" to it }), { Fmt.compact(it) })
                }
            }
            v.reactionsByType?.takeIf { it.isNotEmpty() }?.let { r ->
                item { SectionCard("Réactions par type") { RankedBars(r.entries.sortedByDescending { it.value }.map { reactionLabel(it.key) to it.value }, { Fmt.compact(it) }, viz.series2) } }
            }
            v.viewTimeByAgeGender?.takeIf { it.isNotEmpty() }?.let { m ->
                val total = m.values.sum()
                item { SectionCard("Temps de visionnage par âge et genre") { RankedBars(m.entries.sortedByDescending { it.value }.take(8).map { ageGender(it.key) to it.value / total }, { Fmt.pct(it, 0) }) } }
            }
            v.viewTimeByRegion?.takeIf { it.isNotEmpty() }?.let { m ->
                val total = m.values.sum()
                item { SectionCard("Temps de visionnage par région") { RankedBars(m.entries.sortedByDescending { it.value }.take(8).map { it.key to it.value / total }, { Fmt.pct(it, 0) }) } }
            }
            item {
                SectionCard("Toutes les métriques brutes", subtitle = "Telles que renvoyées par l'API Facebook") {
                    v.metrics.scalars.entries.sortedBy { it.key }.forEach { (k, x) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(MetricCatalog.videoLabels[k] ?: k, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Text(Fmt.compact(x), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    }
                    if (v.metrics.scalars.isEmpty()) Text("Aucune statistique disponible pour cette vidéo (droits read_insights ?).", style = MaterialTheme.typography.bodySmall)
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

private fun biggestDrop(c: List<Double>): Double? {
    if (c.size < 10) return null
    val start = (c.size * 0.1).toInt().coerceAtLeast(1)
    var worst = 0.0
    var at = -1
    for (i in start until c.size - 1) {
        val d = c[i] - c[i + 1]
        if (d > worst) { worst = d; at = i }
    }
    return if (at < 0 || worst < 0.03) null else at.toDouble() / (c.size - 1)
}

@Composable
private fun CompareRow(label: String, value: String, median: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, modifier = Modifier.width(90.dp))
        Text(median, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(80.dp))
    }
}

private fun reactionLabel(k: String) = when (k.uppercase()) {
    "LIKE", "REACTION_LIKE" -> "J'aime"; "LOVE", "REACTION_LOVE" -> "J'adore"; "WOW", "REACTION_WOW" -> "Wouah"
    "HAHA", "REACTION_HAHA" -> "Haha"; "SORRY", "SAD", "REACTION_SORRY" -> "Triste"; "ANGER", "ANGRY", "REACTION_ANGER" -> "Grrr"
    "SUPPORT", "CARE" -> "Solidaire"; else -> k
}

private fun ageGender(k: String): String {
    val p = k.split(".")
    if (p.size != 2) return k
    return (when (p[0]) { "M" -> "Hommes"; "F" -> "Femmes"; else -> "Autre" }) + " " + p[1]
}
