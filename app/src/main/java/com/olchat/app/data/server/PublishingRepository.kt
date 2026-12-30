package com.olchat.app.data.server

import com.olchat.app.data.db.AppDatabase
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.CharacterSourceType
import com.olchat.app.data.db.CharacterVisibility
import com.olchat.app.data.repository.CharacterRepository
import com.olchat.app.data.storage.FileStore
import com.olchat.app.domain.util.AppClock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Publishing local characters to the server's public directory and importing public characters into the local
 * library (as an editable private copy linked by [CharacterEntity.serverId]).
 */
@Singleton
class PublishingRepository @Inject constructor(
    private val api: ServerApi,
    private val characters: CharacterRepository,
    private val db: AppDatabase,
    private val files: FileStore,
    private val clock: AppClock,
) {
    /** Creates or updates the public copy of [character]; stores the returned server id locally. Returns the updated local row. */
    suspend fun publish(character: CharacterEntity): CharacterEntity {
        var row = SyncMapper.toRemote(character).copy(visibility = "public")
        // Upload the avatar as a JPEG compressed to ~16 KB (data URL); the server keeps it in card.avatarData.
        files.compressAvatarForUpload(character.avatarPath)?.let { row = row.copy(avatarUrl = AvatarData.toDataUrl(it)) }
        // If the old public copy is gone on the server (404) this transparently creates a new one and stores its id.
        val saved = api.publishCharacterRecovering(character.serverId, row)
        characters.setServerId(character.id, saved.id)
        return character.copy(serverId = saved.id)
    }

    /** Removes the public copy from the server (the local character is kept) and clears the local link. Already-gone copies (404) are cleared too. */
    suspend fun unpublish(character: CharacterEntity) {
        character.serverId?.let { api.deleteRemoteCharacterIfExists(it) }
        characters.setServerId(character.id, null)
    }

    /**
     * Returns the local copy of a server character, importing it first if needed.
     * A character you published yourself is linked to its public copy via [CharacterEntity.serverId] (source type
     * LOCAL): that local copy is returned instead of importing a duplicate. Previously imported copies
     * (source type SERVER) are reused too.
     */
    suspend fun importToLibrary(remote: RemoteCharacter): CharacterEntity {
        val all = db.characters().getAll()
        // Prefer your own local character over an imported copy if both somehow point at the same public character.
        all.firstOrNull { it.serverId == remote.id && !it.deleted && it.sourceType != CharacterSourceType.SERVER }?.let { return it }
        all.firstOrNull { it.serverId == remote.id && !it.deleted }?.let { return it }
        val now = clock.now()
        val avatarPath = remote.card?.avatarData?.let { AvatarData.bytesFrom(it) }?.let { files.saveAvatarBytes(it) }
        val copy = CharacterEntity(
            id = UUID.randomUUID().toString(), name = remote.name, tagline = remote.tagline, description = remote.description,
            personality = remote.personality, scenarioText = remote.scenarioText, greeting = remote.greeting, exampleDialogue = remote.exampleDialogue,
            avatarPath = avatarPath,
            pronouns = remote.pronouns.ifBlank { "none" }, tags = remote.tags, category = remote.category, language = remote.language.ifBlank { "en" },
            visibility = CharacterVisibility.PRIVATE, creatorId = remote.creatorId, creatorName = remote.creatorName,
            sourceType = CharacterSourceType.SERVER, sourceUrl = remote.id, remixOfId = remote.remixOfId,
            attribution = "Published by ${remote.creatorName.ifBlank { "a community member" }}",
            serverId = remote.id, createdAt = now, updatedAt = now, deleted = false,
        )
        db.characters().upsert(copy)
        return copy
    }
}
