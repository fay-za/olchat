package com.olchat.app.data.repository

import com.olchat.app.data.db.AppDatabase
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.data.providers.ProviderFactory
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.domain.chat.ChatEngine
import com.olchat.app.domain.chat.ChatEngineInput
import com.olchat.app.domain.chat.completeText
import com.olchat.app.domain.group.GroupDirector
import com.olchat.app.domain.prompt.BudgetMessage
import com.olchat.app.domain.prompt.ContextBudget
import com.olchat.app.domain.prompt.ContextPlan
import com.olchat.app.domain.prompt.PromptBuilder
import com.olchat.app.domain.prompt.PromptCharacter
import com.olchat.app.domain.prompt.PromptInput
import com.olchat.app.domain.prompt.PromptPersona
import com.olchat.app.domain.prompt.PromptTemplates
import com.olchat.app.domain.prompt.TokenEstimator
import com.olchat.app.domain.provider.ChatMessage
import com.olchat.app.domain.provider.ChatRequest
import com.olchat.app.domain.provider.ProviderError
import com.olchat.app.domain.provider.ProviderErrorKind
import com.olchat.app.domain.provider.ProviderException
import com.olchat.app.domain.scenario.ScenarioDirector
import com.olchat.app.domain.scenario.ScenarioStateMachine
import com.olchat.app.domain.util.AppClock
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

data class PreparedGeneration(
    val chat: ChatEntity,
    val speaker: CharacterEntity,
    val resolved: ResolvedProvider,
    val input: ChatEngineInput,
    /** Existing character message that receives a new alternate (regenerate); null for a brand-new reply. */
    val appendToMessageId: String?,
    val contextPlan: ContextPlan?,
    val scenarioAttached: Boolean,
)

data class JudgeOutcome(val completedMilestoneId: String?, val error: ProviderError?)

/**
 * Turns a chat into a provider request: resolves provider/model/settings (chat > character > global),
 * maintains the rolling summary when history crosses 70% of the context limit, adds the active scenario
 * instruction, and exposes streaming, storage and optional judging helpers.
 */
@Singleton
class ReplyGenerator @Inject constructor(
    private val db: AppDatabase,
    private val chatRepo: ChatRepository,
    private val characterRepo: CharacterRepository,
    private val personaRepo: PersonaRepository,
    private val providerRepo: ProviderConfigRepository,
    private val providerFactory: ProviderFactory,
    private val clock: AppClock,
) {

    suspend fun prepare(chatId: String, regenerateMessageId: String?, appSettings: AppSettings, continuePrevious: Boolean = false): PreparedGeneration {
        val chat0 = chatRepo.getChat(chatId) ?: fail("This chat no longer exists.")
        val characters = chat0.characterIds.mapNotNull { characterRepo.get(it)?.takeIf { c -> !c.deleted } }
        if (characters.isEmpty()) fail("This character was deleted, so there is nobody to reply.")
        val all = chatRepo.activeMessages(chatId)
        val regen = regenerateMessageId?.let { id -> all.firstOrNull { it.id == id } }
        val group = characters.size > 1
        val namesById = characters.associate { it.id to it.name }
        val lastCharMsg = all.lastOrNull { it.role == MessageRole.CHARACTER }
        val lastUserText = all.lastOrNull { it.role == MessageRole.USER }?.selectedText
        // Speaker: regenerate -> that message's character; empty-Send continue in a group -> the same character again;
        // group chat -> @mention or round-robin (GroupDirector); one-on-one -> the character.
        val speakerId = when {
            regen != null -> regen.characterId ?: characters.first().id
            !group -> characters.first().id
            continuePrevious && lastCharMsg != null && lastCharMsg.characterId in characterIdsOf(characters) -> lastCharMsg.characterId!!
            else -> GroupDirector.nextSpeakerId(characters.map { it.id }, lastCharMsg?.characterId, lastUserText, namesById) ?: characters.first().id
        }
        val speaker = characters.firstOrNull { it.id == speakerId } ?: characters.first()
        val resolved = providerRepo.resolveFor(chat0, speaker, appSettings)
            ?: fail("No AI provider is set up yet. Open Settings → Providers to add one.")

        var chat = chat0
        val historyMsgs = if (regen != null) all.filter { it.sortIndex < regen.sortIndex } else all
        val personaEntity = personaRepo.get(chat0.personaId) ?: personaRepo.preferred()
        val pinned = db.pinnedMemories().observeByChat(chatId).first().map { it.text }
        val state = db.chatScenarioStates().getByChat(chatId)?.takeIf { !it.deleted }
        val scenario = chat0.scenarioId?.let { db.scenarios().get(it)?.takeIf { s -> !s.deleted } }
        val instruction = if (state != null && scenario != null) ScenarioDirector.instruction(scenario.milestones, state.progress, speaker.name) else null

        fun promptCharacter(c: CharacterEntity) = PromptCharacter(c.name, c.description, c.personality, c.scenarioText, c.exampleDialogue, c.pronouns, c.formatRuleEnabled)
        val others = characters.filter { it.id != speaker.id }.map(::promptCharacter)
        val persona = personaEntity?.let { PromptPersona(it.name, it.description) }
        val settings = resolved.settings
        val provider = providerFactory.get(resolved.config.type)

        fun systemTokens(summary: String): Int = TokenEstimator.estimate(
            PromptBuilder.systemPrompt(
                PromptInput(
                    character = promptCharacter(speaker), otherParticipants = others, persona = persona, pinnedMemories = pinned,
                    summary = summary, globalFormatRuleEnabled = appSettings.formatRuleEnabled, scenarioInstruction = instruction,
                ),
            ),
        )

        val anchorSort = historyMsgs.firstOrNull { it.id == chat0.summarizedUpToMessageId }?.sortIndex ?: -1L
        var pending = historyMsgs.filter { it.sortIndex > anchorSort }
        val reserve = settings.maxTokens.coerceAtMost(resolved.contextLength / 4).coerceAtLeast(64)
        var plan: ContextPlan? = null

        if (pending.size > ContextBudget.MIN_RECENT_KEEP) {
            val budgetOf = { msgs: List<MessageEntity> -> msgs.map { BudgetMessage(it.id, TokenEstimator.estimate(it.selectedText) + 4) } }
            var p = ContextBudget.plan(systemTokens(chat.summaryText), budgetOf(pending), reserve, resolved.contextLength)
            if (p.needsSummary && p.summarizeCount > 0) {
                val older = pending.take(p.summarizeCount)
                val prompt = PromptTemplates.summarize(chat.summaryText, toHistory(older, if (group) namesById else emptyMap()), characters.map { it.name })
                val newSummary = provider.completeText(ChatRequest(resolved.baseUrl, resolved.model, prompt, settings, resolved.contextLength), resolved.apiKey)
                if (newSummary.isNotBlank()) {
                    chat = chat.copy(summaryText = newSummary, summarizedUpToMessageId = older.last().id)
                    db.chats().upsert(chat)
                }
                pending = pending.drop(older.size)
                p = ContextBudget.plan(systemTokens(chat.summaryText), budgetOf(pending), reserve, resolved.contextLength)
            }
            plan = p
        }

        val input = ChatEngineInput(
            speaker = promptCharacter(speaker), otherParticipants = others, persona = persona, pinnedMemories = pinned,
            summary = chat.summaryText, globalFormatRuleEnabled = appSettings.formatRuleEnabled, scenarioInstruction = instruction,
            history = toHistory(pending, if (group) namesById else emptyMap()),
            // Empty Send: the character continues its own previous message. The nudge is a prompt-only user turn.
            newUserMessage = if (continuePrevious && regen == null) PromptTemplates.continueReply(speaker.name) else null,
            provider = provider,
            request = ChatRequest(resolved.baseUrl, resolved.model, emptyList(), settings, resolved.contextLength), apiKey = resolved.apiKey,
        )
        return PreparedGeneration(chat, speaker, resolved, input, regen?.id, plan, scenario != null && state != null)
    }

    /** Runs one prompt to completion with the given provider (used for summaries, judge calls and AI-assisted creation). */
    suspend fun generateText(prompt: List<ChatMessage>, resolved: ResolvedProvider, maxTokens: Int? = null): String {
        val provider = providerFactory.get(resolved.config.type)
        val settings = if (maxTokens != null) resolved.settings.copy(maxTokens = maxTokens) else resolved.settings
        return provider.completeText(ChatRequest(resolved.baseUrl, resolved.model, prompt, settings, resolved.contextLength), resolved.apiKey)
    }

    /** Resolves the provider for a character (character override, else global default), e.g. for AI-assisted creation. */
    suspend fun resolveForCharacter(character: CharacterEntity?, appSettings: AppSettings): ResolvedProvider? =
        providerRepo.resolveFor(null, character, appSettings)

    /**
     * Optional "judge" call: every N character replies a small separate call checks whether the active
     * milestone has happened. Returns the completed milestone id (or null) and any error, never throws.
     */
    suspend fun runJudgeIfDue(chatId: String, appSettings: AppSettings): JudgeOutcome? {
        if (!appSettings.scenarioJudgeEnabled) return null
        val state = db.chatScenarioStates().getByChat(chatId)?.takeIf { !it.deleted } ?: return null
        val scenario = db.scenarios().get(state.scenarioId)?.takeIf { !it.deleted } ?: return null
        val ids = scenario.milestones.map { it.id }
        val active = ScenarioStateMachine.active(ScenarioStateMachine.normalize(state.progress, ids)) ?: return null
        val milestone = scenario.milestones.firstOrNull { it.id == active.milestoneId } ?: return null
        val counter = state.judgeCounter + 1
        if (counter < appSettings.scenarioJudgeEveryN.coerceAtLeast(1)) {
            db.chatScenarioStates().upsert(state.copy(judgeCounter = counter, updatedAt = clock.now()))
            return null
        }
        db.chatScenarioStates().upsert(state.copy(judgeCounter = 0, updatedAt = clock.now()))
        return try {
            val chat = chatRepo.getChat(chatId) ?: return null
            val speaker = chat.characterIds.firstOrNull()?.let { characterRepo.get(it) }
            val resolved = providerRepo.resolveFor(chat, speaker, appSettings) ?: return null
            val recent = toHistory(chatRepo.activeMessages(chatId).takeLast(12), emptyMap())
            val reply = generateText(PromptTemplates.judgeMilestone(milestone.title, milestone.whatMustHaveHappened(), speaker?.name ?: "The character", recent), resolved)
            if (!PromptTemplates.judgeSaysYes(reply)) return JudgeOutcome(null, null)
            val fresh = db.chatScenarioStates().getByChat(chatId) ?: return null
            val next = ScenarioStateMachine.manualComplete(fresh.progress, ids, milestone.id)
            db.chatScenarioStates().upsert(fresh.copy(progress = next, updatedAt = clock.now()))
            JudgeOutcome(milestone.id, null)
        } catch (e: ProviderException) {
            JudgeOutcome(null, e.error)
        }
    }

    private fun com.olchat.app.domain.model.Milestone.whatMustHaveHappened(): String = whatMustHappen.ifBlank { title }

    /**
     * History for the provider. In group chats ([characterNames] non-empty) each character message is prefixed
     * with the speaker's name ("Mira: ...") so the model knows who said what.
     */
    private fun toHistory(msgs: List<MessageEntity>, characterNames: Map<String, String> = emptyMap()): List<ChatMessage> = msgs.mapNotNull { m ->
        when (m.role) {
            MessageRole.USER -> ChatMessage(ChatMessage.Role.USER, m.selectedText)
            MessageRole.CHARACTER -> {
                ChatMessage(ChatMessage.Role.ASSISTANT, GroupDirector.speakerPrefix(characterNames, m.characterId) + m.selectedText)
            }
            MessageRole.SYSTEM_NOTE -> null
        }
    }.filter { it.content.isNotBlank() }

    private fun characterIdsOf(characters: List<CharacterEntity>): Set<String> = characters.map { it.id }.toSet()

    private fun fail(message: String): Nothing = throw ProviderException(ProviderError(ProviderErrorKind.BAD_REQUEST, message))
}
