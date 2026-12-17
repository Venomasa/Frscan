package com.frscan.app.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.frscan.app.R
import com.frscan.app.data.db.PageEntity
import com.frscan.app.data.prefs.PdfPageSize
import com.frscan.app.engine.CompressionPreset
import com.frscan.app.engine.ExportFormat
import com.frscan.app.engine.ExportOptions
import com.frscan.app.engine.ExportResult
import com.frscan.app.engine.MinimalPdfWriter
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.SaveFolderUnavailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class ExportAction { SAVE, SHARE }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExportSheet(
    title: String,
    pages: List<PageEntity>,
    defaultPageSize: PdfPageSize,
    defaultWatermarkOn: Boolean,
    exportEngine: PdfExportEngine,
    onDismiss: () -> Unit,
    onExportRun: suspend (String, List<PageEntity>, ExportOptions, (Int, Int) -> Unit) -> ExportResult,
    onShowMessage: (String) -> Unit,
    currentPage: PageEntity? = null,
    currentPageNumber: Int? = null,
    initialCurrentPageOnly: Boolean = false,
    initialFormat: ExportFormat = ExportFormat.PDF,
    /** Folder chosen in Settings for saved files (a document tree URI), or null for Downloads/Frscan. */
    saveFolderUri: String? = null,
    saveFolderName: String? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeAction by remember { mutableStateOf<ExportAction?>(null) }
    val isWorking = activeAction != null
    val workingNow by rememberUpdatedState(isWorking)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !workingNow }
    )

    val canToggleCurrentPage = currentPage != null && pages.size > 1
    var exportCurrentPageOnly by remember {
        mutableStateOf(initialCurrentPageOnly && canToggleCurrentPage)
    }
    val effectivePages = if (exportCurrentPageOnly && currentPage != null) {
        listOf(currentPage)
    } else {
        pages
    }
    val effectiveTitle = if (exportCurrentPageOnly && currentPageNumber != null) {
        "${title}_p$currentPageNumber"
    } else {
        title
    }

    var format by remember { mutableStateOf(initialFormat) }
    var pageSizing by remember {
        mutableStateOf(
            if (defaultPageSize == PdfPageSize.AUTO) MinimalPdfWriter.PageSizing.AUTO
            else MinimalPdfWriter.PageSizing.A4
        )
    }
    var pageMargins by remember { mutableStateOf(MinimalPdfWriter.PageMargins.NONE) }
    var twoUp by remember { mutableStateOf(false) }

    // Documents imported from a PDF default to Original so their vector pages stay sharp.
    var preset by remember {
        mutableStateOf(
            if (pages.any { it.pdfSourcePath != null }) CompressionPreset.ORIGINAL
            else CompressionPreset.BALANCED
        )
    }
    var customKbText by remember { mutableStateOf("800") }
    var watermarkEnabled by remember { mutableStateOf(defaultWatermarkOn) }
    val bankPreset = stringResource(R.string.watermark_preset_bank)
    val verifyPreset = stringResource(R.string.watermark_preset_verify)
    var watermarkText by remember { mutableStateOf(bankPreset) }
    var watermarkOpacity by remember { mutableFloatStateOf(0.22f) }
    // Never saved anywhere: lives only while the sheet is open
    var lockEnabled by remember { mutableStateOf(false) }
    var lockPassword by remember { mutableStateOf("") }
    var lockPasswordVisible by remember { mutableStateOf(false) }
    val lockMissingPassword = format == ExportFormat.PDF && lockEnabled && lockPassword.isEmpty()

    var searchable by remember { mutableStateOf(false) }
    var exportJob by remember { mutableStateOf<Job?>(null) }
    var textProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    var statusText by remember { mutableStateOf<String?>(null) }
    var warningText by remember { mutableStateOf<String?>(null) }

    val canUseTwoUp = format == ExportFormat.PDF && effectivePages.size > 1 && pageSizing != MinimalPdfWriter.PageSizing.AUTO

    fun buildOptions(): ExportOptions {
        val customKb = customKbText.toIntOrNull()?.coerceIn(80, 50_000) ?: 800
        return ExportOptions(
            format = format,
            pageSizing = pageSizing,
            pageMargins = if (format == ExportFormat.PDF) pageMargins else MinimalPdfWriter.PageMargins.NONE,
            twoUp = canUseTwoUp && twoUp,
            preset = preset,
            customTargetKb = customKb,
            watermarkEnabled = watermarkEnabled,
            watermarkText = watermarkText,
            watermarkOpacity = watermarkOpacity,
            password = lockPassword.takeIf { format == ExportFormat.PDF && lockEnabled && it.isNotEmpty() },
            searchable = format == ExportFormat.PDF && searchable && !(canUseTwoUp && twoUp)
        )
    }

    fun combineWarnings(result: ExportResult, sizeStr: String): String? {
        val parts = ArrayList<String>(2)
        if (result.targetExceededWarning) {
            parts += context.getString(R.string.target_exceeded_warning, sizeStr)
        }
        if (result.textMissingPages > 0) {
            parts += context.resources.getQuantityString(
                R.plurals.export_text_missing,
                result.textMissingPages,
                result.textMissingPages,
                result.textPages
            )
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    /** Runs the export, showing text-reading progress while it lasts. */
    suspend fun runExport(): ExportResult = try {
        onExportRun(effectiveTitle, effectivePages, buildOptions()) { done, total ->
            textProgress = done to total
        }
    } finally {
        textProgress = null
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isWorking) onDismiss() },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.export_title),
                style = MaterialTheme.typography.titleLarge
            )

            if (canToggleCurrentPage) {
                Text(stringResource(R.string.export_scope_label), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !exportCurrentPageOnly,
                        enabled = !isWorking,
                        onClick = { exportCurrentPageOnly = false },
                        label = { Text(stringResource(R.string.export_scope_all, pages.size)) }
                    )
                    FilterChip(
                        selected = exportCurrentPageOnly,
                        enabled = !isWorking,
                        onClick = { exportCurrentPageOnly = true },
                        label = { Text(stringResource(R.string.export_scope_current, currentPageNumber ?: 1)) }
                    )
                }
            }

            // Format
            Text(stringResource(R.string.format_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    ExportFormat.PDF to R.string.format_pdf,
                    ExportFormat.JPG to R.string.format_jpg,
                    ExportFormat.PNG to R.string.format_png,
                    ExportFormat.ZIP to R.string.format_zip
                ).forEach { (fmt, labelRes) ->
                    FilterChip(
                        selected = format == fmt,
                        enabled = !isWorking,
                        onClick = { format = fmt },
                        label = { Text(stringResource(labelRes)) }
                    )
                }
            }
            if (format == ExportFormat.PNG || format == ExportFormat.ZIP) {
                Text(
                    text = stringResource(if (format == ExportFormat.PNG) R.string.export_png_subtitle else R.string.export_zip_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (format == ExportFormat.PDF) {
                Text(stringResource(R.string.page_size_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        MinimalPdfWriter.PageSizing.A4 to R.string.size_a4,
                        MinimalPdfWriter.PageSizing.AUTO to R.string.size_auto,
                        MinimalPdfWriter.PageSizing.LETTER to R.string.page_size_letter,
                        MinimalPdfWriter.PageSizing.LEGAL to R.string.page_size_legal,
                        MinimalPdfWriter.PageSizing.A5 to R.string.page_size_a5
                    ).forEach { (sizing, labelRes) ->
                        FilterChip(
                            selected = pageSizing == sizing,
                            enabled = !isWorking,
                            onClick = { pageSizing = sizing },
                            label = { Text(stringResource(labelRes)) }
                        )
                    }
                }

                if (pageSizing != MinimalPdfWriter.PageSizing.AUTO) {
                    Text(stringResource(R.string.export_margins), style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            MinimalPdfWriter.PageMargins.NONE to R.string.margin_none,
                            MinimalPdfWriter.PageMargins.NARROW to R.string.margin_narrow,
                            MinimalPdfWriter.PageMargins.STANDARD to R.string.margin_standard
                        ).forEach { (margin, labelRes) ->
                            FilterChip(
                                selected = pageMargins == margin,
                                enabled = !isWorking,
                                onClick = { pageMargins = margin },
                                label = { Text(stringResource(labelRes)) }
                            )
                        }
                    }
                }

                if (canUseTwoUp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.export_two_up),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = stringResource(R.string.export_two_up_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = twoUp,
                            enabled = !isWorking,
                            onCheckedChange = { twoUp = it }
                        )
                    }
                }
            }

            // Quality / Size Presets (PNG is always lossless)
            if (format != ExportFormat.PNG) {
                Text(stringResource(R.string.quality_size_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val items = listOf(
                        CompressionPreset.ORIGINAL to R.string.preset_original,
                        CompressionPreset.BALANCED to R.string.preset_balanced,
                        CompressionPreset.UNDER_500KB to R.string.preset_under_500kb,
                        CompressionPreset.UNDER_1MB to R.string.preset_under_1mb,
                        CompressionPreset.UNDER_2MB to R.string.preset_under_2mb,
                        CompressionPreset.CUSTOM_KB to R.string.preset_custom
                    )
                    items.forEach { (itemPreset, labelRes) ->
                        FilterChip(
                            selected = preset == itemPreset,
                            enabled = !isWorking,
                            onClick = { preset = itemPreset },
                            label = { Text(stringResource(labelRes)) }
                        )
                    }
                }

                if (preset == CompressionPreset.CUSTOM_KB) {
                    OutlinedTextField(
                        value = customKbText,
                        enabled = !isWorking,
                        onValueChange = { input ->
                            customKbText = input.filter { it.isDigit() }.take(5)
                        },
                        label = { Text(stringResource(R.string.custom_kb_hint)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            HorizontalDivider()

            // Protective Watermark
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.protective_watermark),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = stringResource(R.string.protective_watermark_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = watermarkEnabled,
                    enabled = !isWorking,
                    onCheckedChange = { watermarkEnabled = it }
                )
            }

            if (watermarkEnabled) {
                OutlinedTextField(
                    value = watermarkText,
                    enabled = !isWorking,
                    onValueChange = { watermarkText = it.take(80) },
                    label = { Text(stringResource(R.string.watermark_text_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SuggestionChip(
                        enabled = !isWorking,
                        onClick = { watermarkText = bankPreset },
                        label = { Text(bankPreset) }
                    )
                    SuggestionChip(
                        enabled = !isWorking,
                        onClick = { watermarkText = verifyPreset },
                        label = { Text(verifyPreset) }
                    )
                }
                Text(
                    text = stringResource(
                        R.string.watermark_opacity,
                        (watermarkOpacity * 100).roundToInt()
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = watermarkOpacity,
                    enabled = !isWorking,
                    onValueChange = { watermarkOpacity = it },
                    valueRange = 0.12f..0.45f
                )
            }

            if (format == ExportFormat.PDF) {
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = stringResource(R.string.export_lock_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.export_lock_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = lockEnabled,
                        enabled = !isWorking,
                        onCheckedChange = { lockEnabled = it }
                    )
                }
                if (lockEnabled) {
                    OutlinedTextField(
                        value = lockPassword,
                        enabled = !isWorking,
                        onValueChange = { lockPassword = it.take(64) },
                        label = { Text(stringResource(R.string.pdf_password_label)) },
                        singleLine = true,
                        visualTransformation = if (lockPasswordVisible) VisualTransformation.None
                        else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { lockPasswordVisible = !lockPasswordVisible }) {
                                Icon(
                                    imageVector = if (lockPasswordVisible) Icons.Default.VisibilityOff
                                    else Icons.Default.Visibility,
                                    contentDescription = stringResource(
                                        if (lockPasswordVisible) R.string.pdf_password_hide else R.string.pdf_password_show
                                    )
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = stringResource(R.string.export_lock_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (!(canUseTwoUp && twoUp)) {
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.export_searchable_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = stringResource(R.string.export_searchable_desc),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = searchable,
                            enabled = !isWorking,
                            onCheckedChange = { searchable = it }
                        )
                    }
                }
            }

            // Show Stop/Cancel button for ALL active export modes (including large PDFs/ZIPs/PNGs)
            if (isWorking) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val tp = textProgress
                    Text(
                        text = if (tp != null) {
                            stringResource(R.string.reading_text_progress, minOf(tp.first + 1, tp.second), tp.second)
                        } else {
                            stringResource(R.string.exporting)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { exportJob?.cancel() }) {
                        Text(stringResource(R.string.export_cancel))
                    }
                }
            }

            if (statusText != null) {
                Text(
                    text = statusText!!,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (warningText != null) {
                Text(
                    text = warningText!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(Modifier.height(4.dp))

            fun performSaveToDownloads() {
                exportJob = scope.launch {
                    activeAction = ExportAction.SAVE
                    warningText = null
                    statusText = null
                    runCatching {
                        val result = runExport()
                        val saved = try {
                            if (saveFolderUri != null) {
                                exportEngine.saveToFolder(result, saveFolderUri)
                            } else {
                                exportEngine.saveToDownloads(result)
                            }
                        } finally {
                            // The saved copy is all that is needed; never leave a second one in the cache
                            withContext(NonCancellable) { exportEngine.discard(result) }
                        }
                        val sizeStr = PdfExportEngine.formatBytes(result.totalBytes)
                        warningText = combineWarnings(result, sizeStr)
                        if (saved.isNotEmpty()) {
                            val savedMsg = if (saveFolderUri != null) {
                                context.resources.getQuantityString(
                                    R.plurals.saved_to_folder, saved.size, saved.size, saveFolderName ?: "", sizeStr
                                )
                            } else if (saved.size == 1) {
                                context.getString(R.string.saved_to_downloads, saved.first(), sizeStr)
                            } else {
                                context.resources.getQuantityString(R.plurals.saved_multiple_to_downloads, saved.size, saved.size, sizeStr)
                            }
                            statusText = savedMsg
                            onShowMessage(savedMsg)
                        } else {
                            warningText = context.getString(R.string.export_failed)
                        }
                    }.onFailure { e ->
                        if (e !is CancellationException) {
                            warningText = context.getString(
                                if (e is SaveFolderUnavailableException) R.string.save_folder_unavailable else R.string.export_failed
                            )
                        }
                    }
                    activeAction = null
                }
            }

            val storagePermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    performSaveToDownloads()
                } else {
                    warningText = context.getString(R.string.storage_permission_denied)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    enabled = !isWorking && effectivePages.isNotEmpty() && !lockMissingPassword,
                    onClick = {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && saveFolderUri == null) {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                performSaveToDownloads()
                            } else {
                                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            }
                        } else {
                            performSaveToDownloads()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    if (activeAction == ExportAction.SAVE) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (activeAction == ExportAction.SAVE) stringResource(R.string.exporting)
                        else if (saveFolderUri != null) stringResource(R.string.save_to_folder_short)
                        else stringResource(R.string.save_to_downloads)
                    )
                }

                Button(
                    enabled = !isWorking && effectivePages.isNotEmpty() && !lockMissingPassword,
                    onClick = {
                        exportJob = scope.launch {
                            activeAction = ExportAction.SHARE
                            warningText = null
                            statusText = null
                            runCatching {
                                val result = runExport()
                                val sizeStr = PdfExportEngine.formatBytes(result.totalBytes)
                                statusText = context.getString(R.string.export_ready_size, sizeStr)
                                warningText = combineWarnings(result, sizeStr)
                                val shareIntent = exportEngine.buildShareIntent(
                                    result,
                                    context.getString(R.string.export_share)
                                )
                                context.startActivity(shareIntent)
                            }.onFailure { e ->
                                if (e !is CancellationException) warningText = context.getString(R.string.export_failed)
                            }
                            activeAction = null
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    if (activeAction == ExportAction.SHARE) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (activeAction == ExportAction.SHARE) stringResource(R.string.exporting)
                        else stringResource(R.string.share_action)
                    )
                }
            }
        }
    }
}
