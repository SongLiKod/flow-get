package com.flowget.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "task", indices = [androidx.room.Index("status"), androidx.room.Index("type"), androidx.room.Index("url")])
data class TaskEntity(
    @PrimaryKey val id: String,
    val type: String,
    val url: String,
    val name: String,
    val dir: String,
    val size: Long = -1,
    val doneBytes: Long = 0,
    val status: String = "QUEUED",
    val priority: Int = 0,
    val queueOrder: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val errorCode: String? = null,
    val errorDetail: String? = null,
    val speedLimit: Long? = null,
    val threads: Int = 8,
    val headersJson: String? = null,
    val referer: String? = null,
    val cookie: String? = null,
    val checksum: String? = null,
    val checksumAlgo: String? = null,
    val mimeType: String? = null,
    val seqDownload: Boolean = false,
    val seedingEnabled: Boolean = false,
    val seedRatioLimit: Double = 0.0,
    val seedTimeLimitMin: Int = 0,
    val uploadLimit: Long? = null,
    val trackerExtra: String? = null,
    val tags: String? = null,
    val pausedByUser: Boolean = false,
    val completedAt: Long? = null,
    val uploadedBytes: Long = 0,
    val autoOpen: Boolean = false,
    val sourceInfo: String? = null,
    val savePath: String? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    val conflictPolicy: String = "RENAME",
    val retryCount: Int = 0,
    val isPrivate: Boolean = false
)

@Entity(tableName = "task_chunk", primaryKeys = ["taskId", "chunkIndex"])
data class ChunkEntity(
    val taskId: String,
    val chunkIndex: Int,
    val start: Long,
    val end: Long,
    val done: Long = 0,
    val retry: Int = 0,
    val state: String = "PENDING" // PENDING / RUNNING / DONE / CANCELLED
)

@Entity(tableName = "bt_file", primaryKeys = ["taskId", "fileIndex"])
data class BtFileEntity(
    val taskId: String,
    val fileIndex: Int,
    val path: String,
    val size: Long,
    val selected: Boolean = true,
    val priority: Int = 2, // 0 skip, 1 low, 2 normal, 3 high
    val doneBytes: Long = 0
)

@Entity(tableName = "bt_peer")
data class BtPeerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: String,
    val addr: String,
    val client: String = "",
    val down: Long = 0,
    val up: Long = 0,
    val source: String = "Tracker",
    val progress: Float = 0f,
    val capturedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "media_item", indices = [androidx.room.Index("taskId"), androidx.room.Index("kind")])
data class MediaItemEntity(
    @PrimaryKey val id: String,
    val taskId: String? = null,
    val kind: String,
    val title: String,
    val path: String,
    val duration: Long = 0,
    val resolution: String = "",
    val coverPath: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val size: Long = 0,
    val mimeType: String = "",
    val isPrivate: Boolean = false,
    val favorite: Boolean = false
)

@Entity(tableName = "play_history")
data class PlayHistoryEntity(
    @PrimaryKey val mediaId: String,
    val positionMs: Long,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "search_source")
data class SearchSourceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: String, // WEB / BT / CLOUD / MEDIA
    val configJson: String,
    val enabled: Boolean = true,
    val sortOrder: Int = 0
)

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val keyword: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "search_favorite")
data class SearchFavoriteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String, // SOURCE / PAGE
    val name: String,
    val value: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "domain_rule")
data class DomainRuleEntity(
    @PrimaryKey val host: String,
    val action: String, // AUTO / MANUAL / SKIP
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "rss_feed")
data class RssFeedEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String = "",
    val enabled: Boolean = true,
    val rulesJson: String = "{}",
    val lastCheckAt: Long = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "rss_item")
data class RssItemEntity(
    @PrimaryKey val guid: String,
    val feedId: String,
    val title: String,
    val link: String,
    val magnet: String? = null,
    val size: Long = 0,
    val publishedAt: Long = 0,
    val added: Boolean = false
)

@Entity(tableName = "vault_entry")
data class VaultEntryEntity(
    @PrimaryKey val id: String,
    val encName: String,
    val origName: String,
    val size: Long,
    val addedAt: Long = System.currentTimeMillis(),
    val mimeType: String = "application/octet-stream",
    val chunkSize: Int = 4 * 1024 * 1024
)

@Entity(tableName = "vault_migration")
data class VaultMigrationEntity(
    @PrimaryKey val id: String,
    val entryId: String,
    val origPath: String,
    val phase: String, // ENCRYPTING / DONE / DECRYPTING
    val totalBytes: Long,
    val doneBytes: Long,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "usage_stat")
data class UsageStatEntity(
    @PrimaryKey val date: String, // yyyy-MM-dd
    val downBytes: Long = 0,
    val upBytes: Long = 0,
    val tasksCompleted: Int = 0
)

@Entity(tableName = "tag")
data class TagEntity(
    @PrimaryKey val name: String,
    val color: Long = 0xFF1565C0
)

@Entity(tableName = "bookmark")
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    val isNav: Boolean = false
)

@Entity(tableName = "browser_history")
data class BrowserHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    val visitedAt: Long = System.currentTimeMillis(),
    val incognito: Boolean = false
)

@Entity(tableName = "schedule_rule")
data class ScheduleRuleEntity(
    @PrimaryKey val id: String,
    val startMinute: Int,
    val endMinute: Int,
    val action: String, // START / PAUSE / LIMIT
    val speedBytes: Long = 0,
    val enabled: Boolean = true,
    val daysMask: Int = 0x7F,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "image_search_cache")
data class ImageSearchCacheEntity(
    @PrimaryKey val id: String,
    val imagePath: String,
    val fingerprint: String,
    val sourceUrl: String? = null,
    val resultJson: String,
    val uploaded: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "diagnostic_log")
data class DiagnosticEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val level: String,
    val message: String,
    val createdAt: Long = System.currentTimeMillis()
)
