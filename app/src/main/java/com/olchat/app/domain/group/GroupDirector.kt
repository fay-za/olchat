package com.olchat.app.domain.group

/**
 * Group chat turn-taking (pure logic, unit-tested). No AI call is needed to decide who speaks:
 * - an explicit `@Name` mention in the user's newest message picks that character;
 * - otherwise speakers rotate round-robin after the last character who spoke;
 * - a single-character chat always returns that character.
 */
object GroupDirector {
    fun nextSpeakerId(characterIds: List<String>, lastSpeakerId: String?, userText: String?, namesById: Map<String, String>): String? {
        if (characterIds.isEmpty()) return null
        if (characterIds.size == 1) return characterIds.first()
        if (!userText.isNullOrBlank()) {
            val text = userText.lowercase()
            val mentioned = characterIds.firstOrNull { id ->
                val name = namesById[id]?.trim()?.lowercase().orEmpty()
                name.isNotEmpty() && text.contains("@$name")
            }
            if (mentioned != null) return mentioned
        }
        val idx = lastSpeakerId?.let { characterIds.indexOf(it) } ?: -1
        return characterIds[(idx + 1) % characterIds.size]
    }

    /** Prefix for a character's history message in a group chat ("Mira: "), or "" when [characterNames] is empty (one-on-one). */
    fun speakerPrefix(characterNames: Map<String, String>, characterId: String?): String {
        if (characterNames.isEmpty()) return ""
        val name = characterId?.let { characterNames[it] } ?: characterNames.values.firstOrNull() ?: "Character"
        return "$name: "
    }

    /** All `@Name` mentions found in [userText], in the order the names appear. */
    fun mentionedIds(characterIds: List<String>, userText: String?, namesById: Map<String, String>): List<String> {
        if (userText.isNullOrBlank()) return emptyList()
        val text = userText.lowercase()
        return characterIds.filter { id ->
            val name = namesById[id]?.trim()?.lowercase().orEmpty()
            name.isNotEmpty() && text.contains("@$name")
        }
    }
}
