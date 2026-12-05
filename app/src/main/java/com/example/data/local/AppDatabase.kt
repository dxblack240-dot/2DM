package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaCategory

class LombangTypeConverters {
    @TypeConverter
    fun fromDownloadStatus(value: DownloadStatus): String = value.name

    @TypeConverter
    fun toDownloadStatus(value: String): DownloadStatus =
        runCatching { DownloadStatus.valueOf(value) }.getOrDefault(DownloadStatus.QUEUED)

    @TypeConverter
    fun fromMediaCategory(value: MediaCategory): String = value.name

    @TypeConverter
    fun toMediaCategory(value: String): MediaCategory =
        runCatching { MediaCategory.valueOf(value) }.getOrDefault(MediaCategory.OTHER)
}

@Database(
    entities = [
        DownloadEntity::class,
        MediaItemEntity::class,
        PlaylistEntity::class,
        PlaylistEntryEntity::class,
        BookmarkEntity::class,
        HistoryEntity::class,
        VaultFileEntity::class
    ],
    version = 1,
    exportSchema = false
)
@TypeConverters(LombangTypeConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun mediaLibraryDao(): MediaLibraryDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun browserDao(): BrowserDao
    abstract fun vaultDao(): VaultDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "lombang_unduhku.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
