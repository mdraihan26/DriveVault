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

data class StorageBrowserItem(
    val absolutePath: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    val mimeType: String,
    val childCount: Int = 0,
) {
    val isImage: Boolean get() = !isDirectory && mimeType.startsWith("image/")
    val isVideo: Boolean get() = !isDirectory && mimeType.startsWith("video/")
    val isAudio: Boolean get() = !isDirectory && mimeType.startsWith("audio/")
    val isPdf: Boolean get() = !isDirectory && (mimeType == "application/pdf" || name.endsWith(".pdf", ignoreCase = true))
}

class StorageScanner(private val context: Context) {

    private val resolver: ContentResolver get() = context.contentResolver

    companion object {
        const val LOCAL_DIR_SCHEME = "localdir"
        const val LOCAL_FILE_SCHEME = "localfile"

        fun hasAllFilesAccess(): Boolean {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()
        }

        fun getInternalStorageRootPath(): String {
            return Environment.getExternalStorageDirectory().absolutePath
        }

        fun buildLocalDirUri(absolutePath: String): String {
            return "$LOCAL_DIR_SCHEME://$absolutePath"
        }

        fun buildLocalFileUri(absolutePath: String): String {
            return "$LOCAL_FILE_SCHEME://$absolutePath"
        }

        fun extractLocalDirPath(treeUriString: String): String? {
            if (!treeUriString.startsWith("$LOCAL_DIR_SCHEME://")) return null
            return treeUriString.removePrefix("$LOCAL_DIR_SCHEME://").takeIf { it.isNotBlank() }
        }

        fun extractLocalFilePath(uriString: String): String? {
            if (!uriString.startsWith("$LOCAL_FILE_SCHEME://")) return null
            return uriString.removePrefix("$LOCAL_FILE_SCHEME://").takeIf { it.isNotBlank() }
        }

        fun isEntireStorageUri(uriString: String): Boolean {
            val path = extractLocalDirPath(uriString) ?: return false
            return File(path).absolutePath == File(getInternalStorageRootPath()).absolutePath
        }

        fun listDirectoryChildren(directoryPath: String): List<StorageBrowserItem> {
            val dir = File(directoryPath)
            if (!dir.exists() || !dir.isDirectory) return emptyList()
            val rootPath = runCatching { File(getInternalStorageRootPath()).canonicalPath }
                .getOrDefault(getInternalStorageRootPath())
            val dirCanonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (dirCanonical != rootPath && !dirCanonical.startsWith(rootPath + File.separator)) {
                return emptyList()
            }

            val children = runCatching { dir.listFiles() }.getOrNull() ?: return emptyList()
            val items = ArrayList<StorageBrowserItem>(children.size)
            for (child in children) {
                val name = child.name
                if (name.isBlank()) continue
                val relToRoot = child.absolutePath.removePrefix(rootPath).trimStart(File.separatorChar)
                val lowerRel = relToRoot.lowercase()
                val lowerName = name.lowercase()
                // Hide restricted OS cache folders that Android 11+ blocks anyway
                if (child.isDirectory && (lowerRel == "android/data" || lowerRel == "android/obb" ||
                        lowerName == ".thumbnails" || lowerName == ".trashed")
                ) {
                    continue
                }
                if (child.isDirectory) {
                    val count = runCatching { child.list()?.size ?: 0 }.getOrDefault(0)
                    items.add(
                        StorageBrowserItem(
                            absolutePath = child.absolutePath,
                            name = name,
                            isDirectory = true,
                            sizeBytes = 0L,
                            lastModified = child.lastModified().coerceAtLeast(0L),
                            mimeType = DocumentsContract.Document.MIME_TYPE_DIR,
                            childCount = count,
                        ),
                    )
                } else if (child.isFile && child.canRead()) {
                    items.add(
                        StorageBrowserItem(
                            absolutePath = child.absolutePath,
                            name = name,
                            isDirectory = false,
                            sizeBytes = child.length().coerceAtLeast(0L),
                            lastModified = child.lastModified().coerceAtLeast(0L),
                            mimeType = staticInferMimeType(name),
                        ),
                    )
                }
            }
            return items.sortedWith(
                compareByDescending<StorageBrowserItem> { it.isDirectory }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
            )
        }

        fun staticInferMimeType(fileName: String): String {
            val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
            if (ext.isBlank()) return "application/octet-stream"
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: "application/octet-stream"
        }

        fun describeKindLabel(mimeType: String, fileName: String): String {
            return when {
                mimeType.startsWith("image/") -> "Selected photo"
                mimeType.startsWith("video/") -> "Selected video"
                mimeType.startsWith("audio/") -> "Selected audio"
                mimeType == "application/pdf" || fileName.endsWith(".pdf", ignoreCase = true) -> "Selected PDF"
                else -> "Selected file"
            }
        }
    }

    fun resolveFolderDisplayName(treeUri: Uri): String {
        val raw = treeUri.toString()
        extractLocalFilePath(raw)?.let { path ->
            return File(path).name.ifBlank { "Selected file" }
        }
        extractLocalDirPath(raw)?.let { path ->
            return if (File(path).absolutePath == File(getInternalStorageRootPath()).absolutePath) {
                "Internal Storage"
            } else {
                File(path).name.ifBlank { "Internal Storage" }
            }
        }

        if (DocumentsContract.isTreeUri(treeUri)) {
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

        val singleDoc = runCatching { DocumentFile.fromSingleUri(context, treeUri) }.getOrNull()
        val singleName = singleDoc?.name
        if (!singleName.isNullOrBlank()) return singleName

        return treeUri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "Selected file" } ?: "Selected file"
    }

    fun resolveFolderHint(treeUri: Uri): String {
        val raw = treeUri.toString()
        val rootPath = getInternalStorageRootPath()
        extractLocalFilePath(raw)?.let { path ->
            val file = File(path)
            val parentRel = file.parentFile?.absolutePath
                ?.removePrefix(rootPath)
                ?.trim('/')
                .orEmpty()
            val kind = describeKindLabel(inferMimeType(file.name), file.name)
            return if (parentRel.isBlank()) {
                "$kind • Internal storage"
            } else {
                "$kind • Internal storage / $parentRel"
            }
        }
        extractLocalDirPath(raw)?.let { path ->
            val rel = File(path).absolutePath.removePrefix(rootPath).trim('/')
            return if (rel.isBlank()) {
                "Entire phone storage • All folders & files"
            } else {
                "Internal storage / $rel"
            }
        }
        if (DocumentsContract.isTreeUri(treeUri)) {
            val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
            val path = docId.substringAfter(':', missingDelimiterValue = "").trim('/')
            return if (path.isBlank()) "Internal storage" else "Internal storage / $path"
        }
        val doc = runCatching { DocumentFile.fromSingleUri(context, treeUri) }.getOrNull()
        val mime = doc?.type ?: inferMimeType(doc?.name.orEmpty())
        return describeKindLabel(mime, doc?.name.orEmpty())
    }

    /**
     * Automatically routes:
     * - localdir:// URIs -> direct recursive File traversal
     * - localfile:// URIs -> single local file/photo
     * - content:// tree URIs -> SAF DocumentsContract cursor traversal
     * - content:// single document URIs -> single selected photo/file
     */
    suspend fun scanFolder(
        treeUri: Uri,
        folderDisplayName: String,
        maxFilesLimit: Int = 25_000,
    ): List<ScannedStorageFile> {
        val raw = treeUri.toString()
        extractLocalFilePath(raw)?.let { filePath ->
            return scanSingleLocalFile(File(filePath), raw, folderDisplayName)
        }
        extractLocalDirPath(raw)?.let { localPath ->
            return scanDirectDirectory(
                rootDir = File(localPath),
                folderUriString = raw,
                folderDisplayName = folderDisplayName,
                maxFilesLimit = maxFilesLimit,
            )
        }
        if (DocumentsContract.isTreeUri(treeUri)) {
            return scanSafTree(treeUri, folderDisplayName, maxFilesLimit)
        }
        return scanSingleContentUri(treeUri, folderDisplayName)
    }

    private fun scanSingleLocalFile(
        file: File,
        folderUriString: String,
        displayName: String,
    ): List<ScannedStorageFile> {
        if (!file.exists() || !file.isFile || !file.canRead()) return emptyList()
        val name = file.name.ifBlank { displayName }
        return listOf(
            ScannedStorageFile(
                localKey = "$folderUriString|$name",
                folderUri = folderUriString,
                documentUri = Uri.fromFile(file).toString(),
                fileName = name,
                relativePath = name,
                folderDisplayName = displayName,
                mimeType = inferMimeType(name),
                sizeBytes = file.length().coerceAtLeast(0L),
                lastModified = file.lastModified().coerceAtLeast(0L),
            ),
        )
    }

    private fun scanSingleContentUri(
        uri: Uri,
        displayName: String,
    ): List<ScannedStorageFile> {
        val doc = runCatching { DocumentFile.fromSingleUri(context, uri) }.getOrNull()
        val name = doc?.name?.takeIf { it.isNotBlank() } ?: displayName
        val mime = doc?.type?.takeIf { it.isNotBlank() } ?: inferMimeType(name)
        val size = doc?.length()?.coerceAtLeast(0L) ?: 0L
        val modified = doc?.lastModified()?.coerceAtLeast(0L) ?: 0L
        val uriString = uri.toString()
        return listOf(
            ScannedStorageFile(
                localKey = "$uriString|$name",
                folderUri = uriString,
                documentUri = uriString,
                fileName = name,
                relativePath = name,
                folderDisplayName = name,
                mimeType = if (mime == "application/octet-stream") inferMimeType(name) else mime,
                sizeBytes = size,
                lastModified = modified,
            ),
        )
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
