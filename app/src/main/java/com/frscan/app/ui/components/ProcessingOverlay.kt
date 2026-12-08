package com.frscan.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.frscan.app.R
import com.frscan.app.data.storage.ImportProgress
import com.frscan.app.data.storage.ImportStage
import com.frscan.app.data.storage.overallFraction
import com.frscan.app.engine.NormalizedQuad

/**
 * Full-screen processing animation shown while photos, scans or PDFs are imported, so the user
 * sees each step: a scan line while edges are found, the detected corners snapping in, the
 * straightened page zooming in, the Enhanced result, an upside-down flip, then a checkmark.
 * Works from small preview files only (no bitmaps in state).
 */
@Composable
fun ProcessingOverlay(
    progress: ImportProgress,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onCancel)
    val colors = MaterialTheme.colorScheme

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background.copy(alpha = 0.94f))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp),
                contentAlignment = Alignment.Center
            ) {
                PreviewStage(progress)
            }

            AnimatedContent(
                targetState = stageLabelRes(progress),
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                label = "stageLabel"
            ) { res ->
                Text(
                    text = if (progress.stage == ImportStage.RENDERING_PDF) {
                        stringResource(res, progress.index + 1, progress.total)
                    } else {
                        stringResource(res)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
            }

            if (progress.total > 1) {
                val fraction by animateFloatAsState(
                    targetValue = progress.overallFraction(),
                    animationSpec = tween(300),
                    label = "batchProgress"
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(50))
                    )
                    if (progress.stage != ImportStage.RENDERING_PDF) {
                        Text(
                            text = stringResource(R.string.processing_page_of, progress.index + 1, progress.total),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            }

            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}

@Composable
private fun PreviewStage(progress: ImportProgress) {
    val showResult = progress.resultPreviewPath != null &&
        progress.stage in setOf(ImportStage.ENHANCING, ImportStage.ORIENTATION, ImportStage.SAVING)
    val shownPath = if (showResult) progress.resultPreviewPath else progress.previewPath

    // 270 animates as a quarter turn back; sideways turns shrink so the page stays in its frame
    val turnRotation by animateFloatAsState(
        targetValue = if (progress.turnDegrees == 270) -90f else progress.turnDegrees.toFloat(),
        animationSpec = tween(700, easing = FastOutSlowInEasing),
        label = "turn"
    )
    val turnScale by animateFloatAsState(
        targetValue = if (progress.turnDegrees % 180 != 0) 0.75f else 1f,
        animationSpec = tween(700, easing = FastOutSlowInEasing),
        label = "turnScale"
    )

    if (shownPath == null) {
        PlaceholderPage(scanning = progress.stage != ImportStage.SAVING)
    } else {
        AnimatedContent(
            targetState = shownPath,
            transitionSpec = {
                (fadeIn(tween(380)) + scaleIn(initialScale = 0.9f, animationSpec = tween(420))) togetherWith
                    fadeOut(tween(220))
            },
            label = "previewImage"
        ) { path ->
            val isSource = path == progress.previewPath && !showResult
            PreviewImage(
                path = path,
                stage = progress.stage,
                quad = if (isSource) progress.quad else null,
                modifier = Modifier.graphicsLayer {
                    rotationZ = turnRotation
                    scaleX = turnScale
                    scaleY = turnScale
                }
            )
        }
    }

    AnimatedVisibility(
        visible = progress.stage == ImportStage.SAVING,
        enter = fadeIn(tween(200)) + scaleIn(spring(dampingRatio = 0.5f)),
        exit = fadeOut(tween(150)),
        modifier = Modifier.padding(bottom = 4.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            shadowElevation = 0.dp,
            modifier = Modifier.size(64.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(36.dp)
                )
            }
        }
    }
}

@Composable
private fun PreviewImage(
    path: String,
    stage: ImportStage,
    quad: NormalizedQuad?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var aspect by remember(path) { mutableFloatStateOf(0.72f) }
    val colors = MaterialTheme.colorScheme
    val scanning = stage == ImportStage.DETECTING || stage == ImportStage.COMPOSING ||
        stage == ImportStage.PREPARING || stage == ImportStage.RENDERING_PDF

    Box(
        modifier = modifier
            .heightIn(max = 340.dp)
            .aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surface)
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(path)
                .memoryCacheKey(path)
                .diskCacheKey(path)
                .build(),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            onSuccess = { state ->
                val size = state.painter.intrinsicSize
                if (size.width > 0f && size.height > 0f) aspect = size.width / size.height
            },
            modifier = Modifier.fillMaxSize()
        )
        if (scanning) ScanLine()
        if (quad != null) QuadOutline(quad)
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Transparent,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, colors.outline)
        ) {}
    }
}

@Composable
private fun ScanLine() {
    val primary = MaterialTheme.colorScheme.primary
    val transition = rememberInfiniteTransition(label = "scan")
    val y by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Reverse),
        label = "scanY"
    )
    Canvas(modifier = Modifier.fillMaxSize()) {
        val lineY = size.height * y
        val band = size.height * 0.16f
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, primary.copy(alpha = 0.28f)),
                startY = lineY - band,
                endY = lineY
            ),
            topLeft = Offset(0f, (lineY - band).coerceAtLeast(0f)),
            size = Size(size.width, band.coerceAtMost(lineY))
        )
        drawLine(
            color = primary,
            start = Offset(0f, lineY),
            end = Offset(size.width, lineY),
            strokeWidth = 3.dp.toPx()
        )
    }
}

@Composable
private fun QuadOutline(quad: NormalizedQuad) {
    val primary = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surface
    // Corners start at the photo edges and snap onto the detected page.
    val appear = remember(quad) { Animatable(0f) }
    LaunchedEffect(quad) {
        appear.animateTo(1f, tween(560, easing = FastOutSlowInEasing))
    }
    val t = appear.value

    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val corners = listOf(
            Offset(0f, 0f) to Offset(quad.topLeftX * w, quad.topLeftY * h),
            Offset(w, 0f) to Offset(quad.topRightX * w, quad.topRightY * h),
            Offset(w, h) to Offset(quad.bottomRightX * w, quad.bottomRightY * h),
            Offset(0f, h) to Offset(quad.bottomLeftX * w, quad.bottomLeftY * h)
        ).map { (from, to) -> lerp(from, to, t) }

        val path = Path().apply {
            moveTo(corners[0].x, corners[0].y)
            corners.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }
        drawPath(path, color = primary.copy(alpha = 0.14f * t))
        drawPath(path, color = primary, style = Stroke(width = 2.5.dp.toPx()))
        corners.forEach { c ->
            drawCircle(color = surface, radius = 7.dp.toPx(), center = c)
            drawCircle(color = primary, radius = 7.dp.toPx(), center = c, style = Stroke(width = 2.5.dp.toPx()))
        }
    }
}

@Composable
private fun PlaceholderPage(scanning: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(width = 200.dp, height = 270.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surface),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Default.Description,
            contentDescription = null,
            tint = colors.primary.copy(alpha = 0.5f),
            modifier = Modifier.size(56.dp)
        )
        if (scanning) {
            ScanLine()
        } else {
            CircularProgressIndicator()
        }
    }
}

private fun stageLabelRes(progress: ImportProgress): Int = when (progress.stage) {
    ImportStage.PREPARING -> R.string.processing_stage_preparing
    ImportStage.DETECTING -> R.string.processing_stage_detecting
    ImportStage.CROPPING -> R.string.processing_stage_cropping
    ImportStage.ENHANCING -> R.string.processing_stage_enhancing
    ImportStage.ORIENTATION ->
        if (progress.turnDegrees != 0) R.string.processing_stage_flipped else R.string.processing_stage_orientation
    ImportStage.RENDERING_PDF -> R.string.processing_stage_pdf
    ImportStage.COMPOSING -> R.string.processing_stage_composing
    ImportStage.SAVING -> R.string.processing_stage_done
}
