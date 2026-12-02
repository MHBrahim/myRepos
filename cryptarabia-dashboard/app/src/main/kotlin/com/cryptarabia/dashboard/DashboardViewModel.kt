package com.cryptarabia.dashboard

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cryptarabia.dashboard.work.MonitorWorker

/** Keeps the shared controller alive across configuration changes. */
class DashboardViewModel(app: Application) : AndroidViewModel(app) {
    val controller = DashboardController(
        viewModelScope,
        (app as CryptarabiaApp).services,
        object : PlatformHooks {
            override fun setBackgroundAlerts(enabled: Boolean) {
                if (enabled) MonitorWorker.schedule(app) else MonitorWorker.cancel(app)
            }
        },
    )
}
