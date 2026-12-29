package com.olchat.app.data.server

import com.olchat.app.domain.model.AlternateMeta
import com.olchat.app.domain.model.GenerationOverrides
import com.olchat.app.domain.model.MilestoneProgress
import com.olchat.app.domain.model.WallpaperConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

// ---------- account ----------

@Serializable
data class ServerUser(
    val id: String = "", val username: String = "", val email: String? = null, val isAdmin: Boolean = false, val createdAt: Long = 0,
    // present on public creator profiles
    val publicCharacters: Int = 0, val followers: Int = 0, val following: Int = 0, val isFollowing: Boolean = false, val isMe: Boolean = false,
)

@Serializable
data class AuthResponse(val user: ServerUser = ServerUser(), val accessToken: String = "", val refreshToken: String = "", val expiresIn: Long = 0)

@Serializable
data class ServerErrorBody(val code: String = "", val message: String = "")

@Serializable
data class ServerErrorEnvelope(val error: ServerErrorBody = ServerErrorBody())

/** Thrown for every failed server call. [status] 0 means the server could not be reached. */
class ServerException(val status: Int, val code: String, message: String) : Exception(message)

// ---------- sync payloads (server schema, see server/README.md) ----------

/** OLChat-only character fields the server stores untouched inside `card._olchat`. */
@Serializable
data class CharacterLocalData(
    val avatarPath: String? = null,
    val voiceId: String? = null,
    val ttsProvider: String? = null,
    val defaultProviderConfigId: String? = null,
    val model: String? = null,
    val generationOverrides: GenerationOverrides? = null,
    val formatRuleEnabled: Boolean? = null,
    val sourceType: String? = null,
    val sourceUrl: String? = null,
    val attribution: String? = null,
    val isFavorite: Boolean = false,
    val wallpaperOverride: WallpaperConfig? = null,
)

@Serializable
data class CharacterCardDto(
    val tags: List<String> = emptyList(),
    @SerialName("_olchat") val local: CharacterLocalData? = null,
)

@Serializable
data class RemoteCharacter(
    val id: String = "", val name: String = "", val tagline: String = "", val description: String = "", val personality: String = "",
    val scenarioText: String = "", val greeting: String = "", val exampleDialogue: String = "", val pronouns: String = "none",
    val category: String = "", val language: String = "en", val visibility: String = "private", val tags: List<String> = emptyList(),
    val card: CharacterCardDto? = null, val remixOfId: String? = null, val creatorId: String? = null, val creatorName: String = "",
    val avatarUrl: String? = null, val likesCount: Int = 0, val commentsCount: Int = 0,
    val deleted: Boolean = false, val createdAt: Long = 0, val updatedAt: Long = 0,
)

@Serializable
data class RemotePersona(
    val id: String = "", val name: String = "", val description: String = "", val isDefault: Boolean = false,
    val deleted: Boolean = false, val createdAt: Long = 0, val updatedAt: Long = 0,
)

@Serializable
data class RemoteMilestone(
    val id: String = "", val title: String = "", val whatMustHappen: String = "", val notes: String = "",
    val pacingMinMessages: Int? = null, val pacingMaxMessages: Int? = null, val createdAt: Long = 0, val updatedAt: Long = 0,
)

@Serializable
data class RemoteScenario(
    val id: String = "", val title: String = "", val description: String = "", val characterId: String? = null,
    val orderMode: String = "STRICT", val milestones: List<RemoteMilestone> = emptyList(),
    val deleted: Boolean = false, val createdAt: Long = 0, val updatedAt: Long = 0,
)

@Serializable
data class RemoteChat(
    val id: String = "", val title: String = "", val characterIds: List<String> = emptyList(), val personaId: String? = null,
    val scenarioId: String? = null, val providerConfigId: String? = null, val model: String? = null,
    val generationOverrides: GenerationOverrides? = null, val wallpaperOverride: WallpaperConfig? = null,
    val summaryText: String = "", val summarizedUpToMessageId: String? = null,
    val deleted: Boolean = false, val createdAt: Long = 0, val updatedAt: Long = 0,
)

@Serializable
data class RemoteMessage(
    val id: String = "", val chatId: String = "", val role: String = "USER", val characterId: String? = null, val sortIndex: Long = 0,
    val alternates: List<String> = emptyList(), val selectedAlternateIndex: Int = 0, val alternateMeta: List<AlternateMeta> = emptyList(),
    val deleted: Boolean = false, val createdAt: Long = 0, val updatedAt: Long = 0,
)

@Serializable
data class RemotePinned(
    val id: String = "", val chatId: String = "", val text: String = "", val sourceMessageId: String? = null,
    val deleted: Boolean = false, val createdAt: Long = 0, val updatedAt: Long = 0,
)

@Serializable
data class RemoteScenarioState(
    val id: String = "", val chatId: String = "", val scenarioId: String = "", val progress: List<MilestoneProgress> = emptyList(),
    val judgeCounter: Int = 0, val deleted: Boolean = false, val createdAt: Long = 0, val updatedAt: Long = 0,
)

@Serializable
data class RemoteTombstone(val entityType: String = "", val entityId: String = "", val updatedAt: Long = 0)

@Serializable
data class SyncPushRequest(
    val characters: List<RemoteCharacter> = emptyList(), val personas: List<RemotePersona> = emptyList(),
    val scenarios: List<RemoteScenario> = emptyList(), val chats: List<RemoteChat> = emptyList(),
    val messages: List<RemoteMessage> = emptyList(), val pinnedMemories: List<RemotePinned> = emptyList(),
    val chatScenarioStates: List<RemoteScenarioState> = emptyList(), val tombstones: List<RemoteTombstone> = emptyList(),
) {
    fun isEmpty(): Boolean = characters.isEmpty() && personas.isEmpty() && scenarios.isEmpty() && chats.isEmpty() &&
        messages.isEmpty() && pinnedMemories.isEmpty() && chatScenarioStates.isEmpty() && tombstones.isEmpty()
}

@Serializable
data class SyncPushResponse(
    val serverTime: Long = 0,
    val applied: Map<String, List<String>> = emptyMap(),
    val conflicts: Map<String, JsonElement> = emptyMap(),
    val rejected: Map<String, JsonElement> = emptyMap(),
)

@Serializable
data class SyncPullResponse(
    val serverTime: Long = 0,
    val characters: List<RemoteCharacter> = emptyList(), val personas: List<RemotePersona> = emptyList(),
    val scenarios: List<RemoteScenario> = emptyList(), val chats: List<RemoteChat> = emptyList(),
    val messages: List<RemoteMessage> = emptyList(), val pinnedMemories: List<RemotePinned> = emptyList(),
    val chatScenarioStates: List<RemoteScenarioState> = emptyList(), val tombstones: List<RemoteTombstone> = emptyList(),
)
