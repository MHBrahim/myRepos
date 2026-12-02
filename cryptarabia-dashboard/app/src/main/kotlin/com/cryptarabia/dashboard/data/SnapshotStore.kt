package com.cryptarabia.dashboard.data

import android.content.Context
import com.cryptarabia.dashboard.core.analytics.LiveTracker
import com.cryptarabia.dashboard.core.model.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Snapshot history on disk, shared by the live screen and the background worker. */
class SnapshotStore(context: Context) {
    private val file = File(context.filesDir, "snapshots.json")
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Snapshot.serializer())

    suspend fun all(): List<Snapshot> = mutex.withLock { read() }

    suspend fun append(s: Snapshot): List<Snapshot> = mutex.withLock {
        val next = LiveTracker.compact(read() + s, s.timeMillis)
        withContext(Dispatchers.IO) {
            val tmp = File(file.parentFile, "snapshots.tmp")
            tmp.writeText(json.encodeToString(serializer, next))
            tmp.renameTo(file)
        }
        next
    }

    suspend fun clear() = mutex.withLock { withContext(Dispatchers.IO) { file.delete() } }

    private suspend fun read(): List<Snapshot> = withContext(Dispatchers.IO) {
        if (!file.exists()) emptyList() else runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())
    }
}
