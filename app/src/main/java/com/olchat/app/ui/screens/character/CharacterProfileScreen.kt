package com.olchat.app.ui.screens.character

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.ScenarioEntity
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.server.PublishingRepository
import com.olchat.app.data.server.ServerApi
import com.olchat.app.data.server.ServerException
import com.olchat.app.data.repository.CharacterRepository
import com.olchat.app.data.repository.ChatRepository
import com.olchat.app.data.repository.PersonaRepository
import com.olchat.app.data.repository.ProviderConfigRepository
import com.olchat.app.data.repository.ScenarioRepository
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.ui.components.Avatar
import com.olchat.app.ui.components.BackTopBar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.ConfirmDialog
import com.olchat.app.ui.components.EmptyState
import com.olchat.app.ui.components.Pill
import com.olchat.app.ui.util.shareBytes
import com.olchat.app.ui.util.shareText
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CharacterProfileViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val characters: CharacterRepository,
    private val chats: ChatRepository,
    private val personas: PersonaRepository,
    private val scenarios: ScenarioRepository,
    private val providers: ProviderConfigRepository,
    settingsRepo: SettingsRepository,
    private val mirror: MirrorManager,
    private val publishing: PublishingRepository,
    private val api: ServerApi,
) : ViewModel() {
    val characterId: String = checkNotNull(savedStateHandle["characterId"])
    val character: StateFlow<CharacterEntity?> = characters.observe(characterId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val allScenarios: StateFlow<List<ScenarioEntity>> = scenarios.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val settings: StateFlow<AppSettings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val chatsForCharacter: StateFlow<List<ChatEntity>> = chats.observeChats().map { list -> list.filter { it.characterIds.contains(characterId) } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()
    fun clearNotice() { _notice.value = null }

    fun isSignedIn(): Boolean = api.isSignedIn()

    /** Publishes the character to the server's public directory, or updates its public copy when already published. */
    fun publish() {
        val c = character.value ?: return
        viewModelScope.launch {
            runCatching {
                if (!api.isSignedIn()) throw ServerException(401, "signed_out", "Sign in first under Settings → Account to publish characters.")
                publishing.publish(c)
                mirror.requestBackup()
            }.onSuccess { _notice.value = if (c.serverId == null) "Published. “${c.name}” is now in the public directory." else "The public copy on the server was updated." }
                .onFailure { e -> _notice.value = (e as? ServerException)?.message ?: e.message ?: "Could not publish." }
        }
    }

    /** Removes the public copy from the server; the local character is kept. */
    fun unpublish() {
        val c = character.value ?: return
        viewModelScope.launch {
            runCatching { publishing.unpublish(c); mirror.requestBackup() }
                .onSuccess { _notice.value = "Removed the public copy from the server. Your local character is kept." }
                .onFailure { e -> _notice.value = (e as? ServerException)?.message ?: e.message ?: "Could not unpublish." }
        }
    }

    fun toggleFavorite() {
        val c = character.value ?: return
        viewModelScope.launch { characters.setFavorite(c.id, !c.isFavorite); mirror.requestBackup() }
    }

    fun duplicate(remix: Boolean, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val copy = characters.duplicate(characterId, remix)
            if (copy != null) { mirror.requestBackup(); onCreated(copy.id) }
        }
    }

    /**
     * The "Chat" button: opens the latest existing one-on-one chat with this character instead of piling up new
     * chats; only starts a fresh chat when there is none yet (or when a scenario was explicitly chosen).
     */
    fun startChat(scenarioId: String?, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            if (scenarioId == null) {
                chats.latestChatForCharacter(characterId)?.let { latest -> onCreated(latest.id); return@launch }
            }
            val app = settings.value
            val resolved = providers.resolveFor(null, character.value, app)
            if (resolved == null) _notice.value = "No AI provider is set up yet — the chat works, but replies need one. Add a provider in Settings → Providers."
            val persona = personas.preferred()
            val chat = chats.createChat(listOf(characterId), persona?.id, scenarioId, title = "")
            mirror.requestBackup()
            onCreated(chat.id)
        }
    }

    fun delete(onDeleted: () -> Unit) {
        viewModelScope.launch { characters.delete(characterId); mirror.requestBackup(); onDeleted() }
    }

    /** Character Card V2 export (PNG with the "chara" text chunk, or plain JSON). Never contains API keys. */
    fun exportPng(onReady: (CharacterEntity, ByteArray) -> Unit) {
        viewModelScope.launch {
            val c = character.value ?: return@launch
            val bytes = runCatching { characters.exportPng(characterId) }.getOrNull() ?: return@launch
            onReady(c, bytes)
        }
    }

    fun exportJson(onReady: (CharacterEntity, String) -> Unit) {
        viewModelScope.launch {
            val c = character.value ?: return@launch
            val json = runCatching { characters.exportJson(characterId) }.getOrNull() ?: return@launch
            onReady(c, json)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CharacterProfileScreen(navBack: () -> Unit, onEdit: (String) -> Unit, onOpenChat: (String) -> Unit, vm: CharacterProfileViewModel = hiltViewModel()) {
    val c by vm.character.collectAsState()
    val scenarios by vm.allScenarios.collectAsState()
    val chats by vm.chatsForCharacter.collectAsState()
    val notice by vm.notice.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var scenarioPicker by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            BackTopBar(c?.name ?: "Character", navBack) {
                IconButton(onClick = { vm.toggleFavorite() }) {
                    Icon(if (c?.isFavorite == true) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, contentDescription = if (c?.isFavorite == true) "Remove from favorites" else "Add to favorites", tint = if (c?.isFavorite == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { onEdit(vm.characterId) }) { Icon(Icons.Outlined.Edit, contentDescription = "Edit character") }
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More actions") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; vm.duplicate(false) { id -> onEdit(id) } })
                    DropdownMenuItem(text = { Text("Remix (keeps attribution to the original creator)") }, onClick = { menu = false; vm.duplicate(true) { id -> onEdit(id) } })
                    DropdownMenuItem(text = { Text("Export card as PNG") }, onClick = { menu = false; vm.exportPng { c, bytes -> val name = c.name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifBlank { "character" }; context.shareBytes("$name.png", "image/png", "Share ${c.name} card", bytes) } })
                    DropdownMenuItem(text = { Text("Export card as JSON") }, onClick = { menu = false; vm.exportJson { c, json -> context.shareText("${c.name} — Character Card V2", json) } })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; confirmDelete = true })
                }
            }
        },
    ) { padding ->
        val ch = c
        if (ch == null) return@Scaffold
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 40.dp)) {
            notice?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp)) }
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(ch.avatarPath, ch.name, 112.dp)
                Spacer(Modifier.height(10.dp))
                Text(ch.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                if (ch.tagline.isNotBlank()) Text(ch.tagline, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val source = when {
                    ch.attribution?.isNotBlank() == true -> ch.attribution
                    ch.creatorName?.isNotBlank() == true -> "Created by ${ch.creatorName}"
                    else -> null
                }
                if (source != null) Text(source, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                if (ch.sourceType != com.olchat.app.data.db.CharacterSourceType.LOCAL) Text(if (ch.sourceType == com.olchat.app.data.db.CharacterSourceType.IMPORTED) "Imported card" else "From a server", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            if (ch.tags.isNotEmpty() || ch.category.isNotBlank()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    if (ch.category.isNotBlank()) Pill(ch.category, selected = true) {}
                    ch.tags.forEach { t -> Pill("#$t") {} }
                }
            }
            Spacer(Modifier.height(14.dp))
            Button(onClick = { vm.startChat(null) { id -> onOpenChat(id) } }, modifier = Modifier.fillMaxWidth()) { Text("Chat") }
            if (scenarios.isNotEmpty()) {
                OutlinedButton(onClick = { scenarioPicker = true }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Start a chat with a scenario…") }
            }
            if (ch.serverId != null) {
                OutlinedButton(onClick = { vm.publish() }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Update public copy on the server") }
                TextButton(onClick = { vm.unpublish() }, modifier = Modifier.fillMaxWidth()) { Text("Unpublish (remove public copy)") }
                Text("Published to the community directory on your server. People can find it in Discover, like it and comment; new chats happen on their own device.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                OutlinedButton(onClick = { vm.publish() }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text(if (vm.isSignedIn()) "Publish to server (public)" else "Sign in to publish to the server")
                }
            }
            Spacer(Modifier.height(12.dp))

            if (ch.description.isNotBlank()) ProfileSection("About", ch.description)
            if (ch.personality.isNotBlank()) ProfileSection("Personality", ch.personality)
            if (ch.scenarioText.isNotBlank()) ProfileSection("Scenario / setting", ch.scenarioText)
            if (ch.exampleDialogue.isNotBlank()) ProfileSection("Example dialogue", ch.exampleDialogue)
            ProfileSection("Prompt details", buildString {
                append("Pronouns: ${ch.pronouns}\n")
                append("Message format rule: ${when (ch.formatRuleEnabled) { null -> "follows global default"; false -> "off for this character"; true -> "on for this character" }}\n")
                append("Voice: ${ch.voiceId?.takeIf { it.isNotBlank() } ?: "default"}${ch.ttsProvider?.let { " ($it)" } ?: ""}\n")
                append("Visibility: ${ch.visibility.name.lowercase()}\n")
                append("Language: ${ch.language}")
            })

            if (chats.isNotEmpty()) {
                Text("Your chats with ${ch.name}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                chats.forEach { chat ->
                    CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = { onOpenChat(chat.id) }) {
                        Text(chat.title.ifBlank { "Chat with ${ch.name}" }, style = MaterialTheme.typography.bodyLarge)
                        Text(if (chat.scenarioId != null) "Scenario attached" else "No scenario", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (scenarioPicker) {
        AlertDialog(
            onDismissRequest = { scenarioPicker = false },
            title = { Text("Start with a scenario") },
            text = {
                Column {
                    Text("Pick a story scenario to attach to the new chat. You can detach it later from the chat menu.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    scenarios.forEach { sc ->
                        com.olchat.app.ui.components.SettingClick(sc.title, "${sc.milestones.size} beats" + if (sc.characterId == vm.characterId) " · written for ${c?.name}" else "") {
                            scenarioPicker = false
                            vm.startChat(sc.id) { id -> onOpenChat(id) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { scenarioPicker = false }) { Text("Cancel") } },
        )
    }
    if (confirmDelete) {
        ConfirmDialog("Delete character", "Delete “${c?.name}”? This cannot be undone from the app.", "Delete", destructive = true, onConfirm = { vm.delete(navBack) }, onDismiss = { confirmDelete = false })
    }
}

@Composable
private fun ProfileSection(title: String, text: String) {
    CardBox(modifier = Modifier.padding(vertical = 5.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
