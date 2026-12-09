package com.cryptarabia.dashboard.core.api

import com.cryptarabia.dashboard.core.api.Parsers.dataArray
import com.cryptarabia.dashboard.core.api.Parsers.str
import com.cryptarabia.dashboard.core.api.Parsers.summaryCount
import com.cryptarabia.dashboard.core.model.ManagedPage
import com.cryptarabia.dashboard.core.model.MetricSeries
import com.cryptarabia.dashboard.core.model.PageInfo
import com.cryptarabia.dashboard.core.model.PageInsights
import com.cryptarabia.dashboard.core.model.PostStats
import com.cryptarabia.dashboard.core.model.RawMetrics
import com.cryptarabia.dashboard.core.model.VideoStats
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * What the repository learned about this Page and API version (valid metric names,
 * supported field expansions). Persisted so a restart does not probe again.
 */
@Serializable
data class MetricCache(
    val apiVersion: String = "",
    /** logical key -> API name that works */
    val page: Map<String, String> = emptyMap(),
    val pageUnavailable: Set<String> = emptySet(),
    val post: List<String>? = null,
    /** Whether `video_insights` can be expanded inside a video list (one call instead of one per video). */
    val videoInsightsExpansion: Boolean? = null,
    /** Live query variant that works (see [FacebookRepository.liveSnapshot]); lower = richer. */
    val liveVariant: Int? = null,
    /** When [liveVariant] was found; richer variants are retried after a few hours (code 1 errors are often temporary). */
    val liveVariantAtMillis: Long? = null,
    /** How reel views are read live: 0 = one call on video_reels with insights, 1 = one batched sub-request per reel. */
    val reelViewsMode: Int? = null,
)

/** Result of the one-call live refresh. */
data class LiveData(val page: PageInfo, val posts: List<PostStats>, val videos: List<VideoStats>)

/**
 * Reads everything the dashboard shows from the Graph API, using as few calls as possible:
 * Facebook counts every request (and every sub-request of a batch) against the hourly quota,
 * so lists embed their insights through field expansion instead of one request per item.
 */
class FacebookRepository(private val client: GraphClient, initial: MetricCache = MetricCache()) {

    @Volatile private var cache: MetricCache = initial

    /** Snapshot of what was learned, to persist. */
    fun metricCache(): MetricCache = cache

    private fun ensureVersion() {
        if (cache.apiVersion != client.apiVersion) cache = MetricCache(apiVersion = client.apiVersion)
    }

    /** Lists the Pages the user token manages, each with its own Page token. */
    suspend fun listPages(userToken: String): List<ManagedPage> {
        val resp = client.get(
            "me/accounts", userToken,
            mapOf("fields" to "id,name,access_token,picture{url}", "limit" to "100"),
        )
        return resp.dataArray().map { it.jsonObject }.mapNotNull { o ->
            ManagedPage(
                id = o.str("id") ?: return@mapNotNull null,
                name = o.str("name").orEmpty(),
                accessToken = o.str("access_token") ?: return@mapNotNull null,
                pictureUrl = Parsers.pictureUrl(o),
            )
        }
    }

    /**
     * Accepts either a Page token or a user token and returns the Page token for [pageId].
     * A Page token answers /me with the Page itself; a user token is exchanged via /me/accounts.
     */
    suspend fun resolvePageToken(token: String, pageId: String): ManagedPage {
        val t = token.trim()
        val me = client.get("me", t, mapOf("fields" to "id,name"))
        if (me.str("id") == pageId) return ManagedPage(pageId, me.str("name").orEmpty(), t, null)
        runCatching { listPages(t).firstOrNull { it.id == pageId } }.getOrNull()?.let { return it }
        // Pages managed through a Business portfolio or granted per-Page ("granular scopes") are often
        // missing from /me/accounts; asking the Page directly for its token works in that case.
        val direct = runCatching { client.get(pageId, t, mapOf("fields" to "id,name,access_token")) }
        direct.getOrNull()?.let { o ->
            val pt = o.str("access_token")
            if (pt != null) return ManagedPage(pageId, o.str("name").orEmpty(), pt, null)
        }
        direct.exceptionOrNull()?.let { if (it is GraphApiException && (it.isAuthError || it.isRateLimit)) throw it }
        throw IllegalStateException(
                "Ce jeton n'a pas accès à la Page $pageId. Générez-le avec le compte qui administre la Page et cochez cette Page lors de l'autorisation.",
            )
    }

    private val pageFields = "id,name,picture{url},followers_count,fan_count,category,link"

    suspend fun pageInfo(pageId: String, token: String): PageInfo =
        parsePage(client.get(pageId, token, mapOf("fields" to pageFields)), pageId)

    private fun parsePage(o: JsonObject, pageId: String) = PageInfo(
        id = o.str("id") ?: pageId,
        name = o.str("name").orEmpty(),
        pictureUrl = Parsers.pictureUrl(o),
        followers = (o["followers_count"] as? JsonPrimitive)?.longOrNull,
        fans = (o["fan_count"] as? JsonPrimitive)?.longOrNull,
        category = o.str("category"),
        link = o.str("link"),
    )

    // ---------------------------------------------------------------- live (1 call)

    private val videoFields = "id,title,description,created_time,length,permalink_url,picture," +
        "likes.summary(true).limit(0),comments.summary(true).limit(0)"
    private val postFields = "id,message,created_time,permalink_url,full_picture,status_type,shares," +
        "reactions.summary(total_count).limit(0),comments.summary(total_count).limit(0),attachments{media_type,type}"

    private companion object {
        const val REEL_VIEW_METRICS = "fb_reels_total_plays,blue_reels_play_count"
    }

    private val postFieldsLight = "id,message,created_time,permalink_url,full_picture," +
        "reactions.summary(total_count).limit(0),comments.summary(total_count).limit(0)"

    private fun postInsightsField(): String? =
        cache.post?.takeIf { it.isNotEmpty() }?.let { "insights.metric(${it.joinToString(",")}).period(lifetime)" }

    /**
     * Followers + latest posts (with counts and views) + the 3 latest videos and Reels (with insights),
     * all in ONE Graph call via nested field expansion. Kept small: Facebook also bills computation time.
     */
    /**
     * One call: Page counters + latest posts and videos. Facebook answers heavy nested queries with
     * "unknown error" (code 1), so lighter variants are tried in turn and the one that works is remembered:
     * 0 = posts + reels + videos with insights, 1 = same without insights, 2 = posts + videos,
     * 3 = posts only (light fields), 4 = Page counters only.
     */
    suspend fun liveSnapshot(
        pageId: String, token: String, postLimit: Int = 10, videoLimit: Int = 3,
        nowMillis: Long = System.currentTimeMillis(),
    ): LiveData {
        ensureVersion()
        val known = cache.liveVariant
        val stale = cache.liveVariantAtMillis?.let { nowMillis - it > 6 * 3_600_000L } ?: true
        val start = if (known == null || (known > 0 && stale)) 0 else known
        var last: Exception? = null
        for (variant in start..4) {
            val withInsights = variant == 0
            val pf = postFields + (if (withInsights) postInsightsField()?.let { ",$it" } ?: "" else "")
            val vf = videoFields + if (withInsights) ",video_insights" else ""
            val fields = when (variant) {
                0, 1 -> "$pageFields,posts.limit($postLimit){$pf},video_reels.limit($videoLimit){$vf},videos.limit($videoLimit){$vf}"
                2 -> "$pageFields,posts.limit($postLimit){$postFields},videos.limit($videoLimit){$videoFields}"
                3 -> "$pageFields,posts.limit($postLimit){$postFieldsLight}"
                else -> pageFields
            }
            try {
                val o = client.get(pageId, token, mapOf("fields" to fields))
                if (variant != known || stale) cache = cache.copy(liveVariant = variant, liveVariantAtMillis = nowMillis)
                val reels = edge(o, "video_reels")
                val reelIds = reels.mapNotNull { it.str("id") }.toSet()
                val videos = (reels + edge(o, "videos")).distinctBy { it.str("id") }
                    .mapNotNull { parseVideo(it, reelIds) }
                    .sortedByDescending { it.createdTimeMillis }
                return LiveData(parsePage(o, pageId), edge(o, "posts").mapNotNull { parsePost(it) }, videos)
            } catch (e: GraphApiException) {
                if (e.isAuthError || e.isRateLimit) throw e
                last = e
            }
        }
        throw last ?: IllegalStateException("live query failed")
    }

    /**
     * Live view counters of the latest reels, kept light so it can run on every refresh.
     * Mode 0 = a single call (video_reels with only the play metrics); if Facebook refuses it,
     * mode 1 = one batched sub-request per known reel (costs [limit] calls, so call it less often).
     */
    suspend fun reelViews(pageId: String, token: String, knownReelIds: List<String>, limit: Int = 8): Map<String, RawMetrics> {
        ensureVersion()
        if (cache.reelViewsMode != 1) {
            try {
                val resp = client.get(
                    "$pageId/video_reels", token,
                    mapOf("fields" to "id,video_insights.metric($REEL_VIEW_METRICS)", "limit" to "$limit"),
                )
                cache = cache.copy(reelViewsMode = 0)
                return resp.dataArray().map { it.jsonObject }.mapNotNull { o ->
                    val id = o.str("id") ?: return@mapNotNull null
                    val m = (o["video_insights"] as? JsonObject)?.let { Parsers.parseLifetime(it) } ?: return@mapNotNull null
                    if (m.scalars.isEmpty()) null else id to m
                }.toMap()
            } catch (e: GraphApiException) {
                if (e.isAuthError || e.isRateLimit) throw e
                cache = cache.copy(reelViewsMode = 1)
            }
        }
        val ids = knownReelIds.take(limit)
        if (ids.isEmpty()) return emptyMap()
        val results = client.batch(ids.map { "$it/video_insights?metric=$REEL_VIEW_METRICS" }, token)
        return ids.mapIndexedNotNull { i, id ->
            val m = results[i].getOrNull()?.let { Parsers.parseLifetime(it) } ?: return@mapIndexedNotNull null
            if (m.scalars.isEmpty()) null else id to m
        }.toMap()
    }

    private fun edge(o: JsonObject, name: String): List<JsonObject> =
        (o[name] as? JsonObject)?.dataArray()?.map { it.jsonObject }.orEmpty()

    // ---------------------------------------------------------------- page insights

    /** Daily Page metrics for the last [days] days (max 90). One call once metric names are known. */
    suspend fun pageInsights(pageId: String, token: String, days: Int = 56, nowMillis: Long = System.currentTimeMillis()): PageInsights {
        ensureVersion()
        val until = nowMillis / 1000
        val since = until - days.coerceIn(2, 90) * 86_400L
        val wanted = MetricCatalog.page.filter { it.key !in cache.pageUnavailable }
        val known = wanted.all { it.key in cache.page }
        if (known && wanted.isNotEmpty()) {
            try {
                val names = wanted.map { cache.page.getValue(it.key) }
                val resp = client.get(
                    "$pageId/insights", token,
                    mapOf("metric" to names.joinToString(","), "period" to "day", "since" to "$since", "until" to "$until"),
                )
                val byName = Parsers.parseSeriesByName(resp)
                return PageInsights(
                    wanted.mapNotNull { m ->
                        val n = cache.page.getValue(m.key)
                        byName[n]?.let { m.key to MetricSeries(m.key, n, m.label, m.cumulative, it) }
                    }.toMap(),
                )
            } catch (e: GraphApiException) {
                if (e.isAuthError || e.isRateLimit) throw e
                cache = cache.copy(page = emptyMap(), pageUnavailable = emptySet()) // a name was retired: probe again
            }
        }
        return probePageInsights(pageId, token, since, until)
    }

    /** First run: try each candidate name (batched) and remember the ones that work. */
    private suspend fun probePageInsights(pageId: String, token: String, since: Long, until: Long): PageInsights {
        val out = HashMap<String, MetricSeries>()
        val resolved = HashMap(cache.page)
        val unavailable = HashSet(cache.pageUnavailable)
        val candidateIndex = HashMap<String, Int>()
        var toTry = MetricCatalog.page.filter { it.key !in unavailable }
        var rounds = 0
        while (toTry.isNotEmpty() && rounds < 4) {
            rounds++
            val names = toTry.map { m -> resolved[m.key] ?: m.candidates[candidateIndex.getOrDefault(m.key, 0)] }
            val results = client.batch(names.map { "$pageId/insights?metric=$it&period=day&since=$since&until=$until" }, token)
            val next = ArrayList<LogicalMetric>()
            toTry.forEachIndexed { i, m ->
                val name = names[i]
                results[i].fold(
                    onSuccess = { resp ->
                        resolved[m.key] = name
                        out[m.key] = MetricSeries(m.key, name, m.label, m.cumulative, Parsers.parseSeries(resp))
                    },
                    onFailure = { e ->
                        if (e is GraphApiException && (e.isAuthError || e.isRateLimit)) throw e
                        if (e is GraphApiException && (e.code == 100 || e.code == 3001)) {
                            resolved.remove(m.key)
                            val nextIdx = m.candidates.indexOf(name) + 1
                            if (nextIdx < m.candidates.size) { candidateIndex[m.key] = nextIdx; next += m } else unavailable += m.key
                        }
                    },
                )
            }
            toTry = next
        }
        cache = cache.copy(page = resolved, pageUnavailable = unavailable)
        return PageInsights(out)
    }

    // ---------------------------------------------------------------- videos

    /** Latest videos and Reels with their lifetime insights (2 calls when expansion works). */
    suspend fun videos(pageId: String, token: String, limit: Int = 30): List<VideoStats> {
        ensureVersion()
        if (cache.videoInsightsExpansion != false) {
            try {
                val list = listVideos(pageId, token, limit, "$videoFields,video_insights")
                cache = cache.copy(videoInsightsExpansion = true)
                return list
            } catch (e: GraphApiException) {
                if (e.isAuthError || e.isRateLimit) throw e
                cache = cache.copy(videoInsightsExpansion = false)
            }
        }
        return withInsights(listVideos(pageId, token, limit, videoFields), token)
    }

    private suspend fun listVideos(pageId: String, token: String, limit: Int, fields: String): List<VideoStats> {
        val params = mapOf("fields" to fields, "limit" to "$limit")
        val v = runCatching { client.get("$pageId/videos", token, params) }
        val r = runCatching { client.get("$pageId/video_reels", token, params) }
        listOf(v, r).forEach { res ->
            (res.exceptionOrNull() as? GraphApiException)?.let { if (it.isAuthError || it.isRateLimit) throw it }
        }
        if (v.isFailure && r.isFailure) throw v.exceptionOrNull()!!
        val reels = r.getOrNull()?.dataArray()?.map { it.jsonObject }.orEmpty()
        val vids = v.getOrNull()?.dataArray()?.map { it.jsonObject }.orEmpty()
        val reelIds = reels.mapNotNull { it.str("id") }.toSet()
        return (reels + vids).distinctBy { it.str("id") }.mapNotNull { parseVideo(it, reelIds) }
            .sortedByDescending { it.createdTimeMillis }.take(limit)
    }

    private fun parseVideo(o: JsonObject, reelIds: Set<String>): VideoStats? {
        val id = o.str("id") ?: return null
        val link = o.str("permalink_url")?.let { if (it.startsWith("/")) "https://www.facebook.com$it" else it }
        val metrics = (o["video_insights"] as? JsonObject)?.let { Parsers.parseLifetime(it) } ?: RawMetrics()
        return VideoStats(
            id = id,
            title = o.str("title").orEmpty(),
            description = o.str("description").orEmpty(),
            createdTimeMillis = Parsers.parseTime(o.str("created_time")) ?: 0L,
            lengthSec = (o["length"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
            permalink = link,
            thumbnailUrl = Parsers.pictureUrl(o),
            isReel = id in reelIds || link?.contains("/reel/") == true,
            likesCount = o.summaryCount("likes"),
            commentsCount = o.summaryCount("comments"),
            metrics = metrics,
        )
    }

    /** Fallback when insights cannot be expanded in a list: one batched sub-request per video. */
    suspend fun withInsights(videos: List<VideoStats>, token: String): List<VideoStats> {
        if (videos.isEmpty()) return videos
        val results = client.batch(videos.map { "${it.id}/video_insights" }, token)
        return videos.mapIndexed { i, v ->
            val m = results[i].getOrNull()?.let { Parsers.parseLifetime(it) }
            if (m == null || (m.scalars.isEmpty() && m.objects.isEmpty())) v else v.copy(metrics = m)
        }
    }

    // ---------------------------------------------------------------- posts

    /** Latest posts with counts and lifetime insights (1 call once metric names are known). */
    suspend fun posts(pageId: String, token: String, limit: Int = 40): List<PostStats> {
        ensureVersion()
        if (cache.post == null) {
            val first = client.get("$pageId/posts", token, mapOf("fields" to "id", "limit" to "1")).dataArray().firstOrNull()?.jsonObject?.str("id")
            cache = cache.copy(post = first?.let { resolvePostMetrics(it, token) } ?: return emptyList())
        }
        val ins = postInsightsField()
        val fields = postFields + (ins?.let { ",$it" } ?: "")
        val resp = try {
            client.get("$pageId/posts", token, mapOf("fields" to fields, "limit" to "$limit"))
        } catch (e: GraphApiException) {
            if (e.isAuthError || e.isRateLimit || ins == null) throw e
            cache = cache.copy(post = null)
            client.get("$pageId/posts", token, mapOf("fields" to postFields, "limit" to "$limit"))
        }
        return resp.dataArray().mapNotNull { parsePost(it.jsonObject) }
    }

    private fun parsePost(o: JsonObject): PostStats? {
        val id = o.str("id") ?: return null
        return PostStats(
        id = id,
        message = o.str("message").orEmpty(),
        createdTimeMillis = Parsers.parseTime(o.str("created_time")) ?: 0L,
        permalink = o.str("permalink_url"),
        pictureUrl = o.str("full_picture"),
        format = Parsers.postFormat(o),
        reactions = o.summaryCount("reactions") ?: 0L,
        comments = o.summaryCount("comments") ?: 0L,
        shares = Parsers.sharesCount(o),
        metrics = (o["insights"] as? JsonObject)?.let { Parsers.parseLifetime(it).scalars } ?: emptyMap(),
        )
    }

    /** Tries every candidate post metric on one post and keeps the first valid name per metric. */
    private suspend fun resolvePostMetrics(postId: String, token: String): List<String> {
        val all = MetricCatalog.post.flatMap { m -> m.candidates.map { m.key to it } }
        val results = client.batch(all.map { "$postId/insights?metric=${it.second}&period=lifetime" }, token)
        results.forEach { r -> (r.exceptionOrNull() as? GraphApiException)?.let { if (it.isRateLimit || it.isAuthError) throw it } }
        val ok = all.filterIndexed { i, _ -> results[i].isSuccess }
        return ok.groupBy { it.first }.values.map { it.first().second }
    }

    /** Forget everything learned, e.g. after changing Page. */
    fun resetMetricCache() {
        cache = MetricCache(apiVersion = client.apiVersion)
    }
}
