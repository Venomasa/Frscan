package com.frscan.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.frscan.app.R
import com.frscan.app.engine.PageText

private sealed interface TextState {
    data object Reading : TextState
    data class Done(val text: String) : TextState
    data object Failed : TextState
}

/**
 * Shows the text recognised on a page, selectable, with Copy and Share. [key] identifies the page
 * version so the dialog reads again when the page changes; [read] runs the recognition.
 */
@Composable
fun PageTextDialog(
    key: Any,
    read: suspend () -> PageText?,
    onDismiss: () -> Unit,
    onCopied: () -> Unit
) {
    val context = LocalContext.current
    var state by remember(key) { mutableStateOf<TextState>(TextState.Reading) }
    LaunchedEffect(key) {
        state = TextState.Reading
        state = when (val result = runCatching { read() }.getOrNull()) {
            null -> TextState.Failed
            else -> TextState.Done(result.plainText())
        }
    }
    val done = state as? TextState.Done
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.page_text_title)) },
        text = {
            Box(modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 420.dp)) {
                when (val s = state) {
                    TextState.Reading -> Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(32.dp))
                        Text(
                            stringResource(R.string.reading_text),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextState.Failed -> Text(
                        stringResource(R.string.page_text_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    is TextState.Done -> if (s.text.isBlank()) {
                        Text(
                            stringResource(R.string.page_text_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        SelectionContainer {
                            Text(
                                text = s.text,
                                // Each paragraph takes the direction of its own text, so Arabic
                                // lines sit on the right even when the app is in English
                                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                                textAlign = TextAlign.Start,
                                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = done != null && done.text.isNotBlank(),
                onClick = {
                    done?.let {
                        copyToClipboard(context, it.text)
                        onCopied()
                    }
                }
            ) { Text(stringResource(R.string.copy_text)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
                TextButton(
                    enabled = done != null && done.text.isNotBlank(),
                    onClick = { done?.let { shareText(context, it.text) } }
                ) { Text(stringResource(R.string.share_action)) }
            }
        }
    )
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.page_text_title), text))
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching {
        context.startActivity(Intent.createChooser(send, context.getString(R.string.share_action)))
    }
}
