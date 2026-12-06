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
import com.frscan.app.data.storage.PreparedCropSource
import com.frscan.app.data.storage.StorageStats
import com.frscan.app.engine.ExportOptions
import com.frscan.app.engine.ExportResult
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.NormalizedRect
import com.frscan.app.engine.PageFilterType
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.PdfImportEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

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
    private val isBusy = MutableStateFlow(false)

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

    fun selectFolder(folderId: Long?) {
        selectedFolderId.value = folderId
    }

    fun updateSearchQuery(newQuery: String) {
        searchQuery.value = newQuery
    }

    fun toggleGridView(grid: Boolean) {
        viewModelScope.launch { preferences.setViewAsGrid(grid) }
    }

    fun createFolder(name: String) {
        viewModelScope.launch { repository.createFolder(name) }
    }

    fun prepareTempCrop(
        uri: Uri,
        lockPortrait: Boolean,
        onPrepared: (PreparedCropSource?) -> Unit
    ) {
        viewModelScope.launch {
            isBusy.value = true
            try {
                val prepared = repository.prepareTempImageForCrop(uri, lockPortrait)
                onPrepared(prepared)
            } finally {
                isBusy.value = false
            }
        }
    }

    fun createDocumentFromCroppedFile(
        title: String,
        sourceFile: File,
        quad: NormalizedQuad,
        onCreated: (Long?) -> Unit
    ) {
        viewModelScope.launch {
            isBusy.value = true
            try {
                val id = repository.createDocumentFromCroppedFile(
                    title = title,
                    sourceFile = sourceFile,
                    quad = quad,
                    folderId = selectedFolderId.value,
                    applyEnhancedFilter = true
                )
                onCreated(id)
            } finally {
                isBusy.value = false
            }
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
        viewModelScope.launch {
            isBusy.value = true
            try {
                val id = repository.createDocumentFromUris(
                    title = title,
                    uris = uris,
                    folderId = selectedFolderId.value,
                    autoEnhance = autoEnhance,
                    applyExif = applyExif,
                    lockPortrait = lockPortrait
                )
                onCreated(id)
            } finally {
                isBusy.value = false
            }
        }
    }

    fun importPdfDocument(
        pdfUri: Uri,
        onResult: (Long?) -> Unit
    ) {
        viewModelScope.launch {
            isBusy.value = true
            try {
                val id = repository.importPdfDocument(
                    pdfImportEngine = pdfImportEngine,
                    pdfUri = pdfUri,
                    folderId = selectedFolderId.value
                )
                onResult(id)
            } finally {
                isBusy.value = false
            }
        }
    }

    fun mergeDocuments(
        sourceDocIds: List<Long>,
        mergedTitle: String,
        onMerged: (Long?) -> Unit
    ) {
        viewModelScope.launch {
            isBusy.value = true
            try {
                val id = repository.mergeDocuments(
                    sourceDocIds = sourceDocIds,
                    mergedTitle = mergedTitle,
                    folderId = selectedFolderId.value
                )
                onMerged(id)
            } finally {
                isBusy.value = false
            }
        }
    }

    fun createIdCardDocument(
        title: String,
        frontUri: Uri,
        backUri: Uri,
        onCreated: (Long?) -> Unit
    ) {
        viewModelScope.launch {
            isBusy.value = true
            try {
                val id = repository.createIdCardDocument(
                    title = title,
                    frontUri = frontUri,
                    backUri = backUri,
                    folderId = selectedFolderId.value
                )
                onCreated(id)
            } finally {
                isBusy.value = false
            }
        }
    }

    fun renameDocument(docId: Long, newTitle: String) {
        viewModelScope.launch { repository.renameDocument(docId, newTitle) }
    }

    fun moveDocument(docId: Long, folderId: Long?) {
        viewModelScope.launch { repository.moveDocument(docId, folderId) }
    }

    fun deleteDocument(docId: Long) {
        viewModelScope.launch { repository.deleteDocument(docId) }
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

    private val isProcessing = MutableStateFlow(false)
    val processing: StateFlow<Boolean> = isProcessing.asStateFlow()

    fun renameDocument(title: String) {
        viewModelScope.launch { repository.renameDocument(docId, title) }
    }

    fun rotatePage(pageId: Long, deltaDegrees: Int = 90) {
        viewModelScope.launch {
            isProcessing.value = true
            try {
                repository.rotatePage(pageId, deltaDegrees)
            } finally {
                isProcessing.value = false
            }
        }
    }

    fun applyFilter(pageId: Long, filterType: PageFilterType) {
        viewModelScope.launch {
            isProcessing.value = true
            try {
                repository.applyFilter(pageId, filterType)
            } finally {
                isProcessing.value = false
            }
        }
    }

    fun applyManualCrop(pageId: Long, quad: NormalizedQuad) {
        viewModelScope.launch {
            isProcessing.value = true
            try {
                repository.applyManualCrop(pageId, quad)
            } finally {
                isProcessing.value = false
            }
        }
    }

    fun applyRedactions(pageId: Long, regions: List<NormalizedRect>) {
        viewModelScope.launch {
            isProcessing.value = true
            try {
                repository.redactPage(pageId, regions)
            } finally {
                isProcessing.value = false
            }
        }
    }

    fun splitPage(
        pageId: Long,
        splitRatio: Float,
        rtlOrder: Boolean,
        onDone: () -> Unit
    ) {
        viewModelScope.launch {
            isProcessing.value = true
            try {
                repository.splitPageIntoTwo(pageId, splitRatio, rtlOrder)
                onDone()
            } finally {
                isProcessing.value = false
            }
        }
    }

    fun extractPagesToNewDocument(
        selectedPageIds: Set<Long>,
        newTitle: String,
        onCreated: (Long?) -> Unit
    ) {
        viewModelScope.launch {
            isProcessing.value = true
            try {
                val newId = repository.extractPagesToNewDocument(docId, selectedPageIds, newTitle)
                onCreated(newId)
            } finally {
                isProcessing.value = false
            }
        }
    }

    fun appendPages(
        uris: List<Uri>,
        autoEnhance: Boolean = false,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false,
        onAdded: (Int) -> Unit
    ) {
        viewModelScope.launch {
            isProcessing.value = true
            try {
                val added = repository.appendPagesFromUris(
                    docId = docId,
                    uris = uris,
                    autoEnhance = autoEnhance,
                    applyExif = applyExif,
                    lockPortrait = lockPortrait
                )
                onAdded(added)
            } finally {
                isProcessing.value = false
            }
        }
    }

    fun swapPages(fromIndex: Int, toIndex: Int, onDone: () -> Unit) {
        viewModelScope.launch {
            isProcessing.value = true
            try {
                repository.swapPage(docId, fromIndex, toIndex)
                onDone()
            } finally {
                isProcessing.value = false
            }
        }
    }

    fun deletePage(pageId: Long, onDocumentDeleted: () -> Unit) {
        viewModelScope.launch {
            isProcessing.value = true
            try {
                val docDeleted = repository.deletePage(docId, pageId)
                if (docDeleted) onDocumentDeleted()
            } finally {
                isProcessing.value = false
            }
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
            _storageStats.value = repository.getStorageStats()
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { preferences.setThemeMode(mode) }
    }

    fun setLanguage(lang: AppLanguage) {
        viewModelScope.launch { preferences.setLanguage(lang) }
    }

    fun setAutoLaunchScanner(enabled: Boolean) {
        viewModelScope.launch { preferences.setAutoLaunchScanner(enabled) }
    }

    fun setDefaultPageSize(size: PdfPageSize) {
        viewModelScope.launch { preferences.setDefaultPageSize(size) }
    }

    fun setScannerMode(mode: ScannerMode) {
        viewModelScope.launch { preferences.setScannerMode(mode) }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setBiometricLockEnabled(enabled) }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch { preferences.setAutoCheckUpdates(enabled) }
    }

    fun recordUpdateCheck(timestampMs: Long) {
        viewModelScope.launch { preferences.recordUpdateCheck(timestampMs) }
    }

    fun clearTempCache(onCleared: () -> Unit) {
        viewModelScope.launch {
            repository.clearTempCache()
            _storageStats.value = repository.getStorageStats()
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
