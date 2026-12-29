package com.olchat.app.domain.provider

import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.model.ProviderCapabilities
import com.olchat.app.domain.model.ProviderType
import kotlinx.coroutines.flow.Flow

/** One message in the wire format sent to a provider. */
data class ChatMessage(val role: Role, val content: String) {
    enum class Role(val wire: String) { SYSTEM("system"), USER("user"), ASSISTANT("assistant") }
}

/** Everything needed to run one chat request. The API key is passed separately and never stored in the request. */
data class ChatRequest(
    val baseUrl: String,
    val model: String,
    val messages: List<ChatMessage>,
    val settings: GenerationSettings,
    val contextLength: Int,
)

data class Usage(val promptTokens: Int? = null, val completionTokens: Int? = null)

sealed interface ChatEvent {
    data class Delta(val text: String) : ChatEvent
    data class Finished(val usage: Usage? = null) : ChatEvent
    data class Error(val error: ProviderError) : ChatEvent
}

enum class ProviderErrorKind { AUTH, RATE_LIMIT, NETWORK, NOT_FOUND, TIMEOUT, BAD_REQUEST, SERVER, STREAM_INTERRUPTED, CLEARTEXT_BLOCKED, CANCELLED, UNKNOWN }

/** Explicit error model: a plain-language message for the UI plus raw details hidden behind "Details". */
data class ProviderError(
    val kind: ProviderErrorKind,
    val message: String,
    val details: String? = null,
    val httpStatus: Int? = null,
) {
    companion object {
        fun of(kind: ProviderErrorKind, details: String? = null, httpStatus: Int? = null): ProviderError =
            ProviderError(kind, defaultMessage(kind), details, httpStatus)

        fun defaultMessage(kind: ProviderErrorKind): String = when (kind) {
            ProviderErrorKind.AUTH -> "This key doesn't look valid"
            ProviderErrorKind.RATE_LIMIT -> "You've hit this provider's rate limit, try again in a moment"
            ProviderErrorKind.NETWORK -> "Couldn't reach the server, check the address and your connection"
            ProviderErrorKind.NOT_FOUND -> "That model doesn't exist on this provider"
            ProviderErrorKind.TIMEOUT -> "The server took too long to answer"
            ProviderErrorKind.BAD_REQUEST -> "The provider rejected the request"
            ProviderErrorKind.SERVER -> "The provider had a problem on its side"
            ProviderErrorKind.STREAM_INTERRUPTED -> "The connection dropped while the reply was streaming"
            ProviderErrorKind.CLEARTEXT_BLOCKED -> "Plain http:// is only allowed for local network addresses"
            ProviderErrorKind.CANCELLED -> "Cancelled"
            ProviderErrorKind.UNKNOWN -> "Something went wrong while talking to the provider"
        }
    }
}

class ProviderException(val error: ProviderError) : Exception(error.message)

/**
 * The only surface the UI and chat engine know about. Adding a provider (for example Gemini) means
 * adding one implementation of this interface and one entry in the factory.
 */
interface ChatProvider {
    val type: ProviderType

    /** Capabilities for the given model (null = provider defaults). */
    fun capabilities(model: String? = null): ProviderCapabilities

    /** Streaming chat completion. Emits deltas, then Finished or Error. Cancelling the flow cancels the HTTP call. */
    fun streamChat(request: ChatRequest, apiKey: String?): Flow<ChatEvent>

    /** Fetches available model ids. Throws ProviderException on failure. */
    suspend fun listModels(baseUrl: String, apiKey: String?): List<String>

    /** Verifies that the address, key and connection work. Throws ProviderException on failure. */
    suspend fun testConnection(baseUrl: String, apiKey: String?)
}
