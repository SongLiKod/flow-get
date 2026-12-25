package com.flowget.app.core.network

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.max

/** 令牌桶限速器：全局共享 + 每任务独立额度 + 手动/网络策略/定时档位，支持任意分片大小不忙等。 */
class BandwidthLimiter {
    private val mutex = Mutex()
    private var manualGlobalLimit: Long = 0 // 0 = unlimited
    private var scheduleLimit: Long = 0 // 0 = no schedule override
    private var wifiLimit: Long = 0
    private var cellularLimit: Long = 0
    private var currentNetwork: NetworkType = NetworkType.WIFI
    private val perTaskLimits = mutableMapOf<String, Long>()
    private var globalTokens: Double = 0.0
    private var lastRefillNanos: Long = System.nanoTime()
    private val taskTokens = mutableMapOf<String, Pair<Double, Long>>()

    fun setGlobalLimit(bytesPerSec: Long?) {
        val next = bytesPerSec?.takeIf { it > 0 } ?: 0L
        if (next != manualGlobalLimit) {
            manualGlobalLimit = next
            globalTokens = 0.0
            lastRefillNanos = System.nanoTime()
        }
    }

    fun setScheduleLimit(bytesPerSec: Long?) {
        val next = bytesPerSec?.takeIf { it > 0 } ?: 0L
        if (next != scheduleLimit) {
            scheduleLimit = next
            globalTokens = 0.0
            lastRefillNanos = System.nanoTime()
        }
    }

    fun setTaskLimit(taskId: String, bytesPerSec: Long?) {
        if (bytesPerSec == null || bytesPerSec <= 0) perTaskLimits.remove(taskId)
        else perTaskLimits[taskId] = bytesPerSec
    }

    fun setNetworkPolicy(wifiBytesPerSec: Long, cellularBytesPerSec: Long) {
        wifiLimit = wifiBytesPerSec.coerceAtLeast(0)
        cellularLimit = cellularBytesPerSec.coerceAtLeast(0)
    }

    fun setCurrentNetwork(type: NetworkType) {
        currentNetwork = type
        globalTokens = 0.0
        lastRefillNanos = System.nanoTime()
    }

    private fun computeGlobalLimit(): Long {
        val networkLimit = when (currentNetwork) {
            NetworkType.CELLULAR -> cellularLimit
            NetworkType.NONE -> 0L
            else -> wifiLimit
        }
        val limits = listOf(manualGlobalLimit, networkLimit, scheduleLimit).filter { it > 0 }
        return if (limits.isEmpty()) 0L else limits.min()
    }

    fun effectiveGlobalLimit(): Long = computeGlobalLimit()

    /** 申请读取 n 字节的令牌；超出限制时挂起等待，按真实平均速率节流。 */
    suspend fun acquire(taskId: String, n: Int) {
        if (n <= 0) return
        val requested = n.toDouble()
        while (true) {
            var waitMs = 0L
            var done = false
            mutex.withLock {
                val now = System.nanoTime()
                val globalLimit = computeGlobalLimit()
                val taskLimit = perTaskLimits[taskId] ?: 0L
                if (globalLimit <= 0 && taskLimit <= 0) {
                    done = true
                    return@withLock
                }
                var needWait = 0L
                if (globalLimit > 0) {
                    val cap = max(globalLimit.toDouble(), requested)
                    val elapsed = (now - lastRefillNanos).coerceAtLeast(0) / 1_000_000_000.0
                    globalTokens = (globalTokens + elapsed * globalLimit).coerceAtMost(cap)
                    lastRefillNanos = now
                    if (globalTokens < requested) {
                        needWait = max(needWait, ((requested - globalTokens) / globalLimit * 1_000_000_000.0).toLong())
                    }
                }
                if (taskLimit > 0) {
                    val (oldTokens, oldTs) = taskTokens[taskId] ?: (0.0 to now)
                    val cap = max(taskLimit.toDouble(), requested)
                    val elapsed = (now - oldTs).coerceAtLeast(0) / 1_000_000_000.0
                    val tokens = (oldTokens + elapsed * taskLimit).coerceAtMost(cap)
                    taskTokens[taskId] = tokens to now
                    if (tokens < requested) {
                        needWait = max(needWait, ((requested - tokens) / taskLimit * 1_000_000_000.0).toLong())
                    }
                }
                if (needWait > 0L) {
                    waitMs = (needWait / 1_000_000L).coerceAtLeast(1L)
                } else {
                    if (globalLimit > 0) globalTokens -= requested
                    if (taskLimit > 0) {
                        val (tokens, ts) = taskTokens[taskId] ?: (0.0 to now)
                        taskTokens[taskId] = (tokens - requested) to ts
                    }
                    done = true
                }
            }
            if (done) return
            delay(waitMs.coerceAtMost(1000L))
        }
    }
}
