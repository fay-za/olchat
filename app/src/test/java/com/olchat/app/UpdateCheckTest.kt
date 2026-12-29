package com.olchat.app

import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.data.update.GitHubRelease
import com.olchat.app.domain.update.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    @Test fun parsesDottedVersionsWithOptionalVAndSuffixes() {
        assertEquals(listOf(0, 12, 1), UpdateChecker.parseVersion("v0.12.1"))
        assertEquals(listOf(0, 12, 1), UpdateChecker.parseVersion(" 0.12.1-rc1 "))
        assertEquals(listOf(1, 0, 0), UpdateChecker.parseVersion("V1.0.0+build7"))
        assertEquals(listOf(2), UpdateChecker.parseVersion("v2"))
        assertNull(UpdateChecker.parseVersion(null)); assertNull(UpdateChecker.parseVersion("")); assertNull(UpdateChecker.parseVersion("nightly"))
        assertNull(UpdateChecker.parseVersion("v1.x.0")); assertNull(UpdateChecker.parseVersion("v"))
        assertEquals("0.12.1", UpdateChecker.normalizeVersion("v0.12.1")); assertEquals("weird", UpdateChecker.normalizeVersion("weird"))
    }

    @Test fun newerOnlyWhenLatestIsStrictlyGreater() {
        assertTrue(UpdateChecker.isNewer("v0.12.1", "0.12.0"))
        assertFalse(UpdateChecker.isNewer("v0.12.0", "0.12.1"))
        assertFalse(UpdateChecker.isNewer("v0.12.0", "0.12.0"))
        assertFalse(UpdateChecker.isNewer("v0.12", "0.12.0"))   // missing parts count as zero
        assertTrue(UpdateChecker.isNewer("v0.13", "0.12.9"))
        assertTrue(UpdateChecker.isNewer("v0.12.10", "0.12.9")) // numeric, not string, comparison
        assertTrue(UpdateChecker.isNewer("v1.0.0", "0.99.99"))
        assertFalse(UpdateChecker.isNewer("latest", "0.12.0")); assertFalse(UpdateChecker.isNewer("v0.13.0", null))
        assertTrue(UpdateChecker.isNewer("v0.12.1-debug", "0.12.0"))
    }

    @Test fun releasePayloadBecomesANoticeOnlyForNewerStableReleases() {
        val info = UpdateChecker.fromRelease("v0.12.2", "https://github.com/fay-za/olchat/releases/tag/v0.12.2", "OLChat 0.12.2", "# OLchat 0.12.2\n- Fix the swipe direction\n- More", draft = false, prerelease = false, currentVersion = "0.12.1")
        assertEquals("v0.12.2", info?.latestTag); assertEquals("0.12.2", info?.latestVersion); assertEquals("0.12.1", info?.currentVersion)
        assertEquals("https://github.com/fay-za/olchat/releases/tag/v0.12.2", info?.url)
        assertEquals("Fix the swipe direction", info?.notes) // first non-heading line only
        assertNull(UpdateChecker.fromRelease("v0.12.2", "https://x", "", "", draft = true, prerelease = false, currentVersion = "0.12.1"))
        assertNull(UpdateChecker.fromRelease("v0.12.2", "https://x", "", "", draft = false, prerelease = true, currentVersion = "0.12.1"))
        assertNull(UpdateChecker.fromRelease("v0.12.1", "https://x", "", "", draft = false, prerelease = false, currentVersion = "0.12.1"))
        assertNull(UpdateChecker.fromRelease("v0.11.9", "https://x", "", "", draft = false, prerelease = false, currentVersion = "0.12.1"))
        assertNull(UpdateChecker.fromRelease("", "https://x", "", "", draft = false, prerelease = false, currentVersion = "0.12.1"))
        // missing or non-https release URL falls back to the release page for the tag
        val fallback = UpdateChecker.fromRelease("v0.13.0", "javascript:alert(1)", null, null, draft = false, prerelease = false, currentVersion = "0.12.1")
        assertEquals("https://github.com/fay-za/olchat/releases/tag/v0.13.0", fallback?.url)
        assertEquals("", fallback?.notes)
        assertTrue(fallback!!.notes.length <= 200)
    }

    @Test fun githubReleaseJsonDecodes() {
        val json = """{"tag_name":"v0.12.3","html_url":"https://github.com/fay-za/olchat/releases/tag/v0.12.3","name":"OLChat 0.12.3","body":"- Fix","draft":false,"prerelease":false,"extra":{"ignored":1}}"""
        val rel = OLChatJson.decodeFromString<GitHubRelease>(json)
        assertEquals("v0.12.3", rel.tag_name); assertEquals("OLChat 0.12.3", rel.name); assertFalse(rel.draft); assertFalse(rel.prerelease)
        val info = UpdateChecker.fromRelease(rel.tag_name, rel.html_url, rel.name, rel.body, rel.draft, rel.prerelease, "0.12.1")
        assertEquals("0.12.3", info?.latestVersion); assertEquals("Fix", info?.notes)
    }
}
