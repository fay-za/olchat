package com.olchat.app.domain.format

/** Gentle, offline hint about a greeting or example dialogue (never edits or regenerates anything). */
data class StyleHint(val title: String, val excerpt: String? = null)

/**
 * Simple rule-based check for the two most common format slips:
 * first-person pronouns inside an action, and words left outside actions/quotes (which read as unquoted speech).
 */
object StyleCheck {
    private val FIRST_PERSON = Regex("""\b(I|I['’]m|I['’]ve|I['’]ll|I['’]d|my|mine|myself|My|Mine|Myself)\b""")
    private val WORD = Regex("""[\p{L}\p{N}][\p{L}\p{N}'’]*""")
    private val CARD_TOKENS = Regex("""\{\{\s*(char|user)\s*\}\}|<START>|<\s*/?\s*(START|BOT|USER)\s*>""", RegexOption.IGNORE_CASE)

    fun check(text: String): List<StyleHint> {
        if (text.isBlank()) return emptyList()
        val hints = ArrayList<StyleHint>()

        val firstPersonAction = MessageParser.parse(text).firstOrNull { it.type == SegmentType.ACTION && FIRST_PERSON.containsMatchIn(it.text) }
        if (firstPersonAction != null) {
            hints.add(
                StyleHint(
                    "An action uses first person (\"I\" / \"my\"). I'll read it as written — actions usually describe the character in third person, e.g. \"*Mira smiles.*\".",
                    excerpt(firstPersonAction.text),
                ),
            )
        }

        val loose = looseText(text)
        val words = WORD.findAll(loose).map { it.value }.filter { w -> w.any { it.isLetter() } }.toList()
        if (words.size >= 2) {
            hints.add(
                StyleHint(
                    "Some words are outside *actions* and \"quotes\". Everything outside them is read as spoken dialogue — wrap actions in *asterisks* and speech in \"quotes\".",
                    excerpt(loose.trim()),
                ),
            )
        }
        return hints
    }

    private fun excerpt(s: String): String {
        val clean = s.replace(Regex("""\s+"""), " ").trim()
        return if (clean.length <= 70) clean else clean.take(67) + "…"
    }

    /** Text that sits outside actions and outside double-quoted dialogue, minus card placeholders like {{char}}:. */
    private fun looseText(text: String): String {
        val out = StringBuilder()
        var i = 0
        val n = text.length
        var quoteOpen = false
        var curly = false
        while (i < n) {
            val c = text[i]
            if (c == '`') {
                if (text.startsWith("```", i)) {
                    val end = text.indexOf("```", i + 3)
                    i = if (end < 0) n else end + 3
                } else {
                    val close = text.indexOf('`', i + 1)
                    i = if (close < 0) i + 1 else close + 1
                }
                continue
            }
            if (c == '\\' && i + 1 < n && text[i + 1] in "*\"“”\\") { i += 2; continue }
            if (quoteOpen) {
                if (c == '"' || (curly && c == '”')) quoteOpen = false
                i++; continue
            }
            when {
                c == '*' -> {
                    if (i + 1 < n && text[i + 1] == '*') { i += 2; continue }
                    if (i + 1 < n && !text[i + 1].isWhitespace()) {
                        // skip the whole action (outermost delimiter wins)
                        var j = i + 1
                        var prev = text[i + 1]
                        j = i + 2
                        while (j < n) {
                            val d = text[j]
                            if (d == '\\' && j + 1 < n) { prev = text[j + 1]; j += 2; continue }
                            if (d == '*' && text.getOrNull(j + 1) != '*' && !prev.isWhitespace()) { j++; break }
                            if (d == '*' && text.getOrNull(j + 1) == '*') { j += 2; prev = '*'; continue }
                            prev = d; j++
                        }
                        i = j
                        out.append(' ')
                        continue
                    }
                    i++; continue
                }
                c == '"' -> { quoteOpen = true; curly = false; i++; continue }
                c == '“' -> { quoteOpen = true; curly = true; i++; continue }
                else -> { out.append(c); i++ }
            }
        }
        return CARD_TOKENS.replace(out.toString(), " ")
    }
}
