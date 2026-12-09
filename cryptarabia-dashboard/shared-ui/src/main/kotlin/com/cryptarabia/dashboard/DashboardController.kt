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
import com.cryptarabia.dashboard.core.api.MetricCache
import com.cryptarabia.dashboard.core.model.counts
import kotlinx.serialization.json.Json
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
    val lastListsMillis: Long? = null,
    val lastInsightsMillis: Long? = null,
    val refreshing: Boolean = false,
    val error: String? = null,
    /** While set, no call is made to Facebook (quota exceeded). */
    val pausedUntilMillis: Long? = null,
    /** The stored token was refused: no call is made until a new one is entered. */
    val authError: Boolean = false,
    val renewing: Boolean = false,
    /** Highest quota usage reported by Facebook, in %, and which counter it is. */
    val quotaPercent: Int? = null,
    val quotaSource: String = "",
    /** Calls made by this app since it started. */
    val callsThisSession: Long = 0,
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
    private val cacheFile = File(dataDir, "metric-cache.json")
    private val json = Json { ignoreUnknownKeys = true }
    val repository = FacebookRepository(
        graph,
        runCatching { json.decodeFromString(MetricCache.serializer(), cacheFile.readText()) }.getOrDefault(MetricCache()),
    )

    /** Saves what the repository learned (valid metric names...) so the next start makes no probe calls. */
    fun saveMetricCache() {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(json.encodeToString(MetricCache.serializer(), repository.metricCache()))
        }
    }

    /** Records a live reading (followers + per-item counters) and returns the updated history. */
    suspend fun recordSnapshot(page: PageInfo, videos: List<VideoStats>, posts: List<PostStats>, now: Long): List<Snapshot> {
        val sorted = videos.sortedByDescending { it.createdTimeMillis }
        val recentVideos = (sorted.filter { it.isReel }.take(LIVE_ITEMS) + sorted.take(LIVE_ITEMS)).distinctBy { it.id }
        val recentPosts = posts.sortedByDescending { it.createdTimeMillis }.take(LIVE_ITEMS)
        return snapshots.append(
            Snapshot(
                timeMillis = now,
                followers = page.followers,
                fans = page.fans,
                videoViews = recentVideos.associate { it.id to it.views },
                items = recentVideos.associate { it.id to it.counts() } + recentPosts.associate { it.id to it.counts() },
            ),
        )
    }

    companion object {
        /** Posts and videos tracked on every live tick. */
        const val LIVE_ITEMS = 10
    }
}

/** Platform-specific behavior (Android: WorkManager; Windows: tray notifications). */
interface PlatformHooks {
    /** Turn background alerts on or off. */
    fun setBackgroundAlerts(enabled: Boolean)
}

/**
 * Platform-independent dashboard logic: polling loop, refreshes, analysis, setup.
 * Android wraps it in a ViewModel; the Windows app owns it directly.
 *
 * Call budget (Facebook counts every request against an hourly quota):
 *  - every tick: 1 call (followers + 10 latest posts + 6 latest videos/Reels with counters);
 *  - every 15 min: full video and post lists with insights (about 3 calls);
 *  - every 60 min: Page insights (1 call).
 * Intervals stretch when Facebook reports high usage, and everything pauses after a block.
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
    private var backoffMinutes = 0
    private var lastReelViewsMillis = 0L

    private val listsEveryMillis = 15 * 60_000L
    private val insightsEveryMillis = 60 * 60_000L

    init {
        scope.launch {
            c.settings.flow.collect { s ->
                c.graph.apiVersion = s.apiVersion
                _state.update {
                    it.copy(
                        settings = s, settingsLoaded = true,
                        pausedUntilMillis = it.pausedUntilMillis ?: s.pausedUntilMillis?.takeIf { p -> p > System.currentTimeMillis() },
                        quotaPercent = it.quotaPercent ?: s.quotaPercent,
                        quotaSource = it.quotaSource.ifBlank { s.quotaSource },
                    )
                }
            }
        }
        scope.launch { _state.update { it.copy(history = c.snapshots.all()) } }
    }

    /** Usage-based slowdown: 1x under 50 %, 2x under 75 %, 4x above. */
    /** Latest quota reading (this session, or persisted from the previous one), if less than 1 h old. */
    private fun knownQuota(): Int? {
        val now = System.currentTimeMillis()
        c.graph.lastUsage?.takeIf { now - it.atMillis < 3_600_000L }?.let { return it.percent }
        val s = c.settings.current()
        return s.quotaPercent?.takeIf { s.quotaAtMillis != null && now - s.quotaAtMillis < 3_600_000L }
    }

    private fun slowdown(): Int = when (val u = knownQuota() ?: 0) {
        in 0..49 -> 1
        in 50..74 -> 2
        else -> if (u >= 90) 8 else 4
    }

    /** Called when the UI is visible (Android) or at launch (Windows). */
    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                val s = _state.value.settings
                if (s.isConfigured && !_state.value.authError) tick(force = false)
                val base = s.refreshSeconds.coerceAtLeast(30) * 1000L
                val paused = _state.value.pausedUntilMillis?.let { it - System.currentTimeMillis() }?.takeIf { it > 0 }
                delay(paused?.coerceAtMost(base * 8)?.coerceAtLeast(base) ?: (base * slowdown()))
            }
        }
    }

    fun stop() {
        loop?.cancel()
        loop = null
    }

    /** Manual refresh: also reloads the lists. Ignored while Facebook has us paused. */
    fun refreshNow() {
        scope.launch { tick(force = true) }
    }

    private suspend fun tick(force: Boolean): Unit = refreshLock.withLock {
        val s = c.settings.current()
        if (!s.isConfigured) return@withLock
        val now = System.currentTimeMillis()
        val pausedUntil = listOfNotNull(_state.value.pausedUntilMillis, s.pausedUntilMillis).maxOrNull()
        if (pausedUntil != null && now < pausedUntil) {
            // Every call made while blocked pushes Facebook's unblock time further: make none.
            _state.update { it.copy(pausedUntilMillis = pausedUntil, error = pausedMessage(pausedUntil)) }
            return@withLock
        }
        // Over the limit and not coming out of a pause: wait. (After a pause, one probe call is allowed.)
        if ((knownQuota() ?: 0) >= 100 && s.pausedUntilMillis == null) {
            pause(now + 20 * 60_000L)
            return@withLock
        }
        _state.update { it.copy(refreshing = true, pausedUntilMillis = null) }
        try {
            // 1 call first; its quota header decides whether the heavier refreshes may run.
            refreshLive(s)
            val quota = knownQuota() ?: 0
            val st = _state.value
            val k = slowdown()
            val noData = st.lastListsMillis == null
            val listsDue = noData || force || now - st.lastListsMillis!! >= listsEveryMillis * k
            val insightsDue = st.lastInsightsMillis == null || now - st.lastInsightsMillis >= insightsEveryMillis * k
            if (listsDue && quota < (if (noData) 75 else 50)) refreshLists(s)
            if (insightsDue && (knownQuota() ?: 0) < 50) refreshPageInsights(s)
            backoffMinutes = 0
            _state.update { it.copy(error = null) }
            if (s.pausedUntilMillis != null) c.settings.update { it.copy(pausedUntilMillis = null) }
            // Over the limit even though this call went through: stop before Facebook blocks.
            if ((knownQuota() ?: 0) >= 100) pause(System.currentTimeMillis() + 20 * 60_000L)
        } catch (e: GraphApiException) {
            if (e.isRateLimit) {
                backoffMinutes = (if (backoffMinutes == 0) 20 else backoffMinutes * 2).coerceAtMost(120)
                val wait = maxOf(e.regainMinutes ?: 0, backoffMinutes) + 5
                pause(now + wait * 60_000L)
            } else {
                _state.update { it.copy(error = explain(e), authError = e.isAuthError) }
            }
        } catch (e: Exception) {
            _state.update { it.copy(error = "Connexion impossible : ${e.message ?: e.javaClass.simpleName}") }
        } finally {
            c.saveMetricCache()
            val u = c.graph.lastUsage
            if (u != null) c.settings.update { it.copy(quotaPercent = u.percent, quotaSource = u.source, quotaAtMillis = u.atMillis) }
            _state.update {
                it.copy(
                    refreshing = false,
                    quotaPercent = u?.percent ?: it.quotaPercent,
                    quotaSource = u?.source ?: it.quotaSource,
                    callsThisSession = c.graph.callCount,
                )
            }
        }
    }

    private suspend fun pause(until: Long) {
        c.settings.update { it.copy(pausedUntilMillis = until) }
        _state.update { it.copy(pausedUntilMillis = until, error = pausedMessage(until)) }
    }

    private suspend fun refreshLists(s: Settings) {
        val videos = runCatching { c.repository.videos(s.pageId, s.pageToken, limit = 25) }
            .onFailure { if (it is GraphApiException && (it.isRateLimit || it.isAuthError)) throw it }
            .getOrNull()
        val posts = runCatching { c.repository.posts(s.pageId, s.pageToken, limit = 40) }
            .onFailure { if (it is GraphApiException && (it.isRateLimit || it.isAuthError)) throw it }
            .getOrNull()
        _state.update {
            it.copy(videos = videos ?: it.videos, posts = posts ?: it.posts, lastListsMillis = System.currentTimeMillis())
        }
    }

    private suspend fun refreshPageInsights(s: Settings) {
        val ins = try {
            c.repository.pageInsights(s.pageId, s.pageToken)
        } catch (e: GraphApiException) {
            if (e.isRateLimit || e.isAuthError) throw e
            null // missing permission for insights: keep the rest of the dashboard working
        }
        _state.update { it.copy(insights = ins ?: it.insights, lastInsightsMillis = System.currentTimeMillis()) }
    }

    /** One call: followers + latest posts and videos with their counters; merged into the lists. */
    private suspend fun refreshLive(s: Settings) {
        val live = c.repository.liveSnapshot(s.pageId, s.pageToken, postLimit = AppServices.LIVE_ITEMS)
        if (s.pageName != live.page.name && live.page.name.isNotBlank()) c.settings.update { it.copy(pageName = live.page.name) }
        val now = System.currentTimeMillis()
        val st = _state.value
        val videos = withReelViews(s, mergeVideos(st.videos, live.videos), now)
        val posts = mergePosts(st.posts, live.posts)
        val history = c.recordSnapshot(live.page, videos, posts, now)
        val deltas = LiveTracker.deltas(history, sessionStartMillis = st.sessionStartMillis)
        val report = InsightEngine(viralMultiplier = s.viralMultiplier)
            .analyze(videos, posts, st.insights, deltas.videoViewsPerHour, now)
        _state.update {
            it.copy(page = live.page, videos = videos, posts = posts, history = history, live = deltas, report = report, lastLiveMillis = now)
        }
        report.recommendations.filter { it.priority == Priority.CRITICAL }.forEach { r ->
            if (now - (alerted[r.id] ?: 0L) > 12 * 3_600_000L) {
                alerted[r.id] = now
                _alerts.tryEmit(r)
            }
        }
    }

    /**
     * Fresh view counters for the latest reels, so each reel gets its own live views curve.
     * 1 extra call per refresh (or one per reel every 5 min if Facebook refuses the single call);
     * skipped when the quota is high. Errors never break the live refresh.
     */
    private suspend fun withReelViews(s: Settings, videos: List<VideoStats>, now: Long): List<VideoStats> {
        val quota = knownQuota() ?: 0
        if (quota >= 90) return videos
        val batchMode = c.repository.metricCache().reelViewsMode == 1
        val every = (if (batchMode) 5 * 60_000L else s.refreshSeconds.coerceAtLeast(30) * 1000L) * slowdown()
        if (now - lastReelViewsMillis < every - 5_000L) return videos
        val reelIds = videos.filter { it.isReel }.sortedByDescending { it.createdTimeMillis }.map { it.id }
        val fresh = try {
            c.repository.reelViews(s.pageId, s.pageToken, reelIds, limit = AppServices.LIVE_ITEMS)
        } catch (e: GraphApiException) {
            if (e.isAuthError || e.isRateLimit) throw e
            return videos
        } catch (e: Exception) {
            return videos
        }
        lastReelViewsMillis = now
        if (fresh.isEmpty()) return videos
        return videos.map { v ->
            val m = fresh[v.id] ?: return@map v
            v.copy(isReel = true, metrics = v.metrics.copy(scalars = v.metrics.scalars + m.scalars))
        }
    }

    private fun mergeVideos(old: List<VideoStats>, fresh: List<VideoStats>): List<VideoStats> {
        val byId = fresh.associateBy { it.id }
        val merged = old.map { o ->
            val f = byId[o.id] ?: return@map o
            // Keep the richer metrics if the live call came back without insights.
            if (f.metrics.scalars.isEmpty() && f.metrics.objects.isEmpty()) f.copy(metrics = o.metrics, isReel = o.isReel || f.isReel)
            else f.copy(isReel = o.isReel || f.isReel)
        }
        val known = old.map { it.id }.toSet()
        return (fresh.filter { it.id !in known } + merged).sortedByDescending { it.createdTimeMillis }
    }

    private fun mergePosts(old: List<PostStats>, fresh: List<PostStats>): List<PostStats> {
        val byId = fresh.associateBy { it.id }
        val merged = old.map { o -> byId[o.id]?.let { f -> f.copy(metrics = o.metrics + f.metrics) } ?: o }
        val known = old.map { it.id }.toSet()
        return (fresh.filter { it.id !in known } + merged).sortedByDescending { it.createdTimeMillis }
    }

    private fun pausedMessage(until: Long): String {
        val t = java.text.SimpleDateFormat("HH:mm", java.util.Locale.FRANCE).format(java.util.Date(until))
        return "Quota Facebook dépassé : aucun appel jusqu'à $t (chaque appel pendant un blocage repousse la reprise). " +
            "Vérifiez qu'aucune ancienne version ne tourne encore sur le téléphone : elle consomme le même quota."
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
                        error = if (pages.isEmpty()) "Facebook ne liste aucune Page pour ce jeton (fréquent pour une Page gérée via Business). " +
                            "Cliquez « J'ai déjà un ID de Page », puis collez l'ID de la Page et ce même jeton." else null,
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
            tick(force = true)
        }
    }

    /** Manual setup with a Page ID + a Page token (or a user token, converted automatically). */
    fun setManualPage(pageId: String, token: String) {
        scope.launch {
            _state.update { it.copy(renewing = true, error = null) }
            try {
                selectPage(c.repository.resolvePageToken(token, pageId.trim()))
            } catch (e: GraphApiException) {
                _state.update { it.copy(error = explain(e)) }
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: "Connexion impossible") }
            } finally {
                _state.update { it.copy(renewing = false) }
            }
        }
    }

    /** Replaces an expired token for the connected Page, keeping history and settings. */
    fun renewToken(token: String) {
        scope.launch {
            val s = c.settings.current()
            _state.update { it.copy(renewing = true) }
            try {
                val page = c.repository.resolvePageToken(token, s.pageId)
                val isUserToken = page.accessToken != token.trim()
                c.settings.update {
                    it.copy(
                        pageToken = page.accessToken,
                        pageName = page.name.ifBlank { it.pageName },
                        userToken = if (isUserToken) token.trim() else it.userToken,
                    )
                }
                _state.update { it.copy(authError = false, error = null) }
                tick(force = true)
            } catch (e: GraphApiException) {
                _state.update { it.copy(error = explain(e)) }
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: "Connexion impossible") }
            } finally {
                _state.update { it.copy(renewing = false) }
            }
        }
    }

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
        e.isAuthError -> "Jeton refusé par Facebook (code ${e.code}${e.subcode?.let { "/$it" } ?: ""}) : ${e.message}. " +
            "Collez le nouveau jeton dans Réglages › Renouveler le jeton (l'historique est conservé)."
        e.code == 10 || e.code == 200 -> "Autorisation manquante : ${e.message}. Ajoutez read_insights et pages_read_engagement au jeton."
        e.code == 1 || e.code == 2 -> "Facebook a renvoyé une erreur temporaire (${e.code}). L'app allège sa requête et réessaie automatiquement."
        else -> "Erreur Facebook (${e.code}) : ${e.message}"
    }
}
