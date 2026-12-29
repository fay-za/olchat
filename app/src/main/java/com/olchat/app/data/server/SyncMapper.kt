package com.olchat.app.data.server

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
import com.olchat.app.domain.model.Milestone
import com.olchat.app.domain.model.ScenarioOrder

/** Pure Room entity <-> server sync row mapping (no I/O; unit-tested). */
object SyncMapper {

    // ---- characters ----
    fun toRemote(c: CharacterEntity): RemoteCharacter = RemoteCharacter(
        id = c.id, name = c.name, tagline = c.tagline, description = c.description, personality = c.personality,
        scenarioText = c.scenarioText, greeting = c.greeting, exampleDialogue = c.exampleDialogue, pronouns = c.pronouns,
        category = c.category, language = c.language, visibility = c.visibility.name.lowercase(), tags = c.tags,
        card = CharacterCardDto(
            tags = c.tags,
            local = CharacterLocalData(
                avatarPath = c.avatarPath, voiceId = c.voiceId, ttsProvider = c.ttsProvider,
                defaultProviderConfigId = c.defaultProviderConfigId, model = c.model, generationOverrides = c.generationOverrides,
                formatRuleEnabled = c.formatRuleEnabled, sourceType = c.sourceType.name, sourceUrl = c.sourceUrl,
                attribution = c.attribution, isFavorite = c.isFavorite, wallpaperOverride = c.wallpaperOverride, serverId = c.serverId,
            ),
        ),
        remixOfId = c.remixOfId, creatorId = c.creatorId, creatorName = c.creatorName.orEmpty(),
        deleted = c.deleted, createdAt = c.createdAt, updatedAt = c.updatedAt,
    )

    fun fromRemote(r: RemoteCharacter, local: CharacterEntity? = null): CharacterEntity {
        val l = local
        val extra = r.card?.local
        val visibility = runCatching { CharacterVisibility.valueOf(r.visibility.uppercase()) }.getOrDefault(CharacterVisibility.PRIVATE)
        val sourceType = (extra?.sourceType ?: l?.sourceType?.name)?.let { runCatching { CharacterSourceType.valueOf(it) }.getOrNull() } ?: CharacterSourceType.LOCAL
        return CharacterEntity(
            id = r.id, name = r.name, tagline = r.tagline, description = r.description, personality = r.personality,
            scenarioText = r.scenarioText, greeting = r.greeting, exampleDialogue = r.exampleDialogue,
            avatarPath = extra?.avatarPath ?: l?.avatarPath,
            pronouns = r.pronouns.ifBlank { l?.pronouns ?: "none" }, tags = r.tags, category = r.category,
            language = r.language.ifBlank { l?.language ?: "en" }, visibility = visibility,
            voiceId = if (extra != null) extra.voiceId else l?.voiceId,
            ttsProvider = if (extra != null) extra.ttsProvider else l?.ttsProvider,
            defaultProviderConfigId = if (extra != null) extra.defaultProviderConfigId else l?.defaultProviderConfigId,
            model = if (extra != null) extra.model else l?.model,
            generationOverrides = if (extra != null) extra.generationOverrides else l?.generationOverrides,
            formatRuleEnabled = if (extra != null) extra.formatRuleEnabled else l?.formatRuleEnabled,
            creatorId = r.creatorId ?: l?.creatorId, creatorName = r.creatorName.ifBlank { l?.creatorName.orEmpty() },
            sourceType = sourceType, sourceUrl = if (extra != null) extra.sourceUrl else l?.sourceUrl,
            attribution = if (extra != null) extra.attribution else l?.attribution,
            remixOfId = r.remixOfId ?: l?.remixOfId,
            isFavorite = extra?.isFavorite ?: l?.isFavorite ?: false,
            wallpaperOverride = if (extra != null) extra.wallpaperOverride else l?.wallpaperOverride,
            serverId = if (extra != null) extra.serverId else l?.serverId,
            createdAt = r.createdAt, updatedAt = r.updatedAt, deleted = r.deleted,
        )
    }

    // ---- personas ----
    fun toRemote(p: PersonaEntity): RemotePersona = RemotePersona(
        id = p.id, name = p.name, description = p.description, isDefault = p.isDefault, deleted = p.deleted, createdAt = p.createdAt, updatedAt = p.updatedAt,
    )

    fun fromRemote(r: RemotePersona, local: PersonaEntity? = null, ownerId: String? = null): PersonaEntity = PersonaEntity(
        id = r.id, name = r.name, description = r.description, avatarPath = local?.avatarPath, isDefault = r.isDefault,
        createdAt = r.createdAt, updatedAt = r.updatedAt, deleted = r.deleted,
    )

    // ---- scenarios ----
    fun toRemote(s: ScenarioEntity): RemoteScenario = RemoteScenario(
        id = s.id, title = s.title, description = s.description, characterId = s.characterId, orderMode = s.orderMode.name,
        milestones = s.milestones.map { RemoteMilestone(it.id, it.title, it.whatMustHappen, it.notes, it.pacingMinMessages, it.pacingMaxMessages) },
        deleted = s.deleted, createdAt = s.createdAt, updatedAt = s.updatedAt,
    )

    fun fromRemote(r: RemoteScenario, local: ScenarioEntity? = null): ScenarioEntity = ScenarioEntity(
        id = r.id, title = r.title, description = r.description, characterId = r.characterId,
        milestones = r.milestones.map { Milestone(it.id, it.title, it.whatMustHappen, it.notes, it.pacingMinMessages, it.pacingMaxMessages) },
        orderMode = runCatching { ScenarioOrder.valueOf(r.orderMode.uppercase()) }.getOrDefault(ScenarioOrder.STRICT),
        createdAt = r.createdAt, updatedAt = r.updatedAt, deleted = r.deleted,
    )

    // ---- chats ----
    fun toRemote(c: ChatEntity): RemoteChat = RemoteChat(
        id = c.id, title = c.title, characterIds = c.characterIds, personaId = c.personaId, scenarioId = c.scenarioId,
        providerConfigId = c.providerConfigId, model = c.model, generationOverrides = c.generationOverrides,
        wallpaperOverride = c.wallpaperOverride, summaryText = c.summaryText, summarizedUpToMessageId = c.summarizedUpToMessageId,
        deleted = c.deleted, createdAt = c.createdAt, updatedAt = c.updatedAt,
    )

    fun fromRemote(r: RemoteChat, local: ChatEntity? = null): ChatEntity = ChatEntity(
        id = r.id, characterIds = r.characterIds, personaId = r.personaId, title = r.title, providerConfigId = r.providerConfigId,
        model = r.model, generationOverrides = r.generationOverrides, wallpaperOverride = r.wallpaperOverride,
        scenarioId = r.scenarioId, sharedGroupId = local?.sharedGroupId, summaryText = r.summaryText, summarizedUpToMessageId = r.summarizedUpToMessageId,
        createdAt = r.createdAt, updatedAt = r.updatedAt, deleted = r.deleted,
    )

    // ---- messages ----
    fun toRemote(m: MessageEntity): RemoteMessage = RemoteMessage(
        id = m.id, chatId = m.chatId, role = m.role.name, characterId = m.characterId, sortIndex = m.sortIndex,
        alternates = m.alternates, selectedAlternateIndex = m.selectedAlternateIndex, alternateMeta = m.alternateMeta,
        deleted = m.deleted, createdAt = m.createdAt, updatedAt = m.updatedAt,
    )

    fun fromRemote(r: RemoteMessage, local: MessageEntity? = null): MessageEntity = MessageEntity(
        id = r.id, chatId = r.chatId, role = runCatching { MessageRole.valueOf(r.role.uppercase()) }.getOrDefault(MessageRole.USER),
        characterId = r.characterId, sortIndex = r.sortIndex, alternates = r.alternates, selectedAlternateIndex = r.selectedAlternateIndex,
        alternateMeta = r.alternateMeta,
        senderName = local?.senderName, synced = local?.synced ?: true, sharedSeq = local?.sharedSeq ?: 0,
        createdAt = r.createdAt, updatedAt = r.updatedAt, deleted = r.deleted,
    )

    // ---- pinned memories ----
    fun toRemote(p: PinnedMemoryEntity): RemotePinned = RemotePinned(
        id = p.id, chatId = p.chatId, text = p.text, sourceMessageId = p.sourceMessageId, deleted = p.deleted, createdAt = p.createdAt, updatedAt = p.updatedAt,
    )

    fun fromRemote(r: RemotePinned, local: PinnedMemoryEntity? = null): PinnedMemoryEntity = PinnedMemoryEntity(
        id = r.id, chatId = r.chatId, text = r.text, sourceMessageId = r.sourceMessageId, createdAt = r.createdAt, updatedAt = r.updatedAt, deleted = r.deleted,
    )

    // ---- scenario state ----
    fun toRemote(s: ChatScenarioStateEntity): RemoteScenarioState = RemoteScenarioState(
        id = s.id, chatId = s.chatId, scenarioId = s.scenarioId, progress = s.progress, judgeCounter = s.judgeCounter,
        deleted = s.deleted, createdAt = s.createdAt, updatedAt = s.updatedAt,
    )

    fun fromRemote(r: RemoteScenarioState, local: ChatScenarioStateEntity? = null): ChatScenarioStateEntity = ChatScenarioStateEntity(
        id = r.id, chatId = r.chatId, scenarioId = r.scenarioId, progress = r.progress, judgeCounter = r.judgeCounter,
        createdAt = r.createdAt, updatedAt = r.updatedAt, deleted = r.deleted,
    )
}

/** Last-write-wins merge decision: apply a remote row when it is strictly newer than the local copy (or when there is no local copy and it is not a deleted tombstone). */
object SyncLww {
    fun shouldApply(remoteUpdatedAt: Long, remoteDeleted: Boolean, localUpdatedAt: Long?): Boolean = when (localUpdatedAt) {
        null -> !remoteDeleted
        else -> remoteUpdatedAt > localUpdatedAt
    }
}
