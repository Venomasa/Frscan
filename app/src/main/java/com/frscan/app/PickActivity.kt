package com.frscan.app

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.frscan.app.data.db.DocumentWithMeta
import com.frscan.app.data.prefs.PdfPageSize
import com.frscan.app.data.prefs.UserPreferences
import com.frscan.app.engine.BiometricLockHelper
import com.frscan.app.engine.CompressionPreset
import com.frscan.app.engine.ExportFormat
import com.frscan.app.engine.ExportOptions
import com.frscan.app.engine.MinimalPdfWriter
import com.frscan.app.engine.PickRequest
import com.frscan.app.engine.ScannerLauncher
import com.frscan.app.data.prefs.LocaleHelper
import com.frscan.app.ui.theme.FrscanTheme
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Lets other apps attach a scan (GET_CONTENT / PICK): scan something new or pick an existing
 * document, and Frscan hands back a PDF or JPEG through its file provider. New scans are kept in
 * the library too. The app lock applies here as well.
 */
class PickActivity : FragmentActivity() {

    private lateinit var request: PickRequest
    private var unlocked by mutableStateOf(false)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        request = PickRequest.parse(
            intent?.type,
            intent?.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList(),
            intent?.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false) == true
        )
        if (!request.acceptsAnything) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        val lockOn = UserPreferences.isBiometricLockEnabledSync(this)
        unlocked = !lockOn || savedInstanceState?.getBoolean(KEY_UNLOCKED, false) == true
        if (lockOn) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        val container = (application as FrscanApp).container
        setContent {
            val prefs by container.prefsState.collectAsState()
            FrscanTheme(themeMode = prefs.themeMode) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (unlocked) {
                        PickScreen(container, request, prefs.defaultPageSize, onCancel = ::cancel, onPicked = ::deliver)
                    } else {
                        LockedPane(onUnlock = ::promptUnlock)
                        LaunchedEffect(Unit) { promptUnlock() }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_UNLOCKED, unlocked)
    }

    private fun promptUnlock() {
        if (!BiometricLockHelper.canAuthenticate(this)) return
        BiometricLockHelper.authenticate(
            activity = this,
            title = getString(R.string.biometric_prompt_title),
            subtitle = getString(R.string.biometric_prompt_subtitle),
            onSuccess = { unlocked = true },
            onError = { }
        )
    }

    private fun cancel() {
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    /**
     * Returns [files] to the calling app with read access granted. They are moved out of the
     * export cache (which edits such as redaction clear) into their own folder, kept for a day.
     */
    private fun deliver(files: List<File>, mimeType: String) {
        val authority = "$packageName.fileprovider"
        val picks = File(cacheDir, PICKS_DIR).apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - PICK_KEEP_MS
        picks.listFiles()?.forEach { if (it.lastModified() < cutoff) it.deleteRecursively() }
        val batch = File(picks, System.currentTimeMillis().toString()).apply { mkdirs() }
        val kept = files.map { f ->
            val target = File(batch, f.name)
            if (!f.renameTo(target)) {
                f.copyTo(target, overwrite = true)
                f.delete()
            }
            target
        }
        val uris = kept.map { FileProvider.getUriForFile(this, authority, it) }
        if (uris.isEmpty()) {
            cancel()
            return
        }
        val result = Intent().apply {
            setDataAndType(uris.first(), mimeType)
            val clip = ClipData.newUri(contentResolver, kept.first().name, uris.first())
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    companion object {
        private const val KEY_UNLOCKED = "pick_unlocked"
        private const val PICKS_DIR = "picks"
        private const val PICK_KEEP_MS = 24L * 60 * 60 * 1000
    }
}

@Composable
private fun LockedPane(onUnlock: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.biometric_prompt_title), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.biometric_locked_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onUnlock) { Text(stringResource(R.string.biometric_unlock_button)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickScreen(
    container: AppContainer,
    request: PickRequest,
    defaultPageSize: PdfPageSize,
    onCancel: () -> Unit,
    onPicked: (List<File>, String) -> Unit
) {
    val context = LocalContext.current
    val activity = context as Activity
    val scope = rememberCoroutineScope()
    val documents by remember { container.repository.observeDocuments(null, "") }.collectAsState(initial = null)
    var formatName by rememberSaveable { mutableStateOf(request.defaultFormat!!.name) }
    val format = ExportFormat.valueOf(formatName)
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun export(docId: Long, title: String) {
        if (working) return
        working = true
        error = null
        scope.launch {
            runCatching {
                val pages = container.repository.getPages(docId)
                require(pages.isNotEmpty())
                val wanted = if (format == ExportFormat.JPG && !request.allowMultiple) pages.take(1) else pages
                val result = container.exportEngine.exportDocument(
                    title,
                    wanted,
                    ExportOptions(
                        format = format,
                        pageSizing = if (defaultPageSize == PdfPageSize.AUTO) MinimalPdfWriter.PageSizing.AUTO else MinimalPdfWriter.PageSizing.A4,
                        preset = CompressionPreset.BALANCED
                    )
                )
                result.files.take(request.filesToReturn(result.files.size)) to result.mimeType
            }.onSuccess { (files, mime) ->
                onPicked(files, mime)
            }.onFailure {
                error = context.getString(R.string.export_failed)
            }
            working = false
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uris: List<Uri> = GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pages?.map { it.imageUri }.orEmpty()
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        working = true
        scope.launch {
            val prefs = container.prefsState.value
            val fallback = context.getString(
                R.string.default_scan_title,
                java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault()).format(Date())
            )
            val title = container.repository.newDocumentTitle(prefs.nameTemplate, fallback)
            val outcome = runCatching {
                container.repository.createDocumentFromUris(
                    title = title,
                    uris = uris,
                    applyExif = false,
                    detectOrientation = prefs.autoFixOrientation
                )
            }.getOrNull()
            working = false
            if (outcome == null) error = context.getString(R.string.scan_failed) else export(outcome.docId, title)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onCancel, enabled = !working) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cancel))
                    }
                },
                title = { Text(stringResource(R.string.pick_title)) }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        error = null
                        ScannerLauncher.launchMlKitScanner(
                            activity = activity,
                            onIntentReady = { sender -> scanLauncher.launch(IntentSenderRequest.Builder(sender).build()) },
                            onUnavailable = { error = context.getString(R.string.pick_scanner_unavailable) }
                        )
                    }
                ) {
                    Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.pick_scan_new))
                }
                if (request.acceptsPdf && request.acceptsJpeg) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.format_label), style = MaterialTheme.typography.labelLarge)
                        FilterChip(
                            selected = format == ExportFormat.PDF,
                            enabled = !working,
                            onClick = { formatName = ExportFormat.PDF.name },
                            label = { Text(stringResource(R.string.format_pdf)) }
                        )
                        FilterChip(
                            selected = format == ExportFormat.JPG,
                            enabled = !working,
                            onClick = { formatName = ExportFormat.JPG.name },
                            label = { Text(stringResource(R.string.format_jpg)) }
                        )
                    }
                }
                if (format == ExportFormat.JPG && !request.allowMultiple) {
                    Text(
                        stringResource(R.string.pick_first_page_only),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (working) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.exporting), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
                Text(stringResource(R.string.pick_existing), style = MaterialTheme.typography.labelLarge)
            }
            HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
            val docs = documents
            when {
                docs == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                docs.isEmpty() -> Text(
                    stringResource(R.string.pick_no_documents),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
                else -> LazyColumn(contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(docs, key = { it.id }) { doc ->
                        PickRow(doc, enabled = !working && doc.pageCount > 0) { export(doc.id, doc.title) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickRow(doc: DocumentWithMeta, enabled: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp, 64.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            val thumb = doc.coverThumbPath
            if (thumb != null) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(File(thumb))
                        .memoryCacheKey("${thumb}_${doc.coverUpdatedAt}")
                        .diskCacheKey("${thumb}_${doc.coverUpdatedAt}")
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(Icons.Default.Description, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(doc.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                pluralStringResource(R.plurals.pages_count, doc.pageCount, doc.pageCount) + "  " +
                    DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(doc.updatedAt)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
