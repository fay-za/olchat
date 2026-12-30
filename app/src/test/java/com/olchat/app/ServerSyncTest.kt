package com.olchat.app

import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.CharacterSourceType
import com.olchat.app.data.db.CharacterVisibility
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.ChatScenarioStateEntity
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.data.db.PersonaEntity
import com.olchat.app.data.db.PinnedMemoryEntity
import com.olchat.app.data.db.ScenarioEntity
import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.data.security.SecretStore
import com.olchat.app.data.server.AvatarData
import com.olchat.app.data.server.RemoteCharacter
import com.olchat.app.data.storage.AvatarCompressor
import org.junit.Assert.assertArrayEquals
import com.olchat.app.data.server.ServerApi
import com.olchat.app.data.server.ServerException
import com.olchat.app.data.server.ServerPrefs
import com.olchat.app.data.server.SyncLww
import com.olchat.app.data.server.SyncMapper
import com.olchat.app.data.server.SyncPullResponse
import com.olchat.app.data.server.SyncPushRequest
import com.olchat.app.domain.model.GenerationOverrides
import com.olchat.app.domain.model.Milestone
import com.olchat.app.domain.model.MilestoneProgress
import com.olchat.app.domain.model.MilestoneStatus
import com.olchat.app.domain.model.ScenarioOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeSecrets : SecretStore {
    val map = mutableMapOf<String, String>()
    override fun put(key: String, value: String) { map[key] = value }
    override fun get(key: String): String? = map[key]
    override fun remove(key: String) { map.remove(key) }
}

private class FakePrefs(var url: String) : ServerPrefs {
    var username: String? = null
    override suspend fun serverUrl(): String = url
    override suspend fun setUsername(name: String) { username = name }
}

class ServerApiTest {
    private lateinit var server: MockWebServer
    private lateinit var secrets: FakeSecrets
    private lateinit var prefs: FakePrefs
    private lateinit var api: ServerApi

    @Before fun setUp() {
        server = MockWebServer(); server.start()
        secrets = FakeSecrets()
        prefs = FakePrefs(server.url("/olchat-api").toString().trimEnd('/'))
        api = ServerApi(OkHttpClient(), prefs, secrets, Dispatchers.IO)
    }

    @After fun tearDown() { server.shutdown() }

    private val json = OLChatJson

    @Test fun registerStoresTokensUsernameAndSendsInviteCode() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"user":{"id":"u1","username":"alice","email":"a@b.c","isAdmin":false,"createdAt":1},"accessToken":"acc1","refreshToken":"ref1","expiresIn":900}"""))
        val user = api.register("alice", "Password123", "a@b.c", "sesame")
        assertEquals("alice", user.username)
        val req = server.takeRequest()
        assertEquals("POST", req.method); assertEquals("/olchat-api/auth/register", req.path)
        val sent = json.parseToJsonElement(req.body.readUtf8()).let { it as kotlinx.serialization.json.JsonObject }
        assertEquals("\"sesame\"", sent["inviteCode"].toString())
        assertEquals("\"a@b.c\"", sent["email"].toString())
        assertEquals("acc1", secrets.get(ServerApi.KEY_ACCESS)); assertEquals("ref1", secrets.get(ServerApi.KEY_REFRESH))
        assertEquals("alice", prefs.username); assertTrue(api.isSignedIn())
    }

    @Test fun errorEnvelopeBecomesServerExceptionWithMessageAndCode() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"code":"invalid_credentials","message":"Incorrect username or password."}}"""))
        val e = runCatching { api.login("alice", "wrong") }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertEquals(401, (e as ServerException).status); assertEquals("invalid_credentials", e.code)
        assertEquals("Incorrect username or password.", e.message)
        assertFalse(api.isSignedIn())
    }

    @Test fun expiredAccessTokenIsRefreshedOnceAndRequestRetried() = runBlocking {
        secrets.put(ServerApi.KEY_ACCESS, "old-access"); secrets.put(ServerApi.KEY_REFRESH, "ref1")
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"code":"unauthorized","message":"expired"}}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"user":{"id":"u1","username":"alice"},"accessToken":"new-access","refreshToken":"ref2","expiresIn":900}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"u1","username":"alice","email":null,"isAdmin":false,"createdAt":1}"""))
        val me = api.me()
        assertEquals("alice", me.username)
        server.takeRequest().let { assertEquals("Bearer old-access", it.getHeader("Authorization")); assertEquals("/olchat-api/me", it.path) }
        server.takeRequest().let { assertEquals("/olchat-api/auth/refresh", it.path); assertTrue(it.body.readUtf8().contains("ref1")) }
        server.takeRequest().let { assertEquals("Bearer new-access", it.getHeader("Authorization")) }
        assertEquals("new-access", secrets.get(ServerApi.KEY_ACCESS)); assertEquals("ref2", secrets.get(ServerApi.KEY_REFRESH))
    }

    @Test fun failedRefreshClearsSessionAndReportsExpired() = runBlocking {
        secrets.put(ServerApi.KEY_ACCESS, "old"); secrets.put(ServerApi.KEY_REFRESH, "stolen-or-expired")
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"code":"unauthorized","message":"expired"}}"""))
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"code":"invalid_refresh_token","message":"Session expired. Sign in again."}}"""))
        val e = runCatching { api.me() }.exceptionOrNull() as ServerException
        assertEquals(401, e.status); assertEquals("session_expired", e.code)
        assertFalse(api.isSignedIn()); assertNull(secrets.get(ServerApi.KEY_ACCESS)); assertEquals("", prefs.username)
    }

    @Test fun syncPushAndPullRoundTrip() = runBlocking {
        secrets.put(ServerApi.KEY_ACCESS, "acc"); secrets.put(ServerApi.KEY_REFRESH, "ref")
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"serverTime":5000,"applied":{"chats":["c1"],"messages":["m1"]},"conflicts":{},"rejected":{"messages":[{"id":"m2","reason":"chat not found"}]}}"""))
        val push = SyncPushRequest(
            chats = listOf(SyncMapper.toRemote(ChatEntity(id = "c1", characterIds = listOf("ch1"), createdAt = 10, updatedAt = 20))),
            messages = listOf(SyncMapper.toRemote(MessageEntity(id = "m1", chatId = "c1", role = MessageRole.CHARACTER, sortIndex = 1, alternates = listOf("Hi"), createdAt = 10, updatedAt = 21))),
        )
        val res = api.syncPush(push)
        assertEquals(5000, res.serverTime); assertEquals(listOf("c1"), res.applied["chats"])
        val pushReq = server.takeRequest(); assertEquals("/olchat-api/sync/push", pushReq.path); assertEquals("Bearer acc", pushReq.getHeader("Authorization"))
        val pushBody = pushReq.body.readUtf8()
        assertTrue(pushBody.contains("\"chatId\":\"c1\"")); assertTrue(pushBody.contains("\"role\":\"CHARACTER\""))

        val pullBody = SyncPullResponse(
            serverTime = 6000,
            characters = listOf(RemoteCharacter(id = "ch1", name = "Mira", visibility = "public", tags = listOf("fantasy"), createdAt = 1, updatedAt = 30)),
            chats = listOf(SyncMapper.toRemote(ChatEntity(id = "c1", characterIds = listOf("ch1"), createdAt = 10, updatedAt = 30))),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody(json.encodeToString(pullBody)))
        val pulled = api.syncPull(1234)
        assertEquals(6000, pulled.serverTime); assertEquals(1, pulled.characters.size); assertEquals("Mira", pulled.characters[0].name)
        assertEquals("/olchat-api/sync/pull?since=1234", server.takeRequest().path)
    }

    @Test fun logoutRevokesTokenServerSideAndClearsLocalSession() = runBlocking {
        secrets.put(ServerApi.KEY_ACCESS, "acc"); secrets.put(ServerApi.KEY_REFRESH, "ref"); prefs.username = "alice"
        server.enqueue(MockResponse().setResponseCode(204))
        api.logout()
        val req = server.takeRequest(); assertEquals("/olchat-api/auth/logout", req.path); assertTrue(req.body.readUtf8().contains("\"ref\""))
        assertFalse(api.isSignedIn()); assertNull(secrets.get(ServerApi.KEY_ACCESS)); assertEquals("", prefs.username)
    }

    @Test fun healthCheckAndUnreachableServer() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok","service":"olchat-api"}"""))
        assertTrue(api.testConnection(null))
        server.shutdown()
        val e = runCatching { api.testConnection(null) }.exceptionOrNull() as ServerException
        assertEquals(0, e.status); assertEquals("network", e.code)
    }

    @Test fun discoveryReadsWorkSignedOutAndSendQueryParameters() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"items":[{"id":"c1","name":"Mira","tagline":"t","visibility":"public","likesCount":3,"commentsCount":1,"liked":false,"creatorId":"u1","creatorName":"alice","createdAt":1,"updatedAt":2}],"page":2,"pageSize":20,"total":21,"hasMore":true}"""))
        val res = api.searchCharacters(q = "night library", category = "Sci-Fi", sort = "trending", page = 2, pageSize = 20)
        assertEquals(1, res.items.size); assertEquals("Mira", res.items[0].name); assertTrue(res.hasMore); assertEquals(21, res.total)
        val req = server.takeRequest(); assertNull(req.getHeader("Authorization"))
        assertTrue(req.path!!.startsWith("/olchat-api/characters?")); assertTrue(req.path!!.contains("q=night+library") || req.path!!.contains("q=night%20library"))
        assertTrue(req.path!!.contains("category=Sci-Fi")); assertTrue(req.path!!.contains("sort=trending")); assertTrue(req.path!!.contains("page=2"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"featured":[],"trending":[{"id":"c2","name":"Orin"}],"new":[],"recommended":[]}"""))
        assertEquals("Orin", api.feed().trending[0].name); assertEquals("/olchat-api/feed", server.takeRequest().path)

        // signed-in reads attach the token so `liked` is filled in
        secrets.put(ServerApi.KEY_ACCESS, "acc"); secrets.put(ServerApi.KEY_REFRESH, "ref")
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"c1","name":"Mira","visibility":"public","liked":true,"likesCount":4}"""))
        assertTrue(api.getCharacter("c1").liked)
        assertEquals("Bearer acc", server.takeRequest().getHeader("Authorization"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"items":[{"name":"fantasy","count":2}]}"""))
        assertEquals("fantasy", api.tags()[0].name)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"items":[{"id":"cm1","username":"bob","body":"nice","createdAt":5}],"total":1,"hasMore":false}"""))
        assertEquals("nice", api.comments("c1").items[0].body)
    }

    @Test fun communityActionsRequireSignInAndSendExpectedRequests() = runBlocking {
        val denied = runCatching { api.like("c1") }.exceptionOrNull() as ServerException
        assertEquals(401, denied.status); assertEquals("signed_out", denied.code)
        assertEquals(0, server.requestCount)
        secrets.put(ServerApi.KEY_ACCESS, "acc"); secrets.put(ServerApi.KEY_REFRESH, "ref")

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"liked":true,"likesCount":1}""")); api.like("c1")
        server.takeRequest().let { assertEquals("POST", it.method); assertEquals("/olchat-api/characters/c1/like", it.path) }
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"liked":false,"likesCount":0}""")); api.unlike("c1")
        assertEquals("DELETE", server.takeRequest().method)

        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"cm9","characterId":"c1","userId":"u1","username":"alice","body":"hello","createdAt":9}"""))
        val cm = api.postComment("c1", "hello")
        assertEquals("cm9", cm.id)
        server.takeRequest().let { assertEquals("/olchat-api/characters/c1/comments", it.path); assertTrue(it.body.readUtf8().contains("hello")) }
        server.enqueue(MockResponse().setResponseCode(204)); api.deleteComment("cm9")
        server.takeRequest().let { assertEquals("DELETE", it.method); assertEquals("/olchat-api/comments/cm9", it.path) }

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"following":true,"followers":2}""")); api.follow("u2")
        server.takeRequest().let { assertEquals("/olchat-api/users/u2/follow", it.path); assertEquals("POST", it.method) }
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"following":false,"followers":1}""")); api.unfollow("u2")
        server.takeRequest().let { assertEquals("DELETE", it.method) }

        val row = com.olchat.app.data.server.RemoteCharacter(id = "local", name = "Mira", visibility = "public")
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"srv1","name":"Mira","visibility":"public","creatorId":"u9"}"""))
        assertEquals("srv1", api.publishCharacter(null, row).id)
        server.takeRequest().let { assertEquals("POST", it.method); assertEquals("/olchat-api/characters", it.path) }
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"srv1","name":"Mira 2","visibility":"public"}"""))
        assertEquals("Mira 2", api.publishCharacter("srv1", row).name)
        server.takeRequest().let { assertEquals("PUT", it.method); assertEquals("/olchat-api/characters/srv1", it.path) }
        server.enqueue(MockResponse().setResponseCode(204)); api.deleteRemoteCharacter("srv1")
        server.takeRequest().let { assertEquals("DELETE", it.method); assertEquals("/olchat-api/characters/srv1", it.path) }
        server.enqueue(MockResponse().setResponseCode(204)); api.adminDeleteCharacter("srv2")
        server.takeRequest().let { assertEquals("DELETE", it.method); assertEquals("/olchat-api/admin/characters/srv2", it.path); assertEquals("Bearer acc", it.getHeader("Authorization")) }
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"u1","username":"mod","isAdmin":false,"isModerator":true,"role":"moderator"}"""))
        val mod = api.me(); assertTrue(mod.isModerator); assertFalse(mod.isAdmin); assertEquals("moderator", mod.role)
    }

    @Test fun invalidServerUrlIsRejected() {
        assertNotNull(runCatching { api.normalizeBase("not a url") }.exceptionOrNull())
        assertEquals("https://example.org/olchat-api", api.normalizeBase("https://example.org/olchat-api/"))
    }
}

class SyncMapperTest {
    @Test fun characterRoundTripKeepsLocalOnlyFieldsInCard() {
        val c = CharacterEntity(
            id = "c1", name = "Mira", tagline = "t", description = "d", personality = "p", scenarioText = "s", greeting = "g",
            exampleDialogue = "e", avatarPath = "/data/avatar.png", pronouns = "she/her", tags = listOf("fantasy"), category = "Fantasy",
            language = "en", visibility = CharacterVisibility.UNLISTED, voiceId = "voice-1", ttsProvider = "elevenlabs",
            defaultProviderConfigId = "prov-1", model = "m", generationOverrides = GenerationOverrides(temperature = 0.7f),
            formatRuleEnabled = false, creatorId = "u1", creatorName = "alice", sourceType = CharacterSourceType.IMPORTED,
            sourceUrl = "https://x", attribution = "by alice", remixOfId = "r1", isFavorite = true,
            serverId = "srv-9", createdAt = 100, updatedAt = 200,
        )
        val remote = SyncMapper.toRemote(c)
        assertEquals("unlisted", remote.visibility)
        assertEquals("alice", remote.creatorName)
        assertEquals("voice-1", remote.card?.local?.voiceId)
        val back = SyncMapper.fromRemote(remote, null)
        assertEquals(c, back)
        // a remote-only row still decodes safely; a deleted one with no local copy is skipped by LWW
        val bare = SyncMapper.fromRemote(RemoteCharacter(id = "c2", name = "Bob", visibility = "public", createdAt = 1, updatedAt = 2))
        assertEquals(CharacterVisibility.PUBLIC, bare.visibility); assertEquals(CharacterSourceType.LOCAL, bare.sourceType); assertFalse(bare.isFavorite)
        // local-only fields survive when the server copy carries no _olchat block
        val merged = SyncMapper.fromRemote(RemoteCharacter(id = "c1", name = "Mira 2", visibility = "private", createdAt = 100, updatedAt = 300), c)
        assertEquals("Mira 2", merged.name); assertEquals("voice-1", merged.voiceId); assertEquals("/data/avatar.png", merged.avatarPath); assertTrue(merged.isFavorite)
    }

    @Test fun ownedDataRoundTrips() {
        val p = PersonaEntity(id = "p1", name = "Me", description = "d", avatarPath = "/a.png", isDefault = true, createdAt = 1, updatedAt = 2)
        assertEquals(p, SyncMapper.fromRemote(SyncMapper.toRemote(p), p))
        val s = ScenarioEntity(id = "s1", title = "Quest", description = "d", characterId = "c1", milestones = listOf(Milestone("m1", "A", "happen", "note", 2, 5)), orderMode = ScenarioOrder.FLEXIBLE, createdAt = 1, updatedAt = 2, deleted = true)
        assertEquals(s, SyncMapper.fromRemote(SyncMapper.toRemote(s), null))
        val m = MessageEntity(id = "m1", chatId = "c1", role = MessageRole.CHARACTER, characterId = "ch1", sortIndex = 4, alternates = listOf("a", "b"), selectedAlternateIndex = 1, createdAt = 1, updatedAt = 2)
        assertEquals(m, SyncMapper.fromRemote(SyncMapper.toRemote(m), m)) // local-only fields (synced/sharedSeq/senderName) come from the local copy
        assertEquals(true, SyncMapper.fromRemote(SyncMapper.toRemote(m), null).synced) // pulled messages never enter the shared outbox
        val st = ChatScenarioStateEntity(id = "st1", chatId = "c1", scenarioId = "s1", progress = listOf(MilestoneProgress("m1", MilestoneStatus.COMPLETED, "m1", 1)), judgeCounter = 3, createdAt = 1, updatedAt = 2)
        assertEquals(st, SyncMapper.fromRemote(SyncMapper.toRemote(st), null))
        val pin = PinnedMemoryEntity(id = "pin1", chatId = "c1", text = "tea", sourceMessageId = "m1", createdAt = 1, updatedAt = 2)
        assertEquals(pin, SyncMapper.fromRemote(SyncMapper.toRemote(pin), null))
        val chat = ChatEntity(id = "c1", characterIds = listOf("ch1", "ch2"), personaId = "p1", title = "T", scenarioId = "s1", summaryText = "sum", summarizedUpToMessageId = "m1", createdAt = 1, updatedAt = 2)
        assertEquals(chat, SyncMapper.fromRemote(SyncMapper.toRemote(chat), null))
    }

    @Test fun lastWriteWinsRules() {
        assertTrue(SyncLww.shouldApply(10, false, null))    // new row from another device
        assertFalse(SyncLww.shouldApply(10, true, null))    // tombstone for something we never had
        assertTrue(SyncLww.shouldApply(11, true, 10))       // newer deletion wins
        assertFalse(SyncLww.shouldApply(10, false, 10))     // equal timestamps keep the local copy
        assertFalse(SyncLww.shouldApply(9, false, 10))      // older copy is ignored
    }
}

class AvatarUploadTest {
    @Test fun dataUrlRoundTripAndValidation() {
        val jpeg = ByteArray(1024) { (it % 251).toByte() }
        val url = AvatarData.toDataUrl(jpeg)
        assertTrue(url.startsWith("data:image/jpeg;base64,"))
        assertArrayEquals(jpeg, AvatarData.bytesFrom(url))
        // base64 adds ~33% on top of the ~16 KB JPEG budget
        assertEquals("data:image/jpeg;base64,".length + 1368, url.length) // 1024 bytes -> 1368 base64 chars
        val none: String? = null; assertNull(AvatarData.bytesFrom(none)); assertNull(AvatarData.bytesFrom("")); assertNull(AvatarData.bytesFrom("https://example.org/a.png"))
        assertNull(AvatarData.bytesFrom("data:text/plain;base64,SGk=")); assertNull(AvatarData.bytesFrom("data:image/png;base64,@@@"))
        assertArrayEquals(byteArrayOf(1, 2, 3), AvatarData.bytesFrom("data:image/png;base64,AQID"))
    }

    @Test fun compressorStepsQualityDownThenDimensionAndStopsOnFirstFit() {
        assertEquals(16 * 1024, AvatarData.TARGET_BYTES)
        // fits -> stop
        assertNull(AvatarCompressor.nextCandidate(0, 0, 12_000, 16 * 1024))
        // too big -> lower quality first
        assertEquals(0 to 1, AvatarCompressor.nextCandidate(0, 0, 20_000, 16 * 1024))
        // lowest quality at a dimension -> next (smaller) dimension, best quality
        assertEquals(1 to 0, AvatarCompressor.nextCandidate(0, AvatarCompressor.QUALITIES.lastIndex, 20_000, 16 * 1024))
        // walk every candidate when nothing fits: visits all dimension x quality combinations once
        var dim = 0; var q = 0; var visited = 1
        while (true) {
            val next = AvatarCompressor.nextCandidate(dim, q, 999_999, 16 * 1024) ?: break
            dim = next.first; q = next.second; visited++
        }
        assertEquals(AvatarCompressor.DIMENSIONS.size * AvatarCompressor.QUALITIES.size, visited)
        assertEquals(AvatarCompressor.DIMENSIONS.lastIndex, dim); assertEquals(AvatarCompressor.QUALITIES.lastIndex, q)
        assertTrue(AvatarCompressor.isLast(dim, q)); assertFalse(AvatarCompressor.isLast(0, 0))
        // a 16 KB JPEG becomes ~22 KB in base64, well under the server's 1.5 MB avatar limit
        assertTrue(AvatarData.toDataUrl(ByteArray(16 * 1024)).length < 30_000)
    }

    @Test fun remoteCharacterJsonCarriesThePublishedAvatar() {
        val json = """{"id":"c1","name":"Mira","visibility":"public","card":{"tags":["a"],"avatarData":"data:image/jpeg;base64,AAAA"}}"""
        val r = OLChatJson.decodeFromString<RemoteCharacter>(json)
        assertEquals("data:image/jpeg;base64,AAAA", r.card?.avatarData)
        assertArrayEquals(byteArrayOf(0, 0, 0), AvatarData.bytesFrom(r.card?.avatarData))
    }
}
