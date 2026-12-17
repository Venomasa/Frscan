package com.frscan.app.ui.components

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.frscan.app.R
import com.frscan.app.engine.PageText
import kotlinx.coroutines.CancellationException

private sealed interface TextState {
    data object Reading : TextState
    data class Done(val pageText: PageText, val plain: String, val isTabular: Boolean) : TextState
    data object Failed : TextState
}

/**
 * Shows the text recognised on a page, selectable, with Copy, Copy Table (TSV when tabular),
 * Retry on failure, and Share. Marks copied text as sensitive when App Lock is enabled.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PageTextDialog(
    key: Any,
    sensitive: Boolean = false,
    read: suspend () -> PageText?,
    onDismiss: () -> Unit,
    onCopied: (isTable: Boolean) -> Unit
) {
    val context = LocalContext.current
    var attempt by remember(key) { mutableIntStateOf(0) }
    var state by remember(key) { mutableStateOf<TextState>(TextState.Reading) }

    LaunchedEffect(key, attempt) {
        state = TextState.Reading
        val result = try {
            read()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        state = if (result == null) {
            TextState.Failed
        } else {
            TextState.Done(
                pageText = result,
                plain = result.plainText(),
                isTabular = result.looksTabular()
            )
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
                    TextState.Failed -> Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            stringResource(R.string.page_text_failed),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        TextButton(onClick = { attempt++ }) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                    is TextState.Done -> if (s.plain.isBlank()) {
                        Text(
                            stringResource(R.string.page_text_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                            SelectionContainer {
                                Text(
                                    text = s.plain,
                                    // Each paragraph takes the direction of its own text, so Arabic
                                    // lines sit on the right even when the app is in English
                                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (done != null && done.isTabular) {
                    TextButton(
                        onClick = {
                            copyToClipboard(context, done.pageText.toTableTsv(), sensitive)
                            onCopied(true)
                        }
                    ) { Text(stringResource(R.string.copy_as_table)) }
                }
                TextButton(
                    enabled = done != null && done.plain.isNotBlank(),
                    onClick = {
                        done?.let {
                            copyToClipboard(context, it.plain, sensitive)
                            onCopied(false)
                        }
                    }
                ) { Text(stringResource(R.string.copy_text)) }
            }
        },
        dismissButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
                TextButton(
                    enabled = done != null && done.plain.isNotBlank(),
                    onClick = { done?.let { shareText(context, it.plain) } }
                ) { Text(stringResource(R.string.share_action)) }
            }
        }
    )
}

private fun copyToClipboard(context: Context, text: String, sensitive: Boolean) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(context.getString(R.string.page_text_title), text)
    if (sensitive) {
        val extras = PersistableBundle()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        } else {
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        clip.description.extras = extras
    }
    clipboard.setPrimaryClip(clip)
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
