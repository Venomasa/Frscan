package com.frscan.app.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.frscan.app.BuildConfig
import com.frscan.app.data.prefs.UserPreferences
import com.frscan.app.engine.AutoBackupPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The folder the user picked for saved files and automatic backups (a document tree from the
 * system picker, with persisted access). Works with any provider the picker offers: device
 * storage, SD cards, or a synced folder of another app. Frscan itself never goes online for it.
 */
class SaveFolder(private val context: Context) {

    /** Keeps access to [treeUri] across restarts; returns its display name, or null if refused. */
    fun adopt(treeUri: Uri): String? = runCatching {
        context.contentResolver.takePersistableUriPermission(
            treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        displayName(treeUri) ?: treeUri.lastPathSegment ?: ""
    }.getOrNull()

    /** Gives up access to a folder no longer used. */
    fun release(treeUri: String) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(treeUri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
    }

    /** True while Frscan may still write to [treeUri]. */
    fun hasAccess(treeUri: String): Boolean {
        if (treeUri.isEmpty()) return false
        val uri = Uri.parse(treeUri)
        return context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
    }

    private fun rootDocument(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun displayName(tree: Uri): String? = runCatching {
        context.contentResolver.query(
            rootDocument(tree), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    /** Names and document URIs of the files directly inside [treeUri]. */
    fun list(treeUri: String): List<Pair<String, Uri>> = runCatching {
        val tree = Uri.parse(treeUri)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val out = ArrayList<Pair<String, Uri>>()
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                out += name to DocumentsContract.buildDocumentUriUsingTree(tree, id)
            }
        }
        out
    }.getOrDefault(emptyList())

    /** Creates a new file in [treeUri]; the provider renames it if the name is taken. */
    fun create(treeUri: String, mimeType: String, name: String): Uri? = runCatching {
        DocumentsContract.createDocument(context.contentResolver, rootDocument(Uri.parse(treeUri)), mimeType, name)
    }.getOrNull()

    fun delete(document: Uri) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, document) }
    }
}

/**
 * Writes a full backup into the save folder when one is due, keeping the newest few. Runs when
 * the app starts (no background scheduler, so nothing runs while Frscan is closed).
 */
class AutoBackupRunner(
    private val context: Context,
    private val folder: SaveFolder,
    private val backupManager: BackupManager,
    private val preferences: UserPreferences
) {
    private val mutex = Mutex()

    enum class Result { DONE, NOT_DUE, NO_FOLDER, FAILED }

    /** Backs up now if [force] or the schedule says so. */
    suspend fun runIfDue(force: Boolean = false, progress: BackupManager.Progress? = null): Result = mutex.withLock {
        withContext(Dispatchers.IO) {
            val prefs = preferences.current()
            val now = System.currentTimeMillis()
            if (!force && !AutoBackupPolicy.isDue(prefs.lastAutoBackupMs, now, prefs.autoBackupDays)) {
                return@withContext Result.NOT_DUE
            }
            val tree = prefs.saveFolderUri
            if (!folder.hasAccess(tree)) {
                preferences.setAutoBackupFailed(now)
                return@withContext Result.NO_FOLDER
            }
            val target = folder.create(tree, "application/zip", AutoBackupPolicy.fileName(now))
            if (target == null) {
                preferences.setAutoBackupFailed(now)
                return@withContext Result.FAILED
            }
            val ok = runCatching {
                val out = context.contentResolver.openOutputStream(target, "w") ?: error("No output")
                out.use { backupManager.exportBackup(it, BuildConfig.VERSION_NAME, progress) }
            }.isSuccess
            if (!ok) {
                folder.delete(target)
                preferences.setAutoBackupFailed(now)
                return@withContext Result.FAILED
            }
            preferences.setLastAutoBackup(now)
            val files = folder.list(tree)
            val stale = AutoBackupPolicy.toDelete(files.map { it.first }).toSet()
            files.filter { it.first in stale }.forEach { folder.delete(it.second) }
            Result.DONE
        }
    }
}
