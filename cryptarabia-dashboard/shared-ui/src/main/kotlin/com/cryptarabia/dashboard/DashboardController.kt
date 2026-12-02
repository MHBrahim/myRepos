package com.cryptarabia.dashboard

import com.cryptarabia.dashboard.core.analytics.AnalysisReport
import com.cryptarabia.dashboard.core.analytics.InsightEngine
import com.cryptarabia.dashboard.core.analytics.LiveDeltas
import com.cryptarabia.dashboard.core.analytics.LiveTracker
import com.cryptarabia.dashboard.core.analytics.Priority
import com.cryptarabia.dashboard.core.analytics.Recommendation
import com.cryptarabia.dashboard.core.api.FacebookRepository
import com.cryptarabia.dashboard.core.api.GraphClient
import com.cryptarabia.dashboard.core.api.GraphApiException
import com.cryptarabia.dashboard.core.model.ManagedPage
import com.cryptarabia.dashboard.core.model.PageInfo
import com.cryptarabia.dashboard.core.model.PageInsights
import com.cryptarabia.dashboard.core.model.PostStats
import com.cryptarabia.dashboard.core.model.Snapshot
import com.cryptarabia.dashboard.core.model.VideoStats
import com.cryptarabia.dashboard.data.Settings
import com.cryptarabia.dashboard.data.SettingsStore
import com.cryptarabia.dashboard.data.SnapshotStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class DashboardState(
    val settings: Settings = Settings(),
    val settingsLoaded: Boolean = false,
    val page: PageInfo? = null,
    val insights: PageInsights? = null,
    val videos: List<VideoStats> = emptyList(),
    val posts: List<PostStats> = emptyList(),
    val report: AnalysisReport? = null,
    val live: LiveDeltas? = null,
    val history: List<Snapshot> = emptyList(),
    val lastLiveMillis: Long? = null,
    val lastFullMillis: Long? = null,
    val refreshing: Boolean = false,
    val error: String? = null,
    val managedPages: List<ManagedPage> = emptyList(),
    val pagesLoading: Boolean = false,
    val sessionStartMillis: Long = System.currentTimeMillis(),
)

/** Everything the dashboard needs, rooted in one private data directory. */
class AppServices(dataDir: File) {
    val settings = SettingsStore(File(dataDir, "settings.json"))
    val snapshots = SnapshotStore(File(dataDir, "snapshots.json"))
    val graph = GraphClient(
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build(),
    )
    val repository = FacebookRepository(graph)
}

/** Platform-specific behavior (Android: WorkManager; Windows: tray notifications). */
interface PlatformHooks {
    /** Turn background alerts on or off. */
    fun setBackgroundAlerts(enabled: Boolean)
}

/**
 * Platform-independent dashboard logic: polling loop, refreshes, analysis, setup.
 * Android wraps it in a ViewModel; the Windows app owns it directly.
 */
class DashboardController(
    private val scope: CoroutineScope,
    private val c: AppServices,
    private val hooks: PlatformHooks,
) {
    private val _state = MutableStateFlow(DashboardState())
    val state: StateFlow<DashboardState> = _state.asStateFlow()

    private val _alerts = MutableSharedFlow<Recommendation>(extraBufferCapacity = 8)
    /** New urgent findings (a video taking off), at most once per finding per 12 h. */
    val alerts: SharedFlow<Recommendation> = _alerts.asSharedFlow()
    private val alerted = HashMap<String, Long>()

    private var loop: Job? = null
    private val refreshLock = Mutex()

    /** Full refresh (page insights, all videos, posts, analysis) at most this often. */
    private val fullEveryMillis = 5 * 60_000L
    /** Videos refreshed on every live tick. */
    private val liveVideoCount = 12

    init {
        scope.launch {
            c.settings.flow.collect { s ->
                c.graph.apiVersion = s.apiVersion
                _state.update { it.copy(settings = s, settingsLoaded = true) }
            }
        }
        scope.launch { _state.update { it.copy(history = c.snapshots.all()) } }
    }

    /** Called when the UI is visible. */
    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                val s = _state.value.settings
                if (s.isConfigured) tick(forceFull = false)
                delay(s.refreshSeconds.coerceAtLeast(30) * 1000L)
            }
        }
    }

    fun stop() {
        loop?.cancel()
        loop = null
    }

    fun refreshNow() {
        scope.launch { tick(forceFull = true) }
    }

    private suspend fun tick(forceFull: Boolean): Unit = refreshLock.withLock {
        val s = c.settings.current()
        if (!s.isConfigured) return@withLock
        _state.update { it.copy(refreshing = true) }
        try {
            val now = System.currentTimeMillis()
            val needFull = forceFull || _state.value.lastFullMillis.let { it == null || now - it >= fullEveryMillis }
            if (needFull) fullRefresh(s) else liveRefresh(s)
            _state.update { it.copy(error = null) }
        } catch (e: GraphApiException) {
            _state.update { it.copy(error = explain(e)) }
        } catch (e: Exception) {
            _state.update { it.copy(error = "Connexion impossible : ${e.message ?: e.javaClass.simpleName}") }
        } finally {
            _state.update { it.copy(refreshing = false) }
        }
    }

    private suspend fun liveRefresh(s: Settings): Unit = coroutineScope {
        val page = async { c.repository.pageInfo(s.pageId, s.pageToken) }
        val recent = _state.value.videos.sortedByDescending { it.createdTimeMillis }.take(liveVideoCount)
        val fresh = async { c.repository.withInsights(recent, s.pageToken) }
        val p = page.await()
        val updated = fresh.await().associateBy { it.id }
        val videos = _state.value.videos.map { updated[it.id] ?: it }
        record(p, videos, s)
    }

    private suspend fun fullRefresh(s: Settings): Unit = coroutineScope {
        val page = async { c.repository.pageInfo(s.pageId, s.pageToken) }
        val insights = async { runCatching { c.repository.pageInsights(s.pageId, s.pageToken) } }
        val videos = async { c.repository.videos(s.pageId, s.pageToken, limit = 40) }
        val posts = async { runCatching { c.repository.posts(s.pageId, s.pageToken, limit = 50) } }
        val p = page.await()
        val v = videos.await()
        val ins = insights.await()
        val ps = posts.await()
        _state.update {
            it.copy(
                insights = ins.getOrNull() ?: it.insights,
                posts = ps.getOrNull() ?: it.posts,
                lastFullMillis = System.currentTimeMillis(),
            )
        }
        record(p, v, s)
        ins.exceptionOrNull()?.let { throw it }
    }

    private suspend fun record(page: PageInfo, videos: List<VideoStats>, s: Settings) {
        val now = System.currentTimeMillis()
        val snap = Snapshot(
            timeMillis = now,
            followers = page.followers,
            fans = page.fans,
            videoViews = videos.sortedByDescending { it.createdTimeMillis }.take(liveVideoCount).associate { it.id to it.views },
        )
        val history = c.snapshots.append(snap)
        val deltas = LiveTracker.deltas(history, sessionStartMillis = _state.value.sessionStartMillis)
        val st = _state.value
        val report = InsightEngine(viralMultiplier = s.viralMultiplier)
            .analyze(videos, st.posts, st.insights, deltas.videoViewsPerHour, now)
        _state.update {
            it.copy(page = page, videos = videos, history = history, live = deltas, report = report, lastLiveMillis = now)
        }
        report.recommendations.filter { it.priority == Priority.CRITICAL }.forEach { r ->
            if (now - (alerted[r.id] ?: 0L) > 12 * 3_600_000L) {
                alerted[r.id] = now
                _alerts.tryEmit(r)
            }
        }
    }

    // ---------- setup ----------

    fun loadPages(userToken: String) {
        scope.launch {
            _state.update { it.copy(pagesLoading = true, error = null) }
            try {
                val pages = c.repository.listPages(userToken.trim())
                c.settings.update { it.copy(userToken = userToken.trim()) }
                _state.update {
                    it.copy(
                        managedPages = pages,
                        error = if (pages.isEmpty()) "Aucune Page trouvée pour ce jeton. Vérifiez les autorisations pages_show_list et pages_read_engagement." else null,
                    )
                }
            } catch (e: GraphApiException) {
                _state.update { it.copy(error = explain(e)) }
            } catch (e: Exception) {
                _state.update { it.copy(error = "Connexion impossible : ${e.message}") }
            } finally {
                _state.update { it.copy(pagesLoading = false) }
            }
        }
    }

    fun selectPage(p: ManagedPage) {
        scope.launch {
            c.settings.update { it.copy(pageId = p.id, pageToken = p.accessToken, pageName = p.name) }
            c.repository.resetMetricCache()
            c.snapshots.clear()
            _state.update {
                DashboardState(settings = it.settings, settingsLoaded = true, managedPages = it.managedPages)
            }
            hooks.setBackgroundAlerts(true)
            tick(forceFull = true)
        }
    }

    /** Manual setup with a Page ID + Page token (skips /me/accounts). */
    fun setManualPage(pageId: String, pageToken: String) =
        selectPage(ManagedPage(pageId.trim(), "", pageToken.trim(), null))

    fun updateSettings(block: (Settings) -> Settings) {
        scope.launch {
            val before = c.settings.current()
            c.settings.update(block)
            val after = c.settings.current()
            if (before.apiVersion != after.apiVersion) c.repository.resetMetricCache()
            if (after.notifications) hooks.setBackgroundAlerts(true) else hooks.setBackgroundAlerts(false)
        }
    }

    fun disconnect() {
        scope.launch {
            c.settings.update { Settings(refreshSeconds = it.refreshSeconds, apiVersion = it.apiVersion) }
            c.snapshots.clear()
            hooks.setBackgroundAlerts(false)
            _state.value = DashboardState(settingsLoaded = true)
        }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    private fun explain(e: GraphApiException): String = when {
        e.isAuthError -> "Jeton expiré ou invalide (code ${e.code}). Générez un nouveau jeton dans Réglages."
        e.isRateLimit -> "Limite d'appels Facebook atteinte. Augmentez l'intervalle de rafraîchissement ; reprise automatique."
        e.code == 10 || e.code == 200 -> "Autorisation manquante : ${e.message}. Ajoutez read_insights et pages_read_engagement au jeton."
        else -> "Erreur Facebook (${e.code}) : ${e.message}"
    }
}
