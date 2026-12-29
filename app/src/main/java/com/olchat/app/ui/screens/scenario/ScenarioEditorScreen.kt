package com.olchat.app.ui.screens.scenario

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.ScenarioEntity
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.repository.CharacterRepository
import com.olchat.app.data.repository.ChatRepository
import com.olchat.app.data.repository.PersonaRepository
import com.olchat.app.data.repository.ScenarioRepository
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.domain.model.Milestone
import com.olchat.app.domain.model.ScenarioOrder
import com.olchat.app.ui.components.BackTopBar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.ConfirmDialog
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
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ScenarioEditorState(
    val loading: Boolean = true,
    val isNew: Boolean = true,
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val characterId: String? = null,
    val orderMode: ScenarioOrder = ScenarioOrder.STRICT,
    val milestones: List<Milestone> = emptyList(),
    val pacingMin: Map<String, String> = emptyMap(),
    val pacingMax: Map<String, String> = emptyMap(),
    val error: String? = null,
    val savedId: String? = null,
    val deleted: Boolean = false,
    val createdChatId: String? = null,
)

@HiltViewModel
class ScenarioEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repo: ScenarioRepository,
    private val characterRepo: CharacterRepository,
    private val chats: ChatRepository,
    private val personas: PersonaRepository,
    private val mirror: MirrorManager,
) : ViewModel() {
    private val id: String = savedStateHandle.get<String>("scenarioId")?.takeIf { it.isNotBlank() && it != "new" } ?: repo.newId()
    private val isNew = savedStateHandle.get<String>("scenarioId").let { it.isNullOrBlank() || it == "new" }
    private var existing: ScenarioEntity? = null

    private val _state = MutableStateFlow(ScenarioEditorState(isNew = isNew, id = id))
    val state: StateFlow<ScenarioEditorState> = _state.asStateFlow()
    val characters: StateFlow<List<CharacterEntity>> = characterRepo.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch {
            if (isNew) _state.value = _state.value.copy(loading = false)
            else {
                val s = repo.get(id)
                existing = s
                if (s == null) _state.value = ScenarioEditorState(loading = false, isNew = false, id = id, error = "This scenario no longer exists.")
                else _state.value = ScenarioEditorState(
                    loading = false, isNew = false, id = s.id, title = s.title, description = s.description, characterId = s.characterId, orderMode = s.orderMode,
                    milestones = s.milestones,
                    pacingMin = s.milestones.associate { it.id to (it.pacingMinMessages?.toString() ?: "") },
                    pacingMax = s.milestones.associate { it.id to (it.pacingMaxMessages?.toString() ?: "") },
                )
            }
        }
    }

    fun update(transform: (ScenarioEditorState) -> ScenarioEditorState) { _state.value = transform(_state.value).copy(error = null) }

    fun addMilestone() {
        val m = Milestone(repo.newMilestoneId())
        update { it.copy(milestones = it.milestones + m, pacingMin = it.pacingMin + (m.id to ""), pacingMax = it.pacingMax + (m.id to "")) }
    }

    fun removeMilestone(milestoneId: String) = update { s -> s.copy(milestones = s.milestones.filter { it.id != milestoneId }) }

    fun move(milestoneId: String, delta: Int) = update { s ->
        val list = s.milestones.toMutableList()
        val i = list.indexOfFirst { it.id == milestoneId }
        val j = i + delta
        if (i >= 0 && j in list.indices) { val tmp = list[i]; list[i] = list[j]; list[j] = tmp }
        s.copy(milestones = list)
    }

    fun editMilestone(milestoneId: String, transform: (Milestone) -> Milestone) = update { s ->
        s.copy(
            milestones = s.milestones.map { if (it.id == milestoneId) transform(it).copy(pacingMinMessages = s.pacingMin[milestoneId]?.toIntOrNull(), pacingMaxMessages = s.pacingMax[milestoneId]?.toIntOrNull()) else it },
        )
    }

    fun setPacing(milestoneId: String, min: Boolean, text: String) {
        val digits = text.filter { it.isDigit() }.take(3)
        update { s ->
            val sm = if (min) s.pacingMin + (milestoneId to digits) else s.pacingMin
            val sx = if (!min) s.pacingMax + (milestoneId to digits) else s.pacingMax
            s.copy(pacingMin = sm, pacingMax = sx, milestones = s.milestones.map { m -> if (m.id == milestoneId) m.copy(pacingMinMessages = sm[milestoneId]?.toIntOrNull(), pacingMaxMessages = sx[milestoneId]?.toIntOrNull()) else m })
        }
    }

    private suspend fun persist(): ScenarioEntity? {
        val s = _state.value
        if (s.title.isBlank()) { _state.value = s.copy(error = "Give the scenario a title."); return null }
        val clean = s.milestones.filter { it.title.isNotBlank() || it.whatMustHappen.isNotBlank() }
        val saved = repo.save(existing, s.title, s.description, s.characterId, clean, s.orderMode)
        existing = saved
        mirror.requestBackup()
        return saved
    }

    fun save() {
        viewModelScope.launch {
            val saved = persist() ?: return@launch
            _state.value = _state.value.copy(savedId = saved.id, isNew = false)
        }
    }

    /** Saves, then opens a throwaway-style test chat with the linked character and this scenario attached. */
    fun tryIt() {
        val s = _state.value
        if (s.characterId == null) { _state.value = s.copy(error = "Link a character to the scenario first so the test chat knows who should act it out."); return }
        viewModelScope.launch {
            val saved = persist() ?: return@launch
            val persona = personas.preferred()
            val chat = chats.createChat(listOf(saved.characterId!!), persona?.id, saved.id, title = "Test: ${saved.title}")
            mirror.requestBackup()
            _state.value = _state.value.copy(createdChatId = chat.id, savedId = saved.id, isNew = false)
        }
    }

    fun delete() {
        viewModelScope.launch { repo.delete(id); mirror.requestBackup(); _state.value = _state.value.copy(deleted = true) }
    }

    fun consumeCreatedChat() { _state.value = _state.value.copy(createdChatId = null) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScenarioEditorScreen(onBack: () -> Unit, onOpenChat: (String) -> Unit, vm: ScenarioEditorViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    val characters by vm.characters.collectAsState()
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(s.deleted) { if (s.deleted) onBack() }
    LaunchedEffect(s.createdChatId) { s.createdChatId?.let { vm.consumeCreatedChat(); onOpenChat(it) } }

    Scaffold(topBar = { BackTopBar(if (s.isNew) "New scenario" else "Edit scenario", onBack) }) { padding ->
        if (s.loading) return@Scaffold
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp).padding(bottom = 40.dp)) {
            s.error?.let { ErrorBanner(it, modifier = Modifier.padding(vertical = 6.dp)) }
            HelpLine("A scenario is an ordered list of story beats. During a chat the character gently steers toward the current beat. Hidden instructions are never shown, exported or mentioned by the character.")
            OutlinedTextField(s.title, { v -> vm.update { it.copy(title = v) } }, label = { Text("Title *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(s.description, { v -> vm.update { it.copy(description = v) } }, label = { Text("Description (optional)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)

            SectionHeader("Linked character")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("None", selected = s.characterId == null) { vm.update { it.copy(characterId = null) } }
                characters.forEach { c -> Pill(c.name, selected = s.characterId == c.id) { vm.update { it.copy(characterId = c.id) } } }
            }
            if (characters.isEmpty()) HelpLine("No characters yet. Create a character first to link one.")

            SectionHeader("Order")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Strict (in order)", selected = s.orderMode == ScenarioOrder.STRICT) { vm.update { it.copy(orderMode = ScenarioOrder.STRICT) } }
                Pill("Flexible", selected = s.orderMode == ScenarioOrder.FLEXIBLE) { vm.update { it.copy(orderMode = ScenarioOrder.FLEXIBLE) } }
            }
            HelpLine("Strict: beats happen in the listed order. Flexible: you can also mark beats done/skipped in any order; the character still works on the first unfinished beat.")

            SectionHeader("Story beats")
            if (s.milestones.isEmpty()) HelpLine("No beats yet — add the first thing that should happen in the story.")
            s.milestones.forEachIndexed { index, m ->
                CardBox(modifier = Modifier.padding(vertical = 5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Beat ${index + 1}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { vm.move(m.id, -1) }, enabled = index > 0, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.ArrowUpward, contentDescription = "Move beat up") }
                        IconButton(onClick = { vm.move(m.id, 1) }, enabled = index < s.milestones.lastIndex, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.ArrowDownward, contentDescription = "Move beat down") }
                        IconButton(onClick = { vm.removeMilestone(m.id) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.Delete, contentDescription = "Delete beat") }
                    }
                    OutlinedTextField(m.title, { v -> vm.editMilestone(m.id) { it.copy(title = v) } }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth(), placeholder = { Text("e.g. The confession") })
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(m.whatMustHappen, { v -> vm.editMilestone(m.id) { it.copy(whatMustHappen = v) } }, label = { Text("What must happen") }, modifier = Modifier.fillMaxWidth(), minLines = 2, placeholder = { Text("e.g. Mira admits she knew about the letters") })
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(m.notes, { v -> vm.editMilestone(m.id) { it.copy(notes = v) } }, label = { Text("Notes on how it could happen (optional)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(s.pacingMin[m.id].orEmpty(), { v -> vm.setPacing(m.id, true, v) }, label = { Text("Not before ~N msgs") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(s.pacingMax[m.id].orEmpty(), { v -> vm.setPacing(m.id, false, v) }, label = { Text("Within ~N msgs") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    HelpLine("Pacing hints are optional. Leave empty if the beat can happen whenever it fits.")
                }
            }
            OutlinedButton(onClick = vm::addMilestone, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Add story beat") }

            Spacer(Modifier.height(14.dp))
            Button(onClick = vm::save, modifier = Modifier.fillMaxWidth()) { Text(if (s.isNew) "Save scenario" else "Save changes") }
            if (!s.isNew) {
                OutlinedButton(onClick = vm::tryIt, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), enabled = s.characterId != null) { Text("Try it — start a test chat") }
                if (s.characterId == null) HelpLine("Link a character above to enable “Try it”.")
                TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete scenario", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    if (confirmDelete) ConfirmDialog("Delete scenario", "Delete “${s.title}”? Chats using it are detached and keep their messages.", "Delete", destructive = true, onConfirm = vm::delete, onDismiss = { confirmDelete = false })
}
