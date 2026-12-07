package com.frscan.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [FolderEntity::class, DocumentEntity::class, PageEntity::class],
    version = 2,
    exportSchema = true
)
abstract class FrscanDatabase : RoomDatabase() {
    abstract fun folderDao(): FolderDao
    abstract fun documentDao(): DocumentDao
    abstract fun pageDao(): PageDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS `index_pages_documentId`")
                db.execSQL("DROP INDEX IF EXISTS `index_pages_pageIndex`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pages_documentId_pageIndex` ON `pages` (`documentId`, `pageIndex`)"
                )
            }
        }

        fun build(context: Context): FrscanDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                FrscanDatabase::class.java,
                "frscan.db"
            )
                .addMigrations(MIGRATION_1_2)
                .build()
        }
    }
}
