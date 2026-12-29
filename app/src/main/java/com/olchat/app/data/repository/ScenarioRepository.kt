package com.olchat.app.data.repository

import com.olchat.app.data.db.AppDatabase
import com.olchat.app.data.db.ChatScenarioStateEntity
import com.olchat.app.data.db.ScenarioEntity
import com.olchat.app.domain.model.Milestone
import com.olchat.app.domain.model.MilestoneProgress
import com.olchat.app.domain.model.ScenarioOrder
import com.olchat.app.domain.scenario.ScenarioStateMachine
import com.olchat.app.domain.util.AppClock
import kotlinx.coroutines.flow.Flow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ScenarioRepository @Inject constructor(private val db: AppDatabase, private val clock: AppClock) {

    fun observeAll(): Flow<List<ScenarioEntity>> = db.scenarios().observeAll()
    fun observe(id: String): Flow<ScenarioEntity?> = db.scenarios().observe(id)
    suspend fun get(id: String?): ScenarioEntity? = id?.let { db.scenarios().get(it) }
    suspend fun all(): List<ScenarioEntity> = db.scenarios().getAll()
    fun newId(): String = UUID.randomUUID().toString()
    fun newMilestoneId(): String = UUID.randomUUID().toString()

    suspend fun save(existing: ScenarioEntity?, title: String, description: String, characterId: String?, milestones: List<Milestone>, orderMode: ScenarioOrder): ScenarioEntity {
        val now = clock.now()
        val clean = milestones.map { it.copy(title = it.title.trim().ifEmpty { "Untitled beat" }, whatMustHappen = it.whatMustHappen.trim(), notes = it.notes.trim()) }
        val entity = ScenarioEntity(
            id = existing?.id ?: newId(), title = title.trim().ifEmpty { "Untitled scenario" }, description = description.trim(),
            characterId = characterId, milestones = clean, orderMode = orderMode,
            createdAt = existing?.createdAt ?: now, updatedAt = now, deleted = false,
        )
        db.scenarios().upsert(entity)
        // Keep lives of attached chats consistent when beats are removed or reordered.
        db.chatScenarioStates().getAll().filter { it.scenarioId == entity.id && !it.deleted }.forEach { state ->
            val next = ScenarioStateMachine.onMilestoneDeleted(state.progress, clean.map { it.id })
            if (next != state.progress) db.chatScenarioStates().upsert(state.copy(progress = next, updatedAt = now))
        }
        return entity
    }

    suspend fun delete(id: String) {
        val now = clock.now()
        db.scenarios().softDelete(id, now)
        db.chatScenarioStates().softDeleteByScenario(id, now)
        db.chats().detachScenario(id, now)
    }

    /** Attaches a scenario to a chat (fresh progress) or detaches it when [scenarioId] is null. */
    suspend fun attach(chatId: String, scenarioId: String?) {
        val now = clock.now()
        db.chats().setScenario(chatId, scenarioId, now)
        db.chatScenarioStates().softDeleteByChat(chatId, now)
        if (scenarioId != null) {
            val scenario = db.scenarios().get(scenarioId) ?: return
            db.chatScenarioStates().upsert(
                ChatScenarioStateEntity(
                    id = newId(), chatId = chatId, scenarioId = scenarioId,
                    progress = ScenarioStateMachine.initial(scenario.milestones.map { it.id }), createdAt = now, updatedAt = now,
                ),
            )
        }
    }

    suspend fun manualComplete(chatId: String, milestoneId: String) = updateProgress(chatId) { progress, ids -> ScenarioStateMachine.manualComplete(progress, ids, milestoneId) }
    suspend fun manualSkip(chatId: String, milestoneId: String) = updateProgress(chatId) { progress, ids -> ScenarioStateMachine.manualSkip(progress, ids, milestoneId) }
    suspend fun reset(chatId: String) = updateProgress(chatId) { _, ids -> ScenarioStateMachine.reset(ids) }

    private suspend fun updateProgress(chatId: String, block: (List<MilestoneProgress>, List<String>) -> List<MilestoneProgress>) {
        val state = db.chatScenarioStates().getByChat(chatId) ?: return
        val scenario = db.scenarios().get(state.scenarioId) ?: return
        val next = block(state.progress, scenario.milestones.map { it.id })
        db.chatScenarioStates().upsert(state.copy(progress = next, updatedAt = clock.now()))
    }

    suspend fun setJudgeCounter(state: ChatScenarioStateEntity, counter: Int) = db.chatScenarioStates().upsert(state.copy(judgeCounter = counter, updatedAt = clock.now()))
}
