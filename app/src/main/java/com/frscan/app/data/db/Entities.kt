package com.frscan.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val createdAt: Long
)

@Entity(
    tableName = "documents",
    foreignKeys = [
        ForeignKey(
            entity = FolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["folderId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [Index("folderId"), Index("updatedAt")]
)
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val folderId: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val isIdCard: Boolean = false,
    /** Pinned documents are listed first. */
    @ColumnInfo(defaultValue = "0")
    val isPinned: Boolean = false,
    /** Set when the document is in the trash (restorable for 30 days); null otherwise. */
    val deletedAt: Long? = null
)

@Entity(
    tableName = "pages",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["documentId", "pageIndex"])]
)
data class PageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val documentId: Long,
    val pageIndex: Int,
    val originalPath: String,
    val processedPath: String,
    val thumbPath: String,
    val filterType: String = "ORIGINAL",
    val rotationDegrees: Int = 0,
    val updatedAt: Long,
    /** Uncropped, unfiltered image kept by Auto-clean so the page can be restored (null otherwise). */
    val sourcePath: String? = null,
    /** Original imported PDF (content-addressed, shared) this page was rendered from. */
    val pdfSourcePath: String? = null,
    /** Zero-based page number inside [pdfSourcePath]. */
    val pdfPageIndex: Int? = null
)

data class DocumentWithMeta(
    val id: Long,
    val title: String,
    val folderId: Long?,
    val createdAt: Long,
    val updatedAt: Long,
    val isIdCard: Boolean,
    val pageCount: Int,
    val coverThumbPath: String?,
    val coverUpdatedAt: Long,
    val isPinned: Boolean = false,
    val deletedAt: Long? = null
)
