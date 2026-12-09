package com.cryptarabia.dashboard.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cryptarabia.dashboard.DashboardState
import com.cryptarabia.dashboard.core.analytics.Fmt
import com.cryptarabia.dashboard.core.model.PostStats
import com.cryptarabia.dashboard.platform.RemoteImage
import com.cryptarabia.dashboard.platform.rememberOpenUrl

@Composable
fun PostsScreen(state: DashboardState, onOpenPost: (String) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Toutes les publications", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Les ${com.cryptarabia.dashboard.AppServices.LIVE_ITEMS} plus récentes sont suivies en direct. Touchez une publication pour voir l'évolution de ses vues, réactions, commentaires et partages.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.posts.isEmpty()) item {
            Text(if (state.refreshing) "Chargement…" else "Aucune publication.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(state.posts, key = { it.id }) { p ->
            Card(
                Modifier.fillMaxWidth().clickable { onOpenPost(p.id) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Row(Modifier.padding(10.dp)) {
                    RemoteImage(
                        url = p.pictureUrl,
                        modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.message.ifBlank { "(sans texte)" }, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${p.format.label} · ${fmtDateTime(p.createdTimeMillis)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        PostStatsRow(p)
                        LiveGainLine(state.history, p.id)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun PostStatsRow(p: PostStats) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Stat("Vues", Fmt.compact(p.views))
        Stat("Couverture", Fmt.compact(p.reach))
        Stat("Réact.", Fmt.compact(p.reactions.toDouble()))
        Stat("Comm.", Fmt.compact(p.comments.toDouble()))
        Stat("Partages", Fmt.compact(p.shares.toDouble()))
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun PostDetailScreen(state: DashboardState, postId: String, onBack: () -> Unit) {
    val p = state.posts.firstOrNull { it.id == postId }
    val openUrl = rememberOpenUrl()
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") }
            Text("Détail de la publication", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            p?.permalink?.let { link -> IconButton(onClick = { openUrl(link) }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, "Ouvrir dans Facebook") } }
        }
        if (p == null) {
            Text("Publication introuvable.", Modifier.padding(16.dp)); return@Column
        }
        val all = state.posts
        fun median(f: (PostStats) -> Double?) = all.mapNotNull(f).sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row {
                    if (p.pictureUrl != null) {
                        RemoteImage(
                            url = p.pictureUrl,
                            modifier = Modifier.width(110.dp).aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                            contentScale = ContentScale.Crop,
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    Column {
                        Text(p.message.ifBlank { "(sans texte)" }, style = MaterialTheme.typography.bodyMedium, maxLines = 6, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Text("${p.format.label} · publiée le ${fmtDateTime(p.createdTimeMillis)} (${fmtAgo(p.createdTimeMillis)})", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item { LiveEvolutionCard(state.history, p.id, state.settings.refreshSeconds) }
            item {
                SectionCard("Performance vs vos autres publications", subtitle = "Valeur · médiane de vos ${all.size} dernières publications") {
                    PostCompare("Vues", Fmt.compact(p.views), Fmt.compact(median { it.views }))
                    PostCompare("Couverture (personnes)", Fmt.compact(p.reach), Fmt.compact(median { it.reach }))
                    PostCompare("Réactions", Fmt.compact(p.reactions.toDouble()), Fmt.compact(median { it.reactions.toDouble() }))
                    PostCompare("Commentaires", Fmt.compact(p.comments.toDouble()), Fmt.compact(median { it.comments.toDouble() }))
                    PostCompare("Partages", Fmt.compact(p.shares.toDouble()), Fmt.compact(median { it.shares.toDouble() }))
                    PostCompare("Clics", Fmt.compact(p.clicks), Fmt.compact(median { it.clicks }))
                    PostCompare("Taux d'engagement", Fmt.pct(p.engagementRate, 2), Fmt.pct(median { it.engagementRate }, 2))
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun PostCompare(label: String, value: String, median: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, modifier = Modifier.width(90.dp))
        Text(median, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(80.dp))
    }
}
