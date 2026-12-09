package com.cryptarabia.dashboard.core.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Quota usage reported by Facebook in the X-App-Usage, X-Page-Usage and
 * X-Business-Use-Case-Usage headers (percentages of the hourly allowance).
 */
data class ApiUsage(
    val percent: Int,
    /** Minutes until access comes back after a block, when Facebook says so. */
    val regainMinutes: Int?,
    val atMillis: Long,
    /** Which counter is highest, in plain words (e.g. "App · temps de calcul"). */
    val source: String = "",
)

class GraphApiException(
    val code: Int,
    val subcode: Int?,
    val httpStatus: Int,
    message: String,
    val regainMinutes: Int? = null,
) : IOException(message) {
    /** 190 = invalid/expired token, 102 = session error. */
    val isAuthError: Boolean get() = code == 190 || code == 102
    /** 4, 17, 32, 613 = rate limiting. */
    val isRateLimit: Boolean get() = code in setOf(4, 17, 32, 613)
}

/**
 * Minimal Graph API client: GET and the Batch API (up to 50 sub-requests per HTTP call).
 * Each batch sub-request succeeds or fails on its own, which is how the repository
 * probes which insight metrics exist for this Page and API version.
 */
class GraphClient(
    private val http: OkHttpClient,
    @Volatile var apiVersion: String = DEFAULT_VERSION,
    private val baseUrl: String = "https://graph.facebook.com",
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Latest quota reading; updated on every response. */
    @Volatile var lastUsage: ApiUsage? = null
        private set

    /** Number of Graph calls made (a batch counts each sub-request, as Facebook does). */
    @Volatile var callCount: Long = 0
        private set

    private fun recordUsage(resp: okhttp3.Response, calls: Int) {
        callCount += calls
        val parsed = UsageParser.parse(
            resp.header("X-App-Usage"), resp.header("X-Page-Usage"), resp.header("X-Business-Use-Case-Usage"),
        ) ?: return
        lastUsage = parsed
    }

    suspend fun get(path: String, token: String, params: Map<String, String> = emptyMap()): JsonObject =
        withContext(Dispatchers.IO) {
            val url = "$baseUrl/$apiVersion/${path.trimStart('/')}".toHttpUrl().newBuilder().apply {
                params.forEach { (k, v) -> addQueryParameter(k, v) }
                addQueryParameter("access_token", token)
            }.build()
            http.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
                recordUsage(resp, 1)
                val body = resp.body?.string().orEmpty()
                parseOrThrow(body, resp.code)
            }
        }

    /** Executes relative URLs (e.g. "123/insights?metric=x") in batches of 50. */
    suspend fun batch(relativeUrls: List<String>, token: String): List<Result<JsonObject>> {
        if (relativeUrls.isEmpty()) return emptyList()
        val out = ArrayList<Result<JsonObject>>(relativeUrls.size)
        relativeUrls.chunked(50).forEach { out += batchChunk(it, token) }
        return out
    }

    private suspend fun batchChunk(urls: List<String>, token: String): List<Result<JsonObject>> =
        withContext(Dispatchers.IO) {
            val batchJson = buildJsonArray {
                urls.forEach { u -> add(buildJsonObject { put("method", "GET"); put("relative_url", u) }) }
            }
            val form = FormBody.Builder()
                .add("access_token", token)
                .add("include_headers", "false")
                .add("batch", batchJson.toString())
                .build()
            val req = Request.Builder().url("$baseUrl/$apiVersion/").post(form).build()
            http.newCall(req).execute().use { resp ->
                recordUsage(resp, urls.size)
                val body = resp.body?.string().orEmpty()
                val root = runCatching { json.parseToJsonElement(body) }.getOrNull()
                if (root !is JsonArray) {
                    // Whole batch failed (bad token, rate limit...).
                    throw (runCatching { parseOrThrow(body, resp.code) }.exceptionOrNull()
                        ?: IOException("Réponse batch inattendue (HTTP ${resp.code})"))
                }
                urls.indices.map { i ->
                    val item = root.getOrNull(i)
                    if (item == null || item is JsonNull) {
                        Result.failure(IOException("Sous-requête sans réponse (timeout batch)"))
                    } else {
                        val obj = item.jsonObject
                        val code = obj["code"]?.jsonPrimitive?.intOrNull ?: 0
                        val sub = obj["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        runCatching { parseOrThrow(sub, code) }
                    }
                }
            }
        }

    private fun parseOrThrow(body: String, httpCode: Int): JsonObject {
        val el: JsonElement = try {
            json.parseToJsonElement(body)
        } catch (e: Exception) {
            throw IOException("Réponse illisible (HTTP $httpCode)")
        }
        val obj = el as? JsonObject ?: throw IOException("Réponse inattendue (HTTP $httpCode)")
        val err = obj["error"] as? JsonObject
        if (err != null || httpCode !in 200..299) {
            val msg = err?.get("message")?.jsonPrimitive?.contentOrNull ?: "Erreur HTTP $httpCode"
            val code = err?.get("code")?.jsonPrimitive?.intOrNull ?: -1
            val sub = err?.get("error_subcode")?.jsonPrimitive?.intOrNull
            throw GraphApiException(code, sub, httpCode, msg, lastUsage?.regainMinutes)
        }
        return obj
    }

    companion object {
        const val DEFAULT_VERSION = "v24.0"
    }
}

internal object UsageParser {
    private val json = Json { ignoreUnknownKeys = true }

    private val counterLabels = mapOf("call_count" to "nombre d'appels", "total_cputime" to "temps de calcul", "total_time" to "temps de traitement")

    fun parse(app: String?, page: String?, buc: String?): ApiUsage? {
        var max = -1
        var source = ""
        var regain: Int? = null
        fun scan(o: JsonObject, origin: String) {
            counterLabels.forEach { (k, label) ->
                (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull?.let { if (it > max) { max = it; source = "$origin · $label" } }
            }
            (o["estimated_time_to_regain_access"] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull
                ?.takeIf { it > 0 }?.let { regain = maxOf(regain ?: 0, it) }
        }
        listOf("Application Meta" to app, "Page" to page).forEach { (origin, h) ->
            if (!h.isNullOrBlank()) (runCatching { json.parseToJsonElement(h) }.getOrNull() as? JsonObject)?.let { scan(it, origin) }
        }
        if (!buc.isNullOrBlank()) {
            (runCatching { json.parseToJsonElement(buc) }.getOrNull() as? JsonObject)?.values?.forEach { v ->
                (v as? JsonArray)?.forEach { e ->
                    val o = e as? JsonObject ?: return@forEach
                    val type = (o["type"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "usage"
                    scan(o, "Usage métier ($type)")
                }
            }
        }
        if (max < 0 && regain == null) return null
        return ApiUsage(max.coerceAtLeast(0), regain, System.currentTimeMillis(), source)
    }
}
