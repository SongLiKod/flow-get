package com.flowget.app

import android.app.Application
import com.flowget.app.core.common.FLog
import com.flowget.app.core.task.CrashGuard
import com.flowget.app.core.task.NotificationChannels
import java.io.File

class FlowgetApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        FLog.debugEnabled = BuildConfig.DEBUG
        FLog.logDir = File(filesDir, "logs").apply { if (!exists()) mkdirs() }
        CrashGuard.install(this)
        NotificationChannels.ensure(this)
        container = AppContainer(this)
    }
}
