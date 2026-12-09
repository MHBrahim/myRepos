package com.cryptarabia.dashboard.core

import com.cryptarabia.dashboard.core.api.FacebookRepository
import com.cryptarabia.dashboard.core.api.GraphApiException
import com.cryptarabia.dashboard.core.api.GraphClient
import com.cryptarabia.dashboard.core.api.MetricCatalog
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.net.URLDecoder
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fake Graph API that counts calls the way Facebook does (each batch sub-request = 1 call). */
class RepositoryTest {
    private lateinit var server: MockWebServer
    private var heavyFails = false
    private var reelExpansionFails = false
    private val calls = mutableListOf<String>()
    private var supportsVideoExpansion = true
    private var rateLimited = false

    private val retired = setOf(
        "page_media_view", "page_total_media_view_unique", "page_daily_follows_unique", "page_daily_unfollows_unique",
        "page_daily_follows", "page_actions_post_reactions_total", "post_media_view", "post_total_media_view_unique",
    )
    private fun err(code: Int, msg: String = "(#$code) error") = """{"error":{"message":"$msg","type":"OAuthException","code":$code}}"""
    private fun metricData(name: String) =
        """{"name":"$name","period":"day","values":[{"value":10,"end_time":"2026-11-29T08:00:00+0000"},{"value":12,"end_time":"2026-11-30T08:00:00+0000"}]}"""
    private val videoInsights = """{"data":[
        {"name":"total_video_views","period":"lifetime","values":[{"value":1000}]},
        {"name":"total_video_complete_views","period":"lifetime","values":[{"value":250}]},
        {"name":"total_video_avg_time_watched","period":"lifetime","values":[{"value":15000}]},
        {"name":"total_video_retention_graph","period":"lifetime","values":[{"value":{"0":1,"1":0.8,"2":0.6,"3":0.5}}]},
        {"name":"total_video_stories_by_action_type","period":"lifetime","values":[{"value":{"share":7,"like":40,"comment":3}}]}
    ]}"""
    private fun postNode(id: String, withInsights: Boolean) = """{"id":"$id","message":"Post $id","created_time":"2026-11-30T18:00:00+0000",
        "reactions":{"data":[],"summary":{"total_count":12}},"comments":{"data":[],"summary":{"total_count":3}},"shares":{"count":2}""" +
        (if (withInsights) ""","insights":{"data":[{"name":"post_impressions","period":"lifetime","values":[{"value":500}]}]}""" else "") + "}"
    private fun videoNode(id: String, withInsights: Boolean, reel: Boolean) =
        """{"id":"$id","title":"Vidéo $id","created_time":"2026-11-${if (reel) 30 else 28}T18:00:00+0000","length":45.0""" +
            (if (reel) ""","permalink_url":"/reel/$id"""" else "") +
            ""","comments":{"data":[],"summary":{"total_count":5}}""" +
            (if (withInsights) ""","video_insights":$videoInsights""" else "") + "}"

    /** Handles one request (GET path or batch relative URL). */
    private fun answer(url: String): Pair<Int, String> {
        if (rateLimited) return 400 to err(4, "Application request limit reached")
        val q = URLDecoder.decode(url, "UTF-8")
        val metric = Regex("metric=([a-z0-9_,]+)").find(q)?.groupValues?.get(1)
        val fields = Regex("fields=([^&]+)").find(q)?.groupValues?.get(1).orEmpty()
        val wantsVideoInsights = fields.contains("video_insights")
        if (heavyFails && fields.contains("video_reels")) return 500 to err(1, "An unknown error has occurred.")
        return when {
            q.contains("/me/accounts") && q.contains("access_token=BIZTOK") -> 200 to """{"data":[]}"""
            q.contains("/123?") && fields == "id,name,access_token" -> 200 to """{"id":"123","name":"Cryptarabia","access_token":"PAGETOK"}"""
            q.contains("/me/accounts") -> 200 to """{"data":[{"id":"123","name":"Cryptarabia","access_token":"PAGETOK"}]}"""
            q.contains("/me?") -> 200 to (if (q.contains("access_token=PAGETOK")) """{"id":"123","name":"Cryptarabia"}""" else """{"id":"999","name":"User"}""")
            q.contains("/insights") && metric != null -> {
                val names = metric.split(",")
                if (names.any { it in retired }) 400 to err(100, "(#100) The value must be a valid insights metric")
                else 200 to names.joinToString(",", """{"data":[""", "]}") { metricData(it) }
            }
            q.contains("/video_reels") && fields.startsWith("id,video_insights.metric") ->
                if (reelExpansionFails) 500 to err(1, "An unknown error has occurred.")
                else 200 to """{"data":[{"id":"r1","video_insights":{"data":[{"name":"fb_reels_total_plays","period":"lifetime","values":[{"value":1500}]}]}}]}"""
            q.contains("/video_insights") && q.contains("metric=fb_reels_total_plays") ->
                200 to """{"data":[{"name":"fb_reels_total_plays","period":"lifetime","values":[{"value":1600}]}]}"""
            q.contains("/video_insights") -> 200 to videoInsights
            wantsVideoInsights && !supportsVideoExpansion -> 400 to err(100, "(#100) Unknown field video_insights")
            q.contains("fields=") && fields.contains("posts.limit") -> 200 to """{"id":"123","name":"Cryptarabia","followers_count":22048,"fan_count":22000,
                "posts":{"data":[${postNode("p1", fields.contains("insights.metric"))}]},
                "video_reels":{"data":[${videoNode("r1", wantsVideoInsights, true)}]},
                "videos":{"data":[${videoNode("v1", wantsVideoInsights, false)},${videoNode("r1", wantsVideoInsights, false)}]}}"""
            q.contains("/video_reels") -> 200 to """{"data":[${videoNode("r1", wantsVideoInsights, true)}]}"""
            q.contains("/videos") -> 200 to """{"data":[${videoNode("v1", wantsVideoInsights, false)},${videoNode("r1", wantsVideoInsights, false)}]}"""
            q.contains("/posts") && fields == "id" -> 200 to """{"data":[{"id":"p1"}]}"""
            q.contains("/posts") -> 200 to """{"data":[${postNode("p1", fields.contains("insights.metric"))},${postNode("p2", fields.contains("insights.metric"))}]}"""
            else -> 404 to err(803)
        }
    }

    @BeforeTest fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val headers = """{"call_count":42,"total_cputime":10,"total_time":12}"""
                if (request.method == "POST") {
                    val form = request.body.readUtf8().split("&").associate {
                        val (k, v) = it.split("=", limit = 2); k to URLDecoder.decode(v, "UTF-8")
                    }
                    val urls = (Json.parseToJsonElement(form["batch"]!!) as JsonArray).map { it.jsonObject["relative_url"]!!.jsonPrimitive.content }
                    calls += urls
                    if (rateLimited) return MockResponse().setResponseCode(400).setBody(err(4))
                    val body = urls.joinToString(",", "[", "]") { u ->
                        val (code, b) = answer("/$u")
                        """{"code":$code,"body":${JsonPrimitive(b)}}"""
                    }
                    return MockResponse().setBody(body).addHeader("X-App-Usage", headers)
                }
                val path = request.path.orEmpty()
                calls += path
                val (code, body) = answer(path)
                return MockResponse().setResponseCode(code).setBody(body).addHeader("X-App-Usage", headers)
                    .apply { if (rateLimited) addHeader("X-Page-Usage", """{"call_count":100,"estimated_time_to_regain_access":17}""") }
            }
        }
        server.start()
    }

    @AfterTest fun tearDown() = server.shutdown()

    private val client by lazy { GraphClient(OkHttpClient(), "v24.0", server.url("").toString().trimEnd('/')) }
    private fun repo() = FacebookRepository(client)

    @Test fun `page insights probe once then use a single call`() = runTest {
        val r = repo()
        val ins = r.pageInsights("123", "tok", days = 28, nowMillis = 1_764_500_000_000)
        assertEquals("page_impressions", ins[MetricCatalog.VIEWS]!!.apiName)
        assertEquals("page_fan_adds_unique", ins[MetricCatalog.NEW_FOLLOWS]!!.apiName)
        assertNull(ins[MetricCatalog.REACTIONS])
        assertEquals(22.0, ins[MetricCatalog.VIEWS]!!.total())
        assertEquals(12.0, ins[MetricCatalog.FOLLOWS_TOTAL]!!.total())

        calls.clear()
        val again = r.pageInsights("123", "tok", days = 28, nowMillis = 1_764_500_000_000)
        assertEquals(1, calls.size, "second refresh = one call: $calls")
        assertEquals(ins.series.keys, again.series.keys)

        // A restarted app reuses the persisted cache: still one call.
        calls.clear()
        FacebookRepository(client, r.metricCache()).pageInsights("123", "tok", days = 28, nowMillis = 1_764_500_000_000)
        assertEquals(1, calls.size)
    }

    @Test fun `live snapshot is one call with posts and videos`() = runTest {
        val r = repo()
        r.posts("123", "tok") // learns post metric names
        calls.clear()
        val live = r.liveSnapshot("123", "tok")
        assertEquals(1, calls.size)
        assertEquals(22048L, live.page.followers)
        assertEquals(listOf("r1", "v1"), live.videos.map { it.id })
        assertTrue(live.videos[0].isReel)
        assertEquals(1000.0, live.videos[1].views)
        val p = live.posts.single()
        assertEquals(12L, p.reactions); assertEquals(3L, p.comments); assertEquals(2L, p.shares)
        assertEquals(500.0, p.views)
    }

    @Test fun `videos use insight expansion and fall back to batch`() = runTest {
        val r = repo()
        val vids = r.videos("123", "tok")
        assertEquals(2, calls.size, "videos + reels lists only: $calls")
        val v = vids.first { it.id == "v1" }
        assertEquals(1000.0, v.views)
        assertEquals(0.25, v.completionRate)
        assertEquals(15.0, v.avgWatchSec)
        assertEquals(7.0, v.shares)
        assertEquals(5.0, v.comments)
        assertNotNull(v.retention)

        supportsVideoExpansion = false
        calls.clear()
        val r2 = repo()
        val vids2 = r2.videos("123", "tok")
        assertEquals(1000.0, vids2.first { it.id == "v1" }.views)
        assertEquals(false, r2.metricCache().videoInsightsExpansion)
    }

    @Test fun `posts embed insights in one call`() = runTest {
        val r = repo()
        r.posts("123", "tok")
        calls.clear()
        val posts = r.posts("123", "tok")
        assertEquals(1, calls.size)
        assertEquals(listOf(500.0, 500.0), posts.map { it.views })
        assertEquals(listOf("post_impressions", "post_impressions_unique", "post_clicks").filter { it in r.metricCache().post!! }, r.metricCache().post)
    }

    @Test fun `rate limit carries quota and regain time`() = runTest {
        val r = repo()
        rateLimited = false
        val ok = runCatching { r.liveSnapshot("123", "tok") }
        assertTrue(ok.isSuccess)
        assertEquals(42, client.lastUsage!!.percent)
        rateLimited = true
        val e = assertFailsWith<GraphApiException> { r.liveSnapshot("123", "tok") }
        assertTrue(e.isRateLimit)
        assertEquals(17, e.regainMinutes)
        assertEquals(100, client.lastUsage!!.percent)
    }

    @Test fun `user or page token resolves to the page token`() = runTest {
        val r = repo()
        assertEquals("PAGETOK", r.resolvePageToken("USERTOK", "123").accessToken)
        assertEquals("PAGETOK", r.resolvePageToken("PAGETOK", "123").accessToken)
        assertEquals("Cryptarabia", r.resolvePageToken("PAGETOK", "123").name)
        assertEquals("PAGETOK", r.resolvePageToken("BIZTOK", "123").accessToken)
        assertFailsWith<IllegalStateException> { r.resolvePageToken("USERTOK", "777") }
    }

    @Test fun `live snapshot falls back to a lighter query on unknown error`() = runTest {
        heavyFails = true
        val r = repo()
        val live = r.liveSnapshot("123", "tok")
        assertEquals(22048L, live.page.followers)
        assertEquals(listOf("p1"), live.posts.map { it.id })
        assertEquals(2, r.metricCache().liveVariant)
        calls.clear()
        r.liveSnapshot("123", "tok")
        assertEquals(1, calls.size)
    }

    @Test fun `reel views in one call, batch fallback per reel`() = runTest {
        val r = repo()
        calls.clear()
        assertEquals(1500.0, r.reelViews("123", "tok", listOf("r1"))["r1"]?.scalars?.get("fb_reels_total_plays"))
        assertEquals(1, calls.size)
        reelExpansionFails = true
        val r2 = repo()
        assertEquals(1600.0, r2.reelViews("123", "tok", listOf("r1", "r2"))["r1"]?.scalars?.get("fb_reels_total_plays"))
        assertEquals(1, r2.metricCache().reelViewsMode)
    }
}
