package com.example.data.storage

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.ensureActive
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

    fun resolveFolderDisplayName(treeUri: Uri): String {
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
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
        val path = docId.substringAfter(':', missingDelimiterValue = "").trim('/')
        return if (path.isBlank()) "Internal storage" else "Internal storage / $path"
    }

    /**
     * Fast iterative BFS traversal using DocumentsContract queries so deep directories
     * never overflow the stack and ALL file types are discovered cleanly.
     */
    suspend fun scanFolder(
        treeUri: Uri,
        folderDisplayName: String,
        maxFilesLimit: Int = 10_000,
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
                        // Skip internal Android restricted caches if encountered
                        if (name.equals(".thumbnails", ignoreCase = true) ||
                            name.equals(".trashed", ignoreCase = true)
                        ) {
                            continue
                        }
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
