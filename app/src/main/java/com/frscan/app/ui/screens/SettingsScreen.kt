package com.frscan.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.HideImage
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.frscan.app.BuildConfig
import com.frscan.app.LocalAppLocked
import com.frscan.app.R
import com.frscan.app.data.prefs.AppLanguage
import com.frscan.app.data.prefs.ImportCleanMode
import com.frscan.app.data.prefs.LocaleHelper
import com.frscan.app.data.prefs.PdfPageSize
import com.frscan.app.data.prefs.ScannerMode
import com.frscan.app.data.prefs.ThemeMode
import com.frscan.app.engine.AppUpdateInfo
import com.frscan.app.engine.BiometricLockHelper
import com.frscan.app.engine.DocumentNamer
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.UpdateCheckOutcome
import com.frscan.app.engine.UpdateChecker
import com.frscan.app.ui.viewmodel.SettingsEvent
import com.frscan.app.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Which choice dialog is open (one at a time). */
private enum class SettingsDialog {
    LANGUAGE, THEME, SCANNER_MODE, IMPORT_MODE, PAGE_SIZE, LICENSES,
    REMOVE_ORIGINALS, NAME_TEMPLATE, SAVE_FOLDER, AUTO_BACKUP, BACKUP_ENCRYPT
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onUpdateAvailable: (AppUpdateInfo) -> Unit,
    onOpenChangelog: () -> Unit,
    onOpenTrash: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val isAppLocked = LocalAppLocked.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val storageStats by viewModel.storageStats.collectAsStateWithLifecycle()
    val saveFolderReachable by viewModel.saveFolderReachable.collectAsStateWithLifecycle()
    var checkingUpdate by remember { mutableStateOf(false) }
    var openDialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    val trashCount by viewModel.trashCount.collectAsStateWithLifecycle()
    val backupProgress by viewModel.backupProgress.collectAsStateWithLifecycle()

    // Days of automatic backup to switch on once a folder has been picked for it
    var pendingAutoBackupDays by rememberSaveable { mutableStateOf<Int?>(null) }
    // Optional password entered before picking the backup output file (kept in memory only)
    var pendingBackupPassword by remember { mutableStateOf<String?>(null) }
    // Encrypted restore prompt state (uri to wrongPassword)
    var restorePasswordPrompt by remember { mutableStateOf<Pair<Uri, Boolean>?>(null) }

    LifecycleResumeEffect(viewModel) {
        viewModel.refreshStorage()
        onPauseOrDispose { }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is SettingsEvent.Message -> snackbarHostState.showSnackbar(event.message.resolve(context))
                is SettingsEvent.BackupPasswordRequired -> {
                    restorePasswordPrompt = event.uri to event.wrongPassword
                }
                is SettingsEvent.SaveFolderAdopted -> {
                    val days = pendingAutoBackupDays
                    pendingAutoBackupDays = null
                    if (!event.success) {
                        snackbarHostState.showSnackbar(context.getString(R.string.save_folder_unavailable))
                    } else if (days != null) {
                        viewModel.setAutoBackupDays(days)
                    }
                }
            }
        }
    }

    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val pwd = pendingBackupPassword
        pendingBackupPassword = null
        if (uri != null) viewModel.backup(uri, pwd)
    }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) viewModel.restore(uri) }
    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.chooseSaveFolder(uri)
        } else {
            pendingAutoBackupDays = null
        }
    }
    fun pickFolder(thenAutoBackupDays: Int? = null) {
        pendingAutoBackupDays = thenAutoBackupDays
        runCatching { folderLauncher.launch(null) }.onFailure {
            pendingAutoBackupDays = null
            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.no_file_picker)) }
        }
    }

    fun selectLanguage(target: AppLanguage) {
        if (target == prefs.language) return
        LocaleHelper.saveLanguageSync(context, target)
        viewModel.setLanguage(target)
        context.findActivity()?.recreate()
    }

    fun openExternalUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.no_app_available)) }
        }
    }

    fun toggleBiometricLock(desired: Boolean) {
        val fragActivity = context.findActivity() as? FragmentActivity
        if (!desired) {
            if (fragActivity != null && BiometricLockHelper.canAuthenticate(context)) {
                BiometricLockHelper.authenticate(
                    activity = fragActivity,
                    title = context.getString(R.string.biometric_disable_title),
                    subtitle = context.getString(R.string.biometric_disable_subtitle),
                    onSuccess = { viewModel.setBiometricLockEnabled(false) },
                    onError = { /* Require verification to turn off lock */ }
                )
            } else {
                viewModel.setBiometricLockEnabled(false)
            }
            return
        }
        if (fragActivity == null || !BiometricLockHelper.canAuthenticate(context)) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.biometric_unavailable))
            }
            return
        }
        BiometricLockHelper.authenticate(
            activity = fragActivity,
            title = context.getString(R.string.biometric_prompt_title),
            subtitle = context.getString(R.string.biometric_prompt_subtitle),
            onSuccess = { viewModel.setBiometricLockEnabled(true) },
            onError = { /* User cancelled or failed */ }
        )
    }

    fun checkForUpdatesNow() {
        if (checkingUpdate) return
        scope.launch {
            checkingUpdate = true
            val outcome = UpdateChecker.checkForUpdateDetailed(BuildConfig.VERSION_NAME)
            if (outcome !is UpdateCheckOutcome.Failed) {
                viewModel.recordUpdateCheck(System.currentTimeMillis())
            }
            checkingUpdate = false
            when (outcome) {
                is UpdateCheckOutcome.Available -> onUpdateAvailable(outcome.info)
                is UpdateCheckOutcome.UpToDate -> snackbarHostState.showSnackbar(
                    context.getString(R.string.up_to_date, BuildConfig.VERSION_NAME)
                )
                is UpdateCheckOutcome.Failed -> snackbarHostState.showSnackbar(
                    context.getString(
                        if (outcome.reachedServer) R.string.update_check_server_error
                        else R.string.update_check_failed
                    )
                )
            }
        }
    }

    val languageOptions = listOf(
        AppLanguage.SYSTEM to stringResource(R.string.lang_system),
        AppLanguage.AR to stringResource(R.string.lang_arabic),
        AppLanguage.EN to stringResource(R.string.lang_english)
    )
    val themeOptions = listOf(
        ThemeMode.SYSTEM to stringResource(R.string.theme_system),
        ThemeMode.LIGHT to stringResource(R.string.theme_light),
        ThemeMode.DARK to stringResource(R.string.theme_dark)
    )
    val scannerOptions = listOf(
        ScannerMode.SMART_MLKIT to stringResource(R.string.scanner_mode_smart),
        ScannerMode.DIRECT_CAMERA to stringResource(R.string.scanner_mode_direct)
    )
    val importOptions = listOf(
        ImportCleanMode.ASK to stringResource(R.string.import_mode_ask),
        ImportCleanMode.AUTO_CLEAN to stringResource(R.string.import_mode_clean),
        ImportCleanMode.AS_IS to stringResource(R.string.import_mode_as_is)
    )
    val pageSizeOptions = listOf(
        PdfPageSize.A4 to stringResource(R.string.size_a4),
        PdfPageSize.AUTO to stringResource(R.string.size_auto)
    )
    val autoBackupOptions = listOf(
        0 to stringResource(R.string.auto_backup_off),
        1 to stringResource(R.string.auto_backup_daily),
        7 to stringResource(R.string.auto_backup_weekly),
        30 to stringResource(R.string.auto_backup_monthly)
    )
    val defaultNameExample = stringResource(R.string.default_scan_title, "")

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back)
                        )
                    }
                },
                title = { Text(stringResource(R.string.settings)) }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SettingsGroup(title = stringResource(R.string.settings_general)) {
                SettingsRow(
                    icon = Icons.Default.Translate,
                    title = stringResource(R.string.language_label),
                    value = languageOptions.labelOf(prefs.language),
                    onClick = { openDialog = SettingsDialog.LANGUAGE }
                )
                RowDivider()
                SettingsRow(
                    icon = Icons.Default.DarkMode,
                    title = stringResource(R.string.theme_label),
                    value = themeOptions.labelOf(prefs.themeMode),
                    onClick = { openDialog = SettingsDialog.THEME }
                )
            }

            SettingsGroup(title = stringResource(R.string.settings_scanning)) {
                SettingsRow(
                    icon = Icons.Default.CameraAlt,
                    title = stringResource(R.string.scanner_mode_label),
                    value = scannerOptions.labelOf(prefs.scannerMode),
                    onClick = { openDialog = SettingsDialog.SCANNER_MODE }
                )
                RowDivider()
                SettingsRow(
                    icon = Icons.Default.PhotoLibrary,
                    title = stringResource(R.string.import_mode_label),
                    value = importOptions.labelOf(prefs.importCleanMode),
                    onClick = { openDialog = SettingsDialog.IMPORT_MODE }
                )
                RowDivider()
                SwitchRow(
                    icon = Icons.Default.AutoFixHigh,
                    title = stringResource(R.string.auto_fix_orientation),
                    subtitle = stringResource(R.string.auto_fix_orientation_desc),
                    checked = prefs.autoFixOrientation,
                    onCheckedChange = viewModel::setAutoFixOrientation
                )
                RowDivider()
                SwitchRow(
                    icon = Icons.Default.DocumentScanner,
                    title = stringResource(R.string.auto_open_scanner),
                    subtitle = stringResource(R.string.auto_open_scanner_desc),
                    checked = prefs.autoLaunchScanner,
                    onCheckedChange = viewModel::setAutoLaunchScanner
                )
            }

            SettingsGroup(title = stringResource(R.string.settings_export)) {
                SettingsRow(
                    icon = Icons.Default.PictureAsPdf,
                    title = stringResource(R.string.default_pdf_size),
                    value = pageSizeOptions.labelOf(prefs.defaultPageSize),
                    onClick = { openDialog = SettingsDialog.PAGE_SIZE }
                )
                RowDivider()
                SettingsRow(
                    icon = Icons.Default.DriveFileRenameOutline,
                    title = stringResource(R.string.name_template_title),
                    subtitle = prefs.nameTemplate.ifEmpty { stringResource(R.string.name_template_default) },
                    onClick = { openDialog = SettingsDialog.NAME_TEMPLATE }
                )
                RowDivider()
                SettingsRow(
                    icon = Icons.Default.FolderOpen,
                    title = stringResource(R.string.save_folder_title),
                    subtitle = prefs.saveFolderName.ifEmpty { stringResource(R.string.save_folder_downloads) },
                    onClick = {
                        if (prefs.saveFolderUri.isEmpty()) pickFolder() else openDialog = SettingsDialog.SAVE_FOLDER
                    }
                )
            }

            SettingsGroup(title = stringResource(R.string.privacy_section)) {
                SwitchRow(
                    icon = Icons.Default.Fingerprint,
                    title = stringResource(R.string.biometric_lock_title),
                    subtitle = stringResource(R.string.biometric_lock_desc),
                    checked = prefs.biometricLockEnabled,
                    onCheckedChange = { toggleBiometricLock(it) }
                )
                RowDivider()
                SettingsRow(
                    icon = Icons.Default.Lock,
                    title = stringResource(R.string.settings_offline_title),
                    subtitle = stringResource(R.string.privacy_statement)
                )
            }

            SettingsGroup(title = stringResource(R.string.backup_section)) {
                SettingsRow(
                    icon = Icons.Default.Backup,
                    title = stringResource(R.string.backup_now),
                    subtitle = stringResource(R.string.backup_now_desc),
                    onClick = { openDialog = SettingsDialog.BACKUP_ENCRYPT }
                )
                RowDivider()
                SettingsRow(
                    icon = Icons.Default.Schedule,
                    title = stringResource(R.string.auto_backup_title),
                    subtitle = if (prefs.autoBackupDays > 0 && prefs.autoBackupFailedMs > prefs.lastAutoBackupMs) {
                        stringResource(R.string.auto_backup_failed_status)
                    } else if (prefs.autoBackupDays > 0 && prefs.saveFolderName.isNotEmpty()) {
                        val last = if (prefs.lastAutoBackupMs > 0) {
                            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                                .format(Date(prefs.lastAutoBackupMs))
                        } else {
                            stringResource(R.string.auto_backup_never)
                        }
                        stringResource(R.string.auto_backup_status, prefs.saveFolderName, last)
                    } else {
                        stringResource(R.string.auto_backup_desc)
                    },
                    value = autoBackupOptions.labelOf(if (prefs.saveFolderUri.isEmpty()) 0 else prefs.autoBackupDays),
                    onClick = { openDialog = SettingsDialog.AUTO_BACKUP }
                )
                RowDivider()
                SettingsRow(
                    icon = Icons.Default.SettingsBackupRestore,
                    title = stringResource(R.string.restore_backup),
                    subtitle = stringResource(R.string.restore_backup_desc),
                    onClick = {
                        runCatching {
                            restoreLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                        }
                    }
                )
            }

            SettingsGroup(title = stringResource(R.string.storage_section)) {
                SettingsRow(
                    icon = Icons.Default.Folder,
                    title = stringResource(R.string.storage_documents_label),
                    subtitle = if (storageStats.pdfSourcesBytes > 0L) {
                        stringResource(
                            R.string.storage_pdf_sources_row,
                            PdfExportEngine.formatBytes(storageStats.pdfSourcesBytes)
                        )
                    } else null,
                    value = PdfExportEngine.formatBytes(storageStats.documentsBytes)
                )
                RowDivider()
                SettingsRow(
                    icon = Icons.Default.Delete,
                    title = stringResource(R.string.trash_title),
                    subtitle = if (trashCount > 0) {
                        pluralStringResource(R.plurals.trash_count, trashCount, trashCount)
                    } else {
                        stringResource(R.string.trash_empty_title)
                    },
                    onClick = onOpenTrash
                )
                if (storageStats.keptOriginalsBytes > 0L) {
                    RowDivider()
                    SettingsRow(
                        icon = Icons.Default.HideImage,
                        title = stringResource(R.string.remove_kept_originals),
                        subtitle = stringResource(
                            R.string.remove_kept_originals_value,
                            PdfExportEngine.formatBytes(storageStats.keptOriginalsBytes)
                        ),
                        onClick = { openDialog = SettingsDialog.REMOVE_ORIGINALS }
                    )
                }
                RowDivider()
                SettingsRow(
                    icon = Icons.Default.CleaningServices,
                    title = stringResource(R.string.clear_temp_cache),
                    subtitle = stringResource(
                        R.string.storage_cache_value,
                        PdfExportEngine.formatBytes(storageStats.cacheBytes)
                    ),
                    onClick = { viewModel.clearTempCache() }
                )
            }

            SettingsGroup(title = stringResource(R.string.updates_section)) {
                SwitchRow(
                    icon = Icons.Default.Sync,
                    title = stringResource(R.string.auto_check_updates),
                    subtitle = stringResource(R.string.auto_check_updates_desc),
                    checked = prefs.autoCheckUpdates,
                    onCheckedChange = viewModel::setAutoCheckUpdates
                )
                RowDivider()
                SettingsRow(
                    icon = Icons.Default.SystemUpdate,
                    title = stringResource(
                        if (checkingUpdate) R.string.checking_updates else R.string.check_updates_now
                    ),
                    subtitle = stringResource(R.string.version_label, BuildConfig.VERSION_NAME),
                    trailing = {
                        if (checkingUpdate) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    },
                    onClick = { checkForUpdatesNow() }
                )
                RowDivider()
                SettingsRow(
                    icon = Icons.Default.History,
                    title = stringResource(R.string.release_history_title),
                    onClick = onOpenChangelog
                )
            }

            SettingsGroup(title = stringResource(R.string.settings_about)) {
                SettingsRow(
                    icon = Icons.Default.Person,
                    title = stringResource(R.string.developer_name),
                    subtitle = stringResource(R.string.developer_role)
                )
                RowDivider()
                LinkRow(Icons.Default.Public, stringResource(R.string.developer_website)) {
                    openExternalUrl("https://venomasa.github.io/")
                }
                RowDivider()
                LinkRow(Icons.Default.Code, stringResource(R.string.developer_github)) {
                    openExternalUrl("https://github.com/Venomasa")
                }
                RowDivider()
                LinkRow(Icons.Default.Work, stringResource(R.string.developer_linkedin)) {
                    openExternalUrl("https://www.linkedin.com/in/ahmedsalehaau/")
                }
                RowDivider()
                SettingsRow(
                    icon = Icons.Default.Gavel,
                    title = stringResource(R.string.open_source_licenses),
                    onClick = { openDialog = SettingsDialog.LICENSES }
                )
            }

            Text(
                text = stringResource(R.string.settings_footer, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp)
            )
        }
    }

    if (!isAppLocked) {
    when (openDialog) {
        SettingsDialog.LANGUAGE -> ChoiceDialog(
            title = stringResource(R.string.language_label),
            icon = Icons.Default.Language,
            options = languageOptions,
            selected = prefs.language,
            onSelect = { selectLanguage(it) },
            onDismiss = { openDialog = null }
        )
        SettingsDialog.THEME -> ChoiceDialog(
            title = stringResource(R.string.theme_label),
            icon = Icons.Default.DarkMode,
            options = themeOptions,
            selected = prefs.themeMode,
            onSelect = viewModel::setThemeMode,
            onDismiss = { openDialog = null }
        )
        SettingsDialog.SCANNER_MODE -> ChoiceDialog(
            title = stringResource(R.string.scanner_mode_label),
            icon = Icons.Default.CameraAlt,
            options = scannerOptions,
            selected = prefs.scannerMode,
            description = stringResource(R.string.scanner_mode_desc),
            onSelect = viewModel::setScannerMode,
            onDismiss = { openDialog = null }
        )
        SettingsDialog.IMPORT_MODE -> ChoiceDialog(
            title = stringResource(R.string.import_mode_label),
            icon = Icons.Default.PhotoLibrary,
            options = importOptions,
            selected = prefs.importCleanMode,
            description = stringResource(R.string.import_mode_desc),
            onSelect = viewModel::setImportCleanMode,
            onDismiss = { openDialog = null }
        )
        SettingsDialog.PAGE_SIZE -> ChoiceDialog(
            title = stringResource(R.string.default_pdf_size),
            icon = Icons.Default.PictureAsPdf,
            options = pageSizeOptions,
            selected = prefs.defaultPageSize,
            description = stringResource(R.string.default_pdf_size_desc),
            onSelect = viewModel::setDefaultPageSize,
            onDismiss = { openDialog = null }
        )
        SettingsDialog.LICENSES -> OpenSourceLicensesDialog(onDismiss = { openDialog = null })
        SettingsDialog.NAME_TEMPLATE -> NameTemplateDialog(
            initial = prefs.nameTemplate,
            defaultExample = defaultNameExample,
            onSave = {
                viewModel.setNameTemplate(it)
                openDialog = null
            },
            onDismiss = { openDialog = null }
        )
        SettingsDialog.SAVE_FOLDER -> AlertDialog(
            onDismissRequest = { openDialog = null },
            icon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
            title = { Text(stringResource(R.string.save_folder_title)) },
            text = {
                Text(
                    stringResource(
                        if (saveFolderReachable) R.string.save_folder_current else R.string.save_folder_lost,
                        prefs.saveFolderName
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    openDialog = null
                    pickFolder(prefs.autoBackupDays.takeIf { it > 0 })
                }) { Text(stringResource(R.string.save_folder_change)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    openDialog = null
                    viewModel.clearSaveFolder()
                }) { Text(stringResource(R.string.save_folder_use_downloads)) }
            }
        )
        SettingsDialog.AUTO_BACKUP -> AutoBackupDialog(
            options = autoBackupOptions,
            selected = if (prefs.saveFolderUri.isEmpty()) 0 else prefs.autoBackupDays,
            folderName = prefs.saveFolderName.takeIf { prefs.saveFolderUri.isNotEmpty() },
            onSelect = { days ->
                openDialog = null
                if (days > 0 && !saveFolderReachable) pickFolder(days) else viewModel.setAutoBackupDays(days)
            },
            onBackupNow = {
                openDialog = null
                if (saveFolderReachable) viewModel.backupToFolderNow() else pickFolder()
            },
            onDismiss = { openDialog = null }
        )
        SettingsDialog.REMOVE_ORIGINALS -> AlertDialog(
            onDismissRequest = { openDialog = null },
            icon = { Icon(Icons.Default.HideImage, contentDescription = null) },
            title = { Text(stringResource(R.string.remove_kept_originals_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.remove_kept_originals_message,
                        PdfExportEngine.formatBytes(storageStats.keptOriginalsBytes)
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        openDialog = null
                        viewModel.removeKeptOriginals()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text(stringResource(R.string.remove_kept_originals_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { openDialog = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
        SettingsDialog.BACKUP_ENCRYPT -> BackupEncryptDialog(
            onConfirm = { pwd ->
                openDialog = null
                pendingBackupPassword = pwd
                val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                runCatching { backupLauncher.launch("Frscan-backup-$stamp.zip") }.onFailure {
                    pendingBackupPassword = null
                    scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.no_file_picker)) }
                }
            },
            onDismiss = { openDialog = null }
        )
        null -> Unit
    }

    restorePasswordPrompt?.let { (uri, wrongPassword) ->
        RestorePasswordDialog(
            wrongPassword = wrongPassword,
            onSubmit = { pwd ->
                restorePasswordPrompt = null
                viewModel.restore(uri, pwd)
            },
            onDismiss = { restorePasswordPrompt = null }
        )
    }

    backupProgress?.let { progress ->
        AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            icon = {
                Icon(
                    if (progress.restoring) Icons.Default.SettingsBackupRestore else Icons.Default.Backup,
                    contentDescription = null
                )
            },
            title = { Text(stringResource(if (progress.restoring) R.string.restoring else R.string.backing_up)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (progress.total > 0) {
                        LinearProgressIndicator(
                            progress = { progress.done.toFloat() / progress.total },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = stringResource(R.string.backup_progress, progress.done, progress.total),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.cancelBackup() }) {
                    Text(stringResource(R.string.export_cancel))
                }
            }
        )
    }
    }
}

private fun <T> List<Pair<T, String>>.labelOf(value: T): String =
    firstOrNull { it.first == value }?.second.orEmpty()

/** Bundled third-party components and model training data (names and licenses are not translated). */
private val THIRD_PARTY_COMPONENTS = listOf(
    "Tesseract OCR 5.5.1" to "Apache License 2.0",
    "Tesseract4Android 4.9.0" to "Apache License 2.0",
    "tessdata_fast (ara, eng)" to "Apache License 2.0",
    "Leptonica 1.85.0" to "BSD 2-Clause License",
    "libjpeg (IJG)" to "Independent JPEG Group License",
    "libpng" to "PNG Reference Library License",
    "Page detection model training data: DocCornerDataset (COCO and Roboflow Universe subsets)" to "CC BY 4.0"
)

@Composable
private fun OpenSourceLicensesDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Gavel, contentDescription = null) },
        title = { Text(stringResource(R.string.open_source_licenses)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.open_source_licenses_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                THIRD_PARTY_COMPONENTS.forEach { (name, license) ->
                    Column {
                        Text(text = name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = license,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    )
}

@Composable
private fun SettingsGroup(
    title: String,
    content: @Composable () -> Unit
) {
    Column(modifier = Modifier.padding(top = 12.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column { content() }
        }
    }
}

@Composable
private fun RowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp),
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
    )
}

/**
 * One settings line: leading icon, title, optional subtitle, and either a value (choice rows),
 * a custom trailing element or a chevron when it opens something.
 */
@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    value: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(18.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.padding(start = 12.dp)
            )
        }
        when {
            trailing != null -> Box(modifier = Modifier.padding(start = 8.dp)) { trailing() }
            onClick != null -> Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
    }
}

@Composable
private fun SwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(18.dp))
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun LinkRow(icon: ImageVector, title: String, onClick: () -> Unit) {
    SettingsRow(
        icon = icon,
        title = title,
        trailing = {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        },
        onClick = onClick
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NameTemplateDialog(
    initial: String,
    defaultExample: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var field by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val template = field.text
    val now = remember { System.currentTimeMillis() }
    val preview = DocumentNamer.format(template, now, 12) ?: "$defaultExample..."
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
        title = { Text(stringResource(R.string.name_template_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.name_template_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = field,
                    onValueChange = { if (it.text.length <= DocumentNamer.MAX_LENGTH) field = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.name_template_hint)) },
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DocumentNamer.TOKENS.forEach { token ->
                        SuggestionChip(
                            // The code goes where the cursor is, spaced from the text around it
                            onClick = {
                                DocumentNamer.insertToken(template, field.selection.min, field.selection.max, token)
                                    ?.let { (text, cursor) -> field = TextFieldValue(text, TextRange(cursor)) }
                            },
                            label = { Text(token) }
                        )
                    }
                }
                Text(
                    stringResource(R.string.name_template_preview, preview),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(template) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            Row {
                if (initial.isNotEmpty()) {
                    TextButton(onClick = { onSave("") }) { Text(stringResource(R.string.name_template_reset)) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        }
    )
}

@Composable
private fun AutoBackupDialog(
    options: List<Pair<Int, String>>,
    selected: Int,
    folderName: String?,
    onSelect: (Int) -> Unit,
    onBackupNow: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Schedule, contentDescription = null) },
        title = { Text(stringResource(R.string.auto_backup_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                options.forEach { (value, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = value == selected, role = Role.RadioButton, onClick = { onSelect(value) }),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Text(
                    text = if (folderName != null) stringResource(R.string.auto_backup_where, folderName)
                    else stringResource(R.string.auto_backup_pick_folder),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onBackupNow) { Text(stringResource(R.string.auto_backup_now)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
private fun <T> ChoiceDialog(
    title: String,
    icon: ImageVector,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    description: String? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(icon, contentDescription = null) },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                options.forEach { (value, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(
                                selected = value == selected,
                                role = Role.RadioButton,
                                onClick = {
                                    onDismiss()
                                    onSelect(value)
                                }
                            ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                if (description != null) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
private fun BackupEncryptDialog(
    onConfirm: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val mismatch = password.isNotEmpty() && password != confirm
    val canProceed = password.isEmpty() || !mismatch

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Lock, contentDescription = null) },
        title = { Text(stringResource(R.string.backup_encrypt_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.backup_encrypt_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.backup_password_optional)) },
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(
                                if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = null
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (password.isNotEmpty()) {
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.backup_confirm_password)) },
                        isError = mismatch,
                        supportingText = if (mismatch) {
                            { Text(stringResource(R.string.backup_passwords_mismatch)) }
                        } else null,
                        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(password.takeIf { it.isNotEmpty() }) },
                enabled = canProceed
            ) { Text(stringResource(R.string.backup_continue)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
private fun RestorePasswordDialog(
    wrongPassword: Boolean,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var showError by remember(wrongPassword) { mutableStateOf(wrongPassword) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Lock, contentDescription = null) },
        title = { Text(stringResource(R.string.backup_password_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.backup_password_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        if (showError) showError = false
                    },
                    singleLine = true,
                    isError = showError,
                    supportingText = if (showError) {
                        { Text(stringResource(R.string.backup_password_wrong)) }
                    } else null,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(
                                if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = null
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(password) },
                enabled = password.isNotEmpty()
            ) { Text(stringResource(R.string.restore_backup)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
