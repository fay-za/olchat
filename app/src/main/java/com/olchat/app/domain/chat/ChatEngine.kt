package com.olchat.app.domain.chat

import com.olchat.app.domain.prompt.PromptCharacter
import com.olchat.app.domain.prompt.PromptInput
import com.olchat.app.domain.prompt.PromptPersona
import com.olchat.app.domain.prompt.PromptBuilder
import com.olchat.app.domain.provider.ChatEvent
import com.olchat.app.domain.provider.ChatMessage
import com.olchat.app.domain.provider.ChatProvider
import com.olchat.app.domain.provider.ChatRequest
import com.olchat.app.domain.provider.ProviderError
import com.olchat.app.domain.provider.ProviderErrorKind
import com.olchat.app.domain.provider.Usage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion

/** Everything the engine needs for one reply. Pure data: no Room or Android types. */
data class ChatEngineInput(
    val speaker: PromptCharacter,
    val otherParticipants: List<PromptCharacter> = emptyList(),
    val persona: PromptPersona? = null,
    val pinnedMemories: List<String> = emptyList(),
    val summary: String = "",
    val globalFormatRuleEnabled: Boolean = true,
    val scenarioInstruction: String? = null,
    /** History after the rolling-summary anchor, oldest first, already resolved to selected alternates. */
    val history: List<ChatMessage> = emptyList(),
    /** Extra user message appended after [history]; normally null because the user message is already in history. */
    val newUserMessage: String? = null,
    val provider: ChatProvider,
    val request: ChatRequest,
    val apiKey: String?,
)

sealed interface EngineEvent {
    /** A streamed text delta (raw text, markers included). */
    data class Token(val text: String) : EngineEvent
    /** Normal completion: [raw] is the complete raw text (it may still contain the hidden completion marker). */
    data class Done(val raw: String, val usage: Usage?) : EngineEvent
    data class Failed(val error: ProviderError) : EngineEvent
}

/**
 * Builds the prompt with [PromptBuilder] and streams the provider's reply as [EngineEvent]s.
 * Cancelling the collecting coroutine cancels the provider call; whatever [raw] was collected so far is kept by the caller.
 */
object ChatEngine {
    fun generate(input: ChatEngineInput): Flow<EngineEvent> = flow {
        val prompt = PromptBuilder.build(
            PromptInput(
                character = input.speaker,
                otherParticipants = input.otherParticipants,
                persona = input.persona,
                pinnedMemories = input.pinnedMemories,
                summary = input.summary,
                globalFormatRuleEnabled = input.globalFormatRuleEnabled,
                scenarioInstruction = input.scenarioInstruction,
                history = input.history,
                userMessage = input.newUserMessage,
            ),
        )
        val raw = StringBuilder()
        var terminal = false
        input.provider.streamChat(input.request.copy(messages = prompt.messages), input.apiKey).collect { event ->
            when (event) {
                is ChatEvent.Delta -> {
                    raw.append(event.text)
                    emit(EngineEvent.Token(event.text))
                }
                is ChatEvent.Finished -> {
                    terminal = true
                    emit(EngineEvent.Done(raw.toString(), event.usage))
                }
                is ChatEvent.Error -> {
                    terminal = true
                    emit(EngineEvent.Failed(event.error))
                }
            }
        }
        if (!terminal) emit(EngineEvent.Done(raw.toString(), null))
    }
}

/** Runs a prompt to completion without emitting tokens (summaries, judge calls, AI-assisted creation). */
suspend fun ChatProvider.completeText(request: ChatRequest, apiKey: String?): String {
    val out = StringBuilder()
    var error: ProviderError? = null
    streamChat(request, apiKey).collect { event ->
        when (event) {
            is ChatEvent.Delta -> out.append(event.text)
            is ChatEvent.Finished -> Unit
            is ChatEvent.Error -> error = event.error
        }
    }
    error?.let { throw com.olchat.app.domain.provider.ProviderException(it) }
    return out.toString().trim()
}
