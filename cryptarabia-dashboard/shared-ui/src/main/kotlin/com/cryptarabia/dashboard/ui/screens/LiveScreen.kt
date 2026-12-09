package com.cryptarabia.dashboard.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cryptarabia.dashboard.platform.RemoteImage
import com.cryptarabia.dashboard.DashboardState
import com.cryptarabia.dashboard.core.analytics.Fmt
import com.cryptarabia.dashboard.core.analytics.Priority
import com.cryptarabia.dashboard.core.api.MetricCatalog
import com.cryptarabia.dashboard.ui.charts.ChartSeries
import com.cryptarabia.dashboard.ui.charts.LineChart
import com.cryptarabia.dashboard.ui.theme.LocalViz

@Composable
fun LiveScreen(state: DashboardState, onRefresh: () -> Unit, onOpenVideo: (String) -> Unit, onOpenAnalysis: () -> Unit, onDismissError: () -> Unit) {
    val viz = LocalViz.current
    val now = System.currentTimeMillis()
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(Modifier.height(8.dp)) }
        item { Header(state, onRefresh) }
        state.error?.let { err ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = (if (state.pausedUntilMillis != null) viz.warning else viz.critical).copy(alpha = 0.15f))) {
                    Column(Modifier.padding(12.dp)) {
                        Text(err, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onDismissError) { Text("OK") }
                    }
                }
            }
        }
        item { FollowersCard(state) }

        val urgent = state.report?.recommendations?.filter { it.priority == Priority.CRITICAL || it.priority == Priority.HIGH }.orEmpty()
        if (urgent.isNotEmpty()) {
            item {
                SectionCard("À faire maintenant", subtitle = "${urgent.size} action(s) prioritaire(s)") {
                    urgent.take(3).forEach { r ->
                        val st = priorityStyle(r.priority)
                        Row(Modifier.fillMaxWidth().clickable(onClick = onOpenAnalysis).padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
                            Icon(st.icon, r.priority.label, tint = st.color, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(r.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(r.action, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    TextButton(onClick = onOpenAnalysis) { Text("Toutes les recommandations") }
                }
            }
        }

        item { LiveVideos(state, now, onOpenVideo) }
        val reels = state.videos.filter { it.isReel }.sortedByDescending { it.createdTimeMillis }.take(com.cryptarabia.dashboard.AppServices.LIVE_ITEMS)
        if (reels.isNotEmpty()) item { ReelsLiveCard(state.history, reels, state.settings.refreshSeconds, onOpenVideo) }

        val latest = (state.posts.map { Triple(it.id, it.message.ifBlank { it.format.label }, it.createdTimeMillis) } +
            state.videos.map { Triple(it.id, it.displayTitle, it.createdTimeMillis) })
            .distinctBy { it.first }.sortedByDescending { it.third }
            .filter { e -> state.history.lastOrNull()?.items?.containsKey(e.first) == true }
            .take(3).map { it.first to it.second }
        if (latest.isNotEmpty()) item { LiveCompareCard(state.history, latest) }

        val kpis = state.report?.kpis.orEmpty()
        if (kpis.isNotEmpty()) {
            item {
                TwoColumnGrid(kpis) { k, m ->
                    val spark = state.insights?.get(k.key)?.points?.takeLast(28)?.map { it.value }
                    KpiTile(k, m, spark)
                }
            }
        }

        state.insights?.let { ins ->
            val views = ins[MetricCatalog.VIEWS]
            val videoViews = ins[MetricCatalog.VIDEO_VIEWS]
            val s = listOfNotNull(
                views?.let { ChartSeries("Vues des contenus", viz.series1, it.points.map { p -> p.endTimeMillis to p.value }) },
                videoViews?.let { ChartSeries("Vues vidéo", viz.series2, it.points.map { p -> p.endTimeMillis to p.value }) },
            )
            if (s.isNotEmpty()) item {
                SectionCard("Vues par jour", subtitle = "${views?.points?.size ?: videoViews?.points?.size ?: 0} derniers jours · glissez pour lire") {
                    LineChart(s, formatValue = { Fmt.compact(it) }, formatX = { fmtDay(it) })
                }
            }
            val adds = ins[MetricCatalog.NEW_FOLLOWS]
            val removes = ins[MetricCatalog.UNFOLLOWS]
            if (adds != null || removes != null) item {
                SectionCard("Abonnés gagnés et perdus par jour") {
                    LineChart(
                        listOfNotNull(
                            adds?.let { ChartSeries("Gagnés", viz.series1, it.points.map { p -> p.endTimeMillis to p.value }) },
                            removes?.let { ChartSeries("Perdus", viz.series2, it.points.map { p -> p.endTimeMillis to p.value }) },
                        ),
                        formatValue = { Fmt.compact(it) }, formatX = { fmtDay(it) },
                    )
                }
            }
        }

        val followerHistory = state.history.filter { it.followers != null && now - it.timeMillis <= 48 * 3_600_000L }
        if (followerHistory.size >= 3) item {
            SectionCard("Abonnés en direct (48 h)", subtitle = "Un point par rafraîchissement") {
                LineChart(
                    listOf(ChartSeries("Abonnés", viz.series1, followerHistory.map { it.timeMillis to it.followers!!.toDouble() })),
                    formatValue = { Fmt.compact(it) }, formatX = { fmtDateTime(it) },
                )
            }
        }
        if (state.insights == null && state.videos.isEmpty() && state.refreshing) {
            item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun Header(state: DashboardState, onRefresh: () -> Unit) {
    val viz = LocalViz.current
    val pulse = rememberInfiniteTransition(label = "pulse")
    val a by pulse.animateFloat(0.3f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Row(verticalAlignment = Alignment.CenterVertically) {
        RemoteImage(
            url = state.page?.pictureUrl,
            modifier = Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
            contentScale = ContentScale.Crop,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(state.page?.name ?: state.settings.pageName.ifBlank { "Ma Page" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val ok = state.error == null && state.pausedUntilMillis == null
                Box(Modifier.size(8.dp).alpha(if (ok) a else 1f).clip(CircleShape).background(if (ok) viz.good else if (state.pausedUntilMillis != null) viz.warning else viz.critical))
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        state.pausedUntilMillis != null -> "EN PAUSE (quota Facebook) · dernier relevé ${state.lastLiveMillis?.let { fmtClock(it) } ?: "—"}"
                        state.lastLiveMillis != null -> "EN DIRECT · mis à jour à ${fmtClock(state.lastLiveMillis)} · toutes les ${state.settings.refreshSeconds} s"
                        else -> "Connexion…"
                    } + (state.quotaPercent?.let { " · quota $it %" + (if (state.quotaSource.isNotBlank()) " (${state.quotaSource})" else "") } ?: ""),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (state.refreshing) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        else IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, "Rafraîchir tout") }
    }
}

@Composable
private fun FollowersCard(state: DashboardState) {
    val live = state.live
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Abonnés", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text((state.page?.followers ?: state.history.lastOrNull { it.followers != null }?.followers)?.let { "%,d".format(it).replace(',', ' ') } ?: "—", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                state.page?.fans?.let { Text("Mentions J'aime : ${Fmt.compact(it.toDouble())}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Column(horizontalAlignment = Alignment.End) {
                live?.followersDelta?.let {
                    Text(signed(it), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("sur ${live.windowMinutes?.toInt() ?: 0} min", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                live?.followersSinceStart?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(signed(it), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("depuis l'ouverture", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun signed(v: Long) = (if (v >= 0) "+" else "") + v

@Composable
private fun LiveVideos(state: DashboardState, now: Long, onOpenVideo: (String) -> Unit) {
    val recent = state.videos.sortedByDescending { it.createdTimeMillis }.take(6)
    if (recent.isEmpty()) return
    SectionCard("Vidéos récentes en direct", subtitle = "Vues/h mesurées entre rafraîchissements") {
        recent.forEach { v ->
            val vph = state.live?.videoViewsPerHour?.get(v.id)
            val gained = state.live?.videoViewsSinceLast?.get(v.id)
            Row(
                Modifier.fillMaxWidth().clickable { onOpenVideo(v.id) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RemoteImage(
                    url = v.thumbnailUrl,
                    modifier = Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(v.displayTitle, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${v.format.label} · ${fmtAgo(v.createdTimeMillis, now)} · moy. ${Fmt.compact(v.viewsPerHour(now))} vues/h",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Fmt.compact(v.views), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val live = buildString {
                        gained?.takeIf { it > 0 }?.let { append("+${Fmt.compact(it)}") }
                        vph?.takeIf { it > 0 }?.let { if (isNotEmpty()) append(" · "); append("${Fmt.compact(it)}/h") }
                    }
                    if (live.isNotEmpty()) Text(live, style = MaterialTheme.typography.labelSmall, color = LocalViz.current.good)
                }
            }
        }
    }
}
