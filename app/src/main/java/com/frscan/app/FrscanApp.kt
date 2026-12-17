package com.frscan.app

import android.app.Application
import com.frscan.app.data.backup.AutoBackupJobService
import com.frscan.app.data.backup.AutoBackupRunner
import com.frscan.app.data.backup.BackupManager
import com.frscan.app.data.backup.SaveFolder
import com.frscan.app.data.backup.UriStreams
import com.frscan.app.data.db.FrscanDatabase
import com.frscan.app.data.prefs.UserPreferences
import com.frscan.app.data.prefs.UserPrefsState
import com.frscan.app.data.repository.DocumentRepository
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.AppUpdateInfo
import com.frscan.app.engine.AutoDocumentDetector
import com.frscan.app.engine.PageOrientationCorrector
import com.frscan.app.engine.PageSegmenter
import com.frscan.app.engine.PageTextReader
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.PdfImportEngine
import com.frscan.app.engine.UpdateChecker
import com.frscan.app.widget.FrscanWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Pages the orientation auto-fix turned during the latest import, offered for one-tap undo. */
data class OrientationNotice(
    val docId: Long,
    val pageIds: List<Long>,
    val id: Long = System.nanoTime()
)

/** Live state of an in-app update download; lives in [AppContainer] so rotation never aborts it. */
data class UpdateDownloadState(
    val versionTag: String = "",
    val isDownloading: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val readyApkPath: String? = null,
    val failed: Boolean = false,
    val cancelled: Boolean = false
)

class UpdateDownloadController(
    private val app: Application,
    private val storage: ScanFileStorage,
    private val appScope: CoroutineScope
) {
    private val _state = MutableStateFlow(UpdateDownloadState())
    val state: StateFlow<UpdateDownloadState> = _state.asStateFlow()
    private var downloadJob: Job? = null

    fun targetFile(update: AppUpdateInfo): File =
        File(storage.exportsCacheDir, UpdateChecker.safeApkFileName(update.displayVersion, update.assetName))

    fun startOrResume(update: AppUpdateInfo, onReady: (File) -> Unit) {
        if (downloadJob?.isActive == true && _state.value.versionTag == update.versionTag) return
        val url = update.apkDownloadUrl ?: return
        val dest = targetFile(update)
        downloadJob?.cancel()
        downloadJob = appScope.launch(Dispatchers.IO) {
            // Re-verify any cached APK (including SHA-256 and package/signature match) off Main thread
            val verifiedCached = UpdateChecker.verifyApkFile(
                context = app,
                apkFile = dest,
                expectedSizeBytes = update.apkSizeBytes,
                expectedSha256 = update.expectedSha256
            )
            if (verifiedCached) {
                _state.value = UpdateDownloadState(
                    versionTag = update.versionTag,
                    isDownloading = false,
                    downloadedBytes = dest.length(),
                    totalBytes = dest.length(),
                    readyApkPath = dest.absolutePath
                )
                withContext(Dispatchers.Main) { onReady(dest) }
                return@launch
            }

            _state.value = UpdateDownloadState(
                versionTag = update.versionTag,
                isDownloading = true,
                downloadedBytes = 0L,
                totalBytes = update.apkSizeBytes
            )
            var lastReported = 0L
            try {
                val ok = UpdateChecker.downloadApk(
                    url = url,
                    destFile = dest,
                    expectedSizeBytes = update.apkSizeBytes,
                    expectedSha256 = update.expectedSha256
                ) { dl, tot ->
                    if (dl - lastReported >= 64 * 1024 || (tot > 0L && dl >= tot)) {
                        lastReported = dl
                        _state.value = _state.value.copy(
                            downloadedBytes = dl,
                            totalBytes = if (tot > 0L) tot else _state.value.totalBytes
                        )
                    }
                }
                val verified = ok && UpdateChecker.verifyApkFile(
                    context = app,
                    apkFile = dest,
                    expectedSizeBytes = update.apkSizeBytes,
                    expectedSha256 = update.expectedSha256
                )
                if (verified) {
                    _state.value = UpdateDownloadState(
                        versionTag = update.versionTag,
                        isDownloading = false,
                        downloadedBytes = dest.length(),
                        totalBytes = dest.length(),
                        readyApkPath = dest.absolutePath
                    )
                    withContext(Dispatchers.Main) { onReady(dest) }
                } else {
                    dest.delete()
                    _state.value = UpdateDownloadState(
                        versionTag = update.versionTag,
                        isDownloading = false,
                        failed = true
                    )
                }
            } catch (ce: CancellationException) {
                dest.delete()
                _state.value = UpdateDownloadState(
                    versionTag = update.versionTag,
                    isDownloading = false,
                    cancelled = true
                )
                throw ce
            }
        }
    }

    fun cancel() {
        downloadJob?.cancel()
        downloadJob = null
    }
}

class AppContainer(application: Application, val appScope: CoroutineScope) {
    val database: FrscanDatabase by lazy { FrscanDatabase.build(application) }
    val storage: ScanFileStorage by lazy { ScanFileStorage(application) }
    val preferences: UserPreferences by lazy { UserPreferences(application) }
    val prefsState: StateFlow<UserPrefsState> by lazy {
        preferences.prefsFlow.stateIn(appScope, SharingStarted.Eagerly, UserPrefsState())
    }
    val orientationCorrector: PageOrientationCorrector by lazy { PageOrientationCorrector(application) }
    val textReader: PageTextReader by lazy { PageTextReader(application) }
    val repository: DocumentRepository by lazy {
        DocumentRepository(database, storage, orientationCorrector, textReader)
    }
    val exportEngine: PdfExportEngine by lazy { PdfExportEngine(application, storage, textReader) }
    val pdfImportEngine: PdfImportEngine by lazy { PdfImportEngine(application, storage) }
    val backupManager: BackupManager by lazy { BackupManager(database, storage) }
    val saveFolder: SaveFolder by lazy { SaveFolder(application) }
    val autoBackup: AutoBackupRunner by lazy { AutoBackupRunner(application, saveFolder, backupManager, preferences, database) }
    val uriStreams: UriStreams by lazy { UriStreams(application) }
    val updateDownloader: UpdateDownloadController by lazy { UpdateDownloadController(application, storage, appScope) }
    val availableUpdate = MutableStateFlow<AppUpdateInfo?>(null)
    val orientationNotice = MutableStateFlow<OrientationNotice?>(null)
}

private const val AUTO_BACKUP_START_DELAY_MS = 15_000L

class FrscanApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this, appScope)
        // Learned sheet mask for auto-crop; loaded on the first detection, off the main thread
        AutoDocumentDetector.useSegmenter { assets.open("pagenet.bin").use { PageSegmenter.load(it) } }
        // Warm up eager prefs collection immediately
        container.prefsState
        appScope.launch {
            container.repository.cleanOrphanedTempFiles()
        }
        appScope.launch {
            // Let the first screen settle before an automatic backup (if one is due) starts reading files
            delay(AUTO_BACKUP_START_DELAY_MS)
            runCatching { container.autoBackup.runIfDue() }
        }
        appScope.launch {
            container.prefsState
                .map { it.isLoaded to (it.autoBackupDays to it.saveFolderUri.isNotEmpty()) }
                .distinctUntilChanged()
                .catch { /* ignore */ }
                .collect { (loaded, cfg) ->
                    if (loaded) {
                        AutoBackupJobService.syncSchedule(this@FrscanApp, cfg.first, cfg.second)
                    }
                }
        }
        keepWidgetInSync()
    }

    /** Redraws the home screen widget when documents change or the app lock is switched. */
    @OptIn(FlowPreview::class)
    private fun keepWidgetInSync() {
        appScope.launch {
            // Lock-state changes refresh immediately (zero delay) so titles hide instantaneously;
            // document edits debounce 400ms to coalesce batch imports.
            val docChanges = container.database.documentDao().observeChangeToken()
                .distinctUntilChanged()
                .debounce(400)
                .map { "doc:$it" }
                .catch { /* keep collector alive */ }
            val lockChanges = container.prefsState
                .map { it.biometricLockEnabled }
                .distinctUntilChanged()
                .map { "lock:$it" }
                .catch { /* keep collector alive */ }
            merge(docChanges, lockChanges).collect {
                runCatching { FrscanWidgetProvider.refresh(this@FrscanApp) }
            }
        }
    }
}
