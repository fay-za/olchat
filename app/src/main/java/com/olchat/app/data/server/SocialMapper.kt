package com.olchat.app.data.server

import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.CharacterSourceType
import com.olchat.app.data.db.CharacterVisibility
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.domain.model.AlternateMeta

/** Pure mapping between the server's shared-group objects and local Room entities (unit-tested). */
object SocialMapper {
    fun groupCharacterDto(c: CharacterEntity): GroupCharacterDto =
        GroupCharacterDto(id = c.id, name = c.name, description = c.description, personality = c.personality, pronouns = c.pronouns, greeting = c.greeting)

    /** A friend's group character becomes a private local copy with the SAME id as in the shared group, so replies keep matching. */
    fun characterFromGroup(dto: GroupCharacterDto, groupName: String, now: Long): CharacterEntity = CharacterEntity(
        id = dto.id, name = dto.name, description = dto.description, personality = dto.personality,
        pronouns = dto.pronouns.ifBlank { "none" }, greeting = dto.greeting, category = "", language = "en",
        visibility = CharacterVisibility.PRIVATE, sourceType = CharacterSourceType.SERVER,
        attribution = "Shared with you in “$groupName”", createdAt = now, updatedAt = now, deleted = false,
    )

    fun chatFromGroup(group: GroupDto, characterIds: List<String>, now: Long): ChatEntity = ChatEntity(
        id = group.id, characterIds = characterIds, title = group.name.ifBlank { "Group chat" }, scenarioId = null, sharedGroupId = group.id,
        createdAt = if (group.createdAt > 0) group.createdAt else now, updatedAt = now, deleted = false,
    )

    /**
     * Shared group message -> local message. Character lines keep their characterId; another member's text lines get
     * [senderName] (your own messages keep it null so they render like normal "You" messages).
     */
    fun messageFromGroup(dto: GroupMessageDto, meId: String?, sortIndex: Long): MessageEntity {
        val isCharacter = dto.role == "CHARACTER"
        val ts = if (dto.createdAt > 0) dto.createdAt else 0L
        return MessageEntity(
            id = dto.id, chatId = dto.groupId, role = if (isCharacter) MessageRole.CHARACTER else MessageRole.USER,
            characterId = if (isCharacter) dto.characterId else null, sortIndex = sortIndex,
            alternates = listOf(dto.text), selectedAlternateIndex = 0, alternateMeta = listOf(AlternateMeta()),
            senderName = if (!isCharacter && dto.senderId != meId) dto.senderName.ifBlank { "Someone" } else null,
            synced = true, sharedSeq = dto.seq, createdAt = ts, updatedAt = ts, deleted = false,
        )
    }

    /**
     * Chronological order for a shared chat: messages already on the server by their seq, then the local outbox
     * (not uploaded yet) by their local order. Returns every message with sortIndex reassigned 1..n.
     */
    fun orderedForSharedChat(messages: List<MessageEntity>): List<MessageEntity> {
        val sorted = messages.filter { !it.deleted }.sortedWith(
            compareBy<MessageEntity> { if (it.sharedSeq > 0) 0 else 1 }
                .thenBy { if (it.sharedSeq > 0) it.sharedSeq else it.sortIndex },
        )
        return sorted.mapIndexed { i, m ->
            val idx = (i + 1).toLong()
            if (m.sortIndex == idx) m else m.copy(sortIndex = idx)
        }
    }
}
