package com.frscan.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "frscan_prefs")

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class AppLanguage { SYSTEM, AR, EN }
enum class PdfPageSize { A4, AUTO }
enum class ScannerMode { SMART_MLKIT, DIRECT_CAMERA }

data class UserPrefsState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val autoLaunchScanner: Boolean = false,
    val defaultPageSize: PdfPageSize = PdfPageSize.A4,
    val viewAsGrid: Boolean = false,
    val scannerMode: ScannerMode = ScannerMode.SMART_MLKIT,
    val biometricLockEnabled: Boolean = false,
    val autoCheckUpdates: Boolean = true,
    val lastUpdateCheckMs: Long = 0L,
    val snoozedUpdateTag: String = "",
    val snoozedAtMs: Long = 0L
)

class UserPreferences(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("language")
        val AUTO_LAUNCH_SCANNER = booleanPreferencesKey("auto_launch_scanner")
        val DEFAULT_PAGE_SIZE = stringPreferencesKey("default_page_size")
        val VIEW_AS_GRID = booleanPreferencesKey("view_as_grid")
        val SCANNER_MODE = stringPreferencesKey("scanner_mode")
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        val SNOOZED_UPDATE_TAG = stringPreferencesKey("snoozed_update_tag")
        val SNOOZED_AT_MS = longPreferencesKey("snoozed_at_ms")
    }

    val prefsFlow: Flow<UserPrefsState> = context.dataStore.data.map { prefs ->
        UserPrefsState(
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM,
            language = prefs[Keys.LANGUAGE]?.let { runCatching { AppLanguage.valueOf(it) }.getOrNull() }
                ?: AppLanguage.SYSTEM,
            autoLaunchScanner = prefs[Keys.AUTO_LAUNCH_SCANNER] ?: false,
            defaultPageSize = prefs[Keys.DEFAULT_PAGE_SIZE]?.let { runCatching { PdfPageSize.valueOf(it) }.getOrNull() }
                ?: PdfPageSize.A4,
            viewAsGrid = prefs[Keys.VIEW_AS_GRID] ?: false,
            scannerMode = prefs[Keys.SCANNER_MODE]?.let { runCatching { ScannerMode.valueOf(it) }.getOrNull() }
                ?: ScannerMode.SMART_MLKIT,
            biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false,
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
            lastUpdateCheckMs = prefs[Keys.LAST_UPDATE_CHECK_MS] ?: 0L,
            snoozedUpdateTag = prefs[Keys.SNOOZED_UPDATE_TAG] ?: "",
            snoozedAtMs = prefs[Keys.SNOOZED_AT_MS] ?: 0L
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

    suspend fun setBiometricLockEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BIOMETRIC_LOCK] = enabled }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
    }

    suspend fun recordUpdateCheck(timestampMs: Long) {
        context.dataStore.edit { it[Keys.LAST_UPDATE_CHECK_MS] = timestampMs }
    }

    suspend fun snoozeUpdate(tag: String, nowMs: Long) {
        context.dataStore.edit {
            it[Keys.SNOOZED_UPDATE_TAG] = tag
            it[Keys.SNOOZED_AT_MS] = nowMs
        }
    }
}
