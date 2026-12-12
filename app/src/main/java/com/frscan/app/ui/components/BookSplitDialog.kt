package com.frscan.app.ui.components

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.frscan.app.R
import com.frscan.app.engine.FoldFinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min

@Composable
fun BookSplitDialog(
    imagePath: String,
    rotationDegrees: Int,
    onDismiss: () -> Unit,
    rightFirst: Boolean? = null,
    onApplySplit: (splitRatio: Float, rtlOrder: Boolean) -> Unit
) {
    val previewState = rememberDecodedPreviewBitmap(imagePath, rotationDegrees)
    val previewBitmap = previewState.bitmap

    val defaultRtl = rightFirst ?: (LocalLayoutDirection.current == LayoutDirection.Rtl)
    var rtlOrder by remember { mutableStateOf(defaultRtl) }
    var splitRatio by remember { mutableFloatStateOf(0.5f) }
    // The line starts on the fold found in the page (middle until then); a drag keeps the user's choice
    var suggestedRatio by remember { mutableFloatStateOf(0.5f) }
    var userMoved by remember { mutableStateOf(false) }

    LaunchedEffect(previewBitmap) {
        val bitmap = previewBitmap ?: return@LaunchedEffect
        val found = withContext(Dispatchers.Default) {
            runCatching { if (bitmap.isRecycled) null else FoldFinder.suggestSplit(bitmap) }.getOrNull()
        } ?: return@LaunchedEffect
        suggestedRatio = found
        if (!userMoved) splitRatio = found
    }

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
                        text = stringResource(R.string.book_split),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                    IconButton(onClick = { splitRatio = suggestedRatio }) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.reset), tint = Color.White)
                    }
                }

                // Order chips (Arabic Right-First vs English Left-First)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                ) {
                    FilterChip(
                        selected = rtlOrder,
                        onClick = { rtlOrder = true },
                        label = { Text(stringResource(R.string.split_rtl_arabic)) },
                        colors = FilterChipDefaults.filterChipColors(
                            labelColor = Color.White,
                            selectedLabelColor = Color.White,
                            selectedContainerColor = Color(0xFF1E40AF)
                        )
                    )
                    FilterChip(
                        selected = !rtlOrder,
                        onClick = { rtlOrder = false },
                        label = { Text(stringResource(R.string.split_ltr_english)) },
                        colors = FilterChipDefaults.filterChipColors(
                            labelColor = Color.White,
                            selectedLabelColor = Color.White,
                            selectedContainerColor = Color(0xFF1E40AF)
                        )
                    )
                }

                Text(
                    text = stringResource(R.string.split_instruction),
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
                        val bmpW = previewBitmap.width.toFloat()
                        val bmpH = previewBitmap.height.toFloat()
                        val scale = min(boxW / bmpW, boxH / bmpH)
                        val dispW = bmpW * scale
                        val dispH = bmpH * scale
                        val dispWdp = with(density) { dispW.toDp() }
                        val dispHdp = with(density) { dispH.toDp() }

                        Box(
                            modifier = Modifier
                                .background(Color.Black)
                                .size(dispWdp, dispHdp)
                                .align(Alignment.Center)
                        ) {
                            Image(
                                bitmap = remember(previewBitmap) { previewBitmap.asImageBitmap() },
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .align(Alignment.Center)
                            )

                            // Visual 1 / 2 badges pinned to physical left/right halves regardless of UI RTL
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Row(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    val leftLabel = if (rtlOrder) "2" else "1"
                                    val rightLabel = if (rtlOrder) "1" else "2"
                                    HalfOrderBadge(leftLabel)
                                    HalfOrderBadge(rightLabel)
                                }
                            }

                            Canvas(
                                modifier = Modifier
                                    .matchParentSize()
                                    .pointerInput(dispW) {
                                        detectDragGestures { change, dragAmount ->
                                            change.consume()
                                            userMoved = true
                                            splitRatio = (splitRatio + dragAmount.x / dispW)
                                                .coerceIn(0.2f, 0.8f)
                                        }
                                    }
                            ) {
                                val x = splitRatio * size.width
                                drawLine(
                                    color = Color(0xFF60A5FA),
                                    start = Offset(x, 0f),
                                    end = Offset(x, size.height),
                                    strokeWidth = 3.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 10f), 0f)
                                )
                                drawCircle(
                                    color = Color(0xFF1E40AF),
                                    radius = 14.dp.toPx(),
                                    center = Offset(x, size.height / 2f)
                                )
                                drawCircle(
                                    color = Color.White,
                                    radius = 6.dp.toPx(),
                                    center = Offset(x, size.height / 2f)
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
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.cancel), color = Color.White)
                    }
                    Button(
                        enabled = previewBitmap != null && !previewBitmap.isRecycled,
                        onClick = { onApplySplit(splitRatio, rtlOrder) },
                        // Wider than Cancel so the label stays on one line
                        modifier = Modifier.weight(1.5f)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.split_apply), maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun HalfOrderBadge(label: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFF1E40AF).copy(alpha = 0.88f)
    ) {
        Text(
            text = label,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
        )
    }
}
