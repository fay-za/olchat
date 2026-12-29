package com.olchat.app.data.providers

import com.olchat.app.di.IoDispatcher
import com.olchat.app.domain.model.FloatRange
import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.model.IntRangeSpec
import com.olchat.app.domain.model.ProviderCapabilities
import com.olchat.app.domain.model.ProviderType
import com.olchat.app.domain.model.RepetitionMode
import com.olchat.app.domain.provider.ChatEvent
import com.olchat.app.domain.provider.ChatProvider
import com.olchat.app.domain.provider.ChatRequest
import com.olchat.app.domain.provider.ProviderError
import com.olchat.app.domain.provider.ProviderErrorKind
import com.olchat.app.domain.provider.Usage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObject as JsonObj
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private fun streamError(message: String) = ChatEvent.Error(ProviderError(ProviderErrorKind.UNKNOWN, ProviderError.defaultMessage(ProviderErrorKind.UNKNOWN), details = message.take(600)))

/** Ollama: POST /api/chat (newline-delimited JSON stream), GET /api/tags for models. */
@Singleton
class OllamaProvider @Inject constructor(client: okhttp3.OkHttpClient, json: Json, @IoDispatcher io: CoroutineDispatcher) : HttpProvider(client, json, io) {
    override val type = ProviderType.OLLAMA

    override fun capabilities(model: String?): ProviderCapabilities = CAPS

    override fun streamChat(request: ChatRequest, apiKey: String?): Flow<ChatEvent> {
        val base = ProviderUrls.normalize(request.baseUrl, DEFAULT_BASE)
        val body = OllamaProtocol.buildChatBody(request.model, request.messages, request.settings, CAPS).toString()
        return lineStream(
            requestFactory = { postJson("$base/api/chat", body, emptyMap()) },
            mapError = { code, respBody -> ProviderErrors.fromHttp(code, respBody, OpenAiProtocol.parseError(respBody)) },
        ) { resp, emit ->
            var prompt: Int? = null
            var completion: Int? = null
            readLines(resp) { line ->
                val parsed = OllamaProtocol.parseLine(line) ?: return@readLines
                if (parsed.error != null) {
                    emit(streamError(parsed.error))
                    return@readLines
                }
                parsed.promptTokens?.let { prompt = it }
                parsed.completionTokens?.let { completion = it }
                if (!parsed.delta.isNullOrEmpty()) emit(ChatEvent.Delta(parsed.delta))
            }
            emit(ChatEvent.Finished(Usage(prompt, completion)))
        }
    }

    override suspend fun listModels(baseUrl: String, apiKey: String?): List<String> {
        val base = ProviderUrls.normalize(baseUrl, DEFAULT_BASE)
        return OllamaProtocol.parseModels(executeText { get("$base/api/tags", emptyMap()) })
    }

    override suspend fun testConnection(baseUrl: String, apiKey: String?) {
        listModels(baseUrl, apiKey)
    }

    companion object {
        const val DEFAULT_BASE = "http://localhost:11434"
        val CAPS = ProviderCapabilities(
            temperature = FloatRange(0f, 2f),
            topP = FloatRange(0f, 1f),
            topK = IntRangeSpec(1, 100),
            repetition = RepetitionMode.REPEAT_PENALTY,
            repeatPenalty = FloatRange(0.5f, 2f),
            maxTokens = IntRangeSpec(1, 32768),
            supportsStopSequences = true,
            supportsSeed = true,
            contextLength = 8192,
        )
    }
}

/** OpenAI chat completions with SSE streaming. [OpenAiCompatibleProvider] reuses the same wire format. */
@Singleton
open class OpenAiProvider @Inject constructor(client: okhttp3.OkHttpClient, json: Json, @IoDispatcher io: CoroutineDispatcher) : HttpProvider(client, json, io) {
    override val type get() = ProviderType.OPENAI

    open val defaultBase: String get() = DEFAULT_BASE

    override fun capabilities(model: String?): ProviderCapabilities = capabilitiesFor(model)

    protected fun authHeaders(apiKey: String?): Map<String, String> = if (apiKey.isNullOrBlank()) emptyMap() else mapOf("Authorization" to "Bearer ${apiKey.trim()}")

    protected fun mapError(code: Int, body: String): ProviderError = ProviderErrors.fromHttp(code, body, OpenAiProtocol.parseError(body))

    override fun streamChat(request: ChatRequest, apiKey: String?): Flow<ChatEvent> {
        val base = ProviderUrls.normalize(request.baseUrl, defaultBase)
        val caps = capabilities(request.model)
        val body = OpenAiProtocol.buildChatBody(request.model, request.messages, request.settings, caps).toString()
        return lineStream(
            requestFactory = { postJson("$base/chat/completions", body, authHeaders(apiKey)) },
            mapError = { code, respBody -> mapError(code, respBody) },
        ) { resp, emit ->
            val sse = SseAccumulator()
            var prompt: Int? = null
            var completion: Int? = null
            fun handleData(data: String) {
                val chunk = OpenAiProtocol.parseStreamData(data) ?: return
                if (chunk.error != null) {
                    emit(streamError(chunk.error))
                    return
                }
                chunk.usagePrompt?.let { prompt = it }
                chunk.usageCompletion?.let { completion = it }
                if (!chunk.delta.isNullOrEmpty()) emit(ChatEvent.Delta(chunk.delta))
            }
            readLines(resp) { line ->
                sse.feed(line)?.let(::handleData)
            }
            sse.flush()?.let(::handleData)
            emit(ChatEvent.Finished(Usage(prompt, completion)))
        }
    }

    override suspend fun listModels(baseUrl: String, apiKey: String?): List<String> {
        val base = ProviderUrls.normalize(baseUrl, defaultBase)
        return OpenAiProtocol.parseModels(executeText { get("$base/models", authHeaders(apiKey)) })
    }

    override suspend fun testConnection(baseUrl: String, apiKey: String?) {
        listModels(baseUrl, apiKey)
    }

    companion object {
        const val DEFAULT_BASE = "https://api.openai.com/v1"

        fun isReasoningModel(model: String?): Boolean {
            val m = model?.lowercase()?.substringAfterLast('/') ?: return false
            return m.startsWith("o1") || m.startsWith("o3") || m.startsWith("o4") || m.startsWith("gpt-5")
        }

        fun capabilitiesFor(model: String?): ProviderCapabilities =
            if (isReasoningModel(model)) ProviderCapabilities(
                temperature = FloatRange(0f, 2f),
                topP = FloatRange(0f, 1f),
                topK = null,
                repetition = RepetitionMode.NONE,
                maxTokens = IntRangeSpec(1, 128000),
                supportsStopSequences = true,
                supportsSeed = true,
                supportsTemperature = false,
                supportsTopP = false,
                contextLength = 200000,
            ) else ProviderCapabilities(
                temperature = FloatRange(0f, 2f),
                topP = FloatRange(0f, 1f),
                topK = null,
                repetition = RepetitionMode.FREQUENCY_PRESENCE,
                frequencyPenalty = FloatRange(-2f, 2f),
                presencePenalty = FloatRange(-2f, 2f),
                maxTokens = IntRangeSpec(1, 16384),
                supportsStopSequences = true,
                supportsSeed = true,
                contextLength = 128000,
            )
    }
}

/** Any OpenAI-compatible endpoint: OpenRouter, LM Studio, llama.cpp server, Groq, Together, ... */
@Singleton
class OpenAiCompatibleProvider @Inject constructor(client: okhttp3.OkHttpClient, json: Json, @IoDispatcher io: CoroutineDispatcher) : OpenAiProvider(client, json, io) {
    override val type get() = ProviderType.OPENAI_COMPATIBLE
    override val defaultBase: String get() = ""
}

/** Anthropic (Claude) messages API with SSE streaming. */
@Singleton
class AnthropicProvider @Inject constructor(client: okhttp3.OkHttpClient, json: Json, @IoDispatcher io: CoroutineDispatcher) : HttpProvider(client, json, io) {
    override val type = ProviderType.ANTHROPIC

    override fun capabilities(model: String?): ProviderCapabilities = CAPS

    private fun headers(apiKey: String?): Map<String, String> = buildMap {
        if (!apiKey.isNullOrBlank()) put("x-api-key", apiKey.trim())
        put("anthropic-version", AnthropicProtocol.VERSION)
    }

    override fun streamChat(request: ChatRequest, apiKey: String?): Flow<ChatEvent> {
        val base = ProviderUrls.normalize(request.baseUrl, DEFAULT_BASE)
        val body = AnthropicProtocol.buildChatBody(request.model, request.messages, request.settings, CAPS).toString()
        return lineStream(
            requestFactory = { postJson("$base/v1/messages", body, headers(apiKey)) },
            mapError = { code, respBody -> ProviderErrors.fromHttp(code, respBody, OpenAiProtocol.parseError(respBody)) },
        ) { resp, emit ->
            val sse = SseAccumulator()
            var prompt: Int? = null
            var completion: Int? = null
            fun handleData(data: String) {
                val ev = AnthropicProtocol.parseEvent(data) ?: return
                if (ev.error != null) {
                    emit(streamError(ev.error))
                    return
                }
                ev.inputTokens?.let { prompt = it }
                ev.outputTokens?.let { completion = it }
                if (!ev.delta.isNullOrEmpty()) emit(ChatEvent.Delta(ev.delta))
            }
            readLines(resp) { line ->
                sse.feed(line)?.let(::handleData)
            }
            sse.flush()?.let(::handleData)
            emit(ChatEvent.Finished(Usage(prompt, completion)))
        }
    }

    override suspend fun listModels(baseUrl: String, apiKey: String?): List<String> {
        val base = ProviderUrls.normalize(baseUrl, DEFAULT_BASE)
        return AnthropicProtocol.parseModels(executeText { get("$base/v1/models", headers(apiKey)) })
    }

    override suspend fun testConnection(baseUrl: String, apiKey: String?) {
        listModels(baseUrl, apiKey)
    }

    companion object {
        const val DEFAULT_BASE = "https://api.anthropic.com"
        val CAPS = ProviderCapabilities(
            temperature = FloatRange(0f, 1f),
            topP = FloatRange(0f, 1f),
            topK = IntRangeSpec(1, 500),
            repetition = RepetitionMode.NONE,
            maxTokens = IntRangeSpec(1, 64000),
            supportsStopSequences = true,
            supportsSeed = false,
            contextLength = 200000,
        )
    }
}

@Singleton
class ProviderFactory @Inject constructor(
    private val ollama: OllamaProvider,
    private val openAi: OpenAiProvider,
    private val compatible: OpenAiCompatibleProvider,
    private val anthropic: AnthropicProvider,
) {
    fun get(type: ProviderType): ChatProvider = when (type) {
        ProviderType.OLLAMA -> ollama
        ProviderType.OPENAI -> openAi
        ProviderType.ANTHROPIC -> anthropic
        ProviderType.OPENAI_COMPATIBLE -> compatible
    }
}
