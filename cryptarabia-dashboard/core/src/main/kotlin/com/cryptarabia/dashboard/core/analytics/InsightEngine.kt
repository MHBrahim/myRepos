package com.cryptarabia.dashboard.core.analytics

import com.cryptarabia.dashboard.core.api.MetricCatalog
import com.cryptarabia.dashboard.core.api.MetricUnit
import com.cryptarabia.dashboard.core.model.ContentFormat
import com.cryptarabia.dashboard.core.model.PageInsights
import com.cryptarabia.dashboard.core.model.PostStats
import com.cryptarabia.dashboard.core.model.VideoStats
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

enum class Priority(val label: String) { CRITICAL("Urgent"), HIGH("Important"), OPPORTUNITY("Opportunité"), INFO("Info") }

enum class Category(val label: String) {
    VIRAL("Viralité"), HOOK("Accroche"), RETENTION("Rétention"), LENGTH("Durée"), TIMING("Horaires"),
    FORMAT("Format"), ENGAGEMENT("Engagement"), GROWTH("Abonnés"), CADENCE("Rythme"), AUDIENCE("Audience"),
}

data class Recommendation(
    val id: String,
    val priority: Priority,
    val category: Category,
    val title: String,
    val finding: String,
    val action: String,
    val relatedVideoIds: List<String> = emptyList(),
)

enum class KpiUnit { COUNT, HOURS, PERCENT }

data class Kpi(val key: String, val label: String, val value: Double?, val previous: Double?, val unit: KpiUnit = KpiUnit.COUNT, val higherIsBetter: Boolean = true) {
    val change: Double? get() = value?.let { pctChange(it, previous) }
}

/** One cell of the weekday x hour heatmap. [score] = median views relative to the format median (1.0 = typical). */
data class SlotCell(val dayIndex: Int, val hour: Int, val count: Int, val score: Double?)

data class BucketStat(val label: String, val count: Int, val medianViews: Double?, val medianCompletion: Double?, val medianWatchRatio: Double?)

data class FormatStat(val format: ContentFormat, val count: Int, val medianViews: Double?, val medianEngagement: Double?)

data class AnalysisReport(
    val generatedAtMillis: Long,
    val kpis: List<Kpi>,
    val recommendations: List<Recommendation>,
    val heatmap: List<SlotCell>,
    val lengthBuckets: List<BucketStat>,
    val formats: List<FormatStat>,
    val medianHook3s: Double?,
    val medianDropOffPosition: Double?,
    val medianRetentionCurve: List<Double>?,
    val topVideoIds: List<String>,
    val sampleSize: Int,
)

/**
 * Turns raw stats into conclusions and concrete actions. Every rule states its evidence
 * (sample size, multiple vs median) and stays silent when the sample is too small.
 */
class InsightEngine(
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val viralMultiplier: Double = 3.0,
    private val minSample: Int = 6,
) {
    private data class Item(val id: String, val createdMillis: Long, val format: ContentFormat, val views: Double, val engagement: Double?)

    fun analyze(
        videos: List<VideoStats>,
        posts: List<PostStats>,
        insights: PageInsights?,
        liveViewsPerHour: Map<String, Double> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis(),
    ): AnalysisReport {
        val recs = ArrayList<Recommendation>()
        val items = buildItems(videos, posts)
        val vids = videos.filter { it.views > 0 }

        viralRules(vids, liveViewsPerHour, nowMillis, recs)
        val hook = hookRules(vids, recs)
        val drop = dropOffRule(vids, recs)
        val buckets = lengthBuckets(vids)
        lengthRule(buckets, recs)
        val heat = heatmap(items)
        timingRules(items, recs)
        val formats = formatStats(items)
        formatRule(formats, recs)
        engagementRules(vids, recs)
        growthRules(insights, posts, videos, recs)
        conversionRule(vids, recs)
        cadenceRule(items, nowMillis, recs)
        audienceRule(vids, recs)
        distributionRule(vids, recs)

        val sorted = recs.sortedWith(compareBy<Recommendation> { it.priority.ordinal })
        return AnalysisReport(
            generatedAtMillis = nowMillis,
            kpis = kpis(insights, vids),
            recommendations = sorted,
            heatmap = heat,
            lengthBuckets = buckets,
            formats = formats,
            medianHook3s = hook,
            medianDropOffPosition = drop,
            medianRetentionCurve = medianCurve(vids),
            topVideoIds = vids.sortedByDescending { it.views }.take(5).map { it.id },
            sampleSize = items.size,
        )
    }

    // ---------- items ----------

    private fun buildItems(videos: List<VideoStats>, posts: List<PostStats>): List<Item> {
        val fromVideos = videos.filter { it.views > 0 }.map { Item(it.id, it.createdTimeMillis, it.format, it.views, it.engagementRate) }
        val videoTimes = videos.map { it.createdTimeMillis / 60_000 }.toSet()
        // Video posts duplicate the video node: keep only non-video posts that have view metrics.
        val fromPosts = posts.filter {
            it.format !in setOf(ContentFormat.VIDEO, ContentFormat.REEL) && (it.views ?: 0.0) > 0 &&
                it.createdTimeMillis / 60_000 !in videoTimes
        }.map { Item(it.id, it.createdTimeMillis, it.format, it.views ?: 0.0, it.engagementRate) }
        return fromVideos + fromPosts
    }

    /** views / median views of the same format, so a photo is not compared with a Reel. */
    private fun relativeScores(items: List<Item>): Map<String, Double> {
        val medians = items.groupBy { it.format }.mapValues { (_, l) -> l.map { it.views }.median() ?: 0.0 }
        return items.associate { it.id to (medians[it.format]?.takeIf { m -> m > 0 }?.let { m -> it.views / m } ?: 1.0) }
    }

    // ---------- viral / outliers ----------

    private fun viralRules(vids: List<VideoStats>, live: Map<String, Double>, now: Long, recs: MutableList<Recommendation>) {
        if (vids.size < 3) return
        val medianViews = vids.map { it.views }.median() ?: return
        // Velocity baseline: average views/hour over the first days of older videos.
        val baselineVph = vids.filter { it.ageHours(now) > 24 }.map { it.views / minOf(it.ageHours(now), 72.0) }.median()

        if (baselineVph != null && baselineVph > 0) {
            vids.forEach { v ->
                val recent = live[v.id]
                if (recent != null && recent >= baselineVph * viralMultiplier && recent >= 50) {
                    recs += Recommendation(
                        "viral-live-${v.id}", Priority.CRITICAL, Category.VIRAL,
                        "« ${v.displayTitle.take(50)} » décolle maintenant",
                        "${Fmt.compact(recent)} vues/heure en ce moment, soit ${fmtX(recent / baselineVph)} votre rythme habituel.",
                        "Agissez dans l'heure : répondez aux commentaires, épinglez la vidéo en haut de la Page, partagez-la en story et dans vos groupes, et préparez une suite sur le même sujet. Un petit boost maintenant amplifie un contenu déjà validé par l'algorithme.",
                        listOf(v.id),
                    )
                }
            }
            vids.filter { it.ageHours(now) <= 48 }.forEach { v ->
                val vph = v.viewsPerHour(now)
                if (vph >= baselineVph * viralMultiplier && recs.none { it.id == "viral-live-${v.id}" }) {
                    recs += Recommendation(
                        "viral-new-${v.id}", Priority.HIGH, Category.VIRAL,
                        "Démarrage très fort : « ${v.displayTitle.take(50)} »",
                        "${Fmt.compact(vph)} vues/heure depuis la publication (${fmtX(vph / baselineVph)} la normale).",
                        "Relancez-la pendant qu'elle est poussée : réponses aux commentaires, partage en story, publication d'un extrait ou d'une partie 2 sous 24-48 h.",
                        listOf(v.id),
                    )
                }
            }
        }

        val outliers = vids.filter { it.views >= medianViews * viralMultiplier }.sortedByDescending { it.views }.take(3)
        if (outliers.isNotEmpty() && vids.size >= minSample) {
            recs += Recommendation(
                "outliers", Priority.OPPORTUNITY, Category.VIRAL,
                "${outliers.size} vidéo(s) largement au-dessus de la moyenne",
                outliers.joinToString("\n") { "• ${it.displayTitle.take(60)} : ${Fmt.compact(it.views)} vues (${fmtX(it.views / medianViews)} la médiane)" },
                "Ce sont vos sujets gagnants : déclinez-les (suite, autre angle, même personnage/époque), réutilisez le même type d'accroche et de titre, et recyclez-les en Reel court si ce sont des vidéos longues.",
                outliers.map { it.id },
            )
        }
        val flops = vids.filter { it.ageHours(now) > 72 && it.views <= medianViews * 0.3 }.sortedBy { it.views }.take(3)
        if (flops.isNotEmpty() && vids.size >= minSample) {
            recs += Recommendation(
                "flops", Priority.HIGH, Category.VIRAL,
                "${flops.size} vidéo(s) très en dessous de la médiane",
                flops.joinToString("\n") { "• ${it.displayTitle.take(60)} : ${Fmt.compact(it.views)} vues (${fmtX(it.views / medianViews)} la médiane)" },
                "Comparez leur accroche (3 premières secondes), leur miniature et leur titre avec vos meilleures vidéos. Si le sujet est bon mais l'emballage faible, republiez-les plus tard sous forme de Reel avec une nouvelle accroche.",
                flops.map { it.id },
            )
        }
    }

    // ---------- hook & retention ----------

    private fun hookRules(vids: List<VideoStats>, recs: MutableList<Recommendation>): Double? {
        val withHook = vids.mapNotNull { v -> v.retentionAtSecond(3.0)?.takeIf { v.lengthSec >= 6 }?.let { v to it } }
        if (withHook.size < 3) return null
        val med = withHook.map { it.second }.median() ?: return null
        val best = withHook.sortedByDescending { it.second }.take(3)
        val bestTxt = best.joinToString("\n") { "• ${it.first.displayTitle.take(55)} : ${Fmt.pct(it.second, 0)} restent après 3 s" }
        when {
            med < 0.45 -> recs += Recommendation(
                "hook-weak", Priority.HIGH, Category.HOOK,
                "Accroche faible : ${Fmt.pct(1 - med, 0)} des spectateurs partent avant 3 s",
                "Rétention médiane à 3 secondes : ${Fmt.pct(med, 0)} (sur ${withHook.size} vidéos). Vos meilleures accroches :\n$bestTxt",
                "Ouvrez sur l'image la plus forte et la question-mystère dès la 1re seconde, avec le texte à l'écran. Supprimez logos, intros et plans d'ambiance au début. Reprenez la structure d'ouverture de vos 3 meilleures vidéos ci-dessus.",
                best.map { it.first.id },
            )
            med < 0.6 -> recs += Recommendation(
                "hook-mid", Priority.OPPORTUNITY, Category.HOOK,
                "Accroche correcte mais améliorable (${Fmt.pct(med, 0)} restent à 3 s)",
                "Écart entre vos vidéos : de ${Fmt.pct(withHook.minOf { it.second }, 0)} à ${Fmt.pct(withHook.maxOf { it.second }, 0)}. Meilleures accroches :\n$bestTxt",
                "Testez 2 accroches différentes sur le même sujet (A/B) et gardez celle qui retient le mieux à 3 s.",
                best.map { it.first.id },
            )
            else -> recs += Recommendation(
                "hook-good", Priority.INFO, Category.HOOK,
                "Bonne accroche : ${Fmt.pct(med, 0)} restent après 3 s",
                "Rétention médiane à 3 s sur ${withHook.size} vidéos.",
                "Gardez cette formule d'ouverture ; concentrez vos efforts sur le milieu de vidéo (voir décrochages).",
            )
        }
        return med
    }

    /** Position (0..1 of video length) of the steepest drop after the opening. */
    private fun dropOffRule(vids: List<VideoStats>, recs: MutableList<Recommendation>): Double? {
        val positions = vids.mapNotNull { v ->
            val c = v.retention ?: return@mapNotNull null
            if (c.size < 10) return@mapNotNull null
            val start = (c.size * 0.1).toInt().coerceAtLeast(1)
            var worst = 0.0
            var at = -1
            for (i in start until c.size - 1) {
                val d = c[i] - c[i + 1]
                if (d > worst) { worst = d; at = i }
            }
            if (at < 0 || worst < 0.03) null else at.toDouble() / (c.size - 1)
        }
        if (positions.size < 3) return null
        val med = positions.median() ?: return null
        val avgLen = vids.filter { it.retention != null }.map { it.lengthSec }.median() ?: 0.0
        recs += Recommendation(
            "dropoff", Priority.OPPORTUNITY, Category.RETENTION,
            "Décrochage récurrent vers ${Fmt.pct(med, 0)} de la vidéo",
            "Sur ${positions.size} vidéos, la plus forte chute d'audience après l'ouverture se situe en médiane à ${Fmt.pct(med, 0)} de la durée (≈ ${Fmt.duration(avgLen * med)} pour une vidéo de ${Fmt.duration(avgLen)}).",
            "Placez juste avant ce moment une relance : révélation partielle, question ouverte (« mais ce n'est pas tout… »), changement de plan ou de musique. Ouvrez la courbe de rétention de chaque vidéo pour voir la scène exacte.",
        )
        return med
    }

    private fun medianCurve(vids: List<VideoStats>): List<Double>? {
        val curves = vids.mapNotNull { it.retention }.filter { it.size >= 10 }
        if (curves.isEmpty()) return null
        val n = curves.minOf { it.size }
        return (0..<n).map { i -> curves.map { it[i * (it.size - 1) / (n - 1).coerceAtLeast(1)] }.median() ?: 0.0 }
    }

    // ---------- length ----------

    private val lengthRanges = listOf(
        "< 30 s" to (0.0..<30.0),
        "30–60 s" to (30.0..<60.0),
        "1–1,5 min" to (60.0..<90.0),
        "1,5–3 min" to (90.0..<180.0),
        "> 3 min" to (180.0..<Double.MAX_VALUE),
    )

    private fun lengthBuckets(vids: List<VideoStats>): List<BucketStat> = lengthRanges.map { (label, r) ->
        val l = vids.filter { it.lengthSec in r }
        BucketStat(label, l.size, l.map { it.views }.median(), l.mapNotNull { it.completionRate }.median(), l.mapNotNull { it.watchRatio }.median())
    }

    private fun lengthRule(buckets: List<BucketStat>, recs: MutableList<Recommendation>) {
        val eligible = buckets.filter { it.count >= 2 && it.medianViews != null }
        if (eligible.size < 2 || eligible.sumOf { it.count } < minSample) return
        val best = eligible.maxBy { it.medianViews!! }
        val most = eligible.maxBy { it.count }
        val bestCompletion = eligible.filter { it.medianCompletion != null }.maxByOrNull { it.medianCompletion!! }
        val ratio = best.medianViews!! / (most.medianViews ?: best.medianViews)
        if (best.label != most.label && ratio >= 1.3) {
            recs += Recommendation(
                "length", Priority.HIGH, Category.LENGTH,
                "Les vidéos de ${best.label} performent mieux",
                "Médiane ${Fmt.compact(best.medianViews)} vues pour ${best.label} (n=${best.count}) contre ${Fmt.compact(most.medianViews)} pour ${most.label}, votre durée la plus fréquente (n=${most.count}), soit ${fmtX(ratio)}." +
                    (bestCompletion?.let { "\nMeilleur taux de complétion : ${it.label} (${Fmt.pct(it.medianCompletion, 0)})." } ?: ""),
                "Visez ${best.label} pour les prochains épisodes ; pour les sujets longs, découpez en parties ou faites une version courte en Reel qui renvoie vers la version complète.",
            )
        } else {
            recs += Recommendation(
                "length-info", Priority.INFO, Category.LENGTH,
                "Durée la plus efficace : ${best.label}",
                "Médiane ${Fmt.compact(best.medianViews)} vues (n=${best.count})." +
                    (bestCompletion?.let { " Meilleure complétion : ${it.label} (${Fmt.pct(it.medianCompletion, 0)})." } ?: ""),
                "Votre durée habituelle est déjà la bonne : gardez-la et travaillez la rétention.",
            )
        }
    }

    // ---------- timing ----------

    private fun localDayHour(millis: Long): Pair<Int, Int> {
        val t = Instant.ofEpochMilli(millis).atZone(zone)
        return (t.dayOfWeek.value - 1) to t.hour
    }

    private fun heatmap(items: List<Item>): List<SlotCell> {
        val scores = relativeScores(items)
        val grouped = items.groupBy { localDayHour(it.createdMillis) }
        return (0..6).flatMap { d ->
            (0..23).map { h ->
                val l = grouped[d to h].orEmpty()
                SlotCell(d, h, l.size, l.mapNotNull { scores[it.id] }.median())
            }
        }
    }

    private fun timingRules(items: List<Item>, recs: MutableList<Recommendation>) {
        if (items.size < 8) return
        val scores = relativeScores(items)
        val windows = items.groupBy { localDayHour(it.createdMillis).second / 3 }
            .filterValues { it.size >= 2 }
            .mapValues { (_, l) -> l.mapNotNull { scores[it.id] }.median() ?: 1.0 }
        if (windows.size >= 2) {
            val (bw, bs) = windows.maxBy { it.value }
            val (ww, ws) = windows.minBy { it.value }
            if (bs >= 1.25) {
                recs += Recommendation(
                    "time-best", Priority.OPPORTUNITY, Category.TIMING,
                    "Meilleur créneau : ${bw * 3}h–${bw * 3 + 3}h",
                    "Les contenus publiés dans ce créneau font ${fmtX(bs)} les vues habituelles de leur format (n=${items.count { localDayHour(it.createdMillis).second / 3 == bw }})." +
                        (if (ws <= 0.75 && ww != bw) "\nCréneau le plus faible : ${ww * 3}h–${ww * 3 + 3}h (${fmtX(ws)})." else ""),
                    "Programmez vos prochaines publications vers ${bw * 3 + 1}h (heure locale du téléphone). Testez 3-4 publications à ce créneau pour confirmer.",
                )
            }
        }
        val days = items.groupBy { localDayHour(it.createdMillis).first }
            .filterValues { it.size >= 2 }
            .mapValues { (_, l) -> l.mapNotNull { scores[it.id] }.median() ?: 1.0 }
        if (days.size >= 3) {
            val (bd, bs) = days.maxBy { it.value }
            if (bs >= 1.25) {
                val worst = days.minBy { it.value }
                recs += Recommendation(
                    "day-best", Priority.OPPORTUNITY, Category.TIMING,
                    "Meilleur jour : ${dayName(bd)}",
                    "${fmtX(bs)} les vues habituelles le ${dayName(bd)} ; le plus faible : ${dayName(worst.key)} (${fmtX(worst.value)}).",
                    "Réservez vos meilleurs épisodes pour le ${dayName(bd)} et utilisez les jours faibles pour des formats plus légers (extraits, questions, sondages).",
                )
            }
        }
    }

    // ---------- format ----------

    private fun formatStats(items: List<Item>): List<FormatStat> =
        items.groupBy { it.format }.map { (f, l) -> FormatStat(f, l.size, l.map { it.views }.median(), l.mapNotNull { it.engagement }.median()) }
            .sortedByDescending { it.medianViews ?: 0.0 }

    private fun formatRule(formats: List<FormatStat>, recs: MutableList<Recommendation>) {
        val eligible = formats.filter { it.count >= 3 && it.medianViews != null }
        if (eligible.size < 2) return
        val best = eligible[0]
        val second = eligible[1]
        val ratio = best.medianViews!! / (second.medianViews!!.takeIf { it > 0 } ?: return)
        if (ratio >= 1.5) {
            recs += Recommendation(
                "format", Priority.HIGH, Category.FORMAT,
                "Le format ${best.format.label} domine",
                eligible.joinToString("\n") { "• ${it.format.label} : ${Fmt.compact(it.medianViews)} vues médianes, engagement ${Fmt.pct(it.medianEngagement)} (n=${it.count})" },
                "Faites passer la majorité de vos publications en ${best.format.label} (${fmtX(ratio)} les vues de ${second.format.label}). Utilisez ${second.format.label} pour renvoyer vers vos ${best.format.label}.",
            )
        }
    }

    // ---------- engagement ----------

    private fun engagementRules(vids: List<VideoStats>, recs: MutableList<Recommendation>) {
        if (vids.size < minSample) return
        val shareRate = vids.map { it.shares / it.views }.median() ?: return
        val commentRate = vids.map { it.comments / it.views }.median() ?: 0.0
        val er = vids.mapNotNull { it.engagementRate }.median() ?: 0.0
        val topShared = vids.sortedByDescending { it.shares / it.views }.take(3)
        if (shareRate < 0.003) {
            recs += Recommendation(
                "shares-low", Priority.HIGH, Category.ENGAGEMENT,
                "Peu de partages (${Fmt.pct(shareRate, 2)} des vues)",
                "Le partage est le signal qui fait sortir une vidéo de vos abonnés. Vidéos les plus partagées :\n" +
                    topShared.joinToString("\n") { "• ${it.displayTitle.take(55)} : ${Fmt.compact(it.shares)} partages" },
                "Terminez chaque vidéo par une phrase qui donne une raison de partager (« envoie-la à quelqu'un qui ne connaît pas cette histoire »), et choisissez des faits surprenants qu'on a envie de raconter.",
                topShared.map { it.id },
            )
        }
        if (commentRate < 0.001) {
            recs += Recommendation(
                "comments-low", Priority.OPPORTUNITY, Category.ENGAGEMENT,
                "Peu de commentaires (${Fmt.pct(commentRate, 2)} des vues)",
                "Taux d'engagement médian : ${Fmt.pct(er, 2)}.",
                "Posez une question précise à la fin et en premier commentaire épinglé (« selon vous, qui a construit… ? »). Répondez aux premiers commentaires dans la première heure.",
            )
        } else {
            recs += Recommendation(
                "engagement-info", Priority.INFO, Category.ENGAGEMENT,
                "Engagement médian : ${Fmt.pct(er, 2)} des vues",
                "Partages : ${Fmt.pct(shareRate, 2)} · commentaires : ${Fmt.pct(commentRate, 2)} des vues.",
                "Continuez à répondre vite aux commentaires : cela prolonge la diffusion.",
            )
        }
    }

    private fun distributionRule(vids: List<VideoStats>, recs: MutableList<Recommendation>) {
        val shares = vids.mapNotNull { v ->
            val d = v.distribution ?: return@mapNotNull null
            val total = d.values.sum()
            if (total <= 0) null else (d["shared"] ?: 0.0) / total
        }
        if (shares.size < 3) return
        val med = shares.median() ?: return
        if (med >= 0.25) {
            recs += Recommendation(
                "distribution", Priority.INFO, Category.ENGAGEMENT,
                "${Fmt.pct(med, 0)} des vues viennent de partages",
                "Médiane sur ${shares.size} vidéos (vues hors de votre Page).",
                "Votre contenu circule par le bouche-à-oreille : facilitez-le (sous-titres, format vertical, titres compréhensibles hors contexte).",
            )
        }
    }

    // ---------- growth ----------

    private fun growthRules(insights: PageInsights?, posts: List<PostStats>, videos: List<VideoStats>, recs: MutableList<Recommendation>) {
        val adds = insights?.get(MetricCatalog.NEW_FOLLOWS)
        val removes = insights?.get(MetricCatalog.UNFOLLOWS)
        if (adds != null && adds.points.size >= 14) {
            val a7 = adds.total(7)
            val aPrev = adds.previousTotal(7)
            val r7 = removes?.total(7) ?: 0.0
            val net = a7 - r7
            val ch = pctChange(a7, aPrev)
            if (ch != null && ch <= -0.2) {
                recs += Recommendation(
                    "growth-down", Priority.HIGH, Category.GROWTH,
                    "Nouveaux abonnés en baisse (${Fmt.signedPct(ch)})",
                    "${Fmt.compact(a7)} nouveaux abonnés sur 7 jours contre ${Fmt.compact(aPrev)} la semaine d'avant. Solde net : ${signed(net)}.",
                    "Republiez au rythme de la semaine précédente et réutilisez les sujets qui ont converti (voir « vidéos qui convertissent »). Ajoutez un appel à s'abonner avant la révélation finale.",
                )
            } else if (ch != null && ch >= 0.2) {
                recs += Recommendation(
                    "growth-up", Priority.INFO, Category.GROWTH,
                    "Croissance en hausse (${Fmt.signedPct(ch)})",
                    "${Fmt.compact(a7)} nouveaux abonnés sur 7 jours, solde net ${signed(net)}.",
                    "Identifiez la vidéo qui a déclenché la hausse et produisez la suite rapidement.",
                )
            }
            if (a7 > 0 && r7 / a7 >= 0.5) {
                recs += Recommendation(
                    "churn", Priority.HIGH, Category.GROWTH,
                    "Beaucoup de désabonnements : ${Fmt.compact(r7)} pour ${Fmt.compact(a7)} gagnés",
                    "Sur 7 jours, ${Fmt.pct(r7 / a7, 0)} des gains sont annulés par des départs.",
                    "Vérifiez si un sujet ou un format a déçu votre audience (voir les pics ci-dessous) et évitez de trop publier le même jour.",
                )
            }
        }
        if (removes != null && removes.points.size >= 7) {
            val med = removes.points.map { it.value }.median() ?: 0.0
            val spike = removes.points.takeLast(28).filter { it.value >= maxOf(3.0, med * 2.5) }.maxByOrNull { it.value }
            if (spike != null) {
                val dayEnd = spike.endTimeMillis
                val dayStart = dayEnd - 86_400_000L
                val culprits = posts.filter { it.createdTimeMillis in (dayStart - 86_400_000L)..dayEnd }.map { it.message.take(50).ifBlank { "(publication sans texte)" } } +
                    videos.filter { it.createdTimeMillis in (dayStart - 86_400_000L)..dayEnd }.map { it.displayTitle.take(50) }
                recs += Recommendation(
                    "unfollow-spike", Priority.HIGH, Category.GROWTH,
                    "Pic de désabonnements le ${dayLabel(dayStart)}",
                    "${Fmt.compact(spike.value)} désabonnements ce jour-là (médiane : ${Fmt.compact(med)}/jour)." +
                        if (culprits.isNotEmpty()) "\nPublié juste avant :\n" + culprits.distinct().take(3).joinToString("\n") { "• $it" } else "",
                    "Si une publication est en cause, évitez ce type de contenu ou ce ton ; sinon vérifiez s'il y a eu trop de publications ce jour-là.",
                )
            }
        }
    }

    private fun conversionRule(vids: List<VideoStats>, recs: MutableList<Recommendation>) {
        val conv = vids.filter { (it.followersGained ?: 0.0) > 0 }.sortedByDescending { it.followersGained!! / it.views }
        if (conv.size < 3) return
        val top = conv.take(3)
        recs += Recommendation(
            "conversion", Priority.OPPORTUNITY, Category.GROWTH,
            "Vidéos qui convertissent le plus en abonnés",
            top.joinToString("\n") { "• ${it.displayTitle.take(55)} : +${Fmt.compact(it.followersGained)} abonnés (1 pour ${Fmt.compact(it.views / it.followersGained!!)} vues)" },
            "Ces sujets donnent envie de voir la suite : transformez-les en séries numérotées et annoncez l'épisode suivant à la fin.",
            top.map { it.id },
        )
    }

    // ---------- cadence ----------

    private fun cadenceRule(items: List<Item>, now: Long, recs: MutableList<Recommendation>) {
        val last28 = items.filter { now - it.createdMillis <= 28 * 86_400_000L }.sortedBy { it.createdMillis }
        if (last28.size < 2) {
            if (items.isNotEmpty()) recs += Recommendation(
                "cadence-none", Priority.HIGH, Category.CADENCE,
                "Moins de 2 publications ces 4 dernières semaines",
                "L'algorithme favorise les Pages actives et régulières.",
                "Fixez un rythme tenable (par exemple 3 vidéos par semaine à heures fixes) et préparez les épisodes à l'avance.",
            )
            return
        }
        val perWeek = last28.size / 4.0
        val gaps = last28.zipWithNext { a, b -> (b.createdMillis - a.createdMillis) / 86_400_000.0 }
        val maxGap = gaps.maxOrNull() ?: 0.0
        val sinceLast = (now - last28.last().createdMillis) / 86_400_000.0
        if (maxGap >= 5 || sinceLast >= 4) {
            recs += Recommendation(
                "cadence-gaps", Priority.OPPORTUNITY, Category.CADENCE,
                "Rythme irrégulier (${String.format(Locale.FRANCE, "%.1f", perWeek)} publications/semaine)",
                "Plus long trou : ${maxGap.toInt()} jours · dernière publication il y a ${sinceLast.toInt()} jour(s).",
                "Préférez un rythme régulier à des rafales : programmez les publications à l'avance aux créneaux gagnants.",
            )
        }
    }

    // ---------- audience ----------

    private fun audienceRule(vids: List<VideoStats>, recs: MutableList<Recommendation>) {
        val ageGender = HashMap<String, Double>()
        val region = HashMap<String, Double>()
        vids.forEach { v ->
            v.viewTimeByAgeGender?.forEach { (k, x) -> ageGender.merge(k, x, Double::plus) }
            v.viewTimeByRegion?.forEach { (k, x) -> region.merge(k, x, Double::plus) }
        }
        if (ageGender.isEmpty() && region.isEmpty()) return
        val agTotal = ageGender.values.sum()
        val rTotal = region.values.sum()
        val topAg = ageGender.entries.sortedByDescending { it.value }.take(3)
        val topR = region.entries.sortedByDescending { it.value }.take(5)
        val text = buildString {
            if (topAg.isNotEmpty()) append("Âge/genre (temps de visionnage) : " + topAg.joinToString(" · ") { "${ageLabel(it.key)} ${Fmt.pct(it.value / agTotal, 0)}" })
            if (topR.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append("Régions : " + topR.joinToString(" · ") { "${it.key} ${Fmt.pct(it.value / rTotal, 0)}" })
            }
        }
        recs += Recommendation(
            "audience", Priority.INFO, Category.AUDIENCE,
            "Qui regarde vraiment vos vidéos",
            text,
            "Adaptez références, exemples et horaires à ce public principal ; les créneaux horaires doivent correspondre au fuseau de vos premières régions.",
        )
    }

    // ---------- KPIs ----------

    private fun kpis(insights: PageInsights?, vids: List<VideoStats>): List<Kpi> {
        val out = ArrayList<Kpi>()
        insights?.let { ins ->
            MetricCatalog.page.forEach { m ->
                val s = ins[m.key] ?: return@forEach
                if (s.points.isEmpty() || m.cumulative) return@forEach
                val factor = if (m.unit == MetricUnit.MILLIS) 1 / 3_600_000.0 else 1.0
                out += Kpi(
                    m.key, m.label + " (7 j)",
                    s.total(7) * factor, s.previousTotal(7)?.times(factor),
                    if (m.unit == MetricUnit.MILLIS) KpiUnit.HOURS else KpiUnit.COUNT,
                    higherIsBetter = m.key != MetricCatalog.UNFOLLOWS,
                )
            }
        }
        if (vids.isNotEmpty()) {
            val recent = vids.sortedByDescending { it.createdTimeMillis }
            val last5 = recent.take(5)
            val prev5 = recent.drop(5).take(5)
            fun med(l: List<VideoStats>, f: (VideoStats) -> Double?) = l.mapNotNull(f).median()
            out += Kpi("vid_views", "Vues médianes (5 dern. vidéos)", med(last5) { it.views }, med(prev5) { it.views })
            out += Kpi("vid_hook", "Rétention à 3 s", med(last5) { it.retentionAtSecond(3.0) }, med(prev5) { it.retentionAtSecond(3.0) }, KpiUnit.PERCENT)
            out += Kpi("vid_completion", "Taux de complétion", med(last5) { it.completionRate }, med(prev5) { it.completionRate }, KpiUnit.PERCENT)
            out += Kpi("vid_er", "Taux d'engagement", med(last5) { it.engagementRate }, med(prev5) { it.engagementRate }, KpiUnit.PERCENT)
        }
        return out
    }

    // ---------- helpers ----------

    private fun fmtX(x: Double) = String.format(Locale.FRANCE, "%.1f×", x)
    private fun signed(x: Double) = (if (x >= 0) "+" else "") + Fmt.compact(x)
    private fun dayName(i: Int) = java.time.DayOfWeek.of(i + 1).getDisplayName(TextStyle.FULL, Locale.FRANCE)
    private fun dayLabel(millis: Long): String {
        val d = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        return "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.SHORT, Locale.FRANCE)}"
    }
    private fun ageLabel(k: String): String {
        val parts = k.split(".")
        if (parts.size != 2) return k
        val g = when (parts[0]) { "M" -> "Hommes"; "F" -> "Femmes"; else -> "Autre" }
        return "$g ${parts[1]}"
    }
}
