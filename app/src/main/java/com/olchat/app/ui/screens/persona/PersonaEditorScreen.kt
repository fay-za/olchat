package com.olchat.app.ui.screens.persona

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.repository.PersonaRepository
import com.olchat.app.data.storage.FileStore
import com.olchat.app.ui.components.Avatar
import com.olchat.app.ui.components.BackTopBar
import com.olchat.app.ui.components.ConfirmDialog
import com.olchat.app.ui.components.ErrorBanner
import com.olchat.app.ui.components.HelpLine
import com.olchat.app.ui.components.SettingSwitch
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PersonaEditorState(
    val loading: Boolean = true, val isNew: Boolean = true, val id: String = "", val name: String = "", val description: String = "",
    val avatarPath: String? = null, val isDefault: Boolean = false, val error: String? = null, val saved: Boolean = false, val deleted: Boolean = false,
)

@HiltViewModel
class PersonaEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repo: PersonaRepository,
    private val files: FileStore,
    private val mirror: MirrorManager,
) : ViewModel() {
    private val id: String = savedStateHandle.get<String>("personaId")?.takeIf { it.isNotBlank() && it != "new" } ?: repo.newId()
    private val isNew = savedStateHandle.get<String>("personaId").let { it.isNullOrBlank() || it == "new" }
    private var existing: com.olchat.app.data.db.PersonaEntity? = null
    private val _state = MutableStateFlow(PersonaEditorState(isNew = isNew, id = id))
    val state: StateFlow<PersonaEditorState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            if (isNew) _state.value = _state.value.copy(loading = false)
            else {
                val p = repo.get(id)
                existing = p
                if (p == null) _state.value = PersonaEditorState(loading = false, isNew = false, id = id, error = "This persona no longer exists.")
                else _state.value = PersonaEditorState(loading = false, isNew = false, id = p.id, name = p.name, description = p.description, avatarPath = p.avatarPath, isDefault = p.isDefault)
            }
        }
    }

    fun update(transform: (PersonaEditorState) -> PersonaEditorState) { _state.value = transform(_state.value).copy(error = null) }

    fun pickAvatar(uri: Uri) {
        viewModelScope.launch {
            val path = files.importImageFromUri(uri, FileStore.Kind.AVATAR) ?: return@launch
            val old = _state.value.avatarPath
            _state.value = _state.value.copy(avatarPath = path)
            if (old != null && old != path && old != existing?.avatarPath) files.deleteFile(old)
        }
    }

    fun save() {
        val s = _state.value
        if (s.name.isBlank()) { _state.value = s.copy(error = "Give your persona a name."); return }
        viewModelScope.launch {
            repo.save(existing, s.name, s.description, s.avatarPath, s.isDefault)
            mirror.requestBackup()
            _state.value = _state.value.copy(saved = true)
        }
    }

    fun delete() {
        viewModelScope.launch { repo.delete(id); mirror.requestBackup(); _state.value = _state.value.copy(deleted = true) }
    }
}

@Composable
fun PersonaEditorScreen(onBack: () -> Unit, vm: PersonaEditorViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.pickAvatar(uri) }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(s.saved, s.deleted) { if (s.saved || s.deleted) onBack() }
    Scaffold(topBar = { BackTopBar(if (s.isNew) "New persona" else "Edit persona", onBack) { TextButton(onClick = vm::save) { Text("Save", fontWeight = FontWeight.Bold) } } }) { padding ->
        if (s.loading) return@Scaffold
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            s.error?.let { ErrorBanner(it, modifier = Modifier.padding(vertical = 6.dp)) }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 10.dp)) {
                Avatar(s.avatarPath, s.name.ifBlank { "?" }, 72.dp)
                Spacer(Modifier.width(14.dp))
                OutlinedButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text(if (s.avatarPath == null) "Choose avatar" else "Change avatar") }
            }
            OutlinedTextField(s.name, { v -> vm.update { it.copy(name = v) } }, label = { Text("Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(s.description, { v -> vm.update { it.copy(description = v) } }, label = { Text("Description") }, minLines = 4, modifier = Modifier.fillMaxWidth())
            HelpLine("Told to the character as who you are, e.g. “Alex, a tired traveler who asks too many questions.” Injected into every chat that uses this persona.")
            Spacer(Modifier.height(6.dp))
            SettingSwitch("Default persona", "Preselected for new chats. You can still pick a different persona per chat.", s.isDefault, { v -> vm.update { it.copy(isDefault = v) } })
            Spacer(Modifier.height(14.dp))
            Button(onClick = vm::save, modifier = Modifier.fillMaxWidth()) { Text(if (s.isNew) "Create persona" else "Save changes") }
            if (!s.isNew) TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete persona", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirmDelete) ConfirmDialog("Delete persona", "Delete “${s.name}”? Chats that used it will fall back to your other personas.", "Delete", destructive = true, onConfirm = vm::delete, onDismiss = { confirmDelete = false })
}
