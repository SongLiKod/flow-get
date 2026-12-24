package com.flowget.app.core.network

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 令牌桶限速器：全局共享 + 每任务独立额度，支持 Wi-Fi/移动网络策略切换。 */
class BandwidthLimiter {
    private val mutex = Mutex()
    private var globalLimitBytesPerSec: Long = 0 // 0 = unlimited
    private var perTaskLimits = mutableMapOf<String, Long>()
    private var wifiLimit: Long = 0
    private var cellularLimit: Long = 0
    private var currentNetwork: NetworkType = NetworkType.WIFI
    private var tokens: Double = 0.0
    private var lastRefill: Long = System.nanoTime()
    private val taskTokens = mutableMapOf<String, Pair<Double, Long>>()

    fun setGlobalLimit(bytesPerSec: Long?) {
        globalLimitBytesPerSec = bytesPerSec ?: 0
        tokens = globalLimitBytesPerSec.toDouble()
    }

    fun setTaskLimit(taskId: String, bytesPerSec: Long?) {
        if (bytesPerSec == null || bytesPerSec <= 0) perTaskLimits.remove(taskId) else perTaskLimits[taskId] = bytesPerSec
    }

    fun setNetworkPolicy(wifiBytesPerSec: Long, cellularBytesPerSec: Long) {
        wifiLimit = wifiBytesPerSec
        cellularLimit = cellularBytesPerSec
    }

    fun setCurrentNetwork(type: NetworkType) {
        currentNetwork = type
        val policy = if (type == NetworkType.CELLULAR) cellularLimit else wifiLimit
        if (policy > 0) globalLimitBytesPerSec = policy
    }

    fun effectiveGlobalLimit(): Long = globalLimitBytesPerSec

    /** 申请读取 n 字节的令牌；超出限制时挂起等待。 */
    suspend fun acquire(taskId: String, n: Int) {
        val taskLimit = perTaskLimits[taskId] ?: 0
        if (globalLimitBytesPerSec <= 0 && taskLimit <= 0) return
        val requested = n.coerceAtLeast(1).toDouble()
        while (true) {
            val waitMs = mutex.withLock {
                val now = System.nanoTime()
                if (globalLimitBytesPerSec > 0) {
                    val elapsed = (now - lastRefill) / 1_000_000_000.0
                    tokens = (tokens + elapsed * globalLimitBytesPerSec).coerceAtMost(globalLimitBytesPerSec.toDouble())
                    lastRefill = now
                }
                if (taskLimit > 0) {
                    val (t, ts) = taskTokens[taskId] ?: (taskLimit.toDouble() to now)
                    val elapsed = (now - ts) / 1_000_000_000.0
                    taskTokens[taskId] = (t + elapsed * taskLimit).coerceAtMost(taskLimit.toDouble()) to now
                }
                val globalOk = globalLimitBytesPerSec <= 0 || tokens >= requested
                val taskOk = taskLimit <= 0 || (taskTokens[taskId]?.first ?: 0.0) >= requested
                if (globalOk && taskOk) {
                    if (globalLimitBytesPerSec > 0) tokens -= requested
                    if (taskLimit > 0) {
                        val cur = taskTokens[taskId] ?: return@withLock 0L
                        taskTokens[taskId] = (cur.first - requested) to cur.second
                    }
                    0L
                } else {
                    var wait = 50L
                    if (globalLimitBytesPerSec > 0 && tokens < requested) {
                        wait = ((requested - tokens) / globalLimitBytesPerSec * 1000).toLong().coerceIn(10, 500)
                    }
                    if (taskLimit > 0) {
                        val cur = taskTokens[taskId]?.first ?: 0.0
                        if (cur < requested) {
                            val w2 = ((requested - cur) / taskLimit * 1000).toLong().coerceIn(10, 500)
                            wait = maxOf(wait, w2)
                        }
                    }
                    wait
                }
            }
            if (waitMs <= 0) return
            delay(waitMs)
        }
    }
}
