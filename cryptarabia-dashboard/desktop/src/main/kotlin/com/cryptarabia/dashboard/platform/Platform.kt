package com.cryptarabia.dashboard.platform

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.awt.Desktop
import java.net.URI
import java.util.Collections

/** Windows implementations of the hooks used by the shared UI (shared-ui/). */
object PlatformInfo {
    const val alertsDescription =
        "Tant que l'application tourne : fermer la fenêtre la garde active dans la zone de notification (près de l'horloge)"
}

private val http = OkHttpClient()

/** Small in-memory cache so thumbnails are not downloaded again on every refresh. */
private val imageCache: MutableMap<String, ImageBitmap> = Collections.synchronizedMap(
    object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 300
    },
)

private suspend fun loadImage(url: String): ImageBitmap? = imageCache[url] ?: withContext(Dispatchers.IO) {
    runCatching {
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            val bytes = r.body?.bytes() ?: return@use null
            org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
        }
    }.getOrNull()?.also { imageCache[url] = it }
}

@Composable
fun RemoteImage(url: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val bitmap by produceState<ImageBitmap?>(url?.let { imageCache[it] }, url) {
        if (url != null && value == null) value = loadImage(url)
    }
    val b = bitmap
    if (b != null) Image(b, contentDescription = null, modifier = modifier, contentScale = contentScale)
    else Box(modifier)
}

@Composable
fun rememberOpenUrl(): (String) -> Unit = remember {
    { url -> runCatching { Desktop.getDesktop().browse(URI(url)) } }
}

/** No system back gesture on Windows; the detail screen has its own back arrow. */
@Composable
fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = Unit
