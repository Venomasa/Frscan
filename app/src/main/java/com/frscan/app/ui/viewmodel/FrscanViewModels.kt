package com.frscan.app.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.frscan.app.BuildConfig
import com.frscan.app.OrientationNotice
import com.frscan.app.R
import com.frscan.app.data.backup.AutoBackupRunner
import com.frscan.app.data.backup.BackupFormatException
import com.frscan.app.data.backup.BackupManager
import com.frscan.app.data.backup.BackupPasswordRequiredException
import com.frscan.app.data.backup.SaveFolder
import com.frscan.app.data.backup.UriStreams
import com.frscan.app.data.db.DocumentEntity
import com.frscan.app.data.db.DocumentWithMeta
import com.frscan.app.data.db.FolderEntity
import com.frscan.app.data.db.PageEntity
import com.frscan.app.data.db.TagEntity
import com.frscan.app.data.prefs.AppLanguage
import com.frscan.app.data.prefs.DocumentSort
import com.frscan.app.data.prefs.ImportCleanMode
import com.frscan.app.data.prefs.PdfPageSize
import com.frscan.app.data.prefs.ScannerMode
import com.frscan.app.data.prefs.ThemeMode
import com.frscan.app.data.prefs.UserPreferences
import com.frscan.app.data.prefs.UserPrefsState
import com.frscan.app.data.repository.DocumentRepository
import com.frscan.app.data.storage.ImportProgress
import com.frscan.app.data.storage.ImportProgressListener
import com.frscan.app.data.storage.StorageStats
import com.frscan.app.engine.DewarpField
import com.frscan.app.engine.DocumentSorting
import com.frscan.app.engine.EraseStroke
import com.frscan.app.engine.ExportOptions
import com.frscan.app.engine.ExportResult
import com.frscan.app.engine.IdCardTemplate
import com.frscan.app.engine.Markup
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.NormalizedRect
import com.frscan.app.engine.PageFilterType
import com.frscan.app.engine.PageText
import com.frscan.app.engine.PageTextReader
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.PdfImportEngine
import com.frscan.app.engine.PdfPasswordProtectedException
import com.frscan.app.engine.TitleSuggester
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
    data class OpenDocument(val docId: Long, val initialPage: Int = 0) : HomeEvent
    data class Message(val message: UiMessage) : HomeEvent
    data object ClearIdCardInputs : HomeEvent
    /** The PDF needs a password; [wrongPassword] when the last one did not open it. */
    data class PdfPasswordRequired(val uri: Uri, val wrongPassword: Boolean) : HomeEvent
    /** A document went to the trash; the UI offers Undo. */
    data class MovedToTrash(val docId: Long) : HomeEvent
}

sealed interface DocumentEvent {
    data class Message(val message: UiMessage) : DocumentEvent
    data class OpenDocument(val docId: Long) : DocumentEvent
    data class ScrollToPage(val index: Int) : DocumentEvent
    data object ScrollToEnd : DocumentEvent
    data object DocumentDeleted : DocumentEvent
}

sealed interface SettingsEvent {
    data class Message(val message: UiMessage) : SettingsEvent
    data class BackupPasswordRequired(val uri: Uri, val wrongPassword: Boolean) : SettingsEvent
    data class SaveFolderAdopted(val success: Boolean) : SettingsEvent
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class HomeViewModel(
    private val repository: DocumentRepository,
    private val preferences: UserPreferences,
    val prefs: StateFlow<UserPrefsState>,
    val exportEngine: PdfExportEngine,
    private val pdfImportEngine: PdfImportEngine,
    private val orientationNotice: MutableStateFlow<OrientationNotice?>,
    private val textReader: PageTextReader
) : ViewModel() {

    /** A name for document [docId] taken from the text of its first page, or null when none was found. */
    suspend fun suggestTitle(docId: Long): String? {
        val first = repository.getPages(docId).firstOrNull() ?: return null
        val text = textReader.readOnce(first.processedPath, first.updatedAt) ?: return null
        runCatching { repository.indexPageOcr(first, text) }
        return TitleSuggester.suggest(text)
    }

    private val selectedFolderId = MutableStateFlow<Long?>(null)
    private val selectedTagId = MutableStateFlow<Long?>(null)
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

    val tags: StateFlow<List<TagEntity>> = repository.observeTags()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val documentTagIds: StateFlow<Map<Long, Set<Long>>> = repository.observeAllDocumentTags()
        .map { refs -> refs.groupBy({ it.documentId }, { it.tagId }).mapValues { it.value.toSet() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val activeDocumentCount: StateFlow<Int> = repository.observeActiveCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val activeFolderId: StateFlow<Long?> = selectedFolderId.asStateFlow()
    val activeTagId: StateFlow<Long?> = selectedTagId.asStateFlow()
    val query: StateFlow<String> = searchQuery.asStateFlow()
    val busy: StateFlow<Boolean> = isBusy.asStateFlow()

    // Sizes are only measured for "Largest first", and re-measured when a document changes
    private val sizeCache = HashMap<Long, Pair<Long, Long>>()

    private suspend fun sizesFor(docs: List<DocumentWithMeta>): Map<Long, Long> {
        val stale = docs.filter { sizeCache[it.id]?.first != it.updatedAt }.map { it.id }
        if (stale.isNotEmpty()) {
            val measured = runCatching { repository.documentSizes(stale) }.getOrDefault(emptyMap())
            docs.forEach { doc -> measured[doc.id]?.let { sizeCache[doc.id] = doc.updatedAt to it } }
        }
        return docs.associate { it.id to (sizeCache[it.id]?.second ?: 0L) }
    }

    private val sortOrder = prefs.map { it.documentSort }.distinctUntilChanged()

    private val debouncedQuery: Flow<String> = searchQuery
        .debounce { q -> if (q.isBlank()) 0L else 200L }
        .distinctUntilChanged()

    val documents: StateFlow<List<DocumentWithMeta>> = combine(
        selectedFolderId,
        selectedTagId,
        debouncedQuery
    ) { folder, tag, q -> Triple(folder, tag, q) }
        .flatMapLatest { (folder, tag, q) ->
            combine(repository.observeDocuments(folder, q, tag), sortOrder) { docs, sort -> docs to sort }
        }
        .mapLatest { (docs, sort) ->
            val sizes = if (sort == DocumentSort.SIZE) sizesFor(docs) else emptyMap()
            DocumentSorting.sort(docs, sort, sizes)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Map of documentId -> 0-based first page index matched by the current OCR full-text query. */
    val ocrMatchPages: StateFlow<Map<Long, Int>> = debouncedQuery
        .mapLatest { q ->
            if (q.isBlank()) emptyMap() else repository.findOcrSearchHits(q)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    fun selectFolder(folderId: Long?) {
        selectedFolderId.value = folderId
    }

    fun selectTag(tagId: Long?) {
        selectedTagId.value = if (selectedTagId.value == tagId) null else tagId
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

    fun createTag(name: String, colorArgb: Int) {
        runBusyJob(UiMessage.Text(R.string.edit_failed)) { repository.createTag(name, colorArgb) }
    }

    fun deleteTag(tagId: Long) {
        runBusyJob(UiMessage.Text(R.string.edit_failed)) {
            repository.deleteTag(tagId)
            if (selectedTagId.value == tagId) {
                selectedTagId.value = null
            }
        }
    }

    fun toggleDocumentTag(docId: Long, tagId: Long, attach: Boolean) {
        runBusyJob(UiMessage.Text(R.string.edit_failed)) {
            repository.toggleDocumentTag(docId, tagId, attach)
        }
    }

    /**
     * Every photo source (smart scanner, gallery, Direct Camera, shared images) goes through the
     * orientation auto-fix when it is enabled: pages photographed sideways or returned upside down
     * are turned upright non-destructively and can be undone from the snackbar.
     */
    fun createDocumentFromUris(
        /** The built-in name; the user's name template, when set, takes its place. */
        title: String,
        uris: List<Uri>,
        autoEnhance: Boolean = false,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false
    ) {
        runImportJob(UiMessage.Text(R.string.scan_failed), paced = uris.size == 1) { progress ->
            val outcome = repository.createDocumentFromUris(
                title = repository.newDocumentTitle(prefs.value.nameTemplate, title),
                uris = uris,
                folderId = selectedFolderId.value,
                autoEnhance = autoEnhance,
                applyExif = applyExif,
                lockPortrait = lockPortrait,
                detectOrientation = prefs.value.autoFixOrientation,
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
        backLockPortrait: Boolean = false,
        template: IdCardTemplate = IdCardTemplate.LARGE_A4,
        frontRotationDeg: Int? = null,
        backRotationDeg: Int? = null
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
                    template = template,
                    frontRotationDeg = frontRotationDeg,
                    backRotationDeg = backRotationDeg,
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

    fun moveDocuments(docIds: Set<Long>, folderId: Long?) {
        if (docIds.isEmpty()) return
        runBusyJob(UiMessage.Text(R.string.edit_failed)) {
            repository.moveDocuments(docIds, folderId)
            emit(HomeEvent.Message(UiMessage.Plural(R.plurals.batch_moved_msg, docIds.size)))
        }
    }

    fun moveToTrash(docId: Long) {
        runBusyJob(UiMessage.Text(R.string.edit_failed)) {
            repository.moveToTrash(docId)
            emit(HomeEvent.MovedToTrash(docId))
        }
    }

    fun moveToTrashBatch(docIds: Set<Long>) {
        if (docIds.isEmpty()) return
        runBusyJob(UiMessage.Text(R.string.edit_failed)) {
            repository.moveToTrashBatch(docIds)
            emit(HomeEvent.Message(UiMessage.Plural(R.plurals.batch_trashed_msg, docIds.size)))
        }
    }

    fun restoreFromTrash(docId: Long) {
        runBusyJob(UiMessage.Text(R.string.edit_failed)) { repository.restoreFromTrash(docId) }
    }

    fun setPinned(docId: Long, pinned: Boolean) {
        runBusyJob(UiMessage.Text(R.string.edit_failed)) { repository.setPinned(docId, pinned) }
    }

    fun setPinnedBatch(docIds: Set<Long>, pinned: Boolean) {
        if (docIds.isEmpty()) return
        runBusyJob(UiMessage.Text(R.string.edit_failed)) {
            repository.setPinnedBatch(docIds, pinned)
            emit(HomeEvent.Message(UiMessage.Plural(R.plurals.batch_pinned_msg, docIds.size)))
        }
    }

    fun setDocumentSort(sort: DocumentSort) {
        viewModelScope.launch { runCatching { preferences.setDocumentSort(sort) } }
    }

    suspend fun getPagesForExport(docId: Long): List<PageEntity> = repository.getPages(docId)

    suspend fun runExport(
        title: String,
        pages: List<PageEntity>,
        options: ExportOptions,
        onTextProgress: ((Int, Int) -> Unit)? = null
    ): ExportResult {
        return exportEngine.exportDocument(title, pages, options, onTextProgress)
    }

    private fun openOrFail(docId: Long?, @StringRes failure: Int): HomeEvent =
        if (docId != null) HomeEvent.OpenDocument(docId) else HomeEvent.Message(UiMessage.Text(failure))

    class Factory(
        private val repository: DocumentRepository,
        private val preferences: UserPreferences,
        private val prefsState: StateFlow<UserPrefsState>,
        private val exportEngine: PdfExportEngine,
        private val pdfImportEngine: PdfImportEngine,
        private val orientationNotice: MutableStateFlow<OrientationNotice?>,
        private val textReader: PageTextReader
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(
                repository,
                preferences,
                prefsState,
                exportEngine,
                pdfImportEngine,
                orientationNotice,
                textReader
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
    private val orientationNotice: MutableStateFlow<OrientationNotice?>,
    private val textReader: PageTextReader
) : ViewModel() {

    val document: StateFlow<DocumentEntity?> = repository.observeDocument(docId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val pages: StateFlow<List<PageEntity>> = repository.observePages(docId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allTags: StateFlow<List<TagEntity>> = repository.observeTags()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val documentTags: StateFlow<List<TagEntity>> = repository.observeTagsForDocument(docId)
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

    fun toggleTag(tagId: Long, attach: Boolean) {
        runSerializedMutation { repository.toggleDocumentTag(docId, tagId, attach) }
    }

    fun createAndAttachTag(name: String, colorArgb: Int) {
        runSerializedMutation {
            val tagId = repository.createTag(name, colorArgb) ?: return@runSerializedMutation
            repository.toggleDocumentTag(docId, tagId, true)
        }
    }

    fun rotatePage(pageId: Long, deltaDegrees: Int = 90) {
        runSerializedMutation { failIfNot(repository.rotatePage(pageId, deltaDegrees)) }
    }

    fun resetPageRotation(pageId: Long) {
        runSerializedMutation { repository.resetPagesRotation(docId, listOf(pageId)) }
    }

    fun rotatePages(pageIds: Set<Long>, deltaDegrees: Int = 90) {
        if (pageIds.isEmpty()) return
        runSerializedMutation {
            val count = repository.rotatePages(docId, pageIds, deltaDegrees)
            if (count > 0) {
                emit(DocumentEvent.Message(UiMessage.Plural(R.plurals.batch_pages_rotated, count)))
            } else {
                emit(DocumentEvent.Message(editFailed))
            }
        }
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

    /** Reverts the import orientation auto-fix (any turn) by showing the pages as captured. */
    fun undoOrientationFix(pageIds: List<Long>) {
        runSerializedMutation { repository.resetPagesRotation(docId, pageIds) }
    }

    fun applyFilter(pageId: Long, filterType: PageFilterType) {
        runSerializedMutation { failIfNot(repository.applyFilter(pageId, filterType)) }
    }

    fun applyFilterToPages(pageIds: Set<Long>, filterType: PageFilterType) {
        if (pageIds.isEmpty()) return
        runSerializedMutation {
            val count = repository.applyFilterToPages(docId, pageIds, filterType)
            if (count > 0) {
                emit(DocumentEvent.Message(UiMessage.Plural(R.plurals.batch_pages_filtered, count)))
            }
        }
    }

    fun applyFilterToAllPages(filterType: PageFilterType) {
        runSerializedMutation {
            val count = repository.applyFilterToAllPages(docId, filterType)
            if (count > 0) {
                emit(DocumentEvent.Message(UiMessage.Plural(R.plurals.filter_applied_all, count)))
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

    fun applyMarkup(pageId: Long, markups: List<Markup>) {
        runSerializedMutation { failIfNot(repository.markupPage(pageId, markups)) }
    }

    /**
     * Reads the text on [page] (cached per page version) and saves it to the offline FTS4 index
     * so full-text search on HomeScreen finds this page immediately.
     */
    suspend fun readPageText(page: PageEntity): PageText? {
        val text = textReader.readOnce(page.processedPath, page.updatedAt) ?: return null
        runCatching { repository.indexPageOcr(page, text) }
        return text
    }

    /** A document name taken from the text of the first page, or null when none was found. */
    suspend fun suggestTitle(): String? {
        val first = pages.value.firstOrNull() ?: return null
        return readPageText(first)?.let(TitleSuggester::suggest)
    }

    fun flattenPage(pageId: Long, field: DewarpField, fieldWidth: Int) {
        runSerializedMutation { failIfNot(repository.flattenPage(pageId, field, fieldWidth)) }
    }

    fun erasePage(pageId: Long, strokes: List<EraseStroke>) {
        runSerializedMutation { failIfNot(repository.erasePage(pageId, strokes)) }
    }

    fun splitPage(pageId: Long, splitRatio: Float, rtlOrder: Boolean) {
        // The next split starts with the same page order (Arabic books on an English phone and back)
        viewModelScope.launch { runCatching { preferences.setBookSplitRightFirst(rtlOrder) } }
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
        lockPortrait: Boolean = false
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
                    detectOrientation = prefs.value.autoFixOrientation,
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

    fun reorderPages(orderedPageIds: List<Long>) {
        runSerializedMutation {
            repository.reorderPages(docId, orderedPageIds)
        }
    }

    fun deletePages(pageIds: Set<Long>) {
        if (pageIds.isEmpty()) return
        runSerializedMutation {
            val count = pageIds.size
            val docDeleted = repository.deletePages(docId, pageIds)
            if (docDeleted) {
                emit(DocumentEvent.DocumentDeleted)
            } else {
                emit(DocumentEvent.Message(UiMessage.Plural(R.plurals.batch_pages_deleted, count)))
            }
        }
    }

    fun deletePage(pageId: Long) {
        runSerializedMutation {
            val docDeleted = repository.deletePage(docId, pageId)
            if (docDeleted) emit(DocumentEvent.DocumentDeleted)
        }
    }

    suspend fun runExport(
        title: String,
        currentPages: List<PageEntity>,
        options: ExportOptions,
        onTextProgress: ((Int, Int) -> Unit)? = null
    ): ExportResult {
        return exportEngine.exportDocument(title, currentPages, options, onTextProgress)
    }

    class Factory(
        private val docId: Long,
        private val repository: DocumentRepository,
        private val exportEngine: PdfExportEngine,
        private val preferences: UserPreferences,
        private val prefsState: StateFlow<UserPrefsState>,
        private val orientationNotice: MutableStateFlow<OrientationNotice?>,
        private val textReader: PageTextReader
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DocumentViewModel(docId, repository, exportEngine, preferences, prefsState, orientationNotice, textReader) as T
        }
    }
}

/** Progress of a running backup or restore for the blocking progress dialog. */
data class BackupProgress(val restoring: Boolean, val done: Int, val total: Int)

class SettingsViewModel(
    private val repository: DocumentRepository,
    private val preferences: UserPreferences,
    val prefs: StateFlow<UserPrefsState>,
    private val backupManager: BackupManager,
    private val uriStreams: UriStreams,
    private val saveFolder: SaveFolder,
    private val autoBackup: AutoBackupRunner
) : ViewModel() {

    private val eventChannel = Channel<SettingsEvent>(Channel.BUFFERED)
    val events: Flow<SettingsEvent> = eventChannel.receiveAsFlow()

    private fun emit(event: SettingsEvent) {
        eventChannel.trySend(event)
    }

    private val _saveFolderReachable = MutableStateFlow(true)
    val saveFolderReachable: StateFlow<Boolean> = _saveFolderReachable.asStateFlow()

    private var backupJob: Job? = null

    fun setNameTemplate(template: String) {
        viewModelScope.launch { runCatching { preferences.setNameTemplate(template.trim()) } }
    }

    /** Uses the folder the user just picked; reports result through [events]. */
    fun chooseSaveFolder(treeUri: Uri) {
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) { saveFolder.adopt(treeUri) }
            if (name == null) {
                emit(SettingsEvent.SaveFolderAdopted(false))
                return@launch
            }
            val old = prefs.value.saveFolderUri
            runCatching { preferences.setSaveFolder(treeUri.toString(), name) }
            if (old.isNotEmpty() && old != treeUri.toString()) {
                withContext(Dispatchers.IO) { saveFolder.release(old) }
            }
            _saveFolderReachable.value = true
            emit(SettingsEvent.SaveFolderAdopted(true))
        }
    }

    /** Back to Downloads/Frscan; automatic backups stop with it. */
    fun clearSaveFolder() {
        viewModelScope.launch {
            val old = prefs.value.saveFolderUri
            runCatching { preferences.setSaveFolder("", "") }
            if (old.isNotEmpty()) withContext(Dispatchers.IO) { saveFolder.release(old) }
            _saveFolderReachable.value = false
        }
    }

    fun setAutoBackupDays(days: Int) {
        viewModelScope.launch { runCatching { preferences.setAutoBackupDays(days) } }
    }

    /** Refreshes storage stats and checks save folder reachability off the main thread. */
    fun refreshSaveFolderStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            val uri = prefs.value.saveFolderUri
            _saveFolderReachable.value = uri.isNotEmpty() && saveFolder.hasAccess(uri)
        }
    }

    /** Cancels an active manual backup, restore, or folder backup cleanly. */
    fun cancelBackup() {
        val job = backupJob ?: return
        if (job.isActive) {
            val wasRestoring = _backupProgress.value?.restoring == true
            job.cancel()
            emit(
                SettingsEvent.Message(
                    UiMessage.Text(if (wasRestoring) R.string.restore_cancelled else R.string.backup_cancelled)
                )
            )
        }
    }

    /** Makes an automatic-style backup in the save folder right away. */
    fun backupToFolderNow() {
        if (_backupProgress.value != null) return
        backupJob = viewModelScope.launch {
            _backupProgress.value = BackupProgress(restoring = false, done = 0, total = 0)
            val result = try {
                autoBackup.runIfDue(force = true) { done, total ->
                    _backupProgress.value = BackupProgress(restoring = false, done = done, total = total)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                AutoBackupRunner.Result.FAILED
            } finally {
                _backupProgress.value = null
            }
            emit(
                SettingsEvent.Message(
                    UiMessage.Text(
                        when (result) {
                            AutoBackupRunner.Result.DONE -> R.string.auto_backup_done
                            AutoBackupRunner.Result.NO_FOLDER -> R.string.save_folder_unavailable
                            else -> R.string.backup_failed
                        }
                    )
                )
            )
        }
    }

    private val _storageStats = MutableStateFlow(StorageStats(0L, 0L))
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    val trashCount: StateFlow<Int> = repository.observeTrash().map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private val _backupProgress = MutableStateFlow<BackupProgress?>(null)
    val backupProgress: StateFlow<BackupProgress?> = _backupProgress.asStateFlow()

    fun backup(uri: Uri, password: String? = null) {
        if (_backupProgress.value != null) return
        backupJob = viewModelScope.launch {
            _backupProgress.value = BackupProgress(restoring = false, done = 0, total = 0)
            val message = try {
                val summary = withContext(Dispatchers.IO) {
                    uriStreams.openOutput(uri)?.use { out ->
                        backupManager.exportBackup(
                            out = out,
                            appVersion = BuildConfig.VERSION_NAME,
                            password = password?.takeIf { it.isNotEmpty() }
                        ) { done, total ->
                            _backupProgress.value = BackupProgress(false, done, total)
                        }
                    } ?: throw java.io.IOException("Cannot open file")
                }
                UiMessage.Plural(R.plurals.backup_done, summary.documents)
            } catch (ce: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) { uriStreams.delete(uri) }
                throw ce
            } catch (_: Throwable) {
                // Do not leave a half-written backup that looks valid
                withContext(NonCancellable + Dispatchers.IO) { uriStreams.delete(uri) }
                UiMessage.Text(R.string.backup_failed)
            } finally {
                _backupProgress.value = null
            }
            emit(SettingsEvent.Message(message))
        }
    }

    fun restore(uri: Uri, password: String? = null) {
        if (_backupProgress.value != null) return
        backupJob = viewModelScope.launch {
            _backupProgress.value = BackupProgress(restoring = true, done = 0, total = 0)
            val message: UiMessage? = try {
                val summary = withContext(Dispatchers.IO) {
                    uriStreams.openInput(uri)?.use { input ->
                        backupManager.importBackup(
                            input = input,
                            password = password?.takeIf { it.isNotEmpty() }
                        ) { done, total ->
                            _backupProgress.value = BackupProgress(true, done, total)
                        }
                    } ?: throw java.io.IOException("Cannot open file")
                }
                UiMessage.Plural(R.plurals.restore_done, summary.documents)
            } catch (ce: CancellationException) {
                throw ce
            } catch (pwd: BackupPasswordRequiredException) {
                emit(SettingsEvent.BackupPasswordRequired(uri, pwd.wrongPassword))
                null
            } catch (_: BackupFormatException) {
                UiMessage.Text(R.string.restore_not_backup)
            } catch (_: Throwable) {
                UiMessage.Text(R.string.restore_failed)
            } finally {
                _backupProgress.value = null
            }
            runCatching { _storageStats.value = repository.getStorageStats() }
            message?.let { emit(SettingsEvent.Message(it)) }
        }
    }

    init {
        refreshStorage()
        viewModelScope.launch {
            prefs.map { it.saveFolderUri }.distinctUntilChanged().collect { uri ->
                _saveFolderReachable.value = withContext(Dispatchers.IO) {
                    uri.isNotEmpty() && saveFolder.hasAccess(uri)
                }
            }
        }
    }

    fun refreshStorage() {
        viewModelScope.launch {
            runCatching { _storageStats.value = repository.getStorageStats() }
            refreshSaveFolderStatus()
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

    fun removeKeptOriginals() {
        viewModelScope.launch {
            val removed = runCatching { repository.removeKeptOriginals() }.getOrDefault(0)
            runCatching { _storageStats.value = repository.getStorageStats() }
            emit(SettingsEvent.Message(UiMessage.Plural(R.plurals.kept_originals_removed, removed)))
        }
    }

    fun clearTempCache() {
        viewModelScope.launch {
            runCatching {
                repository.clearTempCache()
                _storageStats.value = repository.getStorageStats()
            }
            emit(SettingsEvent.Message(UiMessage.Text(R.string.cache_cleared)))
        }
    }

    class Factory(
        private val repository: DocumentRepository,
        private val preferences: UserPreferences,
        private val prefsState: StateFlow<UserPrefsState>,
        private val backupManager: BackupManager,
        private val uriStreams: UriStreams,
        private val saveFolder: SaveFolder,
        private val autoBackup: AutoBackupRunner
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(repository, preferences, prefsState, backupManager, uriStreams, saveFolder, autoBackup) as T
        }
    }
}

class TrashViewModel(
    private val repository: DocumentRepository
) : ViewModel() {

    val documents: StateFlow<List<DocumentWithMeta>> = repository.observeTrash()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val eventChannel = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = eventChannel.receiveAsFlow()

    private fun run(block: suspend () -> UiMessage?) {
        viewModelScope.launch {
            val message = try {
                block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                UiMessage.Text(R.string.edit_failed)
            }
            message?.let { eventChannel.trySend(it) }
        }
    }

    fun restore(docId: Long) = run {
        repository.restoreFromTrash(docId)
        UiMessage.Text(R.string.trash_restored)
    }

    fun deleteForever(docId: Long) = run {
        repository.deletePermanently(docId)
        UiMessage.Text(R.string.trash_deleted_one)
    }

    fun emptyTrash() = run {
        val count = repository.emptyTrash()
        UiMessage.Plural(R.plurals.trash_emptied, count)
    }

    class Factory(private val repository: DocumentRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = TrashViewModel(repository) as T
    }
}
