package com.frscan.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
import com.frscan.app.engine.NormalizedRect
import com.frscan.app.engine.RedactStyle
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun RedactDialog(
    imagePath: String,
    rotationDegrees: Int,
    onDismiss: () -> Unit,
    onApplyRedactions: (List<NormalizedRect>) -> Unit
) {
    val previewState = rememberDecodedPreviewBitmap(imagePath, rotationDegrees)
    val previewBitmap = previewState.bitmap

    var currentStyle by remember { mutableStateOf(RedactStyle.BLACKOUT) }
    val committedRegions = remember { mutableStateListOf<NormalizedRect>() }
    val redoStack = remember { mutableStateListOf<NormalizedRect>() }
    var activeDraft by remember { mutableStateOf<NormalizedRect?>(null) }

    var canvasZoom by remember { mutableFloatStateOf(1f) }
    var canvasPan by remember { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xFF0B0E14)
        ) {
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
                    Text(
                        text = stringResource(R.string.redact),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                    Row {
                        IconButton(
                            enabled = committedRegions.isNotEmpty(),
                            onClick = {
                                if (committedRegions.isNotEmpty()) {
                                    redoStack += committedRegions.removeAt(committedRegions.lastIndex)
                                }
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Undo,
                                contentDescription = stringResource(R.string.undo),
                                tint = if (committedRegions.isNotEmpty()) Color.White else Color(0xFF475569)
                            )
                        }
                        IconButton(
                            enabled = redoStack.isNotEmpty(),
                            onClick = {
                                if (redoStack.isNotEmpty()) {
                                    committedRegions += redoStack.removeAt(redoStack.lastIndex)
                                }
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Redo,
                                contentDescription = stringResource(R.string.redo),
                                tint = if (redoStack.isNotEmpty()) Color.White else Color(0xFF475569)
                            )
                        }
                        IconButton(
                            enabled = committedRegions.isNotEmpty(),
                            onClick = {
                                committedRegions.clear()
                                redoStack.clear()
                            }
                        ) {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription = stringResource(R.string.clear_all),
                                tint = if (committedRegions.isNotEmpty()) Color.White else Color(0xFF475569)
                            )
                        }
                    }
                }

                // Style selector + hint
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                ) {
                    FilterChip(
                        selected = currentStyle == RedactStyle.BLACKOUT,
                        onClick = { currentStyle = RedactStyle.BLACKOUT },
                        label = { Text(stringResource(R.string.redact_blackout)) },
                        colors = FilterChipDefaults.filterChipColors(
                            labelColor = Color.White,
                            selectedLabelColor = Color.White,
                            selectedContainerColor = Color(0xFF1E40AF)
                        )
                    )
                    FilterChip(
                        selected = currentStyle == RedactStyle.PIXELATE,
                        onClick = { currentStyle = RedactStyle.PIXELATE },
                        label = { Text(stringResource(R.string.redact_pixelate)) },
                        colors = FilterChipDefaults.filterChipColors(
                            labelColor = Color.White,
                            selectedLabelColor = Color.White,
                            selectedContainerColor = Color(0xFF1E40AF)
                        )
                    )
                }

                Text(
                    text = stringResource(R.string.redact_instruction),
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
                        val bmpW = previewBitmap.width.toFloat().coerceAtLeast(1f)
                        val bmpH = previewBitmap.height.toFloat().coerceAtLeast(1f)
                        val scale = min(boxW / bmpW, boxH / bmpH)
                        val dispW = (bmpW * scale).coerceAtLeast(1f)
                        val dispH = (bmpH * scale).coerceAtLeast(1f)
                        val dispWdp = with(density) { dispW.toDp() }
                        val dispHdp = with(density) { dispH.toDp() }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(dispW, dispH) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        do {
                                            val ev = awaitPointerEvent()
                                            if (ev.changes.count { it.pressed } >= 2) {
                                                activeDraft = null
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
                                    .size(dispWdp, dispHdp)
                                    .graphicsLayer {
                                        scaleX = canvasZoom
                                        scaleY = canvasZoom
                                        translationX = canvasPan.x
                                        translationY = canvasPan.y
                                    }
                            ) {
                                Image(
                                    bitmap = remember(previewBitmap) { previewBitmap.asImageBitmap() },
                                    contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .align(Alignment.Center)
                                )

                                Canvas(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .pointerInput(dispW, dispH, currentStyle) {
                                            if (dispW <= 0f || dispH <= 0f) return@pointerInput
                                            detectDragGestures(
                                                onDragStart = { start ->
                                                    val nx = (start.x / dispW).coerceIn(0f, 1f)
                                                    val ny = (start.y / dispH).coerceIn(0f, 1f)
                                                    activeDraft = NormalizedRect(nx, ny, nx, ny, currentStyle)
                                                },
                                                onDrag = { change, _ ->
                                                    change.consume()
                                                    val nx = (change.position.x / dispW).coerceIn(0f, 1f)
                                                    val ny = (change.position.y / dispH).coerceIn(0f, 1f)
                                                    activeDraft = activeDraft?.copy(right = nx, bottom = ny)
                                                },
                                                onDragEnd = {
                                                    val finished = activeDraft?.normalized()
                                                    if (finished != null && finished.isUsable()) {
                                                        redoStack.clear()
                                                        committedRegions.add(finished)
                                                    }
                                                    activeDraft = null
                                                },
                                                onDragCancel = { activeDraft = null }
                                            )
                                        }
                                ) {
                                    fun drawRegion(rect: NormalizedRect) {
                                        val n = rect.normalized()
                                        val left = n.left * size.width
                                        val top = n.top * size.height
                                        val w = (n.right - n.left) * size.width
                                        val h = (n.bottom - n.top) * size.height
                                        if (w <= 0f || h <= 0f) return

                                        val fill = if (n.style == RedactStyle.BLACKOUT) {
                                            Color.Black.copy(alpha = 0.92f)
                                        } else {
                                            Color(0xFF94A3B8).copy(alpha = 0.78f)
                                        }
                                        drawRect(
                                            color = fill,
                                            topLeft = Offset(left, top),
                                            size = Size(w, h)
                                        )
                                        drawRect(
                                            color = Color(0xFF60A5FA),
                                            topLeft = Offset(left, top),
                                            size = Size(w, h),
                                            style = Stroke(width = 2.dp.toPx())
                                        )
                                    }

                                    committedRegions.forEach { drawRegion(it) }
                                    activeDraft?.let { drawRegion(it) }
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
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.cancel), color = Color.White)
                    }
                    Button(
                        enabled = committedRegions.isNotEmpty() && previewBitmap != null && !previewBitmap.isRecycled,
                        onClick = { onApplyRedactions(committedRegions.toList()) },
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
