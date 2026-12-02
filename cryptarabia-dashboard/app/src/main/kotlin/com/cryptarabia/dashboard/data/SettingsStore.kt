package com.cryptarabia.dashboard.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.cryptarabia.dashboard.core.api.GraphClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class Settings(
    val userToken: String = "",
    val pageId: String = "",
    val pageToken: String = "",
    val pageName: String = "",
    val refreshSeconds: Int = 60,
    val apiVersion: String = GraphClient.DEFAULT_VERSION,
    val notifications: Boolean = true,
    val viralMultiplier: Double = 3.0,
) {
    val isConfigured: Boolean get() = pageId.isNotBlank() && pageToken.isNotBlank()
}

private val Context.dataStore by preferencesDataStore(name = "settings")

/** Stored in the app's private storage, excluded from backups (see data_extraction_rules.xml). */
class SettingsStore(private val context: Context) {
    private object K {
        val userToken = stringPreferencesKey("user_token")
        val pageId = stringPreferencesKey("page_id")
        val pageToken = stringPreferencesKey("page_token")
        val pageName = stringPreferencesKey("page_name")
        val refresh = intPreferencesKey("refresh_seconds")
        val version = stringPreferencesKey("api_version")
        val notif = booleanPreferencesKey("notifications")
        val viral = doublePreferencesKey("viral_multiplier")
    }

    val flow: Flow<Settings> = context.dataStore.data.map { p -> p.toSettings() }

    suspend fun current(): Settings = flow.first()

    suspend fun update(block: (Settings) -> Settings) {
        context.dataStore.edit { p ->
            val n = block(p.toSettings())
            p[K.userToken] = n.userToken
            p[K.pageId] = n.pageId
            p[K.pageToken] = n.pageToken
            p[K.pageName] = n.pageName
            p[K.refresh] = n.refreshSeconds
            p[K.version] = n.apiVersion
            p[K.notif] = n.notifications
            p[K.viral] = n.viralMultiplier
        }
    }

    private fun Preferences.toSettings() = Settings(
        userToken = this[K.userToken].orEmpty(),
        pageId = this[K.pageId].orEmpty(),
        pageToken = this[K.pageToken].orEmpty(),
        pageName = this[K.pageName].orEmpty(),
        refreshSeconds = this[K.refresh] ?: 60,
        apiVersion = this[K.version] ?: GraphClient.DEFAULT_VERSION,
        notifications = this[K.notif] ?: true,
        viralMultiplier = this[K.viral] ?: 3.0,
    )
}
