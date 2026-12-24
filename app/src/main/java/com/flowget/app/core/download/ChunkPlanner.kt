package com.flowget.app.core.download

import com.flowget.app.data.db.ChunkEntity

/** 分片规划器：依据 Content-Length 与线程数均分区间，支持 >4GB 长整型。 */
object ChunkPlanner {
    private const val MIN_CHUNK = 512L * 1024
    private const val MAX_CHUNKS_FACTOR = 4

    fun plan(taskId: String, totalSize: Long, threads: Int): List<ChunkEntity> {
        val t = threads.coerceIn(1, 16)
        if (totalSize <= 0) {
            return listOf(ChunkEntity(taskId, 0, 0, -1, 0, 0, "PENDING"))
        }
        var chunkSize = maxOf(MIN_CHUNK, totalSize / (t * MAX_CHUNKS_FACTOR))
        if (chunkSize > 64L * 1024 * 1024) chunkSize = 64L * 1024 * 1024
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

    fun chunkSizeFor(totalSize: Long, threads: Int): Long {
        val t = threads.coerceIn(1, 16)
        var chunkSize = maxOf(MIN_CHUNK, totalSize / (t * MAX_CHUNKS_FACTOR))
        if (chunkSize > 64L * 1024 * 1024) chunkSize = 64L * 1024 * 1024
        return chunkSize
    }
}
