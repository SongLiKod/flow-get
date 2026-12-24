package com.flowget.app.core.common

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged

fun String.safeTruncate(max: Int, suffix: String = "…"): String =
    if (length <= max) this else take(max - suffix.length) + suffix

fun <T> List<T>.chunkedByCount(size: Int): List<List<T>> = chunked(size.coerceAtLeast(1))

fun Flow<String>.debouncedInput(ms: Long = 300): Flow<String> = debounce(ms).distinctUntilChanged()

fun String.isHttpUrl(): Boolean = startsWith("http://", true) || startsWith("https://", true)
fun String.isMagnet(): Boolean = startsWith("magnet:?", true)
fun String.isFtpUrl(): Boolean = startsWith("ftp://", true)
