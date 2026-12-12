package com.frscan.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoFixHigh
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
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Rotate90DegreesCw
import androidx.compose.material.icons.filled.ScreenRotationAlt
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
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
import com.frscan.app.ui.prepareExternalLaunch
import com.frscan.app.ui.components.ImportCleanChoiceSheet
import com.frscan.app.ui.components.ProcessingOverlay
import com.frscan.app.ui.components.BookSplitDialog
import com.frscan.app.ui.components.EraseDialog
import com.frscan.app.ui.components.FlattenDialog
import androidx.compose.material.icons.filled.AutoStories
import com.frscan.app.ui.components.PageTextDialog
import androidx.compose.material.icons.automirrored.filled.TextSnippet
import com.frscan.app.ui.components.ExportSheet
import com.frscan.app.ui.components.FallbackCaptureDialog
import com.frscan.app.ui.components.ManualCropDialog
import com.frscan.app.ui.components.MarkupDialog
import com.frscan.app.ui.components.RedactDialog
import com.frscan.app.ui.viewmodel.DocumentEvent
import com.frscan.app.ui.viewmodel.DocumentViewModel
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentScreen(
    viewModel: DocumentViewModel,
    storage: ScanFileStorage,
    prefs: UserPrefsState,
    orientationNotice: OrientationNotice?,
    onOrientationNoticeShown: (OrientationNotice) -> Unit,
    onOpenDocument: (Long) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val document by viewModel.document.collectAsState()
    val pages by viewModel.pages.collectAsState()
    val isProcessing by viewModel.processing.collectAsState()
    val importProgress by viewModel.importProgress.collectAsState()

    val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
    val filmstripState = rememberLazyListState()

    var showOverviewGrid by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedPageIds by remember { mutableStateOf(setOf<Long>()) }
    var showExtractDialog by remember { mutableStateOf(false) }
    var exportPagesOverride by remember { mutableStateOf<List<PageEntity>?>(null) }

    var showFilterStrip by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var exportCurrentPageDefault by remember { mutableStateOf(false) }
    var exportFormatDefault by remember { mutableStateOf(ExportFormat.PDF) }
    var deletePageTarget by remember { mutableStateOf<PageEntity?>(null) }
    var cropPageTarget by remember { mutableStateOf<PageEntity?>(null) }
    var markupPageTarget by remember { mutableStateOf<Pair<PageEntity, MarkupTool>?>(null) }
    var redactPageTarget by remember { mutableStateOf<PageEntity?>(null) }
    var erasePageTarget by remember { mutableStateOf<PageEntity?>(null) }
    var textPageTarget by remember { mutableStateOf<PageEntity?>(null) }
    var flattenPageTarget by remember { mutableStateOf<PageEntity?>(null) }
    var splitPageTarget by remember { mutableStateOf<PageEntity?>(null) }
    var showFallbackDialog by remember { mutableStateOf(false) }
    var pendingCameraUriStr by rememberSaveable { mutableStateOf<String?>(null) }
    // Photos waiting for the Auto-clean / As-is choice ("\n"-joined URIs, survives rotation)
    var pendingCleanUris by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCleanLockPortrait by rememberSaveable { mutableStateOf(false) }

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
        cameraLauncher.launch(uri, context.prepareExternalLaunch())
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
                mlKitAddLauncher.launch(IntentSenderRequest.Builder(sender).build(), context.prepareExternalLaunch())
            },
            onUnavailable = { showFallbackDialog = true }
        )
    }

    // Landscape phones: the filmstrip and the move/delete row would leave the page a sliver, so
    // those actions move into the edit dock and the filmstrip hides (the page grid still works)
    val compactHeight = LocalConfiguration.current.screenHeightDp < 480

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
                        TextButton(onClick = {
                            selectionMode = false
                            selectedPageIds = emptySet()
                        }) {
                            Text(stringResource(R.string.done_selecting))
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
                        if (pages.isNotEmpty() && !showOverviewGrid) {
                            Text(
                                text = stringResource(
                                    R.string.page_indicator,
                                    pagerState.currentPage + 1,
                                    pages.size
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 4.dp)
                            )
                        }
                        Button(
                            onClick = {
                                exportPagesOverride = null
                                exportCurrentPageDefault = false
                                exportFormatDefault = ExportFormat.PDF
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
                            Text(stringResource(R.string.extract_new_doc))
                        }
                        Button(
                            enabled = selectedPageIds.isNotEmpty() && !isProcessing,
                            onClick = {
                                val chosen = pages.filter { it.id in selectedPageIds }
                                if (chosen.isNotEmpty()) {
                                    exportPagesOverride = chosen
                                    exportCurrentPageDefault = false
                                    exportFormatDefault = ExportFormat.PDF
                                    showExportSheet = true
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.export_selected, selectedPageIds.size))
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
                                                    else Color.Black.copy(alpha = 0.6f),
                                                    shape = RoundedCornerShape(4.dp)
                                                )
                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                text = "${idx + 1}",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color.White
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (showFilterStrip) {
                            val activeFilter = PageFilterType.fromString(currentPage.filterType)
                            val filterOptions = listOf(
                                PageFilterType.ORIGINAL to R.string.filter_original,
                                PageFilterType.ENHANCED to R.string.filter_enhanced,
                                PageFilterType.BW_CRISP to R.string.filter_bw_crisp,
                                PageFilterType.GRAYSCALE to R.string.filter_grayscale,
                                PageFilterType.WHITEBOARD to R.string.filter_whiteboard
                            )
                            LazyRow(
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
                                            onClick = {
                                                viewModel.applyFilterToAllPages(activeFilter)
                                            },
                                            label = { Text(stringResource(R.string.apply_filter_all)) }
                                        )
                                    }
                                }
                            }
                        }

                        if (!compactHeight) Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = if (pages.size > 1) Arrangement.SpaceBetween else Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (pages.size > 1) {
                                TextButton(
                                    enabled = pagerState.currentPage > 0 && !isProcessing,
                                    onClick = {
                                        val from = pagerState.currentPage
                                        viewModel.swapPages(from, from - 1)
                                    }
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.move_left))
                                }
                            }
                            TextButton(
                                enabled = !isProcessing,
                                onClick = { deletePageTarget = currentPage }
                            ) {
                                Icon(
                                    Icons.Default.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(if (pages.size > 1) R.string.delete_page else R.string.delete),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            if (pages.size > 1) {
                                TextButton(
                                    enabled = pagerState.currentPage < pages.lastIndex && !isProcessing,
                                    onClick = {
                                        val from = pagerState.currentPage
                                        viewModel.swapPages(from, from + 1)
                                    }
                                ) {
                                    Text(stringResource(R.string.move_right))
                                    Spacer(Modifier.width(4.dp))
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        // Clean horizontally scrollable edit dock; faded edges show there is more to scroll
                        val dockState = rememberLazyListState()
                        LazyRow(
                            state = dockState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .scrollFadeEdges(
                                    fadeStart = dockState.canScrollBackward,
                                    fadeEnd = dockState.canScrollForward
                                ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
                        ) {
                            if (compactHeight) {
                                if (pages.size > 1) {
                                    item {
                                        EditorDockButton(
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
                                        EditorDockButton(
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
                                    EditorDockButton(
                                        icon = Icons.Default.DeleteOutline,
                                        label = stringResource(if (pages.size > 1) R.string.delete_page else R.string.delete),
                                        enabled = !isProcessing,
                                        onClick = { deletePageTarget = currentPage }
                                    )
                                }
                            }
                            if (currentPage.sourcePath != null) {
                                item {
                                    EditorDockButton(
                                        icon = Icons.Default.Restore,
                                        label = stringResource(R.string.undo_auto_clean),
                                        enabled = !isProcessing,
                                        onClick = { viewModel.restoreAutoClean(currentPage.id) }
                                    )
                                }
                            }
                            item {
                                EditorDockButton(
                                    icon = Icons.Default.Rotate90DegreesCw,
                                    label = stringResource(R.string.rotate),
                                    enabled = !isProcessing,
                                    onClick = { viewModel.rotatePage(currentPage.id, 90) }
                                )
                            }
                            item {
                                EditorDockButton(
                                    icon = Icons.Default.Sync,
                                    label = stringResource(R.string.flip_180),
                                    enabled = !isProcessing,
                                    onClick = { viewModel.rotatePage(currentPage.id, 180) }
                                )
                            }
                            // Stays after the import snackbar is gone: any turn back to the page as taken
                            if (currentPage.rotationDegrees != 0) {
                                item {
                                    EditorDockButton(
                                        icon = Icons.Default.ScreenRotationAlt,
                                        label = stringResource(R.string.as_captured),
                                        enabled = !isProcessing,
                                        onClick = { viewModel.undoOrientationFix(listOf(currentPage.id)) }
                                    )
                                }
                            }
                            if (pages.size > 1) {
                                item {
                                    EditorDockButton(
                                        icon = Icons.Default.SwapVert,
                                        label = stringResource(R.string.rotate_all_180),
                                        enabled = !isProcessing,
                                        onClick = { viewModel.rotateAllPages180() }
                                    )
                                }
                            }
                            item {
                                EditorDockButton(
                                    icon = Icons.Default.AutoFixHigh,
                                    label = stringResource(R.string.filters),
                                    enabled = !isProcessing,
                                    onClick = { showFilterStrip = !showFilterStrip }
                                )
                            }
                            item {
                                EditorDockButton(
                                    icon = Icons.Default.Crop,
                                    label = stringResource(R.string.manual_crop),
                                    enabled = !isProcessing,
                                    onClick = { cropPageTarget = currentPage }
                                )
                            }
                            item {
                                EditorDockButton(
                                    icon = Icons.Default.Draw,
                                    label = stringResource(R.string.sign),
                                    enabled = !isProcessing,
                                    onClick = { markupPageTarget = currentPage to MarkupTool.SIGNATURE }
                                )
                            }
                            item {
                                EditorDockButton(
                                    icon = Icons.Default.Gesture,
                                    label = stringResource(R.string.markup),
                                    enabled = !isProcessing,
                                    onClick = { markupPageTarget = currentPage to MarkupTool.PEN }
                                )
                            }
                            item {
                                EditorDockButton(
                                    icon = Icons.Default.HideSource,
                                    label = stringResource(R.string.redact),
                                    enabled = !isProcessing,
                                    onClick = { redactPageTarget = currentPage }
                                )
                            }
                            item {
                                EditorDockButton(
                                    icon = Icons.Default.CleaningServices,
                                    label = stringResource(R.string.erase),
                                    enabled = !isProcessing,
                                    onClick = { erasePageTarget = currentPage }
                                )
                            }
                            item {
                                EditorDockButton(
                                    icon = Icons.AutoMirrored.Filled.TextSnippet,
                                    label = stringResource(R.string.copy_text_tool),
                                    enabled = !isProcessing,
                                    onClick = { textPageTarget = currentPage }
                                )
                            }
                            item {
                                EditorDockButton(
                                    icon = Icons.Default.AutoStories,
                                    label = stringResource(R.string.flatten),
                                    enabled = !isProcessing,
                                    onClick = { flattenPageTarget = currentPage }
                                )
                            }
                            item {
                                EditorDockButton(
                                    icon = Icons.Default.VerticalSplit,
                                    label = stringResource(R.string.book_split),
                                    enabled = !isProcessing,
                                    onClick = { splitPageTarget = currentPage }
                                )
                            }
                            if (pages.size > 1) {
                                item {
                                    EditorDockButton(
                                        icon = Icons.Default.Image,
                                        label = stringResource(R.string.export_current_page),
                                        enabled = !isProcessing,
                                        onClick = {
                                            exportPagesOverride = null
                                            exportCurrentPageDefault = true
                                            exportFormatDefault = ExportFormat.JPG
                                            showExportSheet = true
                                        }
                                    )
                                }
                            }
                            item {
                                EditorDockButton(
                                    icon = Icons.Default.AddPhotoAlternate,
                                    label = stringResource(R.string.add_page),
                                    enabled = !isProcessing,
                                    onClick = { startAddPageScanner() }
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
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(pages, key = { _, p -> p.id }) { idx, page ->
                            val isSelected = page.id in selectedPageIds
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (selectionMode) {
                                            selectedPageIds = if (isSelected) {
                                                selectedPageIds - page.id
                                            } else {
                                                selectedPageIds + page.id
                                            }
                                        } else {
                                            showOverviewGrid = false
                                            scope.launch { pagerState.scrollToPage(idx) }
                                        }
                                    },
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(
                                    width = if ((selectionMode && isSelected) || (!selectionMode && idx == pagerState.currentPage)) 2.dp else 1.dp,
                                    color = if ((selectionMode && isSelected) || (!selectionMode && idx == pagerState.currentPage)) {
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
                                                onCheckedChange = {
                                                    selectedPageIds = if (isSelected) {
                                                        selectedPageIds - page.id
                                                    } else {
                                                        selectedPageIds + page.id
                                                    }
                                                },
                                                modifier = Modifier.align(Alignment.TopEnd)
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "${idx + 1}",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                        if (!selectionMode) {
                                            IconButton(
                                                onClick = { deletePageTarget = page },
                                                modifier = Modifier.size(44.dp)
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
                }
            }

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

    cropPageTarget?.let { target ->
        ManualCropDialog(
            imagePath = target.originalPath,
            rotationDegrees = target.rotationDegrees,
            // Auto-cleaned and PDF pages are already the sheet; raw photos start on the detected one
            findSheet = target.sourcePath == null && target.pdfSourcePath == null,
            onDismiss = { cropPageTarget = null },
            onApplyCrop = { quad ->
                cropPageTarget = null
                viewModel.applyManualCrop(target.id, quad)
            }
        )
    }

    markupPageTarget?.let { (target, startTool) ->
        MarkupDialog(
            imagePath = target.originalPath,
            rotationDegrees = target.rotationDegrees,
            storage = storage,
            initialTool = startTool,
            onDismiss = { markupPageTarget = null },
            onApply = { markups ->
                markupPageTarget = null
                viewModel.applyMarkup(target.id, markups)
            }
        )
    }

    redactPageTarget?.let { target ->
        RedactDialog(
            imagePath = target.originalPath,
            rotationDegrees = target.rotationDegrees,
            onDismiss = { redactPageTarget = null },
            onApplyRedactions = { regions ->
                redactPageTarget = null
                viewModel.applyRedactions(target.id, regions)
            }
        )
    }

    erasePageTarget?.let { target ->
        EraseDialog(
            imagePath = target.originalPath,
            rotationDegrees = target.rotationDegrees,
            onDismiss = { erasePageTarget = null },
            onApply = { strokes ->
                erasePageTarget = null
                viewModel.erasePage(target.id, strokes)
            }
        )
    }

    flattenPageTarget?.let { target ->
        FlattenDialog(
            imagePath = target.processedPath,
            rotationDegrees = 0,
            onDismiss = { flattenPageTarget = null },
            onApply = { field, width ->
                flattenPageTarget = null
                viewModel.flattenPage(target.id, field, width)
            }
        )
    }

    textPageTarget?.let { target ->
        val copiedMsg = stringResource(R.string.text_copied)
        PageTextDialog(
            key = "${target.id}_${target.updatedAt}",
            read = { viewModel.readPageText(target) },
            onDismiss = { textPageTarget = null },
            onCopied = {
                textPageTarget = null
                scope.launch { snackbarHostState.showSnackbar(copiedMsg) }
            }
        )
    }

    splitPageTarget?.let { target ->
        BookSplitDialog(
            imagePath = target.originalPath,
            rotationDegrees = target.rotationDegrees,
            onDismiss = { splitPageTarget = null },
            rightFirst = prefs.bookSplitRightFirst,
            onApplySplit = { ratio, rtl ->
                splitPageTarget = null
                viewModel.splitPage(target.id, ratio, rtl)
            }
        )
    }

    deletePageTarget?.let { targetPage ->
        AlertDialog(
            onDismissRequest = { deletePageTarget = null },
            title = { Text(stringResource(R.string.delete_page_title)) },
            text = { Text(stringResource(R.string.delete_page_message)) },
            confirmButton = {
                Button(onClick = {
                    val deletingId = targetPage.id
                    deletePageTarget = null
                    viewModel.deletePage(deletingId)
                }) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletePageTarget = null }) {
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
                exportFormatDefault = ExportFormat.PDF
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
            onPickGallery = {
                galleryAddLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onDismiss = { showFallbackDialog = false }
        )
    }
}

@Composable
private fun ZoomablePageImage(
    page: PageEntity,
    isCurrentPage: Boolean,
    onZoomChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var scale by remember(page.id) { mutableFloatStateOf(1f) }
    var offset by remember(page.id) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(scale) {
        onZoomChanged(scale > 1.02f)
    }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage && scale > 1f) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp)
            .onSizeChanged { containerSize = it }
            .pointerInput(page.id) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.4f
                            offset = Offset.Zero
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
                                val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                                if (newScale > 1.02f) {
                                    scale = newScale
                                    val maxX = (containerSize.width * (newScale - 1f) / 2f).coerceAtLeast(0f)
                                    val maxY = (containerSize.height * (newScale - 1f) / 2f).coerceAtLeast(0f)
                                    offset = Offset(
                                        x = (offset.x + panChange.x).coerceIn(-maxX, maxX),
                                        y = (offset.y + panChange.y).coerceIn(-maxY, maxY)
                                    )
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
 * Fades the content out towards an edge that has more to scroll to (start and end follow the
 * layout direction), so a long row of tools reads as scrollable.
 */
private fun Modifier.scrollFadeEdges(fadeStart: Boolean, fadeEnd: Boolean): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fade = 28.dp.toPx().coerceAtMost(size.width / 4f)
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
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            Text(text = label, style = MaterialTheme.typography.labelMedium)
        }
    }
}
