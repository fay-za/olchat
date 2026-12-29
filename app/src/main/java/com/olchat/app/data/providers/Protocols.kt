package com.olchat.app.data.providers

import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.model.ProviderCapabilities
import com.olchat.app.domain.model.RepetitionMode
import com.olchat.app.domain.provider.ChatMessage
import com.olchat.app.domain.provider.ProviderError
import com.olchat.app.domain.provider.ProviderErrorKind
import com.olchat.app.domain.provider.ProviderException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

val OLChatJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
    encodeDefaults = false
}

class CleartextNotAllowedException : IOException("Plain http:// is only allowed for local network addresses")

/** Cleartext HTTP is permitted only for loopback / private LAN hosts; everything else must be https. */
object CleartextPolicy {
    fun isLocalHost(host: String): Boolean {
        val h = host.lowercase().trim('[', ']').trimEnd('.')
        if (h == "localhost" || h == "::1" || h == "0.0.0.0") return true
        if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home") || h.endsWith(".internal") || h.endsWith(".home.arpa")) return true
        val v4 = parseIpv4(h)
        if (v4 != null) {
            val (a, b) = v4
            return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) ||
                (a == 100 && b in 64..127) || a == 127
        }
        if (h.contains(':')) {
            // IPv6 unique local (fc00::/7) and link-local (fe80::/10)
            return h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe8") || h.startsWith("fe9") || h.startsWith("fea") || h.startsWith("feb")
        }
        return false
    }

    fun isAllowed(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        return u.isHttps || isLocalHost(u.host)
    }

    private fun parseIpv4(host: String): Pair<Int, Int>? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val nums = parts.map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
        return nums[0] to nums[1]
    }
}

/** Maps exceptions and HTTP failures to the explicit, plain-language error model. */
object ProviderErrors {
    fun fromHttp(status: Int, body: String?, providerMessage: String? = null): ProviderError {
        val kind = when (status) {
            401, 403 -> ProviderErrorKind.AUTH
            404 -> ProviderErrorKind.NOT_FOUND
            429 -> ProviderErrorKind.RATE_LIMIT
            400, 405, 422 -> ProviderErrorKind.BAD_REQUEST
            408 -> ProviderErrorKind.TIMEOUT
            in 500..599 -> ProviderErrorKind.SERVER
            else -> ProviderErrorKind.UNKNOWN
        }
        val details = buildString {
            if (!providerMessage.isNullOrBlank()) append(providerMessage.trim()).append('\n')
            append("HTTP ").append(status)
            if (!body.isNullOrBlank()) append('\n').append(body.trim().take(800))
        }
        return ProviderError(kind, ProviderError.defaultMessage(kind), details, status)
    }

    fun fromThrowable(t: Throwable, streaming: Boolean = false): ProviderError {
        val kind = when (t) {
            is CleartextNotAllowedException -> ProviderErrorKind.CLEARTEXT_BLOCKED
            is SocketTimeoutException, is InterruptedIOException -> ProviderErrorKind.TIMEOUT
            is UnknownHostException, is ConnectException, is NoRouteToHostException -> ProviderErrorKind.NETWORK
            is javax.net.ssl.SSLException -> ProviderErrorKind.NETWORK
            is SocketException, is java.io.EOFException -> if (streaming) ProviderErrorKind.STREAM_INTERRUPTED else ProviderErrorKind.NETWORK
            is IOException -> if (streaming) ProviderErrorKind.STREAM_INTERRUPTED else ProviderErrorKind.NETWORK
            else -> ProviderErrorKind.UNKNOWN
        }
        return ProviderError(kind, ProviderError.defaultMessage(kind), details = "${t.javaClass.simpleName}: ${t.message ?: ""}".take(600))
    }
}

object ProviderUrls {
    /** Trims whitespace and trailing slashes; adds http:// for bare hosts (used by Ollama and local endpoints). */
    fun normalize(baseUrl: String?, default: String, schemeForBareHost: String = "http://"): String {
        val t = baseUrl?.trim().orEmpty().trimEnd('/')
        if (t.isEmpty()) return default.trimEnd('/')
        return if (t.startsWith("http://", true) || t.startsWith("https://", true)) t else schemeForBareHost + t
    }
}

/** Incremental Server-Sent-Events accumulator: feed lines, receive one payload per event. */
class SseAccumulator {
    private val data = StringBuilder()

    fun feed(line: String): String? {
        if (line.isEmpty()) return flush()
        if (line.startsWith(":")) return null
        val idx = line.indexOf(':')
        val field = if (idx < 0) line else line.substring(0, idx)
        if (field != "data") return null
        var value = if (idx < 0) "" else line.substring(idx + 1)
        if (value.startsWith(" ")) value = value.substring(1)
        if (data.isNotEmpty()) data.append('\n')
        data.append(value)
        return null
    }

    fun flush(): String? {
        if (data.isEmpty()) return null
        val out = data.toString()
        data.clear()
        return out
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
internal fun JsonElement?.primitiveContent(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

/** OpenAI chat-completions wire format (also used by every OpenAI-compatible endpoint). */
object OpenAiProtocol {
    data class StreamChunk(val delta: String?, val finished: Boolean, val usagePrompt: Int?, val usageCompletion: Int?, val error: String?)

    fun buildChatBody(model: String, messages: List<ChatMessage>, settings: GenerationSettings, caps: ProviderCapabilities): JsonObject = buildJsonObject {
        put("model", model)
        putJsonArray("messages") {
            messages.forEach { m ->
                addJsonObject {
                    put("role", m.role.wire)
                    put("content", m.content)
                }
            }
        }
        put("stream", true)
        putJsonObject("stream_options") { put("include_usage", true) }
        if (caps.supportsTemperature) put("temperature", settings.temperature)
        if (caps.supportsTopP) put("top_p", settings.topP)
        if (caps.supportsTemperature && caps.supportsTopP) {
            // reasoning-style models (no sampling controls) need the newer token field
            put("max_tokens", settings.maxTokens)
        } else {
            put("max_completion_tokens", settings.maxTokens)
        }
        settings.frequencyPenalty?.takeIf { it != 0f }?.let { put("frequency_penalty", it) }
        settings.presencePenalty?.takeIf { it != 0f }?.let { put("presence_penalty", it) }
        if (settings.stopSequences.isNotEmpty()) putJsonArray("stop") { settings.stopSequences.forEach { add(JsonPrimitive(it)) } }
        settings.seed?.let { put("seed", it) }
    }

    fun parseStreamData(data: String): StreamChunk? {
        if (data == "[DONE]") return StreamChunk(null, finished = true, null, null, null)
        val obj = runCatching { OLChatJson.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
        obj.obj("error")?.let { err ->
            return StreamChunk(null, finished = true, null, null, err.str("message") ?: err.toString())
        }
        val usage = obj.obj("usage")
        val choice = obj.arr("choices")?.firstOrNull() as? JsonObject
        val delta = choice?.obj("delta")?.str("content")
        val finish = choice?.str("finish_reason") != null
        return StreamChunk(delta, finish || data == "[DONE]", usage?.int("prompt_tokens"), usage?.int("completion_tokens"), null)
    }

    fun parseModels(body: String): List<String> =
        OLChatJson.parseToJsonElement(body).jsonObject.arr("data")
            ?.mapNotNull { (it as? JsonObject)?.str("id") }
            ?.distinct()?.sorted().orEmpty()

    fun parseError(body: String?): String? = body?.let {
        runCatching {
            val o = OLChatJson.parseToJsonElement(it).jsonObject
            o.obj("error")?.str("message") ?: o.str("error") ?: o.str("message")
        }.getOrNull()
    }
}

/** Ollama /api/chat newline-delimited JSON. */
object OllamaProtocol {
    data class Line(val delta: String?, val done: Boolean, val promptTokens: Int?, val completionTokens: Int?, val error: String?)

    fun buildChatBody(model: String, messages: List<ChatMessage>, settings: GenerationSettings, caps: ProviderCapabilities): JsonObject = buildJsonObject {
        put("model", model)
        putJsonArray("messages") {
            messages.forEach { m ->
                addJsonObject {
                    put("role", m.role.wire)
                    put("content", m.content)
                }
            }
        }
        put("stream", true)
        putJsonObject("options") {
            put("temperature", caps.temperature.clamp(settings.temperature))
            put("top_p", caps.topP.clamp(settings.topP))
            if (caps.topK != null) put("top_k", caps.topK.clamp(settings.topK ?: 40))
            if (caps.repetition == RepetitionMode.REPEAT_PENALTY) {
                settings.repetitionPenalty?.let { put("repeat_penalty", caps.repeatPenalty.clamp(it)) }
            }
            put("num_predict", caps.maxTokens.clamp(settings.maxTokens))
            if (settings.stopSequences.isNotEmpty()) putJsonArray("stop") { settings.stopSequences.forEach { add(JsonPrimitive(it)) } }
            settings.seed?.let { put("seed", it) }
        }
    }

    fun parseLine(line: String): Line? {
        if (line.isBlank()) return null
        val obj = runCatching { OLChatJson.parseToJsonElement(line).jsonObject }.getOrNull() ?: return null
        obj.str("error")?.let { return Line(null, done = true, null, null, it) }
        val done = (obj["done"] as? JsonPrimitive)?.content == "true"
        val content = obj.obj("message")?.str("content")
        return Line(content, done, obj.int("prompt_eval_count"), obj.int("eval_count"), null)
    }

    fun parseModels(body: String): List<String> =
        OLChatJson.parseToJsonElement(body).jsonObject.arr("models")
            ?.mapNotNull { (it as? JsonObject)?.str("name") }
            ?.distinct()?.sorted().orEmpty()
}

/** Anthropic messages API wire format. */
object AnthropicProtocol {
    const val VERSION = "2023-06-01"

    data class StreamEvent(val delta: String?, val finished: Boolean, val inputTokens: Int?, val outputTokens: Int?, val error: String?)

    fun buildChatBody(model: String, messages: List<ChatMessage>, settings: GenerationSettings, caps: ProviderCapabilities): JsonObject = buildJsonObject {
        put("model", model)
        put("max_tokens", caps.maxTokens.clamp(settings.maxTokens))
        put("stream", true)
        val system = messages.filter { it.role == ChatMessage.Role.SYSTEM }.joinToString("\n\n") { it.content }
        if (system.isNotBlank()) put("system", system)
        putJsonArray("messages") {
            messages.filter { it.role != ChatMessage.Role.SYSTEM }.forEach { m ->
                addJsonObject {
                    put("role", if (m.role == ChatMessage.Role.ASSISTANT) "assistant" else "user")
                    put("content", m.content)
                }
            }
        }
        if (caps.supportsTemperature) put("temperature", caps.temperature.clamp(settings.temperature))
        if (caps.supportsTopP) put("top_p", caps.topP.clamp(settings.topP))
        if (caps.topK != null) put("top_k", caps.topK.clamp(settings.topK ?: 40))
        if (settings.stopSequences.isNotEmpty()) putJsonArray("stop_sequences") { settings.stopSequences.forEach { add(JsonPrimitive(it)) } }
    }

    fun parseEvent(data: String): StreamEvent? {
        val obj = runCatching { OLChatJson.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
        return when (obj.str("type")) {
            "content_block_delta" -> {
                val delta = obj.obj("delta")
                StreamEvent(delta?.takeIf { it.str("type") == "text_delta" }?.str("text"), finished = false, null, null, null)
            }
            "message_start" -> {
                val usage = obj.obj("message")?.obj("usage")
                StreamEvent(null, false, usage?.int("input_tokens"), null, null)
            }
            "message_delta" -> {
                val usage = obj.obj("usage")
                StreamEvent(null, obj.obj("delta")?.str("stop_reason") != null, null, usage?.int("output_tokens"), null)
            }
            "message_stop" -> StreamEvent(null, finished = true, null, null, null)
            "error" -> StreamEvent(null, finished = true, null, null, obj.obj("error")?.str("message") ?: obj.toString())
            else -> null
        }
    }

    fun parseModels(body: String): List<String> =
        OLChatJson.parseToJsonElement(body).jsonObject.arr("data")
            ?.mapNotNull { (it as? JsonObject)?.str("id") }
            ?.distinct()?.sorted().orEmpty()
}

/** Safe-case retry with backoff, used only for idempotent calls (model lists, connection tests). Never used mid-stream. */
suspend fun <T> retrySafe(attempts: Int = 3, initialDelayMs: Long = 300, block: suspend () -> T): T {
    var last: ProviderException? = null
    var delayMs = initialDelayMs
    repeat(attempts) { attempt ->
        try {
            return block()
        } catch (e: ProviderException) {
            val retryable = e.error.kind in setOf(ProviderErrorKind.NETWORK, ProviderErrorKind.TIMEOUT) ||
                (e.error.kind == ProviderErrorKind.SERVER && (e.error.httpStatus ?: 500) in listOf(500, 502, 503, 504))
            last = e
            if (!retryable || attempt == attempts - 1) throw e
            kotlinx.coroutines.delay(delayMs)
            delayMs *= 3
        }
    }
    throw last ?: ProviderException(ProviderError.of(ProviderErrorKind.UNKNOWN))
}
