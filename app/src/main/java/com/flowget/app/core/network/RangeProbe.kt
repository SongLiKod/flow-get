package com.flowget.app.core.network

import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FlowResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLDecoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ProbeResult(
    val url: String,
    val finalUrl: String,
    val fileName: String,
    val mimeType: String,
    val totalSize: Long,
    val supportsRanges: Boolean,
    val etag: String? = null,
    val lastModified: String? = null,
    val acceptRanges: String? = null,
    val supportsFtp: Boolean = false
)

/** Range 能力探测：HEAD + Range: bytes=0-0 回退，解析文件名/大小/类型/ETag。 */
object RangeProbe {
    suspend fun probe(
        url: String,
        headers: Map<String, String> = emptyMap(),
        referer: String? = null,
        cookie: String? = null,
        client: OkHttpClient = HttpClientFactory.shared()
    ): FlowResult<ProbeResult> = withContext(Dispatchers.IO) {
        try {
            if (url.startsWith("ftp://", true)) {
                return@withContext FlowResult.Success(
                    ProbeResult(url, url, fileNameFromUrl(url), guessMime(fileNameFromUrl(url)), -1, true, supportsFtp = true)
                )
            }
            var headResp = tryHead(client, url, headers, referer, cookie)
            var total = headResp?.header("Content-Length")?.toLongOrNull() ?: -1L
            var acceptRanges = headResp?.header("Accept-Ranges")
            var etag = headResp?.header("ETag")
            var lastModified = headResp?.header("Last-Modified")
            var mime = headResp?.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
            var finalUrl = headResp?.request?.url?.toString() ?: url
            var fileName = parseFileName(headResp?.header("Content-Disposition"), finalUrl)
            headResp?.close()

            var supportsRanges = acceptRanges?.contains("bytes", true) == true
            if (total <= 0 || !supportsRanges) {
                val req = Request.Builder().url(url).get().header("Range", "bytes=0-0").build()
                val decorated = RequestDecorator.decorate(req.newBuilder(), url, headers, referer, cookie).build()
                val resp = try { client.newCall(decorated).await() } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return@withContext FlowResult.Failure(
                        if (e is java.net.SocketTimeoutException) ErrorCode.ENG_TIMEOUT else ErrorCode.ENG_NETWORK,
                        e.message
                    )
                }
                val code = resp.code
                if (code == 401 || code == 403) {
                    resp.close()
                    return@withContext FlowResult.Failure(ErrorCode.ENG_AUTH, "HTTP $code")
                }
                if (code == 404 || code == 410) {
                    resp.close()
                    return@withContext FlowResult.Failure(ErrorCode.ENG_NOT_FOUND, "HTTP $code")
                }
                if (code == 416) {
                    // 空文件或范围越界，改用 GET 拿长度
                    resp.close()
                } else if (code in 200..299) {
                    val contentRange = resp.header("Content-Range")
                    if (code == 206 && contentRange != null) {
                        supportsRanges = true
                        total = contentRange.substringAfterLast('/').toLongOrNull() ?: total
                    } else {
                        supportsRanges = false
                        val cl = resp.header("Content-Length")?.toLongOrNull() ?: -1
                        if (total <= 0 && cl > 0) total = cl
                    }
                    if (etag.isNullOrBlank()) etag = resp.header("ETag")
                    if (lastModified.isNullOrBlank()) lastModified = resp.header("Last-Modified")
                    if (mime.isBlank()) mime = resp.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
                    if (fileName.isBlank()) fileName = parseFileName(resp.header("Content-Disposition"), resp.request.url.toString())
                    finalUrl = resp.request.url.toString()
                } else {
                    resp.close()
                    return@withContext FlowResult.Failure(ErrorCode.ENG_SERVER_REJECT, "HTTP $code")
                }
                resp.close()
            }
            if (fileName.isBlank()) fileName = "download_${System.currentTimeMillis()}"
            if (mime.isBlank()) mime = guessMime(fileName)
            FlowResult.Success(ProbeResult(url, finalUrl, fileName, mime, total, supportsRanges, etag, lastModified, acceptRanges))
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.net.UnknownHostException) {
            FlowResult.Failure(ErrorCode.ENG_NETWORK, e.message)
        } catch (e: java.net.SocketTimeoutException) {
            FlowResult.Failure(ErrorCode.ENG_TIMEOUT, e.message)
        } catch (e: Exception) {
            FlowResult.Failure(ErrorCode.ENG_NETWORK, e.message)
        }
    }

    private suspend fun tryHead(client: OkHttpClient, url: String, headers: Map<String, String>, referer: String?, cookie: String?): Response? =
        try {
            val base = Request.Builder().url(url).head()
            val req = RequestDecorator.decorate(base, url, headers, referer, cookie).build()
            val resp = client.newCall(req).await()
            if (resp.isSuccessful || resp.code == 416) resp else { resp.close(); null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) { null }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { try { cancel() } catch (_: Throwable) { } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response)
                else response.close()
            }
        })
    }

    fun parseFileName(contentDisposition: String?, url: String): String {
        if (!contentDisposition.isNullOrBlank()) {
            val star = Regex("filename\\*\\s*=\\s*(?:UTF-8'')?([^;]+)", RegexOption.IGNORE_CASE).find(contentDisposition)?.groupValues?.get(1)
            val normal = Regex("filename\\s*=\\s*\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(contentDisposition)?.groupValues?.get(1)
            val raw = (star ?: normal)?.trim()?.trim('"')
            if (!raw.isNullOrBlank()) {
                return try { URLDecoder.decode(raw, "UTF-8").substringAfterLast('/').substringAfterLast('\\') } catch (_: Throwable) { raw }
            }
        }
        return fileNameFromUrl(url)
    }

    fun fileNameFromUrl(url: String): String {
        val clean = url.substringBefore('#').substringBefore('?')
        val seg = clean.substringAfterLast('/').trim()
        if (seg.isBlank()) return ""
        return try { URLDecoder.decode(seg, "UTF-8") } catch (_: Throwable) { seg }
    }

    fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "ts" -> "video/mp2t"
        "m3u8" -> "application/vnd.apple.mpegurl"
        "mpd" -> "application/dash+xml"
        "mp3" -> "audio/mpeg"
        "m4a", "aac" -> "audio/mp4"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "apk" -> "application/vnd.android.package-archive"
        "zip" -> "application/zip"
        "rar" -> "application/x-rar-compressed"
        "7z" -> "application/x-7z-compressed"
        "pdf" -> "application/pdf"
        "txt" -> "text/plain"
        "torrent" -> "application/x-bittorrent"
        else -> "application/octet-stream"
    }
}
