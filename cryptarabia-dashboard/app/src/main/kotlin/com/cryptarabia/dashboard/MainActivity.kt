package com.cryptarabia.dashboard

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.cryptarabia.dashboard.ui.screens.AnalysisScreen
import com.cryptarabia.dashboard.ui.screens.LiveScreen
import com.cryptarabia.dashboard.ui.screens.PostsScreen
import com.cryptarabia.dashboard.ui.screens.SettingsScreen
import com.cryptarabia.dashboard.ui.screens.VideoDetailScreen
import com.cryptarabia.dashboard.ui.screens.VideosScreen
import com.cryptarabia.dashboard.ui.theme.CryptarabiaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CryptarabiaTheme { App() } }
    }
}

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    LIVE("live", "Direct", Icons.Filled.Sensors),
    VIDEOS("videos", "Vidéos", Icons.Filled.Movie),
    POSTS("posts", "Posts", Icons.AutoMirrored.Filled.Article),
    ANALYSIS("analysis", "Analyse", Icons.Filled.Insights),
    SETTINGS("settings", "Réglages", Icons.Filled.Settings),
}

@Composable
private fun App(vm: DashboardViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val nav = rememberNavController()

    // Poll only while the app is in the foreground; the worker covers the background.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> vm.start()
                Lifecycle.Event.ON_STOP -> vm.stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(state.settings.isConfigured) {
        if (state.settings.isConfigured && Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    if (!state.settingsLoaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val start = if (state.settings.isConfigured) Tab.LIVE.route else Tab.SETTINGS.route
    LaunchedEffect(state.settings.isConfigured) {
        if (state.settings.isConfigured && nav.currentDestination?.route == Tab.SETTINGS.route && state.page == null) nav.go(Tab.LIVE.route)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = { if (state.settings.isConfigured) BottomBar(nav) },
    ) { pad ->
        NavHost(nav, startDestination = start, modifier = Modifier.padding(pad)) {
            composable(Tab.LIVE.route) {
                LiveScreen(state, vm::refreshNow, { nav.navigate("video/$it") }, { nav.go(Tab.ANALYSIS.route) }, vm::dismissError)
            }
            composable(Tab.VIDEOS.route) { VideosScreen(state) { nav.navigate("video/$it") } }
            composable(Tab.POSTS.route) { PostsScreen(state) }
            composable(Tab.ANALYSIS.route) { AnalysisScreen(state) { nav.navigate("video/$it") } }
            composable(Tab.SETTINGS.route) {
                SettingsScreen(state, vm::loadPages, vm::selectPage, vm::setManualPage, vm::updateSettings, vm::disconnect)
            }
            composable("video/{id}") { entry ->
                VideoDetailScreen(state, entry.arguments?.getString("id").orEmpty()) { nav.popBackStack() }
            }
        }
    }
}

private fun NavHostController.go(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
private fun BottomBar(nav: NavHostController) {
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route
    NavigationBar {
        Tab.entries.forEach { t ->
            NavigationBarItem(
                selected = current == t.route,
                onClick = { nav.go(t.route) },
                icon = { Icon(t.icon, contentDescription = t.label) },
                label = { Text(t.label) },
            )
        }
    }
}
