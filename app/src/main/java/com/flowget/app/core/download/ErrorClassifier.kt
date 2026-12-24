package com.flowget.app.core.download

import com.flowget.app.core.common.ErrorCode
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** 失败分类：HTTP 状态码/异常映射到 ErrorCode。 */
object ErrorClassifier {
    fun fromHttp(code: Int): ErrorCode = when {
        code == 401 || code == 403 -> ErrorCode.ENG_AUTH
        code == 404 || code == 410 -> ErrorCode.ENG_NOT_FOUND
        code == 416 -> ErrorCode.ENG_RANGE_UNSUPPORTED
        code == 408 || code == 504 -> ErrorCode.ENG_TIMEOUT
        code == 429 || code == 503 || code == 502 || code == 500 -> ErrorCode.ENG_SERVER_REJECT
        code == 507 -> ErrorCode.ENG_NO_SPACE
        code in 400..499 -> ErrorCode.ENG_SERVER_REJECT
        else -> ErrorCode.ENG_UNKNOWN
    }

    fun fromThrowable(t: Throwable): ErrorCode = when (t) {
        is SocketTimeoutException -> ErrorCode.ENG_TIMEOUT
        is UnknownHostException, is ConnectException, is SocketException -> ErrorCode.ENG_NETWORK
        is FileNotFoundException -> ErrorCode.ENG_NOT_FOUND
        is java.io.IOException -> if (t.message?.contains("ENOSPC", true) == true || t.message?.contains("space", true) == true) ErrorCode.ENG_NO_SPACE else ErrorCode.ENG_IO
        else -> ErrorCode.ENG_UNKNOWN
    }

    fun isRetryable(code: ErrorCode): Boolean = when (code) {
        ErrorCode.ENG_NETWORK, ErrorCode.ENG_TIMEOUT, ErrorCode.ENG_SERVER_REJECT, ErrorCode.ENG_IO, ErrorCode.ENG_UNKNOWN -> true
        else -> false
    }
}
