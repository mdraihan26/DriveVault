package com.example.data.drive

import android.content.ContentResolver
import android.net.Uri
import com.example.data.local.BackupFileRecordEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class GoogleAccountProfile(
    val email: String,
    val name: String?,
    val photoUrl: String?,
)

data class DriveStorageQuota(
    val usedBytes: Long,
    val limitBytes: Long,
)

data class DriveFileInfo(
    val id: String,
    val name: String,
    val webViewLink: String?,
    val sizeBytes: Long,
)

class DriveUnauthorizedException(message: String) : IOException(message)
class DriveApiException(val httpCode: Int, message: String) : IOException(message)

class GoogleDriveClient {

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 16
                maxRequestsPerHost = 8
            },
        )
        .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val jsonMediaType: MediaType = "application/json; charset=UTF-8".toMediaType()
    private val folderMimeType = "application/vnd.google-apps.folder"
    private val folderCache = ConcurrentHashMap<String, String>()
    private val folderLocks = ConcurrentHashMap<String, Mutex>()
    private val remoteFilesCache = ConcurrentHashMap<String, Map<String, DriveFileInfo>>()
    private val remoteListLocks = ConcurrentHashMap<String, Mutex>()
    private val activeCalls: MutableSet<Call> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var isCancelRequested: Boolean = false

    companion object {
        private const val MULTIPART_THRESHOLD_BYTES = 5L * 1024L * 1024L // 5 MB
        private const val DRIVE_API_BASE = "https://www.googleapis.com/drive/v3"
        private const val DRIVE_UPLOAD_BASE = "https://www.googleapis.com/upload/drive/v3"
        private const val USERINFO_URL = "https://www.googleapis.com/oauth2/v3/userinfo"
        private const val STREAM_BUFFER_SIZE = 256 * 1024 // 256 KB for fast Wi-Fi/5G uploads
    }

    fun resetCancelFlag() {
        isCancelRequested = false
    }

    /**
     * Immediately aborts every in-flight OkHttp upload socket so Cancel feels instantaneous.
     */
    fun cancelAllActiveUploads() {
        isCancelRequested = true
        activeCalls.forEach { call ->
            runCatching { call.cancel() }
        }
        activeCalls.clear()
    }

    fun clearFolderCache() {
        folderCache.clear()
        remoteFilesCache.clear()
    }

    fun clearRemoteFilesCache() {
        remoteFilesCache.clear()
    }

    suspend fun fetchUserInfo(accessToken: String): GoogleAccountProfile = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(USERINFO_URL)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            handleHttpError(response.code, body)
            val json = JSONObject(body)
            GoogleAccountProfile(
                email = json.optString("email"),
                name = json.optString("name").takeIf { it.isNotBlank() },
                photoUrl = json.optString("picture").takeIf { it.isNotBlank() },
            )
        }
    }

    suspend fun fetchStorageQuota(accessToken: String): DriveStorageQuota = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$DRIVE_API_BASE/about?fields=storageQuota")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            handleHttpError(response.code, body)
            val quota = JSONObject(body).optJSONObject("storageQuota")
            DriveStorageQuota(
                usedBytes = quota?.optString("usage")?.toLongOrNull() ?: 0L,
                limitBytes = quota?.optString("limit")?.toLongOrNull() ?: 0L,
            )
        }
    }

    suspend fun fetchAboutInfo(accessToken: String): Pair<GoogleAccountProfile?, DriveStorageQuota> =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("$DRIVE_API_BASE/about?fields=user(displayName,emailAddress,photoLink),storageQuota")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                handleHttpError(response.code, body)
                val root = JSONObject(body)
                val userObj = root.optJSONObject("user")
                val profile = userObj?.let {
                    val email = it.optString("emailAddress")
                    if (email.isBlank()) null
                    else GoogleAccountProfile(
                        email = email,
                        name = it.optString("displayName").takeIf { n -> n.isNotBlank() },
                        photoUrl = it.optString("photoLink").takeIf { p -> p.isNotBlank() },
                    )
                }
                val quotaObj = root.optJSONObject("storageQuota")
                val quota = DriveStorageQuota(
                    usedBytes = quotaObj?.optString("usage")?.toLongOrNull() ?: 0L,
                    limitBytes = quotaObj?.optString("limit")?.toLongOrNull() ?: 0L,
                )
                profile to quota
            }
        }

    suspend fun findOrCreateFolder(
        accessToken: String,
        folderName: String,
        parentId: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val cleanName = folderName.trim().ifBlank { "DriveVault Backup" }
        val cacheKey = "${parentId ?: "root"}::$cleanName"
        folderCache[cacheKey]?.let { return@withContext it }

        val keyMutex = folderLocks.computeIfAbsent(cacheKey) { Mutex() }
        keyMutex.withLock {
            folderCache[cacheKey]?.let { return@withContext it }

            val escapedName = escapeDriveQueryValue(cleanName)
            val parentClause = if (parentId != null) {
                " and '${escapeDriveQueryValue(parentId)}' in parents"
            } else {
                " and 'root' in parents"
            }
            val query = "mimeType = '$folderMimeType' and name = '$escapedName' and trashed = false$parentClause"
            val encodedQuery = URLEncoder.encode(query, Charsets.UTF_8.name())

            val searchReq = Request.Builder()
                .url("$DRIVE_API_BASE/files?q=$encodedQuery&fields=files(id,name)&pageSize=1&spaces=drive")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()

            httpClient.newCall(searchReq).execute().use { response ->
                val body = response.body?.string().orEmpty()
                handleHttpError(response.code, body)
                val files = JSONObject(body).optJSONArray("files")
                if (files != null && files.length() > 0) {
                    val existingId = files.getJSONObject(0).getString("id")
                    folderCache[cacheKey] = existingId
                    return@withContext existingId
                }
            }

            val metadata = JSONObject().apply {
                put("name", cleanName)
                put("mimeType", folderMimeType)
                if (parentId != null) {
                    put("parents", org.json.JSONArray().put(parentId))
                }
            }

            val createReq = Request.Builder()
                .url("$DRIVE_API_BASE/files?fields=id,name")
                .header("Authorization", "Bearer $accessToken")
                .post(metadata.toString().toRequestBodyWithType(jsonMediaType))
                .build()

            httpClient.newCall(createReq).execute().use { response ->
                val body = response.body?.string().orEmpty()
                handleHttpError(response.code, body)
                val newId = JSONObject(body).getString("id")
                folderCache[cacheKey] = newId
                newId
            }
        }
    }

    /**
     * Ensures nested Drive folder path exists under the DriveVault root folder
     * and returns the leaf folder ID.
     */
    suspend fun ensureFolderHierarchy(
        accessToken: String,
        rootFolderId: String,
        folderDisplayName: String,
        relativePath: String,
    ): String {
        var currentId = findOrCreateFolder(accessToken, folderDisplayName, rootFolderId)
        val segments = relativePath.split('/').filter { it.isNotBlank() }
        // All segments except last (the filename itself) are nested subfolders.
        for (i in 0 until (segments.size - 1)) {
            currentId = findOrCreateFolder(accessToken, segments[i], currentId)
        }
        return currentId
    }

    /**
     * Fetches existing files inside a Drive folder in one batched query (cached per backup run),
     * avoiding hundreds of individual per-file search requests during large backups.
     */
    suspend fun getCachedFolderFiles(
        accessToken: String,
        parentFolderId: String,
    ): Map<String, DriveFileInfo> = withContext(Dispatchers.IO) {
        remoteFilesCache[parentFolderId]?.let { return@withContext it }

        val lock = remoteListLocks.computeIfAbsent(parentFolderId) { Mutex() }
        lock.withLock {
            remoteFilesCache[parentFolderId]?.let { return@withContext it }

            val result = mutableMapOf<String, DriveFileInfo>()
            val escapedParent = escapeDriveQueryValue(parentFolderId)
            val query = "'$escapedParent' in parents and mimeType != '$folderMimeType' and trashed = false"
            val encodedQuery = URLEncoder.encode(query, Charsets.UTF_8.name())
            var pageToken: String? = null
            var pages = 0

            while (pages < 5) {
                pages++
                val tokenClause = if (!pageToken.isNullOrBlank()) {
                    "&pageToken=${URLEncoder.encode(pageToken, Charsets.UTF_8.name())}"
                } else {
                    ""
                }
                val req = Request.Builder()
                    .url("$DRIVE_API_BASE/files?q=$encodedQuery&fields=nextPageToken,files(id,name,webViewLink,size)&pageSize=1000&spaces=drive$tokenClause")
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()

                httpClient.newCall(req).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    handleHttpError(response.code, body)
                    val root = JSONObject(body)
                    val files = root.optJSONArray("files")
                    if (files != null) {
                        for (i in 0 until files.length()) {
                            val obj = files.getJSONObject(i)
                            val name = obj.optString("name")
                            if (name.isNotBlank()) {
                                result[name] = DriveFileInfo(
                                    id = obj.getString("id"),
                                    name = name,
                                    webViewLink = obj.optString("webViewLink").takeIf { it.isNotBlank() },
                                    sizeBytes = obj.optString("size").toLongOrNull() ?: 0L,
                                )
                            }
                        }
                    }
                    pageToken = root.optString("nextPageToken").takeIf { it.isNotBlank() }
                }
                if (pageToken == null) break
            }

            remoteFilesCache[parentFolderId] = result
            result
        }
    }

    suspend fun findExistingFile(
        accessToken: String,
        fileName: String,
        parentFolderId: String,
    ): DriveFileInfo? = getCachedFolderFiles(accessToken, parentFolderId)[fileName]

    suspend fun uploadFileWithRetry(
        accessToken: String,
        parentFolderId: String,
        record: BackupFileRecordEntity,
        contentResolver: ContentResolver,
        onBytesTransferred: (Long) -> Unit,
    ): DriveFileInfo {
        var attempt = 0
        var lastError: Exception? = null
        while (attempt < 3) {
            if (isCancelRequested) throw IOException("Upload cancelled.")
            try {
                return if (record.sizeBytes <= MULTIPART_THRESHOLD_BYTES) {
                    uploadMultipart(accessToken, parentFolderId, record, contentResolver, onBytesTransferred)
                } else {
                    uploadResumable(accessToken, parentFolderId, record, contentResolver, onBytesTransferred)
                }
            } catch (e: DriveUnauthorizedException) {
                throw e
            } catch (e: DriveApiException) {
                if (isCancelRequested) throw e
                lastError = e
                if (e.httpCode == 429 || e.httpCode >= 500) {
                    attempt++
                    delay(1_200L * attempt)
                } else {
                    throw e
                }
            } catch (e: IOException) {
                if (isCancelRequested) throw e
                lastError = e
                attempt++
                if (attempt < 3) delay(1_200L * attempt)
            }
        }
        throw lastError ?: IOException("Upload failed after 3 attempts.")
    }

    private suspend fun uploadMultipart(
        accessToken: String,
        parentFolderId: String,
        record: BackupFileRecordEntity,
        contentResolver: ContentResolver,
        onBytesTransferred: (Long) -> Unit,
    ): DriveFileInfo = withContext(Dispatchers.IO) {
        val boundary = "drivevault_${System.nanoTime()}"
        val fileUri = Uri.parse(record.documentUri)
        val mime = record.mimeType.ifBlank { "application/octet-stream" }

        val metadataJson = JSONObject().apply {
            put("name", record.fileName)
            put("parents", org.json.JSONArray().put(parentFolderId))
            put("description", "Backed up by DriveVault from ${record.folderDisplayName}/${record.relativePath}")
        }.toString()

        val headerPart = buildString {
            append("--$boundary\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadataJson)
            append("\r\n--$boundary\r\n")
            append("Content-Type: $mime\r\n\r\n")
        }.toByteArray(Charsets.UTF_8)

        val footerPart = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)

        val body = object : RequestBody() {
            override fun contentType(): MediaType = "multipart/related; boundary=$boundary".toMediaType()

            override fun contentLength(): Long {
                return if (record.sizeBytes >= 0L) {
                    headerPart.size + record.sizeBytes + footerPart.size
                } else {
                    -1L
                }
            }

            override fun writeTo(sink: BufferedSink) {
                sink.write(headerPart)
                var totalSent = 0L
                val buffer = ByteArray(STREAM_BUFFER_SIZE)
                val inputStream = openRecordInputStream(contentResolver, fileUri, record.fileName)
                inputStream.use { input ->
                    while (true) {
                        if (isCancelRequested) throw IOException("Upload cancelled.")
                        val read = input.read(buffer)
                        if (read == -1) break
                        sink.write(buffer, 0, read)
                        totalSent += read
                        onBytesTransferred(totalSent)
                    }
                }
                sink.write(footerPart)
                sink.flush()
            }
        }

        val request = Request.Builder()
            .url("$DRIVE_UPLOAD_BASE/files?uploadType=multipart&fields=id,name,webViewLink,size")
            .header("Authorization", "Bearer $accessToken")
            .post(body)
            .build()

        val call = httpClient.newCall(request)
        activeCalls.add(call)
        try {
            call.execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                handleHttpError(response.code, respBody)
                parseDriveFileInfo(respBody, record.fileName, record.sizeBytes)
            }
        } finally {
            activeCalls.remove(call)
        }
    }

    private suspend fun uploadResumable(
        accessToken: String,
        parentFolderId: String,
        record: BackupFileRecordEntity,
        contentResolver: ContentResolver,
        onBytesTransferred: (Long) -> Unit,
    ): DriveFileInfo = withContext(Dispatchers.IO) {
        val fileUri = Uri.parse(record.documentUri)
        val mime = record.mimeType.ifBlank { "application/octet-stream" }

        val metadataJson = JSONObject().apply {
            put("name", record.fileName)
            put("parents", org.json.JSONArray().put(parentFolderId))
            put("description", "Backed up by DriveVault from ${record.folderDisplayName}/${record.relativePath}")
        }.toString()

        val initReq = Request.Builder()
            .url("$DRIVE_UPLOAD_BASE/files?uploadType=resumable&fields=id,name,webViewLink,size")
            .header("Authorization", "Bearer $accessToken")
            .header("X-Upload-Content-Type", mime)
            .apply {
                if (record.sizeBytes > 0L) {
                    header("X-Upload-Content-Length", record.sizeBytes.toString())
                }
            }
            .post(metadataJson.toRequestBodyWithType(jsonMediaType))
            .build()

        val uploadUrl = httpClient.newCall(initReq).execute().use { response ->
            val body = response.body?.string().orEmpty()
            handleHttpError(response.code, body)
            response.header("Location")
                ?: throw IOException("Google Drive did not return a resumable upload URL.")
        }

        // Verify upload session URL uses HTTPS on Google APIs host
        val parsedUri = Uri.parse(uploadUrl)
        val host = parsedUri.host.orEmpty().lowercase()
        if (parsedUri.scheme != "https" || (!host.endsWith(".googleapis.com") && host != "googleapis.com")) {
            throw IOException("Unexpected upload session endpoint.")
        }

        val streamingBody = object : RequestBody() {
            override fun contentType(): MediaType? = mime.toMediaTypeOrNull()

            override fun contentLength(): Long = if (record.sizeBytes > 0L) record.sizeBytes else -1L

            override fun writeTo(sink: BufferedSink) {
                var totalSent = 0L
                val buffer = ByteArray(STREAM_BUFFER_SIZE)
                val inputStream = openRecordInputStream(contentResolver, fileUri, record.fileName)
                inputStream.use { input ->
                    while (true) {
                        if (isCancelRequested) throw IOException("Upload cancelled.")
                        val read = input.read(buffer)
                        if (read == -1) break
                        sink.write(buffer, 0, read)
                        totalSent += read
                        onBytesTransferred(totalSent)
                    }
                }
                sink.flush()
            }
        }

        val putReq = Request.Builder()
            .url(uploadUrl)
            .header("Authorization", "Bearer $accessToken")
            .put(streamingBody)
            .build()

        val call = httpClient.newCall(putReq)
        activeCalls.add(call)
        try {
            call.execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                handleHttpError(response.code, respBody)
                parseDriveFileInfo(respBody, record.fileName, record.sizeBytes)
            }
        } finally {
            activeCalls.remove(call)
        }
    }

    private fun openRecordInputStream(
        contentResolver: ContentResolver,
        uri: Uri,
        fileName: String,
    ): InputStream {
        if (uri.scheme == "file") {
            val path = uri.path ?: throw IOException("Invalid file path for $fileName")
            val file = File(path)
            if (!file.exists() || !file.canRead()) {
                throw IOException("Cannot read file $fileName")
            }
            return FileInputStream(file)
        }
        return contentResolver.openInputStream(uri)
            ?: throw IOException("Cannot open file stream for $fileName")
    }

    private fun parseDriveFileInfo(jsonStr: String, fallbackName: String, fallbackSize: Long): DriveFileInfo {
        val obj = JSONObject(jsonStr)
        return DriveFileInfo(
            id = obj.getString("id"),
            name = obj.optString("name", fallbackName),
            webViewLink = obj.optString("webViewLink").takeIf { it.isNotBlank() },
            sizeBytes = obj.optString("size").toLongOrNull() ?: fallbackSize,
        )
    }

    private fun escapeDriveQueryValue(value: String): String {
        return value.replace("\\", "\\\\").replace("'", "\\'")
    }

    private fun handleHttpError(code: Int, body: String) {
        if (code in 200..299) return
        val apiMessage = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
        }.getOrNull().orEmpty()

        when (code) {
            401 -> throw DriveUnauthorizedException("Google Drive session expired. Please reconnect.")
            403 -> {
                val msg = if (apiMessage.contains("storageQuotaExceeded", ignoreCase = true) ||
                    apiMessage.contains("quota", ignoreCase = true)
                ) {
                    "Google Drive storage quota is full."
                } else {
                    apiMessage.ifBlank { "Access denied by Google Drive." }
                }
                throw DriveApiException(code, msg)
            }
            429 -> throw DriveApiException(code, "Google Drive rate limit reached. Retrying…")
            else -> throw DriveApiException(code, apiMessage.ifBlank { "Google Drive error ($code)." })
        }
    }

    private fun String.toRequestBodyWithType(mediaType: MediaType): RequestBody {
        val bytes = toByteArray(Charsets.UTF_8)
        return object : RequestBody() {
            override fun contentType(): MediaType = mediaType
            override fun contentLength(): Long = bytes.size.toLong()
            override fun writeTo(sink: BufferedSink) {
                sink.write(bytes)
            }
        }
    }
}
