package com.flowget.app.core.download

import com.flowget.app.data.db.ChunkEntity

/** 分片规划器：依据 Content-Length 与线程数均分区间，支持 >4GB 长整型。 */
object ChunkPlanner {
    private const val MIN_CHUNK = 512L * 1024
    private const val MAX_CHUNKS_FACTOR = 4
    private const val STREAM_MIN_CHUNK = 32L * 1024
    private const val STREAM_MAX_CHUNK = 32L * 1024 * 1024
    private const val STREAM_TARGET_CHUNKS = 300L

    fun plan(taskId: String, totalSize: Long, threads: Int): List<ChunkEntity> {
        val t = threads.coerceIn(1, 16)
        if (totalSize <= 0) {
            return listOf(ChunkEntity(taskId, 0, 0, -1, 0, 0, "PENDING"))
        }
        var chunkSize = maxOf(MIN_CHUNK, totalSize / (t * MAX_CHUNKS_FACTOR))
        if (chunkSize > 64L * 1024 * 1024) chunkSize = 64L * 1024 * 1024
        return buildChunks(taskId, totalSize, chunkSize)
    }

    /**
     * 可播放媒体分片规划：使用更小分片（约 300 片，32KB–32MB），
     * 让多线程顺序下载时连续已下载前缀尽快增长，并支持优先下载尾部 moov 元数据。
     */
    fun planStreaming(taskId: String, totalSize: Long, threads: Int): List<ChunkEntity> {
        if (totalSize <= 0) return plan(taskId, totalSize, threads)
        val chunkSize = (totalSize / STREAM_TARGET_CHUNKS).coerceIn(STREAM_MIN_CHUNK, STREAM_MAX_CHUNK)
        return buildChunks(taskId, totalSize, chunkSize)
    }

    private fun buildChunks(taskId: String, totalSize: Long, chunkSize: Long): List<ChunkEntity> {
        val list = mutableListOf<ChunkEntity>()
        var start = 0L
        var index = 0
        while (start < totalSize) {
            val end = minOf(totalSize, start + chunkSize)
            list.add(ChunkEntity(taskId = taskId, chunkIndex = index, start = start, end = end, done = 0, retry = 0, state = "PENDING"))
            start = end
            index++
        }
        return if (list.isEmpty()) listOf(ChunkEntity(taskId, 0, 0, 0, 0, 0, "DONE")) else list
    }

    /** 可播放媒体分片调度顺序：头部 1 片 + 尾部最多 8 片优先（MP4 moov 常位于末尾且可能较大），其余按索引顺序。 */
    fun orderForPlayback(chunks: List<ChunkEntity>): List<ChunkEntity> {
        if (chunks.size <= 1) return chunks
        val tailCount = minOf(8, chunks.size - 1)
        val head = chunks.first()
        val tail = chunks.takeLast(tailCount).reversed()
        val middle = chunks.subList(1, chunks.size - tailCount)
        return listOf(head) + tail + middle
    }

    fun chunkSizeFor(totalSize: Long, threads: Int): Long {
        val t = threads.coerceIn(1, 16)
        var chunkSize = maxOf(MIN_CHUNK, totalSize / (t * MAX_CHUNKS_FACTOR))
        if (chunkSize > 64L * 1024 * 1024) chunkSize = 64L * 1024 * 1024
        return chunkSize
    }
}
