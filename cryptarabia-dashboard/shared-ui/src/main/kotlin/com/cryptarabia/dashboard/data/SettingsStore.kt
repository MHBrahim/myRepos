package com.cryptarabia.dashboard.data

import com.cryptarabia.dashboard.core.api.GraphClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class Settings(
    val userToken: String = "",
    val pageId: String = "",
    val pageToken: String = "",
    val pageName: String = "",
    val refreshSeconds: Int = 60,
    val apiVersion: String = GraphClient.DEFAULT_VERSION,
    val notifications: Boolean = true,
    val viralMultiplier: Double = 3.0,
    /** Persisted so a restart does not call Facebook while it still blocks us. */
    val pausedUntilMillis: Long? = null,
    val quotaPercent: Int? = null,
    val quotaSource: String = "",
    val quotaAtMillis: Long? = null,
) {
    val isConfigured: Boolean get() = pageId.isNotBlank() && pageToken.isNotBlank()
}

/**
 * Settings in a JSON file inside the app's private directory
 * (Android: app storage excluded from backups; Windows: %APPDATA%\CryptarabiaLive).
 */
class SettingsStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val state = MutableStateFlow(load())

    val flow: StateFlow<Settings> = state.asStateFlow()

    fun current(): Settings = state.value

    suspend fun update(block: (Settings) -> Settings) = mutex.withLock {
        val next = block(state.value)
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(Settings.serializer(), next))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
        state.value = next
    }

    private fun load(): Settings =
        if (!file.exists()) Settings()
        else runCatching { json.decodeFromString(Settings.serializer(), file.readText()) }.getOrDefault(Settings())
}
