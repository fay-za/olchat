package com.olchat.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.olchat.app.domain.model.AlternateMeta
import com.olchat.app.domain.model.GenerationOverrides
import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.model.Milestone
import com.olchat.app.domain.model.MilestoneProgress
import com.olchat.app.domain.model.ProviderType
import com.olchat.app.domain.model.ScenarioOrder
import com.olchat.app.domain.model.ThemeConfig
import com.olchat.app.domain.model.WallpaperConfig
import kotlinx.serialization.Serializable

@Serializable
enum class MessageRole { USER, CHARACTER, SYSTEM_NOTE }
@Serializable
enum class CharacterVisibility { PRIVATE, UNLISTED, PUBLIC }
@Serializable
enum class CharacterSourceType { LOCAL, SERVER, IMPORTED }

val PRONOUN_OPTIONS = listOf("she/her", "he/him", "they/them", "none")

@Entity(tableName = "characters", indices = [Index("updatedAt"), Index("name")])
@Serializable
data class CharacterEntity(
    @PrimaryKey val id: String,
    val name: String,
    val tagline: String = "",
    val description: String = "",
    val personality: String = "",
    val scenarioText: String = "",
    val greeting: String = "",
    val exampleDialogue: String = "",
    val avatarPath: String? = null,
    /** One of [PRONOUN_OPTIONS]; "none" or blank means the prompt uses the name only. */
    val pronouns: String = "none",
    val tags: List<String> = emptyList(),
    val category: String = "",
    val language: String = "en",
    val visibility: CharacterVisibility = CharacterVisibility.PRIVATE,
    val voiceId: String? = null,
    val ttsProvider: String? = null,
    val defaultProviderConfigId: String? = null,
    val model: String? = null,
    val generationOverrides: GenerationOverrides? = null,
    /** null = follow the global format-rule default. */
    val formatRuleEnabled: Boolean? = null,
    val creatorId: String? = null,
    val creatorName: String? = null,
    val sourceType: CharacterSourceType = CharacterSourceType.LOCAL,
    val sourceUrl: String? = null,
    val attribution: String? = null,
    val remixOfId: String? = null,
    val isFavorite: Boolean = false,
    val wallpaperOverride: WallpaperConfig? = null,
    /** Server id of this character's public copy on the OLChat server (null = never published). */
    val serverId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

@Entity(tableName = "personas", indices = [Index("updatedAt")])
@Serializable
data class PersonaEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String = "",
    val avatarPath: String? = null,
    val isDefault: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

@Entity(tableName = "chats", indices = [Index("updatedAt")])
@Serializable
data class ChatEntity(
    @PrimaryKey val id: String,
    /** One id for a normal chat, several for a group chat. */
    val characterIds: List<String>,
    val personaId: String? = null,
    val title: String = "",
    val providerConfigId: String? = null,
    val model: String? = null,
    val generationOverrides: GenerationOverrides? = null,
    val wallpaperOverride: WallpaperConfig? = null,
    val scenarioId: String? = null,
    /** Server id of the shared group chat when this group chat is shared with friends (null = local only). */
    val sharedGroupId: String? = null,
    /** Rolling summary of messages older than [summarizedUpToMessageId]. */
    val summaryText: String = "",
    val summarizedUpToMessageId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

@Entity(
    tableName = "messages",
    indices = [Index("chatId"), Index(value = ["chatId", "sortIndex"])],
    foreignKeys = [ForeignKey(entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["chatId"], onDelete = ForeignKey.CASCADE)],
)
@Serializable
data class MessageEntity(
    @PrimaryKey val id: String,
    val chatId: String,
    val role: MessageRole,
    /** Which character spoke (group chats); null for user and system-note messages. */
    val characterId: String? = null,
    val sortIndex: Long,
    /** Raw text per alternate, exactly as written (asterisks, quotes and all). Index 0 is the original. */
    val alternates: List<String>,
    val selectedAlternateIndex: Int = 0,
    /** Parallel to [alternates]. */
    val alternateMeta: List<AlternateMeta> = emptyList(),
    /** Display name of another member who wrote this USER message in a shared group chat (null = written by you). */
    val senderName: String? = null,
    /** Shared group chats: true once this message exists on the server (false = waiting in the outbox). */
    val synced: Boolean = false,
    /** Shared group chats: server sequence number (0 = not on the server yet). Used to poll for newer messages. */
    val sharedSeq: Long = 0,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
) {
    val selectedText: String get() = alternates.getOrElse(selectedAlternateIndex) { alternates.firstOrNull().orEmpty() }
    val selectedMeta: AlternateMeta get() = alternateMeta.getOrElse(selectedAlternateIndex) { AlternateMeta() }
}

@Entity(
    tableName = "pinned_memories",
    indices = [Index("chatId")],
    foreignKeys = [ForeignKey(entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["chatId"], onDelete = ForeignKey.CASCADE)],
)
@Serializable
data class PinnedMemoryEntity(
    @PrimaryKey val id: String,
    val chatId: String,
    val text: String,
    val sourceMessageId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

@Entity(tableName = "scenarios", indices = [Index("updatedAt")])
@Serializable
data class ScenarioEntity(
    @PrimaryKey val id: String,
    val title: String,
    val description: String = "",
    val characterId: String? = null,
    val milestones: List<Milestone> = emptyList(),
    val orderMode: ScenarioOrder = ScenarioOrder.STRICT,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

@Entity(
    tableName = "chat_scenario_state",
    indices = [Index(value = ["chatId"], unique = true)],
    foreignKeys = [ForeignKey(entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["chatId"], onDelete = ForeignKey.CASCADE)],
)
@Serializable
data class ChatScenarioStateEntity(
    @PrimaryKey val id: String,
    val chatId: String,
    val scenarioId: String,
    val progress: List<MilestoneProgress> = emptyList(),
    /** Replies since the last optional judge call. */
    val judgeCounter: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

@Entity(tableName = "provider_configs", indices = [Index("updatedAt")])
@Serializable
data class ProviderConfigEntity(
    @PrimaryKey val id: String,
    val type: ProviderType,
    val displayName: String,
    val baseUrl: String = "",
    val model: String = "",
    val generationSettings: GenerationSettings = GenerationSettings.RECOMMENDED,
    /** User-editable context limit for this provider/model; null = provider default. */
    val contextLength: Int? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

@Entity(tableName = "themes", indices = [Index("updatedAt")])
@Serializable
data class ThemeEntity(
    @PrimaryKey val id: String,
    val name: String,
    val config: ThemeConfig,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
)
