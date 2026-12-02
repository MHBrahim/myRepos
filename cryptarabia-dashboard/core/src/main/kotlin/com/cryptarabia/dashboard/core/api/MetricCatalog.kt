package com.cryptarabia.dashboard.core.api

/**
 * Logical metrics mapped to Graph API names. Meta renames and retires Page Insights
 * metrics regularly (e.g. "impressions" -> "media views" in 2025), so each metric lists
 * candidates newest first; the repository keeps the first one the API accepts.
 */
data class LogicalMetric(
    val key: String,
    val label: String,
    val candidates: List<String>,
    /** true when the daily value is a running total (followers), false when it is a daily count. */
    val cumulative: Boolean = false,
    val unit: MetricUnit = MetricUnit.COUNT,
)

enum class MetricUnit { COUNT, MILLIS }

object MetricCatalog {
    const val VIEWS = "views"
    const val REACH = "reach"
    const val ENGAGEMENTS = "engagements"
    const val FOLLOWS_TOTAL = "follows_total"
    const val NEW_FOLLOWS = "new_follows"
    const val UNFOLLOWS = "unfollows"
    const val VIDEO_VIEWS = "video_views"
    const val VIDEO_VIEW_TIME = "video_view_time"
    const val VIDEO_COMPLETE_30S = "video_complete_30s"
    const val PAGE_VISITS = "page_visits"
    const val REACTIONS = "reactions"

    val page: List<LogicalMetric> = listOf(
        LogicalMetric(VIEWS, "Vues des contenus", listOf("page_media_view", "page_impressions")),
        LogicalMetric(REACH, "Spectateurs uniques", listOf("page_total_media_view_unique", "page_impressions_unique")),
        LogicalMetric(ENGAGEMENTS, "Interactions", listOf("page_post_engagements")),
        LogicalMetric(FOLLOWS_TOTAL, "Abonnés", listOf("page_follows", "page_fans"), cumulative = true),
        LogicalMetric(NEW_FOLLOWS, "Nouveaux abonnés", listOf("page_daily_follows_unique", "page_daily_follows", "page_fan_adds_unique")),
        LogicalMetric(UNFOLLOWS, "Désabonnements", listOf("page_daily_unfollows_unique", "page_fan_removes_unique")),
        LogicalMetric(VIDEO_VIEWS, "Vues vidéo", listOf("page_video_views")),
        LogicalMetric(VIDEO_VIEW_TIME, "Temps de visionnage", listOf("page_video_view_time"), unit = MetricUnit.MILLIS),
        LogicalMetric(VIDEO_COMPLETE_30S, "Vues complètes (30 s)", listOf("page_video_complete_views_30s")),
        LogicalMetric(PAGE_VISITS, "Visites de la Page", listOf("page_views_total")),
        LogicalMetric(REACTIONS, "Réactions", listOf("page_actions_post_reactions_total")),
    )

    /** Post-level metrics (lifetime). */
    val post: List<LogicalMetric> = listOf(
        LogicalMetric("post_views", "Vues", listOf("post_media_view", "post_impressions")),
        LogicalMetric("post_reach", "Couverture", listOf("post_total_media_view_unique", "post_impressions_unique")),
        LogicalMetric("post_clicks", "Clics", listOf("post_clicks")),
    )

    /** Human labels for raw video_insights names, shown in the video detail screen. */
    val videoLabels: Map<String, String> = mapOf(
        "total_video_views" to "Vues (3 s+)",
        "total_video_views_unique" to "Spectateurs uniques",
        "total_video_impressions" to "Impressions",
        "total_video_impressions_unique" to "Couverture",
        "total_video_complete_views" to "Vues complètes",
        "total_video_complete_views_unique" to "Vues complètes uniques",
        "total_video_10s_views" to "Vues 10 s",
        "total_video_15s_views" to "Vues 15 s",
        "total_video_30s_views" to "Vues 30 s",
        "total_video_60s_excludes_shorter_views" to "Vues 60 s",
        "total_video_avg_time_watched" to "Durée moyenne (ms)",
        "total_video_view_total_time" to "Temps total (ms)",
        "total_video_views_organic" to "Vues organiques",
        "total_video_views_paid" to "Vues payées",
        "total_video_views_autoplayed" to "Vues en lecture auto",
        "total_video_views_clicked_to_play" to "Vues cliquées",
        "total_video_views_sound_on" to "Vues avec son",
        "fb_reels_total_plays" to "Lectures Reel",
        "fb_reels_replay_count" to "Relectures",
        "blue_reels_play_count" to "Lectures (3 s+)",
        "post_impressions_unique" to "Comptes atteints",
        "post_video_avg_time_watched" to "Durée moyenne (ms)",
        "post_video_view_time" to "Temps total (ms)",
        "post_video_followers" to "Abonnés gagnés",
    )
}
