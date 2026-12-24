package com.flowget.app.core.network

import com.flowget.app.core.common.ErrorCode
import kotlin.random.Random

/** 指数退避 + 抖动重试策略，区分可重试/不可重试错误。 */
data class RetryPolicy(
    val maxRetries: Int = 5,
    val baseDelayMs: Long = 1000,
    val maxDelayMs: Long = 30_000,
    val jitter: Boolean = true
) {
    fun delayFor(attempt: Int): Long {
        val exp = baseDelayMs * (1L shl attempt.coerceIn(0, 10))
        val capped = exp.coerceAtMost(maxDelayMs)
        return if (jitter) (capped * (0.7 + Random.nextDouble() * 0.6)).toLong().coerceAtLeast(200) else capped
    }

    fun shouldRetry(attempt: Int, code: ErrorCode?): Boolean {
        if (attempt >= maxRetries) return false
        return when (code) {
            ErrorCode.ENG_NETWORK, ErrorCode.ENG_TIMEOUT, ErrorCode.ENG_SERVER_REJECT, ErrorCode.ENG_IO,
            ErrorCode.BT_METADATA_TIMEOUT, ErrorCode.BT_STORAGE -> true
            ErrorCode.ENG_AUTH, ErrorCode.ENG_NOT_FOUND, ErrorCode.ENG_NO_SPACE, ErrorCode.ENG_CHECKSUM -> false
            else -> true
        }
    }
}
