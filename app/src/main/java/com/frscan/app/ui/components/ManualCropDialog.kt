package com.frscan.app.ui.components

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
import com.frscan.app.engine.ImageFilterEngine
import com.frscan.app.engine.NormalizedQuad
import kotlin.math.hypot
import kotlin.math.min

@Composable
fun ManualCropDialog(
    imagePath: String,
    rotationDegrees: Int,
    initialQuad: NormalizedQuad = NormalizedQuad(),
    onDismiss: () -> Unit,
    onApplyCrop: (NormalizedQuad) -> Unit
) {
    val previewBitmap = remember(imagePath, rotationDegrees) {
        val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
        val raw = BitmapFactory.decodeFile(imagePath, opts)
        if (raw != null && rotationDegrees % 360 != 0) {
            try {
                ImageFilterEngine.rotateBitmap(raw, rotationDegrees)
            } finally {
                raw.recycle()
            }
        } else {
            raw
        }
    }

    var quad by remember(imagePath, initialQuad) { mutableStateOf(initialQuad) }
    var activeHandle by remember { mutableIntStateOf(-1) }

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
                    IconButton(onClick = { quad = initialQuad }) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.reset),
                            tint = Color.White
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.crop_instruction),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFCBD5E1),
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 8.dp)
                )

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewBitmap != null) {
                        val density = LocalDensity.current
                        val boxW = with(density) { maxWidth.toPx() }
                        val boxH = with(density) { maxHeight.toPx() }
                        val bmpW = previewBitmap.width.toFloat()
                        val bmpH = previewBitmap.height.toFloat()
                        val scale = min(boxW / bmpW, boxH / bmpH)
                        val dispW = bmpW * scale
                        val dispH = bmpH * scale
                        val dispWdp = with(density) { dispW.toDp() }
                        val dispHdp = with(density) { dispH.toDp() }
                        val handleHitRadiusPx = with(density) { 42.dp.toPx() }

                        Box(
                            modifier = Modifier
                                .background(Color.Black)
                                .width(dispWdp)
                                .align(Alignment.Center)
                        ) {
                            Image(
                                bitmap = previewBitmap.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.Center)
                            )

                            Canvas(
                                modifier = Modifier
                                    .matchParentSize()
                                    .pointerInput(dispW, dispH) {
                                        detectDragGestures(
                                            onDragStart = { offset ->
                                                val corners = listOf(
                                                    Offset(quad.topLeftX * dispW, quad.topLeftY * dispH),
                                                    Offset(quad.topRightX * dispW, quad.topRightY * dispH),
                                                    Offset(quad.bottomRightX * dispW, quad.bottomRightY * dispH),
                                                    Offset(quad.bottomLeftX * dispW, quad.bottomLeftY * dispH)
                                                )
                                                var bestIdx = -1
                                                var bestDist = Float.MAX_VALUE
                                                corners.forEachIndexed { idx, pt ->
                                                    val d = hypot(pt.x - offset.x, pt.y - offset.y)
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
                                                quad = when (activeHandle) {
                                                    0 -> quad.copy(
                                                        topLeftX = (quad.topLeftX + dx).coerceIn(0f, 0.9f),
                                                        topLeftY = (quad.topLeftY + dy).coerceIn(0f, 0.9f)
                                                    )
                                                    1 -> quad.copy(
                                                        topRightX = (quad.topRightX + dx).coerceIn(0.1f, 1f),
                                                        topRightY = (quad.topRightY + dy).coerceIn(0f, 0.9f)
                                                    )
                                                    2 -> quad.copy(
                                                        bottomRightX = (quad.bottomRightX + dx).coerceIn(0.1f, 1f),
                                                        bottomRightY = (quad.bottomRightY + dy).coerceIn(0.1f, 1f)
                                                    )
                                                    3 -> quad.copy(
                                                        bottomLeftX = (quad.bottomLeftX + dx).coerceIn(0f, 0.9f),
                                                        bottomLeftY = (quad.bottomLeftY + dy).coerceIn(0.1f, 1f)
                                                    )
                                                    else -> quad
                                                }
                                            }
                                        )
                                    }
                            ) {
                                val tl = Offset(quad.topLeftX * size.width, quad.topLeftY * size.height)
                                val tr = Offset(quad.topRightX * size.width, quad.topRightY * size.height)
                                val br = Offset(quad.bottomRightX * size.width, quad.bottomRightY * size.height)
                                val bl = Offset(quad.bottomLeftX * size.width, quad.bottomLeftY * size.height)

                                val path = Path().apply {
                                    moveTo(tl.x, tl.y)
                                    lineTo(tr.x, tr.y)
                                    lineTo(br.x, br.y)
                                    lineTo(bl.x, bl.y)
                                    close()
                                }
                                drawPath(
                                    path = path,
                                    color = Color(0xFF60A5FA),
                                    style = Stroke(width = 3.dp.toPx())
                                )

                                listOf(tl, tr, br, bl).forEachIndexed { idx, pt ->
                                    val isSelected = idx == activeHandle
                                    drawCircle(
                                        color = if (isSelected) Color.White else Color(0xFF1E40AF),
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
