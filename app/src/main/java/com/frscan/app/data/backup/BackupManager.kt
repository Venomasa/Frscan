package com.frscan.app.data.backup

import androidx.room.withTransaction
import com.frscan.app.data.db.DocumentEntity
import com.frscan.app.data.db.FolderEntity
import com.frscan.app.data.db.FrscanDatabase
import com.frscan.app.data.db.PageEntity
import com.frscan.app.data.storage.ScanFileStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupSummary(val documents: Int, val pages: Int, val bytes: Long)
data class RestoreSummary(val documents: Int, val pages: Int)

class BackupFormatException(message: String) : IOException(message)

/**
 * Writes every document (folders, pages, kept originals and imported PDFs) into one ZIP file the
 * user saves anywhere, and restores such a file by adding its documents next to the existing ones
 * (nothing is overwritten). The manifest is the first entry so restore can stream the file once.
 */
class BackupManager(
    private val db: FrscanDatabase,
    private val storage: ScanFileStorage
) {
    companion object {
        const val FORMAT = "frscan-backup"
        const val FORMAT_VERSION = 1
        const val MANIFEST = "manifest.json"

        /** Entry names written by this app: "files/<n>.jpg" or "pdf/<n>.pdf" (pure, unit-tested). */
        fun isSafeEntryName(name: String): Boolean =
            name == MANIFEST || Regex("^(files/[0-9]+\\.jpg|pdf/[0-9]+\\.pdf)$").matches(name)
    }

    fun interface Progress {
        fun onProgress(done: Int, total: Int)
    }

    suspend fun exportBackup(out: OutputStream, appVersion: String, progress: Progress? = null): BackupSummary =
        withContext(Dispatchers.IO) {
            val folders = db.folderDao().getAll()
            val docs = db.documentDao().getAllActive()
            val pagesByDoc = docs.associate { it.id to db.pageDao().getPages(it.id) }

            // Assign entry names; a shared PDF source is stored once
            val fileEntries = LinkedHashMap<String, File>()
            val pdfEntries = LinkedHashMap<String, String>()
            var counter = 0
            fun fileEntry(path: String?): String? {
                if (path == null) return null
                val file = File(path)
                if (!file.isFile) return null
                val name = "files/${counter++}.jpg"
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

            val manifest = JSONObject()
            manifest.put("format", FORMAT)
            manifest.put("version", FORMAT_VERSION)
            manifest.put("appVersion", appVersion)
            manifest.put("createdAt", System.currentTimeMillis())
            manifest.put("folders", JSONArray().apply {
                folders.forEach { f ->
                    put(JSONObject().put("id", f.id).put("name", f.name).put("createdAt", f.createdAt))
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
                        })
                    }
                    put(JSONObject().apply {
                        put("title", d.title)
                        d.folderId?.let { put("folderId", it) }
                        put("createdAt", d.createdAt)
                        put("updatedAt", d.updatedAt)
                        put("isIdCard", d.isIdCard)
                        put("isPinned", d.isPinned)
                        put("pages", pages)
                    })
                }
            })

            var written = 0L
            val totalEntries = fileEntries.size + pdfEntries.size
            var doneEntries = 0
            val zip = ZipOutputStream(out)
            zip.setLevel(Deflater.BEST_SPEED)
            zip.putNextEntry(ZipEntry(MANIFEST))
            val manifestBytes = manifest.toString().toByteArray(Charsets.UTF_8)
            zip.write(manifestBytes)
            zip.closeEntry()
            written += manifestBytes.size
            val buffer = ByteArray(64 * 1024)
            fun copyEntry(name: String, file: File) {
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
                copyEntry(name, file)
            }
            for ((path, name) in pdfEntries) {
                currentCoroutineContext().ensureActive()
                copyEntry(name, File(path))
            }
            zip.finish()
            zip.flush()
            BackupSummary(documents = docs.size, pages = pageTotal, bytes = written)
        }

    suspend fun importBackup(input: InputStream, progress: Progress? = null): RestoreSummary =
        withContext(Dispatchers.IO) {
            val zip = ZipInputStream(input.buffered(64 * 1024))
            val first = zip.nextEntry ?: throw BackupFormatException("Empty file")
            if (first.name != MANIFEST) throw BackupFormatException("Not a Frscan backup")
            val manifest = runCatching { JSONObject(zip.readBytes().toString(Charsets.UTF_8)) }
                .getOrElse { throw BackupFormatException("Damaged manifest") }
            if (manifest.optString("format") != FORMAT) throw BackupFormatException("Not a Frscan backup")
            if (manifest.optInt("version", 0) > FORMAT_VERSION) throw BackupFormatException("Made by a newer version")

            val docsJson = manifest.optJSONArray("documents") ?: JSONArray()
            val foldersJson = manifest.optJSONArray("folders") ?: JSONArray()

            // Which document each file entry belongs to, and which entries are PDFs
            // File name prefixes match the app's own (src_ files count as kept originals)
            val kinds = mapOf("original" to "orig", "processed" to "proc", "thumb" to "thumb", "source" to "src")
            val entryOwner = HashMap<String, Pair<Int, String>>()
            for (i in 0 until docsJson.length()) {
                val pages = docsJson.getJSONObject(i).optJSONArray("pages") ?: continue
                for (j in 0 until pages.length()) {
                    val p = pages.getJSONObject(j)
                    kinds.forEach { (key, kind) ->
                        p.optString(key).takeIf { it.isNotEmpty() }?.let { entryOwner[it] = i to kind }
                    }
                }
            }

            val now = System.currentTimeMillis()
            val createdDocIds = ArrayList<Long>()
            val newDocIds = LongArray(docsJson.length())
            val writtenFiles = HashMap<String, File>()
            val storedPdfs = HashMap<String, File>()
            try {
                // Folders are matched by name, documents are always added as new ones
                val folderMap = HashMap<Long, Long>()
                db.withTransaction {
                    val existing = db.folderDao().getAll().associateBy { it.name }
                    for (i in 0 until foldersJson.length()) {
                        val f = foldersJson.getJSONObject(i)
                        val name = f.optString("name").trim()
                        if (name.isEmpty()) continue
                        val id = existing[name]?.id
                            ?: db.folderDao().insert(FolderEntity(name = name, createdAt = f.optLong("createdAt", now)))
                        folderMap[f.optLong("id")] = id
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

                val totalEntries = entryOwner.size
                var done = 0
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    if (entry.isDirectory || !isSafeEntryName(name) || name == MANIFEST) continue
                    if (name.startsWith("pdf/")) {
                        val temp = File(storage.cameraTempDir, "restore_${System.nanoTime()}.pdf")
                        try {
                            temp.outputStream().use { zip.copyTo(it) }
                            storedPdfs[name] = storage.storePdfSource(temp).first
                        } finally {
                            temp.delete()
                        }
                    } else {
                        val (owner, kind) = entryOwner[name] ?: continue
                        val target = storage.newPageFile(newDocIds[owner], kind)
                        target.outputStream().use { zip.copyTo(it) }
                        writtenFiles[name] = target
                        done++
                        progress?.onProgress(done, totalEntries)
                    }
                }

                var pageCount = 0
                var docCount = 0
                for (i in 0 until docsJson.length()) {
                    val pagesJson = docsJson.getJSONObject(i).optJSONArray("pages") ?: JSONArray()
                    val pages = ArrayList<PageEntity>()
                    for (j in 0 until pagesJson.length()) {
                        val p = pagesJson.getJSONObject(j)
                        val original = writtenFiles[p.optString("original")] ?: continue
                        val processed = writtenFiles[p.optString("processed")] ?: continue
                        val thumb = writtenFiles[p.optString("thumb")] ?: continue
                        val pdf = p.optString("pdf").takeIf { it.isNotEmpty() }?.let { storedPdfs[it] }
                        pages += PageEntity(
                            documentId = newDocIds[i],
                            pageIndex = pages.size,
                            originalPath = original.absolutePath,
                            processedPath = processed.absolutePath,
                            thumbPath = thumb.absolutePath,
                            filterType = p.optString("filterType", "ORIGINAL"),
                            rotationDegrees = p.optInt("rotationDegrees", 0),
                            updatedAt = p.optLong("updatedAt", now),
                            sourcePath = writtenFiles[p.optString("source")]?.absolutePath,
                            pdfSourcePath = pdf?.absolutePath,
                            pdfPageIndex = if (pdf != null && p.has("pdfPageIndex")) p.optInt("pdfPageIndex") else null
                        )
                    }
                    if (pages.isEmpty()) {
                        db.documentDao().deleteById(newDocIds[i])
                        storage.deleteDocumentFiles(newDocIds[i])
                    } else {
                        db.pageDao().insertAll(pages)
                        pageCount += pages.size
                        docCount++
                    }
                }
                RestoreSummary(documents = docCount, pages = pageCount)
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    createdDocIds.forEach { id ->
                        runCatching { db.documentDao().deleteById(id) }
                        runCatching { storage.deleteDocumentFiles(id) }
                    }
                }
                throw t
            }
        }
}
