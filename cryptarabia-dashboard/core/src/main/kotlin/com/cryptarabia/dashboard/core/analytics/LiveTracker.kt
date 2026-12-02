package com.cryptarabia.dashboard.core.analytics

import com.cryptarabia.dashboard.core.model.Snapshot

/** Deltas computed from the snapshot history (live counters and recent velocity). */
data class LiveDeltas(
    /** Follower change over the window. */
    val followersDelta: Long?,
    /** Follower change since the first snapshot of today's session. */
    val followersSinceStart: Long?,
    /** video id -> views gained per hour over the window. */
    val videoViewsPerHour: Map<String, Double>,
    /** video id -> views gained since the previous snapshot. */
    val videoViewsSinceLast: Map<String, Double>,
    val windowMinutes: Double?,
)

object LiveTracker {
    /**
     * @param windowMillis compare the latest snapshot with the oldest one inside this window
     *                      (falls back to the closest older snapshot).
     */
    fun deltas(history: List<Snapshot>, windowMillis: Long = 60 * 60_000L, sessionStartMillis: Long? = null): LiveDeltas {
        if (history.size < 2) return LiveDeltas(null, null, emptyMap(), emptyMap(), null)
        val sorted = history.sortedBy { it.timeMillis }
        val last = sorted.last()
        val prev = sorted[sorted.size - 2]
        val ref = sorted.firstOrNull { it.timeMillis >= last.timeMillis - windowMillis && it !== last } ?: prev
        val hours = ((last.timeMillis - ref.timeMillis) / 3_600_000.0).takeIf { it > 0 }
        val start = sessionStartMillis?.let { s -> sorted.firstOrNull { it.timeMillis >= s } } ?: sorted.first()

        val vph = HashMap<String, Double>()
        val sinceLast = HashMap<String, Double>()
        last.videoViews.forEach { (id, views) ->
            ref.videoViews[id]?.let { old -> if (hours != null) vph[id] = ((views - old) / hours).coerceAtLeast(0.0) }
            prev.videoViews[id]?.let { old -> sinceLast[id] = (views - old).coerceAtLeast(0.0) }
        }
        return LiveDeltas(
            followersDelta = if (last.followers != null && ref.followers != null) last.followers - ref.followers else null,
            followersSinceStart = if (last.followers != null && start.followers != null) last.followers - start.followers else null,
            videoViewsPerHour = vph,
            videoViewsSinceLast = sinceLast,
            windowMinutes = hours?.times(60),
        )
    }

    /** Keeps the history bounded: full resolution for 48 h, then one snapshot per hour for 30 days. */
    fun compact(history: List<Snapshot>, nowMillis: Long): List<Snapshot> {
        val recent = history.filter { nowMillis - it.timeMillis <= 48 * 3_600_000L }
        val old = history.filter { nowMillis - it.timeMillis in (48 * 3_600_000L + 1)..(30 * 86_400_000L) }
            .groupBy { it.timeMillis / 3_600_000L }.map { it.value.last() }
        return (old + recent).sortedBy { it.timeMillis }.takeLast(3000)
    }
}
