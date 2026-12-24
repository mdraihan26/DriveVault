package com.example.data.storage

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.coroutines.coroutineContext

data class ScannedStorageFile(
    val localKey: String,
    val folderUri: String,
    val documentUri: String,
    val fileName: String,
    val relativePath: String,
    val folderDisplayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModified: Long,
)

class StorageScanner(private val context: Context) {

    private val resolver: ContentResolver get() = context.contentResolver

    companion object {
        const val LOCAL_DIR_SCHEME = "localdir"

        fun hasAllFilesAccess(): Boolean {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()
        }

        fun getInternalStorageRootPath(): String {
            return Environment.getExternalStorageDirectory().absolutePath
        }

        fun buildLocalDirUri(absolutePath: String): String {
            return "$LOCAL_DIR_SCHEME://$absolutePath"
        }

        fun extractLocalDirPath(treeUriString: String): String? {
            if (!treeUriString.startsWith("$LOCAL_DIR_SCHEME://")) return null
            return treeUriString.removePrefix("$LOCAL_DIR_SCHEME://").takeIf { it.isNotBlank() }
        }
    }

    fun resolveFolderDisplayName(treeUri: Uri): String {
        val raw = treeUri.toString()
        if (raw.startsWith("$LOCAL_DIR_SCHEME://")) {
            val path = extractLocalDirPath(raw).orEmpty()
            return if (path == getInternalStorageRootPath()) {
                "Internal Storage"
            } else {
                File(path).name.ifBlank { "Internal Storage" }
            }
        }

        val docFile = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull()
        val rawName = docFile?.name
        if (!rawName.isNullOrBlank()) return rawName

        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (!docId.isNullOrBlank()) {
            val cleaned = docId.substringAfter(':').trim('/')
            if (cleaned.isNotBlank()) return cleaned.substringAfterLast('/')
        }
        return "Internal Storage"
    }

    fun resolveFolderHint(treeUri: Uri): String {
        val raw = treeUri.toString()
        if (raw.startsWith("$LOCAL_DIR_SCHEME://")) {
            return "Entire phone storage • All folders & files"
        }
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
        val path = docId.substringAfter(':', missingDelimiterValue = "").trim('/')
        return if (path.isBlank()) "Internal storage" else "Internal storage / $path"
    }

    /**
     * Automatically routes full internal storage URIs (localdir://) to direct recursive
     * File traversal and SAF folder URIs (content://) to DocumentsContract cursor traversal.
     */
    suspend fun scanFolder(
        treeUri: Uri,
        folderDisplayName: String,
        maxFilesLimit: Int = 25_000,
    ): List<ScannedStorageFile> {
        val localPath = extractLocalDirPath(treeUri.toString())
        if (localPath != null) {
            return scanDirectDirectory(
                rootDir = File(localPath),
                folderUriString = treeUri.toString(),
                folderDisplayName = folderDisplayName,
                maxFilesLimit = maxFilesLimit,
            )
        }
        return scanSafTree(treeUri, folderDisplayName, maxFilesLimit)
    }

    private suspend fun scanDirectDirectory(
        rootDir: File,
        folderUriString: String,
        folderDisplayName: String,
        maxFilesLimit: Int,
    ): List<ScannedStorageFile> {
        val results = mutableListOf<ScannedStorageFile>()
        if (!rootDir.exists() || !rootDir.isDirectory) return results

        val rootCanonical = runCatching { rootDir.canonicalPath }.getOrDefault(rootDir.absolutePath)
        val queue = ArrayDeque<Pair<File, String>>()
        queue.add(rootDir to "")
        val visited = mutableSetOf<String>()

        while (queue.isNotEmpty() && results.size < maxFilesLimit) {
            coroutineContext.ensureActive()
            val (dir, parentRel) = queue.removeFirst()
            val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (!visited.add(canonical)) continue
            // Keep traversal strictly confined inside the root directory
            if (canonical != rootCanonical && !canonical.startsWith(rootCanonical + File.separator)) continue

            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (child in children) {
                coroutineContext.ensureActive()
                if (results.size >= maxFilesLimit) break

                val name = child.name
                if (name.isBlank()) continue
                val relPath = if (parentRel.isEmpty()) name else "$parentRel/$name"

                if (child.isDirectory) {
                    // Skip restricted/transient system cache folders
                    if (shouldSkipDirectory(relPath, name)) continue
                    queue.add(child to relPath)
                } else if (child.isFile && child.canRead()) {
                    val fileUri = Uri.fromFile(child).toString()
                    results.add(
                        ScannedStorageFile(
                            localKey = "$folderUriString|$relPath",
                            folderUri = folderUriString,
                            documentUri = fileUri,
                            fileName = name,
                            relativePath = relPath,
                            folderDisplayName = folderDisplayName,
                            mimeType = inferMimeType(name),
                            sizeBytes = child.length().coerceAtLeast(0L),
                            lastModified = child.lastModified().coerceAtLeast(0L),
                        ),
                    )
                }
            }
        }
        return results
    }

    private fun shouldSkipDirectory(relPath: String, name: String): Boolean {
        val lowerName = name.lowercase()
        val lowerRel = relPath.lowercase()
        if (lowerName == ".thumbnails" || lowerName == ".trashed" || lowerName == ".cache") return true
        // Android 11+ restricts direct access to Android/data and Android/obb even with All Files Access
        if (lowerRel == "android/data" || lowerRel == "android/obb") return true
        return false
    }

    private suspend fun scanSafTree(
        treeUri: Uri,
        folderDisplayName: String,
        maxFilesLimit: Int,
    ): List<ScannedStorageFile> {
        val results = mutableListOf<ScannedStorageFile>()
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return results

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )

        val folderQueue = ArrayDeque<Pair<String, String>>()
        folderQueue.add(rootDocId to "")
        val visitedDirs = mutableSetOf<String>()
        val treeUriString = treeUri.toString()

        while (folderQueue.isNotEmpty() && results.size < maxFilesLimit) {
            coroutineContext.ensureActive()
            val (currentDocId, parentRelativePath) = folderQueue.removeFirst()
            if (!visitedDirs.add(currentDocId)) continue

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, currentDocId)
            val cursor = runCatching {
                resolver.query(childrenUri, projection, null, null, null)
            }.getOrNull() ?: continue

            cursor.use { c ->
                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (c.moveToNext() && results.size < maxFilesLimit) {
                    coroutineContext.ensureActive()
                    val childId = if (idIdx >= 0) c.getString(idIdx) else continue
                    val rawName = if (nameIdx >= 0) c.getString(nameIdx) else null
                    val name = rawName?.takeIf { it.isNotBlank() } ?: continue
                    val rawMime = if (mimeIdx >= 0) c.getString(mimeIdx) else null
                    val mime = rawMime ?: inferMimeType(name)
                    val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else 0L
                    val modified = if (modIdx >= 0 && !c.isNull(modIdx)) c.getLong(modIdx) else 0L

                    val relPath = if (parentRelativePath.isEmpty()) name else "$parentRelativePath/$name"

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (shouldSkipDirectory(relPath, name)) continue
                        folderQueue.add(childId to relPath)
                    } else {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        results.add(
                            ScannedStorageFile(
                                localKey = "$treeUriString|$relPath",
                                folderUri = treeUriString,
                                documentUri = docUri.toString(),
                                fileName = name,
                                relativePath = relPath,
                                folderDisplayName = folderDisplayName,
                                mimeType = if (mime.isBlank() || mime == "application/octet-stream") {
                                    inferMimeType(name)
                                } else {
                                    mime
                                },
                                sizeBytes = size.coerceAtLeast(0L),
                                lastModified = modified.coerceAtLeast(0L),
                            ),
                        )
                    }
                }
            }
        }
        return results
    }

    private fun inferMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        if (ext.isBlank()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
    }
}
