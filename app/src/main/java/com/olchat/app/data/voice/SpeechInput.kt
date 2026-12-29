package com.olchat.app.data.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

sealed interface SpeechResult {
    /** Recognized text for one utterance. */
    data class Heard(val text: String) : SpeechResult
    /** Nothing usable was heard (silence, timeout, noise): keep listening. */
    data object Retry : SpeechResult
    /** Speech input cannot continue (permission missing, recognizer unavailable...). */
    data class Failed(val message: String, val fatal: Boolean = true) : SpeechResult
}

/** Thin wrapper around Android's [SpeechRecognizer] that exposes one suspend "listen for one utterance" call. */
class SpeechInput(private val context: Context) {
    fun isAvailable(): Boolean = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    suspend fun listenOnce(): SpeechResult = withContext<SpeechResult>(Dispatchers.Main) {
        if (!isAvailable()) return@withContext SpeechResult.Failed("Speech recognition is not available on this device. Type your message instead.")
        suspendCancellableCoroutine<SpeechResult> { cont ->
            val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            var finished = false
            fun finish(result: SpeechResult) {
                if (finished) return
                finished = true
                runCatching { recognizer.destroy() }
                if (cont.isActive) cont.resume(result)
            }
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                override fun onError(error: Int) {
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> finish(SpeechResult.Retry)
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> finish(SpeechResult.Failed("Microphone permission is needed for voice calls. Allow it or type instead."))
                        SpeechRecognizer.ERROR_AUDIO -> finish(SpeechResult.Failed("The microphone could not be opened. It may be used by another app."))
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> finish(SpeechResult.Failed("Speech recognition needs a working connection or an offline speech service."))
                        else -> finish(SpeechResult.Retry)
                    }
                }
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                    finish(if (text.isNullOrBlank()) SpeechResult.Retry else SpeechResult.Heard(text))
                }
            })
            cont.invokeOnCancellation { runCatching { recognizer.cancel(); recognizer.destroy() } }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            }
            runCatching { recognizer.startListening(intent) }.onFailure {
                finish(SpeechResult.Failed("Speech recognition could not start on this device. Type your message instead."))
            }
        }
    }
}
