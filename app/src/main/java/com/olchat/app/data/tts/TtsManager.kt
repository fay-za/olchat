package com.olchat.app.data.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.olchat.app.data.security.KeystoreSecretStore
import com.olchat.app.data.security.SecretStore
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.data.storage.FileStore
import com.olchat.app.domain.format.MessageParser
import com.olchat.app.domain.tts.TtsCache
import com.olchat.app.domain.tts.TtsCacheEntry
import com.olchat.app.domain.tts.TtsCacheFs
import com.olchat.app.domain.tts.TtsChunker
import com.olchat.app.domain.tts.TtsVoice
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class PlaybackPhase { IDLE, LOADING, PLAYING, PAUSED }

data class TtsPlayback(val messageId: String? = null, val phase: PlaybackPhase = PlaybackPhase.IDLE)

private class FileTtsCacheFs(private val dir: File) : TtsCacheFs {
    private fun file(name: String) = File(dir, "$name.mp3")
    override fun read(name: String): ByteArray? = file(name).takeIf { it.exists() }?.let { runCatching { it.readBytes() }.getOrNull() }
    override fun write(name: String, bytes: ByteArray) { dir.mkdirs(); file(name).writeBytes(bytes) }
    override fun delete(name: String) { file(name).delete() }
    override fun list(): List<TtsCacheEntry> = dir.listFiles()?.map { TtsCacheEntry(it.name.removeSuffix(".mp3"), it.length(), it.lastModified()) }.orEmpty()
    override fun touch(name: String, now: Long) { file(name).setLastModified(now) }
    fun fileFor(name: String): File = file(name)
}

/**
 * Playback coordinator (section 10): Android built-in TTS (free, offline) or a cloud provider through the
 * audio cache. Handles audio focus (pauses on transient loss such as a phone call, stops on permanent loss),
 * chunked synthesis so the first sentence starts playing early, and clean interruption/Stop.
 */
@Singleton
class TtsManager @Inject constructor(
    @ApplicationContext private val context: Context,
    files: FileStore,
    settingsRepo: SettingsRepository,
    private val secretStore: SecretStore,
    private val elevenLabs: ElevenLabsTtsProvider,
    private val openAi: OpenAiTtsProvider,
    private val openAiCompat: OpenAiCompatibleTtsProvider,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val fs = FileTtsCacheFs(File(files.ttsCacheDir, "audio"))
    @Volatile private var cacheLimitMb: Int = 100
    private val cache = TtsCache(fs, maxBytes = { cacheLimitMb * 1024L * 1024L }, now = { System.currentTimeMillis() })

    private val _playback = MutableStateFlow(TtsPlayback())
    val playback: StateFlow<TtsPlayback> = _playback.asStateFlow()

    private var playJob: Job? = null
    private var currentPlayer: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var androidChunks: List<String> = emptyList()
    private var androidIndex = 0
    @Volatile private var pausedByFocus = false
    private var hasFocus = false
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    init {
        scope.launch { settingsRepo.settings.collect { cacheLimitMb = it.ttsCacheLimitMb } }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> stop()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> pauseForFocus()
            AudioManager.AUDIOFOCUS_GAIN -> resumeAfterFocus()
        }
    }

    fun cacheSizeBytes(): Long = cache.sizeBytes()
    fun clearCache() = cache.clear()

    suspend fun cloneElevenLabsVoice(name: String, sample: ByteArray, fileName: String, mimeType: String, apiKey: String): TtsVoice =
        elevenLabs.cloneVoice(name, sample, fileName, mimeType, apiKey)

    suspend fun listVoices(providerId: String, settings: AppSettings): Result<List<TtsVoice>> = runCatching {
        when (providerId) {
            "android" -> systemVoices()
            "elevenlabs" -> elevenLabs.listVoices(secretStore.get(KeystoreSecretStore.ELEVENLABS_KEY) ?: throw IllegalStateException("Add your ElevenLabs API key in Settings → Voice first."))
            "openai" -> {
                if (secretStore.get(KeystoreSecretStore.OPENAI_TTS_KEY).isNullOrBlank()) throw IllegalStateException("Add your OpenAI API key in Settings → Voice first.")
                openAi.listVoices("")
            }
            "openai_compatible" -> openAiCompat.listVoices(secretStore.get(KeystoreSecretStore.OPENAI_COMPAT_TTS_KEY).orEmpty(), settings.openAiCompatTtsBaseUrl)
            else -> emptyList()
        }
    }

    private suspend fun systemVoices(): List<TtsVoice> {
        val engine = ensureTts()
        return withContext(Dispatchers.Main) {
            runCatching { engine.voices.orEmpty().filter { !it.isNetworkConnectionRequired }.map { TtsVoice(it.name, "${it.name} (${it.locale.displayName})") } }.getOrDefault(emptyList())
        }
    }

    /** Play/stop toggle for a message bubble button. */
    fun toggle(messageId: String, rawText: String, voiceId: String?, providerOverride: String?, settings: AppSettings) {
        val current = _playback.value
        if (current.messageId == messageId && current.phase != PlaybackPhase.IDLE) stop()
        else speak(messageId, rawText, voiceId, providerOverride, settings)
    }

    fun speak(messageId: String, rawText: String, voiceId: String?, providerOverride: String?, settings: AppSettings) {
        val text = MessageParser.speechText(rawText, settings.alsoReadActions)
        if (text.isBlank()) return
        stop()
        val provider = providerOverride?.takeIf { it.isNotBlank() } ?: settings.ttsProvider
        _playback.value = TtsPlayback(messageId, PlaybackPhase.LOADING)
        playJob = scope.launch {
            try {
                if (!requestFocus()) { _playback.value = TtsPlayback(); return@launch }
                if (provider == "android") playAndroid(messageId, text, voiceId)
                else playRemote(messageId, text, voiceId, provider, settings)
                if (_playback.value.messageId == messageId) _playback.value = TtsPlayback()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_playback.value.messageId == messageId) _playback.value = TtsPlayback()
            } finally {
                releasePlayer()
                if (_playback.value.phase == PlaybackPhase.IDLE) abandonFocus()
            }
        }
    }

    fun stop() {
        val job = playJob
        playJob = null
        pausedByFocus = false
        job?.cancel()
        runCatching { currentPlayer?.stop() }
        releasePlayer()
        runCatching { tts?.stop() }
        abandonFocus()
        _playback.value = TtsPlayback()
    }

    private fun pauseForFocus() {
        pausedByFocus = true
        val player = currentPlayer
        if (player != null) {
            runCatching { if (player.isPlaying) player.pause() }
            if (_playback.value.phase == PlaybackPhase.PLAYING) _playback.value = _playback.value.copy(phase = PlaybackPhase.PAUSED)
        } else {
            runCatching { tts?.stop() }
            if (_playback.value.phase == PlaybackPhase.PLAYING) _playback.value = _playback.value.copy(phase = PlaybackPhase.PAUSED)
        }
    }

    private fun resumeAfterFocus() {
        if (!pausedByFocus) return
        pausedByFocus = false
        val player = currentPlayer
        if (player != null) {
            runCatching { player.start() }
            if (_playback.value.phase == PlaybackPhase.PAUSED) _playback.value = _playback.value.copy(phase = PlaybackPhase.PLAYING)
        }
        // Android built-in TTS: the playback loop notices pausedByFocus == false and re-speaks the current chunk.
    }

    // ----- Android built-in TTS -----

    private suspend fun ensureTts(): TextToSpeech = withContext(Dispatchers.Main) {
        tts?.let { return@withContext it }
        suspendCancellableCoroutine { cont ->
            lateinit var engine: TextToSpeech
            engine = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts = engine
                    if (cont.isActive) cont.resume(engine)
                } else if (cont.isActive) {
                    cont.resumeWithException(IllegalStateException("Android's built-in text-to-speech engine is not available on this device."))
                }
            }
        }
    }

    private suspend fun playAndroid(messageId: String, text: String, voiceId: String?) {
        val engine = ensureTts()
        withContext(Dispatchers.Main) {
            runCatching { engine.setLanguage(Locale.getDefault()) }
            voiceId?.takeIf { it.isNotBlank() }?.let { id -> runCatching { engine.voices?.firstOrNull { it.name == id }?.let { engine.voice = it } } }
        }
        androidChunks = TtsChunker.chunk(text, 3500)
        androidIndex = 0
        _playback.value = TtsPlayback(messageId, PlaybackPhase.PLAYING)
        while (androidIndex < androidChunks.size) {
            while (pausedByFocus) delay(60)
            if (!scope.isActive) return
            val finished = speakAndroidChunk(androidChunks[androidIndex])
            if (finished) androidIndex++ else while (pausedByFocus) delay(60)
        }
    }

    /** Speaks one chunk; returns true when it finished, false when it was stopped (focus loss or interruption). */
    private suspend fun speakAndroidChunk(text: String): Boolean = suspendCancellableCoroutine { cont ->
        val engine = tts ?: run { cont.resume(true); return@suspendCancellableCoroutine }
        val utteranceId = UUID.randomUUID().toString()
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) { if (id == utteranceId && cont.isActive) cont.resume(true) }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { if (id == utteranceId && cont.isActive) cont.resume(true) }
            override fun onError(id: String?, errorCode: Int) { if (id == utteranceId && cont.isActive) cont.resume(true) }
            override fun onStop(id: String?, interrupted: Boolean) { if (id == utteranceId && cont.isActive) cont.resume(false) }
        })
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), utteranceId)
        if (result != TextToSpeech.SUCCESS && cont.isActive) cont.resume(true)
    }

    // ----- Cloud TTS with cache + chunked playback -----

    private suspend fun playRemote(messageId: String, text: String, voiceId: String?, providerId: String, settings: AppSettings) {
        val provider: RemoteTtsProvider = when (providerId) {
            "elevenlabs" -> elevenLabs
            "openai_compatible" -> openAiCompat
            else -> openAi
        }
        val apiKey = when (providerId) {
            "elevenlabs" -> secretStore.get(KeystoreSecretStore.ELEVENLABS_KEY)
            "openai_compatible" -> secretStore.get(KeystoreSecretStore.OPENAI_COMPAT_TTS_KEY).orEmpty()
            else -> secretStore.get(KeystoreSecretStore.OPENAI_TTS_KEY)
        } ?: throw IllegalStateException("Missing API key for ${provider.displayName}")
        if (providerId == "openai_compatible" && settings.openAiCompatTtsBaseUrl.isBlank()) {
            throw IllegalStateException("Set the OpenAI-compatible TTS base URL in Settings → Voice first.")
        }
        val baseUrl = if (providerId == "openai_compatible") settings.openAiCompatTtsBaseUrl else null
        // ElevenLabs: a character/chat voice overrides the app default; the default may be a picked or cloned voice.
        val effectiveVoiceId = if (providerId == "elevenlabs") {
            voiceId?.takeIf { it.isNotBlank() } ?: settings.elevenLabsVoiceId.takeIf { it.isNotBlank() }
        } else voiceId
        val chunks = TtsChunker.chunk(text, provider.maxChunkChars)
        if (chunks.isEmpty()) return
        val model = when (providerId) {
            "elevenlabs" -> settings.elevenLabsModel
            "openai_compatible" -> settings.openAiCompatTtsModel
            else -> settings.openAiTtsModel
        }
        val defaultVoice = if (providerId == "openai_compatible") settings.openAiCompatTtsVoice else settings.openAiTtsVoice
        val extra = when (providerId) {
            "elevenlabs" -> "${settings.elevenLabsStability}/${settings.elevenLabsSimilarity}"
            "openai_compatible" -> "$defaultVoice|${baseUrl.orEmpty()}"
            else -> settings.openAiTtsVoice
        }
        suspend fun chunkFile(chunk: String): File {
            val key = cache.key(providerId, model, effectiveVoiceId.orEmpty(), extra, chunk)
            val cached = cache.get(key)
            if (cached == null) {
                val bytes = provider.synthesize(chunk, effectiveVoiceId, model, settings.elevenLabsStability, settings.elevenLabsSimilarity, defaultVoice, apiKey, baseUrl)
                cache.put(key, bytes)
            }
            return fs.fileFor(key) // TtsCacheFs keeps "<key>.mp3"
        }
        var nextFile = scope.async { chunkFile(chunks[0]) }
        for (i in chunks.indices) {
            val file = nextFile.await()
            val following = if (i + 1 < chunks.size) scope.async { chunkFile(chunks[i + 1]) } else null
            _playback.value = TtsPlayback(messageId, PlaybackPhase.PLAYING)
            playFile(file)
            nextFile = following ?: break
        }
    }

    private suspend fun playFile(file: File) = suspendCancellableCoroutine { cont ->
        val player = MediaPlayer()
        currentPlayer = player
        try {
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            player.setDataSource(file.absolutePath)
            player.setOnCompletionListener { if (cont.isActive) cont.resume(Unit) }
            player.setOnErrorListener { _, _, _ -> if (cont.isActive) cont.resumeWithException(IOException("Playback failed")); true }
            player.prepare()
            player.start()
        } catch (e: Exception) {
            runCatching { player.release() }
            if (currentPlayer === player) currentPlayer = null
            if (cont.isActive) cont.resumeWithException(e)
            return@suspendCancellableCoroutine
        }
        cont.invokeOnCancellation {
            runCatching { player.stop() }
            runCatching { player.release() }
            if (currentPlayer === player) currentPlayer = null
        }
    }

    private fun releasePlayer() {
        val player = currentPlayer ?: return
        currentPlayer = null
        runCatching { if (player.isPlaying) player.stop() }
        runCatching { player.release() }
    }

    // ----- audio focus -----

    private fun requestFocus(): Boolean {
        if (hasFocus) return true
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener(focusListener)
            .setWillPauseWhenDucked(true)
            .build()
        hasFocus = audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasFocus
    }

    private fun abandonFocus() {
        if (!hasFocus) return
        hasFocus = false
        runCatching {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener(focusListener).build()
            audioManager.abandonAudioFocusRequest(request)
        }
    }
}
