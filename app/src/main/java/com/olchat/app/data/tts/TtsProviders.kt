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
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/** Cloud text-to-speech provider (ElevenLabs, OpenAI). The Android built-in engine is handled by TtsManager. */
interface RemoteTtsProvider {
    val id: String
    val displayName: String
    val maxChunkChars: Int
    suspend fun listVoices(apiKey: String): List<TtsVoice>
    suspend fun synthesize(text: String, voiceId: String?, model: String, stability: Float, similarity: Float, openAiVoice: String, apiKey: String): ByteArray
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

    override suspend fun listVoices(apiKey: String): List<TtsVoice> = retrySafe {
        val text = call(get("$baseUrl/v1/voices", mapOf("xi-api-key" to apiKey.trim())), binary = false) as String
        json.parseToJsonElement(text).jsonObject["voices"]?.jsonArray?.mapNotNull { v ->
            val o = v.jsonObject
            val voiceId = o["voice_id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            TtsVoice(voiceId, o["name"]?.jsonPrimitive?.content ?: voiceId)
        } ?: emptyList()
    }

    override suspend fun synthesize(text: String, voiceId: String?, model: String, stability: Float, similarity: Float, openAiVoice: String, apiKey: String): ByteArray {
        val id = voiceId?.takeIf { it.isNotBlank() } ?: DEFAULT_VOICE
        val body = buildJsonObject {
            put("text", text)
            put("model_id", model)
            putJsonObject("voice_settings") {
                put("stability", stability.coerceIn(0f, 1f))
                put("similarity_boost", similarity.coerceIn(0f, 1f))
            }
        }.toString()
        return call(post("$baseUrl/v1/text-to-speech/$id?output_format=mp3_44100_128", body, mapOf("xi-api-key" to apiKey.trim())), binary = true) as ByteArray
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

    override suspend fun listVoices(apiKey: String): List<TtsVoice> = VOICES.map { TtsVoice(it, it.replaceFirstChar { c -> c.uppercaseChar() }) }

    override suspend fun synthesize(text: String, voiceId: String?, model: String, stability: Float, similarity: Float, openAiVoice: String, apiKey: String): ByteArray {
        val voice = voiceId?.takeIf { it.isNotBlank() } ?: openAiVoice
        val body = buildJsonObject {
            put("model", model)
            put("input", text)
            put("voice", voice)
            put("response_format", "mp3")
        }.toString()
        return call(post("$baseUrl/audio/speech", body, mapOf("Authorization" to "Bearer ${apiKey.trim()}")), binary = true) as ByteArray
    }

    companion object {
        val VOICES = listOf("alloy", "ash", "ballad", "coral", "echo", "fable", "nova", "onyx", "sage", "shimmer", "verse")
        val MODELS = listOf("gpt-4o-mini-tts", "tts-1", "tts-1-hd")
    }
}
