package com.olchat.app.domain.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32

class CardFormatException(message: String) : Exception(message)

/** Plain card fields (no Room types) so import/export is pure and unit-testable. */
data class CardContent(
    val name: String = "",
    val tagline: String = "",
    val description: String = "",
    val personality: String = "",
    val scenarioText: String = "",
    val greeting: String = "",
    val exampleDialogue: String = "",
    val pronouns: String = "none",
    val tags: List<String> = emptyList(),
    val category: String = "",
    val language: String = "en",
    val voiceId: String? = null,
    val ttsProvider: String? = null,
    val formatRuleEnabled: Boolean? = null,
    val creator: String = "",
    val creatorNotes: String = "",
    val characterVersion: String = "",
)

/**
 * Character Card V2 (section 7). OLChat extras (pronouns, tagline, category, language, voice, format rule)
 * live in `data.extensions.olchat`, so other apps keep reading the standard fields unchanged.
 * PNG cards carry the JSON as base64 in a tEXt chunk with the keyword "chara".
 */
object CharacterCardCodec {
    private val cardJson = Json { ignoreUnknownKeys = true; isLenient = true; prettyPrint = true; encodeDefaults = true; explicitNulls = false }
    private val readJson = Json { ignoreUnknownKeys = true; isLenient = true }
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun isPng(bytes: ByteArray): Boolean = bytes.size > 8 && PNG_SIGNATURE.indices.all { bytes[it] == PNG_SIGNATURE[it] }

    fun decode(text: String): CardContent {
        val root = runCatching { readJson.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw CardFormatException("This file isn't valid character card JSON.")
        val data = (root["data"] as? JsonObject) ?: root
        val name = data.str("name")?.trim().orEmpty()
        if (name.isEmpty()) throw CardFormatException("The card has no character name.")
        val ext = ((data["extensions"] as? JsonObject)?.get("olchat") as? JsonObject)
        val formatRule = (ext?.get("format_rule_enabled") as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { if (it.isString) it.content.toBooleanStrictOrNull() else it.booleanOrNull }
        return CardContent(
            name = name,
            tagline = ext.str("tagline").orEmpty(),
            description = data.str("description").orEmpty(),
            personality = data.str("personality").orEmpty(),
            scenarioText = data.str("scenario").orEmpty(),
            greeting = data.str("first_mes").orEmpty(),
            exampleDialogue = data.str("mes_example").orEmpty(),
            pronouns = ext.str("pronouns")?.takeIf { it.isNotBlank() } ?: "none",
            tags = (data["tags"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.filter { it.isNotBlank() }.orEmpty(),
            category = ext.str("category").orEmpty(),
            language = ext.str("language")?.takeIf { it.isNotBlank() } ?: "en",
            voiceId = ext.str("voice_id")?.takeIf { it.isNotBlank() },
            ttsProvider = ext.str("tts_provider")?.takeIf { it.isNotBlank() },
            formatRuleEnabled = formatRule,
            creator = data.str("creator").orEmpty(),
            creatorNotes = data.str("creator_notes").orEmpty(),
            characterVersion = data.str("character_version").orEmpty(),
        )
    }

    fun encode(c: CardContent): String = cardJson.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("spec", "chara_card_v2")
        put("spec_version", "2.0")
        putJsonObject("data") {
            put("name", c.name)
            put("description", c.description)
            put("personality", c.personality)
            put("scenario", c.scenarioText)
            put("first_mes", c.greeting)
            put("mes_example", c.exampleDialogue)
            put("creator_notes", c.creatorNotes)
            put("system_prompt", "")
            put("post_history_instructions", "")
            put("alternate_greetings", buildJsonArray { })
            put("tags", buildJsonArray { c.tags.forEach { add(JsonPrimitive(it)) } })
            put("creator", c.creator)
            put("character_version", c.characterVersion)
            putJsonObject("extensions") {
                putJsonObject("olchat") {
                    put("tagline", c.tagline)
                    put("pronouns", c.pronouns)
                    put("category", c.category)
                    put("language", c.language)
                    c.voiceId?.let { put("voice_id", it) }
                    c.ttsProvider?.let { put("tts_provider", it) }
                    c.formatRuleEnabled?.let { put("format_rule_enabled", it) }
                }
            }
        }
    })

    /** Reads the base64 "chara" payload from a PNG card (tEXt chunk; iTXt with plain text is tolerated). */
    fun extractCharaChunk(png: ByteArray): String? {
        if (!isPng(png)) return null
        var pos = 8
        while (pos + 8 <= png.size) {
            val length = readInt(png, pos)
            if (length < 0 || pos + 12 + length > png.size) break
            val type = String(png, pos + 4, 4, Charsets.ISO_8859_1)
            val dataStart = pos + 8
            if (type == "tEXt") {
                val data = png.copyOfRange(dataStart, dataStart + length)
                val zero = data.indexOf(0.toByte())
                if (zero > 0) {
                    val keyword = String(data, 0, zero, Charsets.ISO_8859_1)
                    if (keyword.equals("chara", ignoreCase = true)) {
                        val payload = String(data, zero + 1, data.size - zero - 1, Charsets.ISO_8859_1).trim()
                        return decodeBase64(payload)
                    }
                }
            } else if (type == "iTXt") {
                val data = png.copyOfRange(dataStart, dataStart + length)
                val zero = data.indexOf(0.toByte())
                if (zero > 0 && String(data, 0, zero, Charsets.ISO_8859_1).equals("chara", ignoreCase = true)) {
                    // keyword \0 compressionFlag compressionMethod languageTag \0 translatedKeyword \0 text
                    var p = zero + 1
                    if (p + 2 <= data.size && data[p].toInt() == 0 && (data[p + 1].toInt() and 0xFF) == 0) {
                        p += 2
                        val langEnd = indexOfFrom(data, 0, p)
                        val transEnd = if (langEnd >= 0) indexOfFrom(data, 0, langEnd + 1) else -1
                        if (transEnd >= 0) return String(data, transEnd + 1, data.size - transEnd - 1, Charsets.UTF_8).trim()
                    }
                }
            } else if (type == "IEND") break
            pos += 12 + length
        }
        return null
    }

    /** Inserts (or replaces) a tEXt "chara" chunk right after IHDR. Pure byte manipulation, no Android deps. */
    fun embedInPng(png: ByteArray, jsonText: String): ByteArray {
        if (!isPng(png)) throw CardFormatException("The base image is not a PNG.")
        val payload = Base64.getEncoder().encodeToString(jsonText.toByteArray(Charsets.UTF_8)).toByteArray(Charsets.ISO_8859_1)
        val chunkData = "chara".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0) + payload
        val chunk = ByteArrayOutputStream().apply {
            write(intBytes(chunkData.size))
            write("tEXt".toByteArray(Charsets.ISO_8859_1))
            write(chunkData)
            val crc = CRC32().apply { update("tEXt".toByteArray(Charsets.ISO_8859_1)); update(chunkData) }
            write(intBytes(crc.value.toInt()))
        }.toByteArray()

        val out = ByteArrayOutputStream()
        out.write(png, 0, 8)
        var pos = 8
        var inserted = false
        while (pos + 8 <= png.size) {
            val length = readInt(png, pos)
            if (length < 0 || pos + 12 + length > png.size) break
            val type = String(png, pos + 4, 4, Charsets.ISO_8859_1)
            if (type == "tEXt" && chunkKeywordIs(png, pos + 8, length, "chara")) {
                pos += 12 + length // drop an older chara chunk
                continue
            }
            out.write(png, pos, 12 + length)
            if (type == "IHDR" && !inserted) { out.write(chunk); inserted = true }
            pos += 12 + length
            if (type == "IEND") break
        }
        if (!inserted) throw CardFormatException("The PNG has no IHDR chunk.")
        return out.toByteArray()
    }

    private fun chunkKeywordIs(png: ByteArray, start: Int, length: Int, keyword: String): Boolean {
        val zero = (0 until length).firstOrNull { png[start + it] == 0.toByte() } ?: return false
        return String(png, start, zero, Charsets.ISO_8859_1).equals(keyword, ignoreCase = true)
    }

    private fun decodeBase64(payload: String): String? = runCatching {
        val cleaned = payload.replace(Regex("\\s+"), "")
        String(Base64.getDecoder().decode(cleaned), Charsets.UTF_8)
    }.recoverCatching {
        String(Base64.getUrlDecoder().decode(payload.replace(Regex("\\s+"), "")), Charsets.UTF_8)
    }.getOrNull()

    private fun indexOfFrom(b: ByteArray, value: Byte, start: Int): Int {
        for (i in start until b.size) if (b[i] == value) return i
        return -1
    }

    private fun readInt(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)

    private fun intBytes(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    private fun JsonObject?.str(key: String): String? = (this?.get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
}
