package com.olchat.app.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.domain.model.AlternateMeta
import com.olchat.app.domain.model.GenerationOverrides
import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.model.Milestone
import com.olchat.app.domain.model.MilestoneProgress
import com.olchat.app.domain.model.ThemeConfig
import com.olchat.app.domain.model.WallpaperConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString

/** Room type converters: complex fields are stored as JSON text. */
class Converters {
    private inline fun <reified T> encode(value: T, serializer: KSerializer<T>): String = OLChatJson.encodeToString(serializer, value)
    private inline fun <reified T> decode(text: String, serializer: KSerializer<T>): T = OLChatJson.decodeFromString(serializer, text)

    @TypeConverter fun stringsToJson(v: List<String>): String = encode(v, ListSerializer(String.serializer()))
    @TypeConverter fun jsonToStrings(v: String): List<String> = runCatching { decode(v, ListSerializer(String.serializer())) }.getOrDefault(emptyList())

    @TypeConverter fun altMetaToJson(v: List<AlternateMeta>): String = encode(v, ListSerializer(AlternateMeta.serializer()))
    @TypeConverter fun jsonToAltMeta(v: String): List<AlternateMeta> = runCatching { decode(v, ListSerializer(AlternateMeta.serializer())) }.getOrDefault(emptyList())

    @TypeConverter fun milestonesToJson(v: List<Milestone>): String = encode(v, ListSerializer(Milestone.serializer()))
    @TypeConverter fun jsonToMilestones(v: String): List<Milestone> = runCatching { decode(v, ListSerializer(Milestone.serializer())) }.getOrDefault(emptyList())

    @TypeConverter fun progressToJson(v: List<MilestoneProgress>): String = encode(v, ListSerializer(MilestoneProgress.serializer()))
    @TypeConverter fun jsonToProgress(v: String): List<MilestoneProgress> = runCatching { decode(v, ListSerializer(MilestoneProgress.serializer())) }.getOrDefault(emptyList())

    @TypeConverter fun genSettingsToJson(v: GenerationSettings?): String? = v?.let { encode(it, GenerationSettings.serializer()) }
    @TypeConverter fun jsonToGenSettings(v: String?): GenerationSettings? = v?.let { runCatching { decode(it, GenerationSettings.serializer()) }.getOrNull() }

    @TypeConverter fun genOverridesToJson(v: GenerationOverrides?): String? = v?.let { encode(it, GenerationOverrides.serializer()) }
    @TypeConverter fun jsonToGenOverrides(v: String?): GenerationOverrides? = v?.let { runCatching { decode(it, GenerationOverrides.serializer()) }.getOrNull() }

    @TypeConverter fun wallpaperToJson(v: WallpaperConfig?): String? = v?.let { encode(it, WallpaperConfig.serializer()) }
    @TypeConverter fun jsonToWallpaper(v: String?): WallpaperConfig? = v?.let { runCatching { decode(it, WallpaperConfig.serializer()) }.getOrNull() }

    @TypeConverter fun themeToJson(v: ThemeConfig?): String? = v?.let { encode(it, ThemeConfig.serializer()) }
    @TypeConverter fun jsonToTheme(v: String?): ThemeConfig? = v?.let { runCatching { decode(it, ThemeConfig.serializer()) }.getOrNull() }
}

@Dao
interface CharacterDao {
    @Query("SELECT * FROM characters WHERE deleted = 0 ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<CharacterEntity>>

    @Query("SELECT * FROM characters WHERE id = :id")
    fun observe(id: String): Flow<CharacterEntity?>

    @Query("SELECT * FROM characters WHERE id = :id")
    suspend fun get(id: String): CharacterEntity?

    @Query("SELECT * FROM characters WHERE deleted = 0")
    suspend fun getActive(): List<CharacterEntity>

    @Query("SELECT * FROM characters")
    suspend fun getAll(): List<CharacterEntity>

    @Query("SELECT COUNT(*) FROM characters WHERE deleted = 0")
    suspend fun count(): Int

    @Upsert suspend fun upsert(character: CharacterEntity)
    @Upsert suspend fun upsertAll(characters: List<CharacterEntity>)

    @Query("UPDATE characters SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)
}

@Dao
interface PersonaDao {
    @Query("SELECT * FROM personas WHERE deleted = 0 ORDER BY isDefault DESC, name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<PersonaEntity>>

    @Query("SELECT * FROM personas WHERE id = :id")
    suspend fun get(id: String): PersonaEntity?

    @Query("SELECT * FROM personas WHERE deleted = 0 AND isDefault = 1 LIMIT 1")
    suspend fun getDefault(): PersonaEntity?

    @Query("SELECT * FROM personas WHERE deleted = 0 ORDER BY isDefault DESC, createdAt ASC LIMIT 1")
    suspend fun getPreferred(): PersonaEntity?

    @Query("SELECT * FROM personas")
    suspend fun getAll(): List<PersonaEntity>

    @Upsert suspend fun upsert(persona: PersonaEntity)
    @Upsert suspend fun upsertAll(personas: List<PersonaEntity>)

    @Query("UPDATE personas SET isDefault = 0 WHERE deleted = 0")
    suspend fun clearDefault()

    @Query("UPDATE personas SET isDefault = 1, updatedAt = :now WHERE id = :id")
    suspend fun markDefault(id: String, now: Long)

    @Transaction
    suspend fun setDefault(id: String, now: Long) {
        clearDefault()
        markDefault(id, now)
    }

    @Query("UPDATE personas SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chats WHERE deleted = 0 ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ChatEntity>>

    @Query("SELECT * FROM chats WHERE id = :id")
    fun observe(id: String): Flow<ChatEntity?>

    @Query("SELECT * FROM chats WHERE id = :id")
    suspend fun get(id: String): ChatEntity?

    @Query("SELECT * FROM chats")
    suspend fun getAll(): List<ChatEntity>

    @Query("SELECT COUNT(*) FROM chats WHERE deleted = 0")
    suspend fun count(): Int

    @Upsert suspend fun upsert(chat: ChatEntity)
    @Upsert suspend fun upsertAll(chats: List<ChatEntity>)

    @Query("UPDATE chats SET updatedAt = :now WHERE id = :id")
    suspend fun touch(id: String, now: Long)

    @Query("UPDATE chats SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)

    @Query("UPDATE chats SET scenarioId = :scenarioId, updatedAt = :now WHERE id = :chatId")
    suspend fun setScenario(chatId: String, scenarioId: String?, now: Long)

    @Query("UPDATE chats SET scenarioId = NULL, updatedAt = :now WHERE scenarioId = :scenarioId")
    suspend fun detachScenario(scenarioId: String, now: Long)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE chatId = :chatId AND deleted = 0 ORDER BY sortIndex ASC")
    fun observeByChat(chatId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND deleted = 0 ORDER BY sortIndex ASC")
    suspend fun getActiveByChat(chatId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND deleted = 0 ORDER BY sortIndex DESC LIMIT 1")
    fun observeLastMessage(chatId: String): Flow<MessageEntity?>

    @Query("SELECT * FROM messages")
    suspend fun getAll(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun get(id: String): MessageEntity?

    @Query("SELECT COALESCE(MAX(sortIndex), 0) FROM messages WHERE chatId = :chatId")
    suspend fun maxSortIndex(chatId: String): Long

    @Query("SELECT COUNT(*) FROM messages WHERE chatId = :chatId AND deleted = 0")
    suspend fun countActive(chatId: String): Int

    @Upsert suspend fun upsert(message: MessageEntity)
    @Upsert suspend fun upsertAll(messages: List<MessageEntity>)

    @Query("UPDATE messages SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)

    @Query("UPDATE messages SET deleted = 1, updatedAt = :now WHERE chatId = :chatId AND sortIndex > :afterSortIndex AND deleted = 0")
    suspend fun softDeleteAfter(chatId: String, afterSortIndex: Long, now: Long)

    @Query("UPDATE messages SET deleted = 1, updatedAt = :now WHERE chatId = :chatId AND deleted = 0")
    suspend fun softDeleteByChat(chatId: String, now: Long)
}

@Dao
interface PinnedMemoryDao {
    @Query("SELECT * FROM pinned_memories WHERE chatId = :chatId AND deleted = 0 ORDER BY createdAt ASC")
    fun observeByChat(chatId: String): Flow<List<PinnedMemoryEntity>>

    @Query("SELECT * FROM pinned_memories")
    suspend fun getAll(): List<PinnedMemoryEntity>

    @Upsert suspend fun upsert(memory: PinnedMemoryEntity)
    @Upsert suspend fun upsertAll(memories: List<PinnedMemoryEntity>)

    @Query("UPDATE pinned_memories SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)
}

@Dao
interface ScenarioDao {
    @Query("SELECT * FROM scenarios WHERE deleted = 0 ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ScenarioEntity>>

    @Query("SELECT * FROM scenarios WHERE id = :id")
    fun observe(id: String): Flow<ScenarioEntity?>

    @Query("SELECT * FROM scenarios WHERE id = :id")
    suspend fun get(id: String): ScenarioEntity?

    @Query("SELECT * FROM scenarios")
    suspend fun getAll(): List<ScenarioEntity>

    @Upsert suspend fun upsert(scenario: ScenarioEntity)
    @Upsert suspend fun upsertAll(scenarios: List<ScenarioEntity>)

    @Query("UPDATE scenarios SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)
}

@Dao
interface ChatScenarioStateDao {
    @Query("SELECT * FROM chat_scenario_state WHERE chatId = :chatId AND deleted = 0 LIMIT 1")
    fun observeByChat(chatId: String): Flow<ChatScenarioStateEntity?>

    @Query("SELECT * FROM chat_scenario_state WHERE chatId = :chatId AND deleted = 0 LIMIT 1")
    suspend fun getByChat(chatId: String): ChatScenarioStateEntity?

    @Query("SELECT * FROM chat_scenario_state")
    suspend fun getAll(): List<ChatScenarioStateEntity>

    @Upsert suspend fun upsert(state: ChatScenarioStateEntity)
    @Upsert suspend fun upsertAll(states: List<ChatScenarioStateEntity>)

    @Query("UPDATE chat_scenario_state SET deleted = 1, updatedAt = :now WHERE chatId = :chatId")
    suspend fun softDeleteByChat(chatId: String, now: Long)

    @Query("UPDATE chat_scenario_state SET deleted = 1, updatedAt = :now WHERE scenarioId = :scenarioId")
    suspend fun softDeleteByScenario(scenarioId: String, now: Long)
}

@Dao
interface ProviderConfigDao {
    @Query("SELECT * FROM provider_configs WHERE deleted = 0 ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<ProviderConfigEntity>>

    @Query("SELECT * FROM provider_configs WHERE id = :id")
    fun observe(id: String): Flow<ProviderConfigEntity?>

    @Query("SELECT * FROM provider_configs WHERE id = :id")
    suspend fun get(id: String): ProviderConfigEntity?

    @Query("SELECT * FROM provider_configs")
    suspend fun getAll(): List<ProviderConfigEntity>

    @Upsert suspend fun upsert(config: ProviderConfigEntity)
    @Upsert suspend fun upsertAll(configs: List<ProviderConfigEntity>)

    @Query("UPDATE provider_configs SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)
}

@Dao
interface ThemeDao {
    @Query("SELECT * FROM themes WHERE deleted = 0 ORDER BY name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<ThemeEntity>>

    @Query("SELECT * FROM themes WHERE id = :id")
    fun observe(id: String): Flow<ThemeEntity?>

    @Query("SELECT * FROM themes WHERE id = :id")
    suspend fun get(id: String): ThemeEntity?

    @Query("SELECT * FROM themes")
    suspend fun getAll(): List<ThemeEntity>

    @Upsert suspend fun upsert(theme: ThemeEntity)
    @Upsert suspend fun upsertAll(themes: List<ThemeEntity>)

    @Query("UPDATE themes SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)
}

@Database(
    entities = [
        CharacterEntity::class, PersonaEntity::class, ChatEntity::class, MessageEntity::class, PinnedMemoryEntity::class,
        ScenarioEntity::class, ChatScenarioStateEntity::class, ProviderConfigEntity::class, ThemeEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun characters(): CharacterDao
    abstract fun personas(): PersonaDao
    abstract fun chats(): ChatDao
    abstract fun messages(): MessageDao
    abstract fun pinnedMemories(): PinnedMemoryDao
    abstract fun scenarios(): ScenarioDao
    abstract fun chatScenarioStates(): ChatScenarioStateDao
    abstract fun providerConfigs(): ProviderConfigDao
    abstract fun themes(): ThemeDao

    companion object {
        const val NAME = "olchat.db"
    }
}
