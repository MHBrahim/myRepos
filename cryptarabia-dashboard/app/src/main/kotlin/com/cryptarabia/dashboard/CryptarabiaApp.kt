package com.cryptarabia.dashboard

import android.app.Application
import com.cryptarabia.dashboard.work.MonitorWorker

class CryptarabiaApp : Application() {
    lateinit var services: AppServices private set

    override fun onCreate() {
        super.onCreate()
        services = AppServices(filesDir)
        MonitorWorker.createChannel(this)
    }
}
