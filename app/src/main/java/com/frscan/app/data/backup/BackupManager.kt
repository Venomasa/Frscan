package com.frscan.app.data.backup

import androidx.room.withTransaction
import com.frscan.app.data.db.DocumentEntity
import com.frscan.app.data.db.DocumentTagCrossRef
import com.frscan.app.data.db.FolderEntity
import com.frscan.app.data.db.FrscanDatabase
import com.frscan.app.data.db.PageEntity
import com.frscan.app.data.db.PageOcrEntity
import com.frscan.app.data.db.TagEntity
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.ArabicSearchNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupSummary(val documents: Int, val pages: Int, val bytes: Long)
data class RestoreSummary(val documents: Int, val pages: Int)

class BackupFormatException(message: String) : IOException(message)

/**
 * Writes every document (folders, tags, pages, OCR index, kept originals, imported PDFs, and
 * optional saved signature) into one ZIP file — optionally wrapped in chunked AES-256-GCM via
 * [BackupCrypto] — and restores such a file by staging and verifying every entry before adding
 * documents next to the existing ones (nothing is overwritten).
 */
class BackupManager(
    private val db: FrscanDatabase,
    private val storage: ScanFileStorage
) {
    companion object {
        const val FORMAT = "frscan-backup"
        const val FORMAT_VERSION = 2
        const val MANIFEST = "manifest.json"
        const val SIGNATURE_ENTRY = "signature.png"

        private const val MAX_MANIFEST_BYTES = 16L * 1024L * 1024L
        private const val MAX_ENTRY_BYTES = 100L * 1024L * 1024L
        private const val MAX_TOTAL_BYTES = 4L * 1024L * 1024L * 1024L

        private val SAFE_ENTRY_REGEX = Regex("^(files/[0-9]+\\.jpg|pdf/[0-9]+\\.pdf)$")

        /** Entry names written by this app: manifest, signature, "files/<n>.jpg", or "pdf/<n>.pdf" (pure, unit-tested). */
        fun isSafeEntryName(name: String): Boolean =
            name == MANIFEST || name == SIGNATURE_ENTRY || SAFE_ENTRY_REGEX.matches(name)
    }

    fun interface Progress {
        fun onProgress(done: Int, total: Int)
    }

    suspend fun exportBackup(
        out: OutputStream,
        appVersion: String,
        password: String? = null,
        progress: Progress? = null
    ): BackupSummary =
        withContext(Dispatchers.IO) {
            val folders = db.folderDao().getAll()
            val docs = db.documentDao().getAllActive()
            val tags = db.tagDao().getAll()
            val crossRefs = db.tagDao().getAllCrossRefs()
            val tagIdsByDoc = crossRefs.groupBy({ it.documentId }, { it.tagId })
            val pagesByDoc = docs.associate { it.id to db.pageDao().getPages(it.id) }
            val ocrByPage = HashMap<Long, PageOcrEntity>()
            docs.forEach { doc ->
                db.pageOcrDao().getForDocument(doc.id).forEach { ocr -> ocrByPage[ocr.pageId] = ocr }
            }

            // Assign entry names; identical paths (e.g. deduplicated original == processed) and
            // shared PDF sources are stored once.
            val pathToEntry = HashMap<String, String>()
            val fileEntries = LinkedHashMap<String, File>()
            val pdfEntries = LinkedHashMap<String, String>()
            var counter = 0
            fun fileEntry(path: String?): String? {
                if (path == null) return null
                pathToEntry[path]?.let { return it }
                val file = File(path)
                if (!file.isFile) return null
                val name = "files/${counter++}.jpg"
                pathToEntry[path] = name
                fileEntries[name] = file
                return name
            }
            fun pdfEntry(path: String?): String? {
                if (path == null) return null
                pdfEntries[path]?.let { return it }
                if (!File(path).isFile) return null
                val name = "pdf/${counter++}.pdf"
                pdfEntries[path] = name
                return name
            }

            val signatureFile = storage.signatureFile.takeIf { it.isFile && it.length() > 0L }

            val manifest = JSONObject()
            manifest.put("format", FORMAT)
            manifest.put("version", FORMAT_VERSION)
            manifest.put("appVersion", appVersion)
            manifest.put("createdAt", System.currentTimeMillis())
            if (signatureFile != null) manifest.put("hasSignature", true)
            manifest.put("folders", JSONArray().apply {
                folders.forEach { f ->
                    put(JSONObject().put("id", f.id).put("name", f.name).put("createdAt", f.createdAt))
                }
            })
            manifest.put("tags", JSONArray().apply {
                tags.forEach { t ->
                    put(
                        JSONObject()
                            .put("id", t.id)
                            .put("name", t.name)
                            .put("colorArgb", t.colorArgb)
                            .put("createdAt", t.createdAt)
                    )
                }
            })
            var pageTotal = 0
            manifest.put("documents", JSONArray().apply {
                docs.forEach { d ->
                    val pages = JSONArray()
                    pagesByDoc[d.id].orEmpty().forEach { p ->
                        val original = fileEntry(p.originalPath)
                        val processed = fileEntry(p.processedPath)
                        val thumb = fileEntry(p.thumbPath)
                        if (original == null || processed == null || thumb == null) return@forEach
                        pageTotal++
                        pages.put(JSONObject().apply {
                            put("filterType", p.filterType)
                            put("rotationDegrees", p.rotationDegrees)
                            put("updatedAt", p.updatedAt)
                            put("original", original)
                            put("processed", processed)
                            put("thumb", thumb)
                            fileEntry(p.sourcePath)?.let { put("source", it) }
                            val pdf = pdfEntry(p.pdfSourcePath)
                            if (pdf != null && p.pdfPageIndex != null) {
                                put("pdf", pdf)
                                put("pdfPageIndex", p.pdfPageIndex)
                            }
                            ocrByPage[p.id]?.rawText?.takeIf { it.isNotBlank() }?.let { put("ocrText", it) }
                        })
                    }
                    put(JSONObject().apply {
                        put("title", d.title)
                        d.folderId?.let { put("folderId", it) }
                        put("createdAt", d.createdAt)
                        put("updatedAt", d.updatedAt)
                        put("isIdCard", d.isIdCard)
                        put("isPinned", d.isPinned)
                        val docTagIds = tagIdsByDoc[d.id].orEmpty()
                        if (docTagIds.isNotEmpty()) {
                            put("tagIds", JSONArray().apply { docTagIds.forEach { put(it) } })
                        }
                        put("pages", pages)
                    })
                }
            })

            val encryptedOut = if (!password.isNullOrEmpty()) {
                BackupCrypto.encryptingOutputStream(out, password)
            } else {
                null
            }
            val targetOut = encryptedOut ?: out

            var written = 0L
            val totalEntries = fileEntries.size + pdfEntries.size + (if (signatureFile != null) 1 else 0)
            var doneEntries = 0
            val zip = ZipOutputStream(targetOut)
            zip.setLevel(Deflater.BEST_SPEED)
            zip.putNextEntry(ZipEntry(MANIFEST))
            val manifestBytes = manifest.toString().toByteArray(Charsets.UTF_8)
            zip.write(manifestBytes)
            zip.closeEntry()
            written += manifestBytes.size

            val buffer = ByteArray(64 * 1024)
            fun writeStoredEntry(name: String, file: File) {
                val crc = CRC32()
                var fileSize = 0L
                file.inputStream().use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        crc.update(buffer, 0, n)
                        fileSize += n
                    }
                }
                val entry = ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = fileSize
                    compressedSize = fileSize
                    this.crc = crc.value
                }
                zip.putNextEntry(entry)
                var remaining = fileSize
                file.inputStream().use { input ->
                    while (remaining > 0L) {
                        val want = minOf(buffer.size.toLong(), remaining).toInt()
                        val n = input.read(buffer, 0, want)
                        if (n < 0) throw IOException("File truncated while writing backup: ${file.name}")
                        zip.write(buffer, 0, n)
                        written += n
                        remaining -= n
                    }
                }
                zip.closeEntry()
                doneEntries++
                progress?.onProgress(doneEntries, totalEntries)
            }

            fun writeDeflatedEntry(name: String, file: File) {
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        zip.write(buffer, 0, n)
                        written += n
                    }
                }
                zip.closeEntry()
                doneEntries++
                progress?.onProgress(doneEntries, totalEntries)
            }

            for ((name, file) in fileEntries) {
                currentCoroutineContext().ensureActive()
                // JPEGs are already compressed: STORED skips wasted deflate CPU and speeds restore.
                writeStoredEntry(name, file)
            }
            for ((path, name) in pdfEntries) {
                currentCoroutineContext().ensureActive()
                writeDeflatedEntry(name, File(path))
            }
            if (signatureFile != null) {
                currentCoroutineContext().ensureActive()
                writeStoredEntry(SIGNATURE_ENTRY, signatureFile)
            }
            zip.finish()
            zip.flush()
            // Emit and flush the final authenticated GCM chunk when encrypted.
            encryptedOut?.close()
            BackupSummary(documents = docs.size, pages = pageTotal, bytes = written)
        }

    suspend fun importBackup(
        input: InputStream,
        password: String? = null,
        progress: Progress? = null
    ): RestoreSummary =
        withContext(Dispatchers.IO) {
            val buffered = BufferedInputStream(input, 64 * 1024)
            buffered.mark(16)
            val peek = ByteArray(5)
            var peekRead = 0
            while (peekRead < peek.size) {
                val n = buffered.read(peek, peekRead, peek.size - peekRead)
                if (n < 0) break
                peekRead += n
            }
            buffered.reset()

            val decryptedStream = if (BackupCrypto.isEncryptedHeader(peek, peekRead)) {
                if (password.isNullOrEmpty()) {
                    throw BackupPasswordRequiredException(wrongPassword = false)
                }
                BackupCrypto.decryptingInputStream(buffered, password)
            } else {
                null
            }

            val zipSource: InputStream = decryptedStream?.buffered(64 * 1024) ?: buffered
            val zip = ZipInputStream(zipSource)
            val first = zip.nextEntry ?: throw BackupFormatException("Empty file")
            if (first.name != MANIFEST) throw BackupFormatException("Not a Frscan backup")
            val manifestBytes = readLimitedBytes(zip, MAX_MANIFEST_BYTES)
            val manifest = runCatching { JSONObject(manifestBytes.toString(Charsets.UTF_8)) }
                .getOrElse { throw BackupFormatException("Damaged manifest") }
            if (manifest.optString("format") != FORMAT) throw BackupFormatException("Not a Frscan backup")
            val version = manifest.optInt("version", 0)
            if (version < 1 || version > FORMAT_VERSION) {
                throw BackupFormatException("Made by a newer version")
            }

            val docsJson = manifest.optJSONArray("documents") ?: JSONArray()
            val foldersJson = manifest.optJSONArray("folders") ?: JSONArray()
            val tagsJson = manifest.optJSONArray("tags") ?: JSONArray()

            // Collect needed entry names up front; a v2 backup may reference one entry for both
            // original and processed when the page was deduplicated.
            val fileKeys = listOf("original", "processed", "thumb", "source")
            val neededFileEntries = HashSet<String>()
            val neededPdfEntries = HashSet<String>()
            for (i in 0 until docsJson.length()) {
                val pages = docsJson.getJSONObject(i).optJSONArray("pages") ?: continue
                for (j in 0 until pages.length()) {
                    val p = pages.getJSONObject(j)
                    for (key in fileKeys) {
                        p.optString(key).takeIf { it.isNotEmpty() }?.let { neededFileEntries += it }
                    }
                    p.optString("pdf").takeIf { it.isNotEmpty() }?.let { neededPdfEntries += it }
                }
            }

            val stageDir = File(storage.cameraTempDir, "restore_${UUID.randomUUID().toString().take(12)}")
            stageDir.mkdirs()

            val stagedFiles = HashMap<String, File>()
            val storedPdfs = HashMap<String, File>()
            val newlyCreatedPdfs = ArrayList<File>()
            var stagedSignature: File? = null
            val seenEntries = HashSet<String>().apply { add(MANIFEST) }

            val createdFolderIds = ArrayList<Long>()
            val createdTagIds = ArrayList<Long>()
            val createdDocIds = ArrayList<Long>()
            val now = System.currentTimeMillis()

            try {
                // Phase 1: Stream, verify, and stage the entire archive BEFORE mutating Room.
                val totalEntries = neededFileEntries.size + neededPdfEntries.size
                var done = 0
                var totalExtracted = manifestBytes.size.toLong()
                val copyBuf = ByteArray(64 * 1024)

                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    if (entry.isDirectory) continue
                    if (!isSafeEntryName(name)) continue
                    if (!seenEntries.add(name)) {
                        throw BackupFormatException("Duplicate entry in backup: $name")
                    }
                    if (name == MANIFEST) continue

                    if (name == SIGNATURE_ENTRY) {
                        val sigFile = File(stageDir, "signature.png")
                        totalExtracted += copyLimited(zip, sigFile, MAX_ENTRY_BYTES, MAX_TOTAL_BYTES - totalExtracted, copyBuf)
                        stagedSignature = sigFile
                    } else if (name.startsWith("pdf/")) {
                        if (name !in neededPdfEntries) continue
                        val temp = File(stageDir, "pdf_${done}_${System.nanoTime()}.pdf")
                        try {
                            totalExtracted += copyLimited(zip, temp, MAX_ENTRY_BYTES, MAX_TOTAL_BYTES - totalExtracted, copyBuf)
                            val (stored, created) = storage.storePdfSource(temp)
                            storedPdfs[name] = stored
                            if (created) newlyCreatedPdfs += stored
                        } finally {
                            temp.delete()
                        }
                        done++
                        progress?.onProgress(done, totalEntries)
                    } else {
                        if (name !in neededFileEntries) continue
                        val staged = File(stageDir, name.replace('/', '_'))
                        totalExtracted += copyLimited(zip, staged, MAX_ENTRY_BYTES, MAX_TOTAL_BYTES - totalExtracted, copyBuf)
                        stagedFiles[name] = staged
                        done++
                        progress?.onProgress(done, totalEntries)
                    }
                }

                // Drain trailing bytes on encrypted streams so the final GCM tag is always authenticated.
                if (decryptedStream != null) {
                    while (zipSource.read(copyBuf) >= 0) {
                        currentCoroutineContext().ensureActive()
                    }
                }

                // Phase 2: Insert folders, tags, documents, move staged files into doc dirs, and insert pages/OCR.
                val folderMap = HashMap<Long, Long>()
                val tagMap = HashMap<Long, Long>()
                val newDocIds = LongArray(docsJson.length())

                db.withTransaction {
                    val existingFolders = db.folderDao().getAll().associateBy { it.name }
                    for (i in 0 until foldersJson.length()) {
                        val f = foldersJson.getJSONObject(i)
                        val name = f.optString("name").trim()
                        if (name.isEmpty()) continue
                        val existingId = existingFolders[name]?.id
                        val id = existingId ?: db.folderDao()
                            .insert(FolderEntity(name = name, createdAt = f.optLong("createdAt", now)))
                            .also { createdFolderIds += it }
                        folderMap[f.optLong("id")] = id
                    }

                    val existingTags = db.tagDao().getAll().associateBy { it.name.lowercase() }
                    for (i in 0 until tagsJson.length()) {
                        val t = tagsJson.getJSONObject(i)
                        val name = t.optString("name").trim()
                        if (name.isEmpty()) continue
                        val existingId = existingTags[name.lowercase()]?.id
                        val id = if (existingId != null) {
                            existingId
                        } else {
                            val inserted = db.tagDao().insert(
                                TagEntity(
                                    name = name,
                                    colorArgb = t.optInt("colorArgb", 0xFF1E40AF.toInt()),
                                    createdAt = t.optLong("createdAt", now)
                                )
                            )
                            if (inserted > 0L) {
                                createdTagIds += inserted
                                inserted
                            } else {
                                db.tagDao().findByName(name)?.id ?: continue
                            }
                        }
                        tagMap[t.optLong("id")] = id
                    }

                    for (i in 0 until docsJson.length()) {
                        val d = docsJson.getJSONObject(i)
                        val id = db.documentDao().insert(
                            DocumentEntity(
                                title = d.optString("title").ifBlank { "Scan" },
                                folderId = if (d.has("folderId")) folderMap[d.optLong("folderId")] else null,
                                createdAt = d.optLong("createdAt", now),
                                updatedAt = d.optLong("updatedAt", now),
                                isIdCard = d.optBoolean("isIdCard", false),
                                isPinned = d.optBoolean("isPinned", false)
                            )
                        )
                        newDocIds[i] = id
                        createdDocIds += id
                    }
                }

                // Track which staged entries have already been moved (for rare cross-doc reuse, copy instead).
                val movedSources = HashMap<String, File>()
                var pageCount = 0
                var docCount = 0

                for (i in 0 until docsJson.length()) {
                    currentCoroutineContext().ensureActive()
                    val docId = newDocIds[i]
                    val docJson = docsJson.getJSONObject(i)
                    val pagesJson = docJson.optJSONArray("pages") ?: JSONArray()
                    val placedInDoc = HashMap<String, File>()

                    fun placeForDoc(entryName: String?, kind: String): File? {
                        if (entryName.isNullOrEmpty()) return null
                        placedInDoc[entryName]?.let { return it }
                        val source = stagedFiles[entryName] ?: return null
                        val target = storage.newPageFile(docId, kind)
                        val alreadyMoved = movedSources[entryName]
                        if (alreadyMoved != null && alreadyMoved.isFile) {
                            alreadyMoved.copyTo(target, overwrite = true)
                        } else if (!source.renameTo(target)) {
                            source.copyTo(target, overwrite = true)
                            source.delete()
                        }
                        if (entryName !in movedSources) movedSources[entryName] = target
                        placedInDoc[entryName] = target
                        return target
                    }

                    val pages = ArrayList<PageEntity>()
                    val pageOcrTexts = ArrayList<String?>()
                    for (j in 0 until pagesJson.length()) {
                        val p = pagesJson.getJSONObject(j)
                        val origKey = p.optString("original")
                        val procKey = p.optString("processed")
                        val thumbKey = p.optString("thumb")
                        val original = placeForDoc(origKey, "orig") ?: continue
                        val processed = if (procKey == origKey) original else (placeForDoc(procKey, "proc") ?: continue)
                        val thumb = placeForDoc(thumbKey, "thumb") ?: continue
                        val source = placeForDoc(p.optString("source").takeIf { it.isNotEmpty() }, "src")
                        val pdf = p.optString("pdf").takeIf { it.isNotEmpty() }?.let { storedPdfs[it] }
                        pages += PageEntity(
                            documentId = docId,
                            pageIndex = pages.size,
                            originalPath = original.absolutePath,
                            processedPath = processed.absolutePath,
                            thumbPath = thumb.absolutePath,
                            filterType = p.optString("filterType", "ORIGINAL"),
                            rotationDegrees = p.optInt("rotationDegrees", 0),
                            updatedAt = p.optLong("updatedAt", now),
                            sourcePath = source?.absolutePath,
                            pdfSourcePath = pdf?.absolutePath,
                            pdfPageIndex = if (pdf != null && p.has("pdfPageIndex")) p.optInt("pdfPageIndex") else null
                        )
                        pageOcrTexts += p.optString("ocrText").takeIf { it.isNotBlank() }
                    }

                    if (pages.isEmpty()) {
                        db.documentDao().deleteById(docId)
                        storage.deleteDocumentFiles(docId)
                    } else {
                        db.withTransaction {
                            val insertedPageIds = db.pageDao().insertAll(pages)
                            val ocrEntries = ArrayList<PageOcrEntity>()
                            for (k in insertedPageIds.indices) {
                                val raw = pageOcrTexts[k] ?: continue
                                ocrEntries += PageOcrEntity(
                                    pageId = insertedPageIds[k],
                                    documentId = docId,
                                    pageUpdatedAt = pages[k].updatedAt,
                                    rawText = raw,
                                    normalizedText = ArabicSearchNormalizer.normalize(raw)
                                )
                            }
                            if (ocrEntries.isNotEmpty()) db.pageOcrDao().upsertAll(ocrEntries)

                            val docTagIds = docJson.optJSONArray("tagIds")
                            if (docTagIds != null) {
                                for (tIdx in 0 until docTagIds.length()) {
                                    val mappedTagId = tagMap[docTagIds.optLong(tIdx)] ?: continue
                                    db.tagDao().addToDocument(DocumentTagCrossRef(docId, mappedTagId))
                                }
                            }
                        }
                        pageCount += pages.size
                        docCount++
                    }
                }

                // Restore saved signature only if the device does not already have one.
                if (stagedSignature != null && stagedSignature.isFile && !storage.signatureFile.exists()) {
                    runCatching {
                        storage.signatureFile.parentFile?.mkdirs()
                        stagedSignature.copyTo(storage.signatureFile, overwrite = false)
                    }
                }

                RestoreSummary(documents = docCount, pages = pageCount)
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    createdDocIds.forEach { id ->
                        runCatching { db.documentDao().deleteById(id) }
                        runCatching { storage.deleteDocumentFiles(id) }
                    }
                    createdTagIds.forEach { id ->
                        runCatching { db.tagDao().deleteById(id) }
                    }
                    createdFolderIds.forEach { id ->
                        runCatching { db.folderDao().deleteById(id) }
                    }
                    newlyCreatedPdfs.forEach { pdf ->
                        runCatching { pdf.delete() }
                    }
                }
                throw t
            } finally {
                withContext(NonCancellable) {
                    runCatching { stageDir.deleteRecursively() }
                }
            }
        }

    private fun readLimitedBytes(input: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw BackupFormatException("Backup manifest exceeds size limit")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun copyLimited(
        input: InputStream,
        target: File,
        maxEntryBytes: Long,
        remainingTotalBytes: Long,
        buffer: ByteArray
    ): Long {
        val limit = minOf(maxEntryBytes, remainingTotalBytes)
        if (limit < 0L) throw BackupFormatException("Backup exceeds total size limit")
        var copied = 0L
        target.outputStream().use { out ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                copied += n
                if (copied > limit) throw BackupFormatException("Backup entry exceeds size limit")
                out.write(buffer, 0, n)
            }
        }
        return copied
    }
}
