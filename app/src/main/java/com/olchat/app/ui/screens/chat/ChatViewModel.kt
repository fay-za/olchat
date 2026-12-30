package com.olchat.app.ui.screens.chat

import android.content.Context
import android.os.SystemClock
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.ChatScenarioStateEntity
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.data.db.PersonaEntity
import com.olchat.app.data.db.PinnedMemoryEntity
import com.olchat.app.data.db.ScenarioEntity
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.data.repository.ChatRepository
import com.olchat.app.data.repository.CharacterRepository
import com.olchat.app.data.repository.PersonaRepository
import com.olchat.app.data.repository.PreparedGeneration
import com.olchat.app.data.repository.ProviderConfigRepository
import com.olchat.app.data.repository.ReplyGenerator
import com.olchat.app.data.repository.RewindResult
import com.olchat.app.data.repository.ScenarioRepository
import com.olchat.app.data.server.FriendUser
import com.olchat.app.data.server.ServerException
import com.olchat.app.data.server.SocialRepository
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.data.storage.FileStore
import com.olchat.app.data.tts.TtsPlayback
import com.olchat.app.data.tts.PlaybackPhase
import com.olchat.app.data.voice.SpeechInput
import com.olchat.app.data.voice.SpeechResult
import com.olchat.app.data.tts.TtsManager
import com.olchat.app.domain.chat.ChatEngine
import com.olchat.app.domain.chat.EngineEvent
import com.olchat.app.domain.format.MessageParser
import com.olchat.app.domain.format.RevealController
import com.olchat.app.domain.format.RevealUi
import com.olchat.app.domain.model.GenerationOverrides
import com.olchat.app.domain.model.MilestoneProgress
import com.olchat.app.domain.model.MilestoneStatus
import com.olchat.app.domain.model.ReplyLength
import com.olchat.app.domain.model.ResponseStyle
import com.olchat.app.domain.model.WallpaperConfig
import com.olchat.app.domain.model.WallpaperType
import com.olchat.app.domain.prompt.BudgetMessage
import com.olchat.app.domain.prompt.ContextBudget
import com.olchat.app.domain.prompt.PromptBuilder
import com.olchat.app.domain.prompt.PromptCharacter
import com.olchat.app.domain.prompt.PromptInput
import com.olchat.app.domain.prompt.PromptPersona
import com.olchat.app.domain.prompt.TokenEstimator
import com.olchat.app.domain.provider.ProviderError
import com.olchat.app.domain.provider.ProviderErrorKind
import com.olchat.app.domain.provider.ProviderException
import com.olchat.app.domain.scenario.ScenarioDirector
import com.olchat.app.domain.scenario.ScenarioStateMachine
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import javax.inject.Inject
import kotlin.math.min

data class GenerationUi(
    val isGenerating: Boolean = false,
    /** Live text shown only while Instant replies is off; null while buffering with Instant replies on. */
    val streamingText: String? = null,
    val error: ProviderError? = null,
)

data class ContextInfo(
    val usedTokens: Int,
    val limit: Int,
    val threshold: Int,
    val systemTokens: Int,
    val historyTokens: Int,
    val replyReserve: Int,
    val messageCount: Int,
    val summarizedCount: Int,
    val willSummarize: Int,
    val providerLabel: String,
    val model: String,
    val nearLimit: Boolean,
) {
    val fraction: Float get() = if (limit <= 0) 0f else (usedTokens.toFloat() / limit).coerceIn(0f, 1f)
}

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    @ApplicationContext private val appContext: Context,
    private val chatRepo: ChatRepository,
    private val characterRepo: CharacterRepository,
    private val personaRepo: PersonaRepository,
    private val scenarioRepo: ScenarioRepository,
    private val providerRepo: ProviderConfigRepository,
    private val settingsRepo: SettingsRepository,
    private val generator: ReplyGenerator,
    private val providerConfigsRepo: ProviderConfigRepository,
    private val tts: TtsManager,
    private val mirror: MirrorManager,
    private val files: FileStore,
    private val syncRepo: com.olchat.app.data.server.SyncRepository,
    private val socialRepo: SocialRepository,
) : ViewModel() {

    val chatId: String = checkNotNull(savedStateHandle.get<String>("chatId"))
    private val draftKey = "draft"

    val draft: StateFlow<String> = savedStateHandle.getStateFlow(draftKey, "")
    fun onDraftChange(value: String) { savedStateHandle[draftKey] = value }
    /** Initial composer text when a chat screen opens. */
    fun currentDraft(): String = draft.value

    val settings: StateFlow<AppSettings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val chat: StateFlow<ChatEntity?> = chatRepo.observeChat(chatId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val messages: StateFlow<List<MessageEntity>> = chatRepo.observeMessages(chatId).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val pinned: StateFlow<List<PinnedMemoryEntity>> = chatRepo.observePinned(chatId).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val scenarioState: StateFlow<ChatScenarioStateEntity?> = chatRepo.observeScenarioState(chatId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val personas: StateFlow<List<PersonaEntity>> = personaRepo.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val providerConfigs: StateFlow<List<com.olchat.app.data.db.ProviderConfigEntity>> = providerConfigsRepo.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val allScenarios: StateFlow<List<ScenarioEntity>> = scenarioRepo.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val scenario: StateFlow<ScenarioEntity?> = chat.flatMapLatest { c -> c?.scenarioId?.let { scenarioRepo.observe(it) } ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val characters: StateFlow<List<CharacterEntity>> = chat.flatMapLatest { c ->
        val ids = c?.characterIds.orEmpty()
        if (ids.isEmpty()) flowOf(emptyList()) else combine(ids.map { characterRepo.observe(it) }) { arr -> arr.filterNotNull() }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    @Suppress("UNCHECKED_CAST")
    val allCharacters: StateFlow<List<CharacterEntity>> = characterRepo.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _generation = MutableStateFlow(GenerationUi())
    val generationState: StateFlow<GenerationUi> = _generation.asStateFlow()

    private val _reveal = MutableStateFlow<RevealUi?>(null)
    val reveal: StateFlow<RevealUi?> = _reveal.asStateFlow()
    private val _revealWords = MutableStateFlow(0)
    val revealWords: StateFlow<Int> = _revealWords.asStateFlow()

    private val _info = MutableStateFlow<String?>(null)
    val info: StateFlow<String?> = _info.asStateFlow()
    fun clearInfo() { _info.value = null }

    private val _contextInfo = MutableStateFlow<ContextInfo?>(null)
    val contextInfo: StateFlow<ContextInfo?> = _contextInfo.asStateFlow()

    val playback: StateFlow<TtsPlayback> = tts.playback

    // ----- hands-free voice call -----
    private val _call = MutableStateFlow(CallUi())
    val call: StateFlow<CallUi> = _call.asStateFlow()
    private val _typingSpeaker = MutableStateFlow<CharacterEntity?>(null)
    /** Character currently preparing/typing a reply (group chats resolve the speaker in ReplyGenerator). */
    val typingSpeaker: StateFlow<CharacterEntity?> = _typingSpeaker.asStateFlow()
    private val replySignal = Channel<Unit>(Channel.CONFLATED)
    private var lastReplyMessage: MessageEntity? = null
    private var callJob: kotlinx.coroutines.Job? = null
    private val speechInput by lazy { SpeechInput(appContext) }
    private val speechAvailable: Boolean by lazy { speechInput.isAvailable() }

    private var generationJob: kotlinx.coroutines.Job? = null
    private val accumulated = StringBuilder()
    private var stopRequested = false
    private var pendingPrepared: PreparedGeneration? = null
    private var replyFinished = false
    private var revealJob: kotlinx.coroutines.Job? = null
    private var revealController: RevealController? = null

    private companion object {
        /** Slightly longer than the 150 ms word fade-in, so the final word fades in fully before the static bubble takes over. */
        const val FADE_OUT_HANDOVER_MS = 170L
    }

    init {
        // Shared group chats: while this chat is open, poll the server for friends' messages and upload local ones.
        viewModelScope.launch {
            val shared = chat.filterNotNull().map { it.sharedGroupId != null }.distinctUntilChanged().first { it }
            if (!shared) return@launch
            while (isActive) {
                runCatching { socialRepo.syncSharedChat(chatId) }
                delay(4000)
            }
        }
    }

    // ----- invite friends to this group chat (shared group) -----

    data class InviteUi(
        val open: Boolean = false, val loading: Boolean = false, val groupReady: Boolean = false,
        val friends: List<FriendUser> = emptyList(), val invited: Set<String> = emptySet(), val inviting: String? = null,
        val error: String? = null, val info: String? = null,
    )

    private val _invite = MutableStateFlow(InviteUi())
    val invite: StateFlow<InviteUi> = _invite.asStateFlow()

    /** Opens the invite sheet: makes this group chat a shared group (idempotent) and loads your mutual friends. */
    fun openInviteSheet() {
        val c = chat.value ?: return
        if (c.characterIds.size < 2) { _info.value = "Inviting friends works in a group chat (two or more characters)."; return }
        _invite.value = InviteUi(open = true, loading = true, invited = _invite.value.invited)
        viewModelScope.launch {
            runCatching {
                if (!socialRepo.isSignedIn()) throw ServerException(401, "signed_out", "Sign in under Settings → Account to invite friends.")
                socialRepo.ensureSharedGroup(c, characters.value)
                socialRepo.friends()
            }.onSuccess { res ->
                _invite.value = _invite.value.copy(
                    loading = false, groupReady = true, friends = res.friends, error = null,
                    info = if (res.friends.isEmpty()) null else "Pick mutual friends to invite. Each friend sees it in Settings → Friends → Group invitations.",
                )
                runCatching { socialRepo.syncSharedChat(chatId) }
            }.onFailure { e ->
                _invite.value = _invite.value.copy(loading = false, error = (e as? ServerException)?.message ?: e.message ?: "Could not open invitations.")
            }
        }
    }

    fun inviteFriend(userId: String) {
        val st = _invite.value
        if (st.inviting != null) return
        val gid = chat.value?.sharedGroupId ?: run { _invite.value = st.copy(error = "The shared group is not ready yet. Close the sheet and try again."); return }
        _invite.value = st.copy(inviting = userId, error = null, info = null)
        viewModelScope.launch {
            runCatching { socialRepo.invite(gid, userId) }
                .onSuccess {
                    val name = _invite.value.friends.firstOrNull { it.id == userId }?.username ?: "Friend"
                    _invite.value = _invite.value.copy(inviting = null, invited = _invite.value.invited + userId, info = "Invited $name. They'll find it under Settings → Friends → Group invitations.")
                }
                .onFailure { e -> _invite.value = _invite.value.copy(inviting = null, error = (e as? ServerException)?.message ?: e.message ?: "Could not invite that friend.") }
        }
    }

    fun closeInviteSheet() { _invite.value = _invite.value.copy(open = false, error = null, info = null) }

    // ----- generation -----

    /**
     * Send button. With text it sends the message. With an EMPTY input it nudges the character to send another
     * message that continues from its previous one (or, if the last message is the user's, simply asks for the reply).
     */
    /**
     * Sends [text] (the caller passes the live text field value so a draft-state sync lag can never turn a typed
     * message into an empty "continue" request). Blank text asks the character to continue its previous message.
     */
    fun send(text: String = draft.value) {
        if (_generation.value.isGenerating) return
        val message = text.trim()
        if (message.isEmpty()) { continueConversation(); return }
        savedStateHandle[draftKey] = ""
        viewModelScope.launch {
            chatRepo.addMessage(chatId, MessageRole.USER, message)
            if (chat.value?.sharedGroupId != null) viewModelScope.launch { runCatching { socialRepo.syncSharedChat(chatId) } }
            launchGeneration(regenerateId = null)
        }
    }

    /** True when an empty Send would make the character continue: the newest message is the character's own. */
    fun canContinue(): Boolean {
        val last = messages.value.lastOrNull() ?: return false
        return last.role == MessageRole.CHARACTER
    }

    fun continueConversation() {
        if (_generation.value.isGenerating) return
        val last = messages.value.lastOrNull() ?: return
        if (last.role == MessageRole.SYSTEM_NOTE) return
        if (_reveal.value != null) skipReveal() // finish any running reveal so the earlier message is fully readable
        launchGeneration(regenerateId = null, continuePrevious = last.role == MessageRole.CHARACTER)
    }

    fun regenerate(messageId: String) {
        if (!_generation.value.isGenerating) launchGeneration(regenerateId = messageId)
    }

    /** Stop: cancels the provider call cleanly and keeps whatever partial text has arrived. */
    fun stop() {
        if (!_generation.value.isGenerating) return
        stopRequested = true
        generationJob?.cancel()
    }

    private fun launchGeneration(regenerateId: String?, continuePrevious: Boolean = false) {
        if (_generation.value.isGenerating) return
        stopRequested = false
        replyFinished = false
        pendingPrepared = null
        generationJob = viewModelScope.launch {
            val appSettings = settings.value
            val instant = appSettings.instantReplies
            accumulated.setLength(0)
            _generation.value = GenerationUi(isGenerating = true, streamingText = if (instant) null else "")
            try {
                val prepared = withContext(Dispatchers.Default) { generator.prepare(chatId, regenerateId, appSettings, continuePrevious) }
                pendingPrepared = prepared
                _typingSpeaker.value = prepared.speaker
                ChatEngine.generate(prepared.input).collect { event ->
                    when (event) {
                        is EngineEvent.Token -> {
                            accumulated.append(event.text)
                            if (!instant) _generation.value = _generation.value.copy(streamingText = accumulated.toString())
                        }
                        is EngineEvent.Done -> finishOnce(accumulated.toString(), partial = false, error = null, prepared = prepared, appSettings = settings.value)
                        is EngineEvent.Failed -> finishOnce(accumulated.toString(), partial = true, error = event.error, prepared = prepared, appSettings = settings.value)
                    }
                }
            } catch (e: CancellationException) {
                val prepared = pendingPrepared
                if (stopRequested) {
                    withContext(NonCancellable) {
                        if (prepared != null && accumulated.isNotBlank()) {
                            finishOnce(accumulated.toString(), partial = true, error = null, prepared = prepared, appSettings = settings.value)
                        } else {
                            _generation.value = GenerationUi(isGenerating = false, streamingText = null)
                        }
                    }
                } else {
                    _generation.value = GenerationUi(isGenerating = false, streamingText = null)
                }
                throw e
            } catch (e: ProviderException) {
                finishOnce(accumulated.toString(), partial = accumulated.isNotBlank(), error = e.error, prepared = pendingPrepared, appSettings = settings.value)
            } catch (e: Exception) {
                val error = ProviderError(ProviderErrorKind.UNKNOWN, "Something went wrong while preparing the reply", details = "${e.javaClass.simpleName}: ${e.message}")
                finishOnce(accumulated.toString(), partial = accumulated.isNotBlank(), error = error, prepared = pendingPrepared, appSettings = settings.value)
            }
        }
    }

    private suspend fun finishOnce(raw: String, partial: Boolean, error: ProviderError?, prepared: PreparedGeneration?, appSettings: AppSettings) {
        if (replyFinished) return
        replyFinished = true
        if (prepared == null || raw.isBlank()) {
            _generation.value = GenerationUi(isGenerating = false, streamingText = null, error = error)
            _typingSpeaker.value = null
            replySignal.trySend(Unit)
            return
        }
        // The full raw text is saved BEFORE any reveal starts.
        val stored = chatRepo.storeReply(chatId, raw, partial, prepared.speaker.id, prepared.appendToMessageId)
        lastReplyMessage = stored.message
        _generation.value = GenerationUi(isGenerating = false, streamingText = null, error = error)
        _typingSpeaker.value = null
        stored.completedMilestoneId?.let { id -> announceMilestone(prepared, id) }
        if (error == null && !partial) viewModelScope.launch { runJudge(prepared, appSettings) }
        if (!_call.value.active) {
            // In a voice call the reply is read aloud by the call loop (no reveal, auto-speak on).
            if (appSettings.instantReplies) startReveal(stored.message, appSettings)
            else if (appSettings.autoSpeak) speakMessage(stored.message, appSettings)
        }
        mirror.requestBackup()
        viewModelScope.launch { syncRepo.syncSilently() }
        if (chat.value?.sharedGroupId != null) viewModelScope.launch { runCatching { socialRepo.syncSharedChat(chatId) } }
        replySignal.trySend(Unit)
    }

    private suspend fun announceMilestone(prepared: PreparedGeneration, milestoneId: String) {
        val scenarioId = prepared.chat.scenarioId ?: chat.value?.scenarioId
        val sc = scenarioId?.let { scenarioRepo.get(it) }
        _info.value = "Milestone completed: ${sc?.milestones?.firstOrNull { it.id == milestoneId }?.title ?: "story beat"}"
    }

    private suspend fun runJudge(prepared: PreparedGeneration, appSettings: AppSettings) {
        if (!prepared.scenarioAttached) return
        val outcome = runCatching { generator.runJudgeIfDue(chatId, appSettings) }.getOrNull() ?: return
        outcome.completedMilestoneId?.let { announceMilestone(prepared, it) }
        if (outcome.completedMilestoneId != null) mirror.requestBackup()
    }

    // ----- instant replies reveal (purely visual) -----

    private fun animationsEnabled(): Boolean = runCatching {
        Settings.Global.getFloat(appContext.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }.getOrDefault(true)

    private fun startReveal(message: MessageEntity, appSettings: AppSettings) {
        revealJob?.cancel()
        val raw = message.selectedText
        val started = SystemClock.elapsedRealtime()
        val controller = RevealController(raw, startMs = started)
        if (controller.totalWords == 0 || !animationsEnabled()) {
            _reveal.value = null
            if (appSettings.autoSpeak) speakMessage(message, appSettings)
            return
        }
        revealController = controller
        _revealWords.value = 1
        _reveal.value = RevealUi(message.id, raw, started)
        if (appSettings.autoSpeak) speakMessage(message, appSettings) // starts when the reveal starts
        revealJob = viewModelScope.launch {
            while (isActive) {
                delay(40)
                val c = revealController ?: break
                val now = SystemClock.elapsedRealtime()
                _revealWords.value = c.revealedWords(now)
                if (c.isComplete(now)) break
            }
            // Let the last word's fade-in finish before handing over to the static bubble.
            if (revealController === controller) {
                delay(FADE_OUT_HANDOVER_MS)
                finishReveal(controller)
            }
        }
    }

    /** Ends the reveal only if [controller] is still the active one (a newer reveal or a skip replaces it). */
    private fun finishReveal(controller: RevealController) {
        if (revealController !== controller) return
        revealJob = null
        revealController = null
        _reveal.value = null
    }

    /** Tapping the message being revealed skips the animation. */
    fun skipReveal() {
        if (_reveal.value == null) return
        revealJob?.cancel()
        revealJob = null
        revealController = null
        _reveal.value = null
    }

    fun clearError() { _generation.value = _generation.value.copy(error = null) }

    // ----- message operations -----

    fun editMessage(messageId: String, text: String) {
        viewModelScope.launch { chatRepo.updateMessageText(messageId, text); mirror.requestBackup() }
    }

    fun deleteMessage(messageId: String) {
        viewModelScope.launch { chatRepo.deleteMessage(messageId); mirror.requestBackup() }
    }

    fun selectAlternate(messageId: String, index: Int) {
        viewModelScope.launch { chatRepo.selectAlternate(messageId, index); mirror.requestBackup() }
    }

    fun nextAlternate(message: MessageEntity) {
        val next = message.selectedAlternateIndex + 1
        if (next <= message.alternates.lastIndex) selectAlternate(message.id, next) else regenerate(message.id)
    }

    fun prevAlternate(message: MessageEntity) {
        if (message.selectedAlternateIndex > 0) selectAlternate(message.id, message.selectedAlternateIndex - 1)
    }

    suspend fun rewindTo(messageId: String): RewindResult? {
        val result = chatRepo.rewindTo(chatId, messageId)
        if (result != null && result.removed.isNotEmpty()) mirror.requestBackup()
        return result
    }

    fun undoRewind(result: RewindResult) {
        viewModelScope.launch { chatRepo.undoRewind(result); mirror.requestBackup() }
    }

    suspend fun branchFrom(messageId: String): String? {
        val created = chatRepo.branchFrom(chatId, messageId)
        if (created != null) mirror.requestBackup()
        return created?.id
    }

    fun pinMessage(message: MessageEntity) {
        viewModelScope.launch { chatRepo.pinText(chatId, message.selectedText, message.id); mirror.requestBackup() }
    }

    fun pinFact(text: String) {
        viewModelScope.launch { chatRepo.pinText(chatId, text); mirror.requestBackup() }
    }

    fun unpin(id: String) {
        viewModelScope.launch { chatRepo.unpin(id); mirror.requestBackup() }
    }

    // ----- chat settings -----

    fun rename(title: String) {
        viewModelScope.launch { chatRepo.renameChat(chatId, title) }
    }

    fun deleteChat(onDone: () -> Unit) {
        viewModelScope.launch { chatRepo.deleteChat(chatId); mirror.requestBackup(); onDone() }
    }

    fun updateChat(transform: (ChatEntity) -> ChatEntity) {
        viewModelScope.launch { chatRepo.updateChat(chatId, transform); mirror.requestBackup() }
    }

    fun setPersona(personaId: String?) = updateChat { it.copy(personaId = personaId) }

    fun setScenario(scenarioId: String?) {
        viewModelScope.launch { scenarioRepo.attach(chatId, scenarioId); mirror.requestBackup() }
    }

    fun completeMilestone(id: String) {
        viewModelScope.launch { scenarioRepo.manualComplete(chatId, id); mirror.requestBackup() }
    }

    fun skipMilestone(id: String) {
        viewModelScope.launch { scenarioRepo.manualSkip(chatId, id); mirror.requestBackup() }
    }

    fun resetScenario() {
        viewModelScope.launch { scenarioRepo.reset(chatId); mirror.requestBackup() }
    }

    /** In-chat quick sheet: only response style and reply length are overridden for this chat. */
    fun applyQuickSettings(style: ResponseStyle?, length: ReplyLength?) {
        updateChat { chat ->
            val base = chat.generationOverrides ?: GenerationOverrides.EMPTY
            chat.copy(
                generationOverrides = base.copy(
                    style = style ?: base.style,
                    temperature = if (style != null && style != ResponseStyle.CUSTOM) style.temperature else base.temperature,
                    topP = if (style != null && style != ResponseStyle.CUSTOM) style.topP else base.topP,
                    length = length ?: base.length,
                    maxTokens = if (length != null) length.maxTokens else base.maxTokens,
                ),
            )
        }
    }

    fun clearGenerationOverrides() = updateChat { it.copy(generationOverrides = null) }

    /** Per-chat wallpaper override: copies the picked image into app storage (Photo Picker, no permission). */
    fun importChatWallpaper(uri: Uri) {
        viewModelScope.launch {
            val path = files.importImageFromUri(uri, FileStore.Kind.WALLPAPER) ?: return@launch
            updateChat { c -> c.copy(wallpaperOverride = (c.wallpaperOverride ?: WallpaperConfig()).copy(type = WallpaperType.IMAGE, imagePath = path)) }
        }
    }

    fun deleteChatWallpaperImage(path: String?) {
        files.deleteFile(path)
    }

    suspend fun resolvedForCurrent() = runCatching { providerRepo.resolveFor(chat.value, characters.value.firstOrNull(), settings.value) }.getOrNull()

    // ----- speech -----

    fun speakMessage(message: MessageEntity, appSettings: AppSettings = settings.value) {
        if (message.role == MessageRole.USER) {
            tts.toggle(message.id, message.selectedText, null, null, appSettings)
        } else {
            val ch = characters.value.firstOrNull { it.id == message.characterId } ?: characters.value.firstOrNull()
            tts.toggle(message.id, message.selectedText, ch?.voiceId, ch?.ttsProvider, appSettings)
        }
    }

    fun stopSpeaking() = tts.stop()

    // ----- voice call -----

    /**
     * Starts a hands-free call: the newest character message is read aloud, then the mic listens for one
     * utterance, sends it as the user's message, the character replies and speaks, and the loop repeats until
     * [endCall]. Voices come from each character's TTS settings; Instant replies is bypassed (no reveal).
     */
    fun startCall() {
        if (_call.value.active) return
        skipReveal()
        _call.value = CallUi(active = true, speechAvailable = speechAvailable)
        callJob?.cancel()
        callJob = viewModelScope.launch { runCallLoop() }
    }

    fun endCall() {
        callJob?.cancel(); callJob = null
        _call.value = CallUi()
        tts.stop()
    }

    fun toggleCallMute() {
        _call.value = _call.value.copy(muted = !_call.value.muted, error = if (_call.value.muted) null else _call.value.error)
    }

    /** Typed message from the call screen (always available as a fallback, also while muted). */
    fun sendCallMessage(text: String) {
        val t = text.trim()
        if (t.isEmpty() || _generation.value.isGenerating) return
        viewModelScope.launch {
            chatRepo.addMessage(chatId, MessageRole.USER, t)
            mirror.requestBackup()
            launchGeneration(regenerateId = null)
        }
    }

    private fun speakForCall(m: MessageEntity, app: AppSettings) {
        val raw = m.selectedText
        if (MessageParser.speechText(raw, app.alsoReadActions).isBlank()) return
        val ch = if (m.role == MessageRole.CHARACTER) characters.value.firstOrNull { it.id == m.characterId } ?: characters.value.firstOrNull() else null
        tts.speak(m.id, raw, ch?.voiceId, ch?.ttsProvider, app)
    }

    private suspend fun speakAndWait(m: MessageEntity, app: AppSettings) {
        _call.value = _call.value.copy(speaking = true, speakingCharacterId = m.characterId, error = null)
        speakForCall(m, app)
        val pb = tts.playback.value
        if (pb.messageId == m.id && pb.phase != PlaybackPhase.IDLE) {
            withTimeoutOrNull(300_000) { tts.playback.first { it.messageId != m.id || it.phase == PlaybackPhase.IDLE } }
        }
        _call.value = _call.value.copy(speaking = false)
    }

    private suspend fun runCallLoop() {
        var awaiting = _generation.value.isGenerating
        var lastSpoken: String? = _reveal.value?.messageId
        if (!awaiting) {
            val last = messages.value.lastOrNull { it.role == MessageRole.CHARACTER && it.selectedText.isNotBlank() }
            if (last != null) {
                lastSpoken = last.id
                speakAndWait(last, settings.value)
            }
        }
        while (viewModelScope.isActive && _call.value.active) {
            if (awaiting) {
                replySignal.receive()
                awaiting = false
                if (!_call.value.active) break
                val m = lastReplyMessage
                if (m != null && m.id != lastSpoken) {
                    lastSpoken = m.id
                    speakAndWait(m, settings.value)
                }
                continue
            }
            if (!_call.value.muted && _call.value.speechAvailable) {
                _call.value = _call.value.copy(listening = true, error = null)
                val res = speechInput.listenOnce()
                _call.value = _call.value.copy(listening = false)
                if (!_call.value.active) break
                when (res) {
                    is SpeechResult.Heard -> {
                        _call.value = _call.value.copy(heard = res.text)
                        awaiting = true
                        chatRepo.addMessage(chatId, MessageRole.USER, res.text)
                        mirror.requestBackup()
                        launchGeneration(regenerateId = null)
                        if (!_generation.value.isGenerating) awaiting = false // e.g. provider missing; error shown in chat
                    }
                    is SpeechResult.Failed -> _call.value = _call.value.copy(error = res.message, muted = true)
                    SpeechResult.Retry -> delay(250)
                }
                continue
            }
            // Mic muted (or speech input unavailable): wait; a typed message or an un-mute resumes the loop.
            delay(200)
            if (_generation.value.isGenerating && !awaiting) awaiting = true
        }
    }

    // ----- context meter -----

    fun refreshContextInfo() {
        viewModelScope.launch {
            val c = chat.value ?: return@launch
            val speaker = characters.value.firstOrNull() ?: return@launch
            val app = settings.value
            val resolved = runCatching { providerRepo.resolveFor(c, speaker, app) }.getOrNull()
            val msgs = messages.value.filter { it.role != MessageRole.SYSTEM_NOTE }
            val anchorSort = msgs.firstOrNull { it.id == c.summarizedUpToMessageId }?.sortIndex ?: -1L
            val pending = msgs.filter { it.sortIndex > anchorSort }
            val state = scenarioState.value
            val sc = c.scenarioId?.let { scenarioRepo.get(it) }
            val instruction = if (state != null && sc != null) ScenarioDirector.instruction(sc.milestones, state.progress, speaker.name) else null
            val persona = personas.value.firstOrNull { it.id == c.personaId } ?: personas.value.firstOrNull { it.isDefault } ?: personas.value.firstOrNull()
            val system = PromptBuilder.systemPrompt(
                PromptInput(
                    character = PromptCharacter(speaker.name, speaker.description, speaker.personality, speaker.scenarioText, speaker.exampleDialogue, speaker.pronouns, speaker.formatRuleEnabled),
                    otherParticipants = characters.value.drop(1).map { PromptCharacter(it.name, it.description, it.personality, it.scenarioText, it.exampleDialogue, it.pronouns, it.formatRuleEnabled) },
                    persona = persona?.let { PromptPersona(it.name, it.description) }, pinnedMemories = pinned.value.map { it.text }, summary = c.summaryText,
                    globalFormatRuleEnabled = app.formatRuleEnabled, scenarioInstruction = instruction,
                ),
            )
            val systemTokens = TokenEstimator.estimate(system)
            val limit = resolved?.contextLength ?: 8192
            val reserve = (resolved?.settings?.maxTokens ?: 300).coerceAtMost(limit / 4).coerceAtLeast(64)
            val budget = pending.map { BudgetMessage(it.id, TokenEstimator.estimate(it.selectedText) + 4) }
            val plan = ContextBudget.plan(systemTokens, budget, reserve, limit)
            _contextInfo.value = ContextInfo(
                usedTokens = systemTokens + budget.sumOf { it.tokens } + reserve, limit = limit, threshold = plan.threshold,
                systemTokens = systemTokens, historyTokens = budget.sumOf { it.tokens }, replyReserve = reserve,
                messageCount = msgs.size, summarizedCount = msgs.size - pending.size, willSummarize = plan.summarizeCount,
                providerLabel = resolved?.let { "${it.config.displayName} · ${it.model}" } ?: "No provider configured", model = resolved?.model ?: "",
                nearLimit = runtimeNearLimit(systemTokens, budget.sumOf { it.tokens }, reserve, plan, limit),
            )
        }
    }

    private fun runtimeNearLimit(system: Int, history: Int, reserve: Int, plan: com.olchat.app.domain.prompt.ContextPlan, limit: Int): Boolean {
        // "near the limit": current prompt already sits over the 70% summarization threshold, or even after summarizing it stays above 85%.
        val current = system + history + reserve
        return current > plan.threshold || plan.nearLimit || current > (limit * ContextBudget.WARNING_FRACTION).toInt()
    }

    // ----- export (never includes scenario instructions, hidden markers or API keys) -----

    fun exportTranscriptText(): String {
        val c = chat.value ?: return ""
        val chars = characters.value
        val title = c.title.ifBlank { chars.joinToString(" & ") { it.name }.ifBlank { "Chat" } }
        val sb = StringBuilder("OLChat transcript — $title\n")
        messages.value.forEach { m ->
            if (m.role == MessageRole.SYSTEM_NOTE) return@forEach
            val who = if (m.role == MessageRole.USER) "You" else chars.firstOrNull { it.id == m.characterId }?.name ?: chars.firstOrNull()?.name ?: "Character"
            sb.append('\n').append(who).append(": ").append(m.selectedText).append('\n')
        }
        return sb.toString()
    }

    fun exportTranscriptJson(): String {
        val c = chat.value ?: return "{}"
        val chars = characters.value
        val json = buildJsonObject {
            put("format", "olchat-transcript")
            put("version", 1)
            put("title", c.title)
            putJsonArray("characters") { chars.forEach { ch -> add(ch.name) } }
            putJsonArray("messages") {
                messages.value.filter { it.role != MessageRole.SYSTEM_NOTE }.forEachIndexed { index, m ->
                    addJsonObject {
                        put("index", index)
                        put("role", if (m.role == MessageRole.USER) "user" else "character")
                        put("characterName", if (m.role == MessageRole.USER) null else chars.firstOrNull { it.id == m.characterId }?.name ?: chars.firstOrNull()?.name)
                        put("text", m.selectedText)
                        put("createdAt", m.createdAt)
                        put("alternates", m.alternates.size)
                    }
                }
            }
            putJsonArray("pinnedMemories") { pinned.value.forEach { add(it.text) } }
        }
        return OLChatJson.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), json)
    }

    /** Alternates summary for the swipe arrows under the newest character reply. */
    fun latestCharacterMessageId(list: List<MessageEntity>): String? = list.lastOrNull { it.role == MessageRole.CHARACTER }?.id
}
