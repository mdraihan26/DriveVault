package com.example.update

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val downloadUrl: String,
)

class AppUpdateChecker {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun checkLatestRelease(
        githubRepo: String,
        currentVersionName: String,
    ): AppUpdateInfo? = withContext(Dispatchers.IO) {
        val repo = githubRepo.trim().trim('/')
        if (!repo.matches(Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$"))) {
            return@withContext null
        }

        val request = Request.Builder()
            .url("https://api.github.com/repos/$repo/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "DriveVault-Android")
            .get()
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@withContext null

                val json = JSONObject(body)
                val tag = json.optString("tag_name").trim()
                val remoteVersion = tag.removePrefix("v").removePrefix("V").trim()
                if (remoteVersion.isBlank()) return@withContext null

                if (!isNewerVersion(remoteVersion, currentVersionName)) {
                    return@withContext null
                }

                // Prefer direct .apk release asset URL, falling back to the GitHub release HTML page
                var url = json.optString("html_url").trim()
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name").lowercase()
                        val dl = asset.optString("browser_download_url")
                        if (name.endsWith(".apk") && isSafeGithubHttpsUrl(dl)) {
                            url = dl
                            break
                        }
                    }
                }
                if (!isSafeGithubHttpsUrl(url)) return@withContext null

                AppUpdateInfo(
                    tagName = tag,
                    versionName = remoteVersion,
                    releaseNotes = json.optString("body").take(300).trim(),
                    downloadUrl = url,
                )
            }
        }.getOrNull()
    }

    private fun isNewerVersion(remote: String, current: String): Boolean {
        val rParts = remote.removePrefix("v").removePrefix("V").substringBefore('-').trim()
            .split('.').map { it.toIntOrNull() ?: 0 }
        val cParts = current.removePrefix("v").removePrefix("V").substringBefore('-').trim()
            .split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    private fun isSafeGithubHttpsUrl(url: String): Boolean {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = parsed.host.orEmpty().lowercase()
        return parsed.scheme == "https" &&
            (host == "github.com" || host.endsWith(".github.com") || host == "objects.githubusercontent.com")
    }
}
