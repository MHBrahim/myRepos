package com.cryptarabia.dashboard.core

import com.cryptarabia.dashboard.core.api.FacebookRepository
import com.cryptarabia.dashboard.core.api.GraphClient
import com.cryptarabia.dashboard.core.api.MetricCatalog
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RepositoryTest {
    private lateinit var server: MockWebServer
    private val batchCalls = mutableListOf<List<String>>()

    private fun invalid() = """{"error":{"message":"(#100) The value must be a valid insights metric","type":"OAuthException","code":100}}"""
    private fun series(name: String) =
        """{"data":[{"name":"$name","period":"day","values":[{"value":10,"end_time":"2026-11-29T08:00:00+0000"},{"value":12,"end_time":"2026-11-30T08:00:00+0000"}]}]}"""

    /** Fake Graph API: new metric names are "retired" except page_follows; legacy names work. */
    private fun answer(relative: String): Pair<Int, String> {
        val metric = Regex("metric=([a-z0-9_,]+)").find(relative)?.groupValues?.get(1)
        return when {
            relative.contains("/insights") && metric != null -> when (metric) {
                "page_media_view", "page_total_media_view_unique", "page_daily_follows_unique", "page_daily_unfollows_unique",
                "page_daily_follows", "page_actions_post_reactions_total" -> 400 to invalid()
                else -> 200 to series(metric)
            }
            relative.endsWith("/video_insights") -> 200 to """{"data":[
                {"name":"total_video_views","period":"lifetime","values":[{"value":1000}]},
                {"name":"total_video_complete_views","period":"lifetime","values":[{"value":250}]},
                {"name":"total_video_avg_time_watched","period":"lifetime","values":[{"value":15000}]},
                {"name":"total_video_retention_graph","period":"lifetime","values":[{"value":{"0":1,"1":0.8,"2":0.6,"3":0.5}}]},
                {"name":"total_video_stories_by_action_type","period":"lifetime","values":[{"value":{"share":7,"like":40,"comment":3}}]}
            ]}"""
            else -> 404 to """{"error":{"message":"unknown","code":803}}"""
        }
    }

    @BeforeTest fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (request.method == "POST") {
                    val form = request.body.readUtf8().split("&").associate {
                        val (k, v) = it.split("=", limit = 2); k to URLDecoder.decode(v, "UTF-8")
                    }
                    val reqs = Json.parseToJsonElement(form["batch"]!!) as JsonArray
                    val urls = reqs.map { it.jsonObject["relative_url"]!!.jsonPrimitive.content }
                    batchCalls += urls
                    val body = urls.joinToString(",", "[", "]") { u ->
                        val (code, b) = answer(u)
                        """{"code":$code,"body":${kotlinx.serialization.json.JsonPrimitive(b).toString()}}"""
                    }
                    return MockResponse().setBody(body)
                }
                return when {
                    path.contains("/video_reels") -> MockResponse().setBody("""{"data":[{"id":"r1","description":"Reel sur les pyramides","created_time":"2026-11-30T18:00:00+0000","length":45.0,"permalink_url":"/reel/r1"}]}""")
                    path.contains("/videos") -> MockResponse().setBody("""{"data":[{"id":"v1","title":"Le mystère de Baalbek","created_time":"2026-11-28T18:00:00+0000","length":120.0,"comments":{"summary":{"total_count":5}}},{"id":"r1","created_time":"2026-11-30T18:00:00+0000","length":45.0}]}""")
                    else -> MockResponse().setResponseCode(404).setBody("""{"error":{"message":"x","code":803}}""")
                }
            }
        }
        server.start()
    }

    @AfterTest fun tearDown() = server.shutdown()

    private fun repo() = FacebookRepository(GraphClient(OkHttpClient(), "v24.0", server.url("").toString().trimEnd('/')))

    @Test fun `falls back to legacy metric names and caches the choice`() = runTest {
        val r = repo()
        val ins = r.pageInsights("123", "tok", days = 28, nowMillis = 1_764_500_000_000)
        assertEquals("page_impressions", ins[MetricCatalog.VIEWS]!!.apiName)
        assertEquals("page_follows", ins[MetricCatalog.FOLLOWS_TOTAL]!!.apiName)
        assertEquals("page_fan_adds_unique", ins[MetricCatalog.NEW_FOLLOWS]!!.apiName)
        assertNull(ins[MetricCatalog.REACTIONS], "metric with no valid candidate is dropped")
        assertEquals(22.0, ins[MetricCatalog.VIEWS]!!.total())
        assertEquals(12.0, ins[MetricCatalog.FOLLOWS_TOTAL]!!.total(), "cumulative = last value")

        batchCalls.clear()
        r.pageInsights("123", "tok", days = 28, nowMillis = 1_764_500_000_000)
        assertEquals(1, batchCalls.size, "second refresh = one batch")
        assertTrue(batchCalls[0].none { it.contains("page_media_view") }, "retired names not retried")
        assertTrue(batchCalls[0].none { it.contains("page_actions_post_reactions_total") }, "unavailable metric not retried")
    }

    @Test fun `merges videos and reels with insights`() = runTest {
        val vids = repo().videos("123", "tok")
        assertEquals(listOf("r1", "v1"), vids.map { it.id })
        val reel = vids[0]
        assertTrue(reel.isReel)
        assertEquals("https://www.facebook.com/reel/r1", reel.permalink)
        val v = vids[1]
        assertEquals(1000.0, v.views)
        assertEquals(0.25, v.completionRate)
        assertEquals(15.0, v.avgWatchSec)
        assertEquals(7.0, v.shares)
        assertEquals(5.0, v.comments, "comments from summary win over action breakdown")
        assertNotNull(v.retention)
        assertEquals(4, v.retention!!.size)
    }
}
