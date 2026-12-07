package com.frscan.app.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.frscan.app.data.db.DocumentEntity
import com.frscan.app.data.db.DocumentWithMeta
import com.frscan.app.data.db.FolderEntity
import com.frscan.app.data.db.PageEntity
import com.frscan.app.data.prefs.AppLanguage
import com.frscan.app.data.prefs.PdfPageSize
import com.frscan.app.data.prefs.ScannerMode
import com.frscan.app.data.prefs.ThemeMode
import com.frscan.app.data.prefs.UserPreferences
import com.frscan.app.data.prefs.UserPrefsState
import com.frscan.app.data.repository.DocumentRepository
import com.frscan.app.data.repository.PdfImportSummary
import com.frscan.app.data.storage.PreparedCropSource
import com.frscan.app.data.storage.StorageStats
import com.frscan.app.engine.ExportOptions
import com.frscan.app.engine.ExportResult
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.NormalizedRect
import com.frscan.app.engine.PageFilterType
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.PdfImportEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val repository: DocumentRepository,
    private val preferences: UserPreferences,
    val prefs: StateFlow<UserPrefsState>,
    val exportEngine: PdfExportEngine,
    private val pdfImportEngine: PdfImportEngine
) : ViewModel() {

    private val selectedFolderId = MutableStateFlow<Long?>(null)
    private val searchQuery = MutableStateFlow("")
    private val activeJobs = AtomicInteger(0)
    private val isBusy = MutableStateFlow(false)

    private inline fun runBusyJob(crossinline block: suspend () -> Unit) {
        viewModelScope.launch {
            isBusy.value = activeJobs.incrementAndGet() > 0
            try {
                block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Prevent unhandled storage/security/OOM errors from crashing the process
            } finally {
                isBusy.value = activeJobs.decrementAndGet().coerceAtLeast(0) > 0
            }
        }
    }

    val folders: StateFlow<List<FolderEntity>> = repository.observeFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeFolderId: StateFlow<Long?> = selectedFolderId.asStateFlow()
    val query: StateFlow<String> = searchQuery.asStateFlow()
    val busy: StateFlow<Boolean> = isBusy.asStateFlow()

    val documents: StateFlow<List<DocumentWithMeta>> = combine(selectedFolderId, searchQuery) { folder, q ->
        folder to q
    }.flatMapLatest { (folder, q) ->
        repository.observeDocuments(folder, q)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allDocuments: StateFlow<List<DocumentWithMeta>> = repository.observeDocuments(null, "")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun selectFolder(folderId: Long?) {
        selectedFolderId.value = folderId
    }

    fun updateSearchQuery(newQuery: String) {
        searchQuery.value = newQuery
    }

    fun toggleGridView(grid: Boolean) {
        viewModelScope.launch { runCatching { preferences.setViewAsGrid(grid) } }
    }

    fun createFolder(name: String) {
        viewModelScope.launch { runCatching { repository.createFolder(name) } }
    }

    fun renameFolder(folderId: Long, newName: String) {
        viewModelScope.launch { runCatching { repository.renameFolder(folderId, newName) } }
    }

    fun deleteFolder(folderId: Long) {
        viewModelScope.launch {
            runCatching {
                repository.deleteFolder(folderId)
                if (selectedFolderId.value == folderId) {
                    selectedFolderId.value = null
                }
            }
        }
    }

    fun prepareTempCrop(
        uri: Uri,
        lockPortrait: Boolean,
        onPrepared: (PreparedCropSource?) -> Unit
    ) {
        runBusyJob {
            val prepared = try {
                repository.prepareTempImageForCrop(uri, lockPortrait)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            onPrepared(prepared)
        }
    }

    fun createDocumentFromCroppedFile(
        title: String,
        sourceFile: File,
        quad: NormalizedQuad,
        onCreated: (Long?) -> Unit
    ) {
        runBusyJob {
            val id = try {
                repository.createDocumentFromCroppedFile(
                    title = title,
                    sourceFile = sourceFile,
                    quad = quad,
                    folderId = selectedFolderId.value,
                    applyEnhancedFilter = true
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            onCreated(id)
        }
    }

    fun createDocumentFromUris(
        title: String,
        uris: List<Uri>,
        autoEnhance: Boolean = false,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false,
        onCreated: (Long?) -> Unit
    ) {
        runBusyJob {
            val id = try {
                repository.createDocumentFromUris(
                    title = title,
                    uris = uris,
                    folderId = selectedFolderId.value,
                    autoEnhance = autoEnhance,
                    applyExif = applyExif,
                    lockPortrait = lockPortrait
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            onCreated(id)
        }
    }

    fun importPdfDocument(
        pdfUri: Uri,
        onResult: (PdfImportSummary?) -> Unit
    ) {
        runBusyJob {
            val summary = try {
                repository.importPdfDocument(
                    pdfImportEngine = pdfImportEngine,
                    pdfUri = pdfUri,
                    folderId = selectedFolderId.value
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            onResult(summary)
        }
    }

    fun mergeDocuments(
        sourceDocIds: List<Long>,
        mergedTitle: String,
        onMerged: (Long?) -> Unit
    ) {
        runBusyJob {
            val id = try {
                repository.mergeDocuments(
                    sourceDocIds = sourceDocIds,
                    mergedTitle = mergedTitle,
                    folderId = selectedFolderId.value
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            onMerged(id)
        }
    }

    fun createIdCardDocument(
        title: String,
        frontUri: Uri,
        backUri: Uri,
        frontApplyExif: Boolean = true,
        frontLockPortrait: Boolean = false,
        backApplyExif: Boolean = true,
        backLockPortrait: Boolean = false,
        onCreated: (Long?) -> Unit
    ) {
        runBusyJob {
            val id = try {
                repository.createIdCardDocument(
                    title = title,
                    frontUri = frontUri,
                    backUri = backUri,
                    folderId = selectedFolderId.value,
                    frontApplyExif = frontApplyExif,
                    frontLockPortrait = frontLockPortrait,
                    backApplyExif = backApplyExif,
                    backLockPortrait = backLockPortrait
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            onCreated(id)
        }
    }

    fun renameDocument(docId: Long, newTitle: String) {
        viewModelScope.launch { runCatching { repository.renameDocument(docId, newTitle) } }
    }

    fun moveDocument(docId: Long, folderId: Long?) {
        viewModelScope.launch { runCatching { repository.moveDocument(docId, folderId) } }
    }

    fun deleteDocument(docId: Long) {
        viewModelScope.launch { runCatching { repository.deleteDocument(docId) } }
    }

    suspend fun getPagesForExport(docId: Long): List<PageEntity> = repository.getPages(docId)

    suspend fun runExport(title: String, pages: List<PageEntity>, options: ExportOptions): ExportResult {
        return exportEngine.exportDocument(title, pages, options)
    }

    class Factory(
        private val repository: DocumentRepository,
        private val preferences: UserPreferences,
        private val prefsState: StateFlow<UserPrefsState>,
        private val exportEngine: PdfExportEngine,
        private val pdfImportEngine: PdfImportEngine
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(
                repository,
                preferences,
                prefsState,
                exportEngine,
                pdfImportEngine
            ) as T
        }
    }
}

class DocumentViewModel(
    private val docId: Long,
    private val repository: DocumentRepository,
    val exportEngine: PdfExportEngine
) : ViewModel() {

    val document: StateFlow<DocumentEntity?> = repository.observeDocument(docId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val pages: StateFlow<List<PageEntity>> = repository.observePages(docId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val mutationMutex = Mutex()
    private val activeOps = AtomicInteger(0)
    private val isProcessing = MutableStateFlow(false)
    val processing: StateFlow<Boolean> = isProcessing.asStateFlow()

    private inline fun runSerializedMutation(crossinline block: suspend () -> Unit) {
        viewModelScope.launch {
            isProcessing.value = activeOps.incrementAndGet() > 0
            try {
                mutationMutex.withLock {
                    block()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep document viewer alive on storage/OOM failures
            } finally {
                isProcessing.value = activeOps.decrementAndGet().coerceAtLeast(0) > 0
            }
        }
    }

    fun renameDocument(title: String) {
        viewModelScope.launch { runCatching { repository.renameDocument(docId, title) } }
    }

    fun rotatePage(pageId: Long, deltaDegrees: Int = 90) {
        runSerializedMutation {
            repository.rotatePage(pageId, deltaDegrees)
        }
    }

    fun applyFilter(pageId: Long, filterType: PageFilterType) {
        runSerializedMutation {
            repository.applyFilter(pageId, filterType)
        }
    }

    fun applyFilterToAllPages(filterType: PageFilterType, onDone: (Int) -> Unit) {
        runSerializedMutation {
            val count = repository.applyFilterToAllPages(docId, filterType)
            onDone(count)
        }
    }

    fun applyManualCrop(pageId: Long, quad: NormalizedQuad) {
        runSerializedMutation {
            repository.applyManualCrop(pageId, quad)
        }
    }

    fun applyRedactions(pageId: Long, regions: List<NormalizedRect>) {
        runSerializedMutation {
            repository.redactPage(pageId, regions)
        }
    }

    fun splitPage(
        pageId: Long,
        splitRatio: Float,
        rtlOrder: Boolean,
        onDone: () -> Unit
    ) {
        runSerializedMutation {
            val ok = repository.splitPageIntoTwo(pageId, splitRatio, rtlOrder)
            if (ok) onDone()
        }
    }

    fun extractPagesToNewDocument(
        selectedPageIds: Set<Long>,
        newTitle: String,
        onCreated: (Long?) -> Unit
    ) {
        runSerializedMutation {
            val newId = try {
                repository.extractPagesToNewDocument(docId, selectedPageIds, newTitle)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            onCreated(newId)
        }
    }

    fun appendPages(
        uris: List<Uri>,
        autoEnhance: Boolean = false,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false,
        onAdded: (Int) -> Unit
    ) {
        runSerializedMutation {
            val added = try {
                repository.appendPagesFromUris(
                    docId = docId,
                    uris = uris,
                    autoEnhance = autoEnhance,
                    applyExif = applyExif,
                    lockPortrait = lockPortrait
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                0
            }
            onAdded(added)
        }
    }

    fun swapPages(fromIndex: Int, toIndex: Int, onDone: () -> Unit) {
        runSerializedMutation {
            repository.swapPage(docId, fromIndex, toIndex)
            onDone()
        }
    }

    fun deletePage(pageId: Long, onDocumentDeleted: () -> Unit) {
        runSerializedMutation {
            val docDeleted = repository.deletePage(docId, pageId)
            if (docDeleted) onDocumentDeleted()
        }
    }

    suspend fun runExport(title: String, currentPages: List<PageEntity>, options: ExportOptions): ExportResult {
        return exportEngine.exportDocument(title, currentPages, options)
    }

    class Factory(
        private val docId: Long,
        private val repository: DocumentRepository,
        private val exportEngine: PdfExportEngine
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DocumentViewModel(docId, repository, exportEngine) as T
        }
    }
}

class SettingsViewModel(
    private val repository: DocumentRepository,
    private val preferences: UserPreferences,
    val prefs: StateFlow<UserPrefsState>
) : ViewModel() {

    private val _storageStats = MutableStateFlow(StorageStats(0L, 0L))
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    init {
        refreshStorage()
    }

    fun refreshStorage() {
        viewModelScope.launch {
            runCatching { _storageStats.value = repository.getStorageStats() }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { runCatching { preferences.setThemeMode(mode) } }
    }

    fun setLanguage(lang: AppLanguage) {
        viewModelScope.launch { runCatching { preferences.setLanguage(lang) } }
    }

    fun setAutoLaunchScanner(enabled: Boolean) {
        viewModelScope.launch { runCatching { preferences.setAutoLaunchScanner(enabled) } }
    }

    fun setDefaultPageSize(size: PdfPageSize) {
        viewModelScope.launch { runCatching { preferences.setDefaultPageSize(size) } }
    }

    fun setScannerMode(mode: ScannerMode) {
        viewModelScope.launch { runCatching { preferences.setScannerMode(mode) } }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        viewModelScope.launch { runCatching { preferences.setBiometricLockEnabled(enabled) } }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch { runCatching { preferences.setAutoCheckUpdates(enabled) } }
    }

    fun recordUpdateCheck(timestampMs: Long) {
        viewModelScope.launch { runCatching { preferences.recordUpdateCheck(timestampMs) } }
    }

    fun clearTempCache(onCleared: () -> Unit) {
        viewModelScope.launch {
            runCatching {
                repository.clearTempCache()
                _storageStats.value = repository.getStorageStats()
            }
            onCleared()
        }
    }

    class Factory(
        private val repository: DocumentRepository,
        private val preferences: UserPreferences,
        private val prefsState: StateFlow<UserPrefsState>
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(repository, preferences, prefsState) as T
        }
    }
}
