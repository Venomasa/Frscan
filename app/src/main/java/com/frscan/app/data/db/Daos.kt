package com.frscan.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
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
          AND (:tagId IS NULL OR EXISTS (SELECT 1 FROM document_tags dt WHERE dt.documentId = d.id AND dt.tagId = :tagId))
          AND (:query = '' OR d.title LIKE '%' || :query || '%' ESCAPE '\')
        ORDER BY d.isPinned DESC, d.updatedAt DESC
        """
    )
    fun observeDocuments(folderId: Long?, query: String, tagId: Long? = null): Flow<List<DocumentWithMeta>>

    @Query(
        """
        SELECT d.id, d.title, d.folderId, d.createdAt, d.updatedAt, d.isIdCard, d.isPinned, d.deletedAt,
            (SELECT COUNT(*) FROM pages p WHERE p.documentId = d.id) AS pageCount,
            (SELECT p.thumbPath FROM pages p WHERE p.documentId = d.id ORDER BY p.pageIndex ASC LIMIT 1) AS coverThumbPath,
            COALESCE((SELECT p.updatedAt FROM pages p WHERE p.documentId = d.id ORDER BY p.pageIndex ASC LIMIT 1), d.updatedAt) AS coverUpdatedAt
        FROM documents d
        WHERE d.deletedAt IS NULL
          AND (:folderId IS NULL OR d.folderId = :folderId)
          AND (:tagId IS NULL OR EXISTS (SELECT 1 FROM document_tags dt WHERE dt.documentId = d.id AND dt.tagId = :tagId))
          AND (
              d.title LIKE '%' || :query || '%' ESCAPE '\'
              OR d.id IN (
                  SELECT o.documentId FROM page_ocr o
                  JOIN page_ocr_fts ON o.rowid = page_ocr_fts.docid
                  WHERE page_ocr_fts MATCH :ftsQuery
              )
          )
        ORDER BY d.isPinned DESC, d.updatedAt DESC
        """
    )
    fun observeDocumentsWithOcr(
        folderId: Long?,
        query: String,
        ftsQuery: String,
        tagId: Long? = null
    ): Flow<List<DocumentWithMeta>>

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

    /** Emits whenever the widget's top-3 recent active documents change (including pin swaps or renames). */
    @Query(
        """
        SELECT COALESCE(GROUP_CONCAT(id || ':' || title || ':' || updatedAt || ':' || isPinned, '|'), '')
        FROM (SELECT id, title, updatedAt, isPinned FROM documents WHERE deletedAt IS NULL ORDER BY isPinned DESC, updatedAt DESC LIMIT 3)
        """
    )
    fun observeChangeToken(): Flow<String>

    /** Snapshot fingerprint of active documents/pages used to skip unchanged automatic backups. */
    @Query(
        """
        SELECT (SELECT COUNT(*) FROM documents WHERE deletedAt IS NULL) || ':' ||
               COALESCE((SELECT MAX(updatedAt) FROM documents WHERE deletedAt IS NULL), 0) || ':' ||
               (SELECT COUNT(*) FROM pages p JOIN documents d ON p.documentId = d.id WHERE d.deletedAt IS NULL)
        """
    )
    suspend fun getLibrarySnapshotToken(): String

    @Query("SELECT COUNT(*) FROM documents WHERE deletedAt IS NULL")
    fun observeActiveCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM documents WHERE deletedAt IS NULL")
    suspend fun countActive(): Int

    @Query("SELECT * FROM documents WHERE deletedAt IS NULL ORDER BY createdAt ASC")
    suspend fun getAllActive(): List<DocumentEntity>

    /** Documents ever kept, trash included (numbers new documents for name templates). */
    @Query("SELECT COUNT(*) FROM documents")
    suspend fun countAll(): Int

    @Query("SELECT id FROM documents")
    suspend fun getAllDocumentIds(): List<Long>

    @Query("SELECT * FROM documents WHERE id = :docId AND deletedAt IS NULL LIMIT 1")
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
    suspend fun replaceAndInsertSplitPage(
        originalPageId: Long,
        updatedAt: Long,
        secondPageTemplate: PageEntity,
        firstProcessedPath: String? = null
    ): Boolean {
        val current = getById(originalPageId) ?: return false
        // The first half is a new image: it no longer matches the Auto-clean source or the PDF page
        update(
            current.copy(
                processedPath = firstProcessedPath ?: current.processedPath,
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

    @Query("UPDATE pages SET pdfSourcePath = NULL, pdfPageIndex = NULL WHERE documentId = :docId AND pdfSourcePath = :pdfSourcePath")
    suspend fun unlinkPdfSourceInDocument(docId: Long, pdfSourcePath: String): Int

    @Query("SELECT DISTINCT pdfSourcePath FROM pages WHERE pdfSourcePath IS NOT NULL")
    suspend fun getReferencedPdfSources(): List<String>

    @Query("SELECT sourcePath FROM pages WHERE sourcePath IS NOT NULL")
    suspend fun getKeptSourcePaths(): List<String>

    @Query("UPDATE pages SET sourcePath = NULL WHERE sourcePath IS NOT NULL")
    suspend fun clearAllSourcePaths(): Int

    @Query("DELETE FROM pages WHERE id = :pageId")
    suspend fun deleteById(pageId: Long)

    @Query("DELETE FROM pages WHERE documentId = :docId AND id IN (:pageIds)")
    suspend fun deleteByIds(docId: Long, pageIds: Collection<Long>)

    @Query("UPDATE pages SET pageIndex = :newIndex WHERE id = :pageId")
    suspend fun updatePageIndex(pageId: Long, newIndex: Int)

    @Query("UPDATE pages SET pageIndex = pageIndex - 1 WHERE documentId = :docId AND pageIndex > :deletedIndex")
    suspend fun compactIndicesAfter(docId: Long, deletedIndex: Int)

    @Transaction
    suspend fun deleteAndCompact(docId: Long, pageId: Long) {
        val target = getById(pageId) ?: return
        deleteById(pageId)
        compactIndicesAfter(docId, target.pageIndex)
    }

    @Transaction
    suspend fun deletePagesAndCompact(docId: Long, pageIds: Collection<Long>) {
        if (pageIds.isEmpty()) return
        deleteByIds(docId, pageIds)
        val remaining = getPages(docId)
        remaining.forEachIndexed { idx, page ->
            if (page.pageIndex != idx) updatePageIndex(page.id, idx)
        }
    }

    @Transaction
    suspend fun reorderPages(docId: Long, orderedPageIds: List<Long>) {
        val current = getPages(docId)
        val byId = current.associateBy { it.id }
        val seen = HashSet<Long>(orderedPageIds.size)
        var idx = 0
        for (id in orderedPageIds) {
            val p = byId[id] ?: continue
            if (seen.add(id)) {
                if (p.pageIndex != idx) updatePageIndex(id, idx)
                idx++
            }
        }
        for (p in current) {
            if (seen.add(p.id)) {
                if (p.pageIndex != idx) updatePageIndex(p.id, idx)
                idx++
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

@Dao
interface PageOcrDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: PageOcrEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<PageOcrEntity>)

    @Query("SELECT * FROM page_ocr WHERE pageId = :pageId LIMIT 1")
    suspend fun getForPage(pageId: Long): PageOcrEntity?

    @Query("SELECT * FROM page_ocr WHERE documentId = :docId")
    suspend fun getForDocument(docId: Long): List<PageOcrEntity>

    @Query("DELETE FROM page_ocr WHERE pageId = :pageId")
    suspend fun deleteForPage(pageId: Long)

    @Query(
        """
        SELECT o.documentId AS documentId, MIN(p.pageIndex) AS pageIndex
        FROM page_ocr o
        JOIN page_ocr_fts ON o.rowid = page_ocr_fts.docid
        JOIN pages p ON p.id = o.pageId
        WHERE page_ocr_fts MATCH :ftsQuery
        GROUP BY o.documentId
        """
    )
    suspend fun findFirstMatchingPages(ftsQuery: String): List<OcrSearchHit>
}

@Dao
interface TagDao {
    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAll(): List<TagEntity>

    @Query("SELECT * FROM tags WHERE LOWER(name) = LOWER(:name) LIMIT 1")
    suspend fun findByName(name: String): TagEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(tag: TagEntity): Long

    @Query("UPDATE tags SET name = :name WHERE id = :tagId")
    suspend fun rename(tagId: Long, name: String)

    @Query("DELETE FROM tags WHERE id = :tagId")
    suspend fun deleteById(tagId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addToDocument(ref: DocumentTagCrossRef)

    @Query("DELETE FROM document_tags WHERE documentId = :docId AND tagId = :tagId")
    suspend fun removeFromDocument(docId: Long, tagId: Long)

    @Query(
        """
        SELECT t.* FROM tags t
        JOIN document_tags dt ON dt.tagId = t.id
        WHERE dt.documentId = :docId
        ORDER BY t.name COLLATE NOCASE ASC
        """
    )
    fun observeTagsForDocument(docId: Long): Flow<List<TagEntity>>

    @Query("SELECT * FROM document_tags")
    fun observeAllCrossRefs(): Flow<List<DocumentTagCrossRef>>

    @Query("SELECT * FROM document_tags")
    suspend fun getAllCrossRefs(): List<DocumentTagCrossRef>
}
