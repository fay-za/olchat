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
    val id: String = "", val username: String = "", val email: String? = null, val isAdmin: Boolean = false, val isModerator: Boolean = false, val role: String = "", val createdAt: Long = 0,
    // present on public creator profiles
    val publicCharacters: Int = 0, val followers: Int = 0, val following: Int = 0, val isFollowing: Boolean = false, val isMe: Boolean = false, val isFriend: Boolean = false,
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
    /** Server id of this character's public copy (null = not published). */
    val serverId: String? = null,
)

@Serializable
data class CharacterCardDto(
    val tags: List<String> = emptyList(),
    /** Published avatar: a ~16 KB JPEG as a `data:image/jpeg;base64,...` URL (stored by the server only). */
    val avatarData: String? = null,
    @SerialName("_olchat") val local: CharacterLocalData? = null,
)

@Serializable
data class RemoteCharacter(
    val id: String = "", val name: String = "", val tagline: String = "", val description: String = "", val personality: String = "",
    val scenarioText: String = "", val greeting: String = "", val exampleDialogue: String = "", val pronouns: String = "none",
    val category: String = "", val language: String = "en", val visibility: String = "private", val tags: List<String> = emptyList(),
    val card: CharacterCardDto? = null, val remixOfId: String? = null, val creatorId: String? = null, val creatorName: String = "",
    val avatarUrl: String? = null, val likesCount: Int = 0, val commentsCount: Int = 0, val liked: Boolean = false,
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

// ---------- discovery / community ----------

@Serializable
data class TagCount(val name: String = "", val count: Int = 0)

@Serializable
data class TagListResponse(val items: List<TagCount> = emptyList())

@Serializable
data class PagedCharacters(
    val items: List<RemoteCharacter> = emptyList(), val page: Int = 1, val pageSize: Int = 20, val total: Int = 0, val hasMore: Boolean = false,
)

@Serializable
data class FeedResponse(
    val featured: List<RemoteCharacter> = emptyList(), val trending: List<RemoteCharacter> = emptyList(),
    val new: List<RemoteCharacter> = emptyList(), val recommended: List<RemoteCharacter> = emptyList(),
)

@Serializable
data class ServerComment(
    val id: String = "", val characterId: String = "", val userId: String = "", val username: String = "", val body: String = "", val createdAt: Long = 0,
)

@Serializable
data class CommentPage(val items: List<ServerComment> = emptyList(), val total: Int = 0, val hasMore: Boolean = false)

// ---------- friends & shared group chats (0.12.0) ----------

@Serializable
data class FriendUser(val id: String = "", val username: String = "", val since: Long = 0)

@Serializable
data class FriendRequest(
    val id: String = "", val fromUserId: String = "", val fromUsername: String = "", val toUserId: String = "", val toUsername: String = "", val createdAt: Long = 0,
)

@Serializable
data class FriendsResponse(
    val friends: List<FriendUser> = emptyList(), val incoming: List<FriendRequest> = emptyList(), val outgoing: List<FriendRequest> = emptyList(),
)

@Serializable
data class FriendRequestResult(val status: String = "", val friend: FriendUser? = null, val request: FriendRequest? = null)

@Serializable
data class UserSearchItem(
    val id: String = "", val username: String = "", val isFriend: Boolean = false, val hasIncomingRequest: Boolean = false, val hasOutgoingRequest: Boolean = false,
)

@Serializable
data class UserSearchResponse(val items: List<UserSearchItem> = emptyList())

@Serializable
data class GroupCharacterDto(
    val id: String = "", val name: String = "", val description: String = "", val personality: String = "", val pronouns: String = "none", val greeting: String = "",
)

@Serializable
data class GroupMemberDto(val id: String = "", val username: String = "", val role: String = "member")

@Serializable
data class GroupMessageDto(
    val id: String = "", val groupId: String = "", val senderId: String? = null, val senderName: String = "", val role: String = "USER",
    val characterId: String? = null, val text: String = "", val seq: Long = 0, val createdAt: Long = 0,
)

@Serializable
data class GroupDto(
    val id: String = "", val name: String = "", val ownerId: String = "", val createdAt: Long = 0, val updatedAt: Long = 0,
    val members: List<GroupMemberDto> = emptyList(), val characters: List<GroupCharacterDto> = emptyList(), val messages: List<GroupMessageDto> = emptyList(),
)

@Serializable
data class GroupListResponse(val items: List<GroupDto> = emptyList())

@Serializable
data class GroupMessagesResponse(val items: List<GroupMessageDto> = emptyList())

@Serializable
data class GroupInviteDto(
    val id: String = "", val groupId: String = "", val groupName: String = "", val inviterName: String = "", val toUserId: String = "",
    val createdAt: Long = 0, val memberCount: Int = 0, val characterNames: List<String> = emptyList(),
)

@Serializable
data class GroupInviteListResponse(val items: List<GroupInviteDto> = emptyList())

@Serializable
data class SharedGroupCreateRequest(val id: String, val name: String, val characters: List<GroupCharacterDto>)
