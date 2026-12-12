package com.frscan.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.TextSnippet
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import com.frscan.app.data.prefs.DocumentSort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.frscan.app.IncomingSharePayload
import com.frscan.app.MainActivity
import com.frscan.app.R
import com.frscan.app.data.db.DocumentWithMeta
import com.frscan.app.data.db.FolderEntity
import com.frscan.app.data.db.PageEntity
import com.frscan.app.data.prefs.ImportCleanMode
import com.frscan.app.data.prefs.ImportCleanMode.Companion.rememberedAutoClean
import com.frscan.app.data.prefs.ScannerMode
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.RelativeTime
import com.frscan.app.engine.ScannerLauncher
import com.frscan.app.ui.prepareExternalLaunch
import com.frscan.app.ui.components.ExportSheet
import com.frscan.app.ui.components.FallbackCaptureDialog
import com.frscan.app.ui.components.IdCardFlowSheet
import com.frscan.app.ui.components.ImportCleanChoiceSheet
import com.frscan.app.ui.components.PdfPasswordDialog
import com.frscan.app.ui.components.ProcessingOverlay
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
    onOpenDocument: (Long) -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val docs by viewModel.documents.collectAsState()
    val allDocs by viewModel.allDocuments.collectAsState()
    val folders by viewModel.folders.collectAsState()
    val activeFolderId by viewModel.activeFolderId.collectAsState()
    val query by viewModel.query.collectAsState()
    val prefs by viewModel.prefs.collectAsState()
    val isBusy by viewModel.busy.collectAsState()
    val importProgress by viewModel.importProgress.collectAsState()

    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var manageFolderTarget by remember { mutableStateOf<FolderEntity?>(null) }
    var renameFolderTarget by remember { mutableStateOf<FolderEntity?>(null) }
    var deleteFolderTarget by remember { mutableStateOf<FolderEntity?>(null) }
    var renameTarget by remember { mutableStateOf<DocumentWithMeta?>(null) }
    var moveTarget by remember { mutableStateOf<DocumentWithMeta?>(null) }
    var mergeTarget by remember { mutableStateOf<DocumentWithMeta?>(null) }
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

    fun timestampLabel(): String = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())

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
        cameraLauncher.launch(uri, context.prepareExternalLaunch())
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
        if (target == ScanTarget.DOCUMENT) {
            galleryMultiLauncher.launch(req)
        } else {
            gallerySingleLauncher.launch(req)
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
                mlKitLauncher.launch(IntentSenderRequest.Builder(sender).build(), context.prepareExternalLaunch())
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
                is HomeEvent.OpenDocument -> latestOpenDocument(event.docId)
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

    LaunchedEffect(pendingSharePayload, isLocked) {
        if (isLocked) return@LaunchedEffect
        val payload = pendingSharePayload ?: return@LaunchedEffect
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

    LaunchedEffect(pendingShortcutAction, isLocked) {
        if (isLocked) return@LaunchedEffect
        when (pendingShortcutAction) {
            MainActivity.ACTION_QUICK_SCAN -> {
                onConsumeShortcut()
                startScanner(ScanTarget.DOCUMENT)
            }
            MainActivity.ACTION_QUICK_ID_CARD -> {
                onConsumeShortcut()
                showIdCardSheet = true
            }
            else -> {
                val docId = MainActivity.parseOpenDocumentAction(pendingShortcutAction)
                if (docId != null) {
                    onConsumeShortcut()
                    onOpenDocument(docId)
                }
            }
        }
    }

    LaunchedEffect(prefs.isLoaded, prefs.autoLaunchScanner, isLocked) {
        if (prefs.isLoaded && !isLocked && prefs.autoLaunchScanner && !autoLaunchedOnce &&
            pendingShortcutAction == null && pendingSharePayload == null
        ) {
            autoLaunchedOnce = true
            startScanner(ScanTarget.DOCUMENT)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (searchExpanded) {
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
                                    pdfImportLauncher.launch(arrayOf("application/pdf"))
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
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Folder chips row: one shared chip shape so All, folders and New folder line up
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
                }

                if (docs.isEmpty()) {
                    EmptyDocumentsState(
                        isSearching = query.isNotBlank(),
                        onScan = { startScanner(ScanTarget.DOCUMENT) },
                        onIdCard = { showIdCardSheet = true }
                    )
                } else if (prefs.viewAsGrid) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(docs, key = { it.id }) { doc ->
                            DocumentGridCard(
                                doc = doc,
                                canMerge = allDocs.size > 1,
                                onClick = { onOpenDocument(doc.id) },
                                onRename = { renameTarget = doc },
                                onMove = { moveTarget = doc },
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
                            DocumentListCard(
                                doc = doc,
                                canMerge = allDocs.size > 1,
                                onClick = { onOpenDocument(doc.id) },
                                onRename = { renameTarget = doc },
                                onMove = { moveTarget = doc },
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
    }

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
            onCombine = {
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
                        backLockPortrait = idBackLockPortrait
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
                Button(onClick = {
                    viewModel.deleteFolder(folder.id)
                    deleteFolderTarget = null
                }) {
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
            otherDocs = allDocs.filter { it.id != anchor.id },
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
    onScan: () -> Unit,
    onIdCard: () -> Unit
) {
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
            text = stringResource(if (isSearching) R.string.no_search_results else R.string.empty_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center
        )
        if (!isSearching) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.empty_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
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

@Composable
private fun DocumentListCard(
    doc: DocumentWithMeta,
    canMerge: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onMerge: () -> Unit,
    onExport: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DocumentCoverThumb(
                thumbPath = doc.coverThumbPath,
                cacheKeySuffix = doc.coverUpdatedAt,
                modifier = Modifier
                    .size(width = 58.dp, height = 76.dp)
                    .clip(RoundedCornerShape(8.dp))
            )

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
            }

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
                    onMerge = onMerge,
                    isPinned = doc.isPinned,
                    onTogglePin = onTogglePin,
                    onDelete = onDelete
                )
            }
        }
    }
}

@Composable
private fun DocumentGridCard(
    doc: DocumentWithMeta,
    canMerge: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onMerge: () -> Unit,
    onExport: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column {
            DocumentCoverThumb(
                thumbPath = doc.coverThumbPath,
                cacheKeySuffix = doc.coverUpdatedAt,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.8f)
            )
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
                }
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
