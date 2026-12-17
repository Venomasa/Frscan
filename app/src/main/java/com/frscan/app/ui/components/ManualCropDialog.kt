package com.frscan.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.frscan.app.R
import com.frscan.app.engine.AutoDocumentDetector
import com.frscan.app.engine.ImageFilterEngine
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.PerspectiveCropEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

internal data class DecodedPreviewState(
    val bitmap: Bitmap? = null,
    val isLoading: Boolean = true
)

@Composable
internal fun rememberDecodedPreviewBitmap(
    imagePath: String,
    rotationDegrees: Int,
    maxDimension: Int = 1600
): DecodedPreviewState {
    var state by remember(imagePath, rotationDegrees) {
        mutableStateOf(DecodedPreviewState(bitmap = null, isLoading = true))
    }

    LaunchedEffect(imagePath, rotationDegrees, maxDimension) {
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(imagePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

                var sample = 1
                var w = bounds.outWidth
                var h = bounds.outHeight
                while (w / 2 >= maxDimension || h / 2 >= maxDimension) {
                    sample *= 2
                    w /= 2
                    h /= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val raw = BitmapFactory.decodeFile(imagePath, opts) ?: return@runCatching null
                if (rotationDegrees % 360 != 0) {
                    try {
                        ImageFilterEngine.rotateBitmap(raw, rotationDegrees)
                    } finally {
                        raw.recycle()
                    }
                } else {
                    raw
                }
            }.getOrNull()
        }
        // Displayed preview bitmaps are never recycled manually: Compose may still draw the old one
        // during the exit/crossfade frame, and recycling it there crashes with "recycled bitmap".
        // They are heap-backed (API 26+) or finalizer-freed, so dropping the reference is enough.
        state = DecodedPreviewState(bitmap = decoded, isLoading = false)
    }

    return state
}

@Composable
fun ManualCropDialog(
    imagePath: String,
    rotationDegrees: Int,
    initialQuad: NormalizedQuad = NormalizedQuad.FULL,
    findSheet: Boolean = false,
    onDismiss: () -> Unit,
    onApplyCrop: (NormalizedQuad) -> Unit
) {
    val previewState = rememberDecodedPreviewBitmap(imagePath, rotationDegrees)
    val previewBitmap = previewState.bitmap

    var quad by remember(imagePath, initialQuad) { mutableStateOf(initialQuad) }
    // Reset target: the detected sheet on an uncropped photo, else where the crop started
    var startQuad by remember(imagePath, initialQuad) { mutableStateOf(initialQuad) }
    LaunchedEffect(previewBitmap, findSheet) {
        val bmp = previewBitmap ?: return@LaunchedEffect
        if (!findSheet) return@LaunchedEffect
        val found = withContext(Dispatchers.Default) {
            runCatching { if (bmp.isRecycled) null else AutoDocumentDetector.detectDocumentQuad(bmp) }.getOrNull()
        }
        val start = PerspectiveCropEngine.startingQuad(found)
        if (quad == startQuad) quad = start // only if the user has not dragged yet
        startQuad = start
    }
    var activeHandle by remember { mutableIntStateOf(-1) }
    val isValidQuad = remember(quad) { PerspectiveCropEngine.isValidClockwiseConvexQuad(quad) }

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
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = Color.White
                        )
                    }
                    Text(
                        text = stringResource(R.string.manual_crop),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                    Row {
                        IconButton(
                            onClick = { quad = NormalizedQuad.FULL }
                        ) {
                            Icon(
                                imageVector = Icons.Default.CropFree,
                                contentDescription = stringResource(R.string.full_page),
                                tint = Color.White
                            )
                        }
                        IconButton(onClick = { quad = startQuad }) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.reset),
                                tint = Color.White
                            )
                        }
                    }
                }

                Text(
                    text = stringResource(if (isValidQuad) R.string.crop_instruction else R.string.crop_invalid_quad),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isValidQuad) Color(0xFFCBD5E1) else Color(0xFFF87171),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewState.isLoading) {
                        CircularProgressIndicator(color = Color(0xFF60A5FA))
                    } else if (previewBitmap != null && !previewBitmap.isRecycled) {
                        val density = LocalDensity.current
                        val padPx = with(density) { 16.dp.toPx() }
                        val outerW = with(density) { maxWidth.toPx() }
                        val outerH = with(density) { maxHeight.toPx() }
                        val availW = (outerW - padPx * 2f).coerceAtLeast(1f)
                        val availH = (outerH - padPx * 2f).coerceAtLeast(1f)
                        val bmpW = previewBitmap.width.toFloat().coerceAtLeast(1f)
                        val bmpH = previewBitmap.height.toFloat().coerceAtLeast(1f)
                        val scale = min(availW / bmpW, availH / bmpH)
                        val dispW = (bmpW * scale).coerceAtLeast(1f)
                        val dispH = (bmpH * scale).coerceAtLeast(1f)
                        val imgLeft = (outerW - dispW) / 2f
                        val imgTop = (outerH - dispH) / 2f
                        val dispWdp = with(density) { dispW.toDp() }
                        val dispHdp = with(density) { dispH.toDp() }
                        val handleHitRadiusPx = with(density) { 48.dp.toPx() }

                        val imageBitmap = remember(previewBitmap) { previewBitmap.asImageBitmap() }

                        // Outer touch layer spans the full padded container so handles sitting on
                        // image edges (0,0 .. 1,1) are easy to grab without clipping touch input.
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(dispW, dispH, imgLeft, imgTop) {
                                    detectDragGestures(
                                        onDragStart = { offset ->
                                            val localX = offset.x - imgLeft
                                            val localY = offset.y - imgTop
                                            val corners = listOf(
                                                Offset(quad.topLeftX * dispW, quad.topLeftY * dispH),
                                                Offset(quad.topRightX * dispW, quad.topRightY * dispH),
                                                Offset(quad.bottomRightX * dispW, quad.bottomRightY * dispH),
                                                Offset(quad.bottomLeftX * dispW, quad.bottomLeftY * dispH)
                                            )
                                            var bestIdx = -1
                                            var bestDist = Float.MAX_VALUE
                                            corners.forEachIndexed { idx, pt ->
                                                val d = hypot(pt.x - localX, pt.y - localY)
                                                if (d < handleHitRadiusPx && d < bestDist) {
                                                    bestDist = d
                                                    bestIdx = idx
                                                }
                                            }
                                            activeHandle = bestIdx
                                        },
                                        onDragEnd = { activeHandle = -1 },
                                        onDragCancel = { activeHandle = -1 },
                                        onDrag = { change, dragAmount ->
                                            if (activeHandle == -1) return@detectDragGestures
                                            change.consume()
                                            val dx = dragAmount.x / dispW
                                            val dy = dragAmount.y / dispH
                                            val minGap = 0.08f
                                            quad = when (activeHandle) {
                                                0 -> quad.copy(
                                                    topLeftX = (quad.topLeftX + dx)
                                                        .coerceIn(0f, (quad.topRightX - minGap).coerceAtLeast(0f)),
                                                    topLeftY = (quad.topLeftY + dy)
                                                        .coerceIn(0f, (quad.bottomLeftY - minGap).coerceAtLeast(0f))
                                                )
                                                1 -> quad.copy(
                                                    topRightX = (quad.topRightX + dx)
                                                        .coerceIn((quad.topLeftX + minGap).coerceAtMost(1f), 1f),
                                                    topRightY = (quad.topRightY + dy)
                                                        .coerceIn(0f, (quad.bottomRightY - minGap).coerceAtLeast(0f))
                                                )
                                                2 -> quad.copy(
                                                    bottomRightX = (quad.bottomRightX + dx)
                                                        .coerceIn((quad.bottomLeftX + minGap).coerceAtMost(1f), 1f),
                                                    bottomRightY = (quad.bottomRightY + dy)
                                                        .coerceIn((quad.topRightY + minGap).coerceAtMost(1f), 1f)
                                                )
                                                3 -> quad.copy(
                                                    bottomLeftX = (quad.bottomLeftX + dx)
                                                        .coerceIn(0f, (quad.bottomRightX - minGap).coerceAtLeast(0f)),
                                                    bottomLeftY = (quad.bottomLeftY + dy)
                                                        .coerceIn((quad.topLeftY + minGap).coerceAtMost(1f), 1f)
                                                )
                                                else -> quad
                                            }
                                        }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .background(Color.Black)
                                    .size(dispWdp, dispHdp)
                            ) {
                                Image(
                                    bitmap = imageBitmap,
                                    contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val tl = Offset(imgLeft + quad.topLeftX * dispW, imgTop + quad.topLeftY * dispH)
                                val tr = Offset(imgLeft + quad.topRightX * dispW, imgTop + quad.topRightY * dispH)
                                val br = Offset(imgLeft + quad.bottomRightX * dispW, imgTop + quad.bottomRightY * dispH)
                                val bl = Offset(imgLeft + quad.bottomLeftX * dispW, imgTop + quad.bottomLeftY * dispH)

                                val strokeColor = if (isValidQuad) Color(0xFF60A5FA) else Color(0xFFF87171)
                                val path = Path().apply {
                                    moveTo(tl.x, tl.y)
                                    lineTo(tr.x, tr.y)
                                    lineTo(br.x, br.y)
                                    lineTo(bl.x, bl.y)
                                    close()
                                }
                                drawPath(
                                    path = path,
                                    color = strokeColor,
                                    style = Stroke(width = 3.dp.toPx())
                                )

                                val cornersList = listOf(tl, tr, br, bl)
                                cornersList.forEachIndexed { idx, pt ->
                                    val isSelected = idx == activeHandle
                                    drawCircle(
                                        color = if (isSelected) Color.White else if (isValidQuad) Color(0xFF1E40AF) else Color(0xFFDC2626),
                                        radius = if (isSelected) 15.dp.toPx() else 12.dp.toPx(),
                                        center = pt
                                    )
                                    drawCircle(
                                        color = Color.White,
                                        radius = if (isSelected) 15.dp.toPx() else 12.dp.toPx(),
                                        center = pt,
                                        style = Stroke(width = 2.5.dp.toPx())
                                    )
                                }

                                // Live circular magnifier loupe: preserves exact 1:1 aspect ratio
                                // and keeps the active corner pixel dead-center under the crosshair
                                // even at image boundaries (0, 0 .. W, H).
                                if (activeHandle in 0..3) {
                                    val normPt = when (activeHandle) {
                                        0 -> quad.topLeftX to quad.topLeftY
                                        1 -> quad.topRightX to quad.topRightY
                                        2 -> quad.bottomRightX to quad.bottomRightY
                                        else -> quad.bottomLeftX to quad.bottomLeftY
                                    }
                                    val loupeRadius = 46.dp.toPx()
                                    val loupeMargin = 14.dp.toPx()
                                    val onRightHalf = normPt.first > 0.5f
                                    val loupeCenter = Offset(
                                        x = if (onRightHalf) {
                                            loupeRadius + loupeMargin
                                        } else {
                                            (size.width - loupeRadius - loupeMargin).coerceAtLeast(loupeRadius)
                                        },
                                        y = loupeRadius + loupeMargin
                                    )

                                    val srcHalf = (min(imageBitmap.width, imageBitmap.height) * 0.085f)
                                        .roundToInt().coerceAtLeast(24)
                                    val zoom = loupeRadius / srcHalf.toFloat()
                                    val cx = normPt.first * imageBitmap.width
                                    val cy = normPt.second * imageBitmap.height
                                    val srcL = (cx - srcHalf).roundToInt().coerceIn(0, imageBitmap.width)
                                    val srcT = (cy - srcHalf).roundToInt().coerceIn(0, imageBitmap.height)
                                    val srcR = (cx + srcHalf).roundToInt().coerceIn(srcL, imageBitmap.width)
                                    val srcB = (cy + srcHalf).roundToInt().coerceIn(srcT, imageBitmap.height)
                                    val srcW = (srcR - srcL).coerceAtLeast(1)
                                    val srcH = (srcB - srcT).coerceAtLeast(1)

                                    val dstL = (loupeCenter.x + (srcL - cx) * zoom).roundToInt()
                                    val dstT = (loupeCenter.y + (srcT - cy) * zoom).roundToInt()
                                    val dstW = (srcW * zoom).roundToInt().coerceAtLeast(1)
                                    val dstH = (srcH * zoom).roundToInt().coerceAtLeast(1)

                                    val loupeClip = Path().apply {
                                        addOval(
                                            Rect(
                                                left = loupeCenter.x - loupeRadius,
                                                top = loupeCenter.y - loupeRadius,
                                                right = loupeCenter.x + loupeRadius,
                                                bottom = loupeCenter.y + loupeRadius
                                            )
                                        )
                                    }
                                    clipPath(loupeClip) {
                                        drawRect(
                                            color = Color.Black,
                                            topLeft = Offset(loupeCenter.x - loupeRadius, loupeCenter.y - loupeRadius),
                                            size = Size(loupeRadius * 2f, loupeRadius * 2f)
                                        )
                                        if (srcR > srcL && srcB > srcT) {
                                            drawImage(
                                                image = imageBitmap,
                                                srcOffset = IntOffset(srcL, srcT),
                                                srcSize = IntSize(srcW, srcH),
                                                dstOffset = IntOffset(dstL, dstT),
                                                dstSize = IntSize(dstW, dstH)
                                            )
                                        }
                                        val crossLen = 12.dp.toPx()
                                        drawLine(
                                            color = Color(0xFF60A5FA),
                                            start = Offset(loupeCenter.x - crossLen, loupeCenter.y),
                                            end = Offset(loupeCenter.x + crossLen, loupeCenter.y),
                                            strokeWidth = 2.dp.toPx()
                                        )
                                        drawLine(
                                            color = Color(0xFF60A5FA),
                                            start = Offset(loupeCenter.x, loupeCenter.y - crossLen),
                                            end = Offset(loupeCenter.x, loupeCenter.y + crossLen),
                                            strokeWidth = 2.dp.toPx()
                                        )
                                    }
                                    drawCircle(
                                        color = Color.White,
                                        radius = loupeRadius,
                                        center = loupeCenter,
                                        style = Stroke(width = 3.dp.toPx())
                                    )
                                    drawCircle(
                                        color = Color(0xFF1E40AF),
                                        radius = loupeRadius + 1.5.dp.toPx(),
                                        center = loupeCenter,
                                        style = Stroke(width = 1.5.dp.toPx())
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
                        enabled = previewBitmap != null && !previewBitmap.isRecycled && isValidQuad,
                        onClick = { onApplyCrop(quad) },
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
