package com.frscan.app.data.repository

import android.net.Uri
import androidx.room.withTransaction
import com.frscan.app.data.db.DocumentEntity
import com.frscan.app.data.db.DocumentWithMeta
import com.frscan.app.data.db.FolderEntity
import com.frscan.app.data.db.FrscanDatabase
import com.frscan.app.data.db.PageEntity
import com.frscan.app.data.storage.ImportProgress
import com.frscan.app.data.storage.ImportProgressListener
import com.frscan.app.data.storage.ImportStage
import com.frscan.app.data.storage.LeadPageProgress
import com.frscan.app.data.storage.PageFileSet
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.data.storage.StorageStats
import com.frscan.app.engine.DewarpField
import com.frscan.app.engine.DocumentNamer
import com.frscan.app.engine.EraseStroke
import com.frscan.app.engine.IdCardComposer
import com.frscan.app.engine.Markup
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.NormalizedRect
import com.frscan.app.engine.PageFilterType
import com.frscan.app.engine.PageOrientationCorrector
import com.frscan.app.engine.PdfImportEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReferenceArray

/** Result of creating a document from scanner/gallery URIs. */
data class ImportOutcome(
    val docId: Long,
    /** Pages turned by the orientation auto-fix at import (undoable). */
    val autoRotatedPageIds: List<Long> = emptyList()
)

data class AppendOutcome(
    val addedPages: Int,
    val autoRotatedPageIds: List<Long> = emptyList()
)

data class PdfImportSummary(
    val docId: Long,
    val importedPages: Int,
    val totalPages: Int,
    val wasTruncated: Boolean
)

class DocumentRepository(
    private val db: FrscanDatabase,
    private val storage: ScanFileStorage,
    private val orientationCorrector: PageOrientationCorrector? = null
) {
    companion object {
        fun escapeSqlLikeQuery(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return trimmed
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_")
        }

        fun normalizeRotation(currentDegrees: Int, deltaDegrees: Int): Int {
            return ((currentDegrees + deltaDegrees) % 360 + 360) % 360
        }

        /** Documents stay in the trash this long before they are deleted for good. */
        const val TRASH_RETENTION_MS = 30L * 24L * 60L * 60L * 1000L

        /** Whole days left before a trashed document is deleted (pure, unit-tested). */
        fun trashDaysLeft(deletedAt: Long, now: Long, retentionMs: Long = TRASH_RETENTION_MS): Int {
            val remaining = deletedAt + retentionMs - now
            if (remaining <= 0L) return 0
            val day = 24L * 60L * 60L * 1000L
            return ((remaining + day - 1) / day).toInt()
        }
    }

    private val folderDao = db.folderDao()
    private val documentDao = db.documentDao()
    private val pageDao = db.pageDao()

    fun observeFolders(): Flow<List<FolderEntity>> = folderDao.observeAll()

    fun observeDocuments(folderId: Long?, query: String): Flow<List<DocumentWithMeta>> {
        return documentDao.observeDocuments(folderId, escapeSqlLikeQuery(query))
    }

    fun observeTrash(): Flow<List<DocumentWithMeta>> = documentDao.observeTrash()

    /** The name for a new document from the user's template, or [fallback] without one. */
    suspend fun newDocumentTitle(template: String, fallback: String): String {
        if (template.isBlank()) return fallback
        val number = withContext(Dispatchers.IO) { runCatching { documentDao.countAll() }.getOrDefault(0) } + 1
        return DocumentNamer.format(template, System.currentTimeMillis(), number) ?: fallback
    }

    fun observeDocument(docId: Long): Flow<DocumentEntity?> = documentDao.observeById(docId)

    fun observePages(docId: Long): Flow<List<PageEntity>> = pageDao.observePages(docId)

    suspend fun getDocument(docId: Long): DocumentEntity? = withContext(Dispatchers.IO) {
        documentDao.getById(docId)
    }

    suspend fun getPages(docId: Long): List<PageEntity> = withContext(Dispatchers.IO) {
        pageDao.getPages(docId)
    }

    suspend fun createFolder(name: String): Long? = withContext(Dispatchers.IO) {
        val cleaned = name.trim()
        if (cleaned.isEmpty()) return@withContext null
        folderDao.insert(FolderEntity(name = cleaned, createdAt = System.currentTimeMillis()))
    }

    suspend fun renameFolder(folderId: Long, newName: String) = withContext(Dispatchers.IO) {
        val cleaned = newName.trim()
        if (cleaned.isEmpty()) return@withContext
        folderDao.rename(folderId, cleaned)
    }

    suspend fun deleteFolder(folderId: Long) = withContext(Dispatchers.IO) {
        folderDao.deleteById(folderId)
    }

    private suspend fun rollbackDocument(docId: Long) {
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { documentDao.deleteById(docId) }
            runCatching { storage.deleteDocumentFiles(docId) }
        }
    }

    suspend fun createDocumentFromUris(
        title: String,
        uris: List<Uri>,
        folderId: Long? = null,
        isIdCard: Boolean = false,
        autoEnhance: Boolean = false,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false,
        detectOrientation: Boolean = false,
        progress: ImportProgressListener? = null
    ): ImportOutcome? = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext null
        val now = System.currentTimeMillis()
        val docId = documentDao.insert(
            DocumentEntity(
                title = title.trim().ifEmpty { "Scan" },
                folderId = folderId,
                createdAt = now,
                updatedAt = now,
                isIdCard = isIdCard
            )
        )

        try {
            val pages = mutableListOf<PageEntity>()
            val imported = withOrientationSession(detectOrientation) { session ->
                importPhotoPages(docId, uris, autoEnhance, applyExif, lockPortrait, session, progress)
            }
            for (files in imported) {
                if (files != null) {
                    pages += PageEntity(
                        documentId = docId,
                        pageIndex = pages.size,
                        originalPath = files.originalPath,
                        processedPath = files.processedPath,
                        thumbPath = files.thumbPath,
                        filterType = files.appliedFilter.name,
                        rotationDegrees = files.rotationDegrees,
                        updatedAt = now,
                        sourcePath = files.sourcePath
                    )
                }
            }

            if (pages.isEmpty()) {
                rollbackDocument(docId)
                return@withContext null
            }

            val ids = pageDao.insertAll(pages)
            ImportOutcome(docId = docId, autoRotatedPageIds = rotatedIds(pages, ids))
        } catch (t: Throwable) {
            rollbackDocument(docId)
            throw t
        }
    }

    private inline fun <T> withOrientationSession(
        enabled: Boolean,
        block: (PageOrientationCorrector.OrientationSession?) -> T
    ): T {
        val session = if (enabled) orientationCorrector?.openSession() else null
        try {
            return block(session)
        } finally {
            session?.close()
        }
    }

    /**
     * Imports photo pages, several at a time when the device has the memory and cores for it
     * ([ScanFileStorage.importParallelism]). Results keep the order of [uris]; null marks a photo
     * that could not be read. On failure the files of pages already written are removed.
     */
    private suspend fun importPhotoPages(
        docId: Long,
        uris: List<Uri>,
        autoEnhance: Boolean,
        applyExif: Boolean,
        lockPortrait: Boolean,
        session: PageOrientationCorrector.OrientationSession?,
        progress: ImportProgressListener?
    ): List<PageFileSet?> = coroutineScope {
        val results = AtomicReferenceArray<PageFileSet?>(uris.size)
        val lead = progress?.let { LeadPageProgress(it, uris.size) }
        val gate = Semaphore(storage.importParallelism(uris.size))
        try {
            uris.mapIndexed { index, uri ->
                async {
                    gate.withPermit {
                        try {
                            results.set(
                                index,
                                storage.importUriToPageFiles(
                                    docId = docId,
                                    sourceUri = uri,
                                    autoEnhance = autoEnhance,
                                    applyExif = applyExif,
                                    lockPortrait = lockPortrait,
                                    orientation = session,
                                    reporter = lead?.reporter(index)
                                )
                            )
                        } finally {
                            lead?.done(index)
                        }
                    }
                }
            }.awaitAll()
        } catch (t: Throwable) {
            withContext(NonCancellable) {
                for (i in 0 until results.length()) results.get(i)?.let { runCatching { storage.deletePageFiles(it) } }
            }
            throw t
        }
        List(uris.size) { results.get(it) }
    }

    private fun rotatedIds(pages: List<PageEntity>, ids: List<Long>): List<Long> {
        return pages.indices
            .filter { pages[it].rotationDegrees != 0 && it < ids.size }
            .map { ids[it] }
    }

    suspend fun importPdfDocument(
        pdfImportEngine: PdfImportEngine,
        pdfUri: Uri,
        folderId: Long? = null,
        progress: ImportProgressListener? = null,
        password: String? = null
    ): PdfImportSummary? = withContext(Dispatchers.IO) {
        val imported = pdfImportEngine.renderPdfPages(pdfUri, progress, password) ?: return@withContext null
        val now = System.currentTimeMillis()
        val docId = documentDao.insert(
            DocumentEntity(
                title = imported.title,
                folderId = folderId,
                createdAt = now,
                updatedAt = now,
                isIdCard = false
            )
        )

        try {
            val pages = mutableListOf<PageEntity>()
            imported.pageFiles.forEachIndexed { pdfIndex, tempFile ->
                val files = storage.importFileToPageFiles(
                    docId = docId,
                    sourceFile = tempFile,
                    filterType = PageFilterType.ORIGINAL,
                    preserveSourceJpeg = true
                )
                if (files != null) {
                    pages += PageEntity(
                        documentId = docId,
                        pageIndex = pages.size,
                        originalPath = files.originalPath,
                        processedPath = files.processedPath,
                        thumbPath = files.thumbPath,
                        filterType = PageFilterType.ORIGINAL.name,
                        rotationDegrees = 0,
                        updatedAt = now,
                        pdfSourcePath = imported.vectorSourcePath,
                        pdfPageIndex = imported.vectorSourcePath?.let { pdfIndex }
                    )
                }
            }

            if (pages.isEmpty()) {
                rollbackDocument(docId)
                return@withContext null
            }

            pageDao.insertAll(pages)
            PdfImportSummary(
                docId = docId,
                importedPages = pages.size,
                totalPages = imported.totalPageCount,
                wasTruncated = imported.wasTruncated
            )
        } catch (t: Throwable) {
            rollbackDocument(docId)
            throw t
        } finally {
            imported.pageFiles.forEach { it.delete() }
        }
    }

    suspend fun mergeDocuments(
        sourceDocIds: List<Long>,
        mergedTitle: String,
        folderId: Long?
    ): Long? = withContext(Dispatchers.IO) {
        if (sourceDocIds.size < 2) return@withContext null
        val now = System.currentTimeMillis()
        val newDocId = documentDao.insert(
            DocumentEntity(
                title = mergedTitle.trim().ifEmpty { "Merged Document" },
                folderId = folderId,
                createdAt = now,
                updatedAt = now,
                isIdCard = false
            )
        )

        try {
            val mergedPages = mutableListOf<PageEntity>()
            for (srcId in sourceDocIds) {
                val srcPages = pageDao.getPages(srcId)
                for (srcPage in srcPages) {
                    val copied = storage.copyPageFilesToDoc(newDocId, srcPage) ?: continue
                    mergedPages += PageEntity(
                        documentId = newDocId,
                        pageIndex = mergedPages.size,
                        originalPath = copied.originalPath,
                        processedPath = copied.processedPath,
                        thumbPath = copied.thumbPath,
                        filterType = srcPage.filterType,
                        rotationDegrees = srcPage.rotationDegrees,
                        updatedAt = now,
                        sourcePath = copied.sourcePath,
                        pdfSourcePath = srcPage.pdfSourcePath,
                        pdfPageIndex = srcPage.pdfPageIndex
                    )
                }
            }

            if (mergedPages.isEmpty()) {
                rollbackDocument(newDocId)
                return@withContext null
            }

            pageDao.insertAll(mergedPages)
            newDocId
        } catch (t: Throwable) {
            rollbackDocument(newDocId)
            throw t
        }
    }

    suspend fun createIdCardDocument(
        title: String,
        frontUri: Uri,
        backUri: Uri,
        folderId: Long? = null,
        frontApplyExif: Boolean = true,
        frontLockPortrait: Boolean = false,
        backApplyExif: Boolean = true,
        backLockPortrait: Boolean = false,
        progress: ImportProgressListener? = null
    ): Long? = withContext(Dispatchers.IO) {
        var frontTmp: File? = null
        var backTmp: File? = null
        val combinedTmp = File(storage.cameraTempDir, "id_a4_${UUID.randomUUID().toString().take(12)}.jpg")
        var createdDocId: Long? = null

        try {
            frontTmp = storage.decodeUriToTempJpeg(
                sourceUri = frontUri,
                applyExif = frontApplyExif,
                lockPortrait = frontLockPortrait
            ) ?: return@withContext null
            backTmp = storage.decodeUriToTempJpeg(
                sourceUri = backUri,
                applyExif = backApplyExif,
                lockPortrait = backLockPortrait
            ) ?: return@withContext null

            progress?.onProgress(
                ImportProgress(0, 1, ImportStage.COMPOSING, storage.writeProgressPreview(frontTmp))
            )
            val composed = IdCardComposer.composeIdCardA4(frontTmp, backTmp, combinedTmp)
            if (!composed) return@withContext null
            progress?.onProgress(
                ImportProgress(0, 1, ImportStage.SAVING, storage.writeProgressPreview(combinedTmp))
            )

            val now = System.currentTimeMillis()
            val docId = documentDao.insert(
                DocumentEntity(
                    title = title.trim().ifEmpty { "ID Card" },
                    folderId = folderId,
                    createdAt = now,
                    updatedAt = now,
                    isIdCard = true
                )
            )
            createdDocId = docId

            val files = storage.importFileToPageFiles(
                docId = docId,
                sourceFile = combinedTmp,
                filterType = PageFilterType.ORIGINAL,
                preserveSourceJpeg = true
            )
            if (files == null) {
                rollbackDocument(docId)
                return@withContext null
            }
            pageDao.insertAll(
                listOf(
                    PageEntity(
                        documentId = docId,
                        pageIndex = 0,
                        originalPath = files.originalPath,
                        processedPath = files.processedPath,
                        thumbPath = files.thumbPath,
                        filterType = PageFilterType.ORIGINAL.name,
                        rotationDegrees = 0,
                        updatedAt = now
                    )
                )
            )
            docId
        } catch (t: Throwable) {
            createdDocId?.let { rollbackDocument(it) }
            throw t
        } finally {
            frontTmp?.delete()
            backTmp?.delete()
            combinedTmp.delete()
        }
    }

    suspend fun appendPagesFromUris(
        docId: Long,
        uris: List<Uri>,
        autoEnhance: Boolean = false,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false,
        detectOrientation: Boolean = false,
        progress: ImportProgressListener? = null
    ): AppendOutcome = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext AppendOutcome(0)
        val now = System.currentTimeMillis()
        val newPages = mutableListOf<PageEntity>()
        try {
            val imported = withOrientationSession(detectOrientation) { session ->
                importPhotoPages(docId, uris, autoEnhance, applyExif, lockPortrait, session, progress)
            }
            for (files in imported) {
                if (files != null) {
                    newPages += PageEntity(
                        documentId = docId,
                        pageIndex = 0,
                        originalPath = files.originalPath,
                        processedPath = files.processedPath,
                        thumbPath = files.thumbPath,
                        filterType = files.appliedFilter.name,
                        rotationDegrees = files.rotationDegrees,
                        updatedAt = now,
                        sourcePath = files.sourcePath
                    )
                }
            }
            if (newPages.isEmpty()) return@withContext AppendOutcome(0)
            val ids = db.withTransaction {
                val inserted = pageDao.appendPages(docId, newPages)
                documentDao.touch(docId, now)
                inserted
            }
            AppendOutcome(addedPages = newPages.size, autoRotatedPageIds = rotatedIds(newPages, ids))
        } catch (t: Throwable) {
            // Pages written before the failure were never inserted: remove their files
            withContext(NonCancellable) { newPages.forEach { runCatching { storage.deletePageFiles(it) } } }
            throw t
        }
    }

    suspend fun rotatePage(pageId: Long, deltaDegrees: Int = 90): Boolean = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext false
        val newRot = normalizeRotation(page.rotationDegrees, deltaDegrees)
        val filter = PageFilterType.fromString(page.filterType)
        val ok = storage.rerenderProcessedPage(
            originalPath = page.originalPath,
            processedPath = page.processedPath,
            thumbPath = page.thumbPath,
            filterType = filter,
            rotationDegrees = newRot
        )
        if (!ok) return@withContext false
        val now = System.currentTimeMillis()
        db.withTransaction {
            pageDao.update(page.copy(rotationDegrees = newRot, updatedAt = now))
            documentDao.touch(page.documentId, now)
        }
        true
    }

    /**
     * Rotates the given pages of [docId] (or every page when [pageIds] is null) by [deltaDegrees]
     * non-destructively. Used by "Flip all 180" and by the upside-down auto-fix undo.
     */
    suspend fun rotatePages(docId: Long, pageIds: Collection<Long>?, deltaDegrees: Int): Int =
        setPagesRotation(docId, pageIds) { normalizeRotation(it, deltaDegrees) }

    /** Undoes the import orientation auto-fix: shows the pages exactly as captured again. */
    suspend fun resetPagesRotation(docId: Long, pageIds: Collection<Long>): Int =
        setPagesRotation(docId, pageIds) { 0 }

    private suspend fun setPagesRotation(docId: Long, pageIds: Collection<Long>?, newRotation: (Int) -> Int): Int =
        withContext(Dispatchers.IO) {
            val targets = pageDao.getPages(docId).filter { pageIds == null || it.id in pageIds }
            if (targets.isEmpty()) return@withContext 0
            val now = System.currentTimeMillis()
            val updated = mutableListOf<PageEntity>()
            for (page in targets) {
                val newRot = newRotation(page.rotationDegrees)
                if (newRot == page.rotationDegrees) continue
                val ok = storage.rerenderProcessedPage(
                    originalPath = page.originalPath,
                    processedPath = page.processedPath,
                    thumbPath = page.thumbPath,
                    filterType = PageFilterType.fromString(page.filterType),
                    rotationDegrees = newRot
                )
                if (ok) updated += page.copy(rotationDegrees = newRot, updatedAt = now)
            }
            if (updated.isNotEmpty()) {
                db.withTransaction {
                    updated.forEach { pageDao.update(it) }
                    documentDao.touch(docId, now)
                }
            }
            updated.size
        }

    suspend fun applyFilter(pageId: Long, filterType: PageFilterType): Boolean = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext false
        val ok = storage.rerenderProcessedPage(
            originalPath = page.originalPath,
            processedPath = page.processedPath,
            thumbPath = page.thumbPath,
            filterType = filterType,
            rotationDegrees = page.rotationDegrees
        )
        if (!ok) return@withContext false
        val now = System.currentTimeMillis()
        db.withTransaction {
            pageDao.update(page.copy(filterType = filterType.name, updatedAt = now))
            documentDao.touch(page.documentId, now)
        }
        true
    }

    suspend fun applyFilterToAllPages(docId: Long, filterType: PageFilterType): Int = withContext(Dispatchers.IO) {
        val pages = pageDao.getPages(docId)
        if (pages.isEmpty()) return@withContext 0
        val updatedPages = mutableListOf<PageEntity>()
        val now = System.currentTimeMillis()
        for (page in pages) {
            val ok = storage.rerenderProcessedPage(
                originalPath = page.originalPath,
                processedPath = page.processedPath,
                thumbPath = page.thumbPath,
                filterType = filterType,
                rotationDegrees = page.rotationDegrees
            )
            if (ok) {
                updatedPages += page.copy(filterType = filterType.name, updatedAt = now)
            }
        }
        if (updatedPages.isNotEmpty()) {
            db.withTransaction {
                updatedPages.forEach { pageDao.update(it) }
                documentDao.touch(docId, now)
            }
        }
        updatedPages.size
    }

    suspend fun applyManualCrop(pageId: Long, quad: NormalizedQuad): Boolean = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext false
        val ok = storage.applyManualCrop(page, quad)
        if (!ok) return@withContext false
        val now = System.currentTimeMillis()
        db.withTransaction {
            pageDao.update(
                page.copy(rotationDegrees = 0, updatedAt = now, pdfSourcePath = null, pdfPageIndex = null)
            )
            documentDao.touch(page.documentId, now)
        }
        true
    }

    suspend fun redactPage(pageId: Long, regions: List<NormalizedRect>): Boolean = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext false
        val ok = storage.applyRedactionsToPage(page, regions)
        if (!ok) return@withContext false
        val now = System.currentTimeMillis()
        db.withTransaction {
            // The kept Auto-clean photo and the vector PDF page both still show the redacted
            // content: unlink them so neither Undo nor export can bring it back.
            pageDao.update(
                page.copy(
                    rotationDegrees = 0,
                    updatedAt = now,
                    sourcePath = null,
                    pdfSourcePath = null,
                    pdfPageIndex = null
                )
            )
            documentDao.touch(page.documentId, now)
        }
        storage.deleteSourceFile(page.sourcePath)
        true
    }

    /** Bakes signatures, pen, highlighter, arrows and text into the page. */
    suspend fun markupPage(pageId: Long, markups: List<Markup>): Boolean = withContext(Dispatchers.IO) {
        if (markups.isEmpty()) return@withContext false
        val page = pageDao.getById(pageId) ?: return@withContext false
        val ok = storage.applyMarkupToPage(page, markups)
        if (!ok) return@withContext false
        val now = System.currentTimeMillis()
        db.withTransaction {
            // The original PDF page no longer matches; the kept photo still allows Undo auto-clean
            pageDao.update(page.copy(rotationDegrees = 0, updatedAt = now, pdfSourcePath = null, pdfPageIndex = null))
            documentDao.touch(page.documentId, now)
        }
        true
    }

    /** Erases stains and marks under [strokes] (baked into the page like markup). */
    suspend fun erasePage(pageId: Long, strokes: List<EraseStroke>): Boolean = withContext(Dispatchers.IO) {
        if (strokes.isEmpty()) return@withContext false
        val page = pageDao.getById(pageId) ?: return@withContext false
        val ok = storage.applyEraseToPage(page, strokes)
        if (!ok) return@withContext false
        val now = System.currentTimeMillis()
        db.withTransaction {
            pageDao.update(page.copy(rotationDegrees = 0, updatedAt = now, pdfSourcePath = null, pdfPageIndex = null))
            documentDao.touch(page.documentId, now)
        }
        true
    }

    /** Straightens curved text lines on a page; [field] was measured on a [fieldWidth]-pixel preview. */
    suspend fun flattenPage(pageId: Long, field: DewarpField, fieldWidth: Int): Boolean = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext false
        val ok = storage.applyFlattenToPage(page, field, fieldWidth)
        if (!ok) return@withContext false
        val now = System.currentTimeMillis()
        db.withTransaction {
            pageDao.update(page.copy(rotationDegrees = 0, updatedAt = now, pdfSourcePath = null, pdfPageIndex = null))
            documentDao.touch(page.documentId, now)
        }
        true
    }

    /**
     * Undo Auto-clean for one page: restores the uncropped photo kept at import (Original filter,
     * rotation kept) so the user can crop it by hand or keep it as it is.
     */
    suspend fun restorePageSource(pageId: Long): Boolean = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext false
        if (page.sourcePath == null) return@withContext false
        val ok = storage.restorePageSource(page)
        if (!ok) return@withContext false
        val now = System.currentTimeMillis()
        db.withTransaction {
            pageDao.update(
                page.copy(
                    filterType = PageFilterType.ORIGINAL.name,
                    updatedAt = now,
                    sourcePath = null
                )
            )
            documentDao.touch(page.documentId, now)
        }
        true
    }

    suspend fun splitPageIntoTwo(
        pageId: Long,
        splitRatio: Float,
        rtlOrder: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext false
        val secondFiles = storage.splitPageIntoTwoFiles(
            docId = page.documentId,
            page = page,
            splitRatio = splitRatio,
            rtlOrder = rtlOrder
        ) ?: return@withContext false

        val now = System.currentTimeMillis()
        val secondTemplate = PageEntity(
            documentId = page.documentId,
            pageIndex = page.pageIndex + 1,
            originalPath = secondFiles.originalPath,
            processedPath = secondFiles.processedPath,
            thumbPath = secondFiles.thumbPath,
            filterType = page.filterType,
            rotationDegrees = 0,
            updatedAt = now
        )
        val inserted = db.withTransaction {
            val replaced = pageDao.replaceAndInsertSplitPage(
                originalPageId = page.id,
                updatedAt = now,
                secondPageTemplate = secondTemplate
            )
            if (replaced) {
                documentDao.touch(page.documentId, now)
            }
            replaced
        }
        if (inserted) {
            storage.deleteSourceFile(page.sourcePath)
        } else {
            storage.deletePageFiles(secondTemplate)
        }
        inserted
    }

    suspend fun extractPagesToNewDocument(
        sourceDocId: Long,
        selectedPageIds: Set<Long>,
        newTitle: String
    ): Long? = withContext(Dispatchers.IO) {
        if (selectedPageIds.isEmpty()) return@withContext null
        val sourceDoc = documentDao.getById(sourceDocId)
        val orderedSelected = pageDao.getPages(sourceDocId).filter { it.id in selectedPageIds }
        if (orderedSelected.isEmpty()) return@withContext null

        val now = System.currentTimeMillis()
        val newDocId = documentDao.insert(
            DocumentEntity(
                title = newTitle.trim().ifEmpty { "Extract" },
                folderId = sourceDoc?.folderId,
                createdAt = now,
                updatedAt = now,
                isIdCard = false
            )
        )

        try {
            val newPages = mutableListOf<PageEntity>()
            for (srcPage in orderedSelected) {
                val copied = storage.copyPageFilesToDoc(newDocId, srcPage) ?: continue
                newPages += PageEntity(
                    documentId = newDocId,
                    pageIndex = newPages.size,
                    originalPath = copied.originalPath,
                    processedPath = copied.processedPath,
                    thumbPath = copied.thumbPath,
                    filterType = srcPage.filterType,
                    rotationDegrees = srcPage.rotationDegrees,
                    updatedAt = now,
                    sourcePath = copied.sourcePath,
                    pdfSourcePath = srcPage.pdfSourcePath,
                    pdfPageIndex = srcPage.pdfPageIndex
                )
            }
            if (newPages.isEmpty()) {
                rollbackDocument(newDocId)
                return@withContext null
            }
            pageDao.insertAll(newPages)
            newDocId
        } catch (t: Throwable) {
            rollbackDocument(newDocId)
            throw t
        }
    }

    suspend fun swapPage(docId: Long, fromIndex: Int, toIndex: Int) = withContext(Dispatchers.IO) {
        db.withTransaction {
            pageDao.swapPages(docId, fromIndex, toIndex)
            documentDao.touch(docId, System.currentTimeMillis())
        }
    }

    suspend fun deletePage(docId: Long, pageId: Long): Boolean = withContext(Dispatchers.IO) {
        var deletedPage: PageEntity? = null
        val docDeleted = db.withTransaction {
            val page = pageDao.getById(pageId) ?: return@withTransaction false
            if (page.documentId != docId) return@withTransaction false
            val remainingCount = pageDao.getPages(docId).size - 1
            if (remainingCount <= 0) {
                // Deleting the last page moves the whole document to the trash (restorable)
                documentDao.setDeletedAt(docId, System.currentTimeMillis())
                true
            } else {
                deletedPage = page
                pageDao.deleteAndCompact(docId, pageId)
                documentDao.touch(docId, System.currentTimeMillis())
                false
            }
        }
        if (!docDeleted) {
            deletedPage?.let { storage.deletePageFiles(it) }
        }
        docDeleted
    }

    suspend fun renameDocument(docId: Long, newTitle: String) = withContext(Dispatchers.IO) {
        val cleaned = newTitle.trim()
        if (cleaned.isEmpty()) return@withContext
        documentDao.rename(docId, cleaned, System.currentTimeMillis())
    }

    suspend fun moveDocument(docId: Long, folderId: Long?) = withContext(Dispatchers.IO) {
        documentDao.moveToFolder(docId, folderId, System.currentTimeMillis())
    }

    /** Moves a document to the trash; its files stay until it is emptied or expires. */
    suspend fun moveToTrash(docId: Long) = withContext(Dispatchers.IO) {
        documentDao.setDeletedAt(docId, System.currentTimeMillis())
    }

    suspend fun restoreFromTrash(docId: Long) = withContext(Dispatchers.IO) {
        documentDao.setDeletedAt(docId, null)
    }

    /** Deletes a document and its files for good. */
    suspend fun deletePermanently(docId: Long) = withContext(Dispatchers.IO) {
        documentDao.deleteById(docId)
        storage.deleteDocumentFiles(docId)
    }

    /** Deletes everything in the trash for good; returns how many documents were removed. */
    suspend fun emptyTrash(): Int = withContext(Dispatchers.IO) {
        val ids = documentDao.getTrashIds()
        ids.forEach { deletePermanently(it) }
        ids.size
    }

    /** Deletes trashed documents older than [TRASH_RETENTION_MS]. */
    suspend fun purgeExpiredTrash(now: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        val ids = documentDao.getTrashIdsOlderThan(now - TRASH_RETENTION_MS)
        ids.forEach { deletePermanently(it) }
        ids.size
    }

    suspend fun setPinned(docId: Long, pinned: Boolean) = withContext(Dispatchers.IO) {
        documentDao.setPinned(docId, pinned)
    }

    /** Page-file bytes of each document, for sorting by size. */
    suspend fun documentSizes(docIds: Collection<Long>): Map<Long, Long> = withContext(Dispatchers.IO) {
        docIds.associateWith { storage.documentSizeBytes(it) }
    }

    suspend fun getStorageStats(): StorageStats = storage.calculateStorageStats()

    suspend fun clearTempCache() = storage.clearAllTempCache()

    /**
     * Frees the space used by the original photos kept for Undo auto-clean. The pages stay as
     * they are; only the Undo option goes away. Returns how many photos were removed.
     */
    suspend fun removeKeptOriginals(): Int = withContext(Dispatchers.IO) {
        val paths = db.withTransaction {
            val kept = pageDao.getKeptSourcePaths()
            pageDao.clearAllSourcePaths()
            kept
        }
        paths.forEach { storage.deleteSourceFile(it) }
        paths.size
    }

    /** Removes the small preview images of a finished import animation. */
    suspend fun clearProgressPreviews() = withContext(NonCancellable + Dispatchers.IO) {
        storage.clearProgressPreviews()
    }

    suspend fun cleanOrphanedTempFiles() = withContext(Dispatchers.IO) {
        runCatching { purgeExpiredTrash() }
        storage.cleanOrphanedTempFiles()
        runCatching {
            val validIds = documentDao.getAllDocumentIds().toSet()
            storage.cleanOrphanedDocDirectories(validIds)
        }
        runCatching {
            storage.cleanUnreferencedPdfSources(pageDao.getReferencedPdfSources().toSet())
        }
    }
}
