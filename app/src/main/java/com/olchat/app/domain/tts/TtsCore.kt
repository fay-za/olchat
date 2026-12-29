package com.olchat.app.domain.tts

import java.security.MessageDigest

data class TtsVoice(val id: String, val name: String)

/** Splits text into chunks at sentence boundaries so streaming playback can start before the whole text is synthesized. */
object TtsChunker {
    fun chunk(text: String, maxChars: Int): List<String> {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= maxChars) return listOf(clean)
        val chunks = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            val s = current.toString().trim()
            if (s.isNotEmpty()) chunks.add(s)
            current.setLength(0)
        }
        // split into sentences (keeping the terminator)
        val sentences = Regex("""[^.!?…\n]+[.!?…]*["')\]]*""").findAll(clean).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
        for (sentence in sentences) {
            var s = sentence
            while (s.length > maxChars) {
                // a single sentence longer than the limit: hard-split on a space (or mid-word as a last resort)
                val cut = s.lastIndexOf(' ', maxChars).takeIf { it > maxChars / 2 } ?: maxChars
                val head = s.substring(0, cut).trim()
                if (current.isNotEmpty() && current.length + 1 + head.length > maxChars) flush()
                if (head.isNotEmpty()) chunks.add(head)
                s = s.substring(cut).trim()
            }
            if (s.isEmpty()) continue
            if (current.isNotEmpty() && current.length + 1 + s.length > maxChars) flush()
            if (current.isNotEmpty()) current.append(' ')
            current.append(s)
        }
        flush()
        return chunks
    }
}

data class TtsCacheEntry(val name: String, val size: Long, val lastUsed: Long)

/** Tiny file-system abstraction so the cache can be tested without disk or Android. */
interface TtsCacheFs {
    fun read(name: String): ByteArray?
    fun write(name: String, bytes: ByteArray)
    fun delete(name: String)
    fun list(): List<TtsCacheEntry>
    fun touch(name: String, now: Long)
}

/**
 * Generated audio cache: replaying a message never pays for the same synthesis twice.
 * Keys include provider, voice, model, synthesis settings and text. Oldest-used entries are evicted first.
 */
class TtsCache(private val fs: TtsCacheFs, private val maxBytes: () -> Long, private val now: () -> Long) {

    fun key(provider: String, model: String, voice: String, extra: String, text: String): String =
        sha256(listOf(provider, model, voice, extra, text).joinToString("\u0000"))

    fun get(key: String): ByteArray? {
        val bytes = fs.read(key) ?: return null
        fs.touch(key, now())
        return bytes
    }

    fun has(key: String): Boolean = fs.list().any { it.name == key }

    fun put(key: String, bytes: ByteArray) {
        fs.write(key, bytes)
        fs.touch(key, now())
        evict(protect = key)
    }

    fun evict(protect: String? = null) {
        val limit = maxBytes().coerceAtLeast(0)
        val entries = fs.list().sortedBy { it.lastUsed }
        var total = entries.sumOf { it.size }
        for (e in entries) {
            if (total <= limit) break
            if (e.name == protect) continue
            fs.delete(e.name)
            total -= e.size
        }
    }

    fun clear() {
        fs.list().forEach { fs.delete(it.name) }
    }

    fun sizeBytes(): Long = fs.list().sumOf { it.size }

    fun entryCount(): Int = fs.list().size

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
