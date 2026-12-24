package com.flowget.app.core.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import java.io.File
import java.io.RandomAccessFile

/** 自定义 DataSource：读取 .part 稀疏文件，只允许读取已下载区间；未就绪位置返回阻塞等待或 EOF。 */
@UnstableApi
class PartFileDataSource(
    private val file: File,
    private val playableEndProvider: () -> Long
) : BaseDataSource(false) {
    private var raf: RandomAccessFile? = null
    private var currentUri: Uri? = null
    private var position: Long = 0
    private var remaining: Long = 0
    private var bytesRemaining: Long = 0

    override fun open(dataSpec: DataSpec): Long {
        val f = if (dataSpec.uri.scheme == "file") File(dataSpec.uri.path ?: file.absolutePath) else file
        currentUri = dataSpec.uri
        val available = maxOf(playableEndProvider(), if (f.exists()) f.length() else 0L)
        val start = dataSpec.position
        if (start >= available) return 0L
        raf = RandomAccessFile(f, "r").apply { seek(start) }
        var length = dataSpec.length
        if (length == C.LENGTH_UNSET.toLong() || length < 0) length = available - start
        length = minOf(length, available - start)
        position = 0
        remaining = length
        bytesRemaining = length
        transferInitializing(dataSpec)
        transferStarted(dataSpec)
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining <= 0) return C.RESULT_END_OF_INPUT
        val toRead = minOf(length.toLong(), remaining).toInt()
        val n = raf?.read(buffer, offset, toRead) ?: -1
        if (n <= 0) return C.RESULT_END_OF_INPUT
        position += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        try { raf?.close() } catch (_: Throwable) { }
        raf = null
        transferEnded()
    }
}
