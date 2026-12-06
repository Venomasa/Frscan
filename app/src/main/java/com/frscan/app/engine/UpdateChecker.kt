package com.frscan.app.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val versionTag: String,
    val displayVersion: String,
    val releaseName: String,
    val publishedAt: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkSizeBytes: Long,
    val notes: ParsedReleaseNotes
)

sealed interface UpdateCheckOutcome {
    data class Available(val info: AppUpdateInfo) : UpdateCheckOutcome
    data object UpToDate : UpdateCheckOutcome
    data object Failed : UpdateCheckOutcome
}

object UpdateChecker {

    const val REPO_LATEST_RELEASE_API =
        "https://api.github.com/repos/Venomasa/Frscan/releases/latest"
    const val REPO_RELEASES_WEB_URL =
        "https://github.com/Venomasa/Frscan/releases"

    /**
     * Pure JSON parser (unit-tested): returns [AppUpdateInfo] only when the GitHub release
     * is non-draft, non-prerelease, and strictly newer than [currentVersion] by SemVer.
     */
    fun parseReleaseJson(jsonText: String, currentVersion: String): AppUpdateInfo? {
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        if (obj.optBoolean("draft", false)) return null
        if (obj.optBoolean("prerelease", false)) return null

        val tag = obj.optString("tag_name", "").trim()
        if (tag.isEmpty() || !SemVer.isNewerVersion(currentVersion, tag)) {
            return null
        }

        val parsedVer = SemVer.parse(tag) ?: return null
        val displayVersion = "${parsedVer.major}.${parsedVer.minor}.${parsedVer.patch}" +
            (parsedVer.preRelease?.let { "-$it" } ?: "")

        val name = obj.optString("name", tag).ifBlank { "Frscan $displayVersion" }
        val publishedAt = obj.optString("published_at", "")
        val htmlUrl = obj.optString("html_url", REPO_RELEASES_WEB_URL).ifBlank { REPO_RELEASES_WEB_URL }
        val body = obj.optString("body", "")

        var apkUrl: String? = null
        var apkSize = 0L
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val assetName = asset.optString("name", "")
                if (assetName.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = asset.optString("browser_download_url", "").ifBlank { null }
                    apkSize = asset.optLong("size", 0L)
                    break
                }
            }
        }

        return AppUpdateInfo(
            versionTag = tag,
            displayVersion = displayVersion,
            releaseName = name,
            publishedAt = publishedAt,
            htmlUrl = htmlUrl,
            apkDownloadUrl = apkUrl,
            apkSizeBytes = apkSize,
            notes = ReleaseNotesParser.parse(body)
        )
    }

    suspend fun checkForUpdateDetailed(currentVersion: String): UpdateCheckOutcome =
        withContext(Dispatchers.IO) {
            try {
                val conn = (URL(REPO_LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5000
                    readTimeout = 7000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "Frscan-Android")
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) return@withContext UpdateCheckOutcome.Failed
                    val json = conn.inputStream.bufferedReader().use { it.readText() }
                    val update = parseReleaseJson(json, currentVersion)
                    if (update != null) {
                        UpdateCheckOutcome.Available(update)
                    } else {
                        UpdateCheckOutcome.UpToDate
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (_: Throwable) {
                UpdateCheckOutcome.Failed
            }
        }

    suspend fun checkForUpdate(currentVersion: String): AppUpdateInfo? {
        return when (val outcome = checkForUpdateDetailed(currentVersion)) {
            is UpdateCheckOutcome.Available -> outcome.info
            else -> null
        }
    }

    suspend fun downloadApk(
        url: String,
        destFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            destFile.parentFile?.mkdirs()
            if (destFile.exists()) destFile.delete()

            var currentUrl = url
            var conn: HttpURLConnection? = null
            var redirects = 0
            while (redirects < 5) {
                val nextConn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 8000
                    readTimeout = 15000
                    setRequestProperty("User-Agent", "Frscan-Android")
                }
                val code = nextConn.responseCode
                if (code in 300..399) {
                    val location = nextConn.getHeaderField("Location")
                    nextConn.disconnect()
                    if (location.isNullOrBlank()) return@withContext false
                    currentUrl = location
                    redirects++
                } else {
                    conn = nextConn
                    break
                }
            }

            val activeConn = conn ?: return@withContext false
            try {
                if (activeConn.responseCode !in 200..299) return@withContext false
                val totalBytes = activeConn.contentLengthLong
                val buffer = ByteArray(16 * 1024)
                var downloaded = 0L

                activeConn.inputStream.use { input ->
                    FileOutputStream(destFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, totalBytes)
                        }
                    }
                }

                // Verify APK is non-trivial and starts with PK ZIP magic header (0x50, 0x4B)
                if (!destFile.exists() || destFile.length() < 200_000L) {
                    destFile.delete()
                    return@withContext false
                }
                val magic = ByteArray(2)
                FileInputStream(destFile).use { it.read(magic) }
                if (magic[0] != 0x50.toByte() || magic[1] != 0x4B.toByte()) {
                    destFile.delete()
                    return@withContext false
                }
                true
            } finally {
                activeConn.disconnect()
            }
        } catch (_: Throwable) {
            destFile.delete()
            false
        }
    }

    /**
     * Launches Android Package Installer for [apkFile], or opens the unknown-sources permission
     * setting on Android 8+ if not yet granted. Returns true if installer was launched directly.
     */
    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            return false
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return true
    }
}
