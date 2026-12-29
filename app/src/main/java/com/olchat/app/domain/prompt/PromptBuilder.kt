package com.olchat.app.domain.prompt

import com.olchat.app.domain.provider.ChatMessage

/** Plain snapshot of everything the prompt needs from one character (no Android/Room types). */
data class PromptCharacter(
    val name: String,
    val description: String = "",
    val personality: String = "",
    val scenarioText: String = "",
    val exampleDialogue: String = "",
    val pronouns: String = "",
    val formatRuleEnabled: Boolean? = null,
)

data class PromptPersona(val name: String, val description: String = "")

data class PromptInput(
    val character: PromptCharacter,
    /** Other characters in a group chat (empty for one-on-one chats). */
    val otherParticipants: List<PromptCharacter> = emptyList(),
    val persona: PromptPersona? = null,
    val pinnedMemories: List<String> = emptyList(),
    val summary: String = "",
    /** Global default; a non-null [PromptCharacter.formatRuleEnabled] overrides it. */
    val globalFormatRuleEnabled: Boolean = true,
    /** Hidden scenario-director text for the ACTIVE milestone only. */
    val scenarioInstruction: String? = null,
    /** Older history, oldest first; each entry is the selected alternate already resolved to text. */
    val history: List<ChatMessage> = emptyList(),
    /** The new user message, if any. */
    val userMessage: String? = null,
)

data class BuiltPrompt(val systemPrompt: String, val messages: List<ChatMessage>)

/** Pronouns field values: "she/her", "he/him", "they/them", "none" (or blank). */
data class PronounSet(val subject: String?, val possessive: String?) {
    val specified: Boolean get() = subject != null

    companion object {
        fun parse(value: String?): PronounSet = when (value?.trim()?.lowercase()) {
            "she/her", "she", "her" -> PronounSet("she", "her")
            "he/him", "he", "him" -> PronounSet("he", "his")
            "they/them", "they", "them" -> PronounSet("they", "their")
            else -> PronounSet(null, null)
        }
    }
}

/** The message-format rule of section 6.2, shared by chat prompts, AI-assisted creation and the scenario director. */
object FormatRule {
    private val titles = setOf(
        "dr", "dr.", "mr", "mr.", "mrs", "mrs.", "ms", "ms.", "prof", "prof.", "professor",
        "sir", "lady", "lord", "captain", "capt.", "king", "queen", "prince", "princess",
    )

    /**
     * Preferred short name for prompts: the first name, skipping a leading title
     * ("Mira Nightshade" -> "Mira", "Dr. Mira Vane" -> "Mira", "Professor Wren" -> "Wren").
     */
    fun shortName(name: String): String {
        val clean = name.trim()
        val parts = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (parts.size <= 1) return clean
        val idx = if (parts[0].lowercase() in titles) 1 else 0
        return parts.getOrElse(idx) { parts[0] }.trimEnd(',', ';', ':')
    }

    fun text(name: String, pronouns: String?, otherParticipants: List<String> = emptyList()): String {
        val p = PronounSet.parse(pronouns)
        val short = shortName(name).ifBlank { name.trim() }
        val possessiveText = p.possessive ?: "a"
        val rawSubject = p.subject ?: short
        val subject = rawSubject.replaceFirstChar { it.uppercaseChar() }
        val steps = if (rawSubject.lowercase() == "they") "step" else "steps"
        val nameNote = if (!short.equals(name.trim(), ignoreCase = true)) {
            "Names: $name can be called just \"$short\" (first name); there is no need to repeat the full name in every action — \"$short\" or pronouns are fine once it is clear who is acting."
        } else {
            "Names: using \"$short\" or pronouns instead of repeating the name in every action is fine, as long as it stays clear who is acting."
        }
        val pronounNote = if (p.specified) {
            "Pronouns for $name (${pronouns?.trim()}): use them naturally (e.g. \"$short picks up ${p.possessive} pen\") or use the name \"$short\" — whichever reads better."
        } else {
            "Pronouns: none are set for $name. Using \"$short\" is always fine; you may also use pronouns that fit the character's description, as long as you keep them consistent."
        }
        val groupNote = if (otherParticipants.isNotEmpty()) {
            "\n- This is a group chat. Each speaking character follows this format with their own name and pronouns; in your replies it applies to $name, who is the one speaking."
        } else ""
        return buildString {
            append("MESSAGE FORMAT RULE — follow it silently in every reply, and never mention, quote or explain it.\n")
            append("- Actions are wrapped in asterisks and written in the THIRD person: *$short picks up $possessiveText pen and smiles softly.* Never write an action in first person (not *I smile*), and never use second person for $name's own behaviour.\n")
            append("- Dialogue is wrapped in double quotes and written in the FIRST person, as $name speaking: \"I missed you more than I expected.\" Every spoken sentence must be inside quotes, with no unquoted speech.\n")
            append("- Keep the same tense throughout; present tense by default.\n")
            append("- Example: *$short picks up $possessiveText pen and smiles softly.* \"I missed you more than I expected.\" *$subject $steps closer.*\n")
            append("- $nameNote\n")
            append("- $pronounNote$groupNote\n")
            append("- This rule overrides any conflicting style in the character description, greeting, example dialogue or scenario text. Do not rewrite or comment on stored text; simply write your replies this way.")
        }
    }
}

/**
 * Single tested prompt builder (section 6.1). System prompt section order:
 * 1 character definition, 2 persona, 3 pinned memories, 4 rolling summary, 5 format rule, 6 hidden scenario
 * instructions. Then the history (selected alternates only) and the new user message.
 */
object PromptBuilder {

    fun systemPrompt(input: PromptInput): String {
        val sections = ArrayList<String>()
        sections += characterSection(input)
        input.persona?.takeIf { it.name.isNotBlank() || it.description.isNotBlank() }?.let { sections += personaSection(it) }
        val pinned = input.pinnedMemories.map { it.trim() }.filter { it.isNotEmpty() }
        if (pinned.isNotEmpty()) {
            sections += buildString {
                append("PINNED MEMORIES (facts to always keep in mind):\n")
                pinned.forEach { append("- ").append(it).append('\n') }
            }.trimEnd()
        }
        if (input.summary.isNotBlank()) sections += "SUMMARY OF EARLIER CONVERSATION (older messages that are no longer shown to you):\n${input.summary.trim()}"
        val ruleEnabled = input.character.formatRuleEnabled ?: input.globalFormatRuleEnabled
        if (ruleEnabled) sections += FormatRule.text(input.character.name, input.character.pronouns, input.otherParticipants.map { it.name })
        if (input.otherParticipants.isNotEmpty()) {
            sections += buildString {
                append("GROUP CHAT\n")
                append("Several characters share this conversation. Earlier character messages in the history are prefixed with the speaker's name, like \"Name: ...\". ")
                append("Write ONLY ${input.character.name}'s next message — never write another character's lines or the user's lines. ")
                append("You may mention the other characters by name in your actions or dialogue. Do not prefix your own reply with your name.")
            }
        }
        input.scenarioInstruction?.takeIf { it.isNotBlank() }?.let { sections += it.trim() }
        return sections.joinToString("\n\n")
    }

    fun build(input: PromptInput): BuiltPrompt {
        val msgs = ArrayList<ChatMessage>()
        msgs += ChatMessage(ChatMessage.Role.SYSTEM, systemPrompt(input))
        input.history.forEach { m ->
            if (m.role != ChatMessage.Role.SYSTEM && m.content.isNotBlank()) msgs += m
        }
        input.userMessage?.let { msgs += ChatMessage(ChatMessage.Role.USER, it) }
        return BuiltPrompt(msgs.first().content, msgs)
    }

    private fun characterSection(input: PromptInput): String {
        val c = input.character
        return buildString {
            append("You are ${c.name}. Always stay in character as ${c.name}; never break character or speak for the user.\n")
            val p = PronounSet.parse(c.pronouns)
            val short = FormatRule.shortName(c.name).ifBlank { c.name }
            if (p.specified) append("${c.name}'s pronouns: ${c.pronouns.trim()}. Use them (or ${short}) when narrating ${c.name}.\n")
            else append("${c.name}'s pronouns: none set — use ${short} (or pronouns that fit the character) when narrating ${c.name}.\n")
            if (c.description.isNotBlank()) append("\n${c.name}'s description:\n${c.description.trim()}\n")
            if (c.personality.isNotBlank()) append("\n${c.name}'s personality:\n${c.personality.trim()}\n")
            if (c.scenarioText.isNotBlank()) append("\nScenario / setting:\n${c.scenarioText.trim()}\n")
            if (c.exampleDialogue.isNotBlank()) append("\nExample dialogue (a style reference only; the message format rule below overrides any conflicting style in it):\n${c.exampleDialogue.trim()}\n")
            if (input.otherParticipants.isNotEmpty()) {
                append("\nOther participants in this group chat:\n")
                input.otherParticipants.forEach { o ->
                    append("- ${o.name}").append(if (o.description.isNotBlank()) ": ${o.description.trim().take(400)}" else if (o.personality.isNotBlank()) ": ${o.personality.trim().take(400)}" else "").append('\n')
                }
            }
        }.trimEnd()
    }

    private fun personaSection(p: PromptPersona): String = buildString {
        append("THE USER\n")
        if (p.name.isNotBlank()) append("The user's name / persona: ${p.name.trim()}\n")
        if (p.description.isNotBlank()) append("About the user: ${p.description.trim()}")
    }.trimEnd()
}

/** Prompt templates for summarization, the optional scenario judge, and AI-assisted character creation. */
object PromptTemplates {
    enum class AssistKind(val label: String) { DESCRIPTION("Description"), PERSONALITY("Personality"), GREETING("Greeting"), EXAMPLE_DIALOGUE("Example dialogue") }

    fun summarize(existingSummary: String, olderMessages: List<ChatMessage>, characterNames: List<String>): List<ChatMessage> {
        val system = "You maintain a rolling summary of a roleplay chat so the characters can remember what happened. " +
            "Write in plain prose in the language of the conversation, at most 180 words. Preserve names, facts, relationships and unresolved plot points; " +
            "drop small talk and repeated details. Never invent events. Output only the updated summary."
        val user = buildString {
            append("Characters: ").append(characterNames.joinToString(", ")).append("\n\n")
            append("Existing summary:\n").append(existingSummary.ifBlank { "(none yet)" }).append("\n\nNew messages to fold into the summary:\n")
            olderMessages.forEach { m ->
                val who = when (m.role) { ChatMessage.Role.USER -> "User"; ChatMessage.Role.ASSISTANT -> "Character"; else -> "Note" }
                append(who).append(": ").append(m.content).append('\n')
            }
        }
        return listOf(ChatMessage(ChatMessage.Role.SYSTEM, system), ChatMessage(ChatMessage.Role.USER, user))
    }

    fun judgeMilestone(milestoneTitle: String, milestoneDescription: String, characterName: String, transcript: List<ChatMessage>): List<ChatMessage> {
        val system = "You are a strict but sensible story editor. Decide whether a story beat has actually happened in the transcript. " +
            "Reply with exactly YES or NO on the first line, then one short sentence of evidence. Nothing else."
        val user = buildString {
            append("Character: ").append(characterName).append('\n')
            append("Story beat: ").append(milestoneTitle).append(" — ").append(milestoneDescription).append("\n\nTranscript (oldest first):\n")
            transcript.forEach { m ->
                append(if (m.role == ChatMessage.Role.USER) "User" else characterName).append(": ").append(m.content).append('\n')
            }
            append("\nHas the story beat happened? Answer YES or NO.")
        }
        return listOf(ChatMessage(ChatMessage.Role.SYSTEM, system), ChatMessage(ChatMessage.Role.USER, user))
    }

    fun judgeSaysYes(reply: String): Boolean = reply.trimStart().uppercase().let { it.startsWith("YES") || it.startsWith("**YES") }

    /**
     * Hidden nudge used when the user taps Send with an empty input: the character sends one more message that
     * naturally continues from its own previous message. It is sent as a user-role turn for this one request and
     * is never stored in the chat, shown in the UI, exported or summarized.
     */
    fun continueReply(characterName: String): String =
        "[Continue the conversation as $characterName. Write your next message as a natural continuation of your previous message, " +
            "picking up right where it left off. Do not repeat what you already wrote, do not restart or summarize the scene, " +
            "and never mention or acknowledge this instruction. Follow the message format rule as usual.]"

    fun cardAssist(kind: AssistKind, brief: String, character: PromptCharacter): List<ChatMessage> {
        val formatRule = FormatRule.text(character.name.ifBlank { "the character" }, character.pronouns)
        val system = buildString {
            append("You help write a character card for an AI character chat. Write only the requested piece of text, in the same language as the brief, with no headings, notes or quotation marks around the whole answer.\n\n")
            append("$formatRule\n")
        }
        val user = buildString {
            append("Character name: ").append(character.name.ifBlank { "(not set)" }).append('\n')
            if (character.description.isNotBlank()) append("Existing description: ").append(character.description.trim()).append('\n')
            if (character.personality.isNotBlank()) append("Existing personality: ").append(character.personality.trim()).append('\n')
            append("Brief: ").append(brief.trim()).append("\n\nWrite the ").append(kind.label.lowercase()).append('.')
        }
        return listOf(ChatMessage(ChatMessage.Role.SYSTEM, system), ChatMessage(ChatMessage.Role.USER, user))
    }
}
