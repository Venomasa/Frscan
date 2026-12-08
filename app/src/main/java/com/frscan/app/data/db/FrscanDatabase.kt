package com.frscan.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [FolderEntity::class, DocumentEntity::class, PageEntity::class],
    version = 4,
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

        /** v1.6: Auto-clean source image + original PDF page reference for vector export. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_2_3_SQL.forEach { db.execSQL(it) }
            }
        }

        val MIGRATION_2_3_SQL = listOf(
            "ALTER TABLE `pages` ADD COLUMN `sourcePath` TEXT",
            "ALTER TABLE `pages` ADD COLUMN `pdfSourcePath` TEXT",
            "ALTER TABLE `pages` ADD COLUMN `pdfPageIndex` INTEGER"
        )

        /** v1.7: pinned documents and the trash (soft delete, restorable for 30 days). */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_3_4_SQL.forEach { db.execSQL(it) }
            }
        }

        val MIGRATION_3_4_SQL = listOf(
            "ALTER TABLE `documents` ADD COLUMN `isPinned` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `documents` ADD COLUMN `deletedAt` INTEGER"
        )

        fun build(context: Context): FrscanDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                FrscanDatabase::class.java,
                "frscan.db"
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
        }
    }
}
