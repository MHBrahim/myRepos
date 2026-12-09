package com.cryptarabia.dashboard.core.api

import com.cryptarabia.dashboard.core.model.ContentFormat
import com.cryptarabia.dashboard.core.model.MetricPoint
import com.cryptarabia.dashboard.core.model.RawMetrics
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

internal object Parsers {
    private val fbTime = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZ")

    fun parseTime(s: String?): Long? {
        if (s.isNullOrBlank()) return null
        return runCatching { OffsetDateTime.parse(s, fbTime).toInstant().toEpochMilli() }
            .recoverCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }
            .getOrNull()
    }

    fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    fun JsonObject.summaryCount(edge: String): Long? =
        (this[edge] as? JsonObject)?.let { e ->
            (e["summary"] as? JsonObject)?.let { s ->
                (s["total_count"] as? JsonPrimitive)?.longOrNull
            }
        }

    fun JsonObject.dataArray(): JsonArray = (this["data"] as? JsonArray) ?: JsonArray(emptyList())

    /** Numeric value, or for a breakdown object the sum of its numeric entries. */
    private fun scalarOf(el: JsonElement?): Double? = when (el) {
        is JsonPrimitive -> el.doubleOrNull
        is JsonObject -> el.values.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }.takeIf { it.isNotEmpty() }?.sum()
        else -> null
    }

    private fun objectOf(el: JsonElement?): Map<String, Double>? = (el as? JsonObject)?.let { o ->
        o.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.doubleOrNull?.let { k to it } }.toMap()
    }

    /** Daily series from an /insights response for one metric. */
    fun parseSeries(resp: JsonObject): List<MetricPoint> {
        val metric = resp.dataArray().firstOrNull()?.jsonObject ?: return emptyList()
        val values = (metric["values"] as? JsonArray) ?: return emptyList()
        return values.mapNotNull { v ->
            val o = v.jsonObject
            val t = parseTime(o.str("end_time")) ?: return@mapNotNull null
            val value = scalarOf(o["value"]) ?: return@mapNotNull null
            MetricPoint(t, value)
        }.sortedBy { it.endTimeMillis }
    }

    /** Several daily series from one /insights response (metric=a,b,c). */
    fun parseSeriesByName(resp: JsonObject): Map<String, List<MetricPoint>> =
        resp.dataArray().mapNotNull { m ->
            val o = m.jsonObject
            val name = o.str("name") ?: return@mapNotNull null
            name to parseSeries(JsonObject(mapOf("data" to JsonArray(listOf(o)))))
        }.toMap()

    /** Lifetime metrics (video_insights or post insights): latest value per metric name. */
    fun parseLifetime(resp: JsonObject): RawMetrics {
        val scalars = HashMap<String, Double>()
        val objects = HashMap<String, Map<String, Double>>()
        resp.dataArray().forEach { m ->
            val o = m.jsonObject
            val name = o.str("name") ?: return@forEach
            val value = (o["values"] as? JsonArray)?.lastOrNull()?.jsonObject?.get("value") ?: return@forEach
            when (value) {
                is JsonPrimitive -> value.doubleOrNull?.let { scalars[name] = it }
                is JsonObject -> objectOf(value)?.let { objects[name] = it }
                else -> Unit
            }
        }
        return RawMetrics(scalars, objects)
    }

    fun postFormat(o: JsonObject): ContentFormat {
        val link = o.str("permalink_url").orEmpty()
        val status = o.str("status_type").orEmpty()
        val media = (o["attachments"] as? JsonObject)?.dataArray()?.firstOrNull()?.jsonObject
        val mediaType = media?.str("media_type").orEmpty()
        val type = media?.str("type").orEmpty()
        return when {
            link.contains("/reel/") || type.contains("reel") -> ContentFormat.REEL
            type.contains("live") -> ContentFormat.LIVE
            mediaType == "video" || status == "added_video" -> ContentFormat.VIDEO
            mediaType == "photo" || mediaType == "album" || status == "added_photos" -> ContentFormat.PHOTO
            mediaType == "link" || type == "share" || status == "shared_story" -> ContentFormat.LINK
            mediaType.isEmpty() && type.isEmpty() -> ContentFormat.TEXT
            else -> ContentFormat.OTHER
        }
    }

    fun sharesCount(o: JsonObject): Long =
        ((o["shares"] as? JsonObject)?.get("count") as? JsonPrimitive)?.longOrNull ?: 0L

    fun pictureUrl(o: JsonObject): String? =
        when (val p = o["picture"]) {
            is JsonPrimitive -> p.contentOrNull
            is JsonObject -> (p["data"] as? JsonObject)?.str("url")
            else -> null
        }

    fun nextPage(resp: JsonObject): String? =
        ((resp["paging"] as? JsonObject)?.get("cursors") as? JsonObject)?.str("after")
            ?.takeIf { (resp["paging"] as? JsonObject)?.get("next") != null }
}
