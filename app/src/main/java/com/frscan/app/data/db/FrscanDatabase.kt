package com.frscan.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [FolderEntity::class, DocumentEntity::class, PageEntity::class],
    version = 1,
    exportSchema = true
)
abstract class FrscanDatabase : RoomDatabase() {
    abstract fun folderDao(): FolderDao
    abstract fun documentDao(): DocumentDao
    abstract fun pageDao(): PageDao

    companion object {
        fun build(context: Context): FrscanDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                FrscanDatabase::class.java,
                "frscan.db"
            ).build()
        }
    }
}
