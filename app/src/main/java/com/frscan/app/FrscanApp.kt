package com.frscan.app

import android.app.Application
import com.frscan.app.data.db.FrscanDatabase
import com.frscan.app.data.prefs.UserPreferences
import com.frscan.app.data.prefs.UserPrefsState
import com.frscan.app.data.repository.DocumentRepository
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.AppUpdateInfo
import com.frscan.app.engine.PageOrientationCorrector
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.PdfImportEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Pages the upside-down auto-fix flipped during the latest import, offered for one-tap undo. */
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
    val exportEngine: PdfExportEngine by lazy { PdfExportEngine(application, storage) }
    val pdfImportEngine: PdfImportEngine by lazy { PdfImportEngine(application, storage) }
    val availableUpdate = MutableStateFlow<AppUpdateInfo?>(null)
    val orientationNotice = MutableStateFlow<OrientationNotice?>(null)
}

class FrscanApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this, appScope)
        // Warm up eager prefs collection immediately
        container.prefsState
        appScope.launch {
            container.repository.cleanOrphanedTempFiles()
        }
    }
}
