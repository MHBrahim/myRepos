package com.cryptarabia.dashboard.ui.screens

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.cryptarabia.dashboard.platform.PlatformInfo
import com.cryptarabia.dashboard.platform.RemoteImage
import com.cryptarabia.dashboard.DashboardState
import com.cryptarabia.dashboard.core.model.ManagedPage
import com.cryptarabia.dashboard.data.Settings

@Composable
fun SettingsScreen(
    state: DashboardState,
    onLoadPages: (String) -> Unit,
    onSelectPage: (ManagedPage) -> Unit,
    onManual: (String, String) -> Unit,
    onUpdate: ((Settings) -> Settings) -> Unit,
    onDisconnect: () -> Unit,
    onRenewToken: (String) -> Unit,
) {
    val s = state.settings
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (s.isConfigured) "Réglages" else "Connecter votre Page", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

        if (s.isConfigured) {
            SectionCard("Page connectée") {
                Text(state.page?.name ?: s.pageName.ifBlank { s.pageId }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text("ID ${s.pageId}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onDisconnect) { Text("Déconnecter / changer de Page") }
            }
            RenewTokenCard(state, onRenewToken)
        } else {
            ConnectCard(state, onLoadPages, onSelectPage, onManual)
        }

        SectionCard("Quota Facebook", subtitle = "Facebook limite le nombre d'appels par heure ; l'app s'adapte automatiquement") {
            Text(
                "Utilisation actuelle : ${state.quotaPercent?.let { "$it %" } ?: "pas encore mesurée"} · ${state.callsThisSession} appel(s) depuis l'ouverture",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (state.quotaSource.isNotBlank()) Text("Compteur le plus haut : ${state.quotaSource}", style = MaterialTheme.typography.bodySmall)
            state.pausedUntilMillis?.let {
                Text("En pause jusqu'à ${fmtClock(it)} : aucun appel avant cette heure.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Text(
                "Si le quota reste au-dessus de 100 % alors que l'app est en pause, quelque chose d'autre utilise la même application Meta : " +
                    "une ancienne version de Cryptarabia Live sur le téléphone (désinstallez-la ou mettez-la à jour), l'Explorateur de l'API Graph, ou un autre outil branché sur ce jeton.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                "Chaque relevé en direct = 1 appel (abonnés + 10 derniers posts + 3 dernières vidéos) + 1 appel pour les vues des 10 derniers reels (suspendu au-dessus de 90 % de quota). Listes complètes toutes les 15 min et statistiques de la Page toutes les heures, seulement si le quota est sous 50 %. " +
                    "Au-dessus de 50 % de quota les intervalles doublent, au-dessus de 75 % ils sont multipliés par 4. " +
                    "L'app ouverte sur le téléphone ET sur le PC consomme le même quota.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
            )
        }

        SectionCard("Rafraîchissement en direct", subtitle = "Fréquence des relevés (abonnés, vues, réactions, commentaires, partages)") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(30 to "30 s", 60 to "1 min", 120 to "2 min", 300 to "5 min").forEach { (sec, label) ->
                    FilterChip(selected = s.refreshSeconds == sec, onClick = { onUpdate { it.copy(refreshSeconds = sec) } }, label = { Text(label) })
                }
            }
            Text(
                "Facebook calcule certaines statistiques (rétention, démographie) avec un délai de quelques minutes à quelques heures : le « direct » porte surtout sur les vues et les abonnés.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
            )
        }

        SectionCard("Alertes", subtitle = PlatformInfo.alertsDescription) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Notifications (vidéo virale, cap d'abonnés)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = s.notifications, onCheckedChange = { v -> onUpdate { it.copy(notifications = v) } })
            }
            Spacer(Modifier.height(8.dp))
            Text("Seuil « vidéo qui décolle » (× votre rythme habituel)", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(2.0, 3.0, 5.0).forEach { m ->
                    FilterChip(selected = s.viralMultiplier == m, onClick = { onUpdate { it.copy(viralMultiplier = m) } }, label = { Text("${m.toInt()}×") })
                }
            }
        }

        SectionCard("Avancé") {
            var version by remember(s.apiVersion) { mutableStateOf(s.apiVersion) }
            OutlinedTextField(version, { version = it }, label = { Text("Version de l'API Graph") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { onUpdate { it.copy(apiVersion = version.trim()) } }, enabled = version.trim() != s.apiVersion && version.matches(Regex("v\\d+\\.\\d+"))) {
                Text("Appliquer")
            }
            Text(
                "Les noms de métriques sont détectés automatiquement : si Meta en retire une, l'application bascule sur son remplaçant.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ConnectCard(
    state: DashboardState,
    onLoadPages: (String) -> Unit,
    onSelectPage: (ManagedPage) -> Unit,
    onManual: (String, String) -> Unit,
) {
    var token by rememberSaveable { mutableStateOf("") }
    var manual by rememberSaveable { mutableStateOf(false) }
    var pageId by rememberSaveable { mutableStateOf("") }
    var pageToken by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(state.settings.userToken) { if (token.isBlank()) token = state.settings.userToken }

    SectionCard("1. Obtenir un jeton d'accès") {
        Text(
            """
            1. Sur developers.facebook.com, créez une app (type « Business ») avec le compte qui administre la Page.
            2. Ouvrez l'Explorateur de l'API Graph, choisissez votre app, puis « Jeton d'utilisateur ».
            3. Cochez : pages_show_list, pages_read_engagement, read_insights, pages_read_user_content.
            4. Générez le jeton, puis dans l'outil de débogage des jetons cliquez « Prolonger le jeton d'accès » (60 jours). Les jetons de Page obtenus à partir d'un jeton prolongé n'expirent pas.
            5. Collez-le ci-dessous.
            """.trimIndent(),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    SectionCard("2. Choisir la Page") {
        if (state.error != null) Text(state.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        if (!manual) {
            OutlinedTextField(
                token, { token = it }, label = { Text("Jeton d'utilisateur") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { onLoadPages(token) }, enabled = token.length > 20 && !state.pagesLoading) { Text("Charger mes Pages") }
                if (state.pagesLoading) { Spacer(Modifier.width(12.dp)); CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
            }
            state.managedPages.forEach { p ->
                Row(Modifier.fillMaxWidth().clickable { onSelectPage(p) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    RemoteImage(p.pictureUrl, Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.bodyLarge)
                        Text("ID ${p.id}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("Choisir", color = MaterialTheme.colorScheme.primary)
                }
            }
            TextButton(onClick = { manual = true }) { Text("J'ai déjà un ID de Page et un jeton de Page") }
        } else {
            OutlinedTextField(pageId, { pageId = it }, label = { Text("ID de la Page") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                pageToken, { pageToken = it }, label = { Text("Jeton de Page (ou d'utilisateur)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = { onManual(pageId, pageToken) }, enabled = pageId.isNotBlank() && pageToken.length > 20 && !state.renewing) { Text("Connecter") }
            TextButton(onClick = { manual = false }) { Text("Utiliser un jeton d'utilisateur") }
        }
        Text(
            "Le jeton reste sur cet appareil (stockage privé de l'app, exclu des sauvegardes) et n'est envoyé qu'à graph.facebook.com.",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun RenewTokenCard(state: DashboardState, onRenew: (String) -> Unit) {
    var token by remember { mutableStateOf("") }
    SectionCard(
        "Renouveler le jeton",
        subtitle = if (state.authError) "Facebook refuse le jeton actuel : collez-en un nouveau" else "Quand le jeton expire. L'historique est conservé.",
    ) {
        if (state.authError && state.error != null) {
            Text(state.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
        }
        OutlinedTextField(
            token, { token = it }, label = { Text("Nouveau jeton (utilisateur ou Page)") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { onRenew(token); token = "" }, enabled = token.trim().length > 20 && !state.renewing) { Text("Enregistrer le jeton") }
            if (state.renewing) { Spacer(Modifier.width(12.dp)); CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
        }
        Text(
            "Un jeton d'utilisateur est converti automatiquement en jeton de Page. Pour qu'il n'expire plus : dans l'outil de débogage des jetons, " +
                "cliquez « Prolonger le jeton d'accès » (60 jours) avant de le coller ; le jeton de Page qui en est tiré n'expire pas.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
        )
    }
}
