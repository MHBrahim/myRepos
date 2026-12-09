package com.cryptarabia.dashboard.core.model

import kotlinx.serialization.Serializable

/** A Facebook Page the signed-in user manages (from /me/accounts). */
data class ManagedPage(
    val id: String,
    val name: String,
    val accessToken: String,
    val pictureUrl: String?,
)

data class PageInfo(
    val id: String,
    val name: String,
    val pictureUrl: String?,
    val followers: Long?,
    val fans: Long?,
    val category: String?,
    val link: String?,
)

data class MetricPoint(val endTimeMillis: Long, val value: Double)

/** One logical page metric over time (daily points). */
data class MetricSeries(
    val key: String,
    val apiName: String,
    val label: String,
    val cumulative: Boolean,
    val points: List<MetricPoint>,
) {
    /** For cumulative metrics (e.g. total followers) the latest value, otherwise the sum. */
    fun total(lastDays: Int = points.size): Double {
        val slice = points.takeLast(lastDays)
        if (slice.isEmpty()) return 0.0
        return if (cumulative) slice.last().value else slice.sumOf { it.value }
    }

    /** Same aggregate over the [days] immediately before the last [days]. */
    fun previousTotal(days: Int): Double? {
        if (points.size < days * 2) return null
        val slice = points.dropLast(days).takeLast(days)
        return if (cumulative) slice.last().value else slice.sumOf { it.value }
    }
}

data class PageInsights(val series: Map<String, MetricSeries>) {
    operator fun get(key: String): MetricSeries? = series[key]
}

enum class ContentFormat(val label: String) {
    REEL("Reel"), VIDEO("Vidéo"), PHOTO("Photo"), TEXT("Texte"), LINK("Lien"), LIVE("Live"), OTHER("Autre")
}

/**
 * Raw metrics returned by /{video-id}/video_insights. Facebook returns two shapes:
 * a number (scalars) or a breakdown object (objects), e.g. the retention graph.
 */
data class RawMetrics(
    val scalars: Map<String, Double> = emptyMap(),
    val objects: Map<String, Map<String, Double>> = emptyMap(),
) {
    fun first(vararg names: String): Double? = names.firstNotNullOfOrNull { scalars[it] }
    fun firstObject(vararg names: String): Map<String, Double>? = names.firstNotNullOfOrNull { objects[it] }
}

data class VideoStats(
    val id: String,
    val title: String,
    val description: String,
    val createdTimeMillis: Long,
    val lengthSec: Double,
    val permalink: String?,
    val thumbnailUrl: String?,
    val isReel: Boolean,
    val likesCount: Long?,
    val commentsCount: Long?,
    val metrics: RawMetrics,
) {
    val displayTitle: String
        get() = title.ifBlank { description.lineSequence().firstOrNull { it.isNotBlank() }?.take(90) ?: "(sans titre)" }

    /** Reels: Meta's reel plays (the counter refreshed live); other videos: 3-second views. */
    val views: Double
        get() = (if (isReel) metrics.first("fb_reels_total_plays", "blue_reels_play_count", "total_video_views", "post_video_views")
        else metrics.first("total_video_views", "fb_reels_total_plays", "blue_reels_play_count", "post_video_views")) ?: 0.0

    val uniqueViews: Double?
        get() = metrics.first("total_video_views_unique", "post_impressions_unique")

    val impressions: Double?
        get() = metrics.first("total_video_impressions", "post_impressions")

    val replays: Double? get() = metrics.first("fb_reels_replay_count")

    val avgWatchSec: Double?
        get() = metrics.first("total_video_avg_time_watched", "post_video_avg_time_watched")?.let { it / 1000.0 }

    val totalWatchHours: Double?
        get() = metrics.first("total_video_view_total_time", "post_video_view_time")?.let { it / 3_600_000.0 }

    val completeViews: Double? get() = metrics.first("total_video_complete_views")
    val views10s: Double? get() = metrics.first("total_video_10s_views")
    val views15s: Double? get() = metrics.first("total_video_15s_views")
    val views30s: Double? get() = metrics.first("total_video_30s_views")
    val organicViews: Double? get() = metrics.first("total_video_views_organic")
    val paidViews: Double? get() = metrics.first("total_video_views_paid")
    val followersGained: Double? get() = metrics.first("post_video_followers")

    /** Share of starts watched to the end (0..1). Falls back to avg watch / length. */
    val completionRate: Double?
        get() {
            val c = completeViews
            if (c != null && views > 0) return (c / views).coerceIn(0.0, 1.0)
            return watchRatio
        }

    /** Average watched fraction of the video (0..1+; >1 means replays). */
    val watchRatio: Double?
        get() {
            val avg = avgWatchSec ?: return null
            if (lengthSec <= 0) return null
            return avg / lengthSec
        }

    /**
     * Retention curve: fraction of viewers still watching at each point (0..1).
     * Facebook returns up to 41 buckets (0..40), each 2.5% of the video length.
     */
    val retention: List<Double>?
        get() {
            val raw = metrics.objects.entries.firstOrNull { it.key.contains("retention_graph") }?.value ?: return null
            val sorted = raw.entries.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v } }.sortedBy { it.first }
            if (sorted.size < 2) return null
            val max = sorted.maxOf { it.second }
            // Some endpoints return percentages (0..100) instead of ratios.
            val scale = if (max > 1.5) 100.0 else 1.0
            return sorted.map { (it.second / scale).coerceIn(0.0, 1.0) }
        }

    /** Retention at a given second of the video, interpolated from the curve. */
    fun retentionAtSecond(sec: Double): Double? {
        val curve = retention ?: return null
        if (lengthSec <= 0) return null
        val pos = (sec / lengthSec) * (curve.size - 1)
        if (pos >= curve.size - 1) return curve.last()
        val i = pos.toInt()
        val frac = pos - i
        return curve[i] * (1 - frac) + curve[i + 1] * frac
    }

    private val actions: Map<String, Double>?
        get() = metrics.firstObject("total_video_stories_by_action_type", "post_video_social_actions")

    val shares: Double get() = actions?.get("share") ?: 0.0

    val reactions: Double
        get() = metrics.firstObject("total_video_reactions_by_type_total", "post_video_likes_by_reaction_type")?.values?.sum()
            ?: actions?.get("like")
            ?: likesCount?.toDouble()
            ?: 0.0

    val comments: Double get() = commentsCount?.toDouble() ?: actions?.get("comment") ?: 0.0

    val interactions: Double get() = reactions + comments + shares

    /** (reactions + comments + shares) / views. */
    val engagementRate: Double? get() = if (views > 0) interactions / views else null

    val reactionsByType: Map<String, Double>?
        get() = metrics.firstObject("total_video_reactions_by_type_total", "post_video_likes_by_reaction_type")

    /** page_owned vs shared views. */
    val distribution: Map<String, Double>? get() = metrics.firstObject("total_video_views_by_distribution_type")

    val viewTimeByAgeGender: Map<String, Double>? get() = metrics.firstObject("total_video_view_time_by_age_bucket_and_gender")
    val viewTimeByRegion: Map<String, Double>?
        get() = metrics.firstObject("total_video_view_time_by_region_id", "total_video_view_time_by_country_id")

    fun ageHours(nowMillis: Long): Double = ((nowMillis - createdTimeMillis) / 3_600_000.0).coerceAtLeast(0.1)

    /** Average views per hour since publication. */
    fun viewsPerHour(nowMillis: Long): Double = views / ageHours(nowMillis)

    val format: ContentFormat get() = if (isReel) ContentFormat.REEL else ContentFormat.VIDEO
}

data class PostStats(
    val id: String,
    val message: String,
    val createdTimeMillis: Long,
    val permalink: String?,
    val pictureUrl: String?,
    val format: ContentFormat,
    val reactions: Long,
    val comments: Long,
    val shares: Long,
    val metrics: Map<String, Double>,
) {
    val views: Double? get() = metrics["post_media_view"] ?: metrics["post_impressions"]
    val reach: Double? get() = metrics["post_total_media_view_unique"] ?: metrics["post_impressions_unique"]
    val clicks: Double? get() = metrics["post_clicks"]
    val interactions: Long get() = reactions + comments + shares
    val engagementRate: Double?
        get() {
            val base = reach ?: views ?: return null
            return if (base > 0) interactions / base else null
        }
}

/** Counters of one post or video at one moment (for live evolution charts). */
@Serializable
data class ItemCounts(
    val views: Double? = null,
    val reactions: Double = 0.0,
    val comments: Double = 0.0,
    val shares: Double = 0.0,
) {
    val interactions: Double get() = reactions + comments + shares
}

fun VideoStats.counts() = ItemCounts(views.takeIf { it > 0 }, reactions, comments, shares)
fun PostStats.counts() = ItemCounts(views, reactions.toDouble(), comments.toDouble(), shares.toDouble())

/** A point-in-time reading used for live deltas and velocity. Persisted on device. */
@Serializable
data class Snapshot(
    val timeMillis: Long,
    val followers: Long? = null,
    val fans: Long? = null,
    /** video id -> total views at that time */
    val videoViews: Map<String, Double> = emptyMap(),
    /** post or video id -> counters at that time */
    val items: Map<String, ItemCounts> = emptyMap(),
)
