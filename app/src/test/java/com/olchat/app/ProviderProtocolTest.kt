package com.olchat.app

import com.olchat.app.data.providers.AnthropicProtocol
import com.olchat.app.data.providers.AnthropicProvider
import com.olchat.app.data.providers.CleartextPolicy
import com.olchat.app.data.providers.OllamaProtocol
import com.olchat.app.data.providers.OllamaProvider
import com.olchat.app.data.providers.OpenAiProtocol
import com.olchat.app.data.providers.OpenAiProvider
import com.olchat.app.data.providers.ProviderErrors
import com.olchat.app.data.providers.ProviderUrls
import com.olchat.app.data.providers.SseAccumulator
import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.provider.ProviderErrorKind
import com.olchat.app.domain.model.ProviderType
import com.olchat.app.domain.model.ReplyLength
import com.olchat.app.domain.model.ResponseStyle
import com.olchat.app.domain.provider.ChatMessage
import com.olchat.app.domain.provider.ChatMessage.Role
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderProtocolTest {
    private val messages = listOf(ChatMessage(Role.SYSTEM, "sys"), ChatMessage(Role.USER, "hi"), ChatMessage(Role.ASSISTANT, "hello"), ChatMessage(Role.USER, "how are you?"))
    private val settings = GenerationSettings.RECOMMENDED.withStyle(ResponseStyle.CREATIVE).withLength(ReplyLength.LONG, OpenAiProvider.capabilitiesFor("gpt-4o"))

    @Test fun openAiBodyMapsSettings() {
        val s = GenerationSettings.RECOMMENDED.withStyle(ResponseStyle.CREATIVE).withTemperature(0.9f).withLength(ReplyLength.LONG, OpenAiProvider.capabilitiesFor("gpt-4o"))
            .withAvoidRepetition(com.olchat.app.domain.model.AvoidRepetition.MEDIUM, OpenAiProvider.capabilitiesFor("gpt-4o")).withSeed(7).withStopSequences(listOf("END"))
        val body = OpenAiProtocol.buildChatBody("gpt-4o", messages, s, OpenAiProvider.capabilitiesFor("gpt-4o"))
        assertEquals("gpt-4o", body["model"]!!.jsonPrimitive.content)
        assertTrue(body["stream"]!!.jsonPrimitive.boolean)
        assertEquals(600, body["max_tokens"]!!.jsonPrimitive.int)
        assertEquals(0.9, body["temperature"]!!.jsonPrimitive.double, 0.0001)
        assertEquals(0.95, body["top_p"]!!.jsonPrimitive.double, 0.0001)
        assertEquals(0.6, body["frequency_penalty"]!!.jsonPrimitive.double, 0.0001)
        assertEquals(0.4, body["presence_penalty"]!!.jsonPrimitive.double, 0.0001)
        assertEquals(7, body["seed"]!!.jsonPrimitive.int)
        assertEquals("END", body["stop"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals(4, body["messages"]!!.jsonArray.size)
        assertEquals("system", body["messages"]!!.jsonArray[0].jsonObject["role"]!!.jsonPrimitive.content)
    }

    @Test fun openAiReasoningModelUsesMaxCompletionTokensAndNoSampling() {
        val caps = OpenAiProvider.capabilitiesFor("o3-mini")
        val s = GenerationSettings.RECOMMENDED.withAvoidRepetition(com.olchat.app.domain.model.AvoidRepetition.HIGH, caps)
        val body = OpenAiProtocol.buildChatBody("o3-mini", messages, s, caps)
        assertEquals(300, body["max_completion_tokens"]!!.jsonPrimitive.int)
        assertNull(body["max_tokens"]); assertNull(body["temperature"]); assertNull(body["top_p"])
        assertNull(body["frequency_penalty"]); assertNull(body["presence_penalty"])
    }

    @Test fun openAiStreamParsing() {
        val first = OpenAiProtocol.parseStreamData("""{"choices":[{"delta":{"role":"assistant"},"finish_reason":null}]}""")!!
        assertNull(first.delta); assertFalse(first.finished)
        val second = OpenAiProtocol.parseStreamData("""{"choices":[{"delta":{"content":"Hel"},"finish_reason":null}]}""")!!
        assertEquals("Hel", second.delta)
        val usage = OpenAiProtocol.parseStreamData("""{"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":5}}""")!!
        assertEquals(12, usage.usagePrompt); assertEquals(5, usage.usageCompletion)
        val done = OpenAiProtocol.parseStreamData("[DONE]")!!
        assertTrue(done.finished)
        val err = OpenAiProtocol.parseStreamData("""{"error":{"message":"overloaded"}}""")!!
        assertEquals("overloaded", err.error)
    }

    @Test fun sseAccumulatorHandlesCommentsEventsAndMultilineData() {
        val sse = SseAccumulator()
        assertNull(sse.feed(": keep-alive"))
        assertNull(sse.feed("event: message"))
        assertNull(sse.feed("data: {\"a\":1}"))
        assertEquals("{\"a\":1}", sse.feed(""))
        assertNull(sse.feed("data: line1"))
        assertNull(sse.feed("data:line2"))
        assertEquals("line1\nline2", sse.feed(""))
        assertNull(sse.feed(""))
        assertNull(sse.feed("data: tail"))
        assertEquals("tail", sse.flush())
    }

    @Test fun ollamaBodyAndLineParsing() {
        val caps = OllamaProvider.CAPS
        val s = GenerationSettings.RECOMMENDED.withStyle(ResponseStyle.WILD).withAvoidRepetition(com.olchat.app.domain.model.AvoidRepetition.HIGH, caps).withSeed(3)
        val body: JsonObject = OllamaProtocol.buildChatBody("llama3.2", messages, s, caps)
        assertEquals("llama3.2", body["model"]!!.jsonPrimitive.content)
        assertTrue(body["stream"]!!.jsonPrimitive.boolean)
        val options = body["options"]!!.jsonObject
        assertEquals(1.2, options["temperature"]!!.jsonPrimitive.double, 0.0001)
        assertEquals(0.98, options["top_p"]!!.jsonPrimitive.double, 0.0001)
        assertEquals(40, options["top_k"]!!.jsonPrimitive.int)
        assertEquals(1.35, options["repeat_penalty"]!!.jsonPrimitive.double, 0.0001)
        assertEquals(300, options["num_predict"]!!.jsonPrimitive.int)
        assertEquals(3, options["seed"]!!.jsonPrimitive.int)
        assertNull(options["frequency_penalty"])

        val chunk = OllamaProtocol.parseLine("""{"message":{"role":"assistant","content":"Hi"},"done":false}""")!!
        assertEquals("Hi", chunk.delta); assertFalse(chunk.done)
        val last = OllamaProtocol.parseLine("""{"message":{"role":"assistant","content":""},"done":true,"prompt_eval_count":20,"eval_count":4}""")!!
        assertTrue(last.done); assertEquals(20, last.promptTokens); assertEquals(4, last.completionTokens)
        assertEquals("boom", OllamaProtocol.parseLine("""{"error":"boom"}""")!!.error)
        assertNull(OllamaProtocol.parseLine("   "))
    }

    @Test fun anthropicBodyAndEventParsing() {
        val caps = AnthropicProvider.CAPS
        val s = GenerationSettings.RECOMMENDED.withStyle(ResponseStyle.CREATIVE).withLength(ReplyLength.LONG, caps).withAvoidRepetition(com.olchat.app.domain.model.AvoidRepetition.HIGH, caps).withSeed(9)
        val body = AnthropicProtocol.buildChatBody("claude-sonnet-4-5", messages, s, caps)
        assertEquals("sys", body["system"]!!.jsonPrimitive.content)
        assertEquals(600, body["max_tokens"]!!.jsonPrimitive.int)
        assertEquals(1.0, body["temperature"]!!.jsonPrimitive.double, 0.0001)
        assertEquals(3, body["messages"]!!.jsonArray.size) // system extracted, user/assistant alternate
        assertEquals("user", body["messages"]!!.jsonArray[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertNull(body["frequency_penalty"]); assertNull(body["presence_penalty"]); assertNull(body["seed"]); assertNull(body["repeat_penalty"])
        // range clamping: temperature max 1.0 for Claude
        val hot = AnthropicProtocol.buildChatBody("claude-sonnet-4-5", messages, GenerationSettings.RECOMMENDED.withStyle(ResponseStyle.WILD), caps)
        assertEquals(1.0, hot["temperature"]!!.jsonPrimitive.double, 0.0001)

        val start = AnthropicProtocol.parseEvent("""{"type":"message_start","message":{"usage":{"input_tokens":25}}}""")!!
        assertEquals(25, start.inputTokens)
        val delta = AnthropicProtocol.parseEvent("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hello"}}""")!!
        assertEquals("Hello", delta.delta)
        val ping = AnthropicProtocol.parseEvent("""{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{}"}}""")!!
        assertNull(ping.delta)
        val msgDelta = AnthropicProtocol.parseEvent("""{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":9}}""")!!
        assertTrue(msgDelta.finished); assertEquals(9, msgDelta.outputTokens)
        val err = AnthropicProtocol.parseEvent("""{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""")!!
        assertEquals("Overloaded", err.error)
    }

    @Test fun modelListParsing() {
        assertEquals(listOf("gpt-4o", "gpt-4o-mini"), OpenAiProtocol.parseModels("""{"data":[{"id":"gpt-4o-mini"},{"id":"gpt-4o"}]}"""))
        assertEquals(listOf("llama3.2:latest"), OllamaProtocol.parseModels("""{"models":[{"name":"llama3.2:latest","size":1}]}"""))
        assertEquals(listOf("claude-a"), AnthropicProtocol.parseModels("""{"data":[{"id":"claude-a","display_name":"Claude A"}]}"""))
    }

    @Test fun errorMappingIsPlainLanguage() {
        assertEquals(ProviderErrorKind.AUTH, ProviderErrors.fromHttp(401, "{}", "bad key").kind)
        assertEquals("This key doesn't look valid", ProviderErrors.fromHttp(403, null).message)
        assertEquals(ProviderErrorKind.AUTH, ProviderErrors.fromHttp(403, null).kind)
        assertEquals("You've hit this provider's rate limit, try again in a moment", ProviderErrors.fromHttp(429, null).message)
        assertEquals("That model doesn't exist on this provider", ProviderErrors.fromHttp(404, null).message)
        assertEquals("The server took too long to answer", ProviderErrors.fromThrowable(java.net.SocketTimeoutException()).message)
        assertEquals("Couldn't reach the server, check the address and your connection", ProviderErrors.fromThrowable(java.net.UnknownHostException("x")).message)
        assertEquals("Couldn't reach the server, check the address and your connection", ProviderErrors.fromThrowable(java.net.ConnectException("refused")).message)
        assertEquals(ProviderErrorKind.SERVER, ProviderErrors.fromHttp(503, "busy").kind)
        val e = ProviderErrors.fromHttp(400, "{\"error\":\"bad\"}", "model not found: x")
        assertEquals(ProviderErrorKind.BAD_REQUEST, e.kind)
        assertTrue(e.details!!.contains("model not found: x")); assertTrue(e.details!!.contains("HTTP 400"))
        assertEquals(ProviderErrorKind.STREAM_INTERRUPTED, ProviderErrors.fromThrowable(java.io.IOException("reset"), streaming = true).kind)
        assertEquals(ProviderErrorKind.NETWORK, ProviderErrors.fromThrowable(java.io.IOException("reset"), streaming = false).kind)
    }

    @Test fun cleartextOnlyForLocalAddresses() {
        assertTrue(CleartextPolicy.isAllowed("http://192.168.1.20:11434"))
        assertTrue(CleartextPolicy.isAllowed("http://10.0.2.2:11434"))
        assertTrue(CleartextPolicy.isAllowed("http://172.16.5.4:11434"))
        assertTrue(CleartextPolicy.isAllowed("http://172.31.0.1:11434"))
        assertTrue(CleartextPolicy.isAllowed("http://127.0.0.1:8080"))
        assertTrue(CleartextPolicy.isAllowed("http://localhost:11434"))
        assertTrue(CleartextPolicy.isAllowed("http://mypc.local:11434"))
        assertTrue(CleartextPolicy.isAllowed("http://[fe80::1]:11434"))
        assertFalse(CleartextPolicy.isAllowed("http://8.8.8.8/v1"))
        assertFalse(CleartextPolicy.isAllowed("http://172.32.0.1:11434"))
        assertFalse(CleartextPolicy.isAllowed("http://spacegd.online/olchat-api"))
        assertTrue(CleartextPolicy.isAllowed("https://spacegd.online/olchat-api"))
        assertTrue(CleartextPolicy.isAllowed("https://api.openai.com/v1"))
    }

    @Test fun baseUrlNormalization() {
        assertEquals("http://192.168.1.20:11434", ProviderUrls.normalize(" 192.168.1.20:11434/ ", "http://localhost:11434"))
        assertEquals("http://localhost:11434", ProviderUrls.normalize("", "http://localhost:11434"))
        assertEquals("https://api.openai.com/v1", ProviderUrls.normalize(null, "https://api.openai.com/v1"))
        assertEquals("https://x.example/v1", ProviderUrls.normalize("https://x.example/v1/", "https://api.openai.com/v1"))
        assertEquals("http://localhost:1234/v1", ProviderUrls.normalize("localhost:1234/v1/", ""))
        assertNotNull(ProviderType.OLLAMA.label)
    }
}
