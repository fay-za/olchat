package com.olchat.app.data.server

import com.olchat.app.data.db.AppDatabase
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.di.IoDispatcher
import com.olchat.app.domain.util.AppClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared group chats with friends. A shared group mirrors the local group chat: the same id is used on the server,
 * the creator uploads the character roster (same character ids), invited friends import those characters locally.
 * Messages (your text, friends' text, AI replies) are synced through the server: each app uploads messages that are
 * not on the server yet and polls for newer ones by sequence number while the shared chat is open.
 */
@Singleton
class SocialRepository @Inject constructor(
    private val api: ServerApi,
    private val db: AppDatabase,
    private val clock: AppClock,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    @Volatile private var cachedMeId: String? = null

    suspend fun isSignedIn(): Boolean = api.isSignedIn()

    suspend fun meId(): String? {
        cachedMeId?.let { return it }
        if (!api.isSignedIn()) return null
        val me = runCatching { api.me() }.getOrNull() ?: return null
        cachedMeId = me.id
        return me.id
    }

    suspend fun friends(): FriendsResponse = withContext(io) { api.friends() }
    suspend fun searchUsers(q: String): List<UserSearchItem> = withContext(io) { api.searchUsers(q) }
    suspend fun pendingInvites(): List<GroupInviteDto> = withContext(io) { api.groupInvites() }

    /** Makes sure [chat] exists as a shared group (idempotent) and returns its group id. */
    suspend fun ensureSharedGroup(chat: ChatEntity, characters: List<CharacterEntity>): String = withContext(io) {
        chat.sharedGroupId?.let { return@withContext it }
        val name = chat.title.ifBlank { characters.joinToString(" & ") { it.name }.ifBlank { "Group chat" } }
        val group = api.createSharedGroup(chat.id, name, characters.map(SocialMapper::groupCharacterDto))
        val row = db.chats().get(chat.id) ?: chat
        db.chats().upsert(row.copy(sharedGroupId = group.id, title = row.title.ifBlank { group.name }))
        group.id
    }

    suspend fun invite(groupId: String, userId: String): GroupInviteDto = withContext(io) { api.inviteToGroup(groupId, userId) }

    suspend fun acceptInvite(inviteId: String): String = withContext(io) {
        val group = api.acceptGroupInvite(inviteId)
        importGroup(group, meId())
    }

    suspend fun declineInvite(inviteId: String) = withContext(io) { api.declineGroupInvite(inviteId) }
    suspend fun cancelInvite(inviteId: String) = withContext(io) { api.cancelGroupInvite(inviteId) }

    /** Imports a group's characters (kept by id), chat and messages locally; returns the local chat id (== group id). */
    private suspend fun importGroup(group: GroupDto, meId: String?): String {
        val now = clock.now()
        val chars = group.characters.map { dto ->
            val existing = db.characters().get(dto.id)
            if (existing != null && !existing.deleted) existing else SocialMapper.characterFromGroup(dto, group.name, now)
        }
        if (chars.isNotEmpty()) db.characters().upsertAll(chars)
        val ids = chars.map { it.id }
        val existingChat = db.chats().get(group.id)
        val fresh = SocialMapper.chatFromGroup(group, ids, now)
        db.chats().upsert(
            if (existingChat != null) existingChat.copy(title = existingChat.title.ifBlank { fresh.title }, characterIds = ids, sharedGroupId = group.id)
            else fresh,
        )
        val local = db.messages().getAll().filter { it.chatId == group.id }
        val known = local.map { it.id }.toSet()
        var nextSort = (local.maxOfOrNull { it.sortIndex } ?: 0L) + 1
        val incoming = group.messages.filter { it.id !in known }.map { SocialMapper.messageFromGroup(it, meId, nextSort++) }
        if (incoming.isNotEmpty()) db.messages().upsertAll(incoming)
        reorder(group.id)
        return group.id
    }

    private suspend fun reorder(chatId: String) {
        val all = db.messages().getAll().filter { it.chatId == chatId }
        val ordered = SocialMapper.orderedForSharedChat(all)
        val sortById = all.associate { it.id to it.sortIndex }
        val changed = ordered.filter { sortById[it.id] != it.sortIndex }
        if (changed.isNotEmpty()) db.messages().upsertAll(changed)
    }

    /** Pulls new messages from the shared group, uploads local ones that are not on the server yet, fixes ordering. */
    suspend fun syncSharedChat(chatId: String): Int = withContext(io) {
        val chat = db.chats().get(chatId) ?: return@withContext 0
        val gid = chat.sharedGroupId ?: return@withContext 0
        if (!api.isSignedIn()) return@withContext 0
        val added = pull(gid, chatId)
        push(gid, chatId)
        reorder(chatId)
        added
    }

    private suspend fun pull(gid: String, chatId: String): Int {
        val local = db.messages().getAll().filter { it.chatId == chatId }
        val since = local.maxOfOrNull { it.sharedSeq } ?: 0L
        val remote = api.groupMessages(gid, since)
        if (remote.isEmpty()) return 0
        val me = meId()
        val known = local.map { it.id }.toSet()
        var nextSort = (local.maxOfOrNull { it.sortIndex } ?: 0L) + 1
        val toInsert = remote.filter { it.id !in known }.map { SocialMapper.messageFromGroup(it, me, nextSort++) }
        if (toInsert.isNotEmpty()) {
            db.messages().upsertAll(toInsert)
            db.chats().touch(chatId, clock.now())
        }
        return toInsert.size
    }

    private suspend fun push(gid: String, chatId: String) {
        val outbox = db.messages().getAll()
            .filter { it.chatId == chatId && !it.deleted && !it.synced && it.role != MessageRole.SYSTEM_NOTE && it.selectedText.isNotBlank() }
            .sortedBy { it.sortIndex }
        for (m in outbox) {
            val dto = GroupMessageDto(
                id = m.id, groupId = gid, role = m.role.name,
                characterId = if (m.role == MessageRole.CHARACTER) m.characterId else null, text = m.selectedText,
            )
            try {
                val saved = api.sendGroupMessage(gid, dto)
                db.messages().upsert(m.copy(synced = true, sharedSeq = saved.seq))
            } catch (e: ServerException) {
                // Permanent rejection (e.g. a character that is not part of this group): stop retrying it; keep the rest for later.
                if (e.status in 400..499 && e.status != 401 && e.status != 408 && e.status != 429) {
                    db.messages().upsert(m.copy(synced = true))
                    continue
                }
                return
            } catch (e: Exception) {
                return
            }
        }
    }
}
