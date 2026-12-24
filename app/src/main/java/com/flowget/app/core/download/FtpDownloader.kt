package com.flowget.app.core.download

import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FlowResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLDecoder
import java.util.Base64

/** 轻量 FTP 客户端：支持被动模式、断点续传（REST）与进度回调。 */
object FtpDownloader {
    data class FtpUrl(val host: String, val port: Int, val user: String, val password: String, val path: String)

    fun parse(url: String): FtpUrl? {
        val rest = url.removePrefix("ftp://").removePrefix("FTP://")
        val slash = rest.indexOf('/')
        val authority = if (slash >= 0) rest.substring(0, slash) else rest
        val path = if (slash >= 0) URLDecoder.decode(rest.substring(slash), "UTF-8") else "/"
        val at = authority.lastIndexOf('@')
        val userInfo = if (at >= 0) authority.substring(0, at) else ""
        val hostPort = if (at >= 0) authority.substring(at + 1) else authority
        val user = if (userInfo.contains(':')) userInfo.substringBefore(':') else if (userInfo.isNotBlank()) userInfo else "anonymous"
        val pass = if (userInfo.contains(':')) userInfo.substringAfter(':') else "flowget@"
        val host = if (hostPort.contains(':')) hostPort.substringBefore(':') else hostPort
        val port = if (hostPort.contains(':')) hostPort.substringAfter(':').toIntOrNull() ?: 21 else 21
        if (host.isBlank()) return null
        return FtpUrl(host, port, user, pass, path.ifBlank { "/" })
    }

    suspend fun size(url: String): Long = withContext(Dispatchers.IO) {
        val parsed = parse(url) ?: return@withContext -1
        try {
            FtpSession(parsed).use { s ->
                s.login()
                s.command("TYPE I")
                val sizeResp = s.command("SIZE ${parsed.path}")
                if (sizeResp.startsWith("213")) sizeResp.substringAfter(' ').trim().toLongOrNull() ?: -1
                else {
                    val cwd = s.command("CWD ${parsed.path.substringBeforeLast('/', "/")}")
                    if (cwd.startsWith("250")) {
                        val r = s.command("SIZE ${parsed.path.substringAfterLast('/')}")
                        if (r.startsWith("213")) r.substringAfter(' ').trim().toLongOrNull() ?: -1 else -1
                    } else -1
                }
            }
        } catch (_: Throwable) { -1 }
    }

    suspend fun retrieve(
        url: String,
        dest: java.io.File,
        startOffset: Long,
        onBytes: suspend (Long) -> Unit
    ): FlowResult<Long> = withContext(Dispatchers.IO) {
        val parsed = parse(url) ?: return@withContext FlowResult.Failure(ErrorCode.ENG_FTP, "URL 格式错误")
        try {
            FtpSession(parsed).use { s ->
                s.login()
                s.command("TYPE I")
                var remotePath = parsed.path
                val sizeResp = s.command("SIZE $remotePath")
                if (!sizeResp.startsWith("213")) {
                    val dir = remotePath.substringBeforeLast('/', "/")
                    val name = remotePath.substringAfterLast('/')
                    val cwd = s.command("CWD ${dir.ifBlank { "/" }}")
                    if (cwd.startsWith("250")) remotePath = name
                }
                if (startOffset > 0) {
                    val rest = s.command("REST $startOffset")
                    if (!rest.startsWith("350")) {
                        // 服务器不支持续传，将从 0 重新开始
                    }
                }
                val dataSocket = s.openPassive()
                val retr = s.command("RETR $remotePath")
                if (!retr.startsWith("150") && !retr.startsWith("125")) {
                    dataSocket.close()
                    return@withContext FlowResult.Failure(ErrorCode.ENG_FTP, "RETR 失败: $retr")
                }
                val raf = RandomAccessFile(dest, "rw")
                val actualStart = if (retr.startsWith("150") && startOffset > 0) startOffset else 0L
                raf.seek(actualStart)
                var written = actualStart
                dataSocket.getInputStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        raf.write(buf, 0, n)
                        written += n
                        onBytes(n.toLong())
                    }
                }
                raf.close()
                dataSocket.close()
                s.readResponse()
                FlowResult.Success(written)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            FlowResult.Failure(ErrorCode.ENG_FTP, e.message)
        }
    }

    private class FtpSession(val u: FtpUrl) : AutoCloseable {
        private var control: Socket = Socket()
        private lateinit var reader: BufferedReader
        private lateinit var writer: java.io.BufferedWriter

        init {
            control.connect(InetSocketAddress(u.host, u.port), 15000)
            control.soTimeout = 30000
            reader = BufferedReader(InputStreamReader(control.getInputStream(), Charsets.UTF_8))
            writer = control.getOutputStream().bufferedWriter(Charsets.UTF_8)
        }

        fun readResponse(): String {
            val first = reader.readLine() ?: return "000"
            val sb = StringBuilder(first)
            if (first.length >= 4 && first[3] == '-') {
                val endPrefix = first.substring(0, 3) + " "
                while (true) {
                    val line = reader.readLine() ?: break
                    sb.append("\n").append(line)
                    if (line.startsWith(endPrefix)) break
                }
            }
            return sb.toString()
        }

        fun login() {
            readResponse()
            var userResp = command("USER ${u.user}")
            if (userResp.startsWith("331")) {
                val passResp = command("PASS ${u.password}")
                if (!passResp.startsWith("230") && !passResp.startsWith("202")) throw IllegalStateException("FTP 登录失败")
            } else if (!userResp.startsWith("230")) throw IllegalStateException("FTP 用户被拒绝: $userResp")
        }

        fun command(cmd: String): String {
            writer.write(cmd + "\r\n")
            writer.flush()
            return readResponse()
        }

        fun openPassive(): Socket {
            val resp = command("PASV")
            if (resp.startsWith("227")) {
                val m = Regex("\\((\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)\\)").find(resp)
                if (m != null) {
                    val g = m.groupValues
                    val host = "${g[1]}.${g[2]}.${g[3]}.${g[4]}"
                    val port = g[5].toInt() * 256 + g[6].toInt()
                    val s = Socket()
                    s.connect(InetSocketAddress(host, port), 15000)
                    return s
                }
            }
            val epsv = command("EPSV")
            val m = Regex("\\(\\|\\|\\|(\\d+)\\|").find(epsv)
            if (m != null) {
                val s = Socket()
                s.connect(InetSocketAddress(u.host, m.groupValues[1].toInt()), 15000)
                return s
            }
            throw IllegalStateException("FTP 被动模式失败")
        }

        override fun close() {
            try { command("QUIT") } catch (_: Throwable) { }
            try { control.close() } catch (_: Throwable) { }
        }
    }
}
