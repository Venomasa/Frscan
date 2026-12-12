package com.frscan.app

import android.app.Application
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
import com.frscan.app.engine.PageSegmenter
import com.frscan.app.engine.PageOrientationCorrector
import com.frscan.app.engine.PageTextReader
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.PdfImportEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.frscan.app.widget.FrscanWidgetProvider

/** Pages the orientation auto-fix turned during the latest import, offered for one-tap undo. */
data class OrientationNotice(
    val docId: Long,
    val pageIds: List<Long>,
    val id: Long = System.nanoTime()
)

class AppContainer(application: Application, appScope: CoroutineScope) {
    val database: FrscanDatabase by lazy { FrscanDatabase.build(application) }
    val storage: ScanFileStorage by lazy { ScanFileStorage(application) }
    val preferences: UserPreferences by lazy { UserPreferences(application) }
    val prefsState: StateFlow<UserPrefsState> by lazy {
        preferences.prefsFlow.stateIn(appScope, SharingStarted.Eagerly, UserPrefsState())
    }
    val orientationCorrector: PageOrientationCorrector by lazy { PageOrientationCorrector(application) }
    val repository: DocumentRepository by lazy { DocumentRepository(database, storage, orientationCorrector) }
    val textReader: PageTextReader by lazy { PageTextReader(application) }
    val exportEngine: PdfExportEngine by lazy { PdfExportEngine(application, storage, textReader) }
    val pdfImportEngine: PdfImportEngine by lazy { PdfImportEngine(application, storage) }
    val backupManager: BackupManager by lazy { BackupManager(database, storage) }
    val saveFolder: SaveFolder by lazy { SaveFolder(application) }
    val autoBackup: AutoBackupRunner by lazy { AutoBackupRunner(application, saveFolder, backupManager, preferences) }
    val uriStreams: UriStreams by lazy { UriStreams(application) }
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
        keepWidgetInSync()
    }

    /** Redraws the home screen widget when documents change or the app lock is switched. */
    @OptIn(FlowPreview::class)
    private fun keepWidgetInSync() {
        appScope.launch {
            runCatching {
                combine(
                    container.database.documentDao().observeChangeToken(),
                    container.prefsState.map { it.biometricLockEnabled }.distinctUntilChanged()
                ) { token, locked -> "$token|$locked" }
                    .distinctUntilChanged()
                    .debounce(400)
                    .collect { FrscanWidgetProvider.refresh(this@FrscanApp) }
            }
        }
    }
}
