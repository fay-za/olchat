package com.olchat.app.ui.screens.group

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.PersonaEntity
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.repository.CharacterRepository
import com.olchat.app.data.repository.ChatRepository
import com.olchat.app.data.repository.PersonaRepository
import com.olchat.app.ui.components.Avatar
import com.olchat.app.ui.components.BackTopBar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.HelpLine
import com.olchat.app.ui.components.SectionHeader
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class GroupChatViewModel @Inject constructor(
    characters: CharacterRepository,
    personas: PersonaRepository,
    private val chats: ChatRepository,
    private val mirror: MirrorManager,
) : ViewModel() {
    val characters: StateFlow<List<CharacterEntity>> = characters.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val personas: StateFlow<List<PersonaEntity>> = personas.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun create(selected: List<CharacterEntity>, title: String, personaId: String?, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val ids = selected.map { it.id }
            val finalTitle = title.trim().ifBlank { selected.joinToString(" & ") { it.name } }
            val chat = chats.createChat(ids, personaId, null, finalTitle)
            mirror.requestBackup()
            onCreated(chat.id)
        }
    }
}

@Composable
fun GroupChatScreen(onBack: () -> Unit, onCreated: (String) -> Unit, vm: GroupChatViewModel = hiltViewModel()) {
    val characters by vm.characters.collectAsState()
    val personas by vm.personas.collectAsState()
    val selected = remember { mutableStateListOf<String>() }
    var title by remember { mutableStateOf("") }
    var personaId by remember { mutableStateOf<String?>(null) }
    Scaffold(topBar = { BackTopBar("New group chat", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            SectionHeader("Group name (optional)")
            OutlinedTextField(title, { title = it }, placeholder = { Text("Leave empty to use the characters' names") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            SectionHeader("Characters (pick at least two)")
            if (characters.isEmpty()) HelpLine("Create or import some characters first — a group chat needs at least two.")
            characters.forEach { c ->
                val checked = c.id in selected
                CardBox(modifier = Modifier.padding(vertical = 3.dp), onClick = { if (checked) selected.remove(c.id) else selected.add(c.id) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = checked, onCheckedChange = { if (it) { if (c.id !in selected) selected.add(c.id) } else selected.remove(c.id) })
                        Avatar(c.avatarPath, c.name, 40.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            if (c.tagline.isNotBlank()) Text(c.tagline, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
            if (personas.isNotEmpty()) {
                SectionHeader("Your persona (optional)")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("None", style = MaterialTheme.typography.bodyMedium, color = if (personaId == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, fontWeight = if (personaId == null) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(4.dp).then(Modifier.clickable { personaId = null }))
                    personas.forEach { p ->
                        Text(p.name, style = MaterialTheme.typography.bodyMedium, color = if (personaId == p.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, fontWeight = if (personaId == p.id) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(4.dp).then(Modifier.clickable { personaId = p.id }))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            HelpLine("The characters take turns speaking. Mention someone as @Name to choose who answers next. Tap Send with an empty input to let the last speaker continue, and use the phone button in the chat to start a hands-free voice call.")
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { vm.create(selected.mapNotNull { id -> characters.firstOrNull { it.id == id } }, title, personaId, onCreated) },
                enabled = selected.size >= 2, modifier = Modifier.fillMaxWidth(),
            ) { Text("Start group chat (${selected.size} selected)") }
        }
    }
}

