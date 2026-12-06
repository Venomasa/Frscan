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
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Rotate90DegreesCw
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.frscan.app.R
import com.frscan.app.data.db.PageEntity
import com.frscan.app.data.prefs.ScannerMode
import com.frscan.app.data.prefs.UserPrefsState
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.PageFilterType
import com.frscan.app.engine.ScannerLauncher
import com.frscan.app.ui.components.ExportSheet
import com.frscan.app.ui.components.FallbackCaptureDialog
import com.frscan.app.ui.components.ManualCropDialog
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
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val document by viewModel.document.collectAsState()
    val pages by viewModel.pages.collectAsState()
    val isProcessing by viewModel.processing.collectAsState()

    val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
    val filmstripState = rememberLazyListState()

    var showOverviewGrid by remember { mutableStateOf(false) }
    var showFilterStrip by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var deletePageTarget by remember { mutableStateOf<PageEntity?>(null) }
    var cropPageTarget by remember { mutableStateOf<PageEntity?>(null) }
    var showFallbackDialog by remember { mutableStateOf(false) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var isCurrentPageZoomed by remember { mutableStateOf(false) }

    val currentPage: PageEntity? = pages.getOrNull(pagerState.currentPage)

    LaunchedEffect(pagerState.currentPage, pages.size) {
        if (pages.size > 1 && pagerState.currentPage in pages.indices) {
            filmstripState.animateScrollToItem(pagerState.currentPage)
        }
    }

    val mlKitAddLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val uris = scanResult?.pages?.map { it.imageUri }.orEmpty()
            if (uris.isNotEmpty()) {
                viewModel.appendPages(uris, autoEnhance = false, applyExif = false) { added ->
                    scope.launch {
                        val last = (pages.size + added - 1).coerceAtLeast(0)
                        pagerState.scrollToPage(last)
                    }
                }
            }
        }
    }

    val galleryAddLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(20)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.appendPages(uris, autoEnhance = true, applyExif = true) { }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (success && uri != null) {
            viewModel.appendPages(
                uris = listOf(uri),
                autoEnhance = true,
                applyExif = true,
                lockPortrait = true
            ) { }
        }
    }

    fun launchSystemCamera() {
        val tempFile = storage.createCameraTempFile()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", tempFile)
        pendingCameraUri = uri
        cameraLauncher.launch(uri)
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
                mlKitAddLauncher.launch(IntentSenderRequest.Builder(sender).build())
            },
            onUnavailable = { showFallbackDialog = true }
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
                    if (pages.size > 1) {
                        IconButton(onClick = { showOverviewGrid = !showOverviewGrid }) {
                            Icon(
                                imageVector = if (showOverviewGrid) Icons.AutoMirrored.Filled.MenuBook else Icons.Default.GridView,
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
                        onClick = { showExportSheet = true },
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
        },
        bottomBar = {
            if (currentPage != null && !showOverviewGrid) {
                Surface(
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                    ) {
                        if (pages.size > 1) {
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
                                PageFilterType.GRAYSCALE to R.string.filter_grayscale
                            )
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(filterOptions) { (filter, labelRes) ->
                                    FilterChip(
                                        selected = activeFilter == filter,
                                        onClick = { viewModel.applyFilter(currentPage.id, filter) },
                                        label = { Text(stringResource(labelRes)) }
                                    )
                                }
                            }
                        }

                        if (pages.size > 1) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    enabled = pagerState.currentPage > 0 && !isProcessing,
                                    onClick = {
                                        val from = pagerState.currentPage
                                        viewModel.swapPages(from, from - 1) {
                                            scope.launch { pagerState.scrollToPage(from - 1) }
                                        }
                                    }
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.move_left))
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
                                    Text(stringResource(R.string.delete_page), color = MaterialTheme.colorScheme.error)
                                }
                                TextButton(
                                    enabled = pagerState.currentPage < pages.lastIndex && !isProcessing,
                                    onClick = {
                                        val from = pagerState.currentPage
                                        viewModel.swapPages(from, from + 1) {
                                            scope.launch { pagerState.scrollToPage(from + 1) }
                                        }
                                    }
                                ) {
                                    Text(stringResource(R.string.move_right))
                                    Spacer(Modifier.width(4.dp))
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        // Primary edit dock (Rotate 90, Flip 180, Filters, Crop, Add)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            EditorDockButton(
                                icon = Icons.Default.Rotate90DegreesCw,
                                label = stringResource(R.string.rotate),
                                enabled = !isProcessing,
                                onClick = { viewModel.rotatePage(currentPage.id, 90) }
                            )
                            EditorDockButton(
                                icon = Icons.Default.Sync,
                                label = stringResource(R.string.flip_180),
                                enabled = !isProcessing,
                                onClick = { viewModel.rotatePage(currentPage.id, 180) }
                            )
                            EditorDockButton(
                                icon = Icons.Default.AutoFixHigh,
                                label = stringResource(R.string.filters),
                                enabled = !isProcessing,
                                onClick = { showFilterStrip = !showFilterStrip }
                            )
                            EditorDockButton(
                                icon = Icons.Default.Crop,
                                label = stringResource(R.string.manual_crop),
                                enabled = !isProcessing,
                                onClick = { cropPageTarget = currentPage }
                            )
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
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showOverviewGrid = false
                                        scope.launch { pagerState.scrollToPage(idx) }
                                    },
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(
                                    width = if (idx == pagerState.currentPage) 2.dp else 1.dp,
                                    color = if (idx == pagerState.currentPage) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline
                                )
                            ) {
                                Column {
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
                                        IconButton(
                                            onClick = { deletePageTarget = page },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = stringResource(R.string.delete_page),
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = !isCurrentPageZoomed,
                        modifier = Modifier.fillMaxSize()
                    ) { pageIndex ->
                        val page = pages[pageIndex]
                        ZoomablePageImage(
                            page = page,
                            onZoomChanged = { zoomed ->
                                if (pageIndex == pagerState.currentPage) {
                                    isCurrentPageZoomed = zoomed
                                }
                            }
                        )
                    }
                }
            }

            if (isProcessing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.65f)),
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
            onDismiss = { showRenameDialog = false }
        )
    }

    cropPageTarget?.let { target ->
        ManualCropDialog(
            imagePath = target.originalPath,
            rotationDegrees = target.rotationDegrees,
            onDismiss = { cropPageTarget = null },
            onApplyCrop = { quad ->
                cropPageTarget = null
                viewModel.applyManualCrop(target.id, quad)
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
                    viewModel.deletePage(deletingId) {
                        onBack()
                    }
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
        ExportSheet(
            title = document!!.title,
            pages = pages,
            defaultPageSize = prefs.defaultPageSize,
            defaultWatermarkOn = document!!.isIdCard,
            exportEngine = viewModel.exportEngine,
            onDismiss = { showExportSheet = false },
            onExportRun = { t, p, opts -> viewModel.runExport(t, p, opts) },
            onShowMessage = { msg ->
                scope.launch { snackbarHostState.showSnackbar(msg) }
            }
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
    onZoomChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var scale by remember(page.id) { mutableFloatStateOf(1f) }
    var offset by remember(page.id) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(scale) {
        onZoomChanged(scale > 1.02f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp)
            .pointerInput(page.id) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.4f
                        }
                    }
                )
            }
            .pointerInput(page.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()

                        // Only consume touch events when pinching (2+ fingers) or already zoomed in.
                        // At 1x zoom with 1 finger, leave events unconsumed so HorizontalPager swipes cleanly.
                        if (pressedCount >= 2 || scale > 1.02f) {
                            val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                            if (newScale > 1.02f) {
                                scale = newScale
                                offset += panChange
                            } else {
                                scale = 1f
                                offset = Offset.Zero
                            }
                            event.changes.forEach { it.consume() }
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
            contentDescription = null,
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
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(22.dp))
            Text(text = label, style = MaterialTheme.typography.labelMedium)
        }
    }
}
