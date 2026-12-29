package com.olchat.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.db.ProviderConfigEntity
import com.olchat.app.data.providers.ProviderFactory
import com.olchat.app.data.providers.ProviderErrors
import com.olchat.app.data.repository.ProviderConfigRepository
import com.olchat.app.data.repository.ProviderHints
import com.olchat.app.data.repository.defaultBaseFor
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.domain.model.GenerationResolver
import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.model.ProviderCapabilities
import com.olchat.app.domain.model.ProviderType
import com.olchat.app.domain.provider.ProviderError
import com.olchat.app.domain.provider.ProviderException
import com.olchat.app.ui.components.BackTopBar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.ConfirmDialog
import com.olchat.app.ui.components.EmptyState
import com.olchat.app.ui.components.ErrorBanner
import com.olchat.app.ui.components.HelpLine
import com.olchat.app.ui.components.Pill
import com.olchat.app.ui.components.SectionHeader
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ProvidersViewModel @Inject constructor(private val repo: ProviderConfigRepository, settingsRepo: SettingsRepository) : ViewModel() {
    val configs: StateFlow<List<ProviderConfigEntity>> = repo.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val settings: StateFlow<AppSettings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    private val _keyFlags = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val keyFlags: StateFlow<Map<String, Boolean>> = _keyFlags.asStateFlow()

    init { viewModelScope.launch { configs.collect { list -> _keyFlags.value = list.associate { it.id to repo.hasApiKey(it.id) } } } }

    fun setDefault(id: String) { viewModelScope.launch { repo.setDefault(id) } }
    fun delete(id: String) { viewModelScope.launch { repo.delete(id) } }
    fun newId(): String = repo.newId()
}

@Composable
fun ProvidersScreen(onBack: () -> Unit, onOpen: (String) -> Unit, vm: ProvidersViewModel = hiltViewModel()) {
    val configs by vm.configs.collectAsState()
    val settings by vm.settings.collectAsState()
    val keyFlags by vm.keyFlags.collectAsState()
    var deleteTarget by remember { mutableStateOf<ProviderConfigEntity?>(null) }
    Scaffold(topBar = { BackTopBar("Providers", onBack) }) { padding ->
        LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), modifier = Modifier.fillMaxSize().padding(padding)) {
            item {
                HelpLine("Add the AI services OLChat can talk to. Your choice here becomes the global default; a character or a single chat can override it. API keys are stored only in this phone's Keystore-backed encrypted storage — never in backups, exports or the data folder.")
                Spacer(Modifier.height(6.dp))
                Button(onClick = { onOpen("new") }, modifier = Modifier.fillMaxWidth()) { Text("Add provider") }
                Spacer(Modifier.height(8.dp))
            }
            if (configs.isEmpty()) {
                item { EmptyState("No providers yet", "Tap “Add provider” to connect Ollama on your computer, OpenAI, Claude (Anthropic) or any OpenAI-compatible service. Everything in OLChat is free; cloud providers bill you directly for their own usage.") }
            }
            items(configs, key = { it.id }) { c ->
                val isDefault = settings.defaultProviderConfigId == c.id
                CardBox(modifier = Modifier.padding(vertical = 5.dp), onClick = { onOpen(c.id) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("${c.type.label} · ${c.model.ifBlank { "no model chosen" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (ProviderHints.showBaseUrl(c.type)) Text(defaultBaseFor(c.type, c.baseUrl), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val keyState = when {
                                c.type == ProviderType.OLLAMA -> "No API key needed"
                                keyFlags[c.id] == true -> "API key saved securely on this device"
                                c.type == ProviderType.OPENAI_COMPATIBLE -> "No API key set (optional for this type)"
                                else -> "No API key saved yet — tap to add it"
                            }
                            Text(keyState, style = MaterialTheme.typography.labelSmall, color = if (c.type != ProviderType.OLLAMA && keyFlags[c.id] != true && c.type != ProviderType.OPENAI_COMPATIBLE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (isDefault) Text("Default", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    if (!isDefault) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { vm.setDefault(c.id) }) { Text("Make global default") }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { deleteTarget = c }) { Icon(Icons.Outlined.Delete, contentDescription = "Delete ${c.displayName}") }
                        }
                    } else {
                        Row { Spacer(Modifier.weight(1f)); IconButton(onClick = { deleteTarget = c }) { Icon(Icons.Outlined.Delete, contentDescription = "Delete ${c.displayName}") } }
                    }
                    Text("Tap to edit connection, model and generation settings.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    deleteTarget?.let { c ->
        ConfirmDialog(
            "Delete provider", "Delete “${c.displayName}”? Its stored API key is erased from this device. Chats using it fall back to your other providers.",
            "Delete", destructive = true, onConfirm = { vm.delete(c.id) }, onDismiss = { deleteTarget = null },
        )
    }
}

sealed interface TestResult {
    data object Ok : TestResult
    data class Fail(val error: ProviderError) : TestResult
}

data class ProviderFormState(
    val loading: Boolean = true,
    val editing: Boolean = false,
    val configId: String? = null,
    val type: ProviderType? = null,
    val displayName: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val hasStoredKey: Boolean = false,
    val removeStoredKey: Boolean = false,
    val model: String = "",
    val contextLength: String = "",
    val settings: GenerationSettings = GenerationSettings.RECOMMENDED,
    val capabilities: ProviderCapabilities = ProviderCapabilities(),
    val models: List<String> = emptyList(),
    val loadingModels: Boolean = false,
    val modelsError: String? = null,
    val testing: Boolean = false,
    val testResult: TestResult? = null,
    val manualModel: Boolean = false,
    val error: String? = null,
    val saved: Boolean = false,
    val deleted: Boolean = false,
)

@HiltViewModel
class ProviderFormViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repo: ProviderConfigRepository,
    private val factory: ProviderFactory,
) : ViewModel() {
    private val configId: String? = savedStateHandle.get<String>("configId")?.takeIf { it.isNotBlank() && it != "new" }
    private val _state = MutableStateFlow(ProviderFormState())
    val state: StateFlow<ProviderFormState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val c = configId?.let { repo.get(it) }
            if (c == null) {
                _state.value = ProviderFormState(loading = false)
            } else {
                val caps = factory.get(c.type).capabilities(c.model)
                _state.value = ProviderFormState(
                    loading = false, editing = true, configId = c.id, type = c.type, displayName = c.displayName, baseUrl = c.baseUrl,
                    hasStoredKey = repo.hasApiKey(c.id), model = c.model, contextLength = c.contextLength?.toString().orEmpty(),
                    settings = c.generationSettings, capabilities = caps,
                )
                if (c.model.isNotBlank()) fetchModels(silent = true)
            }
        }
    }

    private fun storedKey(s: ProviderFormState): String? = if (s.hasStoredKey && !s.removeStoredKey) s.configId?.let { repo.apiKey(it) } else null
    private fun effectiveKey(s: ProviderFormState): String? = s.apiKey.trim().takeIf { it.isNotEmpty() } ?: storedKey(s)

    fun setType(type: ProviderType) = _state.update { s ->
        if (s.editing) s else {
            val caps = factory.get(type).capabilities(s.model.ifBlank { null })
            s.copy(type = type, displayName = if (s.displayName.isBlank() || ProviderType.entries.any { it.label == s.displayName }) type.label else s.displayName, capabilities = caps, settings = GenerationResolver.clamp(s.settings, caps), testResult = null, models = emptyList(), modelsError = null, error = null)
        }
    }
    fun setDisplayName(v: String) = _state.update { it.copy(displayName = v) }
    fun setBaseUrl(v: String) = _state.update { it.copy(baseUrl = v, testResult = null, error = null) }
    fun setApiKey(v: String) = _state.update { it.copy(apiKey = v, testResult = null, error = null) }
    fun removeStoredKey() = _state.update { it.copy(apiKey = "", hasStoredKey = false, removeStoredKey = true, testResult = null) }
    fun setContextLength(v: String) = _state.update { it.copy(contextLength = v.filter { c -> c.isDigit() }.take(7)) }
    fun setManualModel(v: Boolean) = _state.update { it.copy(manualModel = v) }
    fun setSettings(s: GenerationSettings) = _state.update { it.copy(settings = s) }
    fun clearError() = _state.update { it.copy(error = null) }

    fun setModel(v: String) = _state.update { s ->
        val type = s.type ?: return@update s
        val caps = factory.get(type).capabilities(v.trim().ifBlank { null })
        s.copy(model = v, capabilities = caps, settings = GenerationResolver.clamp(s.settings, caps), error = null)
    }

    private fun addressError(s: ProviderFormState): String? {
        val type = s.type ?: return "Choose a provider type first."
        if (type == ProviderType.OLLAMA && s.baseUrl.isBlank()) return "Enter the address of the computer or server running Ollama, for example http://192.168.1.20:11434."
        if (type == ProviderType.OPENAI_COMPATIBLE && s.baseUrl.isBlank()) return "Enter the base URL of your endpoint, usually ending in /v1."
        val warning = ProviderHints.cleartextWarning(type, s.baseUrl)
        if (warning != null && warning.startsWith("Plain http:// is only allowed")) return warning
        return null
    }

    fun test() {
        val s = _state.value
        val type = s.type ?: return
        val problem = addressError(s)
        if (problem != null) { _state.update { it.copy(error = problem) }; return }
        if (type != ProviderType.OLLAMA && type != ProviderType.OPENAI_COMPATIBLE && effectiveKey(s).isNullOrBlank()) {
            _state.update { it.copy(error = "Paste your API key first.") }; return
        }
        viewModelScope.launch {
            _state.update { it.copy(testing = true, testResult = null, error = null) }
            val result = repo.testConnection(type, s.baseUrl, effectiveKey(s))
            val outcome = result.fold(
                onSuccess = { TestResult.Ok },
                onFailure = { TestResult.Fail((it as? ProviderException)?.error ?: ProviderErrors.fromThrowable(it)) },
            )
            _state.update { it.copy(testing = false, testResult = outcome) }
            if (outcome is TestResult.Ok) fetchModels(silent = true)
        }
    }

    fun fetchModels(silent: Boolean = false) {
        val s = _state.value
        val type = s.type ?: return
        if (addressError(s) != null) return
        viewModelScope.launch {
            _state.update { it.copy(loadingModels = true, modelsError = null) }
            val result = repo.listModels(type, s.baseUrl, effectiveKey(s))
            result.fold(
                onSuccess = { list -> _state.update { it.copy(loadingModels = false, models = list, manualModel = list.isEmpty()) } },
                onFailure = { e ->
                    val msg = ((e as? ProviderException)?.error?.message ?: "Couldn't load the model list") + " — you can still type a model name manually."
                    _state.update { it.copy(loadingModels = false, modelsError = if (silent) null else msg, manualModel = true) }
                },
            )
        }
    }

    fun save() {
        val s = _state.value
        val type = s.type
        if (type == null) { _state.update { it.copy(error = "Choose a provider type first.") }; return }
        val problem = addressError(s)
        if (problem != null) { _state.update { it.copy(error = problem) }; return }
        if (s.model.isBlank()) { _state.update { it.copy(error = "Choose a model from the list or type its name.") }; return }
        if (type != ProviderType.OLLAMA && type != ProviderType.OPENAI_COMPATIBLE && effectiveKey(s).isNullOrBlank()) {
            _state.update { it.copy(error = "Paste your API key first.") }; return
        }
        viewModelScope.launch {
            val caps = factory.get(type).capabilities(s.model.trim())
            val entity = ProviderConfigEntity(
                id = s.configId ?: repo.newId(), type = type, displayName = s.displayName.trim().ifBlank { type.label },
                baseUrl = if (ProviderHints.showBaseUrl(type)) s.baseUrl.trim() else "", model = s.model.trim(),
                generationSettings = GenerationResolver.clamp(s.settings, caps),
                contextLength = s.contextLength.toIntOrNull()?.coerceIn(512, 2_000_000), createdAt = 0, updatedAt = 0,
            )
            val saved = repo.save(entity)
            if (s.removeStoredKey) repo.setApiKey(saved.id, null)
            if (s.apiKey.isNotBlank()) repo.setApiKey(saved.id, s.apiKey)
            if (s.configId == null && repo.currentSettings().defaultProviderConfigId == null) repo.setDefault(saved.id)
            _state.update { it.copy(saved = true) }
        }
    }

    fun delete() {
        val id = _state.value.configId ?: return
        viewModelScope.launch {
            repo.delete(id)
            _state.update { it.copy(deleted = true) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProviderFormScreen(onBack: () -> Unit, vm: ProviderFormViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    var showKey by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(s.saved, s.deleted) { if (s.saved || s.deleted) onBack() }
    Scaffold(topBar = { BackTopBar(if (s.editing) "Edit provider" else "Add provider", onBack) }) { padding ->
        if (s.loading) return@Scaffold
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp).padding(bottom = 32.dp),
        ) {
            s.error?.let { ErrorBanner(it, modifier = Modifier.padding(vertical = 6.dp), onDismiss = vm::clearError) }

            SectionHeader("1 · Choose the provider type")
            if (s.editing) {
                Text(s.type?.label ?: "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            } else {
                ProviderType.entries.forEach { type ->
                    val description = when (type) {
                        ProviderType.OLLAMA -> "Free and private: models running on your own computer or server through Ollama."
                        ProviderType.OPENAI -> "OpenAI's models (GPT) through your own OpenAI API key. Usage is billed by OpenAI."
                        ProviderType.ANTHROPIC -> "Claude models through your own Anthropic API key. Usage is billed by Anthropic."
                        ProviderType.OPENAI_COMPATIBLE -> "Any service that speaks the OpenAI API: OpenRouter, LM Studio, llama.cpp, Groq, Together and more."
                    }
                    CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = { vm.setType(type) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(type.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (s.type == type) Text("Selected", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            val type = s.type
            if (type != null) {
                SectionHeader("2 · Connect")
                OutlinedTextField(value = s.displayName, onValueChange = vm::setDisplayName, label = { Text("Name shown in the app") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (ProviderHints.showBaseUrl(type)) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = s.baseUrl, onValueChange = vm::setBaseUrl, label = { Text(if (type == ProviderType.OLLAMA) "Ollama address" else "Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth(), placeholder = { Text(if (type == ProviderType.OLLAMA) "http://192.168.1.20:11434" else "https://openrouter.ai/api/v1") })
                    ProviderHints.baseUrlHint(type)?.let { HelpLine(it) }
                    ProviderHints.cleartextWarning(type, s.baseUrl)?.let { warning ->
                        val blocked = warning.startsWith("Plain http:// is only allowed")
                        Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp))
                        if (!blocked) Text("⚠ Unencrypted local connection", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                if (type != ProviderType.OLLAMA) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = s.apiKey, onValueChange = vm::setApiKey, label = { Text(if (type == ProviderType.OPENAI_COMPATIBLE) "API key (optional)" else "API key") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        placeholder = { Text(if (s.hasStoredKey) "Saved key kept — type to replace it" else "Paste your key") },
                        trailingIcon = { IconButton(onClick = { showKey = !showKey }) { Icon(if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = if (showKey) "Hide key" else "Show key") } },
                        supportingText = { Text("Stored encrypted with Android Keystore. Never logged, exported, backed up or synced.") },
                    )
                    ProviderHints.keyHint(type)?.let { HelpLine(it) }
                    if (s.hasStoredKey) TextButton(onClick = vm::removeStoredKey) { Text("Remove stored key") }
                }

                SectionHeader("3 · Test connection")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = vm::test, enabled = !s.testing) { Text(if (s.testing) "Testing…" else "Test connection") }
                    if (s.testing) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
                when (val r = s.testResult) {
                    is TestResult.Ok -> Text("✓ Connection works!", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    is TestResult.Fail -> ErrorBanner(r.error.message, modifier = Modifier.padding(top = 6.dp), details = r.error.details)
                    null -> Unit
                }

                SectionHeader("4 · Choose a model")
                if (s.models.isNotEmpty() && !s.manualModel) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        s.models.take(60).forEach { m -> Pill(m, selected = s.model == m) { vm.setModel(m) } }
                    }
                    TextButton(onClick = { vm.setManualModel(true) }) { Text("Type a model name manually instead") }
                } else {
                    OutlinedTextField(value = s.model, onValueChange = vm::setModel, label = { Text("Model name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), placeholder = { Text(when (type) { ProviderType.OLLAMA -> "e.g. llama3.2"; ProviderType.ANTHROPIC -> "e.g. claude-sonnet-4-5"; else -> "e.g. gpt-4o-mini" }) })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { vm.fetchModels() }, enabled = !s.loadingModels) { Text(if (s.loadingModels) "Loading models…" else "Load model list") }
                        if (s.models.isNotEmpty()) TextButton(onClick = { vm.setManualModel(false) }) { Text("Pick from list") }
                    }
                    s.modelsError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    HelpLine("Testing the connection usually loads the model list automatically. If the service has no model list, type the model name yourself.")
                }

                SectionHeader("5 · Context and generation")
                OutlinedTextField(
                    value = s.contextLength, onValueChange = vm::setContextLength, label = { Text("Context limit in tokens (empty = ${s.capabilities.contextLength})") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), supportingText = { Text("The model's memory size. Leave empty unless you know your model uses a different limit.") },
                )
                if (s.editing) {
                    Spacer(Modifier.height(6.dp))
                    GenerationSettingsPanel(s.settings, s.capabilities, vm::setSettings)
                } else {
                    HelpLine("New providers start with the recommended “Balanced” settings. You can fine-tune generation settings after saving — and override them per character or per chat.")
                }

                Spacer(Modifier.height(16.dp))
                Button(onClick = vm::save, modifier = Modifier.fillMaxWidth()) { Text(if (s.editing) "Save changes" else "Save provider") }
                if (s.editing) {
                    TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete provider", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    if (confirmDelete) {
        ConfirmDialog("Delete provider", "Delete “${s.displayName}”? Its stored API key is erased from this device.", "Delete", destructive = true, onConfirm = vm::delete, onDismiss = { confirmDelete = false })
    }
}
