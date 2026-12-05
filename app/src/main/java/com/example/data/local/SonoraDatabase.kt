package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        LikedTrackEntity::class,
        ListenHistoryEntity::class,
        LocalPlaylistEntity::class,
        PlaylistTrackEntity::class,
        SubscribedArtistEntity::class,
        SubscriptionGroupEntity::class,
        BookmarkedPlaylistEntity::class,
        LocalAudioTrackEntity::class,
        SearchHistoryEntity::class,
        DownloadedTrackEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class SonoraDatabase : RoomDatabase() {
    abstract fun sonoraDao(): SonoraDao

    companion object {
        @Volatile
        private var INSTANCE: SonoraDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `downloaded_tracks` (
                        `trackId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `artistId` TEXT NOT NULL,
                        `artistName` TEXT NOT NULL,
                        `artistHandle` TEXT NOT NULL,
                        `artworkUrl` TEXT,
                        `localArtworkPath` TEXT,
                        `localAudioPath` TEXT NOT NULL,
                        `fileSizeBytes` INTEGER NOT NULL,
                        `durationSeconds` INTEGER NOT NULL,
                        `genre` TEXT NOT NULL,
                        `playCount` INTEGER NOT NULL,
                        `source` TEXT NOT NULL,
                        `downloadedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`trackId`)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): SonoraDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SonoraDatabase::class.java,
                    "sonora_music_db"
                ).addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
