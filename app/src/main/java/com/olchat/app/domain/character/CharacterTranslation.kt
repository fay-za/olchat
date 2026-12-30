package com.olchat.app.domain.character

import com.olchat.app.domain.provider.ChatMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Translates a character card's text fields with the user's AI provider when copying a public character locally. */
object CharacterTranslation {
    data class Source(
        val name: String = "",
        val tagline: String = "",
        val description: String = "",
        val personality: String = "",
        val scenarioText: String = "",
        val greeting: String = "",
        val exampleDialogue: String = "",
        val category: String = "",
        val tags: List<String> = emptyList(),
    )

    data class Translated(
        val name: String,
        val tagline: String,
        val description: String,
        val personality: String,
        val scenarioText: String,
        val greeting: String,
        val exampleDialogue: String,
        val category: String,
        val tags: List<String>,
    )

    private val languageNames = mapOf(
        "en" to "English", "ru" to "Russian", "uk" to "Ukrainian", "es" to "Spanish", "fr" to "French",
    )

    fun languageName(code: String): String = languageNames[code] ?: "English"

    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    fun prompt(source: Source, targetCode: String): List<ChatMessage> {
        val language = languageName(targetCode)
        val system = "You translate AI character cards into $language. The user message is a JSON object with character fields. " +
            "Translate every string value and every tag into $language, keeping the same meaning, tone, formatting, line breaks, " +
            "*asterisk action* notation, dialogue quotation style, and any {{char}} or {{user}} placeholders. Do not add, remove, " +
            "summarize or censor content. Keep tags short. If a field is empty, leave it empty. Return only one valid JSON object " +
            "with exactly the same keys as the input, with no markdown fences, notes or explanation."
        val payload = buildJsonObject {
            put("name", JsonPrimitive(source.name))
            put("tagline", JsonPrimitive(source.tagline))
            put("description", JsonPrimitive(source.description))
            put("personality", JsonPrimitive(source.personality))
            put("scenarioText", JsonPrimitive(source.scenarioText))
            put("greeting", JsonPrimitive(source.greeting))
            put("exampleDialogue", JsonPrimitive(source.exampleDialogue))
            put("category", JsonPrimitive(source.category))
            put("tags", buildJsonArray { source.tags.forEach { add(JsonPrimitive(it)) } })
        }
        return listOf(
            ChatMessage(ChatMessage.Role.SYSTEM, system),
            ChatMessage(ChatMessage.Role.USER, payload.toString()),
        )
    }

    /**
     * Parses the model's JSON answer. Missing, blank or malformed fields keep the original value; tags are taken only
     * when the answer contains a non-empty array of strings. Throws if the answer contains no JSON object at all.
     */
    fun parse(reply: String, source: Source): Translated {
        val trimmed = reply.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        require(start >= 0 && end > start) { "The translation answer was not valid JSON." }
        val obj = json.parseToJsonElement(trimmed.substring(start, end + 1)).jsonObject
        fun text(key: String, fallback: String): String =
            obj[key]?.takeIf { it is JsonPrimitive }?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: fallback
        val tags = runCatching {
            obj["tags"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }?.filter { it.isNotEmpty() }
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: source.tags
        return Translated(
            name = text("name", source.name),
            tagline = text("tagline", source.tagline),
            description = text("description", source.description),
            personality = text("personality", source.personality),
            scenarioText = text("scenarioText", source.scenarioText),
            greeting = text("greeting", source.greeting),
            exampleDialogue = text("exampleDialogue", source.exampleDialogue),
            category = text("category", source.category),
            tags = tags,
        )
    }
}
