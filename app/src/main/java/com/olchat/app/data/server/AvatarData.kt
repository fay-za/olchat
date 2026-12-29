package com.olchat.app.data.server

import java.util.Base64

/**
 * Helpers for the avatar image published with a character: a JPEG compressed to about 16 KB, carried as a
 * `data:image/jpeg;base64,...` string in the server character row (`avatarUrl` on publish, `card.avatarData` when read).
 */
object AvatarData {
    /** Upload budget for one compressed avatar (binary JPEG bytes, before base64). */
    const val TARGET_BYTES = 16 * 1024
    private const val PREFIX = "data:image/jpeg;base64,"

    fun toDataUrl(jpeg: ByteArray): String = PREFIX + Base64.getEncoder().encodeToString(jpeg)

    /** Returns the decoded image bytes of a base64 image data URL (jpeg/png/webp), or null if it is not one. */
    fun bytesFrom(dataUrl: String?): ByteArray? {
        val text = dataUrl?.trim().orEmpty()
        val comma = text.indexOf(',')
        if (comma <= 0) return null
        val header = text.substring(0, comma).lowercase()
        if (!header.startsWith("data:image/") || !header.endsWith(";base64")) return null
        return runCatching { Base64.getDecoder().decode(text.substring(comma + 1).trim()) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
}
