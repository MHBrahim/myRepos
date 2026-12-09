package com.cryptarabia.dashboard.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cryptarabia.dashboard.CryptarabiaApp
import com.cryptarabia.dashboard.MainActivity
import com.cryptarabia.dashboard.core.analytics.Fmt
import com.cryptarabia.dashboard.core.analytics.InsightEngine
import com.cryptarabia.dashboard.core.analytics.LiveTracker
import com.cryptarabia.dashboard.core.analytics.Priority
import java.util.concurrent.TimeUnit

/**
 * Background watch (every 15 min, Android's minimum): records a snapshot and notifies when
 * a video takes off or a follower milestone is crossed, even when the app is closed.
 */
class MonitorWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val app = (applicationContext as CryptarabiaApp).services
        val s = app.settings.current()
        if (!s.isConfigured || !s.notifications) return Result.success()
        val now0 = System.currentTimeMillis()
        // Respect the app's quota pause and a recent reading at or above 100 %.
        if (s.pausedUntilMillis?.let { now0 < it } == true) return Result.success()
        if ((s.quotaPercent ?: 0) >= 80 && s.quotaAtMillis?.let { now0 - it < 3_600_000L } == true) return Result.success()
        app.graph.apiVersion = s.apiVersion
        return try {
            val before = app.snapshots.all()
            // The app itself just took a reading: don't spend quota twice.
            if (before.lastOrNull()?.let { System.currentTimeMillis() - it.timeMillis < 10 * 60_000L } == true) return Result.success()
            // One Graph call: followers + latest posts and videos with their counters.
            val live = app.repository.liveSnapshot(s.pageId, s.pageToken)
            val page = live.page
            val videos = live.videos
            val history = app.recordSnapshot(page, videos, live.posts, System.currentTimeMillis())
            app.saveMetricCache()
            val deltas = LiveTracker.deltas(history, windowMillis = 90 * 60_000L)
            val report = InsightEngine(viralMultiplier = s.viralMultiplier).analyze(videos, live.posts, null, deltas.videoViewsPerHour)

            val prefs = applicationContext.getSharedPreferences("notified", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            report.recommendations.filter { it.priority == Priority.CRITICAL }.forEach { r ->
                // one alert per video per 12 h
                val last = prefs.getLong(r.id, 0L)
                if (now - last > 12 * 3_600_000L) {
                    notify(r.id.hashCode(), r.title, r.finding + "\n" + r.action)
                    prefs.edit().putLong(r.id, now).apply()
                }
            }
            val prevFollowers = before.lastOrNull()?.followers
            val cur = page.followers
            if (prevFollowers != null && cur != null) {
                val step = milestoneStep(cur)
                if (cur / step > prevFollowers / step) {
                    notify(MILESTONE_ID, "Cap franchi : ${Fmt.compact((cur / step * step).toDouble())} abonnés 🎉", "La Page ${page.name} compte maintenant $cur abonnés.")
                }
            }
            Result.success()
        } catch (e: com.cryptarabia.dashboard.core.api.GraphApiException) {
            // Quota exceeded or token problem: wait for the next 15-min slot rather than retrying sooner.
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    private fun milestoneStep(n: Long): Long = when {
        n < 10_000 -> 1_000
        n < 100_000 -> 5_000
        n < 1_000_000 -> 25_000
        else -> 100_000
    }

    private fun notify(id: Int, title: String, text: String) {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val intent = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(title)
            .setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(intent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        NotificationManagerCompat.from(ctx).notify(id, n)
    }

    companion object {
        private const val CHANNEL = "alerts"
        private const val NAME = "cryptarabia-monitor"
        private const val MILESTONE_ID = 4242

        fun createChannel(ctx: Context) {
            val ch = NotificationChannel(CHANNEL, "Alertes performance", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Vidéo qui décolle, cap d'abonnés franchi"
            }
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<MonitorWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun cancel(ctx: Context) = WorkManager.getInstance(ctx).cancelUniqueWork(NAME)
    }
}
