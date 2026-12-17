package com.frscan.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.frscan.app.R
import com.frscan.app.engine.DewarpField
import com.frscan.app.engine.PageFlattener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface FlattenState {
    data object Working : FlattenState
    data object NoText : FlattenState
    data object AlreadyFlat : FlattenState
    data class Ready(val field: DewarpField, val width: Int, val result: Bitmap) : FlattenState
}

/**
 * Flatten curved pages: finds the text lines, bends them straight, and shows the page before
 * and after so the change is only applied when it looks right.
 */
@Composable
fun FlattenDialog(
    imagePath: String,
    rotationDegrees: Int,
    onDismiss: () -> Unit,
    onApply: (field: DewarpField, fieldWidth: Int) -> Unit
) {
    val preview = rememberDecodedPreviewBitmap(imagePath, rotationDegrees)
    val previewBitmap = preview.bitmap
    var state by remember(previewBitmap, preview.isLoading) {
        mutableStateOf<FlattenState>(
            if (!preview.isLoading && previewBitmap == null) FlattenState.NoText else FlattenState.Working
        )
    }
    var showAfter by remember { mutableStateOf(true) }

    DisposableEffect(state) {
        val readyResult = (state as? FlattenState.Ready)?.result
        onDispose {
            if (readyResult != null && !readyResult.isRecycled) readyResult.recycle()
        }
    }

    LaunchedEffect(previewBitmap, preview.isLoading) {
        if (!preview.isLoading && previewBitmap == null) {
            state = FlattenState.NoText
            return@LaunchedEffect
        }
        val bmp = previewBitmap ?: return@LaunchedEffect
        state = withContext(Dispatchers.Default) {
            runCatching {
                val est = PageFlattener.estimate(bmp)
                when {
                    est == null -> FlattenState.NoText
                    PageFlattener.isFlat(est.field, bmp.width, bmp.height) -> FlattenState.AlreadyFlat
                    else -> FlattenState.Ready(est.field, bmp.width, PageFlattener.apply(bmp, est.field))
                }
            }.getOrDefault(FlattenState.NoText)
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.flatten), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.flatten_instruction),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val ready = state as? FlattenState.Ready
                if (ready != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !showAfter, onClick = { showAfter = false }, label = { Text(stringResource(R.string.before)) })
                        FilterChip(selected = showAfter, onClick = { showAfter = true }, label = { Text(stringResource(R.string.after)) })
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color(0xFF0F131A)),
                    contentAlignment = Alignment.Center
                ) {
                    val shown = if (ready != null && showAfter) ready.result else previewBitmap
                    if (shown != null && !shown.isRecycled) {
                        val imageBitmap = remember(shown) { shown.asImageBitmap() }
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    when (state) {
                        FlattenState.Working -> CircularProgressIndicator()
                        FlattenState.NoText -> StatusBadge(stringResource(R.string.flatten_no_text))
                        FlattenState.AlreadyFlat -> StatusBadge(stringResource(R.string.flatten_already_flat))
                        is FlattenState.Ready -> Unit
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.cancel))
                    }
                    Button(
                        enabled = ready != null,
                        onClick = { ready?.let { onApply(it.field, it.width) } },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.apply))
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.padding(24.dp)
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
    }
}
