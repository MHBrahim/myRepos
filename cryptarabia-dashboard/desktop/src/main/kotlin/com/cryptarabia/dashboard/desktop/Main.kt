package com.cryptarabia.dashboard.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import com.cryptarabia.dashboard.AppServices
import com.cryptarabia.dashboard.DashboardController
import com.cryptarabia.dashboard.PlatformHooks
import com.cryptarabia.dashboard.ui.DashboardApp
import com.cryptarabia.dashboard.ui.theme.CryptarabiaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

fun main() {
    // %APPDATA%\CryptarabiaLive on Windows (falls back to the home folder elsewhere).
    val dataDir = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "CryptarabiaLive")
    val services = AppServices(dataDir)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val controller = DashboardController(
        scope, services,
        // On Windows the polling loop itself is the background watch (it keeps running in the tray).
        object : PlatformHooks { override fun setBackgroundAlerts(enabled: Boolean) = Unit },
    )
    controller.start()

    application {
        var visible by remember { mutableStateOf(true) }
        val trayState = rememberTrayState()
        val icon = remember {
            val bytes = Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png")!!.use { it.readBytes() }
            BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap())
        }

        LaunchedEffect(Unit) {
            controller.alerts.collect { r ->
                if (services.settings.current().notifications) {
                    trayState.sendNotification(Notification(r.title, r.finding, Notification.Type.Warning))
                }
            }
        }

        Tray(
            icon = icon,
            state = trayState,
            tooltip = "Cryptarabia Live",
            onAction = { visible = true },
            menu = {
                Item("Ouvrir le tableau de bord", onClick = { visible = true })
                Item("Rafraîchir maintenant", onClick = { controller.refreshNow() })
                Separator()
                Item("Quitter", onClick = ::exitApplication)
            },
        )

        Window(
            onCloseRequest = {
                // With alerts on, closing hides to the tray so the watch continues.
                if (services.settings.current().notifications) visible = false else exitApplication()
            },
            visible = visible,
            title = "Cryptarabia Live",
            icon = icon,
            state = rememberWindowState(size = DpSize(1280.dp, 860.dp)),
        ) {
            window.minimumSize = java.awt.Dimension(420, 600)
            CryptarabiaTheme { DashboardApp(controller) }
        }
    }
}
