package com.olchat.app.data.repository

import com.olchat.app.data.db.AppDatabase
import com.olchat.app.data.db.ThemeEntity
import com.olchat.app.domain.model.ThemeConfig
import com.olchat.app.domain.theme.ThemeCodec
import com.olchat.app.domain.util.AppClock
import kotlinx.coroutines.flow.Flow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ThemeRepository @Inject constructor(private val db: AppDatabase, private val clock: AppClock) {
    fun observeAll(): Flow<List<ThemeEntity>> = db.themes().observeAll()
    suspend fun get(id: String?): ThemeEntity? = id?.let { db.themes().get(it) }
    suspend fun all(): List<ThemeEntity> = db.themes().getAll()
    fun newId(): String = UUID.randomUUID().toString()

    suspend fun save(existing: ThemeEntity?, name: String, config: ThemeConfig): ThemeEntity {
        val now = clock.now()
        val entity = ThemeEntity(
            id = existing?.id ?: newId(), name = name.trim().ifEmpty { "Custom theme" }, config = config,
            createdAt = existing?.createdAt ?: now, updatedAt = now, deleted = false,
        )
        db.themes().upsert(entity)
        return entity
    }

    suspend fun delete(id: String) {
        if (db.themes().get(id) == null) return
        db.themes().softDelete(id, clock.now())
    }

    suspend fun upsertAll(list: List<ThemeEntity>) = db.themes().upsertAll(list)

    fun export(entity: ThemeEntity): String = ThemeCodec.export(entity.name, entity.config)
    fun import(jsonText: String): Pair<String, ThemeConfig> = ThemeCodec.import(jsonText).let { it.name to it.config }
}
