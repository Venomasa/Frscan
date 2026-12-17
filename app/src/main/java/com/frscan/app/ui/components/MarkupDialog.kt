package com.frscan.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.frscan.app.R
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.Markup
import com.frscan.app.engine.MarkupEngine
import com.frscan.app.engine.MarkupTool
import com.frscan.app.engine.NPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

private val InkColors = listOf(0xFF111827.toInt(), 0xFF1E40AF.toInt(), 0xFFDC2626.toInt())
private val InkColorNames = listOf(R.string.color_black, R.string.color_blue, R.string.color_red)
private val HighlightColors = listOf(0xFFFDE047.toInt(), 0xFF86EFAC.toInt(), 0xFFF9A8D4.toInt())
private val HighlightColorNames = listOf(R.string.color_yellow, R.string.color_green, R.string.color_pink)
private val EditorBackground = Color(0xFF0B0E14)
private val Accent = Color(0xFF60A5FA)

/** Fraction of the page width used for a tool at slider position [v] (0..1). */
private fun sizeFor(tool: MarkupTool, v: Float): Float = when (tool) {
    MarkupTool.PEN, MarkupTool.ARROW -> 0.002f + v * 0.010f
    MarkupTool.HIGHLIGHT -> 0.015f + v * 0.035f
    MarkupTool.TEXT -> 0.02f + v * 0.05f
    MarkupTool.SIGNATURE -> 0.15f + v * 0.45f
}

@Composable
fun MarkupDialog(
    imagePath: String,
    rotationDegrees: Int,
    storage: ScanFileStorage,
    initialTool: MarkupTool,
    onDismiss: () -> Unit,
    onApply: (List<Markup>) -> Unit
) {
    val previewState = rememberDecodedPreviewBitmap(imagePath, rotationDegrees)
    val previewBitmap = previewState.bitmap
    val scope = rememberCoroutineScope()

    var tool by remember { mutableStateOf(initialTool) }
    var inkColor by remember { mutableIntStateOf(0) }
    var highlightColor by remember { mutableIntStateOf(0) }
    val sliderByTool = remember { mutableStateMapOf<MarkupTool, Float>() }
    val markups = remember { mutableStateListOf<Markup>() }
    val redoStack = remember { mutableStateListOf<Markup>() }
    val draftPoints = remember { mutableStateListOf<NPoint>() }
    var draftArrow by remember { mutableStateOf<Pair<NPoint, NPoint>?>(null) }
    var activeSignature by remember { mutableStateOf<Int?>(null) }
    var textAt by remember { mutableStateOf<NPoint?>(null) }
    var showPad by remember { mutableStateOf(false) }

    // 2-finger pinch-to-zoom state for precision markup on dense pages
    var canvasZoom by remember { mutableFloatStateOf(1f) }
    var canvasPan by remember { mutableStateOf(Offset.Zero) }

    val signaturePath = remember { storage.signatureFile.absolutePath }
    var signatureBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var signatureLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        signatureBitmap = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(signaturePath) }.getOrNull()
        }
        signatureLoaded = true
    }

    val slider = sliderByTool[tool] ?: 0.35f
    val currentColor = if (tool == MarkupTool.HIGHLIGHT) HighlightColors[highlightColor] else InkColors[inkColor]

    fun commitMarkup(item: Markup) {
        redoStack.clear()
        markups += item
    }

    fun placeSignature(at: NPoint) {
        val bmp = signatureBitmap ?: run { showPad = true; return }
        commitMarkup(
            Markup.Signature(
                center = at,
                widthFraction = sizeFor(MarkupTool.SIGNATURE, sliderByTool[MarkupTool.SIGNATURE] ?: 0.35f),
                aspect = bmp.height.toFloat() / bmp.width.coerceAtLeast(1),
                path = signaturePath,
                argb = InkColors[inkColor]
            )
        )
        activeSignature = markups.lastIndex
    }

    fun selectTool(next: MarkupTool) {
        tool = next
        if (next == MarkupTool.SIGNATURE && signatureLoaded) {
            if (signatureBitmap == null) showPad = true
            else if (activeSignature == null) {
                val existingIdx = markups.indexOfLast { it is Markup.Signature }
                if (existingIdx >= 0) activeSignature = existingIdx
                else placeSignature(NPoint(0.5f, 0.8f))
            }
        }
    }

    // Opening straight into Signature places it as soon as the saved signature is known
    LaunchedEffect(signatureLoaded) {
        if (signatureLoaded && tool == MarkupTool.SIGNATURE && markups.isEmpty()) selectTool(MarkupTool.SIGNATURE)
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = EditorBackground) {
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
                    Text(stringResource(R.string.markup_title), style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Row {
                        IconButton(
                            enabled = markups.isNotEmpty(),
                            onClick = {
                                if (markups.isNotEmpty()) {
                                    redoStack += markups.removeAt(markups.lastIndex)
                                }
                                if ((activeSignature ?: -1) >= markups.size) {
                                    activeSignature = markups.indexOfLast { it is Markup.Signature }.takeIf { it >= 0 }
                                }
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Undo,
                                contentDescription = stringResource(R.string.undo),
                                tint = if (markups.isNotEmpty()) Color.White else Color(0xFF475569)
                            )
                        }
                        IconButton(
                            enabled = redoStack.isNotEmpty(),
                            onClick = {
                                if (redoStack.isNotEmpty()) {
                                    val restored = redoStack.removeAt(redoStack.lastIndex)
                                    markups += restored
                                    if (restored is Markup.Signature) activeSignature = markups.lastIndex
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
                            enabled = markups.isNotEmpty(),
                            onClick = {
                                markups.clear()
                                redoStack.clear()
                                activeSignature = null
                            }
                        ) {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription = stringResource(R.string.clear_all),
                                tint = if (markups.isNotEmpty()) Color.White else Color(0xFF475569)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ToolChip(MarkupTool.SIGNATURE, tool, Icons.Default.Draw, R.string.tool_signature) { selectTool(it) }
                    ToolChip(MarkupTool.PEN, tool, Icons.Default.Edit, R.string.tool_pen) { selectTool(it) }
                    ToolChip(MarkupTool.HIGHLIGHT, tool, Icons.Default.BorderColor, R.string.tool_highlight) { selectTool(it) }
                    ToolChip(MarkupTool.ARROW, tool, Icons.AutoMirrored.Filled.ArrowForward, R.string.tool_arrow) { selectTool(it) }
                    ToolChip(MarkupTool.TEXT, tool, Icons.Default.TextFields, R.string.tool_text) { selectTool(it) }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val colors = if (tool == MarkupTool.HIGHLIGHT) HighlightColors else InkColors
                    val names = if (tool == MarkupTool.HIGHLIGHT) HighlightColorNames else InkColorNames
                    val selectedIndex = if (tool == MarkupTool.HIGHLIGHT) highlightColor else inkColor
                    colors.forEachIndexed { index, argb ->
                        val label = stringResource(names[index])
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .border(
                                    BorderStroke(if (index == selectedIndex) 3.dp else 1.dp, if (index == selectedIndex) Accent else Color(0xFF475569)),
                                    CircleShape
                                )
                                .clickable(onClickLabel = label) {
                                    if (tool == MarkupTool.HIGHLIGHT) {
                                        highlightColor = index
                                    } else {
                                        inkColor = index
                                        val active = activeSignature
                                        if (tool == MarkupTool.SIGNATURE && active != null) {
                                            (markups.getOrNull(active) as? Markup.Signature)?.let {
                                                markups[active] = it.copy(argb = argb)
                                            }
                                        }
                                    }
                                }
                        )
                    }
                    Text(stringResource(R.string.markup_size), color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = slider,
                        onValueChange = { v ->
                            sliderByTool[tool] = v
                            val active = activeSignature
                            if (tool == MarkupTool.SIGNATURE && active != null) {
                                (markups.getOrNull(active) as? Markup.Signature)?.let {
                                    markups[active] = it.copy(widthFraction = sizeFor(MarkupTool.SIGNATURE, v))
                                }
                            }
                        },
                        colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent),
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(
                    text = stringResource(
                        when (tool) {
                            MarkupTool.PEN, MarkupTool.HIGHLIGHT -> R.string.markup_hint_draw
                            MarkupTool.ARROW -> R.string.markup_hint_arrow
                            MarkupTool.TEXT -> R.string.markup_hint_text
                            MarkupTool.SIGNATURE -> R.string.markup_hint_signature
                        }
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFCBD5E1),
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(horizontal = 16.dp, vertical = 2.dp)
                )
                if (tool == MarkupTool.SIGNATURE && signatureBitmap != null) {
                    Row(
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TextButton(onClick = { showPad = true }) {
                            Text(stringResource(R.string.signature_redraw), color = Accent)
                        }
                        TextButton(onClick = { placeSignature(NPoint(0.5f, 0.5f)) }) {
                            Text(stringResource(R.string.markup_add_signature), color = Color.White)
                        }
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(16.dp)
                        .clipToBounds(),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewState.isLoading) {
                        CircularProgressIndicator(color = Accent)
                    } else if (previewBitmap != null && !previewBitmap.isRecycled) {
                        val density = LocalDensity.current
                        val boxW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                        val boxH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                        val scale = min(boxW / previewBitmap.width.coerceAtLeast(1), boxH / previewBitmap.height.coerceAtLeast(1))
                        val dispW = (previewBitmap.width * scale).coerceAtLeast(1f)
                        val dispH = (previewBitmap.height * scale).coerceAtLeast(1f)
                        val image = remember(previewBitmap) { previewBitmap.asImageBitmap() }
                        val sigBmp = signatureBitmap

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(dispW, dispH) {
                                    // Two-finger pinch-to-zoom & pan (never intercepts single-finger drawing)
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        do {
                                            val ev = awaitPointerEvent()
                                            if (ev.changes.count { it.pressed } >= 2) {
                                                draftPoints.clear()
                                                draftArrow = null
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
                            Canvas(
                                modifier = Modifier
                                    .size(with(density) { dispW.toDp() }, with(density) { dispH.toDp() })
                                    .graphicsLayer {
                                        scaleX = canvasZoom
                                        scaleY = canvasZoom
                                        translationX = canvasPan.x
                                        translationY = canvasPan.y
                                    }
                                    .pointerInput(tool, dispW, dispH, signatureBitmap, inkColor, highlightColor, slider) {
                                        detectTapGestures { pos ->
                                            val p = NPoint((pos.x / dispW).coerceIn(0f, 1f), (pos.y / dispH).coerceIn(0f, 1f))
                                            when (tool) {
                                                MarkupTool.PEN, MarkupTool.HIGHLIGHT -> commitMarkup(
                                                    Markup.Ink(listOf(p), currentColor, sizeFor(tool, slider), tool == MarkupTool.HIGHLIGHT)
                                                )
                                                MarkupTool.TEXT -> textAt = p
                                                MarkupTool.SIGNATURE -> {
                                                    // Tap selects an existing signature under the finger, or moves
                                                    // the active signature instead of duplicating copies on every tap.
                                                    val hitIdx = markups.indexOfLast { item ->
                                                        if (item !is Markup.Signature) false
                                                        else {
                                                            val r = MarkupEngine.signatureRect(item, dispW, dispH)
                                                            pos.x in r[0]..r[2] && pos.y in r[1]..r[3]
                                                        }
                                                    }
                                                    if (hitIdx >= 0) {
                                                        activeSignature = hitIdx
                                                    } else {
                                                        val active = activeSignature
                                                        val cur = active?.let { markups.getOrNull(it) as? Markup.Signature }
                                                        if (active != null && cur != null) {
                                                            markups[active] = cur.copy(center = p)
                                                        } else {
                                                            placeSignature(p)
                                                        }
                                                    }
                                                }
                                                MarkupTool.ARROW -> Unit
                                            }
                                        }
                                    }
                                    .pointerInput(tool, dispW, dispH, inkColor, highlightColor, slider) {
                                        fun norm(o: Offset) = NPoint((o.x / dispW).coerceIn(0f, 1f), (o.y / dispH).coerceIn(0f, 1f))
                                        detectDragGestures(
                                            onDragStart = { start ->
                                                when (tool) {
                                                    MarkupTool.PEN, MarkupTool.HIGHLIGHT -> {
                                                        draftPoints.clear()
                                                        draftPoints += norm(start)
                                                    }
                                                    MarkupTool.ARROW -> draftArrow = norm(start) to norm(start)
                                                    else -> Unit
                                                }
                                            },
                                            onDrag = { change, delta ->
                                                change.consume()
                                                when (tool) {
                                                    MarkupTool.PEN, MarkupTool.HIGHLIGHT -> draftPoints += norm(change.position)
                                                    MarkupTool.ARROW -> draftArrow = draftArrow?.copy(second = norm(change.position))
                                                    MarkupTool.SIGNATURE -> {
                                                        val active = activeSignature
                                                        val sig = active?.let { markups.getOrNull(it) as? Markup.Signature }
                                                        if (active != null && sig != null) {
                                                            markups[active] = sig.copy(
                                                                center = NPoint(
                                                                    (sig.center.x + delta.x / dispW).coerceIn(0f, 1f),
                                                                    (sig.center.y + delta.y / dispH).coerceIn(0f, 1f)
                                                                )
                                                            )
                                                        }
                                                    }
                                                    MarkupTool.TEXT -> Unit
                                                }
                                            },
                                            onDragEnd = {
                                                when (tool) {
                                                    MarkupTool.PEN, MarkupTool.HIGHLIGHT -> {
                                                        if (draftPoints.isNotEmpty()) {
                                                            commitMarkup(
                                                                Markup.Ink(
                                                                    draftPoints.toList(), currentColor, sizeFor(tool, slider),
                                                                    tool == MarkupTool.HIGHLIGHT
                                                                )
                                                            )
                                                        }
                                                        draftPoints.clear()
                                                    }
                                                    MarkupTool.ARROW -> {
                                                        draftArrow?.let { (a, b) ->
                                                            if (MarkupEngine.isUsableArrow(a, b)) {
                                                                commitMarkup(Markup.Arrow(a, b, currentColor, sizeFor(tool, slider)))
                                                            }
                                                        }
                                                        draftArrow = null
                                                    }
                                                    else -> Unit
                                                }
                                            },
                                            onDragCancel = {
                                                draftPoints.clear()
                                                draftArrow = null
                                            }
                                        )
                                    }
                            ) {
                                drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                                val drafts = buildList {
                                    addAll(markups)
                                    if (draftPoints.isNotEmpty()) {
                                        add(Markup.Ink(draftPoints.toList(), currentColor, sizeFor(tool, slider), tool == MarkupTool.HIGHLIGHT))
                                    }
                                    draftArrow?.let { (a, b) -> add(Markup.Arrow(a, b, currentColor, sizeFor(tool, slider))) }
                                }
                                drawIntoCanvas { c ->
                                    MarkupEngine.draw(c.nativeCanvas, size.width, size.height, drafts) { sigBmp }
                                }
                                val active = activeSignature
                                val sig = active?.let { markups.getOrNull(it) as? Markup.Signature }
                                if (tool == MarkupTool.SIGNATURE && sig != null) {
                                    val r = MarkupEngine.signatureRect(sig, size.width, size.height)
                                    drawRect(
                                        color = Accent,
                                        topLeft = Offset(r[0], r[1]),
                                        size = Size(r[2] - r[0], r[3] - r[1]),
                                        style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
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
                        enabled = markups.isNotEmpty() && previewBitmap != null,
                        onClick = { onApply(markups.toList()) },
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

    textAt?.let { at ->
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { textAt = null },
            title = { Text(stringResource(R.string.text_note_title)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(200) },
                    label = { Text(stringResource(R.string.text_note_label)) },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = text.isNotBlank(),
                    onClick = {
                        commitMarkup(
                            Markup.Note(at, text.trimEnd(), InkColors[inkColor], sizeFor(MarkupTool.TEXT, sliderByTool[MarkupTool.TEXT] ?: 0.35f))
                        )
                        textAt = null
                    }
                ) { Text(stringResource(R.string.add_action)) }
            },
            dismissButton = {
                TextButton(onClick = { textAt = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    if (showPad) {
        SignaturePadDialog(
            onDismiss = { showPad = false },
            onSave = { bmp ->
                showPad = false
                scope.launch {
                    val saved = runCatching { storage.saveSignature(bmp) }.isSuccess
                    if (!saved) return@launch
                    signatureBitmap = bmp
                    val aspect = bmp.height.toFloat() / bmp.width.coerceAtLeast(1)
                    // Signatures already placed use the same file: keep their proportions right
                    for (i in markups.indices) {
                        (markups[i] as? Markup.Signature)?.let { markups[i] = it.copy(aspect = aspect) }
                    }
                    if (activeSignature == null) placeSignature(NPoint(0.5f, 0.8f))
                }
            }
        )
    }
}

@Composable
private fun ToolChip(
    value: MarkupTool,
    selected: MarkupTool,
    icon: ImageVector,
    label: Int,
    onSelect: (MarkupTool) -> Unit
) {
    FilterChip(
        selected = value == selected,
        onClick = { onSelect(value) },
        label = { Text(stringResource(label)) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
        colors = FilterChipDefaults.filterChipColors(
            labelColor = Color.White,
            iconColor = Color.White,
            selectedLabelColor = Color.White,
            selectedLeadingIconColor = Color.White,
            selectedContainerColor = Color(0xFF1E40AF)
        )
    )
}

/** Signature pad: strokes (including single-tap dots) are rendered off the main thread into a cropped PNG. */
@Composable
private fun SignaturePadDialog(
    onDismiss: () -> Unit,
    onSave: (Bitmap) -> Unit
) {
    val strokes = remember { mutableStateListOf<List<NPoint>>() }
    val current = remember { mutableStateListOf<NPoint>() }
    var padSize by remember { mutableStateOf(IntSize.Zero) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.signature_pad_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.signature_pad_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(2.4f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        .pointerInput(Unit) {
                            padSize = size
                            fun norm(o: Offset) = NPoint(
                                (o.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                (o.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            )
                            detectTapGestures { pos -> strokes += listOf(norm(pos)) }
                        }
                        .pointerInput(Unit) {
                            padSize = size
                            fun norm(o: Offset) = NPoint(
                                (o.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                (o.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            )
                            detectDragGestures(
                                onDragStart = {
                                    current.clear()
                                    current += norm(it)
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    current += norm(change.position)
                                },
                                onDragEnd = {
                                    if (current.isNotEmpty()) strokes += current.toList()
                                    current.clear()
                                },
                                onDragCancel = { current.clear() }
                            )
                        }
                ) {
                    val all = strokes + listOf(current.toList())
                    val strokeWidth = 3.dp.toPx()
                    for (s in all) {
                        if (s.size == 1) {
                            drawCircle(
                                color = Color(0xFF111827),
                                radius = strokeWidth / 2f,
                                center = Offset(s[0].x * size.width, s[0].y * size.height)
                            )
                        } else {
                            for (i in 1 until s.size) {
                                drawLine(
                                    color = Color(0xFF111827),
                                    start = Offset(s[i - 1].x * size.width, s[i - 1].y * size.height),
                                    end = Offset(s[i].x * size.width, s[i].y * size.height),
                                    strokeWidth = strokeWidth,
                                    cap = StrokeCap.Round
                                )
                            }
                        }
                    }
                    // Signing line
                    drawLine(
                        color = Color(0xFFCBD5E1),
                        start = Offset(size.width * 0.08f, size.height * 0.78f),
                        end = Offset(size.width * 0.92f, size.height * 0.78f),
                        strokeWidth = 1.dp.toPx()
                    )
                }
                TextButton(enabled = strokes.isNotEmpty() && !saving, onClick = { strokes.clear() }) {
                    Text(stringResource(R.string.clear_all))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = strokes.isNotEmpty() && !saving,
                onClick = {
                    saving = true
                    val snapshot = strokes.toList()
                    val w = padSize.width.toFloat().coerceAtLeast(1f)
                    val h = padSize.height.toFloat().coerceAtLeast(1f)
                    scope.launch {
                        val bmp = withContext(Dispatchers.Default) {
                            runCatching { MarkupEngine.renderSignature(snapshot, w, h) }.getOrNull()
                        }
                        saving = false
                        if (bmp != null) onSave(bmp) else onDismiss()
                    }
                }
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
