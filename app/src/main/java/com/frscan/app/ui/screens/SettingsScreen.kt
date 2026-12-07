package com.frscan.app.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.frscan.app.BuildConfig
import com.frscan.app.R
import com.frscan.app.data.prefs.AppLanguage
import com.frscan.app.data.prefs.LocaleHelper
import com.frscan.app.data.prefs.PdfPageSize
import com.frscan.app.data.prefs.ScannerMode
import com.frscan.app.data.prefs.ThemeMode
import com.frscan.app.engine.AppUpdateInfo
import com.frscan.app.engine.BiometricLockHelper
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.UpdateCheckOutcome
import com.frscan.app.engine.UpdateChecker
import com.frscan.app.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onUpdateAvailable: (AppUpdateInfo) -> Unit,
    onOpenChangelog: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val prefs by viewModel.prefs.collectAsState()
    val storageStats by viewModel.storageStats.collectAsState()
    var checkingUpdate by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }

    fun selectLanguage(target: AppLanguage) {
        if (target == prefs.language) return
        LocaleHelper.saveLanguageSync(context, target)
        viewModel.setLanguage(target)
        (context as? Activity)?.recreate()
    }

    fun openExternalUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    fun toggleBiometricLock(desired: Boolean) {
        if (!desired) {
            viewModel.setBiometricLockEnabled(false)
            return
        }
        val fragActivity = context as? FragmentActivity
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Appearance & Language
            SettingsCard(title = stringResource(R.string.appearance_section)) {
                Text(stringResource(R.string.language_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = prefs.language == AppLanguage.SYSTEM,
                        onClick = { selectLanguage(AppLanguage.SYSTEM) },
                        label = { Text(stringResource(R.string.lang_system)) }
                    )
                    FilterChip(
                        selected = prefs.language == AppLanguage.AR,
                        onClick = { selectLanguage(AppLanguage.AR) },
                        label = { Text(stringResource(R.string.lang_arabic)) }
                    )
                    FilterChip(
                        selected = prefs.language == AppLanguage.EN,
                        onClick = { selectLanguage(AppLanguage.EN) },
                        label = { Text(stringResource(R.string.lang_english)) }
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.theme_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = prefs.themeMode == ThemeMode.SYSTEM,
                        onClick = { viewModel.setThemeMode(ThemeMode.SYSTEM) },
                        label = { Text(stringResource(R.string.theme_system)) }
                    )
                    FilterChip(
                        selected = prefs.themeMode == ThemeMode.LIGHT,
                        onClick = { viewModel.setThemeMode(ThemeMode.LIGHT) },
                        label = { Text(stringResource(R.string.theme_light)) }
                    )
                    FilterChip(
                        selected = prefs.themeMode == ThemeMode.DARK,
                        onClick = { viewModel.setThemeMode(ThemeMode.DARK) },
                        label = { Text(stringResource(R.string.theme_dark)) }
                    )
                }
            }

            // Scanner & PDF Behavior
            SettingsCard(title = stringResource(R.string.behavior_section)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = stringResource(R.string.auto_open_scanner),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.auto_open_scanner_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.autoLaunchScanner,
                        onCheckedChange = viewModel::setAutoLaunchScanner
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.scanner_mode_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = prefs.scannerMode == ScannerMode.SMART_MLKIT,
                        onClick = { viewModel.setScannerMode(ScannerMode.SMART_MLKIT) },
                        label = { Text(stringResource(R.string.scanner_mode_smart)) }
                    )
                    FilterChip(
                        selected = prefs.scannerMode == ScannerMode.DIRECT_CAMERA,
                        onClick = { viewModel.setScannerMode(ScannerMode.DIRECT_CAMERA) },
                        label = { Text(stringResource(R.string.scanner_mode_direct)) }
                    )
                }
                Text(
                    text = stringResource(R.string.scanner_mode_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = stringResource(R.string.auto_fix_orientation),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.auto_fix_orientation_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.autoFixOrientation,
                        onCheckedChange = viewModel::setAutoFixOrientation
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.default_pdf_size), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = prefs.defaultPageSize == PdfPageSize.A4,
                        onClick = { viewModel.setDefaultPageSize(PdfPageSize.A4) },
                        label = { Text(stringResource(R.string.size_a4)) }
                    )
                    FilterChip(
                        selected = prefs.defaultPageSize == PdfPageSize.AUTO,
                        onClick = { viewModel.setDefaultPageSize(PdfPageSize.AUTO) },
                        label = { Text(stringResource(R.string.size_auto)) }
                    )
                }
            }

            // Storage
            SettingsCard(title = stringResource(R.string.storage_section)) {
                Text(
                    text = stringResource(
                        R.string.documents_storage,
                        PdfExportEngine.formatBytes(storageStats.documentsBytes)
                    ),
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = stringResource(
                        R.string.temp_cache_storage,
                        PdfExportEngine.formatBytes(storageStats.cacheBytes)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = {
                        viewModel.clearTempCache {
                            scope.launch {
                                snackbarHostState.showSnackbar(context.getString(R.string.cache_cleared))
                            }
                        }
                    }
                ) {
                    Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.clear_temp_cache))
                }
            }

            // Privacy & Security
            SettingsCard(title = stringResource(R.string.privacy_section)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = stringResource(R.string.biometric_lock_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.biometric_lock_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.biometricLockEnabled,
                        onCheckedChange = { toggleBiometricLock(it) }
                    )
                }

                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    Text(
                        text = stringResource(R.string.privacy_statement),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Updates
            SettingsCard(title = stringResource(R.string.updates_section)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = stringResource(R.string.auto_check_updates),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.auto_check_updates_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.autoCheckUpdates,
                        onCheckedChange = viewModel::setAutoCheckUpdates
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        enabled = !checkingUpdate,
                        onClick = {
                            scope.launch {
                                checkingUpdate = true
                                val outcome = UpdateChecker.checkForUpdateDetailed(BuildConfig.VERSION_NAME)
                                if (outcome !is UpdateCheckOutcome.Failed) {
                                    viewModel.recordUpdateCheck(System.currentTimeMillis())
                                }
                                checkingUpdate = false
                                when (outcome) {
                                    is UpdateCheckOutcome.Available -> onUpdateAvailable(outcome.info)
                                    UpdateCheckOutcome.UpToDate -> {
                                        snackbarHostState.showSnackbar(
                                            context.getString(R.string.up_to_date, BuildConfig.VERSION_NAME)
                                        )
                                    }
                                    UpdateCheckOutcome.Failed -> {
                                        snackbarHostState.showSnackbar(
                                            context.getString(R.string.update_check_failed)
                                        )
                                    }
                                }
                            }
                        }
                    ) {
                        if (checkingUpdate) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(
                                if (checkingUpdate) R.string.checking_updates else R.string.check_updates_now
                            )
                        )
                    }

                    OutlinedButton(onClick = onOpenChangelog) {
                        Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.release_history_title))
                    }
                }
            }

            // Developer Profile & Links
            SettingsCard(title = stringResource(R.string.developer_section)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.developer_name),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.developer_role),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { openExternalUrl("https://venomasa.github.io/") }) {
                        Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.developer_website))
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                    }
                    OutlinedButton(onClick = { openExternalUrl("https://github.com/Venomasa") }) {
                        Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.developer_github))
                    }
                    OutlinedButton(onClick = { openExternalUrl("https://www.linkedin.com/in/ahmedsalehaau/") }) {
                        Icon(Icons.Default.Work, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.developer_linkedin))
                    }
                    OutlinedButton(onClick = { showLicenses = true }) {
                        Icon(Icons.Default.Gavel, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.open_source_licenses))
                    }
                }

                Text(
                    text = stringResource(R.string.version_label, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showLicenses) {
        OpenSourceLicensesDialog(onDismiss = { showLicenses = false })
    }
}

/** Bundled third-party native components (names and license identifiers are not translated). */
private val THIRD_PARTY_COMPONENTS = listOf(
    "Tesseract OCR 5.5.1" to "Apache License 2.0",
    "Tesseract4Android 4.9.0" to "Apache License 2.0",
    "tessdata_fast (ara, eng)" to "Apache License 2.0",
    "Leptonica 1.85.0" to "BSD 2-Clause License",
    "libjpeg (IJG)" to "Independent JPEG Group License",
    "libpng" to "PNG Reference Library License"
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
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            content()
        }
    }
}
