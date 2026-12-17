package com.frscan.app.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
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
    val expectedSha256: String? = null,
    val assetName: String? = null
)

sealed interface UpdateCheckOutcome {
    data class Available(val info: AppUpdateInfo, val etag: String? = null) : UpdateCheckOutcome
    data class UpToDate(val etag: String? = null) : UpdateCheckOutcome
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

    private const val MAX_JSON_BYTES = 512 * 1024
    private const val MIN_APK_BYTES = 200_000L

    private val SHA256_REGEX = Regex(
        pattern = """sha-?256\s*:\s*`?([0-9a-fA-F]{64})`?""",
        option = RegexOption.IGNORE_CASE
    )

    internal fun extractSha256(body: String, assetName: String? = null): String? {
        if (!assetName.isNullOrBlank()) {
            val escaped = Regex.escape(assetName)
            val perAsset = Regex(
                pattern = """$escaped[^\r\n]{0,64}?([0-9a-fA-F]{64})""",
                option = RegexOption.IGNORE_CASE
            ).find(body)?.groupValues?.getOrNull(1)
            if (perAsset != null) return perAsset.lowercase()
        }
        return SHA256_REGEX.find(body)?.groupValues?.getOrNull(1)?.lowercase()
    }

    /**
     * Only GitHub HTTPS origins are accepted for release metadata, web links, and APK downloads
     * (including GitHub's signed CDN redirects on `*.githubusercontent.com`).
     */
    internal fun isAllowedHttpsUrl(rawUrl: String): Boolean {
        val parsed = runCatching { URL(rawUrl) }.getOrNull() ?: return false
        if (!parsed.protocol.equals("https", ignoreCase = true)) return false
        val host = parsed.host?.lowercase()?.trimEnd('.') ?: return false
        if (host.isEmpty()) return false
        return host == "github.com" ||
            host == "api.github.com" ||
            host.endsWith(".github.com") ||
            host == "githubusercontent.com" ||
            host.endsWith(".githubusercontent.com")
    }

    /** Safe single-segment filename for caching an update APK inside [exportsCacheDir]. */
    internal fun safeApkFileName(displayVersion: String, assetName: String? = null): String {
        val raw = assetName?.takeIf { it.endsWith(".apk", ignoreCase = true) }
            ?: "Frscan-$displayVersion.apk"
        val cleaned = raw.replace(Regex("[^0-9A-Za-z._-]"), "_")
            .replace("..", "_")
            .trim('.', '_')
        return if (cleaned.endsWith(".apk", ignoreCase = true) && cleaned.length > 4) cleaned
        else "Frscan-update.apk"
    }

    private fun JSONObject.optCleanString(key: String, fallback: String = ""): String {
        return if (isNull(key)) fallback else optString(key, fallback)
    }

    internal data class SelectedAsset(
        val name: String,
        val url: String,
        val sizeBytes: Long
    )

    /**
     * Picks the best APK asset from a GitHub Release [assets] array: prefers an ABI-specific APK
     * matching [supportedAbis] in preference order (e.g. `arm64-v8a`), falling back to a universal
     * `.apk` (one without another ABI tag in its filename).
     */
    internal fun selectApkAsset(assets: JSONArray?, supportedAbis: List<String>): SelectedAsset? {
        if (assets == null) return null
        val knownAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        val candidates = ArrayList<SelectedAsset>()
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val assetName = asset.optCleanString("name", "")
            if (!assetName.endsWith(".apk", ignoreCase = true)) continue
            val url = asset.optCleanString("browser_download_url", "").ifBlank { null } ?: continue
            if (!isAllowedHttpsUrl(url)) continue
            candidates += SelectedAsset(assetName, url, asset.optLong("size", 0L))
        }
        if (candidates.isEmpty()) return null

        for (abi in supportedAbis) {
            val exact = candidates.firstOrNull { it.name.contains(abi, ignoreCase = true) }
            if (exact != null) return exact
        }
        val universal = candidates.firstOrNull { c ->
            knownAbis.none { abi -> c.name.contains(abi, ignoreCase = true) }
        }
        return universal ?: candidates.first()
    }

    /**
     * Pure JSON parser (unit-tested): returns [AppUpdateInfo] only when the GitHub release
     * is non-draft, non-prerelease, and strictly newer than [currentVersion] by SemVer.
     */
    fun parseReleaseJson(
        jsonText: String,
        currentVersion: String,
        supportedAbis: List<String> = defaultSupportedAbis()
    ): AppUpdateInfo? {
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
        val rawHtmlUrl = obj.optCleanString("html_url", REPO_RELEASES_WEB_URL)
            .ifBlank { REPO_RELEASES_WEB_URL }
        val htmlUrl = if (isAllowedHttpsUrl(rawHtmlUrl)) rawHtmlUrl else REPO_RELEASES_WEB_URL
        val body = obj.optCleanString("body", "")

        val selected = selectApkAsset(obj.optJSONArray("assets"), supportedAbis)

        return AppUpdateInfo(
            versionTag = tag,
            displayVersion = displayVersion,
            releaseName = name,
            publishedAt = publishedAt,
            htmlUrl = htmlUrl,
            apkDownloadUrl = selected?.url,
            apkSizeBytes = selected?.sizeBytes ?: 0L,
            notes = ReleaseNotesParser.parse(body),
            expectedSha256 = extractSha256(body, selected?.name),
            assetName = selected?.name
        )
    }

    private fun defaultSupportedAbis(): List<String> =
        runCatching { Build.SUPPORTED_ABIS?.toList().orEmpty() }.getOrDefault(emptyList())

    suspend fun checkForUpdateDetailed(
        currentVersion: String,
        cachedEtag: String? = null
    ): UpdateCheckOutcome = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(REPO_LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 15000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Frscan-Android")
                if (!cachedEtag.isNullOrBlank()) {
                    setRequestProperty("If-None-Match", cachedEtag)
                }
            }
            try {
                currentCoroutineContext().ensureActive()
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    return@withContext UpdateCheckOutcome.UpToDate(etag = cachedEtag)
                }
                if (code !in 200..299) return@withContext UpdateCheckOutcome.Failed(httpCode = code)
                val etag = conn.getHeaderField("ETag")
                val json = conn.inputStream.use { readLimitedUtf8(it, MAX_JSON_BYTES) }
                    ?: return@withContext UpdateCheckOutcome.Failed(httpCode = code)
                val update = parseReleaseJson(json, currentVersion)
                if (update != null) {
                    UpdateCheckOutcome.Available(update, etag = etag)
                } else {
                    UpdateCheckOutcome.UpToDate(etag = etag)
                }
            } finally {
                conn.disconnect()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            UpdateCheckOutcome.Failed()
        }
    }

    private fun readLimitedUtf8(input: java.io.InputStream, maxBytes: Int): String? {
        val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val buf = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    suspend fun checkForUpdate(currentVersion: String): AppUpdateInfo? {
        return when (val outcome = checkForUpdateDetailed(currentVersion)) {
            is UpdateCheckOutcome.Available -> outcome.info
            else -> null
        }
    }

    /** Computes lowercase hex SHA-256 of [file] in streaming O(1) RAM. */
    fun computeFileSha256(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /**
     * Verifies an APK on disk before handing it to Android Package Installer: checks size, ZIP
     * magic, SHA-256 (when provided), matching `applicationId`, and matching signing certificate.
     */
    suspend fun verifyApkFile(
        context: Context,
        apkFile: File,
        expectedSizeBytes: Long = 0L,
        expectedSha256: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (!apkFile.isFile || apkFile.length() < MIN_APK_BYTES) return@withContext false
        if (expectedSizeBytes > 0L && apkFile.length() != expectedSizeBytes) return@withContext false
        val magic = ByteArray(2)
        val readMagic = runCatching { FileInputStream(apkFile).use { it.read(magic) } }.getOrDefault(0)
        if (readMagic != 2 || magic[0] != 0x50.toByte() || magic[1] != 0x4B.toByte()) return@withContext false

        if (!expectedSha256.isNullOrBlank()) {
            val actual = computeFileSha256(apkFile) ?: return@withContext false
            if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) return@withContext false
        }
        matchesInstalledPackageAndSigner(context, apkFile)
    }

    @Suppress("DEPRECATION")
    private fun matchesInstalledPackageAndSigner(context: Context, apkFile: File): Boolean = runCatching {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return@runCatching false
        if (archiveInfo.packageName != context.packageName) return@runCatching false
        val installedInfo = pm.getPackageInfo(context.packageName, flags)
        val archiveSigs = signerHashes(archiveInfo)
        val installedSigs = signerHashes(installedInfo)
        archiveSigs.isNotEmpty() && archiveSigs == installedSigs
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun signerHashes(info: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            info.signatures
        } ?: return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { s ->
            md.reset()
            md.digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    /** Removes stale downloaded `Frscan*.apk` / `.part` files other than [keepFile]. */
    fun cleanStaleApks(dir: File, keepFile: File? = null) {
        dir.listFiles()?.forEach { f ->
            if (f.isFile &&
                (f.name.endsWith(".apk", ignoreCase = true) || f.name.endsWith(".apk.part", ignoreCase = true)) &&
                (keepFile == null || f.canonicalPath != keepFile.canonicalPath)
            ) {
                f.delete()
            }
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
            cleanStaleApks(destFile.parentFile!!, keepFile = null)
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
            val cancelHook = currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion { cause ->
                if (cause is CancellationException) runCatching { activeConn.disconnect() }
            }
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

                // Verify APK integrity: minimum size, exact byte length, PK ZIP magic, SHA-256
                if (!partFile.exists() || partFile.length() < MIN_APK_BYTES) {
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
                cancelHook?.dispose()
                activeConn.disconnect()
            }
        } catch (ce: CancellationException) {
            partFile.delete()
            destFile.delete()
            throw ce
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
