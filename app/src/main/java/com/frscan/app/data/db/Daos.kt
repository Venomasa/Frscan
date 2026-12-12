package com.frscan.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders ORDER BY createdAt ASC")
    suspend fun getAll(): List<FolderEntity>

    @Insert
    suspend fun insert(folder: FolderEntity): Long

    @Query("UPDATE folders SET name = :name WHERE id = :folderId")
    suspend fun rename(folderId: Long, name: String)

    @Query("DELETE FROM folders WHERE id = :folderId")
    suspend fun deleteById(folderId: Long)
}

@Dao
interface DocumentDao {
    @Query(
        """
        SELECT d.id, d.title, d.folderId, d.createdAt, d.updatedAt, d.isIdCard, d.isPinned, d.deletedAt,
            (SELECT COUNT(*) FROM pages p WHERE p.documentId = d.id) AS pageCount,
            (SELECT p.thumbPath FROM pages p WHERE p.documentId = d.id ORDER BY p.pageIndex ASC LIMIT 1) AS coverThumbPath,
            COALESCE((SELECT p.updatedAt FROM pages p WHERE p.documentId = d.id ORDER BY p.pageIndex ASC LIMIT 1), d.updatedAt) AS coverUpdatedAt
        FROM documents d
        WHERE d.deletedAt IS NULL
          AND (:folderId IS NULL OR d.folderId = :folderId)
          AND (:query = '' OR d.title LIKE '%' || :query || '%' ESCAPE '\')
        ORDER BY d.isPinned DESC, d.updatedAt DESC
        """
    )
    fun observeDocuments(folderId: Long?, query: String): Flow<List<DocumentWithMeta>>

    @Query(
        """
        SELECT d.id, d.title, d.folderId, d.createdAt, d.updatedAt, d.isIdCard, d.isPinned, d.deletedAt,
            (SELECT COUNT(*) FROM pages p WHERE p.documentId = d.id) AS pageCount,
            (SELECT p.thumbPath FROM pages p WHERE p.documentId = d.id ORDER BY p.pageIndex ASC LIMIT 1) AS coverThumbPath,
            COALESCE((SELECT p.updatedAt FROM pages p WHERE p.documentId = d.id ORDER BY p.pageIndex ASC LIMIT 1), d.updatedAt) AS coverUpdatedAt
        FROM documents d
        WHERE d.deletedAt IS NOT NULL
        ORDER BY d.deletedAt DESC
        """
    )
    fun observeTrash(): Flow<List<DocumentWithMeta>>

    @Query("SELECT id FROM documents WHERE deletedAt IS NOT NULL")
    suspend fun getTrashIds(): List<Long>

    @Query("SELECT id FROM documents WHERE deletedAt IS NOT NULL AND deletedAt < :cutoff")
    suspend fun getTrashIdsOlderThan(cutoff: Long): List<Long>

    @Query("UPDATE documents SET deletedAt = :deletedAt WHERE id = :docId")
    suspend fun setDeletedAt(docId: Long, deletedAt: Long?)

    @Query("UPDATE documents SET isPinned = :pinned WHERE id = :docId")
    suspend fun setPinned(docId: Long, pinned: Boolean)

    /** Most recently changed documents outside the trash (home screen widget). */
    @Query("SELECT * FROM documents WHERE deletedAt IS NULL ORDER BY isPinned DESC, updatedAt DESC LIMIT :limit")
    suspend fun getRecent(limit: Int): List<DocumentEntity>

    /** Emits whenever any document changes, for refreshing the widget. */
    @Query("SELECT COUNT(*) || ':' || COALESCE(MAX(updatedAt), 0) || ':' || COALESCE(SUM(isPinned), 0) || ':' || COALESCE(SUM(deletedAt IS NOT NULL), 0) FROM documents")
    fun observeChangeToken(): Flow<String>

    @Query("SELECT * FROM documents WHERE deletedAt IS NULL ORDER BY createdAt ASC")
    suspend fun getAllActive(): List<DocumentEntity>

    /** Documents ever kept, trash included (numbers new documents for name templates). */
    @Query("SELECT COUNT(*) FROM documents")
    suspend fun countAll(): Int

    @Query("SELECT id FROM documents")
    suspend fun getAllDocumentIds(): List<Long>

    @Query("SELECT * FROM documents WHERE id = :docId LIMIT 1")
    fun observeById(docId: Long): Flow<DocumentEntity?>

    @Query("SELECT * FROM documents WHERE id = :docId LIMIT 1")
    suspend fun getById(docId: Long): DocumentEntity?

    @Insert
    suspend fun insert(document: DocumentEntity): Long

    @Query("UPDATE documents SET title = :title, updatedAt = :updatedAt WHERE id = :docId")
    suspend fun rename(docId: Long, title: String, updatedAt: Long)

    /** Filing a document is not an edit: its "last modified" time and sort position stay. */
    @Query("UPDATE documents SET folderId = :folderId WHERE id = :docId")
    suspend fun moveToFolder(docId: Long, folderId: Long?)

    @Query("UPDATE documents SET updatedAt = :updatedAt WHERE id = :docId")
    suspend fun touch(docId: Long, updatedAt: Long)

    @Query("DELETE FROM documents WHERE id = :docId")
    suspend fun deleteById(docId: Long)
}

@Dao
interface PageDao {
    @Query("SELECT * FROM pages WHERE documentId = :docId ORDER BY pageIndex ASC")
    fun observePages(docId: Long): Flow<List<PageEntity>>

    @Query("SELECT * FROM pages WHERE documentId = :docId ORDER BY pageIndex ASC")
    suspend fun getPages(docId: Long): List<PageEntity>

    @Query("SELECT * FROM pages WHERE id = :pageId LIMIT 1")
    suspend fun getById(pageId: Long): PageEntity?

    @Query("SELECT COALESCE(MAX(pageIndex), -1) FROM pages WHERE documentId = :docId")
    suspend fun getMaxPageIndex(docId: Long): Int

    @Insert
    suspend fun insert(page: PageEntity): Long

    @Insert
    suspend fun insertAll(pages: List<PageEntity>): List<Long>

    @Update
    suspend fun update(page: PageEntity)

    @Query("UPDATE pages SET pageIndex = pageIndex + 1 WHERE documentId = :docId AND pageIndex > :afterIndex")
    suspend fun shiftIndicesAfter(docId: Long, afterIndex: Int)

    @Transaction
    suspend fun appendPages(docId: Long, pages: List<PageEntity>): List<Long> {
        if (pages.isEmpty()) return emptyList()
        var nextIndex = getMaxPageIndex(docId) + 1
        val indexed = pages.map { page -> page.copy(pageIndex = nextIndex++) }
        return insertAll(indexed)
    }

    @Transaction
    suspend fun insertPageAfter(docId: Long, afterIndex: Int, newPage: PageEntity): Long {
        shiftIndicesAfter(docId, afterIndex)
        return insert(newPage)
    }

    @Transaction
    suspend fun replaceAndInsertSplitPage(
        originalPageId: Long,
        updatedAt: Long,
        secondPageTemplate: PageEntity
    ): Boolean {
        val current = getById(originalPageId) ?: return false
        // The first half is a new image: it no longer matches the Auto-clean source or the PDF page
        update(
            current.copy(
                rotationDegrees = 0,
                updatedAt = updatedAt,
                sourcePath = null,
                pdfSourcePath = null,
                pdfPageIndex = null
            )
        )
        shiftIndicesAfter(current.documentId, current.pageIndex)
        insert(secondPageTemplate.copy(pageIndex = current.pageIndex + 1, updatedAt = updatedAt))
        return true
    }

    @Query("SELECT DISTINCT pdfSourcePath FROM pages WHERE pdfSourcePath IS NOT NULL")
    suspend fun getReferencedPdfSources(): List<String>

    @Query("SELECT sourcePath FROM pages WHERE sourcePath IS NOT NULL")
    suspend fun getKeptSourcePaths(): List<String>

    @Query("UPDATE pages SET sourcePath = NULL WHERE sourcePath IS NOT NULL")
    suspend fun clearAllSourcePaths(): Int

    @Query("DELETE FROM pages WHERE id = :pageId")
    suspend fun deleteById(pageId: Long)

    @Query("UPDATE pages SET pageIndex = :newIndex WHERE id = :pageId")
    suspend fun updatePageIndex(pageId: Long, newIndex: Int)

    @Transaction
    suspend fun deleteAndCompact(docId: Long, pageId: Long) {
        deleteById(pageId)
        val remaining = getPages(docId)
        remaining.forEachIndexed { idx, page ->
            if (page.pageIndex != idx) {
                updatePageIndex(page.id, idx)
            }
        }
    }

    @Transaction
    suspend fun swapPages(docId: Long, indexA: Int, indexB: Int) {
        val pages = getPages(docId)
        val first = pages.getOrNull(indexA) ?: return
        val second = pages.getOrNull(indexB) ?: return
        if (first.id == second.id) return
        if (first.pageIndex == second.pageIndex) {
            pages.forEachIndexed { idx, p -> updatePageIndex(p.id, idx) }
            updatePageIndex(first.id, indexB)
            updatePageIndex(second.id, indexA)
        } else {
            updatePageIndex(first.id, second.pageIndex)
            updatePageIndex(second.id, first.pageIndex)
        }
    }
}
