package com.cryptarabia.dashboard.core

import com.cryptarabia.dashboard.core.analytics.Category
import com.cryptarabia.dashboard.core.analytics.InsightEngine
import com.cryptarabia.dashboard.core.analytics.LiveTracker
import com.cryptarabia.dashboard.core.analytics.Priority
import com.cryptarabia.dashboard.core.api.MetricCatalog
import com.cryptarabia.dashboard.core.model.MetricPoint
import com.cryptarabia.dashboard.core.model.MetricSeries
import com.cryptarabia.dashboard.core.model.PageInsights
import com.cryptarabia.dashboard.core.model.RawMetrics
import com.cryptarabia.dashboard.core.model.Snapshot
import com.cryptarabia.dashboard.core.model.VideoStats
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class InsightEngineTest {
    private val now = ZonedDateTime.of(2026, 12, 2, 12, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
    private val day = 86_400_000L

    private fun video(
        id: String, daysAgo: Double, hourUtc: Int, views: Double, length: Double,
        retention3s: Double = 0.4, shares: Double = 1.0, reel: Boolean = false, followers: Double? = null,
    ): VideoStats {
        val created = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now - (daysAgo * day).toLong()), ZoneOffset.UTC)
            .withHour(hourUtc).toInstant().toEpochMilli()
        // 41-point curve: drop to retention3s at 3 s, then linear decay with a cliff at 60 %.
        val idx3 = (3.0 / length * 40).toInt().coerceAtLeast(1)
        val curve = (0..40).associate { i ->
            val v = when {
                i == 0 -> 1.0
                i <= idx3 -> 1.0 - (1.0 - retention3s) * i / idx3
                i < 24 -> retention3s * (1 - 0.01 * (i - idx3))
                else -> retention3s * 0.5 * (1 - 0.01 * (i - 24))
            }
            i.toString() to v
        }
        val scalars = mutableMapOf("total_video_views" to views, "total_video_complete_views" to views * 0.2, "total_video_avg_time_watched" to length * 400)
        followers?.let { scalars["post_video_followers"] = it }
        return VideoStats(
            id, "Vidéo $id", "", created, length, null, null, reel, null, null,
            RawMetrics(
                scalars,
                mapOf(
                    "total_video_retention_graph" to curve,
                    "total_video_stories_by_action_type" to mapOf("share" to shares, "like" to views * 0.02, "comment" to views * 0.002),
                ),
            ),
        )
    }

    private val videos = listOf(
        // short evening videos do well
        video("a", 2.0, 19, 9000.0, 25.0, followers = 40.0),
        video("b", 4.0, 19, 8000.0, 28.0, followers = 30.0),
        video("c", 6.0, 20, 7000.0, 20.0, followers = 10.0),
        video("d", 8.0, 9, 1500.0, 120.0),
        video("e", 10.0, 9, 1200.0, 150.0),
        video("f", 12.0, 10, 1000.0, 130.0),
        video("g", 14.0, 9, 1100.0, 140.0),
        video("h", 16.0, 10, 900.0, 160.0),
        video("i", 18.0, 19, 40000.0, 27.0), // outlier
    )

    @Test fun `detects weak hook, best length, timing and outliers`() {
        val r = InsightEngine(zone = ZoneOffset.UTC).analyze(videos, emptyList(), null, nowMillis = now)
        val ids = r.recommendations.map { it.id }
        assertTrue("hook-weak" in ids, ids.toString())
        assertTrue("length" in ids, ids.toString())
        val length = r.recommendations.first { it.id == "length" }
        assertTrue(length.title.contains("< 30 s"), length.title)
        assertTrue("time-best" in ids, ids.toString())
        assertTrue(r.recommendations.first { it.id == "time-best" }.title.contains("18h"))
        assertTrue("outliers" in ids)
        assertEquals(listOf("i", "a", "b"), r.recommendations.first { it.id == "outliers" }.relatedVideoIds, "sorted by views, max 3")
        assertTrue("shares-low" in ids)
        assertTrue("conversion" in ids)
        assertTrue("dropoff" in ids)
        val drop = assertNotNull(r.medianDropOffPosition)
        assertTrue(drop in 0.55..0.62, "drop at $drop")
        assertEquals(0.4, r.medianHook3s!!, 0.02)
        // priorities are sorted
        assertEquals(r.recommendations.sortedBy { it.priority.ordinal }, r.recommendations)
        assertEquals(7 * 24, r.heatmap.size)
    }

    @Test fun `live velocity triggers a critical viral alert`() {
        val r = InsightEngine(zone = ZoneOffset.UTC).analyze(videos, emptyList(), null, liveViewsPerHour = mapOf("a" to 5000.0), nowMillis = now)
        val first = r.recommendations.first()
        assertEquals(Priority.CRITICAL, first.priority)
        assertEquals(Category.VIRAL, first.category)
        assertEquals(listOf("a"), first.relatedVideoIds)
    }

    @Test fun `growth rules read follows and unfollows`() {
        fun s(key: String, vals: List<Double>) = MetricSeries(key, key, key, false, vals.mapIndexed { i, v -> MetricPoint(now - (vals.size - i) * day, v) })
        val adds = s(MetricCatalog.NEW_FOLLOWS, List(7) { 100.0 } + List(7) { 50.0 })
        val removes = s(MetricCatalog.UNFOLLOWS, List(13) { 5.0 } + listOf(60.0))
        val r = InsightEngine(zone = ZoneOffset.UTC).analyze(videos, emptyList(), PageInsights(mapOf(adds.key to adds, removes.key to removes)), nowMillis = now)
        val ids = r.recommendations.map { it.id }
        assertTrue("growth-down" in ids, ids.toString())
        assertTrue("unfollow-spike" in ids, ids.toString())
        val kpi = r.kpis.first { it.key == MetricCatalog.NEW_FOLLOWS }
        assertEquals(350.0, kpi.value)
        assertEquals(-0.5, kpi.change!!, 1e-9)
    }

    @Test fun `quiet with too little data`() {
        val r = InsightEngine().analyze(videos.take(2), emptyList(), null, nowMillis = now)
        assertTrue(r.recommendations.none { it.category == Category.TIMING || it.category == Category.LENGTH })
    }

    @Test fun `live tracker computes velocity`() {
        val h = listOf(
            Snapshot(now - 3_600_000, 1000, null, mapOf("a" to 100.0)),
            Snapshot(now - 1_800_000, 1004, null, mapOf("a" to 400.0)),
            Snapshot(now, 1010, null, mapOf("a" to 700.0)),
        )
        val d = LiveTracker.deltas(h)
        assertEquals(10L, d.followersDelta)
        assertEquals(600.0, d.videoViewsPerHour["a"]!!, 1e-6)
        assertEquals(300.0, d.videoViewsSinceLast["a"])
    }
}
