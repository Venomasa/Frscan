package com.frscan.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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

    var brush by remember { mutableStateOf(BRUSHES[1].first) }
    val strokes = remember { mutableStateListOf<EraseStroke>() }
    var draft by remember { mutableStateOf<List<NPoint>>(emptyList()) }
    var erasedPreview by remember { mutableStateOf<Bitmap?>(null) }
    var computing by remember { mutableStateOf(false) }

    // Re-render the preview whenever the strokes change (off the main thread)
    LaunchedEffect(previewBitmap, strokes.size, strokes.lastOrNull()) {
        val base = previewBitmap ?: return@LaunchedEffect
        if (strokes.isEmpty()) {
            erasedPreview = null
            return@LaunchedEffect
        }
        val snapshot = strokes.toList()
        computing = true
        val result = withContext(Dispatchers.Default) {
            runCatching { if (base.isRecycled) null else PageEraser.erase(base, snapshot) }.getOrNull()
        }
        // Displayed bitmaps are not recycled by hand (Compose may still draw the old one)
        erasedPreview = result
        computing = false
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
                            onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Undo,
                                contentDescription = stringResource(R.string.undo),
                                tint = if (strokes.isNotEmpty()) Color.White else Color(0xFF475569)
                            )
                        }
                        IconButton(enabled = strokes.isNotEmpty(), onClick = { strokes.clear() }) {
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
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewState.isLoading) {
                        CircularProgressIndicator(color = Color(0xFF60A5FA))
                    } else if (previewBitmap != null && !previewBitmap.isRecycled) {
                        val density = LocalDensity.current
                        val boxW = with(density) { maxWidth.toPx() }
                        val boxH = with(density) { maxHeight.toPx() }
                        val scale = min(boxW / previewBitmap.width, boxH / previewBitmap.height)
                        val dispW = previewBitmap.width * scale
                        val dispH = previewBitmap.height * scale
                        val shown = erasedPreview?.takeIf { !it.isRecycled } ?: previewBitmap
                        Box(
                            modifier = Modifier
                                .background(Color.Black)
                                .size(with(density) { dispW.toDp() }, with(density) { dispH.toDp() })
                                .align(Alignment.Center)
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
                                        detectTapGestures { pos -> strokes.add(EraseStroke(listOf(norm(pos)), brush)) }
                                    }
                                    .pointerInput(dispW, dispH, brush) {
                                        detectDragGestures(
                                            onDragStart = { start -> draft = listOf(norm(start)) },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                draft = draft + norm(change.position)
                                            },
                                            onDragEnd = {
                                                if (draft.isNotEmpty()) strokes.add(EraseStroke(draft, brush))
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
