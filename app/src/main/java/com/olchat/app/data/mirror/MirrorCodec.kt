package com.olchat.app.data.mirror

import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.CharacterSourceType
import com.olchat.app.data.db.CharacterVisibility
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.ChatScenarioStateEntity
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.PersonaEntity
import com.olchat.app.data.db.PinnedMemoryEntity
import com.olchat.app.data.db.ProviderConfigEntity
import com.olchat.app.data.db.ScenarioEntity
import com.olchat.app.data.db.ThemeEntity
import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.domain.card.CardContent
import com.olchat.app.domain.card.CharacterCardCodec
import com.olchat.app.domain.model.GenerationOverrides
import com.olchat.app.domain.model.WallpaperConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

const val MIRROR_SCHEMA_VERSION = 1
private const val MANIFEST_PATH = "manifest.json"
private val MANAGED_DIRS = listOf("characters", "chats", "personas", "scenarios", "themes", "providers")

/** Minimal folder abstraction: the real implementation uses the Storage Access Framework; tests use memory. */
interface FolderFs {
    fun read(path: String): ByteArray?
    /** Writes atomically: temp file first, then replace/rename. */
    fun write(path: String, bytes: ByteArray)
    fun delete(path: String)
    /** File names directly inside [dir] (not recursive). */
    fun list(dir: String): List<String>
    fun exists(path: String): Boolean
    fun size(path: String): Long
    fun totalSize(): Long
}

@Serializable
data class MirrorCounts(val characters: Int = 0, val chats: Int = 0, val personas: Int = 0, val scenarios: Int = 0, val themes: Int = 0, val providers: Int = 0)

@Serializable
data class MirrorManifest(val schemaVersion: Int = MIRROR_SCHEMA_VERSION, val app: String = "OLChat", val exportedAt: Long = 0, val counts: MirrorCounts = MirrorCounts())

/** OLChat-only character data that is not part of the portable Card V2 payload. */
@Serializable
data class CharacterMirrorMeta(
    val avatarFile: String? = null,
    val favorite: Boolean = false,
    val visibility: CharacterVisibility = CharacterVisibility.PRIVATE,
    val providerConfigId: String? = null,
    val model: String? = null,
    val generationOverrides: GenerationOverrides? = null,
    val wallpaperOverride: WallpaperConfig? = null,
    val creatorId: String? = null,
    val creatorName: String? = null,
    val sourceType: CharacterSourceType = CharacterSourceType.LOCAL,
    val sourceUrl: String? = null,
    val attribution: String? = null,
    val remixOfId: String? = null,
)

@Serializable
data class CharacterFile(
    val schemaVersion: Int = MIRROR_SCHEMA_VERSION,
    val id: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
    val card: JsonObject,
    val meta: CharacterMirrorMeta = CharacterMirrorMeta(),
)

@Serializable
data class PersonaFile(val schemaVersion: Int = MIRROR_SCHEMA_VERSION, val persona: PersonaEntity, val avatarFile: String? = null)

@Serializable
data class ChatFile(
    val schemaVersion: Int = MIRROR_SCHEMA_VERSION,
    val chat: ChatEntity,
    val messages: List<MessageEntity> = emptyList(),
    val pinned: List<PinnedMemoryEntity> = emptyList(),
    val scenarioState: ChatScenarioStateEntity? = null,
)

@Serializable data class ScenarioFile(val schemaVersion: Int = MIRROR_SCHEMA_VERSION, val scenario: ScenarioEntity)
@Serializable data class ThemeFile(val schemaVersion: Int = MIRROR_SCHEMA_VERSION, val theme: ThemeEntity)
/** Provider configuration WITHOUT the API key (keys are never stored in this file or anywhere in the folder). */
@Serializable data class ProviderFile(val schemaVersion: Int = MIRROR_SCHEMA_VERSION, val config: ProviderConfigEntity)
@Serializable data class SettingsFile(val schemaVersion: Int = MIRROR_SCHEMA_VERSION, val settings: AppSettings)

data class MirrorSnapshot(
    val characters: List<CharacterFile>,
    val characterAvatars: Map<String, ByteArray>,
    val chats: List<ChatFile>,
    val personas: List<PersonaFile>,
    val personaAvatars: Map<String, ByteArray>,
    val scenarios: List<ScenarioEntity>,
    val themes: List<ThemeEntity>,
    val providers: List<ProviderConfigEntity>,
    val settings: AppSettings,
    val exportedAt: Long,
)

data class SkippedFile(val path: String, val reason: String)

data class MirrorScan(
    val manifest: MirrorManifest? = null,
    val characters: List<CharacterFile> = emptyList(),
    val characterAvatars: Map<String, ByteArray> = emptyMap(),
    val chats: List<ChatFile> = emptyList(),
    val personas: List<PersonaFile> = emptyList(),
    val personaAvatars: Map<String, ByteArray> = emptyMap(),
    val scenarios: List<ScenarioEntity> = emptyList(),
    val themes: List<ThemeEntity> = emptyList(),
    val providers: List<ProviderConfigEntity> = emptyList(),
    val settings: AppSettings? = null,
    val skipped: List<SkippedFile> = emptyList(),
) {
    val hasData: Boolean get() = characters.isNotEmpty() || chats.isNotEmpty() || personas.isNotEmpty() || scenarios.isNotEmpty() || themes.isNotEmpty() || providers.isNotEmpty() || settings != null
    val itemCount: Int get() = characters.size + chats.size + personas.size + scenarios.size + themes.size + providers.size
}

data class BackupReport(val manifest: MirrorManifest, val filesWritten: Int, val filesRemoved: Int)

private fun characterCard(c: CharacterEntity): CardContent = CardContent(
    name = c.name, tagline = c.tagline, description = c.description, personality = c.personality, scenarioText = c.scenarioText,
    greeting = c.greeting, exampleDialogue = c.exampleDialogue, pronouns = c.pronouns, tags = c.tags, category = c.category,
    language = c.language, voiceId = c.voiceId, ttsProvider = c.ttsProvider, formatRuleEnabled = c.formatRuleEnabled,
    creator = c.creatorName.orEmpty(), creatorNotes = c.attribution.orEmpty(),
)

fun CharacterEntity.toMirrorFile(avatarFile: String?): CharacterFile = CharacterFile(
    id = id, createdAt = createdAt, updatedAt = updatedAt, deleted = deleted,
    card = OLChatJson.parseToJsonElement(CharacterCardCodec.encode(characterCard(this))).let { it as JsonObject },
    meta = CharacterMirrorMeta(
        avatarFile = avatarFile, favorite = isFavorite, visibility = visibility, providerConfigId = defaultProviderConfigId, model = model,
        generationOverrides = generationOverrides, wallpaperOverride = wallpaperOverride, creatorId = creatorId, creatorName = creatorName,
        sourceType = sourceType, sourceUrl = sourceUrl, attribution = attribution, remixOfId = remixOfId,
    ),
)

/** Rebuilds the character from the Card V2 payload plus OLChat metadata. [avatarPath] is the restored avatar file path, if any. */
fun CharacterFile.toEntity(avatarPath: String?): CharacterEntity {
    val c = CharacterCardCodec.decode(card.toString())
    return CharacterEntity(
        id = id, name = c.name, tagline = c.tagline, description = c.description, personality = c.personality, scenarioText = c.scenarioText,
        greeting = c.greeting, exampleDialogue = c.exampleDialogue, avatarPath = avatarPath, pronouns = c.pronouns, tags = c.tags,
        category = c.category, language = c.language, visibility = meta.visibility, voiceId = c.voiceId, ttsProvider = c.ttsProvider,
        defaultProviderConfigId = meta.providerConfigId, model = meta.model, generationOverrides = meta.generationOverrides,
        formatRuleEnabled = c.formatRuleEnabled, creatorId = meta.creatorId, creatorName = meta.creatorName ?: c.creator.takeIf { it.isNotBlank() },
        sourceType = meta.sourceType, sourceUrl = meta.sourceUrl, attribution = meta.attribution ?: c.creatorNotes.takeIf { it.isNotBlank() },
        remixOfId = meta.remixOfId, isFavorite = meta.favorite, wallpaperOverride = meta.wallpaperOverride,
        createdAt = createdAt, updatedAt = updatedAt, deleted = deleted,
    )
}

/**
 * Versioned folder mirror (section 8): one small JSON file per character, chat, persona, scenario, theme and
 * provider config, plus avatar images, settings.json and a manifest. Writes are atomic (temp file -> replace)
 * and debounced by the caller. The format has no field for API keys, tokens or passwords.
 */
class MirrorWriter(private val fs: FolderFs, private val json: Json = OLChatJson) {

    private fun encode(s: kotlinx.serialization.KSerializer<*>, v: Any): ByteArray = json.encodeToString(s as kotlinx.serialization.SerializationStrategy<Any>, v).toByteArray(Charsets.UTF_8)

    fun backup(snapshot: MirrorSnapshot): BackupReport {
        val files = LinkedHashMap<String, ByteArray>()
        snapshot.characters.forEach { files["characters/${it.id}.json"] = encode(CharacterFile.serializer(), it) }
        snapshot.characterAvatars.forEach { (path, bytes) -> files[path] = bytes }
        snapshot.chats.forEach { files["chats/${it.chat.id}.json"] = encode(ChatFile.serializer(), it) }
        snapshot.personas.forEach { files["personas/${it.persona.id}.json"] = encode(PersonaFile.serializer(), it) }
        snapshot.personaAvatars.forEach { (path, bytes) -> files[path] = bytes }
        snapshot.scenarios.forEach { files["scenarios/${it.id}.json"] = encode(ScenarioFile.serializer(), ScenarioFile(scenario = it)) }
        snapshot.themes.forEach { files["themes/${it.id}.json"] = encode(ThemeFile.serializer(), ThemeFile(theme = it)) }
        snapshot.providers.forEach { files["providers/${it.id}.json"] = encode(ProviderFile.serializer(), ProviderFile(config = it)) }
        files["settings.json"] = encode(SettingsFile.serializer(), SettingsFile(settings = snapshot.settings.copy(mirrorFolderUri = null, folderPromptDismissed = true)))

        var written = 0
        var removed = 0
        val existing = LinkedHashSet<String>()
        MANAGED_DIRS.forEach { dir -> fs.list(dir).forEach { name -> existing.add("$dir/$name") } }
        if (fs.exists("settings.json")) existing.add("settings.json")
        // delete files that no longer belong to the snapshot
        existing.filter { it !in files }.forEach { path -> fs.delete(path); removed++ }
        // write only changed files (small writes; debounced by callers)
        for ((path, bytes) in files) {
            val old = fs.read(path)
            if (old == null || !old.contentEquals(bytes)) { fs.write(path, bytes); written++ }
        }
        val manifest = MirrorManifest(
            exportedAt = snapshot.exportedAt,
            counts = MirrorCounts(
                characters = snapshot.characters.size, chats = snapshot.chats.size, personas = snapshot.personas.size,
                scenarios = snapshot.scenarios.size, themes = snapshot.themes.size, providers = snapshot.providers.size,
            ),
        )
        fs.write(MANIFEST_PATH, encode(MirrorManifest.serializer(), manifest)) // manifest last: it only advertises a completed backup
        return BackupReport(manifest, written, removed)
    }

    fun scan(): MirrorScan {
        val skipped = ArrayList<SkippedFile>()
        var manifest: MirrorManifest? = null
        fs.read(MANIFEST_PATH)?.let { bytes ->
            try {
                val m = json.decodeFromString(MirrorManifest.serializer(), String(bytes, Charsets.UTF_8))
                if (m.schemaVersion > MIRROR_SCHEMA_VERSION) skipped.add(SkippedFile(MANIFEST_PATH, "Written by a newer OLChat version (schema ${m.schemaVersion}).")) else manifest = m
            } catch (e: Exception) {
                skipped.add(SkippedFile(MANIFEST_PATH, "Corrupt manifest."))
            }
        }

        fun <T> readDir(dir: String, ext: String, serializer: kotlinx.serialization.KSerializer<T>, version: (T) -> Int): List<T> {
            val out = ArrayList<T>()
            fs.list(dir).filter { it.endsWith(ext) }.sorted().forEach { name ->
                val path = "$dir/$name"
                try {
                    val raw = String(fs.read(path) ?: return@forEach, Charsets.UTF_8)
                    // Check the schema version before full decoding so a newer file is reported as "newer", not "corrupt",
                    // even when it uses fields this version doesn't know yet.
                    val declared = runCatching { (json.parseToJsonElement(raw) as? JsonObject)?.get("schemaVersion")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() } }.getOrNull()
                    if (declared != null && declared > MIRROR_SCHEMA_VERSION) {
                        skipped.add(SkippedFile(path, "Written by a newer OLChat version (schema $declared)."))
                    } else {
                        val t = json.decodeFromString(serializer, raw)
                        if (version(t) > MIRROR_SCHEMA_VERSION) skipped.add(SkippedFile(path, "Written by a newer OLChat version.")) else out.add(t)
                    }
                } catch (e: Exception) {
                    skipped.add(SkippedFile(path, "Corrupt or unreadable file."))
                }
            }
            return out
        }

        val characters = readDir("characters", ".json", CharacterFile.serializer()) { it.schemaVersion }
        val characterAvatars = HashMap<String, ByteArray>()
        characters.forEach { c -> c.meta.avatarFile?.let { p -> fs.read(p)?.let { characterAvatars[p] = it } } }
        val chats = readDir("chats", ".json", ChatFile.serializer()) { it.schemaVersion }
        val personas = readDir("personas", ".json", PersonaFile.serializer()) { it.schemaVersion }
        val personaAvatars = HashMap<String, ByteArray>()
        personas.forEach { p -> p.avatarFile?.let { path -> fs.read(path)?.let { personaAvatars[path] = it } } }
        val scenarios = readDir("scenarios", ".json", ScenarioFile.serializer()) { it.schemaVersion }.map { it.scenario }
        val themes = readDir("themes", ".json", ThemeFile.serializer()) { it.schemaVersion }.map { it.theme }
        val providers = readDir("providers", ".json", ProviderFile.serializer()) { it.schemaVersion }.map { it.config }
        var settings: AppSettings? = null
        fs.read("settings.json")?.let { bytes ->
            try {
                val raw = String(bytes, Charsets.UTF_8)
                val declared = runCatching { (json.parseToJsonElement(raw) as? JsonObject)?.get("schemaVersion")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() } }.getOrNull()
                if ((declared ?: 0) > MIRROR_SCHEMA_VERSION) skipped.add(SkippedFile("settings.json", "Written by a newer OLChat version (schema $declared)."))
                else settings = json.decodeFromString(SettingsFile.serializer(), raw).settings
            } catch (e: Exception) {
                skipped.add(SkippedFile("settings.json", "Corrupt settings file."))
            }
        }
        return MirrorScan(manifest, characters, characterAvatars, chats, personas, personaAvatars, scenarios, themes, providers, settings, skipped)
    }

    /** Deletes mirrored data. [onlyChats] removes just the chats folder. */
    fun deleteSavedData(onlyChats: Boolean) {
        val dirs = if (onlyChats) listOf("chats") else MANAGED_DIRS
        dirs.forEach { dir -> fs.list(dir).forEach { name -> fs.delete("$dir/$name") } }
        fs.delete(MANIFEST_PATH)
        if (!onlyChats) fs.delete("settings.json")
    }
}

enum class RestoreMode { MERGE, REPLACE }
enum class RestoreOffer { NONE, RESTORE, MERGE_OR_REPLACE }

object RestorePlanner {
    /** Launch/folder-pick logic: empty database + folder data -> offer restore; data on both sides -> ask merge/replace/cancel. */
    fun decide(databaseHasData: Boolean, folderHasData: Boolean): RestoreOffer = when {
        !folderHasData -> RestoreOffer.NONE
        !databaseHasData -> RestoreOffer.RESTORE
        else -> RestoreOffer.MERGE_OR_REPLACE
    }
}

object MirrorMerger {
    /** Last-write-wins per id using updatedAt; tombstones travel like any other row. Ties keep the local row. */
    fun <T> merge(local: List<T>, remote: List<T>, id: (T) -> String, updatedAt: (T) -> Long): List<T> {
        val byId = LinkedHashMap<String, T>()
        local.forEach { byId[id(it)] = it }
        remote.forEach { r ->
            val existing = byId[id(r)]
            if (existing == null || updatedAt(r) > updatedAt(existing)) byId[id(r)] = r
        }
        return byId.values.toList()
    }
}
