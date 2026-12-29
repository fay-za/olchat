package com.olchat.app.domain.format

enum class SegmentType { ACTION, DIALOGUE }

/** One rendered piece of a raw message. [text] has its delimiters removed and is trimmed. */
data class Segment(val type: SegmentType, val text: String)

/** Hidden scenario markers live in raw text only until the message is stored; they never reach the UI. */
object ScenarioMarkers {
    const val DONE = "[[milestone_done]]"
    private val MARKER = Regex("""\[\[\s*milestone_done\s*\]\]""", RegexOption.IGNORE_CASE)

    fun containsMarker(text: String): Boolean = MARKER.containsMatchIn(text)

    /** Strips completion markers and trims leftover trailing whitespace. */
    fun extractAndStrip(text: String): Pair<String, Boolean> {
        val found = MARKER.containsMatchIn(text)
        if (!found) return text to false
        return MARKER.replace(text, "").trimEnd() to true
    }

    fun strip(text: String): String = if (MARKER.containsMatchIn(text)) MARKER.replace(text, "") else text
}

/**
 * The single message parser used for rendering, TTS, copy and the style check (section 6.3).
 *
 * - `*...*` is an action, `"..."` / “...” is dialogue, everything else is dialogue.
 * - The outermost delimiter wins: quotes inside actions and asterisks inside quotes are literal.
 * - An opening `*` must be followed by a non-space and a closing `*` must be preceded by a non-space,
 *   so `5 * 3` is plain text. `**bold**` is emphasis, never an action. A backslash escapes `* " “ ” \ `.
 * - Markers inside code spans/blocks are literal.
 * - While streaming (and at the end of a finished message) an unclosed action or quote runs to the end.
 */
object MessageParser {
    private enum class Mode { DIALOGUE, ACTION }
    private const val ESCAPABLE = "*\"“”\\`"

    fun parse(raw: String, streaming: Boolean = false): List<Segment> {
        val text = ScenarioMarkers.strip(raw)
        val out = ArrayList<Segment>()
        val buf = StringBuilder()
        var mode = Mode.DIALOGUE
        var quoteOpen = false
        var quoteCurly = false

        fun flush() {
            val trimmed = buf.toString().trim()
            if (trimmed.isNotEmpty()) out.add(Segment(if (mode == Mode.ACTION) SegmentType.ACTION else SegmentType.DIALOGUE, trimmed))
            buf.setLength(0)
        }

        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            // Code spans and fenced blocks are copied verbatim in every mode.
            if (c == '`') {
                if (text.startsWith("```", i)) {
                    val end = text.indexOf("```", i + 3)
                    val stop = if (end < 0) n else end + 3
                    buf.append(text, i, stop); i = stop; continue
                }
                val lineEnd = text.indexOf('\n', i + 1).let { if (it < 0) n else it }
                val close = text.indexOf('`', i + 1)
                if (close in (i + 1) until lineEnd) {
                    buf.append(text, i, close + 1); i = close + 1; continue
                }
                buf.append(c); i++; continue
            }
            if (c == '\\' && i + 1 < n && text[i + 1] in ESCAPABLE) {
                buf.append(text[i + 1]); i += 2; continue
            }
            if (mode == Mode.ACTION) {
                if (c == '*') {
                    if (i + 1 < n && text[i + 1] == '*') { buf.append("**"); i += 2; continue }
                    val prev = if (buf.isNotEmpty()) buf[buf.length - 1] else ' '
                    if (!prev.isWhitespace()) { flush(); mode = Mode.DIALOGUE; i++; continue }
                }
                buf.append(c); i++; continue
            }
            if (quoteOpen) {
                if (c == '"' || (quoteCurly && c == '”')) { quoteOpen = false; i++; continue }
                buf.append(c); i++; continue
            }
            when (c) {
                '*' -> {
                    if (i + 1 < n && text[i + 1] == '*') { buf.append("**"); i += 2 }
                    else if (i + 1 < n && !text[i + 1].isWhitespace()) { flush(); mode = Mode.ACTION; i++ }
                    else { buf.append('*'); i++ }
                }
                '"' -> { quoteOpen = true; quoteCurly = false; i++ }
                '“' -> { quoteOpen = true; quoteCurly = true; i++ }
                else -> { buf.append(c); i++ }
            }
        }
        flush()
        return out
    }

    /** Just the spoken words (dialogue segments) joined with spaces; used for "Copy dialogue only" and TTS. */
    fun dialogueOnly(raw: String): String = parse(raw).filter { it.type == SegmentType.DIALOGUE }.joinToString(" ") { it.text }

    fun actionsOnly(raw: String): String = parse(raw).filter { it.type == SegmentType.ACTION }.joinToString(" ") { it.text }

    /** Text read aloud: dialogue only, or actions + dialogue when [includeActions] is on. Quote marks are never spoken. */
    fun speechText(raw: String, includeActions: Boolean): String =
        parse(raw).filter { includeActions || it.type == SegmentType.DIALOGUE }.joinToString(" ") { it.text }
}

/** Splits segment text into plain and **bold** runs; unmatched `**` stays literal. */
object BoldText {
    fun split(text: String): List<Pair<String, Boolean>> {
        val parts = ArrayList<Pair<String, Boolean>>()
        val plain = StringBuilder()
        fun flushPlain() {
            if (plain.isNotEmpty()) { parts.add(plain.toString() to false); plain.setLength(0) }
        }
        var i = 0
        while (i < text.length) {
            if (text.startsWith("**", i)) {
                val close = text.indexOf("**", i + 2)
                if (close > i + 2) {
                    flushPlain()
                    parts.add(text.substring(i + 2, close) to true)
                    i = close + 2
                    continue
                }
                plain.append("**"); i += 2; continue
            }
            plain.append(text[i]); i++
        }
        flushPlain()
        return parts
    }
}
