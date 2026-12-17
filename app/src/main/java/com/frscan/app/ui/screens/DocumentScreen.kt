package com.frscan.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.TextSnippet
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.HideSource
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Rotate90DegreesCw
import androidx.compose.material.icons.filled.ScreenRotationAlt
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerticalSplit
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.frscan.app.LocalAppLocked
import com.frscan.app.OrientationNotice
import com.frscan.app.R
import com.frscan.app.data.db.PageEntity
import com.frscan.app.data.prefs.ImportCleanMode
import com.frscan.app.data.prefs.ImportCleanMode.Companion.rememberedAutoClean
import com.frscan.app.data.prefs.ScannerMode
import com.frscan.app.data.prefs.UserPrefsState
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.ExportFormat
import com.frscan.app.engine.MarkupTool
import com.frscan.app.engine.PageFilterType
import com.frscan.app.engine.ScannerLauncher
import com.frscan.app.ui.components.BookSplitDialog
import com.frscan.app.ui.components.EraseDialog
import com.frscan.app.ui.components.ExportSheet
import com.frscan.app.ui.components.FallbackCaptureDialog
import com.frscan.app.ui.components.FlattenDialog
import com.frscan.app.ui.components.ImportCleanChoiceSheet
import com.frscan.app.ui.components.ManualCropDialog
import com.frscan.app.ui.components.MarkupDialog
import com.frscan.app.ui.components.PageTextDialog
import com.frscan.app.ui.components.ProcessingOverlay
import com.frscan.app.ui.components.RedactDialog
import com.frscan.app.ui.prepareExternalLaunch
import com.frscan.app.ui.viewmodel.DocumentEvent
import com.frscan.app.ui.viewmodel.DocumentViewModel
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

private enum class DockGroup {
    ADD,
    ROTATE,
    FILTER,
    FIX,
    ANNOTATE,
    TEXT
}

private tailrec fun Context.findDocHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findDocHostActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentScreen(
    viewModel: DocumentViewModel,
    storage: ScanFileStorage,
    prefs: UserPrefsState,
    initialPage: Int = 0,
    orientationNotice: OrientationNotice?,
    onOrientationNoticeShown: (OrientationNotice) -> Unit,
    onOpenDocument: (Long) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findDocHostActivity() }
    val isAppLocked = LocalAppLocked.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val document by viewModel.document.collectAsStateWithLifecycle()
    val pages by viewModel.pages.collectAsStateWithLifecycle()
    val allTags by viewModel.allTags.collectAsStateWithLifecycle()
    val documentTags by viewModel.documentTags.collectAsStateWithLifecycle()
    val isProcessing by viewModel.processing.collectAsStateWithLifecycle()
    val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()

    val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
    val filmstripState = rememberLazyListState()
    var appliedInitialPage by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(pages.size, initialPage) {
        if (!appliedInitialPage && pages.isNotEmpty()) {
            appliedInitialPage = true
            if (initialPage in pages.indices && initialPage != pagerState.currentPage) {
                pagerState.scrollToPage(initialPage)
            }
        }
    }

    var showOverviewGrid by rememberSaveable { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedPageIds by remember { mutableStateOf(setOf<Long>()) }
    var showExtractDialog by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var batchFilterMenuOpen by remember { mutableStateOf(false) }
    var exportPagesOverride by remember { mutableStateOf<List<PageEntity>?>(null) }

    var activeDockGroupName by rememberSaveable { mutableStateOf<String?>(null) }
    val activeDockGroup: DockGroup? = remember(activeDockGroupName) {
        activeDockGroupName?.let { runCatching { DockGroup.valueOf(it) }.getOrNull() }
    }
    fun toggleDockGroup(group: DockGroup) {
        activeDockGroupName = if (activeDockGroup == group) null else group.name
    }

    var showRenameDialog by rememberSaveable { mutableStateOf(false) }
    var showTagsDialog by remember { mutableStateOf(false) }
    var showExportSheet by rememberSaveable { mutableStateOf(false) }
    var exportCurrentPageDefault by rememberSaveable { mutableStateOf(false) }
    var exportFormatDefaultName by rememberSaveable { mutableStateOf(ExportFormat.PDF.name) }
    val exportFormatDefault = remember(exportFormatDefaultName) {
        runCatching { ExportFormat.valueOf(exportFormatDefaultName) }.getOrDefault(ExportFormat.PDF)
    }

    // Persist active editor page IDs across configuration changes (rotation/dark mode)
    var deletePageId by rememberSaveable { mutableStateOf<Long?>(null) }
    var cropPageId by rememberSaveable { mutableStateOf<Long?>(null) }
    var markupPageId by rememberSaveable { mutableStateOf<Long?>(null) }
    var markupStartToolName by rememberSaveable { mutableStateOf(MarkupTool.PEN.name) }
    var redactPageId by rememberSaveable { mutableStateOf<Long?>(null) }
    var erasePageId by rememberSaveable { mutableStateOf<Long?>(null) }
    var textPageId by rememberSaveable { mutableStateOf<Long?>(null) }
    var flattenPageId by rememberSaveable { mutableStateOf<Long?>(null) }
    var splitPageId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showFallbackDialog by remember { mutableStateOf(false) }
    var pendingCameraUriStr by rememberSaveable { mutableStateOf<String?>(null) }
    // Photos waiting for the Auto-clean / As-is choice ("\n"-joined URIs, survives rotation)
    var pendingCleanUris by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCleanLockPortrait by rememberSaveable { mutableStateOf(false) }

    val pageById = remember(pages) { pages.associateBy { it.id } }

    BackHandler(enabled = selectionMode || showOverviewGrid || activeDockGroup != null) {
        when {
            selectionMode -> {
                selectionMode = false
                selectedPageIds = emptySet()
            }
            showOverviewGrid -> showOverviewGrid = false
            activeDockGroup != null -> activeDockGroupName = null
        }
    }

    fun safeLaunch(action: () -> Unit) {
        runCatching(action).onFailure {
            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.no_app_available)) }
        }
    }

    fun addPhotos(uris: List<Uri>, lockPortrait: Boolean) {
        if (uris.isEmpty()) return
        when (val remembered = prefs.importCleanMode.rememberedAutoClean()) {
            null -> {
                pendingCleanLockPortrait = lockPortrait
                pendingCleanUris = uris.joinToString("\n")
            }
            else -> viewModel.appendPages(
                uris = uris,
                autoEnhance = remembered,
                applyExif = true,
                lockPortrait = lockPortrait
            )
        }
    }
    var isCurrentPageZoomed by remember { mutableStateOf(false) }
    var pendingScrollToEnd by remember { mutableStateOf(false) }

    val currentPage: PageEntity? = pages.getOrNull(pagerState.currentPage)

    LaunchedEffect(pagerState.currentPage, showOverviewGrid) {
        isCurrentPageZoomed = false
    }

    val latestOpenDocument by rememberUpdatedState(onOpenDocument)
    val latestOnBack by rememberUpdatedState(onBack)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is DocumentEvent.Message -> launch {
                    snackbarHostState.showSnackbar(event.message.resolve(context))
                }
                is DocumentEvent.OpenDocument -> latestOpenDocument(event.docId)
                is DocumentEvent.ScrollToPage -> launch { pagerState.scrollToPage(event.index) }
                DocumentEvent.ScrollToEnd -> pendingScrollToEnd = true
                DocumentEvent.DocumentDeleted -> latestOnBack()
            }
        }
    }

    // Upside-down auto-fix notice: keyed on the notice id so a rotation re-shows it instead of losing the undo
    LaunchedEffect(orientationNotice?.id) {
        val notice = orientationNotice ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = context.resources.getQuantityString(
                R.plurals.orientation_fixed_count,
                notice.pageIds.size,
                notice.pageIds.size
            ),
            actionLabel = context.getString(R.string.undo),
            withDismissAction = true,
            duration = SnackbarDuration.Long
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoOrientationFix(notice.pageIds)
        }
        onOrientationNoticeShown(notice)
    }

    LaunchedEffect(pages.size, pendingScrollToEnd) {
        if (pendingScrollToEnd && pages.isNotEmpty()) {
            pendingScrollToEnd = false
            pagerState.scrollToPage(pages.lastIndex)
        }
    }

    LaunchedEffect(pagerState.currentPage, pages.size) {
        if (pages.size > 1 && pagerState.currentPage in pages.indices) {
            filmstripState.animateScrollToItem(pagerState.currentPage)
        }
    }

    LaunchedEffect(pages) {
        val validIds = pages.map { it.id }.toSet()
        selectedPageIds = selectedPageIds.intersect(validIds)
        if (pages.size <= 1) {
            selectionMode = false
            showOverviewGrid = false
        }
    }

    val mlKitAddLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val uris = scanResult?.pages?.map { it.imageUri }.orEmpty()
            if (uris.isNotEmpty()) {
                viewModel.appendPages(uris, autoEnhance = false, applyExif = false)
            }
        }
    }

    val galleryAddLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(20)
    ) { uris ->
        addPhotos(uris, lockPortrait = false)
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uriStr = pendingCameraUriStr
        pendingCameraUriStr = null
        val uri = uriStr?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (success && uri != null) {
            addPhotos(listOf(uri), lockPortrait = true)
        }
    }

    fun launchSystemCamera() {
        val tempFile = storage.createCameraTempFile()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", tempFile)
        pendingCameraUriStr = uri.toString()
        safeLaunch { cameraLauncher.launch(uri, context.prepareExternalLaunch()) }
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchSystemCamera()
        else scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.camera_permission_denied)) }
    }

    fun startAddPageScanner() {
        if (prefs.scannerMode == ScannerMode.DIRECT_CAMERA) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            if (granted) launchSystemCamera()
            else cameraPermLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        val hostActivity = activity ?: run {
            showFallbackDialog = true
            return
        }
        ScannerLauncher.launchMlKitScanner(
            activity = hostActivity,
            pageLimit = 20,
            galleryImportAllowed = true,
            onIntentReady = { sender ->
                safeLaunch {
                    mlKitAddLauncher.launch(IntentSenderRequest.Builder(sender).build(), context.prepareExternalLaunch())
                }
            },
            onUnavailable = { showFallbackDialog = true }
        )
    }

    fun startAddPageGallery() {
        safeLaunch {
            galleryAddLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }

    // Landscape phones: hide filmstrip & move/delete row so the page keeps vertical room
    val compactHeight = LocalConfiguration.current.screenHeightDp < 480

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (showOverviewGrid && selectionMode) {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(onClick = {
                                selectionMode = false
                                selectedPageIds = emptySet()
                            }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.done_selecting))
                            }
                        },
                        title = {
                            Text(pluralStringResource(R.plurals.selected_count, selectedPageIds.size, selectedPageIds.size))
                        },
                        actions = {
                            IconButton(onClick = {
                                selectedPageIds = if (selectedPageIds.size == pages.size) {
                                    emptySet()
                                } else {
                                    pages.map { it.id }.toSet()
                                }
                            }) {
                                Icon(Icons.Default.SelectAll, contentDescription = stringResource(R.string.select_all))
                            }
                            if (selectedPageIds.isNotEmpty()) {
                                IconButton(
                                    enabled = !isProcessing,
                                    onClick = { viewModel.rotatePages(selectedPageIds, 90) }
                                ) {
                                    Icon(Icons.Default.Rotate90DegreesCw, contentDescription = stringResource(R.string.batch_rotate))
                                }
                                Box {
                                    IconButton(
                                        enabled = !isProcessing,
                                        onClick = { batchFilterMenuOpen = true }
                                    ) {
                                        Icon(Icons.Default.AutoFixHigh, contentDescription = stringResource(R.string.batch_filter))
                                    }
                                    DropdownMenu(
                                        expanded = batchFilterMenuOpen,
                                        onDismissRequest = { batchFilterMenuOpen = false }
                                    ) {
                                        listOf(
                                            PageFilterType.ORIGINAL to R.string.filter_original,
                                            PageFilterType.ENHANCED to R.string.filter_enhanced,
                                            PageFilterType.BW_CRISP to R.string.filter_bw_crisp,
                                            PageFilterType.GRAYSCALE to R.string.filter_grayscale,
                                            PageFilterType.WHITEBOARD to R.string.filter_whiteboard
                                        ).forEach { (filter, labelRes) ->
                                            DropdownMenuItem(
                                                text = { Text(stringResource(labelRes)) },
                                                onClick = {
                                                    batchFilterMenuOpen = false
                                                    viewModel.applyFilterToPages(selectedPageIds, filter)
                                                }
                                            )
                                        }
                                    }
                                }
                                IconButton(
                                    enabled = !isProcessing,
                                    onClick = { showBatchDeleteConfirm = true }
                                ) {
                                    Icon(
                                        Icons.Default.DeleteOutline,
                                        contentDescription = stringResource(R.string.delete),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    )
                } else {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.back)
                                )
                            }
                        },
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = document?.title ?: "",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                IconButton(onClick = { showRenameDialog = true }) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = stringResource(R.string.rename),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        actions = {
                            if (showOverviewGrid && pages.size > 1) {
                                IconButton(onClick = {
                                    selectionMode = true
                                    selectedPageIds = emptySet()
                                }) {
                                    Icon(Icons.Default.CheckBox, contentDescription = stringResource(R.string.select_pages))
                                }
                            }
                            if (pages.size > 1) {
                                IconButton(onClick = {
                                    showOverviewGrid = !showOverviewGrid
                                    if (!showOverviewGrid) {
                                        selectionMode = false
                                        selectedPageIds = emptySet()
                                    }
                                }) {
                                    Icon(
                                        imageVector = if (showOverviewGrid) Icons.AutoMirrored.Filled.MenuBook
                                        else Icons.Default.GridView,
                                        contentDescription = stringResource(
                                            if (showOverviewGrid) R.string.single_page_view else R.string.view_all_pages
                                        )
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    exportPagesOverride = null
                                    exportCurrentPageDefault = false
                                    exportFormatDefaultName = ExportFormat.PDF.name
                                    showExportSheet = true
                                },
                                enabled = pages.isNotEmpty(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.padding(end = 8.dp)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.share_action))
                            }
                        }
                    )
                }
            },
            bottomBar = {
                if (showOverviewGrid && selectionMode) {
                    Surface(
                        tonalElevation = 2.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                enabled = selectedPageIds.isNotEmpty() && !isProcessing,
                                onClick = { showExtractDialog = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.extract_new_doc), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Button(
                                enabled = selectedPageIds.isNotEmpty() && !isProcessing,
                                onClick = {
                                    val chosen = pages.filter { it.id in selectedPageIds }
                                    if (chosen.isNotEmpty()) {
                                        exportPagesOverride = chosen
                                        exportCurrentPageDefault = false
                                        exportFormatDefaultName = ExportFormat.PDF.name
                                        showExportSheet = true
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.export_selected, selectedPageIds.size), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                } else if (currentPage != null && !showOverviewGrid) {
                    Surface(
                        tonalElevation = 2.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                        ) {
                            // Filmstrip for multi-page documents
                            if (pages.size > 1 && !compactHeight) {
                                LazyRow(
                                    state = filmstripState,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    itemsIndexed(pages, key = { _, p -> p.id }) { idx, page ->
                                        val isSelected = idx == pagerState.currentPage
                                        Box(
                                            modifier = Modifier
                                                .size(width = 48.dp, height = 64.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .border(
                                                    width = if (isSelected) 2.5.dp else 1.dp,
                                                    color = if (isSelected) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.outline,
                                                    shape = RoundedCornerShape(8.dp)
                                                )
                                                .clickable {
                                                    scope.launch { pagerState.scrollToPage(idx) }
                                                }
                                        ) {
                                            AsyncImage(
                                                model = ImageRequest.Builder(context)
                                                    .data(File(page.thumbPath))
                                                    .memoryCacheKey("${page.thumbPath}_${page.updatedAt}")
                                                    .diskCacheKey("${page.thumbPath}_${page.updatedAt}")
                                                    .build(),
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(2.dp)
                                                    .background(
                                                        color = if (isSelected) MaterialTheme.colorScheme.primary
                                                        else Color.Black.copy(alpha = 0.65f),
                                                        shape = RoundedCornerShape(4.dp)
                                                    )
                                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                            ) {
                                                Text(
                                                    text = "${idx + 1}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else Color.White
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Contextual sub-strip for the currently selected dock group
                            AnimatedVisibility(visible = activeDockGroup != null) {
                                val subStripState = rememberLazyListState()
                                when (activeDockGroup) {
                                    DockGroup.ADD -> {
                                        LazyRow(
                                            state = subStripState,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .scrollFadeEdges(subStripState),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            item {
                                                SubActionChip(
                                                    icon = Icons.Default.CameraAlt,
                                                    label = stringResource(R.string.add_from_camera),
                                                    enabled = !isProcessing,
                                                    onClick = {
                                                        activeDockGroupName = null
                                                        startAddPageScanner()
                                                    }
                                                )
                                            }
                                            item {
                                                SubActionChip(
                                                    icon = Icons.Default.PhotoLibrary,
                                                    label = stringResource(R.string.add_from_gallery),
                                                    enabled = !isProcessing,
                                                    onClick = {
                                                        activeDockGroupName = null
                                                        startAddPageGallery()
                                                    }
                                                )
                                            }
                                            if (pages.size > 1) {
                                                item {
                                                    SubActionChip(
                                                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                                                        label = stringResource(R.string.move_left),
                                                        enabled = pagerState.currentPage > 0 && !isProcessing,
                                                        onClick = {
                                                            val from = pagerState.currentPage
                                                            viewModel.swapPages(from, from - 1)
                                                        }
                                                    )
                                                }
                                                item {
                                                    SubActionChip(
                                                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                                                        label = stringResource(R.string.move_right),
                                                        enabled = pagerState.currentPage < pages.lastIndex && !isProcessing,
                                                        onClick = {
                                                            val from = pagerState.currentPage
                                                            viewModel.swapPages(from, from + 1)
                                                        }
                                                    )
                                                }
                                            }
                                            item {
                                                SubActionChip(
                                                    icon = Icons.Default.DeleteOutline,
                                                    label = stringResource(if (pages.size > 1) R.string.delete_page else R.string.delete),
                                                    enabled = !isProcessing,
                                                    destructive = true,
                                                    onClick = {
                                                        activeDockGroupName = null
                                                        deletePageId = currentPage.id
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    DockGroup.ROTATE -> {
                                        LazyRow(
                                            state = subStripState,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .scrollFadeEdges(subStripState),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            item {
                                                SubActionChip(
                                                    icon = Icons.AutoMirrored.Filled.RotateRight,
                                                    label = stringResource(R.string.rotate_cw),
                                                    enabled = !isProcessing,
                                                    onClick = { viewModel.rotatePage(currentPage.id, 90) }
                                                )
                                            }
                                            item {
                                                SubActionChip(
                                                    icon = Icons.AutoMirrored.Filled.RotateLeft,
                                                    label = stringResource(R.string.rotate_ccw),
                                                    enabled = !isProcessing,
                                                    onClick = { viewModel.rotatePage(currentPage.id, -90) }
                                                )
                                            }
                                            item {
                                                SubActionChip(
                                                    icon = Icons.Default.Sync,
                                                    label = stringResource(R.string.flip_180),
                                                    enabled = !isProcessing,
                                                    onClick = { viewModel.rotatePage(currentPage.id, 180) }
                                                )
                                            }
                                            if (currentPage.rotationDegrees != 0) {
                                                item {
                                                    SubActionChip(
                                                        icon = Icons.Default.ScreenRotationAlt,
                                                        label = stringResource(R.string.as_captured),
                                                        enabled = !isProcessing,
                                                        onClick = { viewModel.resetPageRotation(currentPage.id) }
                                                    )
                                                }
                                            }
                                            if (pages.size > 1) {
                                                item {
                                                    SubActionChip(
                                                        icon = Icons.Default.SwapVert,
                                                        label = stringResource(R.string.rotate_all_180),
                                                        enabled = !isProcessing,
                                                        onClick = { viewModel.rotateAllPages180() }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    DockGroup.FILTER -> {
                                        val activeFilter = PageFilterType.fromString(currentPage.filterType)
                                        val filterOptions = listOf(
                                            PageFilterType.ORIGINAL to R.string.filter_original,
                                            PageFilterType.ENHANCED to R.string.filter_enhanced,
                                            PageFilterType.BW_CRISP to R.string.filter_bw_crisp,
                                            PageFilterType.GRAYSCALE to R.string.filter_grayscale,
                                            PageFilterType.WHITEBOARD to R.string.filter_whiteboard
                                        )
                                        LazyRow(
                                            state = subStripState,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .scrollFadeEdges(subStripState),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            items(filterOptions) { (filter, labelRes) ->
                                                FilterChip(
                                                    selected = activeFilter == filter,
                                                    enabled = !isProcessing,
                                                    onClick = { viewModel.applyFilter(currentPage.id, filter) },
                                                    label = { Text(stringResource(labelRes)) }
                                                )
                                            }
                                            if (pages.size > 1) {
                                                item {
                                                    SuggestionChip(
                                                        enabled = !isProcessing,
                                                        onClick = { viewModel.applyFilterToAllPages(activeFilter) },
                                                        label = { Text(stringResource(R.string.apply_filter_all)) }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    DockGroup.FIX -> {
                                        LazyRow(
                                            state = subStripState,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .scrollFadeEdges(subStripState),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            item {
                                                SubActionChip(
                                                    icon = Icons.Default.Crop,
                                                    label = stringResource(R.string.manual_crop),
                                                    enabled = !isProcessing,
                                                    onClick = {
                                                        activeDockGroupName = null
                                                        cropPageId = currentPage.id
                                                    }
                                                )
                                            }
                                            item {
                                                SubActionChip(
                                                    icon = Icons.Default.AutoStories,
                                                    label = stringResource(R.string.flatten),
                                                    enabled = !isProcessing,
                                                    onClick = {
                                                        activeDockGroupName = null
                                                        flattenPageId = currentPage.id
                                                    }
                                                )
                                            }
                                            item {
                                                SubActionChip(
                                                    icon = Icons.Default.CleaningServices,
                                                    label = stringResource(R.string.erase),
                                                    enabled = !isProcessing,
                                                    onClick = {
                                                        activeDockGroupName = null
                                                        erasePageId = currentPage.id
                                                    }
                                                )
                                            }
                                            item {
                                                SubActionChip(
                                                    icon = Icons.Default.VerticalSplit,
                                                    label = stringResource(R.string.book_split),
                                                    enabled = !isProcessing,
                                                    onClick = {
                                                        activeDockGroupName = null
                                                        splitPageId = currentPage.id
                                                    }
                                                )
                                            }
                                            if (currentPage.sourcePath != null) {
                                                item {
                                                    SubActionChip(
                                                        icon = Icons.Default.Restore,
                                                        label = stringResource(R.string.undo_auto_clean),
                                                        enabled = !isProcessing,
                                                        onClick = {
                                                            activeDockGroupName = null
                                                            viewModel.restoreAutoClean(currentPage.id)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    DockGroup.ANNOTATE -> {
                                        LazyRow(
                                            state = subStripState,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .scrollFadeEdges(subStripState),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            item {
                                                SubActionChip(
                                                    icon = Icons.Default.Draw,
                                                    label = stringResource(R.string.sign),
                                                    enabled = !isProcessing,
                                                    onClick = {
                                                        activeDockGroupName = null
                                                        markupStartToolName = MarkupTool.SIGNATURE.name
                                                        markupPageId = currentPage.id
                                                    }
                                                )
                                            }
                                            item {
                                                SubActionChip(
                                                    icon = Icons.Default.Gesture,
                                                    label = stringResource(R.string.markup),
                                                    enabled = !isProcessing,
                                                    onClick = {
                                                        activeDockGroupName = null
                                                        markupStartToolName = MarkupTool.PEN.name
                                                        markupPageId = currentPage.id
                                                    }
                                                )
                                            }
                                            item {
                                                SubActionChip(
                                                    icon = Icons.Default.HideSource,
                                                    label = stringResource(R.string.redact),
                                                    enabled = !isProcessing,
                                                    onClick = {
                                                        activeDockGroupName = null
                                                        redactPageId = currentPage.id
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    DockGroup.TEXT -> {
                                        LazyRow(
                                            state = subStripState,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .scrollFadeEdges(subStripState),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            item {
                                                SubActionChip(
                                                    icon = Icons.AutoMirrored.Filled.TextSnippet,
                                                    label = stringResource(R.string.copy_text_tool),
                                                    enabled = !isProcessing,
                                                    onClick = {
                                                        activeDockGroupName = null
                                                        textPageId = currentPage.id
                                                    }
                                                )
                                            }
                                            item {
                                                SubActionChip(
                                                    icon = Icons.AutoMirrored.Filled.Label,
                                                    label = stringResource(R.string.tags),
                                                    enabled = !isProcessing,
                                                    onClick = {
                                                        activeDockGroupName = null
                                                        showTagsDialog = true
                                                    }
                                                )
                                            }
                                            if (pages.size > 1) {
                                                item {
                                                    SubActionChip(
                                                        icon = Icons.Default.Image,
                                                        label = stringResource(R.string.export_current_page),
                                                        enabled = !isProcessing,
                                                        onClick = {
                                                            activeDockGroupName = null
                                                            exportPagesOverride = null
                                                            exportCurrentPageDefault = true
                                                            exportFormatDefaultName = ExportFormat.JPG.name
                                                            showExportSheet = true
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    null -> Unit
                                }
                            }

                            // Clean 6-group primary edit dock
                            val dockState = rememberLazyListState()
                            LazyRow(
                                state = dockState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .scrollFadeEdges(dockState),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
                            ) {
                                item {
                                    EditorDockButton(
                                        icon = Icons.Default.AddPhotoAlternate,
                                        label = stringResource(R.string.add_page),
                                        selected = activeDockGroup == DockGroup.ADD,
                                        enabled = !isProcessing,
                                        onClick = { toggleDockGroup(DockGroup.ADD) }
                                    )
                                }
                                item {
                                    EditorDockButton(
                                        icon = Icons.Default.Rotate90DegreesCw,
                                        label = stringResource(R.string.rotate),
                                        selected = activeDockGroup == DockGroup.ROTATE,
                                        enabled = !isProcessing,
                                        onClick = { toggleDockGroup(DockGroup.ROTATE) }
                                    )
                                }
                                item {
                                    EditorDockButton(
                                        icon = Icons.Default.AutoFixHigh,
                                        label = stringResource(R.string.filters),
                                        selected = activeDockGroup == DockGroup.FILTER,
                                        enabled = !isProcessing,
                                        onClick = { toggleDockGroup(DockGroup.FILTER) }
                                    )
                                }
                                item {
                                    EditorDockButton(
                                        icon = Icons.Default.Tune,
                                        label = stringResource(R.string.dock_fix),
                                        selected = activeDockGroup == DockGroup.FIX,
                                        enabled = !isProcessing,
                                        onClick = { toggleDockGroup(DockGroup.FIX) }
                                    )
                                }
                                item {
                                    EditorDockButton(
                                        icon = Icons.Default.Draw,
                                        label = stringResource(R.string.dock_annotate),
                                        selected = activeDockGroup == DockGroup.ANNOTATE,
                                        enabled = !isProcessing,
                                        onClick = { toggleDockGroup(DockGroup.ANNOTATE) }
                                    )
                                }
                                item {
                                    EditorDockButton(
                                        icon = Icons.AutoMirrored.Filled.TextSnippet,
                                        label = stringResource(R.string.dock_text),
                                        selected = activeDockGroup == DockGroup.TEXT,
                                        enabled = !isProcessing,
                                        onClick = { toggleDockGroup(DockGroup.TEXT) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(MaterialTheme.colorScheme.background)
            ) {
                if (pages.isNotEmpty()) {
                    if (showOverviewGrid) {
                        ReorderablePageOverviewGrid(
                            pages = pages,
                            currentPageIndex = pagerState.currentPage,
                            selectionMode = selectionMode,
                            selectedPageIds = selectedPageIds,
                            onToggleSelect = { id ->
                                selectedPageIds = if (id in selectedPageIds) selectedPageIds - id else selectedPageIds + id
                            },
                            onOpenPage = { idx ->
                                showOverviewGrid = false
                                scope.launch { pagerState.scrollToPage(idx) }
                            },
                            onDeletePage = { page -> deletePageId = page.id },
                            onReorderCommitted = { orderedIds -> viewModel.reorderPages(orderedIds) }
                        )
                    } else {
                        HorizontalPager(
                            state = pagerState,
                            key = { idx -> pages.getOrNull(idx)?.id ?: -(idx.toLong() + 1L) },
                            userScrollEnabled = !isCurrentPageZoomed,
                            modifier = Modifier.fillMaxSize()
                        ) { pageIndex ->
                            val page = pages.getOrNull(pageIndex) ?: return@HorizontalPager
                            ZoomablePageImage(
                                page = page,
                                isCurrentPage = pageIndex == pagerState.currentPage,
                                onZoomChanged = { zoomed ->
                                    if (pageIndex == pagerState.currentPage) {
                                        isCurrentPageZoomed = zoomed
                                    }
                                }
                            )
                        }

                        // Floating page indicator pill (compact, never crowds the TopAppBar)
                        if (pages.size > 1) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(12.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.page_indicator,
                                        pagerState.currentPage + 1,
                                        pages.size
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Full-screen overlay outside Scaffold so top & bottom bars are completely blocked while working
        val progress = importProgress
        if (progress != null) {
            ProcessingOverlay(progress = progress, onCancel = { viewModel.cancelImport() })
        } else if (isProcessing) {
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
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.size(10.dp))
                    Text(stringResource(R.string.processing), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }

    if (isAppLocked) return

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
                viewModel.appendPages(
                    uris = uris,
                    autoEnhance = autoClean,
                    applyExif = true,
                    lockPortrait = pendingCleanLockPortrait
                )
            },
            onDismiss = { pendingCleanUris = null }
        )
    }

    if (showRenameDialog && document != null) {
        TextInputDialog(
            title = stringResource(R.string.rename_document),
            label = stringResource(R.string.document_title),
            initialValue = document!!.title,
            confirmLabel = stringResource(R.string.save),
            onConfirm = {
                viewModel.renameDocument(it)
                showRenameDialog = false
            },
            onDismiss = { showRenameDialog = false },
            onSuggest = { viewModel.suggestTitle() }
        )
    }

    if (showTagsDialog && document != null) {
        DocumentTagsDialog(
            docTitle = document!!.title,
            allTags = allTags,
            attachedTagIds = documentTags.map { it.id }.toSet(),
            onToggle = { id, attach -> viewModel.toggleTag(id, attach) },
            onCreate = { name, color -> viewModel.createAndAttachTag(name, color) },
            onDismiss = { showTagsDialog = false }
        )
    }

    if (showExtractDialog && document != null) {
        val defaultTitle = "${document!!.title} (${stringResource(R.string.extracted_suffix)})"
        TextInputDialog(
            title = stringResource(R.string.extract_new_doc),
            label = stringResource(R.string.extract_doc_title),
            initialValue = defaultTitle,
            confirmLabel = stringResource(R.string.create),
            onConfirm = { newTitle ->
                val chosenIds = selectedPageIds
                showExtractDialog = false
                selectionMode = false
                selectedPageIds = emptySet()
                viewModel.extractPagesToNewDocument(chosenIds, newTitle)
            },
            onDismiss = { showExtractDialog = false }
        )
    }

    if (showBatchDeleteConfirm && selectedPageIds.isNotEmpty()) {
        val count = selectedPageIds.size
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text(pluralStringResource(R.plurals.batch_delete_pages_title, count, count)) },
            text = { Text(stringResource(R.string.batch_delete_pages_msg)) },
            confirmButton = {
                Button(
                    onClick = {
                        val ids = selectedPageIds
                        showBatchDeleteConfirm = false
                        selectionMode = false
                        selectedPageIds = emptySet()
                        viewModel.deletePages(ids)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    cropPageId?.let { pageById[it] }?.let { target ->
        ManualCropDialog(
            imagePath = target.originalPath,
            rotationDegrees = target.rotationDegrees,
            // Auto-cleaned and PDF pages are already the sheet; raw photos start on the detected one
            findSheet = target.sourcePath == null && target.pdfSourcePath == null,
            onDismiss = { cropPageId = null },
            onApplyCrop = { quad ->
                cropPageId = null
                viewModel.applyManualCrop(target.id, quad)
            }
        )
    }

    markupPageId?.let { pageById[it] }?.let { target ->
        val startTool = runCatching { MarkupTool.valueOf(markupStartToolName) }.getOrDefault(MarkupTool.PEN)
        MarkupDialog(
            // Match ScanFileStorage.applyMarkupToPage: preview & bake on the filtered processed image
            imagePath = target.processedPath,
            rotationDegrees = 0,
            storage = storage,
            initialTool = startTool,
            onDismiss = { markupPageId = null },
            onApply = { markups ->
                markupPageId = null
                viewModel.applyMarkup(target.id, markups)
            }
        )
    }

    redactPageId?.let { pageById[it] }?.let { target ->
        RedactDialog(
            imagePath = target.originalPath,
            rotationDegrees = target.rotationDegrees,
            onDismiss = { redactPageId = null },
            onApplyRedactions = { regions ->
                redactPageId = null
                viewModel.applyRedactions(target.id, regions)
            }
        )
    }

    erasePageId?.let { pageById[it] }?.let { target ->
        EraseDialog(
            imagePath = target.originalPath,
            rotationDegrees = target.rotationDegrees,
            onDismiss = { erasePageId = null },
            onApply = { strokes ->
                erasePageId = null
                viewModel.erasePage(target.id, strokes)
            }
        )
    }

    flattenPageId?.let { pageById[it] }?.let { target ->
        FlattenDialog(
            imagePath = target.processedPath,
            rotationDegrees = 0,
            onDismiss = { flattenPageId = null },
            onApply = { field, width ->
                flattenPageId = null
                viewModel.flattenPage(target.id, field, width)
            }
        )
    }

    textPageId?.let { pageById[it] }?.let { target ->
        val copiedMsg = stringResource(R.string.text_copied)
        val tableCopiedMsg = stringResource(R.string.table_copied)
        PageTextDialog(
            key = "${target.id}_${target.updatedAt}",
            sensitive = prefs.biometricLockEnabled,
            read = { viewModel.readPageText(target) },
            onDismiss = { textPageId = null },
            onCopied = { isTable ->
                textPageId = null
                scope.launch { snackbarHostState.showSnackbar(if (isTable) tableCopiedMsg else copiedMsg) }
            }
        )
    }

    splitPageId?.let { pageById[it] }?.let { target ->
        BookSplitDialog(
            imagePath = target.originalPath,
            rotationDegrees = target.rotationDegrees,
            onDismiss = { splitPageId = null },
            rightFirst = prefs.bookSplitRightFirst,
            onApplySplit = { ratio, rtl ->
                splitPageId = null
                viewModel.splitPage(target.id, ratio, rtl)
            }
        )
    }

    deletePageId?.let { pageById[it] }?.let { targetPage ->
        AlertDialog(
            onDismissRequest = { deletePageId = null },
            title = { Text(stringResource(R.string.delete_page_title)) },
            text = { Text(stringResource(R.string.delete_page_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        val deletingId = targetPage.id
                        deletePageId = null
                        viewModel.deletePage(deletingId)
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
                TextButton(onClick = { deletePageId = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (showExportSheet && document != null) {
        val pagesToExport = exportPagesOverride ?: pages
        val allowCurrentPageToggle = exportPagesOverride == null && !showOverviewGrid && currentPage != null
        ExportSheet(
            title = document!!.title,
            pages = pagesToExport,
            defaultPageSize = prefs.defaultPageSize,
            saveFolderUri = prefs.saveFolderUri.ifEmpty { null },
            saveFolderName = prefs.saveFolderName,
            defaultWatermarkOn = document!!.isIdCard,
            exportEngine = viewModel.exportEngine,
            onDismiss = {
                showExportSheet = false
                exportPagesOverride = null
                exportCurrentPageDefault = false
                exportFormatDefaultName = ExportFormat.PDF.name
            },
            onExportRun = { t, p, opts, progress -> viewModel.runExport(t, p, opts, progress) },
            onShowMessage = { msg ->
                scope.launch { snackbarHostState.showSnackbar(msg) }
            },
            currentPage = if (allowCurrentPageToggle) currentPage else null,
            currentPageNumber = if (allowCurrentPageToggle) pagerState.currentPage + 1 else null,
            initialCurrentPageOnly = allowCurrentPageToggle && exportCurrentPageDefault,
            initialFormat = exportFormatDefault
        )
    }

    if (showFallbackDialog) {
        FallbackCaptureDialog(
            onPickCamera = {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                if (granted) launchSystemCamera()
                else cameraPermLauncher.launch(Manifest.permission.CAMERA)
            },
            onPickGallery = { startAddPageGallery() },
            onDismiss = { showFallbackDialog = false }
        )
    }
}

@Composable
private fun ReorderablePageOverviewGrid(
    pages: List<PageEntity>,
    currentPageIndex: Int,
    selectionMode: Boolean,
    selectedPageIds: Set<Long>,
    onToggleSelect: (Long) -> Unit,
    onOpenPage: (Int) -> Unit,
    onDeletePage: (PageEntity) -> Unit,
    onReorderCommitted: (List<Long>) -> Unit
) {
    val context = LocalContext.current
    val gridState = rememberLazyGridState()
    var localPages by remember(pages) { mutableStateOf(pages) }
    var draggingIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var orderChanged by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        if (!selectionMode && localPages.size > 1) {
            Text(
                text = stringResource(R.string.drag_to_reorder_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(minSize = 148.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(selectionMode, pages) {
                    if (selectionMode) return@pointerInput
                    detectDragGesturesAfterLongPress(
                        onDragStart = { startOffset ->
                            val hit = gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                startOffset.x >= item.offset.x &&
                                    startOffset.x <= item.offset.x + item.size.width &&
                                    startOffset.y >= item.offset.y &&
                                    startOffset.y <= item.offset.y + item.size.height
                            }
                            if (hit != null && hit.index in localPages.indices) {
                                draggingIndex = hit.index
                                dragOffset = Offset.Zero
                                orderChanged = false
                            }
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            if (draggingIndex !in localPages.indices) return@detectDragGesturesAfterLongPress
                            dragOffset += amount
                            val currentItem = gridState.layoutInfo.visibleItemsInfo
                                .firstOrNull { it.index == draggingIndex } ?: return@detectDragGesturesAfterLongPress
                            val centerX = currentItem.offset.x + currentItem.size.width / 2f + dragOffset.x
                            val centerY = currentItem.offset.y + currentItem.size.height / 2f + dragOffset.y
                            val target = gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                item.index != draggingIndex &&
                                    centerX >= item.offset.x &&
                                    centerX <= item.offset.x + item.size.width &&
                                    centerY >= item.offset.y &&
                                    centerY <= item.offset.y + item.size.height
                            }
                            if (target != null && target.index in localPages.indices) {
                                val mutable = localPages.toMutableList()
                                val moved = mutable.removeAt(draggingIndex)
                                mutable.add(target.index, moved)
                                localPages = mutable
                                dragOffset += Offset(
                                    x = (currentItem.offset.x - target.offset.x).toFloat(),
                                    y = (currentItem.offset.y - target.offset.y).toFloat()
                                )
                                draggingIndex = target.index
                                orderChanged = true
                            }
                        },
                        onDragEnd = {
                            val shouldCommit = orderChanged
                            val finalIds = localPages.map { it.id }
                            draggingIndex = -1
                            dragOffset = Offset.Zero
                            orderChanged = false
                            if (shouldCommit) onReorderCommitted(finalIds)
                        },
                        onDragCancel = {
                            draggingIndex = -1
                            dragOffset = Offset.Zero
                            orderChanged = false
                            localPages = pages
                        }
                    )
                }
        ) {
            itemsIndexed(localPages, key = { _, p -> p.id }) { idx, page ->
                val isSelected = page.id in selectedPageIds
                val isDragging = idx == draggingIndex
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (isDragging) 2f else 0f)
                        .graphicsLayer {
                            if (isDragging) {
                                translationX = dragOffset.x
                                translationY = dragOffset.y
                                scaleX = 1.04f
                                scaleY = 1.04f
                                shadowElevation = 12f
                            }
                        }
                        .clickable {
                            if (selectionMode) onToggleSelect(page.id) else onOpenPage(idx)
                        },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(
                        width = if (isDragging || (selectionMode && isSelected) || (!selectionMode && idx == currentPageIndex)) 2.dp else 1.dp,
                        color = if (isDragging || (selectionMode && isSelected) || (!selectionMode && idx == currentPageIndex)) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline
                        }
                    )
                ) {
                    Column {
                        Box {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(File(page.thumbPath))
                                    .memoryCacheKey("${page.thumbPath}_${page.updatedAt}")
                                    .diskCacheKey("${page.thumbPath}_${page.updatedAt}")
                                    .build(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.75f)
                            )
                            if (selectionMode) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { onToggleSelect(page.id) },
                                    modifier = Modifier.align(Alignment.TopEnd)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${idx + 1}",
                                style = MaterialTheme.typography.labelLarge
                            )
                            if (!selectionMode) {
                                IconButton(
                                    onClick = { onDeletePage(page) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = stringResource(R.string.delete_page),
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomablePageImage(
    page: PageEntity,
    isCurrentPage: Boolean,
    onZoomChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scale by remember(page.id) { mutableFloatStateOf(1f) }
    var offset by remember(page.id) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    val isZoomed by remember { derivedStateOf { scale > 1.02f } }
    LaunchedEffect(isZoomed) {
        onZoomChanged(isZoomed)
    }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage && scale > 1f) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    fun clampOffset(raw: Offset, targetScale: Float): Offset {
        val maxX = (containerSize.width * (targetScale - 1f) / 2f).coerceAtLeast(0f)
        val maxY = (containerSize.height * (targetScale - 1f) / 2f).coerceAtLeast(0f)
        return Offset(raw.x.coerceIn(-maxX, maxX), raw.y.coerceIn(-maxY, maxY))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .padding(12.dp)
            .onSizeChanged { containerSize = it }
            .pointerInput(page.id) {
                detectTapGestures(
                    onDoubleTap = { tap ->
                        val startScale = scale
                        val startOffset = offset
                        val targetScale = if (scale > 1.05f) 1f else 2.4f
                        val targetOffset = if (targetScale > 1.05f && containerSize.width > 0 && containerSize.height > 0) {
                            val cx = containerSize.width / 2f
                            val cy = containerSize.height / 2f
                            clampOffset(Offset((cx - tap.x) * (targetScale - 1f), (cy - tap.y) * (targetScale - 1f)), targetScale)
                        } else {
                            Offset.Zero
                        }
                        scope.launch {
                            val anim = Animatable(0f)
                            anim.animateTo(1f, tween(220, easing = FastOutSlowInEasing)) {
                                val t = value
                                scale = startScale + (targetScale - startScale) * t
                                offset = Offset(
                                    x = startOffset.x + (targetOffset.x - startOffset.x) * t,
                                    y = startOffset.y + (targetOffset.y - startOffset.y) * t
                                )
                            }
                        }
                    }
                )
            }
            .pointerInput(page.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val touchSlop = viewConfiguration.touchSlop
                    var pastTouchSlop = false
                    var cumulativePan = Offset.Zero
                    var cumulativeZoom = 1f

                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()

                        // CRITICAL INVARIANT: Never consume single-finger gestures when scale <= 1.02f
                        // so HorizontalPager page swipes stay completely unobstructed.
                        if (pressedCount >= 2 || scale > 1.02f) {
                            cumulativePan += panChange
                            cumulativeZoom *= zoomChange
                            if (!pastTouchSlop && (
                                pressedCount >= 2 ||
                                    cumulativePan.getDistance() > touchSlop ||
                                    abs(cumulativeZoom - 1f) > 0.03f
                                )
                            ) {
                                pastTouchSlop = true
                            }

                            if (pastTouchSlop) {
                                val oldScale = scale
                                val newScale = (oldScale * zoomChange).coerceIn(1f, 4f)
                                if (newScale > 1.02f) {
                                    val centroid = event.calculateCentroid(useCurrent = false)
                                    val ratio = newScale / oldScale
                                    val focalShift = if (pressedCount >= 2 && centroid != Offset.Unspecified && containerSize.width > 0) {
                                        val cx = containerSize.width / 2f
                                        val cy = containerSize.height / 2f
                                        Offset(
                                            x = (offset.x - (centroid.x - cx)) * ratio + (centroid.x - cx) + panChange.x,
                                            y = (offset.y - (centroid.y - cy)) * ratio + (centroid.y - cy) + panChange.y
                                        )
                                    } else {
                                        offset + panChange
                                    }
                                    scale = newScale
                                    offset = clampOffset(focalShift, newScale)
                                } else {
                                    scale = 1f
                                    offset = Offset.Zero
                                }
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(File(page.processedPath))
                .memoryCacheKey("${page.processedPath}_${page.updatedAt}")
                .diskCacheKey("${page.processedPath}_${page.updatedAt}")
                .build(),
            contentDescription = stringResource(R.string.page_content_desc, page.pageIndex + 1),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
        )
    }
}

/**
 * Draw-phase edge fade: reads [listState] inside `drawWithContent` so scrolling never triggers
 * unnecessary recomposition.
 */
private fun Modifier.scrollFadeEdges(listState: LazyListState): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fadeStart = listState.canScrollBackward
            val fadeEnd = listState.canScrollForward
            val fade = 24.dp.toPx().coerceAtMost(size.width / 4f)
            val rtl = layoutDirection == LayoutDirection.Rtl
            val fadeLeft = if (rtl) fadeEnd else fadeStart
            val fadeRight = if (rtl) fadeStart else fadeEnd
            if (fadeLeft) {
                drawRect(
                    brush = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = fade),
                    size = Size(fade, size.height),
                    blendMode = BlendMode.DstIn
                )
            }
            if (fadeRight) {
                drawRect(
                    brush = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - fade, endX = size.width),
                    topLeft = Offset(size.width - fade, 0f),
                    size = Size(fade, size.height),
                    blendMode = BlendMode.DstIn
                )
            }
        }

@Composable
private fun EditorDockButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) colors.primaryContainer else Color.Transparent,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            val tint = when {
                !enabled -> colors.onSurface.copy(alpha = 0.38f)
                selected -> colors.onPrimaryContainer
                else -> colors.primary
            }
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = tint,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SubActionChip(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (destructive) colors.error else colors.onSurface
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = colors.surfaceVariant,
        border = BorderStroke(1.dp, if (destructive) colors.error.copy(alpha = 0.5f) else colors.outline),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) tint else tint.copy(alpha = 0.38f),
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) tint else tint.copy(alpha = 0.38f),
                maxLines = 1
            )
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DocumentTagsDialog(
    docTitle: String,
    allTags: List<com.frscan.app.data.db.TagEntity>,
    attachedTagIds: Set<Long>,
    onToggle: (Long, Boolean) -> Unit,
    onCreate: (String, Int) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = remember {
        listOf(
            0xFF1E40AF.toInt(),
            0xFF0F766E.toInt(),
            0xFF047857.toInt(),
            0xFFB45309.toInt(),
            0xFFB91C1C.toInt(),
            0xFF6D28D9.toInt(),
            0xFF334155.toInt()
        )
    }
    var quickName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tags)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = docTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (allTags.isEmpty()) {
                    Text(
                        text = stringResource(R.string.no_tags_yet),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        allTags.forEach { tag ->
                            val attached = tag.id in attachedTagIds
                            FilterChip(
                                selected = attached,
                                onClick = { onToggle(tag.id, !attached) },
                                label = { Text(tag.name) }
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    androidx.compose.material3.OutlinedTextField(
                        value = quickName,
                        onValueChange = { quickName = it.take(32) },
                        label = { Text(stringResource(R.string.new_tag)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        enabled = quickName.isNotBlank(),
                        onClick = {
                            onCreate(quickName.trim(), palette[allTags.size % palette.size])
                            quickName = ""
                        }
                    ) {
                        Text(stringResource(R.string.create))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    )
}
