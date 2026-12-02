package com.cryptarabia.dashboard.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cryptarabia.dashboard.DashboardState
import com.cryptarabia.dashboard.core.analytics.Category
import com.cryptarabia.dashboard.core.analytics.Fmt
import com.cryptarabia.dashboard.core.analytics.Recommendation
import com.cryptarabia.dashboard.ui.charts.Bar
import com.cryptarabia.dashboard.ui.charts.BarChart
import com.cryptarabia.dashboard.ui.charts.Heatmap
import com.cryptarabia.dashboard.ui.charts.RetentionChart

@Composable
fun AnalysisScreen(state: DashboardState, onOpenVideo: (String) -> Unit) {
    val report = state.report
    var category by rememberSaveable { mutableStateOf<Category?>(null) }
    if (report == null) {
        Text(if (state.refreshing) "Analyse en cours…" else "Pas encore de données à analyser.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val cats = report.recommendations.map { it.category }.distinct()
    val recs = report.recommendations.filter { category == null || it.category == category }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Conclusions et actions", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Basé sur ${report.sampleSize} publications · recalculé à ${fmtClock(report.generatedAtMillis)}. Chaque conclusion indique ses chiffres et sa taille d'échantillon.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = category == null, onClick = { category = null }, label = { Text("Tout (${report.recommendations.size})") })
                cats.forEach { c -> FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c.label) }) }
            }
        }
        items(recs, key = { it.id }) { r -> RecommendationCard(r, state, onOpenVideo) }
        if (recs.isEmpty()) item { Text("Aucune conclusion pour l'instant : il faut plus de publications.", color = MaterialTheme.colorScheme.onSurfaceVariant) }

        item {
            SectionCard("Quand publier", subtitle = "Vues relatives à la médiane du format, par jour et heure de publication (heure du téléphone) · touchez une case") {
                Heatmap(report.heatmap)
            }
        }
        val buckets = report.lengthBuckets.filter { it.count > 0 }
        if (buckets.isNotEmpty()) item {
            val best = buckets.indices.maxByOrNull { buckets[it].medianViews ?: 0.0 }
            SectionCard("Vues médianes selon la durée", subtitle = "Touchez une barre pour le détail") {
                BarChart(
                    buckets.map { Bar(it.label, it.medianViews ?: 0.0, "n=${it.count} · complétion ${Fmt.pct(it.medianCompletion, 0)} · regardé ${Fmt.pct(it.medianWatchRatio, 0)}") },
                    highlightIndex = best, formatValue = { Fmt.compact(it) },
                )
            }
        }
        if (report.formats.size >= 2) item {
            SectionCard("Vues médianes par format") {
                BarChart(
                    report.formats.map { Bar(it.format.label, it.medianViews ?: 0.0, "n=${it.count} · engagement ${Fmt.pct(it.medianEngagement, 2)}") },
                    highlightIndex = 0, formatValue = { Fmt.compact(it) },
                )
            }
        }
        report.medianRetentionCurve?.let { curve ->
            val len = state.videos.filter { it.retention != null }.map { it.lengthSec }.sorted().let { if (it.isEmpty()) 60.0 else it[it.size / 2] }
            item {
                SectionCard(
                    "Rétention type de vos vidéos",
                    subtitle = "Médiane de toutes vos courbes · accroche à 3 s : ${Fmt.pct(report.medianHook3s, 0)}",
                ) { RetentionChart(curve, len, dropOffPosition = report.medianDropOffPosition) }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun RecommendationCard(r: Recommendation, state: DashboardState, onOpenVideo: (String) -> Unit) {
    val st = priorityStyle(r.priority)
    var expanded by rememberSaveable(r.id) { mutableStateOf(r.priority.ordinal <= 1) }
    Card(Modifier.fillMaxWidth().clickable { expanded = !expanded }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(st.icon, null, tint = st.color, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("${r.priority.label} · ${r.category.label}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(4.dp))
            Text(r.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                Text("Constat", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(r.finding, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                Text("Action", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(r.action, style = MaterialTheme.typography.bodySmall)
                val related = r.relatedVideoIds.mapNotNull { id -> state.videos.firstOrNull { it.id == id } }
                related.forEach { v ->
                    TextButton(onClick = { onOpenVideo(v.id) }) { Text("Voir : ${v.displayTitle.take(40)}", maxLines = 1) }
                }
            }
        }
    }
}
