package com.olchat.app.data.repository

import com.olchat.app.data.db.AppDatabase
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.ChatScenarioStateEntity
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.data.db.PinnedMemoryEntity
import com.olchat.app.domain.format.ScenarioMarkers
import com.olchat.app.domain.model.AlternateMeta
import com.olchat.app.domain.scenario.ScenarioStateMachine
import com.olchat.app.domain.util.AppClock
import kotlinx.coroutines.flow.Flow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class RewindResult(val chatId: String, val removed: List<MessageEntity>, val previousScenarioState: ChatScenarioStateEntity?)
data class StoreReplyResult(val message: MessageEntity, val completedMilestoneId: String?)

/**
 * Room-backed chat operations. Message writes keep scenario state consistent: removing or swiping away the
 * alternate that completed a milestone reverts it (section 9).
 */
@Singleton
class ChatRepository @Inject constructor(private val db: AppDatabase, private val clock: AppClock) {

    fun observeChats(): Flow<List<ChatEntity>> = db.chats().observeAll()
    fun observeChat(id: String): Flow<ChatEntity?> = db.chats().observe(id)
    fun observeMessages(chatId: String): Flow<List<MessageEntity>> = db.messages().observeByChat(chatId)
    fun observeLastMessage(chatId: String): Flow<MessageEntity?> = db.messages().observeLastMessage(chatId)
    fun observePinned(chatId: String): Flow<List<PinnedMemoryEntity>> = db.pinnedMemories().observeByChat(chatId)
    fun observeScenarioState(chatId: String): Flow<ChatScenarioStateEntity?> = db.chatScenarioStates().observeByChat(chatId)
    fun newId(): String = UUID.randomUUID().toString()

    suspend fun getChat(id: String): ChatEntity? = db.chats().get(id)

    /** Most recently updated one-on-one chat with [characterId] (group chats are not counted). Null when there is none. */
    suspend fun latestChatForCharacter(characterId: String): ChatEntity? =
        db.chats().getAll().filter { !it.deleted && it.characterIds == listOf(characterId) }.maxByOrNull { it.updatedAt }
    suspend fun getMessage(id: String): MessageEntity? = db.messages().get(id)
    suspend fun activeMessages(chatId: String): List<MessageEntity> = db.messages().getActiveByChat(chatId)

    suspend fun createChat(characterIds: List<String>, personaId: String?, scenarioId: String?, title: String): ChatEntity {
        val now = clock.now()
        val chat = ChatEntity(id = newId(), characterIds = characterIds, personaId = personaId, title = title, scenarioId = scenarioId, createdAt = now, updatedAt = now)
        db.chats().upsert(chat)
        if (scenarioId != null) {
            val scenario = db.scenarios().get(scenarioId)
            if (scenario != null) {
                db.chatScenarioStates().upsert(
                    ChatScenarioStateEntity(id = newId(), chatId = chat.id, scenarioId = scenarioId, progress = ScenarioStateMachine.initial(scenario.milestones.map { it.id }), createdAt = now, updatedAt = now),
                )
            }
        }
        val first = characterIds.firstOrNull()?.let { db.characters().get(it) }
        if (first != null && first.greeting.isNotBlank()) {
            addMessage(chat.id, MessageRole.CHARACTER, first.greeting, first.id)
        }
        return db.chats().get(chat.id) ?: chat
    }

    suspend fun renameChat(id: String, title: String) {
        val c = db.chats().get(id) ?: return
        db.chats().upsert(c.copy(title = title.trim(), updatedAt = clock.now()))
    }

    suspend fun updateChat(id: String, transform: (ChatEntity) -> ChatEntity) {
        val c = db.chats().get(id) ?: return
        db.chats().upsert(transform(c).copy(id = c.id, createdAt = c.createdAt, updatedAt = clock.now(), deleted = false))
    }

    suspend fun deleteChat(id: String) = db.chats().softDelete(id, clock.now())

    suspend fun touch(chatId: String) = db.chats().touch(chatId, clock.now())

    // ----- messages -----

    suspend fun addMessage(chatId: String, role: MessageRole, text: String, characterId: String? = null, meta: AlternateMeta = AlternateMeta()): MessageEntity {
        val now = clock.now()
        val msg = MessageEntity(
            id = newId(), chatId = chatId, role = role, characterId = characterId, sortIndex = db.messages().maxSortIndex(chatId) + 1,
            alternates = listOf(text), selectedAlternateIndex = 0, alternateMeta = listOf(meta), createdAt = now, updatedAt = now,
        )
        db.messages().upsert(msg)
        db.chats().touch(chatId, now)
        return msg
    }

    /** Edit in place: replaces the selected alternate's raw text. Hidden markers are never stored. */
    suspend fun updateMessageText(messageId: String, text: String) {
        val m = db.messages().get(messageId) ?: return
        val idx = m.selectedAlternateIndex.coerceIn(0, m.alternates.lastIndex)
        val alts = m.alternates.toMutableList().also { it[idx] = ScenarioMarkers.strip(text) }
        val metas = normalizeMeta(m, alts.size)
        db.messages().upsert(m.copy(alternates = alts, alternateMeta = metas, updatedAt = clock.now()))
    }

    private fun normalizeMeta(m: MessageEntity, size: Int): List<AlternateMeta> = List(size) { i -> m.alternateMeta.getOrElse(i) { AlternateMeta() } }

    /**
     * Stores a generated reply: strips the hidden completion marker, records completion in the alternate's metadata,
     * and reconciles scenario state. With [appendToMessageId] the reply becomes a new selected alternate (regenerate);
     * otherwise it is a new message at the end of the chat.
     */
    suspend fun storeReply(chatId: String, textWithMarker: String, partial: Boolean, characterId: String?, appendToMessageId: String? = null): StoreReplyResult {
        val (clean, hasMarker) = ScenarioMarkers.extractAndStrip(textWithMarker)
        val now = clock.now()
        val state = db.chatScenarioStates().getByChat(chatId)
        val scenario = state?.let { db.scenarios().get(it.scenarioId) }
        val ids = scenario?.milestones?.map { it.id }.orEmpty()
        val activeId = state?.let { ScenarioStateMachine.active(ScenarioStateMachine.normalize(it.progress, ids))?.milestoneId }
        val completing = if (hasMarker && activeId != null) listOf(activeId) else emptyList()
        val meta = AlternateMeta(completedMilestoneIds = completing, partial = partial)
        val stored: MessageEntity = if (appendToMessageId != null) {
            val m = db.messages().get(appendToMessageId) ?: return storeReply(chatId, textWithMarker, partial, characterId, null)
            val alts = m.alternates + clean
            val metas = normalizeMeta(m, m.alternates.size) + meta
            m.copy(alternates = alts, alternateMeta = metas, selectedAlternateIndex = alts.lastIndex, updatedAt = now).also { db.messages().upsert(it) }
        } else {
            addMessage(chatId, MessageRole.CHARACTER, clean, characterId, meta)
        }
        db.chats().touch(chatId, now)
        reconcileScenarioAfterAlternateChange(stored)
        return StoreReplyResult(stored, completing.firstOrNull())
    }

    suspend fun selectAlternate(messageId: String, index: Int): MessageEntity? {
        val m = db.messages().get(messageId) ?: return null
        if (index !in m.alternates.indices) return m
        val updated = m.copy(selectedAlternateIndex = index, updatedAt = clock.now())
        db.messages().upsert(updated)
        reconcileScenarioAfterAlternateChange(updated)
        return updated
    }

    private suspend fun reconcileScenarioAfterAlternateChange(message: MessageEntity) {
        val state = db.chatScenarioStates().getByChat(message.chatId) ?: return
        val scenario = db.scenarios().get(state.scenarioId) ?: return
        val ids = scenario.milestones.map { it.id }
        val meta = message.alternateMeta.getOrElse(message.selectedAlternateIndex) { AlternateMeta() }
        val newProgress = ScenarioStateMachine.onAlternateSelected(state.progress, ids, message.id, message.selectedAlternateIndex, meta.completedMilestoneIds.toSet())
        if (newProgress != state.progress) db.chatScenarioStates().upsert(state.copy(progress = newProgress, updatedAt = clock.now()))
    }

    suspend fun deleteMessage(messageId: String): MessageEntity? {
        val m = db.messages().get(messageId) ?: return null
        val now = clock.now()
        db.messages().softDelete(messageId, now)
        revertScenarioForRemoved(listOf(m))
        db.chats().touch(m.chatId, now)
        return m
    }

    private suspend fun revertScenarioForRemoved(removed: List<MessageEntity>) {
        if (removed.isEmpty()) return
        val state = db.chatScenarioStates().getByChat(removed.first().chatId) ?: return
        val scenario = db.scenarios().get(state.scenarioId) ?: return
        val ids = scenario.milestones.map { it.id }
        var progress = state.progress
        removed.sortedBy { it.sortIndex }.forEach { progress = ScenarioStateMachine.onMessageRemoved(progress, ids, it.id) }
        if (progress != state.progress) db.chatScenarioStates().upsert(state.copy(progress = progress, updatedAt = clock.now()))
    }

    /** Removes everything after [messageId] (the message itself stays). The result can be passed to [undoRewind]. */
    suspend fun rewindTo(chatId: String, messageId: String): RewindResult? {
        val target = db.messages().get(messageId) ?: return null
        val all = db.messages().getActiveByChat(chatId)
        val removed = all.filter { it.sortIndex > target.sortIndex }
        if (removed.isEmpty()) return RewindResult(chatId, emptyList(), null)
        val previousState = db.chatScenarioStates().getByChat(chatId)
        db.messages().softDeleteAfter(chatId, target.sortIndex, clock.now())
        revertScenarioForRemoved(removed)
        db.chats().touch(chatId, clock.now())
        return RewindResult(chatId, removed, previousState)
    }

    suspend fun undoRewind(result: RewindResult) {
        if (result.removed.isEmpty()) return
        val now = clock.now()
        db.messages().upsertAll(result.removed.map { it.copy(deleted = false, updatedAt = now) })
        result.previousScenarioState?.let { db.chatScenarioStates().upsert(it.copy(deleted = false, updatedAt = now)) }
        db.chats().touch(result.chatId, now)
    }

    /** Creates a new chat copying the chat, its history up to and including [messageId], pinned memories and scenario progress. */
    suspend fun branchFrom(chatId: String, messageId: String): ChatEntity? {
        val chat = db.chats().get(chatId) ?: return null
        val target = db.messages().get(messageId) ?: return null
        val now = clock.now()
        val messages = db.messages().getActiveByChat(chatId).filter { it.sortIndex <= target.sortIndex }
        val idMap = HashMap<String, String>()
        val copied = messages.map { m ->
            val newId = newId()
            idMap[m.id] = newId
            m.copy(id = newId, chatId = "", updatedAt = now, deleted = false)
        }
        val summaryAnchor = chat.summarizedUpToMessageId?.let { idMap[it] }
        val newChat = chat.copy(
            id = newId(), title = (chat.title.ifBlank { "Chat" }) + " (branch)",
            summaryText = if (summaryAnchor != null) chat.summaryText else "",
            summarizedUpToMessageId = summaryAnchor,
            createdAt = now, updatedAt = now, deleted = false,
        )
        db.chats().upsert(newChat)
        db.messages().upsertAll(copied.map { it.copy(chatId = newChat.id) })
        db.pinnedMemories().getAll().filter { it.chatId == chatId && !it.deleted }.forEach { p ->
            db.pinnedMemories().upsert(p.copy(id = newId(), chatId = newChat.id, sourceMessageId = p.sourceMessageId?.let { idMap[it] }, createdAt = p.createdAt, updatedAt = now, deleted = false))
        }
        val state = db.chatScenarioStates().getByChat(chatId)
        val scenario = chat.scenarioId?.let { db.scenarios().get(it) }
        if (state != null && scenario != null) {
            val ids = scenario.milestones.map { it.id }
            var progress = state.progress
            state.progress.forEach { p ->
                val mid = p.completedByMessageId
                if (p.status == com.olchat.app.domain.model.MilestoneStatus.COMPLETED && mid != null && mid !in idMap) {
                    progress = ScenarioStateMachine.onMessageRemoved(progress, ids, mid)
                }
            }
            progress = progress.map { p -> if (p.completedByMessageId != null) p.copy(completedByMessageId = idMap[p.completedByMessageId]) else p }
            db.chatScenarioStates().upsert(state.copy(id = newId(), chatId = newChat.id, progress = progress, createdAt = now, updatedAt = now, deleted = false))
        }
        return newChat
    }

    // ----- pinned memories -----

    suspend fun pinText(chatId: String, text: String, sourceMessageId: String? = null): PinnedMemoryEntity? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        val now = clock.now()
        val entity = PinnedMemoryEntity(id = newId(), chatId = chatId, text = clean, sourceMessageId = sourceMessageId, createdAt = now, updatedAt = now)
        db.pinnedMemories().upsert(entity)
        return entity
    }

    suspend fun unpin(id: String) = db.pinnedMemories().softDelete(id, clock.now())
    suspend fun allPinned(): List<PinnedMemoryEntity> = db.pinnedMemories().getAll()
    suspend fun allMessages(): List<MessageEntity> = db.messages().getAll()
    suspend fun allChats(): List<ChatEntity> = db.chats().getAll()
}
