package com.flowget.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        TaskEntity::class, ChunkEntity::class, BtFileEntity::class, BtPeerEntity::class,
        MediaItemEntity::class, PlayHistoryEntity::class, SearchSourceEntity::class,
        SearchHistoryEntity::class, SearchFavoriteEntity::class, DomainRuleEntity::class,
        RssFeedEntity::class, RssItemEntity::class, VaultEntryEntity::class, VaultMigrationEntity::class,
        UsageStatEntity::class, TagEntity::class, BookmarkEntity::class, BrowserHistoryEntity::class,
        ScheduleRuleEntity::class, ImageSearchCacheEntity::class, DiagnosticEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun chunkDao(): ChunkDao
    abstract fun btDao(): BtDao
    abstract fun mediaDao(): MediaDao
    abstract fun searchDao(): SearchDao
    abstract fun browserDao(): BrowserDao
    abstract fun rssDao(): RssDao
    abstract fun vaultDao(): VaultDao
    abstract fun statsDao(): StatsDao

    companion object {
        const val DB_NAME = "flowget.db"

        @Volatile private var instance: AppDatabase? = null
        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, DB_NAME)
                .addMigrations(MIGRATION_1_2)
                .allowMainThreadQueries()
                .build()
                .also { instance = it }
        }

        /**
         * 预留迁移样例：后续表结构变更必须提供 Migration，禁止 fallbackToDestructiveMigration。
         * 当前版本 v1 为基线；保留该迁移用于展示与测试迁移路径。
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE task ADD COLUMN isPrivate INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
