package com.frscan.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        FolderEntity::class,
        DocumentEntity::class,
        PageEntity::class,
        PageOcrEntity::class,
        PageOcrFtsEntity::class,
        TagEntity::class,
        DocumentTagCrossRef::class
    ],
    version = 5,
    exportSchema = true
)
abstract class FrscanDatabase : RoomDatabase() {
    abstract fun folderDao(): FolderDao
    abstract fun documentDao(): DocumentDao
    abstract fun pageDao(): PageDao
    abstract fun pageOcrDao(): PageOcrDao
    abstract fun tagDao(): TagDao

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

        /** v1.10+: composite document indices, FTS4 offline OCR search index, and document tags. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_4_5_SQL.forEach { db.execSQL(it) }
            }
        }

        val MIGRATION_4_5_SQL = listOf(
            "CREATE INDEX IF NOT EXISTS `index_documents_deletedAt_isPinned_updatedAt` ON `documents` (`deletedAt`, `isPinned`, `updatedAt`)",
            "CREATE INDEX IF NOT EXISTS `index_documents_deletedAt_folderId_isPinned_updatedAt` ON `documents` (`deletedAt`, `folderId`, `isPinned`, `updatedAt`)",
            "CREATE TABLE IF NOT EXISTS `page_ocr` (`pageId` INTEGER NOT NULL, `documentId` INTEGER NOT NULL, `pageUpdatedAt` INTEGER NOT NULL, `rawText` TEXT NOT NULL, `normalizedText` TEXT NOT NULL, PRIMARY KEY(`pageId`), FOREIGN KEY(`pageId`) REFERENCES `pages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_page_ocr_documentId` ON `page_ocr` (`documentId`)",
            "CREATE VIRTUAL TABLE IF NOT EXISTS `page_ocr_fts` USING FTS4(`rawText` TEXT NOT NULL, `normalizedText` TEXT NOT NULL, content=`page_ocr`)",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_page_ocr_fts_BEFORE_UPDATE BEFORE UPDATE ON `page_ocr` BEGIN DELETE FROM `page_ocr_fts` WHERE `docid`=OLD.`rowid`; END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_page_ocr_fts_BEFORE_DELETE BEFORE DELETE ON `page_ocr` BEGIN DELETE FROM `page_ocr_fts` WHERE `docid`=OLD.`rowid`; END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_page_ocr_fts_AFTER_UPDATE AFTER UPDATE ON `page_ocr` BEGIN INSERT INTO `page_ocr_fts`(`docid`, `rawText`, `normalizedText`) VALUES (NEW.`rowid`, NEW.`rawText`, NEW.`normalizedText`); END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_page_ocr_fts_AFTER_INSERT AFTER INSERT ON `page_ocr` BEGIN INSERT INTO `page_ocr_fts`(`docid`, `rawText`, `normalizedText`) VALUES (NEW.`rowid`, NEW.`rawText`, NEW.`normalizedText`); END",
            "CREATE TABLE IF NOT EXISTS `tags` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `colorArgb` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_tags_name` ON `tags` (`name`)",
            "CREATE TABLE IF NOT EXISTS `document_tags` (`documentId` INTEGER NOT NULL, `tagId` INTEGER NOT NULL, PRIMARY KEY(`documentId`, `tagId`), FOREIGN KEY(`documentId`) REFERENCES `documents`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`tagId`) REFERENCES `tags`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_document_tags_tagId` ON `document_tags` (`tagId`)"
        )

        fun build(context: Context): FrscanDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                FrscanDatabase::class.java,
                "frscan.db"
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()
        }
    }
}
