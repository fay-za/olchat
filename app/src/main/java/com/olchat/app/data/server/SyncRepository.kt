package com.olchat.app.data.server

import com.olchat.app.data.db.AppDatabase
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.data.storage.FileStore
import com.olchat.app.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class SyncSummary(
    val pushed: Int,
    val applied: Int,
    val serverTime: Long,
    val conflicts: Int = 0,
    val rejected: Int = 0,
)

/**
 * Cloud sync of the user's OWN data (characters, personas, scenarios, chats, messages, pinned memories,
 * scenario state) with the OLChat server. Last-write-wins by `updatedAt`; tombstones (`deleted = true`) are rows
 * like any other, so deletions propagate. Provider API keys, server tokens, themes and app settings are never synced.
 *
 * Each run: push every local row changed since the previous sync, then pull everything changed on the server
 * since the previous sync and merge the strictly newer copies locally.
 */
@Singleton
class SyncRepository @Inject constructor(
    private val api: ServerApi,
    private val db: AppDatabase,
    private val settingsRepo: SettingsRepository,
    private val files: FileStore,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val mutex = Mutex()

    suspend fun syncNow(): SyncSummary = mutex.withLock {
        withContext(io) {
            val since = settingsRepo.current().lastSyncAt
            val push = SyncPushRequest(
                characters = db.characters().getAll().filter { it.updatedAt > since }.map(SyncMapper::toRemote),
                personas = db.personas().getAll().filter { it.updatedAt > since }.map(SyncMapper::toRemote),
                scenarios = db.scenarios().getAll().filter { it.updatedAt > since }.map(SyncMapper::toRemote),
                chats = db.chats().getAll().filter { it.updatedAt > since }.map(SyncMapper::toRemote),
                messages = db.messages().getAll().filter { it.updatedAt > since }.map(SyncMapper::toRemote),
                pinnedMemories = db.pinnedMemories().getAll().filter { it.updatedAt > since }.map(SyncMapper::toRemote),
                chatScenarioStates = db.chatScenarioStates().getAll().filter { it.updatedAt > since }.map(SyncMapper::toRemote),
            )
            val pushed = push.characters.size + push.personas.size + push.scenarios.size + push.chats.size +
                push.messages.size + push.pinnedMemories.size + push.chatScenarioStates.size
            var conflicts = 0; var rejected = 0
            if (!push.isEmpty()) {
                val res = api.syncPush(push)
                conflicts = res.conflicts.values.sumOf { countJsonArray(it) }
                rejected = res.rejected.values.sumOf { countJsonArray(it) }
            }

            val pull = api.syncPull(since)
            var applied = 0

            // 1) characters, personas, scenarios
            val localChars = db.characters().getAll().associateBy { it.id }
            val changedChars = pull.characters.filter { SyncLww.shouldApply(it.updatedAt, it.deleted, localChars[it.id]?.updatedAt) }
            val chars = changedChars.map { remote ->
                val local = localChars[remote.id]
                var entity = SyncMapper.fromRemote(remote, local)
                // A published avatar travels as card.avatarData (~16 KB JPEG data URL): store it as a local avatar file.
                val avatarBytes = AvatarData.bytesFrom(remote.card?.avatarData)
                if (avatarBytes != null) {
                    files.saveAvatarBytes(avatarBytes)?.let { saved ->
                        val previous = local?.avatarPath
                        entity = entity.copy(avatarPath = saved)
                        if (!previous.isNullOrBlank() && previous != saved) files.deleteFile(previous)
                    }
                }
                entity
            }
            if (chars.isNotEmpty()) { db.characters().upsertAll(chars); applied += chars.size }

            val localPersonas = db.personas().getAll().associateBy { it.id }
            val personas = pull.personas.filter { SyncLww.shouldApply(it.updatedAt, it.deleted, localPersonas[it.id]?.updatedAt) }
                .map { SyncMapper.fromRemote(it, localPersonas[it.id]) }
            if (personas.isNotEmpty()) { db.personas().upsertAll(personas); applied += personas.size }

            val localScenarios = db.scenarios().getAll().associateBy { it.id }
            val scenarios = pull.scenarios.filter { SyncLww.shouldApply(it.updatedAt, it.deleted, localScenarios[it.id]?.updatedAt) }
                .map { SyncMapper.fromRemote(it, localScenarios[it.id]) }
            if (scenarios.isNotEmpty()) { db.scenarios().upsertAll(scenarios); applied += scenarios.size }

            // 2) chats before their messages / pinned memories / scenario state (foreign keys)
            val localChats = db.chats().getAll().associateBy { it.id }
            val chats = pull.chats.filter { SyncLww.shouldApply(it.updatedAt, it.deleted, localChats[it.id]?.updatedAt) }
                .map { SyncMapper.fromRemote(it, localChats[it.id]) }
            if (chats.isNotEmpty()) { db.chats().upsertAll(chats); applied += chats.size }
            val chatIds = db.chats().getAll().map { it.id }.toSet()

            val localMessages = db.messages().getAll().associateBy { it.id }
            val messages = pull.messages.filter { it.chatId in chatIds && SyncLww.shouldApply(it.updatedAt, it.deleted, localMessages[it.id]?.updatedAt) }
                .map { SyncMapper.fromRemote(it, localMessages[it.id]) }
            if (messages.isNotEmpty()) { db.messages().upsertAll(messages); applied += messages.size }

            val localPinned = db.pinnedMemories().getAll().associateBy { it.id }
            val pinned = pull.pinnedMemories.filter { it.chatId in chatIds && SyncLww.shouldApply(it.updatedAt, it.deleted, localPinned[it.id]?.updatedAt) }
                .map { SyncMapper.fromRemote(it, localPinned[it.id]) }
            if (pinned.isNotEmpty()) { db.pinnedMemories().upsertAll(pinned); applied += pinned.size }

            val localStates = db.chatScenarioStates().getAll().associateBy { it.id }
            val states = pull.chatScenarioStates.filter { it.chatId in chatIds && SyncLww.shouldApply(it.updatedAt, it.deleted, localStates[it.id]?.updatedAt) }
                .map { SyncMapper.fromRemote(it, localStates[it.id]) }
            if (states.isNotEmpty()) { db.chatScenarioStates().upsertAll(states); applied += states.size }

            val serverTime = if (pull.serverTime > 0) pull.serverTime else System.currentTimeMillis()
            settingsRepo.setLastSyncAt(serverTime)
            SyncSummary(pushed = pushed, applied = applied, serverTime = serverTime, conflicts = conflicts, rejected = rejected)
        }
    }

    /** Fire-and-forget sync used after sign-in, at app start and after replies; silently does nothing when signed out or disabled. */
    suspend fun syncSilently() {
        if (!api.isSignedIn()) return
        if (!settingsRepo.current().autoSync) return
        runCatching { syncNow() }
    }

    private fun countJsonArray(el: kotlinx.serialization.json.JsonElement): Int = (el as? kotlinx.serialization.json.JsonArray)?.size ?: 0
}
