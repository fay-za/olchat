package com.olchat.app.data.update

import android.content.Context
import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.di.IoDispatcher
import com.olchat.app.domain.update.UpdateChecker
import com.olchat.app.domain.update.UpdateInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class GitHubRelease(
    val tag_name: String = "", val html_url: String = "", val name: String = "", val body: String = "",
    val draft: Boolean = false, val prerelease: Boolean = false,
)

/** Checks GitHub for the latest OLChat release. Failures (offline, rate limit, odd payloads) simply mean "no notice". */
@Singleton
class UpdateRepository @Inject constructor(
    private val client: OkHttpClient,
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    fun currentVersion(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty()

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
                UpdateChecker.fromRelease(rel.tag_name, rel.html_url, rel.name, rel.body, rel.draft, rel.prerelease, current)
            }
        }.getOrNull()
    }
}
