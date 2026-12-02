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

class GraphApiException(
    val code: Int,
    val subcode: Int?,
    val httpStatus: Int,
    message: String,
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

    suspend fun get(path: String, token: String, params: Map<String, String> = emptyMap()): JsonObject =
        withContext(Dispatchers.IO) {
            val url = "$baseUrl/$apiVersion/${path.trimStart('/')}".toHttpUrl().newBuilder().apply {
                params.forEach { (k, v) -> addQueryParameter(k, v) }
                addQueryParameter("access_token", token)
            }.build()
            http.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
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
            throw GraphApiException(code, sub, httpCode, msg)
        }
        return obj
    }

    companion object {
        const val DEFAULT_VERSION = "v24.0"
    }
}
