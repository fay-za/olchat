package com.olchat.app

import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.data.tts.ElevenLabsTtsProvider
import com.olchat.app.data.tts.OpenAiCompatibleTtsProvider
import com.olchat.app.data.tts.OpenAiTtsProvider
import com.olchat.app.domain.provider.ProviderErrorKind
import com.olchat.app.domain.provider.ProviderException
import com.olchat.app.domain.tts.TtsCache
import com.olchat.app.domain.tts.TtsCacheEntry
import com.olchat.app.domain.tts.TtsCacheFs
import com.olchat.app.domain.tts.TtsChunker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

private class MemoryCacheFs(private val clock: () -> Long) : TtsCacheFs {
    val files = HashMap<String, ByteArray>()
    val used = HashMap<String, Long>()
    var deleted = 0
    override fun read(name: String): ByteArray? = files[name]?.copyOf()
    override fun write(name: String, bytes: ByteArray) { files[name] = bytes.copyOf(); used[name] = clock() }
    override fun delete(name: String) { files.remove(name); used.remove(name); deleted++ }
    override fun list(): List<TtsCacheEntry> = files.map { (name, bytes) -> TtsCacheEntry(name, bytes.size.toLong(), used[name] ?: 0L) }
    override fun touch(name: String, now: Long) { if (files.containsKey(name)) used[name] = now }
}

class TtsCacheTest {
    private var now = 1_000L
    private val fs = MemoryCacheFs { now }

    @Test fun keyDependsOnEveryInput() {
        val cache = TtsCache(fs, { 1_000_000 }, { now })
        val a = cache.key("elevenlabs", "model", "voice", "0.5/0.75", "Hello")
        val b = cache.key("elevenlabs", "model", "voice", "0.5/0.75", "Hello")
        assertEquals(a, b)
        assertTrue(a != cache.key("elevenlabs", "model", "voice2", "0.5/0.75", "Hello"))
        assertTrue(a != cache.key("openai", "model", "voice", "0.5/0.75", "Hello"))
        assertTrue(a != cache.key("elevenlabs", "model", "voice", "0.5/0.75", "Hello!"))
    }

    @Test fun missesThenHitsWithoutReplacing() {
        val cache = TtsCache(fs, { 1_000_000 }, { now })
        val key = cache.key("p", "m", "v", "x", "text")
        assertNull(cache.get(key))
        cache.put(key, byteArrayOf(1, 2, 3))
        now += 50
        assertArrayEquals(byteArrayOf(1, 2, 3), cache.get(key))
        assertEquals(1, cache.entryCount())
        assertEquals(3L, cache.sizeBytes())
        assertEquals(1050L, fs.used[key]) // reading refreshes recency
    }

    @Test fun evictsOldestUsedEntriesWhenOverLimit() {
        val cache = TtsCache(fs, { 10 }, { now })
        cache.put("a", ByteArray(4)); now += 10
        cache.put("b", ByteArray(4)); now += 10
        assertEquals(2, cache.entryCount())
        cache.get("a"); now += 10 // a is now more recent than b
        cache.put("c", ByteArray(4)) // 12 bytes > 10 -> evict least recently used: b
        assertEquals(setOf("a", "c"), fs.files.keys)
        assertEquals(1, fs.deleted)
        // the entry just written is never the one evicted
        cache.put("d", ByteArray(20))
        assertTrue(fs.files.containsKey("d"))
        assertTrue(cache.sizeBytes() <= 20)
    }

    @Test fun clearRemovesEverythingAndLimitChangeAppliesOnNextPut() {
        val cache = TtsCache(fs, { 100 }, { now })
        cache.put("a", ByteArray(40)); cache.put("b", ByteArray(40))
        cache.clear()
        assertEquals(0, cache.entryCount())
        assertNull(cache.get("a"))
        cache.put("c", ByteArray(60)); cache.put("d", ByteArray(60)); cache.put("e", ByteArray(60))
        assertTrue(cache.sizeBytes() <= 100)
    }
}

class TtsChunkerTest {
    @Test fun shortTextStaysOneChunk() {
        assertEquals(listOf("Hello there."), TtsChunker.chunk("  Hello   there.  ", 100))
        assertEquals(emptyList<String>(), TtsChunker.chunk("   ", 100))
    }

    @Test fun splitsAtSentenceBoundariesWithinLimit() {
        val text = "First sentence here. Second sentence follows! Third one? Fourth."
        val chunks = TtsChunker.chunk(text, 40)
        assertTrue(chunks.size >= 2)
        chunks.forEach { assertTrue("chunk too long: ${it.length}", it.length <= 40) }
        assertEquals(text, chunks.joinToString(" "))
    }

    @Test fun hardSplitsOverlongSentences() {
        val long = (1..30).joinToString(" ") { "word$it" } + "."
        val chunks = TtsChunker.chunk(long, 50)
        assertTrue(chunks.size >= 3)
        chunks.forEach { assertTrue(it.length <= 50) }
        assertEquals(long, chunks.joinToString(" "))
    }
}

class TtsProviderWireTest {
    private val server = MockWebServer()
    private val client = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS).build()

    @Test fun elevenLabsSynthesizeAndListVoices() = runBlocking {
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        val provider = ElevenLabsTtsProvider(client, OLChatJson, Dispatchers.IO).apply { baseUrl = base }
        server.enqueue(MockResponse().setBody(okio.Buffer().write(byteArrayOf(1, 2, 3, 4))))
        val audio = provider.synthesize("Hello there.", "voice123", "eleven_multilingual_v2", 0.4f, 0.8f, "alloy", "xi-secret")
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), audio)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/v1/text-to-speech/voice123?output_format=mp3_44100_128", req.path)
        assertEquals("xi-secret", req.getHeader("xi-api-key"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"text\":\"Hello there.\"")); assertTrue(body.contains("\"model_id\":\"eleven_multilingual_v2\""))
        assertTrue(body.contains("\"stability\":0.4")); assertTrue(body.contains("\"similarity_boost\":0.8"))

        server.enqueue(MockResponse().setBody("""{"voices":[{"voice_id":"v1","name":"Rachel"},{"voice_id":"v2","name":"Adam"}]}"""))
        val voices = provider.listVoices("xi-secret")
        assertEquals(listOf("v1" to "Rachel", "v2" to "Adam"), voices.map { it.id to it.name })
        assertEquals("/v1/voices", server.takeRequest().path)

        // a 401 becomes the plain-language auth error
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"detail":{"message":"Invalid API key"}}"""))
        val err = runCatching { provider.listVoices("bad") }.exceptionOrNull() as ProviderException
        assertEquals(ProviderErrorKind.AUTH, err.error.kind)
        assertEquals("This key doesn't look valid", err.error.message)
        server.shutdown()
    }

    @Test fun openAiTtsSynthesizeAndVoices() = runBlocking {
        server.start()
        val provider = OpenAiTtsProvider(client, OLChatJson, Dispatchers.IO).apply { baseUrl = server.url("/").toString().trimEnd('/') + "/v1" }
        server.enqueue(MockResponse().setBody(okio.Buffer().write(byteArrayOf(9, 8, 7))))
        val audio = provider.synthesize("Hi.", null, "gpt-4o-mini-tts", 0f, 0f, "nova", "sk-test")
        assertArrayEquals(byteArrayOf(9, 8, 7), audio)
        val req = server.takeRequest()
        assertEquals("/v1/audio/speech", req.path)
        assertEquals("Bearer sk-test", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"model\":\"gpt-4o-mini-tts\"")); assertTrue(body.contains("\"voice\":\"nova\"")); assertTrue(body.contains("\"input\":\"Hi.\"")); assertTrue(body.contains("\"response_format\":\"mp3\""))
        assertTrue(provider.listVoices("").any { it.id == "alloy" })
        server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
        val err = runCatching { provider.synthesize("x", null, "tts-1", 0f, 0f, "alloy", "k") }.exceptionOrNull() as ProviderException
        assertEquals(ProviderErrorKind.RATE_LIMIT, err.error.kind)
        server.shutdown()
    }

    @Test fun elevenLabsCloneVoiceUploadsMultipartSampleAndReturnsVoiceId() = runBlocking {
        server.start()
        val provider = ElevenLabsTtsProvider(client, OLChatJson, Dispatchers.IO).apply { baseUrl = server.url("/").toString().trimEnd('/') }
        server.enqueue(MockResponse().setBody("""{"voice_id":"cloned1"}"""))
        val sample = byteArrayOf(1, 2, 3, 4)
        val voice = provider.cloneVoice("My Voice", sample, "sample.m4a", "audio/mp4", "xi-key")
        assertEquals("cloned1", voice.id); assertEquals("My Voice", voice.name)
        val req = server.takeRequest()
        assertEquals("POST", req.method); assertEquals("/v1/voices/add", req.path); assertEquals("xi-key", req.getHeader("xi-api-key"))
        assertTrue(req.getHeader("Content-Type").orEmpty().startsWith("multipart/form-data"))
        val bodyBytes = req.body.readByteArray()
        val bodyText = String(bodyBytes, Charsets.ISO_8859_1)
        assertTrue(bodyText.contains("name=\"name\"")); assertTrue(bodyText.contains("My Voice"))
        assertTrue(bodyText.contains("name=\"files\"")); assertTrue(bodyText.contains("filename=\"sample.m4a\""))
        assertTrue((0..bodyBytes.size - 4).any { i ->
            bodyBytes[i] == 1.toByte() && bodyBytes[i + 1] == 2.toByte() && bodyBytes[i + 2] == 3.toByte() && bodyBytes[i + 3] == 4.toByte()
        })
        server.shutdown()
    }

    @Test fun openAiCompatibleTtsPostsToAudioSpeechWithOptionalKeyAndDiscoversVoices() = runBlocking {
        server.start()
        val base = server.url("/").toString().trimEnd('/') + "/v1"
        val provider = OpenAiCompatibleTtsProvider(client, OLChatJson, Dispatchers.IO)
        server.enqueue(MockResponse().setBody(okio.Buffer().write(byteArrayOf(4, 5, 6))))
        val audio = provider.synthesize("Hola.", "af_heart", "kokoro", 0f, 0f, "alloy", "", base)
        assertArrayEquals(byteArrayOf(4, 5, 6), audio)
        val req = server.takeRequest()
        assertEquals("/v1/audio/speech", req.path)
        assertNull(req.getHeader("Authorization")) // no key needed for local endpoints
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"model\":\"kokoro\"")); assertTrue(body.contains("\"voice\":\"af_heart\""))
        assertTrue(body.contains("\"input\":\"Hola.\"")); assertTrue(body.contains("\"response_format\":\"mp3\""))

        server.enqueue(MockResponse().setBody(okio.Buffer().write(byteArrayOf(7))))
        provider.synthesize("Hi", null, "tts-1", 0f, 0f, "nova", "secret", base)
        val authed = server.takeRequest()
        assertEquals("Bearer secret", authed.getHeader("Authorization"))
        assertTrue(authed.body.readUtf8().contains("\"voice\":\"nova\""))

        server.enqueue(MockResponse().setBody("""{"voices":[{"id":"af_heart","name":"Heart"},"am_adam"]}"""))
        val voices = provider.listVoices("", base)
        assertEquals(listOf("af_heart" to "Heart", "am_adam" to "am_adam"), voices.map { it.id to it.name })
        assertEquals("/v1/audio/voices", server.takeRequest().path)

        val err = runCatching { provider.synthesize("x", null, "tts-1", 0f, 0f, "alloy", "", "  ") }.exceptionOrNull()
        assertTrue(err is IllegalStateException)
        server.shutdown()
    }
}
