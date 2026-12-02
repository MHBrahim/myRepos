package com.cryptarabia.dashboard

import android.app.Application
import com.cryptarabia.dashboard.core.api.FacebookRepository
import com.cryptarabia.dashboard.core.api.GraphClient
import com.cryptarabia.dashboard.data.SettingsStore
import com.cryptarabia.dashboard.data.SnapshotStore
import com.cryptarabia.dashboard.work.MonitorWorker
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Manual dependency container (the app is small enough not to need DI). */
class CryptarabiaApp : Application() {
    lateinit var settings: SettingsStore private set
    lateinit var snapshots: SnapshotStore private set
    lateinit var graph: GraphClient private set
    lateinit var repository: FacebookRepository private set

    override fun onCreate() {
        super.onCreate()
        val http = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        settings = SettingsStore(this)
        snapshots = SnapshotStore(this)
        graph = GraphClient(http)
        repository = FacebookRepository(graph)
        MonitorWorker.createChannel(this)
    }
}
