package com.olchat.app.data.tts

import com.olchat.app.data.providers.ProviderErrors
import com.olchat.app.data.providers.retrySafe
import com.olchat.app.di.IoDispatcher
import com.olchat.app.domain.provider.ProviderException
import com.olchat.app.domain.tts.TtsVoice
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/** Cloud text-to-speech provider (ElevenLabs, OpenAI, OpenAI-compatible). The Android built-in engine is handled by TtsManager. */
interface RemoteTtsProvider {
    val id: String
    val displayName: String
    val maxChunkChars: Int
    suspend fun listVoices(apiKey: String, baseUrl: String? = null): List<TtsVoice>
    suspend fun synthesize(
        text: String, voiceId: String?, model: String, stability: Float, similarity: Float,
        openAiVoice: String, apiKey: String, baseUrl: String? = null,
    ): ByteArray
}

abstract class HttpTtsProvider(protected val client: OkHttpClient, protected val json: Json, protected val io: CoroutineDispatcher) : RemoteTtsProvider {
    protected val jsonType = "application/json; charset=utf-8".toMediaType()

    protected suspend fun call(request: Request, binary: Boolean): Any = withContext(io) {
        try {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val message = runCatching { json.parseToJsonElement(body).jsonObject["error"]?.let { e -> (e as? JsonObject)?.get("message")?.jsonPrimitive?.content ?: (e as? JsonPrimitive)?.content } }.getOrNull()
                    throw ProviderException(ProviderErrors.fromHttp(resp.code, body, message))
                }
                if (binary) resp.body?.bytes() ?: ByteArray(0) else resp.body?.string().orEmpty()
            }
        } catch (e: ProviderException) {
            throw e
        } catch (e: Exception) {
            throw ProviderException(ProviderErrors.fromThrowable(e))
        }
    }

    protected fun get(url: String, headers: Map<String, String>): Request = Request.Builder().url(url).get().apply { headers.forEach { (k, v) -> header(k, v) } }.build()
    protected fun post(url: String, body: String, headers: Map<String, String>): Request = Request.Builder().url(url).post(body.toRequestBody(jsonType)).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
}

/** ElevenLabs: GET /v1/voices, POST /v1/text-to-speech/{voice_id}?output_format=mp3_44100_128. */
@Singleton
class ElevenLabsTtsProvider @Inject constructor(client: OkHttpClient, json: Json, @IoDispatcher io: CoroutineDispatcher) : HttpTtsProvider(client, json, io) {
    override val id = "elevenlabs"
    override val displayName = "ElevenLabs"
    override val maxChunkChars = 2500
    /** Overridable for tests. */
    @Volatile var baseUrl: String = "https://api.elevenlabs.io"

    override suspend fun listVoices(apiKey: String, baseUrl: String?): List<TtsVoice> = retrySafe {
        val text = call(get("${this.baseUrl}/v1/voices", mapOf("xi-api-key" to apiKey.trim())), binary = false) as String
        json.parseToJsonElement(text).jsonObject["voices"]?.jsonArray?.mapNotNull { v ->
            val o = v.jsonObject
            val voiceId = o["voice_id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            TtsVoice(voiceId, o["name"]?.jsonPrimitive?.content ?: voiceId)
        } ?: emptyList()
    }

    /**
     * ElevenLabs instant voice cloning: POST /v1/voices/add (multipart) with a short audio sample.
     * The plan attached to [apiKey] must allow instant voice cloning. Returns the new voice id/name.
     */
    suspend fun cloneVoice(name: String, sample: ByteArray, fileName: String, mimeType: String, apiKey: String): TtsVoice = retrySafe {
        if (name.isBlank()) throw IllegalArgumentException("Give the new voice a name first.")
        if (sample.isEmpty()) throw IllegalArgumentException("The voice sample is empty.")
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("name", name.trim())
            .addFormDataPart("files", fileName.ifBlank { "sample.m4a" }, sample.toRequestBody((mimeType.ifBlank { "audio/mpeg" }).toMediaTypeOrNull()))
            .addFormDataPart("remove_background_noise", "true")
            .build()
        val request = Request.Builder().url("${this.baseUrl}/v1/voices/add").header("xi-api-key", apiKey.trim()).post(body).build()
        val text = call(request, binary = false) as String
        val voiceId = json.parseToJsonElement(text).jsonObject["voice_id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: throw ProviderException(ProviderErrors.fromHttp(502, text, "ElevenLabs did not return a voice id."))
        TtsVoice(voiceId, name.trim())
    }

    override suspend fun synthesize(text: String, voiceId: String?, model: String, stability: Float, similarity: Float, openAiVoice: String, apiKey: String, baseUrl: String?): ByteArray {
        val id = voiceId?.takeIf { it.isNotBlank() } ?: DEFAULT_VOICE
        val body = buildJsonObject {
            put("text", text)
            put("model_id", model)
            putJsonObject("voice_settings") {
                put("stability", stability.coerceIn(0f, 1f))
                put("similarity_boost", similarity.coerceIn(0f, 1f))
            }
        }.toString()
        return call(post("${this.baseUrl}/v1/text-to-speech/$id?output_format=mp3_44100_128", body, mapOf("xi-api-key" to apiKey.trim())), binary = true) as ByteArray
    }

    companion object {
        const val DEFAULT_VOICE = "21m00Tcm4TlvDq8ikWAM"
        val MODELS = listOf("eleven_multilingual_v2", "eleven_turbo_v2_5", "eleven_flash_v2_5")
    }
}

/** OpenAI TTS: POST /v1/audio/speech with response_format mp3. */
@Singleton
class OpenAiTtsProvider @Inject constructor(client: OkHttpClient, json: Json, @IoDispatcher io: CoroutineDispatcher) : HttpTtsProvider(client, json, io) {
    override val id = "openai"
    override val displayName = "OpenAI TTS"
    override val maxChunkChars = 4000
    /** Overridable for tests. */
    @Volatile var baseUrl: String = "https://api.openai.com/v1"

    override suspend fun listVoices(apiKey: String, baseUrl: String?): List<TtsVoice> = VOICES.map { TtsVoice(it, it.replaceFirstChar { c -> c.uppercaseChar() }) }

    override suspend fun synthesize(text: String, voiceId: String?, model: String, stability: Float, similarity: Float, openAiVoice: String, apiKey: String, baseUrl: String?): ByteArray {
        val voice = voiceId?.takeIf { it.isNotBlank() } ?: openAiVoice
        val body = buildJsonObject {
            put("model", model)
            put("input", text)
            put("voice", voice)
            put("response_format", "mp3")
        }.toString()
        return call(post("${this.baseUrl}/audio/speech", body, mapOf("Authorization" to "Bearer ${apiKey.trim()}")), binary = true) as ByteArray
    }

    companion object {
        val VOICES = listOf("alloy", "ash", "ballad", "coral", "echo", "fable", "nova", "onyx", "sage", "shimmer", "verse")
        val MODELS = listOf("gpt-4o-mini-tts", "tts-1", "tts-1-hd")
    }
}


/**
 * Any OpenAI-compatible text-to-speech endpoint: POST {baseUrl}/audio/speech with the OpenAI body
 * {model, input, voice, response_format:"mp3"}. The base URL usually ends in /v1 (for example
 * http://192.168.1.20:8880/v1 for Kokoro-FastAPI or https://your-host/v1). The API key is optional:
 * it is sent as a Bearer token only when set, so local servers without auth work too.
 */
@Singleton
class OpenAiCompatibleTtsProvider @Inject constructor(client: OkHttpClient, json: Json, @IoDispatcher io: CoroutineDispatcher) : HttpTtsProvider(client, json, io) {
    override val id = "openai_compatible"
    override val displayName = "OpenAI-compatible TTS"
    override val maxChunkChars = 4000

    private fun normalizeBase(baseUrl: String?): String {
        val base = baseUrl?.trim()?.trimEnd('/').orEmpty()
        if (base.isBlank()) throw IllegalStateException("Set the OpenAI-compatible TTS base URL in Settings → Voice first.")
        if (!base.startsWith("https://", true) && !base.startsWith("http://", true)) {
            throw IllegalStateException("The OpenAI-compatible TTS base URL must start with https:// (or http:// for a local server).")
        }
        return base
    }

    private fun authHeaders(apiKey: String): Map<String, String> =
        if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer ${apiKey.trim()}")

    override suspend fun listVoices(apiKey: String, baseUrl: String?): List<TtsVoice> {
        val base = normalizeBase(baseUrl)
        val headers = authHeaders(apiKey)
        val paths = listOf("/audio/voices", "/voices")
        for (path in paths) {
            val voices = runCatching {
                val text = call(get(base + path, headers), binary = false) as String
                parseVoiceList(text)
            }.getOrNull()
            if (!voices.isNullOrEmpty()) return voices
        }
        // Not every compatible server exposes a voice list; offer the standard OpenAI names as suggestions.
        return OpenAiTtsProvider.VOICES.map { TtsVoice(it, it.replaceFirstChar { c -> c.uppercaseChar() }) }
    }

    private fun parseVoiceList(text: String): List<TtsVoice> {
        val root = json.parseToJsonElement(text)
        val arr = when (root) {
            is kotlinx.serialization.json.JsonArray -> root
            is JsonObject -> (root["voices"] ?: root["data"]) as? kotlinx.serialization.json.JsonArray
            else -> null
        } ?: return emptyList()
        return arr.mapNotNull { item ->
            when (item) {
                is JsonPrimitive -> item.content.takeIf { it.isNotBlank() }?.let { TtsVoice(it, it) }
                is JsonObject -> {
                    val id = item["id"]?.jsonPrimitive?.content ?: item["voice_id"]?.jsonPrimitive?.content ?: item["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val name = item["name"]?.jsonPrimitive?.content ?: id
                    if (id.isBlank()) null else TtsVoice(id, name)
                }
                else -> null
            }
        }
    }

    override suspend fun synthesize(text: String, voiceId: String?, model: String, stability: Float, similarity: Float, openAiVoice: String, apiKey: String, baseUrl: String?): ByteArray {
        val base = normalizeBase(baseUrl)
        val voice = voiceId?.takeIf { it.isNotBlank() } ?: openAiVoice.ifBlank { OpenAiTtsProvider.VOICES.first() }
        val chosenModel = model.ifBlank { OpenAiTtsProvider.MODELS.first() }
        val body = buildJsonObject {
            put("model", chosenModel)
            put("input", text)
            put("voice", voice)
            put("response_format", "mp3")
        }.toString()
        return call(post("$base/audio/speech", body, authHeaders(apiKey)), binary = true) as ByteArray
    }
}
