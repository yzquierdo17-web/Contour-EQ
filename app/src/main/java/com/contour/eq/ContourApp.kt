package com.contour.eq

import android.app.Application
import com.contour.eq.data.Repository

class ContourApp : Application() {
    val repository: Repository by lazy { Repository.get(this) }

    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
        com.contour.eq.service.Background.scheduleWatchdog(this)
        com.contour.eq.update.Updates.scheduleChecks(this)
        com.contour.eq.billing.Pro.init(this)
    }
}
