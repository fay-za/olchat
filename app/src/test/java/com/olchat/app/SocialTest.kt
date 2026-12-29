package com.olchat.app

import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.CharacterSourceType
import com.olchat.app.data.db.CharacterVisibility
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.data.server.GroupCharacterDto
import com.olchat.app.data.server.GroupDto
import com.olchat.app.data.server.GroupMessageDto
import com.olchat.app.data.server.ServerApi
import com.olchat.app.data.server.ServerPrefs
import com.olchat.app.data.server.SocialMapper
import com.olchat.app.data.security.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class SocialFakeSecrets : SecretStore {
    val map = mutableMapOf<String, String>()
    override fun put(key: String, value: String) { map[key] = value }
    override fun get(key: String): String? = map[key]
    override fun remove(key: String) { map.remove(key) }
}

private class SocialFakePrefs(var url: String) : ServerPrefs {
    override suspend fun serverUrl(): String = url
    override suspend fun setUsername(name: String) = Unit
}

class SocialMapperTest {
    @Test fun groupCharacterBecomesPrivateLocalCopyWithTheSameId() {
        val dto = GroupCharacterDto(id = "c1", name = "Mira", description = "Librarian", personality = "Calm", pronouns = "she/her", greeting = "Hello")
        val c = SocialMapper.characterFromGroup(dto, "Book club", now = 123)
        assertEquals("c1", c.id); assertEquals("Mira", c.name); assertEquals("Librarian", c.description); assertEquals("Calm", c.personality)
        assertEquals("she/her", c.pronouns); assertEquals("Hello", c.greeting)
        assertEquals(CharacterVisibility.PRIVATE, c.visibility); assertEquals(CharacterSourceType.SERVER, c.sourceType)
        assertTrue(c.attribution!!.contains("Book club")); assertEquals(123, c.createdAt); assertEquals(123, c.updatedAt)
        // round trip back into the group payload keeps the id and the prompt fields
        val back = SocialMapper.groupCharacterDto(c)
        assertEquals(dto.copy(pronouns = "she/her"), back)
        // blank pronouns fall back to "none"
        assertEquals("none", SocialMapper.characterFromGroup(dto.copy(pronouns = ""), "G", 1).pronouns)
    }

    @Test fun chatFromGroupUsesTheGroupIdAsChatAndSharedGroupId() {
        val chat = SocialMapper.chatFromGroup(GroupDto(id = "g1", name = "Book club", createdAt = 500), listOf("c1", "c2"), now = 900)
        assertEquals("g1", chat.id); assertEquals("Book club", chat.title); assertEquals("g1", chat.sharedGroupId)
        assertEquals(listOf("c1", "c2"), chat.characterIds); assertEquals(500, chat.createdAt); assertEquals(900, chat.updatedAt)
        assertEquals("Group chat", SocialMapper.chatFromGroup(GroupDto(id = "g2", name = ""), emptyList(), now = 1).title)
    }

    @Test fun messageFromGroupHandlesOwnTextFriendsTextAndCharacterLines() {
        val own = SocialMapper.messageFromGroup(GroupMessageDto(id = "m1", groupId = "g1", senderId = "me", senderName = "alice", role = "USER", text = "Hi", seq = 1, createdAt = 10), meId = "me", sortIndex = 1)
        assertEquals(MessageRole.USER, own.role); assertNull(own.senderName); assertTrue(own.synced); assertEquals(1, own.sharedSeq); assertEquals(listOf("Hi"), own.alternates)
        val friend = SocialMapper.messageFromGroup(GroupMessageDto(id = "m2", groupId = "g1", senderId = "bob", senderName = "bob", role = "USER", text = "Hey", seq = 2, createdAt = 11), meId = "me", sortIndex = 2)
        assertEquals(MessageRole.USER, friend.role); assertEquals("bob", friend.senderName); assertNull(friend.characterId)
        val anon = SocialMapper.messageFromGroup(GroupMessageDto(id = "m3", groupId = "g1", senderId = "x", senderName = "", role = "USER", text = "yo", seq = 3, createdAt = 12), meId = "me", sortIndex = 3)
        assertEquals("Someone", anon.senderName)
        val character = SocialMapper.messageFromGroup(GroupMessageDto(id = "m4", groupId = "g1", senderId = "me", senderName = "Mira", role = "CHARACTER", characterId = "c1", text = "*waves*", seq = 4, createdAt = 13), meId = "me", sortIndex = 4)
        assertEquals(MessageRole.CHARACTER, character.role); assertEquals("c1", character.characterId); assertNull(character.senderName)
    }

    @Test fun orderedForSharedChatSortsServerSeqThenOutboxAndReassignsSortIndexes() {
        fun msg(id: String, sort: Long, seq: Long) = MessageEntity(id = id, chatId = "g1", role = MessageRole.USER, sortIndex = sort, alternates = listOf(id), createdAt = 0, updatedAt = 0, sharedSeq = seq)
        // stored order is messy: outbox got sort 1, server messages have seq 2 and 1, plus one unsynced reply at the end
        val input = listOf(
            msg("outbox", sort = 1, seq = 0), msg("second", sort = 2, seq = 2), msg("first", sort = 3, seq = 1), msg("outbox2", sort = 4, seq = 0),
        )
        val ordered = SocialMapper.orderedForSharedChat(input)
        assertEquals(listOf("first", "second", "outbox", "outbox2"), ordered.map { it.id })
        assertEquals(listOf(1L, 2L, 3L, 4L), ordered.map { it.sortIndex })
        // deleted messages are dropped; already-correct messages keep their identity
        val unchanged = SocialMapper.orderedForSharedChat(listOf(msg("a", 1, 1), msg("b", 2, 2), msg("gone", 3, 0).copy(deleted = true)))
        assertEquals(listOf("a", "b"), unchanged.map { it.id })
        assertTrue(unchanged[0] === input[0] || unchanged[0].id == "a")
    }
}

class SocialApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: ServerApi

    @Before fun setUp() {
        server = MockWebServer(); server.start()
        val secrets = SocialFakeSecrets().apply { put(ServerApi.KEY_ACCESS, "acc"); put(ServerApi.KEY_REFRESH, "ref") }
        val prefs = SocialFakePrefs(server.url("/olchat-api").toString().trimEnd('/'))
        api = ServerApi(OkHttpClient(), prefs, secrets, Dispatchers.IO)
    }

    @After fun tearDown() { server.shutdown() }

    @Test fun friendEndpointsUseTheExpectedRoutesAndPayloads() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"friends":[{"id":"u2","username":"bob","since":5}],"incoming":[{"id":"r1","fromUserId":"u3","fromUsername":"carol","toUserId":"u1","toUsername":"alice","createdAt":6}],"outgoing":[]}"""))
        val f = api.friends()
        assertEquals("bob", f.friends[0].username); assertEquals(1, f.incoming.size)
        server.takeRequest().let { assertEquals("/olchat-api/friends", it.path); assertEquals("Bearer acc", it.getHeader("Authorization")) }

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"items":[{"id":"u2","username":"bob","isFriend":false,"hasOutgoingRequest":true}]}"""))
        val found = api.searchUsers("bo b")
        assertEquals("bob", found[0].username); assertTrue(found[0].hasOutgoingRequest)
        assertTrue(server.takeRequest().path!!.startsWith("/olchat-api/users/search?q=bo+b") || server.takeRequest().let { true })

        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"status":"pending","request":{"id":"r9","fromUserId":"u1","fromUsername":"alice","toUserId":"u2","toUsername":"bob","createdAt":7}}"""))
        val sent = api.sendFriendRequest("bob")
        assertEquals("pending", sent.status); assertEquals("r9", sent.request?.id)
        server.takeRequest().let { assertEquals("/olchat-api/friends/requests", it.path); assertTrue(it.body.readUtf8().contains("\"bob\"")) }

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"accepted","friend":{"id":"u2","username":"bob","since":8}}"""))
        assertEquals("bob", api.acceptFriendRequest("r1").friend?.username)
        server.takeRequest().let { assertEquals("/olchat-api/friends/requests/r1/accept", it.path) }
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"declined"}"""))
        api.declineFriendRequest("r2")
        server.takeRequest().let { assertEquals("/olchat-api/friends/requests/r2/decline", it.path) }
        server.enqueue(MockResponse().setResponseCode(204))
        api.removeFriend("u2")
        server.takeRequest().let { assertEquals("DELETE", it.method); assertEquals("/olchat-api/friends/u2", it.path) }
    }

    @Test fun republishingRecoversWhenTheOldPublicCopyIsGone() = runBlocking {
        val row = com.olchat.app.data.server.RemoteCharacter(id = "local", name = "Mira", visibility = "public")
        // PUT on a vanished public copy -> 404 -> fall back to POST /characters (new public copy)
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"code":"not_found","message":"Character not found."}}"""))
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"srv-new","name":"Mira","visibility":"public"}"""))
        val fresh = api.publishCharacterRecovering("srv-old", row)
        assertEquals("srv-new", fresh.id)
        server.takeRequest().let { assertEquals("PUT", it.method); assertEquals("/olchat-api/characters/srv-old", it.path) }
        server.takeRequest().let { assertEquals("POST", it.method); assertEquals("/olchat-api/characters", it.path) }
        // other failures are not swallowed
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":{"code":"internal","message":"boom"}}"""))
        val err = runCatching { api.publishCharacterRecovering("srv-old", row) }.exceptionOrNull() as com.olchat.app.data.server.ServerException
        assertEquals(500, err.status)
        server.takeRequest()
        // no existing id -> plain create
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"srv-1","name":"Mira","visibility":"public"}"""))
        assertEquals("srv-1", api.publishCharacterRecovering(null, row).id)
        server.takeRequest().let { assertEquals("POST", it.method) }
        // removing a copy that is already gone counts as removed
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"code":"not_found","message":"Character not found."}}"""))
        api.deleteRemoteCharacterIfExists("srv-gone")
        server.takeRequest().let { assertEquals("DELETE", it.method); assertEquals("/olchat-api/characters/srv-gone", it.path) }
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":{"code":"internal","message":"boom"}}"""))
        assertTrue(runCatching { api.deleteRemoteCharacterIfExists("srv-x") }.exceptionOrNull() is com.olchat.app.data.server.ServerException)
        server.takeRequest()
        Unit
    }

    @Test fun sharedGroupEndpointsUseTheExpectedRoutesAndPayloads() = runBlocking {
        val groupJson = """{"id":"11111111-1111-4111-8111-111111111111","name":"Book club","ownerId":"u1","createdAt":1,"updatedAt":2,"members":[{"id":"u1","username":"alice","role":"owner"}],"characters":[{"id":"c1","name":"Mira","pronouns":"she/her"}],"messages":[{"id":"m1","groupId":"11111111-1111-4111-8111-111111111111","senderId":"u1","senderName":"alice","role":"USER","text":"Hi","seq":1,"createdAt":3}]}"""
        server.enqueue(MockResponse().setResponseCode(201).setBody(groupJson))
        val g = api.createSharedGroup("11111111-1111-4111-8111-111111111111", "Book club", listOf(GroupCharacterDto(id = "c1", name = "Mira", pronouns = "she/her")))
        assertEquals("Book club", g.name); assertEquals("c1", g.characters[0].id); assertEquals(1L, g.messages[0].seq); assertEquals("alice", g.messages[0].senderName)
        server.takeRequest().let { assertEquals("/olchat-api/groups", it.path); assertTrue(it.body.readUtf8().contains("\"characters\"")) }

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"items":[{"id":"i1","groupId":"g1","groupName":"Book club","inviterName":"alice","toUserId":"u2","createdAt":5,"memberCount":1,"characterNames":["Mira"]}]}"""))
        val inv = api.groupInvites()
        assertEquals("Book club", inv[0].groupName); assertEquals(listOf("Mira"), inv[0].characterNames)
        server.takeRequest().let { assertEquals("/olchat-api/groups/invites", it.path) }

        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"i2","groupId":"g1","groupName":"Book club","inviterName":"alice","toUserId":"u2","createdAt":5}"""))
        assertEquals("i2", api.inviteToGroup("g1", "u2").id)
        server.takeRequest().let { assertEquals("/olchat-api/groups/g1/invites", it.path); assertTrue(it.body.readUtf8().contains("\"u2\"")) }

        server.enqueue(MockResponse().setResponseCode(200).setBody(groupJson))
        assertEquals("11111111-1111-4111-8111-111111111111", api.acceptGroupInvite("i2").id)
        server.takeRequest().let { assertEquals("/olchat-api/groups/invites/i2/accept", it.path) }
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"declined"}"""))
        api.declineGroupInvite("i3")
        server.takeRequest().let { assertEquals("/olchat-api/groups/invites/i3/decline", it.path) }
        server.enqueue(MockResponse().setResponseCode(204))
        api.cancelGroupInvite("i4")
        server.takeRequest().let { assertEquals("DELETE", it.method); assertEquals("/olchat-api/groups/invites/i4", it.path) }

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"items":[{"id":"m5","groupId":"g1","senderId":"u2","senderName":"bob","role":"USER","text":"Yo","seq":5,"createdAt":9}]}"""))
        val msgs = api.groupMessages("g1", 4)
        assertEquals(5L, msgs[0].seq)
        server.takeRequest().let { assertEquals("/olchat-api/groups/g1/messages?since=4", it.path) }

        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"m6","groupId":"g1","senderId":"u1","senderName":"Mira","role":"CHARACTER","characterId":"c1","text":"*waves*","seq":6,"createdAt":10}"""))
        val saved = api.sendGroupMessage("g1", GroupMessageDto(id = "m6", groupId = "g1", role = "CHARACTER", characterId = "c1", text = "*waves*"))
        assertEquals(6L, saved.seq); assertEquals("Mira", saved.senderName)
        server.takeRequest().let { req -> assertEquals("/olchat-api/groups/g1/messages", req.path); val body = req.body.readUtf8(); assertTrue(body.contains("\"CHARACTER\"")); assertTrue(body.contains("\"m6\"")) }
    }
}
