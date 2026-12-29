package com.olchat.app.data.repository

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.olchat.app.data.db.AppDatabase
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.CharacterSourceType
import com.olchat.app.data.db.CharacterVisibility
import com.olchat.app.data.db.PersonaEntity
import com.olchat.app.data.storage.FileStore
import com.olchat.app.di.IoDispatcher
import com.olchat.app.domain.card.CardContent
import com.olchat.app.domain.card.CardFormatException
import com.olchat.app.domain.card.CharacterCardCodec
import com.olchat.app.domain.format.StyleCheck
import com.olchat.app.domain.format.StyleHint
import com.olchat.app.domain.util.AppClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.absoluteValue

data class CardImportResult(val character: CharacterEntity, val hints: List<StyleHint>)

@Singleton
class CharacterRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: AppClock,
    private val files: FileStore,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    fun observeAll(): Flow<List<CharacterEntity>> = db.characters().observeAll()
    fun observe(id: String): Flow<CharacterEntity?> = db.characters().observe(id)
    suspend fun get(id: String): CharacterEntity? = db.characters().get(id)
    suspend fun active(): List<CharacterEntity> = db.characters().getActive()
    suspend fun all(): List<CharacterEntity> = db.characters().getAll()
    fun newId(): String = UUID.randomUUID().toString()

    suspend fun save(entity: CharacterEntity): CharacterEntity {
        val now = clock.now()
        val existing = db.characters().get(entity.id)
        val saved = entity.copy(
            createdAt = existing?.createdAt ?: entity.createdAt.takeIf { it > 0 } ?: now,
            updatedAt = now,
            deleted = false,
        ).let { if (it.name.isBlank()) it.copy(name = "Unnamed") else it }
        db.characters().upsert(saved)
        return saved
    }

    /** Records (or clears) the server id of this character's published public copy. */
    suspend fun setServerId(id: String, serverId: String?) {
        val c = db.characters().get(id) ?: return
        db.characters().upsert(c.copy(serverId = serverId))
    }

    suspend fun setFavorite(id: String, favorite: Boolean) {
        val c = db.characters().get(id) ?: return
        save(c.copy(isFavorite = favorite))
    }

    suspend fun delete(id: String) {
        val c = db.characters().get(id) ?: return
        db.characters().softDelete(id, clock.now())
        files.deleteFile(c.avatarPath)
    }

    suspend fun duplicate(id: String, remix: Boolean): CharacterEntity? {
        val source = db.characters().get(id) ?: return null
        val now = clock.now()
        val copy = source.copy(
            id = newId(),
            name = if (remix) "${source.name} (remix)" else "${source.name} (copy)",
            avatarPath = files.copyLocal(source.avatarPath, FileStore.Kind.AVATAR),
            isFavorite = false,
            creatorName = if (remix) null else source.creatorName,
            creatorId = if (remix) null else source.creatorId,
            remixOfId = if (remix) source.id else source.remixOfId,
            attribution = if (remix) "Remix of ${source.creatorName?.takeIf { it.isNotBlank() } ?: source.name}" else source.attribution,
            sourceUrl = if (remix) source.sourceUrl else source.sourceUrl,
            createdAt = now,
            updatedAt = now,
            deleted = false,
        )
        db.characters().upsert(copy)
        return copy
    }

    /** Imports a Character Card V2 from JSON or PNG bytes; keeps source/attribution and returns style hints. */
    suspend fun importCard(rawBytes: ByteArray, sourceUrl: String? = null): CardImportResult {
        val png = CharacterCardCodec.isPng(rawBytes)
        val jsonText = if (png) {
            CharacterCardCodec.extractCharaChunk(rawBytes) ?: throw CardFormatException("This PNG doesn't contain a Character Card (no \"chara\" text chunk).")
        } else {
            String(rawBytes, Charsets.UTF_8)
        }
        val c = CharacterCardCodec.decode(jsonText)
        val now = clock.now()
        val avatarPath = if (png) files.saveAvatarBytes(rawBytes) else null
        val entity = CharacterEntity(
            id = newId(), name = c.name, tagline = c.tagline, description = c.description, personality = c.personality,
            scenarioText = c.scenarioText, greeting = c.greeting, exampleDialogue = c.exampleDialogue, avatarPath = avatarPath,
            pronouns = c.pronouns, tags = c.tags, category = c.category, language = c.language,
            visibility = CharacterVisibility.PRIVATE, voiceId = c.voiceId, ttsProvider = c.ttsProvider,
            formatRuleEnabled = c.formatRuleEnabled, creatorName = c.creator.takeIf { it.isNotBlank() },
            sourceType = CharacterSourceType.IMPORTED, sourceUrl = sourceUrl, attribution = c.creatorNotes.takeIf { it.isNotBlank() },
            createdAt = now, updatedAt = now,
        )
        db.characters().upsert(entity)
        val hints = StyleCheck.check(listOf(c.greeting, c.exampleDialogue).filter { it.isNotBlank() }.joinToString("\n\n"))
        return CardImportResult(entity, hints)
    }

    fun cardContent(c: CharacterEntity): CardContent = CardContent(
        name = c.name, tagline = c.tagline, description = c.description, personality = c.personality, scenarioText = c.scenarioText,
        greeting = c.greeting, exampleDialogue = c.exampleDialogue, pronouns = c.pronouns, tags = c.tags, category = c.category,
        language = c.language, voiceId = c.voiceId, ttsProvider = c.ttsProvider, formatRuleEnabled = c.formatRuleEnabled,
        creator = c.creatorName.orEmpty(), creatorNotes = c.attribution.orEmpty(),
    )

    suspend fun exportJson(id: String): String? = db.characters().get(id)?.let { CharacterCardCodec.encode(cardContent(it)) }

    /** Character Card V2 PNG: avatar (or a generated placeholder) with the card JSON in a tEXt "chara" chunk. */
    suspend fun exportPng(id: String): ByteArray? = withContext(io) {
        val c = db.characters().get(id) ?: return@withContext null
        val jsonText = CharacterCardCodec.encode(cardContent(c))
        val base = avatarPng(c) ?: placeholderPng(c.name)
        CharacterCardCodec.embedInPng(base, jsonText)
    }

    private fun avatarPng(c: CharacterEntity): ByteArray? {
        val path = c.avatarPath ?: return null
        val bmp = runCatching { BitmapFactory.decodeFile(path) }.getOrNull() ?: return null
        return ByteArrayOutputStream().use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out); out.toByteArray() }
    }

    private fun placeholderPng(name: String): ByteArray {
        val w = 512; val h = 768
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val hue = (name.hashCode().absoluteValue % 360).toFloat()
        val top = Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.55f))
        val bottom = Color.HSVToColor(floatArrayOf((hue + 40f) % 360f, 0.65f, 0.35f))
        val paint = Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 0f, h.toFloat(), top, bottom, android.graphics.Shader.TileMode.CLAMP) }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        val letter = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        val text = Paint().apply { color = Color.WHITE; textSize = 240f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textAlign = Paint.Align.CENTER }
        canvas.drawText(letter, w / 2f, h / 2f + 85f, text)
        return ByteArrayOutputStream().use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out); out.toByteArray() }
    }

    suspend fun upsertAll(list: List<CharacterEntity>) = db.characters().upsertAll(list)
}

@Singleton
class PersonaRepository @Inject constructor(private val db: AppDatabase, private val clock: AppClock, private val files: FileStore) {
    fun observeAll(): Flow<List<PersonaEntity>> = db.personas().observeAll()
    suspend fun get(id: String?): PersonaEntity? = id?.let { db.personas().get(it) }
    suspend fun preferred(): PersonaEntity? = db.personas().getPreferred()
    suspend fun all(): List<PersonaEntity> = db.personas().getAll()
    fun newId(): String = UUID.randomUUID().toString()

    suspend fun save(existing: PersonaEntity?, name: String, description: String, avatarPath: String?, isDefault: Boolean): PersonaEntity {
        val now = clock.now()
        val entity = PersonaEntity(
            id = existing?.id ?: newId(), name = name.ifBlank { "Persona" }, description = description, avatarPath = avatarPath,
            isDefault = isDefault || (existing == null && db.personas().getDefault() == null),
            createdAt = existing?.createdAt ?: now, updatedAt = now, deleted = false,
        )
        db.personas().upsert(entity)
        if (entity.isDefault) db.personas().setDefault(entity.id, now)
        return entity
    }

    suspend fun setDefault(id: String) = db.personas().setDefault(id, clock.now())

    suspend fun delete(id: String) {
        val p = db.personas().get(id) ?: return
        db.personas().softDelete(id, clock.now())
        files.deleteFile(p.avatarPath)
        if (p.isDefault) db.personas().getPreferred()?.let { db.personas().setDefault(it.id, clock.now()) }
    }

    suspend fun upsertAll(list: List<PersonaEntity>) = db.personas().upsertAll(list)
}
