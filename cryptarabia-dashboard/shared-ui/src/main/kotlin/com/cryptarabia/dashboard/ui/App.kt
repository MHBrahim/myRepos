package com.cryptarabia.dashboard.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.cryptarabia.dashboard.DashboardController
import com.cryptarabia.dashboard.platform.PlatformBackHandler
import com.cryptarabia.dashboard.ui.screens.AnalysisScreen
import com.cryptarabia.dashboard.ui.screens.LiveScreen
import com.cryptarabia.dashboard.ui.screens.PostDetailScreen
import com.cryptarabia.dashboard.ui.screens.PostsScreen
import com.cryptarabia.dashboard.ui.screens.SettingsScreen
import com.cryptarabia.dashboard.ui.screens.VideoDetailScreen
import com.cryptarabia.dashboard.ui.screens.VideosScreen

enum class Tab(val label: String, val icon: ImageVector) {
    LIVE("Direct", Icons.Filled.Sensors),
    VIDEOS("Vidéos", Icons.Filled.Movie),
    POSTS("Posts", Icons.AutoMirrored.Filled.Article),
    ANALYSIS("Analyse", Icons.Filled.Insights),
    SETTINGS("Réglages", Icons.Filled.Settings),
}

/**
 * The whole dashboard UI, shared by Android and Windows.
 * Narrow screens get a bottom bar; wide windows a side rail and a centered content column.
 */
@Composable
fun DashboardApp(controller: DashboardController) {
    val state by controller.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.LIVE) }
    var videoId by rememberSaveable { mutableStateOf<String?>(null) }
    var postId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(state.settings.isConfigured, state.settingsLoaded) {
        if (state.settingsLoaded && !state.settings.isConfigured) tab = Tab.SETTINGS
        else if (state.settings.isConfigured && tab == Tab.SETTINGS && state.page == null) tab = Tab.LIVE
    }
    // Refused token: open Réglages, where the "Renouveler le jeton" card is.
    LaunchedEffect(state.authError) {
        if (state.authError) { tab = Tab.SETTINGS; videoId = null; postId = null }
    }
    PlatformBackHandler(enabled = videoId != null || postId != null) { videoId = null; postId = null }

    val open: (String) -> Unit = { videoId = it; postId = null }
    val openPost: (String) -> Unit = { postId = it; videoId = null }
    val select: (Tab) -> Unit = { tab = it; videoId = null; postId = null }
    val inDetail = videoId != null || postId != null

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        val showNav = state.settings.isConfigured
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (showNav && !wide) NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(t == tab && !inDetail, { select(t) }, { Icon(t.icon, t.label) }, label = { Text(t.label) })
                    }
                }
            },
        ) { pad ->
            Row(Modifier.fillMaxSize().padding(pad)) {
                if (showNav && wide) NavigationRail(Modifier.fillMaxHeight()) {
                    Tab.entries.forEach { t ->
                        NavigationRailItem(t == tab && !inDetail, { select(t) }, { Icon(t.icon, t.label) }, label = { Text(t.label) })
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = 1000.dp).fillMaxSize()) {
                        val vid = videoId
                        val pid = postId
                        if (vid != null) {
                            VideoDetailScreen(state, vid) { videoId = null }
                        } else if (pid != null) {
                            PostDetailScreen(state, pid) { postId = null }
                        } else when (tab) {
                            Tab.LIVE -> LiveScreen(state, controller::refreshNow, open, { select(Tab.ANALYSIS) }, controller::dismissError)
                            Tab.VIDEOS -> VideosScreen(state, open)
                            Tab.POSTS -> PostsScreen(state, openPost)
                            Tab.ANALYSIS -> AnalysisScreen(state, open)
                            Tab.SETTINGS -> SettingsScreen(
                                state, controller::loadPages, controller::selectPage, controller::setManualPage,
                                controller::updateSettings, controller::disconnect, controller::renewToken,
                            )
                        }
                    }
                }
            }
        }
    }
}
