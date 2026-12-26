package com.flowget.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(task: TaskEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAll(tasks: List<TaskEntity>)
    @Update suspend fun update(task: TaskEntity)
    @Query("SELECT * FROM task WHERE id = :id") suspend fun getById(id: String): TaskEntity?
    @Query("SELECT * FROM task WHERE id = :id") fun observeById(id: String): Flow<TaskEntity?>
    @Query("SELECT * FROM task ORDER BY CASE WHEN priority > 0 THEN 0 ELSE 1 END, queueOrder ASC, createdAt DESC") fun observeAll(): Flow<List<TaskEntity>>
    @Query("SELECT * FROM task WHERE status NOT IN ('DELETED') ORDER BY queueOrder ASC, createdAt ASC") suspend fun getAll(): List<TaskEntity>
    @Query("SELECT * FROM task WHERE status IN ('QUEUED','CONNECTING','DOWNLOADING','MERGING','VERIFYING','PAUSED') ORDER BY queueOrder ASC") suspend fun getUnfinished(): List<TaskEntity>
    @Query("SELECT * FROM task WHERE url = :url AND status != 'DELETED' LIMIT 1") suspend fun findByUrl(url: String): TaskEntity?
    @Query("SELECT * FROM task WHERE status IN ('QUEUED','DOWNLOADING','CONNECTING') ORDER BY CASE WHEN priority > 0 THEN 0 ELSE 1 END, queueOrder ASC") suspend fun getActive(): List<TaskEntity>
    @Query("DELETE FROM task WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM task") suspend fun deleteAll()
    @Query("SELECT COUNT(*) FROM task WHERE status = 'DOWNLOADING'") suspend fun countDownloading(): Int
    @Query("SELECT * FROM task WHERE name LIKE '%' || :q || '%' OR url LIKE '%' || :q || '%'") suspend fun search(q: String): List<TaskEntity>
}

@Dao
interface ChunkDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAll(chunks: List<ChunkEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(chunk: ChunkEntity)
    @Update suspend fun update(chunk: ChunkEntity)
    @Query("SELECT * FROM task_chunk WHERE taskId = :taskId ORDER BY chunkIndex ASC") suspend fun getByTask(taskId: String): List<ChunkEntity>
    @Query("SELECT * FROM task_chunk WHERE taskId = :taskId ORDER BY chunkIndex ASC") fun observeByTask(taskId: String): Flow<List<ChunkEntity>>
    @Query("DELETE FROM task_chunk WHERE taskId = :taskId") suspend fun deleteByTask(taskId: String)
    @Query("DELETE FROM task_chunk") suspend fun deleteAll()
}

@Dao
interface BtDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertFiles(files: List<BtFileEntity>)
    @Query("SELECT * FROM bt_file WHERE taskId = :taskId ORDER BY fileIndex ASC") suspend fun getFiles(taskId: String): List<BtFileEntity>
    @Query("SELECT * FROM bt_file WHERE taskId = :taskId ORDER BY fileIndex ASC") fun observeFiles(taskId: String): Flow<List<BtFileEntity>>
    @Query("UPDATE bt_file SET doneBytes = :done WHERE taskId = :taskId AND fileIndex = :index") suspend fun updateFileProgress(taskId: String, index: Int, done: Long)
    @Query("DELETE FROM bt_file WHERE taskId = :taskId") suspend fun deleteFiles(taskId: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertPeers(peers: List<BtPeerEntity>)
    @Query("SELECT * FROM bt_peer WHERE taskId = :taskId ORDER BY capturedAt DESC LIMIT 200") suspend fun getPeers(taskId: String): List<BtPeerEntity>
    @Query("SELECT * FROM bt_peer WHERE taskId = :taskId ORDER BY capturedAt DESC LIMIT 200") fun observePeers(taskId: String): Flow<List<BtPeerEntity>>
    @Query("DELETE FROM bt_peer WHERE taskId = :taskId") suspend fun deletePeers(taskId: String)
    @Query("DELETE FROM bt_peer WHERE capturedAt < :before") suspend fun cleanupPeers(before: Long)
}

@Dao
interface MediaDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(item: MediaItemEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAll(items: List<MediaItemEntity>)
    @Query("SELECT * FROM media_item WHERE isPrivate = 0 ORDER BY addedAt DESC") fun observeAll(): Flow<List<MediaItemEntity>>
    @Query("SELECT * FROM media_item WHERE id = :id") suspend fun getById(id: String): MediaItemEntity?
    @Query("SELECT * FROM media_item WHERE taskId = :taskId") suspend fun getByTask(taskId: String): List<MediaItemEntity>
    @Query("SELECT * FROM media_item WHERE taskId = :taskId LIMIT 1") suspend fun getFirstByTask(taskId: String): MediaItemEntity?
    @Query("UPDATE media_item SET favorite = :fav WHERE id = :id") suspend fun setFavorite(id: String, fav: Boolean)
    @Query("DELETE FROM media_item WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM media_item WHERE path = :path") suspend fun deleteByPath(path: String)
    @Query("DELETE FROM media_item WHERE path = :path OR path LIKE :path || '/%'") suspend fun deleteByPathTree(path: String)
    @Query("SELECT * FROM media_item WHERE path = :path LIMIT 1") suspend fun getByPath(path: String): MediaItemEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveHistory(history: PlayHistoryEntity)
    @Query("SELECT * FROM play_history WHERE mediaId = :id") suspend fun getHistory(id: String): PlayHistoryEntity?
    @Query("SELECT * FROM play_history ORDER BY updatedAt DESC LIMIT 100") fun observeHistory(): Flow<List<PlayHistoryEntity>>
    @Query("DELETE FROM play_history") suspend fun clearHistory()
    @Query("SELECT COUNT(*) FROM media_item") suspend fun count(): Int
}

@Dao
interface SearchDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertSource(source: SearchSourceEntity)
    @Query("SELECT * FROM search_source ORDER BY sortOrder ASC, name ASC") fun observeSources(): Flow<List<SearchSourceEntity>>
    @Query("SELECT * FROM search_source WHERE enabled = 1 ORDER BY sortOrder ASC") suspend fun getEnabledSources(): List<SearchSourceEntity>
    @Query("SELECT * FROM search_source WHERE id = :id") suspend fun getSource(id: String): SearchSourceEntity?
    @Query("DELETE FROM search_source WHERE id = :id") suspend fun deleteSource(id: String)

    @Insert suspend fun addHistory(history: SearchHistoryEntity): Long
    @Query("DELETE FROM search_history WHERE keyword = :keyword COLLATE NOCASE") suspend fun deleteHistoryByKeyword(keyword: String)
    @Query("SELECT * FROM search_history WHERE id IN (SELECT MAX(id) FROM search_history GROUP BY keyword COLLATE NOCASE) ORDER BY createdAt DESC LIMIT 100") fun observeHistory(): Flow<List<SearchHistoryEntity>>
    @Query("DELETE FROM search_history") suspend fun clearHistory()

    @Insert suspend fun addFavorite(fav: SearchFavoriteEntity): Long
    @Query("SELECT * FROM search_favorite ORDER BY createdAt DESC") fun observeFavorites(): Flow<List<SearchFavoriteEntity>>
    @Query("DELETE FROM search_favorite WHERE id = :id") suspend fun deleteFavorite(id: Long)
}

@Dao
interface BrowserDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertRule(rule: DomainRuleEntity)
    @Query("SELECT * FROM domain_rule ORDER BY host ASC") fun observeRules(): Flow<List<DomainRuleEntity>>
    @Query("SELECT * FROM domain_rule WHERE host = :host") suspend fun getRule(host: String): DomainRuleEntity?
    @Query("DELETE FROM domain_rule WHERE host = :host") suspend fun deleteRule(host: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertBookmark(bookmark: BookmarkEntity): Long
    @Query("SELECT * FROM bookmark ORDER BY createdAt DESC") fun observeBookmarks(): Flow<List<BookmarkEntity>>
    @Query("DELETE FROM bookmark WHERE id = :id") suspend fun deleteBookmark(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertHistory(history: BrowserHistoryEntity)
    @Query("SELECT * FROM browser_history WHERE incognito = 0 ORDER BY visitedAt DESC LIMIT 300") fun observeHistory(): Flow<List<BrowserHistoryEntity>>
    @Query("DELETE FROM browser_history WHERE incognito = 0") suspend fun clearHistory()
    @Query("DELETE FROM browser_history WHERE incognito = 1") suspend fun clearIncognitoHistory()
}

@Dao
interface RssDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertFeed(feed: RssFeedEntity)
    @Query("SELECT * FROM rss_feed ORDER BY createdAt DESC") fun observeFeeds(): Flow<List<RssFeedEntity>>
    @Query("SELECT * FROM rss_feed WHERE enabled = 1") suspend fun getEnabledFeeds(): List<RssFeedEntity>
    @Query("SELECT * FROM rss_feed WHERE id = :id") suspend fun getFeed(id: String): RssFeedEntity?
    @Query("DELETE FROM rss_feed WHERE id = :id") suspend fun deleteFeed(id: String)
    @Query("UPDATE rss_feed SET lastCheckAt = :at WHERE id = :id") suspend fun updateLastCheck(id: String, at: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertItems(items: List<RssItemEntity>)
    @Query("SELECT * FROM rss_item WHERE feedId = :feedId ORDER BY publishedAt DESC LIMIT 200") fun observeItems(feedId: String): Flow<List<RssItemEntity>>
    @Query("UPDATE rss_item SET added = 1 WHERE guid = :guid") suspend fun markItemAdded(guid: String)
    @Query("SELECT guid FROM rss_item WHERE feedId = :feedId AND added = 1") suspend fun getAddedGuids(feedId: String): List<String>
}

@Dao
interface VaultDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertEntry(entry: VaultEntryEntity)
    @Query("SELECT * FROM vault_entry ORDER BY addedAt DESC") fun observeEntries(): Flow<List<VaultEntryEntity>>
    @Query("SELECT * FROM vault_entry WHERE id = :id") suspend fun getEntry(id: String): VaultEntryEntity?
    @Query("DELETE FROM vault_entry WHERE id = :id") suspend fun deleteEntry(id: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertMigration(m: VaultMigrationEntity)
    @Query("SELECT * FROM vault_migration") suspend fun getMigrations(): List<VaultMigrationEntity>
    @Query("DELETE FROM vault_migration WHERE entryId = :entryId") suspend fun deleteMigration(entryId: String)
}

@Dao
interface StatsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertUsage(stat: UsageStatEntity)
    @Query("SELECT * FROM usage_stat WHERE date = :date") suspend fun getUsage(date: String): UsageStatEntity?
    @Query("SELECT * FROM usage_stat ORDER BY date DESC LIMIT 60") fun observeUsage(): Flow<List<UsageStatEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertTag(tag: TagEntity)
    @Query("SELECT * FROM tag") fun observeTags(): Flow<List<TagEntity>>
    @Query("DELETE FROM tag WHERE name = :name") suspend fun deleteTag(name: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertSchedule(rule: ScheduleRuleEntity)
    @Query("SELECT * FROM schedule_rule ORDER BY startMinute ASC") fun observeSchedules(): Flow<List<ScheduleRuleEntity>>
    @Query("DELETE FROM schedule_rule WHERE id = :id") suspend fun deleteSchedule(id: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertImageCache(cache: ImageSearchCacheEntity)
    @Query("SELECT * FROM image_search_cache ORDER BY createdAt DESC LIMIT 50") fun observeImageCache(): Flow<List<ImageSearchCacheEntity>>
    @Query("DELETE FROM image_search_cache") suspend fun clearImageCache()
    @Query("DELETE FROM image_search_cache WHERE createdAt < :cutoff") suspend fun deleteImageCacheBefore(cutoff: Long)
    @Insert suspend fun addDiagnostic(d: DiagnosticEntity)
    @Query("SELECT * FROM diagnostic_log ORDER BY createdAt DESC LIMIT 500") suspend fun getDiagnostics(): List<DiagnosticEntity>
    @Query("DELETE FROM diagnostic_log") suspend fun clearDiagnostics()
}
