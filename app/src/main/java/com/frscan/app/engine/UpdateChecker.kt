package com.frscan.app.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class AppUpdateInfo(
    val versionTag: String,
    val displayVersion: String,
    val releaseName: String,
    val publishedAt: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkSizeBytes: Long,
    val notes: ParsedReleaseNotes,
    val expectedSha256: String? = null
)

sealed interface UpdateCheckOutcome {
    data class Available(val info: AppUpdateInfo) : UpdateCheckOutcome
    data object UpToDate : UpdateCheckOutcome
    /**
     * The check did not finish. [httpCode] is null when GitHub could not be reached at all
     * (offline, DNS, timeout) and holds the status when GitHub answered with an error
     * (rate limit, outage), so the message never blames a working connection.
     */
    data class Failed(val httpCode: Int? = null) : UpdateCheckOutcome {
        val reachedServer: Boolean get() = httpCode != null
    }
}

object UpdateChecker {

    const val REPO_LATEST_RELEASE_API =
        "https://api.github.com/repos/Venomasa/Frscan/releases/latest"
    const val REPO_RELEASES_WEB_URL =
        "https://github.com/Venomasa/Frscan/releases"

    private val SHA256_REGEX = Regex(
        pattern = """sha-?256\s*:\s*`?([0-9a-fA-F]{64})`?""",
        option = RegexOption.IGNORE_CASE
    )

    internal fun extractSha256(body: String): String? {
        return SHA256_REGEX.find(body)?.groupValues?.getOrNull(1)?.lowercase()
    }

    internal fun isAllowedHttpsUrl(rawUrl: String): Boolean {
        val parsed = runCatching { URL(rawUrl) }.getOrNull() ?: return false
        return parsed.protocol.equals("https", ignoreCase = true) && !parsed.host.isNullOrBlank()
    }

    private fun JSONObject.optCleanString(key: String, fallback: String = ""): String {
        return if (isNull(key)) fallback else optString(key, fallback)
    }

    /**
     * Pure JSON parser (unit-tested): returns [AppUpdateInfo] only when the GitHub release
     * is non-draft, non-prerelease, and strictly newer than [currentVersion] by SemVer.
     */
    fun parseReleaseJson(jsonText: String, currentVersion: String): AppUpdateInfo? {
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        if (obj.optBoolean("draft", false)) return null
        if (obj.optBoolean("prerelease", false)) return null

        val tag = obj.optCleanString("tag_name", "").trim()
        if (tag.isEmpty() || !SemVer.isNewerVersion(currentVersion, tag)) {
            return null
        }

        val parsedVer = SemVer.parse(tag) ?: return null
        val displayVersion = "${parsedVer.major}.${parsedVer.minor}.${parsedVer.patch}" +
            (parsedVer.preRelease?.let { "-$it" } ?: "")

        val name = obj.optCleanString("name", tag).ifBlank { "Frscan $displayVersion" }
        val publishedAt = obj.optCleanString("published_at", "")
        val htmlUrl = obj.optCleanString("html_url", REPO_RELEASES_WEB_URL)
            .ifBlank { REPO_RELEASES_WEB_URL }
        val body = obj.optCleanString("body", "")

        var apkUrl: String? = null
        var apkSize = 0L
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val assetName = asset.optCleanString("name", "")
                if (assetName.endsWith(".apk", ignoreCase = true)) {
                    val candidate = asset.optCleanString("browser_download_url", "").ifBlank { null }
                    if (candidate != null && isAllowedHttpsUrl(candidate)) {
                        apkUrl = candidate
                        apkSize = asset.optLong("size", 0L)
                        break
                    }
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
            notes = ReleaseNotesParser.parse(body),
            expectedSha256 = extractSha256(body)
        )
    }

    suspend fun checkForUpdateDetailed(currentVersion: String): UpdateCheckOutcome =
        withContext(Dispatchers.IO) {
            try {
                val conn = (URL(REPO_LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 15000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "Frscan-Android")
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) return@withContext UpdateCheckOutcome.Failed(httpCode = code)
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
                UpdateCheckOutcome.Failed()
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
        expectedSizeBytes: Long = 0L,
        expectedSha256: String? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        try {
            if (!isAllowedHttpsUrl(url)) return@withContext false
            destFile.parentFile?.mkdirs()
            if (partFile.exists()) partFile.delete()
            if (destFile.exists()) destFile.delete()

            var currentUrl = url
            var conn: HttpURLConnection? = null
            var redirects = 0
            while (redirects < 5) {
                currentCoroutineContext().ensureActive()
                if (!isAllowedHttpsUrl(currentUrl)) return@withContext false
                val baseUrl = URL(currentUrl)
                val nextConn = (baseUrl.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 8000
                    readTimeout = 15000
                    setRequestProperty("User-Agent", "Frscan-Android")
                }
                val code = try {
                    nextConn.responseCode
                } catch (t: Throwable) {
                    nextConn.disconnect()
                    throw t
                }
                if (code in 300..399) {
                    val location = nextConn.getHeaderField("Location")
                    nextConn.disconnect()
                    if (location.isNullOrBlank()) return@withContext false
                    val resolved = runCatching { URL(baseUrl, location).toString() }.getOrNull()
                        ?: return@withContext false
                    if (!isAllowedHttpsUrl(resolved)) return@withContext false
                    currentUrl = resolved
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
                val digest = MessageDigest.getInstance("SHA-256")

                activeConn.inputStream.use { input ->
                    FileOutputStream(partFile).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, totalBytes)
                        }
                        output.flush()
                    }
                }

                // Verify APK integrity: minimum size, exact byte length, PK ZIP magic, optional SHA-256
                if (!partFile.exists() || partFile.length() < 200_000L) {
                    partFile.delete()
                    return@withContext false
                }
                if (totalBytes > 0L && (downloaded != totalBytes || partFile.length() != totalBytes)) {
                    partFile.delete()
                    return@withContext false
                }
                if (expectedSizeBytes > 0L && partFile.length() != expectedSizeBytes) {
                    partFile.delete()
                    return@withContext false
                }
                val magic = ByteArray(2)
                FileInputStream(partFile).use { it.read(magic) }
                if (magic[0] != 0x50.toByte() || magic[1] != 0x4B.toByte()) {
                    partFile.delete()
                    return@withContext false
                }
                if (!expectedSha256.isNullOrBlank()) {
                    val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualHex.equals(expectedSha256.trim(), ignoreCase = true)) {
                        partFile.delete()
                        return@withContext false
                    }
                }
                if (!partFile.renameTo(destFile)) {
                    partFile.copyTo(destFile, overwrite = true)
                    partFile.delete()
                }
                true
            } finally {
                activeConn.disconnect()
            }
        } catch (_: Throwable) {
            partFile.delete()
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
            runCatching { context.startActivity(permIntent) }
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
        return runCatching {
            context.startActivity(installIntent)
            true
        }.getOrDefault(false)
    }
}
