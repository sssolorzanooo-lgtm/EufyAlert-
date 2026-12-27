package com.example

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.UserPreferencesRepository
import com.example.ui.components.AppUpdateBanner
import com.example.ui.components.AppUpdatesSettingsCard
import com.example.ui.theme.EufyAlertTheme
import com.example.updates.AppReleaseInfo
import com.example.updates.AppUpdateManager
import com.example.updates.AppUpdateStatus
import com.example.updates.UpdateCheckResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppUpdateTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `manifest declares INTERNET, REQUEST_INSTALL_PACKAGES, and non-exported FileProvider`() {
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_PROVIDERS
        )
        val permissions = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(permissions.contains(Manifest.permission.INTERNET))
        assertTrue(permissions.contains(Manifest.permission.REQUEST_INSTALL_PACKAGES))

        val expectedAuthority = "${context.packageName}.fileprovider"
        val provider = pkgInfo.providers?.firstOrNull { it.authority == expectedAuthority }
        assertNotNull("Expected FileProvider with authority $expectedAuthority", provider)
        assertFalse("FileProvider must not be exported", provider!!.exported)
        assertTrue("FileProvider must grant URI permissions", provider.grantUriPermissions)
    }

    @Test
    fun `parseBuildNumberFromTag accepts build-N tags and rejects others`() {
        assertEquals(42, AppUpdateManager.parseBuildNumberFromTag("build-42"))
        assertEquals(7, AppUpdateManager.parseBuildNumberFromTag("BUILD-7"))
        assertEquals(1, AppUpdateManager.parseBuildNumberFromTag(" build-1 "))
        assertNull(AppUpdateManager.parseBuildNumberFromTag("v1.0"))
        assertNull(AppUpdateManager.parseBuildNumberFromTag("build-0"))
        assertNull(AppUpdateManager.parseBuildNumberFromTag("build-abc"))
        assertNull(AppUpdateManager.parseBuildNumberFromTag(""))
        assertNull(AppUpdateManager.parseBuildNumberFromTag(null))
    }

    @Test
    fun `isAllowedHttpsUrl accepts only GitHub HTTPS URLs`() {
        assertTrue(AppUpdateManager.isAllowedHttpsUrl("https://api.github.com/repos/a/b/releases/latest"))
        assertTrue(AppUpdateManager.isAllowedHttpsUrl("https://github.com/sssolorzanooo-lgtm/EufyAlert-/releases/download/build-5/app.apk"))
        assertTrue(AppUpdateManager.isAllowedHttpsUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))

        assertFalse(AppUpdateManager.isAllowedHttpsUrl("http://github.com/a/b/app.apk"))
        assertFalse(AppUpdateManager.isAllowedHttpsUrl("https://evil.example.com/app.apk"))
        assertFalse(AppUpdateManager.isAllowedHttpsUrl("https://github.com.evil.example/app.apk"))
        assertFalse(AppUpdateManager.isAllowedHttpsUrl("file:///sdcard/app.apk"))
    }

    @Test
    fun `parseLatestReleaseJson extracts APK asset and ignores non-APK or insecure assets`() {
        val json = """
            {
              "tag_name": "build-12",
              "body": "Bug fixes",
              "assets": [
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://github.com/sssolorzanooo-lgtm/EufyAlert-/releases/download/build-12/checksums.txt",
                  "size": 120
                },
                {
                  "name": "insecure.apk",
                  "browser_download_url": "http://github.com/sssolorzanooo-lgtm/EufyAlert-/releases/download/build-12/insecure.apk",
                  "size": 1000
                },
                {
                  "name": "EufyAlert-build-12.apk",
                  "browser_download_url": "https://github.com/sssolorzanooo-lgtm/EufyAlert-/releases/download/build-12/EufyAlert-build-12.apk",
                  "size": 2500000
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdateManager.parseLatestReleaseJson(json)
        assertNotNull(release)
        assertEquals(12, release!!.buildNumber)
        assertEquals("build-12", release.tagName)
        assertEquals("EufyAlert-build-12.apk", release.apkName)
        assertEquals(2_500_000L, release.sizeBytes)
        assertEquals("Bug fixes", release.releaseNotes)
    }

    @Test
    fun `shouldAutoCheckNow enforces daily 24 hour interval`() {
        val now = 1_760_000_000_000L
        assertTrue(AppUpdateManager.shouldAutoCheckNow(0L, now))
        assertFalse(AppUpdateManager.shouldAutoCheckNow(now - (24L * 60L * 60L * 1000L - 1_000L), now))
        assertTrue(AppUpdateManager.shouldAutoCheckNow(now - (24L * 60L * 60L * 1000L), now))
    }

    @Test
    fun `checkForUpdate sends no Authorization header and handles UpdateAvailable, UpToDate, 404, and no internet`() = runBlocking {
        var capturedAuthHeader: String? = "UNSET"
        var capturedUrl: String? = null

        val releaseJson = """
            {
              "tag_name": "build-5",
              "assets": [
                {
                  "name": "EufyAlert-build-5.apk",
                  "browser_download_url": "https://github.com/sssolorzanooo-lgtm/EufyAlert-/releases/download/build-5/EufyAlert-build-5.apk",
                  "size": 1024
                }
              ]
            }
        """.trimIndent()

        val availableClient = mockClient { request ->
            capturedAuthHeader = request.header("Authorization")
            capturedUrl = request.url.toString()
            jsonResponse(request, 200, releaseJson)
        }
        val availableResult = AppUpdateManager(availableClient).checkForUpdate(currentBuild = 3)
        assertNull("Update check must not send an Authorization header", capturedAuthHeader)
        assertEquals(AppUpdateManager.LATEST_RELEASE_URL, capturedUrl)
        assertTrue(availableResult is UpdateCheckResult.UpdateAvailable)
        assertEquals(5, (availableResult as UpdateCheckResult.UpdateAvailable).release.buildNumber)

        val upToDateResult = AppUpdateManager(availableClient).checkForUpdate(currentBuild = 5)
        assertTrue(upToDateResult is UpdateCheckResult.UpToDate)

        val notFoundClient = mockClient { request -> jsonResponse(request, 404, """{"message":"Not Found"}""") }
        val noReleaseResult = AppUpdateManager(notFoundClient).checkForUpdate(currentBuild = 1)
        assertTrue(noReleaseResult is UpdateCheckResult.NoReleaseYet)

        val offlineClient = mockClient { throw IOException("Unable to resolve host") }
        val errorResult = AppUpdateManager(offlineClient).checkForUpdate(currentBuild = 1)
        assertTrue(errorResult is UpdateCheckResult.Error)
        assertTrue((errorResult as UpdateCheckResult.Error).message.contains("No internet", ignoreCase = true))
    }

    @Test
    fun `downloadApk writes APK, reports progress, and cleans up part file on HTTP error or IOException`() = runBlocking {
        val fakeApkBytes = ByteArray(1024) { (it % 127).toByte() }
        val release = AppReleaseInfo(
            buildNumber = 9,
            tagName = "build-9",
            apkName = "EufyAlert-build-9.apk",
            downloadUrl = "https://github.com/sssolorzanooo-lgtm/EufyAlert-/releases/download/build-9/EufyAlert-build-9.apk",
            sizeBytes = fakeApkBytes.size.toLong()
        )
        val updatesDir = File(context.cacheDir, AppUpdateManager.UPDATES_DIR_NAME)

        val okClient = mockClient { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(fakeApkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                .build()
        }
        var lastDownloaded = 0L
        var lastTotal = 0L
        val success = AppUpdateManager(okClient).downloadApk(context, release) { downloaded, total ->
            lastDownloaded = downloaded
            lastTotal = total
        }
        assertTrue(success.isSuccess)
        val downloadedFile = success.getOrThrow()
        assertTrue(downloadedFile.exists())
        assertEquals(fakeApkBytes.size.toLong(), downloadedFile.length())
        assertEquals(fakeApkBytes.size.toLong(), lastDownloaded)
        assertEquals(fakeApkBytes.size.toLong(), lastTotal)

        val failHttpClient = mockClient { request -> jsonResponse(request, 500, "Server error") }
        val httpFailure = AppUpdateManager(failHttpClient).downloadApk(context, release) { _, _ -> }
        assertTrue(httpFailure.isFailure)
        assertTrue(updatesDir.listFiles()?.none { it.name.endsWith(".part") } == true)

        val failIoClient = mockClient { throw IOException("Connection reset") }
        val ioFailure = AppUpdateManager(failIoClient).downloadApk(context, release) { _, _ -> }
        assertTrue(ioFailure.isFailure)
        assertTrue(updatesDir.listFiles()?.none { it.name.endsWith(".part") } == true)

        // Verify FileProvider install intent on a valid APK inside cacheDir/updates.
        val validApk = File(updatesDir, "EufyAlert-build-9.apk").apply {
            parentFile?.mkdirs()
            writeBytes(fakeApkBytes)
        }
        val installIntent = AppUpdateManager.buildInstallIntent(context, validApk)
        assertEquals(Intent.ACTION_VIEW, installIntent.action)
        assertEquals("application/vnd.android.package-archive", installIntent.type)
        val uri = installIntent.data
        assertNotNull(uri)
        assertEquals("content", uri!!.scheme)
        assertEquals("${context.packageName}.fileprovider", uri.authority)
        assertTrue((installIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
    }

    @Test
    fun `UserPreferencesRepository persists lastUpdateCheckMillis`() = runBlocking {
        val repo = UserPreferencesRepository(context)
        val targetMillis = 1_760_123_456_789L
        try {
            repo.setLastUpdateCheckMillis(targetMillis)
            assertEquals(targetMillis, repo.preferences.first().lastUpdateCheckMillis)
        } finally {
            repo.setLastUpdateCheckMillis(0L)
        }
    }

    @Test
    fun `AppUpdateBanner shows Update and Later actions`() {
        var updated = false
        var deferred = false
        val release = sampleRelease(buildNumber = 7)

        composeTestRule.setContent {
            EufyAlertTheme {
                AppUpdateBanner(
                    release = release,
                    onUpdate = { updated = true },
                    onLater = { deferred = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("app_update_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("update_banner_later_button").performClick()
        composeTestRule.onNodeWithTag("update_banner_update_button").performClick()
        assertTrue(deferred)
        assertTrue(updated)
    }

    @Test
    fun `AppUpdatesSettingsCard renders version, actions, progress, permission guidance, no release, and errors`() {
        var checked = false
        var downloadedRelease: AppReleaseInfo? = null
        var openedPermSettings = false
        val release = sampleRelease(buildNumber = 15)
        val dummyApk = File(context.cacheDir, "updates/EufyAlert-build-15.apk")

        val statusState = androidx.compose.runtime.mutableStateOf<AppUpdateStatus>(AppUpdateStatus.Idle)

        composeTestRule.setContent {
            EufyAlertTheme {
                AppUpdatesSettingsCard(
                    versionName = "1.0",
                    versionCode = 3,
                    updateStatus = statusState.value,
                    onCheckForUpdates = { checked = true },
                    onDownloadUpdate = { downloadedRelease = it },
                    onOpenInstallPermissionSettings = { openedPermSettings = true },
                    onInstallDownloadedUpdate = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("settings_updates_current_version", useUnmergedTree = true)
            .assertTextContains("Version 1.0 (build 3)", substring = false)
        composeTestRule.onNodeWithTag("check_for_updates_button").performClick()
        assertTrue(checked)

        statusState.value = AppUpdateStatus.UpdateAvailable(release)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_updates_download_button").performClick()
        assertEquals(release, downloadedRelease)

        statusState.value = AppUpdateStatus.Downloading(release, 512_000L, 1_024_000L)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_updates_progress_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_updates_download_progress_text", useUnmergedTree = true)
            .assertTextContains("50%", substring = true)

        statusState.value = AppUpdateStatus.NeedsInstallPermission(release, dummyApk)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_updates_permission_guidance", useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_updates_allow_installs_button").performClick()
        assertTrue(openedPermSettings)

        statusState.value = AppUpdateStatus.NoReleaseYet
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_updates_status_text", useUnmergedTree = true)
            .assertTextContains("No release published yet.", substring = false)

        statusState.value = AppUpdateStatus.Error("No internet connection. Check your network and try again.")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_updates_status_text", useUnmergedTree = true)
            .assertTextContains("No internet connection", substring = true)
    }

    private fun sampleRelease(buildNumber: Int) = AppReleaseInfo(
        buildNumber = buildNumber,
        tagName = "build-$buildNumber",
        apkName = "EufyAlert-build-$buildNumber.apk",
        downloadUrl = "https://github.com/sssolorzanooo-lgtm/EufyAlert-/releases/download/build-$buildNumber/EufyAlert-build-$buildNumber.apk",
        sizeBytes = 1_024_000L
    )

    private fun mockClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain -> handler(chain.request()) }
            .build()

    private fun jsonResponse(request: Request, code: Int, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
}
