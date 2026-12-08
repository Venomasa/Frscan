package com.frscan.app.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.frscan.app.OrientationNotice
import com.frscan.app.R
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
import com.frscan.app.data.prefs.ImportCleanMode
import com.frscan.app.data.storage.ImportProgress
import com.frscan.app.data.storage.ImportProgressListener
import com.frscan.app.data.storage.StorageStats
import com.frscan.app.engine.ExportOptions
import com.frscan.app.engine.ExportResult
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.NormalizedRect
import com.frscan.app.engine.PageFilterType
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.PdfImportEngine
import com.frscan.app.engine.PdfPasswordProtectedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

/** Locale-independent user message resolved by the UI (keeps Context out of ViewModels). */
sealed interface UiMessage {
    data class Text(@StringRes val res: Int, val args: List<Any> = emptyList()) : UiMessage
    data class Plural(@PluralsRes val res: Int, val count: Int, val args: List<Any> = listOf(count)) : UiMessage

    fun resolve(context: Context): String = when (this) {
        is Text -> context.getString(res, *args.toTypedArray())
        is Plural -> context.resources.getQuantityString(res, count, *args.toTypedArray())
    }
}

/**
 * One-shot results delivered through a buffered channel owned by the ViewModel, so they survive
 * configuration changes (rotation, dark-mode switch) instead of landing in a disposed composition.
 */
sealed interface HomeEvent {
    data class OpenDocument(val docId: Long) : HomeEvent
    data class Message(val message: UiMessage) : HomeEvent
    data object ClearIdCardInputs : HomeEvent
    /** The PDF needs a password; [wrongPassword] when the last one did not open it. */
    data class PdfPasswordRequired(val uri: Uri, val wrongPassword: Boolean) : HomeEvent
}

sealed interface DocumentEvent {
    data class Message(val message: UiMessage) : DocumentEvent
    data class OpenDocument(val docId: Long) : DocumentEvent
    data class ScrollToPage(val index: Int) : DocumentEvent
    data object ScrollToEnd : DocumentEvent
    data object DocumentDeleted : DocumentEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val repository: DocumentRepository,
    private val preferences: UserPreferences,
    val prefs: StateFlow<UserPrefsState>,
    val exportEngine: PdfExportEngine,
    private val pdfImportEngine: PdfImportEngine,
    private val orientationNotice: MutableStateFlow<OrientationNotice?>
) : ViewModel() {

    private val selectedFolderId = MutableStateFlow<Long?>(null)
    private val searchQuery = MutableStateFlow("")
    private val activeJobs = AtomicInteger(0)
    private val isBusy = MutableStateFlow(false)
    private val eventChannel = Channel<HomeEvent>(Channel.BUFFERED)
    val events: Flow<HomeEvent> = eventChannel.receiveAsFlow()

    private fun emit(event: HomeEvent) {
        eventChannel.trySend(event)
    }

    private inline fun runBusyJob(
        failure: UiMessage? = null,
        crossinline block: suspend () -> Unit
    ): Job {
        return viewModelScope.launch {
            isBusy.value = activeJobs.incrementAndGet() > 0
            try {
                block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Storage/security/OOM errors must never crash the process; tell the user instead
                failure?.let { emit(HomeEvent.Message(it)) }
            } finally {
                isBusy.value = activeJobs.decrementAndGet().coerceAtLeast(0) > 0
            }
        }
    }

    private val progressTracker = ImportProgressTracker()

    /** Progress of the running scan / import for the processing animation (null when idle). */
    val importProgress: StateFlow<ImportProgress?> = progressTracker.state
    private var importJob: Job? = null

    /**
     * Runs an import with the processing animation. [block] returns the event to send once the
     * animation has finished (so the document opens after the checkmark, not under it).
     */
    private inline fun runImportJob(
        failure: UiMessage,
        paced: Boolean,
        crossinline block: suspend (ImportProgressListener) -> HomeEvent?
    ) {
        importJob = runBusyJob(failure) {
            try {
                val event = block(progressTracker.listener(paced))
                progressTracker.finish(paced)
                event?.let { emit(it) }
            } finally {
                progressTracker.clear()
                repository.clearProgressPreviews()
            }
        }
    }

    /** Stops the running import; the repository removes everything it had written. */
    fun cancelImport() {
        val job = importJob ?: return
        if (job.isActive) {
            job.cancel()
            emit(HomeEvent.Message(UiMessage.Text(R.string.import_cancelled)))
        }
    }

    fun setImportCleanMode(mode: ImportCleanMode) {
        viewModelScope.launch { runCatching { preferences.setImportCleanMode(mode) } }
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
        runBusyJob(UiMessage.Text(R.string.edit_failed)) { repository.createFolder(name) }
    }

    fun renameFolder(folderId: Long, newName: String) {
        runBusyJob(UiMessage.Text(R.string.edit_failed)) { repository.renameFolder(folderId, newName) }
    }

    fun deleteFolder(folderId: Long) {
        runBusyJob(UiMessage.Text(R.string.edit_failed)) {
            repository.deleteFolder(folderId)
            if (selectedFolderId.value == folderId) {
                selectedFolderId.value = null
            }
        }
    }

    /**
     * @param fromSmartScanner true for ML Kit Document Scanner output, which is the only source the
     *   upside-down auto-fix inspects (gallery uses EXIF, Direct Camera locks portrait).
     */
    fun createDocumentFromUris(
        title: String,
        uris: List<Uri>,
        autoEnhance: Boolean = false,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false,
        fromSmartScanner: Boolean = false
    ) {
        runImportJob(UiMessage.Text(R.string.scan_failed), paced = uris.size == 1) { progress ->
            val outcome = repository.createDocumentFromUris(
                title = title,
                uris = uris,
                folderId = selectedFolderId.value,
                autoEnhance = autoEnhance,
                applyExif = applyExif,
                lockPortrait = lockPortrait,
                detectOrientation = fromSmartScanner && prefs.value.autoFixOrientation,
                progress = progress
            )
            if (outcome == null) {
                HomeEvent.Message(UiMessage.Text(R.string.scan_failed))
            } else {
                if (outcome.autoRotatedPageIds.isNotEmpty()) {
                    orientationNotice.value = OrientationNotice(outcome.docId, outcome.autoRotatedPageIds)
                }
                HomeEvent.OpenDocument(outcome.docId)
            }
        }
    }

    fun importPdfDocument(pdfUri: Uri, password: String? = null) {
        runImportJob(UiMessage.Text(R.string.pdf_import_failed), paced = false) { progress ->
            val summary = try {
                repository.importPdfDocument(
                    pdfImportEngine = pdfImportEngine,
                    pdfUri = pdfUri,
                    folderId = selectedFolderId.value,
                    progress = progress,
                    password = password
                )
            } catch (e: PdfPasswordProtectedException) {
                return@runImportJob HomeEvent.PdfPasswordRequired(pdfUri, e.wrongPassword)
            }
            if (summary == null) {
                return@runImportJob HomeEvent.Message(UiMessage.Text(R.string.pdf_import_failed))
            }
            if (summary.wasTruncated) {
                emit(
                    HomeEvent.Message(
                        UiMessage.Text(R.string.pdf_import_truncated, listOf(summary.importedPages, summary.totalPages))
                    )
                )
            }
            HomeEvent.OpenDocument(summary.docId)
        }
    }

    fun mergeDocuments(sourceDocIds: List<Long>, mergedTitle: String) {
        runBusyJob(UiMessage.Text(R.string.edit_failed)) {
            val id = repository.mergeDocuments(
                sourceDocIds = sourceDocIds,
                mergedTitle = mergedTitle,
                folderId = selectedFolderId.value
            )
            emit(openOrFail(id, R.string.edit_failed))
        }
    }

    fun createIdCardDocument(
        title: String,
        frontUri: Uri,
        backUri: Uri,
        frontApplyExif: Boolean = true,
        frontLockPortrait: Boolean = false,
        backApplyExif: Boolean = true,
        backLockPortrait: Boolean = false
    ) {
        runImportJob(UiMessage.Text(R.string.scan_failed), paced = true) { progress ->
            try {
                val id = repository.createIdCardDocument(
                    title = title,
                    frontUri = frontUri,
                    backUri = backUri,
                    folderId = selectedFolderId.value,
                    frontApplyExif = frontApplyExif,
                    frontLockPortrait = frontLockPortrait,
                    backApplyExif = backApplyExif,
                    backLockPortrait = backLockPortrait,
                    progress = progress
                )
                openOrFail(id, R.string.scan_failed)
            } finally {
                emit(HomeEvent.ClearIdCardInputs)
            }
        }
    }

    fun renameDocument(docId: Long, newTitle: String) {
        runBusyJob(UiMessage.Text(R.string.edit_failed)) { repository.renameDocument(docId, newTitle) }
    }

    fun moveDocument(docId: Long, folderId: Long?) {
        runBusyJob(UiMessage.Text(R.string.edit_failed)) { repository.moveDocument(docId, folderId) }
    }

    fun deleteDocument(docId: Long) {
        runBusyJob(UiMessage.Text(R.string.edit_failed)) { repository.deleteDocument(docId) }
    }

    suspend fun getPagesForExport(docId: Long): List<PageEntity> = repository.getPages(docId)

    suspend fun runExport(title: String, pages: List<PageEntity>, options: ExportOptions): ExportResult {
        return exportEngine.exportDocument(title, pages, options)
    }

    private fun openOrFail(docId: Long?, @StringRes failure: Int): HomeEvent =
        if (docId != null) HomeEvent.OpenDocument(docId) else HomeEvent.Message(UiMessage.Text(failure))

    class Factory(
        private val repository: DocumentRepository,
        private val preferences: UserPreferences,
        private val prefsState: StateFlow<UserPrefsState>,
        private val exportEngine: PdfExportEngine,
        private val pdfImportEngine: PdfImportEngine,
        private val orientationNotice: MutableStateFlow<OrientationNotice?>
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(
                repository,
                preferences,
                prefsState,
                exportEngine,
                pdfImportEngine,
                orientationNotice
            ) as T
        }
    }
}

class DocumentViewModel(
    private val docId: Long,
    private val repository: DocumentRepository,
    val exportEngine: PdfExportEngine,
    private val preferences: UserPreferences,
    private val prefs: StateFlow<UserPrefsState>,
    private val orientationNotice: MutableStateFlow<OrientationNotice?>
) : ViewModel() {

    val document: StateFlow<DocumentEntity?> = repository.observeDocument(docId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val pages: StateFlow<List<PageEntity>> = repository.observePages(docId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val mutationMutex = Mutex()
    private val activeOps = AtomicInteger(0)
    private val isProcessing = MutableStateFlow(false)
    val processing: StateFlow<Boolean> = isProcessing.asStateFlow()

    private val eventChannel = Channel<DocumentEvent>(Channel.BUFFERED)
    val events: Flow<DocumentEvent> = eventChannel.receiveAsFlow()

    private fun emit(event: DocumentEvent) {
        eventChannel.trySend(event)
    }

    private val editFailed = UiMessage.Text(R.string.edit_failed)

    private inline fun runSerializedMutation(
        failure: UiMessage = editFailed,
        crossinline block: suspend () -> Unit
    ): Job {
        return viewModelScope.launch {
            isProcessing.value = activeOps.incrementAndGet() > 0
            try {
                mutationMutex.withLock {
                    block()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep the viewer alive on storage/OOM failures, but never fail silently
                emit(DocumentEvent.Message(failure))
            } finally {
                isProcessing.value = activeOps.decrementAndGet().coerceAtLeast(0) > 0
            }
        }
    }

    private fun failIfNot(ok: Boolean, failure: UiMessage = editFailed) {
        if (!ok) emit(DocumentEvent.Message(failure))
    }

    fun renameDocument(title: String) {
        runSerializedMutation { repository.renameDocument(docId, title) }
    }

    fun rotatePage(pageId: Long, deltaDegrees: Int = 90) {
        runSerializedMutation { failIfNot(repository.rotatePage(pageId, deltaDegrees)) }
    }

    fun rotateAllPages180() {
        runSerializedMutation {
            val count = repository.rotatePages(docId, pageIds = null, deltaDegrees = 180)
            if (count > 0) {
                emit(DocumentEvent.Message(UiMessage.Plural(R.plurals.rotated_all_count, count)))
            } else {
                emit(DocumentEvent.Message(editFailed))
            }
        }
    }

    /** Reverts an upside-down auto-fix by flipping the affected pages back. */
    fun undoOrientationFix(pageIds: List<Long>) {
        runSerializedMutation { repository.rotatePages(docId, pageIds, deltaDegrees = 180) }
    }

    fun applyFilter(pageId: Long, filterType: PageFilterType) {
        runSerializedMutation { failIfNot(repository.applyFilter(pageId, filterType)) }
    }

    fun applyFilterToAllPages(filterType: PageFilterType) {
        runSerializedMutation {
            val count = repository.applyFilterToAllPages(docId, filterType)
            if (count > 0) {
                emit(DocumentEvent.Message(UiMessage.Plural(R.plurals.filter_applied_all, count)))
            } else {
                emit(DocumentEvent.Message(editFailed))
            }
        }
    }

    /** Undo Auto-clean: brings back the uncropped photo kept for this page at import. */
    fun restoreAutoClean(pageId: Long) {
        runSerializedMutation {
            val ok = repository.restorePageSource(pageId)
            emit(DocumentEvent.Message(if (ok) UiMessage.Text(R.string.auto_clean_undone) else editFailed))
        }
    }

    fun applyManualCrop(pageId: Long, quad: NormalizedQuad) {
        runSerializedMutation { failIfNot(repository.applyManualCrop(pageId, quad)) }
    }

    fun applyRedactions(pageId: Long, regions: List<NormalizedRect>) {
        val failure = UiMessage.Text(R.string.redact_failed)
        runSerializedMutation(failure) { failIfNot(repository.redactPage(pageId, regions), failure) }
    }

    fun splitPage(pageId: Long, splitRatio: Float, rtlOrder: Boolean) {
        runSerializedMutation { failIfNot(repository.splitPageIntoTwo(pageId, splitRatio, rtlOrder)) }
    }

    fun extractPagesToNewDocument(selectedPageIds: Set<Long>, newTitle: String) {
        runSerializedMutation {
            val newId = repository.extractPagesToNewDocument(docId, selectedPageIds, newTitle)
            if (newId != null) emit(DocumentEvent.OpenDocument(newId)) else emit(DocumentEvent.Message(editFailed))
        }
    }

    fun appendPages(
        uris: List<Uri>,
        autoEnhance: Boolean = false,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false,
        fromSmartScanner: Boolean = false
    ) {
        val failure = UiMessage.Text(R.string.add_pages_failed)
        val paced = uris.size == 1
        importJob = runSerializedMutation(failure) {
            try {
                val outcome = repository.appendPagesFromUris(
                    docId = docId,
                    uris = uris,
                    autoEnhance = autoEnhance,
                    applyExif = applyExif,
                    lockPortrait = lockPortrait,
                    detectOrientation = fromSmartScanner && prefs.value.autoFixOrientation,
                    progress = progressTracker.listener(paced)
                )
                progressTracker.finish(paced)
                if (outcome.addedPages > 0) {
                    if (outcome.autoRotatedPageIds.isNotEmpty()) {
                        orientationNotice.value = OrientationNotice(docId, outcome.autoRotatedPageIds)
                    }
                    emit(DocumentEvent.ScrollToEnd)
                } else {
                    emit(DocumentEvent.Message(failure))
                }
            } finally {
                progressTracker.clear()
                repository.clearProgressPreviews()
            }
        }
    }

    private val progressTracker = ImportProgressTracker()

    /** Progress of pages being added, for the processing animation (null when idle). */
    val importProgress: StateFlow<ImportProgress?> = progressTracker.state
    private var importJob: Job? = null

    fun cancelImport() {
        val job = importJob ?: return
        if (job.isActive) {
            job.cancel()
            emit(DocumentEvent.Message(UiMessage.Text(R.string.import_cancelled)))
        }
    }

    fun setImportCleanMode(mode: ImportCleanMode) {
        viewModelScope.launch { runCatching { preferences.setImportCleanMode(mode) } }
    }

    fun swapPages(fromIndex: Int, toIndex: Int) {
        runSerializedMutation {
            repository.swapPage(docId, fromIndex, toIndex)
            emit(DocumentEvent.ScrollToPage(toIndex))
        }
    }

    fun deletePage(pageId: Long) {
        runSerializedMutation {
            val docDeleted = repository.deletePage(docId, pageId)
            if (docDeleted) emit(DocumentEvent.DocumentDeleted)
        }
    }

    suspend fun runExport(title: String, currentPages: List<PageEntity>, options: ExportOptions): ExportResult {
        return exportEngine.exportDocument(title, currentPages, options)
    }

    class Factory(
        private val docId: Long,
        private val repository: DocumentRepository,
        private val exportEngine: PdfExportEngine,
        private val preferences: UserPreferences,
        private val prefsState: StateFlow<UserPrefsState>,
        private val orientationNotice: MutableStateFlow<OrientationNotice?>
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DocumentViewModel(docId, repository, exportEngine, preferences, prefsState, orientationNotice) as T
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

    fun setAutoFixOrientation(enabled: Boolean) {
        viewModelScope.launch { runCatching { preferences.setAutoFixOrientation(enabled) } }
    }

    fun setImportCleanMode(mode: ImportCleanMode) {
        viewModelScope.launch { runCatching { preferences.setImportCleanMode(mode) } }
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

    fun removeKeptOriginals(onDone: (Int) -> Unit) {
        viewModelScope.launch {
            val removed = runCatching { repository.removeKeptOriginals() }.getOrDefault(0)
            runCatching { _storageStats.value = repository.getStorageStats() }
            onDone(removed)
        }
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
