package com.frscan.app.data.repository

import android.net.Uri
import com.frscan.app.data.db.DocumentEntity
import com.frscan.app.data.db.DocumentWithMeta
import com.frscan.app.data.db.FolderEntity
import com.frscan.app.data.db.FrscanDatabase
import com.frscan.app.data.db.PageEntity
import com.frscan.app.data.storage.PreparedCropSource
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.data.storage.StorageStats
import com.frscan.app.engine.IdCardComposer
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.NormalizedRect
import com.frscan.app.engine.PageFilterType
import com.frscan.app.engine.PdfImportEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

class DocumentRepository(
    private val db: FrscanDatabase,
    private val storage: ScanFileStorage
) {
    private val folderDao = db.folderDao()
    private val documentDao = db.documentDao()
    private val pageDao = db.pageDao()

    fun observeFolders(): Flow<List<FolderEntity>> = folderDao.observeAll()

    fun observeDocuments(folderId: Long?, query: String): Flow<List<DocumentWithMeta>> {
        return documentDao.observeDocuments(folderId, query.trim())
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

    suspend fun deleteFolder(folderId: Long) = withContext(Dispatchers.IO) {
        folderDao.deleteById(folderId)
    }

    suspend fun prepareTempImageForCrop(uri: Uri, lockPortrait: Boolean): PreparedCropSource? {
        return storage.prepareTempImageForCrop(uri, lockPortrait)
    }

    suspend fun createDocumentFromCroppedFile(
        title: String,
        sourceFile: File,
        quad: NormalizedQuad,
        folderId: Long? = null,
        applyEnhancedFilter: Boolean = true
    ): Long? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val docId = documentDao.insert(
            DocumentEntity(
                title = title.trim().ifEmpty { "Scan" },
                folderId = folderId,
                createdAt = now,
                updatedAt = now,
                isIdCard = false
            )
        )
        val files = storage.importCroppedFileToPageFiles(
            docId = docId,
            sourceFile = sourceFile,
            quad = quad,
            applyEnhancedFilter = applyEnhancedFilter
        )
        sourceFile.delete()

        if (files == null) {
            documentDao.deleteById(docId)
            storage.deleteDocumentFiles(docId)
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
                    filterType = files.appliedFilter.name,
                    rotationDegrees = 0,
                    updatedAt = now
                )
            )
        )
        docId
    }

    suspend fun createDocumentFromUris(
        title: String,
        uris: List<Uri>,
        folderId: Long? = null,
        isIdCard: Boolean = false,
        autoEnhance: Boolean = false,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false
    ): Long? = withContext(Dispatchers.IO) {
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

        val pages = mutableListOf<PageEntity>()
        uris.forEachIndexed { _, uri ->
            val files = storage.importUriToPageFiles(
                docId = docId,
                sourceUri = uri,
                autoEnhance = autoEnhance,
                applyExif = applyExif,
                lockPortrait = lockPortrait
            )
            if (files != null) {
                pages += PageEntity(
                    documentId = docId,
                    pageIndex = pages.size,
                    originalPath = files.originalPath,
                    processedPath = files.processedPath,
                    thumbPath = files.thumbPath,
                    filterType = files.appliedFilter.name,
                    rotationDegrees = 0,
                    updatedAt = now
                )
            }
        }

        if (pages.isEmpty()) {
            documentDao.deleteById(docId)
            storage.deleteDocumentFiles(docId)
            return@withContext null
        }

        pageDao.insertAll(pages)
        docId
    }

    suspend fun importPdfDocument(
        pdfImportEngine: PdfImportEngine,
        pdfUri: Uri,
        folderId: Long? = null
    ): Long? = withContext(Dispatchers.IO) {
        val imported = pdfImportEngine.renderPdfPages(pdfUri) ?: return@withContext null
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

        val pages = mutableListOf<PageEntity>()
        try {
            for (tempFile in imported.pageFiles) {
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
                        updatedAt = now
                    )
                }
            }
        } finally {
            imported.pageFiles.forEach { it.delete() }
        }

        if (pages.isEmpty()) {
            documentDao.deleteById(docId)
            storage.deleteDocumentFiles(docId)
            return@withContext null
        }

        pageDao.insertAll(pages)
        docId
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

        val mergedPages = mutableListOf<PageEntity>()
        for (srcId in sourceDocIds) {
            val srcPages = pageDao.getPages(srcId)
            for (srcPage in srcPages) {
                val copied = storage.copyPageFilesToDoc(newDocId, srcPage)
                mergedPages += PageEntity(
                    documentId = newDocId,
                    pageIndex = mergedPages.size,
                    originalPath = copied.originalPath,
                    processedPath = copied.processedPath,
                    thumbPath = copied.thumbPath,
                    filterType = srcPage.filterType,
                    rotationDegrees = srcPage.rotationDegrees,
                    updatedAt = now
                )
            }
        }

        if (mergedPages.isEmpty()) {
            documentDao.deleteById(newDocId)
            storage.deleteDocumentFiles(newDocId)
            return@withContext null
        }

        pageDao.insertAll(mergedPages)
        newDocId
    }

    suspend fun createIdCardDocument(
        title: String,
        frontUri: Uri,
        backUri: Uri,
        folderId: Long? = null
    ): Long? = withContext(Dispatchers.IO) {
        val frontTmp = File(storage.cameraTempDir, "id_front_${System.currentTimeMillis()}.jpg")
        val backTmp = File(storage.cameraTempDir, "id_back_${System.currentTimeMillis()}.jpg")
        val combinedTmp = File(storage.cameraTempDir, "id_a4_${System.currentTimeMillis()}.jpg")

        try {
            val frontDocIdPlaceholder = -1L
            val fSet = storage.importUriToPageFiles(frontDocIdPlaceholder, frontUri) ?: return@withContext null
            val bSet = storage.importUriToPageFiles(frontDocIdPlaceholder, backUri) ?: return@withContext null

            File(fSet.processedPath).copyTo(frontTmp, overwrite = true)
            File(bSet.processedPath).copyTo(backTmp, overwrite = true)
            storage.deleteDocumentFiles(frontDocIdPlaceholder)

            IdCardComposer.composeIdCardA4(frontTmp, backTmp, combinedTmp)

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
            val files = storage.importFileToPageFiles(docId, combinedTmp)
            if (files == null) {
                documentDao.deleteById(docId)
                storage.deleteDocumentFiles(docId)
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
        } finally {
            frontTmp.delete()
            backTmp.delete()
            combinedTmp.delete()
            storage.deleteDocumentFiles(-1L)
        }
    }

    suspend fun appendPagesFromUris(
        docId: Long,
        uris: List<Uri>,
        autoEnhance: Boolean = false,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext 0
        val now = System.currentTimeMillis()
        var nextIndex = pageDao.getMaxPageIndex(docId) + 1
        val newPages = mutableListOf<PageEntity>()
        for (uri in uris) {
            val files = storage.importUriToPageFiles(
                docId = docId,
                sourceUri = uri,
                autoEnhance = autoEnhance,
                applyExif = applyExif,
                lockPortrait = lockPortrait
            )
            if (files != null) {
                newPages += PageEntity(
                    documentId = docId,
                    pageIndex = nextIndex++,
                    originalPath = files.originalPath,
                    processedPath = files.processedPath,
                    thumbPath = files.thumbPath,
                    filterType = files.appliedFilter.name,
                    rotationDegrees = 0,
                    updatedAt = now
                )
            }
        }
        if (newPages.isNotEmpty()) {
            pageDao.insertAll(newPages)
            documentDao.touch(docId, now)
        }
        newPages.size
    }

    suspend fun rotatePage(pageId: Long, deltaDegrees: Int = 90) = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext
        val newRot = (page.rotationDegrees + deltaDegrees) % 360
        val filter = PageFilterType.fromString(page.filterType)
        storage.rerenderProcessedPage(
            originalPath = page.originalPath,
            processedPath = page.processedPath,
            thumbPath = page.thumbPath,
            filterType = filter,
            rotationDegrees = newRot
        )
        val now = System.currentTimeMillis()
        pageDao.update(page.copy(rotationDegrees = newRot, updatedAt = now))
        documentDao.touch(page.documentId, now)
    }

    suspend fun applyFilter(pageId: Long, filterType: PageFilterType) = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext
        storage.rerenderProcessedPage(
            originalPath = page.originalPath,
            processedPath = page.processedPath,
            thumbPath = page.thumbPath,
            filterType = filterType,
            rotationDegrees = page.rotationDegrees
        )
        val now = System.currentTimeMillis()
        pageDao.update(page.copy(filterType = filterType.name, updatedAt = now))
        documentDao.touch(page.documentId, now)
    }

    suspend fun applyManualCrop(pageId: Long, quad: NormalizedQuad) = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext
        storage.applyManualCrop(page, quad)
        val now = System.currentTimeMillis()
        pageDao.update(page.copy(rotationDegrees = 0, updatedAt = now))
        documentDao.touch(page.documentId, now)
    }

    suspend fun redactPage(pageId: Long, regions: List<NormalizedRect>) = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext
        storage.applyRedactionsToPage(page, regions)
        val now = System.currentTimeMillis()
        pageDao.update(page.copy(rotationDegrees = 0, updatedAt = now))
        documentDao.touch(page.documentId, now)
    }

    suspend fun splitPageIntoTwo(
        pageId: Long,
        splitRatio: Float,
        rtlOrder: Boolean
    ) = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext
        val secondFiles = storage.splitPageIntoTwoFiles(
            docId = page.documentId,
            page = page,
            splitRatio = splitRatio,
            rtlOrder = rtlOrder
        ) ?: return@withContext

        val now = System.currentTimeMillis()
        pageDao.update(page.copy(rotationDegrees = 0, updatedAt = now))
        val secondPage = PageEntity(
            documentId = page.documentId,
            pageIndex = page.pageIndex + 1,
            originalPath = secondFiles.originalPath,
            processedPath = secondFiles.processedPath,
            thumbPath = secondFiles.thumbPath,
            filterType = page.filterType,
            rotationDegrees = 0,
            updatedAt = now
        )
        pageDao.insertPageAfter(page.documentId, page.pageIndex, secondPage)
        documentDao.touch(page.documentId, now)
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

        val newPages = orderedSelected.mapIndexed { idx, srcPage ->
            val copied = storage.copyPageFilesToDoc(newDocId, srcPage)
            PageEntity(
                documentId = newDocId,
                pageIndex = idx,
                originalPath = copied.originalPath,
                processedPath = copied.processedPath,
                thumbPath = copied.thumbPath,
                filterType = srcPage.filterType,
                rotationDegrees = srcPage.rotationDegrees,
                updatedAt = now
            )
        }
        pageDao.insertAll(newPages)
        newDocId
    }

    suspend fun swapPage(docId: Long, fromIndex: Int, toIndex: Int) = withContext(Dispatchers.IO) {
        pageDao.swapPages(docId, fromIndex, toIndex)
        documentDao.touch(docId, System.currentTimeMillis())
    }

    suspend fun deletePage(docId: Long, pageId: Long): Boolean = withContext(Dispatchers.IO) {
        val page = pageDao.getById(pageId) ?: return@withContext false
        val remainingCount = pageDao.getPages(docId).size - 1
        if (remainingCount <= 0) {
            deleteDocument(docId)
            return@withContext true
        }
        pageDao.deleteAndCompact(docId, pageId)
        storage.deletePageFiles(page)
        documentDao.touch(docId, System.currentTimeMillis())
        false
    }

    suspend fun renameDocument(docId: Long, newTitle: String) = withContext(Dispatchers.IO) {
        val cleaned = newTitle.trim()
        if (cleaned.isEmpty()) return@withContext
        documentDao.rename(docId, cleaned, System.currentTimeMillis())
    }

    suspend fun moveDocument(docId: Long, folderId: Long?) = withContext(Dispatchers.IO) {
        documentDao.moveToFolder(docId, folderId, System.currentTimeMillis())
    }

    suspend fun deleteDocument(docId: Long) = withContext(Dispatchers.IO) {
        documentDao.deleteById(docId)
        storage.deleteDocumentFiles(docId)
    }

    suspend fun getStorageStats(): StorageStats = storage.calculateStorageStats()

    suspend fun clearTempCache() = storage.clearAllTempCache()

    suspend fun cleanOrphanedTempFiles() = storage.cleanOrphanedTempFiles()
}
