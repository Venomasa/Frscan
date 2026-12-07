package com.frscan.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.frscan.app.BuildConfig
import com.frscan.app.R
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.AppUpdateInfo
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.ReleaseNoteSection
import com.frscan.app.engine.ReleaseSectionKind
import com.frscan.app.engine.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun UpdateScreen(
    update: AppUpdateInfo,
    storage: ScanFileStorage,
    onSnoozeAndClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isDownloading by remember { mutableStateOf(false) }
    var downloadedBytes by remember { mutableLongStateOf(0L) }
    var totalBytes by remember { mutableLongStateOf(update.apkSizeBytes) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    val destApkFile = remember(update.versionTag) {
        File(storage.exportsCacheDir, "Frscan-${update.displayVersion}.apk")
    }
    var cachedApkFile by remember(update.versionTag) {
        val validExisting = destApkFile.takeIf {
            it.exists() && it.length() >= 200_000L &&
                (update.apkSizeBytes <= 0L || it.length() == update.apkSizeBytes)
        }
        mutableStateOf(validExisting)
    }

    BackHandler(enabled = true) {
        if (!isDownloading) {
            onSnoozeAndClose()
        }
    }

    fun openGitHubRelease() {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.htmlUrl)))
        }
    }

    fun startUpdateFlow() {
        val existing = cachedApkFile
        val sizeMatches = existing != null && existing.exists() && existing.length() >= 200_000L &&
            (update.apkSizeBytes <= 0L || existing.length() == update.apkSizeBytes)
        if (sizeMatches) {
            val launched = UpdateChecker.launchApkInstaller(context, existing!!)
            if (!launched) {
                isError = false
                statusMessage = context.getString(R.string.update_allow_install)
            }
            return
        }

        val url = update.apkDownloadUrl
        if (url == null) {
            openGitHubRelease()
            return
        }

        scope.launch {
            isDownloading = true
            isError = false
            statusMessage = null
            downloadedBytes = 0L
            totalBytes = update.apkSizeBytes

            var lastReportedBytes = 0L
            val ok = UpdateChecker.downloadApk(
                url = url,
                destFile = destApkFile,
                expectedSizeBytes = update.apkSizeBytes,
                expectedSha256 = update.expectedSha256
            ) { dl, tot ->
                if (dl - lastReportedBytes >= 64 * 1024 || (tot > 0L && dl >= tot)) {
                    lastReportedBytes = dl
                    scope.launch(Dispatchers.Main.immediate) {
                        downloadedBytes = dl
                        if (tot > 0) totalBytes = tot
                    }
                }
            }
            isDownloading = false

            if (ok) {
                cachedApkFile = destApkFile
                val launched = UpdateChecker.launchApkInstaller(context, destApkFile)
                if (!launched) {
                    isError = false
                    statusMessage = context.getString(R.string.update_allow_install)
                }
            } else {
                cachedApkFile = null
                isError = true
                statusMessage = context.getString(R.string.update_download_failed)
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Scrollable header + release notes
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // App Logo Emblem
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFF1E40AF)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_foreground),
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier.size(68.dp)
                    )
                }

                Spacer(Modifier.height(14.dp))

                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.update_available_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )

                Spacer(Modifier.height(14.dp))

                // Version transition + APK size pills
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "v${update.displayVersion}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    if (update.apkSizeBytes > 0L) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Text(
                                text = PdfExportEngine.formatBytes(update.apkSizeBytes),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                if (!update.notes.summary.isNullOrBlank()) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = update.notes.summary,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                if (update.notes.sections.isNotEmpty()) {
                    Spacer(Modifier.height(22.dp))
                    Text(
                        text = stringResource(R.string.update_whats_new),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        update.notes.sections.forEach { section ->
                            ReleaseSectionCard(section = section)
                        }
                    }
                }
            }

            // Pinned bottom action area
            Surface(
                tonalElevation = 2.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isDownloading) {
                        val dlText = PdfExportEngine.formatBytes(downloadedBytes)
                        val progressText = if (totalBytes > 0L) {
                            stringResource(
                                R.string.update_downloading,
                                dlText,
                                PdfExportEngine.formatBytes(totalBytes)
                            )
                        } else {
                            stringResource(R.string.update_downloading_unknown, dlText)
                        }
                        Text(
                            text = progressText,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }

                    if (statusMessage != null) {
                        Text(
                            text = statusMessage!!,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isError) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.primary
                        )
                    }

                    Button(
                        onClick = { startUpdateFlow() },
                        enabled = !isDownloading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SystemUpdate,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.update_now))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            onClick = onSnoozeAndClose,
                            enabled = !isDownloading,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.update_later))
                        }

                        OutlinedButton(
                            onClick = { openGitHubRelease() },
                            enabled = !isDownloading,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.update_view_github))
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReleaseSectionCard(section: ReleaseNoteSection) {
    val icon = when (section.kind) {
        ReleaseSectionKind.ADDED -> Icons.Default.AddCircleOutline
        ReleaseSectionKind.IMPROVED -> Icons.Default.Tune
        ReleaseSectionKind.FIXED -> Icons.Default.CheckCircleOutline
        ReleaseSectionKind.GENERAL -> Icons.Default.Info
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = section.title,
                    style = MaterialTheme.typography.titleMedium
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            section.items.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = "•",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = item,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}
