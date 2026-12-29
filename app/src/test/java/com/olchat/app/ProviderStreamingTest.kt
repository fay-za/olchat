package com.olchat.app

import com.olchat.app.data.providers.AnthropicProvider
import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.data.providers.OllamaProvider
import com.olchat.app.data.providers.OpenAiCompatibleProvider
import com.olchat.app.data.providers.OpenAiProvider
import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.provider.ChatEvent
import com.olchat.app.domain.provider.ChatMessage
import com.olchat.app.domain.provider.ChatRequest
import com.olchat.app.domain.provider.ProviderErrorKind
import com.olchat.app.domain.provider.ProviderException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class ProviderStreamingTest {
    private lateinit var server: MockWebServer
    private val client = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS).build()
    private val req = ChatRequest(
        baseUrl = "", model = "test-model",
        messages = listOf(ChatMessage(ChatMessage.Role.SYSTEM, "be nice"), ChatMessage(ChatMessage.Role.USER, "hi")),
        settings = GenerationSettings.RECOMMENDED, contextLength = 8192,
    )

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun base() = server.url("/").toString().trimEnd('/')

    @Test fun ollamaStreamsNewlineDelimitedJson() = runBlocking {
        server.enqueue(MockResponse().setBody(
            "{\"message\":{\"role\":\"assistant\",\"content\":\"Hello\"},\"done\":false}\n" +
                "{\"message\":{\"role\":\"assistant\",\"content\":\" there\"},\"done\":false}\n" +
                "{\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"prompt_eval_count\":10,\"eval_count\":2}\n",
        ))
        val events = OllamaProvider(client, OLChatJson, Dispatchers.IO).streamChat(req.copy(baseUrl = base()), null).toList()
        assertEquals("Hello there", events.filterIsInstance<ChatEvent.Delta>().joinToString("") { it.text })
        val done = events.last() as ChatEvent.Finished
        assertEquals(10, done.usage!!.promptTokens); assertEquals(2, done.usage!!.completionTokens)
        val recorded = server.takeRequest()
        assertEquals("/api/chat", recorded.path)
        val body = OLChatJson.parseToJsonElement(recorded.body.readUtf8()).let { it as kotlinx.serialization.json.JsonObject }
        assertEquals("test-model", body["model"]!!.let { (it as kotlinx.serialization.json.JsonPrimitive).content })
        assertTrue(recorded.body.toString().isNotEmpty())
    }

    @Test fun openAiStreamsSseWithBearerKey() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
            "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"},\"finish_reason\":null}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"},\"finish_reason\":null}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{\"content\":\"!\"},\"finish_reason\":\"stop\"}]}\n\n" +
                "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":8,\"completion_tokens\":2}}\n\n" +
                "data: [DONE]\n\n",
        ))
        val events = OpenAiProvider(client, OLChatJson, Dispatchers.IO).streamChat(req.copy(baseUrl = base() + "/v1"), "sk-secret").toList()
        assertEquals("Hi!", events.filterIsInstance<ChatEvent.Delta>().joinToString("") { it.text })
        val done = events.last() as ChatEvent.Finished
        assertEquals(8, done.usage!!.promptTokens); assertEquals(2, done.usage!!.completionTokens)
        val recorded = server.takeRequest()
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer sk-secret", recorded.getHeader("Authorization"))
    }

    @Test fun openAiCompatibleNeedsNoKeyAndUsesCustomBase() = runBlocking {
        server.enqueue(MockResponse().setBody("data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n"))
        val events = OpenAiCompatibleProvider(client, OLChatJson, Dispatchers.IO).streamChat(req.copy(baseUrl = base() + "/v1"), null).toList()
        assertEquals("ok", events.filterIsInstance<ChatEvent.Delta>().joinToString("") { it.text })
        val recorded = server.takeRequest()
        assertEquals(null, recorded.getHeader("Authorization"))
        assertEquals("/v1/chat/completions", recorded.path)
    }

    @Test fun anthropicStreamsEventsWithRequiredHeaders() = runBlocking {
        server.enqueue(MockResponse().setBody(
            "event: message_start\ndata: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":30}}}\n\n" +
                "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Hey\"}}\n\n" +
                "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\" you\"}}\n\n" +
                "event: message_delta\ndata: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":4}}\n\n" +
                "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n",
        ))
        val events = AnthropicProvider(client, OLChatJson, Dispatchers.IO).streamChat(req.copy(baseUrl = base()), "sk-ant-key").toList()
        assertEquals("Hey you", events.filterIsInstance<ChatEvent.Delta>().joinToString("") { it.text })
        val done = events.last() as ChatEvent.Finished
        assertEquals(30, done.usage!!.promptTokens); assertEquals(4, done.usage!!.completionTokens)
        val recorded = server.takeRequest()
        assertEquals("/v1/messages", recorded.path)
        assertEquals("sk-ant-key", recorded.getHeader("x-api-key"))
        assertEquals("2023-06-01", recorded.getHeader("anthropic-version"))
        val body = recorded.body.readUtf8()
        assertTrue(body.contains("\"system\":\"be nice\""))
    }

    @Test fun httpErrorsBecomePlainLanguageChatEvents() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{\"error\":{\"message\":\"Incorrect API key provided: sk-...\"}}"))
        val openAi = OpenAiProvider(client, OLChatJson, Dispatchers.IO).streamChat(req.copy(baseUrl = base() + "/v1"), "bad").toList()
        val err = openAi.single() as ChatEvent.Error
        assertEquals(ProviderErrorKind.AUTH, err.error.kind)
        assertEquals("This key doesn't look valid", err.error.message)
        assertTrue(err.error.details!!.contains("Incorrect API key"))

        server.enqueue(MockResponse().setResponseCode(429).setBody("{\"error\":{\"message\":\"rate limited\"}}"))
        val claude = AnthropicProvider(client, OLChatJson, Dispatchers.IO).streamChat(req.copy(baseUrl = base()), "k").toList()
        assertEquals("You've hit this provider's rate limit, try again in a moment", (claude.single() as ChatEvent.Error).error.message)

        server.enqueue(MockResponse().setResponseCode(404).setBody("{\"error\":\"model 'x' not found\"}"))
        val ollama = OllamaProvider(client, OLChatJson, Dispatchers.IO).streamChat(req.copy(baseUrl = base()), null).toList()
        val nf = (ollama.single() as ChatEvent.Error).error
        assertEquals(ProviderErrorKind.NOT_FOUND, nf.kind)
        assertEquals("That model doesn't exist on this provider", nf.message)
    }

    @Test fun timeoutIsMappedWithoutSilentRetriesMidStream() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val fast = OkHttpClient.Builder().connectTimeout(300, TimeUnit.MILLISECONDS).readTimeout(300, TimeUnit.MILLISECONDS).build()
        val events = OpenAiProvider(fast, OLChatJson, Dispatchers.IO).streamChat(req.copy(baseUrl = base() + "/v1"), "k").toList()
        val err = events.single() as ChatEvent.Error
        assertEquals(ProviderErrorKind.TIMEOUT, err.error.kind)
        assertEquals("The server took too long to answer", err.error.message)
        assertEquals(1, server.requestCount) // exactly one attempt: never resend a chat request automatically
    }

    @Test fun modelListsAndConnectionTests() = runBlocking {
        server.enqueue(MockResponse().setBody("{\"models\":[{\"name\":\"llama3.2:latest\"},{\"name\":\"qwen2.5:7b\"}]}"))
        val ollama = OllamaProvider(client, OLChatJson, Dispatchers.IO)
        assertEquals(listOf("llama3.2:latest", "qwen2.5:7b"), ollama.listModels(base(), null))
        assertEquals("/api/tags", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("{\"data\":[{\"id\":\"gpt-4o-mini\"}]}"))
        val openAi = OpenAiProvider(client, OLChatJson, Dispatchers.IO)
        assertEquals(listOf("gpt-4o-mini"), openAi.listModels(base() + "/v1", "sk-x"))
        val openAiReq = server.takeRequest()
        assertEquals("/v1/models", openAiReq.path)
        assertEquals("Bearer sk-x", openAiReq.getHeader("Authorization"))

        server.enqueue(MockResponse().setBody("{\"data\":[{\"id\":\"claude-sonnet-4-5\"}]}"))
        val claude = AnthropicProvider(client, OLChatJson, Dispatchers.IO)
        assertEquals(listOf("claude-sonnet-4-5"), claude.listModels(base(), "sk-ant"))
        val claudeReq = server.takeRequest()
        assertEquals("/v1/models", claudeReq.path)
        assertEquals("sk-ant", claudeReq.getHeader("x-api-key"))
        assertEquals("2023-06-01", claudeReq.getHeader("anthropic-version"))

        // testConnection surfaces the mapped error
        server.enqueue(MockResponse().setResponseCode(401).setBody("{\"error\":{\"message\":\"bad key\"}}"))
        val failure = runCatching { openAi.testConnection(base() + "/v1", "nope") }.exceptionOrNull()
        assertTrue(failure is ProviderException)
        assertEquals(ProviderErrorKind.AUTH, (failure as ProviderException).error.kind)
    }

    @Test fun cleartextToPublicHostsIsBlockedBeforeAnyRequest() = runBlocking {
        val provider = OpenAiCompatibleProvider(client, OLChatJson, Dispatchers.IO)
        val events = provider.streamChat(req.copy(baseUrl = "http://example.com/v1"), null).toList()
        val err = events.single() as ChatEvent.Error
        assertEquals(ProviderErrorKind.CLEARTEXT_BLOCKED, err.error.kind)
        assertEquals(0, server.requestCount)
        assertFalse(err.error.message.isBlank())
    }
}
