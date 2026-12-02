package com.cryptarabia.dashboard.platform

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage

/** Android implementations of the hooks used by the shared UI (shared-ui/). */
object PlatformInfo {
    const val alertsDescription = "Vérification toutes les 15 min, même application fermée"
}

@Composable
fun RemoteImage(url: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    AsyncImage(model = url, contentDescription = null, modifier = modifier, contentScale = contentScale)
}

@Composable
fun rememberOpenUrl(): (String) -> Unit {
    val ctx = LocalContext.current
    return remember(ctx) { { url -> ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
}

@Composable
fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)
