package com.frscan.app.data.prefs

import android.annotation.SuppressLint
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "frscan_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class AppLanguage { SYSTEM, AR, EN }
enum class PdfPageSize { A4, AUTO }
enum class ScannerMode { SMART_MLKIT, DIRECT_CAMERA }

/** Order of the document list; pinned documents always come first. */
enum class DocumentSort {
    UPDATED,
    NAME,
    SIZE,
    OLDEST;

    companion object {
        fun fromStored(value: String?): DocumentSort =
            value?.let { stored -> entries.firstOrNull { it.name == stored } } ?: UPDATED
    }
}

/** What happens to imported photos: ask every time, or a remembered Auto-clean / As-is choice. */
enum class ImportCleanMode {
    ASK,
    AUTO_CLEAN,
    AS_IS;

    companion object {
        /** Pure helper (unit-tested): unknown or missing stored values fall back to [ASK]. */
        fun fromStored(value: String?): ImportCleanMode =
            value?.let { stored -> entries.firstOrNull { it.name == stored } } ?: ASK

        /** Pure helper (unit-tested): the remembered decision, or null when the app must ask. */
        fun ImportCleanMode.rememberedAutoClean(): Boolean? = when (this) {
            ASK -> null
            AUTO_CLEAN -> true
            AS_IS -> false
        }
    }
}

data class UserPrefsState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val autoLaunchScanner: Boolean = false,
    val defaultPageSize: PdfPageSize = PdfPageSize.A4,
    val viewAsGrid: Boolean = false,
    val scannerMode: ScannerMode = ScannerMode.SMART_MLKIT,
    val autoFixOrientation: Boolean = true,
    val importCleanMode: ImportCleanMode = ImportCleanMode.ASK,
    val documentSort: DocumentSort = DocumentSort.UPDATED,
    val biometricLockEnabled: Boolean = false,
    val autoCheckUpdates: Boolean = true,
    val lastUpdateCheckMs: Long = 0L,
    val snoozedUpdateTag: String = "",
    val snoozedAtMs: Long = 0L,
    /** Template for new document names (see DocumentNamer); empty keeps the built-in name. */
    val nameTemplate: String = "",
    /** Folder picked for saved files and automatic backups (document tree URI), empty for Downloads/Frscan. */
    val saveFolderUri: String = "",
    val saveFolderName: String = "",
    /** Days between automatic backups into the save folder; 0 turns them off. */
    val autoBackupDays: Int = 0,
    val lastAutoBackupMs: Long = 0L,
    /** When the last automatic backup attempt failed; 0 once one succeeds. */
    val autoBackupFailedMs: Long = 0L,
    /** Book Split page order last used (true: right page first); null follows the app language. */
    val bookSplitRightFirst: Boolean? = null,
    /** Snapshot token of the last completed automatic backup to skip unchanged libraries. */
    val lastAutoBackupToken: String = "",
    /** Cached GitHub Releases ETag for conditional 304 checks. */
    val updateEtag: String = "",
    val isLoaded: Boolean = false
)

class UserPreferences(private val context: Context) {

    companion object {
        private const val SECURITY_SYNC_PREFS = "frscan_security_sync"
        private const val KEY_BIOMETRIC_SYNC = "biometric_lock"

        fun isBiometricLockEnabledSync(context: Context): Boolean {
            return context.getSharedPreferences(SECURITY_SYNC_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_BIOMETRIC_SYNC, false)
        }

        // commit() is deliberate so an immediate process kill cannot leave cold-start unlocked.
        @SuppressLint("ApplySharedPref")
        fun saveBiometricLockSync(context: Context, enabled: Boolean) {
            context.getSharedPreferences(SECURITY_SYNC_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_BIOMETRIC_SYNC, enabled)
                .commit()
        }
    }

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("language")
        val AUTO_LAUNCH_SCANNER = booleanPreferencesKey("auto_launch_scanner")
        val DEFAULT_PAGE_SIZE = stringPreferencesKey("default_page_size")
        val VIEW_AS_GRID = booleanPreferencesKey("view_as_grid")
        val SCANNER_MODE = stringPreferencesKey("scanner_mode")
        val AUTO_FIX_ORIENTATION = booleanPreferencesKey("auto_fix_orientation")
        val IMPORT_CLEAN_MODE = stringPreferencesKey("import_clean_mode")
        val DOCUMENT_SORT = stringPreferencesKey("document_sort")
        val BOOK_SPLIT_RIGHT_FIRST = booleanPreferencesKey("book_split_right_first")
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        val SNOOZED_UPDATE_TAG = stringPreferencesKey("snoozed_update_tag")
        val SNOOZED_AT_MS = longPreferencesKey("snoozed_at_ms")
        val NAME_TEMPLATE = stringPreferencesKey("name_template")
        val SAVE_FOLDER_URI = stringPreferencesKey("save_folder_uri")
        val SAVE_FOLDER_NAME = stringPreferencesKey("save_folder_name")
        val AUTO_BACKUP_DAYS = intPreferencesKey("auto_backup_days")
        val LAST_AUTO_BACKUP_MS = longPreferencesKey("last_auto_backup_ms")
        val AUTO_BACKUP_FAILED_MS = longPreferencesKey("auto_backup_failed_ms")
        val LAST_AUTO_BACKUP_TOKEN = stringPreferencesKey("last_auto_backup_token")
        val UPDATE_ETAG = stringPreferencesKey("update_etag")
    }

    val prefsFlow: Flow<UserPrefsState> = context.dataStore.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }
        .map { prefs ->
            // Fail closed on DataStore IOException/corruption: if BIOMETRIC_LOCK is absent,
            // keep the synchronous SharedPreferences flag instead of unlocking the app.
            val bioEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: isBiometricLockEnabledSync(context)
            val resolvedLanguage = prefs[Keys.LANGUAGE]?.let {
                runCatching { AppLanguage.valueOf(it) }.getOrNull()
            } ?: LocaleHelper.getSavedLanguageSync(context)
            UserPrefsState(
                themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                    ?: ThemeMode.SYSTEM,
                language = resolvedLanguage,
                autoLaunchScanner = prefs[Keys.AUTO_LAUNCH_SCANNER] ?: false,
                defaultPageSize = prefs[Keys.DEFAULT_PAGE_SIZE]?.let { runCatching { PdfPageSize.valueOf(it) }.getOrNull() }
                    ?: PdfPageSize.A4,
                viewAsGrid = prefs[Keys.VIEW_AS_GRID] ?: false,
                scannerMode = prefs[Keys.SCANNER_MODE]?.let { runCatching { ScannerMode.valueOf(it) }.getOrNull() }
                    ?: ScannerMode.SMART_MLKIT,
                autoFixOrientation = prefs[Keys.AUTO_FIX_ORIENTATION] ?: true,
                importCleanMode = ImportCleanMode.fromStored(prefs[Keys.IMPORT_CLEAN_MODE]),
                documentSort = DocumentSort.fromStored(prefs[Keys.DOCUMENT_SORT]),
                biometricLockEnabled = bioEnabled,
                autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
                lastUpdateCheckMs = prefs[Keys.LAST_UPDATE_CHECK_MS] ?: 0L,
                snoozedUpdateTag = prefs[Keys.SNOOZED_UPDATE_TAG] ?: "",
                snoozedAtMs = prefs[Keys.SNOOZED_AT_MS] ?: 0L,
                nameTemplate = prefs[Keys.NAME_TEMPLATE] ?: "",
                saveFolderUri = prefs[Keys.SAVE_FOLDER_URI] ?: "",
                saveFolderName = prefs[Keys.SAVE_FOLDER_NAME] ?: "",
                autoBackupDays = (prefs[Keys.AUTO_BACKUP_DAYS] ?: 0).coerceIn(0, 365),
                lastAutoBackupMs = prefs[Keys.LAST_AUTO_BACKUP_MS] ?: 0L,
                autoBackupFailedMs = prefs[Keys.AUTO_BACKUP_FAILED_MS] ?: 0L,
                bookSplitRightFirst = prefs[Keys.BOOK_SPLIT_RIGHT_FIRST],
                lastAutoBackupToken = prefs[Keys.LAST_AUTO_BACKUP_TOKEN] ?: "",
                updateEtag = prefs[Keys.UPDATE_ETAG] ?: "",
                isLoaded = true
            )
        }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setLanguage(lang: AppLanguage) {
        context.dataStore.edit { it[Keys.LANGUAGE] = lang.name }
    }

    suspend fun setAutoLaunchScanner(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_LAUNCH_SCANNER] = enabled }
    }

    suspend fun setDefaultPageSize(size: PdfPageSize) {
        context.dataStore.edit { it[Keys.DEFAULT_PAGE_SIZE] = size.name }
    }

    suspend fun setViewAsGrid(grid: Boolean) {
        context.dataStore.edit { it[Keys.VIEW_AS_GRID] = grid }
    }

    suspend fun setScannerMode(mode: ScannerMode) {
        context.dataStore.edit { it[Keys.SCANNER_MODE] = mode.name }
    }

    suspend fun setAutoFixOrientation(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_FIX_ORIENTATION] = enabled }
    }

    suspend fun setImportCleanMode(mode: ImportCleanMode) {
        context.dataStore.edit { it[Keys.IMPORT_CLEAN_MODE] = mode.name }
    }

    suspend fun setBookSplitRightFirst(rightFirst: Boolean) {
        context.dataStore.edit { it[Keys.BOOK_SPLIT_RIGHT_FIRST] = rightFirst }
    }

    suspend fun setDocumentSort(sort: DocumentSort) {
        context.dataStore.edit { it[Keys.DOCUMENT_SORT] = sort.name }
    }

    suspend fun setBiometricLockEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            saveBiometricLockSync(context, enabled)
        }
        context.dataStore.edit { it[Keys.BIOMETRIC_LOCK] = enabled }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
    }

    suspend fun recordUpdateCheck(timestampMs: Long, etag: String? = null) {
        context.dataStore.edit {
            it[Keys.LAST_UPDATE_CHECK_MS] = timestampMs
            if (etag != null) it[Keys.UPDATE_ETAG] = etag
        }
    }

    /** The stored preferences right now. */
    suspend fun current(): UserPrefsState = prefsFlow.first()

    suspend fun setNameTemplate(template: String) {
        context.dataStore.edit { it[Keys.NAME_TEMPLATE] = template.take(64) }
    }

    /** Sets the save folder; an empty [uri] goes back to Downloads/Frscan and stops automatic backups. */
    suspend fun setSaveFolder(uri: String, name: String) {
        context.dataStore.edit {
            it[Keys.SAVE_FOLDER_URI] = uri
            it[Keys.SAVE_FOLDER_NAME] = name
            it[Keys.AUTO_BACKUP_FAILED_MS] = 0L
            if (uri.isEmpty()) it[Keys.AUTO_BACKUP_DAYS] = 0
        }
    }

    suspend fun setAutoBackupDays(days: Int) {
        context.dataStore.edit {
            it[Keys.AUTO_BACKUP_DAYS] = days.coerceIn(0, 365)
            it[Keys.AUTO_BACKUP_FAILED_MS] = 0L
        }
    }

    suspend fun setLastAutoBackup(timestampMs: Long, snapshotToken: String? = null) {
        context.dataStore.edit {
            it[Keys.LAST_AUTO_BACKUP_MS] = timestampMs
            it[Keys.AUTO_BACKUP_FAILED_MS] = 0L
            if (snapshotToken != null) it[Keys.LAST_AUTO_BACKUP_TOKEN] = snapshotToken
        }
    }

    suspend fun setAutoBackupFailed(timestampMs: Long) {
        context.dataStore.edit { it[Keys.AUTO_BACKUP_FAILED_MS] = timestampMs }
    }

    suspend fun snoozeUpdate(tag: String, nowMs: Long) {
        context.dataStore.edit {
            it[Keys.SNOOZED_UPDATE_TAG] = tag
            it[Keys.SNOOZED_AT_MS] = nowMs
        }
    }
}
