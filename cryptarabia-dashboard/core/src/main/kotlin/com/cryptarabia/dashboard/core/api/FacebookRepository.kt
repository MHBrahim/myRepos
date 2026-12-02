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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Reads everything the dashboard shows from the Graph API.
 * Metric names are probed once per session (see [MetricCatalog]) and cached.
 */
class FacebookRepository(private val client: GraphClient) {

    /** logical key -> API name that worked */
    private val resolvedPage = ConcurrentHashMap<String, String>()
    private val unavailablePage = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var resolvedPost: List<String>? = null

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

    suspend fun pageInfo(pageId: String, token: String): PageInfo {
        val o = client.get(
            pageId, token,
            mapOf("fields" to "id,name,picture{url},followers_count,fan_count,category,link"),
        )
        return PageInfo(
            id = o.str("id") ?: pageId,
            name = o.str("name").orEmpty(),
            pictureUrl = Parsers.pictureUrl(o),
            followers = (o["followers_count"] as? JsonPrimitive)?.longOrNull,
            fans = (o["fan_count"] as? JsonPrimitive)?.longOrNull,
            category = o.str("category"),
            link = o.str("link"),
        )
    }

    /** Daily Page metrics for the last [days] days (max 90). */
    suspend fun pageInsights(pageId: String, token: String, days: Int = 56, nowMillis: Long = System.currentTimeMillis()): PageInsights {
        val until = nowMillis / 1000
        val since = until - days.coerceIn(2, 90) * 86_400L
        val out = HashMap<String, MetricSeries>()
        val candidateIndex = HashMap<String, Int>()
        var toTry = MetricCatalog.page.filter { it.key !in unavailablePage }
        var rounds = 0
        while (toTry.isNotEmpty() && rounds < 4) {
            rounds++
            val names = toTry.map { m ->
                resolvedPage[m.key] ?: m.candidates[candidateIndex.getOrDefault(m.key, 0)]
            }
            val results = client.batch(
                names.map { "$pageId/insights?metric=$it&period=day&since=$since&until=$until" }, token,
            )
            val next = ArrayList<LogicalMetric>()
            toTry.forEachIndexed { i, m ->
                val name = names[i]
                results[i].fold(
                    onSuccess = { resp ->
                        resolvedPage[m.key] = name
                        out[m.key] = MetricSeries(m.key, name, m.label, m.cumulative, Parsers.parseSeries(resp))
                    },
                    onFailure = { e ->
                        val invalidMetric = e is GraphApiException && (e.code == 100 || e.code == 3001)
                        if (invalidMetric) {
                            resolvedPage.remove(m.key)
                            val nextIdx = m.candidates.indexOf(name) + 1
                            if (nextIdx < m.candidates.size) {
                                candidateIndex[m.key] = nextIdx
                                next += m
                            } else {
                                unavailablePage += m.key
                            }
                        } else if (e is GraphApiException && (e.isAuthError || e.isRateLimit)) {
                            throw e
                        }
                        // other transient errors: skip this metric for this refresh
                    },
                )
            }
            toTry = next
        }
        return PageInsights(out)
    }

    private val videoFieldsFull =
        "id,title,description,created_time,length,permalink_url,picture,likes.summary(true).limit(0),comments.summary(true).limit(0)"
    private val videoFieldsBasic = "id,title,description,created_time,length,permalink_url,picture"

    private suspend fun listVideoNodes(pageId: String, edge: String, token: String, limit: Int): List<JsonObject> {
        val resp = try {
            client.get("$pageId/$edge", token, mapOf("fields" to videoFieldsFull, "limit" to "$limit"))
        } catch (e: GraphApiException) {
            if (e.code != 100) throw e
            client.get("$pageId/$edge", token, mapOf("fields" to videoFieldsBasic, "limit" to "$limit"))
        }
        return resp.dataArray().map { it.jsonObject }
    }

    /** Latest videos and Reels with their lifetime insights. */
    suspend fun videos(pageId: String, token: String, limit: Int = 30): List<VideoStats> = coroutineScope {
        val videos = async { runCatching { listVideoNodes(pageId, "videos", token, limit) } }
        val reels = async { runCatching { listVideoNodes(pageId, "video_reels", token, limit) } }
        val v = videos.await()
        val r = reels.await()
        if (v.isFailure && r.isFailure) throw v.exceptionOrNull()!!
        val reelIds = r.getOrDefault(emptyList()).mapNotNull { it.str("id") }.toSet()
        val nodes = (r.getOrDefault(emptyList()) + v.getOrDefault(emptyList()))
            .distinctBy { it.str("id") }
        val base = nodes.mapNotNull { o ->
            val id = o.str("id") ?: return@mapNotNull null
            val link = o.str("permalink_url")?.let { if (it.startsWith("/")) "https://www.facebook.com$it" else it }
            VideoStats(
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
                metrics = RawMetrics(),
            )
        }.sortedByDescending { it.createdTimeMillis }.take(limit)
        withInsights(base, token)
    }

    /** Refreshes only the insights of already-known videos (used by the live loop). */
    suspend fun withInsights(videos: List<VideoStats>, token: String): List<VideoStats> {
        if (videos.isEmpty()) return videos
        val results = client.batch(videos.map { "${it.id}/video_insights" }, token)
        return videos.mapIndexed { i, v ->
            val m = results[i].getOrNull()?.let { Parsers.parseLifetime(it) }
            if (m == null || (m.scalars.isEmpty() && m.objects.isEmpty())) v else v.copy(metrics = m)
        }
    }

    private val postFields =
        "id,message,created_time,permalink_url,full_picture,status_type,shares," +
            "reactions.summary(total_count).limit(0),comments.summary(total_count).limit(0),attachments{media_type,type}"

    suspend fun posts(pageId: String, token: String, limit: Int = 40): List<PostStats> {
        val resp = client.get("$pageId/posts", token, mapOf("fields" to postFields, "limit" to "$limit"))
        val nodes = resp.dataArray().map { it.jsonObject }
        if (nodes.isEmpty()) return emptyList()

        val metricNames = resolvedPost ?: resolvePostMetrics(nodes.first().str("id")!!, token).also { resolvedPost = it }
        val insights: List<Map<String, Double>> = if (metricNames.isEmpty()) {
            nodes.map { emptyMap() }
        } else {
            val joined = metricNames.joinToString(",")
            client.batch(nodes.map { "${it.str("id")}/insights?metric=$joined&period=lifetime" }, token)
                .map { r -> r.getOrNull()?.let { Parsers.parseLifetime(it).scalars } ?: emptyMap() }
        }
        return nodes.mapIndexedNotNull { i, o ->
            PostStats(
                id = o.str("id") ?: return@mapIndexedNotNull null,
                message = o.str("message").orEmpty(),
                createdTimeMillis = Parsers.parseTime(o.str("created_time")) ?: 0L,
                permalink = o.str("permalink_url"),
                pictureUrl = o.str("full_picture"),
                format = Parsers.postFormat(o),
                reactions = o.summaryCount("reactions") ?: 0L,
                comments = o.summaryCount("comments") ?: 0L,
                shares = Parsers.sharesCount(o),
                metrics = insights[i],
            )
        }
    }

    /** Tries every candidate post metric on one post and keeps the first valid name per metric. */
    private suspend fun resolvePostMetrics(postId: String, token: String): List<String> {
        val all = MetricCatalog.post.flatMap { m -> m.candidates.map { m.key to it } }
        val results = client.batch(all.map { "$postId/insights?metric=${it.second}&period=lifetime" }, token)
        val ok = all.filterIndexed { i, _ -> results[i].isSuccess }
        return ok.groupBy { it.first }.values.map { it.first().second }
    }

    /** Forget probed metric names, e.g. after changing API version. */
    fun resetMetricCache() {
        resolvedPage.clear()
        unavailablePage.clear()
        resolvedPost = null
    }
}
