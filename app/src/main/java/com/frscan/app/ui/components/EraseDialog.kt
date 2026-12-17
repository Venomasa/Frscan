package com.frscan.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.frscan.app.R
import com.frscan.app.engine.EraseStroke
import com.frscan.app.engine.NPoint
import com.frscan.app.engine.PageEraser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/** Brush widths as a share of the page width. */
private val BRUSHES = listOf(0.02f to R.string.brush_small, 0.045f to R.string.brush_medium, 0.09f to R.string.brush_large)

/**
 * Eraser: paint over stains, fingers, punch holes or stray marks; after each stroke the preview
 * shows the page with them filled from the paper around them, exactly as Apply will.
 */
@Composable
fun EraseDialog(
    imagePath: String,
    rotationDegrees: Int,
    onDismiss: () -> Unit,
    onApply: (List<EraseStroke>) -> Unit
) {
    val previewState = rememberDecodedPreviewBitmap(imagePath, rotationDegrees)
    val previewBitmap = previewState.bitmap

    var brush by remember { mutableFloatStateOf(BRUSHES[1].first) }
    val strokes = remember { mutableStateListOf<EraseStroke>() }
    val redoStack = remember { mutableStateListOf<EraseStroke>() }
    var draft by remember { mutableStateOf<List<NPoint>>(emptyList()) }
    var erasedPreview by remember { mutableStateOf<Bitmap?>(null) }
    var computing by remember { mutableStateOf(false) }

    var canvasZoom by remember { mutableFloatStateOf(1f) }
    var canvasPan by remember { mutableStateOf(Offset.Zero) }

    // Re-render the preview whenever the strokes change (off the main thread); try/finally ensures
    // cancelling an in-flight render on Undo/Clear never leaves `computing` stuck true.
    LaunchedEffect(previewBitmap, strokes.size, strokes.lastOrNull()) {
        val base = previewBitmap ?: run {
            computing = false
            return@LaunchedEffect
        }
        if (strokes.isEmpty()) {
            erasedPreview = null
            computing = false
            return@LaunchedEffect
        }
        val snapshot = strokes.toList()
        computing = true
        try {
            val result = withContext(Dispatchers.Default) {
                runCatching { if (base.isRecycled) null else PageEraser.erase(base, snapshot) }.getOrNull()
            }
            erasedPreview = result
        } finally {
            computing = false
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0B0E14)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close), tint = Color.White)
                    }
                    Text(stringResource(R.string.erase), style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Row {
                        IconButton(
                            enabled = strokes.isNotEmpty(),
                            onClick = {
                                if (strokes.isNotEmpty()) redoStack += strokes.removeAt(strokes.lastIndex)
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Undo,
                                contentDescription = stringResource(R.string.undo),
                                tint = if (strokes.isNotEmpty()) Color.White else Color(0xFF475569)
                            )
                        }
                        IconButton(
                            enabled = redoStack.isNotEmpty(),
                            onClick = {
                                if (redoStack.isNotEmpty()) strokes += redoStack.removeAt(redoStack.lastIndex)
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Redo,
                                contentDescription = stringResource(R.string.redo),
                                tint = if (redoStack.isNotEmpty()) Color.White else Color(0xFF475569)
                            )
                        }
                        IconButton(
                            enabled = strokes.isNotEmpty(),
                            onClick = {
                                strokes.clear()
                                redoStack.clear()
                            }
                        ) {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription = stringResource(R.string.clear_all),
                                tint = if (strokes.isNotEmpty()) Color.White else Color(0xFF475569)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                ) {
                    for ((width, label) in BRUSHES) {
                        FilterChip(
                            selected = brush == width,
                            onClick = { brush = width },
                            label = { Text(stringResource(label)) },
                            colors = FilterChipDefaults.filterChipColors(
                                labelColor = Color.White,
                                selectedLabelColor = Color.White,
                                selectedContainerColor = Color(0xFF1E40AF)
                            )
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.erase_instruction),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFCBD5E1),
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                )

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(16.dp)
                        .clipToBounds(),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewState.isLoading) {
                        CircularProgressIndicator(color = Color(0xFF60A5FA))
                    } else if (previewBitmap != null && !previewBitmap.isRecycled) {
                        val density = LocalDensity.current
                        val boxW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                        val boxH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                        val scale = min(boxW / previewBitmap.width.coerceAtLeast(1), boxH / previewBitmap.height.coerceAtLeast(1))
                        val dispW = (previewBitmap.width * scale).coerceAtLeast(1f)
                        val dispH = (previewBitmap.height * scale).coerceAtLeast(1f)
                        val shown = erasedPreview?.takeIf { !it.isRecycled } ?: previewBitmap

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(dispW, dispH) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        do {
                                            val ev = awaitPointerEvent()
                                            if (ev.changes.count { it.pressed } >= 2) {
                                                draft = emptyList()
                                                val z = ev.calculateZoom()
                                                val p = ev.calculatePan()
                                                val nextZoom = (canvasZoom * z).coerceIn(1f, 4f)
                                                if (nextZoom <= 1.02f) {
                                                    canvasZoom = 1f
                                                    canvasPan = Offset.Zero
                                                } else {
                                                    val maxX = (dispW * (nextZoom - 1f) / 2f).coerceAtLeast(0f)
                                                    val maxY = (dispH * (nextZoom - 1f) / 2f).coerceAtLeast(0f)
                                                    canvasZoom = nextZoom
                                                    canvasPan = Offset(
                                                        (canvasPan.x + p.x).coerceIn(-maxX, maxX),
                                                        (canvasPan.y + p.y).coerceIn(-maxY, maxY)
                                                    )
                                                }
                                                ev.changes.forEach { it.consume() }
                                            }
                                        } while (ev.changes.any { it.pressed })
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .background(Color.Black)
                                    .size(with(density) { dispW.toDp() }, with(density) { dispH.toDp() })
                                    .graphicsLayer {
                                        scaleX = canvasZoom
                                        scaleY = canvasZoom
                                        translationX = canvasPan.x
                                        translationY = canvasPan.y
                                    }
                            ) {
                                Image(
                                    bitmap = remember(shown) { shown.asImageBitmap() },
                                    contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                                fun norm(o: Offset) = NPoint((o.x / dispW).coerceIn(0f, 1f), (o.y / dispH).coerceIn(0f, 1f))
                                Canvas(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .pointerInput(dispW, dispH, brush) {
                                            detectTapGestures { pos ->
                                                redoStack.clear()
                                                strokes.add(EraseStroke(listOf(norm(pos)), brush))
                                            }
                                        }
                                        .pointerInput(dispW, dispH, brush) {
                                            detectDragGestures(
                                                onDragStart = { start -> draft = listOf(norm(start)) },
                                                onDrag = { change, _ ->
                                                    change.consume()
                                                    draft = draft + norm(change.position)
                                                },
                                                onDragEnd = {
                                                    if (draft.isNotEmpty()) {
                                                        redoStack.clear()
                                                        strokes.add(EraseStroke(draft, brush))
                                                    }
                                                    draft = emptyList()
                                                },
                                                onDragCancel = { draft = emptyList() }
                                            )
                                        }
                                ) {
                                    // Only the stroke being drawn is outlined; finished ones show as erased
                                    if (draft.isNotEmpty()) {
                                        val path = Path()
                                        path.moveTo(draft[0].x * size.width, draft[0].y * size.height)
                                        for (p in draft.drop(1)) path.lineTo(p.x * size.width, p.y * size.height)
                                        drawPath(
                                            path,
                                            color = Color(0xFF60A5FA).copy(alpha = 0.55f),
                                            style = Stroke(width = brush * size.width, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                        )
                                    }
                                }
                                if (computing) {
                                    CircularProgressIndicator(
                                        color = Color(0xFF60A5FA),
                                        strokeWidth = 2.dp,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(8.dp)
                                            .size(18.dp)
                                    )
                                }
                            }

                            if (canvasZoom > 1.05f) {
                                Surface(
                                    onClick = {
                                        canvasZoom = 1f
                                        canvasPan = Offset.Zero
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                    color = Color(0xCC1E293B),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(6.dp)
                                ) {
                                    Text(
                                        text = "${(canvasZoom * 100).roundToInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.cancel), color = Color.White)
                    }
                    Button(
                        enabled = strokes.isNotEmpty() && previewBitmap != null && !previewBitmap.isRecycled,
                        onClick = { onApply(strokes.toList()) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.apply))
                    }
                }
            }
        }
    }
}
