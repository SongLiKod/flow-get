package com.flowget.app.core.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.flowget.app.FlowgetApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

/** 定时下载/带宽计划触发接收器与 WorkManager/AlarmManager 辅助。 */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? FlowgetApp ?: return
        val container = app.container ?: return
        // 短时异步任务：使用应用级 scope，避免 GlobalScope
        container.appScope.launch(Dispatchers.IO) {
            try { container.engine.evaluateScheduleRules() } catch (_: Throwable) { }
        }
    }

    companion object {
        const val ACTION_EVALUATE = "com.flowget.app.action.EVALUATE_SCHEDULE"
    }
}
