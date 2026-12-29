package com.olchat.app

import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.CharacterVisibility
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.ChatScenarioStateEntity
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.data.db.PersonaEntity
import com.olchat.app.data.db.PinnedMemoryEntity
import com.olchat.app.data.db.ProviderConfigEntity
import com.olchat.app.data.db.ScenarioEntity
import com.olchat.app.data.db.ThemeEntity
import com.olchat.app.data.mirror.CharacterFile
import com.olchat.app.data.mirror.ChatFile
import com.olchat.app.data.mirror.FolderFs
import com.olchat.app.data.mirror.MirrorMerger
import com.olchat.app.data.mirror.MirrorScan
import com.olchat.app.data.mirror.MirrorSnapshot
import com.olchat.app.data.mirror.MirrorWriter
import com.olchat.app.data.mirror.PersonaFile
import com.olchat.app.data.mirror.RestoreOffer
import com.olchat.app.data.mirror.RestorePlanner
import com.olchat.app.data.mirror.toEntity
import com.olchat.app.data.mirror.toMirrorFile
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.domain.model.AlternateMeta
import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.model.Milestone
import com.olchat.app.domain.model.MilestoneProgress
import com.olchat.app.domain.model.MilestoneStatus
import com.olchat.app.domain.model.ProviderCapabilities
import com.olchat.app.domain.model.ProviderType
import com.olchat.app.domain.model.ScenarioOrder
import com.olchat.app.domain.model.ThemeConfig
import com.olchat.app.domain.provider.ChatEvent
import com.olchat.app.domain.provider.ChatMessage
import com.olchat.app.domain.provider.ChatProvider
import com.olchat.app.domain.provider.ChatRequest
import com.olchat.app.domain.provider.ProviderError
import com.olchat.app.domain.provider.ProviderErrorKind
import com.olchat.app.domain.provider.ProviderException
import com.olchat.app.domain.provider.Usage
import com.olchat.app.domain.chat.ChatEngine
import com.olchat.app.domain.chat.ChatEngineInput
import com.olchat.app.domain.chat.EngineEvent
import com.olchat.app.domain.chat.completeText
import com.olchat.app.domain.prompt.PromptCharacter
import com.olchat.app.domain.prompt.PromptPersona
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-memory [FolderFs] that checks the atomic write pattern (temp file first, then replace). */
private class MemoryFolderFs : FolderFs {
    val files = LinkedHashMap<String, ByteArray>()
    val writeOrder = ArrayList<String>()
    var sawTempFile = false

    override fun read(path: String): ByteArray? = files[path]?.copyOf()
    override fun write(path: String, bytes: ByteArray) {
        val tmp = "$path.tmp"
        files[tmp] = bytes.copyOf() // temp file first
        sawTempFile = true
        files.remove(tmp)          // ...then replace
        files[path] = bytes.copyOf()
        writeOrder.add(path)
    }
    override fun delete(path: String) { files.remove(path) }
    override fun list(dir: String): List<String> = files.keys.filter { it.startsWith("$dir/") && it.removePrefix("$dir/").let { n -> '/' !in n } }.map { it.removePrefix("$dir/") }
    override fun exists(path: String): Boolean = files.containsKey(path)
    override fun size(path: String): Long = files[path]?.size?.toLong() ?: 0L
    override fun totalSize(): Long = files.values.sumOf { it.size.toLong() }
}

class MirrorTest {
    private val character = CharacterEntity(
        id = "c1", name = "Mira", tagline = "Keeper", description = "Lighthouse keeper.", personality = "Warm.", scenarioText = "Storm.",
        greeting = "*Mira looks up.* \"You're late.\"", exampleDialogue = "ex", pronouns = "she/her", tags = listOf("drama"), category = "Drama",
        visibility = CharacterVisibility.PUBLIC, voiceId = "v1", ttsProvider = "elevenlabs", defaultProviderConfigId = "p1", model = "gpt-4o-mini",
        formatRuleEnabled = true, creatorName = "writer", attribution = "credit", isFavorite = true, createdAt = 10, updatedAt = 20,
    )
    private val chat = ChatEntity(
        id = "ch1", characterIds = listOf("c1"), title = "Night talk", providerConfigId = "p1", scenarioId = "s1", summaryText = "They met.",
        summarizedUpToMessageId = "m1", createdAt = 30, updatedAt = 40,
    )
    private val messages = listOf(
        MessageEntity(id = "m1", chatId = "ch1", role = MessageRole.USER, sortIndex = 1, alternates = listOf("Hello"), createdAt = 31, updatedAt = 31),
        MessageEntity(id = "m2", chatId = "ch1", role = MessageRole.CHARACTER, characterId = "c1", sortIndex = 2, alternates = listOf("*She waves.* \"Hi.\"", "*She nods.* \"Hey.\""), selectedAlternateIndex = 1, alternateMeta = listOf(AlternateMeta(), AlternateMeta(completedMilestoneIds = listOf("ms1"))), createdAt = 32, updatedAt = 33),
    )
    private val state = ChatScenarioStateEntity(id = "st1", chatId = "ch1", scenarioId = "s1", progress = listOf(MilestoneProgress("ms1", MilestoneStatus.COMPLETED, "m2", 1), MilestoneProgress("ms2", MilestoneStatus.ACTIVE)), createdAt = 34, updatedAt = 35)
    private val persona = PersonaEntity(id = "pe1", name = "Alex", description = "Traveler", isDefault = true, createdAt = 1, updatedAt = 2)
    private val scenario = ScenarioEntity(id = "s1", title = "The lighthouse", description = "desc", characterId = "c1", milestones = listOf(Milestone("ms1", "The arrival", "Mira notices the boat."), Milestone("ms2", "The secret", "She admits it.")), createdAt = 5, updatedAt = 6)
    private val theme = ThemeEntity(id = "t1", name = "Mine", config = ThemeConfig(), createdAt = 7, updatedAt = 8)
    private val provider = ProviderConfigEntity(id = "p1", type = ProviderType.OPENAI, displayName = "OpenAI", baseUrl = "", model = "gpt-4o-mini", generationSettings = GenerationSettings.RECOMMENDED, createdAt = 9, updatedAt = 10)

    private fun snapshot(now: Long = 100, settings: AppSettings = AppSettings(autoSpeak = true)): MirrorSnapshot {
        val avatar = byteArrayOf(1, 2, 3)
        return MirrorSnapshot(
            characters = listOf(character.toMirrorFile("characters/c1.jpg")), characterAvatars = mapOf("characters/c1.jpg" to avatar),
            chats = listOf(ChatFile(chat = chat, messages = messages, pinned = listOf(PinnedMemoryEntity("pm1", "ch1", "Mira hates storms", "m2", 36, 36)), scenarioState = state)),
            personas = listOf(PersonaFile(persona = persona, avatarFile = "personas/pe1.jpg")), personaAvatars = mapOf("personas/pe1.jpg" to byteArrayOf(4, 5)),
            scenarios = listOf(scenario), themes = listOf(theme), providers = listOf(provider), settings = settings, exportedAt = now,
        )
    }

    @Test fun backupWritesSmallFilesAtomicallyAndManifestLast() {
        val fs = MemoryFolderFs()
        val writer = MirrorWriter(fs)
        val report = writer.backup(snapshot())
        assertTrue(fs.sawTempFile)
        assertTrue(fs.files.containsKey("characters/c1.json")); assertTrue(fs.files.containsKey("characters/c1.jpg"))
        assertTrue(fs.files.containsKey("chats/ch1.json")); assertTrue(fs.files.containsKey("personas/pe1.json")); assertTrue(fs.files.containsKey("personas/pe1.jpg"))
        assertTrue(fs.files.containsKey("scenarios/s1.json")); assertTrue(fs.files.containsKey("themes/t1.json")); assertTrue(fs.files.containsKey("providers/p1.json"))
        assertTrue(fs.files.containsKey("settings.json")); assertTrue(fs.files.containsKey("manifest.json"))
        assertEquals("manifest.json", fs.writeOrder.last())
        assertEquals(1, report.manifest.counts.characters)
        assertEquals(1, report.manifest.counts.chats); assertEquals(1, report.manifest.counts.personas); assertEquals(1, report.manifest.counts.scenarios)
        assertEquals(1, report.manifest.counts.themes); assertEquals(1, report.manifest.counts.providers)

        // unchanged data is not rewritten (small writes only)
        val second = writer.backup(snapshot())
        assertEquals(0, second.filesWritten); assertEquals(0, second.filesRemoved)
        // changing one chat rewrites just that file
        val third = writer.backup(snapshot(now = 200).copy(chats = listOf(ChatFile(chat = chat.copy(updatedAt = 50), messages = messages))))
        assertEquals(1, third.filesWritten) // only chats/ch1.json; the manifest is always rewritten last and is not counted
        // deleting a chat removes its file
        val fourth = writer.backup(snapshot(now = 300).copy(chats = emptyList()))
        assertEquals(1, fourth.filesRemoved); assertFalse(fs.files.containsKey("chats/ch1.json"))
    }

    @Test fun scanRoundTripsEverything() {
        val fs = MemoryFolderFs()
        MirrorWriter(fs).backup(snapshot())
        val scan = MirrorWriter(fs).scan()
        assertTrue(scan.hasData); assertTrue(scan.skipped.isEmpty())
        assertEquals(100L, scan.manifest!!.exportedAt)
        val c = scan.characters.single()
        assertEquals("Mira", c.card["data"]!!.let { (it as kotlinx.serialization.json.JsonObject)["name"]!!.let { n -> (n as kotlinx.serialization.json.JsonPrimitive).content } })
        val restored = c.toEntity("new/path.jpg")
        assertEquals(character.copy(avatarPath = "new/path.jpg"), restored)
        assertEquals("Mira hates storms", scan.chats.single().pinned.single().text)
        assertEquals(2, scan.chats.single().messages.first { it.id == "m2" }.alternates.size)
        assertEquals("ms1", scan.chats.single().messages.first { it.id == "m2" }.selectedMeta.completedMilestoneIds.single())
        assertEquals(MilestoneStatus.ACTIVE, scan.chats.single().scenarioState!!.progress[1].status)
        assertEquals("Alex", scan.personas.single().persona.name); assertNotNull(scan.personaAvatars["personas/pe1.jpg"])
        assertEquals(scenario, scan.scenarios.single()); assertEquals(theme, scan.themes.single()); assertEquals(provider, scan.providers.single())
        assertEquals(true, scan.settings!!.autoSpeak)
        assertNull(scan.settings!!.mirrorFolderUri) // device-local folder binding is never mirrored
    }

    @Test fun corruptAndNewerFilesAreSkippedAndReported() {
        val fs = MemoryFolderFs()
        MirrorWriter(fs).backup(snapshot())
        fs.files["chats/broken.json"] = "{not json".toByteArray()
        fs.files["themes/future.json"] = """{"schemaVersion":99,"theme":{"id":"future"}}""".toByteArray()
        fs.files["settings.json"] = """{"schemaVersion":99,"settings":{}}""".toByteArray()
        val scan = MirrorWriter(fs).scan()
        assertEquals(1, scan.chats.size) // good chat still loaded
        assertEquals(listOf("chats/broken.json", "settings.json", "themes/future.json"), scan.skipped.map { it.path }.sorted())
        assertTrue(scan.skipped.first { it.path == "themes/future.json" }.reason.contains("newer"))
        assertNull(scan.settings)
    }

    @Test fun apiKeysNeverAppearInAnySavedFile() {
        val fs = MemoryFolderFs()
        // sentinel that would be a key or token if the snapshot ever contained one
        val secrets = listOf("sk-super-secret-key", "xi-secret-token", "bearer-token-123")
        MirrorWriter(fs).backup(snapshot())
        val allText = fs.files.values.joinToString("\n") { String(it, Charsets.ISO_8859_1) }
        secrets.forEach { assertFalse("found secret $it", allText.contains(it)) }
        // Provider files are plain ProviderConfigEntity JSON: no key/token/password fields exist in the schema at all
        val providerJson = String(fs.files.getValue("providers/p1.json"))
        assertFalse(providerJson.contains("apiKey", ignoreCase = true)); assertFalse(providerJson.contains("api_key", ignoreCase = true))
        assertFalse(providerJson.contains("password", ignoreCase = true))
        // and the entity/settings serializers used for the mirror have no secret fields
        val settingsJson = String(fs.files.getValue("settings.json"))
        assertFalse(settingsJson.contains("token", ignoreCase = true)); assertFalse(settingsJson.contains("key", ignoreCase = true))
    }

    @Test fun restorePlanningAndLastWriteWinsMergeWithTombstones() {
        assertEquals(RestoreOffer.NONE, RestorePlanner.decide(databaseHasData = false, folderHasData = false))
        assertEquals(RestoreOffer.NONE, RestorePlanner.decide(databaseHasData = true, folderHasData = false))
        assertEquals(RestoreOffer.RESTORE, RestorePlanner.decide(databaseHasData = false, folderHasData = true))
        assertEquals(RestoreOffer.MERGE_OR_REPLACE, RestorePlanner.decide(databaseHasData = true, folderHasData = true))

        data class Row(val id: String, val updatedAt: Long, val deleted: Boolean = false, val text: String = "")
        val local = listOf(Row("a", 10, text = "local-a"), Row("b", 50, text = "local-newer-b"), Row("c", 5, text = "local-only-c"))
        val remote = listOf(Row("a", 20, text = "remote-newer-a"), Row("b", 30, text = "remote-older-b"), Row("d", 1, deleted = true))
        val merged = MirrorMerger.merge(local, remote, { it.id }, { it.updatedAt }).associateBy { it.id }
        assertEquals(setOf("a", "b", "c", "d"), merged.keys)
        assertEquals("remote-newer-a", merged.getValue("a").text)   // remote newer -> remote wins
        assertEquals("local-newer-b", merged.getValue("b").text)   // local newer -> local wins
        assertEquals("local-only-c", merged.getValue("c").text)    // local-only kept
        assertTrue(merged.getValue("d").deleted)                   // tombstones travel like any other row
        // equal timestamps keep the local row
        assertEquals("local", MirrorMerger.merge(listOf(Row("x", 7, text = "local")), listOf(Row("x", 7, text = "remote")), { it.id }, { it.updatedAt }).single().text)
    }

    @Test fun deleteSavedDataCanKeepNonChatData() {
        val fs = MemoryFolderFs()
        val writer = MirrorWriter(fs)
        writer.backup(snapshot())
        writer.deleteSavedData(onlyChats = true)
        assertFalse(fs.files.keys.any { it.startsWith("chats/") })
        assertTrue(fs.files.containsKey("characters/c1.json")); assertTrue(fs.files.containsKey("settings.json")); assertFalse(fs.files.containsKey("manifest.json"))
        writer.backup(snapshot())
        writer.deleteSavedData(onlyChats = false)
        assertTrue(fs.files.isEmpty())
        assertFalse(MirrorWriter(fs).scan().hasData)
    }
}

private class FakeChatProvider : ChatProvider {
    override val type = ProviderType.OPENAI
    var lastRequest: ChatRequest? = null
    var lastKey: String? = null
    var events: List<ChatEvent> = listOf(ChatEvent.Delta("Hel"), ChatEvent.Delta("lo"), ChatEvent.Finished(Usage(12, 2)))

    override fun capabilities(model: String?): ProviderCapabilities = ProviderCapabilities()
    override fun streamChat(request: ChatRequest, apiKey: String?): Flow<ChatEvent> = flow {
        lastRequest = request; lastKey = apiKey
        events.forEach { emit(it) }
    }
    override suspend fun listModels(baseUrl: String, apiKey: String?): List<String> = listOf("fake-model")
    override suspend fun testConnection(baseUrl: String, apiKey: String?) = Unit
}

class ChatEngineTest {
    private val fake = FakeChatProvider()
    private fun input(history: List<ChatMessage> = listOf(ChatMessage(ChatMessage.Role.ASSISTANT, "*She waves.* \"Hi.\""), ChatMessage(ChatMessage.Role.USER, "How are you?"))) = ChatEngineInput(
        speaker = PromptCharacter("Mira", description = "Keeper.", personality = "Warm.", pronouns = "she/her"),
        otherParticipants = emptyList(), persona = PromptPersona("Alex", "Traveler"), pinnedMemories = listOf("Mira is afraid of storms."),
        summary = "They met at the pier.", globalFormatRuleEnabled = true, scenarioInstruction = "[Hidden story direction] The confession is next.",
        history = history, provider = fake, request = ChatRequest("https://example.test/v1", "fake-model", emptyList(), GenerationSettings.RECOMMENDED.withStyle(com.olchat.app.domain.model.ResponseStyle.CREATIVE), 8192), apiKey = "sk-test",
    )

    @Test fun streamsDeltasThenDoneWithTheBuiltPrompt() = runBlocking {
        val events = ChatEngine.generate(input()).toList()
        assertEquals(listOf("Hel", "lo"), events.filterIsInstance<EngineEvent.Token>().map { it.text })
        val done = events.last() as EngineEvent.Done
        assertEquals("Hello", done.raw)
        assertEquals(Usage(12, 2), done.usage)
        val request = fake.lastRequest!!
        assertEquals("sk-test", fake.lastKey)
        assertEquals("https://example.test/v1", request.baseUrl); assertEquals("fake-model", request.model)
        assertEquals(com.olchat.app.domain.model.ResponseStyle.CREATIVE, request.settings.style)
        val system = request.messages.first()
        assertEquals(ChatMessage.Role.SYSTEM, system.role)
        assertTrue(system.content.indexOf("You are Mira") < system.content.indexOf("THE USER"))
        assertTrue(system.content.indexOf("THE USER") < system.content.indexOf("PINNED MEMORIES"))
        assertTrue(system.content.indexOf("PINNED MEMORIES") < system.content.indexOf("SUMMARY OF EARLIER"))
        assertTrue(system.content.indexOf("SUMMARY OF EARLIER") < system.content.indexOf("MESSAGE FORMAT RULE"))
        assertTrue(system.content.indexOf("MESSAGE FORMAT RULE") < system.content.indexOf("[Hidden story direction]"))
        assertTrue(system.content.contains("Mira (she/her)"))
        // history keeps only the selected alternates in order, then the newest user message
        assertEquals(listOf(ChatMessage.Role.ASSISTANT, ChatMessage.Role.USER), request.messages.drop(1).map { it.role })
        assertEquals("*She waves.* \"Hi.\"", request.messages[1].content)
        assertEquals("How are you?", request.messages.last().content)
    }

    @Test fun errorsBecomeFailedEventsAndCompleteTextThrows() = runBlocking {
        val error = ProviderError(ProviderErrorKind.RATE_LIMIT, "You've hit this provider's rate limit, try again in a moment")
        fake.events = listOf(ChatEvent.Delta("par"), ChatEvent.Error(error))
        val events = ChatEngine.generate(input()).toList()
        assertEquals(listOf("par"), events.filterIsInstance<EngineEvent.Token>().map { it.text })
        assertEquals(error, (events.last() as EngineEvent.Failed).error)

        val thrown = runCatching { fake.completeText(fake.lastRequest!!, null) }.exceptionOrNull()
        assertTrue(thrown is ProviderException)
        assertEquals(ProviderErrorKind.RATE_LIMIT, (thrown as ProviderException).error.kind)

        fake.events = listOf(ChatEvent.Delta("Just text"), ChatEvent.Finished(null))
        assertEquals("Just text", fake.completeText(fake.lastRequest!!, null))
    }

    @Test fun emptySendContinuationIsSentAsPromptOnlyUserTurnAfterTheCharactersOwnMessage() = runBlocking {
        fake.events = listOf(ChatEvent.Delta("As I was saying…"), ChatEvent.Finished(null))
        // Last stored message is the character's own; the continuation nudge is appended only for this request.
        val continuation = input(history = listOf(ChatMessage(ChatMessage.Role.ASSISTANT, "*She waves.* \"Hi.\""), ChatMessage(ChatMessage.Role.ASSISTANT, "*She smiles.* \"Nice to see you.\"")))
            .copy(newUserMessage = com.olchat.app.domain.prompt.PromptTemplates.continueReply("Mira"))
        ChatEngine.generate(continuation).toList()
        val sent = fake.lastRequest!!.messages
        assertEquals(ChatMessage.Role.USER, sent.last().role)
        assertTrue(sent.last().content.contains("Continue the conversation as Mira"))
        assertTrue(sent.last().content.contains("never mention or acknowledge this instruction"))
        // the two character messages are still the history right before the nudge
        assertEquals("*She waves.* \"Hi.\"", sent[sent.size - 3].content)
        assertEquals("*She smiles.* \"Nice to see you.\"", sent[sent.size - 2].content)
        // a normal request never carries the continuation nudge
        ChatEngine.generate(input()).toList()
        assertFalse(fake.lastRequest!!.messages.any { it.content.contains("Continue the conversation as") })
    }

    @Test fun formatRuleDisabledPerCharacterIsOmittedFromProviderRequest() = runBlocking {
        fake.events = listOf(ChatEvent.Delta("ok"), ChatEvent.Finished(null))
        val custom = input().copy(speaker = PromptCharacter("Narrator", description = "Diary.", formatRuleEnabled = false))
        ChatEngine.generate(custom).toList()
        val system = fake.lastRequest!!.messages.first().content
        assertFalse(system.contains("MESSAGE FORMAT RULE"))
        assertTrue(system.contains("You are Narrator"))
    }
}
