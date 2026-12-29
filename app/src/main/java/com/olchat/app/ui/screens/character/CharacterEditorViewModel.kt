package com.olchat.app.ui.screens.character

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.CharacterVisibility
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.providers.ProviderFactory
import com.olchat.app.data.repository.CharacterRepository
import com.olchat.app.data.repository.PersonaRepository
import com.olchat.app.data.repository.ProviderConfigRepository
import com.olchat.app.data.repository.ReplyGenerator
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.data.storage.FileStore
import com.olchat.app.data.tts.TtsManager
import com.olchat.app.domain.chat.ChatEngine
import com.olchat.app.domain.chat.ChatEngineInput
import com.olchat.app.domain.chat.EngineEvent
import com.olchat.app.domain.format.StyleCheck
import com.olchat.app.domain.format.StyleHint
import com.olchat.app.domain.model.GenerationOverrides
import com.olchat.app.domain.model.GenerationResolver
import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.model.ProviderCapabilities
import com.olchat.app.domain.model.WallpaperConfig
import com.olchat.app.domain.model.WallpaperType
import com.olchat.app.domain.prompt.PromptCharacter
import com.olchat.app.domain.prompt.PromptPersona
import com.olchat.app.domain.prompt.PromptTemplates
import com.olchat.app.domain.provider.ChatMessage
import com.olchat.app.domain.provider.ChatRequest
import com.olchat.app.domain.provider.ProviderError
import com.olchat.app.domain.provider.ProviderErrorKind
import com.olchat.app.domain.provider.ProviderException
import com.olchat.app.domain.tts.TtsVoice
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class TestTurn(val isUser: Boolean, val text: String)

data class CharacterEditorState(
    val loading: Boolean = true,
    val id: String,
    val isNew: Boolean = true,
    val name: String = "",
    val tagline: String = "",
    val description: String = "",
    val personality: String = "",
    val scenarioText: String = "",
    val greeting: String = "",
    val exampleDialogue: String = "",
    val pronouns: String = "none",
    val tagsText: String = "",
    val category: String = "",
    val language: String = "en",
    val visibility: CharacterVisibility = CharacterVisibility.PRIVATE,
    val avatarPath: String? = null,
    val voiceId: String = "",
    val ttsProvider: String? = null,
    val useProviderOverride: Boolean = false,
    val providerConfigId: String? = null,
    val model: String = "",
    val overrideGeneration: Boolean = false,
    val generationSettings: GenerationSettings = GenerationSettings.RECOMMENDED,
    val capabilities: ProviderCapabilities = ProviderCapabilities(),
    /** -1 = follow global default, 0 = off, 1 = on. */
    val formatRuleMode: Int = -1,
    val wallpaperOverride: WallpaperConfig? = null,
    val error: String? = null,
    val saved: Boolean = false,
    val styleHints: List<StyleHint> = emptyList(),
    val testTurns: List<TestTurn> = emptyList(),
    val testGenerating: Boolean = false,
    val testStreaming: String? = null,
    val testError: ProviderError? = null,
    val assistKind: PromptTemplates.AssistKind? = null,
    val assistBrief: String = "",
    val assistLoading: Boolean = false,
    val assistError: String? = null,
    val voices: List<TtsVoice> = emptyList(),
    val voicesError: String? = null,
    val voicesLoading: Boolean = false,
)

@HiltViewModel
class CharacterEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val characters: CharacterRepository,
    private val personas: PersonaRepository,
    private val providerRepo: ProviderConfigRepository,
    private val factory: ProviderFactory,
    private val generator: ReplyGenerator,
    private val settingsRepo: SettingsRepository,
    private val tts: TtsManager,
    private val mirror: MirrorManager,
    private val files: FileStore,
) : ViewModel() {

    private val characterId: String = savedStateHandle.get<String>("characterId")?.takeIf { it.isNotBlank() && it != "new" } ?: characters.newId()
    private val isNew = savedStateHandle.get<String>("characterId").let { it.isNullOrBlank() || it == "new" }
    private var original: CharacterEntity? = null
    private var appSettings: AppSettings = AppSettings()

    private val _state = MutableStateFlow(CharacterEditorState(id = characterId, isNew = isNew))
    val state: StateFlow<CharacterEditorState> = _state.asStateFlow()

    init {
        // Keep a live copy of the settings; this collector never completes, so loading runs in its own coroutine.
        viewModelScope.launch { settingsRepo.settings.collect { appSettings = it } }
        viewModelScope.launch {
            val existing = if (!isNew) characters.get(characterId) else null
            original = existing
            if (existing != null) {
                val caps = factory.get(existing.defaultProviderConfigId?.let { providerRepo.get(it)?.type } ?: providerRepo.get(appSettings.defaultProviderConfigId)?.type ?: com.olchat.app.domain.model.ProviderType.OPENAI).capabilities(existing.model)
                _state.value = CharacterEditorState(
                    loading = false, id = existing.id, isNew = false, name = existing.name, tagline = existing.tagline, description = existing.description,
                    personality = existing.personality, scenarioText = existing.scenarioText, greeting = existing.greeting, exampleDialogue = existing.exampleDialogue,
                    pronouns = existing.pronouns.takeIf { it.isNotBlank() } ?: "none", tagsText = existing.tags.joinToString(", "), category = existing.category,
                    language = existing.language, visibility = existing.visibility, avatarPath = existing.avatarPath, voiceId = existing.voiceId.orEmpty(),
                    ttsProvider = existing.ttsProvider, useProviderOverride = existing.defaultProviderConfigId != null || existing.model != null,
                    providerConfigId = existing.defaultProviderConfigId, model = existing.model.orEmpty(),
                    overrideGeneration = existing.generationOverrides != null,
                    generationSettings = existing.generationOverrides?.applyTo(GenerationSettings.RECOMMENDED) ?: GenerationSettings.RECOMMENDED,
                    capabilities = caps,
                    formatRuleMode = when (existing.formatRuleEnabled) { null -> -1; false -> 0; true -> 1 },
                    wallpaperOverride = existing.wallpaperOverride,
                    styleHints = StyleCheck.check(listOf(existing.greeting, existing.exampleDialogue).filter { it.isNotBlank() }.joinToString("\n\n")),
                )
            } else {
                _state.update { it.copy(loading = false) }
            }
            refreshCapabilities()
        }
    }

    fun update(transform: (CharacterEditorState) -> CharacterEditorState) {
        _state.update { current ->
            val next = transform(current)
            val hintsChanged = next.greeting != current.greeting || next.exampleDialogue != current.exampleDialogue
            if (hintsChanged) next.copy(styleHints = StyleCheck.check(listOf(next.greeting, next.exampleDialogue).filter { it.isNotBlank() }.joinToString("\n\n")), error = null) else next.copy(error = null)
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }
    fun clearTestError() = _state.update { it.copy(testError = null) }

    private suspend fun draftEntity(s: CharacterEditorState = _state.value): CharacterEntity {
        val base = original
        return CharacterEntity(
            id = s.id, name = s.name.trim().ifBlank { "Unnamed" }, tagline = s.tagline.trim(), description = s.description.trim(), personality = s.personality.trim(),
            scenarioText = s.scenarioText.trim(), greeting = s.greeting.trim(), exampleDialogue = s.exampleDialogue.trim(), avatarPath = s.avatarPath,
            pronouns = s.pronouns, tags = s.tagsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }, category = s.category.trim(), language = s.language.trim().ifBlank { "en" },
            visibility = s.visibility, voiceId = s.voiceId.trim().ifBlank { null }, ttsProvider = s.ttsProvider?.takeIf { s.voiceId.isNotBlank() },
            defaultProviderConfigId = if (s.useProviderOverride) s.providerConfigId else null, model = if (s.useProviderOverride) s.model.trim().ifBlank { null } else null,
            generationOverrides = if (s.overrideGeneration) GenerationOverrides.of(GenerationResolver.clamp(s.generationSettings, s.capabilities)) else null,
            formatRuleEnabled = when (s.formatRuleMode) { -1 -> null; 0 -> false; else -> true },
            creatorId = base?.creatorId, creatorName = base?.creatorName, sourceType = base?.sourceType ?: com.olchat.app.data.db.CharacterSourceType.LOCAL,
            sourceUrl = base?.sourceUrl, attribution = base?.attribution, remixOfId = base?.remixOfId, isFavorite = base?.isFavorite ?: false,
            wallpaperOverride = s.wallpaperOverride?.takeIf { it.isActive() }, createdAt = base?.createdAt ?: 0, updatedAt = 0, deleted = false,
        )
    }

    private suspend fun refreshCapabilities() {
        val s = _state.value
        if (!s.useProviderOverride) return
        val config = s.providerConfigId?.let { providerRepo.get(it) }
        val caps = factory.get(config?.type ?: com.olchat.app.domain.model.ProviderType.OPENAI).capabilities(s.model.trim().ifBlank { config?.model })
        _state.update { st -> st.copy(capabilities = caps, generationSettings = GenerationResolver.clamp(st.generationSettings, caps)) }
    }

    fun setProviderOverride(enabled: Boolean) {
        update { it.copy(useProviderOverride = enabled) }
        viewModelScope.launch {
            if (enabled && _state.value.providerConfigId == null) {
                val first = providerRepo.allActive().firstOrNull()
                _state.update { it.copy(providerConfigId = first?.id ?: appSettings.defaultProviderConfigId) }
            }
            refreshCapabilities()
        }
    }

    data class ProviderOption(val id: String, val name: String, val type: com.olchat.app.domain.model.ProviderType)
    private val _providerOptions = MutableStateFlow<List<ProviderOption>>(emptyList())
    val providerOptions: StateFlow<List<ProviderOption>> = _providerOptions.asStateFlow()

    fun loadProviderOptions() {
        viewModelScope.launch { _providerOptions.value = providerRepo.allActive().map { ProviderOption(it.id, it.displayName, it.type) } }
    }

    fun setProviderConfig(id: String?) {
        val type = _providerOptions.value.firstOrNull { it.id == id }?.type ?: com.olchat.app.domain.model.ProviderType.OPENAI
        update { it.copy(providerConfigId = id, capabilities = factory.get(type).capabilities(it.model.trim().ifBlank { null })) }
        viewModelScope.launch { refreshCapabilities() }
    }

    fun setModel(model: String) {
        update { it.copy(model = model) }
        viewModelScope.launch {
            val config = _state.value.providerConfigId?.let { providerRepo.get(it) }
            val caps = factory.get(config?.type ?: com.olchat.app.domain.model.ProviderType.OPENAI).capabilities(model.trim().ifBlank { config?.model })
            _state.update { st -> st.copy(capabilities = caps, generationSettings = GenerationResolver.clamp(st.generationSettings, caps)) }
        }
    }

    fun setOverrideGeneration(enabled: Boolean) {
        update { it.copy(overrideGeneration = enabled) }
        viewModelScope.launch { refreshCapabilities() }
    }

    fun setGenerationSettings(settings: GenerationSettings) = update { it.copy(generationSettings = settings) }

    fun pickAvatar(uri: Uri) {
        viewModelScope.launch {
            val path = files.importImageFromUri(uri, FileStore.Kind.AVATAR)
            if (path == null) { _state.update { it.copy(error = "Couldn't read that image. Try another photo.") }; return@launch }
            val old = _state.value.avatarPath
            _state.update { it.copy(avatarPath = path, error = null) }
            if (old != null && old != path && old != original?.avatarPath) files.deleteFile(old)
        }
    }

    fun pickWallpaper(uri: Uri) {
        viewModelScope.launch {
            val path = files.importImageFromUri(uri, FileStore.Kind.WALLPAPER)
            if (path == null) { _state.update { it.copy(error = "Couldn't read that image. Try another photo.") }; return@launch }
            update { it.copy(wallpaperOverride = (it.wallpaperOverride ?: WallpaperConfig()).copy(type = WallpaperType.IMAGE, imagePath = path)) }
        }
    }

    fun save() {
        val s = _state.value
        if (s.name.isBlank()) { _state.update { it.copy(error = "Give your character a name.") }; return }
        if (s.useProviderOverride && s.providerConfigId == null) { _state.update { it.copy(error = "Choose a provider for the override, or turn the override off.") }; return }
        viewModelScope.launch {
            val entity = draftEntity(s)
            characters.save(entity)
            mirror.requestBackup()
            _state.update { it.copy(saved = true, isNew = false) }
        }
    }

    fun delete(onDeleted: () -> Unit) {
        viewModelScope.launch {
            characters.delete(_state.value.id)
            mirror.requestBackup()
            onDeleted()
        }
    }

    // ----- AI-assisted creation (same format rule as chat) -----

    fun startAssist(kind: PromptTemplates.AssistKind) = update { it.copy(assistKind = kind, assistBrief = "", assistError = null) }
    fun setAssistBrief(v: String) = update { it.copy(assistBrief = v) }
    fun cancelAssist() = update { it.copy(assistKind = null, assistError = null) }

    fun runAssist() {
        val s = _state.value
        val kind = s.assistKind ?: return
        if (s.assistBrief.isBlank()) { _state.update { it.copy(assistError = "Describe what you want in a few words first.") }; return }
        viewModelScope.launch {
            _state.update { it.copy(assistLoading = true, assistError = null) }
            try {
                val resolved = generator.resolveForCharacter(draftEntity(s).takeIf { s.useProviderOverride }, appSettings)
                    ?: throw ProviderException(ProviderError(ProviderErrorKind.BAD_REQUEST, "No AI provider is set up yet. Add one in Settings → Providers first."))
                val character = PromptCharacter(s.name, s.description, s.personality, s.scenarioText, s.exampleDialogue, s.pronouns)
                val reply = withContext(Dispatchers.Default) { generator.generateText(PromptTemplates.cardAssist(kind, s.assistBrief, character), resolved, maxTokens = minOf(900, resolved.settings.maxTokens.coerceAtLeast(400))) }
                if (reply.isBlank()) throw ProviderException(ProviderError(ProviderErrorKind.UNKNOWN, "The model returned an empty answer. Try again."))
                _state.update { cur ->
                    val applied = when (kind) {
                        PromptTemplates.AssistKind.DESCRIPTION -> cur.copy(description = reply)
                        PromptTemplates.AssistKind.PERSONALITY -> cur.copy(personality = reply)
                        PromptTemplates.AssistKind.GREETING -> cur.copy(greeting = reply)
                        PromptTemplates.AssistKind.EXAMPLE_DIALOGUE -> cur.copy(exampleDialogue = reply)
                    }
                    applied.copy(assistLoading = false, assistKind = null, styleHints = StyleCheck.check(listOf(applied.greeting, applied.exampleDialogue).filter { it.isNotBlank() }.joinToString("\n\n")))
                }
            } catch (e: ProviderException) {
                _state.update { it.copy(assistLoading = false, assistError = "${e.error.message}${e.error.details?.let { d -> " ($d)" } ?: ""}") }
            } catch (e: Exception) {
                _state.update { it.copy(assistLoading = false, assistError = e.message ?: "Couldn't generate that.") }
            }
        }
    }

    // ----- live test chat inside the editor (never saved to the database) -----

    private var testJob: Job? = null
    private val testAccumulated = StringBuilder()
    private var testStopRequested = false

    fun testSend(text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || _state.value.testGenerating) return
        update { it.copy(testTurns = it.testTurns + TestTurn(true, clean), testError = null, testStreaming = "") }
        runTestGeneration()
    }

    fun testStop() {
        if (!_state.value.testGenerating) return
        testStopRequested = true
        testJob?.cancel()
    }

    fun clearTestChat() = update { it.copy(testTurns = emptyList(), testStreaming = null, testError = null) }

    private fun runTestGeneration() {
        testJob?.cancel()
        testStopRequested = false
        testAccumulated.setLength(0)
        testJob = viewModelScope.launch {
            val s = _state.value
            _state.update { it.copy(testGenerating = true, testStreaming = "", testError = null) }
            try {
                val resolved = generator.resolveForCharacter(draftEntity(s).takeIf { s.useProviderOverride }, appSettings)
                    ?: throw ProviderException(ProviderError(ProviderErrorKind.BAD_REQUEST, "No AI provider is set up yet. Add one in Settings → Providers first."))
                val persona = personas.preferred()
                val history = s.testTurns.map { if (it.isUser) ChatMessage(ChatMessage.Role.USER, it.text) else ChatMessage(ChatMessage.Role.ASSISTANT, it.text) }
                val provider = factory.get(resolved.config.type)
                val input = ChatEngineInput(
                    speaker = PromptCharacter(s.name.trim().ifBlank { "Unnamed" }, s.description, s.personality, s.scenarioText, s.exampleDialogue, s.pronouns, when (s.formatRuleMode) { -1 -> null; 0 -> false; else -> true }),
                    persona = persona?.let { PromptPersona(it.name, it.description) }, globalFormatRuleEnabled = appSettings.formatRuleEnabled,
                    history = history, provider = provider,
                    request = ChatRequest(resolved.baseUrl, resolved.model, emptyList(), resolved.settings, resolved.contextLength), apiKey = resolved.apiKey,
                )
                ChatEngine.generate(input).collect { event ->
                    when (event) {
                        is EngineEvent.Token -> { testAccumulated.append(event.text); _state.update { it.copy(testStreaming = testAccumulated.toString()) } }
                        is EngineEvent.Done -> finishTest(false, null)
                        is EngineEvent.Failed -> finishTest(true, event.error)
                    }
                }
            } catch (e: CancellationException) {
                if (testStopRequested) withContext(NonCancellable) { finishTest(false, null) }
                throw e
            } catch (e: ProviderException) {
                finishTest(true, e.error)
            } catch (e: Exception) {
                finishTest(true, ProviderError(ProviderErrorKind.UNKNOWN, "Something went wrong while testing the character", details = e.message))
            }
        }
    }

    private fun finishTest(failed: Boolean, error: ProviderError?) {
        val raw = testAccumulated.toString()
        _state.update { cur ->
            val turns = if (raw.isNotBlank()) cur.testTurns + TestTurn(false, com.olchat.app.domain.format.ScenarioMarkers.strip(raw).trim()) else cur.testTurns
            cur.copy(testGenerating = false, testStreaming = null, testTurns = turns, testError = if (failed) error else null)
        }
    }

    // ----- voice -----

    fun loadVoices() {
        viewModelScope.launch {
            _state.update { it.copy(voicesLoading = true, voicesError = null) }
            val provider = _state.value.ttsProvider?.takeIf { it.isNotBlank() } ?: appSettings.ttsProvider
            val result = tts.listVoices(provider, appSettings)
            result.fold(
                onSuccess = { list -> _state.update { it.copy(voicesLoading = false, voices = list, voicesError = if (list.isEmpty()) "No voices found for $provider. You can still type a voice id." else null) } },
                onFailure = { e -> _state.update { it.copy(voicesLoading = false, voicesError = e.message ?: "Couldn't load voices") } },
            )
        }
    }

    fun previewVoice() {
        val s = _state.value
        if (s.voiceId.isBlank()) { _state.update { it.copy(voicesError = "Enter or pick a voice first.") }; return }
        tts.speak("__preview__", "Hello! This is how I sound in this chat.", s.voiceId.trim(), s.ttsProvider, appSettings)
    }

    fun stopVoice() = tts.stop()
}
