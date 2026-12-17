package com.frscan.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.TextSnippet
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.frscan.app.IncomingSharePayload
import com.frscan.app.LocalAppLocked
import com.frscan.app.MainActivity
import com.frscan.app.R
import com.frscan.app.data.db.DocumentWithMeta
import com.frscan.app.data.db.FolderEntity
import com.frscan.app.data.db.PageEntity
import com.frscan.app.data.db.TagEntity
import com.frscan.app.data.prefs.DocumentSort
import com.frscan.app.data.prefs.ImportCleanMode
import com.frscan.app.data.prefs.ImportCleanMode.Companion.rememberedAutoClean
import com.frscan.app.data.prefs.ScannerMode
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.RelativeTime
import com.frscan.app.engine.ScannerLauncher
import com.frscan.app.ui.components.ExportSheet
import com.frscan.app.ui.components.FallbackCaptureDialog
import com.frscan.app.ui.components.IdCardFlowSheet
import com.frscan.app.ui.components.ImportCleanChoiceSheet
import com.frscan.app.ui.components.PdfPasswordDialog
import com.frscan.app.ui.components.ProcessingOverlay
import com.frscan.app.ui.prepareExternalLaunch
import com.frscan.app.ui.viewmodel.HomeEvent
import com.frscan.app.ui.viewmodel.HomeViewModel
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ScanTarget {
    DOCUMENT,
    ID_FRONT,
    ID_BACK
}

private val TAG_PALETTE = listOf(
    0xFF1E40AF.toInt(),
    0xFF0F766E.toInt(),
    0xFF047857.toInt(),
    0xFFB45309.toInt(),
    0xFFB91C1C.toInt(),
    0xFF6D28D9.toInt(),
    0xFF334155.toInt()
)

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    storage: ScanFileStorage,
    isLocked: Boolean,
    pendingShortcutAction: String?,
    onConsumeShortcut: () -> Unit,
    pendingSharePayload: IncomingSharePayload?,
    onConsumeShare: () -> Unit,
    onOpenDocument: (Long, Int) -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    val isAppLocked = isLocked || LocalAppLocked.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val docs by viewModel.documents.collectAsStateWithLifecycle()
    val activeDocCount by viewModel.activeDocumentCount.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val tags by viewModel.tags.collectAsStateWithLifecycle()
    val docTagIds by viewModel.documentTagIds.collectAsStateWithLifecycle()
    val activeFolderId by viewModel.activeFolderId.collectAsStateWithLifecycle()
    val activeTagId by viewModel.activeTagId.collectAsStateWithLifecycle()
    val ocrMatchPages by viewModel.ocrMatchPages.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val isBusy by viewModel.busy.collectAsStateWithLifecycle()
    val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()

    val tagById = remember(tags) { tags.associateBy { it.id } }

    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var selectedDocIds by remember { mutableStateOf(setOf<Long>()) }
    val inSelectionMode = selectedDocIds.isNotEmpty()

    var showCreateFolder by remember { mutableStateOf(false) }
    var showManageTags by remember { mutableStateOf(false) }
    var tagAssignTarget by remember { mutableStateOf<DocumentWithMeta?>(null) }
    var manageFolderTarget by remember { mutableStateOf<FolderEntity?>(null) }
    var renameFolderTarget by remember { mutableStateOf<FolderEntity?>(null) }
    var deleteFolderTarget by remember { mutableStateOf<FolderEntity?>(null) }
    var renameTarget by remember { mutableStateOf<DocumentWithMeta?>(null) }
    var moveTarget by remember { mutableStateOf<DocumentWithMeta?>(null) }
    var batchMoveOpen by remember { mutableStateOf(false) }
    var mergeTarget by remember { mutableStateOf<DocumentWithMeta?>(null) }
    var batchMergeIds by remember { mutableStateOf<List<Long>?>(null) }
    var exportDoc by remember { mutableStateOf<Pair<DocumentWithMeta, List<PageEntity>>?>(null) }

    // Photos waiting for the Auto-clean / As-is choice ("\n"-joined URIs, survives rotation)
    var pendingCleanUris by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCleanLockPortrait by rememberSaveable { mutableStateOf(false) }
    // Protected PDF waiting for its password (the password itself is never saved)
    var pendingPasswordPdfUri by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPasswordWrong by rememberSaveable { mutableStateOf(false) }
    var importMenuExpanded by remember { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }

    var showIdCardSheet by rememberSaveable { mutableStateOf(false) }
    var idFrontUriStr by rememberSaveable { mutableStateOf<String?>(null) }
    var idFrontApplyExif by rememberSaveable { mutableStateOf(true) }
    var idFrontLockPortrait by rememberSaveable { mutableStateOf(false) }
    var idBackUriStr by rememberSaveable { mutableStateOf<String?>(null) }
    var idBackApplyExif by rememberSaveable { mutableStateOf(true) }
    var idBackLockPortrait by rememberSaveable { mutableStateOf(false) }
    val idFrontUri: Uri? = remember(idFrontUriStr) { idFrontUriStr?.let { runCatching { Uri.parse(it) }.getOrNull() } }
    val idBackUri: Uri? = remember(idBackUriStr) { idBackUriStr?.let { runCatching { Uri.parse(it) }.getOrNull() } }

    var showFallbackDialog by remember { mutableStateOf(false) }
    var activeScanTargetName by rememberSaveable { mutableStateOf(ScanTarget.DOCUMENT.name) }
    val activeScanTarget = runCatching { ScanTarget.valueOf(activeScanTargetName) }.getOrDefault(ScanTarget.DOCUMENT)
    var pendingCameraUriStr by rememberSaveable { mutableStateOf<String?>(null) }
    var autoLaunchedOnce by rememberSaveable { mutableStateOf(false) }

    // Prune stale selections if documents leave the visible list
    LaunchedEffect(docs) {
        if (selectedDocIds.isNotEmpty()) {
            val valid = docs.map { it.id }.toSet()
            val kept = selectedDocIds.intersect(valid)
            if (kept.size != selectedDocIds.size) selectedDocIds = kept
        }
    }

    // Back button exits selection -> closes search -> clears folder/tag filter
    BackHandler(enabled = inSelectionMode || searchExpanded || activeFolderId != null || activeTagId != null) {
        when {
            inSelectionMode -> selectedDocIds = emptySet()
            searchExpanded -> {
                searchExpanded = false
                viewModel.updateSearchQuery("")
            }
            activeTagId != null -> viewModel.selectTag(null)
            activeFolderId != null -> viewModel.selectFolder(null)
        }
    }

    fun timestampLabel(): String = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())

    fun safeLaunch(action: () -> Unit) {
        runCatching(action).onFailure {
            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.no_app_available)) }
        }
    }

    fun handleIncomingUris(
        uris: List<Uri>,
        target: ScanTarget,
        autoEnhance: Boolean,
        applyExif: Boolean,
        lockPortrait: Boolean = false
    ) {
        if (uris.isEmpty()) return
        when (target) {
            ScanTarget.DOCUMENT -> {
                // Photos (gallery, Direct Camera, shared) can be auto-cleaned; ML Kit pages are
                // already cropped by the scanner. Ask unless the user remembered a choice.
                var clean = autoEnhance
                if (autoEnhance) {
                    val remembered = prefs.importCleanMode.rememberedAutoClean()
                    if (remembered == null) {
                        pendingCleanLockPortrait = lockPortrait
                        pendingCleanUris = uris.joinToString("\n")
                        return
                    }
                    clean = remembered
                }
                val title = context.getString(R.string.default_scan_title, timestampLabel())
                viewModel.createDocumentFromUris(
                    title = title,
                    uris = uris,
                    autoEnhance = clean,
                    applyExif = applyExif,
                    lockPortrait = lockPortrait
                )
            }
            ScanTarget.ID_FRONT -> {
                idFrontUriStr = uris.first().toString()
                idFrontApplyExif = applyExif
                idFrontLockPortrait = lockPortrait
                showIdCardSheet = true
            }
            ScanTarget.ID_BACK -> {
                idBackUriStr = uris.first().toString()
                idBackApplyExif = applyExif
                idBackLockPortrait = lockPortrait
                showIdCardSheet = true
            }
        }
    }

    val pdfImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importPdfDocument(uri)
        }
    }

    val mlKitLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val uris = scanResult?.pages?.map { it.imageUri }.orEmpty()
            handleIncomingUris(
                uris = uris,
                target = activeScanTarget,
                autoEnhance = false,
                applyExif = false
            )
        }
    }

    val galleryMultiLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(20)
    ) { uris ->
        handleIncomingUris(uris, activeScanTarget, autoEnhance = true, applyExif = true)
    }

    val gallerySingleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            handleIncomingUris(listOf(uri), activeScanTarget, autoEnhance = true, applyExif = true)
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uriStr = pendingCameraUriStr
        pendingCameraUriStr = null
        val uri = uriStr?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (success && uri != null) {
            handleIncomingUris(
                uris = listOf(uri),
                target = activeScanTarget,
                autoEnhance = true,
                applyExif = true,
                lockPortrait = true
            )
        }
    }

    fun launchSystemCamera() {
        val tempFile = storage.createCameraTempFile()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", tempFile)
        pendingCameraUriStr = uri.toString()
        safeLaunch { cameraLauncher.launch(uri, context.prepareExternalLaunch()) }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchSystemCamera()
        } else {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.camera_permission_denied))
            }
        }
    }

    fun startCameraWithPermission() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchSystemCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun startGalleryPicker(target: ScanTarget) {
        activeScanTargetName = target.name
        val req = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        safeLaunch {
            if (target == ScanTarget.DOCUMENT) {
                galleryMultiLauncher.launch(req)
            } else {
                gallerySingleLauncher.launch(req)
            }
        }
    }

    fun startScanner(target: ScanTarget) {
        activeScanTargetName = target.name
        if (prefs.scannerMode == ScannerMode.DIRECT_CAMERA) {
            startCameraWithPermission()
            return
        }
        val hostActivity = activity ?: run {
            showFallbackDialog = true
            return
        }
        val pageLimit = if (target == ScanTarget.DOCUMENT) 50 else 1
        ScannerLauncher.launchMlKitScanner(
            activity = hostActivity,
            pageLimit = pageLimit,
            galleryImportAllowed = true,
            onIntentReady = { sender ->
                safeLaunch {
                    mlKitLauncher.launch(IntentSenderRequest.Builder(sender).build(), context.prepareExternalLaunch())
                }
            },
            onUnavailable = {
                showFallbackDialog = true
            }
        )
    }

    val latestOpenDocument by rememberUpdatedState(onOpenDocument)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is HomeEvent.OpenDocument -> latestOpenDocument(event.docId, event.initialPage)
                is HomeEvent.Message -> launch {
                    snackbarHostState.showSnackbar(event.message.resolve(context))
                }
                HomeEvent.ClearIdCardInputs -> {
                    idFrontUriStr = null
                    idBackUriStr = null
                }
                is HomeEvent.PdfPasswordRequired -> {
                    pendingPasswordWrong = event.wrongPassword
                    pendingPasswordPdfUri = event.uri.toString()
                }
                is HomeEvent.MovedToTrash -> launch {
                    val result = snackbarHostState.showSnackbar(
                        message = context.getString(R.string.moved_to_trash),
                        actionLabel = context.getString(R.string.undo),
                        duration = SnackbarDuration.Long
                    )
                    if (result == SnackbarResult.ActionPerformed) viewModel.restoreFromTrash(event.docId)
                }
            }
        }
    }

    LaunchedEffect(pendingSharePayload, isAppLocked, prefs.isLoaded) {
        if (isAppLocked || !prefs.isLoaded) return@LaunchedEffect
        val payload = pendingSharePayload ?: return@LaunchedEffect
        autoLaunchedOnce = true
        onConsumeShare()
        when (payload) {
            is IncomingSharePayload.Pdf -> {
                viewModel.importPdfDocument(payload.uri)
            }
            is IncomingSharePayload.Images -> {
                handleIncomingUris(
                    uris = payload.uris,
                    target = ScanTarget.DOCUMENT,
                    autoEnhance = true,
                    applyExif = true,
                    lockPortrait = false
                )
            }
        }
    }

    LaunchedEffect(pendingShortcutAction, isAppLocked, prefs.isLoaded) {
        if (isAppLocked || !prefs.isLoaded) return@LaunchedEffect
        when (pendingShortcutAction) {
            MainActivity.ACTION_QUICK_SCAN -> {
                autoLaunchedOnce = true
                onConsumeShortcut()
                startScanner(ScanTarget.DOCUMENT)
            }
            MainActivity.ACTION_QUICK_ID_CARD -> {
                autoLaunchedOnce = true
                onConsumeShortcut()
                showIdCardSheet = true
            }
            else -> {
                val docId = MainActivity.parseOpenDocumentAction(pendingShortcutAction)
                if (docId != null) {
                    autoLaunchedOnce = true
                    onConsumeShortcut()
                    onOpenDocument(docId, 0)
                }
            }
        }
    }

    LaunchedEffect(prefs.isLoaded, prefs.autoLaunchScanner, isAppLocked) {
        if (prefs.isLoaded && !isAppLocked && prefs.autoLaunchScanner && !autoLaunchedOnce &&
            pendingShortcutAction == null && pendingSharePayload == null
        ) {
            autoLaunchedOnce = true
            startScanner(ScanTarget.DOCUMENT)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (inSelectionMode) {
                    val allSelectedPinned = docs
                        .filter { it.id in selectedDocIds }
                        .all { it.isPinned }
                    TopAppBar(
                        title = {
                            Text(
                                text = pluralStringResource(R.plurals.selected_count, selectedDocIds.size, selectedDocIds.size),
                                style = MaterialTheme.typography.titleMedium
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { selectedDocIds = emptySet() }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cancel))
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = {
                                    selectedDocIds = if (selectedDocIds.size == docs.size) {
                                        emptySet()
                                    } else {
                                        docs.map { it.id }.toSet()
                                    }
                                }
                            ) {
                                Icon(Icons.Default.SelectAll, contentDescription = stringResource(R.string.select_all))
                            }
                            IconButton(
                                onClick = {
                                    val ids = selectedDocIds
                                    selectedDocIds = emptySet()
                                    viewModel.setPinnedBatch(ids, !allSelectedPinned)
                                }
                            ) {
                                Icon(
                                    imageVector = if (allSelectedPinned) Icons.Outlined.PushPin else Icons.Default.PushPin,
                                    contentDescription = stringResource(if (allSelectedPinned) R.string.unpin else R.string.pin_to_top)
                                )
                            }
                            IconButton(onClick = { batchMoveOpen = true }) {
                                Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = stringResource(R.string.move_to_folder))
                            }
                            if (selectedDocIds.size >= 2) {
                                IconButton(
                                    onClick = {
                                        val ordered = docs.filter { it.id in selectedDocIds }.map { it.id }
                                        selectedDocIds = emptySet()
                                        batchMergeIds = ordered
                                    }
                                ) {
                                    Icon(Icons.Default.Merge, contentDescription = stringResource(R.string.merge_action))
                                }
                            }
                            IconButton(
                                onClick = {
                                    val ids = selectedDocIds
                                    selectedDocIds = emptySet()
                                    viewModel.moveToTrashBatch(ids)
                                }
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.move_to_trash),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    )
                } else if (searchExpanded) {
                    val searchFocusRequester = remember { FocusRequester() }
                    LaunchedEffect(Unit) {
                        runCatching { searchFocusRequester.requestFocus() }
                    }
                    TopAppBar(
                        title = {
                            OutlinedTextField(
                                value = query,
                                onValueChange = viewModel::updateSearchQuery,
                                placeholder = { Text(stringResource(R.string.search_documents)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(searchFocusRequester)
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = {
                                searchExpanded = false
                                viewModel.updateSearchQuery("")
                            }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.clear))
                            }
                        }
                    )
                } else {
                    TopAppBar(
                        title = {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge
                            )
                        },
                        actions = {
                            IconButton(onClick = { searchExpanded = true }) {
                                Icon(Icons.Default.Search, contentDescription = stringResource(R.string.search))
                            }
                            Box {
                                IconButton(onClick = { sortMenuExpanded = true }) {
                                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.sort_by))
                                }
                                DropdownMenu(
                                    expanded = sortMenuExpanded,
                                    onDismissRequest = { sortMenuExpanded = false }
                                ) {
                                    listOf(
                                        DocumentSort.UPDATED to R.string.sort_updated,
                                        DocumentSort.NAME to R.string.sort_name,
                                        DocumentSort.SIZE to R.string.sort_size,
                                        DocumentSort.OLDEST to R.string.sort_oldest
                                    ).forEach { (option, label) ->
                                        DropdownMenuItem(
                                            text = { Text(stringResource(label)) },
                                            trailingIcon = {
                                                if (prefs.documentSort == option) {
                                                    Icon(Icons.Default.Check, contentDescription = null)
                                                }
                                            },
                                            onClick = {
                                                sortMenuExpanded = false
                                                viewModel.setDocumentSort(option)
                                            }
                                        )
                                    }
                                }
                            }
                            IconButton(onClick = { viewModel.toggleGridView(!prefs.viewAsGrid) }) {
                                Icon(
                                    imageVector = if (prefs.viewAsGrid) Icons.AutoMirrored.Filled.ViewList
                                    else Icons.Default.GridView,
                                    contentDescription = stringResource(
                                        if (prefs.viewAsGrid) R.string.list_view else R.string.grid_view
                                    )
                                )
                            }
                            IconButton(onClick = onOpenSettings) {
                                Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings))
                            }
                        }
                    )
                }
            },
            bottomBar = {
                if (!searchExpanded && !inSelectionMode) {
                    Surface(
                        tonalElevation = 2.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showIdCardSheet = true },
                                enabled = !isBusy,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
                            ) {
                                Icon(Icons.Default.Badge, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.id_card_mode),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Box {
                                OutlinedButton(
                                    onClick = { importMenuExpanded = true },
                                    enabled = !isBusy,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
                                ) {
                                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.import_photos),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                DropdownMenu(
                                    expanded = importMenuExpanded,
                                    onDismissRequest = { importMenuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.import_photos_gallery)) },
                                        leadingIcon = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                                        onClick = {
                                            importMenuExpanded = false
                                            startGalleryPicker(ScanTarget.DOCUMENT)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.import_pdf_file)) },
                                        leadingIcon = { Icon(Icons.Default.PictureAsPdf, contentDescription = null) },
                                        onClick = {
                                            importMenuExpanded = false
                                            safeLaunch { pdfImportLauncher.launch(arrayOf("application/pdf")) }
                                        }
                                    )
                                }
                            }

                            Spacer(Modifier.weight(1f))

                            ExtendedFloatingActionButton(
                                onClick = { if (!isBusy) startScanner(ScanTarget.DOCUMENT) },
                                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 0.dp),
                                icon = { Icon(Icons.Default.DocumentScanner, contentDescription = null) },
                                text = {
                                    Text(
                                        text = stringResource(R.string.scan_document),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                // Folder chips row
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item {
                        FolderChip(
                            label = stringResource(R.string.all_documents),
                            icon = Icons.Default.Inventory2,
                            selected = activeFolderId == null,
                            onClick = { viewModel.selectFolder(null) }
                        )
                    }
                    items(folders, key = { it.id }) { folder ->
                        val isSelected = activeFolderId == folder.id
                        FolderChip(
                            label = folder.name,
                            icon = Icons.Default.Folder,
                            selected = isSelected,
                            onClick = { viewModel.selectFolder(if (isSelected) null else folder.id) },
                            onLongClick = { manageFolderTarget = folder }
                        )
                    }
                    item {
                        FolderChip(
                            label = stringResource(R.string.new_folder),
                            icon = Icons.Default.CreateNewFolder,
                            selected = false,
                            outlinedAccent = true,
                            onClick = { showCreateFolder = true }
                        )
                    }
                    item {
                        FolderChip(
                            label = stringResource(R.string.tags),
                            icon = Icons.AutoMirrored.Filled.Label,
                            selected = activeTagId != null,
                            outlinedAccent = activeTagId == null,
                            onClick = { showManageTags = true }
                        )
                    }
                }

                // Active tags filter strip (shown automatically when user has created tags)
                if (tags.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(tags, key = { it.id }) { tag ->
                            val isSelected = activeTagId == tag.id
                            TagFilterChip(
                                tag = tag,
                                selected = isSelected,
                                onClick = { viewModel.selectTag(tag.id) },
                                onLongClick = { showManageTags = true }
                            )
                        }
                    }
                }

                if (docs.isEmpty()) {
                    EmptyDocumentsState(
                        isSearching = query.isNotBlank(),
                        hasFolderFilter = activeFolderId != null,
                        hasTagFilter = activeTagId != null,
                        hasAnyDocuments = activeDocCount > 0,
                        onScan = { startScanner(ScanTarget.DOCUMENT) },
                        onIdCard = { showIdCardSheet = true }
                    )
                } else if (prefs.viewAsGrid) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 160.dp),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(docs, key = { it.id }) { doc ->
                            val isSelected = doc.id in selectedDocIds
                            val docTags = docTagIds[doc.id].orEmpty().mapNotNull { tagById[it] }
                            val ocrPage = ocrMatchPages[doc.id]
                            DocumentGridCard(
                                doc = doc,
                                docTags = docTags,
                                ocrMatchedPageIndex = ocrPage,
                                selected = isSelected,
                                inSelectionMode = inSelectionMode,
                                canMerge = activeDocCount > 1,
                                onClick = {
                                    if (inSelectionMode) {
                                        selectedDocIds = if (isSelected) selectedDocIds - doc.id else selectedDocIds + doc.id
                                    } else {
                                        onOpenDocument(doc.id, ocrPage ?: 0)
                                    }
                                },
                                onLongClick = {
                                    selectedDocIds = if (isSelected) selectedDocIds - doc.id else selectedDocIds + doc.id
                                },
                                onRename = { renameTarget = doc },
                                onMove = { moveTarget = doc },
                                onTags = { tagAssignTarget = doc },
                                onMerge = { mergeTarget = doc },
                                onExport = {
                                    scope.launch {
                                        val pages = viewModel.getPagesForExport(doc.id)
                                        if (pages.isNotEmpty()) exportDoc = doc to pages
                                    }
                                },
                                onTogglePin = { viewModel.setPinned(doc.id, !doc.isPinned) },
                                onDelete = { viewModel.moveToTrash(doc.id) }
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(docs, key = { it.id }) { doc ->
                            val isSelected = doc.id in selectedDocIds
                            val docTags = docTagIds[doc.id].orEmpty().mapNotNull { tagById[it] }
                            val ocrPage = ocrMatchPages[doc.id]
                            DocumentListCard(
                                doc = doc,
                                docTags = docTags,
                                ocrMatchedPageIndex = ocrPage,
                                selected = isSelected,
                                inSelectionMode = inSelectionMode,
                                canMerge = activeDocCount > 1,
                                onClick = {
                                    if (inSelectionMode) {
                                        selectedDocIds = if (isSelected) selectedDocIds - doc.id else selectedDocIds + doc.id
                                    } else {
                                        onOpenDocument(doc.id, ocrPage ?: 0)
                                    }
                                },
                                onLongClick = {
                                    selectedDocIds = if (isSelected) selectedDocIds - doc.id else selectedDocIds + doc.id
                                },
                                onRename = { renameTarget = doc },
                                onMove = { moveTarget = doc },
                                onTags = { tagAssignTarget = doc },
                                onMerge = { mergeTarget = doc },
                                onExport = {
                                    scope.launch {
                                        val pages = viewModel.getPagesForExport(doc.id)
                                        if (pages.isNotEmpty()) exportDoc = doc to pages
                                    }
                                },
                                onTogglePin = { viewModel.setPinned(doc.id, !doc.isPinned) },
                                onDelete = { viewModel.moveToTrash(doc.id) }
                            )
                        }
                    }
                }
            }
        }

        // Full-screen overlay outside Scaffold so top & bottom bars cannot be tapped while busy
        val progress = importProgress
        if (progress != null) {
            ProcessingOverlay(progress = progress, onCancel = { viewModel.cancelImport() })
        } else if (isBusy) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.65f))
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        }
    }

    if (isAppLocked) return

    if (showFallbackDialog) {
        FallbackCaptureDialog(
            onPickCamera = { startCameraWithPermission() },
            onPickGallery = { startGalleryPicker(activeScanTarget) },
            onDismiss = { showFallbackDialog = false }
        )
    }

    if (showIdCardSheet) {
        IdCardFlowSheet(
            frontUri = idFrontUri,
            backUri = idBackUri,
            onScanFront = { startScanner(ScanTarget.ID_FRONT) },
            onScanBack = { startScanner(ScanTarget.ID_BACK) },
            onPickFrontGallery = { startGalleryPicker(ScanTarget.ID_FRONT) },
            onPickBackGallery = { startGalleryPicker(ScanTarget.ID_BACK) },
            onCombine = { template, frontRot, backRot ->
                val f = idFrontUri
                val b = idBackUri
                if (f != null && b != null) {
                    showIdCardSheet = false
                    val title = context.getString(R.string.default_id_card_title, timestampLabel())
                    viewModel.createIdCardDocument(
                        title = title,
                        frontUri = f,
                        backUri = b,
                        frontApplyExif = idFrontApplyExif,
                        frontLockPortrait = idFrontLockPortrait,
                        backApplyExif = idBackApplyExif,
                        backLockPortrait = idBackLockPortrait,
                        template = template,
                        frontRotationDeg = frontRot,
                        backRotationDeg = backRot
                    )
                }
            },
            onDismiss = { showIdCardSheet = false }
        )
    }

    if (showCreateFolder) {
        TextInputDialog(
            title = stringResource(R.string.new_folder),
            label = stringResource(R.string.folder_name),
            initialValue = "",
            confirmLabel = stringResource(R.string.create),
            onConfirm = {
                viewModel.createFolder(it)
                showCreateFolder = false
            },
            onDismiss = { showCreateFolder = false }
        )
    }

    if (showManageTags) {
        ManageTagsDialog(
            tags = tags,
            onCreateTag = { name, color -> viewModel.createTag(name, color) },
            onDeleteTag = { tagId -> viewModel.deleteTag(tagId) },
            onDismiss = { showManageTags = false }
        )
    }

    tagAssignTarget?.let { target ->
        val attached = docTagIds[target.id].orEmpty()
        AssignTagsDialog(
            docTitle = target.title,
            tags = tags,
            attachedTagIds = attached,
            onToggle = { tagId, attach -> viewModel.toggleDocumentTag(target.id, tagId, attach) },
            onCreateTag = { name, color -> viewModel.createTag(name, color) },
            onDismiss = { tagAssignTarget = null }
        )
    }

    manageFolderTarget?.let { folder ->
        AlertDialog(
            onDismissRequest = { manageFolderTarget = null },
            title = { Text(folder.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            manageFolderTarget = null
                            renameFolderTarget = folder
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.rename_folder), modifier = Modifier.weight(1f))
                    }
                    TextButton(
                        onClick = {
                            manageFolderTarget = null
                            deleteFolderTarget = folder
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.delete_folder),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { manageFolderTarget = null }) {
                    Text(stringResource(R.string.close))
                }
            }
        )
    }

    renameFolderTarget?.let { folder ->
        TextInputDialog(
            title = stringResource(R.string.rename_folder),
            label = stringResource(R.string.folder_name),
            initialValue = folder.name,
            confirmLabel = stringResource(R.string.save),
            onConfirm = {
                viewModel.renameFolder(folder.id, it)
                renameFolderTarget = null
            },
            onDismiss = { renameFolderTarget = null }
        )
    }

    deleteFolderTarget?.let { folder ->
        AlertDialog(
            onDismissRequest = { deleteFolderTarget = null },
            title = { Text(stringResource(R.string.delete_folder_title)) },
            text = { Text(stringResource(R.string.delete_folder_message, folder.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteFolder(folder.id)
                        deleteFolderTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteFolderTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    renameTarget?.let { target ->
        TextInputDialog(
            title = stringResource(R.string.rename_document),
            label = stringResource(R.string.document_title),
            initialValue = target.title,
            confirmLabel = stringResource(R.string.save),
            onConfirm = {
                viewModel.renameDocument(target.id, it)
                renameTarget = null
            },
            onDismiss = { renameTarget = null },
            onSuggest = { viewModel.suggestTitle(target.id) }
        )
    }

    moveTarget?.let { target ->
        MoveFolderDialog(
            folders = folders,
            currentFolderId = target.folderId,
            onSelect = { chosen ->
                viewModel.moveDocument(target.id, chosen)
                moveTarget = null
            },
            onDismiss = { moveTarget = null }
        )
    }

    if (batchMoveOpen) {
        MoveFolderDialog(
            folders = folders,
            currentFolderId = activeFolderId,
            onSelect = { chosen ->
                val ids = selectedDocIds
                selectedDocIds = emptySet()
                batchMoveOpen = false
                viewModel.moveDocuments(ids, chosen)
            },
            onDismiss = { batchMoveOpen = false }
        )
    }

    batchMergeIds?.let { ids ->
        val firstTitle = docs.firstOrNull { it.id == ids.firstOrNull() }?.title ?: stringResource(R.string.default_scan_title, timestampLabel())
        TextInputDialog(
            title = stringResource(R.string.merge_documents_title),
            label = stringResource(R.string.merged_title_label),
            initialValue = firstTitle,
            confirmLabel = stringResource(R.string.merge_action),
            onConfirm = { mergedTitle ->
                batchMergeIds = null
                viewModel.mergeDocuments(ids, mergedTitle)
            },
            onDismiss = { batchMergeIds = null }
        )
    }

    pendingPasswordPdfUri?.let { uriStr ->
        PdfPasswordDialog(
            wrongPassword = pendingPasswordWrong,
            onSubmit = { password ->
                pendingPasswordPdfUri = null
                runCatching { Uri.parse(uriStr) }.getOrNull()?.let { uri ->
                    viewModel.importPdfDocument(uri, password)
                }
            },
            onDismiss = { pendingPasswordPdfUri = null }
        )
    }

    pendingCleanUris?.let { joined ->
        val uris = remember(joined) {
            joined.split("\n").mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
        }
        ImportCleanChoiceSheet(
            photoCount = uris.size,
            onChoose = { autoClean, rememberChoice ->
                pendingCleanUris = null
                if (rememberChoice) {
                    viewModel.setImportCleanMode(
                        if (autoClean) ImportCleanMode.AUTO_CLEAN else ImportCleanMode.AS_IS
                    )
                }
                viewModel.createDocumentFromUris(
                    title = context.getString(R.string.default_scan_title, timestampLabel()),
                    uris = uris,
                    autoEnhance = autoClean,
                    applyExif = true,
                    lockPortrait = pendingCleanLockPortrait
                )
            },
            onDismiss = { pendingCleanUris = null }
        )
    }

    mergeTarget?.let { anchor ->
        MergeDocumentsDialog(
            anchorDoc = anchor,
            otherDocs = docs.filter { it.id != anchor.id },
            onMerge = { selectedOtherIds, mergedTitle ->
                mergeTarget = null
                viewModel.mergeDocuments(listOf(anchor.id) + selectedOtherIds, mergedTitle)
            },
            onDismiss = { mergeTarget = null }
        )
    }

    exportDoc?.let { (doc, pages) ->
        ExportSheet(
            title = doc.title,
            pages = pages,
            defaultPageSize = prefs.defaultPageSize,
            saveFolderUri = prefs.saveFolderUri.ifEmpty { null },
            saveFolderName = prefs.saveFolderName,
            defaultWatermarkOn = doc.isIdCard,
            exportEngine = viewModel.exportEngine,
            onDismiss = { exportDoc = null },
            onExportRun = { t, p, opts, progress -> viewModel.runExport(t, p, opts, progress) },
            onShowMessage = { msg ->
                scope.launch { snackbarHostState.showSnackbar(msg) }
            }
        )
    }
}

@Composable
private fun EmptyDocumentsState(
    isSearching: Boolean,
    hasFolderFilter: Boolean,
    hasTagFilter: Boolean,
    hasAnyDocuments: Boolean,
    onScan: () -> Unit,
    onIdCard: () -> Unit
) {
    val titleRes = when {
        isSearching -> R.string.no_search_results
        hasTagFilter -> R.string.empty_tag_title
        hasFolderFilter -> R.string.empty_folder_title
        else -> R.string.empty_title
    }
    val subtitleRes = when {
        isSearching -> null
        hasTagFilter -> R.string.empty_tag_subtitle
        hasFolderFilter -> R.string.empty_folder_subtitle
        else -> R.string.empty_subtitle
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Description,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(56.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(titleRes),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center
        )
        if (subtitleRes != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(subtitleRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        if (!isSearching && !hasAnyDocuments) {
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onScan) {
                    Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.scan_document))
                }
                OutlinedButton(onClick = onIdCard) {
                    Icon(Icons.Default.Badge, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.id_card_mode))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentListCard(
    doc: DocumentWithMeta,
    docTags: List<TagEntity>,
    ocrMatchedPageIndex: Int?,
    selected: Boolean,
    inSelectionMode: Boolean,
    canMerge: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onTags: () -> Unit,
    onMerge: () -> Unit,
    onExport: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                DocumentCoverThumb(
                    thumbPath = doc.coverThumbPath,
                    cacheKeySuffix = doc.coverUpdatedAt,
                    modifier = Modifier
                        .size(width = 58.dp, height = 76.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(3.dp)
                            .size(20.dp)
                            .background(MaterialTheme.colorScheme.surface, CircleShape)
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (doc.isPinned) PinBadge()
                    Text(
                        text = doc.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val pagesText = pluralStringResource(R.plurals.pages_count, doc.pageCount, doc.pageCount)
                val now = System.currentTimeMillis()
                val dateStr = if (RelativeTime.isJustNow(doc.updatedAt, now)) {
                    stringResource(R.string.updated_just_now)
                } else {
                    DateUtils.getRelativeTimeSpanString(
                        doc.updatedAt,
                        now,
                        DateUtils.MINUTE_IN_MILLIS
                    ).toString()
                }
                Text(
                    text = "$pagesText • $dateStr",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (ocrMatchedPageIndex != null || docTags.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (ocrMatchedPageIndex != null) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = stringResource(R.string.ocr_match_page, ocrMatchedPageIndex + 1),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        docTags.take(2).forEach { tag ->
                            MiniTagPill(tag)
                        }
                    }
                }
            }

            if (!inSelectionMode) {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.more_options))
                    }
                    DocumentOverflowMenu(
                        expanded = menuOpen,
                        canMerge = canMerge,
                        onDismiss = { menuOpen = false },
                        onExport = onExport,
                        onRename = onRename,
                        onMove = onMove,
                        onTags = onTags,
                        onMerge = onMerge,
                        isPinned = doc.isPinned,
                        onTogglePin = onTogglePin,
                        onDelete = onDelete
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentGridCard(
    doc: DocumentWithMeta,
    docTags: List<TagEntity>,
    ocrMatchedPageIndex: Int?,
    selected: Boolean,
    inSelectionMode: Boolean,
    canMerge: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onTags: () -> Unit,
    onMerge: () -> Unit,
    onExport: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    ) {
        Column {
            Box {
                DocumentCoverThumb(
                    thumbPath = doc.coverThumbPath,
                    cacheKeySuffix = doc.coverUpdatedAt,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.8f)
                )
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(24.dp)
                            .background(MaterialTheme.colorScheme.surface, CircleShape)
                    )
                }
                if (ocrMatchedPageIndex != null) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.ocr_match_page, ocrMatchedPageIndex + 1),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (doc.isPinned) PinBadge()
                        Text(
                            text = doc.title,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val pagesText = pluralStringResource(R.plurals.pages_count, doc.pageCount, doc.pageCount)
                    Text(
                        text = pagesText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (docTags.isNotEmpty()) {
                        Spacer(Modifier.height(3.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            docTags.take(2).forEach { MiniTagPill(it) }
                        }
                    }
                }
                if (!inSelectionMode) {
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.more_options))
                        }
                        DocumentOverflowMenu(
                            expanded = menuOpen,
                            canMerge = canMerge,
                            onDismiss = { menuOpen = false },
                            onExport = onExport,
                            onRename = onRename,
                            onMove = onMove,
                            onTags = onTags,
                            onMerge = onMerge,
                            isPinned = doc.isPinned,
                            onTogglePin = onTogglePin,
                            onDelete = onDelete
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniTagPill(tag: TagEntity) {
    val dotColor = Color(tag.colorArgb)
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(dotColor, CircleShape)
            )
            Text(
                text = tag.name,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TagFilterChip(
    tag: TagEntity,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val dotColor = Color(tag.colorArgb)
    val shape = RoundedCornerShape(8.dp)
    Surface(
        shape = shape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .height(30.dp)
            .clip(shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(dotColor, CircleShape)
            )
            Text(
                text = tag.name,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ManageTagsDialog(
    tags: List<TagEntity>,
    onCreateTag: (String, Int) -> Unit,
    onDeleteTag: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var selectedColor by remember { mutableIntStateOf(TAG_PALETTE.first()) }
    var confirmDelete by remember { mutableStateOf<TagEntity?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manage_tags)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(32) },
                        label = { Text(stringResource(R.string.tag_name_hint)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        enabled = name.isNotBlank(),
                        onClick = {
                            onCreateTag(name.trim(), selectedColor)
                            name = ""
                        }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.new_tag))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TAG_PALETTE.forEach { argb ->
                        val active = argb == selectedColor
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .then(
                                    if (active) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    else Modifier
                                )
                                .clickable { selectedColor = argb },
                            contentAlignment = Alignment.Center
                        ) {
                            if (active) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
                if (tags.isEmpty()) {
                    Text(
                        text = stringResource(R.string.no_tags_yet),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .height(160.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        tags.forEach { tag ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .background(Color(tag.colorArgb), CircleShape)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = tag.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { confirmDelete = tag }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = stringResource(R.string.delete),
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    )

    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(target.name) },
            text = { Text(stringResource(R.string.delete_tag_confirm, target.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteTag(target.id)
                        confirmDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssignTagsDialog(
    docTitle: String,
    tags: List<TagEntity>,
    attachedTagIds: Set<Long>,
    onToggle: (Long, Boolean) -> Unit,
    onCreateTag: (String, Int) -> Unit,
    onDismiss: () -> Unit
) {
    var quickName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = docTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (tags.isEmpty()) {
                    Text(
                        text = stringResource(R.string.no_tags_yet),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        tags.forEach { tag ->
                            val attached = tag.id in attachedTagIds
                            TagFilterChip(
                                tag = tag,
                                selected = attached,
                                onClick = { onToggle(tag.id, !attached) },
                                onLongClick = {}
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = quickName,
                        onValueChange = { quickName = it.take(32) },
                        label = { Text(stringResource(R.string.new_tag)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        enabled = quickName.isNotBlank(),
                        onClick = {
                            onCreateTag(quickName.trim(), TAG_PALETTE[tags.size % TAG_PALETTE.size])
                            quickName = ""
                        }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.create))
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
private fun PinBadge() {
    Icon(
        imageVector = Icons.Default.PushPin,
        contentDescription = stringResource(R.string.pinned),
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(end = 4.dp)
            .size(14.dp)
    )
}

@Composable
private fun DocumentCoverThumb(
    thumbPath: String?,
    cacheKeySuffix: Long,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (thumbPath != null) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(File(thumbPath))
                    .memoryCacheKey("${thumbPath}_$cacheKeySuffix")
                    .diskCacheKey("${thumbPath}_$cacheKeySuffix")
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Default.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DocumentOverflowMenu(
    expanded: Boolean,
    canMerge: Boolean,
    onDismiss: () -> Unit,
    onExport: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onTags: () -> Unit,
    onMerge: () -> Unit,
    isPinned: Boolean,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(if (isPinned) R.string.unpin else R.string.pin_to_top)) },
            leadingIcon = {
                Icon(if (isPinned) Icons.Outlined.PushPin else Icons.Default.PushPin, contentDescription = null)
            },
            onClick = {
                onDismiss()
                onTogglePin()
            }
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.export_share)) },
            leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
            onClick = {
                onDismiss()
                onExport()
            }
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.rename)) },
            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
            onClick = {
                onDismiss()
                onRename()
            }
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.tags)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, contentDescription = null) },
            onClick = {
                onDismiss()
                onTags()
            }
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.move_to_folder)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null) },
            onClick = {
                onDismiss()
                onMove()
            }
        )
        if (canMerge) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.merge_with)) },
                leadingIcon = { Icon(Icons.Default.Merge, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onMerge()
                }
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.move_to_trash), color = MaterialTheme.colorScheme.error) },
            leadingIcon = {
                Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            },
            onClick = {
                onDismiss()
                onDelete()
            }
        )
    }
}

@Composable
private fun MergeDocumentsDialog(
    anchorDoc: DocumentWithMeta,
    otherDocs: List<DocumentWithMeta>,
    onMerge: (List<Long>, String) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedIds by remember { mutableStateOf(listOf<Long>()) }
    var title by remember(anchorDoc.id) { mutableStateOf(anchorDoc.title) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.merge_documents_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.merge_select_hint, anchorDoc.title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(64) },
                    label = { Text(stringResource(R.string.merged_title_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier.height(180.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(otherDocs, key = { it.id }) { doc ->
                        val orderIdx = selectedIds.indexOf(doc.id)
                        val checked = orderIdx >= 0
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = checked,
                                    role = Role.Checkbox,
                                    onValueChange = {
                                        selectedIds = if (checked) selectedIds - doc.id else selectedIds + doc.id
                                    }
                                )
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = null
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = doc.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (checked) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = "${orderIdx + 2}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedIds.isNotEmpty() && title.isNotBlank(),
                onClick = { onMerge(selectedIds, title.trim()) }
            ) {
                Text(stringResource(R.string.merge_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
fun TextInputDialog(
    title: String,
    label: String,
    initialValue: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    /** When set, offers a name read from the document's first page. */
    onSuggest: (suspend () -> String?)? = null
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    var suggesting by remember { mutableStateOf(false) }
    var suggestFailed by remember { mutableStateOf(false) }
    val suggestScope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(64) },
                    label = { Text(label) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
                if (onSuggest != null) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        enabled = !suggesting,
                        onClick = {
                            suggesting = true
                            suggestFailed = false
                            suggestScope.launch {
                                val name = runCatching { onSuggest() }.getOrNull()
                                if (name.isNullOrBlank()) suggestFailed = true else text = name.take(64)
                                suggesting = false
                            }
                        }
                    ) {
                        if (suggesting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.AutoMirrored.Filled.TextSnippet, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(if (suggesting) R.string.reading_text else R.string.suggest_name_from_text))
                    }
                    if (suggestFailed) {
                        Text(
                            stringResource(R.string.suggest_name_none),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = text.isNotBlank(),
                onClick = { onConfirm(text.trim()) }
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun MoveFolderDialog(
    folders: List<FolderEntity>,
    currentFolderId: Long?,
    onSelect: (Long?) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.move_to_folder)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(
                    onClick = { onSelect(null) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.no_folder),
                        modifier = Modifier.weight(1f)
                    )
                    if (currentFolderId == null) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }
                folders.forEach { folder ->
                    TextButton(
                        onClick = { onSelect(folder.id) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = folder.name,
                            modifier = Modifier.weight(1f)
                        )
                        if (currentFolderId == folder.id) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )
}

/**
 * Folder filter chip with a fixed height and a leading icon, used for All, each folder and
 * New folder so they share one baseline (FilterChip's 48dp touch target used to push it down).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    outlinedAccent: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val content = when {
        selected -> colors.onSecondaryContainer
        outlinedAccent -> colors.primary
        else -> colors.onSurfaceVariant
    }
    Surface(
        shape = shape,
        color = if (selected) colors.secondaryContainer else colors.surface,
        border = BorderStroke(
            width = 1.dp,
            color = when {
                selected -> colors.primary
                outlinedAccent -> colors.primary.copy(alpha = 0.5f)
                else -> colors.outline
            }
        ),
        modifier = Modifier
            .height(36.dp)
            .clip(shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (selected) Icons.Default.Check else icon,
                contentDescription = null,
                tint = if (selected) colors.primary else content,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
