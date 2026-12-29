package com.olchat.app.domain.format

/**
 * Pure timing logic for Instant replies (section 6.5). Reveal is purely visual: the full raw text is
 * already saved to the database before the first word appears.
 */
object RevealTiming {
    const val MS_PER_WORD = 100L
    private val DELIMITERS = setOf('*', '"', '“', '”')

    /**
     * End indices (exclusive) in the marker-free raw text of every visible word.
     * Asterisks, quote marks, standalone punctuation and hidden markers never count as words.
     */
    fun wordEnds(raw: String): List<Int> {
        val text = ScenarioMarkers.strip(raw)
        val ends = ArrayList<Int>()
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            if (c.isWhitespace() || c in DELIMITERS) { i++; continue }
            var j = i
            var hasWordChar = false
            while (j < n && !text[j].isWhitespace() && text[j] !in DELIMITERS) {
                if (text[j].isLetterOrDigit()) hasWordChar = true
                j++
            }
            if (hasWordChar) ends.add(j)
            i = j
        }
        return ends
    }

    fun countWords(raw: String): Int = wordEnds(raw).size

    /** The raw prefix that shows exactly [revealedWords] visible words; delimiters stay hidden in place. */
    fun visibleText(raw: String, revealedWords: Int): String {
        val text = ScenarioMarkers.strip(raw)
        if (revealedWords <= 0) return ""
        val ends = wordEnds(text)
        if (revealedWords >= ends.size) return text
        return text.substring(0, ends[revealedWords - 1])
    }
}

/**
 * Word-by-word schedule: the first word appears at [startMs], then one more every [msPerWord].
 * A message with N words finishes at startMs + (N-1) * msPerWord.
 */
class RevealController(
    val raw: String,
    private val startMs: Long,
    private val msPerWord: Long = RevealTiming.MS_PER_WORD,
) {
    val totalWords: Int = RevealTiming.countWords(raw)
    val durationMs: Long = ((totalWords - 1).coerceAtLeast(0)) * msPerWord

    fun revealedWords(nowMs: Long): Int {
        if (totalWords == 0) return 0
        val elapsed = (nowMs - startMs).coerceAtLeast(0)
        return ((elapsed / msPerWord) + 1).coerceAtMost(totalWords.toLong()).toInt()
    }

    fun isComplete(nowMs: Long): Boolean = revealedWords(nowMs) >= totalWords

    fun textAt(nowMs: Long): String = RevealTiming.visibleText(raw, revealedWords(nowMs))

    fun completeText(): String = RevealTiming.visibleText(raw, totalWords)
}

/** What the chat screen should animate right now. */
data class RevealUi(val messageId: String, val raw: String, val startMs: Long)

/**
 * Decides whether a freshly generated message animates. Only the newest message generated live in this
 * session animates: reloaded chats, older messages, and sessions with system animations disabled show full text.
 */
object RevealPolicy {
    fun shouldAnimate(instantRepliesOn: Boolean, animationsEnabled: Boolean, isNewestLiveMessage: Boolean, liveMessageId: String?): Boolean =
        instantRepliesOn && animationsEnabled && isNewestLiveMessage && liveMessageId != null
}
