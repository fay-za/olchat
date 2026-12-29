package com.olchat.app.domain.update

/** A newer app release found on GitHub. */
data class UpdateInfo(
    val latestTag: String,
    val latestVersion: String,
    val currentVersion: String,
    /** Release page to open (https only). */
    val url: String,
    val title: String = "",
    /** First useful line of the release notes (never the whole changelog). */
    val notes: String = "",
)

/**
 * Pure update-check rules (unit-tested): compares the installed versionName with the tag of the latest GitHub
 * release (`v0.12.1`, `0.12`, `1.0.0-beta` ...). Drafts, pre-releases and unparseable tags never trigger a notice.
 */
object UpdateChecker {
    const val GITHUB_REPO = "fay-za/olchat"
    const val LATEST_RELEASE_API = "https://api.github.com/repos/fay-za/olchat/releases/latest"
    const val RELEASES_PAGE = "https://github.com/fay-za/olchat/releases/latest"

    fun releasePage(tag: String): String = "https://github.com/$GITHUB_REPO/releases/tag/$tag"

    /** "v0.12.1" / "0.12.1-rc1" -> [0, 12, 1]; null when it is not a dotted numeric version. */
    fun parseVersion(raw: String?): List<Int>? {
        val text = raw?.trim()?.removePrefix("v")?.removePrefix("V") ?: return null
        val core = text.substringBefore('-').substringBefore('+').trim()
        if (core.isEmpty()) return null
        return core.split('.').map { it.toIntOrNull() ?: return null }.takeIf { it.isNotEmpty() }
    }

    fun compareVersions(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    fun isNewer(latestTag: String?, currentVersion: String?): Boolean {
        val latest = parseVersion(latestTag) ?: return false
        val current = parseVersion(currentVersion) ?: return false
        return compareVersions(latest, current) > 0
    }

    fun normalizeVersion(tag: String): String = parseVersion(tag)?.joinToString(".") ?: tag.trim()

    /**
     * Builds the update notice from a GitHub "latest release" payload. Returns null for drafts, pre-releases,
     * unparseable tags or when the installed version is already current.
     */
    fun fromRelease(
        tag: String?, htmlUrl: String?, title: String?, notes: String?,
        draft: Boolean, prerelease: Boolean, currentVersion: String,
    ): UpdateInfo? {
        if (draft || prerelease) return null
        val t = tag?.trim().orEmpty()
        if (t.isEmpty() || !isNewer(t, currentVersion)) return null
        val firstLine = notes.orEmpty().lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("---") }
            .map { it.trimStart('-', '*', '•', ' ').trim() }
            .firstOrNull { it.isNotEmpty() }.orEmpty()
        return UpdateInfo(
            latestTag = t, latestVersion = normalizeVersion(t), currentVersion = currentVersion,
            url = htmlUrl?.trim()?.takeIf { it.startsWith("https://") } ?: releasePage(t),
            title = title.orEmpty().trim(), notes = firstLine.take(200),
        )
    }
}
