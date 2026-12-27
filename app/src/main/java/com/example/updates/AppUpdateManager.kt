package com.example.updates

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

data class AppReleaseInfo(
    val buildNumber: Int,
    val tagName: String,
    val apkName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val releaseNotes: String = ""
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: AppReleaseInfo) : UpdateCheckResult
    data class UpToDate(val currentBuild: Int, val latestBuild: Int?) : UpdateCheckResult
    data object NoReleaseYet : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

sealed interface AppUpdateStatus {
    data object Idle : AppUpdateStatus
    data object Checking : AppUpdateStatus
    data class UpdateAvailable(val release: AppReleaseInfo) : AppUpdateStatus
    data class UpToDate(val currentBuild: Int) : AppUpdateStatus
    data object NoReleaseYet : AppUpdateStatus
    data class Downloading(
        val release: AppReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateStatus
    data class ReadyToInstall(val release: AppReleaseInfo, val apkFile: File) : AppUpdateStatus
    data class NeedsInstallPermission(val release: AppReleaseInfo, val apkFile: File) : AppUpdateStatus
    data class Error(val message: String, val failedRelease: AppReleaseInfo? = null) : AppUpdateStatus
}

class AppUpdateManager(
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    suspend fun checkForUpdate(currentBuild: Int): UpdateCheckResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST_RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    return@withContext UpdateCheckResult.NoReleaseYet
                }
                if (!response.isSuccessful) {
                    return@withContext UpdateCheckResult.Error(
                        "Couldn't check for updates (HTTP ${response.code})."
                    )
                }
                val body = response.body?.string().orEmpty()
                val release = parseLatestReleaseJson(body)
                    ?: return@withContext UpdateCheckResult.NoReleaseYet
                if (release.buildNumber > currentBuild) {
                    UpdateCheckResult.UpdateAvailable(release)
                } else {
                    UpdateCheckResult.UpToDate(currentBuild, release.buildNumber)
                }
            }
        } catch (_: IOException) {
            UpdateCheckResult.Error("No internet connection. Check your network and try again.")
        } catch (_: Exception) {
            UpdateCheckResult.Error("Couldn't check for updates right now. Please try again.")
        }
    }

    suspend fun checkAndRecordIfSuccessful(
        currentBuild: Int,
        nowMillis: Long = System.currentTimeMillis(),
        onSaveTimestamp: suspend (Long) -> Unit
    ): UpdateCheckResult {
        val result = checkForUpdate(currentBuild)
        if (shouldSaveLastCheckTimestamp(result)) {
            onSaveTimestamp(nowMillis)
        }
        return result
    }

    suspend fun downloadApk(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!isAllowedHttpsUrl(release.downloadUrl)) {
            return@withContext Result.failure(IOException("Invalid update download link."))
        }

        val updatesDir = File(context.cacheDir, UPDATES_DIR_NAME).apply { mkdirs() }
        // Remove stale APK/temp files from earlier checks.
        updatesDir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.endsWith(".apk") || file.name.endsWith(".part"))) {
                runCatching { file.delete() }
            }
        }

        val targetFile = File(updatesDir, "EufyAlert-build-${release.buildNumber}.apk")
        val tempFile = File(updatesDir, "EufyAlert-build-${release.buildNumber}.apk.part")

        val request = Request.Builder()
            .url(release.downloadUrl)
            .header("Accept", "application/octet-stream")
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val finalUrl = response.request.url.toString()
                if (!response.request.isHttps || !isAllowedHttpsUrl(finalUrl)) {
                    throw IOException("Blocked unsafe redirect during update download.")
                }
                if (!response.isSuccessful) {
                    throw IOException("Download failed (HTTP ${response.code}).")
                }
                val body = response.body ?: throw IOException("Download failed: empty response.")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.sizeBytes
                var downloadedBytes = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            onProgress(downloadedBytes, totalBytes)
                        }
                        output.flush()
                    }
                }

                if (downloadedBytes <= 0L) {
                    throw IOException("Download failed: file was empty.")
                }
                if (targetFile.exists()) targetFile.delete()
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                Result.success(targetFile)
            }
        } catch (e: IOException) {
            runCatching { tempFile.delete() }
            Result.failure(IOException(e.message ?: "Download failed. Check your connection and try again."))
        } catch (_: Exception) {
            runCatching { tempFile.delete() }
            Result.failure(IOException("Download failed. Check your connection and try again."))
        }
    }

    companion object {
        const val GITHUB_OWNER = "sssolorzanooo-lgtm"
        const val GITHUB_REPO = "EufyAlert-"
        const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
        const val DAILY_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
        const val UPDATES_DIR_NAME = "updates"
        private const val USER_AGENT = "EufyAlert-Updater"
        private val BUILD_TAG_REGEX = Regex("^build-(\\d+)$", RegexOption.IGNORE_CASE)

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .build()

        fun shouldAutoCheckNow(lastCheckMillis: Long, nowMillis: Long): Boolean =
            lastCheckMillis <= 0L || (nowMillis - lastCheckMillis) >= DAILY_CHECK_INTERVAL_MS

        fun shouldSaveLastCheckTimestamp(result: UpdateCheckResult): Boolean = when (result) {
            is UpdateCheckResult.UpdateAvailable,
            is UpdateCheckResult.UpToDate,
            UpdateCheckResult.NoReleaseYet -> true
            is UpdateCheckResult.Error -> false
        }

        fun parseBuildNumberFromTag(tagName: String?): Int? {
            if (tagName.isNullOrBlank()) return null
            val match = BUILD_TAG_REGEX.matchEntire(tagName.trim()) ?: return null
            return match.groupValues[1].toIntOrNull()?.takeIf { it > 0 }
        }

        fun isAllowedHttpsUrl(rawUrl: String): Boolean {
            return runCatching {
                val uri = URI(rawUrl.trim())
                if (!uri.scheme.equals("https", ignoreCase = true)) return@runCatching false
                val host = uri.host?.lowercase(Locale.US) ?: return@runCatching false
                host == "api.github.com" ||
                    host == "github.com" ||
                    host.endsWith(".githubusercontent.com")
            }.getOrDefault(false)
        }

        fun parseLatestReleaseJson(jsonBody: String): AppReleaseInfo? {
            return runCatching {
                val root = JSONObject(jsonBody)
                val tagName = root.optString("tag_name").trim()
                val buildNumber = parseBuildNumberFromTag(tagName) ?: return@runCatching null
                val assets = root.optJSONArray("assets") ?: return@runCatching null
                var apkAsset: AppReleaseInfo? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name").trim()
                    val downloadUrl = asset.optString("browser_download_url").trim()
                    if (name.endsWith(".apk", ignoreCase = true) && isAllowedHttpsUrl(downloadUrl)) {
                        apkAsset = AppReleaseInfo(
                            buildNumber = buildNumber,
                            tagName = tagName,
                            apkName = name,
                            downloadUrl = downloadUrl,
                            sizeBytes = asset.optLong("size", 0L).coerceAtLeast(0L),
                            releaseNotes = root.optString("body").trim()
                        )
                        break
                    }
                }
                apkAsset
            }.getOrNull()
        }

        fun canInstallUnknownApps(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
            } else {
                true
            }
        }

        fun buildUnknownAppsSettingsIntent(context: Context): Intent =
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        fun openUnknownAppsSettings(context: Context) {
            val intent = buildUnknownAppsSettingsIntent(context)
            runCatching {
                context.startActivity(intent)
            }.onFailure {
                val fallback = Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(fallback) }
            }
        }

        fun buildInstallIntent(context: Context, apkFile: File): Intent {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            return Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        fun launchInstaller(context: Context, apkFile: File): Boolean {
            if (!apkFile.exists() || !apkFile.isFile) return false
            val updatesDir = File(context.cacheDir, UPDATES_DIR_NAME)
            val insideUpdatesDir = runCatching {
                apkFile.canonicalPath.startsWith(updatesDir.canonicalPath + File.separator)
            }.getOrDefault(false)
            if (!insideUpdatesDir) return false
            return runCatching {
                context.startActivity(buildInstallIntent(context, apkFile))
                true
            }.getOrDefault(false)
        }
    }
}
