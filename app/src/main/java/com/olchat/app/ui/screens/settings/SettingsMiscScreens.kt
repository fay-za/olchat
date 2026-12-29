package com.olchat.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.db.PersonaEntity
import com.olchat.app.data.mirror.FolderState
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.mirror.MirrorScan
import com.olchat.app.data.mirror.RestoreMode
import com.olchat.app.data.mirror.RestoreOffer
import com.olchat.app.data.repository.PersonaRepository
import com.olchat.app.data.security.KeystoreSecretStore
import com.olchat.app.data.security.SecretStore
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.data.tts.ElevenLabsTtsProvider
import com.olchat.app.data.tts.OpenAiTtsProvider
import com.olchat.app.data.tts.TtsManager
import com.olchat.app.ui.components.BackTopBar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.ConfirmDialog
import com.olchat.app.ui.components.ErrorBanner
import com.olchat.app.ui.components.HelpLine
import com.olchat.app.ui.components.Pill
import com.olchat.app.ui.components.SectionHeader
import com.olchat.app.ui.components.SettingClick
import com.olchat.app.ui.components.SettingSwitch
import com.olchat.app.ui.components.SliderRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

// ======================= Settings root =======================

@HiltViewModel
class SettingsHomeViewModel @Inject constructor(
    settingsRepo: SettingsRepository,
    private val personas: PersonaRepository,
    private val mirror: MirrorManager,
    private val tts: TtsManager,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val personaList: StateFlow<List<PersonaEntity>> = personas.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _cacheBytes = MutableStateFlow(0L)
    val cacheBytes: StateFlow<Long> = _cacheBytes.asStateFlow()
    fun refresh() { _cacheBytes.value = tts.cacheSizeBytes() }
    fun clearTtsCache() { tts.clearCache(); _cacheBytes.value = 0L }
    fun setDefaultPersona(id: String) { viewModelScope.launch { personas.setDefault(id) } }
    fun deletePersona(id: String) { viewModelScope.launch { personas.delete(id); mirror.requestBackup() } }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(private val settingsRepo: SettingsRepository, private val secrets: SecretStore) : ViewModel() {
    val settings: StateFlow<AppSettings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    fun hasElevenLabsKey(): Boolean = !secrets.get(KeystoreSecretStore.ELEVENLABS_KEY).isNullOrBlank()
    fun hasOpenAiTtsKey(): Boolean = !secrets.get(KeystoreSecretStore.OPENAI_TTS_KEY).isNullOrBlank()
    fun saveElevenLabsKey(v: String) { if (v.isNotBlank()) secrets.put(KeystoreSecretStore.ELEVENLABS_KEY, v.trim()) }
    fun removeElevenLabsKey() { secrets.remove(KeystoreSecretStore.ELEVENLABS_KEY) }
    fun saveOpenAiTtsKey(v: String) { if (v.isNotBlank()) secrets.put(KeystoreSecretStore.OPENAI_TTS_KEY, v.trim()) }
    fun removeOpenAiTtsKey() { secrets.remove(KeystoreSecretStore.OPENAI_TTS_KEY) }
    fun setInstantReplies(v: Boolean) { viewModelScope.launch { settingsRepo.setInstantReplies(v) } }
    fun setNewLine(v: Boolean) { viewModelScope.launch { settingsRepo.setStartSegmentsOnNewLine(v) } }
    fun setShowAsterisks(v: Boolean) { viewModelScope.launch { settingsRepo.setShowAsterisks(v) } }
    fun setShowQuotes(v: Boolean) { viewModelScope.launch { settingsRepo.setShowQuotes(v) } }
    fun setFormatRule(v: Boolean) { viewModelScope.launch { settingsRepo.setFormatRuleEnabled(v) } }
    fun setSpoilerSafe(v: Boolean) { viewModelScope.launch { settingsRepo.setScenarioSpoilerSafe(v) } }
    fun setProgressIndicator(v: Boolean) { viewModelScope.launch { settingsRepo.setScenarioProgressIndicator(v) } }
    fun setAutoSpeak(v: Boolean) { viewModelScope.launch { settingsRepo.setAutoSpeak(v) } }
    fun setAlsoReadActions(v: Boolean) { viewModelScope.launch { settingsRepo.setAlsoReadActions(v) } }
    fun setJudge(enabled: Boolean, everyN: Int) { viewModelScope.launch { settingsRepo.setScenarioJudge(enabled, everyN) } }
    fun setTtsProvider(v: String) { viewModelScope.launch { settingsRepo.setTtsProvider(v) } }
    fun setElevenModel(v: String) { viewModelScope.launch { settingsRepo.setElevenLabs(v, settings.value.elevenLabsStability, settings.value.elevenLabsSimilarity) } }
    fun setStability(v: Float) { viewModelScope.launch { settingsRepo.setElevenLabs(settings.value.elevenLabsModel, v, settings.value.elevenLabsSimilarity) } }
    fun setSimilarity(v: Float) { viewModelScope.launch { settingsRepo.setElevenLabs(settings.value.elevenLabsModel, settings.value.elevenLabsStability, v) } }
    fun setOpenAiModel(v: String) { viewModelScope.launch { settingsRepo.setOpenAiTts(v, settings.value.openAiTtsVoice) } }
    fun setOpenAiVoice(v: String) { viewModelScope.launch { settingsRepo.setOpenAiTts(settings.value.openAiTtsModel, v) } }
    fun setCacheLimit(mb: Int) { viewModelScope.launch { settingsRepo.setTtsCacheLimitMb(mb) } }
    fun setFolderAutoSave(v: Boolean) { viewModelScope.launch { settingsRepo.setFolderAutoSave(v) } }
    fun setFolderPromptDismissed() { viewModelScope.launch { settingsRepo.setFolderPromptDismissed(true) } }
}

@Composable
fun SettingsScreen(
    onOpenProviders: () -> Unit, onOpenCharacters: () -> Unit, onOpenVoice: () -> Unit, onOpenAppearance: () -> Unit,
    onOpenData: () -> Unit, onOpenGeneral: () -> Unit, onOpenAccount: () -> Unit = {}, onOpenServer: () -> Unit = {},
    onOpenFriends: () -> Unit = {}, vm: SettingsHomeViewModel = hiltViewModel(),
) {
    val settings by vm.settings.collectAsState()
    val personas by vm.personaList.collectAsState()
    val cache by vm.cacheBytes.collectAsState()
    LaunchedEffect(Unit) { vm.refresh() }
    val voiceLabel = when (settings.ttsProvider) { "elevenlabs" -> "ElevenLabs"; "openai" -> "OpenAI TTS"; else -> "Android built-in (free, offline)" }
    val themeName = com.olchat.app.domain.theme.ThemeCatalog.builtInName(settings.appearance.themeId).let { if (it == settings.appearance.themeId) if (settings.appearance.themeId == "system") "Follow system" else it else it }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).padding(bottom = 24.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = onOpenProviders) {
            Text("Providers", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("AI services, API keys, models and generation settings", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = onOpenCharacters) {
            Text("Characters", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Message-format default, personas, scenario options", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = onOpenVoice) {
            Text("Voice", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(voiceLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = onOpenAppearance) {
            Text("Appearance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Themes, colours, text styles, bubbles, wallpapers", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = onOpenData) {
            Text("Data and storage", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Folder backup that survives uninstalling, restore, delete saved data", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = onOpenFriends) {
            Text("Friends", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Mutual friends, friend requests and group chat invitations", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = onOpenAccount) {
            Text("Account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                if (settings.serverUsername.isNotBlank()) "Signed in as ${settings.serverUsername} — sync, password, delete account"
                else "Sign in or create an account for cloud sync and publishing",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = onOpenServer) {
            Text("Server and sync", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                if (settings.lastSyncAt > 0) "Server address, automatic sync, publish settings — last sync ${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(settings.lastSyncAt))}"
                else "Server address (${settings.serverUrl}), automatic sync, publish settings",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
            )
        }
        CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = onOpenGeneral) {
            Text("General", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Chat behavior, Instant replies, message display", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HelpLine("OLChat is free: there are no paywalls, subscriptions, message limits, cooldowns or waiting rooms.")
    }
}

// ======================= General =======================

@Composable
fun GeneralSettingsScreen(onBack: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsState()
    Scaffold(topBar = { BackTopBar("General", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            SectionHeader("Chat behavior")
            SettingSwitch(
                "Instant replies", "Wait for the full reply, then show it word by word. While the reply is being generated you'll see a typing indicator instead of half-written text.",
                s.instantReplies, vm::setInstantReplies, infoTitle = "Instant replies",
                infoText = "When this is on, OLChat still streams the reply in the background so Stop works and partial text is kept, but nothing is shown until the reply is complete. Then the message unfolds one word every 100 ms inside a single bubble, with the same action and dialogue styling. Tap the message to show it instantly. Turn it off to watch words appear live as the model writes them. Leaving the chat or rotating mid-reveal simply shows the complete message — the animation is only visual, and the full text is saved first.",
            )
            HelpLine("Reveal speed is 100 ms per word. Tap a revealing message to show it instantly; the system “remove animations” setting is respected.")

            SectionHeader("Message display")
            SettingSwitch("Start each segment on a new line", "Actions and dialogue each get their own line instead of flowing inline.", s.startSegmentsOnNewLine, vm::setNewLine)
            SettingSwitch("Show asterisks", "Show the *asterisks* around actions instead of hiding them.", s.showAsterisks, vm::setShowAsterisks)
            SettingSwitch("Show quotation marks", "Show the \"quotes\" around spoken dialogue instead of hiding them.", s.showQuotes, vm::setShowQuotes)
            HelpLine("Colours, bold/italic/underline and relative sizes for actions and dialogue are part of your theme — edit them in Appearance → theme editor.")

            SectionHeader("Updates")
            UpdateCheckRow()
        }
    }
}

// ======================= Characters, personas and scenarios =======================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CharactersSettingsScreen(onBack: () -> Unit, onNewPersona: () -> Unit, onEditPersona: (String) -> Unit, vm: SettingsViewModel = hiltViewModel(), homeVm: SettingsHomeViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsState()
    val personas by homeVm.personaList.collectAsState()
    var deleteTarget by remember { mutableStateOf<PersonaEntity?>(null) }
    Scaffold(topBar = { BackTopBar("Characters", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            SectionHeader("Message format rule")
            SettingSwitch(
                "Message format rule by default", "New and existing characters follow the rule unless they turn it off themselves.",
                s.formatRuleEnabled, vm::setFormatRule, infoTitle = "Message format rule",
                infoText = "The rule tells the model to write actions in *asterisks* in third person (*Mira tilts her head.*) and speech in \"double quotes\" in first person (\"I missed you more than I expected.\"), keeping one tense. It is added silently to every chat's instructions and overrides conflicting style in imported cards, greetings, example dialogue and scenario text — stored text is never rewritten. Characters can turn it off (for example a first-person narrator); your own messages are never rewritten or checked.",
            )
            HelpLine("Each character can override this on its edit screen (Follow global / Off / On). AI-assisted creation and scenario instructions follow the same format.")

            SectionHeader("Personas")
            HelpLine("Personas describe who you are in the story. A chat uses its own chosen persona, otherwise your default one.")
            personas.forEach { p ->
                CardBox(modifier = Modifier.padding(vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            if (p.isDefault) Text("Default persona", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            if (p.description.isNotBlank()) Text(p.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { onEditPersona(p.id) }) { Text("Edit") }
                        if (!p.isDefault) TextButton(onClick = { homeVm.setDefaultPersona(p.id) }) { Text("Make default") }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { deleteTarget = p }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if (personas.isEmpty()) HelpLine("No personas yet.")
            OutlinedButton(onClick = onNewPersona, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("New persona") }

            SectionHeader("Scenarios")
            SettingSwitch("Spoiler-safe progress", "Hide upcoming story beats in the chat's scenario sheet until you choose to reveal them.", s.scenarioSpoilerSafe, vm::setSpoilerSafe)
            SettingSwitch("Show milestone progress in chat", "A subtle “Milestone 2 of 5” label in the chat's top bar.", s.scenarioProgressIndicator, vm::setProgressIndicator)
            SettingSwitch(
                "Judge call", "Every few replies, a separate lightweight call checks whether the current story beat has happened. Off by default; useful for models that forget the hidden marker.",
                s.scenarioJudgeEnabled, { v -> vm.setJudge(v, s.scenarioJudgeEveryN) },
            )
            if (s.scenarioJudgeEnabled) {
                SliderRow(
                    "Check every N character replies", "${s.scenarioJudgeEveryN}", s.scenarioJudgeEveryN.toFloat(), 1f..20f, { v -> vm.setJudge(true, v.toInt()) }, steps = 18,
                    description = "Each check is one small extra request to the same provider.",
                )
            }
        }
    }
    deleteTarget?.let { p -> ConfirmDialog("Delete persona", "Delete “${p.name}”?", "Delete", destructive = true, onConfirm = { homeVm.deletePersona(p.id) }, onDismiss = { deleteTarget = null }) }
}

// ======================= Voice (TTS) =======================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceSettingsScreen(onBack: () -> Unit, vm: SettingsViewModel = hiltViewModel(), homeVm: SettingsHomeViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsState()
    val cacheBytes by homeVm.cacheBytes.collectAsState()
    var hasEleven by remember { mutableStateOf(false) }
    var hasOpenAi by remember { mutableStateOf(false) }
    var elevenInput by remember { mutableStateOf("") }
    var openAiInput by remember { mutableStateOf("") }
    fun refreshKeys() { hasEleven = vm.hasElevenLabsKey(); hasOpenAi = vm.hasOpenAiTtsKey() }
    LaunchedEffect(Unit) { refreshKeys(); homeVm.refresh() }

    Scaffold(topBar = { BackTopBar("Voice", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            SectionHeader("Text-to-speech service")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Android built-in · free", selected = s.ttsProvider == "android") { vm.setTtsProvider("android") }
                Pill("ElevenLabs", selected = s.ttsProvider == "elevenlabs") { vm.setTtsProvider("elevenlabs") }
                Pill("OpenAI TTS (optional)", selected = s.ttsProvider == "openai") { vm.setTtsProvider("openai") }
            }
            HelpLine(
                when (s.ttsProvider) {
                    "elevenlabs" -> "ElevenLabs uses your own API key and bills you directly for synthesized characters. Generated audio is cached so replaying a message or repeating a phrase doesn't cost extra credits."
                    "openai" -> "OpenAI TTS uses your own OpenAI API key and bills you directly. Generated audio is cached on the device."
                    else -> "Android's built-in engine is free, works offline and needs no key. Voices depend on your device's speech settings (Settings → Accessibility → Text-to-speech output)."
                },
            )

            if (s.ttsProvider == "elevenlabs") {
                SectionHeader("ElevenLabs")
                KeyBox(label = "ElevenLabs API key", value = elevenInput, onChange = { elevenInput = it }, hasKey = hasEleven, hint = "Create a key at elevenlabs.io → Developers → API keys. It is stored only in Keystore-backed encrypted storage on this phone.",
                    onSave = { vm.saveElevenLabsKey(elevenInput); elevenInput = ""; refreshKeys() },
                    onRemove = { vm.removeElevenLabsKey(); refreshKeys() })
                Text("Model", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ElevenLabsTtsProvider.MODELS.forEach { m -> Pill(m, selected = s.elevenLabsModel == m) { vm.setElevenModel(m) } }
                }
                SliderRow("Stability", "%.2f".format(s.elevenLabsStability), s.elevenLabsStability, 0f..1f, vm::setStability, description = "Higher = steadier, more consistent delivery; lower = more expressive and variable.")
                SliderRow("Similarity", "%.2f".format(s.elevenLabsSimilarity), s.elevenLabsSimilarity, 0f..1f, vm::setSimilarity, description = "How closely to stick to the chosen voice's character. Very high values can sound less natural on long text.")
            }
            if (s.ttsProvider == "openai") {
                SectionHeader("OpenAI TTS")
                KeyBox(label = "OpenAI API key", value = openAiInput, onChange = { openAiInput = it }, hasKey = hasOpenAi, hint = "Use a key from platform.openai.com → API keys. Stored encrypted on this device only.",
                    onSave = { vm.saveOpenAiTtsKey(openAiInput); openAiInput = ""; refreshKeys() },
                    onRemove = { vm.removeOpenAiTtsKey(); refreshKeys() })
                Text("Model", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OpenAiTtsProvider.MODELS.forEach { m -> Pill(m, selected = s.openAiTtsModel == m) { vm.setOpenAiModel(m) } }
                }
                Text("Default voice (a character can choose its own)", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OpenAiTtsProvider.VOICES.forEach { v -> Pill(v, selected = s.openAiTtsVoice == v) { vm.setOpenAiVoice(v) } }
                }
            }

            SectionHeader("Reading")
            SettingSwitch("Auto-speak new replies", "Start reading a reply aloud as soon as it is revealed (or as soon as it finishes if Instant replies is off).", s.autoSpeak, vm::setAutoSpeak)
            SettingSwitch("Also read actions", "By default only dialogue is spoken, without quote marks. Turn this on to read *action* text too.", s.alsoReadActions, vm::setAlsoReadActions)

            SectionHeader("Audio cache")
            Text("Cached audio: ${"%.1f".format(cacheBytes / (1024.0 * 1024.0))} MB", style = MaterialTheme.typography.bodyMedium)
            SliderRow("Cache size limit", "${s.ttsCacheLimitMb} MB", s.ttsCacheLimitMb.toFloat(), 10f..500f, { v -> vm.setCacheLimit(v.toInt()) }, description = "Oldest-played clips are removed first when the cache exceeds this size.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { homeVm.refresh() }, modifier = Modifier.weight(1f)) { Text("Recalculate size") }
                OutlinedButton(onClick = { homeVm.clearTtsCache(); homeVm.refresh() }, modifier = Modifier.weight(1f)) { Text("Clear cache") }
            }
            HelpLine("Speech happens through media volume and pauses automatically when a call or another app takes over audio focus. Cached audio is never written to the backup folder.")
        }
    }
}

@Composable
private fun KeyBox(label: String, value: String, onChange: (String) -> Unit, hasKey: Boolean, hint: String, onSave: () -> Unit, onRemove: () -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        visualTransformation = PasswordVisualTransformation(), placeholder = { Text(if (hasKey) "A key is saved — type to replace it" else "Paste your key") },
        supportingText = { Text(if (hasKey) "Key saved securely on this device." else "No key saved yet.") },
    )
    HelpLine(hint)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onSave, enabled = value.isNotBlank()) { Text("Save key") }
        if (hasKey) TextButton(onClick = onRemove) { Text("Remove key", color = MaterialTheme.colorScheme.error) }
    }
}

// ======================= Data and storage (persistent folder mirror) =======================

data class DataStorageState(
    val folderState: FolderState = FolderState.NOT_CHOSEN,
    val folderName: String? = null,
    val folderSizeBytes: Long = 0,
    val busy: Boolean = false,
    val message: String? = null,
    val messageDetails: String? = null,
    val offer: RestoreOffer? = null,
    val offerScan: MirrorScan? = null,
    val actionsRun: Int = 0,
)

@HiltViewModel
class DataStorageViewModel @Inject constructor(
    private val settingsRepo: SettingsRepository,
    private val mirror: MirrorManager,
) : ViewModel() {
    private val _state = MutableStateFlow(DataStorageState())
    val state: StateFlow<DataStorageState> = _state.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            val s = settingsRepo.current()
            val state = mirror.folderState(s)
            val name = s.mirrorFolderUri?.let { android.net.Uri.parse(it).lastPathSegment?.substringAfterLast(':')?.ifBlank { "OLChat" } ?: it }
            val size = if (state == FolderState.READY) mirror.folderSizeBytes() else 0L
            _state.value = _state.value.copy(folderState = state, folderName = name, folderSizeBytes = size)
        }
    }

    /** Called after the user picked (or re-picked) the folder and the persistable permission was taken. */
    fun onFolderChosen(uri: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null, messageDetails = null)
            settingsRepo.setMirrorFolder(uri)
            // First save: record where the folder is (the binding itself is device-local and not part of the snapshot's overwritten settings).
            val scan = mirror.scan(uri)
            val decision = RestorePlannerBridge.decide(mirror.databaseHasData(), scan?.hasData == true)
            _state.value = _state.value.copy(busy = false, offer = decision.takeIf { it != RestoreOffer.NONE }, offerScan = scan?.takeIf { it.hasData }, message = if (decision == RestoreOffer.NONE) "Folder connected. OLChat will keep a copy of your data there." else null)
            refresh()
        }
    }

    fun backupNow() {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null, messageDetails = null)
            val report = runCatching { mirror.backupNow() }.getOrNull()
            _state.value = _state.value.copy(
                busy = false,
                message = if (report != null) "Backup complete: ${report.manifest.counts.characters} characters, ${report.manifest.counts.chats} chats, ${report.manifest.counts.personas} personas, ${report.manifest.counts.scenarios} scenarios, ${report.manifest.counts.themes} themes, ${report.manifest.counts.providers} provider configs. (${report.filesWritten} files written) — API keys are never included."
                else "Couldn't write to the folder. Check that it still exists and that OLChat has access, then choose it again.",
            )
            refresh()
        }
    }

    fun restoreFromFolder() {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null, messageDetails = null)
            val scan = mirror.scan()
            if (scan == null || !scan.hasData) {
                _state.value = _state.value.copy(busy = false, message = "No OLChat data was found in the folder.")
                return@launch
            }
            val decision = RestorePlannerBridge.decide(mirror.databaseHasData(), true)
            _state.value = _state.value.copy(busy = false, offer = decision, offerScan = scan)
        }
    }

    fun restore(mode: RestoreMode) {
        val scan = _state.value.offerScan ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, offer = null, offerScan = null, message = null, messageDetails = null)
            val report = runCatching { mirror.restore(scan, mode) }.getOrNull()
            if (report == null) {
                _state.value = _state.value.copy(busy = false, message = "Restore failed. The folder may have been changed or access was lost — choose the folder again and retry.", actionsRun = _state.value.actionsRun + 1)
            } else {
                val skipped = scan.skipped
                _state.value = _state.value.copy(
                    busy = false,
                    message = "Restored ${scan.characters.size} characters, ${scan.chats.size} chats, ${scan.personas.size} personas, ${scan.scenarios.size} scenarios, ${scan.themes.size} themes and ${scan.providers.size} provider configs (${mode.name.lowercase()})." +
                        if (skipped.isNotEmpty()) " Skipped ${skipped.size} file(s):" else " API keys are never stored in the folder, so re-enter them under Providers if needed.",
                    messageDetails = skipped.takeIf { it.isNotEmpty() }?.joinToString("\n") { "${it.path}: ${it.reason}" },
                    actionsRun = _state.value.actionsRun + 1,
                )
            }
            refresh()
        }
    }

    fun dismissOffer() { _state.value = _state.value.copy(offer = null, offerScan = null) }

    fun deleteSavedData(onlyChats: Boolean) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null, messageDetails = null)
            val result = runCatching { mirror.deleteSavedData(onlyChats) }
            _state.value = _state.value.copy(
                busy = false,
                message = if (result.isSuccess) (if (onlyChats) "Deleted the saved chats from the folder. Characters, personas, scenarios, themes, settings and provider configs were kept." else "Deleted all saved OLChat data from the folder. Your data on this phone is untouched.")
                else "Couldn't delete from the folder. Choose the folder again and retry.",
            )
            refresh()
        }
    }

    fun setAutoSave(v: Boolean) { viewModelScope.launch { settingsRepo.setFolderAutoSave(v) } }
}

object RestorePlannerBridge {
    fun decide(dbHasData: Boolean, folderHasData: Boolean) = com.olchat.app.data.mirror.RestorePlanner.decide(dbHasData, folderHasData)
}

@Composable
fun DataStorageScreen(onBack: () -> Unit, vm: DataStorageViewModel = hiltViewModel(), settingsVm: SettingsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    val settings by settingsVm.settings.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var deleteDialog by remember { mutableStateOf(false) }
    val folderPicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            vm.onFolderChosen(uri.toString())
        }
    }
    LaunchedEffect(s.actionsRun) { vm.refresh() }

    Scaffold(topBar = { BackTopBar("Data and storage", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            SectionHeader("Persistent folder (survives uninstalling)")
            HelpLine("Android deletes private app storage when you uninstall OLChat, so the app also mirrors your data as normal files in a folder you choose — suggested: an “OLChat” folder inside Documents. Pick or create the folder in the system picker. No broad storage permission is requested.")
            CardBox {
                Text(
                    when (s.folderState) {
                        FolderState.NOT_CHOSEN -> "No folder chosen yet. If you uninstall the app now, your characters, chats and settings on this phone are lost."
                        FolderState.PERMISSION_LOST -> "Folder access was lost (for example after reinstalling the app). Choose the folder again to reconnect it and restore your data."
                        FolderState.READY -> "Folder: ${s.folderName ?: "OLChat"} · ${"%.1f".format(s.folderSizeBytes / (1024.0 * 1024.0))} MB"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (s.folderState == FolderState.PERMISSION_LOST) Text("Your saved files are still there — OLChat just needs permission to read them again.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { folderPicker.launch(null) }, enabled = !s.busy, modifier = Modifier.weight(1f)) { Text(if (s.folderState == FolderState.READY) "Change folder" else "Choose folder") }
                    if (s.folderState == FolderState.READY) OutlinedButton(onClick = vm::backupNow, enabled = !s.busy, modifier = Modifier.weight(1f)) { Text("Back up now") }
                }
                if (s.busy) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text("Working…", style = MaterialTheme.typography.bodySmall) }
            }
            if (s.folderState == FolderState.READY) {
                SettingSwitch("Auto-save changes", "Mirror changes a moment after they happen (debounced, small atomic file writes).", settings.folderAutoSave, vm::setAutoSave)
                OutlinedButton(onClick = vm::restoreFromFolder, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text("Restore from folder") }
                HelpLine("If the phone already has data, you'll be asked whether to merge (newest version of each item wins) or replace it.")
                HelpLine("Saved: characters (as Character Card V2 + avatars), chats and messages with alternates and pinned memories, personas, scenarios with progress, custom themes, appearance and wallpaper settings, app settings, provider configurations WITHOUT API keys, and generation settings. TTS audio cache is not saved. API keys, tokens and passwords are never written to the folder.")
                HelpLine("These files are readable by you and by any other app you grant access to, and they are NOT encrypted. Keep that in mind for private chats and characters.")
                TextButton(onClick = { deleteDialog = true }, enabled = !s.busy) { Text("Delete saved data…", color = MaterialTheme.colorScheme.error) }
            }
            s.message?.let { ErrorBanner(it, modifier = Modifier.padding(top = 8.dp), details = s.messageDetails) }
        }
    }

    s.offer?.let { offer ->
        val scan = s.offerScan
        AlertDialog(
            onDismissRequest = vm::dismissOffer,
            title = { Text(if (offer == RestoreOffer.RESTORE) "Restore my data?" else "Merge or replace?") },
            text = {
                Column {
                    Text(
                        if (offer == RestoreOffer.RESTORE) "This folder contains OLChat data and the app's database is empty. Restore it now?"
                        else "Both this phone and the folder contain OLChat data. “Merge” keeps the newest version of every character, chat, persona, scenario and setting from both sides. “Replace” wipes the data on this phone and uses the folder's data instead.",
                    )
                    scan?.let { Text("Folder: ${it.characters.size} characters, ${it.chats.size} chats, ${it.personas.size} personas, ${it.scenarios.size} scenarios, ${it.themes.size} themes, ${it.providers.size} provider configs." + if (it.skipped.isNotEmpty()) " ${it.skipped.size} file(s) will be skipped (corrupt or from a newer version)." else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
                    Text("API keys are never stored in the folder, so you may need to re-enter them.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = {
                Row {
                    if (offer == RestoreOffer.MERGE_OR_REPLACE) TextButton(onClick = { vm.restore(RestoreMode.MERGE) }) { Text("Merge") }
                    TextButton(onClick = { vm.restore(if (offer == RestoreOffer.RESTORE) RestoreMode.REPLACE else RestoreMode.REPLACE) }) { Text(if (offer == RestoreOffer.RESTORE) "Restore" else "Replace") }
                }
            },
            dismissButton = { TextButton(onClick = vm::dismissOffer) { Text("Cancel") } },
        )
    }

    if (deleteDialog) DeleteSavedDataDialog(onDismiss = { deleteDialog = false }, onDelete = { onlyChats -> vm.deleteSavedData(onlyChats) })
}

@Composable
private fun DeleteSavedDataDialog(onDismiss: () -> Unit, onDelete: (onlyChats: Boolean) -> Unit) {
    var typed by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete saved data") },
        text = {
            Column {
                Text("This deletes the OLChat files inside your chosen folder. Uninstalling the app does NOT delete that folder — use this to remove it. Your data on this phone stays where it is.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Text("Type DELETE to confirm:", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = typed, onValueChange = { typed = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onDelete(true); onDismiss() }, enabled = typed == "DELETE") { Text("Delete only chats") }
                TextButton(onClick = { onDelete(false); onDismiss() }, enabled = typed == "DELETE") { Text("Delete everything", color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
