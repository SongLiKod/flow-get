package com.flowget.app.core.download

import com.flowget.app.data.db.ChunkEntity
import java.io.File

/** 断点续传：分片记录原子落盘、恢复时与 data.part 实际长度对账。 */
object ResumeCoordinator {
    fun reconcile(chunks: List<ChunkEntity>, partFile: File): List<ChunkEntity> {
        val actualLen = if (partFile.exists()) partFile.length() else 0L
        return chunks.map { c ->
            val size = if (c.end >= 0) (c.end - c.start) else -1L
            var done = c.done.coerceAtLeast(0)
            if (size >= 0) done = done.coerceAtMost(size)
            if (c.end >= 0 && c.start + done > actualLen) {
                done = (actualLen - c.start).coerceAtLeast(0).coerceAtMost(if (size >= 0) size else Long.MAX_VALUE)
            }
            val state = when {
                size > 0 && done >= size -> "DONE"
                else -> "PENDING"
            }
            c.copy(done = done, state = state)
        }
    }

    fun playableEnd(chunks: List<ChunkEntity>): Long {
        var end = 0L
        for (c in chunks.sortedBy { it.chunkIndex }) {
            if (c.state == "DONE" || (c.end >= 0 && c.start + c.done >= c.end)) {
                end = maxOf(end, if (c.end >= 0) c.end else c.start + c.done)
            } else if (c.end < 0) {
                end = maxOf(end, c.start + c.done)
            } else {
                end = maxOf(end, c.start + c.done)
                break
            }
        }
        return end
    }
}
