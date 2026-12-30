package com.olchat.app.data.update

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.di.IoDispatcher
import com.olchat.app.domain.update.ReleaseAsset
import com.olchat.app.domain.update.UpdateChecker
import com.olchat.app.domain.update.UpdateInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class GitHubAsset(val name: String = "", val browser_download_url: String = "", val size: Long = 0)

@Serializable
data class GitHubRelease(
    val tag_name: String = "", val html_url: String = "", val name: String = "", val body: String = "",
    val draft: Boolean = false, val prerelease: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
)

/** State of the in-app OTA download (shared by the startup prompt and Settings → Updates). */
sealed interface UpdateDownloadState {
    data object Idle : UpdateDownloadState
    data class Downloading(val progress: Float?, val bytes: Long = 0, val total: Long = 0) : UpdateDownloadState
    data class Ready(val file: File, val version: String) : UpdateDownloadState
    data class Failed(val message: String) : UpdateDownloadState
}

enum class InstallOutcome { InstallerOpened, NeedsPermission, Failed }

/**
 * Checks GitHub for the latest OLChat release and downloads/installs its APK for in-app updates.
 * The APK is downloaded to cache/updates, checked to be the same app with a newer versionCode signed by the same
 * certificate as the installed app, then handed to Android's package installer through a FileProvider URI.
 */
@Singleton
class UpdateRepository @Inject constructor(
    private val client: OkHttpClient,
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val _download = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
    val download: StateFlow<UpdateDownloadState> = _download.asStateFlow()
    private val downloadMutex = Mutex()

    fun currentVersion(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty()

    private fun currentVersionCode(): Long = runCatching {
        PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0))
    }.getOrDefault(0L)

    suspend fun check(): UpdateInfo? = withContext(io) {
        val current = currentVersion()
        if (UpdateChecker.parseVersion(current) == null) return@withContext null
        runCatching {
            val request = Request.Builder().url(UpdateChecker.LATEST_RELEASE_API)
                .header("Accept", "application/vnd.github+json").header("User-Agent", "OLChat-Android").get().build()
            val response = client.newCall(request).execute()
            response.use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string().orEmpty()
                val rel = OLChatJson.decodeFromString<GitHubRelease>(body)
                val assets = rel.assets.map { ReleaseAsset(it.name, it.browser_download_url, it.size) }
                UpdateChecker.fromRelease(rel.tag_name, rel.html_url, rel.name, rel.body, rel.draft, rel.prerelease, current, assets)
            }
        }.getOrNull()
    }

    fun resetDownload() {
        if (_download.value !is UpdateDownloadState.Downloading) _download.value = UpdateDownloadState.Idle
    }

    /** Downloads and verifies the APK asset of [info]. Progress is published in [download]. */
    suspend fun downloadApk(info: UpdateInfo) {
        val url = info.apkUrl?.takeIf { it.startsWith("https://") }
        if (url == null) {
            _download.value = UpdateDownloadState.Failed("This release has no downloadable APK attached. Open the release page instead.")
            return
        }
        if (!downloadMutex.tryLock()) return
        try {
            _download.value = UpdateDownloadState.Downloading(null, 0, info.apkSizeBytes)
            withContext(io) {
                val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                val target = File(dir, "olchat-${info.latestVersion}.apk")
                val temp = File(dir, target.name + ".part")
                dir.listFiles()?.forEach { if (it.isFile && it != temp && it != target) it.delete() }
                try {
                    val request = Request.Builder().url(url)
                        .header("Accept", "application/vnd.github+json").header("User-Agent", "OLChat-Android").get().build()
                    client.newCall(request).execute().use { resp ->
                        if (!resp.isSuccessful) throw IOException("Download failed (HTTP ${resp.code}). Try again.")
                        val body = resp.body ?: throw IOException("The server returned an empty download.")
                        val total = body.contentLength().takeIf { it > 0 } ?: info.apkSizeBytes
                        var read = 0L
                        var lastEmit = 0L
                        body.byteStream().use { input ->
                            temp.outputStream().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    output.write(buffer, 0, n)
                                    read += n
                                    if (total > 0 && (read - lastEmit >= 128 * 1024 || read >= total)) {
                                        lastEmit = read
                                        _download.value = UpdateDownloadState.Downloading((read.toFloat() / total).coerceIn(0f, 1f), read, total)
                                    }
                                }
                            }
                        }
                        if (read <= 0L) throw IOException("The downloaded update file is empty. Try again.")
                        if (total > 0 && read != total) throw IOException("The download was incomplete. Try again.")
                    }
                    verifyApk(temp)
                    if (target.exists()) target.delete()
                    if (!temp.renameTo(target)) throw IOException("Could not save the update file.")
                    _download.value = UpdateDownloadState.Ready(target, info.latestVersion)
                } catch (e: Exception) {
                    temp.delete()
                    _download.value = UpdateDownloadState.Failed(friendlyDownloadError(e))
                }
            }
        } finally {
            downloadMutex.unlock()
        }
    }

    /** Checks the downloaded APK: same package, newer versionCode, signed by the same certificate(s) as this app. */
    private fun verifyApk(file: File) {
        val pm = context.packageManager
        val signerFlags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive: PackageInfo = pm.getPackageArchiveInfo(file.absolutePath, signerFlags)
            ?: throw IOException("The downloaded file is not a valid app package.")
        if (archive.packageName != context.packageName) throw IOException("The downloaded update belongs to a different app, so it was rejected.")
        val archiveCode = PackageInfoCompat.getLongVersionCode(archive)
        if (archiveCode <= currentVersionCode()) throw IOException("The downloaded update is not newer than the installed app, so it was rejected.")
        val installed = runCatching { pm.getPackageInfo(context.packageName, signerFlags) }.getOrNull()
            ?: throw IOException("Could not verify the installed app's signature.")
        val installedDigests = signerDigests(installed)
        val archiveDigests = signerDigests(archive)
        if (installedDigests.isEmpty() || archiveDigests.isEmpty() || archiveDigests.any { it !in installedDigests }) {
            throw IOException("The downloaded update is not signed by the same key as the installed OLChat app, so it was rejected.")
        }
    }

    private fun signerDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION") info.signatures
        } ?: return emptySet()
        return signatures.mapNotNull { sig ->
            runCatching {
                MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { b -> "%02x".format(b) }
            }.getOrNull()
        }.toSet()
    }

    private fun friendlyDownloadError(e: Exception): String = when (e) {
        is java.net.UnknownHostException -> "Couldn't reach GitHub. Check your connection and try again."
        is java.net.SocketTimeoutException -> "The download timed out. Try again."
        else -> e.message?.takeIf { it.isNotBlank() } ?: "The update download failed. Try again."
    }

    /** True when Android allows this app to hand APKs to the package installer (unknown-sources permission). */
    fun canInstallPackages(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Opens the system screen where the user allows "Install unknown apps" for OLChat. */
    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /**
     * Opens Android's package installer for a downloaded update. If the install-unknown-apps permission is missing,
     * opens the permission screen and returns [InstallOutcome.NeedsPermission] (call again after granting it).
     */
    fun installApk(context: Context, file: File): InstallOutcome {
        if (!file.exists()) return InstallOutcome.Failed
        if (!context.packageManager.canRequestPackageInstalls()) {
            openInstallPermissionSettings(context)
            return InstallOutcome.NeedsPermission
        }
        return try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.clipData = ClipData.newRawUri("apk", uri)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            InstallOutcome.InstallerOpened
        } catch (e: Exception) {
            InstallOutcome.Failed
        }
    }
}
