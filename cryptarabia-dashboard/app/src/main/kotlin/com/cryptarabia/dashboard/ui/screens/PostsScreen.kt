package com.cryptarabia.dashboard.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.cryptarabia.dashboard.DashboardState
import com.cryptarabia.dashboard.core.analytics.Fmt

@Composable
fun PostsScreen(state: DashboardState) {
    val ctx = LocalContext.current
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Toutes les publications", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Réactions, commentaires, partages et vues de chaque publication (photos, liens, vidéos).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.posts.isEmpty()) item {
            Text(if (state.refreshing) "Chargement…" else "Aucune publication.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(state.posts, key = { it.id }) { p ->
            Card(
                Modifier.fillMaxWidth().clickable(enabled = p.permalink != null) { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.permalink))) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Row(Modifier.padding(10.dp)) {
                    AsyncImage(
                        model = p.pictureUrl, contentDescription = null,
                        modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.message.ifBlank { "(sans texte)" }, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${p.format.label} · ${fmtDateTime(p.createdTimeMillis)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Stat("Vues", Fmt.compact(p.views))
                            Stat("Couverture", Fmt.compact(p.reach))
                            Stat("Réact.", Fmt.compact(p.reactions.toDouble()))
                            Stat("Comm.", Fmt.compact(p.comments.toDouble()))
                            Stat("Partages", Fmt.compact(p.shares.toDouble()))
                        }
                        p.engagementRate?.let {
                            Text("Engagement ${Fmt.pct(it, 2)}" + (p.clicks?.let { c -> " · ${Fmt.compact(c)} clics" } ?: ""), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
