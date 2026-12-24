package com.flowget.app.core.common

/** 可注入时钟，便于定时任务与测试。 */
interface AppClock {
    fun nowMs(): Long = System.currentTimeMillis()
    fun elapsedRealtime(): Long = android.os.SystemClock.elapsedRealtime()
}

object SystemClock : AppClock
