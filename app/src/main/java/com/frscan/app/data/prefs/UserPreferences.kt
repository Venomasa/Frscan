package com.frscan.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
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
    val biometricLockEnabled: Boolean = false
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
            biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false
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
}
